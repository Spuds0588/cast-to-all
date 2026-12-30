package dev.casttoall.app.proxy

object HttpRange {
    /**
     * Parses a single-range `Range: bytes=...` header for a resource of [totalSize] bytes.
     * Returns the inclusive byte range, or null when the header is invalid or unsatisfiable.
     */
    fun parse(header: String?, totalSize: Long): LongRange? {
        if (header == null || totalSize <= 0) return null
        val value = header.trim()
        if (!value.startsWith("bytes=", ignoreCase = true)) return null
        val spec = value.substring(6).substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startPart = spec.substring(0, dash).trim()
        val endPart = spec.substring(dash + 1).trim()
        return try {
            val start: Long
            var end: Long
            if (startPart.isEmpty()) {
                val suffix = endPart.toLong()
                if (suffix <= 0) return null
                start = (totalSize - suffix).coerceAtLeast(0)
                end = totalSize - 1
            } else {
                start = startPart.toLong()
                if (start < 0) return null
                end = if (endPart.isEmpty()) totalSize - 1 else endPart.toLong()
                end = end.coerceAtMost(totalSize - 1)
            }
            if (start >= totalSize || start > end) null else start..end
        } catch (_: NumberFormatException) {
            null
        }
    }
}
