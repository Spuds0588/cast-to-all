package dev.casttoall.app.resolver

import dev.casttoall.app.util.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderParsersTest {
    // ---------------------------------------------------------------- YouTube

    @Test
    fun youtubePlayerPrefersHlsAndReadsTitle() {
        val json = """
            {"playabilityStatus":{"status":"OK"},
             "videoDetails":{"title":"Big Buck Bunny"},
             "streamingData":{
               "hlsManifestUrl":"https://manifest.googlevideo.com/api/manifest/hls_variant/master.m3u8",
               "formats":[
                 {"itag":18,"mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","height":360,"qualityLabel":"360p","url":"https://rr1.googlevideo.com/videoplayback?itag=18"}
               ],
               "adaptiveFormats":[
                 {"itag":137,"mimeType":"video/mp4; codecs=\"avc1.640028\"","height":1080,"url":"https://rr1.googlevideo.com/videoplayback?itag=137"}
               ]}}
        """.trimIndent()
        val player = ProviderParsers.parseYouTubePlayer(json)
        assertNotNull(player)
        assertEquals("OK", player?.status)
        assertEquals("Big Buck Bunny", player?.title)
        assertEquals(
            "https://manifest.googlevideo.com/api/manifest/hls_variant/master.m3u8",
            player?.hlsUrl,
        )
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=18", player?.muxedUrl)
    }

    @Test
    fun youtubePlayerFindsMuxedMp4AndReportsLoginRequired() {
        val muxed = """
            {"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"Clip"},
             "streamingData":{"formats":[
               {"itag":18,"mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","height":360,"url":"https://rr1.googlevideo.com/v?itag=18"},
               {"itag":22,"mimeType":"video/mp4; codecs=\"avc1.64001F, mp4a.40.2\"","height":720,"url":"https://rr1.googlevideo.com/v?itag=22"}
             ],"adaptiveFormats":[
               {"itag":137,"mimeType":"video/mp4; codecs=\"avc1.640028\"","height":1080,"url":"https://rr1.googlevideo.com/v?itag=137"}
             ]}}
        """.trimIndent()
        val player = ProviderParsers.parseYouTubePlayer(muxed)
        assertNull(player?.hlsUrl)
        assertEquals("https://rr1.googlevideo.com/v?itag=22", player?.muxedUrl)

        val blocked = """
            {"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you are not a bot"},
             "streamingData":{}}
        """.trimIndent()
        val denied = ProviderParsers.parseYouTubePlayer(blocked)
        assertEquals("LOGIN_REQUIRED", denied?.status)
        assertNull(denied?.hlsUrl)
        assertNull(denied?.muxedUrl)
        assertNull(ProviderParsers.parseYouTubePlayer("not json"))
    }

    // ---------------------------------------------------------------- Vimeo

    @Test
    fun vimeoConfigReadsProgressiveAndHls() {
        val progressive = """
            {"video":{"title":"Demo reel"},
             "request":{"files":{
               "progressive":[
                 {"quality":"360p","url":"https://vod.vimeocdn.com/360.mp4"},
                 {"quality":"720p","url":"https://vod.vimeocdn.com/720.mp4"},
                 {"quality":"1080p","url":"https://vod.vimeocdn.com/1080.mp4"}],
               "hls":{"default_cdn":"fastly","cdns":{"fastly":{"avc_url":"https://vod.vimeocdn.com/master.m3u8"}}}}}}
        """.trimIndent()
        val mp4 = ProviderParsers.parseVimeoConfig(progressive, "Vimeo video")
        assertEquals("Demo reel", mp4?.title)
        assertEquals(MediaKind.VIDEO, mp4?.kind)
        assertEquals("video/mp4", mp4?.mimeType)
        assertEquals("https://vod.vimeocdn.com/1080.mp4", mp4?.url)

        val hlsOnly = """
            {"video":{"title":"Stream"},
             "request":{"files":{
               "progressive":[],
               "hls":{"default_cdn":"fastly","cdns":{"fastly":{"avc_url":"https://vod.vimeocdn.com/master.m3u8"}}}}}}
        """.trimIndent()
        val hls = ProviderParsers.parseVimeoConfig(hlsOnly, "Vimeo video")
        assertEquals("Stream", hls?.title)
        assertEquals(MediaKind.HLS, hls?.kind)
        assertEquals("application/x-mpegurl", hls?.mimeType)
        assertEquals("https://vod.vimeocdn.com/master.m3u8", hls?.url)
        assertNull(ProviderParsers.parseVimeoConfig("{}", "Vimeo video"))
    }

    @Test
    fun vimeoDrmOnlyConfigIsRejected() {
        val drm = """
            {"video":{"title":"Protected"},
             "request":{"drm":{"asset":"abc","fallback_cdms":{"fairplay":{}}},
               "files":{"progressive":[],
                 "hls":{"default_cdn":"fastly","cdns":{"fastly":{"avc_url":"https://vod.vimeocdn.com/master.m3u8"}}}}}}
        """.trimIndent()
        assertNull(ProviderParsers.parseVimeoConfig(drm, "Vimeo video"))
        assertTrue(ProviderParsers.vimeoIsDrmOnly(drm))
        assertNull(ProviderParsers.parseVimeoConfig("{}", "Vimeo video"))
    }

    @Test
    fun vimeoPlayerPageReadsPlayerConfig() {
        val html = """
            <html><script>window.playerConfig = {"video":{"title":"Ibuka, Justice"},"request":{"files":{"progressive":[],"hls":{"default_cdn":"fastly","cdns":{"fastly":{"avc_url":"https://vod.vimeocdn.com/clear.m3u8"}}}}}};</script></html>
        """.trimIndent()
        val media = ProviderParsers.parseVimeoPlayerPage(html, "Vimeo video")
        assertEquals("Ibuka, Justice", media?.title)
        assertEquals("https://vod.vimeocdn.com/clear.m3u8", media?.url)
        assertEquals(MediaKind.HLS, media?.kind)
        assertNull(ProviderParsers.parseVimeoPlayerPage("<html></html>", "Vimeo video"))
    }

    // ---------------------------------------------------------------- Dailymotion

    @Test
    fun dailymotionMetadataReadsHlsAndRejectsErrors() {
        val json = """
            {"title":"Dailymotion demo video",
             "qualities":{"auto":[{"type":"application/x-mpegURL","url":"https://cdndirector.dailymotion.com/cdn/manifest/video/x84sh87.m3u8?sec=abc"}]}}
        """.trimIndent()
        val media = ProviderParsers.parseDailymotionMetadata(json, "Dailymotion video")
        assertEquals("Dailymotion demo video", media?.title)
        assertEquals(MediaKind.HLS, media?.kind)
        assertEquals(
            "https://cdndirector.dailymotion.com/cdn/manifest/video/x84sh87.m3u8?sec=abc",
            media?.url,
        )

        val mp4 = """
            {"title":"MP4 video",
             "qualities":{
               "auto":[{"type":"application/x-mpegURL","url":"https://cdn.example/master.m3u8"}],
               "720":[{"type":"video/mp4","url":"https://cdn.example/720.mp4"}]}}
        """.trimIndent()
        val mp4Media = ProviderParsers.parseDailymotionMetadata(mp4, "Dailymotion video")
        assertEquals(MediaKind.VIDEO, mp4Media?.kind)
        assertEquals("https://cdn.example/720.mp4", mp4Media?.url)

        val restricted = """{"title":"Hidden","error":{"code":"DM016"},"qualities":{}}"""
        assertNull(ProviderParsers.parseDailymotionMetadata(restricted, "Dailymotion video"))
    }

    // ---------------------------------------------------------------- Twitch

    @Test
    fun twitchClipBuildsSignedMp4Url() {
        val json = """
            {"data":{"clip":{"title":"Nice play",
              "videoQualities":[
                {"quality":"720","sourceURL":"https://clips-media.example/720.mp4"},
                {"quality":"1080","sourceURL":"https://clips-media.example/1080.mp4"}],
              "playbackAccessToken":{"signature":"sig 123","value":"{\"clip_slug\":\"x\"}"}}}}
        """.trimIndent()
        val media = ProviderParsers.parseTwitchClip(json, "Twitch clip")
        assertEquals("Nice play", media?.title)
        assertEquals(MediaKind.VIDEO, media?.kind)
        assertTrue(media?.url?.startsWith("https://clips-media.example/1080.mp4?sig=sig+123&token=") == true)
        assertTrue(media?.url?.contains("%7B%22clip_slug%22%3A%22x%22%7D") == true)
        assertNull(ProviderParsers.parseTwitchClip("""{"data":{"clip":null}}""", "Twitch clip"))
    }

    @Test
    fun twitchVideoAndLiveTokens() {
        val vod = """
            {"data":{"video":{"title":"Patch Notes","playbackAccessToken":{"signature":"sig","value":"value"}}}}
        """.trimIndent()
        val access = ProviderParsers.parseTwitchVideo(vod)
        assertEquals("Patch Notes", access?.title)
        assertEquals("sig", access?.signature)
        assertEquals("value", access?.value)

        val live = """
            {"data":{"streamPlaybackAccessToken":{"signature":"live-sig","value":"live-value"}}}
        """.trimIndent()
        val liveAccess = ProviderParsers.parseTwitchLive(live)
        assertEquals("live-sig", liveAccess?.signature)
        assertEquals("live-value", liveAccess?.value)
        assertNull(ProviderParsers.parseTwitchVideo("""{"data":{"video":null}}"""))
    }

    // ---------------------------------------------------------------- TikTok / Facebook / Instagram

    @Test
    fun tiktokPageReadsPlayAddressAndDescription() {
        val html = """
            <html><script>{"desc":"Cats &amp; dogs","playAddr":"https:\/\/v16-webapp.tiktok.com\/video\/tos\/abc\/?a=1988\u0026mime_type=video_mp4"}</script></html>
        """.trimIndent()
        val media = ProviderParsers.parseTikTokPage(html, "TikTok video")
        assertEquals("Cats & dogs", media?.title)
        assertEquals(
            "https://v16-webapp.tiktok.com/video/tos/abc/?a=1988&mime_type=video_mp4",
            media?.url,
        )
        assertEquals(MediaKind.VIDEO, media?.kind)
        assertNull(ProviderParsers.parseTikTokPage("<html></html>", "TikTok video"))
    }

    @Test
    fun facebookSharePageFindsCanonicalVideoUrl() {
        val videoPage = """
            <html><head><link rel="canonical" href="https://www.facebook.com/TheJoyofPaintingWithBobRoss/videos/bob-ross-on-peacocktv/775659786578418/" /><meta property="og:url" content="https://www.facebook.com/TheJoyofPaintingWithBobRoss/videos/bob-ross-on-peacocktv/775659786578418/" /></head></html>
        """.trimIndent()
        assertEquals(
            "https://www.facebook.com/TheJoyofPaintingWithBobRoss/videos/bob-ross-on-peacocktv/775659786578418/",
            ProviderParsers.parseFacebookCanonicalUrl(videoPage),
        )
        val reelPage = """
            <meta property="og:url" content="https://www.facebook.com/reel/711141428070282/?ref=share&amp;x=1" />
        """.trimIndent()
        assertEquals(
            "https://www.facebook.com/reel/711141428070282/?ref=share&x=1",
            ProviderParsers.parseFacebookCanonicalUrl(reelPage),
        )
        assertNull(ProviderParsers.parseFacebookCanonicalUrl("<html></html>"))
        assertNull(
            ProviderParsers.parseFacebookCanonicalUrl(
                """<link rel="canonical" href="https://example.com/video/1" />""",
            ),
        )
    }

    @Test
    fun facebookPluginPrefersHdSource() {
        val html = """
            <html><script>{"hd_src":"https:\/\/video.xx.fbcdn.net\/v\/hd.mp4?oh=1\u0026oe=2","sd_src":"https:\/\/video.xx.fbcdn.net\/v\/sd.mp4"}</script></html>
        """.trimIndent()
        val media = ProviderParsers.parseFacebookPlugin(html, "Facebook video")
        assertEquals("Facebook video", media?.title)
        assertEquals("https://video.xx.fbcdn.net/v/hd.mp4?oh=1&oe=2", media?.url)
        assertEquals(MediaKind.VIDEO, media?.kind)

        val sdOnly = """<script>{"hd_src":null,"sd_src":"https:\/\/video.xx.fbcdn.net\/v\/sd.mp4"}</script>"""
        val sd = ProviderParsers.parseFacebookPlugin(sdOnly, "Facebook video")
        assertEquals("https://video.xx.fbcdn.net/v/sd.mp4", sd?.url)
        assertNull(ProviderParsers.parseFacebookPlugin("<html></html>", "Facebook video"))
    }

    @Test
    fun instagramEmbedReadsEscapedVideoUrl() {
        val html = """
            <html><script>{"contextJSON":"{\"video_url\":\"https:\/\/scontent.cdninstagram.com\/v\/clip.mp4?x=1\u0026y=2\",\"caption\":\"Reel caption\"}"}</script></html>
        """.trimIndent()
        val media = ProviderParsers.parseInstagramEmbed(html, "Instagram video")
        assertEquals(
            "https://scontent.cdninstagram.com/v/clip.mp4?x=1&y=2",
            media?.url,
        )
        assertNull(ProviderParsers.parseInstagramEmbed("<html></html>", "Instagram video"))
    }

    @Test
    fun instagramEmbedReadsMobileContextJson() {
        val html = """
            <html><script>"contextJSON":"{\"context\":{\"type\":\"GraphVideo\"},\"gql_data\":{\"shortcode_media\":{\"__typename\":\"GraphVideo\",\"video_url\":\"https:\\\/\\\/scontent.cdninstagram.com\\\/v\\\/reel.mp4?x=1\\u0026y=2\",\"edge_media_to_caption\":{\"edges\":[{\"node\":{\"text\":\"Reel caption\"}}]}}}}"</script></html>
        """.trimIndent()
        val media = ProviderParsers.parseInstagramEmbed(html, "Instagram video")
        assertEquals("https://scontent.cdninstagram.com/v/reel.mp4?x=1&y=2", media?.url)
        assertEquals("Reel caption", media?.title)
        assertEquals(MediaKind.VIDEO, media?.kind)
    }

    // ---------------------------------------------------------------- X

    @Test
    fun xVariantsChooseHighestBitrateMp4() {
        val fx = """
            {"code":200,"tweet":{"text":"Liftoff!","author":{"name":"NASA"},
             "media":{"videos":[{"type":"video","variants":[
               {"url":"https://video.twimg.com/a/480.mp4","bitrate":832000,"content_type":"video/mp4"},
               {"url":"https://video.twimg.com/a/1080.mp4","bitrate":10368000,"content_type":"video/mp4"},
               {"url":"https://video.twimg.com/a/pl.m3u8","content_type":"application/x-mpegURL"}]}]}}}
        """.trimIndent()
        val media = ProviderParsers.parseXFxTwitter(fx, "X video")
        assertEquals("Liftoff!", media?.title)
        assertEquals("https://video.twimg.com/a/1080.mp4", media?.url)
        assertEquals(MediaKind.VIDEO, media?.kind)

        val syndication = """
            {"text":"Launch clip","user":{"name":"NASA"},"mediaDetails":[
              {"video_info":{"variants":[
                {"url":"https://video.twimg.com/b/360.mp4","bit_rate":256000,"content_type":"video/mp4"},
                {"url":"https://video.twimg.com/b/720.mp4","bit_rate":2176000,"content_type":"video/mp4"}]}}]}
        """.trimIndent()
        val syn = ProviderParsers.parseXSyndication(syndication, "X video")
        assertEquals("Launch clip", syn?.title)
        assertEquals("https://video.twimg.com/b/720.mp4", syn?.url)
        assertNull(ProviderParsers.parseXFxTwitter("""{"tweet":{"text":"No video"}}""", "X video"))
    }

    // ---------------------------------------------------------------- Reddit / Streamable

    @Test
    fun redditPostUsesHlsAndReadsCrossposts() {
        val json = """
            [{"data":{"children":[{"data":{"title":"Cool clip",
              "secure_media":{"reddit_video":{
                "hls_url":"https://v.redd.it/abc/HLSPlaylist.m3u8?source=fallback",
                "fallback_url":"https://v.redd.it/abc/DASH_720.mp4"}}}}]}}]
        """.trimIndent()
        val media = ProviderParsers.parseRedditPost(json, "Reddit video")
        assertEquals("Cool clip", media?.title)
        assertEquals(MediaKind.HLS, media?.kind)
        assertEquals("https://v.redd.it/abc/HLSPlaylist.m3u8?source=fallback", media?.url)

        val crosspost = """
            [{"data":{"children":[{"data":{"title":"Crosspost",
              "crosspost_parent_list":[{"secure_media":{"reddit_video":{
                "hls_url":"https://v.redd.it/xyz/HLSPlaylist.m3u8"}}}]}}]}}]
        """.trimIndent()
        val cross = ProviderParsers.parseRedditPost(crosspost, "Reddit video")
        assertEquals("Crosspost", cross?.title)
        assertEquals("https://v.redd.it/xyz/HLSPlaylist.m3u8", cross?.url)

        val noVideo = """[{"data":{"children":[{"data":{"title":"Text post"}}]}}]"""
        assertNull(ProviderParsers.parseRedditPost(noVideo, "Reddit video"))
    }

    @Test
    fun streamableReadsMp4AndTitle() {
        val json = """
            {"title":"Please don't eat me!","files":{"mp4":{"url":"https://cdn.streamable.com/video/abc.mp4?token=1","width":852,"height":480}}}
        """.trimIndent()
        val media = ProviderParsers.parseStreamable(json, "Streamable video")
        assertEquals("Please don't eat me!", media?.title)
        assertEquals("https://cdn.streamable.com/video/abc.mp4?token=1", media?.url)
        assertEquals(MediaKind.VIDEO, media?.kind)
        assertNull(ProviderParsers.parseStreamable("{}", "Streamable video"))
    }

    @Test
    fun streamableFixesDuplicatedScheme() {
        val json = """
            {"title":"Moo","files":{"mp4":{"url":"https:https://cdn-cf-west.streamable.com/video/abc.mp4?Expires=1"}}}
        """.trimIndent()
        val media = ProviderParsers.parseStreamable(json, "Streamable video")
        assertEquals("https://cdn-cf-west.streamable.com/video/abc.mp4?Expires=1", media?.url)
        assertEquals("Moo", media?.title)
    }

    @Test
    fun cleanTitleCollapsesWhitespaceAndLimitsLength() {
        assertEquals("Hello world", ProviderParsers.cleanTitle("  Hello\n  world  ", "Fallback"))
        assertEquals("Fallback", ProviderParsers.cleanTitle("   ", "Fallback"))
        assertEquals("Rock & Roll", ProviderParsers.cleanTitle("Rock &amp; Roll", "Fallback"))
        assertEquals("Cats & dogs 😍", ProviderParsers.cleanTitle("Cats &amp;amp; dogs &#128525;", "Fallback"))
        assertEquals("It's ok", ProviderParsers.cleanTitle("It&#39;s ok", "Fallback"))
        val long = ProviderParsers.cleanTitle("a".repeat(200), "Fallback")
        assertEquals(120, long.length)
        assertTrue(long.endsWith("…"))
    }
}
