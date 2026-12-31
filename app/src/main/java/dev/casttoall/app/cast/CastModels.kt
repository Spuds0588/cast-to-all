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
)

/** Outcome of a one-shot stop or blocked-image command sent to one display. */
data class DisplayStopResult(
    val destination: CastDestination,
    val ok: Boolean,
    val hadActiveCast: Boolean,
    val blocked: Boolean,
    val error: String? = null,
)
