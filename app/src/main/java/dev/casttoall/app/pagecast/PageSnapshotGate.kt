package dev.casttoall.app.pagecast

/**
 * Decides when a captured page frame should be sent to the TV as a slide.
 *
 * A frame is sent when it differs from the last sent frame by more than [minChangedFraction] of
 * its pixels and either matches the previous capture (the page has settled) or the page has kept
 * changing for [maxUnstablePolls] polls in a row (animated pages still get frames, at a low rate).
 */
class PageSnapshotGate(
    private val minChangedFraction: Double = DEFAULT_MIN_CHANGED_FRACTION,
    private val maxUnstablePolls: Int = DEFAULT_MAX_UNSTABLE_POLLS,
) {
    private var lastSeen: IntArray? = null
    private var seenWidth = 0
    private var seenHeight = 0
    private var lastSent: IntArray? = null
    private var sentWidth = 0
    private var sentHeight = 0
    private var sentAny = false
    private var stablePolls = 0
    private var unstablePolls = 0

    /** Call once per captured frame. Returns true when [pixels] should be sent. */
    fun onFrame(pixels: IntArray, width: Int, height: Int): Boolean {
        require(pixels.size == width * height) { "pixel count does not match size" }
        val seen = lastSeen
        val changedSinceSeen = seen == null || seenWidth != width || seenHeight != height ||
            differs(seen, pixels)
        if (changedSinceSeen) {
            stablePolls = 0
            unstablePolls++
        } else {
            stablePolls++
        }
        lastSeen = pixels.copyOf()
        seenWidth = width
        seenHeight = height
        val sent = lastSent
        val changedSinceSent = sent == null || sentWidth != width || sentHeight != height ||
            differs(sent, pixels)
        if (!changedSinceSent) return false
        if (!sentAny || stablePolls >= 1 || unstablePolls >= maxUnstablePolls) {
            lastSent = pixels.copyOf()
            sentWidth = width
            sentHeight = height
            sentAny = true
            stablePolls = 0
            unstablePolls = 0
            return true
        }
        return false
    }

    /** Forgets the last sent frame so the next frame is sent again (after a failed send). */
    fun forgetSent() {
        lastSent = null
        sentAny = false
    }

    /** Clears all state for a new cast session. */
    fun reset() {
        lastSeen = null
        seenWidth = 0
        seenHeight = 0
        forgetSent()
        stablePolls = 0
        unstablePolls = 0
    }

    private fun differs(a: IntArray, b: IntArray): Boolean {
        val count = b.size
        val allowed = maxOf(1, (count * minChangedFraction).toInt())
        var changed = 0
        for (i in 0 until count) {
            if (a[i] != b[i]) {
                changed++
                if (changed > allowed) return true
            }
        }
        return false
    }

    companion object {
        const val DEFAULT_MIN_CHANGED_FRACTION = 0.001
        const val DEFAULT_MAX_UNSTABLE_POLLS = 3
    }
}
