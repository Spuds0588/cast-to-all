package dev.casttoall.app.util

import java.net.URLDecoder
import java.util.Locale

enum class MediaKind {
    HLS,
    DASH,
    VIDEO,
    AUDIO,
}

/** What the user asked to find; controls sniffer filtering, autoplay and direct-link checks. */
enum class MediaIntent(val logLabel: String) {
    ANY("any"),
    VIDEO("video"),
    AUDIO("audio"),
}

data class DetectedMedia(val kind: MediaKind, val mimeType: String)

object MediaUrlMatcher {
    /** Detects a castable media URL from its path extension. Returns null for pages and segments. */
    fun detect(url: String): DetectedMedia? {
        val lower = url.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val path = lower.substringBefore('#').substringBefore('?')
        val fileName = path.substringAfterLast('/')
        val ext = if ('.' in fileName) fileName.substringAfterLast('.') else return null
        return when (ext) {
            "m3u8", "m3u" -> DetectedMedia(MediaKind.HLS, "application/x-mpegurl")
            "mpd" -> DetectedMedia(MediaKind.DASH, "application/dash+xml")
            "mp4", "m4v" -> DetectedMedia(MediaKind.VIDEO, "video/mp4")
            "webm" -> DetectedMedia(MediaKind.VIDEO, "video/webm")
            "mkv" -> DetectedMedia(MediaKind.VIDEO, "video/x-matroska")
            "mov" -> DetectedMedia(MediaKind.VIDEO, "video/quicktime")
            "mp3" -> DetectedMedia(MediaKind.AUDIO, "audio/mpeg")
            "aac" -> DetectedMedia(MediaKind.AUDIO, "audio/aac")
            "m4a" -> DetectedMedia(MediaKind.AUDIO, "audio/mp4")
            "ogg", "oga" -> DetectedMedia(MediaKind.AUDIO, "audio/ogg")
            "flac" -> DetectedMedia(MediaKind.AUDIO, "audio/flac")
            "wav" -> DetectedMedia(MediaKind.AUDIO, "audio/wav")
            else -> null
        }
    }

    /**
     * Video finds video files and HLS/DASH manifests; Audio finds audio files only. ANY keeps
     * every castable stream (shared links where the user did not pick Video or Audio).
     */
    fun matchesIntent(kind: MediaKind, intent: MediaIntent): Boolean = when (intent) {
        MediaIntent.ANY -> true
        MediaIntent.VIDEO -> kind != MediaKind.AUDIO
        MediaIntent.AUDIO -> kind == MediaKind.AUDIO
    }

    /** A readable title from the URL's last path segment, else the host. */
    fun titleFromUrl(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        val segment = path.substringAfterLast('/')
        val decoded = runCatching {
            URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(segment).trim()
        if (decoded.isNotEmpty()) return decoded
        return url.substringAfter("://").substringBefore('/').ifBlank { "Stream" }
    }

    /** MIME type guessed from a file name or URL path. */
    fun mimeForName(name: String): String? {
        val clean = name.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        val ext = if ('.' in clean) clean.substringAfterLast('.') else return null
        return when (ext) {
            "m3u8", "m3u" -> "application/x-mpegurl"
            "mpd" -> "application/dash+xml"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "ts" -> "video/mp2t"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            "m4a" -> "audio/mp4"
            "ogg", "oga" -> "audio/ogg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            else -> null
        }
    }

    fun kindForMime(mime: String?): MediaKind {
        val value = mime?.lowercase(Locale.US).orEmpty()
        return when {
            value.contains("mpegurl") || value.contains("m3u") -> MediaKind.HLS
            value.contains("dash+xml") -> MediaKind.DASH
            value.startsWith("audio/") -> MediaKind.AUDIO
            else -> MediaKind.VIDEO
        }
    }

    fun isHlsMime(mime: String?): Boolean {
        val value = mime?.lowercase(Locale.US) ?: return false
        return value.contains("mpegurl") || value.contains("m3u8") || value.contains("m3u")
    }

    fun isDashMime(mime: String?): Boolean =
        mime?.lowercase(Locale.US)?.contains("dash+xml") == true
}
