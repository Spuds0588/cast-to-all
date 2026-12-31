package dev.casttoall.app.cast

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import dev.casttoall.app.util.AudioArtwork
import io.github.aivanyuk.airkast.AirkastException
import io.github.aivanyuk.airkast.Receiver
import io.github.aivanyuk.airkast.Secret
import io.github.aivanyuk.airkast.media3.AirkastPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * AirPlay 2 casting through airkast 0.6.0. The [AirkastPlayer] is the process-wide singleton
 * owned by [CastToAllApp]; this backend drives it and mirrors its state.
 */
class AirPlayBackend(private val app: CastToAllApp) : CastBackend {
    override val protocol: CastProtocol = CastProtocol.AIRPLAY
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(CastBackendState())
    override val state: StateFlow<CastBackendState> = _state.asStateFlow()

    private val discovery = app.receiverDiscovery
    private val player: AirkastPlayer = app.airkastPlayer
    private val receivers = LinkedHashMap<String, Receiver>()
    private var discoveryJob: Job? = null
    private var pollJob: Job? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) = updatePlayback()
            override fun onIsPlayingChanged(isPlaying: Boolean) = updatePlayback()
        })
        scope.launch {
            player.connection.collect { connection -> onConnection(connection) }
        }
    }

    override fun startDiscovery() {
        if (discoveryJob?.isActive == true) return
        _state.update { it.copy(scanning = true, scanComplete = false, discoveryNote = null) }
        discoveryJob = scope.launch {
            try {
                discovery.receivers.collect { found ->
                    val supported = ArrayList<CastDevice>()
                    for (receiver in found) {
                        if (receiver.isSupported) {
                            receivers[receiver.id] = receiver
                            supported.add(deviceFor(receiver))
                        } else {
                            AppLog.d("AirPlay", "skip ${receiver.name}: ${receiver.compatibility}")
                        }
                    }
                    _state.update { it.copy(devices = supported, scanning = true, scanComplete = true) }
                }
                _state.update { it.copy(scanning = false, scanComplete = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("AirPlay", "discovery failed: ${e.javaClass.simpleName}: ${e.message}")
                _state.update {
                    it.copy(
                        scanning = false,
                        scanComplete = true,
                        discoveryNote = e.message ?: it.discoveryNote,
                    )
                }
            }
        }
    }

    override fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _state.update { it.copy(scanning = false) }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun cast(device: CastDevice, media: CastMedia) {
        if (media.isDash) {
            AppLog.w("AirPlay", "MPEG-DASH is not supported by airkast")
            _state.update {
                it.copy(
                    activeDevice = null,
                    status = PlaybackStatus.ERROR,
                    error = app.getString(R.string.error_airplay_dash),
                )
            }
            return
        }
        val receiver = receivers[device.id]
        if (receiver == null) {
            AppLog.w("AirPlay", "receiver ${device.name} is not in the discovered list")
            _state.update {
                it.copy(
                    activeDevice = null,
                    status = PlaybackStatus.ERROR,
                    error = app.getString(R.string.error_airplay_unsupported),
                )
            }
            return
        }
        AppLog.i("AirPlay", "cast to ${receiver.name} mime=${media.mimeType} url=${AppLog.safeUrl(media.url)}")
        val metadata = MediaMetadata.Builder()
            .setTitle(media.title)
            .apply {
                if (media.isAudio || media.isHls) {
                    // AirPlay now-playing artwork travels as bytes (site logo or headphones icon).
                    val art = media.artworkId?.let { app.localHttpProxy.artworkPng(it) }
                        ?: AudioArtwork.png(app)
                    setArtworkData(art)
                    media.artworkUrl?.let { setArtworkUri(it.toUri()) }
                }
            }
            .build()
        val item = MediaItem.Builder()
            .setUri(media.url)
            .setMimeType(media.mimeType)
            .setMediaId(media.title)
            .setMediaMetadata(metadata)
            .build()
        _state.update {
            it.copy(
                activeDevice = device,
                status = PlaybackStatus.LOADING,
                mediaTitle = media.title,
                positionMs = null,
                durationMs = null,
                prompt = null,
                error = null,
            )
        }
        player.setMediaItem(item)
        player.playWhenReady = true
        player.connect(receiver)
        startPolling()
    }

    override fun play() {
        player.play()
    }

    override fun pause() {
        player.pause()
    }

    override fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun stop() {
        AppLog.i("AirPlay", "disconnect player")
        player.disconnect()
    }

    override fun submitSecret(value: String) {
        AppLog.i("AirPlay", "secret submitted (len=${value.length})")
        player.enterSecret(value)
    }

    override fun release() {
        stopDiscovery()
        stopPolling()
    }

    private fun onConnection(connection: AirkastPlayer.Connection) {
        when (connection) {
            is AirkastPlayer.Connection.Idle -> {
                val failure = connection.failure
                if (failure != null) {
                    AppLog.w("AirPlay", "cast ended with failure: ${failure.javaClass.simpleName}: ${failure.message}")
                    _state.update {
                        it.copy(
                            activeDevice = null,
                            status = PlaybackStatus.ERROR,
                            prompt = null,
                            error = messageFor(failure),
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            activeDevice = null,
                            status = PlaybackStatus.IDLE,
                            prompt = null,
                            positionMs = null,
                            durationMs = null,
                            mediaTitle = null,
                        )
                    }
                }
                stopPolling()
            }

            is AirkastPlayer.Connection.Connecting -> {
                AppLog.i("AirPlay", "connecting to ${connection.receiver.name}")
                _state.update {
                    it.copy(
                        activeDevice = deviceFor(connection.receiver),
                        status = PlaybackStatus.CONNECTING,
                        prompt = null,
                        error = null,
                    )
                }
                startPolling()
            }

            is AirkastPlayer.Connection.AwaitingSecret -> {
                val kind = if (connection.secret == Secret.Pin) SecretKind.PIN else SecretKind.PASSWORD
                AppLog.i("AirPlay", "receiver asks for ${kind.name.lowercase()} (rejected=${connection.rejected})")
                _state.update {
                    it.copy(
                        activeDevice = deviceFor(connection.receiver),
                        status = PlaybackStatus.CONNECTING,
                        prompt = SecretPrompt(kind, connection.receiver.name, connection.rejected),
                        error = null,
                    )
                }
            }

            is AirkastPlayer.Connection.Connected -> {
                AppLog.i("AirPlay", "connected to ${connection.session.receiver.name}")
                _state.update {
                    it.copy(
                        activeDevice = deviceFor(connection.session.receiver),
                        status = PlaybackStatus.LOADING,
                        prompt = null,
                        error = null,
                    )
                }
                updatePlayback()
                startPolling()
            }

            is AirkastPlayer.Connection.Streaming -> Unit
        }
    }

    private fun deviceFor(receiver: Receiver): CastDevice = CastDevice(
        id = receiver.id,
        name = receiver.name,
        detail = listOfNotNull(receiver.model, "AirPlay").distinct().joinToString(" · "),
        protocol = CastProtocol.AIRPLAY,
    )

    private fun messageFor(failure: AirkastException): String = when (failure) {
        is AirkastException.Unreachable, is AirkastException.Timeout ->
            app.getString(R.string.error_receiver_unreachable)
        is AirkastException.Disconnected -> app.getString(R.string.error_lost_connection)
        else -> failure.message ?: app.getString(R.string.error_receiver_unreachable)
    }

    private fun statusFromPlayer(): PlaybackStatus = when (player.playbackState) {
        Player.STATE_READY -> if (player.isPlaying) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED
        Player.STATE_ENDED -> PlaybackStatus.IDLE
        else -> PlaybackStatus.LOADING
    }

    private fun updatePlayback() {
        val s = _state.value
        if (s.activeDevice == null) return
        if (s.status == PlaybackStatus.CONNECTING || s.status == PlaybackStatus.ERROR) return
        val position = player.currentPosition.takeIf { it >= 0 }
        val duration = player.duration.takeIf { it > 0 }
        _state.update {
            it.copy(status = statusFromPlayer(), positionMs = position, durationMs = duration)
        }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (_state.value.activeDevice != null) {
                updatePlayback()
                delay(500)
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }
}
