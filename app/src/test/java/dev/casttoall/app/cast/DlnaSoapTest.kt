package dev.casttoall.app.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaSoapTest {
    @Test
    fun xmlEscapeEscapesMarkupCharacters() {
        assertEquals("Tom &amp; Jerry &lt;1&gt; &quot;x&quot; &apos;y&apos;", DlnaSoap.xmlEscape("Tom & Jerry <1> \"x\" 'y'"))
    }

    @Test
    fun soapActionIsQuotedAvTransportAction() {
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#Play\"", DlnaSoap.soapAction("Play"))
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"", DlnaSoap.soapAction("SetAVTransportURI"))
    }

    @Test
    fun formatHmsFormatsPosition() {
        assertEquals("00:00:00", DlnaSoap.formatHms(0))
        assertEquals("00:01:05", DlnaSoap.formatHms(65_000))
        assertEquals("01:02:03", DlnaSoap.formatHms(3_723_000))
        assertEquals("00:00:00", DlnaSoap.formatHms(-5))
    }

    @Test
    fun setAvTransportUriEscapesUrlAndTitle() {
        val url = "http://192.168.1.2:8080/proxy?url=http%3A%2F%2Fa.example%2Fb.m3u8%3Fx%3D1%26y%3D2&t=1"
        val xml = DlnaSoap.setAvTransportUri(url, "Tom & Jerry <1>", "video/mp4")
        assertTrue(xml.contains("<u:SetAVTransportURI xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"))
        assertTrue(xml.contains("<CurrentURI>http://192.168.1.2:8080/proxy?url=http%3A%2F%2Fa.example%2Fb.m3u8%3Fx%3D1%26y%3D2&amp;t=1</CurrentURI>"))
        // DIDL-Lite is itself XML embedded as escaped text inside CurrentURIMetaData, so escaping is doubled.
        assertTrue(xml.contains("Tom &amp;amp; Jerry &amp;lt;1&amp;gt;"))
        assertTrue(xml.contains("&lt;DIDL-Lite"))
        assertFalse(xml.contains("<CurrentURI>$url</CurrentURI>"))
    }

    @Test
    fun didlLiteChoosesClassByMimeType() {
        val video = DlnaSoap.didlLite("Clip", "http://a/b.mp4", "video/mp4")
        assertTrue(video.contains("<upnp:class>object.item.videoItem</upnp:class>"))
        assertTrue(video.contains("protocolInfo=\"http-get:*:video/mp4:DLNA.ORG_OP=01;DLNA.ORG_CI=0\""))
        val audio = DlnaSoap.didlLite("Song", "http://a/b.mp3", "audio/mpeg")
        assertTrue(audio.contains("<upnp:class>object.item.audioItem.musicTrack</upnp:class>"))
        assertFalse(audio.contains("albumArtURI"))
    }

    @Test
    fun didlLiteIncludesEscapedAlbumArtWhenGiven() {
        val didl = DlnaSoap.didlLite(
            "Song",
            "http://192.168.1.2:8080/tok/local?uri=x",
            "audio/mpeg",
            "http://192.168.1.2:8080/tok/art?a=1&b=2",
        )
        assertTrue(didl.contains("<upnp:albumArtURI>http://192.168.1.2:8080/tok/art?a=1&amp;b=2</upnp:albumArtURI>"))
        val soap = DlnaSoap.setAvTransportUri("http://a/b.mp3", "Song", "audio/mpeg", "http://a/art")
        // The DIDL-Lite is escaped inside CurrentURIMetaData, so the art tag is escaped too.
        assertTrue(soap.contains("&lt;upnp:albumArtURI&gt;http://a/art&lt;/upnp:albumArtURI&gt;"))
    }

    @Test
    fun transportCommandsCarryExpectedPayloads() {
        assertTrue(DlnaSoap.play().contains("<u:Play xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\"><InstanceID>0</InstanceID><Speed>1</Speed></u:Play>"))
        assertTrue(DlnaSoap.pause().contains("<u:Pause xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\"><InstanceID>0</InstanceID></u:Pause>"))
        assertTrue(DlnaSoap.stop().contains("<u:Stop xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\"><InstanceID>0</InstanceID></u:Stop>"))
        assertTrue(DlnaSoap.seek(65_000).contains("<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>00:01:05</Target>"))
        assertTrue(DlnaSoap.getTransportInfo().contains("<u:GetTransportInfo"))
        assertTrue(DlnaSoap.getPositionInfo().contains("<u:GetPositionInfo"))
        assertTrue(DlnaSoap.getMediaInfo().contains("<u:GetMediaInfo"))
    }

    @Test
    fun parsesCurrentUriFromMediaInfo() {
        val xml = "<CurrentURI>http://192.168.1.2:8080/img?a=1&amp;b=2</CurrentURI>"
        assertEquals("http://192.168.1.2:8080/img?a=1&b=2", DlnaSoapParser.mediaUri(xml))
        assertNull(DlnaSoapParser.mediaUri("<xml/>"))
    }

    @Test
    fun parsesMediaTitleFromPlainAndEscapedDidl() {
        val plain = "<CurrentURIMetaData><DIDL-Lite><dc:title>Test song</dc:title></DIDL-Lite></CurrentURIMetaData>"
        assertEquals("Test song", DlnaSoapParser.mediaTitle(plain))
        val escaped = "<CurrentURIMetaData>&lt;DIDL-Lite&gt;&lt;dc:title&gt;Tom &amp;amp; Jerry&lt;/dc:title&gt;&lt;/DIDL-Lite&gt;</CurrentURIMetaData>"
        assertEquals("Tom & Jerry", DlnaSoapParser.mediaTitle(escaped))
        assertNull(DlnaSoapParser.mediaTitle("<xml/>"))
        assertNull(DlnaSoapParser.mediaTitle(null))
        assertNull(DlnaSoapParser.mediaUri(null))
    }

    @Test
    fun parsesMimeTypeFromProtocolInfo() {
        val plain = "<DIDL-Lite><res protocolInfo=\"http-get:*:video/mp4:DLNA.ORG_OP=01\">x</res></DIDL-Lite>"
        assertEquals("video/mp4", DlnaSoapParser.mimeType(plain))
        val escaped = "<CurrentURIMetaData>&lt;DIDL-Lite&gt;&lt;res protocolInfo=&quot;http-get:*:audio/mpeg:DLNA.ORG_PN=MP3&quot;/&gt;&lt;/DIDL-Lite&gt;</CurrentURIMetaData>"
        assertEquals("audio/mpeg", DlnaSoapParser.mimeType(escaped))
        assertNull(DlnaSoapParser.mimeType("<xml/>"))
        assertNull(DlnaSoapParser.mimeType(null))
    }

    @Test
    fun parsesTransportStateAndPosition() {
        val stateXml = "<s:Envelope><s:Body><u:GetTransportInfoResponse><CurrentTransportState>PLAYING</CurrentTransportState></u:GetTransportInfoResponse></s:Body></s:Envelope>"
        assertEquals("PLAYING", DlnaSoapParser.transportState(stateXml))
        assertNull(DlnaSoapParser.transportState("<xml/>"))
        assertNull(DlnaSoapParser.transportState(null))

        val positionXml = "<CurrentTransportState>PLAYING</CurrentTransportState>" +
            "<TrackDuration>01:02:03</TrackDuration><RelTime>00:00:42</RelTime>"
        val position = DlnaSoapParser.position(positionXml)
        assertEquals(42_000L, position.positionMs)
        assertEquals(3_723_000L, position.durationMs)

        val unknown = DlnaSoapParser.position("<TrackDuration>NOT_IMPLEMENTED</TrackDuration><RelTime>00:00:07</RelTime>")
        assertEquals(7_000L, unknown.positionMs)
        assertNull(unknown.durationMs)
    }

    @Test
    fun parseHmsHandlesInvalidInputs() {
        assertNull(DlnaSoapParser.parseHms(""))
        assertNull(DlnaSoapParser.parseHms("NOT_IMPLEMENTED"))
        assertNull(DlnaSoapParser.parseHms("00:01"))
        assertNull(DlnaSoapParser.parseHms("aa:bb:cc"))
        assertEquals(3_600_000L, DlnaSoapParser.parseHms("01:00:00"))
        assertEquals(1_500L, DlnaSoapParser.parseHms("00:00:01.5"))
    }
}
