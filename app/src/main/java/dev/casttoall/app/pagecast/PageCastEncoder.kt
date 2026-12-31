package dev.casttoall.app.pagecast

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import dev.casttoall.app.stream.H264AnnexB
import dev.casttoall.app.stream.TsMuxer
import dev.casttoall.app.util.AppLog

/**
 * Surface-input H.264 encoder for the page-cast virtual display. Frames rendered into the
 * display go to [inputSurface]; [drainLoop] converts each output buffer into an Annex-B access
 * unit (with AUD and SPS/PPS on IDR) and passes it to [onAccessUnit] with a keyframe flag.
 */
class PageCastEncoder(
    private val width: Int,
    private val height: Int,
    private val bitrate: Int = 2_000_000,
    private val fps: Int = 15,
    private val onAccessUnit: (TsMuxer.VideoFrame, Boolean) -> Unit,
) {
    private var codec: MediaCodec? = null
    private var surface: Surface? = null

    @Volatile
    private var running = false

    @Volatile
    private var thread: Thread? = null
    private val configNals = ArrayList<ByteArray>()

    val inputSurface: Surface get() = surface ?: throw IllegalStateException("encoder not started")

    fun start(): Boolean {
        val format = try {
            MediaFormat.createVideoFormat(MIME, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SECONDS)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                // Repeat the last frame at the target rate while the page is static so the
                // encoder keeps a steady output timeline even when no new frame is rendered.
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / fps.coerceAtLeast(1))
            }
        } catch (e: Exception) {
            AppLog.e("PageCast", "cannot build encoder format", e)
            return false
        }
        val localCodec = try {
            MediaCodec.createEncoderByType(MIME)
        } catch (e: Exception) {
            AppLog.e("PageCast", "no H.264 encoder available", e)
            return false
        }
        return try {
            localCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val s = localCodec.createInputSurface()
            localCodec.start()
            codec = localCodec
            surface = s
            running = true
            val t = Thread({ drainLoop(localCodec) }, "PageCastEncoder")
            thread = t
            t.start()
            true
        } catch (e: Exception) {
            AppLog.e("PageCast", "encoder start failed", e)
            runCatching { localCodec.release() }
            false
        }
    }

    private fun drainLoop(localCodec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var originUs = -1L
        var nextSyncUs = 0L
        try {
            while (running) {
                val index = try {
                    localCodec.dequeueOutputBuffer(info, 50_000)
                } catch (e: Exception) {
                    if (running) AppLog.w("PageCast", "encoder dequeue failed: ${e.javaClass.simpleName}: ${e.message}")
                    break
                }
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readCsd(localCodec.outputFormat)
                    index >= 0 -> {
                        val ptsUs = info.presentationTimeUs.coerceAtLeast(0)
                        if (originUs < 0) {
                            originUs = ptsUs
                            nextSyncUs = originUs + LiveSegmenter.SEGMENT_DURATION_US - SYNC_LEAD_US
                        } else if (ptsUs >= nextSyncUs) {
                            while (nextSyncUs <= ptsUs) nextSyncUs += LiveSegmenter.SEGMENT_DURATION_US
                            // One IDR per 2 s grid point on the encoder timestamp timeline. The
                            // request is sent [SYNC_LEAD_US] early so the encoder's pipeline
                            // delay puts the IDR at (or within a few frames of) the boundary.
                            runCatching {
                                localCodec.setParameters(
                                    Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) },
                                )
                            }
                        }
                        val buffer = localCodec.getOutputBuffer(index)
                        if (buffer != null && info.size > 0) {
                            val data = ByteArray(info.size)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            buffer.get(data)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                                addConfig(H264AnnexB.configNalUnits(data))
                            } else {
                                val config = synchronized(configNals) { configNals.toList() }
                                val annexB = H264AnnexB.accessUnit(data, config)
                                if (annexB.isNotEmpty()) {
                                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0 ||
                                        H264AnnexB.splitNalUnits(annexB).any { H264AnnexB.isKeyFrame(it) }
                                    if (key) AppLog.d("PageCast", "encoder key frame pts=${ptsUs / 1000}ms")
                                    onAccessUnit(
                                        TsMuxer.VideoFrame(annexB, info.presentationTimeUs.coerceAtLeast(0)),
                                        key,
                                    )
                                }
                            }
                        }
                        localCodec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } catch (e: Exception) {
            if (running) AppLog.w("PageCast", "encoder drain stopped: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun readCsd(format: MediaFormat) {
        for (key in arrayOf("csd-0", "csd-1")) {
            if (!format.containsKey(key)) continue
            val buffer = format.getByteBuffer(key) ?: continue
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            addConfig(H264AnnexB.configNalUnits(bytes))
        }
    }

    private fun addConfig(nals: List<ByteArray>) {
        if (nals.isEmpty()) return
        synchronized(configNals) {
            for (nal in nals) {
                val type = H264AnnexB.nalType(nal)
                if (configNals.none { H264AnnexB.nalType(it) == type }) configNals.add(nal)
            }
        }
    }

    fun release() {
        running = false
        val t = thread
        thread = null
        t?.let { runCatching { it.join(800) } }
        val c = codec
        codec = null
        if (c != null) {
            runCatching { c.stop() }
            runCatching { c.release() }
        }
        val s = surface
        surface = null
        runCatching { s?.release() }
    }

    companion object {
        private const val MIME = "video/avc"
        private const val I_FRAME_INTERVAL_SECONDS = 1
        private const val SYNC_LEAD_US = 120_000L
    }
}
