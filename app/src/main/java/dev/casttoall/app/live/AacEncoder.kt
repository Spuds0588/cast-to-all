package dev.casttoall.app.live

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import dev.casttoall.app.stream.Adts
import dev.casttoall.app.util.AppLog

/**
 * AAC-LC encoder fed with 16-bit PCM chunks. Each encoded access unit is wrapped in an ADTS
 * frame (ready for MPEG-TS muxing) and passed to [onFrame]. One instance is used from the
 * audio capture thread only; [release] is called after that thread has stopped or joined.
 */
class AacEncoder(
    private val sampleRate: Int,
    private val channels: Int,
    private val onFrame: (ByteArray) -> Unit,
    private val bitrate: Int = 128_000,
    private val logTag: String = "ScreenShare",
) {
    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var failed = false

    fun start(): Boolean {
        val format = try {
            MediaFormat.createAudioFormat(MIME, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_BYTES)
            }
        } catch (e: Exception) {
            AppLog.e(logTag, "cannot build AAC format", e)
            return false
        }
        val localCodec = try {
            MediaCodec.createEncoderByType(MIME)
        } catch (e: Exception) {
            AppLog.w(logTag, "no AAC encoder available: ${e.javaClass.simpleName}: ${e.message}")
            return false
        }
        return try {
            localCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            localCodec.start()
            codec = localCodec
            true
        } catch (e: Exception) {
            AppLog.w(logTag, "AAC encoder start failed: ${e.javaClass.simpleName}: ${e.message}")
            runCatching { localCodec.release() }
            false
        }
    }

    /** Encodes one PCM chunk (16-bit little-endian samples). Drops the chunk if no input buffer. */
    fun encode(pcm: ByteArray, size: Int, ptsUs: Long) {
        val c = codec ?: return
        if (failed) return
        try {
            val inIndex = c.dequeueInputBuffer(20_000)
            if (inIndex >= 0) {
                val buffer = c.getInputBuffer(inIndex)
                if (buffer != null) {
                    val length = minOf(size, buffer.capacity())
                    buffer.clear()
                    buffer.put(pcm, 0, length)
                    c.queueInputBuffer(inIndex, 0, length, ptsUs, 0)
                } else {
                    c.queueInputBuffer(inIndex, 0, 0, ptsUs, 0)
                }
            }
            drain(c)
        } catch (e: Exception) {
            failed = true
            AppLog.w(logTag, "AAC encode failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun drain(c: MediaCodec) {
        while (true) {
            val index = c.dequeueOutputBuffer(bufferInfo, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                continue
            }
            if (index < 0) return
            val buffer = c.getOutputBuffer(index)
            if (buffer != null && bufferInfo.size > 0 &&
                bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            ) {
                val raw = ByteArray(bufferInfo.size)
                buffer.position(bufferInfo.offset)
                buffer.limit(bufferInfo.offset + bufferInfo.size)
                buffer.get(raw)
                val adts = Adts.frame(raw, sampleRate, channels)
                if (adts != null) onFrame(adts)
            }
            c.releaseOutputBuffer(index, false)
            if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    fun release() {
        val c = codec
        codec = null
        if (c != null) {
            runCatching { c.stop() }
            runCatching { c.release() }
        }
    }

    companion object {
        private const val MIME = "audio/mp4a-latm"
        private const val MAX_INPUT_BYTES = 16 * 1024
    }
}
