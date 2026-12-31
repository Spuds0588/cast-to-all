package dev.casttoall.app.pagecast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TestImageTest {
    @Test
    fun cleanDeviceNameCollapsesWhitespaceAndControlCharacters() {
        assertEquals(
            "Living Room TV",
            TestImage.cleanDeviceName("  Living\nRoom\u0007\tTV  ", "Unknown display"),
        )
    }

    @Test
    fun cleanDeviceNameUsesFallbackWhenBlank() {
        assertEquals(
            "Unknown display",
            TestImage.cleanDeviceName(" \n\t ", "Unknown display"),
        )
    }

    @Test
    fun cleanDeviceNameCapsLongNames() {
        val cleaned = TestImage.cleanDeviceName("A".repeat(200), "Unknown display")
        assertEquals(80, cleaned.length)
        assertTrue(cleaned.endsWith("…"))
    }
}
