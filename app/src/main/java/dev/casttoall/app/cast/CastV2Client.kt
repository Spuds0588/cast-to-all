package dev.casttoall.app.cast

import android.annotation.SuppressLint
import android.content.Context
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Direct Google Cast (CASTV2) connection to one Chromecast on port 8009, used instead of the Cast
 * SDK session so several displays can receive the same media at the same time. Media loads on the
 * Default Media Receiver (CC1AD845), the same receiver the Cast SDK used.
 *
 * The device presents a self-signed certificate on the local network; the TLS socket trusts it and
 * completes the empty device-auth challenge that Chromecast expects before control messages.
 */
class CastV2Client(
    private val context: Context,
    private val host: String,
    private val port: Int,
    private val onState: (CastV2State) -> Unit,
) {
    data class CastV2State(
        val status: PlaybackStatus,
        val positionMs: Long? = null,
        val durationMs: Long? = null,
        val error: String? = null,
        val ended: Boolean = false,
        val finished: Boolean = false,
    )

    private data class Outgoing(
        val namespace: String,
        val destination: String,
        val payload: String = "",
        val binary: ByteArray? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val outgoing = Channel<Outgoing>(Channel.UNLIMITED)
    private val ids = AtomicInteger(0)
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var closed = false
    @Volatile private var ready = false
    @Volatile private var authDone = false
    @Volatile private var transportId: String? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var mediaSessionId: Int? = null
    @Volatile private var pendingMedia: CastMedia? = null
    @Volatile private var launchRequestedAt = 0L
    @Volatile private var launchRetries = 0
    @Volatile private var mediaError = false
    private var writerJob: Job? = null
    private var pollJob: Job? = null
    private var heartbeatJob: Job? = null
    private var timeoutJob: Job? = null

    /** Connects, launches the Default Media Receiver and loads [media]. */
    fun start(media: CastMedia) {
        if (closed) return
        pendingMedia = media
        scope.launch { runConnection() }
    }

    /** Replaces the media loaded on this display, reusing the open connection. */
    fun load(media: CastMedia) {
        if (closed) return
        mediaError = false
        mediaSessionId = null
        pendingMedia = media
        onState(CastV2State(PlaybackStatus.LOADING))
        maybeSendLoad()
    }

    fun play() = sendMediaCommand("PLAY")

    fun pause() = sendMediaCommand("PAUSE")

    fun seekTo(positionMs: Long) {
        val session = mediaSessionId ?: return
        val transport = transportId ?: return
        val payload = JSONObject().apply {
            put("type", "SEEK")
            put("requestId", nextId())
            put("mediaSessionId", session)
            put("currentTime", positionMs.coerceAtLeast(0) / 1000.0)
        }.toString()
        queue(NS_MEDIA, transport, payload)
    }

    private fun sendMediaCommand(type: String) {
        val session = mediaSessionId ?: run {
            requestMediaStatus()
            return
        }
        val transport = transportId ?: return
        val payload = JSONObject().apply {
            put("type", type)
            put("requestId", nextId())
            put("mediaSessionId", session)
        }.toString()
        queue(NS_MEDIA, transport, payload)
    }

    /** Sends STOP to the receiver and closes the socket after a short flush delay. */
    fun stopAndClose() {
        if (closed) return
        closed = true
        AppLog.i("CastV2", "stop requested $host")
        scope.launch {
            runCatching {
                val transport = transportId
                val media = mediaSessionId
                if (ready && transport != null && media != null) {
                    val stop = JSONObject().apply {
                        put("type", "STOP")
                        put("requestId", nextId())
                        put("mediaSessionId", media)
                    }.toString()
                    queue(NS_MEDIA, transport, stop)
                }
                sessionId?.let { appSession ->
                    val stopApp = JSONObject().apply {
                        put("type", "STOP")
                        put("requestId", nextId())
                        put("sessionId", appSession)
                    }.toString()
                    queue(NS_RECEIVER, RECEIVER_ID, stopApp)
                }
                delay(200)
            }
            closeInternal()
        }
    }

    /** Closes the socket without sending STOP. */
    fun close() {
        if (closed) return
        closed = true
        closeInternal()
    }

    private fun closeInternal() {
        runCatching { socket?.close() }
        socket = null
        pollJob?.cancel()
        heartbeatJob?.cancel()
        timeoutJob?.cancel()
        pollJob = null
        heartbeatJob = null
        timeoutJob = null
        runCatching { scope.cancel() }
    }

    private fun queue(namespace: String, destination: String, payload: String) {
        if (closed && writerJob == null) return
        outgoing.trySend(Outgoing(namespace, destination, payload))
    }

    private fun queueBinary(namespace: String, destination: String, binary: ByteArray) {
        if (closed && writerJob == null) return
        outgoing.trySend(Outgoing(namespace, destination, binary = binary))
    }

    private fun nextId(): Int = ids.incrementAndGet()

    private suspend fun runConnection() {
        try {
            val ssl = openSocket()
            socket = ssl
            AppLog.i("CastV2", "connected $host:$port")
            writerJob = scope.launch { writeLoop(ssl) }
            // Empty DeviceAuthMessage challenge: field 1 (length-delimited), zero bytes.
            queueBinary(NS_DEVICE_AUTH, RECEIVER_ID, byteArrayOf(0x0A, 0x00))
            timeoutJob = scope.launch {
                delay(CONNECT_TIMEOUT_MS)
                if (!closed && !ready) fail(context.getString(R.string.error_receiver_unreachable))
            }
            val input = DataInputStream(ssl.inputStream.buffered())
            while (!closed) {
                val length = try {
                    input.readInt()
                } catch (_: Exception) {
                    break
                }
                if (length <= 0 || length > MAX_FRAME_BYTES) {
                    AppLog.w("CastV2", "bad frame length=$length from $host")
                    break
                }
                val body = ByteArray(length)
                input.readFully(body)
                val message = CastV2Codec.decode(body) ?: continue
                handleMessage(message)
            }
            if (!closed) {
                fail(
                    if (ready) context.getString(R.string.error_lost_connection)
                    else context.getString(R.string.error_receiver_unreachable),
                )
            }
        } catch (e: Exception) {
            if (!closed) {
                AppLog.w("CastV2", "connection failed $host: ${e.javaClass.simpleName}: ${e.message}")
                fail(context.getString(R.string.error_receiver_unreachable))
            }
        }
    }

    @SuppressLint("TrustAllX509TrustManager", "CustomX509TrustManager")
    private fun openSocket(): SSLSocket {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustAll), SecureRandom())
        val raw = sslContext.socketFactory.createSocket(host, port) as SSLSocket
        raw.soTimeout = 0
        raw.startHandshake()
        return raw
    }

    private suspend fun writeLoop(ssl: SSLSocket) {
        try {
            val out = ssl.outputStream
            for (message in outgoing) {
                val frame = CastV2Codec.encode(
                    CastV2Message(
                        sourceId = SOURCE_ID,
                        destinationId = message.destination,
                        namespace = message.namespace,
                        payload = message.payload,
                        binaryPayload = message.binary,
                    ),
                )
                out.write(frame)
                out.flush()
            }
        } catch (e: Exception) {
            if (!closed) {
                AppLog.w("CastV2", "write failed $host: ${e.javaClass.simpleName}: ${e.message}")
                fail(context.getString(R.string.error_lost_connection))
            }
        }
    }

    private fun handleMessage(message: CastV2Message) {
        if (closed) return
        when (message.namespace) {
            NS_DEVICE_AUTH -> {
                if (!authDone) {
                    authDone = true
                    AppLog.i("CastV2", "device auth accepted $host")
                    queue(NS_CONNECTION, RECEIVER_ID, CONNECT_PAYLOAD)
                    queue(NS_RECEIVER, RECEIVER_ID, statusPayload("GET_STATUS"))
                }
            }
            NS_HEARTBEAT -> {
                if (message.payload.contains("\"PING\"")) {
                    queue(NS_HEARTBEAT, message.sourceId, """{"type":"PONG"}""")
                }
            }
            NS_CONNECTION -> {
                if (message.payload.contains("\"CLOSE\"")) {
                    AppLog.i("CastV2", "receiver closed connection $host")
                    closed = true
                    onState(CastV2State(PlaybackStatus.IDLE, ended = true))
                    closeInternal()
                }
            }
            NS_RECEIVER -> handleReceiver(message.payload)
            NS_MEDIA -> handleMedia(message.payload)
        }
    }

    private fun handleReceiver(payload: String) {
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return
        when (json.optString("type")) {
            "RECEIVER_STATUS" -> {
                val status = json.optJSONObject("status") ?: return
                val apps = status.optJSONArray("applications")
                var app: JSONObject? = null
                if (apps != null) {
                    for (i in 0 until apps.length()) {
                        val item = apps.optJSONObject(i) ?: continue
                        if (item.optString("appId") == DEFAULT_RECEIVER_APP) {
                            app = item
                            break
                        }
                    }
                }
                if (app == null) {
                    launchDefaultReceiver()
                    return
                }
                val newTransport = app.optString("transportId").takeIf { it.isNotBlank() }
                val newSession = app.optString("sessionId").takeIf { it.isNotBlank() }
                if (newSession != null) sessionId = newSession
                if (newTransport == null) return
                val firstReady = !ready
                if (newTransport != transportId || firstReady) {
                    transportId = newTransport
                    queue(NS_CONNECTION, newTransport, CONNECT_PAYLOAD)
                    AppLog.i("CastV2", "receiver ready $host")
                }
                if (firstReady) {
                    ready = true
                    launchRetries = 0
                    timeoutJob?.cancel()
                    timeoutJob = null
                    startHeartbeatAndPolling()
                }
                maybeSendLoad()
            }
            "LAUNCH_ERROR" -> {
                val reason = json.optString("reason")
                AppLog.w("CastV2", "launch failed $host: $reason")
                if (launchRetries < MAX_LAUNCH_RETRIES && reason != "NOT_FOUND" && reason != "INVALID_PARAMS") {
                    launchRetries++
                    scope.launch {
                        delay(1200)
                        if (!closed && !ready) {
                            launchRequestedAt = System.currentTimeMillis()
                            sendLaunch()
                        }
                    }
                } else {
                    fail(context.getString(R.string.error_receiver_unreachable))
                }
            }
        }
    }

    private fun launchDefaultReceiver() {
        if (closed) return
        val now = System.currentTimeMillis()
        if (now - launchRequestedAt < 1500L) return
        sendLaunch()
    }

    private fun sendLaunch() {
        launchRequestedAt = System.currentTimeMillis()
        val payload = JSONObject().apply {
            put("type", "LAUNCH")
            put("requestId", nextId())
            put("appId", DEFAULT_RECEIVER_APP)
        }.toString()
        AppLog.i("CastV2", "launching Default Media Receiver on $host")
        queue(NS_RECEIVER, RECEIVER_ID, payload)
    }

    private fun maybeSendLoad() {
        val transport = transportId ?: return
        if (!ready || closed) return
        val media = pendingMedia ?: return
        pendingMedia = null
        val payload = JSONObject().apply {
            put("type", "LOAD")
            put("requestId", nextId())
            put("autoplay", true)
            put("media", JSONObject().apply {
                put("contentId", media.url)
                put("contentType", media.mimeType)
                put("streamType", if (media.isImage) "NONE" else "BUFFERED")
                if (!media.isImage) {
                    put("metadata", JSONObject().apply {
                        put("type", 0)
                        put("metadataType", 0)
                        put("title", media.title)
                        media.artworkUrl?.let { art ->
                            put("images", JSONArray().put(JSONObject().put("url", art)))
                        }
                    })
                }
            })
        }.toString()
        AppLog.i(
            "CastV2",
            "load media on $host image=${media.isImage} mime=${media.mimeType} url=${AppLog.safeUrl(media.url)}",
        )
        queue(NS_MEDIA, transport, payload)
        scope.launch {
            delay(700)
            requestMediaStatus()
        }
    }

    private fun requestMediaStatus() {
        val transport = transportId ?: return
        if (!ready || closed) return
        queue(NS_MEDIA, transport, statusPayload("GET_STATUS"))
    }

    private fun startHeartbeatAndPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive && !closed) {
                delay(1000)
                requestMediaStatus()
            }
        }
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && !closed) {
                delay(5000)
                queue(NS_HEARTBEAT, RECEIVER_ID, """{"type":"PING"}""")
                transportId?.let { queue(NS_HEARTBEAT, it, """{"type":"PING"}""") }
            }
        }
    }

    private fun handleMedia(payload: String) {
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return
        when (json.optString("type")) {
            "LOAD_FAILED" -> {
                AppLog.w("CastV2", "load failed on $host code=${json.optString("detailedErrorCode")}")
                mediaError = true
                onState(
                    CastV2State(
                        PlaybackStatus.ERROR,
                        error = context.getString(R.string.error_receiver_unreachable),
                    ),
                )
                return
            }
            "INVALID_REQUEST" -> {
                AppLog.w("CastV2", "invalid request on $host: ${json.optString("reason")}")
                return
            }
            "MEDIA_STATUS" -> Unit
            else -> return
        }
        val statuses = json.optJSONArray("status") ?: return
        val first = statuses.optJSONObject(0) ?: return
        val session = first.optInt("mediaSessionId", 0)
        if (session > 0) mediaSessionId = session
        val state = first.optString("playerState")
        val idleReason = first.optString("idleReason")
        val rawPosition = first.optDouble("currentTime", -1.0)
        val position = if (rawPosition >= 0) (rawPosition * 1000.0).toLong() else null
        val rawDuration = first.optJSONObject("media")?.optDouble("duration", 0.0) ?: 0.0
        val duration = if (rawDuration > 0) (rawDuration * 1000.0).toLong() else null
        val status = when (state) {
            "PLAYING" -> PlaybackStatus.PLAYING
            "PAUSED" -> PlaybackStatus.PAUSED
            "BUFFERING", "LOADING" -> PlaybackStatus.LOADING
            "IDLE" -> when (idleReason) {
                "ERROR" -> {
                    mediaError = true
                    PlaybackStatus.ERROR
                }
                else -> PlaybackStatus.IDLE
            }
            else -> PlaybackStatus.LOADING
        }
        if (status == PlaybackStatus.IDLE && mediaError) return
        if (status == PlaybackStatus.PLAYING || status == PlaybackStatus.PAUSED) mediaError = false
        val error = if (status == PlaybackStatus.ERROR) {
            AppLog.w("CastV2", "playback error on $host idle=$idleReason")
            context.getString(R.string.error_receiver_unreachable)
        } else {
            null
        }
        val finished = status == PlaybackStatus.IDLE && idleReason == "FINISHED"
        onState(CastV2State(status, position, duration, error, finished = finished))
    }

    private fun statusPayload(type: String): String = JSONObject().apply {
        put("type", type)
        put("requestId", nextId())
    }.toString()

    private fun fail(message: String) {
        if (closed) return
        closed = true
        AppLog.w("CastV2", "failed $host: $message")
        onState(CastV2State(PlaybackStatus.ERROR, error = message))
        closeInternal()
    }

    companion object {
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_DEVICE_AUTH = "urn:x-cast:com.google.cast.tp.deviceauth"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        private const val DEFAULT_RECEIVER_APP = "CC1AD845"
        private const val SOURCE_ID = "sender-0"
        private const val RECEIVER_ID = "receiver-0"
        private const val CONNECT_PAYLOAD = """{"type":"CONNECT"}"""
        private const val MAX_FRAME_BYTES = 1024 * 1024
        private const val CONNECT_TIMEOUT_MS = 12_000L
        private const val MAX_LAUNCH_RETRIES = 2
    }
}
