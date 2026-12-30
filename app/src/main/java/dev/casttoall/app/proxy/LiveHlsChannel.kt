package dev.casttoall.app.proxy

import java.util.Locale

/**
 * In-memory live HLS channel fed by the page-cast encoder: a rolling window of MPEG-TS
 * segments plus a playlist served by [LocalHttpProxy]. Segment sequence numbers are
 * monotonically increasing; the playlist lists the last [MAX_SEGMENTS] segments.
 *
 * The first playlist response waits for [MIN_SEGMENTS_FOR_FIRST_PLAYLIST] segments and hides
 * the newest one. Chromecast's Default Media Receiver (Shaka) anchors its live edge on the
 * newest segment of the first playlist it parses; hiding the newest segment keeps that anchor
 * one segment (~2 s) behind real time so the buffer can always reach the live edge and playback
 * does not stall. Later playlist responses list every available segment.
 */
class LiveHlsChannel(val id: String) {
    private data class Segment(val seq: Long, val data: ByteArray, val durationMs: Long)

    private val lock = Object()
    private val segments = ArrayDeque<Segment>()
    private var nextSeq = 0L
    private var finished = false
    private var firstPlaylistServed = false
    private var maxDurationMs = 0L

    val segmentCount: Int
        get() = synchronized(lock) { segments.size }

    /** Appends a segment and returns its sequence number. */
    fun publishSegment(ts: ByteArray, durationMs: Long): Long {
        synchronized(lock) {
            val seq = nextSeq++
            val duration = durationMs.coerceAtLeast(1)
            segments.addLast(Segment(seq, ts, duration))
            if (duration > maxDurationMs) maxDurationMs = duration
            while (segments.size > MAX_SEGMENTS) segments.removeFirst()
            lock.notifyAll()
            return seq
        }
    }

    fun finish() {
        synchronized(lock) {
            finished = true
            lock.notifyAll()
        }
    }

    fun isFinished(): Boolean = synchronized(lock) { finished }

    /**
     * Live playlist; waits up to [waitMs] for enough segments before the first response.
     * Returns null when no segment is ready.
     */
    fun playlist(waitMs: Long = 4000): String? {
        synchronized(lock) {
            if (!finished && !firstPlaylistServed && segments.size < MIN_SEGMENTS_FOR_FIRST_PLAYLIST) {
                val deadline = System.currentTimeMillis() + waitMs
                while (!finished && segments.size < MIN_SEGMENTS_FOR_FIRST_PLAYLIST) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) break
                    try {
                        lock.wait(remaining)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            if (segments.isEmpty()) return null
            val firstResponse = !firstPlaylistServed
            val listed: List<Segment> = if (firstResponse && !finished) {
                val hide = minOf(HOLD_BACK_FIRST_SEGMENTS, segments.size - 1)
                segments.dropLast(hide)
            } else {
                segments.toList()
            }
            if (firstResponse) firstPlaylistServed = true
            val first = listed.first().seq
            val target = kotlin.math.ceil(maxDurationMs / 1000.0).toInt() + 1
            val sb = StringBuilder(512)
            sb.append("#EXTM3U\n")
            sb.append("#EXT-X-VERSION:3\n")
            sb.append("#EXT-X-TARGETDURATION:").append(maxOf(TARGET_DURATION_MIN, target)).append('\n')
            sb.append("#EXT-X-MEDIA-SEQUENCE:").append(first).append('\n')
            for (segment in listed) {
                sb.append(String.format(Locale.US, "#EXTINF:%.3f,\n", segment.durationMs / 1000.0))
                sb.append("seg").append(segment.seq).append(".ts\n")
            }
            if (finished) sb.append("#EXT-X-ENDLIST\n")
            return sb.toString()
        }
    }

    fun segment(seq: Long): ByteArray? = synchronized(lock) {
        segments.firstOrNull { it.seq == seq }?.data
    }

    companion object {
        const val MAX_SEGMENTS = 16
        const val MIN_SEGMENTS_FOR_FIRST_PLAYLIST = 3
        const val HOLD_BACK_FIRST_SEGMENTS = 1
        const val TARGET_DURATION_MIN = 3
    }
}
