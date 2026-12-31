package dev.casttoall.app.util

import java.net.URI
import java.util.Locale

/**
 * Finds icon and social image URLs in a page's HTML so an audio cast from a web source can show
 * the site's favicon or logo instead of the generic headphones artwork. Pure parsing; no network.
 * Results are ordered best first: apple-touch icons, regular icons (largest first), then social
 * images (og:image / twitter:image). Relative links are resolved against [baseUrl].
 */
object PageIcons {
    private val LINK_TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val META_TAG = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ATTR = Regex(
        "([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))",
    )
    private val SOCIAL_KEYS = setOf(
        "og:image",
        "og:image:url",
        "og:image:secure_url",
        "twitter:image",
        "twitter:image:src",
    )

    private data class Entry(val url: String, val group: Int, val size: Int, val order: Int)

    fun parse(html: String, baseUrl: String): List<String> {
        val entries = ArrayList<Entry>()
        var order = 0
        for (match in LINK_TAG.findAll(html)) {
            val attrs = attributes(match.value)
            val rel = attrs["rel"]?.lowercase(Locale.US) ?: continue
            if (rel.contains("mask-icon")) continue
            val tokens = rel.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
            val apple = tokens.any { it.startsWith("apple-touch-icon") }
            val icon = tokens.any { it == "icon" }
            if (!apple && !icon) continue
            val type = attrs["type"].orEmpty().lowercase(Locale.US)
            if (type.contains("svg")) continue
            val href = attrs["href"] ?: continue
            val url = resolve(baseUrl, href) ?: continue
            val size = if (apple) sizeOf(attrs["sizes"], 180) else sizeOf(attrs["sizes"], 32)
            entries.add(Entry(url, if (apple) 0 else 1, size, order++))
        }
        for (match in META_TAG.findAll(html)) {
            val attrs = attributes(match.value)
            val key = (attrs["property"] ?: attrs["name"] ?: continue).lowercase(Locale.US)
            if (key !in SOCIAL_KEYS) continue
            val url = resolve(baseUrl, attrs["content"] ?: continue) ?: continue
            entries.add(Entry(url, 2, 0, order++))
        }
        return entries
            .sortedWith(compareBy<Entry> { it.group }.thenByDescending { it.size }.thenBy { it.order })
            .map { it.url }
            .distinct()
    }

    private fun attributes(tag: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (match in ATTR.findAll(tag)) {
            val name = match.groupValues[1].lowercase(Locale.US)
            val raw = match.groupValues[2].ifEmpty { match.groupValues[3].ifEmpty { match.groupValues[4] } }
            if (raw.isNotEmpty() && !map.containsKey(name)) map[name] = raw
        }
        return map
    }

    private fun resolve(baseUrl: String, raw: String): String? {
        val href = unescape(raw.trim())
        if (href.isEmpty()) return null
        val lower = href.lowercase(Locale.US)
        if (lower.startsWith("data:") || lower.startsWith("javascript:") || lower.startsWith("blob:")) return null
        val path = lower.substringBefore('?').substringBefore('#')
        if (path.endsWith(".svg") || path.endsWith(".svgz")) return null
        val uri = runCatching { URI(baseUrl).resolve(href) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return uri.toString()
    }

    private fun sizeOf(value: String?, fallback: Int): Int {
        if (value.isNullOrBlank()) return fallback
        val text = value.lowercase(Locale.US).trim()
        if (text == "any") return 512
        var best = 0
        for (token in text.split(Regex("\\s+"))) {
            val parts = token.split('x')
            val width = parts.getOrNull(0)?.toIntOrNull()
            val height = parts.getOrNull(1)?.toIntOrNull() ?: width
            if (width != null && height != null) best = maxOf(best, maxOf(width, height))
        }
        return if (best > 0) best else fallback
    }

    private fun unescape(value: String): String = value
        .replace("&amp;", "&")
        .replace("&#38;", "&")
        .replace("&#x26;", "&", ignoreCase = true)
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
}
