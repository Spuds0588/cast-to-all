package dev.casttoall.app.proxy

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Rewrites an HLS playlist so every variant playlist, key, map, and media segment is fetched
 * through the local proxy. Non-HTTP URIs (for example FairPlay `skd://`) stay untouched.
 */
object HlsPlaylistRewriter {
    private val URI_ATTRIBUTE = Regex("URI=\"([^\"]*)\"")

    fun rewrite(playlist: String, baseUrl: String, toProxy: (String) -> String): String {
        val base = baseUrl.toHttpUrlOrNull()
        val lines = playlist.split('\n')
        val out = StringBuilder(playlist.length + 256)
        for ((index, rawLine) in lines.withIndex()) {
            val line = rawLine.trimEnd('\r')
            val trimmed = line.trim()
            val rewritten = when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") -> if (trimmed.startsWith("#EXT")) rewriteAttributes(line, base, toProxy) else line
                else -> {
                    val resolved = resolve(base, trimmed)
                    if (resolved != null) toProxy(resolved) else line
                }
            }
            out.append(rewritten)
            if (index < lines.size - 1) out.append('\n')
        }
        return out.toString()
    }

    private fun rewriteAttributes(line: String, base: HttpUrl?, toProxy: (String) -> String): String {
        if (!line.contains("URI=\"")) return line
        return URI_ATTRIBUTE.replace(line) { match ->
            val resolved = resolve(base, match.groupValues[1])
            if (resolved != null) "URI=\"${toProxy(resolved)}\"" else match.value
        }
    }

    private fun resolve(base: HttpUrl?, reference: String): String? {
        if (base == null) return null
        val ref = reference.trim()
        if (ref.isEmpty()) return null
        return try {
            base.resolve(ref)?.toString()
        } catch (_: Exception) {
            null
        }
    }

    /** Resolves an HTTP(S) reference against a base URL; returns null for other schemes. */
    fun resolveHttp(baseUrl: String, reference: String): String? =
        resolve(baseUrl.toHttpUrlOrNull(), reference)
}
