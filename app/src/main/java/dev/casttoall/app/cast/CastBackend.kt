package dev.casttoall.app.cast

import kotlinx.coroutines.flow.StateFlow

/** Common surface over Google Cast, AirPlay 2, and DLNA/UPnP backends. */
interface CastBackend {
    val protocol: CastProtocol
    val state: StateFlow<CastBackendState>

    /** Starts discovery; the backend updates its own state flow while scanning. */
    fun startDiscovery()

    /** Stops discovery (the cast session, if any, stays alive). */
    fun stopDiscovery()

    /** Starts casting [media] on [device], replacing any previous cast of this backend. */
    fun cast(device: CastDevice, media: CastMedia)

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun stop()

    /** AirPlay PIN/password answer. Ignored by other protocols. */
    fun submitSecret(value: String) {}

    fun release() {}
}
