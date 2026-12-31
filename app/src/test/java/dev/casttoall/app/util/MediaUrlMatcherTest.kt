package dev.casttoall.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaUrlMatcherTest {
    @Test
    fun detectsHlsWithQueryString() {
        val hit = MediaUrlMatcher.detect("https://cdn.example.com/live/master.m3u8?token=abc&expires=1")
        assertEquals(MediaKind.HLS, hit?.kind)
        assertEquals("application/x-mpegurl", hit?.mimeType)
    }

    @Test
    fun detectsDashVideoAndAudio() {
        assertEquals(MediaKind.DASH, MediaUrlMatcher.detect("https://example.com/manifest.mpd")?.kind)
        assertEquals("video/mp4", MediaUrlMatcher.detect("https://example.com/video.MP4")?.mimeType)
        assertEquals(MediaKind.VIDEO, MediaUrlMatcher.detect("https://example.com/a.webm?x=1")?.kind)
        assertEquals("video/x-matroska", MediaUrlMatcher.detect("https://example.com/a.mkv")?.mimeType)
        assertEquals(MediaKind.AUDIO, MediaUrlMatcher.detect("https://example.com/a.mp3")?.kind)
        assertEquals("audio/aac", MediaUrlMatcher.detect("https://example.com/a.aac")?.mimeType)
    }

    @Test
    fun ignoresPagesSegmentsAndNonHttp() {
        assertNull(MediaUrlMatcher.detect("https://example.com/segment.ts"))
        assertNull(MediaUrlMatcher.detect("https://example.com/segment.m4s"))
        assertNull(MediaUrlMatcher.detect("https://example.com/watch?v=abc"))
        assertNull(MediaUrlMatcher.detect("blob:https://example.com/1234"))
        assertNull(MediaUrlMatcher.detect("magnet:?xt=urn:btih:abc"))
    }

    @Test
    fun titleComesFromFileNameOrHost() {
        assertEquals(
            "My Movie.mp4",
            MediaUrlMatcher.titleFromUrl("https://cdn.example.com/files/My%20Movie.mp4?token=abc"),
        )
        assertEquals("example.com", MediaUrlMatcher.titleFromUrl("https://example.com/"))
    }

    @Test
    fun intentFiltersAudioAndVideoStreams() {
        assertTrue(MediaUrlMatcher.matchesIntent(MediaKind.VIDEO, MediaIntent.VIDEO))
        assertTrue(MediaUrlMatcher.matchesIntent(MediaKind.HLS, MediaIntent.VIDEO))
        assertTrue(MediaUrlMatcher.matchesIntent(MediaKind.DASH, MediaIntent.VIDEO))
        assertTrue(!MediaUrlMatcher.matchesIntent(MediaKind.AUDIO, MediaIntent.VIDEO))
        assertTrue(MediaUrlMatcher.matchesIntent(MediaKind.AUDIO, MediaIntent.AUDIO))
        assertTrue(!MediaUrlMatcher.matchesIntent(MediaKind.VIDEO, MediaIntent.AUDIO))
        assertTrue(!MediaUrlMatcher.matchesIntent(MediaKind.HLS, MediaIntent.AUDIO))
        assertTrue(!MediaUrlMatcher.matchesIntent(MediaKind.DASH, MediaIntent.AUDIO))
        MediaKind.entries.forEach { kind ->
            assertTrue(MediaUrlMatcher.matchesIntent(kind, MediaIntent.ANY))
        }
    }

    @Test
    fun mimeForNameAndKindForMime() {
        assertEquals("video/mp4", MediaUrlMatcher.mimeForName("clip.mp4"))
        assertEquals("application/x-mpegurl", MediaUrlMatcher.mimeForName("stream.m3u8"))
        assertNull(MediaUrlMatcher.mimeForName("notes"))
        assertEquals(MediaKind.HLS, MediaUrlMatcher.kindForMime("application/vnd.apple.mpegurl"))
        assertEquals(MediaKind.DASH, MediaUrlMatcher.kindForMime("application/dash+xml"))
        assertEquals(MediaKind.AUDIO, MediaUrlMatcher.kindForMime("audio/mpeg"))
        assertEquals(MediaKind.VIDEO, MediaUrlMatcher.kindForMime("video/mp4"))
        assertTrue(MediaUrlMatcher.isHlsMime("Application/X-MpegURL"))
        assertTrue(MediaUrlMatcher.isDashMime("application/dash+xml"))
    }
}
