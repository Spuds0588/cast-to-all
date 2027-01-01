package dev.casttoall.app.resolver

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Video sites with a built-in link resolver. */
enum class VideoSite(val label: String) {
    YOUTUBE("YouTube"),
    VIMEO("Vimeo"),
    DAILYMOTION("Dailymotion"),
    TWITCH("Twitch"),
    TIKTOK("TikTok"),
    FACEBOOK("Facebook"),
    INSTAGRAM("Instagram"),
    X("X"),
    REDDIT("Reddit"),
    STREAMABLE("Streamable"),
}

/**
 * A shared or pasted video page link. [id] is the site's video id. Twitch ids carry a type
 * prefix: `clip:<slug>`, `vod:<id>`, or `live:<channel>`. [shortLink] marks share links that
 * must be expanded with an HTTP redirect before the page can be resolved.
 */
data class VideoLink(
    val site: VideoSite,
    val id: String,
    val pageUrl: String,
    val shortLink: Boolean = false,
    val extra: String? = null,
)

/** Recognizes public video links for the ten supported sites. Pure, no network. */
object VideoLinkParser {
    private val YOUTUBE_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val VIMEO_ID = Regex("^\\d{6,12}$")
    private val DAILYMOTION_ID = Regex("^[A-Za-z0-9]{4,12}$")
    private val TWITCH_SLUG = Regex("^[A-Za-z0-9_-]{3,80}$")
    private val TWITCH_CHANNEL = Regex("^[A-Za-z0-9_]{2,25}$")
    private val TWITCH_RESERVED = setOf(
        "videos", "directory", "settings", "downloads", "jobs", "turbo", "subscriptions",
        "inventory", "wallet", "drops", "search", "login", "signup", "products", "p",
    )
    private val TIKTOK_ID = Regex("^\\d{6,25}$")
    private val TIKTOK_CODE = Regex("^[A-Za-z0-9_-]{4,32}$")
    private val FACEBOOK_ID = Regex("^\\d{5,25}$")
    private val INSTAGRAM_CODE = Regex("^[A-Za-z0-9_-]{5,20}$")
    private val X_ID = Regex("^\\d{1,25}$")
    private val REDDIT_ID = Regex("^[a-z0-9]{4,12}$")
    private val STREAMABLE_ID = Regex("^[A-Za-z0-9]{3,20}$")
    private val STREAMABLE_RESERVED = setOf(
        "videos", "api", "terms", "privacy", "login", "signup", "about", "faq", "embed",
    )
    private val X_HOSTS = setOf(
        "x.com", "twitter.com", "mobile.x.com", "mobile.twitter.com",
        "fxtwitter.com", "vxtwitter.com", "fixupx.com", "fixvx.com",
    )

    fun parse(rawUrl: String): VideoLink? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = (uri.host ?: return null).lowercase(Locale.US).trimEnd('.')
        val segs = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val query = queryMap(uri)
        return when {
            host == "youtu.be" -> youtube(segs.firstOrNull(), query)
            isHost(host, "youtube.com") || isHost(host, "youtube-nocookie.com") ->
                youtube(segs, query)
            host == "player.vimeo.com" || isHost(host, "vimeo.com") -> vimeo(segs)
            isHost(host, "dailymotion.com") || host == "dai.ly" -> dailymotion(segs)
            isHost(host, "twitch.tv") -> twitch(host, segs)
            isHost(host, "tiktok.com") -> tiktok(host, segs, trimmed)
            isHost(host, "facebook.com") || host == "fb.watch" || isHost(host, "fb.com") ->
                facebook(host, uri, segs, trimmed)
            isHost(host, "instagram.com") || host == "instagr.am" ->
                instagram(segs, trimmed)
            host in X_HOSTS -> x(segs)
            isHost(host, "reddit.com") || host == "redd.it" ->
                reddit(host, segs, trimmed)
            isHost(host, "streamable.com") -> streamable(segs)
            else -> null
        }
    }

    private fun isHost(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    private fun queryMap(uri: URI): Map<String, String> {
        val raw = uri.rawQuery ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val key = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('=', ""))
            if (key.isNotEmpty() && !out.containsKey(key)) out[key] = value
        }
        return out
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun youtube(seg: String?, query: Map<String, String>): VideoLink? {
        val id = (query["v"] ?: seg)?.takeIf { YOUTUBE_ID.matches(it) } ?: return null
        return VideoLink(VideoSite.YOUTUBE, id, "https://www.youtube.com/watch?v=$id")
    }

    private fun youtube(segs: List<String>, query: Map<String, String>): VideoLink? {
        val id = when {
            segs.firstOrNull() in setOf("shorts", "embed", "live", "v", "e") ->
                segs.getOrNull(1)
            else -> query["v"]
        }?.takeIf { YOUTUBE_ID.matches(it) } ?: return null
        return VideoLink(VideoSite.YOUTUBE, id, "https://www.youtube.com/watch?v=$id")
    }

    private fun vimeo(segs: List<String>): VideoLink? {
        val clean = if (segs.firstOrNull() == "video") segs.drop(1) else segs
        val index = clean.indexOfFirst { VIMEO_ID.matches(it) }
        if (index < 0) return null
        val id = clean[index]
        val hash = clean.getOrNull(index + 1)?.takeIf {
            it.matches(Regex("^[A-Za-z0-9]{6,32}$")) && !it.all(Char::isDigit)
        }
        val page = buildString {
            append("https://vimeo.com/").append(id)
            if (hash != null) append('/').append(hash)
        }
        return VideoLink(VideoSite.VIMEO, id, page, extra = hash)
    }

    private fun dailymotion(segs: List<String>): VideoLink? {
        val index = segs.indexOf("video")
        val id = (if (index >= 0) segs.getOrNull(index + 1) else segs.firstOrNull())
            ?.takeIf { DAILYMOTION_ID.matches(it) } ?: return null
        return VideoLink(
            VideoSite.DAILYMOTION,
            id,
            "https://www.dailymotion.com/video/$id",
        )
    }

    private fun twitch(host: String, segs: List<String>): VideoLink? {
        if (host == "clips.twitch.tv") {
            val slug = segs.firstOrNull()?.takeIf { TWITCH_SLUG.matches(it) } ?: return null
            return clipLink(slug)
        }
        val clipIndex = segs.indexOf("clip")
        if (clipIndex >= 0) {
            val slug = segs.getOrNull(clipIndex + 1)?.takeIf { TWITCH_SLUG.matches(it) }
                ?: return null
            return clipLink(slug)
        }
        if (segs.firstOrNull() == "videos") {
            val vod = segs.getOrNull(1)?.takeIf { it.matches(Regex("^\\d{3,15}$")) } ?: return null
            return VideoLink(VideoSite.TWITCH, "vod:$vod", "https://www.twitch.tv/videos/$vod")
        }
        val channel = segs.firstOrNull()?.lowercase(Locale.US)
            ?.takeIf { TWITCH_CHANNEL.matches(it) && it !in TWITCH_RESERVED } ?: return null
        return VideoLink(VideoSite.TWITCH, "live:$channel", "https://www.twitch.tv/$channel")
    }

    private fun clipLink(slug: String): VideoLink =
        VideoLink(VideoSite.TWITCH, "clip:$slug", "https://clips.twitch.tv/$slug")

    private fun tiktok(host: String, segs: List<String>, trimmed: String): VideoLink? {
        val videoIndex = segs.indexOf("video")
        if (videoIndex >= 1 && segs.first().startsWith("@")) {
            val user = segs.first()
            val id = segs.getOrNull(videoIndex + 1)?.takeIf { TIKTOK_ID.matches(it) }
                ?: return null
            return VideoLink(VideoSite.TIKTOK, id, "https://www.tiktok.com/$user/video/$id")
        }
        val isShortHost = host.startsWith("vm.") || host.startsWith("vt.") || host.startsWith("m.")
        val isShortPath = segs.firstOrNull() == "t"
        if (isShortHost || isShortPath) {
            val code = (if (isShortPath) segs.getOrNull(1) else segs.firstOrNull())
                ?.takeIf { TIKTOK_CODE.matches(it) } ?: return null
            return VideoLink(VideoSite.TIKTOK, code, ensureHttps(trimmed), shortLink = true)
        }
        return null
    }

    private fun facebook(host: String, uri: URI, segs: List<String>, trimmed: String): VideoLink? {
        val query = queryMap(uri)
        if (host == "fb.watch" || host.endsWith(".fb.watch")) {
            val code = segs.firstOrNull() ?: return null
            return VideoLink(VideoSite.FACEBOOK, code, ensureHttps(trimmed), shortLink = true)
        }
        if (segs.firstOrNull() == "share") {
            val code = segs.getOrNull(1) ?: return null
            return VideoLink(VideoSite.FACEBOOK, code, ensureHttps(trimmed), shortLink = true)
        }
        if (segs.firstOrNull() == "watch") {
            val id = query["v"]?.takeIf { FACEBOOK_ID.matches(it) } ?: return null
            return VideoLink(VideoSite.FACEBOOK, id, "https://www.facebook.com/watch/?v=$id")
        }
        if (segs.firstOrNull() == "reel") {
            val id = segs.getOrNull(1)?.takeIf { FACEBOOK_ID.matches(it) } ?: return null
            return VideoLink(VideoSite.FACEBOOK, id, "https://www.facebook.com/reel/$id/")
        }
        val videoIndex = segs.indexOf("videos")
        if (videoIndex >= 0) {
            val id = segs.drop(videoIndex + 1).lastOrNull { FACEBOOK_ID.matches(it) }
                ?: return null
            val path = "/" + segs.joinToString("/") + "/"
            return VideoLink(VideoSite.FACEBOOK, id, "https://www.facebook.com$path")
        }
        if (segs.firstOrNull() == "video.php") {
            val id = query["v"]?.takeIf { FACEBOOK_ID.matches(it) } ?: return null
            return VideoLink(VideoSite.FACEBOOK, id, "https://www.facebook.com/watch/?v=$id")
        }
        return null
    }

    private fun instagram(segs: List<String>, trimmed: String): VideoLink? {
        val kinds = setOf("reel", "reels", "p", "tv")
        val index = segs.indexOfFirst { it in kinds }
        if (index >= 0) {
            val code = segs.getOrNull(index + 1)?.takeIf { INSTAGRAM_CODE.matches(it) }
                ?: return null
            val kind = if (segs[index] == "reels") "reel" else segs[index]
            return VideoLink(
                VideoSite.INSTAGRAM,
                code,
                "https://www.instagram.com/$kind/$code/",
            )
        }
        if (segs.firstOrNull() == "share") {
            val code = segs.lastOrNull() ?: return null
            return VideoLink(VideoSite.INSTAGRAM, code, ensureHttps(trimmed), shortLink = true)
        }
        return null
    }

    private fun x(segs: List<String>): VideoLink? {
        val index = segs.indexOfFirst { it == "status" || it == "statuses" }
        if (index < 0) return null
        val id = segs.getOrNull(index + 1)?.takeIf { X_ID.matches(it) } ?: return null
        return VideoLink(VideoSite.X, id, "https://x.com/i/status/$id")
    }

    private fun reddit(host: String, segs: List<String>, trimmed: String): VideoLink? {
        if (host == "redd.it") {
            val id = segs.firstOrNull()?.lowercase(Locale.US)
                ?.takeIf { REDDIT_ID.matches(it) } ?: return null
            return VideoLink(VideoSite.REDDIT, id, "https://www.reddit.com/comments/$id")
        }
        val index = segs.indexOf("comments")
        if (index >= 0) {
            val id = segs.getOrNull(index + 1)?.lowercase(Locale.US)
                ?.takeIf { REDDIT_ID.matches(it) } ?: return null
            return VideoLink(VideoSite.REDDIT, id, "https://www.reddit.com/comments/$id")
        }
        val share = segs.indexOf("s")
        if (share >= 0) {
            val code = segs.getOrNull(share + 1) ?: return null
            return VideoLink(VideoSite.REDDIT, code, ensureHttps(trimmed), shortLink = true)
        }
        return null
    }

    private fun streamable(segs: List<String>): VideoLink? {
        val index = if (segs.firstOrNull() in setOf("e", "o")) 1 else 0
        val id = segs.getOrNull(index)?.takeIf { STREAMABLE_ID.matches(it) } ?: return null
        if (index == 0 && id.lowercase(Locale.US) in STREAMABLE_RESERVED) return null
        return VideoLink(VideoSite.STREAMABLE, id, "https://streamable.com/$id")
    }

    private fun ensureHttps(url: String): String =
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            url
        } else {
            "https://$url"
        }
}
