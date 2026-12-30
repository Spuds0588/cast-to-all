package dev.casttoall.app.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SsdpResponseParserTest {
    @Test
    fun parsesValidSsdpSearchResponse() {
        val response = "HTTP/1.1 200 OK\r\n" +
            "CACHE-CONTROL: max-age=1800\r\n" +
            "EXT:\r\n" +
            "LOCATION: http://192.168.1.50:1400/description.xml\r\n" +
            "SERVER: Linux/5.0 UPnP/1.1 MediaRenderer/1.0\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
            "USN: uuid:renderer-1234::urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
        val parsed = SsdpResponseParser.parse(response)
        assertEquals("http://192.168.1.50:1400/description.xml", parsed?.location)
        assertEquals("uuid:renderer-1234::urn:schemas-upnp-org:device:MediaRenderer:1", parsed?.usn)
        assertEquals("urn:schemas-upnp-org:device:MediaRenderer:1", parsed?.st)
        assertEquals("Linux/5.0 UPnP/1.1 MediaRenderer/1.0", parsed?.server)
    }

    @Test
    fun rejectsNotificationsWithoutLocationAndNon200() {
        assertNull(SsdpResponseParser.parse("NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nLOCATION: http://x/y\r\n\r\n"))
        assertNull(SsdpResponseParser.parse("HTTP/1.1 200 OK\r\nST: upnp:rootdevice\r\n\r\n"))
        assertNull(SsdpResponseParser.parse(""))
    }

    @Test
    fun ignoresNonHttpLocation() {
        val response = "HTTP/1.1 200 OK\r\nlocation: ftp://192.168.1.9/desc.xml\r\n\r\n"
        assertNull(SsdpResponseParser.parse(response))
    }
}
