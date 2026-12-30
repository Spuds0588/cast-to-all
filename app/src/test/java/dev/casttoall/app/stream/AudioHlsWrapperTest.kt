package dev.casttoall.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioHlsWrapperTest {
    private val master = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS="mp4a.40.2"
        chunks.m3u8
    """.trimIndent()

    private val mediaVod = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-TARGETDURATION:3
        #EXT-X-MEDIA-SEQUENCE:0
        #EXT-X-PLAYLIST-TYPE:VOD
        #EXTINF:2.020133,
        seg000.ts
        #EXTINF:1.996922,
        seg001.ts
        #EXT-X-ENDLIST
    """.trimIndent()

    private fun adtsFrame(payloadSize: Int): ByteArray {
        val frameLength = 7 + payloadSize
        val out = ByteArray(frameLength)
        out[0] = 0xFF.toByte()
        out[1] = 0xF1.toByte()
        out[2] = (0x50).toByte()
        out[3] = ((1 shl 6) or ((frameLength shr 11) and 0x03)).toByte()
        out[4] = ((frameLength shr 3) and 0xFF).toByte()
        out[5] = (((frameLength and 0x07) shl 5) or 0x1F).toByte()
        out[6] = 0xFC.toByte()
        return out
    }

    @Test
    fun detectsAudioOnlyMasters() {
        assertTrue(AudioHlsWrapper.isMasterPlaylist(master))
        assertTrue(AudioHlsWrapper.masterIsAudioOnly(master))
        val muxed = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS="avc1.4d401f,mp4a.40.2"
            video.m3u8
        """.trimIndent()
        assertFalse(AudioHlsWrapper.masterIsAudioOnly(muxed))
        val noCodecs = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=128000\nchunks.m3u8"
        assertFalse(AudioHlsWrapper.masterIsAudioOnly(noCodecs))
        assertTrue(AudioHlsWrapper.isAudioOnlyCodecList("mp4a.40.2"))
        assertTrue(AudioHlsWrapper.isAudioOnlyCodecList("ac-3"))
        assertFalse(AudioHlsWrapper.isAudioOnlyCodecList("mp4a.40.2,avc1.4d401f"))
        assertFalse(AudioHlsWrapper.isAudioOnlyCodecList(""))
    }

    @Test
    fun parsesVodMediaPlaylist() {
        val playlist = AudioHlsWrapper.parseMediaPlaylist(mediaVod, "http://host/hls/audio/index.m3u8")
        assertNotNull(playlist)
        playlist!!
        assertEquals(0L, playlist.mediaSequence)
        assertEquals(3, playlist.targetDuration)
        assertTrue(playlist.vod)
        assertTrue(playlist.endList)
        assertEquals(2, playlist.segments.size)
        assertEquals("http://host/hls/audio/seg000.ts", playlist.segments[0].url)
        assertEquals(2020L, playlist.segments[0].durationMs)
        assertEquals(1997L, playlist.segments[1].durationMs)
    }

    @Test
    fun parsesLivePlaylistWithoutEndList() {
        val live = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:7
            #EXT-X-MEDIA-SEQUENCE:42
            #EXTINF:2.000,
            chunk00042.aac
            #EXTINF:2.000,
            chunk00043.aac
        """.trimIndent()
        val playlist = AudioHlsWrapper.parseMediaPlaylist(live, "https://npr.example/live.aac/chunks.m3u8")
        assertNotNull(playlist)
        playlist!!
        assertEquals(42L, playlist.mediaSequence)
        assertEquals(7, playlist.targetDuration)
        assertFalse(playlist.vod)
        assertFalse(playlist.endList)
        assertEquals("https://npr.example/live.aac/chunk00042.aac", playlist.segments[0].url)
        val out = AudioHlsWrapper.wrappedPlaylist(playlist) { seg -> "WRAP:" + seg.url }
        assertFalse(out.contains("#EXT-X-ENDLIST"))
        assertFalse(out.contains("#EXT-X-PLAYLIST-TYPE"))
        assertTrue(out.contains("#EXT-X-MEDIA-SEQUENCE:42"))
        assertTrue(out.contains("#EXT-X-TARGETDURATION:7"))
        assertTrue(out.contains("WRAP:https://npr.example/live.aac/chunk00042.aac"))
    }

    @Test
    fun rejectsUnsupportedPlaylists() {
        val encrypted = mediaVod.replace("#EXTINF:2.020133,", "#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:2.020133,")
        assertNull(AudioHlsWrapper.parseMediaPlaylist(encrypted, "http://host/a.m3u8"))
        val mapped = mediaVod.replace("#EXTINF:2.020133,", "#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:2.020133,")
        assertNull(AudioHlsWrapper.parseMediaPlaylist(mapped, "http://host/a.m3u8"))
        val ranged = mediaVod.replace("#EXTINF:2.020133,", "#EXT-X-BYTERANGE:100@0\n#EXTINF:2.020133,")
        assertNull(AudioHlsWrapper.parseMediaPlaylist(ranged, "http://host/a.m3u8"))
        assertNull(AudioHlsWrapper.parseMediaPlaylist(master, "http://host/a.m3u8"))
        assertNull(AudioHlsWrapper.parseMediaPlaylist("#EXTM3U\n#EXT-X-ENDLIST", "http://host/a.m3u8"))
    }

    @Test
    fun wrappedPlaylistRewritesSegmentsAndKeepsVod() {
        val playlist = AudioHlsWrapper.parseMediaPlaylist(mediaVod, "http://host/hls/audio/index.m3u8")!!
        val out = AudioHlsWrapper.wrappedPlaylist(playlist) { seg -> "http://proxy/wraps?u=" + seg.url }
        assertTrue(out.startsWith("#EXTM3U\n#EXT-X-VERSION:3\n"))
        assertTrue(out.contains("#EXT-X-TARGETDURATION:3"))
        assertTrue(out.contains("#EXT-X-MEDIA-SEQUENCE:0"))
        assertTrue(out.contains("#EXT-X-PLAYLIST-TYPE:VOD"))
        assertTrue(out.contains("#EXTINF:2.020,"))
        assertTrue(out.contains("http://proxy/wraps?u=http://host/hls/audio/seg000.ts"))
        assertFalse(out.lines().any { it == "seg000.ts" })
        assertTrue(out.trimEnd().endsWith("#EXT-X-ENDLIST"))
    }

    @Test
    fun detectsAudioOnlySegments() {
        val a = adtsFrame(20)
        val b = adtsFrame(30)
        val ts = TsMuxer.muxSegment(900_000, emptyList(), listOf(TsMuxer.AudioFrame(a), TsMuxer.AudioFrame(b)), 44100)
        assertTrue(AudioHlsWrapper.isAudioOnlySegment(ts))
        assertTrue(AudioHlsWrapper.isAudioOnlySegment(a + b))
        val video = byteArrayOf(0, 0, 0, 1, 0x65, 1, 2, 3, 4, 5, 6, 7)
        val videoTs = TsMuxer.muxSegment(900_000, listOf(TsMuxer.VideoFrame(video, 0)))
        assertFalse(AudioHlsWrapper.isAudioOnlySegment(videoTs))
        assertFalse(AudioHlsWrapper.isAudioOnlySegment(ByteArray(64)))

        val stream = AudioHlsWrapper.extractAudio(ts)
        assertNotNull(stream)
        assertEquals(2, stream!!.frames.size)
        assertTrue(AudioHlsWrapper.isLikelyAdtsUrl("https://host/live/chunk1.aac?x=1"))
        assertFalse(AudioHlsWrapper.isLikelyAdtsUrl("https://host/live/seg0.ts"))
    }

    @Test
    fun extractsAdtsAfterLeadingId3Tags() {
        fun id3(payload: Int): ByteArray {
            val header = byteArrayOf(
                'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0,
                ((payload shr 21) and 0x7F).toByte(), ((payload shr 14) and 0x7F).toByte(),
                ((payload shr 7) and 0x7F).toByte(), (payload and 0x7F).toByte(),
            )
            return header + ByteArray(payload)
        }
        // Apple HLS audio segments (for example NPR live chunks) put ID3 timestamp tags before ADTS.
        val segment = id3(63) + id3(39) + adtsFrame(30) + adtsFrame(40)
        assertTrue(AudioHlsWrapper.isAudioOnlySegment(segment))
        val stream = AudioHlsWrapper.extractAudio(segment)
        assertNotNull(stream)
        assertEquals(2, stream!!.frames.size)
        assertEquals(44100, stream.sampleRate)
    }
}
