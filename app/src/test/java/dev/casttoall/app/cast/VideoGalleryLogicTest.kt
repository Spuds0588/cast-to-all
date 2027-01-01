package dev.casttoall.app.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoGalleryLogicTest {
    private fun device(
        id: String = "cast-1",
        name: String = "Basement TV",
        protocol: CastProtocol = CastProtocol.GOOGLE_CAST,
    ) = CastDevice(id = id, name = name, detail = protocol.label, protocol = protocol)

    private fun active(
        device: CastDevice = device(),
        status: PlaybackStatus = PlaybackStatus.PLAYING,
        mediaTitle: String? = "clip1.mp4",
        finished: Boolean = false,
    ) = ActiveCast(
        protocol = device.protocol,
        device = device,
        status = status,
        positionMs = null,
        durationMs = null,
        mediaTitle = mediaTitle,
        prompt = null,
        error = null,
        finished = finished,
    )

    @Test
    fun classifyWaitsForTheCurrentVideoToPlayBeforeAcceptingFinish() {
        // A finished flag while the next video loads (for example a stale status) must not advance.
        assertEquals(
            GalleryCastState.WAITING,
            VideoGalleryLogic.classify(
                active = active(status = PlaybackStatus.IDLE, finished = true),
                currentTitle = "clip1.mp4",
                everSeen = false,
                played = false,
                sinceLoadMs = 500L,
            ),
        )
        // Once the video has played, an idle FINISHED status advances the gallery.
        assertEquals(
            GalleryCastState.FINISHED,
            VideoGalleryLogic.classify(
                active = active(status = PlaybackStatus.IDLE, finished = true),
                currentTitle = "clip1.mp4",
                everSeen = true,
                played = true,
                sinceLoadMs = 60_000L,
            ),
        )
    }

    @Test
    fun classifyWaitsDuringTransitionThenDropsReplacedOrMissingDisplays() {
        val destination = CastDestination(CastProtocol.GOOGLE_CAST, device())
        val otherTitle = active(mediaTitle = "clip2.mp4")
        assertEquals(
            GalleryCastState.WAITING,
            VideoGalleryLogic.classify(otherTitle, "clip1.mp4", true, true, 1_000L, 8_000L),
        )
        assertEquals(
            GalleryCastState.REPLACED,
            VideoGalleryLogic.classify(otherTitle, "clip1.mp4", true, true, 8_001L, 8_000L),
        )
        assertEquals(
            GalleryCastState.WAITING,
            VideoGalleryLogic.classify(null, "clip1.mp4", false, false, 1_000L, 8_000L),
        )
        assertEquals(
            GalleryCastState.GONE,
            VideoGalleryLogic.classify(null, "clip1.mp4", true, true, 1_000L, 8_000L),
        )
        assertEquals(
            GalleryCastState.GONE,
            VideoGalleryLogic.classify(null, "clip1.mp4", false, false, 8_001L, 8_000L),
        )
        assertEquals(
            GalleryCastState.ERROR,
            VideoGalleryLogic.classify(
                active(status = PlaybackStatus.ERROR),
                "clip1.mp4",
                true,
                true,
                5_000L,
                8_000L,
            ),
        )
        assertTrue(VideoGalleryLogic.matches(otherTitle, destination))
        assertFalse(
            VideoGalleryLogic.matches(
                active(device = device(protocol = CastProtocol.DLNA), mediaTitle = "clip1.mp4"),
                destination,
            ),
        )
    }

    @Test
    fun destinationKeyUsesIdOrName() {
        val destination = CastDestination(CastProtocol.GOOGLE_CAST, device(id = "", name = "Basement TV"))
        assertEquals("GOOGLE_CAST:Basement TV", VideoGalleryLogic.destinationKey(destination))
    }

    @Test
    fun onlyPlayingOrPausedStatesCountAsPlayed() {
        assertTrue(VideoGalleryLogic.countsAsPlayed(active(status = PlaybackStatus.PLAYING), "clip1.mp4"))
        assertTrue(VideoGalleryLogic.countsAsPlayed(active(status = PlaybackStatus.PAUSED), "clip1.mp4"))
        assertFalse(VideoGalleryLogic.countsAsPlayed(active(status = PlaybackStatus.LOADING), "clip1.mp4"))
        assertFalse(
            VideoGalleryLogic.countsAsPlayed(
                active(status = PlaybackStatus.PLAYING, mediaTitle = "other"),
                "clip1.mp4",
            ),
        )
    }
}
