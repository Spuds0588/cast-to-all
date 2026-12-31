package dev.casttoall.app.pagecast

import dev.casttoall.app.proxy.LiveHlsChannel
import dev.casttoall.app.stream.TsMuxer
import dev.casttoall.app.util.AppLog

/**
 * Groups encoded H.264 access units into fixed 2 s MPEG-TS segments.
 *
 * A segment starts at the encoder's keyframe nearest to each 2 s grid point and ends at the
 * next one (keyframes from the encoder's own I-frame interval that fall mid-segment stay
 * inside it). All frames between two keyframes are kept and retimed linearly to fill exactly
 * [SEGMENT_DURATION_MS]: the TS timeline has no gaps or overlaps at segment borders and every
 * playlist entry declares 2.000 s. Boundaries follow the encoder timestamp timeline, not wall
 * clock, so the playlist timeline advances evenly and production keeps pace with real time.
 * Segment PTS start at 1 s (90 kHz) and follow the encoder timestamps.
 */
class LiveSegmenter(private val channel: LiveHlsChannel, private val fps: Int) {
    private class Pending(val annexB: ByteArray, val relUs: Long)

    private val lock = Any()
    private val frames = ArrayList<Pending>()
    private var originUs = -1L
    private var segmentStartRelUs = 0L
    private var segmentIndex = 0L
    private var closed = false
    private var lastPublishWallMs = 0L
    private var droppedTotal = 0L

    fun onAccessUnit(frame: TsMuxer.VideoFrame, key: Boolean) {
        synchronized(lock) {
            if (closed) return
            if (originUs < 0) {
                if (!key) {
                    droppedTotal++
                    return
                }
                originUs = frame.ptsUs
                lastPublishWallMs = System.currentTimeMillis()
            }
            val rel = (frame.ptsUs - originUs).coerceAtLeast(0)
            if (frames.isEmpty()) {
                // A segment must start with a keyframe.
                if (!key) {
                    droppedTotal++
                    return
                }
                segmentStartRelUs = rel
                frames.add(Pending(frame.annexB, rel))
                return
            }
            val boundary = (segmentIndex + 1) * SEGMENT_DURATION_US
            if (key && rel >= boundary - KEY_EARLY_US) {
                publishLocked(endRelUs = rel)
                segmentIndex++
                segmentStartRelUs = rel
                frames.add(Pending(frame.annexB, rel))
                return
            }
            frames.add(Pending(frame.annexB, rel))
        }
    }

    /** Publishes the pending frames (if any) and marks the channel finished. */
    fun finish() {
        synchronized(lock) {
            if (closed) return
            closed = true
            if (frames.isNotEmpty()) {
                val frameUs = 1_000_000L / fps.coerceAtLeast(1)
                val endRel = maxOf(frames.last().relUs + frameUs, segmentStartRelUs + 1)
                publishLocked(endRelUs = endRel)
            }
            AppLog.i(
                "PageCast",
                "segmenter finished segments=${channel.segmentCount} dropped=$droppedTotal",
            )
            channel.finish()
        }
    }

    private fun publishLocked(endRelUs: Long) {
        if (frames.isEmpty()) return
        val spanUs = (endRelUs - segmentStartRelUs).coerceAtLeast(1)
        // Retime the segment's frames so the first frame sits at 0 and the last frame's end
        // lands on the segment boundary: no timeline gap between segments, no dropped frames.
        val retimed = ArrayList<TsMuxer.VideoFrame>(frames.size)
        for (frame in frames) {
            val offset = (frame.relUs - segmentStartRelUs).coerceIn(0, spanUs - 1)
            val ptsUs = offset * SEGMENT_DURATION_US / spanUs
            retimed.add(TsMuxer.VideoFrame(frame.annexB, ptsUs.coerceAtMost(SEGMENT_DURATION_US - 1)))
        }
        val now = System.currentTimeMillis()
        val wallMs = (now - lastPublishWallMs).coerceAtLeast(0)
        lastPublishWallMs = now
        // Segment PTS start from the session-relative offset so PTS stay continuous.
        val startPts90k = BASE_PTS_90K + segmentIndex * SEGMENT_DURATION_US * 9 / 100
        val ts = TsMuxer.muxSegment(startPts90k, retimed)
        val seq = channel.publishSegment(ts, SEGMENT_DURATION_MS.toLong())
        val slotStartRel = segmentIndex * SEGMENT_DURATION_US
        AppLog.d(
            "PageCast",
            "segment seq=$seq idx=$segmentIndex frames=${frames.size} dur=${SEGMENT_DURATION_MS}ms " +
                "wall=${wallMs}ms content=${spanUs / 1000}ms keyOff=${(segmentStartRelUs - slotStartRel) / 1000}ms " +
                "bytes=${ts.size}",
        )
        frames.clear()
    }

    companion object {
        const val SEGMENT_DURATION_MS = 2_000
        const val SEGMENT_DURATION_US = 2_000_000L
        const val BASE_PTS_90K = 900_000L

        /** A keyframe up to this much before a grid boundary opens the next segment. */
        const val KEY_EARLY_US = 300_000L
    }
}
