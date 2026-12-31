package dev.casttoall.app.screenshare

import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.cast.CastDevice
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

/**
 * Runs one live screen-share session (the catch-all cast when no stream or page cast works).
 *
 * MediaProjection mirrors the whole display into the H.264 encoder input surface. [AudioCapture]
 * records the device's own playback (Android 10+) or the microphone (Android 8-9) and encodes
 * it to AAC. [LiveSegmenter] publishes 2 s MPEG-TS segments with video + audio to a
 * [LiveHlsChannel] served by the local proxy, and the receiver loads the live playlist.
 * All state is touched on the main thread only.
 */
class ScreenShareController(private val app: CastToAllApp) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    /** Called once on the main thread when a session ends; null message means a clean stop. */
    var onEnded: ((String?) -> Unit)? = null

    private var sessionActive = false
    private var epoch = 0
    private var encoder: LiveEncoder? = null
    private var mirror: MirrorRenderer? = null
    private var segmenter: LiveSegmenter? = null
    private var audio: AudioCapture? = null
    private var channel: LiveHlsChannel? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var watchdog: Job? = null

    fun requestStart(
        resultCode: Int,
        data: Intent,
        protocol: CastProtocol,
        device: CastDevice,
        title: String,
        width: Int,
        height: Int,
        dpi: Int,
    ) {
        epoch++
        val startEpoch = epoch
        sessionActive = true
        _running.value = true
        // H.264 needs even frame dimensions; the display size is always even on phones.
        val evenWidth = width and 1.inv()
        val evenHeight = height and 1.inv()
        AppLog.i(
            "ScreenShare",
            "screen share requested ${evenWidth}x${evenHeight} dpi=$dpi -> ${device.name} (${protocol.label})",
        )
        ScreenShareService.launch(
            app, startEpoch, resultCode, data, protocol, device, title, evenWidth, evenHeight, dpi,
        )
    }

    fun beginSession(
        startEpoch: Int,
        resultCode: Int,
        data: Intent,
        protocol: CastProtocol,
        device: CastDevice,
        title: String,
        width: Int,
        height: Int,
        dpi: Int,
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
                finishInternal(app.getString(R.string.status_screen_share_failed), startEpoch)
                return@launch
            }
            channel = ch
            val manager = app.getSystemService(MediaProjectionManager::class.java)
            val proj = try {
                manager?.getMediaProjection(resultCode, data)
            } catch (e: Exception) {
                AppLog.w("ScreenShare", "getMediaProjection failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            if (proj == null) {
                finishInternal(app.getString(R.string.status_screen_share_failed), startEpoch)
                return@launch
            }
            projection = proj
            proj.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        finishInternal(null, null)
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            val seg = LiveSegmenter(ch, ENCODER_FPS, AudioCapture.SAMPLE_RATE)
            segmenter = seg
            val enc = LiveEncoder(
                width = width,
                height = height,
                bitrate = ENCODER_BITRATE,
                fps = ENCODER_FPS,
                repeatIntervalUs = REPEAT_INTERVAL_US,
            ) { frame, key -> seg.onAccessUnit(frame, key) }
            encoder = enc
            if (!enc.start()) {
                finishInternal(app.getString(R.string.status_screen_share_failed), startEpoch)
                return@launch
            }
            AppLog.i(
                "ScreenShare",
                "encoder started ${width}x${height} bitrate=$ENCODER_BITRATE fps=$ENCODER_FPS repeatUs=$REPEAT_INTERVAL_US",
            )
            // MediaProjection only delivers buffers when the screen changes; re-draw the last
            // mirrored frame into the encoder every frame period so the rate never drops on a
            // static screen.
            val renderer = MirrorRenderer(width, height, RENDER_FPS, enc.inputSurface)
            mirror = renderer
            if (!renderer.start() || renderer.inputSurface == null) {
                finishInternal(app.getString(R.string.status_screen_share_failed), startEpoch)
                return@launch
            }
            AppLog.i("ScreenShare", "mirror renderer started ${width}x${height} fps=$RENDER_FPS")
            val aud = AudioCapture(app, proj) { adts -> seg.onAudioFrame(TsMuxer.AudioFrame(adts)) }
            audio = aud
            if (!aud.start()) AppLog.w("ScreenShare", "continuing without audio")
            val vd = try {
                proj.createVirtualDisplay(
                    "CastToAllScreen${ch.id}",
                    width,
                    height,
                    dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    renderer.inputSurface,
                    null,
                    null,
                )
            } catch (e: Exception) {
                AppLog.w("ScreenShare", "createVirtualDisplay failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            if (vd == null) {
                finishInternal(app.getString(R.string.status_screen_share_failed), startEpoch)
                return@launch
            }
            virtualDisplay = vd
            val liveUrl = session.liveUrl(ch.id)
            val media = CastMedia(
                url = liveUrl,
                mimeType = "application/x-mpegurl",
                title = title,
                isHls = true,
                isDash = false,
            )
            AppLog.i("ScreenShare", "screen share started url=${AppLog.safeUrl(liveUrl)} -> ${device.name} (${protocol.label})")
            startWatchdog(startEpoch, protocol, device, title)
            app.castManager.cast(protocol, device, media)
        }
    }

    /** Called by the service when startup fails before [beginSession] can run. */
    fun fail(startEpoch: Int, message: String?) {
        finishInternal(message ?: app.getString(R.string.status_screen_share_failed), startEpoch)
    }

    /** Stops the current session (notification Stop, in-app Stop, or cast ended). */
    fun stop() {
        finishInternal(null, null)
    }

    private fun startWatchdog(startEpoch: Int, protocol: CastProtocol, device: CastDevice, title: String) {
        watchdog?.cancel()
        watchdog = app.appScope.launch {
            var sawActive = false
            val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
            while (isActive) {
                delay(500)
                if (!isCurrent(startEpoch)) return@launch
                val active = app.castManager.active.value
                val sameDevice = active != null &&
                    (active.device.id == device.id || active.device.name == device.name)
                val matches = active != null &&
                    active.protocol == protocol &&
                    sameDevice &&
                    (active.mediaTitle == null || active.mediaTitle == title)
                if (active != null && matches) {
                    sawActive = true
                    if (active.status == PlaybackStatus.ERROR) {
                        finishInternal(active.error ?: app.getString(R.string.status_screen_share_failed), startEpoch)
                        return@launch
                    }
                } else if (sawActive) {
                    AppLog.i("ScreenShare", "cast session ended; stopping screen share")
                    finishInternal(null, startEpoch)
                    return@launch
                } else if (System.currentTimeMillis() > deadline) {
                    val error = app.castManager.errors.value
                    finishInternal(
                        error?.takeIf { it.isNotBlank() } ?: app.getString(R.string.status_screen_share_failed),
                        startEpoch,
                    )
                    return@launch
                }
            }
        }
    }

    private fun isCurrent(startEpoch: Int): Boolean = sessionActive && epoch == startEpoch

    private fun stopServiceIfNeeded() {
        ScreenShareService.stop(app)
    }

    private fun finishInternal(message: String?, expectedEpoch: Int?) {
        if (!sessionActive) return
        if (expectedEpoch != null && expectedEpoch != epoch) return
        sessionActive = false
        epoch++
        val enc = encoder
        encoder = null
        val mirrorRenderer = mirror
        mirror = null
        val seg = segmenter
        segmenter = null
        val aud = audio
        audio = null
        val ch = channel
        channel = null
        val proj = projection
        projection = null
        val vd = virtualDisplay
        virtualDisplay = null
        watchdog?.cancel()
        watchdog = null
        runCatching { vd?.release() }
        runCatching { proj?.stop() }
        _running.value = false
        stopServiceIfNeeded()
        val callback = onEnded
        AppLog.i("ScreenShare", "screen share stopped (${message ?: "stopped"})")
        app.appScope.launch(Dispatchers.IO) {
            runCatching { aud?.stop() }
            runCatching { mirrorRenderer?.release() }
            runCatching { seg?.finish() }
            runCatching { enc?.release() }
            ch?.let { app.localHttpProxy.removeLiveChannel(it.id) }
            withContext(Dispatchers.Main) {
                if (!sessionActive) callback?.invoke(message)
            }
        }
    }

    companion object {
        const val ENCODER_FPS = 30
        const val ENCODER_BITRATE = 3_000_000

        /** EGL re-draw rate; the stream stays at this rate even when the screen is static. */
        const val RENDER_FPS = 30

        /** Encoder fallback repeat timeout (EGL normally supplies every frame). */
        const val REPEAT_INTERVAL_US = 1_000_000L / RENDER_FPS
        private const val START_TIMEOUT_MS = 25_000L
    }
}
