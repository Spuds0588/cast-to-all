package dev.casttoall.app.cast

import android.content.Context
import android.net.wifi.WifiManager
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import dev.casttoall.app.util.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * DLNA/UPnP fallback: pure-Kotlin SSDP discovery (M-SEARCH) + device description fetch +
 * SOAP AVTransport control. Each selected renderer gets its own session and poll loop, so several
 * DLNA displays can play at once.
 */
class DlnaBackend(context: Context) : CastBackend {
    override val protocol: CastProtocol = CastProtocol.DLNA
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(CastBackendState())
    override val state: StateFlow<CastBackendState> = _state.asStateFlow()

    private val _actives = MutableStateFlow<List<ActiveCast>>(emptyList())
    val actives: StateFlow<List<ActiveCast>> = _actives.asStateFlow()

    private val _errors = MutableStateFlow<String?>(null)
    val errors: StateFlow<String?> = _errors.asStateFlow()

    private val http = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .build()

    private data class Renderer(val device: CastDevice, val controlUrl: String)

    private class DlnaSession(
        val key: String,
        val renderer: Renderer,
        val mediaTitle: String,
    ) {
        @Volatile var status: PlaybackStatus = PlaybackStatus.CONNECTING
        @Volatile var positionMs: Long? = null
        @Volatile var durationMs: Long? = null
        @Volatile var error: String? = null
        @Volatile var pollJob: Job? = null
    }

    private val renderers = Collections.synchronizedMap(LinkedHashMap<String, Renderer>())
    private val sessionLock = Any()
    private val sessions = LinkedHashMap<String, DlnaSession>()
    private val castMutex = Mutex()
    private var discoveryJob: Job? = null
    private var ssdpSocket: DatagramSocket? = null

    override fun startDiscovery() {
        if (discoveryJob?.isActive == true) return
        _state.update { it.copy(scanning = true, scanComplete = false, discoveryNote = null) }
        discoveryJob = scope.launch {
            while (isActive) {
                try {
                    scanOnce()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("DLNA", "scan failed: ${e.javaClass.simpleName}: ${e.message}")
                }
                _state.update { it.copy(scanComplete = true) }
                delay(SCAN_INTERVAL_MS)
            }
        }
    }

    override fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        runCatching { ssdpSocket?.close() }
        ssdpSocket = null
        _state.update { it.copy(scanning = false) }
    }

    private suspend fun scanOnce() {
        if (NetworkUtils.localIpv4Address() == null) {
            AppLog.w("DLNA", "no Wi-Fi/Ethernet IPv4 address; skipping SSDP")
            return
        }
        val lock = acquireMulticastLock()
        val locations = LinkedHashMap<String, SsdpResponse>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                reuseAddress = true
                soTimeout = SSDP_POLL_MS
            }
            ssdpSocket = socket
            val group = InetAddress.getByName(SSDP_ADDRESS)
            for (target in listOf(SEARCH_MEDIA_RENDERER, SEARCH_SONOS_ZONEPLAYER, "ssdp:all")) {
                val message = mSearch(target).toByteArray(Charsets.UTF_8)
                runCatching { socket.send(DatagramPacket(message, message.size, group, SSDP_PORT)) }
            }
            val deadline = System.currentTimeMillis() + SSDP_WAIT_MS
            val buffer = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val parsed = SsdpResponseParser.parse(text) ?: continue
                locations.putIfAbsent(parsed.location, parsed)
            }
            AppLog.i("DLNA", "SSDP scan saw ${locations.size} location(s)")
            resolveLocations(locations.keys.toList())
        } finally {
            runCatching { socket?.close() }
            if (ssdpSocket === socket) ssdpSocket = null
            releaseMulticastLock(lock)
        }
    }

    private suspend fun resolveLocations(locations: List<String>) {
        coroutineScope {
            locations.take(MAX_LOCATIONS).map { location ->
                async {
                    val info = fetchDeviceInfo(location) ?: return@async
                    val id = info.udn ?: location
                    val detail = if (info.isSonos) {
                        listOfNotNull("Sonos", info.modelName).distinct().joinToString(" · ")
                    } else {
                        listOfNotNull(info.modelName, "DLNA").distinct().joinToString(" · ")
                    }
                    val device = CastDevice(
                        id = id,
                        name = info.friendlyName,
                        detail = detail,
                        protocol = CastProtocol.DLNA,
                    )
                    renderers[id] = Renderer(device, info.controlUrl)
                    val modelLabel = if (info.isSonos) {
                        listOfNotNull("Sonos", info.modelName).joinToString(" ")
                    } else {
                        info.modelName ?: "unknown model"
                    }
                    AppLog.i(
                        "DLNA",
                        "renderer found: ${info.friendlyName} ($modelLabel) " +
                            "control=${AppLog.safeUrl(info.controlUrl)}",
                    )
                }
            }.awaitAll()
        }
        val devices = synchronized(renderers) {
            renderers.values.map { it.device }.sortedBy { it.name.lowercase(Locale.US) }
        }
        _state.update { it.copy(devices = devices, scanComplete = true) }
    }

    private fun fetchDeviceInfo(location: String): DlnaDeviceInfo? {
        return try {
            val request = Request.Builder()
                .url(location)
                .header("User-Agent", "CastToAll/1.0 UPnP/1.1")
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                DlnaXmlParser.parseDeviceDescription(body, response.request.url.toString())
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun cast(device: CastDevice, media: CastMedia) {
        castMany(listOf(device), media)
    }

    /** Starts or updates a session for each renderer in [devices] and stops sessions not listed. */
    fun castMany(devices: List<CastDevice>, media: CastMedia) {
        castManyMedia(devices.map { it to media })
    }

    /** Starts or updates each renderer session with its own media and stops sessions not listed. */
    fun castManyMedia(entries: List<Pair<CastDevice, CastMedia>>) {
        val targets = LinkedHashMap<String, Pair<CastDevice, CastMedia>>()
        for ((device, media) in entries) targets.putIfAbsent(device.id, device to media)
        if (targets.isEmpty()) return
        _errors.value = null
        scope.launch {
            castMutex.withLock {
                val removed = ArrayList<DlnaSession>()
                val started = ArrayList<Pair<DlnaSession, CastMedia>>()
                synchronized(sessionLock) {
                    val keys = targets.keys
                    val iterator = sessions.entries.iterator()
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        if (entry.key !in keys) {
                            entry.value.pollJob?.cancel()
                            removed.add(entry.value)
                            iterator.remove()
                        }
                    }
                    for ((id, target) in targets) {
                        val (device, media) = target
                        val renderer = renderers[id]
                        if (renderer == null) {
                            AppLog.w("DLNA", "renderer ${device.name} is not in the discovered list")
                            continue
                        }
                        sessions[id]?.pollJob?.cancel()
                        val session = DlnaSession(id, renderer, media.title)
                        sessions[id] = session
                        started.add(session to media)
                    }
                    publishLocked()
                }
                for (old in removed) {
                    AppLog.i("DLNA", "stop removed ${old.renderer.device.name}")
                    scope.launch { soap(old.renderer.controlUrl, "Stop", DlnaSoap.stop()) }
                }
                for ((session, media) in started) startSession(session, media)
            }
        }
    }

    private fun startSession(session: DlnaSession, media: CastMedia) {
        val renderer = session.renderer
        session.pollJob = scope.launch {
            AppLog.i(
                "DLNA",
                "cast to ${renderer.device.name} mime=${media.mimeType} url=${AppLog.safeUrl(media.url)}",
            )
            val setResult = soap(
                renderer.controlUrl,
                "SetAVTransportURI",
                DlnaSoap.setAvTransportUri(media.url, media.title, media.mimeType, media.artworkUrl),
            )
            if (setResult == null) {
                failSession(session, appContext.getString(R.string.error_receiver_unreachable))
                return@launch
            }
            if (!isCurrent(session)) return@launch
            val playResult = soap(renderer.controlUrl, "Play", DlnaSoap.play())
            if (playResult == null) {
                failSession(session, appContext.getString(R.string.error_receiver_unreachable))
                return@launch
            }
            if (!isCurrent(session)) return@launch
            AppLog.i("DLNA", "playback started on ${renderer.device.name}")
            mutateSession(session) {
                it.status = PlaybackStatus.PLAYING
                it.error = null
            }
            var failures = 0
            while (isActive && isCurrent(session)) {
                val infoXml = soap(renderer.controlUrl, "GetTransportInfo", DlnaSoap.getTransportInfo())
                if (!isCurrent(session)) return@launch
                if (infoXml == null) {
                    failures++
                    if (failures >= MAX_POLL_FAILURES) {
                        AppLog.w("DLNA", "lost connection to ${renderer.device.name}")
                        failSession(session, appContext.getString(R.string.error_lost_connection))
                        return@launch
                    }
                } else {
                    failures = 0
                    val transport = DlnaSoapParser.transportState(infoXml)
                    val status = when (transport) {
                        "PLAYING" -> PlaybackStatus.PLAYING
                        "PAUSED_PLAYBACK", "PAUSED" -> PlaybackStatus.PAUSED
                        "TRANSITIONING" -> PlaybackStatus.LOADING
                        "STOPPED", "NO_MEDIA_PRESENT" -> PlaybackStatus.IDLE
                        else -> null
                    }
                    val posXml = soap(renderer.controlUrl, "GetPositionInfo", DlnaSoap.getPositionInfo())
                    val position = DlnaSoapParser.position(posXml)
                    if (!isCurrent(session)) return@launch
                    mutateSession(session) { current ->
                        if (current.status != PlaybackStatus.ERROR) {
                            current.status = status ?: current.status
                        }
                        position.positionMs?.takeIf { it >= 0 }?.let { current.positionMs = it }
                        position.durationMs?.takeIf { it > 0 }?.let { current.durationMs = it }
                    }
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    override fun play() = sendCommand("Play", DlnaSoap.play(), PlaybackStatus.PLAYING)

    override fun pause() = sendCommand("Pause", DlnaSoap.pause(), PlaybackStatus.PAUSED)

    override fun seekTo(positionMs: Long) = sendCommand("Seek", DlnaSoap.seek(positionMs), null)

    private fun sendCommand(action: String, body: String, optimistic: PlaybackStatus?) {
        val targets = synchronized(sessionLock) { sessions.values.toList() }
        for (session in targets) {
            scope.launch {
                val result = soap(session.renderer.controlUrl, action, body)
                if (result == null) {
                    failSession(session, appContext.getString(R.string.error_receiver_unreachable))
                } else if (optimistic != null) {
                    mutateSession(session) {
                        if (it.status != PlaybackStatus.ERROR) it.status = optimistic
                    }
                }
            }
        }
    }

    /** Read-only transport and media check for the display audit log. */
    suspend fun inspectDevice(device: CastDevice): DlnaInspectResult =
        withContext(Dispatchers.IO) {
            val renderer = synchronized(renderers) { renderers[device.id] }
                ?: return@withContext DlnaInspectResult(
                    ok = false,
                    error = appContext.getString(R.string.error_cast_not_on_network, device.name),
                )
            val info = soap(renderer.controlUrl, "GetTransportInfo", DlnaSoap.getTransportInfo())
            val transport = DlnaSoapParser.transportState(info)
                ?: return@withContext DlnaInspectResult(
                    ok = false,
                    error = appContext.getString(R.string.error_display_no_response),
                )
            val mediaInfo = soap(renderer.controlUrl, "GetMediaInfo", DlnaSoap.getMediaInfo())
            DlnaInspectResult(
                ok = true,
                transportState = transport,
                title = DlnaSoapParser.mediaTitle(mediaInfo),
                uri = DlnaSoapParser.mediaUri(mediaInfo),
                mimeType = DlnaSoapParser.mimeType(mediaInfo),
                mediaInfoAvailable = mediaInfo != null,
            )
        }

    /**
     * One guard check for a DLNA renderer: stops active playback (STOP mode) or keeps the
     * blocked image playing and replaces other content (BLOCK mode when [blockMedia] is set).
     */
    suspend fun guardOnce(device: CastDevice, blockMedia: CastMedia?): DlnaGuardResult =
        withContext(Dispatchers.IO) {
            val renderer = synchronized(renderers) { renderers[device.id] }
                ?: return@withContext DlnaGuardResult(
                    ok = false,
                    changed = false,
                    error = appContext.getString(R.string.error_cast_not_on_network, device.name),
                )
            val info = soap(renderer.controlUrl, "GetTransportInfo", DlnaSoap.getTransportInfo())
            val transport = DlnaSoapParser.transportState(info)
                ?: return@withContext DlnaGuardResult(
                    ok = false,
                    changed = false,
                    error = appContext.getString(R.string.error_display_no_response),
                )
            val active = transport != "STOPPED" && transport != "NO_MEDIA_PRESENT"
            if (blockMedia == null) {
                if (!active) return@withContext DlnaGuardResult(true, false)
                return@withContext if (soap(renderer.controlUrl, "Stop", DlnaSoap.stop()) != null) {
                    DlnaGuardResult(true, true)
                } else {
                    DlnaGuardResult(
                        false,
                        false,
                        error = appContext.getString(R.string.error_display_no_response),
                    )
                }
            }
            val mediaInfo = soap(renderer.controlUrl, "GetMediaInfo", DlnaSoap.getMediaInfo())
                ?: return@withContext DlnaGuardResult(
                    false,
                    false,
                    error = appContext.getString(R.string.error_display_no_response),
                )
            val currentUri = DlnaSoapParser.mediaUri(mediaInfo)
            if (active && currentUri == null) {
                return@withContext DlnaGuardResult(
                    false,
                    false,
                    error = appContext.getString(R.string.error_display_block_failed),
                )
            }
            if (active && currentUri == blockMedia.url) return@withContext DlnaGuardResult(true, false)
            val changed = active || !currentUri.isNullOrBlank()
            if (active && soap(renderer.controlUrl, "Stop", DlnaSoap.stop()) == null) {
                return@withContext DlnaGuardResult(
                    false,
                    changed,
                    error = appContext.getString(R.string.error_display_no_response),
                )
            }
            val set = soap(
                renderer.controlUrl,
                "SetAVTransportURI",
                DlnaSoap.setAvTransportUri(blockMedia.url, blockMedia.title, blockMedia.mimeType),
            )
            if (set == null) {
                return@withContext DlnaGuardResult(
                    false,
                    changed,
                    error = appContext.getString(R.string.error_display_block_failed),
                )
            }
            val play = soap(renderer.controlUrl, "Play", DlnaSoap.play())
            return@withContext if (play != null) {
                DlnaGuardResult(true, changed)
            } else {
                DlnaGuardResult(
                    false,
                    changed,
                    error = appContext.getString(R.string.error_display_block_failed),
                )
            }
        }

    /** One-shot stop or blocked-image override for a discovered DLNA renderer (kill switch). */
    suspend fun stopOrBlockDevice(device: CastDevice, blockMedia: CastMedia?): DlnaStopResult {
        val renderer = synchronized(renderers) { renderers[device.id] }
            ?: return DlnaStopResult(
                false,
                false,
                false,
                appContext.getString(R.string.error_cast_not_on_network, device.name),
            )
        val info = soap(renderer.controlUrl, "GetTransportInfo", DlnaSoap.getTransportInfo())
        val transport = DlnaSoapParser.transportState(info)
        val hadActive = transport != null && transport != "STOPPED" && transport != "NO_MEDIA_PRESENT"
        val stopped = soap(renderer.controlUrl, "Stop", DlnaSoap.stop()) != null
        if (blockMedia == null) {
            return if (stopped) {
                DlnaStopResult(true, hadActive, false, null)
            } else {
                DlnaStopResult(false, hadActive, false, appContext.getString(R.string.error_display_no_response))
            }
        }
        val set = soap(
            renderer.controlUrl,
            "SetAVTransportURI",
            DlnaSoap.setAvTransportUri(blockMedia.url, blockMedia.title, blockMedia.mimeType),
        )
        if (set == null) {
            return DlnaStopResult(false, hadActive, false, appContext.getString(R.string.error_display_block_failed))
        }
        val play = soap(renderer.controlUrl, "Play", DlnaSoap.play())
        return if (play != null) {
            DlnaStopResult(true, hadActive, true, null)
        } else {
            DlnaStopResult(false, hadActive, false, appContext.getString(R.string.error_display_block_failed))
        }
    }

    /** Drops session tracking and stops polling without sending Stop (send and disconnect). */
    fun detachAll() {
        scope.launch {
            castMutex.withLock {
                val removed: List<DlnaSession>
                synchronized(sessionLock) {
                    removed = sessions.values.toList()
                    sessions.clear()
                    publishLocked()
                }
                if (removed.isNotEmpty()) {
                    AppLog.i("DLNA", "detach (${removed.size}) without stop")
                }
                for (session in removed) session.pollJob?.cancel()
                _errors.value = null
            }
        }
    }

    override fun stop() {
        stopAll()
    }

    fun stopDevices(devices: List<CastDevice>) {
        val keys = devices.map { it.id }.toSet()
        if (keys.isEmpty()) return
        scope.launch {
            castMutex.withLock {
                val removed: List<DlnaSession>
                synchronized(sessionLock) {
                    val iterator = sessions.entries.iterator()
                    val list = ArrayList<DlnaSession>()
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        if (entry.key in keys) {
                            entry.value.pollJob?.cancel()
                            list.add(entry.value)
                            iterator.remove()
                        }
                    }
                    removed = list
                    publishLocked()
                }
                if (removed.isNotEmpty()) {
                    AppLog.i("DLNA", "stop devices (${removed.size})")
                }
                for (session in removed) {
                    scope.launch { soap(session.renderer.controlUrl, "Stop", DlnaSoap.stop()) }
                }
                _errors.value = null
            }
        }
    }

    fun stopAll() {
        scope.launch {
            castMutex.withLock {
                val removed: List<DlnaSession>
                synchronized(sessionLock) {
                    removed = sessions.values.toList()
                    sessions.clear()
                    publishLocked()
                }
                if (removed.isNotEmpty()) {
                    AppLog.i("DLNA", "stop casting (${removed.size})")
                }
                for (session in removed) {
                    session.pollJob?.cancel()
                    scope.launch { soap(session.renderer.controlUrl, "Stop", DlnaSoap.stop()) }
                }
                _errors.value = null
            }
        }
    }

    override fun release() {
        stopDiscovery()
        synchronized(sessionLock) {
            sessions.values.forEach { it.pollJob?.cancel() }
            sessions.clear()
            publishLocked()
        }
        http.dispatcher.cancelAll()
    }

    private fun mutateSession(session: DlnaSession, block: (DlnaSession) -> Unit) {
        synchronized(sessionLock) {
            if (sessions[session.key] !== session) return
            block(session)
            publishLocked()
        }
    }

    private fun failSession(session: DlnaSession, message: String) {
        mutateSession(session) {
            it.status = PlaybackStatus.ERROR
            it.error = message
        }
        _errors.value = message
    }

    private fun isCurrent(session: DlnaSession): Boolean =
        synchronized(sessionLock) { sessions[session.key] === session }

    private fun publishLocked() {
        _actives.value = sessions.values.map { session ->
            ActiveCast(
                protocol = CastProtocol.DLNA,
                device = session.renderer.device,
                status = session.status,
                positionMs = session.positionMs,
                durationMs = session.durationMs,
                mediaTitle = session.mediaTitle,
                prompt = null,
                error = session.error,
            )
        }
    }

    private fun soap(controlUrl: String, action: String, body: String): String? {
        return try {
            val request = Request.Builder()
                .url(controlUrl)
                .header("SOAPACTION", DlnaSoap.soapAction(action))
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .header("User-Agent", "CastToAll/1.0 UPnP/1.1")
                .post(body.toRequestBody(XML_MEDIA_TYPE))
                .build()
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    AppLog.w("DLNA", "SOAP $action failed: HTTP ${response.code}")
                    null
                } else {
                    text
                }
            }
        } catch (e: Exception) {
            AppLog.w("DLNA", "SOAP $action error: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? {
        return try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("CastToAllDLNA")
            lock?.setReferenceCounted(false)
            lock?.acquire()
            lock
        } catch (e: Exception) {
            AppLog.w("DLNA", "multicast lock unavailable: ${e.message}")
            null
        }
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    private fun mSearch(searchTarget: String): String =
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 2\r\n" +
            "ST: $searchTarget\r\n" +
            "USER-AGENT: Android/1.0 UPnP/1.1 CastToAll/1.0\r\n\r\n"

    companion object {
        private const val SSDP_ADDRESS = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val SEARCH_MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
        private const val SEARCH_SONOS_ZONEPLAYER = "urn:schemas-upnp-org:device:ZonePlayer:1"
        private const val SSDP_WAIT_MS = 3200L
        private const val SSDP_POLL_MS = 300
        private const val SCAN_INTERVAL_MS = 7000L
        private const val POLL_INTERVAL_MS = 1000L
        private const val MAX_LOCATIONS = 24
        private const val MAX_POLL_FAILURES = 3
        private val XML_MEDIA_TYPE = "text/xml; charset=utf-8".toMediaType()
    }
}

data class DlnaStopResult(
    val ok: Boolean,
    val hadActiveCast: Boolean,
    val blocked: Boolean,
    val error: String?,
)

data class DlnaGuardResult(
    val ok: Boolean,
    val changed: Boolean,
    val error: String? = null,
)

data class DlnaInspectResult(
    val ok: Boolean,
    val transportState: String? = null,
    val title: String? = null,
    val uri: String? = null,
    val mimeType: String? = null,
    val mediaInfoAvailable: Boolean = false,
    val error: String? = null,
)
