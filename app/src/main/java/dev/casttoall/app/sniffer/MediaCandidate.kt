package dev.casttoall.app.sniffer

import dev.casttoall.app.util.MediaKind

/** One selectable stream: sniffed from a page, pasted directly, or a local content URI. */
data class MediaCandidate(
    val id: String,
    val title: String,
    val url: String? = null,
    val localUri: String? = null,
    val smbId: String? = null,
    val mimeType: String,
    val kind: MediaKind,
    val headers: Map<String, String> = emptyMap(),
    val pageUrl: String? = null,
    val proxied: Boolean = true,
) {
    val isLocal: Boolean get() = localUri != null
    val isSmb: Boolean get() = smbId != null
    val isHls: Boolean get() = kind == MediaKind.HLS
    val isDash: Boolean get() = kind == MediaKind.DASH
}
