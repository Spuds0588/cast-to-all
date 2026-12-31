package dev.casttoall.app.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import dev.casttoall.app.util.MediaKind
import dev.casttoall.app.util.MediaUrlMatcher
import java.io.Closeable
import java.io.IOException
import java.net.URLDecoder
import java.util.EnumSet
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Connection details for one SMB share. Credentials stay in memory and are never logged. */
data class SmbTarget(
    val host: String,
    val port: Int = 445,
    val username: String = "",
    val password: String = "",
    val share: String,
    val dir: String = "",
)

/** One file added from an SMB share; [id] is a random local handle for the proxy. */
data class SmbEntry(
    val id: String,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val share: String,
    val path: String,
    val name: String,
    val mimeType: String,
    val kind: MediaKind,
    val title: String,
)

/** One folder or media file in a share listing. */
data class SmbListItem(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
) {
    val mimeType: String? get() = if (isDirectory) null else MediaUrlMatcher.mimeForName(name)
}

/** Open SMB file with random-access reads for HTTP Range streaming. */
class SmbFileHandle internal constructor(
    private val client: SMBClient,
    private val connection: Connection,
    private val session: Session,
    private val share: DiskShare,
    private val file: File,
) : Closeable {
    val length: Long = file.length

    fun read(buffer: ByteArray, fileOffset: Long, offset: Int, length: Int): Int =
        file.read(buffer, fileOffset, offset, length)

    override fun close() {
        runCatching { file.close() }
        runCatching { share.close() }
        runCatching { session.close() }
        runCatching { connection.close() }
        runCatching { client.close() }
    }
}

/** Pure SMB address helpers shared by the browser and input parsing. */
object SmbUri {
    data class Parsed(
        val server: String,
        val port: Int,
        val username: String,
        val password: String,
        val share: String,
        val path: String,
    )

    /** Parses host[:port], including bracketed IPv6. Returns null when blank or invalid. */
    fun parseServer(raw: String): Pair<String, Int>? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end <= 1) return null
            val host = value.substring(1, end)
            val rest = value.substring(end + 1)
            return when {
                rest.isEmpty() -> host to 445
                rest.startsWith(":") -> {
                    val port = rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                    host to port
                }
                else -> null
            }
        }
        val colon = value.lastIndexOf(':')
        if (colon > 0 && value.indexOf(':') == colon) {
            val port = value.substring(colon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return value.substring(0, colon) to port
        }
        if (value.contains(':')) return null
        if (value.any { it.isWhitespace() || it == '/' || it == '\\' }) return null
        return value to 445
    }

    /** Normalizes a slash or backslash path into backslash-separated segments. */
    fun normalizePath(raw: String): String = raw.replace('/', '\\').trim('\\')
        .split('\\')
        .filter { it.isNotEmpty() && it != "." && it != ".." }
        .joinToString("\\")

    /** Splits "share/folder/file.mp4" into share name and normalized inner path. */
    fun splitSharePath(raw: String): Pair<String, String> {
        val parts = raw.replace('/', '\\').trim('\\')
            .split('\\')
            .filter { it.isNotEmpty() && it != "." && it != ".." }
        if (parts.isEmpty()) return "" to ""
        return parts.first() to parts.drop(1).joinToString("\\")
    }

    fun parentPath(path: String): String {
        val normalized = normalizePath(path)
        val index = normalized.lastIndexOf('\\')
        return if (index <= 0) "" else normalized.substring(0, index)
    }

    fun join(dir: String, name: String): String {
        val parent = normalizePath(dir)
        return if (parent.isEmpty()) name else "$parent\\$name"
    }

    fun serverText(host: String, port: Int): String =
        if (port == 445) host else "$host:$port"

    /** Parses smb://[user[:password]@]host[:port]/share[/folder/file]. */
    fun parse(raw: String): Parsed? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("smb://", ignoreCase = true)) return null
        val rest = trimmed.substring(6)
        val slash = rest.indexOf('/')
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val rawPath = if (slash >= 0) rest.substring(slash + 1) else ""
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at) else ""
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        val server = parseServer(hostPort) ?: return null
        val username = if (at >= 0) decode(userInfo.substringBefore(':')).trim() else ""
        val password = if (at >= 0 && ':' in userInfo) decode(userInfo.substringAfter(':')) else ""
        val segments = rawPath.split('/').filter { it.isNotEmpty() }
        val share = segments.firstOrNull()?.let { decode(it).trim() }.orEmpty()
        val path = segments.drop(1)
            .filter { it != "." && it != ".." }
            .joinToString("\\") { decode(it) }
        return Parsed(server.first, server.second, username, password, share, normalizePath(path))
    }

    private fun decode(value: String): String = runCatching {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(value)
}

/**
 * In-memory registry of picked SMB files plus smbj helpers. Every operation opens a short-lived
 * connection so nothing leaks after a cast stops; the proxy opens its own handle for each Range
 * request.
 */
class SmbMediaManager {
    private val entries = ConcurrentHashMap<String, SmbEntry>()

    fun addEntry(target: SmbTarget, path: String, name: String, mimeType: String): SmbEntry {
        val normalized = SmbUri.normalizePath(path)
        val kind = MediaUrlMatcher.kindForMime(mimeType)
        val id = UUID.randomUUID().toString().replace("-", "").take(16)
        val entry = SmbEntry(
            id = id,
            host = target.host,
            port = target.port,
            username = target.username,
            password = target.password,
            share = target.share,
            path = normalized,
            name = name,
            mimeType = mimeType,
            kind = kind,
            title = name.ifBlank { MediaUrlMatcher.titleFromUrl(normalized) },
        )
        entries[id] = entry
        return entry
    }

    fun entry(id: String): SmbEntry? = entries[id]

    fun remove(id: String) {
        entries.remove(id)
    }

    fun listDirectory(target: SmbTarget, dir: String = ""): List<SmbListItem> =
        withShare(target) { share ->
            val path = SmbUri.normalizePath(dir)
            val listing = share.list(path)
            listing.mapNotNull { info ->
                val name = info.fileName ?: return@mapNotNull null
                if (name == "." || name == "..") return@mapNotNull null
                val directory = info.fileAttributes and DIRECTORY_ATTRIBUTE != 0L
                SmbListItem(
                    name = name,
                    path = SmbUri.join(path, name),
                    isDirectory = directory,
                    size = if (directory) 0L else info.endOfFile.coerceAtLeast(0L),
                )
            }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
        }

    fun statFile(target: SmbTarget, path: String): Long = withShare(target) { share ->
        openShareFile(share, path).use { it.length }
    }

    fun open(entry: SmbEntry): SmbFileHandle {
        val client = newClient()
        var connection: Connection? = null
        var session: Session? = null
        var share: DiskShare? = null
        var file: File? = null
        try {
            connection = client.connect(entry.host, entry.port)
            session = connection.authenticate(auth(entry.username, entry.password))
            val connected = session.connectShare(entry.share) as? DiskShare
                ?: throw IOException("Not a disk share")
            share = connected
            file = openShareFile(connected, entry.path)
            return SmbFileHandle(client, connection, session, connected, file)
        } catch (e: Exception) {
            runCatching { file?.close() }
            runCatching { share?.close() }
            runCatching { session?.close() }
            runCatching { connection?.close() }
            runCatching { client.close() }
            throw e
        }
    }

    private fun <T> withShare(target: SmbTarget, block: (DiskShare) -> T): T {
        val client = newClient()
        var connection: Connection? = null
        var session: Session? = null
        var share: DiskShare? = null
        try {
            connection = client.connect(target.host, target.port)
            session = connection.authenticate(auth(target.username, target.password))
            val connected = session.connectShare(target.share) as? DiskShare
                ?: throw IOException("Not a disk share")
            share = connected
            return block(connected)
        } finally {
            runCatching { share?.close() }
            runCatching { session?.close() }
            runCatching { connection?.close() }
            runCatching { client.close() }
        }
    }

    private fun openShareFile(share: DiskShare, path: String): File {
        val normalized = SmbUri.normalizePath(path)
        if (normalized.isEmpty()) throw IOException("Empty path")
        return share.openFile(
            normalized,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            null,
        )
    }

    private fun newClient(): SMBClient = SMBClient(
        SmbConfig.builder()
            .withTimeout(10, TimeUnit.SECONDS)
            .withSoTimeout(15, TimeUnit.SECONDS)
            .build(),
    )

    private fun auth(username: String, password: String): AuthenticationContext {
        val trimmed = username.trim()
        if (trimmed.isEmpty()) {
            return if (password.isEmpty()) {
                AuthenticationContext.anonymous()
            } else {
                AuthenticationContext("", password.toCharArray(), "")
            }
        }
        val slash = trimmed.indexOf('\\')
        return if (slash > 0 && slash < trimmed.length - 1) {
            AuthenticationContext(
                trimmed.substring(slash + 1),
                password.toCharArray(),
                trimmed.substring(0, slash),
            )
        } else {
            AuthenticationContext(trimmed, password.toCharArray(), "")
        }
    }

    companion object {
        private const val DIRECTORY_ATTRIBUTE = 0x10L
    }
}
