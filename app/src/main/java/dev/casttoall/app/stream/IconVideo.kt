package dev.casttoall.app.stream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import androidx.appcompat.content.res.AppCompatResources
import dev.casttoall.app.R
import dev.casttoall.app.util.AppLog
import java.nio.ByteBuffer

/**
 * Encodes still H.264 frames of a black screen with the white headphones icon, or with a cast's
 * source artwork (site favicon/logo) when one is supplied. Used to wrap audio-only HLS segments
 * in a video track so Chromecast's Default Media Receiver shows the artwork instead of a black
 * screen. Frames are cached per artwork id and frame count.
 */
object IconVideo {
    const val WIDTH = 1280
    const val HEIGHT = 720
    const val FPS = 5
    const val FRAME_INTERVAL_US = 1_000_000L / FPS
    private const val MIME = "video/avc"
    private const val ICON_SIZE = 360
    private const val MAX_CACHED_FRAME_SETS = 8
    private const val MAX_CACHED_ARTWORK_YUV = 6
    private const val ENCODE_DEADLINE_MS = 12_000L

    @Volatile
    private var cachedYuv: ByteArray? = null

    private val customYuv = object : LinkedHashMap<String, ByteArray>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > MAX_CACHED_ARTWORK_YUV
    }
    private val cachedFrames = HashMap<String, List<TsMuxer.VideoFrame>>()

    /**
     * I420 frame of the icon artwork (Y plane, U plane, V plane). With [artworkPng] the decoded
     * 640x640 artwork is centered instead of the headphones icon; cached per [artworkId]. The
     * default headphones frame is rendered once per process.
     */
    fun yuv420(context: Context, artworkId: String? = null, artworkPng: ByteArray? = null): ByteArray {
        if (artworkId == null || artworkPng == null) {
            cachedYuv?.let { return it }
            synchronized(this) {
                cachedYuv?.let { return it }
                val yuv = renderYuv(context, null)
                cachedYuv = yuv
                return yuv
            }
        }
        synchronized(this) { customYuv[artworkId]?.let { return it } }
        val yuv = renderYuv(context, artworkPng)
        synchronized(this) {
            if (customYuv.size >= MAX_CACHED_ARTWORK_YUV) customYuv.clear()
            customYuv[artworkId] = yuv
        }
        return yuv
    }

    private fun renderYuv(context: Context, artworkPng: ByteArray?): ByteArray {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val artwork = artworkPng?.let {
            runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
        }
        if (artwork != null) {
            val size = 640f
            val left = (WIDTH - size) / 2f
            val top = (HEIGHT - size) / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(artwork, null, RectF(left, top, left + size, top + size), paint)
            artwork.recycle()
        } else {
            val icon = AppCompatResources.getDrawable(context.applicationContext, R.drawable.ic_audio)
            if (icon != null) {
                val left = (WIDTH - ICON_SIZE) / 2
                val top = (HEIGHT - ICON_SIZE) / 2
                icon.setBounds(left, top, left + ICON_SIZE, top + ICON_SIZE)
                icon.draw(canvas)
            }
        }
        val yuv = argbToYuv420(bitmap)
        bitmap.recycle()
        return yuv
    }

    /** Returns [count] still frames at [FPS] (PTS i * 200 ms), or null if encoding fails. */
    fun encodeFrames(
        context: Context,
        count: Int,
        artworkId: String? = null,
        artworkPng: ByteArray? = null,
    ): List<TsMuxer.VideoFrame>? {
        val n = count.coerceIn(1, 600)
        val key = "${artworkId ?: "default"}:$n"
        synchronized(this) {
            cachedFrames[key]?.let { return it }
        }
        val yuv = yuv420(context, artworkId, artworkPng)
        val frames = encode(context, yuv, n) ?: return null
        synchronized(this) {
            if (cachedFrames.size >= MAX_CACHED_FRAME_SETS) cachedFrames.clear()
            cachedFrames[key] = frames
        }
        return frames
    }

    private fun encode(context: Context, yuv: ByteArray, count: Int): List<TsMuxer.VideoFrame>? {
        var codec: MediaCodec? = null
        try {
            val codecName = findEncoder() ?: run {
                AppLog.w("Proxy", "icon video: no H.264 encoder found")
                return null
            }
            codec = MediaCodec.createByCodecName(codecName)
            val format = MediaFormat.createVideoFormat(MIME, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val configNals = ArrayList<ByteArray>()
            val frames = ArrayList<TsMuxer.VideoFrame>(count)
            val info = MediaCodec.BufferInfo()
            var queued = 0
            var inputDone = false
            var outputDone = false
            val deadline = System.currentTimeMillis() + ENCODE_DEADLINE_MS
            var inputIndex = -1
            while (!outputDone) {
                if (System.currentTimeMillis() > deadline) {
                    AppLog.w("Proxy", "icon video: encode timed out after $count frames")
                    return null
                }
                if (!inputDone && inputIndex < 0) {
                    inputIndex = codec.dequeueInputBuffer(20_000)
                    if (inputIndex >= 0) {
                        if (queued < count) {
                            val filled = fillInput(codec, inputIndex, yuv)
                            if (!filled) {
                                AppLog.w("Proxy", "icon video: cannot fill encoder input")
                                return null
                            }
                            codec.queueInputBuffer(inputIndex, 0, FRAME_SIZE, queued.toLong() * FRAME_INTERVAL_US, 0)
                            queued++
                        } else {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                count.toLong() * FRAME_INTERVAL_US,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        }
                        inputIndex = -1
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    readCsd(codec.outputFormat, configNals)
                } else if (outIndex >= 0) {
                    val buffer = codec.getOutputBuffer(outIndex)
                    if (buffer != null && info.size > 0) {
                        val data = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        buffer.get(data)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            configNals.addAll(H264AnnexB.configNalUnits(data))
                        } else {
                            val annexB = H264AnnexB.accessUnit(data, configNals)
                            if (annexB.isNotEmpty()) {
                                frames.add(TsMuxer.VideoFrame(annexB, info.presentationTimeUs))
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            if (frames.size < count) {
                AppLog.w("Proxy", "icon video: encoder produced ${frames.size}/$count frames")
            }
            return if (frames.isEmpty()) null else frames
        } catch (e: Exception) {
            AppLog.w("Proxy", "icon video: encode failed: ${e.javaClass.simpleName}: ${e.message}")
            return null
        } finally {
            codec?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
        }
    }

    private fun findEncoder(): String? {
        return try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val format = MediaFormat.createVideoFormat(MIME, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            }
            list.findEncoderForFormat(format) ?: list.codecInfos.firstOrNull { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MIME, ignoreCase = true) }
            }?.name
        } catch (_: Exception) {
            null
        }
    }

    private fun readCsd(format: MediaFormat, out: MutableList<ByteArray>) {
        for (key in arrayOf("csd-0", "csd-1")) {
            if (!format.containsKey(key)) continue
            val buffer = format.getByteBuffer(key) ?: continue
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            out.addAll(H264AnnexB.configNalUnits(bytes))
        }
    }

    private fun fillInput(codec: MediaCodec, index: Int, yuv: ByteArray): Boolean {
        val image = runCatching { codec.getInputImage(index) }.getOrNull()
        if (image != null) {
            if (fillImage(image, yuv)) return true
        }
        val buffer = codec.getInputBuffer(index) ?: return false
        return fillBuffer(buffer, yuv)
    }

    private fun fillImage(image: Image, yuv: ByteArray): Boolean {
        val planes = image.planes
        if (planes.size < 3) return false
        val ySize = WIDTH * HEIGHT
        val uvSize = (WIDTH / 2) * (HEIGHT / 2)
        val sources = intArrayOf(0, ySize, ySize + uvSize)
        val widths = intArrayOf(WIDTH, WIDTH / 2, WIDTH / 2)
        val heights = intArrayOf(HEIGHT, HEIGHT / 2, HEIGHT / 2)
        for (i in 0 until 3) {
            val plane = planes[i]
            val buffer = plane.buffer ?: return false
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val w = widths[i]
            val h = heights[i]
            val src = sources[i]
            val rowBytes = w
            if (pixelStride == 1) {
                val needed = (h - 1) * rowStride + rowBytes
                if (needed > buffer.capacity()) return false
                for (row in 0 until h) {
                    val dstPos = row * rowStride
                    val srcPos = src + row * rowBytes
                    for (col in 0 until rowBytes) {
                        buffer.put(dstPos + col, yuv[srcPos + col])
                    }
                }
            } else {
                val needed = (h - 1) * rowStride + (w - 1) * pixelStride + 1
                if (needed > buffer.capacity()) return false
                for (row in 0 until h) {
                    val rowBase = row * rowStride
                    val srcPos = src + row * rowBytes
                    for (col in 0 until w) {
                        buffer.put(rowBase + col * pixelStride, yuv[srcPos + col])
                    }
                }
            }
        }
        return true
    }

    private fun fillBuffer(buffer: ByteBuffer, yuv: ByteArray): Boolean {
        if (buffer.capacity() < FRAME_SIZE) return false
        val ySize = WIDTH * HEIGHT
        val uvSize = (WIDTH / 2) * (HEIGHT / 2)
        // NV12 / semi-planar: Y plane then interleaved U,V.
        for (i in 0 until ySize) buffer.put(i, yuv[i])
        var pos = ySize
        for (i in 0 until uvSize) {
            buffer.put(pos++, yuv[ySize + i])
            buffer.put(pos++, yuv[ySize + uvSize + i])
        }
        return true
    }

    private fun argbToYuv420(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val ySize = w * h
        val uvSize = (w / 2) * (h / 2)
        val out = ByteArray(ySize + uvSize * 2)
        for (i in 0 until ySize) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
            out[i] = y.coerceIn(0, 255).toByte()
        }
        var uv = 0
        val uBase = ySize
        val vBase = ySize + uvSize
        for (y in 0 until h / 2) {
            for (x in 0 until w / 2) {
                var r = 0
                var g = 0
                var b = 0
                for (dy in 0..1) {
                    for (dx in 0..1) {
                        val p = pixels[(y * 2 + dy) * w + (x * 2 + dx)]
                        r += (p shr 16) and 0xFF
                        g += (p shr 8) and 0xFF
                        b += p and 0xFF
                    }
                }
                r /= 4
                g /= 4
                b /= 4
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                out[uBase + uv] = u.coerceIn(0, 255).toByte()
                out[vBase + uv] = v.coerceIn(0, 255).toByte()
                uv++
            }
        }
        return out
    }

    private const val FRAME_SIZE = WIDTH * HEIGHT * 3 / 2
}
