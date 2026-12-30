package dev.casttoall.app.pagecast

import dev.casttoall.app.proxy.LiveHlsChannel
import dev.casttoall.app.stream.TsMuxer
import dev.casttoall.app.util.AppLog

/**
 * Groups encoded H.264 access units into MPEG-TS segments (closed on a keyframe once the
 * current segment has run for at least [SEGMENT_MIN_US]) and publishes them to the live
 * channel. Segment PTS start at 1 s (90 kHz) and follow the encoder timestamps.
 */
class LiveSegmenter(private val channel: LiveHlsChannel, private val fps: Int) {
    private val lock = Any()
    private val frames = ArrayList<TsMuxer.VideoFrame>()
    private var originUs = -1L
    private var segmentStartRelUs = 0L
    private var closed = false

    fun onAccessUnit(frame: TsMuxer.VideoFrame, key: Boolean) {
        synchronized(lock) {
            if (closed) return
            if (originUs < 0) originUs = frame.ptsUs
            val rel = (frame.ptsUs - originUs).coerceAtLeast(0)
            if (frames.isNotEmpty() && key && rel - segmentStartRelUs >= SEGMENT_MIN_US) {
                publishLocked(endRelUs = rel)
                segmentStartRelUs = rel
            }
            if (frames.isEmpty()) segmentStartRelUs = rel
            frames.add(TsMuxer.VideoFrame(frame.annexB, rel))
        }
    }

    /** Publishes the pending frames (if any) and marks the channel finished. */
    fun finish() {
        synchronized(lock) {
            if (closed) return
            closed = true
            if (frames.isNotEmpty()) publishLocked()
            channel.finish()
        }
    }

    private fun publishLocked(endRelUs: Long? = null) {
        // Segment frames must be relative to the segment start; the segment start PTS comes
        // from the session-relative offset so PTS stay continuous across segments.
        val segmentFrames = frames.map {
            TsMuxer.VideoFrame(it.annexB, (it.ptsUs - segmentStartRelUs).coerceAtLeast(0))
        }
        val firstPts = segmentFrames.first().ptsUs
        val lastPts = segmentFrames.last().ptsUs
        val frameUs = 1_000_000L / fps.coerceAtLeast(1)
        // When a keyframe closes the segment, the new keyframe's timestamp is the exact end
        // boundary of this segment. Use it for EXTINF so the playlist timeline matches the
        // TS PTS timeline (encoder frame spacing is sparse and otherwise drifts behind wall time).
        val durationUs = if (endRelUs != null) {
            (endRelUs - segmentStartRelUs).coerceAtLeast(1)
        } else {
            (lastPts - firstPts) + frameUs
        }
        val startPts90k = TsMuxerBasePts90k + segmentStartRelUs * 9 / 100
        val ts = TsMuxer.muxSegment(startPts90k, segmentFrames)
        val durationMs = (durationUs / 1000).coerceAtLeast(1)
        val seq = channel.publishSegment(ts, durationMs)
        AppLog.d("PageCast", "segment seq=$seq frames=${frames.size} dur=${durationMs}ms bytes=${ts.size}")
        frames.clear()
    }

    companion object {
        const val SEGMENT_MIN_US = 1_500_000L
        const val TsMuxerBasePts90k = 900_000L
    }
}
