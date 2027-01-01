package dev.casttoall.app.resolver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoLinkParserTest {
    private fun parse(url: String): VideoLink? = VideoLinkParser.parse(url)

    @Test
    fun parsesYoutubeLinks() {
        val short = parse("https://youtu.be/dQw4w9WgXcQ?si=abc123")
        assertEquals(VideoSite.YOUTUBE, short?.site)
        assertEquals("dQw4w9WgXcQ", short?.id)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", short?.pageUrl)

        assertEquals("dQw4w9WgXcQ", parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123")?.id)
        assertEquals("dQw4w9WgXcQ", parse("https://m.youtube.com/shorts/dQw4w9WgXcQ")?.id)
        assertEquals("dQw4w9WgXcQ", parse("https://www.youtube.com/embed/dQw4w9WgXcQ")?.id)
        assertEquals("dQw4w9WgXcQ", parse("https://www.youtube.com/live/dQw4w9WgXcQ")?.id)
        assertEquals("dQw4w9WgXcQ", parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ")?.id)

        assertNull(parse("https://www.youtube.com/@somechannel"))
        assertNull(parse("https://www.youtube.com/watch?v=short"))
        assertNull(parse("https://www.youtube.com/watch"))
    }

    @Test
    fun parsesVimeoLinks() {
        val normal = parse("https://vimeo.com/76979871")
        assertEquals(VideoSite.VIMEO, normal?.site)
        assertEquals("76979871", normal?.id)
        assertEquals("https://vimeo.com/76979871", normal?.pageUrl)
        assertNull(normal?.extra)

        val player = parse("https://player.vimeo.com/video/76979871?autoplay=1")
        assertEquals("76979871", player?.id)

        val unlisted = parse("https://vimeo.com/123456789/abc123def")
        assertEquals("123456789", unlisted?.id)
        assertEquals("abc123def", unlisted?.extra)
        assertEquals("https://vimeo.com/123456789/abc123def", unlisted?.pageUrl)

        assertEquals("76979871", parse("https://vimeo.com/channels/staffpicks/76979871")?.id)
        assertNull(parse("https://vimeo.com/channels/staffpicks"))
    }

    @Test
    fun parsesDailymotionLinks() {
        val normal = parse("https://www.dailymotion.com/video/x84sh87?playlist=x123")
        assertEquals(VideoSite.DAILYMOTION, normal?.site)
        assertEquals("x84sh87", normal?.id)
        assertEquals("https://www.dailymotion.com/video/x84sh87", normal?.pageUrl)
        assertEquals("x84sh87", parse("https://dai.ly/x84sh87")?.id)
        assertEquals("x84sh87", parse("https://www.dailymotion.com/embed/video/x84sh87")?.id)
        assertNull(parse("https://www.dailymotion.com/"))
    }

    @Test
    fun parsesTwitchLinks() {
        val clip = parse("https://clips.twitch.tv/ObliviousObservantDunlinRalpherZ?tt_content=url")
        assertEquals(VideoSite.TWITCH, clip?.site)
        assertEquals("clip:ObliviousObservantDunlinRalpherZ", clip?.id)
        assertEquals("https://clips.twitch.tv/ObliviousObservantDunlinRalpherZ", clip?.pageUrl)

        assertEquals("clip:SomeSlug_1", parse("https://www.twitch.tv/somechannel/clip/SomeSlug_1")?.id)
        assertEquals("vod:2137243892", parse("https://www.twitch.tv/videos/2137243892")?.id)
        assertEquals("live:somechannel", parse("https://www.twitch.tv/somechannel")?.id)
        assertNull(parse("https://www.twitch.tv/videos"))
        assertNull(parse("https://www.twitch.tv/directory"))
    }

    @Test
    fun parsesTikTokLinks() {
        val full = parse("https://www.tiktok.com/@scout2015/video/6718335390845095173?is_from_webapp=1")
        assertEquals(VideoSite.TIKTOK, full?.site)
        assertEquals("6718335390845095173", full?.id)
        assertEquals(
            "https://www.tiktok.com/@scout2015/video/6718335390845095173",
            full?.pageUrl,
        )
        assertFalse(full?.shortLink == true)

        val short = parse("https://vm.tiktok.com/ZMabc123def/")
        assertEquals(VideoSite.TIKTOK, short?.site)
        assertTrue(short?.shortLink == true)
        assertNull(parse("https://www.tiktok.com/@scout2015"))
    }

    @Test
    fun parsesFacebookLinks() {
        val watch = parse("https://www.facebook.com/watch/?v=10152454700553553&ref=sharing")
        assertEquals(VideoSite.FACEBOOK, watch?.site)
        assertEquals("10152454700553553", watch?.id)
        assertEquals("https://www.facebook.com/watch/?v=10152454700553553", watch?.pageUrl)

        val short = parse("https://fb.watch/abc123/")
        assertEquals(VideoSite.FACEBOOK, short?.site)
        assertTrue(short?.shortLink == true)

        val pageVideo = parse("https://www.facebook.com/FacebookDevelopers/videos/10152454700553553/")
        assertEquals("10152454700553553", pageVideo?.id)
        assertEquals(
            "https://www.facebook.com/FacebookDevelopers/videos/10152454700553553/",
            pageVideo?.pageUrl,
        )
        val reel = parse("https://www.facebook.com/reel/1234567890/")
        assertEquals("1234567890", reel?.id)
        assertEquals("https://www.facebook.com/reel/1234567890/", reel?.pageUrl)
        assertNull(parse("https://www.facebook.com/somepage"))
    }

    @Test
    fun parsesInstagramLinks() {
        val reel = parse("https://www.instagram.com/reel/DUcSgTDEQRm/?igsh=abc")
        assertEquals(VideoSite.INSTAGRAM, reel?.site)
        assertEquals("DUcSgTDEQRm", reel?.id)
        assertEquals("https://www.instagram.com/reel/DUcSgTDEQRm/", reel?.pageUrl)

        val post = parse("https://www.instagram.com/p/C99GiAZxml2/")
        assertEquals("C99GiAZxml2", post?.id)
        assertEquals("https://www.instagram.com/p/C99GiAZxml2/", post?.pageUrl)
        assertNull(parse("https://www.instagram.com/someuser/"))
    }

    @Test
    fun parsesXLinks() {
        val x = parse("https://x.com/NASA/status/2039473910987534599?s=20")
        assertEquals(VideoSite.X, x?.site)
        assertEquals("2039473910987534599", x?.id)
        assertEquals("https://x.com/i/status/2039473910987534599", x?.pageUrl)

        assertEquals("2039473910987534599", parse("https://twitter.com/i/web/status/2039473910987534599/video/1")?.id)
        assertEquals("2039473910987534599", parse("https://mobile.twitter.com/NASA/statuses/2039473910987534599")?.id)
        assertNull(parse("https://x.com/NASA"))
    }

    @Test
    fun parsesRedditLinks() {
        val post = parse("https://www.reddit.com/r/videos/comments/1xzwc5z/some_title/?utm_source=share")
        assertEquals(VideoSite.REDDIT, post?.site)
        assertEquals("1xzwc5z", post?.id)
        assertEquals("https://www.reddit.com/comments/1xzwc5z", post?.pageUrl)
        assertEquals("1xzwc5z", parse("https://redd.it/1xzwc5z")?.id)
        assertEquals("1xzwc5z", parse("https://old.reddit.com/r/videos/comments/1xzwc5z/title/")?.id)

        val share = parse("https://www.reddit.com/r/videos/s/abc123/")
        assertTrue(share?.shortLink == true)
        assertNull(parse("https://www.reddit.com/r/videos/"))
    }

    @Test
    fun parsesStreamableAndRejectsOtherSites() {
        val streamable = parse("https://streamable.com/moo")
        assertEquals(VideoSite.STREAMABLE, streamable?.site)
        assertEquals("moo", streamable?.id)
        assertEquals("https://streamable.com/moo", streamable?.pageUrl)
        assertEquals("moo", parse("https://streamable.com/e/moo")?.id)

        assertNull(parse("https://example.com/watch?v=abc"))
        assertNull(parse("https://streamable.com/videos"))
        assertNull(parse("not a url"))
        assertNull(parse("ftp://example.com/video.mp4"))
    }
}
