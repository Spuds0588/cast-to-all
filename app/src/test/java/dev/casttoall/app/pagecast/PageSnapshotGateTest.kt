package dev.casttoall.app.pagecast

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSnapshotGateTest {
    private fun frame(value: Int, size: Int = 100) = IntArray(size) { value }

    @Test
    fun firstFrameIsSent() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1)
        assertTrue(gate.onFrame(frame(0), 10, 10))
    }

    @Test
    fun unchangedFrameIsNotSentAgain() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1)
        assertTrue(gate.onFrame(frame(0), 10, 10))
        assertFalse(gate.onFrame(frame(0), 10, 10))
        assertFalse(gate.onFrame(frame(0), 10, 10))
    }

    @Test
    fun smallChangeBelowThresholdIsIgnored() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1)
        assertTrue(gate.onFrame(frame(0), 10, 10))
        val small = frame(0).also {
            it[0] = 1
            it[1] = 1
        }
        assertFalse(gate.onFrame(small, 10, 10))
        assertFalse(gate.onFrame(small, 10, 10))
    }

    @Test
    fun changeIsSentAfterPageSettles() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1)
        assertTrue(gate.onFrame(frame(0), 10, 10))
        val next = frame(5)
        assertFalse(gate.onFrame(next, 10, 10))
        assertTrue(gate.onFrame(next, 10, 10))
        assertFalse(gate.onFrame(next, 10, 10))
    }

    @Test
    fun constantlyChangingPageIsSentEveryFewPolls() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1, maxUnstablePolls = 3)
        assertTrue(gate.onFrame(frame(1), 10, 10))
        assertFalse(gate.onFrame(frame(2), 10, 10))
        assertFalse(gate.onFrame(frame(3), 10, 10))
        assertTrue(gate.onFrame(frame(4), 10, 10))
        assertFalse(gate.onFrame(frame(5), 10, 10))
        assertFalse(gate.onFrame(frame(6), 10, 10))
        assertTrue(gate.onFrame(frame(7), 10, 10))
    }

    @Test
    fun sizeChangeIsSentAfterPageSettles() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1)
        assertTrue(gate.onFrame(frame(0, 100), 10, 10))
        val resized = frame(0, 200)
        assertFalse(gate.onFrame(resized, 20, 10))
        assertTrue(gate.onFrame(resized, 20, 10))
    }

    @Test
    fun forgetSentResendsNextFrame() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1)
        assertTrue(gate.onFrame(frame(0), 10, 10))
        gate.forgetSent()
        assertTrue(gate.onFrame(frame(0), 10, 10))
    }

    @Test
    fun resetForgetsEverything() {
        val gate = PageSnapshotGate(minChangedFraction = 0.1)
        assertTrue(gate.onFrame(frame(0), 10, 10))
        gate.reset()
        assertTrue(gate.onFrame(frame(0), 10, 10))
    }
}
