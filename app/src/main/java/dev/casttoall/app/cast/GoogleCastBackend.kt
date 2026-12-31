package dev.casttoall.app.cast

import android.content.Context
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.framework.CastContext
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Finds Chromecast / Google TV routes with the Cast SDK's MediaRouter. Casting itself uses the
 * direct CASTV2 pool ([CastV2Pool]) because the Cast SDK allows only one Cast session per app.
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

    private val routeSelector: MediaRouteSelector? = castContext?.mergedSelector
    private val mediaRouter: MediaRouter? = if (castContext != null) MediaRouter.getInstance(appContext) else null
    private var discoveryRegistered = false

    private val routeCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
    }

    override fun startDiscovery() {
        val router = mediaRouter
        val selector = routeSelector
        if (router == null || selector == null) return
        if (!discoveryRegistered) {
            router.addCallback(
                selector,
                routeCallback,
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY,
            )
            discoveryRegistered = true
        }
        _state.update { it.copy(scanning = true, discoveryNote = null) }
        refreshRoutes()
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
            .filter {
                it.matchesSelector(selector) && !it.isDefault && it.id != "DEFAULT_ROUTE" && it.isEnabled
            }
            .map { route ->
                val detail = route.description?.takeIf { it.isNotBlank() } ?: "Google Cast"
                CastDevice(
                    id = route.id,
                    name = route.name,
                    detail = detail,
                    protocol = CastProtocol.GOOGLE_CAST,
                )
            }
        _state.update { it.copy(devices = devices, scanComplete = true) }
    }

    override fun cast(device: CastDevice, media: CastMedia) {
        // Chromecast media is loaded through CastV2Pool; this is only a safety net.
        _state.update {
            it.copy(status = PlaybackStatus.ERROR, error = appContext.getString(R.string.error_cast_generic))
        }
    }

    override fun play() = Unit
    override fun pause() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun stop() = Unit

    override fun release() {
        stopDiscovery()
    }
}
