package dev.casttoall.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.PointF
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
import android.util.Size
import android.view.Display
import android.view.Surface
import android.view.TextureView
import dev.casttoall.app.util.AppLog
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Small live Camera2 preview for the camera setup step. The TextureView is sized to the chosen
 * output shape, and the preview transform rotates, mirrors (front camera) and scales uniformly so
 * the preview shows the same framing as the live share without stretching.
 */
class CameraPreview(
    private val context: Context,
    private val textureView: TextureView,
    private val onState: (State) -> Unit,
) : TextureView.SurfaceTextureListener {

    enum class State { STARTING, RUNNING, UNAVAILABLE }

    private val handler = Handler(Looper.getMainLooper())
    private val manager: CameraManager? = context.getSystemService(CameraManager::class.java)

    private var wantedId: String? = null
    private var started = false
    private var generation = 0
    private var opening = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var surface: Surface? = null

    private var sensorOrientation = 0
    private var frontFacing = false
    private var previewSize: Size? = null

    /** Starts (or switches to) [cameraId]. Must run on the main thread. */
    fun start(cameraId: String) {
        if (!started || wantedId != cameraId) {
            wantedId = cameraId
            started = true
            closeCamera()
            textureView.surfaceTextureListener = this
            onState(State.STARTING)
            if (textureView.isAvailable) scheduleOpen(generation, 60)
        } else if (textureView.isAvailable && device == null && !opening) {
            scheduleOpen(generation, 0)
        }
    }

    /** Releases the camera. The TextureView stays ready for the next [start]. */
    fun stop() {
        started = false
        closeCamera()
    }

    /** Re-applies the preview transform after the view size or layout changed. */
    fun refreshTransform() {
        configureTransform(textureView.width, textureView.height)
    }

    override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (started && wantedId != null) scheduleOpen(generation, 0)
    }

    override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        configureTransform(width, height)
    }

    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
        closeCamera()
        return true
    }

    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit

    private fun scheduleOpen(expectedGeneration: Int, delayMs: Long) {
        handler.postDelayed({
            if (started && generation == expectedGeneration && wantedId != null) openCamera(expectedGeneration)
        }, delayMs)
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(expectedGeneration: Int) {
        val id = wantedId ?: return
        if (!started || generation != expectedGeneration) return
        val cameraManager = manager
        if (cameraManager == null) {
            onState(State.UNAVAILABLE)
            return
        }
        if (device != null || opening) return
        val texture = textureView.surfaceTexture ?: return
        val characteristics = try {
            cameraManager.getCameraCharacteristics(id)
        } catch (e: Exception) {
            AppLog.w(LOG_TAG, "preview characteristics failed: ${e.javaClass.simpleName}")
            onState(State.UNAVAILABLE)
            return
        }
        sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        frontFacing = characteristics.get(CameraCharacteristics.LENS_FACING) ==
            CameraCharacteristics.LENS_FACING_FRONT
        val size = choosePreviewSize(characteristics)
        previewSize = size
        texture.setDefaultBufferSize(size.width, size.height)
        val previewSurface = try {
            Surface(texture)
        } catch (e: Exception) {
            AppLog.w(LOG_TAG, "preview surface failed: ${e.javaClass.simpleName}")
            onState(State.UNAVAILABLE)
            return
        }
        surface = previewSurface
        opening = true
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!started || generation != expectedGeneration) {
                    runCatching { camera.close() }
                    return
                }
                opening = false
                device = camera
                createSession(camera, previewSurface, characteristics, id, expectedGeneration)
            }

            override fun onDisconnected(camera: CameraDevice) {
                opening = false
                if (generation == expectedGeneration) {
                    closeCamera()
                    if (started) onState(State.UNAVAILABLE)
                } else {
                    runCatching { camera.close() }
                }
            }

            override fun onError(camera: CameraDevice, error: Int) {
                AppLog.w(LOG_TAG, "preview camera error=$error")
                opening = false
                runCatching { camera.close() }
                if (generation == expectedGeneration && started) {
                    closeCamera()
                    onState(State.UNAVAILABLE)
                }
            }
        }
        try {
            cameraManager.openCamera(id, callback, handler)
        } catch (e: Exception) {
            opening = false
            AppLog.w(LOG_TAG, "preview open failed: ${e.javaClass.simpleName}")
            closeCamera()
            if (started) onState(State.UNAVAILABLE)
        }
    }

    private fun createSession(
        camera: CameraDevice,
        previewSurface: Surface,
        characteristics: CameraCharacteristics,
        cameraId: String,
        expectedGeneration: Int,
    ) {
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) {
                if (!started || generation != expectedGeneration) {
                    runCatching { configured.close() }
                    runCatching { camera.close() }
                    return
                }
                session = configured
                try {
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    request.addTarget(previewSurface)
                    val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    if (afModes?.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO) == true) {
                        request.set(
                            CaptureRequest.CONTROL_AF_MODE,
                            CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                        )
                    }
                    configured.setRepeatingRequest(request.build(), null, handler)
                    configureTransform(textureView.width, textureView.height)
                    AppLog.i(
                        LOG_TAG,
                        "preview running id=$cameraId facing=${if (frontFacing) "front" else "back"} " +
                            "size=${previewSize?.width}x${previewSize?.height}",
                    )
                    onState(State.RUNNING)
                } catch (e: Exception) {
                    AppLog.w(LOG_TAG, "preview request failed: ${e.javaClass.simpleName}")
                    if (started && generation == expectedGeneration) {
                        closeCamera()
                        onState(State.UNAVAILABLE)
                    }
                }
            }

            override fun onConfigureFailed(configured: CameraCaptureSession) {
                AppLog.w(LOG_TAG, "preview session configure failed")
                if (started && generation == expectedGeneration) {
                    closeCamera()
                    onState(State.UNAVAILABLE)
                }
            }
        }
        try {
            camera.createCaptureSession(listOf(previewSurface), callback, handler)
        } catch (e: Exception) {
            AppLog.w(LOG_TAG, "preview session failed: ${e.javaClass.simpleName}")
            closeCamera()
            if (started) onState(State.UNAVAILABLE)
        }
    }

    private fun closeCamera() {
        generation++
        opening = false
        val activeSession = session
        session = null
        val activeDevice = device
        device = null
        runCatching { activeSession?.stopRepeating() }
        runCatching { activeSession?.close() }
        runCatching { activeDevice?.close() }
        runCatching { surface?.release() }
        surface = null
        previewSize = null
    }

    private fun configureTransform(viewWidth: Int, viewHeight: Int) {
        val size = previewSize ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val rotation = CameraGeometry.rotationDegrees(
            sensorOrientation,
            displayRotationDegrees(),
            frontFacing,
        )
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val rotatedWidth = if (rotation % 180 == 0) w else h
        val rotatedHeight = if (rotation % 180 == 0) h else w
        val scale = min(viewWidth.toFloat() / rotatedWidth, viewHeight.toFloat() / rotatedHeight)

        fun map(bufferX: Float, bufferY: Float): PointF {
            val dx = bufferX - w / 2f
            val dy = bufferY - h / 2f
            val rx: Float
            val ry: Float
            when (rotation) {
                90 -> {
                    rx = -dy
                    ry = dx
                }
                180 -> {
                    rx = -dx
                    ry = -dy
                }
                270 -> {
                    rx = dy
                    ry = -dx
                }
                else -> {
                    rx = dx
                    ry = dy
                }
            }
            val finalX = if (frontFacing) -rx else rx
            return PointF(viewWidth / 2f + finalX * scale, viewHeight / 2f + ry * scale)
        }

        // TextureView stretches the full buffer over the view by default. Map three corners of
        // that default rectangle to the rotated, uniformly scaled buffer corners.
        val src = floatArrayOf(0f, 0f, viewWidth.toFloat(), 0f, 0f, viewHeight.toFloat())
        val tl = map(0f, 0f)
        val tr = map(w, 0f)
        val bl = map(0f, h)
        val dst = floatArrayOf(tl.x, tl.y, tr.x, tr.y, bl.x, bl.y)
        val matrix = Matrix()
        if (!matrix.setPolyToPoly(src, 0, dst, 0, 3)) {
            matrix.reset()
        }
        textureView.setTransform(matrix)
    }

    private fun displayRotationDegrees(): Int {
        val display = context.getSystemService(DisplayManager::class.java)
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

    private fun choosePreviewSize(characteristics: CameraCharacteristics): Size {
        val sizes = try {
            characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java)
        } catch (_: Exception) {
            null
        }
        val usable = sizes?.filter { it.width > 0 && it.height > 0 }.orEmpty()
        val landscape = usable.filter { it.width >= it.height }
        val pool = landscape.ifEmpty { usable }
        return pool.minByOrNull { abs(it.width - 1280) + abs(it.height - 720) }
            ?: Size(640, 480)
    }

    companion object {
        const val LOG_TAG = "CameraPreview"
    }
}
