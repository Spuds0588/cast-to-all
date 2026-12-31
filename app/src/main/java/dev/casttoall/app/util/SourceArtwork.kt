package dev.casttoall.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import dev.casttoall.app.sniffer.MediaCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Builds "now playing" artwork from a web source's favicon or social logo for audio casts.
 * Fetches the page, reads its icon/og:image links, and falls back to /favicon.ico. The chosen
 * image is drawn on a 640x640 black square (with a light tile behind dark logos) and cached as
 * PNG bytes. Returns null when nothing usable is found, so callers keep the headphones artwork.
 */
object SourceArtwork {
    private const val SIZE = 640
    private const val LOGO_AREA = 440
    private const val TILE_SIZE = 460
    private const val TILE_PADDING = 56
    private const val MAX_HTML_BYTES = 256 * 1024
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    private const val MAX_ICON_CANDIDATES = 6
    private const val MAX_CACHE = 12
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 8.0; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > MAX_CACHE
    }

    /** Returns rendered 640x640 artwork PNG bytes for [candidate], or null when none is found. */
    suspend fun png(context: Context, candidate: MediaCandidate): ByteArray? {
        if (candidate.isLocal) return null
        val streamUrl = candidate.url?.takeIf { isHttp(it) }
        val pageUrl = candidate.pageUrl?.takeIf { isHttp(it) }
        val source = pageUrl ?: streamUrl ?: return null
        synchronized(cacheLock) { cache[source]?.let { return it } }
        val png = withContext(Dispatchers.IO) {
            runCatching { load(context.applicationContext, source, streamUrl) }.getOrNull()
        } ?: return null
        synchronized(cacheLock) { cache[source] = png }
        return png
    }

    private fun isHttp(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun load(context: Context, sourceUrl: String, streamUrl: String?): ByteArray? {
        val page = fetchPage(sourceUrl)
        val base = page?.first ?: sourceUrl
        val candidates = ArrayList<String>()
        if (page != null) candidates.addAll(PageIcons.parse(page.second, base))
        originOf(base)?.let { candidates.add("$it/favicon.ico") }
        if (streamUrl != null) {
            val streamOrigin = originOf(streamUrl)
            val baseOrigin = originOf(base)
            if (streamOrigin != null && streamOrigin != baseOrigin) {
                candidates.add("$streamOrigin/favicon.ico")
            }
        }
        val seen = HashSet<String>()
        var tried = 0
        for (url in candidates) {
            if (!seen.add(url)) continue
            if (tried >= MAX_ICON_CANDIDATES) break
            tried++
            val bitmap = downloadBitmap(url) ?: continue
            val width = bitmap.width
            val height = bitmap.height
            val png = renderArtwork(bitmap)
            bitmap.recycle()
            if (png != null) {
                AppLog.i(
                    "Cast",
                    "source artwork ${hostOf(base)} ${width}x$height from ${hostOf(url)} bytes=${png.size}",
                )
                return png
            }
        }
        AppLog.i("Cast", "source artwork none for ${hostOf(base)}")
        return null
    }

    private fun fetchPage(url: String): Pair<String, String>? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val request = Request.Builder()
            .url(parsed)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val type = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (type.startsWith("image/") || type.startsWith("audio/") || type.startsWith("video/")) {
                    return null
                }
                val body = response.body ?: return null
                val bytes = readLimited(body.byteStream(), MAX_HTML_BYTES) ?: return null
                response.request.url.toString() to String(bytes, Charsets.UTF_8)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun downloadBitmap(url: String): Bitmap? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val request = Request.Builder()
            .url(parsed)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "image/*,*/*;q=0.8")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val type = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (type.contains("svg") || type.contains("html") || type.contains("text/")) return null
                val body = response.body ?: return null
                val data = readLimited(body.byteStream(), MAX_IMAGE_BYTES) ?: return null
                decodeBitmap(data)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readLimited(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            while (out.size() < maxBytes) {
                val read = stream.read(buffer, 0, min(buffer.size, maxBytes - out.size()))
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
        } catch (_: Exception) {
            return null
        }
        return out.toByteArray()
    }

    private fun decodeBitmap(data: ByteArray): Bitmap? {
        if (data.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(data, 0, data.size, bounds) }
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            var sample = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sample > 512) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = runCatching {
                BitmapFactory.decodeByteArray(data, 0, data.size, options)
            }.getOrNull()
            if (bitmap != null) {
                if (bitmap.width >= 16 && bitmap.height >= 16) return bitmap
                bitmap.recycle()
                return null
            }
        }
        return decodeIco(data)
    }

    /** Minimal ICO decoder for PNG entries and uncompressed 32/24/8-bit BMP entries. */
    private fun decodeIco(data: ByteArray): Bitmap? {
        if (data.size < 22) return null
        if (data[0].toInt() != 0 || data[1].toInt() != 0 || data[2].toInt() != 1 || data[3].toInt() != 0) {
            return null
        }
        val count = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
        if (count <= 0 || data.size < 6 + count * 16) return null
        data class Entry(val width: Int, val height: Int, val bpp: Int, val size: Int, val offset: Int)
        val entries = ArrayList<Entry>()
        var pos = 6
        for (i in 0 until count) {
            val w = data[pos].toInt() and 0xFF
            val h = data[pos + 1].toInt() and 0xFF
            val bpp = (data[pos + 6].toInt() and 0xFF) or ((data[pos + 7].toInt() and 0xFF) shl 8)
            val size = littleInt(data, pos + 8)
            val offset = littleInt(data, pos + 12)
            if (size > 0 && offset >= 0 && offset + size <= data.size) {
                entries.add(Entry(if (w == 0) 256 else w, if (h == 0) 256 else h, bpp, size, offset))
            }
            pos += 16
        }
        entries.sortWith(compareByDescending<Entry> { it.width * it.height }.thenByDescending { it.bpp })
        for (entry in entries) {
            if (isPng(data, entry.offset)) {
                val bitmap = runCatching {
                    BitmapFactory.decodeByteArray(data, entry.offset, entry.size)
                }.getOrNull()
                if (bitmap != null) {
                    if (bitmap.width >= 16 && bitmap.height >= 16) return bitmap
                    bitmap.recycle()
                }
                continue
            }
            val bitmap = decodeDib(data, entry.offset) ?: continue
            if (bitmap.width >= 16 && bitmap.height >= 16) return bitmap
            bitmap.recycle()
        }
        return null
    }

    private fun decodeDib(data: ByteArray, offset: Int): Bitmap? {
        if (offset + 40 > data.size) return null
        val headerSize = littleInt(data, offset)
        if (headerSize < 40 || offset + headerSize > data.size) return null
        val width = littleInt(data, offset + 4)
        val heightDouble = littleInt(data, offset + 8)
        val height = abs(heightDouble) / 2
        if (width <= 0 || width > 512 || height <= 0 || height > 512) return null
        val bpp = (data[offset + 14].toInt() and 0xFF) or ((data[offset + 15].toInt() and 0xFF) shl 8)
        val compression = littleInt(data, offset + 16)
        if (bpp != 32 && bpp != 24 && bpp != 8) return null
        if (compression != 0 && !(compression == 3 && bpp == 32)) return null
        var dataOffset = offset + headerSize
        if (compression == 3 && headerSize == 40) {
            if (dataOffset + 12 > data.size) return null
            dataOffset += 12
        }
        val palette = if (bpp == 8) {
            if (dataOffset + 1024 > data.size) return null
            val colors = IntArray(256)
            for (i in 0 until 256) {
                val b = data[dataOffset + i * 4].toInt() and 0xFF
                val g = data[dataOffset + i * 4 + 1].toInt() and 0xFF
                val r = data[dataOffset + i * 4 + 2].toInt() and 0xFF
                colors[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            dataOffset += 1024
            colors
        } else {
            null
        }
        val rowSize = ((width * bpp + 31) / 32) * 4
        if (dataOffset + rowSize * height > data.size) return null
        val pixels = IntArray(width * height)
        var anyAlpha = false
        for (y in 0 until height) {
            val row = dataOffset + (height - 1 - y) * rowSize
            for (x in 0 until width) {
                val pixel = when (bpp) {
                    32 -> {
                        val i = row + x * 4
                        val b = data[i].toInt() and 0xFF
                        val g = data[i + 1].toInt() and 0xFF
                        val r = data[i + 2].toInt() and 0xFF
                        val a = data[i + 3].toInt() and 0xFF
                        if (a != 0) anyAlpha = true
                        (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    24 -> {
                        val i = row + x * 3
                        val b = data[i].toInt() and 0xFF
                        val g = data[i + 1].toInt() and 0xFF
                        val r = data[i + 2].toInt() and 0xFF
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    else -> palette?.get(data[row + x].toInt() and 0xFF) ?: 0
                }
                pixels[y * width + x] = pixel
            }
        }
        if (bpp == 32 && !anyAlpha) {
            for (i in pixels.indices) pixels[i] = pixels[i] or (0xFF shl 24)
        }
        return runCatching { Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888) }.getOrNull()
    }

    private fun littleInt(data: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun isPng(data: ByteArray, offset: Int): Boolean =
        offset + 8 <= data.size &&
            data[offset] == 0x89.toByte() && data[offset + 1] == 0x50.toByte() &&
            data[offset + 2] == 0x4E.toByte() && data[offset + 3] == 0x47.toByte() &&
            data[offset + 4] == 0x0D.toByte() && data[offset + 5] == 0x0A.toByte() &&
            data[offset + 6] == 0x1A.toByte() && data[offset + 7] == 0x0A.toByte()

    private fun renderArtwork(source: Bitmap): ByteArray? {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val lightBackdrop = needsLightBackdrop(source)
        val logoArea: RectF
        if (lightBackdrop) {
            val left = (SIZE - TILE_SIZE) / 2f
            val top = (SIZE - TILE_SIZE) / 2f
            val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            canvas.drawRoundRect(RectF(left, top, left + TILE_SIZE, top + TILE_SIZE), 84f, 84f, tile)
            val inner = (TILE_SIZE - 2 * TILE_PADDING) / 2f
            logoArea = RectF(
                SIZE / 2f - inner,
                SIZE / 2f - inner,
                SIZE / 2f + inner,
                SIZE / 2f + inner,
            )
        } else {
            val half = LOGO_AREA / 2f
            logoArea = RectF(SIZE / 2f - half, SIZE / 2f - half, SIZE / 2f + half, SIZE / 2f + half)
        }
        val scale = min(logoArea.width() / source.width, logoArea.height() / source.height)
        val width = source.width * scale
        val height = source.height * scale
        val dest = RectF(
            logoArea.left + (logoArea.width() - width) / 2f,
            logoArea.top + (logoArea.height() - height) / 2f,
            logoArea.left + (logoArea.width() + width) / 2f,
            logoArea.top + (logoArea.height() + height) / 2f,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, null, dest, paint)
        val out = ByteArrayOutputStream(32 * 1024)
        val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return if (ok && out.size() > 0) out.toByteArray() else null
    }

    /** Dark or mostly transparent icons go on a white tile so they stay visible on black. */
    private fun needsLightBackdrop(bitmap: Bitmap): Boolean {
        val step = max(1, max(bitmap.width, bitmap.height) / 64)
        var transparent = 0
        var opaque = 0
        var luminance = 0.0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) < 96) {
                    transparent++
                } else {
                    opaque++
                    luminance += 0.299 * Color.red(pixel) + 0.587 * Color.green(pixel) +
                        0.114 * Color.blue(pixel)
                }
                x += step
            }
            y += step
        }
        val total = transparent + opaque
        if (total == 0) return false
        val transparentRatio = transparent.toDouble() / total
        val average = if (opaque > 0) luminance / opaque else 0.0
        return (transparentRatio > 0.08 && average < 150.0) || (transparentRatio <= 0.08 && average < 60.0)
    }

    private fun originOf(url: String): String? = try {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            null
        } else {
            val host = uri.host
            if (host.isNullOrBlank()) {
                null
            } else {
                val port = if (uri.port > 0) ":${uri.port}" else ""
                "$scheme://$host$port"
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun hostOf(url: String): String =
        runCatching { URI(url).host ?: "source" }.getOrDefault("source")
}
