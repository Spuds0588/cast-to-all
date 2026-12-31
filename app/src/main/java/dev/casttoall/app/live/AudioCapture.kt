package dev.casttoall.app.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import dev.casttoall.app.util.AppLog

/**
 * Captures audio for screen share and encodes it to ADTS AAC frames handed to [onFrame].
 *
 * - Android 10+ (API 29): AudioPlaybackCapture records the device's own playback (media, games
 *   and apps that allow capture; DRM-protected content and apps that opt out stay silent).
 * - Android 8-9: there is no playback capture API, so the microphone is recorded instead.
 *
 * Requires the RECORD_AUDIO permission on every version.
 */
class AudioCapture(
    private val context: Context,
    private val projection: MediaProjection?,
    private val onFrame: (ByteArray) -> Unit,
) {
    enum class Mode { PLAYBACK, MICROPHONE }

    var mode: Mode = Mode.MICROPHONE
        private set
    var sampleRate: Int = 0
        private set
    var channels: Int = 0
        private set

    private var record: AudioRecord? = null
    private var encoder: AacEncoder? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    fun start(): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            AppLog.w("ScreenShare", "audio capture skipped: RECORD_AUDIO not granted")
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && projection != null) {
            if (startRecord(playback = true)) return true
            AppLog.w("ScreenShare", "audio playback capture failed; trying microphone")
        }
        return startRecord(playback = false)
    }

    // RECORD_AUDIO is checked in start() before any AudioRecord is built here.
    @SuppressLint("MissingPermission")
    private fun startRecord(playback: Boolean): Boolean {
        val useChannels = if (playback) 2 else 1
        val channelMask = if (useChannels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val sr = SAMPLE_RATE
        val minBuffer = AudioRecord.getMinBufferSize(sr, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) {
            AppLog.w("ScreenShare", "audio record unsupported for sr=$sr channels=$useChannels")
            return false
        }
        val chunkBytes = CHUNK_FRAMES * BYTES_PER_SAMPLE * useChannels
        val bufferBytes = maxOf(minBuffer * 2, chunkBytes * 4)
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sr)
            .setChannelMask(channelMask)
            .build()
        val rec = try {
            if (playback) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && projection != null) {
                    buildPlaybackRecord(projection, format, bufferBytes)
                } else {
                    return false
                }
            } else {
                buildMicRecord(format, bufferBytes)
            }
        } catch (e: Exception) {
            AppLog.w("ScreenShare", "audio record init failed (${if (playback) "playback" else "mic"}): ${e.javaClass.simpleName}: ${e.message}")
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            AppLog.w("ScreenShare", "audio record not initialized (${if (playback) "playback" else "mic"})")
            runCatching { rec.release() }
            return false
        }
        val aac = AacEncoder(sr, useChannels, onFrame)
        if (!aac.start()) {
            runCatching { rec.release() }
            return false
        }
        val started = try {
            rec.startRecording()
            rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (e: Exception) {
            AppLog.w("ScreenShare", "audio record start failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
        if (!started) {
            aac.release()
            runCatching { rec.release() }
            return false
        }
        record = rec
        encoder = aac
        sampleRate = sr
        channels = useChannels
        mode = if (playback) Mode.PLAYBACK else Mode.MICROPHONE
        running = true
        val t = Thread({ loop(rec, aac, chunkBytes, useChannels, sr) }, "ScreenShareAudio")
        thread = t
        t.start()
        AppLog.i(
            "ScreenShare",
            "audio capture started mode=${if (playback) "playback" else "microphone"} " +
                "sampleRate=$sr channels=$useChannels bitrate=$AUDIO_BITRATE buffer=$bufferBytes",
        )
        return true
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun buildPlaybackRecord(projection: MediaProjection, format: AudioFormat, bufferBytes: Int): AudioRecord {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        return AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .setAudioPlaybackCaptureConfig(config)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun buildMicRecord(format: AudioFormat, bufferBytes: Int): AudioRecord =
        AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .build()

    private fun loop(rec: AudioRecord, aac: AacEncoder, chunkBytes: Int, useChannels: Int, sr: Int) {
        val buffer = ByteArray(chunkBytes)
        var ptsUs = 0L
        var chunks = 0
        try {
            while (running) {
                val read = rec.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (read < 0 && running) AppLog.w("ScreenShare", "audio read failed code=$read")
                    if (read < 0) break
                    continue
                }
                val frames = read / (BYTES_PER_SAMPLE * useChannels)
                aac.encode(buffer, read, ptsUs)
                ptsUs += frames * 1_000_000L / sr
                chunks++
            }
        } catch (e: Exception) {
            if (running) AppLog.w("ScreenShare", "audio capture stopped: ${e.javaClass.simpleName}: ${e.message}")
        }
        if (running) {
            running = false
            AppLog.w("ScreenShare", "audio capture loop ended early chunks=$chunks")
        }
    }

    fun stop() {
        if (!running && record == null && encoder == null) return
        running = false
        val rec = record
        record = null
        val aac = encoder
        encoder = null
        val t = thread
        thread = null
        runCatching { rec?.stop() }
        t?.let { runCatching { it.join(800) } }
        runCatching { rec?.release() }
        runCatching { aac?.release() }
        AppLog.i("ScreenShare", "audio capture stopped")
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        const val AUDIO_BITRATE = 128_000
        private const val CHUNK_FRAMES = 1024
        private const val BYTES_PER_SAMPLE = 2
    }
}
