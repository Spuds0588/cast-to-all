package dev.casttoall.app.stream

import java.io.ByteArrayOutputStream

/** ADTS AAC parsing and extraction from audio-only MPEG-TS data. */
object Adts {
    val SAMPLE_RATES = intArrayOf(
        96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
    )

    class Frame(val data: ByteArray, val samples: Int)

    class Stream(val frames: List<Frame>, val sampleRate: Int, val channels: Int) {
        /** Total duration in microseconds from the ADTS frame sample counts. */
        fun durationUs(): Long = frames.sumOf { it.samples.toLong() } * 1_000_000L / sampleRate
    }

    fun isAdts(data: ByteArray): Boolean =
        data.size >= 7 && (data[0].toInt() and 0xFF) == 0xFF && (data[1].toInt() and 0xF0) == 0xF0

    /**
     * Wraps one raw AAC-LC access unit (from MediaCodec) in a 7-byte ADTS header without CRC.
     * Returns null for an unsupported sample rate or channel count.
     */
    fun frame(rawAac: ByteArray, sampleRate: Int, channels: Int): ByteArray? {
        val sfi = SAMPLE_RATES.indexOf(sampleRate)
        if (sfi < 0 || channels !in 1..7 || rawAac.isEmpty()) return null
        val frameLength = 7 + rawAac.size
        if (frameLength > 0x1FFF) return null
        val out = ByteArray(frameLength)
        out[0] = 0xFF.toByte()
        out[1] = 0xF1.toByte() // MPEG-4, layer 00, protection_absent = 1
        out[2] = ((AAC_LC_PROFILE shl 6) or (sfi shl 2) or ((channels shr 2) and 1)).toByte()
        out[3] = (((channels and 0x03) shl 6) or ((frameLength shr 11) and 0x03)).toByte()
        out[4] = ((frameLength shr 3) and 0xFF).toByte()
        out[5] = (((frameLength and 0x07) shl 5) or 0x1F).toByte()
        out[6] = 0xFC.toByte() // buffer fullness 0x7FF (VBR), 1 raw data block
        rawAac.copyInto(out, 7)
        return out
    }

    /** ADTS profile field for AAC-LC: audioObjectType 2 minus 1. */
    private const val AAC_LC_PROFILE = 1

    /**
     * Byte offset after any leading ID3v2 tags (a segment can start with more than one tag, as
     * Apple HLS audio segments carry ID3 PRIV timestamps before the ADTS frames). Returns 0 when
     * there is no complete ID3v2 tag at the start.
     */
    fun skipId3v2(data: ByteArray): Int {
        var offset = 0
        while (offset + 10 <= data.size &&
            data[offset] == 'I'.code.toByte() &&
            data[offset + 1] == 'D'.code.toByte() &&
            data[offset + 2] == '3'.code.toByte()
        ) {
            val flags = data[offset + 5].toInt() and 0xFF
            val size = ((data[offset + 6].toInt() and 0x7F) shl 21) or
                ((data[offset + 7].toInt() and 0x7F) shl 14) or
                ((data[offset + 8].toInt() and 0x7F) shl 7) or
                (data[offset + 9].toInt() and 0x7F)
            val footer = if (flags and 0x10 != 0) 10 else 0
            val total = 10 + size + footer
            if (total < 10 || offset + total > data.size) break
            offset += total
        }
        return offset
    }

    /** Parses back-to-back ADTS frames. Trailing zero padding is ignored; other garbage fails. */
    fun parse(data: ByteArray): Stream? {
        if (!isAdts(data)) return null
        val frames = ArrayList<Frame>()
        var sampleRateIndex = -1
        var channels = -1
        var offset = 0
        while (offset + 7 <= data.size) {
            if (!isAdtsRange(data, offset)) break
            val b1 = data[offset + 1].toInt() and 0xFF
            val b2 = data[offset + 2].toInt() and 0xFF
            val b3 = data[offset + 3].toInt() and 0xFF
            val b4 = data[offset + 4].toInt() and 0xFF
            val b5 = data[offset + 5].toInt() and 0xFF
            val b6 = data[offset + 6].toInt() and 0xFF
            val protectionAbsent = b1 and 1
            val headerLength = if (protectionAbsent == 1) 7 else 9
            val sfi = (b2 shr 2) and 0x0F
            if (sfi >= SAMPLE_RATES.size) return null
            val channelConfig = ((b2 and 0x01) shl 2) or ((b3 shr 6) and 0x03)
            val frameLength = ((b3 and 0x03) shl 11) or (b4 shl 3) or (b5 shr 5)
            if (frameLength < headerLength) return null
            if (offset + frameLength > data.size) return null
            val blocks = (b6 and 0x03) + 1
            if (sampleRateIndex < 0) {
                sampleRateIndex = sfi
                channels = if (channelConfig == 7) 8 else channelConfig
            }
            frames.add(Frame(data.copyOfRange(offset, offset + frameLength), 1024 * blocks))
            offset += frameLength
        }
        if (frames.isEmpty()) return null
        // Anything left must be zero padding.
        for (i in offset until data.size) {
            if (data[i].toInt() != 0) return null
        }
        return Stream(frames, SAMPLE_RATES[sampleRateIndex], channels.coerceAtLeast(1))
    }

    private fun isAdtsRange(data: ByteArray, offset: Int): Boolean {
        if (offset + 7 > data.size) return false
        val b0 = data[offset].toInt() and 0xFF
        val b1 = data[offset + 1].toInt() and 0xFF
        return b0 == 0xFF && (b1 and 0xF0) == 0xF0
    }

    /**
     * Extracts ADTS AAC from an audio-only MPEG-TS segment (PAT/PMT with only stream type 0x0F).
     * Returns null for video TS, other stream types, or malformed data.
     */
    fun fromTsSegment(data: ByteArray): Stream? {
        if (data.size < TS_SIZE * 2 || (data[0].toInt() and 0xFF) != 0x47) return null
        var pmtPid = -1
        var audioPid = -1
        var audioTypeSeen = false
        var hasNonAudio = false
        var index = 0
        while (index + TS_SIZE <= data.size) {
            val b1 = data[index + 1].toInt() and 0xFF
            val b2 = data[index + 2].toInt() and 0xFF
            val b3 = data[index + 3].toInt() and 0xFF
            val pusi = (b1 and 0x40) != 0
            val pid = ((b1 and 0x1F) shl 8) or b2
            val afc = (b3 shr 4) and 0x03
            val payloadStart = packetPayloadStart(data, index, afc)
            if (pusi && payloadStart in (index + 4) until (index + TS_SIZE)) {
                if (pid == 0 && pmtPid < 0) {
                    val section = sectionStart(data, payloadStart, index + TS_SIZE)
                    if (section != null && (data[section].toInt() and 0xFF) == 0x00) {
                        val s = section + 1 + (((data[section + 1].toInt() and 0x0F) shl 8) or (data[section + 2].toInt() and 0xFF))
                        for (p in section + 8 until s - 4 step 4) {
                            val program = ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF)
                            if (program != 0) {
                                pmtPid = ((data[p + 2].toInt() and 0x1F) shl 8) or (data[p + 3].toInt() and 0xFF)
                                break
                            }
                        }
                    }
                } else if (pid == pmtPid && pmtPid >= 0) {
                    val section = sectionStart(data, payloadStart, index + TS_SIZE)
                    if (section != null && (data[section].toInt() and 0xFF) == 0x02) {
                        val sectionLength = ((data[section + 1].toInt() and 0x0F) shl 8) or (data[section + 2].toInt() and 0xFF)
                        val end = minOf(section + 3 + sectionLength - 4, index + TS_SIZE)
                        val programInfoLength = ((data[section + 10].toInt() and 0x0F) shl 8) or (data[section + 11].toInt() and 0xFF)
                        var p = section + 12 + programInfoLength
                        while (p + 5 <= end) {
                            val streamType = data[p].toInt() and 0xFF
                            val elemPid = ((data[p + 1].toInt() and 0x1F) shl 8) or (data[p + 2].toInt() and 0xFF)
                            if (streamType == 0x0F) {
                                if (!audioTypeSeen) {
                                    audioTypeSeen = true
                                    audioPid = elemPid
                                }
                            } else {
                                hasNonAudio = true
                            }
                            val esInfoLength = ((data[p + 3].toInt() and 0x0F) shl 8) or (data[p + 4].toInt() and 0xFF)
                            p += 5 + esInfoLength
                        }
                    }
                }
            }
            index += TS_SIZE
        }
        if (!audioTypeSeen || hasNonAudio || audioPid < 0) return null

        val adts = ByteArrayOutputStream()
        val pes = ByteArrayOutputStream()
        var pesExpected = -1
        var pesStarted = false
        fun flushPes() {
            if (!pesStarted) return
            val bytes = pes.toByteArray()
            val take = if (pesExpected >= 0) minOf(pesExpected, bytes.size) else bytes.size
            adts.write(bytes, 0, take)
            pes.reset()
            pesStarted = false
            pesExpected = -1
        }
        index = 0
        while (index + TS_SIZE <= data.size) {
            val b1 = data[index + 1].toInt() and 0xFF
            val b2 = data[index + 2].toInt() and 0xFF
            val b3 = data[index + 3].toInt() and 0xFF
            val pusi = (b1 and 0x40) != 0
            val pid = ((b1 and 0x1F) shl 8) or b2
            val afc = (b3 shr 4) and 0x03
            if (pid == audioPid && afc and 1 == 1) {
                val start = packetPayloadStart(data, index, afc)
                if (start in (index + 4) until (index + TS_SIZE)) {
                    var p = start
                    if (pusi) {
                        flushPes()
                        if (p + 9 > index + TS_SIZE) { index += TS_SIZE; continue }
                        val streamId = data[p + 3].toInt() and 0xFF
                        if ((data[p].toInt() and 0xFF) != 0 || (data[p + 1].toInt() and 0xFF) != 0 || (data[p + 2].toInt() and 0xFF) != 1) {
                            index += TS_SIZE
                            continue
                        }
                        val pesLen = ((data[p + 4].toInt() and 0xFF) shl 8) or (data[p + 5].toInt() and 0xFF)
                        val hasOptionalHeader = streamId in 0xC0..0xEF || streamId == 0xBD
                        val headerDataLength = if (hasOptionalHeader) data[p + 8].toInt() and 0xFF else 0
                        val payloadOffset = p + (if (hasOptionalHeader) 9 else 6) + headerDataLength
                        if (payloadOffset > index + TS_SIZE) { index += TS_SIZE; continue }
                        pesExpected = if (pesLen > 0) pesLen - 3 - headerDataLength else -1
                        pesStarted = true
                        p = payloadOffset
                    }
                    if (pesStarted && p < index + TS_SIZE) {
                        pes.write(data, p, index + TS_SIZE - p)
                    }
                }
            }
            index += TS_SIZE
        }
        flushPes()
        return parse(adts.toByteArray())
    }

    private fun packetPayloadStart(data: ByteArray, packetStart: Int, afc: Int): Int {
        var p = packetStart + 4
        if (afc == 2) return -1
        if (afc == 3) {
            val afLen = data[p].toInt() and 0xFF
            p += 1 + afLen
        }
        return p
    }

    private fun sectionStart(data: ByteArray, payloadStart: Int, packetEnd: Int): Int? {
        if (payloadStart >= packetEnd) return null
        val pointer = data[payloadStart].toInt() and 0xFF
        val start = payloadStart + 1 + pointer
        return if (start + 12 <= packetEnd) start else null
    }

    private const val TS_SIZE = 188
}
