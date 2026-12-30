package dev.casttoall.app.stream

import dev.casttoall.app.proxy.HlsPlaylistRewriter
import java.util.Locale

/**
 * Audio-only HLS detection and playlist wrapping. Audio-only playlists are rewritten so each
 * segment points at the proxy's wrap route, which serves the AAC audio muxed with a still
 * H.264 icon video track (Default Media Receiver shows black for audio-only HLS).
 */
object AudioHlsWrapper {
    data class Segment(val url: String, val durationMs: Long, val extinf: String)

    data class Playlist(
        val mediaSequence: Long,
        val targetDuration: Int,
        val vod: Boolean,
        val endList: Boolean,
        val segments: List<Segment>,
    )

    private val AUDIO_CODEC_PREFIXES = listOf("mp4a", "ac-3", "ec-3", "opus", "flac", "alac", "mp3", "aac")
    private val VIDEO_CODEC_PREFIXES = listOf("avc", "hvc", "hev", "vp0", "vp8", "vp9", "av01", "mp4v", "dvh", "vvc")
    private val CODECS_ATTR = Regex("CODECS=\"([^\"]*)\"", RegexOption.IGNORE_CASE)

    fun isMasterPlaylist(text: String): Boolean = text.contains("#EXT-X-STREAM-INF")

    /** True when every codec in a CODECS attribute is an audio codec (and at least one exists). */
    fun isAudioOnlyCodecList(codecs: String): Boolean {
        val parts = codecs.split(',').map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        return parts.all { codec ->
            if (VIDEO_CODEC_PREFIXES.any { codec.startsWith(it) }) return@all false
            AUDIO_CODEC_PREFIXES.any { codec.startsWith(it) }
        }
    }

    /** True when the master playlist has only audio-only variants (for example NPR's live HLS). */
    fun masterIsAudioOnly(text: String): Boolean {
        var variants = 0
        for (raw in text.lines()) {
            val line = raw.trim()
            if (!line.startsWith("#EXT-X-STREAM-INF")) continue
            val codecs = CODECS_ATTR.find(line)?.groupValues?.getOrNull(1) ?: return false
            if (!isAudioOnlyCodecList(codecs)) return false
            variants++
        }
        return variants > 0
    }

    /**
     * Parses a media playlist into segments with absolute URLs. Returns null when unsupported
     * features (encryption, init maps, byte ranges, discontinuities) are present or no segments
     * are listed (masters also return null).
     */
    fun parseMediaPlaylist(text: String, baseUrl: String): Playlist? {
        if (!text.contains("#EXTM3U")) return null
        if (isMasterPlaylist(text)) return null
        var mediaSequence = 0L
        var targetDuration = 0
        var vod = false
        var endList = false
        var pendingExtinf: String? = null
        var pendingDurationMs = 2000L
        val segments = ArrayList<Segment>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                when {
                    line.startsWith("#EXT-X-KEY") || line.startsWith("#EXT-X-MAP") ||
                        line.startsWith("#EXT-X-BYTERANGE") || line.startsWith("#EXT-X-DISCONTINUITY") ||
                        line.startsWith("#EXT-X-SESSION-KEY") -> return null
                    line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                        mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                    }
                    line.startsWith("#EXT-X-TARGETDURATION:") -> {
                        targetDuration = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                    line.startsWith("#EXT-X-PLAYLIST-TYPE:") -> {
                        vod = line.substringAfter(':').trim().equals("VOD", ignoreCase = true)
                    }
                    line == "#EXT-X-ENDLIST" -> endList = true
                    line.startsWith("#EXTINF:") -> {
                        val value = line.substringAfter('#').trim()
                        val seconds = value.substringAfter("EXTINF:").substringBefore(',').trim().toDoubleOrNull()
                        pendingDurationMs = if (seconds != null && seconds > 0) Math.round(seconds * 1000.0) else 2000L
                        pendingExtinf = line
                    }
                }
                continue
            }
            val resolved = HlsPlaylistRewriter.resolveHttp(baseUrl, line) ?: return null
            val scheme = resolved.substringBefore(':', "").lowercase(Locale.US)
            if (scheme != "http" && scheme != "https") return null
            segments.add(Segment(resolved, pendingDurationMs, pendingExtinf ?: "#EXTINF:2.000,"))
            pendingExtinf = null
            pendingDurationMs = 2000L
        }
        if (segments.isEmpty()) return null
        return Playlist(mediaSequence, targetDuration, vod, endList, segments)
    }

    /** Builds the wrapped media playlist: same sequence/durations/end-list, wrapped segment URLs. */
    fun wrappedPlaylist(playlist: Playlist, wrapSegment: (Segment) -> String): String {
        val maxDurationSec = playlist.segments.maxOf { it.durationMs } / 1000.0
        val target = maxOf(playlist.targetDuration, kotlin.math.ceil(maxDurationSec).toInt(), 1)
        val out = StringBuilder()
        out.append("#EXTM3U\n")
        out.append("#EXT-X-VERSION:3\n")
        out.append("#EXT-X-TARGETDURATION:").append(target).append('\n')
        out.append("#EXT-X-MEDIA-SEQUENCE:").append(playlist.mediaSequence).append('\n')
        if (playlist.vod) out.append("#EXT-X-PLAYLIST-TYPE:VOD\n")
        for (segment in playlist.segments) {
            out.append(String.format(Locale.US, "#EXTINF:%.3f,\n", segment.durationMs / 1000.0))
            out.append(wrapSegment(segment)).append('\n')
        }
        if (playlist.endList) out.append("#EXT-X-ENDLIST\n")
        return out.toString()
    }

    /** Extracts AAC frames from a TS (audio-only) or raw ADTS segment, skipping leading ID3v2 tags. */
    fun extractAudio(data: ByteArray): Adts.Stream? {
        val offset = Adts.skipId3v2(data)
        val audioData = if (offset > 0) data.copyOfRange(offset, data.size) else data
        if (audioData.size >= 188 && (audioData[0].toInt() and 0xFF) == 0x47) {
            Adts.fromTsSegment(audioData)?.let { return it }
        }
        return if (Adts.isAdts(audioData)) Adts.parse(audioData) else null
    }

    fun isAudioOnlySegment(data: ByteArray): Boolean = extractAudio(data) != null

    /** Live HLS audio segments are often plain ADTS with an .aac path (NPR, StreamGuys). */
    fun isLikelyAdtsUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return path.endsWith(".aac")
    }
}
