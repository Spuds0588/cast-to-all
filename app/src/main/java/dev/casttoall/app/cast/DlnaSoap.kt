package dev.casttoall.app.cast

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** One SSDP search response: where the device description lives and its identifiers. */
data class SsdpResponse(
    val location: String,
    val usn: String?,
    val st: String?,
    val server: String?,
)

object SsdpResponseParser {
    fun parse(message: String): SsdpResponse? {
        val lines = message.replace("\r\n", "\n").split('\n')
        if (lines.isEmpty() || !lines[0].contains("200")) return null
        val headers = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase(Locale.US)] = line.substring(colon + 1).trim()
            }
        }
        val location = headers["location"] ?: return null
        if (!location.startsWith("http://", ignoreCase = true) && !location.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return SsdpResponse(location, headers["usn"], headers["st"], headers["server"])
    }
}

/** Parsed UPnP MediaRenderer (or Sonos ZonePlayer) with an AVTransport control URL. */
data class DlnaDeviceInfo(
    val friendlyName: String,
    val modelName: String?,
    val udn: String?,
    val controlUrl: String,
    val manufacturer: String? = null,
    val deviceType: String? = null,
) {
    val isSonos: Boolean
        get() = manufacturer?.contains("Sonos", ignoreCase = true) == true ||
            deviceType?.contains("ZonePlayer", ignoreCase = true) == true
}

object DlnaXmlParser {
    /** Parses a UPnP device description; returns null when it has no AVTransport service. */
    fun parseDeviceDescription(xml: String, locationUrl: String): DlnaDeviceInfo? {
        val doc = try {
            newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (_: Exception) {
            return null
        }
        val root = doc.documentElement ?: return null
        val friendlyName = firstText(root, "friendlyName")?.trim()?.takeIf { it.isNotEmpty() } ?: "DLNA device"
        val modelName = firstText(root, "modelName")?.trim()?.takeIf { it.isNotEmpty() }
        val manufacturer = firstText(root, "manufacturer")?.trim()?.takeIf { it.isNotEmpty() }
        val deviceType = firstText(root, "deviceType")?.trim()?.takeIf { it.isNotEmpty() }
        val udn = firstText(root, "UDN")?.trim()?.takeIf { it.isNotEmpty() }
        val urlBase = firstText(root, "URLBase")?.trim()?.takeIf { it.isNotEmpty() }
        val services = root.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val service = services.item(i) as? Element ?: continue
            val type = childText(service, "serviceType") ?: continue
            if (!type.contains("AVTransport", ignoreCase = true)) continue
            val control = childText(service, "controlURL")?.trim()
            if (control.isNullOrEmpty()) continue
            val resolved = resolveUrl(locationUrl, urlBase, control) ?: continue
            return DlnaDeviceInfo(
                friendlyName = friendlyName,
                modelName = modelName,
                udn = udn,
                controlUrl = resolved,
                manufacturer = manufacturer,
                deviceType = deviceType,
            )
        }
        return null
    }

    private fun newDocumentBuilder() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isValidating = false
        isExpandEntityReferences = false
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }.newDocumentBuilder().apply {
        setEntityResolver { _, _ -> InputSource(StringReader("")) }
    }

    private fun firstText(root: Element, tag: String): String? {
        val nodes = root.getElementsByTagName(tag)
        if (nodes.length == 0) return null
        return nodes.item(0)?.textContent
    }

    private fun childText(parent: Element, tag: String): String? {
        var child: Node? = parent.firstChild
        while (child != null) {
            if (child is Element && child.tagName == tag) return child.textContent
            child = child.nextSibling
        }
        return null
    }

    /** Resolves [reference] against URLBase when present, else against the description location. */
    fun resolveUrl(locationUrl: String, urlBase: String?, reference: String): String? {
        return try {
            val ref = reference.trim()
            when {
                ref.startsWith("http://", ignoreCase = true) || ref.startsWith("https://", ignoreCase = true) -> ref
                !urlBase.isNullOrBlank() -> URI(urlBase.trim()).resolve(ref).toString()
                else -> URI(locationUrl).resolve(ref).toString()
            }
        } catch (_: Exception) {
            null
        }
    }
}

data class DlnaPosition(val positionMs: Long?, val durationMs: Long?)

/** SOAP AVTransport builders and response parsers for UPnP MediaRenderers. */
object DlnaSoap {
    const val SERVICE_TYPE = "urn:schemas-upnp-org:service:AVTransport:1"
    private const val AV_TRANSPORT_PREFIX = "urn:schemas-upnp-org:service:AVTransport:1"
    private const val DIDL_NS = "urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"

    fun soapAction(action: String): String = "\"$AV_TRANSPORT_PREFIX#$action\""

    fun xmlEscape(value: String): String = buildString(value.length + 16) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun didlLite(title: String, url: String, mimeType: String, artworkUrl: String? = null): String {
        val upnpClass = if (mimeType.startsWith("audio/", ignoreCase = true)) {
            "object.item.audioItem.musicTrack"
        } else {
            "object.item.videoItem"
        }
        val protocolInfo = "http-get:*:$mimeType:DLNA.ORG_OP=01;DLNA.ORG_CI=0"
        val artwork = if (!artworkUrl.isNullOrBlank()) {
            "<upnp:albumArtURI>${xmlEscape(artworkUrl)}</upnp:albumArtURI>"
        } else {
            ""
        }
        return "<DIDL-Lite xmlns=\"$DIDL_NS\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>${xmlEscape(title)}</dc:title>" +
            "<upnp:class>$upnpClass</upnp:class>" +
            artwork +
            "<res protocolInfo=\"${xmlEscape(protocolInfo)}\">${xmlEscape(url)}</res>" +
            "</item></DIDL-Lite>"
    }

    fun envelope(action: String, innerXml: String): String =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
            "<s:Body><u:$action xmlns:u=\"$AV_TRANSPORT_PREFIX\">$innerXml</u:$action></s:Body></s:Envelope>"

    fun setAvTransportUri(url: String, title: String, mimeType: String, artworkUrl: String? = null): String =
        envelope(
            "SetAVTransportURI",
            "<InstanceID>0</InstanceID>" +
                "<CurrentURI>${xmlEscape(url)}</CurrentURI>" +
                "<CurrentURIMetaData>${xmlEscape(didlLite(title, url, mimeType, artworkUrl))}</CurrentURIMetaData>",
        )

    fun play(): String = envelope("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")

    fun pause(): String = envelope("Pause", "<InstanceID>0</InstanceID>")

    fun stop(): String = envelope("Stop", "<InstanceID>0</InstanceID>")

    fun seek(positionMs: Long): String =
        envelope(
            "Seek",
            "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatHms(positionMs)}</Target>",
        )

    fun getTransportInfo(): String = envelope("GetTransportInfo", "<InstanceID>0</InstanceID>")

    fun getPositionInfo(): String = envelope("GetPositionInfo", "<InstanceID>0</InstanceID>")

    fun getMediaInfo(): String = envelope("GetMediaInfo", "<InstanceID>0</InstanceID>")

    fun formatHms(ms: Long): String {
        val totalSeconds = ms.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }
}

object DlnaSoapParser {
    private val STATE = Regex("<CurrentTransportState>([^<]*)</CurrentTransportState>", RegexOption.IGNORE_CASE)
    private val DURATION = Regex("<TrackDuration>([^<]*)</TrackDuration>", RegexOption.IGNORE_CASE)
    private val REL_TIME = Regex("<RelTime>([^<]*)</RelTime>", RegexOption.IGNORE_CASE)
    private val CURRENT_URI = Regex("<CurrentURI>([^<]*)</CurrentURI>", RegexOption.IGNORE_CASE)
    private val MEDIA_TITLE = Regex("<dc:title[^>]*>([^<]*)</dc:title>", RegexOption.IGNORE_CASE)
    private val PROTOCOL_INFO = Regex("protocolInfo\\s*=\\s*\"[^\"]*?:([^:\"]+/[^:\"]+):[^\"]*\"", RegexOption.IGNORE_CASE)

    fun transportState(xml: String?): String? =
        xml?.let { STATE.find(it)?.groupValues?.get(1)?.trim() }?.takeIf { it.isNotEmpty() }

    fun mediaUri(xml: String?): String? =
        xml?.let { CURRENT_URI.find(it)?.groupValues?.get(1)?.trim() }
            ?.takeIf { it.isNotEmpty() }
            ?.let { unescapeXml(it) }

    /** Reads the MIME type from protocolInfo in GetMediaInfo metadata, plain or escaped. */
    fun mimeType(xml: String?): String? {
        if (xml == null) return null
        val decoded = unescapeXml(xml)
        val match = PROTOCOL_INFO.find(xml) ?: PROTOCOL_INFO.find(decoded)
        return match?.groupValues?.get(1)?.trim()?.lowercase(Locale.US)
            ?.takeIf { it.contains('/') && !it.any { ch -> ch.isWhitespace() } }
    }

    /** Reads dc:title from GetMediaInfo metadata, including escaped DIDL-Lite markup. */
    fun mediaTitle(xml: String?): String? {
        if (xml == null) return null
        val direct = MEDIA_TITLE.find(xml)?.groupValues?.get(1)?.trim()
        if (!direct.isNullOrEmpty()) return unescapeXml(direct)
        val decoded = unescapeXml(xml)
        return MEDIA_TITLE.find(decoded)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { unescapeXml(it) }
    }

    private fun unescapeXml(value: String): String = value
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    fun position(xml: String?): DlnaPosition {
        val rel = xml?.let { REL_TIME.find(it)?.groupValues?.get(1) }?.trim().orEmpty()
        val duration = xml?.let { DURATION.find(it)?.groupValues?.get(1) }?.trim().orEmpty()
        return DlnaPosition(parseHms(rel), parseHms(duration))
    }

    /** Parses `HH:MM:SS[.fff]`; null when missing or not a time. */
    fun parseHms(value: String): Long? {
        val clean = value.trim()
        if (clean.isEmpty() || clean == "NOT_IMPLEMENTED") return null
        val timePart = clean.substringBefore('.')
        val fraction = clean.substringAfter('.', "")
        val parts = timePart.split(':')
        if (parts.size != 3) return null
        val hours = parts[0].toLongOrNull() ?: return null
        val minutes = parts[1].toLongOrNull() ?: return null
        val seconds = parts[2].toLongOrNull() ?: return null
        if (hours < 0 || minutes < 0 || seconds < 0) return null
        val millis = if (fraction.isNotEmpty() && fraction.all { it.isDigit() }) {
            fraction.take(3).padEnd(3, '0').toLongOrNull() ?: 0L
        } else {
            0L
        }
        return ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis
    }
}
