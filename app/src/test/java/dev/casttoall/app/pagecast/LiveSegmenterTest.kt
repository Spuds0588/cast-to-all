package dev.casttoall.app.pagecast

import dev.casttoall.app.proxy.LiveHlsChannel
import dev.casttoall.app.stream.H264AnnexB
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

    @Test
    fun segmentsCloseOnKeyframesAndPtsStayContinuous() {
        val channel = LiveHlsChannel("test")
        val segmenter = LiveSegmenter(channel, 15)
        val origin = 1_000_000_000L
        val frameUs = 1_000_000L / 15
        for (i in 0 until 90) {
            val pts = origin + i * frameUs
            // Keyframes at 0 s, 2 s and 4 s.
            val key = i == 0 || i == 30 || i == 60
            segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(60), pts), key)
        }
        // Before finish: two closed segments (0..29 and 30..59).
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

        val pts0 = firstVideoPts(channel.segment(0)!!)
        val pts1 = firstVideoPts(channel.segment(1)!!)
        val pts2 = firstVideoPts(channel.segment(2)!!)
        // Segment starts are session-relative: 0, 30 and 60 frames after the base (90 kHz).
        val key1RelUs = 30 * frameUs
        val key2RelUs = 60 * frameUs
        assertEquals(900_000L, pts0)
        assertEquals(900_000L + key1RelUs * 9 / 100, pts1)
        assertEquals(900_000L + key2RelUs * 9 / 100, pts2)
        // 30 frames at 15 fps = 2 s = about 180 000 ticks at 90 kHz.
        assertTrue(pts1 - pts0 in 179_000L..180_000L)
    }

    @Test
    fun h264AccessUnitStillHasIdrKeyframeAfterMuxing() {
        val channel = LiveHlsChannel("solo")
        val segmenter = LiveSegmenter(channel, 15)
        segmenter.onAccessUnit(TsMuxer.VideoFrame(videoAccessUnit(80), 5_000_000L), true)
        segmenter.finish()
        val ts = channel.segment(0)
        assertNotNull(ts)
        // The muxer payload contains the IDR NAL (type 5) from the access unit.
        assertTrue(ts!!.any { (it.toInt() and 0xFF) == 0x65 })
    }
}
