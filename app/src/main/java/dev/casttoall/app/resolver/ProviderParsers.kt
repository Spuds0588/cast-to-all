package dev.casttoall.app.resolver

import dev.casttoall.app.util.MediaKind
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/** One playable stream found on a supported video site. [url] is resolved at open time. */
data class ResolvedMedia(
    val title: String,
    val url: String,
    val mimeType: String,
    val kind: MediaKind,
    val headers: Map<String, String> = emptyMap(),
    val proxied: Boolean = true,
)

/** Playability answer from YouTube's player endpoint. */
data class YouTubePlayer(
    val status: String,
    val reason: String,
    val title: String,
    val hlsUrl: String?,
    val muxedUrl: String?,
)

/** Title and token fields from a Twitch video or live-stream access query. */
data class TwitchAccess(
    val title: String?,
    val signature: String?,
    val value: String?,
)

/**
 * Pure parsers for the supported sites' public responses. No network and no Android APIs, so
 * every format is covered by unit tests with saved fixture text.
 */
object ProviderParsers {
    private const val HLS_MIME = "application/x-mpegurl"
    private const val MP4_MIME = "video/mp4"
    private const val MAX_TITLE = 120

    fun cleanTitle(raw: String?, fallback: String): String {
        val text = decodeHtmlEntities(raw.orEmpty())
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isEmpty()) return fallback
        return if (text.length > MAX_TITLE) text.take(MAX_TITLE - 1).trimEnd() + "…" else text
    }

    /** Decodes common and numeric entities, including double-escaped titles (for example TikTok). */
    private fun decodeHtmlEntities(input: String): String {
        var text = input
        val decimal = Regex("&#(\\d{1,7});")
        val hex = Regex("&#[xX]([0-9a-fA-F]{1,6});")
        repeat(2) {
            text = text
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace(decimal) { m -> codePoint(m.groupValues[1].toIntOrNull(), m.value) }
                .replace(hex) { m -> codePoint(m.groupValues[1].toIntOrNull(16), m.value) }
        }
        return text
    }

    private fun codePoint(value: Int?, original: String): String =
        if (value != null && Character.isValidCodePoint(value)) {
            String(Character.toChars(value))
        } else {
            original
        }

    // ---------------------------------------------------------------- YouTube

    fun parseYouTubePlayer(json: String): YouTubePlayer? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val status = root.optJSONObject("playabilityStatus")
        val stream = root.optJSONObject("streamingData")
        val details = root.optJSONObject("videoDetails")
        var bestUrl: String? = null
        var bestHeight = -1
        val formats = stream?.optJSONArray("formats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val format = formats.optJSONObject(i) ?: continue
                val mime = string(format, "mimeType").orEmpty()
                val url = string(format, "url")?.takeIf { it.startsWith("https://") } ?: continue
                if (!mime.startsWith("video/mp4")) continue
                if (!mime.contains("avc1") || !mime.contains("mp4a")) continue
                val height = format.optInt("height", 0)
                if (height > bestHeight) {
                    bestHeight = height
                    bestUrl = url
                }
            }
        }
        return YouTubePlayer(
            status = string(status, "status").orEmpty(),
            reason = string(status, "reason").orEmpty(),
            title = string(details, "title").orEmpty(),
            hlsUrl = string(stream, "hlsManifestUrl")?.takeIf { it.startsWith("https://") },
            muxedUrl = bestUrl,
        )
    }

    // ---------------------------------------------------------------- Vimeo

    fun parseVimeoConfig(json: String, fallbackTitle: String): ResolvedMedia? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val title = cleanTitle(string(root.optJSONObject("video"), "title"), fallbackTitle)
        val request = root.optJSONObject("request") ?: return null
        val files = request.optJSONObject("files") ?: return null
        var bestProgressive: String? = null
        var bestHeight = -1
        val progressive = files.optJSONArray("progressive")
        if (progressive != null) {
            for (i in 0 until progressive.length()) {
                val item = progressive.optJSONObject(i) ?: continue
                val url = string(item, "url")?.takeIf { it.startsWith("https://") } ?: continue
                val height = heightFromQuality(string(item, "quality")) ?: item.optInt("height", 0)
                if (height in 1..1080 && height > bestHeight) {
                    bestHeight = height
                    bestProgressive = url
                }
            }
        }
        if (bestProgressive != null) {
            return ResolvedMedia(title, bestProgressive, MP4_MIME, MediaKind.VIDEO)
        }
        // DRM-protected videos (FairPlay/Widevine) have no playable clear stream.
        if ((request.optJSONObject("drm")?.length() ?: 0) > 0) return null
        val hls = files.optJSONObject("hls") ?: return null
        val cdns = hls.optJSONObject("cdns")
        val defaultName = string(hls, "default_cdn")
        val cdn = (if (defaultName != null) cdns?.optJSONObject(defaultName) else null)
            ?: cdns?.let { map ->
                map.keys().asSequence().mapNotNull { map.optJSONObject(it) }.firstOrNull()
            }
        val url = (string(cdn, "avc_url") ?: string(cdn, "url"))
            ?.takeIf { it.startsWith("https://") } ?: return null
        return ResolvedMedia(title, url, HLS_MIME, MediaKind.HLS)
    }

    /** True when the config has DRM systems and no progressive MP4 fallback. */
    fun vimeoIsDrmOnly(json: String): Boolean {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return false
        val request = root.optJSONObject("request") ?: return false
        if ((request.optJSONObject("drm")?.length() ?: 0) == 0) return false
        val progressive = request.optJSONObject("files")?.optJSONArray("progressive")
        val hasProgressive = progressive != null &&
            (0 until progressive.length()).any { progressive.optJSONObject(it) != null }
        return !hasProgressive
    }

    /** Reads `window.playerConfig = {...}` from a Vimeo player page. */
    fun parseVimeoPlayerPage(html: String, fallbackTitle: String): ResolvedMedia? {
        val marker = html.indexOf("window.playerConfig")
        if (marker < 0) return null
        val eq = html.indexOf('=', marker)
        if (eq < 0) return null
        var start = eq + 1
        while (start < html.length && html[start].isWhitespace()) start++
        if (start >= html.length || html[start] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (i in start until html.length) {
            val c = html[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            end = i + 1
                            break
                        }
                    }
                }
            }
        }
        if (end < 0) return null
        return parseVimeoConfig(html.substring(start, end), fallbackTitle)
    }

    private fun heightFromQuality(quality: String?): Int? =
        quality?.lowercase(Locale.US)?.filter(Char::isDigit)?.toIntOrNull()

    // ---------------------------------------------------------------- Dailymotion

    fun parseDailymotionMetadata(json: String, fallbackTitle: String): ResolvedMedia? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (root.optJSONObject("error") != null) return null
        val title = cleanTitle(string(root, "title"), fallbackTitle)
        val qualities = root.optJSONObject("qualities") ?: return null
        var hls: String? = null
        var mp4: String? = null
        var mp4Height = -1
        for (key in qualities.keys()) {
            val list = qualities.optJSONArray(key) ?: continue
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val type = string(item, "type").orEmpty().lowercase(Locale.US)
                val url = string(item, "url")?.takeIf { it.startsWith("https://") } ?: continue
                if (type.contains("mpegurl") || url.contains(".m3u8", ignoreCase = true)) {
                    if (hls == null) hls = url
                } else if (type.startsWith("video/") || url.contains(".mp4", ignoreCase = true)) {
                    val height = heightFromQuality(key) ?: 0
                    if (height > mp4Height) {
                        mp4Height = height
                        mp4 = url
                    }
                }
            }
        }
        if (mp4 != null) return ResolvedMedia(title, mp4, MP4_MIME, MediaKind.VIDEO)
        if (hls != null) return ResolvedMedia(title, hls, HLS_MIME, MediaKind.HLS)
        return null
    }

    // ---------------------------------------------------------------- Twitch

    fun parseTwitchClip(json: String, fallbackTitle: String): ResolvedMedia? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val clip = root.optJSONObject("data")?.optJSONObject("clip") ?: return null
        val title = cleanTitle(string(clip, "title"), fallbackTitle)
        val token = clip.optJSONObject("playbackAccessToken")
        val signature = string(token, "signature")
        val value = string(token, "value")
        val qualities = clip.optJSONArray("videoQualities")
        var bestUrl: String? = null
        var bestQuality = -1
        if (qualities != null) {
            for (i in 0 until qualities.length()) {
                val item = qualities.optJSONObject(i) ?: continue
                val url = string(item, "sourceURL")?.takeIf { it.startsWith("https://") } ?: continue
                val quality = string(item, "quality")?.toIntOrNull() ?: 0
                if (quality > bestQuality) {
                    bestQuality = quality
                    bestUrl = url
                }
            }
        }
        if (bestUrl == null) return null
        val fullUrl = if (signature != null && value != null) {
            val separator = if (bestUrl.contains('?')) '&' else '?'
            "$bestUrl${separator}sig=${encode(signature)}&token=${encode(value)}"
        } else {
            bestUrl
        }
        return ResolvedMedia(title, fullUrl, MP4_MIME, MediaKind.VIDEO)
    }

    fun parseTwitchVideo(json: String): TwitchAccess? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val video = root.optJSONObject("data")?.optJSONObject("video") ?: return null
        return access(video, string(video, "title"))
    }

    fun parseTwitchLive(json: String): TwitchAccess? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val token = root.optJSONObject("data")?.optJSONObject("streamPlaybackAccessToken")
            ?: return null
        return access(token, null)
    }

    private fun access(source: JSONObject, title: String?): TwitchAccess {
        val token = source.optJSONObject("playbackAccessToken") ?: source
        return TwitchAccess(title, string(token, "signature"), string(token, "value"))
    }

    // ---------------------------------------------------------------- TikTok / Facebook / Instagram

    fun parseTikTokPage(html: String, fallbackTitle: String): ResolvedMedia? {
        val url = extractUrlAfterKey(html, "playAddr")
            ?: extractUrlAfterKey(html, "downloadAddr")
            ?: return null
        val title = cleanTitle(
            jsonString(html, "desc") ?: metaContent(html, "og:title"),
            fallbackTitle,
        )
        return ResolvedMedia(title, url, MP4_MIME, MediaKind.VIDEO)
    }

    /** Finds the canonical video page URL in a Facebook share page's metadata. */
    fun parseFacebookCanonicalUrl(html: String): String? {
        val patterns = listOf(
            Regex("""<link[^>]+rel=["']canonical["'][^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<link[^>]+href=["']([^"']+)["'][^>]+rel=["']canonical["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+property=["']og:url["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:url["']""", RegexOption.IGNORE_CASE),
        )
        for (pattern in patterns) {
            val match = pattern.find(html) ?: continue
            val url = decodeHtmlEntities(match.groupValues[1]).trim()
            if (url.startsWith("https://www.facebook.com/") ||
                url.startsWith("https://facebook.com/") ||
                url.startsWith("https://m.facebook.com/")
            ) return url
        }
        return null
    }

    fun parseFacebookPlugin(html: String, fallbackTitle: String): ResolvedMedia? {
        val url = extractUrlAfterKey(html, "hd_src")
            ?: extractUrlAfterKey(html, "browser_native_hd_url")
            ?: extractUrlAfterKey(html, "sd_src")
            ?: extractUrlAfterKey(html, "browser_native_sd_url")
            ?: return null
        val rawTitle = metaContent(html, "og:title") ?: jsonString(html, "title")
        val title = cleanTitle(rawTitle, fallbackTitle)
            .let { if (it.equals("Facebook", ignoreCase = true)) fallbackTitle else it }
        return ResolvedMedia(title, url, MP4_MIME, MediaKind.VIDEO)
    }

    fun parseInstagramEmbed(html: String, fallbackTitle: String): ResolvedMedia? {
        val text = html.replace("&amp;", "&").replace("&quot;", "\"")
        val contextMedia = instagramContextMedia(text)
        val contextUrl = string(contextMedia, "video_url")
            ?.takeIf { it.startsWith("https://") }
        if (contextUrl != null) {
            val title = cleanTitle(
                instagramCaption(contextMedia) ?: metaContent(text, "og:title"),
                fallbackTitle,
            )
            return ResolvedMedia(title, contextUrl, MP4_MIME, MediaKind.VIDEO)
        }
        val url = extractUrlAfterKey(text, "video_url") ?: return null
        val title = cleanTitle(
            jsonString(text, "caption") ?: metaContent(text, "og:title"),
            fallbackTitle,
        ).let { if (it.equals("Instagram", ignoreCase = true)) fallbackTitle else it }
        return ResolvedMedia(title, url, MP4_MIME, MediaKind.VIDEO)
    }

    /** Mobile embed pages wrap their GraphQL data in an escaped contextJSON string. */
    private fun instagramContextMedia(text: String): JSONObject? {
        val match = Regex("\"contextJSON\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)
            ?: return null
        val json = unescapeJsonString(match.groupValues[1])
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return root.optJSONObject("gql_data")?.optJSONObject("shortcode_media")
    }

    private fun instagramCaption(media: JSONObject?): String? {
        val edges = media?.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
            ?: return null
        return string(edges.optJSONObject(0)?.optJSONObject("node"), "text")
    }

    // ---------------------------------------------------------------- X

    fun parseXFxTwitter(json: String, fallbackTitle: String): ResolvedMedia? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val tweet = root.optJSONObject("tweet") ?: return null
        val media = tweet.optJSONObject("media") ?: return null
        val videos = media.optJSONArray("videos") ?: media.optJSONArray("all") ?: return null
        val best = bestMp4Variant(videos) ?: return null
        val author = string(tweet.optJSONObject("author"), "name")
        val raw = string(tweet, "text") ?: author
        return ResolvedMedia(cleanTitle(raw, fallbackTitle), best, MP4_MIME, MediaKind.VIDEO)
    }

    fun parseXSyndication(json: String, fallbackTitle: String): ResolvedMedia? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val media = root.optJSONArray("mediaDetails") ?: return null
        val best = bestMp4Variant(media) ?: return null
        val author = string(root.optJSONObject("user"), "name")
        val raw = string(root, "text") ?: author
        return ResolvedMedia(cleanTitle(raw, fallbackTitle), best, MP4_MIME, MediaKind.VIDEO)
    }

    /** Returns the highest-bitrate MP4 variant URL from tweet media (direct or video_info). */
    private fun bestMp4Variant(mediaList: JSONArray): String? {
        var best: String? = null
        var bestRate = -1
        for (i in 0 until mediaList.length()) {
            val item = mediaList.optJSONObject(i) ?: continue
            val type = string(item, "type").orEmpty().lowercase(Locale.US)
            if (type.isNotEmpty() && type != "video" && type != "gif") continue
            val variants = item.optJSONArray("variants")
                ?: item.optJSONObject("video_info")?.optJSONArray("variants")
                ?: continue
            for (j in 0 until variants.length()) {
                val variant = variants.optJSONObject(j) ?: continue
                val contentType = string(variant, "content_type").orEmpty()
                val url = string(variant, "url")?.takeIf { it.startsWith("https://") } ?: continue
                if (contentType != "video/mp4" && !url.contains(".mp4", ignoreCase = true)) continue
                val rate = variant.optInt("bit_rate", variant.optInt("bitrate", 0))
                if (rate > bestRate) {
                    bestRate = rate
                    best = url
                }
            }
        }
        return best
    }

    // ---------------------------------------------------------------- Reddit

    fun parseRedditPost(json: String, fallbackTitle: String): ResolvedMedia? {
        val root = runCatching { JSONArray(json) }.getOrNull() ?: return null
        val listing = root.optJSONObject(0) ?: return null
        val children = listing.optJSONObject("data")?.optJSONArray("children") ?: return null
        for (i in 0 until children.length()) {
            val data = children.optJSONObject(i)?.optJSONObject("data") ?: continue
            val title = cleanTitle(string(data, "title"), fallbackTitle)
            val video = redditVideo(data) ?: continue
            val hls = string(video, "hls_url")?.takeIf { it.startsWith("https://") } ?: continue
            return ResolvedMedia(title, hls, HLS_MIME, MediaKind.HLS)
        }
        return null
    }

    private fun redditVideo(data: JSONObject?): JSONObject? {
        if (data == null) return null
        val media = data.optJSONObject("secure_media") ?: data.optJSONObject("media")
        media?.optJSONObject("reddit_video")?.let { return it }
        val crosspost = data.optJSONArray("crosspost_parent_list")?.optJSONObject(0)
        val crossMedia = crosspost?.optJSONObject("secure_media")
            ?: crosspost?.optJSONObject("media")
        return crossMedia?.optJSONObject("reddit_video")
    }

    // ---------------------------------------------------------------- Streamable

    fun parseStreamable(json: String, fallbackTitle: String): ResolvedMedia? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val files = root.optJSONObject("files") ?: return null
        val raw = string(files.optJSONObject("mp4"), "url")
            ?: string(files.optJSONObject("mp4-mobile"), "url")
        val url = normalizeHttpsUrl(raw) ?: return null
        val title = cleanTitle(string(root, "title"), fallbackTitle)
        return ResolvedMedia(title, url, MP4_MIME, MediaKind.VIDEO)
    }

    // ---------------------------------------------------------------- helpers

    /** Fixes Streamable's `https:https://...` URLs and accepts protocol-relative URLs. */
    private fun normalizeHttpsUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        val fixed = when {
            value.startsWith("https:https://") -> value.removePrefix("https:")
            value.startsWith("http:https://") -> value.removePrefix("http:")
            value.startsWith("//") -> "https:$value"
            else -> value
        }
        return fixed.takeIf { it.startsWith("https://") }
    }

    private fun encode(value: String): String =
        runCatching { java.net.URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)

    private fun string(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key).takeIf { it.isNotEmpty() }
    }

    private fun jsonString(text: String, key: String): String? {
        val pattern = Regex(
            "\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"",
        )
        val match = pattern.find(text) ?: return null
        return unescapeJsonString(match.groupValues[1])
    }

    private fun unescapeJsonString(raw: String): String {
        if (!raw.contains('\\')) return raw
        return runCatching {
            JSONTokener("\"$raw\"").nextValue() as? String ?: raw
        }.getOrDefault(raw)
    }

    private fun metaContent(html: String, name: String): String? {
        val quoted = Regex.escape(name)
        val first = Regex(
            "<meta[^>]+(?:property|name)=[\"']$quoted[\"'][^>]+content=[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE,
        ).find(html)
        if (first != null) return first.groupValues[1]
        val second = Regex(
            "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"']$quoted[\"']",
            RegexOption.IGNORE_CASE,
        ).find(html)
        return second?.groupValues?.get(1)
    }

    /**
     * Finds `"key":"https://..."` (also JSON-escaped forms like `https:\/\/` or `\u0026`) and
     * returns the decoded URL. Stops at the end of the string value.
     */
    private fun extractUrlAfterKey(text: String, key: String): String? {
        var from = 0
        while (true) {
            val index = text.indexOf(key, from)
            if (index < 0) return null
            val after = text.substring(
                index + key.length,
                minOf(text.length, index + key.length + 24),
            )
            val isField = ':' in after && ('"' in after || '\\' in after)
            val start = if (isField) text.indexOf("http", index + key.length) else -1
            if (isField && start >= 0 && start - index < 6000) {
                val raw = text.substring(start)
                val out = StringBuilder()
                var i = 0
                while (i < raw.length) {
                    val c = raw[i]
                    if (c == '\\' && i + 1 < raw.length) {
                        when (val next = raw[i + 1]) {
                            '/' -> { out.append('/'); i += 2 }
                            'u' -> {
                                if (i + 6 <= raw.length) {
                                    val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                                    if (code != null) {
                                        out.append(code.toChar())
                                        i += 6
                                    } else {
                                        i += 2
                                    }
                                } else {
                                    i += 2
                                }
                            }
                            '"', 'n', 'r', 't' -> break
                            else -> { out.append(next); i += 2 }
                        }
                    } else if (c == '"' || c == '\'' || c == '<' || c == '>' || c == ')' ||
                        c == ' ' || c == '\n' || c == '\r'
                    ) {
                        break
                    } else {
                        out.append(c)
                        i++
                    }
                }
                val url = out.toString()
                if (url.startsWith("http://") || url.startsWith("https://")) return url
            }
            from = index + key.length
        }
    }
}
