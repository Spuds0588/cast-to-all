package dev.casttoall.app.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaXmlParserTest {
    private val description = """
        <?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <specVersion><major>1</major><minor>0</minor></specVersion>
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>Living Room TV</friendlyName>
            <manufacturer>Acme</manufacturer>
            <modelName>SmartView 4K</modelName>
            <UDN>uuid:renderer-1234</UDN>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
                <controlURL>/upnp/control/ConnectionManager1</controlURL>
              </service>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <controlURL>/upnp/control/AVTransport1</controlURL>
              </service>
            </serviceList>
          </device>
        </root>
    """.trimIndent()

    @Test
    fun parsesRendererWithRelativeAvTransportControlUrl() {
        val info = DlnaXmlParser.parseDeviceDescription(description, "http://192.168.1.50:1400/desc.xml")
        assertEquals("Living Room TV", info?.friendlyName)
        assertEquals("SmartView 4K", info?.modelName)
        assertEquals("uuid:renderer-1234", info?.udn)
        assertEquals("http://192.168.1.50:1400/upnp/control/AVTransport1", info?.controlUrl)
        assertFalse(info?.isSonos ?: true)
    }

    @Test
    fun parsesSonosZonePlayerWithEmbeddedMediaRenderer() {
        val xml = """
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <deviceType>urn:schemas-upnp-org:device:ZonePlayer:1</deviceType>
                <friendlyName>Kitchen</friendlyName>
                <manufacturer>Sonos, Inc.</manufacturer>
                <modelName>Sonos One</modelName>
                <UDN>uuid:RINCON_00000000000001400</UDN>
                <deviceList>
                  <device>
                    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                    <friendlyName>Kitchen</friendlyName>
                    <manufacturer>Sonos, Inc.</manufacturer>
                    <modelName>Sonos One</modelName>
                    <UDN>uuid:RINCON_00000000000001400</UDN>
                    <serviceList>
                      <service>
                        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                        <controlURL>/MediaRenderer/AVTransport/Control</controlURL>
                      </service>
                    </serviceList>
                  </device>
                </deviceList>
              </device>
            </root>
        """.trimIndent()
        val info = DlnaXmlParser.parseDeviceDescription(
            xml,
            "http://192.168.1.80:1400/xml/device_description.xml",
        )
        assertEquals("Kitchen", info?.friendlyName)
        assertEquals("Sonos One", info?.modelName)
        assertEquals("Sonos, Inc.", info?.manufacturer)
        assertTrue(info?.isSonos ?: false)
        assertEquals(
            "http://192.168.1.80:1400/MediaRenderer/AVTransport/Control",
            info?.controlUrl,
        )
    }

    @Test
    fun usesUrlBaseWhenPresent() {
        val xml = """
            <root>
              <device>
                <friendlyName>Bedroom Box</friendlyName>
                <URLBase>http://192.168.1.60:49152/</URLBase>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:2</serviceType>
                    <controlURL>ctrl/AVT</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val info = DlnaXmlParser.parseDeviceDescription(xml, "http://192.168.1.60:1234/description.xml")
        assertEquals("Bedroom Box", info?.friendlyName)
        assertEquals("http://192.168.1.60:49152/ctrl/AVT", info?.controlUrl)
    }

    @Test
    fun keepsAbsoluteControlUrl() {
        val xml = """
            <root><device>
              <friendlyName>Office Display</friendlyName>
              <serviceList><service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <controlURL>http://10.0.0.9:8080/avt</controlURL>
              </service></serviceList>
            </device></root>
        """.trimIndent()
        val info = DlnaXmlParser.parseDeviceDescription(xml, "http://10.0.0.9:8080/desc.xml")
        assertEquals("http://10.0.0.9:8080/avt", info?.controlUrl)
    }

    @Test
    fun returnsNullWithoutAvTransportOrWithInvalidXml() {
        val mediaServer = """
            <root><device>
              <friendlyName>NAS</friendlyName>
              <serviceList><service>
                <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
                <controlURL>/cd</controlURL>
              </service></serviceList>
            </device></root>
        """.trimIndent()
        assertNull(DlnaXmlParser.parseDeviceDescription(mediaServer, "http://192.168.1.70:5000/desc.xml"))
        assertNull(DlnaXmlParser.parseDeviceDescription("<not-xml", "http://192.168.1.70:5000/desc.xml"))
    }
}
