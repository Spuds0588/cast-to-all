package dev.casttoall.app.cast

import android.annotation.SuppressLint
import android.content.Context
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataInputStream
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Pure parsers for Chromecast RECEIVER_STATUS and MEDIA_STATUS payloads. */
object CastV2ReceiverStatus {
    data class AppSession(
        val appId: String,
        val sessionId: String,
        val transportId: String?,
        val displayName: String? = null,
        val statusText: String? = null,
    )

    data class MediaEvent(
        val type: String,
        val contentId: String? = null,
        val playerState: String? = null,
        val idleReason: String? = null,
        val contentType: String? = null,
        val title: String? = null,
        val artist: String? = null,
    )

    fun apps(receiverStatusPayload: String): List<AppSession> {
        val json = runCatching { JSONObject(receiverStatusPayload) }.getOrNull() ?: return emptyList()
        if (json.optString("type") != "RECEIVER_STATUS") return emptyList()
        val applications = json.optJSONObject("status")?.optJSONArray("applications")
            ?: return emptyList()
        val out = ArrayList<AppSession>()
        for (i in 0 until applications.length()) {
            val app = applications.optJSONObject(i) ?: continue
            val appId = app.optString("appId")
            val sessionId = app.optString("sessionId")
            if (sessionId.isBlank()) continue
            val transportId = app.optString("transportId").takeIf { it.isNotBlank() }
            val displayName = app.optString("displayName").takeIf { it.isNotBlank() }
            val statusText = app.optString("statusText").takeIf { it.isNotBlank() }
            out.add(AppSession(appId, sessionId, transportId, displayName, statusText))
        }
        return out
    }

    fun mediaEvent(payload: String): MediaEvent? {
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        val type = json.optString("type").takeIf { it.isNotBlank() } ?: return null
        if (type != "MEDIA_STATUS") return MediaEvent(type)
        val statuses = json.optJSONArray("status")
        val first = statuses?.optJSONObject(0)
            ?: return MediaEvent(type, playerState = "IDLE", idleReason = "NO_STATUS")
        val media = first.optJSONObject("media")
        val metadata = media?.optJSONObject("metadata")
        return MediaEvent(
            type = type,
            contentId = media?.optString("contentId")?.takeIf { it.isNotBlank() },
            playerState = first.optString("playerState").takeIf { it.isNotBlank() },
            idleReason = first.optString("idleReason").takeIf { it.isNotBlank() },
            contentType = media?.optString("contentType")?.takeIf { it.isNotBlank() },
            title = metadata?.optString("title")?.takeIf { it.isNotBlank() },
            artist = metadata?.optString("artist")?.takeIf { it.isNotBlank() },
        )
    }
}

/**
 * One-shot CASTV2 client for the network kill switch. Connects to one Chromecast, stops every
 * running receiver app, and (for block mode) launches the Default Media Receiver to show a
 * blocked-message image. The socket is closed without sending STOP afterwards, so the receiver
 * keeps showing the image (or stopped state) without a maintained sender connection.
 *
 * Only Chromecast devices on the same LAN can be controlled this way; no pairing is required
 * for the CASTV2 device-auth challenge.
 */
object CastV2KillSwitch {
    data class Outcome(
        val ok: Boolean,
        val hadActiveCast: Boolean,
        val stoppedApps: Int,
        val blocked: Boolean,
        val error: String? = null,
    )

    suspend fun run(
        context: Context,
        host: String,
        port: Int,
        image: CastMedia?,
    ): Outcome = withContext(Dispatchers.IO) {
        execute(context.applicationContext, host, port, image)
    }

    private fun execute(
        context: Context,
        host: String,
        port: Int,
        image: CastMedia?,
    ): Outcome {
        val socket = try {
            openSocket(host, port)
        } catch (e: Exception) {
            AppLog.w("CastV2", "kill switch connect failed $host: ${e.javaClass.simpleName}: ${e.message}")
            return Outcome(false, false, 0, false, context.getString(R.string.error_display_no_response))
        }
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
                    if (length <= 0 || length > MAX_FRAME_BYTES) return null
                    val body = ByteArray(length)
                    input.readFully(body)
                    CastV2Codec.decode(body)
                } catch (_: SocketTimeoutException) {
                    null
                }
            }

            fun awaitReceiverStatus(
                timeoutMs: Long,
                predicate: (List<CastV2ReceiverStatus.AppSession>) -> Boolean,
            ): List<CastV2ReceiverStatus.AppSession>? {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
                    val message = readMessage(minOf(remaining, 800)) ?: continue
                    if (message.namespace == NS_HEARTBEAT && message.payload.contains("\"PING\"")) {
                        send(NS_HEARTBEAT, message.sourceId, "{\"type\":\"PONG\"}")
                        continue
                    }
                    if (message.namespace != NS_RECEIVER) continue
                    val type = runCatching { JSONObject(message.payload).optString("type") }.getOrNull()
                    if (type != "RECEIVER_STATUS") continue
                    val apps = CastV2ReceiverStatus.apps(message.payload)
                    if (predicate(apps)) return apps
                }
                return null
            }

            fun awaitMediaLoaded(timeoutMs: Long): Boolean? {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
                    val message = readMessage(minOf(remaining, 800)) ?: continue
                    if (message.namespace == NS_HEARTBEAT && message.payload.contains("\"PING\"")) {
                        send(NS_HEARTBEAT, message.sourceId, "{\"type\":\"PONG\"}")
                        continue
                    }
                    if (message.namespace != NS_MEDIA) continue
                    val json = runCatching { JSONObject(message.payload) }.getOrNull() ?: continue
                    when (json.optString("type")) {
                        "LOAD_FAILED" -> return false
                        "MEDIA_STATUS" -> {
                            val statuses = json.optJSONArray("status") ?: continue
                            val status = statuses.optJSONObject(0) ?: continue
                            when (status.optString("playerState")) {
                                "PLAYING", "PAUSED" -> return true
                                "IDLE" -> if (status.optString("idleReason") == "ERROR") return false
                            }
                        }
                    }
                }
                return null
            }

            send(NS_DEVICE_AUTH, RECEIVER_ID, binary = byteArrayOf(0x0A, 0x00))
            val authDeadline = System.currentTimeMillis() + AUTH_TIMEOUT_MS
            var authed = false
            while (System.currentTimeMillis() < authDeadline) {
                val remaining = (authDeadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
                val message = readMessage(minOf(remaining, 800)) ?: continue
                if (message.namespace == NS_DEVICE_AUTH) {
                    authed = true
                    break
                }
            }
            if (!authed) {
                AppLog.w("CastV2", "kill switch auth timeout $host")
                return Outcome(false, false, 0, false, context.getString(R.string.error_display_no_response))
            }
            send(NS_CONNECTION, RECEIVER_ID, "{\"type\":\"CONNECT\"}")
            send(
                NS_RECEIVER,
                RECEIVER_ID,
                JSONObject().apply {
                    put("type", "GET_STATUS")
                    put("requestId", ++nextRequestId)
                }.toString(),
            )
            val initial = awaitReceiverStatus(STATUS_TIMEOUT_MS) { true }
            if (initial == null) {
                AppLog.w("CastV2", "kill switch no receiver status from $host")
                return Outcome(false, false, 0, false, context.getString(R.string.error_display_no_response))
            }
            for (app in initial) {
                send(
                    NS_RECEIVER,
                    RECEIVER_ID,
                    JSONObject().apply {
                        put("type", "STOP")
                        put("requestId", ++nextRequestId)
                        put("sessionId", app.sessionId)
                    }.toString(),
                )
            }
            val cleared = if (initial.isEmpty()) {
                true
            } else {
                awaitReceiverStatus(STOP_TIMEOUT_MS) { it.isEmpty() } != null
            }
            if (image == null) {
                if (initial.isEmpty()) {
                    AppLog.i("CastV2", "kill switch stop $host apps=0")
                    return Outcome(true, false, 0, false, null)
                }
                if (!cleared) {
                    AppLog.w("CastV2", "kill switch stop $host apps=${initial.size} unconfirmed")
                    return Outcome(
                        false,
                        true,
                        0,
                        false,
                        context.getString(R.string.error_display_stop_unconfirmed),
                    )
                }
                AppLog.i("CastV2", "kill switch stop $host apps=${initial.size} cleared=true")
                return Outcome(true, true, initial.size, false, null)
            }

            send(
                NS_RECEIVER,
                RECEIVER_ID,
                JSONObject().apply {
                    put("type", "LAUNCH")
                    put("requestId", ++nextRequestId)
                    put("appId", DEFAULT_RECEIVER_APP)
                }.toString(),
            )
            val launched = awaitReceiverStatus(LAUNCH_TIMEOUT_MS) { apps ->
                apps.any { it.appId == DEFAULT_RECEIVER_APP }
            }
            val receiver = launched?.firstOrNull { it.appId == DEFAULT_RECEIVER_APP }
            val transport = receiver?.transportId ?: receiver?.sessionId
            if (transport == null) {
                AppLog.w("CastV2", "kill switch block $host launch failed")
                return Outcome(
                    false,
                    initial.isNotEmpty(),
                    0,
                    false,
                    context.getString(R.string.error_display_block_failed),
                )
            }
            send(NS_CONNECTION, transport, "{\"type\":\"CONNECT\"}")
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
                            put("contentId", image.url)
                            put("contentType", image.mimeType)
                            put("streamType", "NONE")
                        },
                    )
                }.toString(),
            )
            val loaded = awaitMediaLoaded(LOAD_TIMEOUT_MS)
            if (loaded != true) {
                AppLog.w("CastV2", "kill switch block $host loaded=$loaded")
                return Outcome(
                    false,
                    initial.isNotEmpty(),
                    0,
                    false,
                    context.getString(R.string.error_display_block_failed),
                )
            }
            AppLog.i("CastV2", "kill switch block $host apps=${initial.size} blocked=true")
            return Outcome(true, initial.isNotEmpty(), initial.size, true, null)
        } catch (e: Exception) {
            AppLog.w("CastV2", "kill switch failed $host: ${e.javaClass.simpleName}: ${e.message}")
            return Outcome(false, false, 0, false, context.getString(R.string.error_display_no_response))
        } finally {
            // Close without sending STOP: the receiver keeps the stopped state or blocked image.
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

    private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
    private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
    private const val NS_DEVICE_AUTH = "urn:x-cast:com.google.cast.tp.deviceauth"
    private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
    private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
    private const val DEFAULT_RECEIVER_APP = "CC1AD845"
    private const val SOURCE_ID = "sender-kill"
    private const val RECEIVER_ID = "receiver-0"
    private const val MAX_FRAME_BYTES = 1024 * 1024
    private const val READ_TIMEOUT_MS = 2500
    private const val AUTH_TIMEOUT_MS = 3000L
    private const val STATUS_TIMEOUT_MS = 4000L
    private const val STOP_TIMEOUT_MS = 4000L
    private const val LAUNCH_TIMEOUT_MS = 6000L
    private const val LOAD_TIMEOUT_MS = 6000L
}
