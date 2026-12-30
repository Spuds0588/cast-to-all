package dev.casttoall.app.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HttpRangeTest {
    @Test
    fun closedRange() {
        assertEquals(0L..99L, HttpRange.parse("bytes=0-99", 1000))
    }

    @Test
    fun openEndedRange() {
        assertEquals(500L..999L, HttpRange.parse("bytes=500-", 1000))
    }

    @Test
    fun suffixRange() {
        assertEquals(900L..999L, HttpRange.parse("bytes=-100", 1000))
    }

    @Test
    fun suffixLongerThanFileClampsToStart() {
        assertEquals(0L..999L, HttpRange.parse("bytes=-5000", 1000))
    }

    @Test
    fun endBeyondFileClamps() {
        assertEquals(0L..999L, HttpRange.parse("bytes=0-5000", 1000))
    }

    @Test
    fun startAtFileSizeIsUnsatisfiable() {
        assertNull(HttpRange.parse("bytes=1000-", 1000))
    }

    @Test
    fun startAfterEndIsUnsatisfiable() {
        assertNull(HttpRange.parse("bytes=800-100", 1000))
    }

    @Test
    fun invalidInputsAreRejected() {
        assertNull(HttpRange.parse(null, 1000))
        assertNull(HttpRange.parse("items=0-1", 1000))
        assertNull(HttpRange.parse("bytes=abc-def", 1000))
        assertNull(HttpRange.parse("bytes=0-1", 0))
        assertNull(HttpRange.parse("bytes=-0", 1000))
    }

    @Test
    fun multipleRangesUsesFirst() {
        assertEquals(0L..9L, HttpRange.parse("bytes=0-9, 20-29", 100))
    }
}
