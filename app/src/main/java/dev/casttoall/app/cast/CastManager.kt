package dev.casttoall.app.cast

import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DiscoveryUiState(
    val devices: List<CastDevice> = emptyList(),
    val scanning: Boolean = false,
    val scanComplete: Boolean = false,
    val notes: List<String> = emptyList(),
)

/**
 * Coordinates the cast backends and exposes unified device, discovery, and active-cast state.
 * Chromecast casting uses the direct CASTV2 pool and DLNA supports several renderers at once, so
 * one cast action can target multiple displays. AirPlay stays one display at a time.
 */
class CastManager(private val app: CastToAllApp) {
    private val googleBackend = GoogleCastBackend(app)
    private val airPlayBackend = AirPlayBackend(app)
    private val dlnaBackend = DlnaBackend(app)
    private val castV2Discovery = CastV2Discovery(app)
    private val castV2Pool = CastV2Pool(app, castV2Discovery)
    private val backends: List<CastBackend> = listOf(googleBackend, airPlayBackend, dlnaBackend)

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

    /** Latest cast error from a backend or direct connection that is not actively casting. */
    val errors: StateFlow<String?> = combine(
        googleBackend.state,
        airPlayBackend.state,
        dlnaBackend.errors,
        castV2Pool.error,
    ) { google, airplay, dlna, castv2 ->
        google.error?.takeIf { google.activeDevice == null && it.isNotBlank() }
            ?: airplay.error?.takeIf { airplay.activeDevice == null && it.isNotBlank() }
            ?: dlna?.takeIf { it.isNotBlank() }
            ?: castv2?.takeIf { it.isNotBlank() }
    }.stateIn(app.appScope, SharingStarted.Eagerly, null)

    /** Every active cast across AirPlay, DLNA, and direct Chromecast connections. */
    val actives: StateFlow<List<ActiveCast>> = combine(
        googleBackend.state,
        airPlayBackend.state,
        dlnaBackend.actives,
        castV2Pool.actives,
    ) { google, airplay, dlna, castv2 ->
        val single = listOfNotNull(
            google.toActiveCast(CastProtocol.GOOGLE_CAST),
            airplay.toActiveCast(CastProtocol.AIRPLAY),
        )
        single + dlna + castv2
    }.stateIn(app.appScope, SharingStarted.Eagerly, emptyList())

    /** First active cast (secret prompt / compatibility for single-display flows). */
    val active: StateFlow<ActiveCast?> = actives
        .map { it.firstOrNull() }
        .stateIn(app.appScope, SharingStarted.Eagerly, null)

    private var keepAliveKey: String? = null

    init {
        // Foreground notification with Stop for the protocols that do not have a media3 session.
        app.appScope.launch {
            actives.collect { casts ->
                val nonAirplay = casts.filter { it.protocol != CastProtocol.AIRPLAY }
                if (nonAirplay.isNotEmpty()) {
                    val key = nonAirplay.joinToString("|") {
                        "${it.protocol}:${it.device.id}:${it.mediaTitle.orEmpty()}"
                    }
                    if (key != keepAliveKey) {
                        keepAliveKey = key
                        val label = if (casts.size == 1) casts.first().device.name else "${casts.size} displays"
                        CastKeepAliveService.start(
                            app,
                            label,
                            casts.firstNotNullOfOrNull { it.mediaTitle },
                        )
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
        castV2Discovery.start()
    }

    fun stopDiscovery() {
        backends.forEach { it.stopDiscovery() }
        castV2Discovery.stop()
    }

    /** Restarts scanning for every protocol and mDNS (Check this network > Scan again). */
    fun rescan() {
        AppLog.i("Cast", "rescan discovery")
        backends.forEach { it.stopDiscovery() }
        castV2Discovery.stop()
        backends.forEach { it.startDiscovery() }
        castV2Discovery.start()
    }

    /** Single-display cast (screen share and compatibility); stops other protocols first. */
    fun cast(protocol: CastProtocol, device: CastDevice, media: CastMedia) {
        AppLog.i(
            "Cast",
            "cast requested protocol=$protocol device=${device.name} mime=${media.mimeType} " +
                "hls=${media.isHls} dash=${media.isDash} url=${AppLog.safeUrl(media.url)}",
        )
        when (protocol) {
            CastProtocol.GOOGLE_CAST -> {
                stopOtherProtocols(keep = CastProtocol.GOOGLE_CAST)
                castV2Pool.castMany(listOf(device), media)
            }
            CastProtocol.AIRPLAY -> {
                stopOtherProtocols(keep = CastProtocol.AIRPLAY)
                airPlayBackend.cast(device, media)
            }
            CastProtocol.DLNA -> {
                stopOtherProtocols(keep = CastProtocol.DLNA)
                dlnaBackend.castMany(listOf(device), media)
            }
        }
    }

    /**
     * Casts [media] to all [destinations] at once. Existing casts not in the list stop; casts to
     * the listed displays are updated in place (page slides reuse the open connections).
     */
    fun castMany(destinations: List<CastDestination>, media: CastMedia) {
        if (destinations.isEmpty()) return
        val google = destinations.filter { it.protocol == CastProtocol.GOOGLE_CAST }
            .map { it.device }.distinctBy { it.id }
        val airplay = destinations.filter { it.protocol == CastProtocol.AIRPLAY }
            .map { it.device }.distinctBy { it.id }
        val dlna = destinations.filter { it.protocol == CastProtocol.DLNA }
            .map { it.device }.distinctBy { it.id }
        AppLog.i(
            "Cast",
            "cast requested displays=${destinations.size} google=${google.size} " +
                "airplay=${airplay.size} dlna=${dlna.size} mime=${media.mimeType} " +
                "url=${AppLog.safeUrl(media.url)}",
        )
        if (airplay.size > 1) {
            AppLog.w("Cast", "AirPlay supports one display at a time; using ${airplay.first().name}")
        }
        if (google.isEmpty()) {
            castV2Pool.stopAll()
        } else {
            castV2Pool.castMany(google, media)
        }
        if (airplay.isEmpty()) {
            if (airPlayBackend.state.value.activeDevice != null) airPlayBackend.stop()
        } else {
            airPlayBackend.cast(airplay.first(), media)
        }
        if (dlna.isEmpty()) {
            if (dlnaBackend.actives.value.isNotEmpty()) dlnaBackend.stopAll()
        } else {
            dlnaBackend.castMany(dlna, media)
        }
    }

    /**
     * Casts a different [CastMedia] to each destination (per-display test images). Existing casts
     * not listed stop; existing connections to listed displays stay open and load the new media.
     */
    fun castManyDistinct(entries: List<Pair<CastDestination, CastMedia>>) {
        if (entries.isEmpty()) return
        val unique = entries.distinctBy {
            "${it.first.protocol.name}:${it.first.device.id.ifBlank { it.first.device.name }}"
        }
        val google = unique
            .filter { it.first.protocol == CastProtocol.GOOGLE_CAST }
            .map { it.first.device to it.second }
        val airplay = unique
            .filter { it.first.protocol == CastProtocol.AIRPLAY }
            .map { it.first.device to it.second }
        val dlna = unique
            .filter { it.first.protocol == CastProtocol.DLNA }
            .map { it.first.device to it.second }
        val mime = unique.first().second.mimeType
        AppLog.i(
            "Cast",
            "cast requested displays=${unique.size} google=${google.size} airplay=${airplay.size} " +
                "dlna=${dlna.size} mime=$mime perDisplay=true",
        )
        if (airplay.size > 1) {
            AppLog.w("Cast", "AirPlay supports one display at a time; using ${airplay.first().first.name}")
        }
        if (google.isEmpty()) {
            castV2Pool.stopAll()
        } else {
            castV2Pool.castManyMedia(google)
        }
        if (airplay.isEmpty()) {
            if (airPlayBackend.state.value.activeDevice != null) airPlayBackend.stop()
        } else {
            airPlayBackend.cast(airplay.first().first, airplay.first().second)
        }
        if (dlna.isEmpty()) {
            if (dlnaBackend.actives.value.isNotEmpty()) dlnaBackend.stopAll()
        } else {
            dlnaBackend.castManyMedia(dlna)
        }
    }

    private fun stopOtherProtocols(keep: CastProtocol) {
        if (keep != CastProtocol.GOOGLE_CAST) {
            if (castV2Pool.actives.value.isNotEmpty()) castV2Pool.stopAll()
        }
        if (keep != CastProtocol.AIRPLAY) {
            if (airPlayBackend.state.value.activeDevice != null) airPlayBackend.stop()
        }
        if (keep != CastProtocol.DLNA) {
            if (dlnaBackend.actives.value.isNotEmpty()) dlnaBackend.stopAll()
        }
    }

    fun togglePlayPause() {
        val current = actives.value
        if (current.isEmpty()) return
        val anyPlaying = current.any { it.status == PlaybackStatus.PLAYING }
        val airplayActive = current.any { it.protocol == CastProtocol.AIRPLAY }
        if (anyPlaying) {
            if (airplayActive) airPlayBackend.pause()
            dlnaBackend.pause()
            castV2Pool.pauseAll()
        } else {
            if (airplayActive) airPlayBackend.play()
            dlnaBackend.play()
            castV2Pool.playAll()
        }
    }

    fun stop() {
        if (castV2Pool.actives.value.isNotEmpty()) castV2Pool.stopAll()
        if (airPlayBackend.state.value.activeDevice != null) airPlayBackend.stop()
        if (dlnaBackend.actives.value.isNotEmpty()) dlnaBackend.stopAll()
    }

    /** Stops only the given displays, leaving other casts running. */
    fun stopDevices(destinations: List<CastDestination>) {
        if (destinations.isEmpty()) return
        val google = destinations
            .filter { it.protocol == CastProtocol.GOOGLE_CAST }
            .map { it.device }
            .distinctBy { it.id.ifBlank { it.name } }
        if (google.isNotEmpty()) castV2Pool.stopDevices(google)
        val dlna = destinations
            .filter { it.protocol == CastProtocol.DLNA }
            .map { it.device }
            .distinctBy { it.id }
        if (dlna.isNotEmpty()) dlnaBackend.stopDevices(dlna)
        val activeAirplay = airPlayBackend.state.value.activeDevice
        if (activeAirplay != null && destinations.any {
                it.protocol == CastProtocol.AIRPLAY &&
                    CastDeviceActivity.sameDevice(it.device, activeAirplay)
            }
        ) {
            airPlayBackend.stop()
        }
    }

    /**
     * Closes our connections to [destinations] without sending STOP so loaded images stay on
     * screen while the phone leaves the network. Chromecast and DLNA support this; AirPlay
     * connections stay open because disconnecting AirPlay stops its playback.
     * Returns true when every destination was detached.
     */
    fun detach(destinations: List<CastDestination>): Boolean {
        val google = destinations.filter { it.protocol == CastProtocol.GOOGLE_CAST }
            .map { it.device }.distinctBy { it.id }
        if (google.isNotEmpty()) castV2Pool.detach(google)
        if (destinations.any { it.protocol == CastProtocol.DLNA }) dlnaBackend.detachAll()
        val airplay = destinations.any { it.protocol == CastProtocol.AIRPLAY }
        if (airplay) {
            AppLog.w("Cast", "send-and-disconnect: AirPlay not supported; connection kept")
        }
        return !airplay
    }

    /** Resolves the current mDNS host and port for a Chromecast guard connection. */
    suspend fun findCastV2(device: CastDevice): CastV2Discovery.Found? = castV2Discovery.find(device)

    /** One DLNA guard check: stops playback, or keeps the blocked image active when set. */
    suspend fun guardDlnaDevice(device: CastDevice, blockMedia: CastMedia?): DlnaGuardResult =
        dlnaBackend.guardOnce(device, blockMedia)

    /** Read-only audit of what each discovered display is showing. */
    suspend fun auditDevices(devices: List<CastDevice>): List<DisplayAuditSnapshot> =
        coroutineScope {
            devices.map { device ->
                async(Dispatchers.IO) { auditDevice(device) }
            }.awaitAll()
        }

    private suspend fun auditDevice(device: CastDevice): DisplayAuditSnapshot =
        when (device.protocol) {
            CastProtocol.GOOGLE_CAST -> {
                val found = castV2Discovery.find(device)
                if (found == null) {
                    DisplayAuditSnapshot(
                        device = device,
                        ok = false,
                        state = "error",
                        error = app.getString(
                            R.string.error_cast_not_on_network,
                            device.name,
                        ),
                    )
                } else {
                    castV2AuditSnapshot(app, device, found.host, found.port)()
                }
            }
            CastProtocol.DLNA -> {
                val result = dlnaBackend.inspectDevice(device)
                if (!result.ok) {
                    DisplayAuditSnapshot(
                        device = device,
                        ok = false,
                        state = "error",
                        error = result.error
                            ?: app.getString(R.string.error_display_no_response),
                    )
                } else {
                    val state = when (result.transportState) {
                        "PLAYING" -> "playing"
                        "PAUSED_PLAYBACK", "PAUSED" -> "paused"
                        "TRANSITIONING" -> "loading"
                        else -> "idle"
                    }
                    DisplayAuditSnapshot(
                        device = device,
                        ok = true,
                        state = state,
                        title = AuditFormat.cleanText(result.title),
                        contentType = AuditFormat.cleanText(result.mimeType, 80),
                        url = AuditFormat.safeUrl(result.uri),
                        note = if (result.mediaInfoAvailable) {
                            null
                        } else {
                            app.getString(R.string.audit_media_unavailable)
                        },
                        playableUrl = result.uri?.trim()?.takeIf { AuditFormat.isHttpUrl(it) },
                    )
                }
            }
            CastProtocol.AIRPLAY -> {
                val active = actives.value.firstOrNull { activeCast ->
                    activeCast.protocol == CastProtocol.AIRPLAY &&
                        ((device.id.isNotBlank() && activeCast.device.id == device.id) ||
                            activeCast.device.name == device.name)
                }
                if (active == null) {
                    DisplayAuditSnapshot(
                        device = device,
                        ok = true,
                        state = "unknown",
                        note = app.getString(R.string.audit_airplay_unknown),
                    )
                } else {
                    DisplayAuditSnapshot(
                        device = device,
                        ok = active.status != PlaybackStatus.ERROR,
                        state = when (active.status) {
                            PlaybackStatus.PLAYING -> "playing"
                            PlaybackStatus.PAUSED -> "paused"
                            PlaybackStatus.CONNECTING, PlaybackStatus.LOADING -> "loading"
                            PlaybackStatus.ERROR -> "error"
                            PlaybackStatus.IDLE -> "idle"
                        },
                        title = AuditFormat.cleanText(active.mediaTitle),
                        note = app.getString(R.string.audit_airplay_active),
                        error = active.error,
                    )
                }
            }
        }

    /**
     * One-shot stop or block pass over [destinations]. Used to clear displays when the user turns
     * off the cast guard service; it is not the persistent guard itself.
     */
    suspend fun stopOrBlockAll(
        destinations: List<CastDestination>,
        blockMedia: CastMedia?,
    ): List<DisplayStopResult> = coroutineScope {
        destinations
            .distinctBy { "${it.protocol.name}:${it.device.id.ifBlank { it.device.name }}" }
            .map { destination ->
                async(Dispatchers.IO) {
                    when (destination.protocol) {
                        CastProtocol.GOOGLE_CAST -> {
                            val found = castV2Discovery.find(destination.device)
                            if (found == null) {
                                DisplayStopResult(
                                    destination,
                                    ok = false,
                                    hadActiveCast = false,
                                    blocked = false,
                                    error = app.getString(
                                        R.string.error_cast_not_on_network,
                                        destination.device.name,
                                    ),
                                )
                            } else {
                                val outcome = CastV2KillSwitch.run(
                                    app,
                                    found.host,
                                    found.port,
                                    blockMedia,
                                )
                                DisplayStopResult(
                                    destination,
                                    ok = outcome.ok,
                                    hadActiveCast = outcome.hadActiveCast,
                                    blocked = outcome.blocked,
                                    error = outcome.error,
                                )
                            }
                        }
                        CastProtocol.DLNA -> {
                            val outcome = dlnaBackend.stopOrBlockDevice(destination.device, blockMedia)
                            DisplayStopResult(
                                destination,
                                ok = outcome.ok,
                                hadActiveCast = outcome.hadActiveCast,
                                blocked = outcome.blocked,
                                error = outcome.error,
                            )
                        }
                        CastProtocol.AIRPLAY -> DisplayStopResult(
                            destination,
                            ok = false,
                            hadActiveCast = false,
                            blocked = false,
                            error = app.getString(R.string.error_kill_airplay_unsupported),
                        )
                    }
                }
            }
            .awaitAll()
    }

    fun seekTo(positionMs: Long) {
        val current = actives.value
        if (current.any { it.protocol == CastProtocol.AIRPLAY }) airPlayBackend.seekTo(positionMs)
        if (current.any { it.protocol == CastProtocol.DLNA }) dlnaBackend.seekTo(positionMs)
        if (current.any { it.protocol == CastProtocol.GOOGLE_CAST }) castV2Pool.seekAll(positionMs)
    }

    fun submitSecret(value: String) {
        if (airPlayBackend.state.value.activeDevice != null) airPlayBackend.submitSecret(value)
    }

    fun release() {
        castV2Pool.release()
        castV2Discovery.release()
        backends.forEach { it.release() }
    }
}
