package dev.casttoall.app.cast

import dev.casttoall.app.util.AppLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayAuditTest {
    private fun device() = CastDevice(
        id = "cast-1",
        name = "Basement TV",
        detail = "Chromecast",
        protocol = CastProtocol.GOOGLE_CAST,
    )

    @Test
    fun cleanTextRemovesControlCharactersAndBoundsLength() {
        assertEquals("Tom & Jerry", AuditFormat.cleanText("  Tom\n\t&  Jerry\r "))
        assertNull(AuditFormat.cleanText(" \n\t "))
        assertEquals("abcde…", AuditFormat.cleanText("abcdef", 5))
    }

    @Test
    fun safeUrlDropsQueryFragmentAndTruncates() {
        assertEquals(
            "http://192.168.1.2:8009/path",
            AuditFormat.safeUrl("http://192.168.1.2:8009/path?token=secret#frag"),
        )
        val proxy = "http://192.168.1.2:8009/2ad35354d4876e5ad839f1562a6423d6/proxy?url=secret"
        assertEquals("http://192.168.1.2:8009/<token>/proxy", AuditFormat.safeUrl(proxy))
        assertEquals("http://192.168.1.2:8009/<token>/proxy", AppLog.safeUrl(proxy))
        val live = "http://host/0123456789abcdef/live/abc/index.m3u8?x=1"
        assertEquals("http://host/<token>/live/abc/index.m3u8", AuditFormat.safeUrl(live))
        val long = "http://host/" + "a".repeat(300)
        val safe = AuditFormat.safeUrl(long)
        assertTrue(safe != null && safe.endsWith("…") && safe.length <= 141)
    }

    @Test
    fun summaryDescribesStatesContentAndErrors() {
        assertEquals("Idle", DisplayAuditSnapshot(device()).summary())
        val playing = DisplayAuditSnapshot(
            device = device(),
            state = "playing",
            appName = "Default Media Receiver",
            title = "Test audio",
            contentType = "audio/mp4",
            url = "http://192.168.1.2:8009/tok/proxy?u=secret",
        )
        val line = playing.summary()
        assertTrue(line.startsWith("Playing · Default Media Receiver · \"Test audio\""))
        assertTrue(line.contains("audio/mp4"))
        assertTrue(line.contains("http://192.168.1.2:8009/<token>/proxy"))
        assertFalse(line.contains("secret"))
        assertFalse(line.contains("tok/"))

        val failed = DisplayAuditSnapshot(
            device = device(),
            ok = false,
            state = "error",
            error = "Display did not respond.",
        )
        assertEquals("Error: Display did not respond.", failed.summary())
        val unknown = DisplayAuditSnapshot(
            device = device(),
            state = "unknown",
            note = "AirPlay does not report content from other senders.",
        )
        assertEquals(
            "Status unavailable · AirPlay does not report content from other senders.",
            unknown.summary(),
        )
    }

    @Test
    fun reportBlockShowsDeviceAndSummary() {
        val snapshot = DisplayAuditSnapshot(
            device = device(),
            state = "paused",
            title = "Clip",
            url = "http://host/path",
        )
        val block = snapshot.reportBlock()
        assertTrue(block.startsWith("Basement TV [Chromecast]\n  Paused · \"Clip\""))
        val sonos = DisplayAuditSnapshot(
            device = CastDevice("s1", "Kitchen", "Sonos · One", CastProtocol.DLNA),
            state = "playing",
            title = "Song",
        )
        assertTrue(sonos.reportBlock().startsWith("Kitchen [DLNA · Sonos · One]"))
    }
}
