package dev.casttoall.app.cast

import android.annotation.SuppressLint
import android.content.Context
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Thrown when a display guard gives up after repeated connection or setup failures. */
class CastGuardException(message: String) : Exception(message)

/**
 * Persistent CASTV2 guard for one Chromecast. Keeps a sender connection open, enforces the
 * desired receiver state, and reasserts it when another sender launches an app or loads media.
 *
 * STOP mode keeps the receiver with no running app: any app that appears gets STOP.
 * BLOCK mode keeps the Default Media Receiver showing [blockMedia]: another app is stopped,
 * and another media load on the Default Media Receiver is replaced with the blocked image.
 */
class CastV2Guard(
    private val context: Context,
    private val device: CastDevice,
    private val discover: suspend (CastDevice) -> CastV2Discovery.Found?,
    private val mode: CastGuardMode,
    private val blockMedia: CastMedia?,
) {
    suspend fun run(onReady: () -> Unit) {
        var attempts = 0
        while (currentCoroutineContext().isActive) {
            try {
                val found = discover(device)
                    ?: throw CastGuardException(
                        context.getString(R.string.error_cast_not_on_network, device.name),
                    )
                runSession(found.host, found.port) {
                    attempts = 0
                    onReady()
                }
                throw IOException("connection closed")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                attempts++
                val error = e.message?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.error_display_no_response)
                AppLog.w(
                    "CastV2",
                    "guard ${mode.logLabel} ${device.name} attempt=$attempts failed: $error",
                )
                if (attempts >= MAX_ATTEMPTS) throw CastGuardException(error)
                delay(RETRY_DELAY_MS * attempts)
            }
        }
    }

    private suspend fun runSession(host: String, port: Int, onReady: () -> Unit) {
        val socket = openSocket(host, port)
        try {
            val input = DataInputStream(socket.inputStream.buffered())
            val output = socket.outputStream
            var nextRequestId = 0

            fun send(
                namespace: String,
                destination: String,
                payload: String = "",
                binary: ByteArray? = null,
            ) {
                output.write(
                    CastV2Codec.encode(
                        CastV2Message(SOURCE_ID, destination, namespace, payload, binary),
                    ),
                )
                output.flush()
            }

            fun readMessage(timeoutMs: Int): CastV2Message? {
                socket.soTimeout = timeoutMs.coerceAtLeast(1)
                return try {
                    val length = input.readInt()
                    if (length <= 0 || length > MAX_FRAME_BYTES) {
                        throw IOException("bad frame length=$length")
                    }
                    val body = ByteArray(length)
                    input.readFully(body)
                    CastV2Codec.decode(body)
                } catch (_: SocketTimeoutException) {
                    null
                }
            }

            fun handleCommon(message: CastV2Message): Boolean {
                if (message.namespace == NS_HEARTBEAT) {
                    if (message.payload.contains("\"PING\"")) {
                        send(NS_HEARTBEAT, message.sourceId, "{\"type\":\"PONG\"}")
                    }
                    return true
                }
                if (message.namespace == NS_CONNECTION && message.payload.contains("\"CLOSE\"")) {
                    if (message.sourceId == RECEIVER_ID) {
                        throw IOException("receiver closed connection")
                    }
                    return true
                }
                return false
            }

            fun sendReceiverStatusRequest() {
                send(
                    NS_RECEIVER,
                    RECEIVER_ID,
                    JSONObject().apply {
                        put("type", "GET_STATUS")
                        put("requestId", ++nextRequestId)
                    }.toString(),
                )
            }

            fun sendHeartbeatPing() {
                send(NS_HEARTBEAT, RECEIVER_ID, "{\"type\":\"PING\"}")
            }

            fun sendReceiverStop(sessionId: String) {
                send(
                    NS_RECEIVER,
                    RECEIVER_ID,
                    JSONObject().apply {
                        put("type", "STOP")
                        put("requestId", ++nextRequestId)
                        put("sessionId", sessionId)
                    }.toString(),
                )
            }

            fun sendLaunch() {
                send(
                    NS_RECEIVER,
                    RECEIVER_ID,
                    JSONObject().apply {
                        put("type", "LAUNCH")
                        put("requestId", ++nextRequestId)
                        put("appId", DEFAULT_RECEIVER_APP)
                    }.toString(),
                )
            }

            fun sendConnect(transport: String) {
                send(NS_CONNECTION, transport, "{\"type\":\"CONNECT\"}")
            }

            fun sendMediaStatusRequest(transport: String) {
                send(
                    NS_MEDIA,
                    transport,
                    JSONObject().apply {
                        put("type", "GET_STATUS")
                        put("requestId", ++nextRequestId)
                    }.toString(),
                )
            }

            fun sendLoad(transport: String, media: CastMedia) {
                send(
                    NS_MEDIA,
                    transport,
                    JSONObject().apply {
                        put("type", "LOAD")
                        put("requestId", ++nextRequestId)
                        put("autoplay", true)
                        put(
                            "media",
                            JSONObject().apply {
                                put("contentId", media.url)
                                put("contentType", media.mimeType)
                                put("streamType", "NONE")
                            },
                        )
                    }.toString(),
                )
            }

            fun awaitReceiverStatus(
                timeoutMs: Long,
                predicate: (List<CastV2ReceiverStatus.AppSession>) -> Boolean,
            ): List<CastV2ReceiverStatus.AppSession>? {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
                    val message = readMessage(minOf(remaining, READ_SLICE_MS)) ?: continue
                    if (handleCommon(message)) continue
                    if (message.namespace != NS_RECEIVER) continue
                    val type = runCatching { JSONObject(message.payload).optString("type") }.getOrNull()
                    if (type != "RECEIVER_STATUS") continue
                    val apps = CastV2ReceiverStatus.apps(message.payload)
                    if (predicate(apps)) return apps
                }
                return null
            }

            fun awaitBlockLoaded(
                transport: String,
                url: String,
                timeoutMs: Long,
            ): Boolean {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
                    val message = readMessage(minOf(remaining, READ_SLICE_MS)) ?: continue
                    if (handleCommon(message)) continue
                    if (message.namespace != NS_MEDIA) continue
                    val event = CastV2ReceiverStatus.mediaEvent(message.payload) ?: continue
                    if (event.type == "LOAD_FAILED") return false
                    if (event.type != "MEDIA_STATUS") continue
                    val state = event.playerState
                    if (event.contentId == url && (state == "PAUSED" || state == "PLAYING")) {
                        return true
                    }
                    if (state == "IDLE" && event.idleReason == "ERROR") return false
                }
                return false
            }

            send(NS_DEVICE_AUTH, RECEIVER_ID, binary = byteArrayOf(0x0A, 0x00))
            val authDeadline = System.currentTimeMillis() + AUTH_TIMEOUT_MS
            var authed = false
            while (System.currentTimeMillis() < authDeadline) {
                val remaining = (authDeadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
                val message = readMessage(minOf(remaining, READ_SLICE_MS)) ?: continue
                if (message.namespace == NS_DEVICE_AUTH) {
                    authed = true
                    break
                }
            }
            if (!authed) {
                throw CastGuardException(context.getString(R.string.error_display_no_response))
            }
            send(NS_CONNECTION, RECEIVER_ID, "{\"type\":\"CONNECT\"}")
            sendReceiverStatusRequest()
            val initial = awaitReceiverStatus(STATUS_TIMEOUT_MS) { true }
                ?: throw CastGuardException(context.getString(R.string.error_display_no_response))

            if (mode == CastGuardMode.STOP) {
                if (initial.isNotEmpty()) {
                    for (app in initial) sendReceiverStop(app.sessionId)
                    val cleared = awaitReceiverStatus(STOP_TIMEOUT_MS) { it.isEmpty() }
                        ?: throw CastGuardException(
                            context.getString(R.string.error_display_stop_unconfirmed),
                        )
                }
                AppLog.i("CastV2", "guard stop $host ready cleared=${initial.size}")
                onReady()
                var nextPollAt = System.currentTimeMillis() + POLL_MS
                var nextPingAt = System.currentTimeMillis() + PING_MS
                var lastOverrideKey: String? = null
                val stopSentAt = HashMap<String, Long>()
                while (currentCoroutineContext().isActive) {
                    val now = System.currentTimeMillis()
                    if (now >= nextPollAt) {
                        sendReceiverStatusRequest()
                        nextPollAt = now + POLL_MS
                    }
                    if (now >= nextPingAt) {
                        sendHeartbeatPing()
                        nextPingAt = now + PING_MS
                    }
                    val message = readMessage(READ_SLICE_MS) ?: continue
                    if (handleCommon(message)) continue
                    if (message.namespace != NS_RECEIVER) continue
                    val type = runCatching { JSONObject(message.payload).optString("type") }.getOrNull()
                    if (type != "RECEIVER_STATUS") continue
                    val apps = CastV2ReceiverStatus.apps(message.payload)
                    if (apps.isEmpty()) {
                        lastOverrideKey = null
                        stopSentAt.clear()
                        continue
                    }
                    val key = apps.joinToString(",") { "${it.appId}:${it.sessionId}" }
                    if (key != lastOverrideKey) {
                        AppLog.i(
                            "CastV2",
                            "guard stop $host override app=${apps.first().appId} apps=${apps.size}",
                        )
                        lastOverrideKey = key
                    }
                    val now2 = System.currentTimeMillis()
                    for (app in apps) {
                        val last = stopSentAt[app.sessionId] ?: 0L
                        if (now2 - last >= STOP_RETRY_MS) {
                            sendReceiverStop(app.sessionId)
                            stopSentAt[app.sessionId] = now2
                        }
                    }
                }
                if (!currentCoroutineContext().isActive) {
                    throw CancellationException("guard stopped")
                }
                return
            }

            val media = blockMedia
                ?: throw CastGuardException(context.getString(R.string.error_display_block_failed))
            if (initial.isNotEmpty()) {
                for (app in initial) sendReceiverStop(app.sessionId)
                val cleared = awaitReceiverStatus(STOP_TIMEOUT_MS) { it.isEmpty() }
                    ?: throw CastGuardException(
                        context.getString(R.string.error_display_stop_unconfirmed),
                    )
            }
            sendLaunch()
            val launched = awaitReceiverStatus(LAUNCH_TIMEOUT_MS) { apps ->
                apps.any { it.appId == DEFAULT_RECEIVER_APP }
            } ?: throw CastGuardException(context.getString(R.string.error_display_block_failed))
            val app = launched.firstOrNull { it.appId == DEFAULT_RECEIVER_APP }
                ?: throw CastGuardException(context.getString(R.string.error_display_block_failed))
            val transport = app.transportId ?: app.sessionId
            sendConnect(transport)
            sendLoad(transport, media)
            if (!awaitBlockLoaded(transport, media.url, LOAD_TIMEOUT_MS)) {
                throw CastGuardException(context.getString(R.string.error_display_block_failed))
            }
            AppLog.i("CastV2", "guard block $host ready cleared=${initial.size} blocked=true")
            onReady()

            var trackedSession: String? = app.sessionId
            var trackedTransport: String? = transport
            var blockLoaded = true
            val now0 = System.currentTimeMillis()
            var lastLoadAt = now0
            var lastLaunchAt = now0
            var nextPollAt = now0 + POLL_MS
            var nextPingAt = now0 + PING_MS
            var lastStopAt = 0L
            var lastStopKey = ""
            var lastOverrideKey = ""
            var lastWrongMediaLogged: String? = null
            var lastMediaPollAt = now0 + POLL_MS

            while (currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                if (now >= nextPollAt) {
                    sendReceiverStatusRequest()
                    nextPollAt = now + POLL_MS
                }
                val currentTransport = trackedTransport
                if (currentTransport != null && now >= lastMediaPollAt) {
                    sendMediaStatusRequest(currentTransport)
                    lastMediaPollAt = now + POLL_MS
                }
                if (now >= nextPingAt) {
                    sendHeartbeatPing()
                    nextPingAt = now + PING_MS
                }
                val message = readMessage(READ_SLICE_MS)
                if (message != null && !handleCommon(message)) {
                    when (message.namespace) {
                        NS_RECEIVER -> {
                            val json = runCatching { JSONObject(message.payload) }.getOrNull()
                            when (json?.optString("type")) {
                                "RECEIVER_STATUS" -> {
                                    val apps = CastV2ReceiverStatus.apps(message.payload)
                                    val defaultApp = apps.firstOrNull {
                                        it.appId == DEFAULT_RECEIVER_APP
                                    }
                                    val wrongApps = apps.filter { it.appId != DEFAULT_RECEIVER_APP }
                                    if (wrongApps.isNotEmpty() ||
                                        (apps.isNotEmpty() && defaultApp == null)
                                    ) {
                                        val key = apps.joinToString(",") {
                                            "${it.appId}:${it.sessionId}"
                                        }
                                        if (key != lastOverrideKey) {
                                            AppLog.i(
                                                "CastV2",
                                                "guard block $host override app=" +
                                                    "${apps.first().appId} apps=${apps.size}",
                                            )
                                            lastOverrideKey = key
                                        }
                                        val now2 = System.currentTimeMillis()
                                        if (key != lastStopKey ||
                                            now2 - lastStopAt >= STOP_RETRY_MS
                                        ) {
                                            for (a in apps) sendReceiverStop(a.sessionId)
                                            lastStopAt = now2
                                            lastStopKey = key
                                        }
                                        trackedSession = null
                                        trackedTransport = null
                                        blockLoaded = false
                                        lastWrongMediaLogged = null
                                    } else if (defaultApp == null) {
                                        if (blockLoaded) {
                                            AppLog.i(
                                                "CastV2",
                                                "guard block $host reassert app=missing",
                                            )
                                            blockLoaded = false
                                        }
                                        trackedSession = null
                                        trackedTransport = null
                                        lastWrongMediaLogged = null
                                        val now2 = System.currentTimeMillis()
                                        if (now2 - lastLaunchAt >= LAUNCH_RETRY_MS) {
                                            lastLaunchAt = now2
                                            sendLaunch()
                                        }
                                    } else {
                                        val newTransport =
                                            defaultApp.transportId ?: defaultApp.sessionId
                                        if (defaultApp.sessionId != trackedSession ||
                                            newTransport != trackedTransport
                                        ) {
                                            if (trackedSession != null) {
                                                AppLog.i(
                                                    "CastV2",
                                                    "guard block $host new session; " +
                                                        "loading blocked image",
                                                )
                                            }
                                            trackedSession = defaultApp.sessionId
                                            trackedTransport = newTransport
                                            blockLoaded = false
                                            lastWrongMediaLogged = null
                                            lastOverrideKey = ""
                                            lastStopKey = ""
                                            sendConnect(newTransport)
                                            sendLoad(newTransport, media)
                                            val now2 = System.currentTimeMillis()
                                            lastLoadAt = now2
                                            lastMediaPollAt = now2 + POLL_MS
                                        }
                                    }
                                }
                                "LAUNCH_ERROR" -> {
                                    val reason = json.optString("reason")
                                    AppLog.w("CastV2", "guard block $host launch failed: $reason")
                                }
                            }
                        }
                        NS_MEDIA -> {
                            val event = CastV2ReceiverStatus.mediaEvent(message.payload) ?: continue
                            when (event.type) {
                                "LOAD_FAILED" -> {
                                    AppLog.w("CastV2", "guard block $host load failed")
                                    blockLoaded = false
                                    lastLoadAt = System.currentTimeMillis()
                                }
                                "INVALID_REQUEST" -> {
                                    AppLog.w("CastV2", "guard block $host invalid request")
                                }
                                "MEDIA_STATUS" -> {
                                    val contentId = event.contentId
                                    val state = event.playerState
                                    val good = contentId == media.url &&
                                        (state == "PLAYING" || state == "PAUSED")
                                    if (good) {
                                        if (!blockLoaded) {
                                            blockLoaded = true
                                            AppLog.i("CastV2", "guard block $host restored")
                                        }
                                        lastWrongMediaLogged = null
                                    } else if (contentId != null && contentId != media.url) {
                                        if (lastWrongMediaLogged != contentId) {
                                            AppLog.i("CastV2", "guard block $host override media")
                                            lastWrongMediaLogged = contentId
                                        }
                                        blockLoaded = false
                                    } else if (state == "IDLE") {
                                        blockLoaded = false
                                    }
                                }
                            }
                        }
                    }
                }
                val now2 = System.currentTimeMillis()
                val transportToLoad = trackedTransport
                if (transportToLoad != null && !blockLoaded &&
                    now2 - lastLoadAt >= LOAD_RETRY_MS
                ) {
                    sendLoad(transportToLoad, media)
                    lastLoadAt = now2
                }
            }
            if (!currentCoroutineContext().isActive) {
                throw CancellationException("guard stopped")
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    @SuppressLint("TrustAllX509TrustManager", "CustomX509TrustManager")
    private fun openSocket(host: String, port: Int): SSLSocket {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustAll), SecureRandom())
        val raw = sslContext.socketFactory.createSocket(host, port) as SSLSocket
        raw.soTimeout = READ_TIMEOUT_MS
        raw.startHandshake()
        return raw
    }

    companion object {
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_DEVICE_AUTH = "urn:x-cast:com.google.cast.tp.deviceauth"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        private const val DEFAULT_RECEIVER_APP = "CC1AD845"
        private const val SOURCE_ID = "sender-cast-guard"
        private const val RECEIVER_ID = "receiver-0"
        private const val MAX_FRAME_BYTES = 1024 * 1024
        private const val READ_TIMEOUT_MS = 2500
        private const val AUTH_TIMEOUT_MS = 3000L
        private const val STATUS_TIMEOUT_MS = 4000L
        private const val STOP_TIMEOUT_MS = 4000L
        private const val LAUNCH_TIMEOUT_MS = 6000L
        private const val LOAD_TIMEOUT_MS = 6000L
        private const val POLL_MS = 1200L
        private const val LAUNCH_RETRY_MS = 1200L
        private const val LOAD_RETRY_MS = 1200L
        private const val STOP_RETRY_MS = 1200L
        private const val PING_MS = 4000L
        private const val READ_SLICE_MS = 250
        private const val RETRY_DELAY_MS = 1000L
        private const val MAX_ATTEMPTS = 3
    }
}
