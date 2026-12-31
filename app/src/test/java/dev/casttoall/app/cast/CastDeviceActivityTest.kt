package dev.casttoall.app.cast

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastDeviceActivityTest {
    private fun device(
        id: String = "cast-1",
        name: String = "Basement TV",
        protocol: CastProtocol = CastProtocol.GOOGLE_CAST,
    ) = CastDevice(id = id, name = name, detail = protocol.label, protocol = protocol)

    private fun active(
        device: CastDevice = device(),
        status: PlaybackStatus = PlaybackStatus.PLAYING,
    ) = ActiveCast(
        protocol = device.protocol,
        device = device,
        status = status,
        positionMs = null,
        durationMs = null,
        mediaTitle = "Test image",
        prompt = null,
        error = null,
    )

    @Test
    fun activeCastMatchesSameProtocolByIdOrName() {
        val target = device()
        assertTrue(CastDeviceActivity.activeCast(target, listOf(active(device(name = "Other")))) != null)
        assertTrue(CastDeviceActivity.activeCast(target, listOf(active(device(id = "other")))) != null)
        assertTrue(
            CastDeviceActivity.activeCast(
                target,
                listOf(active(device(protocol = CastProtocol.DLNA))),
            ) == null,
        )
    }

    @Test
    fun ownCastCountsOnlyWhenConnectingLoadingPlayingOrPaused() {
        val target = device()
        for (status in listOf(
            PlaybackStatus.CONNECTING,
            PlaybackStatus.LOADING,
            PlaybackStatus.PLAYING,
            PlaybackStatus.PAUSED,
        )) {
            assertTrue(status.name, CastDeviceActivity.isCasting(target, listOf(active(status = status)), null))
        }
        assertFalse(CastDeviceActivity.isCasting(target, listOf(active(status = PlaybackStatus.IDLE)), null))
        assertFalse(CastDeviceActivity.isCasting(target, listOf(active(status = PlaybackStatus.ERROR)), null))
        assertFalse(CastDeviceActivity.isCasting(target, emptyList(), null))
    }

    @Test
    fun auditSnapshotCountsActiveStatesOnlyWhenProbeSucceeded() {
        val target = device()
        for (state in listOf("playing", "paused", "loading", "buffering", "app")) {
            val snapshot = DisplayAuditSnapshot(device = target, state = state)
            assertTrue(state, CastDeviceActivity.isCasting(target, emptyList(), snapshot))
        }
        for (state in listOf("idle", "unknown", "error")) {
            val snapshot = DisplayAuditSnapshot(device = target, state = state)
            assertFalse(state, CastDeviceActivity.isCasting(target, emptyList(), snapshot))
        }
        val failed = DisplayAuditSnapshot(device = target, ok = false, state = "error")
        assertFalse(CastDeviceActivity.isCasting(target, emptyList(), failed))
    }
}
