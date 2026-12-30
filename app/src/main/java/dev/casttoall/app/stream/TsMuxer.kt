package dev.casttoall.app.stream

import java.io.ByteArrayOutputStream

/**
 * Minimal MPEG-TS muxer for HLS segments: one PAT + PMT per segment, H.264 video (stream type
 * 0x1B) and ADTS AAC audio (stream type 0x0F) in PES packets, PCR on the video PID (or audio
 * PID for audio-only). Timestamps are 90 kHz.
 */
object TsMuxer {
    const val PID_PAT = 0x0000
    const val PID_PMT = 0x1000
    const val PID_VIDEO = 0x0100
    const val PID_AUDIO = 0x0101
    private const val TS_PACKET = 188
    private const val STREAM_TYPE_H264 = 0x1B
    private const val STREAM_TYPE_ADTS = 0x0F

    class VideoFrame(val annexB: ByteArray, val ptsUs: Long)

    class AudioFrame(val adts: ByteArray, val samples: Int = 1024)

    fun muxSegment(
        startPts90k: Long,
        video: List<VideoFrame>,
        audio: List<AudioFrame> = emptyList(),
        audioSampleRate: Int = 44100,
    ): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        val counters = HashMap<Int, Int>()
        val pcrPid = when {
            video.isNotEmpty() -> PID_VIDEO
            audio.isNotEmpty() -> PID_AUDIO
            else -> 0x1FFF
        }
        val streams = ArrayList<Pair<Int, Int>>()
        if (video.isNotEmpty()) streams.add(STREAM_TYPE_H264 to PID_VIDEO)
        if (audio.isNotEmpty()) streams.add(STREAM_TYPE_ADTS to PID_AUDIO)
        writePsi(out, counters, patSection(), PID_PAT)
        writePsi(out, counters, pmtSection(pcrPid, streams), PID_PMT)

        val pesUnits = ArrayList<PesUnit>()
        val sortedVideo = video.sortedBy { it.ptsUs }
        for (frame in sortedVideo) {
            val pts = startPts90k + frame.ptsUs * 9 / 100
            pesUnits.add(PesUnit(pts, PID_VIDEO, 0xE0, frame.annexB, unbounded = true))
        }
        var cumSamples = 0L
        for (frame in audio) {
            val pts = startPts90k + cumSamples * 90_000 / audioSampleRate
            pesUnits.add(PesUnit(pts, PID_AUDIO, 0xC0, frame.adts, unbounded = false))
            cumSamples += frame.samples
        }
        pesUnits.sortBy { it.pts } // stable: audio before video at equal PTS is fine
        for (unit in pesUnits) {
            val pes = buildPes(unit)
            val pcr = if (unit.pid == pcrPid) unit.pts else null
            writePes(out, counters, unit.pid, pes, pcr)
        }
        return out.toByteArray()
    }

    /** CRC-32/MPEG-2 (poly 0x04C11DB7, init 0xFFFFFFFF, no reflection, no final xor). */
    fun crc32Mpeg(data: ByteArray): Int {
        var crc = -1
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 24)
            for (bit in 0 until 8) {
                crc = if (crc and (1 shl 31) != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
            }
        }
        return crc
    }

    private fun patSection(): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0x00) // table_id
        body.write(0xB0) // section_syntax_indicator=1, reserved, section_length high bits
        body.write(13) // section_length = 9 + 4
        body.write(0x00)
        body.write(0x01) // transport_stream_id
        body.write(0xC1) // reserved, version 0, current_next 1
        body.write(0x00) // section_number
        body.write(0x00) // last_section_number
        body.write(0x00)
        body.write(0x01) // program_number 1
        body.write(0xE0 or (PID_PMT shr 8))
        body.write(PID_PMT and 0xFF)
        return withCrc(body.toByteArray())
    }

    private fun pmtSection(pcrPid: Int, streams: List<Pair<Int, Int>>): ByteArray {
        val sectionLength = 13 + 5 * streams.size
        val body = ByteArrayOutputStream()
        body.write(0x02) // table_id
        body.write(0xB0 or (sectionLength shr 8))
        body.write(sectionLength and 0xFF)
        body.write(0x00)
        body.write(0x01) // program_number
        body.write(0xC1) // version/current
        body.write(0x00)
        body.write(0x00)
        body.write(0xE0 or (pcrPid shr 8))
        body.write(pcrPid and 0xFF)
        body.write(0xF0) // program_info_length = 0
        body.write(0x00)
        for ((type, pid) in streams) {
            body.write(type)
            body.write(0xE0 or (pid shr 8))
            body.write(pid and 0xFF)
            body.write(0xF0) // ES_info_length = 0
            body.write(0x00)
        }
        return withCrc(body.toByteArray())
    }

    private fun withCrc(section: ByteArray): ByteArray {
        val crc = crc32Mpeg(section)
        val out = section.copyOf(section.size + 4)
        out[section.size] = ((crc ushr 24) and 0xFF).toByte()
        out[section.size + 1] = ((crc ushr 16) and 0xFF).toByte()
        out[section.size + 2] = ((crc ushr 8) and 0xFF).toByte()
        out[section.size + 3] = (crc and 0xFF).toByte()
        return out
    }

    private class PesUnit(
        val pts: Long,
        val pid: Int,
        val streamId: Int,
        val payload: ByteArray,
        val unbounded: Boolean,
    )

    private fun buildPes(unit: PesUnit): ByteArray {
        val header = ByteArrayOutputStream()
        header.write(0x00)
        header.write(0x00)
        header.write(0x01)
        header.write(unit.streamId)
        val length = if (unit.unbounded) 0 else 8 + unit.payload.size
        header.write((length ushr 8) and 0xFF)
        header.write(length and 0xFF)
        header.write(0x80) // '10' marker, no scrambling
        header.write(0x80) // PTS only
        header.write(5) // header_data_length
        header.write(encodePts(unit.pts, 0x2))
        header.write(unit.payload)
        return header.toByteArray()
    }

    fun encodePts(pts: Long, prefix: Int = 0x2): ByteArray {
        val p = pts and 0x1_FFFF_FFFFL
        return byteArrayOf(
            (((prefix shl 4) or (((p ushr 30) and 0x07).toInt() shl 1) or 1)).toByte(),
            ((p ushr 22) and 0xFF).toByte(),
            ((((p ushr 14) and 0xFE).toInt()) or 1).toByte(),
            ((p ushr 7) and 0xFF).toByte(),
            ((((p shl 1) and 0xFE).toInt()) or 1).toByte(),
        )
    }

    private fun writePsi(out: ByteArrayOutputStream, counters: HashMap<Int, Int>, section: ByteArray, pid: Int) {
        val packet = ByteArray(TS_PACKET)
        val cc = counters[pid] ?: 0
        counters[pid] = (cc + 1) and 0x0F
        packet[0] = 0x47
        packet[1] = (0x40 or (pid ushr 8)).toByte()
        packet[2] = (pid and 0xFF).toByte()
        packet[3] = (0x10 or cc).toByte()
        packet[4] = 0x00 // pointer field
        section.copyInto(packet, 5, 0, minOf(section.size, TS_PACKET - 5))
        for (i in 5 + section.size until TS_PACKET) packet[i] = 0xFF.toByte()
        out.write(packet)
    }

    private fun writePes(
        out: ByteArrayOutputStream,
        counters: HashMap<Int, Int>,
        pid: Int,
        pes: ByteArray,
        pcr: Long?,
    ) {
        var offset = 0
        var first = true
        while (offset < pes.size) {
            val wantPcr = first && pcr != null
            val minAdaptation = if (wantPcr) 8 else 0 // length + flags + 6 pcr bytes
            val maxPayload = TS_PACKET - 4 - minAdaptation
            val chunk = minOf(maxPayload, pes.size - offset)
            val adaptationBytes = TS_PACKET - 4 - chunk // 0 means payload only
            val packet = ByteArray(TS_PACKET)
            var cc = counters[pid] ?: 0
            counters[pid] = (cc + 1) and 0x0F
            packet[0] = 0x47
            packet[1] = ((if (first) 0x40 else 0) or (pid ushr 8)).toByte()
            packet[2] = (pid and 0xFF).toByte()
            var pos = 4
            if (adaptationBytes == 0) {
                packet[3] = (0x10 or cc).toByte()
            } else {
                packet[3] = (0x30 or cc).toByte()
                // adaptation_field_length counts the bytes after the length byte
                val afLen = adaptationBytes - 1
                packet[4] = afLen.toByte()
                var afPos = 5
                if (wantPcr) {
                    packet[afPos++] = 0x10 // PCR flag
                    writePcr(packet, afPos, pcr)
                    afPos += 6
                }
                while (afPos < 4 + adaptationBytes) packet[afPos++] = 0xFF.toByte()
                pos = 4 + adaptationBytes
            }
            pes.copyInto(packet, pos, offset, offset + chunk)
            out.write(packet)
            offset += chunk
            first = false
        }
    }

    private fun writePcr(packet: ByteArray, pos: Int, base: Long) {
        val p = base and 0x1_FFFF_FFFFL
        packet[pos] = (p ushr 25).toByte()
        packet[pos + 1] = (p ushr 17).toByte()
        packet[pos + 2] = (p ushr 9).toByte()
        packet[pos + 3] = (p ushr 1).toByte()
        packet[pos + 4] = ((((p and 1L) shl 7) or 0x7EL)).toByte()
        packet[pos + 5] = 0
    }
}
