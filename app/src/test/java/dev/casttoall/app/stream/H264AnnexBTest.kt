package dev.casttoall.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class H264AnnexBTest {
    private val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1F)
    private val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())

    private fun annexB(vararg nals: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (nal in nals) {
            out.write(byteArrayOf(0, 0, 0, 1))
            out.write(nal)
        }
        return out.toByteArray()
    }

    @Test
    fun splitsNalUnitsWithThreeAndFourByteStartCodes() {
        val data = java.io.ByteArrayOutputStream()
        data.write(byteArrayOf(0, 0, 0, 1))
        data.write(sps)
        data.write(byteArrayOf(0, 0, 1))
        data.write(pps)
        data.write(byteArrayOf(0, 0, 0, 0, 0, 1)) // zero_byte + 4-byte start code
        data.write(byteArrayOf(0x65, 0x11, 0x22, 0))
        data.write(byteArrayOf(0, 0, 0, 1))
        data.write(byteArrayOf(0x41, 0x33, 0x44))
        val nals = H264AnnexB.splitNalUnits(data.toByteArray())
        assertEquals(4, nals.size)
        assertTrue(sps.contentEquals(nals[0]))
        assertTrue(pps.contentEquals(nals[1]))
        assertTrue(byteArrayOf(0x65, 0x11, 0x22).contentEquals(nals[2]))
        assertEquals(1, H264AnnexB.nalType(nals[3]))
        assertTrue(H264AnnexB.isKeyFrame(nals[2]))
        assertFalse(H264AnnexB.isKeyFrame(nals[3]))
    }

    @Test
    fun rawNalWithoutStartCodeIsAccepted() {
        val nals = H264AnnexB.splitNalUnits(sps)
        assertEquals(1, nals.size)
        assertTrue(sps.contentEquals(nals[0]))
        assertEquals(1, H264AnnexB.configNalUnits(sps).size)
        assertEquals(1, H264AnnexB.configNalUnits(pps).size)
        assertEquals(sps.size, H264AnnexB.configNalUnits(sps).first().size)
    }

    @Test
    fun accessUnitPrependsAudAndConfigOnIdr() {
        val idr = annexB(byteArrayOf(0x65, 0x01, 0x02))
        val au = H264AnnexB.accessUnit(idr, listOf(sps, pps))
        val nals = H264AnnexB.splitNalUnits(au)
        // AUD (type 9), SPS, PPS, IDR
        assertEquals(4, nals.size)
        assertEquals(9, H264AnnexB.nalType(nals[0]))
        assertEquals(7, H264AnnexB.nalType(nals[1]))
        assertEquals(8, H264AnnexB.nalType(nals[2]))
        assertEquals(5, H264AnnexB.nalType(nals[3]))
        assertTrue(sps.contentEquals(nals[1]))
        assertTrue(pps.contentEquals(nals[2]))
    }

    @Test
    fun accessUnitSkipsConfigOnNonIdrAndExistingAud() {
        val pFrame = annexB(byteArrayOf(0x09, 0xF0.toByte()), byteArrayOf(0x41, 0x01, 0x02))
        val au = H264AnnexB.accessUnit(pFrame, listOf(sps, pps))
        val nals = H264AnnexB.splitNalUnits(au)
        assertEquals(2, nals.size)
        assertEquals(9, H264AnnexB.nalType(nals[0]))
        assertEquals(1, H264AnnexB.nalType(nals[1]))

        val idrWithConfig = annexB(sps, pps, byteArrayOf(0x65, 0x01))
        val withConfig = H264AnnexB.accessUnit(idrWithConfig, listOf(sps, pps))
        val configNals = H264AnnexB.splitNalUnits(withConfig)
        assertEquals(4, configNals.size)
        assertEquals(9, H264AnnexB.nalType(configNals[0]))
        assertEquals(7, H264AnnexB.nalType(configNals[1]))
        assertEquals(8, H264AnnexB.nalType(configNals[2]))
        assertEquals(5, H264AnnexB.nalType(configNals[3]))
    }
}
