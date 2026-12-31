package dev.casttoall.app.cast

import java.io.ByteArrayOutputStream

/** One CASTV2 message (protobuf CastMessage) sent over TLS to a Chromecast on port 8009. */
data class CastV2Message(
    val sourceId: String,
    val destinationId: String,
    val namespace: String,
    val payload: String = "",
    val binaryPayload: ByteArray? = null,
)

/**
 * Minimal CASTV2 wire format: a CastMessage protobuf with a 4-byte big-endian length prefix.
 * Only the fields needed for the Default Media Receiver are encoded/decoded.
 */
object CastV2Codec {
    /** Encodes [message] as a length-prefixed frame ready to write to the socket. */
    fun encode(message: CastV2Message): ByteArray {
        val body = encodeBody(message)
        val out = ByteArray(4 + body.size)
        out[0] = (body.size ushr 24).toByte()
        out[1] = (body.size ushr 16).toByte()
        out[2] = (body.size ushr 8).toByte()
        out[3] = body.size.toByte()
        System.arraycopy(body, 0, out, 4, body.size)
        return out
    }

    fun encodeBody(message: CastV2Message): ByteArray {
        val out = ByteArrayOutputStream()
        // field 1: protocol_version = CASTV2_1_0 (0)
        writeTag(out, 1, 0)
        writeVarint(out, 0)
        writeString(out, 2, message.sourceId)
        writeString(out, 3, message.destinationId)
        writeString(out, 4, message.namespace)
        val binary = message.binaryPayload
        if (binary != null) {
            // field 5: payload_type = BINARY (1)
            writeTag(out, 5, 0)
            writeVarint(out, 1)
            // field 7: payload_binary
            writeTag(out, 7, 2)
            writeVarint(out, binary.size)
            out.write(binary)
        } else {
            // field 5: payload_type = STRING (0)
            writeTag(out, 5, 0)
            writeVarint(out, 0)
            writeString(out, 6, message.payload)
        }
        return out.toByteArray()
    }

    /** Decodes a CastMessage body (without the 4-byte length prefix). */
    fun decode(body: ByteArray): CastV2Message? {
        var pos = 0
        var source = ""
        var destination = ""
        var namespace = ""
        var payload = ""
        var binary: ByteArray? = null
        while (pos < body.size) {
            val tag = readVarint(body, pos) ?: return null
            pos = tag.second
            val field = tag.first ushr 3
            when (tag.first and 7) {
                0 -> {
                    val value = readVarint(body, pos) ?: return null
                    pos = value.second
                }
                1 -> pos += 8
                2 -> {
                    val length = readVarint(body, pos) ?: return null
                    pos = length.second
                    val size = length.first
                    if (size < 0 || pos + size > body.size) return null
                    when (field) {
                        2 -> source = String(body, pos, size, Charsets.UTF_8)
                        3 -> destination = String(body, pos, size, Charsets.UTF_8)
                        4 -> namespace = String(body, pos, size, Charsets.UTF_8)
                        6 -> payload = String(body, pos, size, Charsets.UTF_8)
                        7 -> binary = body.copyOfRange(pos, pos + size)
                    }
                    pos += size
                }
                5 -> pos += 4
                else -> return null
            }
            if (pos > body.size) return null
        }
        if (source.isEmpty() || destination.isEmpty() || namespace.isEmpty()) return null
        return CastV2Message(source, destination, namespace, payload, binary)
    }

    private fun writeTag(out: ByteArrayOutputStream, field: Int, wire: Int) {
        writeVarint(out, (field shl 3) or wire)
    }

    private fun writeString(out: ByteArrayOutputStream, field: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeTag(out, field, 2)
        writeVarint(out, bytes.size)
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while (true) {
            if (v and 0x7F.inv() == 0) {
                out.write(v)
                return
            }
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Int, Int>? {
        var result = 0
        var shift = 0
        var pos = start
        while (pos < data.size && shift < 32) {
            val b = data[pos].toInt() and 0xFF
            pos++
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result to pos
            shift += 7
        }
        return null
    }
}
