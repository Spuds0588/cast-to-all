package dev.casttoall.app.proxy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageCastChannelTest {
    @Test
    fun publishAssignsNewGenerationEachTime() {
        val channel = ImageCastChannel("abc")
        assertEquals(1, channel.publish(byteArrayOf(1)))
        assertEquals(2, channel.publish(byteArrayOf(2)))
        assertEquals(2, channel.currentGeneration)
    }

    @Test
    fun onlyCurrentGenerationIsServed() {
        val channel = ImageCastChannel("abc")
        assertNull(channel.image(1))
        val first = byteArrayOf(1, 2)
        val gen1 = channel.publish(first)
        assertEquals(gen1, channel.currentGeneration)
        assertArrayEquals(first, channel.image(gen1))
        val second = byteArrayOf(3, 4, 5)
        val gen2 = channel.publish(second)
        assertArrayEquals(second, channel.image(gen2))
        assertNull(channel.image(gen1))
    }
}
