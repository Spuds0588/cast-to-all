package dev.casttoall.app.resolver

import dev.casttoall.app.util.AppLog
import dev.casttoall.app.util.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Result of looking up a supported video page link. */
sealed interface ResolveResult {
    data class Found(val media: ResolvedMedia) : ResolveResult
    data class Failed(val reason: String) : ResolveResult
}

/**
 * Looks up a public video page link on one of ten sites and returns one stream the receiver
 * can play. Only public, freely accessible pages are handled; no account cookies are used.
 * Stream URLs are short-lived and resolved at open time. Never log stream URLs.
 */
class VideoLinkResolver {
    private val cookieJar = MemoryCookieJar()
    private val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun resolve(link: VideoLink): ResolveResult = withContext(Dispatchers.IO) {
        val result = runCatching { resolveBlocking(link) }.getOrElse { error ->
            AppLog.w(TAG, "${label(link.site)} error: ${error.javaClass.simpleName}")
            ResolveResult.Failed("error")
        }
        when (result) {
            is ResolveResult.Found ->
                AppLog.i(TAG, "${label(link.site)} found ${result.media.kind} titleLen=${result.media.title.length}")
            is ResolveResult.Failed ->
                AppLog.i(TAG, "${label(link.site)} failed (${result.reason})")
        }
        result
    }

    private fun label(site: VideoSite): String = site.name.lowercase(Locale.US)

    private fun resolveBlocking(link: VideoLink): ResolveResult {
        if (link.shortLink) {
            if (link.site == VideoSite.FACEBOOK) return resolveFacebookShortLink(link)
            val expanded = expandUrl(link.pageUrl)
            val target = expanded?.let { VideoLinkParser.parse(it) }
                ?.takeIf { !it.shortLink && it.site == link.site }
            if (target != null) return resolveBlocking(target)
            return ResolveResult.Failed("short_link")
        }
        return when (link.site) {
            VideoSite.YOUTUBE -> resolveYouTube(link)
            VideoSite.VIMEO -> resolveVimeo(link)
            VideoSite.DAILYMOTION -> resolveDailymotion(link)
            VideoSite.TWITCH -> resolveTwitch(link)
            VideoSite.TIKTOK -> resolveTikTok(link)
            VideoSite.FACEBOOK -> resolveFacebook(link)
            VideoSite.INSTAGRAM -> resolveInstagram(link)
            VideoSite.X -> resolveX(link)
            VideoSite.REDDIT -> resolveReddit(link)
            VideoSite.STREAMABLE -> resolveStreamable(link)
        }
    }

    // ---------------------------------------------------------------- YouTube

    private fun resolveYouTube(link: VideoLink): ResolveResult {
        var lastStatus = "unavailable"
        for (candidate in YOUTUBE_CLIENTS) {
            val body = JSONObject()
                .put("context", JSONObject().put("client", candidate.context()))
                .put("videoId", link.id)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)
                .toString()
                .toRequestBody(JSON)
            val headers = linkedMapOf(
                "Content-Type" to "application/json",
                "User-Agent" to candidate.userAgent,
                "X-YouTube-Client-Name" to candidate.headerId,
                "X-YouTube-Client-Version" to candidate.clientVersion,
                "Origin" to "https://www.youtube.com",
                "Accept-Language" to "en-US,en;q=0.9",
            )
            val text = postText(YOUTUBE_PLAYER_URL, body, headers) ?: continue
            val player = ProviderParsers.parseYouTubePlayer(text) ?: continue
            val title = ProviderParsers.cleanTitle(player.title, FALLBACK_TITLES[VideoSite.YOUTUBE]!!)
            if (player.status == "OK") {
                val streamHeaders = linkedMapOf(
                    "User-Agent" to candidate.userAgent,
                    "Referer" to "https://www.youtube.com/",
                )
                if (!player.hlsUrl.isNullOrBlank()) {
                    AppLog.i(TAG, "youtube client=${candidate.name} kind=HLS")
                    return ResolveResult.Found(
                        ResolvedMedia(title, player.hlsUrl, HLS_MIME, MediaKind.HLS, streamHeaders),
                    )
                }
                if (!player.muxedUrl.isNullOrBlank()) {
                    AppLog.i(TAG, "youtube client=${candidate.name} kind=VIDEO")
                    return ResolveResult.Found(
                        ResolvedMedia(title, player.muxedUrl, MP4_MIME, MediaKind.VIDEO, streamHeaders),
                    )
                }
                lastStatus = "no_stream"
            } else {
                lastStatus = player.status.lowercase(Locale.US).ifBlank { "unavailable" }
            }
        }
        return ResolveResult.Failed(lastStatus)
    }

    private data class YouTubeClient(
        val name: String,
        val clientName: String,
        val clientVersion: String,
        val userAgent: String,
        val deviceMake: String?,
        val deviceModel: String?,
        val osName: String?,
        val osVersion: String?,
        val androidSdkVersion: Int?,
        val headerId: String,
    ) {
        fun context(): JSONObject {
            val client = JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion)
                .put("userAgent", userAgent)
                .put("hl", "en")
                .put("gl", "US")
            deviceMake?.let { client.put("deviceMake", it) }
            deviceModel?.let { client.put("deviceModel", it) }
            osName?.let { client.put("osName", it) }
            osVersion?.let { client.put("osVersion", it) }
            androidSdkVersion?.let { client.put("androidSdkVersion", it) }
            return client
        }
    }

    // ---------------------------------------------------------------- Vimeo

    private fun resolveVimeo(link: VideoLink): ResolveResult {
        val hash = link.extra?.let { "?h=${encode(it)}" }.orEmpty()
        val headers = mapOf(
            "User-Agent" to BROWSER_UA,
            "Referer" to "https://vimeo.com/",
            "Accept-Language" to "en-US,en;q=0.9",
        )
        val fallbackTitle = fallback(VideoSite.VIMEO)
        val json = getText("https://player.vimeo.com/video/${link.id}/config$hash", headers)
        val fromConfig = json?.let { ProviderParsers.parseVimeoConfig(it, fallbackTitle) }
        if (fromConfig == null && json != null && ProviderParsers.vimeoIsDrmOnly(json)) {
            return ResolveResult.Failed("drm")
        }
        val media = fromConfig ?: run {
            // Some public videos answer 403 on /config but embed playerConfig in the page.
            val page = getText("https://player.vimeo.com/video/${link.id}$hash", headers)
            page?.let { ProviderParsers.parseVimeoPlayerPage(it, fallbackTitle) }
        } ?: return ResolveResult.Failed("no_stream")
        return ResolveResult.Found(
            media.copy(
                headers = mapOf(
                    "User-Agent" to BROWSER_UA,
                    "Referer" to "https://player.vimeo.com/",
                    "Origin" to "https://player.vimeo.com",
                ),
            ),
        )
    }

    // ---------------------------------------------------------------- Dailymotion

    private fun resolveDailymotion(link: VideoLink): ResolveResult {
        val json = getText(
            "https://www.dailymotion.com/player/metadata/video/${link.id}",
            mapOf(
                "User-Agent" to BROWSER_UA,
                "Referer" to "https://www.dailymotion.com/",
                "Accept-Language" to "en-US,en;q=0.9",
            ),
        ) ?: return ResolveResult.Failed("http")
        val media = ProviderParsers.parseDailymotionMetadata(json, fallback(VideoSite.DAILYMOTION))
            ?: return ResolveResult.Failed("no_stream")
        return ResolveResult.Found(
            media.copy(
                headers = mapOf(
                    "User-Agent" to BROWSER_UA,
                    "Referer" to "https://www.dailymotion.com/",
                    "Origin" to "https://www.dailymotion.com",
                ),
                // Dailymotion's CDN refuses non-browser TLS clients (E005); receivers fetch it.
                proxied = false,
            ),
        )
    }

    // ---------------------------------------------------------------- Twitch

    private fun resolveTwitch(link: VideoLink): ResolveResult {
        val streamHeaders = linkedMapOf(
            "User-Agent" to BROWSER_UA,
            "Referer" to "https://www.twitch.tv/",
        )
        val id = link.id
        return when {
            id.startsWith("clip:") -> resolveTwitchClip(id.removePrefix("clip:"), streamHeaders)
            id.startsWith("vod:") -> resolveTwitchVod(id.removePrefix("vod:"), streamHeaders)
            id.startsWith("live:") -> resolveTwitchLive(id.removePrefix("live:"), streamHeaders)
            else -> ResolveResult.Failed("no_stream")
        }
    }

    private fun resolveTwitchClip(slug: String, headers: Map<String, String>): ResolveResult {
        val cleanSlug = slug.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        if (cleanSlug.isEmpty()) return ResolveResult.Failed("no_stream")
        val query = "query { clip(slug: \"$cleanSlug\") { title videoQualities { quality sourceURL } " +
            "playbackAccessToken(params: {platform: \"web\", playerBackend: \"mediaplayer\", " +
            "playerType: \"site\"}) { signature value } } }"
        val json = postGql(query) ?: return ResolveResult.Failed("http")
        val media = ProviderParsers.parseTwitchClip(json, fallback(VideoSite.TWITCH))
            ?: return ResolveResult.Failed("no_stream")
        return ResolveResult.Found(
            media.copy(headers = headers + ("Referer" to "https://clips.twitch.tv/")),
        )
    }

    private fun resolveTwitchVod(vod: String, headers: Map<String, String>): ResolveResult {
        if (!vod.all(Char::isDigit)) return ResolveResult.Failed("no_stream")
        val query = "query { video(id: \"$vod\") { title playbackAccessToken(params: " +
            "{platform: \"web\", playerBackend: \"mediaplayer\", playerType: \"site\"}) " +
            "{ signature value } } }"
        val json = postGql(query) ?: return ResolveResult.Failed("http")
        val access = ProviderParsers.parseTwitchVideo(json) ?: return ResolveResult.Failed("no_stream")
        val url = twitchUsher(
            path = "vod/$vod.m3u8",
            signature = access.signature,
            value = access.value,
        ) ?: return ResolveResult.Failed("no_stream")
        if (getText(url, mapOf("User-Agent" to BROWSER_UA)) == null) {
            return ResolveResult.Failed("offline")
        }
        return ResolveResult.Found(
            ResolvedMedia(
                ProviderParsers.cleanTitle(access.title, fallback(VideoSite.TWITCH)),
                url,
                HLS_MIME,
                MediaKind.HLS,
                headers,
            ),
        )
    }

    private fun resolveTwitchLive(login: String, headers: Map<String, String>): ResolveResult {
        val cleanLogin = login.lowercase(Locale.US).filter { it.isLetterOrDigit() || it == '_' }
        if (cleanLogin.length < 2) return ResolveResult.Failed("no_stream")
        val query = "query { streamPlaybackAccessToken(channelName: \"$cleanLogin\", params: " +
            "{platform: \"web\", playerBackend: \"mediaplayer\", playerType: \"site\"}) " +
            "{ signature value } }"
        val json = postGql(query) ?: return ResolveResult.Failed("http")
        val access = ProviderParsers.parseTwitchLive(json) ?: return ResolveResult.Failed("no_stream")
        val url = twitchUsher(
            path = "api/channel/hls/$cleanLogin.m3u8",
            signature = access.signature,
            value = access.value,
        ) ?: return ResolveResult.Failed("offline")
        if (getText(url, mapOf("User-Agent" to BROWSER_UA)) == null) {
            return ResolveResult.Failed("offline")
        }
        return ResolveResult.Found(
            ResolvedMedia(
                "$cleanLogin · Twitch live",
                url,
                HLS_MIME,
                MediaKind.HLS,
                headers,
            ),
        )
    }

    private fun twitchUsher(path: String, signature: String?, value: String?): String? {
        if (signature.isNullOrEmpty() || value.isNullOrEmpty()) return null
        return "https://usher.ttvnw.net/$path?allow_source=true&allow_audio_only=true" +
            "&player_backend=mediaplayer&playlist_type=hls" +
            "&sig=${encode(signature)}&token=${encode(value)}"
    }

    private fun postGql(query: String): String? {
        val body = JSONObject().put("query", query).toString().toRequestBody(JSON)
        return postText(
            "https://gql.twitch.tv/gql",
            body,
            mapOf(
                "Client-ID" to TWITCH_CLIENT_ID,
                "User-Agent" to BROWSER_UA,
                "Content-Type" to "application/json",
            ),
        )
    }

    // ---------------------------------------------------------------- TikTok

    private fun resolveTikTok(link: VideoLink): ResolveResult {
        val html = getText(
            link.pageUrl,
            mapOf(
                "User-Agent" to BROWSER_UA,
                "Referer" to "https://www.tiktok.com/",
                "Accept-Language" to "en-US,en;q=0.9",
            ),
        ) ?: return ResolveResult.Failed("http")
        val media = ProviderParsers.parseTikTokPage(html, fallback(VideoSite.TIKTOK))
            ?: return ResolveResult.Failed("no_stream")
        val streamHeaders = linkedMapOf(
            "User-Agent" to BROWSER_UA,
            "Referer" to "https://www.tiktok.com/",
        )
        cookieJar.cookieHeader(media.url)?.let { streamHeaders["Cookie"] = it }
        return ResolveResult.Found(media.copy(headers = streamHeaders))
    }

    // ---------------------------------------------------------------- Facebook

    /** Expands fb.watch/share links and reads the canonical video page from share pages. */
    private fun resolveFacebookShortLink(link: VideoLink): ResolveResult {
        val mobileHeaders = mapOf(
            "User-Agent" to MOBILE_UA,
            "Accept-Language" to "en-US,en;q=0.9",
        )
        val expanded = expandUrl(link.pageUrl, MOBILE_UA)
        val direct = expanded?.let { VideoLinkParser.parse(it) }
            ?.takeIf { !it.shortLink && it.site == VideoSite.FACEBOOK }
        if (direct != null) return resolveFacebook(direct)
        val html = getText(expanded ?: link.pageUrl, mobileHeaders)
            ?: return ResolveResult.Failed("http")
        val canonical = ProviderParsers.parseFacebookCanonicalUrl(html)
        val target = canonical?.let { VideoLinkParser.parse(it) }
            ?.takeIf { !it.shortLink && it.site == VideoSite.FACEBOOK }
        if (target == null) return ResolveResult.Failed("no_stream")
        return resolveFacebook(target)
    }

    private fun resolveFacebook(link: VideoLink): ResolveResult {
        val pluginUrl = "https://www.facebook.com/plugins/video.php?href=${encode(link.pageUrl)}" +
            "&show_text=false"
        val html = getText(
            pluginUrl,
            mapOf(
                "User-Agent" to BROWSER_UA,
                "Accept-Language" to "en-US,en;q=0.9",
            ),
        ) ?: return ResolveResult.Failed("http")
        val media = ProviderParsers.parseFacebookPlugin(html, fallback(VideoSite.FACEBOOK))
            ?: return ResolveResult.Failed("no_stream")
        return ResolveResult.Found(
            media.copy(
                headers = mapOf(
                    "User-Agent" to BROWSER_UA,
                    "Referer" to "https://www.facebook.com/",
                ),
            ),
        )
    }

    // ---------------------------------------------------------------- Instagram

    private fun resolveInstagram(link: VideoLink): ResolveResult {
        val pageHeaders = mapOf(
            "User-Agent" to MOBILE_UA,
            "Accept-Language" to "en-US,en;q=0.9",
            "Referer" to "https://www.instagram.com/",
        )
        // Warm the cookie jar; the logged-out embed gives video_url only with cookies.
        getText("https://www.instagram.com/", pageHeaders)
        val embedUrl = link.pageUrl.trimEnd('/') + "/embed/captioned/"
        val html = getText(embedUrl, pageHeaders) ?: return ResolveResult.Failed("http")
        val media = ProviderParsers.parseInstagramEmbed(html, fallback(VideoSite.INSTAGRAM))
            ?: return ResolveResult.Failed("no_stream")
        return ResolveResult.Found(
            media.copy(
                headers = mapOf(
                    "User-Agent" to MOBILE_UA,
                    "Referer" to "https://www.instagram.com/",
                ),
            ),
        )
    }

    // ---------------------------------------------------------------- X

    private fun resolveX(link: VideoLink): ResolveResult {
        val token = xToken(link.id)
        val syndication = getText(
            "https://cdn.syndication.twimg.com/tweet-result?id=${link.id}" +
                "&token=${encode(token)}&lang=en",
            mapOf("User-Agent" to BROWSER_UA, "Accept" to "application/json"),
        )?.let { ProviderParsers.parseXSyndication(it, fallback(VideoSite.X)) }
        if (syndication != null) {
            return ResolveResult.Found(
                syndication.copy(
                    headers = mapOf(
                        "User-Agent" to BROWSER_UA,
                        "Referer" to "https://x.com/",
                    ),
                ),
            )
        }
        for (path in listOf("status", "i/status")) {
            val json = getText(
                "https://api.fxtwitter.com/$path/${link.id}",
                mapOf("User-Agent" to BROWSER_UA, "Accept" to "application/json"),
            ) ?: continue
            val media = ProviderParsers.parseXFxTwitter(json, fallback(VideoSite.X)) ?: continue
            return ResolveResult.Found(
                media.copy(
                    headers = mapOf(
                        "User-Agent" to BROWSER_UA,
                        "Referer" to "https://x.com/",
                    ),
                ),
            )
        }
        return ResolveResult.Failed("no_stream")
    }

    /** Token that X's embed endpoint expects: base-36 of (id / 1e15 * PI), without 0 or dot. */
    private fun xToken(id: String): String {
        val number = id.toDoubleOrNull() ?: return "a"
        val value = number / 1e15 * Math.PI
        val digits = "0123456789abcdefghijklmnopqrstuvwxyz"
        var whole = value.toLong()
        var fraction = value - whole
        val out = StringBuilder()
        if (whole == 0L) out.append('0')
        while (whole > 0) {
            out.insert(0, digits[(whole % 36).toInt()])
            whole /= 36
        }
        if (fraction > 0) {
            out.append('.')
            var count = 0
            while (fraction > 0 && count < 12) {
                fraction *= 36
                val digit = fraction.toInt()
                out.append(digits[digit])
                fraction -= digit
                count++
            }
        }
        return out.toString().replace("0", "").replace(".", "")
    }

    // ---------------------------------------------------------------- Reddit

    private fun resolveReddit(link: VideoLink): ResolveResult {
        val jsonUrl = link.pageUrl.trimEnd('/') + ".json?raw_json=1"
        val json = getText(
            jsonUrl,
            mapOf(
                "User-Agent" to BROWSER_UA,
                "Accept" to "application/json",
                "Accept-Language" to "en-US,en;q=0.9",
            ),
        ) ?: return ResolveResult.Failed("http")
        val media = ProviderParsers.parseRedditPost(json, fallback(VideoSite.REDDIT))
            ?: return ResolveResult.Failed("no_stream")
        return ResolveResult.Found(
            media.copy(
                headers = mapOf(
                    "User-Agent" to BROWSER_UA,
                    "Referer" to "https://www.reddit.com/",
                ),
            ),
        )
    }

    // ---------------------------------------------------------------- Streamable

    private fun resolveStreamable(link: VideoLink): ResolveResult {
        val json = getText(
            "https://api.streamable.com/videos/${link.id}",
            mapOf("User-Agent" to BROWSER_UA, "Accept" to "application/json"),
        ) ?: return ResolveResult.Failed("http")
        val media = ProviderParsers.parseStreamable(json, fallback(VideoSite.STREAMABLE))
            ?: return ResolveResult.Failed("no_stream")
        return ResolveResult.Found(
            media.copy(
                headers = mapOf(
                    "User-Agent" to BROWSER_UA,
                    "Referer" to "https://streamable.com/",
                ),
            ),
        )
    }

    // ---------------------------------------------------------------- HTTP helpers

    private fun getText(url: String, headers: Map<String, String>): String? = try {
        val builder = Request.Builder().url(url)
        for ((name, value) in headers) builder.header(name, value)
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                AppLog.i(TAG, "http ${response.code}")
                return null
            }
            response.body?.string()
        }
    } catch (error: Exception) {
        AppLog.w(TAG, "http error: ${error.javaClass.simpleName}")
        null
    }

    private fun postText(url: String, body: RequestBody, headers: Map<String, String>): String? = try {
        val builder = Request.Builder().url(url).post(body)
        for ((name, value) in headers) builder.header(name, value)
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                AppLog.i(TAG, "http ${response.code}")
                return null
            }
            response.body?.string()
        }
    } catch (error: Exception) {
        AppLog.w(TAG, "http error: ${error.javaClass.simpleName}")
        null
    }

    /** Follows redirects for a short share link and returns the final URL. */
    private fun expandUrl(url: String, userAgent: String = BROWSER_UA): String? = try {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        client.newCall(request).execute().use { response -> response.request.url.toString() }
    } catch (_: Exception) {
        null
    }

    private fun encode(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)

    private fun fallback(site: VideoSite): String = FALLBACK_TITLES[site] ?: "${site.label} video"

    private companion object {
        const val TAG = "Resolver"
        const val HLS_MIME = "application/x-mpegurl"
        const val MP4_MIME = "video/mp4"
        const val YOUTUBE_PLAYER_URL =
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        const val TWITCH_CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 " +
                "(KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"
        val JSON = "application/json; charset=utf-8".toMediaType()

        val FALLBACK_TITLES = mapOf(
            VideoSite.YOUTUBE to "YouTube video",
            VideoSite.VIMEO to "Vimeo video",
            VideoSite.DAILYMOTION to "Dailymotion video",
            VideoSite.TWITCH to "Twitch video",
            VideoSite.TIKTOK to "TikTok video",
            VideoSite.FACEBOOK to "Facebook video",
            VideoSite.INSTAGRAM to "Instagram video",
            VideoSite.X to "X video",
            VideoSite.REDDIT to "Reddit video",
            VideoSite.STREAMABLE to "Streamable video",
        )

        val YOUTUBE_CLIENTS = listOf(
            YouTubeClient(
                name = "ios_producer",
                clientName = "IOS_PRODUCER",
                clientVersion = "0.147.945",
                userAgent = "com.google.ios.youtubeproducer/0.147.945 " +
                    "(iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                androidSdkVersion = null,
                headerId = "92",
            ),
            YouTubeClient(
                name = "ios",
                clientName = "IOS",
                clientVersion = "20.11.6",
                userAgent = "com.google.ios.youtube/20.11.6 " +
                    "(iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                androidSdkVersion = null,
                headerId = "5",
            ),
            YouTubeClient(
                name = "visionos",
                clientName = "VISIONOS",
                clientVersion = "1.02",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                deviceMake = "Apple",
                deviceModel = "RealityDevice17,1",
                osName = "visionOS",
                osVersion = "26.5.23O471",
                androidSdkVersion = null,
                headerId = "101",
            ),
            YouTubeClient(
                name = "android_vr",
                clientName = "ANDROID_VR",
                clientVersion = "1.65.10",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 " +
                    "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                osName = "Android",
                osVersion = "12L",
                androidSdkVersion = 32,
                headerId = "28",
            ),
        )
    }
}

/** In-memory cookie store for public site sessions (TikTok, Instagram embeds). */
private class MemoryCookieJar : CookieJar {
    private val cookies = ArrayList<Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        for (cookie in cookies) {
            this.cookies.removeAll {
                it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
            }
            if (cookie.expiresAt > now) this.cookies.add(cookie)
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt <= now }
        return cookies.filter { it.matches(url) }
    }

    @Synchronized
    fun cookieHeader(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val list = loadForRequest(parsed)
        if (list.isEmpty()) return null
        return list.joinToString("; ") { "${it.name}=${it.value}" }
    }
}
