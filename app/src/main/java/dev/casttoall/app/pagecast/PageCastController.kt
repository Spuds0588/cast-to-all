package dev.casttoall.app.pagecast

import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.cast.CastDevice
import dev.casttoall.app.cast.CastMedia
import dev.casttoall.app.cast.CastProtocol
import dev.casttoall.app.cast.PlaybackStatus
import dev.casttoall.app.proxy.LiveHlsChannel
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
 * Runs one page-cast session: MediaProjection captures the screen (the visible page preview)
 * into the H.264 encoder's input surface, [LiveSegmenter] publishes MPEG-TS segments to a
 * [LiveHlsChannel] served by the local proxy, and the receiver loads the live playlist.
 * All state is touched on the main thread only.
 */
class PageCastController(private val app: CastToAllApp) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    /** Called once on the main thread when a session ends; null message means a clean stop. */
    var onEnded: ((String?) -> Unit)? = null

    private var sessionActive = false
    private var epoch = 0
    private var encoder: PageCastEncoder? = null
    private var segmenter: LiveSegmenter? = null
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
        AppLog.i(
            "PageCast",
            "page cast requested ${width}x${height} dpi=$dpi -> ${device.name} (${protocol.label})",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PageCastService.launch(app, startEpoch, resultCode, data, protocol, device, title, width, height, dpi)
        } else {
            beginSession(startEpoch, resultCode, data, protocol, device, title, width, height, dpi)
        }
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
                finishInternal(app.getString(R.string.status_page_cast_failed), startEpoch)
                return@launch
            }
            channel = ch
            val seg = LiveSegmenter(ch, ENCODER_FPS)
            segmenter = seg
            val enc = PageCastEncoder(width, height, ENCODER_BITRATE, ENCODER_FPS) { frame, key -> seg.onAccessUnit(frame, key) }
            encoder = enc
            if (!enc.start()) {
                finishInternal(app.getString(R.string.status_page_cast_failed), startEpoch)
                return@launch
            }
            AppLog.i("PageCast", "encoder started ${width}x${height} bitrate=$ENCODER_BITRATE fps=$ENCODER_FPS")
            val manager = app.getSystemService(MediaProjectionManager::class.java)
            val proj = try {
                manager?.getMediaProjection(resultCode, data)
            } catch (e: Exception) {
                AppLog.w("PageCast", "getMediaProjection failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            if (proj == null) {
                finishInternal(app.getString(R.string.status_page_cast_failed), startEpoch)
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
            val vd = try {
                proj.createVirtualDisplay(
                    "CastToAllPage${ch.id}",
                    width,
                    height,
                    dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    enc.inputSurface,
                    null,
                    null,
                )
            } catch (e: Exception) {
                AppLog.w("PageCast", "createVirtualDisplay failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            if (vd == null) {
                finishInternal(app.getString(R.string.status_page_cast_failed), startEpoch)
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
            AppLog.i("PageCast", "page cast started url=${AppLog.safeUrl(liveUrl)} -> ${device.name} (${protocol.label})")
            startWatchdog(startEpoch, protocol, device, title)
            app.castManager.cast(protocol, device, media)
        }
    }

    /** Stops the current session (page preview Stop / Cancel while casting). */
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
                        finishInternal(active.error ?: app.getString(R.string.status_page_cast_failed), startEpoch)
                        return@launch
                    }
                } else if (sawActive) {
                    AppLog.i("PageCast", "cast session ended; stopping page cast")
                    finishInternal(null, startEpoch)
                    return@launch
                } else if (System.currentTimeMillis() > deadline) {
                    val error = app.castManager.errors.value
                    finishInternal(
                        error?.takeIf { it.isNotBlank() } ?: app.getString(R.string.status_page_cast_failed),
                        startEpoch,
                    )
                    return@launch
                }
            }
        }
    }

    private fun isCurrent(startEpoch: Int): Boolean = sessionActive && epoch == startEpoch

    private fun stopServiceIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) PageCastService.stop(app)
    }

    private fun finishInternal(message: String?, expectedEpoch: Int?) {
        if (!sessionActive) return
        if (expectedEpoch != null && expectedEpoch != epoch) return
        sessionActive = false
        epoch++
        val enc = encoder
        encoder = null
        val seg = segmenter
        segmenter = null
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
        AppLog.i("PageCast", "page cast stopped (${message ?: "stopped"})")
        app.appScope.launch(Dispatchers.IO) {
            runCatching { seg?.finish() }
            runCatching { enc?.release() }
            ch?.let { app.localHttpProxy.removeLiveChannel(it.id) }
            withContext(Dispatchers.Main) {
                if (!sessionActive) onEnded?.invoke(message)
            }
        }
    }

    companion object {
        const val ENCODER_FPS = 15
        const val ENCODER_BITRATE = 2_000_000
        private const val START_TIMEOUT_MS = 25_000L
    }
}
