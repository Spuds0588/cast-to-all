package dev.casttoall.app.cast

import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * Holds one direct CASTV2 connection per selected Chromecast so the same media can play on many
 * displays at once. The Cast SDK allows only one Cast session per app, so Chromecast casting goes
 * through this pool instead; the Cast SDK is still used to list routes.
 */
class CastV2Pool(
    private val app: CastToAllApp,
    private val discovery: CastV2Discovery,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val castMutex = Mutex()
    private val lock = Any()
    private val sessions = LinkedHashMap<String, Session>()

    private val _actives = MutableStateFlow<List<ActiveCast>>(emptyList())
    val actives: StateFlow<List<ActiveCast>> = _actives.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private class Session(
        val key: String,
        val device: CastDevice,
        @Volatile var mediaTitle: String?,
        @Volatile var active: ActiveCast,
        @Volatile var pendingMedia: CastMedia? = null,
        @Volatile var client: CastV2Client? = null,
    )

    /** Loads [media] on each device, keeps existing connections, and stops connections not in the list. */
    fun castMany(devices: List<CastDevice>, media: CastMedia) {
        castManyMedia(devices.map { it to media })
    }

    /** Loads each device's own media, keeps existing connections, and stops connections not listed. */
    fun castManyMedia(entries: List<Pair<CastDevice, CastMedia>>) {
        val targets = LinkedHashMap<String, Pair<CastDevice, CastMedia>>()
        for ((device, media) in entries) targets.putIfAbsent(keyOf(device), device to media)
        if (targets.isEmpty()) return
        _error.value = null
        scope.launch {
            castMutex.withLock {
                val keys = targets.keys
                val removed = ArrayList<Session>()
                val existing = ArrayList<Pair<Session, CastMedia>>()
                val fresh = ArrayList<Pair<CastDevice, CastMedia>>()
                synchronized(lock) {
                    val iterator = sessions.entries.iterator()
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        val isTarget = entry.key in keys
                        val failed = entry.value.active.status == PlaybackStatus.ERROR
                        if (!isTarget || failed) {
                            removed.add(entry.value)
                            iterator.remove()
                        }
                    }
                    for ((key, target) in targets) {
                        val (device, media) = target
                        val session = sessions[key]
                        if (session == null) {
                            fresh.add(device to media)
                        } else {
                            session.mediaTitle = media.title
                            session.pendingMedia = media
                            session.active = session.active.copy(
                                status = PlaybackStatus.LOADING,
                                mediaTitle = media.title,
                                error = null,
                                finished = false,
                            )
                            existing.add(session to media)
                        }
                    }
                    publishLocked()
                }
                for (session in removed) {
                    AppLog.i("Cast", "castv2 stop removed ${session.device.name}")
                    val client = session.client
                    session.client = null
                    client?.stopAndClose()
                }
                for ((session, media) in existing) {
                    val client = session.client
                    if (client != null) {
                        synchronized(lock) { session.pendingMedia = null }
                        client.load(media)
                    }
                }
                for ((device, media) in fresh) startSession(device, media)
            }
        }
    }

    private fun startSession(device: CastDevice, media: CastMedia) {
        val key = keyOf(device)
        val session = Session(
            key = key,
            device = device,
            mediaTitle = media.title,
            active = ActiveCast(
                protocol = CastProtocol.GOOGLE_CAST,
                device = device,
                status = PlaybackStatus.CONNECTING,
                positionMs = null,
                durationMs = null,
                mediaTitle = media.title,
                prompt = null,
                error = null,
            ),
            pendingMedia = media,
        )
        synchronized(lock) {
            sessions[key] = session
            publishLocked()
        }
        scope.launch {
            val found = discovery.find(device)
            if (found == null) {
                val message = app.getString(R.string.error_cast_not_on_network, device.name)
                AppLog.w("CastV2", "no mDNS address for ${device.name}")
                synchronized(lock) {
                    if (sessions[key] === session) {
                        session.active = session.active.copy(
                            status = PlaybackStatus.ERROR,
                            error = message,
                        )
                        publishLocked()
                    }
                }
                _error.value = message
                return@launch
            }
            val client = CastV2Client(app, found.host, found.port) { state ->
                onClientState(key, session, state)
            }
            val startMedia: CastMedia
            synchronized(lock) {
                if (sessions[key] !== session) {
                    client.close()
                    return@launch
                }
                session.client = client
                startMedia = session.pendingMedia ?: media
                session.pendingMedia = null
            }
            AppLog.i("Cast", "castv2 connect ${device.name} at ${found.host}:${found.port}")
            client.start(startMedia)
        }
    }

    private fun onClientState(key: String, session: Session, state: CastV2Client.CastV2State) {
        var ended = false
        var toClose: CastV2Client? = null
        var previous: PlaybackStatus? = null
        synchronized(lock) {
            if (sessions[key] !== session) return
            val old = session.active
            previous = old.status
            session.active = old.copy(
                status = state.status,
                positionMs = state.positionMs ?: old.positionMs,
                durationMs = state.durationMs ?: old.durationMs,
                error = state.error,
                finished = state.finished,
            )
            if (state.ended) {
                ended = true
                toClose = session.client
                session.client = null
                sessions.remove(key)
            }
            publishLocked()
        }
        if (state.status == PlaybackStatus.ERROR && state.error != null) {
            _error.value = state.error
        }
        if (state.status == PlaybackStatus.PLAYING || state.status == PlaybackStatus.PAUSED) {
            if (_error.value != null) _error.value = null
            if (state.status != previous) {
                AppLog.i("Cast", "castv2 ${session.device.name} status=${state.status}")
            }
        }
        if (ended) {
            AppLog.i("Cast", "castv2 receiver closed ${session.device.name}")
            toClose?.close()
        }
    }

    fun playAll() {
        val list = synchronized(lock) { sessions.values.toList() }
        list.forEach { it.client?.play() }
    }

    fun pauseAll() {
        val list = synchronized(lock) { sessions.values.toList() }
        list.forEach { it.client?.pause() }
    }

    fun seekAll(positionMs: Long) {
        val list = synchronized(lock) { sessions.values.toList() }
        list.forEach { it.client?.seekTo(positionMs) }
    }

    fun stopAll() {
        scope.launch {
            castMutex.withLock {
                val removed: List<Session>
                synchronized(lock) {
                    removed = sessions.values.toList()
                    sessions.clear()
                    publishLocked()
                }
                if (removed.isNotEmpty()) {
                    AppLog.i("Cast", "castv2 stop all (${removed.size})")
                }
                for (session in removed) {
                    val client = session.client
                    session.client = null
                    client?.stopAndClose()
                }
                _error.value = null
            }
        }
    }

    fun stopDevices(devices: List<CastDevice>) {
        val keys = devices.map { keyOf(it) }.toSet()
        if (keys.isEmpty()) return
        scope.launch {
            castMutex.withLock {
                val removed: List<Session>
                synchronized(lock) {
                    val iterator = sessions.entries.iterator()
                    val list = ArrayList<Session>()
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        if (entry.key in keys) {
                            list.add(entry.value)
                            iterator.remove()
                        }
                    }
                    removed = list
                    publishLocked()
                }
                if (removed.isNotEmpty()) {
                    AppLog.i("Cast", "castv2 stop devices (${removed.size})")
                }
                for (session in removed) {
                    val client = session.client
                    session.client = null
                    client?.stopAndClose()
                }
                _error.value = null
            }
        }
    }

    /**
     * Closes connections to [devices] without sending STOP, so receivers keep showing the loaded
     * image after the phone stops maintaining the session (send and disconnect).
     */
    fun detach(devices: List<CastDevice>) {
        val keys = devices.map { keyOf(it) }.toSet()
        if (keys.isEmpty()) return
        scope.launch {
            castMutex.withLock {
                val removed: List<Session>
                synchronized(lock) {
                    val iterator = sessions.entries.iterator()
                    val list = ArrayList<Session>()
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        if (entry.key in keys) {
                            list.add(entry.value)
                            iterator.remove()
                        }
                    }
                    removed = list
                    publishLocked()
                }
                if (removed.isNotEmpty()) {
                    AppLog.i("Cast", "castv2 detach (${removed.size}) without stop")
                }
                for (session in removed) {
                    val client = session.client
                    session.client = null
                    client?.close()
                }
            }
        }
    }

    fun release() {
        stopAll()
    }

    private fun publishLocked() {
        _actives.value = sessions.values.map { it.active }
    }

    private fun keyOf(device: CastDevice): String =
        (device.id.ifBlank { device.name }).lowercase(Locale.US)
}
