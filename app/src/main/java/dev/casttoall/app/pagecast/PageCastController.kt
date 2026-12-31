package dev.casttoall.app.pagecast

import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.cast.CastDestination
import dev.casttoall.app.cast.CastMedia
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

/** What a page-cast image session is sending: slides, the network test image, or the warning image. */
enum class PageImageMode(
    val requestLabel: String,
    val sentLabel: String,
    val stoppedLabel: String,
) {
    SLIDE("slide cast", "slide sent", "page cast"),
    TEST("test image", "test image sent", "test image"),
    WARNING("warning image", "warning image sent", "warning image"),
}

/**
 * Runs one image-cast session (page slides, network test image, or warning image).
 *
 * The preview activity captures PNG snapshots and calls [publishImage]; each image lives in an
 * [ImageCastChannel] served by the local proxy and is loaded on every destination as a still image
 * (Chromecast Default Media Receiver stream type NONE, AirPlay, DLNA). No screen capture
 * permission is needed. All state is touched on the main thread only.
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
    private var destinations: List<CastDestination> = emptyList()
    private var imageTitle: String? = null
    private var mode = PageImageMode.SLIDE
    private var pendingImage: ByteArray? = null
    private var targetChannels: List<Pair<CastDestination, ImageCastChannel>> = emptyList()
    private var pendingTargetImages: List<Pair<CastDestination, ByteArray>> = emptyList()

    /** Starts a page cast (slides) to one or more Chromecast displays. */
    fun requestStart(destinations: List<CastDestination>, title: String) {
        start(destinations, title, PageImageMode.SLIDE, null)
    }

    /** Sends one shared PNG to one or more displays (warning image or single test image). */
    fun sendImage(
        destinations: List<CastDestination>,
        title: String,
        png: ByteArray,
        mode: PageImageMode,
    ) {
        start(destinations, title, mode, png)
    }

    /** Sends a separate PNG to each display, each with its own image URL. */
    fun sendImages(
        entries: List<Pair<CastDestination, ByteArray>>,
        title: String,
        mode: PageImageMode,
    ) {
        if (entries.isEmpty()) return
        epoch++
        val startEpoch = epoch
        sessionActive = true
        _running.value = true
        this.mode = mode
        pendingImage = null
        pendingTargetImages = entries
        imageChannel = null
        targetChannels = emptyList()
        val destinations = entries.map { it.first }
        this.destinations = destinations
        imageTitle = title
        val summary = destinationSummary(destinations)
        AppLog.i("PageCast", "${mode.requestLabel} requested -> $summary")
        app.appScope.launch {
            if (!isCurrent(startEpoch)) return@launch
            val session = app.localHttpProxy.ensureStarted()
            if (!isCurrent(startEpoch)) return@launch
            if (session == null) {
                finishInternal(app.getString(R.string.status_no_wifi_proxy), startEpoch)
                return@launch
            }
            val created = ArrayList<Pair<CastDestination, ImageCastChannel>>()
            for ((destination, _) in entries) {
                val channel = app.localHttpProxy.createImageChannel()
                if (channel == null) {
                    created.forEach { app.localHttpProxy.removeImageChannel(it.second.id) }
                    finishInternal(app.getString(R.string.status_page_cast_failed), startEpoch)
                    return@launch
                }
                created.add(destination to channel)
            }
            if (!isCurrent(startEpoch)) {
                created.forEach { app.localHttpProxy.removeImageChannel(it.second.id) }
                return@launch
            }
            targetChannels = created
            imageSession = session
            for ((destination, channel) in created) {
                AppLog.i(
                    "PageCast",
                    "${mode.requestLabel} channel ready id=${channel.id} -> " +
                        destinationSummary(listOf(destination)),
                )
            }
            startWatchdog(startEpoch, destinations, title)
            val pending = pendingTargetImages
            pendingTargetImages = emptyList()
            if (pending.isNotEmpty()) publishPerTargetImages(pending)
        }
    }

    private fun start(
        destinations: List<CastDestination>,
        title: String,
        mode: PageImageMode,
        png: ByteArray?,
    ) {
        if (destinations.isEmpty()) return
        epoch++
        val startEpoch = epoch
        sessionActive = true
        _running.value = true
        this.mode = mode
        pendingImage = png
        pendingTargetImages = emptyList()
        targetChannels = emptyList()
        this.destinations = destinations
        imageTitle = title
        val summary = destinationSummary(destinations)
        AppLog.i("PageCast", "${mode.requestLabel} requested -> $summary")
        app.appScope.launch {
            if (!isCurrent(startEpoch)) return@launch
            val session = app.localHttpProxy.ensureStarted()
            if (!isCurrent(startEpoch)) return@launch
            if (session == null) {
                finishInternal(app.getString(R.string.status_no_wifi_proxy), startEpoch)
                return@launch
            }
            val channel = app.localHttpProxy.createImageChannel()
            if (channel == null) {
                finishInternal(app.getString(R.string.status_page_cast_failed), startEpoch)
                return@launch
            }
            if (!isCurrent(startEpoch)) {
                app.localHttpProxy.removeImageChannel(channel.id)
                return@launch
            }
            imageChannel = channel
            imageSession = session
            AppLog.i("PageCast", "${mode.requestLabel} channel ready id=${channel.id} -> $summary")
            startWatchdog(startEpoch, destinations, title)
            val pending = pendingImage
            pendingImage = null
            if (pending != null) publishImage(pending)
        }
    }

    /**
     * Publishes the next image PNG and loads it on every destination. Returns false when the
     * session is not ready yet; the caller retries with a later snapshot.
     */
    fun publishImage(png: ByteArray): Boolean {
        val channel = imageChannel ?: return false
        val session = imageSession ?: return false
        val title = imageTitle ?: return false
        if (!sessionActive) return false
        val gen = channel.publish(png)
        val url = session.imageUrl(channel.id, gen)
        val media = CastMedia(
            url = url,
            mimeType = "image/png",
            title = title,
            isHls = false,
            isDash = false,
            isImage = true,
        )
        AppLog.i(
            "PageCast",
            "${mode.sentLabel} gen=$gen bytes=${png.size} -> ${destinationSummary(destinations)}",
        )
        app.castManager.castMany(destinations, media)
        return true
    }

    /**
     * Publishes one PNG per destination and loads each destination with its own image URL.
     * Used by the network test image when it must show each display's own name.
     */
    private fun publishPerTargetImages(entries: List<Pair<CastDestination, ByteArray>>) {
        val session = imageSession ?: return
        val title = imageTitle ?: return
        if (!sessionActive) return
        val mediaEntries = ArrayList<Pair<CastDestination, CastMedia>>()
        for ((entry, target) in entries.zip(targetChannels)) {
            val (destination, png) = entry
            val channel = target.second
            val gen = channel.publish(png)
            val url = session.imageUrl(channel.id, gen)
            val media = CastMedia(
                url = url,
                mimeType = "image/png",
                title = title,
                isHls = false,
                isDash = false,
                isImage = true,
            )
            mediaEntries.add(destination to media)
            AppLog.i(
                "PageCast",
                "${mode.sentLabel} gen=$gen bytes=${png.size} -> " +
                    destinationSummary(listOf(destination)),
            )
        }
        if (mediaEntries.isNotEmpty()) app.castManager.castManyDistinct(mediaEntries)
    }

    /** Stops the current session (page preview Stop / Cancel while casting, or cast ended). */
    fun stop(keepImageMs: Long = 0) {
        finishInternal(null, null, keepImageMs)
    }

    private fun startWatchdog(startEpoch: Int, targets: List<CastDestination>, title: String) {
        watchdog?.cancel()
        watchdog = app.appScope.launch {
            var sawActive = false
            val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
            while (isActive) {
                delay(500)
                if (!isCurrent(startEpoch)) return@launch
                val matching = app.castManager.actives.value.filter { active ->
                    targets.any { target ->
                        active.protocol == target.protocol &&
                            (active.device.id == target.device.id || active.device.name == target.device.name) &&
                            (active.mediaTitle == null || active.mediaTitle == title)
                    }
                }
                if (matching.isNotEmpty()) {
                    sawActive = true
                    val errors = matching.filter { it.status == PlaybackStatus.ERROR }
                    if (errors.size == matching.size) {
                        finishInternal(errors.first().error ?: fallbackError(), startEpoch)
                        return@launch
                    }
                } else if (sawActive) {
                    AppLog.i("PageCast", "cast session ended; stopping ${mode.stoppedLabel}")
                    finishInternal(null, startEpoch)
                    return@launch
                } else if (System.currentTimeMillis() > deadline) {
                    val error = app.castManager.errors.value
                    finishInternal(error?.takeIf { it.isNotBlank() } ?: fallbackError(), startEpoch)
                    return@launch
                }
            }
        }
    }

    private fun fallbackError(): String = if (mode == PageImageMode.SLIDE) {
        app.getString(R.string.status_page_cast_failed)
    } else {
        app.getString(R.string.network_test_timeout)
    }

    private fun destinationSummary(targets: List<CastDestination>): String {
        if (targets.isEmpty()) return "no displays"
        if (targets.size == 1) return "${targets.first().device.name} (${targets.first().protocol.label})"
        val names = targets.take(3).joinToString(", ") { it.device.name }
        val more = if (targets.size > 3) " +${targets.size - 3} more" else ""
        return "${targets.size} displays: $names$more"
    }

    private fun isCurrent(startEpoch: Int): Boolean = sessionActive && epoch == startEpoch

    private fun finishInternal(message: String?, expectedEpoch: Int?, keepImageMs: Long = 0) {
        if (!sessionActive) return
        if (expectedEpoch != null && expectedEpoch != epoch) return
        sessionActive = false
        epoch++
        val stoppedMode = mode
        mode = PageImageMode.SLIDE
        pendingImage = null
        pendingTargetImages = emptyList()
        val channels = ArrayList<ImageCastChannel>()
        imageChannel?.let { channels.add(it) }
        imageChannel = null
        targetChannels.forEach { channels.add(it.second) }
        targetChannels = emptyList()
        imageSession = null
        destinations = emptyList()
        imageTitle = null
        watchdog?.cancel()
        watchdog = null
        _running.value = false
        AppLog.i("PageCast", "${stoppedMode.stoppedLabel} stopped (${message ?: "stopped"})")
        if (channels.isNotEmpty()) {
            if (keepImageMs > 0) {
                // Receivers can request the image once more right after the load status arrives;
                // keep it served briefly after the connection is detached.
                app.appScope.launch {
                    delay(keepImageMs)
                    channels.forEach { app.localHttpProxy.removeImageChannel(it.id) }
                }
            } else {
                channels.forEach { app.localHttpProxy.removeImageChannel(it.id) }
            }
        }
        if (!sessionActive) onEnded?.invoke(message)
    }

    companion object {
        private const val START_TIMEOUT_MS = 25_000L
    }
}
