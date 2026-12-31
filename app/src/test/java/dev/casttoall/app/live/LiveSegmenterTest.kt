package dev.casttoall.app.live

import dev.casttoall.app.proxy.LiveHlsChannel
import dev.casttoall.app.stream.TsMuxer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSegmenterTest {
    private fun videoAccessUnit(size: Int): ByteArray {
        val data = ByteArray(size)
        data[0] = 0
        data[1] = 0
        data[2] = 0
        data[3] = 1
        data[4] = 0x65 // IDR
        for (i in 5 until size) data[i] = (i and 0xFF).toByte()
        return data
    }

    private fun audioFrame(size: Int): TsMuxer.AudioFrame {
        val data = ByteArray(size)
        data[0] = 0xFF.toByte()
        data[1] = 0xF1.toByte()
        for (i in 2 until size) data[i] = (i and 0xFF).toByte()
        return TsMuxer.AudioFrame(data)
    }

    private fun firstVideoPts(ts: ByteArray): Long {
        var offset = 0
        while (offset + 188 <= ts.size) {
            val pid = ((ts[offset + 1].toInt() and 0x1F) shl 8) or (ts[offset + 2].toInt() and 0xFF)
            val pusi = ts[offset + 1].toInt() and 0x40 != 0
            if (pid == TsMuxer.PID_VIDEO && pusi) {
                val afc = (ts[offset + 3].toInt() ushr 4) and 0x03
                var p = offset + 4
                if (afc == 3) p += 1 + (ts[p].toInt() and 0xFF)
                val b0 = ts[p + 9].toLong() and 0xFF
                val b1 = ts[p + 10].toLong() and 0xFF
                val b2 = ts[p + 11].toLong() and 0xFF
                val b3 = ts[p + 12].toLong() and 0xFF
                val b4 = ts[p + 13].toLong() and 0xFF
                val hi = (b0 shr 1) and 0x07
                val mid = ((b1 shl 7) or (b2 shr 1)) and 0x7FFF
                val lo = ((b3 shl 7) or (b4 shr 1)) and 0x7FFF
                return (hi shl 30) or (mid shl 15) or lo
            }
            offset += 188
        }
        return -1
    }

    private fun pesCount(ts: ByteArray, pidWanted: Int): Int {
        var offset = 0
        var count = 0
        while (offset + 188 <= ts.size) {
            val pid = ((ts[offset + 1].toInt() and 0x1F) shl 8) or (ts[offset + 2].toInt() and 0xFF)
            val pusi = ts[offset + 1].toInt() and 0x40 != 0
            if (pid == pidWanted && pusi) count++
            offset += 188
        }
        return count
    }

    private fun videoPesCount(ts: ByteArray): Int = pesCount(ts, TsMuxer.PID_VIDEO)

    private fun audioPesCount(ts: ByteArray): Int = pesCount(ts, TsMuxer.PID_AUDIO)

    @Test
    fun segmentsAreKeyframeBoundedRetimedAndPtsStayContinuous() {
        val channel = LiveHlsChannel("test")
        val segmenter = LiveSegmenter(channel, 15)
        val origin = 1_000_000_000L
        for (i in 0 until 90) {
            val pts = origin + i * 1_000_000L / 15
            // Keyframes on the 2 s boundaries plus encoder auto keyframes at 1 s and 3 s.
            val key = i == 0 || i == 15 || i == 30 || i == 45 || i == 60
            segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(60), pts), key)
        }
        // Before finish: two closed segments (frames 0..29 and 30..59).
        assertEquals(2, channel.segmentCount)
        segmenter.finish()
        assertEquals(3, channel.segmentCount)

        val playlist = channel.playlist(0)
        assertNotNull(playlist)
        playlist!!
        assertTrue(playlist.contains("#EXT-X-MEDIA-SEQUENCE:0"))
        assertTrue(playlist.contains("seg0.ts"))
        assertTrue(playlist.contains("seg1.ts"))
        assertTrue(playlist.contains("seg2.ts"))
        assertTrue(playlist.contains("#EXT-X-ENDLIST"))
        assertTrue(playlist.contains("#EXT-X-TARGETDURATION:3"))
        // Every segment is declared as exactly 2 s.
        assertEquals(3, Regex("#EXTINF:2\\.000,").findAll(playlist).count())

        val pts0 = firstVideoPts(channel.segment(0)!!)
        val pts1 = firstVideoPts(channel.segment(1)!!)
        val pts2 = firstVideoPts(channel.segment(2)!!)
        // Segment starts are session-relative: 0, 2 s and 4 s after the base (90 kHz).
        assertEquals(900_000L, pts0)
        assertEquals(900_000L + 180_000L, pts1)
        assertEquals(900_000L + 360_000L, pts2)
        // No frames are dropped at the boundaries: 3 segments of 30 frames.
        assertEquals(30, videoPesCount(channel.segment(0)!!))
        assertEquals(30, videoPesCount(channel.segment(1)!!))
        assertEquals(30, videoPesCount(channel.segment(2)!!))
        // Video-only segments carry no audio stream.
        assertEquals(0, audioPesCount(channel.segment(0)!!))
    }

    @Test
    fun lateKeyframeKeepsFramesAndStartsNewSegmentAtFixedBoundary() {
        val channel = LiveHlsChannel("late")
        val segmenter = LiveSegmenter(channel, 30)
        val origin = 2_000_000_000L
        for (i in 0 until 63) {
            val pts = origin + i * 1_000_000L / 30
            segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(40), pts), i == 0)
        }
        // Frame 63 (2.1 s, after the 2 s boundary) is a keyframe and opens segment 1.
        val keyPts = origin + 63 * 1_000_000L / 30
        segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(40), keyPts), true)
        assertEquals(1, channel.segmentCount)
        segmenter.finish()
        assertEquals(2, channel.segmentCount)

        // Frames 0..62 (including the non-key frames past 2 s) stay in segment 0, retimed.
        assertEquals(63, videoPesCount(channel.segment(0)!!))
        assertEquals(1, videoPesCount(channel.segment(1)!!))
        assertEquals(900_000L + 180_000L, firstVideoPts(channel.segment(1)!!))
        assertEquals(2, Regex("#EXTINF:2\\.000,").findAll(channel.playlist(0)!!).count())
    }

    @Test
    fun h264AccessUnitStillHasIdrKeyframeAfterMuxing() {
        val channel = LiveHlsChannel("solo")
        val segmenter = LiveSegmenter(channel, 30)
        segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(80), 5_000_000L), true)
        segmenter.finish()
        val ts = channel.segment(0)
        assertNotNull(ts)
        // The muxer payload contains the IDR NAL (type 5) from the access unit.
        assertTrue(ts!!.any { (it.toInt() and 0xFF) == 0x65 })
    }

    @Test
    fun audioFramesAreMuxedIntoTheSegmentThatPublishesNext() {
        val channel = LiveHlsChannel("audio")
        val segmenter = LiveSegmenter(channel, 30, 44_100)
        val origin = 3_000_000_000L
        // Audio arriving before any video is kept for the first segment.
        segmenter.onAudioFrame(audioFrame(20))
        segmenter.onAudioFrame(audioFrame(24))
        for (i in 0 until 60) {
            val pts = origin + i * 1_000_000L / 30
            segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(40), pts), i == 0)
        }
        // Frame 60 (keyframe at 2 s) closes segment 0 with the two queued audio frames.
        segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(40), origin + 2_000_000L), true)
        assertEquals(1, channel.segmentCount)
        val seg0 = channel.segment(0)!!
        assertEquals(60, videoPesCount(seg0))
        assertEquals(2, audioPesCount(seg0))
        // The audio PES uses the audio PID/stream and PTS start at the segment base.
        assertTrue(hasAudioPid(seg0))
        // Audio queued after the boundary goes into the next segment.
        segmenter.onAudioFrame(audioFrame(28))
        segmenter.finish()
        assertEquals(2, channel.segmentCount)
        val seg1 = channel.segment(1)!!
        assertEquals(1, videoPesCount(seg1))
        assertEquals(1, audioPesCount(seg1))
    }

    private fun hasAudioPid(ts: ByteArray): Boolean {
        var offset = 0
        while (offset + 188 <= ts.size) {
            val pid = ((ts[offset + 1].toInt() and 0x1F) shl 8) or (ts[offset + 2].toInt() and 0xFF)
            if (pid == TsMuxer.PID_AUDIO) return true
            offset += 188
        }
        return false
    }
}
