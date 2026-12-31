package dev.casttoall.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdtsTest {
    private fun adtsFrame(payloadSize: Int, sfi: Int = 4, channels: Int = 1, seed: Int = 1): ByteArray {
        val frameLength = 7 + payloadSize
        val out = ByteArray(frameLength)
        out[0] = 0xFF.toByte()
        out[1] = 0xF1.toByte() // MPEG-4, layer 00, protection_absent = 1
        out[2] = (((1 shl 6) or (sfi shl 2) or ((channels shr 2) and 1))).toByte()
        out[3] = (((channels and 0x03) shl 6) or ((frameLength shr 11) and 0x03)).toByte()
        out[4] = ((frameLength shr 3) and 0xFF).toByte()
        out[5] = (((frameLength and 0x07) shl 5) or 0x1F).toByte()
        out[6] = 0xFC.toByte()
        for (i in 0 until payloadSize) out[7 + i] = ((i + seed) and 0xFF).toByte()
        return out
    }

    @Test
    fun frameBuildsValidAdtsForRawAac() {
        val raw = ByteArray(20) { (it + 1).toByte() }
        val stereo = Adts.frame(raw, 44100, 2)
        assertNotNull(stereo)
        assertEquals(27, stereo!!.size)
        val stream = Adts.parse(stereo)
        assertNotNull(stream)
        stream!!
        assertEquals(44100, stream.sampleRate)
        assertEquals(2, stream.channels)
        assertEquals(1, stream.frames.size)
        assertEquals(1024, stream.frames[0].samples)
        assertTrue(stereo.copyOfRange(7, stereo.size).contentEquals(raw))
        val mono = Adts.frame(raw, 48000, 1)
        assertNotNull(mono)
        val monoStream = Adts.parse(mono!!)
        assertNotNull(monoStream)
        assertEquals(48000, monoStream!!.sampleRate)
        assertEquals(1, monoStream.channels)
        assertNull(Adts.frame(raw, 12345, 2))
        assertNull(Adts.frame(raw, 44100, 0))
        assertNull(Adts.frame(ByteArray(0), 44100, 2))
    }

    @Test
    fun parsesSingleFrame() {
        val frame = adtsFrame(16)
        val stream = Adts.parse(frame)
        assertNotNull(stream)
        stream!!
        assertEquals(1, stream.frames.size)
        assertEquals(44100, stream.sampleRate)
        assertEquals(1, stream.channels)
        assertEquals(1024, stream.frames[0].samples)
        assertTrue(frame.contentEquals(stream.frames[0].data))
        assertEquals(1024L * 1_000_000L / 44100L, stream.durationUs())
    }

    @Test
    fun parsesMultipleFramesAndTrailingZeros() {
        val a = adtsFrame(10, seed = 1)
        val b = adtsFrame(12, seed = 2)
        val data = a + b + ByteArray(3)
        val stream = Adts.parse(data)
        assertNotNull(stream)
        stream!!
        assertEquals(2, stream.frames.size)
        assertTrue(b.contentEquals(stream.frames[1].data))
        assertEquals(2L * 1024L * 1_000_000L / 44100L, stream.durationUs())
    }

    @Test
    fun rejectsGarbageAndTruncatedFrames() {
        assertNull(Adts.parse(ByteArray(20)))
        assertNull(Adts.parse(adtsFrame(10) + byteArrayOf(0x12, 0x34)))
        assertNull(Adts.parse(adtsFrame(20).copyOf(15)))
        assertNull(Adts.parse(ByteArray(0)))
    }

    @Test
    fun audioOnlyTsRoundTripRecoversAdtsFrames() {
        val a = adtsFrame(30, seed = 3)
        val b = adtsFrame(40, seed = 5)
        val ts = TsMuxer.muxSegment(900_000, emptyList(), listOf(TsMuxer.AudioFrame(a), TsMuxer.AudioFrame(b)), 44100)
        val stream = Adts.fromTsSegment(ts)
        assertNotNull(stream)
        stream!!
        assertEquals(2, stream.frames.size)
        assertTrue(a.contentEquals(stream.frames[0].data))
        assertTrue(b.contentEquals(stream.frames[1].data))
        assertEquals(44100, stream.sampleRate)
        assertEquals(1, stream.channels)
    }

    @Test
    fun skipsLeadingId3v2Tags() {
        fun id3(payload: Int, footer: Boolean = false): ByteArray {
            val flags = if (footer) 0x10 else 0
            val header = byteArrayOf(
                'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, flags.toByte(),
                ((payload shr 21) and 0x7F).toByte(), ((payload shr 14) and 0x7F).toByte(),
                ((payload shr 7) and 0x7F).toByte(), (payload and 0x7F).toByte(),
            )
            return header + ByteArray(payload) + if (footer) ByteArray(10) else ByteArray(0)
        }
        val audio = adtsFrame(16)
        assertEquals(122, Adts.skipId3v2(id3(63) + id3(39) + audio))
        assertEquals(0, Adts.skipId3v2(audio))
        assertEquals(40, Adts.skipId3v2(id3(20, footer = true) + audio))
        assertEquals(0, Adts.skipId3v2(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte())))
        assertNull(Adts.parse(id3(63) + id3(39) + audio))
    }

    @Test
    fun videoTsSegmentReturnsNull() {
        val video = byteArrayOf(0, 0, 0, 1, 0x65, 1, 2, 3, 4, 5, 6, 7)
        val ts = TsMuxer.muxSegment(
            900_000,
            listOf(TsMuxer.VideoFrame(video, 0)),
            listOf(TsMuxer.AudioFrame(adtsFrame(20))),
            44100,
        )
        assertNull(Adts.fromTsSegment(ts))
        assertNull(Adts.fromTsSegment(ByteArray(500)))
    }
}
