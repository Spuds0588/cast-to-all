package dev.casttoall.app.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmbUriTest {
    @Test
    fun parsesServerAndPort() {
        assertEquals("nas.local" to 445, SmbUri.parseServer("nas.local"))
        assertEquals("192.168.1.20" to 1445, SmbUri.parseServer("192.168.1.20:1445"))
        assertEquals("fe80::1" to 445, SmbUri.parseServer("[fe80::1]"))
        assertEquals("fe80::1" to 4450, SmbUri.parseServer("[fe80::1]:4450"))
        assertNull(SmbUri.parseServer(""))
        assertNull(SmbUri.parseServer("host:notaport"))
        assertNull(SmbUri.parseServer("host:70000"))
        assertNull(SmbUri.parseServer("host/share"))
    }

    @Test
    fun parsesSmbUrlWithCredentialsAndPath() {
        val parsed = SmbUri.parse("smb://alice:s%40cret@nas.local:4455/Media/Shows/My%20Clip.mp4")
        assertEquals(
            SmbUri.Parsed(
                server = "nas.local",
                port = 4455,
                username = "alice",
                password = "s@cret",
                share = "Media",
                path = "Shows\\My Clip.mp4",
            ),
            parsed,
        )
        assertNull(SmbUri.parse("https://example.com/a.mp4"))
        assertNull(SmbUri.parse("smb://"))
    }

    @Test
    fun normalizesSplitsAndJoinsPaths() {
        assertEquals("folder\\clip.mp4", SmbUri.normalizePath("/folder//clip.mp4"))
        assertEquals("Media" to "Movies\\Film.mp4", SmbUri.splitSharePath("Media/Movies/Film.mp4"))
        assertEquals("Media" to "", SmbUri.splitSharePath("/Media/"))
        assertEquals("Movies", SmbUri.parentPath("Movies\\Film.mp4"))
        assertEquals("", SmbUri.parentPath("Movies"))
        assertEquals("Movies\\Film.mp4", SmbUri.join("Movies", "Film.mp4"))
    }
}
