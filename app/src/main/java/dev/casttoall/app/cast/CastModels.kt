package dev.casttoall.app.cast

enum class CastProtocol(val label: String) {
    GOOGLE_CAST("Chromecast"),
    AIRPLAY("AirPlay"),
    DLNA("DLNA"),
}

data class CastDevice(
    val id: String,
    val name: String,
    val detail: String,
    val protocol: CastProtocol,
)

/** One chosen cast location (protocol + device), used for multi-display casts and image sends. */
data class CastDestination(
    val protocol: CastProtocol,
    val device: CastDevice,
)

enum class PlaybackStatus {
    IDLE,
    CONNECTING,
    LOADING,
    PLAYING,
    PAUSED,
    ERROR,
}

enum class SecretKind {
    PIN,
    PASSWORD,
}

data class SecretPrompt(
    val kind: SecretKind,
    val deviceName: String,
    val rejected: Int,
)

/** Media handed to a receiver: already resolved to a URL the receiver can fetch. */
data class CastMedia(
    val url: String,
    val mimeType: String,
    val title: String,
    val isHls: Boolean,
    val isDash: Boolean,
    /** Artwork URL (audio casts): proxy-served logo or the headphones artwork. */
    val artworkUrl: String? = null,
    /** Stored source artwork id (favicon/social logo) served at /<token>/art/<id>. */
    val artworkId: String? = null,
    /** Still image (page-cast slide): the receiver loads it with stream type NONE. */
    val isImage: Boolean = false,
) {
    val isAudio: Boolean get() = mimeType.startsWith("audio/", ignoreCase = true)
}

data class CastBackendState(
    val devices: List<CastDevice> = emptyList(),
    val scanning: Boolean = false,
    val scanComplete: Boolean = false,
    val discoveryNote: String? = null,
    val activeDevice: CastDevice? = null,
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val positionMs: Long? = null,
    val durationMs: Long? = null,
    val mediaTitle: String? = null,
    val prompt: SecretPrompt? = null,
    val error: String? = null,
)

/** Maps a backend's single active cast state into the unified [ActiveCast] model. */
fun CastBackendState.toActiveCast(protocol: CastProtocol): ActiveCast? {
    val device = activeDevice ?: return null
    return ActiveCast(
        protocol = protocol,
        device = device,
        status = status,
        positionMs = positionMs,
        durationMs = durationMs,
        mediaTitle = mediaTitle,
        prompt = prompt,
        error = error,
    )
}

/** One active cast across all protocols, for the now-playing panel. */
data class ActiveCast(
    val protocol: CastProtocol,
    val device: CastDevice,
    val status: PlaybackStatus,
    val positionMs: Long?,
    val durationMs: Long?,
    val mediaTitle: String?,
    val prompt: SecretPrompt?,
    val error: String?,
    /** Chromecast reported that the current video played to the end (idleReason FINISHED). */
    val finished: Boolean = false,
)

/** Pure helpers that decide whether a network display has an active cast. */
object CastDeviceActivity {
    private val ACTIVE_AUDIT_STATES = setOf("playing", "paused", "loading", "buffering", "app")

    fun sameDevice(a: CastDevice, b: CastDevice): Boolean =
        (a.id.isNotBlank() && a.id == b.id) || a.name == b.name

    fun activeCast(device: CastDevice, actives: List<ActiveCast>): ActiveCast? =
        actives.firstOrNull { it.protocol == device.protocol && sameDevice(it.device, device) }

    fun isActive(cast: ActiveCast?): Boolean =
        cast != null && cast.status != PlaybackStatus.IDLE && cast.status != PlaybackStatus.ERROR

    fun snapshotShowsCast(snapshot: DisplayAuditSnapshot?): Boolean =
        snapshot != null && snapshot.ok && snapshot.state in ACTIVE_AUDIT_STATES

    fun isCasting(
        device: CastDevice,
        actives: List<ActiveCast>,
        snapshot: DisplayAuditSnapshot?,
    ): Boolean = isActive(activeCast(device, actives)) || snapshotShowsCast(snapshot)
}

/** Outcome of a one-shot stop or blocked-image command sent to one display. */
data class DisplayStopResult(
    val destination: CastDestination,
    val ok: Boolean,
    val hadActiveCast: Boolean,
    val blocked: Boolean,
    val error: String? = null,
)
