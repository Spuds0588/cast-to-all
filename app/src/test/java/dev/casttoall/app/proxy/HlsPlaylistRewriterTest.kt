package dev.casttoall.app.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPlaylistRewriterTest {
    private val proxy: (String) -> String = { url -> "PROXY($url)" }
    private val masterBase = "https://example.com/media/master.m3u8"

    @Test
    fun rewritesVariantPlaylistsRelativeAndAbsolute() {
        val playlist = "#EXTM3U\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=1280000,RESOLUTION=640x360\n" +
            "low/index.m3u8\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=2560000,RESOLUTION=1280x720\n" +
            "https://cdn.example.com/high/index.m3u8?token=abc\n"
        val out = HlsPlaylistRewriter.rewrite(playlist, masterBase, proxy)
        assertTrue(out.contains("PROXY(https://example.com/media/low/index.m3u8)"))
        assertTrue(out.contains("PROXY(https://cdn.example.com/high/index.m3u8?token=abc)"))
        assertTrue(out.contains("#EXT-X-STREAM-INF:BANDWIDTH=1280000,RESOLUTION=640x360"))
    }

    @Test
    fun rewritesMediaPlaylistWithKeysMapsAndSegments() {
        val playlist = "#EXTM3U\n" +
            "#EXT-X-VERSION:7\n" +
            "#EXT-X-TARGETDURATION:6\n" +
            "#EXT-X-KEY:METHOD=AES-128,URI=\"keys/key.bin\",IV=0x00000000000000000000000000000001\n" +
            "#EXT-X-MAP:URI=\"../init.mp4\"\n" +
            "#EXTINF:6.0,\n" +
            "seg-1.m4s\n" +
            "#EXTINF:6.0,\n" +
            "/abs/seg-2.m4s\n" +
            "#EXTINF:6.0,\n" +
            "//cdn.example.net/seg-3.m4s\n" +
            "#EXT-X-ENDLIST\n"
        val base = "https://example.com/media/video/index.m3u8"
        val out = HlsPlaylistRewriter.rewrite(playlist, base, proxy)
        assertTrue(
            out.contains(
                "#EXT-X-KEY:METHOD=AES-128," +
                    "URI=\"PROXY(https://example.com/media/video/keys/key.bin)\"," +
                    "IV=0x00000000000000000000000000000001",
            ),
        )
        assertTrue(out.contains("#EXT-X-MAP:URI=\"PROXY(https://example.com/media/init.mp4)\""))
        assertTrue(out.contains("\nPROXY(https://example.com/media/video/seg-1.m4s)\n"))
        assertTrue(out.contains("\nPROXY(https://example.com/abs/seg-2.m4s)\n"))
        assertTrue(out.contains("\nPROXY(https://cdn.example.net/seg-3.m4s)\n"))
        assertFalse(out.contains("\nseg-1.m4s\n"))
    }

    @Test
    fun rewritesMediaTagUriAndKeepsOtherAttributes() {
        val playlist = "#EXTM3U\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"English\",LANGUAGE=\"en\",URI=\"audio/en.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO=\"aud\"\n" +
            "video.m3u8\n"
        val out = HlsPlaylistRewriter.rewrite(playlist, masterBase, proxy)
        assertTrue(
            out.contains(
                "GROUP-ID=\"aud\",NAME=\"English\",LANGUAGE=\"en\"," +
                    "URI=\"PROXY(https://example.com/media/audio/en.m3u8)\"",
            ),
        )
        assertTrue(out.contains("PROXY(https://example.com/media/video.m3u8)"))
    }

    @Test
    fun leavesNonHttpUrisAndCommentsUntouched() {
        val playlist = "#EXTM3U\n" +
            "# comment line\n" +
            "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://key-id\"\n" +
            "#EXT-X-KEY:METHOD=NONE\n"
        val out = HlsPlaylistRewriter.rewrite(playlist, masterBase, proxy)
        assertEquals(playlist, out)
    }

    @Test
    fun preservesBlankLinesAndMissingTrailingNewline() {
        val playlist = "#EXTM3U\n\n#EXTINF:4.0,\nseg.ts"
        val out = HlsPlaylistRewriter.rewrite(playlist, masterBase, proxy)
        assertEquals("#EXTM3U\n\n#EXTINF:4.0,\nPROXY(https://example.com/media/seg.ts)", out)
    }

    @Test
    fun keepsQueryStringsOnRelativeChildUris() {
        val playlist = "#EXTM3U\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=900000\n" +
            "high/index.m3u8?token=SECRET123\n" +
            "#EXTINF:2.0,\n" +
            "seg-1.ts?token=SECRET123&x=1\n"
        val out = HlsPlaylistRewriter.rewrite(playlist, "http://host/hls/token/master.m3u8?token=SECRET123", proxy)
        assertTrue(out.contains("PROXY(http://host/hls/token/high/index.m3u8?token=SECRET123)"))
        assertTrue(out.contains("PROXY(http://host/hls/token/seg-1.ts?token=SECRET123&x=1)"))
    }

    @Test
    fun resolveHttpResolvesRelativeAndRejectsOtherSchemes() {
        assertEquals(
            "https://example.com/a/seg.ts",
            HlsPlaylistRewriter.resolveHttp("https://example.com/a/b.m3u8", "seg.ts"),
        )
        assertEquals(
            "https://cdn.example.org/x.ts",
            HlsPlaylistRewriter.resolveHttp("https://example.com/a/b.m3u8", "https://cdn.example.org/x.ts"),
        )
        assertEquals(null, HlsPlaylistRewriter.resolveHttp("https://example.com/a/b.m3u8", "skd://key"))
        assertEquals(null, HlsPlaylistRewriter.resolveHttp("not a url", "seg.ts"))
    }
}
