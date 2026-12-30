package dev.casttoall.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TsMuxerTest {
    private fun videoFrame(size: Int, ptsUs: Long): TsMuxer.VideoFrame {
        val data = ByteArray(size)
        data[0] = 0
        data[1] = 0
        data[2] = 0
        data[3] = 1
        data[4] = 0x65 // IDR
        for (i in 5 until size) data[i] = (i and 0xFF).toByte()
        return TsMuxer.VideoFrame(data, ptsUs)
    }

    private fun audioFrame(size: Int): TsMuxer.AudioFrame {
        val data = ByteArray(size)
        data[0] = 0xFF.toByte()
        data[1] = 0xF1.toByte()
        return TsMuxer.AudioFrame(data)
    }

    private fun pidOf(data: ByteArray, offset: Int): Int =
        ((data[offset + 1].toInt() and 0x1F) shl 8) or (data[offset + 2].toInt() and 0xFF)

    private fun pusi(data: ByteArray, offset: Int): Boolean = (data[offset + 1].toInt() and 0x40) != 0

    private fun payloadStart(data: ByteArray, offset: Int): Int {
        val afc = (data[offset + 3].toInt() ushr 4) and 0x03
        var p = offset + 4
        if (afc == 3) p += 1 + (data[p].toInt() and 0xFF)
        return p
    }

    private fun decodePts(data: ByteArray, offset: Int): Long {
        val b0 = data[offset].toLong() and 0xFF
        val b1 = data[offset + 1].toLong() and 0xFF
        val b2 = data[offset + 2].toLong() and 0xFF
        val b3 = data[offset + 3].toLong() and 0xFF
        val b4 = data[offset + 4].toLong() and 0xFF
        val hi = (b0 shr 1) and 0x07
        val mid = ((b1 shl 7) or (b2 shr 1)) and 0x7FFF
        val lo = ((b3 shl 7) or (b4 shr 1)) and 0x7FFF
        return (hi shl 30) or (mid shl 15) or lo
    }

    private fun pesPts(data: ByteArray, pid: Int): List<Long> {
        val out = ArrayList<Long>()
        var offset = 0
        while (offset + 188 <= data.size) {
            if (pidOf(data, offset) == pid && pusi(data, offset)) {
                val p = payloadStart(data, offset)
                val streamId = data[p + 3].toInt() and 0xFF
                if (p + 14 <= offset + 188 && (streamId == 0xE0 || streamId == 0xC0)) {
                    out.add(decodePts(data, p + 9))
                }
            }
            offset += 188
        }
        return out
    }

    @Test
    fun crc32MpegMatchesCheckValue() {
        assertEquals(0x0376E6E7, TsMuxer.crc32Mpeg("123456789".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun videoSegmentHasPatPmtAndPes() {
        val data = TsMuxer.muxSegment(900_000, listOf(videoFrame(400, 0)))
        assertEquals(0, data.size % 188)
        assertTrue(data.size > 188 * 3)
        assertEquals(0x47, data[0].toInt() and 0xFF)
        // PAT packet
        assertEquals(TsMuxer.PID_PAT, pidOf(data, 0))
        assertTrue(pusi(data, 0))
        assertEquals(0x00, data[5].toInt() and 0xFF)
        val patLength = ((data[6].toInt() and 0x0F) shl 8) or (data[7].toInt() and 0xFF)
        assertEquals(13, patLength)
        val pmtPid = ((data[15].toInt() and 0x1F) shl 8) or (data[16].toInt() and 0xFF)
        assertEquals(TsMuxer.PID_PMT, pmtPid)
        // PMT packet
        assertEquals(TsMuxer.PID_PMT, pidOf(data, 188))
        val pmtLength = ((data[188 + 6].toInt() and 0x0F) shl 8) or (data[188 + 7].toInt() and 0xFF)
        assertEquals(18, pmtLength) // one stream
        val pcrPid = ((data[188 + 13].toInt() and 0x1F) shl 8) or (data[188 + 14].toInt() and 0xFF)
        assertEquals(TsMuxer.PID_VIDEO, pcrPid)
        assertEquals(0x1B, data[188 + 17].toInt() and 0xFF)
        val elemPid = ((data[188 + 18].toInt() and 0x1F) shl 8) or (data[188 + 19].toInt() and 0xFF)
        assertEquals(TsMuxer.PID_VIDEO, elemPid)
        // First PES packet: PUSI, PCR flag, PTS 900000, unbounded length
        val pesOffset = 188 * 2
        assertEquals(TsMuxer.PID_VIDEO, pidOf(data, pesOffset))
        assertTrue(pusi(data, pesOffset))
        val afc = (data[pesOffset + 3].toInt() ushr 4) and 0x03
        assertEquals(3, afc)
        assertTrue(data[pesOffset + 4].toInt() >= 7)
        assertTrue(data[pesOffset + 5].toInt() and 0x10 != 0)
        val p = payloadStart(data, pesOffset)
        assertEquals(0, data[p].toInt())
        assertEquals(0, data[p + 1].toInt())
        assertEquals(1, data[p + 2].toInt())
        assertEquals(0xE0, data[p + 3].toInt() and 0xFF)
        assertEquals(0, data[p + 4].toInt())
        assertEquals(0, data[p + 5].toInt())
        assertEquals(900_000L, decodePts(data, p + 9))
        assertEquals(listOf(900_000L), pesPts(data, TsMuxer.PID_VIDEO))
    }

    @Test
    fun videoContinuityCountersIncrement() {
        val data = TsMuxer.muxSegment(900_000, listOf(videoFrame(400, 0)))
        var lastCc = -1
        var offset = 188 * 2
        var count = 0
        while (offset + 188 <= data.size) {
            if (pidOf(data, offset) == TsMuxer.PID_VIDEO) {
                val cc = data[offset + 3].toInt() and 0x0F
                if (lastCc >= 0) assertEquals((lastCc + 1) and 0x0F, cc)
                lastCc = cc
                count++
            }
            offset += 188
        }
        assertTrue(count >= 3)
    }

    @Test
    fun audioOnlySegmentUsesAudioPidAndPcr() {
        val frames = listOf(audioFrame(20), audioFrame(20))
        val data = TsMuxer.muxSegment(900_000, emptyList(), frames, 44100)
        assertEquals(TsMuxer.PID_AUDIO, ((data[188 + 13].toInt() and 0x1F) shl 8) or (data[188 + 14].toInt() and 0xFF))
        assertEquals(0x0F, data[188 + 17].toInt() and 0xFF)
        val pts = pesPts(data, TsMuxer.PID_AUDIO)
        assertEquals(2, pts.size)
        assertEquals(900_000L, pts[0])
        assertEquals(900_000L + 1024L * 90_000L / 44_100L, pts[1])
        // PES length field for the first audio PES = 8 + payload size
        val p = payloadStart(data, 188 * 2)
        val pesLength = ((data[p + 4].toInt() and 0xFF) shl 8) or (data[p + 5].toInt() and 0xFF)
        assertEquals(8 + 20, pesLength)
    }

    @Test
    fun videoAndAudioSegmentListsBothStreams() {
        val data = TsMuxer.muxSegment(900_000, listOf(videoFrame(100, 0)), listOf(audioFrame(20)), 44100)
        val pmtLength = ((data[188 + 6].toInt() and 0x0F) shl 8) or (data[188 + 7].toInt() and 0xFF)
        assertEquals(23, pmtLength) // two streams
        assertNotNull(pesPts(data, TsMuxer.PID_VIDEO).firstOrNull())
        assertNotNull(pesPts(data, TsMuxer.PID_AUDIO).firstOrNull())
    }

    @Test
    fun encodePtsRoundTrip() {
        val pts = 0x1_2345_6789L and 0x1_FFFF_FFFFL
        val encoded = TsMuxer.encodePts(pts, 0x2)
        assertEquals(0x20, encoded[0].toInt() and 0xF0)
        assertEquals(1, encoded[0].toInt() and 1)
        assertEquals(1, encoded[2].toInt() and 1)
        assertEquals(1, encoded[4].toInt() and 1)
        assertEquals(pts, decodePts(encoded, 0))
    }
}
