package dev.casttoall.app.cast

import android.annotation.SuppressLint
import android.content.Context
import dev.casttoall.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Clean, bounded text for display audit lines and exports. */
object AuditFormat {
    private val WHITESPACE = Regex("\\s+")

    fun cleanText(value: String?, max: Int = 120): String? {
        if (value == null) return null
        val cleaned = value.map { if (Character.isISOControl(it)) ' ' else it }
            .joinToString("")
            .replace(WHITESPACE, " ")
            .trim()
        if (cleaned.isEmpty()) return null
        return if (cleaned.length > max) cleaned.take(max) + "…" else cleaned
    }

    /** Scheme, host and path only; query strings, fragments, and local proxy tokens are removed. */
    fun safeUrl(url: String?): String? {
        val raw = cleanText(url, 600) ?: return null
        val noQuery = raw.substringBefore('?').substringBefore('#')
        val redacted = PROXY_TOKEN_PATH.replace(noQuery) { match ->
            "${match.groupValues[1]}/<token>/${match.groupValues[2]}"
        }
        return cleanText(redacted, 140)
    }

    /** True for an absolute HTTP or HTTPS URL. The raw value is never logged. */
    fun isHttpUrl(url: String?): Boolean {
        val text = url?.trim() ?: return false
        return text.startsWith("http://", ignoreCase = true) ||
            text.startsWith("https://", ignoreCase = true)
    }

    private val PROXY_TOKEN_PATH =
        Regex("""^(https?://[^/]+)/[^/]+/(proxy|local|art|wrap|wraps|live|img)(?=/|$)""")
}

private val OPENABLE_STATES = setOf("playing", "paused", "loading", "buffering", "app")
private val VIDEO_EXTENSIONS = listOf(
    ".m3u8", ".mpd", ".mp4", ".m4v", ".mov", ".webm", ".mkv", ".ts",
)
private val AUDIO_EXTENSIONS = listOf(
    ".mp3", ".m4a", ".aac", ".ogg", ".oga", ".wav", ".flac",
)
private val HLS_MIME_TYPES = setOf(
    "application/vnd.apple.mpegurl",
    "application/x-mpegurl",
    "audio/mpegurl",
    "audio/x-mpegurl",
)

/** One point-in-time view of what a display is showing, for the network audit log. */
data class DisplayAuditSnapshot(
    val device: CastDevice,
    val ok: Boolean = true,
    val state: String = "idle",
    val appName: String? = null,
    val appId: String? = null,
    val title: String? = null,
    val contentType: String? = null,
    val url: String? = null,
    val note: String? = null,
    val error: String? = null,
    /** Raw stream URL for the in-app preview. Never include it in logs or exports. */
    val playableUrl: String? = null,
) {
    /** Raw URL for the in-app player when the display is showing a known video or audio stream. */
    fun openableStreamUrl(): String? {
        if (!ok || state !in OPENABLE_STATES) return null
        val raw = playableUrl?.trim()?.takeIf { AuditFormat.isHttpUrl(it) } ?: return null
        val type = contentType?.trim()?.lowercase(Locale.US).orEmpty()
        if (type.startsWith("image/")) return null
        val path = raw.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        val videoType = type.startsWith("video/") || type in HLS_MIME_TYPES ||
            type == "application/dash+xml" || type == "application/ogg"
        val audioType = type.startsWith("audio/")
        val videoExt = VIDEO_EXTENSIONS.any { path.endsWith(it) }
        val audioExt = AUDIO_EXTENSIONS.any { path.endsWith(it) }
        return if (videoType || audioType || videoExt || audioExt) raw else null
    }

    fun isAudioStream(): Boolean {
        val raw = playableUrl?.trim() ?: return false
        val type = contentType?.trim()?.lowercase(Locale.US).orEmpty()
        if (type.startsWith("audio/")) return true
        if (type.startsWith("video/")) return false
        val path = raw.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return AUDIO_EXTENSIONS.any { path.endsWith(it) }
    }
    /** Stable text used to detect changes between checks. */
    fun signature(): String = listOf(
        ok.toString(),
        state,
        appName.orEmpty(),
        appId.orEmpty(),
        title.orEmpty(),
        contentType.orEmpty(),
        url.orEmpty(),
        note.orEmpty(),
        error.orEmpty(),
    ).joinToString("|")

    fun summary(): String {
        if (!ok) return "Error: " + (error ?: "No response")
        val parts = ArrayList<String>()
        parts.add(
            when (state) {
                "playing" -> "Playing"
                "paused" -> "Paused"
                "loading" -> "Loading"
                "buffering" -> "Buffering"
                "app" -> "App running"
                "unknown" -> "Status unavailable"
                "error" -> "Error"
                else -> "Idle"
            },
        )
        appName?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        title?.takeIf { it.isNotBlank() }?.let { parts.add("\"$it\"") }
        contentType?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        AuditFormat.safeUrl(url)?.let { parts.add(it) }
        note?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        if (state == "error" && !error.isNullOrBlank()) parts.add(error)
        return parts.joinToString(" · ")
    }

    fun reportBlock(): String {
        val label = buildString {
            append(device.name)
            append(" [")
            append(device.protocol.label)
            if (device.detail.isNotBlank() &&
                !device.detail.equals(device.protocol.label, ignoreCase = true)
            ) {
                append(" · ")
                append(device.detail)
            }
            append("]")
        }
        return "$label\n  ${summary()}"
    }
}

private data class CastV2InspectResult(
    val ok: Boolean,
    val state: String = "idle",
    val appName: String? = null,
    val appId: String? = null,
    val title: String? = null,
    val contentType: String? = null,
    val url: String? = null,
    val note: String? = null,
    val error: String? = null,
    val playableUrl: String? = null,
)

/**
 * Short read-only CASTV2 probe for the display audit log. It asks a Chromecast for its receiver
 * status and, when the Default Media Receiver is running, the current media status. It never
 * sends STOP, LAUNCH or LOAD and it never fetches media or artwork.
 */
private object CastV2Audit {
    private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
    private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
    private const val NS_DEVICE_AUTH = "urn:x-cast:com.google.cast.tp.deviceauth"
    private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
    private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
    private const val DEFAULT_RECEIVER_APP = "CC1AD845"
    private const val SOURCE_ID = "sender-cast-audit"
    private const val RECEIVER_ID = "receiver-0"
    private const val MAX_FRAME_BYTES = 1024 * 1024
    private const val READ_SLICE_MS = 250
    private const val READ_TIMEOUT_MS = 2500
    private const val AUTH_TIMEOUT_MS = 2500L
    private const val STATUS_TIMEOUT_MS = 3000L
    private const val MEDIA_TIMEOUT_MS = 2500L
    private const val CONNECT_PAYLOAD = "{\"type\":\"CONNECT\"}"
    private const val PONG_PAYLOAD = "{\"type\":\"PONG\"}"
    private const val PING_MARK = "\"PING\""
    private const val CLOSE_MARK = "\"CLOSE\""

    suspend fun inspect(context: Context, host: String, port: Int): CastV2InspectResult =
        withContext(Dispatchers.IO) {
            execute(context.applicationContext, host, port)
        }

    private fun execute(context: Context, host: String, port: Int): CastV2InspectResult {
        val noResponse = context.getString(R.string.error_display_no_response)
        val socket = try {
            openSocket(host, port)
        } catch (_: Exception) {
            return CastV2InspectResult(false, error = noResponse)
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

            fun readMessage(): CastV2Message? {
                socket.soTimeout = READ_SLICE_MS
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
                    if (message.payload.contains(PING_MARK)) {
                        send(NS_HEARTBEAT, message.sourceId, PONG_PAYLOAD)
                    }
                    return true
                }
                return false
            }

            fun awaitReceiverPayload(deadline: Long): String? {
                while (System.currentTimeMillis() < deadline) {
                    val message = readMessage() ?: continue
                    if (handleCommon(message)) continue
                    if (message.namespace != NS_RECEIVER) continue
                    val type = runCatching {
                        JSONObject(message.payload).optString("type")
                    }.getOrNull()
                    if (type == "RECEIVER_STATUS") return message.payload
                }
                return null
            }

            fun awaitMediaPayload(deadline: Long): String? {
                while (System.currentTimeMillis() < deadline) {
                    val message = readMessage() ?: continue
                    if (handleCommon(message)) continue
                    if (message.namespace != NS_MEDIA) continue
                    val type = runCatching {
                        JSONObject(message.payload).optString("type")
                    }.getOrNull()
                    if (type == "MEDIA_STATUS") return message.payload
                }
                return null
            }

            send(NS_DEVICE_AUTH, RECEIVER_ID, binary = byteArrayOf(0x0A, 0x00))
            val authDeadline = System.currentTimeMillis() + AUTH_TIMEOUT_MS
            var authed = false
            while (System.currentTimeMillis() < authDeadline && !authed) {
                val message = readMessage() ?: continue
                if (message.namespace == NS_DEVICE_AUTH) authed = true
            }
            if (!authed) return CastV2InspectResult(false, error = noResponse)

            send(NS_CONNECTION, RECEIVER_ID, CONNECT_PAYLOAD)
            send(
                NS_RECEIVER,
                RECEIVER_ID,
                JSONObject().apply {
                    put("type", "GET_STATUS")
                    put("requestId", ++nextRequestId)
                }.toString(),
            )
            val receiverPayload = awaitReceiverPayload(
                System.currentTimeMillis() + STATUS_TIMEOUT_MS,
            ) ?: return CastV2InspectResult(false, error = noResponse)
            val apps = CastV2ReceiverStatus.apps(receiverPayload)
            if (apps.isEmpty()) {
                return CastV2InspectResult(ok = true, state = "idle")
            }
            val app = apps.firstOrNull { it.appId == DEFAULT_RECEIVER_APP } ?: apps.first()
            val appId = AuditFormat.cleanText(app.appId, 64)
            val appName = AuditFormat.cleanText(app.displayName, 80) ?: appId
            if (app.appId != DEFAULT_RECEIVER_APP) {
                return CastV2InspectResult(
                    ok = true,
                    state = "app",
                    appName = appName,
                    appId = appId,
                    title = AuditFormat.cleanText(app.statusText, 120),
                    note = if (apps.size > 1) "${apps.size} apps running" else null,
                )
            }
            val transport = app.transportId ?: app.sessionId
            send(NS_CONNECTION, transport, CONNECT_PAYLOAD)
            send(
                NS_MEDIA,
                transport,
                JSONObject().apply {
                    put("type", "GET_STATUS")
                    put("requestId", ++nextRequestId)
                }.toString(),
            )
            val mediaPayload = awaitMediaPayload(
                System.currentTimeMillis() + MEDIA_TIMEOUT_MS,
            )
            if (mediaPayload == null) {
                return CastV2InspectResult(
                    ok = true,
                    state = "app",
                    appName = appName,
                    appId = appId,
                    title = AuditFormat.cleanText(app.statusText, 120),
                    note = "Media status unavailable",
                )
            }
            val event = CastV2ReceiverStatus.mediaEvent(mediaPayload)
            val contentId = event?.contentId
            if (contentId == null) {
                return CastV2InspectResult(
                    ok = true,
                    state = "idle",
                    appName = appName,
                    appId = appId,
                )
            }
            val state = when (event.playerState) {
                "PLAYING" -> "playing"
                "PAUSED" -> "paused"
                "BUFFERING" -> "buffering"
                "LOADING" -> "loading"
                "IDLE" -> "idle"
                else -> "app"
            }
            val titleParts = listOfNotNull(
                AuditFormat.cleanText(event.title),
                AuditFormat.cleanText(event.artist),
            ).distinct()
            val title = titleParts.joinToString(" - ").takeIf { it.isNotBlank() }
                ?: AuditFormat.cleanText(app.statusText)
            return CastV2InspectResult(
                ok = true,
                state = state,
                appName = appName,
                appId = appId,
                title = title,
                contentType = AuditFormat.cleanText(event.contentType, 80),
                url = AuditFormat.safeUrl(contentId),
                note = if (apps.size > 1) "${apps.size} apps running" else null,
                playableUrl = contentId.trim().takeIf { AuditFormat.isHttpUrl(it) },
            )
        } catch (_: Exception) {
            return CastV2InspectResult(false, error = noResponse)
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
}

/** Converts a read-only CASTV2 probe into an audit snapshot. */
internal fun castV2AuditSnapshot(
    context: Context,
    device: CastDevice,
    host: String,
    port: Int,
): suspend () -> DisplayAuditSnapshot = {
    val result = CastV2Audit.inspect(context, host, port)
    DisplayAuditSnapshot(
        device = device,
        ok = result.ok,
        state = result.state,
        appName = result.appName,
        appId = result.appId,
        title = result.title,
        contentType = result.contentType,
        url = result.url,
        note = result.note,
        error = result.error,
        playableUrl = result.playableUrl,
    )
}
