package dev.casttoall.app.proxy

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dev.casttoall.app.util.AppLog
import dev.casttoall.app.util.AudioArtwork
import dev.casttoall.app.util.MediaUrlMatcher
import dev.casttoall.app.util.NetworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * On-device HTTP/1.1 proxy bound to the Wi-Fi/Ethernet IPv4 address with a per-session random
 * path token. Routes:
 *  - GET/HEAD /<token>/proxy?url=<encoded>  -> OkHttp upstream with captured headers, CORS, HLS rewrite
 *  - GET/HEAD /<token>/local?uri=<encoded>  -> streams a content:// or file:// URI with Range support
 *  - GET/HEAD /<token>/art                  -> generated audio artwork PNG (black + white icon)
 *  - OPTIONS (any route under the token)    -> CORS preflight
 */
class LocalHttpProxy(private val context: Context) {

    data class Session(val lanIp: String, val port: Int, val token: String) {
        val baseUrl: String get() = "http://$lanIp:$port/$token"
        fun proxyUrl(target: String): String = "$baseUrl/proxy?url=${encodeQueryValue(target)}"
        fun localUrl(uri: String): String = "$baseUrl/local?uri=${encodeQueryValue(uri)}"
        val artworkUrl: String get() = "$baseUrl/art"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val random = SecureRandom()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var session: Session? = null

    @Volatile
    private var profile: Map<String, String> = emptyMap()

    /** Host the captured Cookie belongs to. Cookies are never sent to any other upstream host. */
    @Volatile
    private var cookieHost: String? = null

    fun currentSession(): Session? = session

    /**
     * Headers injected on upstream proxied requests. Only the four anti-hotlink headers are kept.
     * [host] is the host of the stream URL; the Cookie header is only forwarded to that host.
     */
    fun setProfile(headers: Map<String, String>, host: String? = null) {
        val kept = linkedMapOf<String, String>()
        for ((name, value) in headers) {
            when {
                name.equals("Referer", ignoreCase = true) -> kept["Referer"] = value
                name.equals("Origin", ignoreCase = true) -> kept["Origin"] = value
                name.equals("User-Agent", ignoreCase = true) -> kept["User-Agent"] = value
                name.equals("Cookie", ignoreCase = true) -> kept["Cookie"] = value
            }
        }
        profile = kept
        cookieHost = host?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        AppLog.i("Proxy", "upstream profile set ${AppLog.headerSummary(kept)}")
    }

    /** Starts the proxy (or restarts it if the LAN IP changed) and returns the current session. */
    suspend fun ensureStarted(): Session? = mutex.withLock {
        val ip = NetworkUtils.localIpv4Address()
        val existing = session
        if (existing != null && ip == existing.lanIp && serverSocket?.isClosed == false) {
            existing
        } else {
            stopInternal()
            if (ip == null) {
                AppLog.w("Proxy", "no Wi-Fi/Ethernet IPv4 address; proxy not started")
                null
            } else {
                startServer(ip)
            }
        }
    }

    private fun startServer(ip: String): Session? = try {
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName(ip), 0), 64)
        val token = randomToken()
        val newSession = Session(ip, socket.localPort, token)
        serverSocket = socket
        session = newSession
        acceptJob = scope.launch { acceptLoop(socket, newSession) }
        AppLog.i("Proxy", "listening on http://$ip:${socket.localPort}/<token> tokenLen=${token.length}")
        newSession
    } catch (e: Exception) {
        AppLog.e("Proxy", "failed to start on $ip", e)
        null
    }

    private fun stopInternal() {
        session = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private suspend fun acceptLoop(socket: ServerSocket, active: Session) {
        while (!socket.isClosed) {
            val clientSocket = try {
                socket.accept()
            } catch (e: Exception) {
                if (!socket.isClosed) AppLog.w("Proxy", "accept failed: ${e.javaClass.simpleName}: ${e.message}")
                break
            }
            scope.launch { handleClient(clientSocket, active) }
        }
    }

    private fun handleClient(socket: Socket, active: Session) {
        try {
            socket.soTimeout = 20_000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream(), 8192)
            val output = BufferedOutputStream(socket.getOutputStream(), 32 * 1024)
            val requestLine = readLine(input) ?: return
            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.US)] = line.substring(colon + 1).trim()
                }
            }
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeBytes(output, 400, "Bad Request", "text/plain", "Bad request".toByteArray(), false)
                return
            }
            val method = parts[0].uppercase(Locale.US)
            val target = normalizeTarget(parts[1])
            val queryIndex = target.indexOf('?')
            val path = if (queryIndex >= 0) target.substring(0, queryIndex) else target
            val query = if (queryIndex >= 0) target.substring(queryIndex + 1) else ""
            val prefix = "/${active.token}/"
            if (!path.startsWith(prefix)) {
                AppLog.w("Proxy", "rejected request ${AppLog.safeUrl("http://local$path")} (missing or wrong session token)")
                writeBytes(output, 403, "Forbidden", "text/plain", "Forbidden".toByteArray(), method == "HEAD")
                return
            }
            if (method == "OPTIONS") {
                val cors = LinkedHashMap<String, String>()
                cors.putAll(corsHeaders())
                if (headers["access-control-request-private-network"] == "true") {
                    cors["Access-Control-Allow-Private-Network"] = "true"
                }
                writeHead(output, 204, "No Content", cors)
                return
            }
            if (method != "GET" && method != "HEAD") {
                writeBytes(output, 405, "Method Not Allowed", "text/plain", "Method not allowed".toByteArray(), false)
                return
            }
            val headOnly = method == "HEAD"
            val params = try {
                parseQuery(query)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (params == null) {
                writeBytes(output, 400, "Bad Request", "text/plain", "Bad query".toByteArray(), headOnly)
                return
            }
            when (path.substring(prefix.length)) {
                "proxy" -> {
                    val url = params["url"]
                    if (url.isNullOrBlank()) {
                        writeBytes(output, 400, "Bad Request", "text/plain", "Missing url".toByteArray(), headOnly)
                    } else {
                        handleProxy(output, active, url, headers, headOnly)
                    }
                }
                "local" -> {
                    val uri = params["uri"]
                    if (uri.isNullOrBlank()) {
                        writeBytes(output, 400, "Bad Request", "text/plain", "Missing uri".toByteArray(), headOnly)
                    } else {
                        handleLocal(output, uri, headers, headOnly)
                    }
                }
                "art" -> {
                    val art = AudioArtwork.png(context)
                    AppLog.d("Proxy", "served audio artwork len=${art.size}")
                    writeBytes(
                        output,
                        200,
                        "OK",
                        "image/png",
                        art,
                        headOnly,
                        mapOf("Cache-Control" to "public, max-age=86400"),
                    )
                }
                else -> writeBytes(output, 404, "Not Found", "text/plain", "Not found".toByteArray(), headOnly)
            }
        } catch (_: SocketException) {
            // Client went away.
        } catch (e: Exception) {
            AppLog.w("Proxy", "connection error: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun handleProxy(
        output: OutputStream,
        active: Session,
        url: String,
        clientHeaders: Map<String, String>,
        headOnly: Boolean,
    ) {
        val parsed = url.toHttpUrlOrNull()
        if (parsed == null) {
            writeBytes(output, 400, "Bad Request", "text/plain", "Invalid url".toByteArray(), headOnly)
            return
        }
        val builder = Request.Builder().url(parsed)
        for ((name, value) in profile) {
            // Never forward the site session cookie to a different host (for example a CDN).
            if (name.equals("Cookie", ignoreCase = true) && !parsed.host.equals(cookieHost, ignoreCase = true)) {
                continue
            }
            builder.header(name, value)
        }
        clientHeaders["range"]?.let { builder.header("Range", it) }
        if (headOnly) builder.head()
        val call = client.newCall(builder.build())
        try {
            call.execute().use { response ->
                val contentType = response.header("Content-Type")
                    ?: response.body?.contentType()?.toString()
                    ?: "application/octet-stream"
                if (!response.isSuccessful) {
                    AppLog.w(
                        "Proxy",
                        "upstream ${response.code} ${AppLog.safeUrl(url)} range=${clientHeaders["range"] ?: "-"}",
                    )
                    writeBytes(
                        output,
                        response.code.coerceIn(400, 599),
                        "Upstream Error",
                        "text/plain",
                        "Upstream returned ${response.code}".toByteArray(),
                        headOnly,
                    )
                    return
                }
                val pathLower = parsed.encodedPath.lowercase(Locale.US)
                val declaredHls = pathLower.endsWith(".m3u8") || pathLower.endsWith(".m3u") ||
                    MediaUrlMatcher.isHlsMime(contentType)
                if (headOnly) {
                    val headers = LinkedHashMap<String, String>()
                    headers.putAll(corsHeaders())
                    headers["Content-Type"] = if (declaredHls) "application/vnd.apple.mpegurl" else contentType
                    response.header("Content-Length")?.let { headers["Content-Length"] = it }
                    response.header("Content-Range")?.let { headers["Content-Range"] = it }
                    response.header("Accept-Ranges")?.let { headers["Accept-Ranges"] = it }
                    writeHead(output, response.code, "OK", headers)
                    return
                }
                val body = response.body
                if (body == null) {
                    writeBytes(output, 502, "Bad Gateway", "text/plain", "Empty upstream body".toByteArray(), false)
                    return
                }
                val contentLength = body.contentLength()
                val looksPlaylist = declaredHls || looksLikePlaylist(response, contentLength)
                if (looksPlaylist) {
                    if (contentLength > MAX_PLAYLIST_BYTES) {
                        AppLog.w("Proxy", "playlist too large ($contentLength bytes) ${AppLog.safeUrl(url)}")
                        writeBytes(output, 502, "Bad Gateway", "text/plain", "Playlist too large".toByteArray(), false)
                        return
                    }
                    val playlistText = body.string()
                    val finalUrl = response.request.url.toString()
                    val rewritten = HlsPlaylistRewriter.rewrite(playlistText, finalUrl) { child -> active.proxyUrl(child) }
                    val bytes = rewritten.toByteArray(Charsets.UTF_8)
                    AppLog.d("Proxy", "rewrote HLS playlist (${bytes.size} bytes) ${AppLog.safeUrl(url)}")
                    writeBytes(
                        output,
                        200,
                        "OK",
                        "application/vnd.apple.mpegurl",
                        bytes,
                        false,
                        mapOf("Cache-Control" to "no-cache"),
                    )
                    return
                }
                val headers = LinkedHashMap<String, String>()
                headers.putAll(corsHeaders())
                headers["Content-Type"] = contentType
                response.header("Content-Length")?.let { headers["Content-Length"] = it }
                response.header("Content-Range")?.let { headers["Content-Range"] = it }
                response.header("Accept-Ranges")?.let { headers["Accept-Ranges"] = it }
                writeHead(output, response.code, if (response.code == 206) "Partial Content" else "OK", headers)
                AppLog.d(
                    "Proxy",
                    "stream ${response.code} ${AppLog.safeUrl(url)} ct=${contentType.substringBefore(';')} " +
                        "len=${response.header("Content-Length") ?: "?"} range=${clientHeaders["range"] ?: "-"}",
                )
                streamBody(response, output, call)
            }
        } catch (e: IOException) {
            AppLog.w("Proxy", "upstream fetch failed ${AppLog.safeUrl(url)}: ${e.javaClass.simpleName}: ${e.message}")
            runCatching { writeBytes(output, 502, "Bad Gateway", "text/plain", "Upstream fetch failed".toByteArray(), headOnly) }
        }
    }

    private fun looksLikePlaylist(response: Response, contentLength: Long): Boolean {
        if (contentLength > MAX_PLAYLIST_BYTES) return false
        return try {
            response.peekBody(16).string().trimStart().startsWith("#EXTM3U")
        } catch (_: Exception) {
            false
        }
    }

    private fun streamBody(response: Response, output: OutputStream, call: Call) {
        val body = response.body ?: return
        val buffer = ByteArray(32 * 1024)
        try {
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        } catch (_: IOException) {
            call.cancel()
        }
    }

    private fun handleLocal(output: OutputStream, uriString: String, clientHeaders: Map<String, String>, headOnly: Boolean) {
        val uri = uriString.toUri()
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "content" && scheme != "file") {
            writeBytes(output, 400, "Bad Request", "text/plain", "Unsupported uri".toByteArray(), headOnly)
            return
        }
        val resolver = context.contentResolver
        val name = uri.lastPathSegment ?: ""
        val mime = resolver.getType(uri) ?: MediaUrlMatcher.mimeForName(name) ?: "application/octet-stream"
        val size = resolveSize(uri)
        var start = 0L
        var end = if (size != null && size > 0) size - 1 else -1L
        var partial = false
        val rangeHeader = clientHeaders["range"]
        if (rangeHeader != null && size != null && size > 0) {
            val range = HttpRange.parse(rangeHeader, size)
            if (range == null) {
                val headers = LinkedHashMap<String, String>()
                headers.putAll(corsHeaders())
                headers["Content-Type"] = "text/plain"
                headers["Content-Range"] = "bytes */$size"
                headers["Content-Length"] = "0"
                writeHead(output, 416, "Range Not Satisfiable", headers)
                return
            }
            start = range.first
            end = range.last
            partial = true
        }
        val input: InputStream? = try {
            resolver.openInputStream(uri)
        } catch (_: Exception) {
            null
        }
        if (input == null) {
            writeBytes(output, 404, "Not Found", "text/plain", "File not available".toByteArray(), headOnly)
            return
        }
        val stream: InputStream = input
        if (start > 0 && !skipFully(stream, start)) {
            runCatching { stream.close() }
            writeBytes(output, 416, "Range Not Satisfiable", "text/plain", "Cannot seek".toByteArray(), headOnly)
            return
        }
        val length = if (size != null && size > 0) end - start + 1 else null
        val headers = LinkedHashMap<String, String>()
        headers.putAll(corsHeaders())
        headers["Content-Type"] = mime
        headers["Accept-Ranges"] = "bytes"
        if (length != null) headers["Content-Length"] = length.toString()
        if (partial && size != null) headers["Content-Range"] = "bytes $start-$end/$size"
        writeHead(output, if (partial) 206 else 200, if (partial) "Partial Content" else "OK", headers)
        AppLog.d("Proxy", "local ${if (partial) "206" else "200"} len=${length ?: "?"} start=$start end=$end mime=$mime")
        if (headOnly) {
            runCatching { stream.close() }
            return
        }
        try {
            val buffer = ByteArray(32 * 1024)
            var remaining = length ?: -1L
            while (true) {
                val want = if (remaining >= 0) minOf(buffer.size.toLong(), remaining).toInt() else buffer.size
                if (want == 0) break
                val read = stream.read(buffer, 0, want)
                if (read == -1) break
                output.write(buffer, 0, read)
                if (remaining >= 0) remaining -= read
            }
            output.flush()
        } catch (_: IOException) {
            // Client disconnected.
        } finally {
            runCatching { stream.close() }
        }
    }

    private fun resolveSize(uri: Uri): Long? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: return null
            val file = File(path)
            return if (file.exists()) file.length() else null
        }
        val resolver = context.contentResolver
        try {
            resolver.openAssetFileDescriptor(uri, "r")?.let { afd ->
                val length = afd.length
                runCatching { afd.close() }
                if (length >= 0) return length
            }
        } catch (_: Exception) {
            // Fall through to the cursor query.
        }
        try {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) {
                        val value = cursor.getLong(index)
                        if (value >= 0) return value
                    }
                }
            }
        } catch (_: Exception) {
            // Size unknown: stream without Range support.
        }
        return null
    }

    private fun skipFully(input: InputStream, bytes: Long): Boolean {
        var remaining = bytes
        val scratch = ByteArray(16 * 1024)
        while (remaining > 0) {
            val skipped = try {
                input.skip(remaining)
            } catch (_: IOException) {
                return false
            }
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val read = try {
                    input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                } catch (_: IOException) {
                    return false
                }
                if (read == -1) return false
                remaining -= read
            }
        }
        return true
    }

    private fun readLine(input: InputStream): String? {
        val out = StringBuilder(128)
        while (true) {
            val value = input.read()
            if (value == -1) return if (out.isEmpty()) null else out.toString()
            if (value == '\n'.code) return out.toString().trimEnd('\r')
            if (out.length >= MAX_LINE_LENGTH) return out.toString()
            out.append(value.toChar())
        }
    }

    private fun normalizeTarget(raw: String): String {
        if (!raw.startsWith("http://", ignoreCase = true) && !raw.startsWith("https://", ignoreCase = true)) return raw
        return runCatching {
            val uri = URI(raw)
            (uri.rawPath ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
        }.getOrDefault(raw)
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val index = part.indexOf('=')
            val rawKey = if (index >= 0) part.substring(0, index) else part
            val rawValue = if (index >= 0) part.substring(index + 1) else ""
            out[URLDecoder.decode(rawKey, "UTF-8")] = URLDecoder.decode(rawValue, "UTF-8")
        }
        return out
    }

    private fun corsHeaders(): Map<String, String> = linkedMapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
        "Access-Control-Allow-Headers" to
            "Range, Origin, Accept, Content-Type, Access-Control-Request-Headers, Access-Control-Request-Method",
        "Access-Control-Expose-Headers" to "Content-Length, Content-Range, Content-Type, Accept-Ranges",
        "Access-Control-Max-Age" to "86400",
    )

    private fun writeHead(output: OutputStream, status: Int, reason: String, headers: Map<String, String>) {
        val sb = StringBuilder(256)
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
        for ((name, value) in headers) {
            sb.append(name).append(": ").append(value).append("\r\n")
        }
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    private fun writeBytes(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        headOnly: Boolean,
        extra: Map<String, String> = emptyMap(),
    ) {
        val headers = LinkedHashMap<String, String>()
        headers.putAll(corsHeaders())
        headers["Content-Type"] = contentType
        headers.putAll(extra)
        headers["Content-Length"] = body.size.toString()
        writeHead(output, status, reason, headers)
        if (!headOnly && body.isNotEmpty()) {
            output.write(body)
            output.flush()
        }
    }

    private fun randomToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_PLAYLIST_BYTES = 5L * 1024 * 1024
        private const val MAX_LINE_LENGTH = 16 * 1024

        fun encodeQueryValue(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
