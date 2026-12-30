package dev.casttoall.app.stream

import java.io.ByteArrayOutputStream

/** Helpers for Annex-B H.264 access units (start-code separated NAL units). */
object H264AnnexB {
    /** Splits Annex-B data into NAL units without start codes or trailing zero bytes. */
    fun splitNalUnits(data: ByteArray): List<ByteArray> {
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 2 < data.size) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                if (data[i + 2].toInt() == 1) {
                    starts.add(i)
                    i += 3
                    continue
                }
                if (i + 3 < data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) {
                    starts.add(i)
                    i += 4
                    continue
                }
            }
            i++
        }
        if (starts.isEmpty()) {
            // Raw NAL without a start code (some codec config buffers): trim trailing zeros.
            var end = data.size
            while (end > 0 && data[end - 1].toInt() == 0) end--
            return if (end > 0) listOf(data.copyOfRange(0, end)) else emptyList()
        }
        val out = ArrayList<ByteArray>(starts.size)
        for (index in starts.indices) {
            val start = starts[index]
            val header = if (data[start + 2].toInt() == 1) 3 else 4
            val end = if (index + 1 < starts.size) starts[index + 1] else data.size
            var stop = end
            while (stop > start + header && data[stop - 1].toInt() == 0) stop--
            if (stop > start + header) out.add(data.copyOfRange(start + header, stop))
        }
        return out
    }

    fun nalType(nal: ByteArray): Int = if (nal.isEmpty()) -1 else nal[0].toInt() and 0x1F

    fun isKeyFrame(nal: ByteArray): Boolean = nalType(nal) == 5

    /** SPS/PPS NAL units found in a codec config buffer (csd-0 / csd-1). */
    fun configNalUnits(data: ByteArray): List<ByteArray> =
        splitNalUnits(data).filter { nalType(it) == 7 || nalType(it) == 8 }

    private val AUD = byteArrayOf(0, 0, 0, 1, 9, 0xF0.toByte())

    /**
     * Builds one Annex-B access unit from an encoder output buffer: access unit delimiter,
     * SPS/PPS (from [config]) before an IDR, then all NAL units in the buffer.
     */
    fun accessUnit(frame: ByteArray, config: List<ByteArray> = emptyList()): ByteArray {
        val nals = splitNalUnits(frame).filter { nalType(it) != 9 }
        if (nals.isEmpty()) return ByteArray(0)
        val isIdr = nals.any { nalType(it) == 5 }
        val out = ByteArrayOutputStream(frame.size + 64 + config.sumOf { it.size + 4 })
        out.write(AUD)
        if (isIdr) {
            if (nals.none { nalType(it) == 7 }) config.filter { nalType(it) == 7 }.forEach { writeNal(out, it) }
            if (nals.none { nalType(it) == 8 }) config.filter { nalType(it) == 8 }.forEach { writeNal(out, it) }
        }
        nals.forEach { writeNal(out, it) }
        return out.toByteArray()
    }

    private fun writeNal(out: ByteArrayOutputStream, nal: ByteArray) {
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(1)
        out.write(nal)
    }
}
