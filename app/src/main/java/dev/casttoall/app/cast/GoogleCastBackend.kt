package dev.casttoall.app.cast

import android.content.Context
import android.net.Uri
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastDevice as GmsCastDevice
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Google Cast (Chromecast / Google TV) via the Cast SDK Default Media Receiver.
 * Routes come from [MediaRouter] with the Cast merged selector; picking a route triggers a
 * [CastSession], and the pending media loads through [RemoteMediaClient].
 */
class GoogleCastBackend(context: Context) : CastBackend {
    override val protocol: CastProtocol = CastProtocol.GOOGLE_CAST
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(CastBackendState())
    override val state: StateFlow<CastBackendState> = _state.asStateFlow()

    private val castContext: CastContext? = try {
        CastContext.getSharedInstance(appContext)
    } catch (e: Exception) {
        AppLog.w("Cast", "Google Cast unavailable: ${e.javaClass.simpleName}: ${e.message}")
        _state.update {
            it.copy(
                discoveryNote = appContext.getString(R.string.sheet_google_unavailable),
                scanComplete = true,
            )
        }
        null
    }

    val routeSelector: MediaRouteSelector? = castContext?.mergedSelector
    private val mediaRouter: MediaRouter? = if (castContext != null) MediaRouter.getInstance(appContext) else null
    private var discoveryRegistered = false
    private var pendingMedia: CastMedia? = null
    private var currentRemote: RemoteMediaClient? = null

    private val progressListener = RemoteMediaClient.ProgressListener { progressMs, durationMs ->
        _state.update { s ->
            if (s.activeDevice == null) {
                s
            } else {
                s.copy(
                    positionMs = progressMs.takeIf { it >= 0 },
                    durationMs = durationMs.takeIf { it > 0 } ?: s.durationMs,
                )
            }
        }
        val status = currentRemote?.mediaStatus ?: return@ProgressListener
        AppLog.d(
            "Cast",
            "progress pos=$progressMs rate=${status.playbackRate} state=${status.playerState} " +
                "liveEnd=${status.liveSeekableRange?.endTime ?: -1}",
        )
    }

    private val remoteCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = updateFromMediaStatus()
        override fun onQueueStatusUpdated() = updateFromMediaStatus()
    }

    private val routeCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            AppLog.i("Cast", "session starting")
            _state.update { it.copy(status = PlaybackStatus.CONNECTING, error = null) }
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) = onConnected(session)

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = onConnected(session)

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            AppLog.w("Cast", "session start failed code=$error")
            pendingMedia = null
            _state.update {
                it.copy(
                    activeDevice = null,
                    status = PlaybackStatus.ERROR,
                    error = appContext.getString(R.string.error_cast_generic) + " ($error)",
                )
            }
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            AppLog.w("Cast", "session resume failed code=$error")
            pendingMedia = null
            _state.update {
                it.copy(
                    activeDevice = null,
                    status = PlaybackStatus.ERROR,
                    error = appContext.getString(R.string.error_cast_generic) + " ($error)",
                )
            }
        }

        override fun onSessionEnding(session: CastSession) {
            AppLog.i("Cast", "session ending")
        }

        override fun onSessionEnded(session: CastSession, error: Int) {
            AppLog.i("Cast", "session ended error=$error")
            detachRemote()
            // Keep pendingMedia: a route switch ends the old session before starting the new one.
            _state.update {
                it.copy(
                    activeDevice = null,
                    status = if (it.status == PlaybackStatus.ERROR) it.status else PlaybackStatus.IDLE,
                    positionMs = null,
                    durationMs = null,
                    mediaTitle = null,
                    prompt = null,
                )
            }
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {
            AppLog.i("Cast", "session resuming")
        }

        override fun onSessionSuspended(session: CastSession, reason: Int) {
            AppLog.w("Cast", "session suspended reason=$reason")
        }
    }

    init {
        val ctx = castContext
        if (ctx != null) {
            runCatching {
                ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            }.onFailure { AppLog.w("Cast", "could not listen for Cast sessions: ${it.message}") }
        }
    }

    override fun startDiscovery() {
        val router = mediaRouter
        val selector = routeSelector
        val ctx = castContext
        if (router == null || selector == null || ctx == null) return
        if (!discoveryRegistered) {
            router.addCallback(selector, routeCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
            discoveryRegistered = true
        }
        _state.update { it.copy(scanning = true, discoveryNote = null) }
        refreshRoutes()
        val current = ctx.sessionManager.currentCastSession
        if (current != null && current.isConnected && _state.value.activeDevice == null) {
            onConnected(current)
        }
        _state.update { it.copy(scanning = false, scanComplete = true) }
    }

    override fun stopDiscovery() {
        val router = mediaRouter ?: return
        if (discoveryRegistered) {
            runCatching { router.removeCallback(routeCallback) }
            discoveryRegistered = false
        }
        _state.update { it.copy(scanning = false) }
    }

    private fun refreshRoutes() {
        val router = mediaRouter ?: return
        val selector = routeSelector ?: return
        val devices = router.routes
            .filter { it.matchesSelector(selector) && !it.isDefault && it.id != "DEFAULT_ROUTE" && it.isEnabled }
            .map { route ->
                val detail = route.description?.takeIf { it.isNotBlank() } ?: "Google Cast"
                CastDevice(id = route.id, name = route.name, detail = detail, protocol = CastProtocol.GOOGLE_CAST)
            }
        _state.update { it.copy(devices = devices, scanComplete = true) }
    }

    private fun onConnected(session: CastSession) {
        val gmsDevice: GmsCastDevice? = session.castDevice
        val name = gmsDevice?.friendlyName ?: "Chromecast"
        val detail = listOfNotNull(gmsDevice?.modelName, "Chromecast").distinct().joinToString(" · ")
        val device = CastDevice(
            id = gmsDevice?.deviceId ?: name,
            name = name,
            detail = detail,
            protocol = CastProtocol.GOOGLE_CAST,
        )
        AppLog.i("Cast", "connected to $name (${gmsDevice?.modelName ?: "unknown model"})")
        _state.update { it.copy(activeDevice = device, status = PlaybackStatus.CONNECTING, error = null) }
        attachRemote(session.remoteMediaClient)
        val media = pendingMedia
        pendingMedia = null
        if (media != null) {
            loadMedia(media)
        } else {
            updateFromMediaStatus()
            _state.update { if (it.status == PlaybackStatus.CONNECTING) it.copy(status = PlaybackStatus.IDLE) else it }
        }
    }

    private fun attachRemote(remote: RemoteMediaClient?) {
        detachRemote()
        currentRemote = remote ?: return
        remote.registerCallback(remoteCallback)
        remote.addProgressListener(progressListener, PROGRESS_INTERVAL_MS)
    }

    private fun detachRemote() {
        val remote = currentRemote ?: return
        currentRemote = null
        runCatching { remote.unregisterCallback(remoteCallback) }
        runCatching { remote.removeProgressListener(progressListener) }
    }

    private fun updateFromMediaStatus() {
        val remote = currentRemote ?: return
        val status = remote.mediaStatus ?: return
        val liveRange = status.liveSeekableRange
        val live = if (liveRange != null) "${liveRange.startTime}..${liveRange.endTime}" else "none"
        AppLog.d(
            "Cast",
            "media status state=${status.playerState} idle=${status.idleReason} pos=${remote.approximateStreamPosition} " +
                "dur=${remote.streamDuration} rate=${status.playbackRate} live=$live",
        )
        val playback = when (status.playerState) {
            MediaStatus.PLAYER_STATE_PLAYING -> PlaybackStatus.PLAYING
            MediaStatus.PLAYER_STATE_PAUSED -> PlaybackStatus.PAUSED
            MediaStatus.PLAYER_STATE_BUFFERING, MediaStatus.PLAYER_STATE_LOADING -> PlaybackStatus.LOADING
            else -> PlaybackStatus.IDLE
        }
        val position = remote.approximateStreamPosition.takeIf { it >= 0 }
        val duration = remote.streamDuration.takeIf { it > 0 }
        _state.update { s ->
            if (s.activeDevice == null) {
                s
            } else {
                s.copy(
                    status = playback,
                    positionMs = position ?: s.positionMs,
                    durationMs = duration ?: s.durationMs,
                )
            }
        }
    }

    private fun loadMedia(media: CastMedia) {
        val remote = currentRemote
        if (remote == null) {
            AppLog.w("Cast", "no remote media client to load media")
            _state.update { it.copy(status = PlaybackStatus.ERROR, error = appContext.getString(R.string.error_cast_generic)) }
            return
        }
        val info = try {
            val builder = MediaInfo.Builder(media.url)
                .setContentType(media.mimeType)
                // Still images are neither buffered nor live: the Default Media Receiver
                // shows them with stream type NONE and no title overlay.
                .setStreamType(if (media.isImage) MediaInfo.STREAM_TYPE_NONE else MediaInfo.STREAM_TYPE_BUFFERED)
            if (!media.isImage) {
                val metadata = MediaMetadata().apply {
                    putString(MediaMetadata.KEY_TITLE, media.title)
                    // Audio and HLS casts get the generated black square with the white audio icon.
                    // Video HLS still plays fullscreen; the receiver ignores artwork for video.
                    media.artworkUrl?.let { addImage(WebImage(Uri.parse(it))) }
                }
                builder.setMetadata(metadata)
            }
            builder.build()
        } catch (e: Exception) {
            AppLog.e("Cast", "invalid media info", e)
            _state.update { it.copy(status = PlaybackStatus.ERROR, error = e.message ?: "Invalid media") }
            return
        }
        val requestData = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .build()
        AppLog.i("Cast", "load media mime=${media.mimeType} image=${media.isImage} audio=${media.isAudio} hls=${media.isHls} url=${AppLog.safeUrl(media.url)}")
        _state.update {
            it.copy(
                mediaTitle = media.title,
                status = PlaybackStatus.LOADING,
                error = null,
                positionMs = null,
                durationMs = null,
            )
        }
        remote.load(requestData).setResultCallback { result ->
            val status = result.status
            if (status.isSuccess) {
                AppLog.i("Cast", "load accepted by receiver")
                updateFromMediaStatus()
            } else {
                AppLog.w("Cast", "load failed code=${status.statusCode}")
                _state.update {
                    it.copy(status = PlaybackStatus.ERROR, error = "Cast load failed (${status.statusCode})")
                }
            }
        }
    }

    override fun cast(device: CastDevice, media: CastMedia) {
        val ctx = castContext
        val router = mediaRouter
        if (ctx == null || router == null) {
            _state.update { it.copy(status = PlaybackStatus.ERROR, error = appContext.getString(R.string.error_cast_no_play_services)) }
            return
        }
        val sessionManager = ctx.sessionManager
        val current = sessionManager.currentCastSession
        if (current != null && current.isConnected) {
            val activeName = _state.value.activeDevice?.name ?: current.castDevice?.friendlyName
            if (device.name == activeName) {
                AppLog.i("Cast", "reusing connected session for ${device.name}")
                pendingMedia = null
                loadMedia(media)
                return
            }
        }
        val route = router.routes.firstOrNull { it.id == device.id }
        if (route == null) {
            AppLog.w("Cast", "route not found for ${device.name}")
            _state.update { it.copy(status = PlaybackStatus.ERROR, error = appContext.getString(R.string.error_cast_no_route)) }
            return
        }
        AppLog.i("Cast", "selecting route ${device.name}; waiting for a session to load media")
        pendingMedia = media
        _state.update {
            it.copy(
                status = PlaybackStatus.CONNECTING,
                error = null,
                mediaTitle = media.title,
                positionMs = null,
                durationMs = null,
            )
        }
        router.selectRoute(route)
    }

    override fun play() {
        currentRemote?.play()
    }

    override fun pause() {
        currentRemote?.pause()
    }

    override fun seekTo(positionMs: Long) {
        val remote = currentRemote ?: return
        remote.seek(positionMs.coerceAtLeast(0))
    }

    override fun stop() {
        AppLog.i("Cast", "stop casting")
        pendingMedia = null
        detachRemote()
        val ctx = castContext
        if (ctx != null) {
            runCatching { ctx.sessionManager.endCurrentSession(true) }
        }
        _state.update {
            it.copy(
                activeDevice = null,
                status = PlaybackStatus.IDLE,
                positionMs = null,
                durationMs = null,
                mediaTitle = null,
                prompt = null,
            )
        }
    }

    override fun release() {
        stopDiscovery()
        detachRemote()
        castContext?.sessionManager?.let { manager ->
            runCatching { manager.removeSessionManagerListener(sessionListener, CastSession::class.java) }
        }
    }

    companion object {
        private const val PROGRESS_INTERVAL_MS = 1000L
    }
}
