package dev.casttoall.app.camera

import android.annotation.SuppressLint
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Range
import android.view.Display
import android.view.Surface
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.cast.CastDestination
import dev.casttoall.app.cast.CastMedia
import dev.casttoall.app.cast.CastProtocol
import dev.casttoall.app.cast.PlaybackStatus
import dev.casttoall.app.live.AudioCapture
import dev.casttoall.app.live.LiveEncoder
import dev.casttoall.app.live.LiveSegmenter
import dev.casttoall.app.proxy.LiveHlsChannel
import dev.casttoall.app.stream.TsMuxer
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Runs one live camera + microphone share.
 *
 * Camera2 sends frames to [CameraRenderer], which rotates and aspect-fits them into the H.264
 * encoder surface for the chosen [CameraLayout] (1280x720 horizontal or 720x1280 vertical). [AudioCapture] records the microphone (no MediaProjection is
 * passed, so it always uses microphone mode). [LiveSegmenter] publishes 2 s MPEG-TS segments to
 * a [LiveHlsChannel], and [CastManager.castMany] loads the live playlist on one or more
 * Chromecast/DLNA displays (AirPlay at most one).
 *
 * All public calls and Camera2 callbacks run on the main thread. When the phone display rotates,
 * the renderer updates its rotation without restarting the encoder or live channel.
 */
class CameraShareController(private val app: CastToAllApp) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    /** Called once on the main thread when a session ends; null message means a clean stop. */
    var onEnded: ((String?) -> Unit)? = null

    private var sessionActive = false
    private var epoch = 0
    private var encoder: LiveEncoder? = null
    private var renderer: CameraRenderer? = null
    private var segmenter: LiveSegmenter? = null
    private var audio: AudioCapture? = null
    private var channel: LiveHlsChannel? = null
    private var cameraManager: CameraManager? = null
    private var cameraDevice: CameraDevice? = null
    private var cameraSession: CameraCaptureSession? = null
    private var sensorOrientation: Int = 0
    private var frontFacing: Boolean = false
    private var watchdog: Job? = null
    private var displayManager: DisplayManager? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var castDestinations: List<CastDestination> = emptyList()
    private var castTitle: String = ""
    private var pendingMedia: CastMedia? = null
    private var previewWidth: Int = 0
    private var previewHeight: Int = 0
    private var currentRotation: Int = 0

    fun requestStart(
        destinations: List<CastDestination>,
        title: String,
        cameraId: String? = null,
        layout: CameraLayout = CameraLayout.HORIZONTAL,
    ): Boolean {
        if (sessionActive || destinations.isEmpty()) return false
        epoch++
        val startEpoch = epoch
        sessionActive = true
        _running.value = true
        AppLog.i(
            LOG_TAG,
            "camera share requested displays=${destinations.size} " +
                "targets=${destinations.joinToString(",") { it.device.name }} " +
                "layout=${layout.name.lowercase()} camera=${cameraId ?: "auto"}",
        )
        CameraShareService.launch(app, startEpoch, destinations, title, cameraId, layout)
        return true
    }

    fun beginSession(
        startEpoch: Int,
        destinations: List<CastDestination>,
        title: String,
        cameraId: String? = null,
        layout: CameraLayout = CameraLayout.HORIZONTAL,
    ) {
        app.appScope.launch {
            if (!isCurrent(startEpoch)) {
                stopServiceIfNeeded()
                return@launch
            }
            val session = app.localHttpProxy.ensureStarted()
            if (!isCurrent(startEpoch)) {
                stopServiceIfNeeded()
                return@launch
            }
            if (session == null) {
                finishInternal(app.getString(R.string.status_no_wifi_proxy), startEpoch)
                return@launch
            }
            val ch = app.localHttpProxy.createLiveChannel()
            if (ch == null) {
                finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
                return@launch
            }
            channel = ch
            castDestinations = destinations
            castTitle = title
            val manager = app.getSystemService(CameraManager::class.java)
            val picked = manager?.let { cameraManager ->
                val explicit = cameraId?.takeIf { it.isNotBlank() }?.let { id ->
                    runCatching { id to cameraManager.getCameraCharacteristics(id) }.getOrNull()
                }
                explicit ?: chooseCamera(cameraManager)
            }
            if (manager == null || picked == null) {
                finishInternal(app.getString(R.string.status_camera_share_unavailable), startEpoch)
                return@launch
            }
            cameraManager = manager
            val (cameraId, characteristics) = picked
            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            frontFacing = characteristics.get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_FRONT
            val (previewW, previewH) = choosePreviewSize(characteristics)
            previewWidth = previewW
            previewHeight = previewH

            val outputWidth = layout.outputWidth
            val outputHeight = layout.outputHeight
            val seg = LiveSegmenter(ch, ENCODER_FPS, AudioCapture.SAMPLE_RATE, LOG_TAG)
            segmenter = seg
            val enc = LiveEncoder(
                width = outputWidth,
                height = outputHeight,
                bitrate = ENCODER_BITRATE,
                fps = ENCODER_FPS,
                repeatIntervalUs = REPEAT_INTERVAL_US,
                logTag = LOG_TAG,
            ) { frame, key -> seg.onAccessUnit(frame, key) }
            encoder = enc
            if (!enc.start()) {
                finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
                return@launch
            }
            AppLog.i(
                LOG_TAG,
                "encoder started ${outputWidth}x${outputHeight} layout=${layout.name.lowercase()} " +
                    "bitrate=$ENCODER_BITRATE fps=$ENCODER_FPS repeatUs=$REPEAT_INTERVAL_US",
            )
            val camRenderer = CameraRenderer(
                width = outputWidth,
                height = outputHeight,
                fps = ENCODER_FPS,
                encoderSurface = enc.inputSurface,
                inputWidth = previewW,
                inputHeight = previewH,
                logTag = LOG_TAG,
            )
            renderer = camRenderer
            currentRotation = currentCameraRotation()
            camRenderer.setTransform(currentRotation, frontFacing)
            if (!camRenderer.start() || camRenderer.surface == null) {
                finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
                return@launch
            }
            AppLog.i(
                LOG_TAG,
                "camera renderer started ${outputWidth}x${outputHeight} layout=${layout.name.lowercase()} " +
                    "fps=$ENCODER_FPS preview=${previewW}x${previewH}",
            )
            startAudio(seg)
            val liveUrl = session.liveUrl(ch.id)
            pendingMedia = CastMedia(
                url = liveUrl,
                mimeType = "application/x-mpegurl",
                title = title,
                isHls = true,
                isDash = false,
            )
            registerDisplayListener(startEpoch)
            openCamera(startEpoch, manager, cameraId, characteristics, camRenderer.surface!!)
        }
    }

    private fun startAudio(seg: LiveSegmenter) {
        val aud = AudioCapture(app, null, LOG_TAG) { adts ->
            seg.onAudioFrame(TsMuxer.AudioFrame(adts))
        }
        audio = aud
        if (!aud.start()) AppLog.w(LOG_TAG, "continuing without microphone audio")
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(
        startEpoch: Int,
        manager: CameraManager,
        cameraId: String,
        characteristics: CameraCharacteristics,
        surface: Surface,
    ) {
        val handler = Handler(Looper.getMainLooper())
        val stateCallback = object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                if (!isCurrent(startEpoch)) {
                    runCatching { device.close() }
                    return
                }
                cameraDevice = device
                val sessionCallback = object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!isCurrent(startEpoch)) {
                            runCatching { session.close() }
                            runCatching { device.close() }
                            return
                        }
                        cameraSession = session
                        try {
                            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            builder.addTarget(surface)
                            val afModes = characteristics.get(
                                CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES,
                            )
                            if (afModes?.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO) == true) {
                                builder.set(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                                )
                            }
                            val fpsRange = pickFpsRange(
                                characteristics.get(
                                    CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES,
                                ),
                            )
                            if (fpsRange != null) {
                                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                            }
                            session.setRepeatingRequest(builder.build(), null, handler)
                        } catch (e: Exception) {
                            AppLog.w(
                                LOG_TAG,
                                "camera capture request failed: ${e.javaClass.simpleName}: ${e.message}",
                            )
                            finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
                            return
                        }
                        AppLog.i(
                            LOG_TAG,
                            "camera opened id=$cameraId facing=${if (frontFacing) "front" else "back"} " +
                                "sensor=$sensorOrientation rotation=$currentRotation " +
                                "preview=${previewWidth}x${previewHeight}",
                        )
                        startCast(startEpoch)
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        AppLog.w(LOG_TAG, "camera session configure failed")
                        finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
                    }
                }
                try {
                    device.createCaptureSession(listOf(surface), sessionCallback, handler)
                } catch (e: Exception) {
                    AppLog.w(
                        LOG_TAG,
                        "camera session create failed: ${e.javaClass.simpleName}: ${e.message}",
                    )
                    finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
                }
            }

            override fun onDisconnected(device: CameraDevice) {
                if (!isCurrent(startEpoch)) {
                    runCatching { device.close() }
                    return
                }
                AppLog.w(LOG_TAG, "camera disconnected")
                finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
            }

            override fun onError(device: CameraDevice, error: Int) {
                if (!isCurrent(startEpoch)) {
                    runCatching { device.close() }
                    return
                }
                AppLog.w(LOG_TAG, "camera device error=$error")
                finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
            }
        }
        try {
            manager.openCamera(cameraId, stateCallback, handler)
        } catch (e: Exception) {
            AppLog.w(LOG_TAG, "camera open failed: ${e.javaClass.simpleName}: ${e.message}")
            finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
        }
    }

    private fun startCast(startEpoch: Int) {
        if (!isCurrent(startEpoch)) return
        val media = pendingMedia ?: return
        val destinations = castDestinations
        if (destinations.isEmpty()) {
            finishInternal(app.getString(R.string.status_camera_share_failed), startEpoch)
            return
        }
        AppLog.i(
            LOG_TAG,
            "camera share started url=${AppLog.safeUrl(media.url)} " +
                "targets=${destinations.joinToString(",") { it.device.name }}",
        )
        startWatchdog(startEpoch, destinations, media.title)
        app.castManager.castMany(destinations, media)
    }

    private fun registerDisplayListener(startEpoch: Int) {
        val dm = app.getSystemService(DisplayManager::class.java) ?: return
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                updateRotation(startEpoch)
            }
        }
        displayManager = dm
        displayListener = listener
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun unregisterDisplayListener() {
        val dm = displayManager
        val listener = displayListener
        displayManager = null
        displayListener = null
        if (dm != null && listener != null) runCatching { dm.unregisterDisplayListener(listener) }
    }

    private fun currentCameraRotation(): Int =
        CameraGeometry.rotationDegrees(sensorOrientation, displayRotationDegrees(), frontFacing)

    private fun displayRotationDegrees(): Int {
        val display = app.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = try {
            display?.rotation ?: Surface.ROTATION_0
        } catch (_: Exception) {
            Surface.ROTATION_0
        }
        return when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun updateRotation(startEpoch: Int) {
        if (!isCurrent(startEpoch)) return
        val rotation = currentCameraRotation()
        if (rotation == currentRotation) return
        currentRotation = rotation
        renderer?.setTransform(rotation, frontFacing)
        AppLog.i(
            LOG_TAG,
            "camera rotation=$rotation display=${displayRotationDegrees()} sensor=$sensorOrientation",
        )
    }

    private fun chooseCamera(manager: CameraManager): Pair<String, CameraCharacteristics>? {
        val ids = try {
            manager.cameraIdList
        } catch (e: Exception) {
            AppLog.w(LOG_TAG, "camera list failed: ${e.javaClass.simpleName}: ${e.message}")
            return null
        }
        var fallback: Pair<String, CameraCharacteristics>? = null
        for (id in ids) {
            val characteristics = try {
                manager.getCameraCharacteristics(id)
            } catch (_: Exception) {
                continue
            }
            val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK) return id to characteristics
            if (fallback == null) fallback = id to characteristics
        }
        return fallback
    }

    private fun choosePreviewSize(characteristics: CameraCharacteristics): Pair<Int, Int> {
        val sizes = try {
            characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java)
                ?.map { it.width to it.height }
                .orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val landscape = sizes.filter { it.first > 0 && it.second > 0 && it.first >= it.second }
        val pool = landscape.ifEmpty { sizes.filter { it.first > 0 && it.second > 0 } }
        return pool.minByOrNull { abs(it.first - 1280) + abs(it.second - 720) } ?: (640 to 480)
    }

    private fun pickFpsRange(ranges: Array<Range<Int>>?): Range<Int>? {
        if (ranges == null || ranges.isEmpty()) return null
        return ranges.filter { it.lower <= ENCODER_FPS && it.upper >= ENCODER_FPS }
            .minByOrNull { it.upper - it.lower }
            ?: ranges.filter { it.upper <= ENCODER_FPS }.maxByOrNull { it.upper }
            ?: ranges.minByOrNull { it.upper }
    }

    private fun startWatchdog(
        startEpoch: Int,
        destinations: List<CastDestination>,
        title: String,
    ) {
        watchdog?.cancel()
        watchdog = app.appScope.launch {
            var sawActive = false
            val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
            while (isActive) {
                delay(500)
                if (!isCurrent(startEpoch)) return@launch
                val matching = app.castManager.actives.value.filter { active ->
                    destinations.any { destination ->
                        destination.protocol == active.protocol &&
                            (active.device.id == destination.device.id ||
                                active.device.name == destination.device.name) &&
                            (active.mediaTitle == null || active.mediaTitle == title)
                    }
                }
                if (matching.isNotEmpty()) {
                    sawActive = true
                    val errors = matching.filter { it.status == PlaybackStatus.ERROR }
                    if (errors.size == matching.size) {
                        finishInternal(
                            errors.first().error ?: app.getString(R.string.status_camera_share_failed),
                            startEpoch,
                        )
                        return@launch
                    }
                } else if (sawActive) {
                    AppLog.i(LOG_TAG, "cast session ended; stopping camera share")
                    finishInternal(null, startEpoch)
                    return@launch
                } else if (System.currentTimeMillis() > deadline) {
                    val error = app.castManager.errors.value
                    finishInternal(
                        error?.takeIf { it.isNotBlank() } ?: app.getString(R.string.status_camera_share_failed),
                        startEpoch,
                    )
                    return@launch
                }
            }
        }
    }

    private fun isCurrent(startEpoch: Int): Boolean = sessionActive && epoch == startEpoch

    private fun stopOwnCastsIfNeeded(destinations: List<CastDestination>, title: String) {
        if (destinations.isEmpty()) return
        val stillOurs = app.castManager.actives.value.any { active ->
            destinations.any { destination ->
                destination.protocol == active.protocol &&
                    (active.device.id == destination.device.id ||
                        active.device.name == destination.device.name) &&
                    (active.mediaTitle == null || active.mediaTitle == title)
            }
        }
        if (stillOurs) app.castManager.stop()
    }

    /** Called by the service when startup fails before [beginSession] can run. */
    fun fail(startEpoch: Int, message: String?) {
        finishInternal(message ?: app.getString(R.string.status_camera_share_failed), startEpoch)
    }

    /** Stops the current session (notification Stop, in-app Stop, or cast ended). */
    fun stop() {
        finishInternal(null, null)
    }

    private fun stopServiceIfNeeded() {
        CameraShareService.stop(app)
    }

    private fun finishInternal(message: String?, expectedEpoch: Int?) {
        if (!sessionActive) return
        if (expectedEpoch != null && expectedEpoch != epoch) return
        sessionActive = false
        epoch++
        val destinations = castDestinations
        val title = castTitle
        val enc = encoder
        encoder = null
        val camRenderer = renderer
        renderer = null
        val seg = segmenter
        segmenter = null
        val aud = audio
        audio = null
        val ch = channel
        channel = null
        val session = cameraSession
        cameraSession = null
        val device = cameraDevice
        cameraDevice = null
        watchdog?.cancel()
        watchdog = null
        unregisterDisplayListener()
        runCatching { session?.stopRepeating() }
        runCatching { session?.close() }
        runCatching { device?.close() }
        castDestinations = emptyList()
        castTitle = ""
        pendingMedia = null
        previewWidth = 0
        previewHeight = 0
        _running.value = false
        stopServiceIfNeeded()
        if (message != null) stopOwnCastsIfNeeded(destinations, title)
        val callback = onEnded
        AppLog.i(LOG_TAG, "camera share stopped (${message ?: "stopped"})")
        app.appScope.launch(Dispatchers.IO) {
            runCatching { aud?.stop() }
            runCatching { camRenderer?.release() }
            runCatching { seg?.finish() }
            runCatching { enc?.release() }
            ch?.let { app.localHttpProxy.removeLiveChannel(it.id) }
            withContext(Dispatchers.Main) {
                if (!sessionActive) callback?.invoke(message)
            }
        }
    }

    companion object {
        const val LOG_TAG = "CameraShare"
        const val OUTPUT_WIDTH = 1280
        const val OUTPUT_HEIGHT = 720
        const val ENCODER_FPS = 30
        const val ENCODER_BITRATE = 3_000_000

        /** Encoder fallback repeat timeout; the renderer draws at the same rate. */
        const val REPEAT_INTERVAL_US = 1_000_000L / ENCODER_FPS
        private const val START_TIMEOUT_MS = 25_000L
    }
}
