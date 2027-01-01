package dev.casttoall.app.cast

import android.os.SystemClock
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One local video in a video gallery cast. */
data class GalleryVideo(
    val uri: String,
    val mimeType: String,
    val title: String,
)

/** How one destination's cast of the current gallery video should be treated. */
internal enum class GalleryCastState {
    WAITING,
    FINISHED,
    ERROR,
    GONE,
    REPLACED,
}

/** Pure decisions used by [VideoGalleryCastController] for the current gallery video. */
internal object VideoGalleryLogic {
    const val TRANSITION_GRACE_MS = 8000L

    fun destinationKey(destination: CastDestination): String =
        "${destination.protocol.name}:${destination.device.id.ifBlank { destination.device.name }}"

    fun matches(active: ActiveCast, destination: CastDestination): Boolean =
        active.protocol == destination.protocol &&
            (
                (destination.device.id.isNotBlank() && active.device.id == destination.device.id) ||
                    active.device.name == destination.device.name
                )

    fun classify(
        active: ActiveCast?,
        currentTitle: String,
        everSeen: Boolean,
        played: Boolean,
        sinceLoadMs: Long,
        graceMs: Long = TRANSITION_GRACE_MS,
    ): GalleryCastState = when {
        active == null -> if (everSeen || sinceLoadMs > graceMs) {
            GalleryCastState.GONE
        } else {
            GalleryCastState.WAITING
        }
        active.mediaTitle != currentTitle ->
            if (sinceLoadMs > graceMs) GalleryCastState.REPLACED else GalleryCastState.WAITING
        active.status == PlaybackStatus.ERROR -> GalleryCastState.ERROR
        active.finished -> if (played) GalleryCastState.FINISHED else GalleryCastState.WAITING
        else -> GalleryCastState.WAITING
    }

    /** True when a matching, non-finished, non-error status belongs to the current video. */
    fun isCurrentPlaying(active: ActiveCast, currentTitle: String): Boolean =
        active.mediaTitle == currentTitle &&
            !active.finished &&
            active.status != PlaybackStatus.ERROR

    fun countsAsPlayed(active: ActiveCast, currentTitle: String): Boolean =
        active.mediaTitle == currentTitle &&
            (active.status == PlaybackStatus.PLAYING || active.status == PlaybackStatus.PAUSED)
}

/**
 * Plays local videos on Chromecast displays as an auto-play gallery: each video plays in full,
 * then the next video loads on the same displays. After the last video the gallery starts again
 * from the first until it is stopped or another cast replaces it. Chromecast is the only
 * protocol that reports a clean finish (idleReason FINISHED), so galleries are Chromecast only.
 * All state is touched on the main thread.
 */
class VideoGalleryCastController(private val app: CastToAllApp) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /**
     * Called once on the main thread when a gallery ends; a non-null message explains a failure
     * and [stoppedCast] is true when the controller stopped the cast because of that failure.
     */
    var onEnded: ((String?, Boolean) -> Unit)? = null

    private class Session(
        val epoch: Int,
        val videos: List<GalleryVideo>,
        val media: List<CastMedia>,
        val destinations: MutableList<CastDestination>,
        var index: Int = 0,
        var loadedAt: Long = 0L,
        val seen: MutableSet<String> = HashSet(),
        val played: MutableSet<String> = HashSet(),
        val finished: MutableSet<String> = HashSet(),
    )

    private var session: Session? = null
    private var job: Job? = null
    private var epoch = 0

    /** Starts a gallery and loads the first video. Replaces any earlier gallery. */
    fun start(videos: List<GalleryVideo>, destinations: List<CastDestination>) {
        if (videos.isEmpty() || destinations.isEmpty()) return
        cancelSession()
        val startEpoch = ++epoch
        _running.value = true
        AppLog.i(
            "VideoGallery",
            "gallery requested videos=${videos.size} -> ${destinationSummary(destinations)}",
        )
        job = app.appScope.launch {
            val proxy = app.localHttpProxy.ensureStarted()
            if (proxy == null) {
                finishStart(startEpoch, app.getString(R.string.status_no_wifi_proxy))
                return@launch
            }
            if (startEpoch != epoch || session != null) return@launch
            val media = videos.map { video ->
                CastMedia(
                    url = proxy.localUrl(video.uri),
                    mimeType = video.mimeType,
                    title = video.title,
                    isHls = false,
                    isDash = false,
                )
            }
            val started = Session(
                epoch = startEpoch,
                videos = videos,
                media = media,
                destinations = destinations.toMutableList(),
            )
            session = started
            loadCurrent(started)
            app.castManager.actives.collect { actives -> onActives(started, actives) }
        }
    }

    private fun loadCurrent(session: Session) {
        session.seen.clear()
        session.played.clear()
        session.finished.clear()
        session.loadedAt = SystemClock.elapsedRealtime()
        val video = session.videos[session.index]
        AppLog.i(
            "VideoGallery",
            "gallery video ${session.index + 1}/${session.videos.size} title=${video.title.take(80)}",
        )
        app.castManager.castMany(session.destinations.toList(), session.media[session.index])
    }

    private fun onActives(session: Session, actives: List<ActiveCast>) {
        if (this.session !== session) return
        val currentMedia = session.media[session.index]
        val sinceLoad = SystemClock.elapsedRealtime() - session.loadedAt
        val iterator = session.destinations.iterator()
        while (iterator.hasNext()) {
            val destination = iterator.next()
            val key = VideoGalleryLogic.destinationKey(destination)
            val active = actives.firstOrNull { VideoGalleryLogic.matches(it, destination) }
            val state = VideoGalleryLogic.classify(
                active = active,
                currentTitle = currentMedia.title,
                everSeen = key in session.seen,
                played = key in session.played,
                sinceLoadMs = sinceLoad,
            )
            when (state) {
                GalleryCastState.FINISHED -> session.finished.add(key)
                GalleryCastState.ERROR -> {
                    AppLog.w(
                        "VideoGallery",
                        "gallery video failed index=${session.index + 1}/${session.videos.size} " +
                            "display=${destination.device.name}",
                    )
                    finishSession(
                        session,
                        message = app.getString(R.string.status_video_gallery_failed),
                        stopCast = true,
                    )
                    return
                }
                GalleryCastState.GONE, GalleryCastState.REPLACED -> {
                    iterator.remove()
                    session.seen.remove(key)
                    session.played.remove(key)
                    session.finished.remove(key)
                    AppLog.i("VideoGallery", "gallery display removed: ${destination.device.name}")
                }
                GalleryCastState.WAITING -> {
                    if (active != null && VideoGalleryLogic.isCurrentPlaying(active, currentMedia.title)) {
                        session.seen.add(key)
                        if (VideoGalleryLogic.countsAsPlayed(active, currentMedia.title)) {
                            session.played.add(key)
                        }
                    }
                }
            }
        }
        if (session.destinations.isEmpty()) {
            finishSession(session, message = null, stopCast = false)
            return
        }
        if (session.destinations.all { VideoGalleryLogic.destinationKey(it) in session.finished }) {
            session.index = (session.index + 1) % session.videos.size
            loadCurrent(session)
        }
    }

    private fun finishStart(startEpoch: Int, message: String) {
        if (startEpoch != epoch) return
        epoch++
        job = null
        _running.value = false
        AppLog.i("VideoGallery", "gallery stopped ($message)")
        onEnded?.invoke(message, false)
    }

    private fun finishSession(session: Session, message: String?, stopCast: Boolean) {
        if (this.session !== session) return
        this.session = null
        epoch++
        job?.cancel()
        job = null
        _running.value = false
        AppLog.i("VideoGallery", "gallery stopped" + (message?.let { " ($it)" } ?: ""))
        onEnded?.invoke(message, stopCast)
        if (stopCast) app.castManager.stop()
    }

    private fun cancelSession() {
        val had = session != null || _running.value
        session = null
        epoch++
        job?.cancel()
        job = null
        _running.value = false
        if (had) AppLog.i("VideoGallery", "gallery stopped")
    }

    private fun destinationSummary(targets: List<CastDestination>): String {
        if (targets.size == 1) return "${targets.first().device.name} (${targets.first().protocol.label})"
        val names = targets.take(3).joinToString(", ") { it.device.name }
        val more = if (targets.size > 3) " +${targets.size - 3} more" else ""
        return "${targets.size} displays: $names$more"
    }
}
