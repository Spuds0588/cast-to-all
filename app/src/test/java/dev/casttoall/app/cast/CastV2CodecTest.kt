package dev.casttoall.app.cast

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CastV2CodecTest {
    @Test
    fun roundTripsStringMessageWithLengthPrefix() {
        val message = CastV2Message(
            sourceId = "sender-0",
            destinationId = "receiver-0",
            namespace = "urn:x-cast:com.google.cast.receiver",
            payload = """{"type":"GET_STATUS","requestId":1}""",
        )
        val frame = CastV2Codec.encode(message)
        val length = ((frame[0].toInt() and 0xFF) shl 24) or
            ((frame[1].toInt() and 0xFF) shl 16) or
            ((frame[2].toInt() and 0xFF) shl 8) or
            (frame[3].toInt() and 0xFF)
        assertEquals(frame.size - 4, length)
        val decoded = CastV2Codec.decode(frame.copyOfRange(4, frame.size))
        assertNotNull(decoded)
        assertEquals(message.sourceId, decoded!!.sourceId)
        assertEquals(message.destinationId, decoded.destinationId)
        assertEquals(message.namespace, decoded.namespace)
        assertEquals(message.payload, decoded.payload)
        assertNull(decoded.binaryPayload)
    }

    @Test
    fun roundTripsBinaryMessage() {
        val message = CastV2Message(
            sourceId = "sender-0",
            destinationId = "receiver-0",
            namespace = "urn:x-cast:com.google.cast.tp.deviceauth",
            binaryPayload = byteArrayOf(0x0A, 0x00),
        )
        val body = CastV2Codec.encodeBody(message)
        val decoded = CastV2Codec.decode(body)
        assertNotNull(decoded)
        assertEquals(message.namespace, decoded!!.namespace)
        assertArrayEquals(byteArrayOf(0x0A, 0x00), decoded.binaryPayload)
        assertEquals("", decoded.payload)
    }

    @Test
    fun rejectsTruncatedOrIncompleteMessages() {
        assertNull(CastV2Codec.decode(byteArrayOf()))
        assertNull(CastV2Codec.decode(byteArrayOf(0x0A, 0x7F)))
        assertNull(CastV2Codec.decode(byteArrayOf(0x12, 0x02, 0x61)))
    }
}
