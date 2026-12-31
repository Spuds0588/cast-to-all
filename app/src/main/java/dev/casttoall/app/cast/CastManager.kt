package dev.casttoall.app.cast

import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DiscoveryUiState(
    val devices: List<CastDevice> = emptyList(),
    val scanning: Boolean = false,
    val scanComplete: Boolean = false,
    val notes: List<String> = emptyList(),
)

/** Coordinates the three cast backends and exposes unified device, discovery, and active-cast state. */
class CastManager(private val app: CastToAllApp) {
    private val googleBackend = GoogleCastBackend(app)
    private val airPlayBackend = AirPlayBackend(app)
    private val dlnaBackend = DlnaBackend(app)
    private val backends: List<CastBackend> = listOf(googleBackend, airPlayBackend, dlnaBackend)

    val googleCastBackend: GoogleCastBackend get() = googleBackend
    private val backendsByProtocol: Map<CastProtocol, CastBackend> = backends.associateBy { it.protocol }

    val devices: StateFlow<List<CastDevice>> = combine(backends.map { it.state }) { states ->
        states.flatMap { it.devices }
            .sortedWith(compareBy<CastDevice> { it.protocol.ordinal }.thenBy { it.name.lowercase() })
    }.stateIn(app.appScope, SharingStarted.Eagerly, emptyList())

    private val scanning: StateFlow<Boolean> = combine(backends.map { it.state }) { states ->
        states.any { it.scanning }
    }.stateIn(app.appScope, SharingStarted.Eagerly, false)

    private val scanComplete: StateFlow<Boolean> = combine(backends.map { it.state }) { states ->
        states.all { it.scanComplete }
    }.stateIn(app.appScope, SharingStarted.Eagerly, false)

    private val discoveryNotes: StateFlow<List<String>> = combine(backends.map { it.state }) { states ->
        states.mapNotNull { it.discoveryNote?.takeIf { note -> note.isNotBlank() } }.distinct()
    }.stateIn(app.appScope, SharingStarted.Eagerly, emptyList())

    val discovery: StateFlow<DiscoveryUiState> =
        combine(devices, scanning, scanComplete, discoveryNotes) { devs, isScanning, complete, notes ->
            DiscoveryUiState(devs, isScanning, complete, notes)
        }.stateIn(app.appScope, SharingStarted.Eagerly, DiscoveryUiState())

    /** Latest cast error from a backend that is not actively casting (connect failures, etc.). */
    val errors: StateFlow<String?> = combine(backends.map { it.state }) { states ->
        states.firstNotNullOfOrNull { state ->
            state.error?.takeIf { state.activeDevice == null && it.isNotBlank() }
        }
    }.stateIn(app.appScope, SharingStarted.Eagerly, null)

    val active: StateFlow<ActiveCast?> = combine(backends.map { it.state }) { states ->
        val index = states.indexOfFirst { it.activeDevice != null }
        if (index < 0) return@combine null
        val backend = backends[index]
        val state = states[index]
        val device = state.activeDevice ?: return@combine null
        ActiveCast(
            protocol = backend.protocol,
            device = device,
            status = state.status,
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            mediaTitle = state.mediaTitle,
            prompt = state.prompt,
            error = state.error,
        )
    }.stateIn(app.appScope, SharingStarted.Eagerly, null)

    private var keepAliveKey: String? = null

    init {
        // Foreground notification with Stop for the protocols that do not have a media3 session.
        app.appScope.launch {
            active.collect { cast ->
                if (cast != null && cast.protocol != CastProtocol.AIRPLAY) {
                    val key = "${cast.protocol}:${cast.device.id}:${cast.mediaTitle.orEmpty()}"
                    if (key != keepAliveKey) {
                        keepAliveKey = key
                        CastKeepAliveService.start(app, cast.device.name, cast.mediaTitle)
                    }
                } else if (keepAliveKey != null) {
                    keepAliveKey = null
                    CastKeepAliveService.stop(app)
                }
            }
        }
    }

    fun startDiscovery() {
        AppLog.i("Cast", "start discovery")
        backends.forEach { it.startDiscovery() }
    }

    fun stopDiscovery() {
        backends.forEach { it.stopDiscovery() }
    }

    /** Restarts scanning for every protocol (Check this network > Scan again). */
    fun rescan() {
        AppLog.i("Cast", "rescan discovery")
        backends.forEach { it.stopDiscovery() }
        backends.forEach { it.startDiscovery() }
    }

    fun cast(protocol: CastProtocol, device: CastDevice, media: CastMedia) {
        AppLog.i(
            "Cast",
            "cast requested protocol=$protocol device=${device.name} mime=${media.mimeType} " +
                "hls=${media.isHls} dash=${media.isDash} url=${AppLog.safeUrl(media.url)}",
        )
        for (backend in backends) {
            if (backend.protocol != protocol && backend.state.value.activeDevice != null) {
                AppLog.i("Cast", "stopping active ${backend.protocol} cast before switching to $protocol")
                backend.stop()
            }
        }
        val target = backendsByProtocol[protocol]
        if (target == null) {
            AppLog.w("Cast", "no backend for $protocol")
            return
        }
        target.cast(device, media)
    }

    private fun activeBackend(): CastBackend? = backends.firstOrNull { it.state.value.activeDevice != null }

    fun togglePlayPause() {
        val backend = activeBackend() ?: return
        if (backend.state.value.status == PlaybackStatus.PLAYING) backend.pause() else backend.play()
    }

    fun stop() {
        val backend = activeBackend()
        if (backend != null) {
            backend.stop()
        } else {
            backends.forEach { if (it.state.value.activeDevice != null) it.stop() }
        }
    }

    fun seekTo(positionMs: Long) {
        activeBackend()?.seekTo(positionMs)
    }

    fun submitSecret(value: String) {
        activeBackend()?.submitSecret(value)
    }

    fun release() {
        backends.forEach { it.release() }
    }
}
