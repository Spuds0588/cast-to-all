package dev.casttoall.app.pagecast

import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.cast.CastDevice
import dev.casttoall.app.cast.CastMedia
import dev.casttoall.app.cast.CastProtocol
import dev.casttoall.app.cast.PlaybackStatus
import dev.casttoall.app.proxy.ImageCastChannel
import dev.casttoall.app.proxy.LocalHttpProxy
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs one page-cast session.
 *
 * The preview activity captures PNG snapshots and calls [publishImage]; each image lives in an
 * [ImageCastChannel] served by the local proxy and is loaded on the receiver as a still image
 * (Chromecast Default Media Receiver, stream type NONE). No screen capture permission is
 * needed. All state is touched on the main thread only.
 */
class PageCastController(private val app: CastToAllApp) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    /** Called once on the main thread when a session ends; null message means a clean stop. */
    var onEnded: ((String?) -> Unit)? = null

    private var sessionActive = false
    private var epoch = 0
    private var watchdog: Job? = null
    private var imageChannel: ImageCastChannel? = null
    private var imageSession: LocalHttpProxy.Session? = null
    private var imageProtocol: CastProtocol? = null
    private var imageDevice: CastDevice? = null
    private var imageTitle: String? = null
    private var testImageMode = false
    private var pendingTestImage: ByteArray? = null

    /**
     * Starts a page cast (slides): the preview activity publishes PNG snapshots with
     * [publishImage]; each one is loaded on the receiver as a still image.
     */
    fun requestStart(protocol: CastProtocol, device: CastDevice, title: String) {
        start(protocol, device, title, test = false, png = null)
    }

    /** Sends one PNG to a display (Check this network test image). */
    fun sendTestImage(protocol: CastProtocol, device: CastDevice, title: String, png: ByteArray) {
        start(protocol, device, title, test = true, png = png)
    }

    private fun start(
        protocol: CastProtocol,
        device: CastDevice,
        title: String,
        test: Boolean,
        png: ByteArray?,
    ) {
        epoch++
        val startEpoch = epoch
        sessionActive = true
        _running.value = true
        testImageMode = test
        pendingTestImage = png
        imageProtocol = protocol
        imageDevice = device
        imageTitle = title
        val label = if (test) "test image" else "slide cast"
        AppLog.i("PageCast", "$label requested -> ${device.name} (${protocol.label})")
        app.appScope.launch {
            if (!isCurrent(startEpoch)) return@launch
            val session = app.localHttpProxy.ensureStarted()
            if (!isCurrent(startEpoch)) return@launch
            if (session == null) {
                finishInternal(app.getString(R.string.status_no_wifi_proxy), startEpoch)
                return@launch
            }
            val ch = app.localHttpProxy.createImageChannel()
            if (ch == null) {
                finishInternal(app.getString(R.string.status_page_cast_failed), startEpoch)
                return@launch
            }
            if (!isCurrent(startEpoch)) {
                app.localHttpProxy.removeImageChannel(ch.id)
                return@launch
            }
            imageChannel = ch
            imageSession = session
            AppLog.i("PageCast", "$label channel ready id=${ch.id} -> ${device.name}")
            startWatchdog(startEpoch, protocol, device, title)
            val pending = pendingTestImage
            pendingTestImage = null
            if (pending != null) publishImage(pending)
        }
    }

    /**
     * Publishes the next slide PNG and loads it on the receiver. Returns false when the session
     * is not ready yet; the caller retries with a later snapshot.
     */
    fun publishImage(png: ByteArray): Boolean {
        val ch = imageChannel ?: return false
        val session = imageSession ?: return false
        val protocol = imageProtocol ?: return false
        val device = imageDevice ?: return false
        val title = imageTitle ?: return false
        if (!sessionActive) return false
        val gen = ch.publish(png)
        val url = session.imageUrl(ch.id, gen)
        val media = CastMedia(
            url = url,
            mimeType = "image/png",
            title = title,
            isHls = false,
            isDash = false,
            isImage = true,
        )
        val sentLog = if (testImageMode) "test image sent" else "slide sent"
        AppLog.i("PageCast", "$sentLog gen=$gen bytes=${png.size} -> ${device.name}")
        app.castManager.cast(protocol, device, media)
        return true
    }

    /** Stops the current session (page preview Stop / Cancel while casting, or cast ended). */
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
                    val label = if (testImageMode) "stopping test image" else "stopping page cast"
                    AppLog.i("PageCast", "cast session ended; $label")
                    finishInternal(null, startEpoch)
                    return@launch
                } else if (System.currentTimeMillis() > deadline) {
                    val error = app.castManager.errors.value
                    val fallback = if (testImageMode) {
                        app.getString(R.string.network_test_timeout)
                    } else {
                        app.getString(R.string.status_page_cast_failed)
                    }
                    finishInternal(error?.takeIf { it.isNotBlank() } ?: fallback, startEpoch)
                    return@launch
                }
            }
        }
    }

    private fun isCurrent(startEpoch: Int): Boolean = sessionActive && epoch == startEpoch

    private fun finishInternal(message: String?, expectedEpoch: Int?) {
        if (!sessionActive) return
        if (expectedEpoch != null && expectedEpoch != epoch) return
        sessionActive = false
        epoch++
        val wasTest = testImageMode
        testImageMode = false
        pendingTestImage = null
        val img = imageChannel
        imageChannel = null
        imageSession = null
        imageProtocol = null
        imageDevice = null
        imageTitle = null
        watchdog?.cancel()
        watchdog = null
        _running.value = false
        val stoppedLog = if (wasTest) "test image stopped" else "page cast stopped"
        AppLog.i("PageCast", "$stoppedLog (${message ?: "stopped"})")
        img?.let { app.localHttpProxy.removeImageChannel(it.id) }
        if (!sessionActive) onEnded?.invoke(message)
    }

    companion object {
        private const val START_TIMEOUT_MS = 25_000L
    }
}
