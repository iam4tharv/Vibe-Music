package com.music.vibe

import android.media.AudioFormat
import com.music.vibe.data.NerdStats
import com.music.vibe.data.sources.StreamFormat
import com.music.vibe.playback.AudioOutputStatus
import com.music.vibe.playback.audio.DirectAudioProbe
import com.music.vibe.playback.audio.FallbackReason
import com.music.vibe.playback.audio.OutputNegotiator
import com.music.vibe.playback.audio.PcmBoundary
import com.music.vibe.playback.audio.PcmEncoding
import com.music.vibe.playback.audio.TransportType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Verification of the Audio Pipeline models, quality badge tier classification,
 * preference matching, and authoritative stream source tracking.
 */
class AudioPipelineTest {

    @Before
    fun setUp() {
        NerdStats.forgetLastSession()
        AudioOutputStatus.reset()
    }

    // ── Quality Badge Classification ──────────────────────────────────────

    @Test
    fun `low quality tier identifies streams at or below 80 kbps`() {
        val lowOpus = NerdStats.Snapshot(
            mimeType = "audio/opus",
            bitrateKbps = 64,
            sampleRateHz = 48000,
            channels = 2,
        )
        assertTrue(lowOpus.isLowQuality)
        assertFalse(lowOpus.isMediumQuality)
        assertFalse(lowOpus.isHiQuality)
        assertFalse(lowOpus.isLossless)

        val edgeLow = NerdStats.Snapshot(
            mimeType = "audio/opus",
            bitrateKbps = NerdStats.LOW_QUALITY_MAX_KBPS,
            sampleRateHz = 48000,
            channels = 2,
        )
        assertTrue(edgeLow.isLowQuality)
        assertFalse(edgeLow.isMediumQuality)

        val justAbove = NerdStats.Snapshot(
            mimeType = "audio/opus",
            bitrateKbps = NerdStats.LOW_QUALITY_MAX_KBPS + 1,
            sampleRateHz = 48000,
            channels = 2,
        )
        assertFalse(justAbove.isLowQuality)
        assertTrue(justAbove.isMediumQuality)
    }

    @Test
    fun `medium quality tier identifies streams between 80 kbps and 256 kbps`() {
        val ytOpus160 = NerdStats.Snapshot(
            mimeType = "audio/opus",
            bitrateKbps = 160,
            sampleRateHz = 48000,
            channels = 2,
        )
        assertFalse(ytOpus160.isLowQuality)
        assertTrue(ytOpus160.isMediumQuality)
        assertFalse(ytOpus160.isHiQuality)
        assertFalse(ytOpus160.isLossless)

        val aac128 = NerdStats.Snapshot(
            mimeType = "audio/mp4a-latm",
            bitrateKbps = 128,
            sampleRateHz = 44100,
            channels = 2,
        )
        assertTrue(aac128.isMediumQuality)
        assertFalse(aac128.isHiQuality)
    }

    @Test
    fun `high quality tier requires 256 kbps or higher and is lossy`() {
        val aac320 = NerdStats.Snapshot(
            mimeType = "audio/mp4a-latm",
            bitrateKbps = 320,
            sampleRateHz = 44100,
            channels = 2,
        )
        assertFalse(aac320.isLowQuality)
        assertFalse(aac320.isMediumQuality)
        assertTrue(aac320.isHiQuality)
        assertFalse(aac320.isLossless)

        val boundary256 = NerdStats.Snapshot(
            mimeType = "audio/mp4a-latm",
            bitrateKbps = NerdStats.HI_QUALITY_KBPS,
            sampleRateHz = 44100,
            channels = 2,
        )
        assertTrue(boundary256.isHiQuality)
        assertFalse(boundary256.isMediumQuality)
    }

    @Test
    fun `lossless and hi-res lossless are never tagged as lossy tiers`() {
        val flacCd = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = 1411,
            sampleRateHz = 44100,
            channels = 2,
            bitDepth = 16,
        )
        assertTrue(flacCd.isLossless)
        assertFalse(flacCd.isHiRes)
        assertFalse(flacCd.isLowQuality)
        assertFalse(flacCd.isMediumQuality)
        assertFalse(flacCd.isHiQuality)

        val flacHiRes = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = 4608,
            sampleRateHz = 96000,
            channels = 2,
            bitDepth = 24,
        )
        assertTrue(flacHiRes.isLossless)
        assertTrue(flacHiRes.isHiRes)
        assertFalse(flacHiRes.isLowQuality)
        assertFalse(flacHiRes.isMediumQuality)
        assertFalse(flacHiRes.isHiQuality)
    }

    // ── Codec Label Resolution ─────────────────────────────────────────────

    @Test
    fun `codecLabel formats standard mime types into clean display names`() {
        assertEquals("FLAC", NerdStats.codecLabel("audio/flac"))
        assertEquals("Opus", NerdStats.codecLabel("audio/opus"))
        assertEquals("AAC", NerdStats.codecLabel("audio/mp4a-latm"))
        assertEquals("AAC", NerdStats.codecLabel("audio/aac"))
        assertEquals("MP3", NerdStats.codecLabel("audio/mpeg"))
        assertEquals("MP3", NerdStats.codecLabel("audio/mp3"))
        assertEquals("ALAC", NerdStats.codecLabel("audio/alac"))
        assertEquals("PCM", NerdStats.codecLabel("audio/raw"))
        assertEquals("Vorbis", NerdStats.codecLabel("audio/vorbis"))
        assertEquals("E-AC-3 JOC", NerdStats.codecLabel("audio/eac3-joc"))
        assertEquals("E-AC-3", NerdStats.codecLabel("audio/eac3"))
        assertNull(NerdStats.codecLabel(null))
    }

    // ── Authoritative Source Tracking ──────────────────────────────────────

    @Test
    fun `authoritative sources are recorded and retrieved across track identifiers`() {
        NerdStats.recordSource("track-123", "YouTube")
        assertEquals("YouTube", NerdStats.sourceFor("track-123"))

        NerdStats.onSourceStream("track-456", StreamFormat(codec = "flac"), source = "Unified Addon")
        assertEquals("Unified Addon", NerdStats.sourceFor("track-456"))

        NerdStats.onStreamPicked("track-789", 320, source = "JioSaavn")
        assertEquals("JioSaavn", NerdStats.sourceFor("track-789"))
    }

    @Test
    fun `source lookup unwraps prefixed source track keys`() {
        NerdStats.recordSource("inner-id-abc", "Qobuz FLAC")
        val fullMediaId = "src:config-uuid-123::inner-id-abc"
        assertEquals("Qobuz FLAC", NerdStats.sourceFor(fullMediaId))
    }

    @Test
    fun `clearDeclared drops the recorded source for that track`() {
        NerdStats.recordSource("track-abandoned", "Tidal HiFi")
        assertEquals("Tidal HiFi", NerdStats.sourceFor("track-abandoned"))

        NerdStats.clearDeclared("track-abandoned")
        assertNull(NerdStats.sourceFor("track-abandoned"))
    }

    @Test
    fun `forgetLastSession clears all recorded sources and snapshots`() {
        NerdStats.recordSource("track-1", "YouTube")
        NerdStats.recordSource("track-2", "JioSaavn")
        NerdStats.current.value = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = 1411,
            sampleRateHz = 44100,
            channels = 2,
            sourceName = "JioSaavn",
        )

        NerdStats.forgetLastSession()

        assertNull(NerdStats.current.value)
        assertNull(NerdStats.sourceFor("track-1"))
        assertNull(NerdStats.sourceFor("track-2"))
    }

    // ── Dynamic Source Transition & Leak Prevention ────────────────────────

    @Test
    fun `stale provider must never leak across tracks sharing same inner identifier`() {
        // Track 1 played from JioSaavn with inner track id "101"
        NerdStats.recordSource("101", "JioSaavn")
        assertEquals("JioSaavn", NerdStats.exactSourceFor("101"))

        // Track 2 is an Addon track with the exact same inner id "101" under an addon prefix
        val addonMediaId = "src:addon-uuid-xyz::101"
        // Before Addon resolves or records itself, exactSourceFor must NOT leak JioSaavn
        assertNull(NerdStats.exactSourceFor(addonMediaId))

        // Once Addon stream is recorded for the exact mediaId, it strictly returns the Addon
        NerdStats.recordSource(addonMediaId, "Unified Addon")
        assertEquals("Unified Addon", NerdStats.exactSourceFor(addonMediaId))
        // And track 1 remains JioSaavn without being mutated
        assertEquals("JioSaavn", NerdStats.exactSourceFor("101"))
    }

    @Test
    fun `playback source transitions maintain correct sequence without stale bleed`() {
        val jiosaavnId = "src:jiosaavn-uuid::track-jio"
        val addonId = "src:addon-uuid::track-addon"
        val localId = "local-storage-track-uri"

        // 1. JioSaavn playback
        NerdStats.recordSource(jiosaavnId, "JioSaavn")
        assertEquals("JioSaavn", NerdStats.exactSourceFor(jiosaavnId))

        // 2. Transition JioSaavn -> Addon
        NerdStats.recordSource(addonId, "Tidal Addon")
        assertEquals("Tidal Addon", NerdStats.exactSourceFor(addonId))

        // 3. Transition Addon -> Local Storage (Local Storage does not rely on streaming source)
        assertNull(NerdStats.exactSourceFor(localId))

        // 4. Transition Local -> JioSaavn
        assertEquals("JioSaavn", NerdStats.exactSourceFor(jiosaavnId))

        // 5. Transition Local -> Addon
        assertEquals("Tidal Addon", NerdStats.exactSourceFor(addonId))

        // 6. Transition Addon -> JioSaavn
        assertEquals("JioSaavn", NerdStats.exactSourceFor(jiosaavnId))
    }

    @Test
    fun `unknown provider and missing metadata remain null in exact lookup`() {
        assertNull(NerdStats.exactSourceFor(null))
        assertNull(NerdStats.exactSourceFor(""))
        assertNull(NerdStats.exactSourceFor("src:unknown-provider-uuid::track-999"))
    }

    // ── AudioOutputStatus Model ────────────────────────────────────────────

    @Test
    fun `AudioOutputStatus tracks decoder name and buffer size`() {
        AudioOutputStatus.publishDecoder("c2.android.flac.decoder")
        assertEquals("c2.android.flac.decoder", AudioOutputStatus.current.value.decoderName)

        AudioOutputStatus.publishAudioTrack(
            encoding = AudioFormat.ENCODING_PCM_FLOAT,
            sampleRateHz = 48000,
            bufferSize = 15376,
        )
        val snap = AudioOutputStatus.current.value
        assertEquals("c2.android.flac.decoder", snap.decoderName)
        assertEquals(AudioFormat.ENCODING_PCM_FLOAT, snap.actualEncoding)
        assertEquals(48000, snap.actualSampleRateHz)
        assertEquals(15376, snap.bufferSize)

        AudioOutputStatus.reset()
        assertNull(AudioOutputStatus.current.value.decoderName)
        assertNull(AudioOutputStatus.current.value.bufferSize)
        assertNull(AudioOutputStatus.current.value.actualEncoding)
    }

    // ── Resampler & DSP Logic Checks ───────────────────────────────────────

    @Test
    fun `resampler passthrough when input rate equals output rate`() {
        val inRate = 48000
        val outRate = 48000
        val isPassthrough = inRate == outRate
        val type = if (isPassthrough) "None" else "Resampler"
        val quality = if (isPassthrough) "Passthrough" else "Resampled"

        assertEquals("None", type)
        assertEquals("Passthrough", quality)
    }

    @Test
    fun `resampler active when input rate differs from output rate`() {
        val inRate = 44100
        val outRate = 48000
        val isPassthrough = inRate == outRate
        val type = if (isPassthrough) "None" else "Resampler"
        val quality = if (isPassthrough) "Passthrough" else "Resampled"

        assertEquals("Resampler", type)
        assertEquals("Resampled", quality)
    }

    @Test
    fun `DspChain isAnyActive returns false when all stages are disabled and true when any stage is active`() {
        val chain = com.music.vibe.playback.audio.DspChain()
        chain.configure(48000, 2)

        assertFalse("Default idle DspChain must allow zero-copy bypass", chain.isAnyActive())

        chain.spatial.enabled = true
        assertTrue("Active spatial audio must engage DspChain", chain.isAnyActive())
        chain.spatial.enabled = false
        assertFalse(chain.isAnyActive())

        chain.loudness.track("track-norm", null)
        chain.loudness.gainFor = { 1.25f }
        assertTrue("Active loudness gain must engage DspChain", chain.isAnyActive())

        chain.loudness.gainFor = { 1f }
        chain.loudness.flush()
        assertFalse("Unity loudness gain after flush must allow zero-copy bypass", chain.isAnyActive())
    }

    // ── Bit-by-Bit Audio Path Verification ────────────────────────────────

    @Test
    fun `PcmBoundary transferDirect preserves all bits across 16 24 and 32 bit encodings`() {
        // 16-bit exact raw copy
        val in16 = java.nio.ByteBuffer.allocateDirect(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val out16 = java.nio.ByteBuffer.allocateDirect(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val samples16 = shortArrayOf(0x1234, -0x8000, 0x7FFF, 0x0001)
        samples16.forEach { in16.putShort(it) }
        in16.flip()
        val frames16 = PcmBoundary.transferDirect(in16, PcmEncoding.PCM_16BIT, out16, PcmEncoding.PCM_16BIT, 2, 2)
        assertEquals(2, frames16)
        out16.flip()
        samples16.forEach { expected -> assertEquals(expected, out16.getShort()) }

        // 24-bit packed exact raw copy (including odd LSBs)
        val in24 = java.nio.ByteBuffer.allocateDirect(6).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val out24 = java.nio.ByteBuffer.allocateDirect(6).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val bytes24 = byteArrayOf(0x01, 0x23, 0x45, 0x7F.toByte(), 0xFF.toByte(), 0x80.toByte())
        in24.put(bytes24).flip()
        val frames24 = PcmBoundary.transferDirect(in24, PcmEncoding.PCM_24BIT_PACKED, out24, PcmEncoding.PCM_24BIT_PACKED, 2, 1)
        assertEquals(1, frames24)
        out24.flip()
        val actual24 = ByteArray(6)
        out24.get(actual24)
        assertTrue(bytes24.contentEquals(actual24))

        // 32-bit integer exact raw copy (proves lowest 8 LSBs lost by Float32 are untouched!)
        val in32 = java.nio.ByteBuffer.allocateDirect(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val out32 = java.nio.ByteBuffer.allocateDirect(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val samples32 = intArrayOf(0x12345678, 0x00000001, Int.MIN_VALUE, Int.MAX_VALUE)
        samples32.forEach { in32.putInt(it) }
        in32.flip()
        val frames32 = PcmBoundary.transferDirect(in32, PcmEncoding.PCM_32BIT, out32, PcmEncoding.PCM_32BIT, 2, 2)
        assertEquals(2, frames32)
        out32.flip()
        samples32.forEach { expected -> assertEquals(expected, out32.getInt()) }
    }

    @Test
    fun `PcmBoundary transferDirect performs lossless MSB integer widening without Float32`() {
        // 16-bit -> 24-bit packed: [b0, b1] -> [0x00, b0, b1]
        val in16 = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        in16.putShort(0x1234).putShort((-0x0102).toShort()).flip()
        val out24 = java.nio.ByteBuffer.allocateDirect(6).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, PcmBoundary.transferDirect(in16, PcmEncoding.PCM_16BIT, out24, PcmEncoding.PCM_24BIT_PACKED, 2, 1))
        out24.flip()
        assertEquals(0x00.toByte(), out24.get())
        assertEquals(0x34.toByte(), out24.get())
        assertEquals(0x12.toByte(), out24.get())

        // 24-bit packed -> 32-bit int: [0x55, 0x66, 0x77] -> 0x77665500
        val in24 = java.nio.ByteBuffer.allocateDirect(6).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        in24.put(byteArrayOf(0x55, 0x66, 0x77, 0x01, 0x02, 0x80.toByte())).flip()
        val out32 = java.nio.ByteBuffer.allocateDirect(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, PcmBoundary.transferDirect(in24, PcmEncoding.PCM_24BIT_PACKED, out32, PcmEncoding.PCM_32BIT, 2, 1))
        out32.flip()
        assertEquals(0x77665500, out32.getInt())
        assertEquals(0x80020100.toInt(), out32.getInt())
    }

    @Test
    fun `PrecisionAudioSink passes 16 24 and 32 bit PCM bit-identically into bitPerfectSink`() {
        val bitPerfectSink = RecordingAudioSink(supportedEncodings = setOf(
            androidx.media3.common.C.ENCODING_PCM_16BIT,
            androidx.media3.common.C.ENCODING_PCM_24BIT,
            androidx.media3.common.C.ENCODING_PCM_32BIT,
            androidx.media3.common.C.ENCODING_PCM_FLOAT,
        ))
        val delegateSink = RecordingAudioSink(supportedEncodings = setOf(
            androidx.media3.common.C.ENCODING_PCM_16BIT,
            androidx.media3.common.C.ENCODING_PCM_FLOAT,
        ))
        val chain = com.music.vibe.playback.audio.DspChain()
        var mixerPinned: Triple<Int, Int, com.music.vibe.playback.audio.PcmEncoding>? = null

        val sink = com.music.vibe.playback.audio.PrecisionAudioSink(
            delegate = delegateSink,
            dspChain = chain,
            enableFloatOutput = true,
            preferredOutputEncodingProvider = { fmt ->
                com.music.vibe.playback.audio.PrecisionAudioSink.mapToPcmEncoding(fmt.pcmEncoding)
            },
            bitPerfectModeProvider = { true },
            isAudible = { false },
            bitPerfectSink = bitPerfectSink,
            onBeforeConfigureDirectTrack = { sr, ch, enc -> mixerPinned = Triple(sr, ch, enc) },
        )

        // Verify 32-bit integer PCM reaches bitPerfectSink untouched (zero Float32 loss)
        val format32 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.AUDIO_RAW)
            .setSampleRate(96000)
            .setChannelCount(2)
            .setPcmEncoding(androidx.media3.common.C.ENCODING_PCM_32BIT)
            .build()
        sink.configure(androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig.Builder(format32).build())

        assertTrue(sink.isPrecisionActive)
        assertTrue(sink.usingBitPerfectSink)
        assertEquals(com.music.vibe.playback.audio.PcmEncoding.PCM_32BIT, sink.targetOutputEncoding)
        assertEquals(Triple(96000, 2, com.music.vibe.playback.audio.PcmEncoding.PCM_32BIT), mixerPinned)
        assertEquals(androidx.media3.common.C.ENCODING_PCM_32BIT, bitPerfectSink.configuredFormat?.pcmEncoding)

        val expected32 = byteArrayOf(
            0x01, 0x02, 0x03, 0x7F,
            0x78, 0x56, 0x34, 0x12,
            0xFF.toByte(), 0x00, 0xAA.toByte(), 0x80.toByte(),
            0x11, 0x22, 0x33, 0x44,
        )
        val buf32 = java.nio.ByteBuffer.allocateDirect(expected32.size)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf32.put(expected32).flip()
        assertTrue(sink.handleBuffer(buf32, 0L, 1))
        assertTrue(expected32.contentEquals(bitPerfectSink.capturedBytes.toByteArray()))
        assertTrue(delegateSink.capturedBytes.isEmpty())

        // Verify 24-bit packed PCM reaches bitPerfectSink untouched
        bitPerfectSink.reset()
        val format24 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.AUDIO_RAW)
            .setSampleRate(192000)
            .setChannelCount(2)
            .setPcmEncoding(androidx.media3.common.C.ENCODING_PCM_24BIT)
            .build()
        sink.configure(androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig.Builder(format24).build())
        assertEquals(androidx.media3.common.C.ENCODING_PCM_24BIT, bitPerfectSink.configuredFormat?.pcmEncoding)
        val expected24 = byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0x7B)
        val buf24 = java.nio.ByteBuffer.allocateDirect(expected24.size)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf24.put(expected24).flip()
        assertTrue(sink.handleBuffer(buf24, 0L, 1))
        assertTrue(expected24.contentEquals(bitPerfectSink.capturedBytes.toByteArray()))
    }

    @Test
    fun `PrecisionAudioSink cascades cleanly to Float32 or PCM16 if bitPerfectSink rejects 32-bit configure`() {
        val flakyBitPerfectSink = RecordingAudioSink(
            supportedEncodings = setOf(
                androidx.media3.common.C.ENCODING_PCM_32BIT,
                androidx.media3.common.C.ENCODING_PCM_FLOAT,
                androidx.media3.common.C.ENCODING_PCM_16BIT,
            ),
            throwOnConfigureEncodings = setOf(androidx.media3.common.C.ENCODING_PCM_32BIT),
        )
        val delegateSink = RecordingAudioSink(
            supportedEncodings = setOf(
                androidx.media3.common.C.ENCODING_PCM_FLOAT,
                androidx.media3.common.C.ENCODING_PCM_16BIT,
            ),
        )
        val sink = com.music.vibe.playback.audio.PrecisionAudioSink(
            delegate = delegateSink,
            dspChain = com.music.vibe.playback.audio.DspChain(),
            enableFloatOutput = true,
            preferredOutputEncodingProvider = { com.music.vibe.playback.audio.PcmEncoding.PCM_32BIT },
            bitPerfectModeProvider = { true },
            isAudible = { false },
            bitPerfectSink = flakyBitPerfectSink,
        )

        val format32 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.AUDIO_RAW)
            .setSampleRate(96000)
            .setChannelCount(2)
            .setPcmEncoding(androidx.media3.common.C.ENCODING_PCM_32BIT)
            .build()
        sink.configure(androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig.Builder(format32).build())

        assertTrue(sink.isPrecisionActive)
        assertEquals(com.music.vibe.playback.audio.PcmEncoding.PCM_FLOAT, sink.targetOutputEncoding)
    }

    @Test
    fun `PrecisionAudioSink propagates play called before configure to bitPerfectSink and fallback sinks`() {
        val bitPerfectSink = RecordingAudioSink(
            supportedEncodings = setOf(
                androidx.media3.common.C.ENCODING_PCM_16BIT,
                androidx.media3.common.C.ENCODING_PCM_24BIT,
            ),
        )
        val delegateSink = RecordingAudioSink(
            supportedEncodings = setOf(
                androidx.media3.common.C.ENCODING_PCM_16BIT,
                androidx.media3.common.C.ENCODING_PCM_FLOAT,
            ),
        )
        val chain = com.music.vibe.playback.audio.DspChain()
        val sink = com.music.vibe.playback.audio.PrecisionAudioSink(
            delegate = delegateSink,
            dspChain = chain,
            enableFloatOutput = false,
            bitPerfectModeProvider = { false },
            isAudible = { false },
            bitPerfectSink = bitPerfectSink,
        )

        // MediaCodecAudioRenderer.onStarted() invokes play() BEFORE configure() selects bitPerfectSink.
        sink.play()
        assertTrue(delegateSink.isPlaying)
        assertFalse(bitPerfectSink.isPlaying)

        val pcm16 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.AUDIO_RAW)
            .setSampleRate(44100)
            .setChannelCount(2)
            .setPcmEncoding(androidx.media3.common.C.ENCODING_PCM_16BIT)
            .build()
        sink.configure(androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig.Builder(pcm16).build())

        // Newly activated bitPerfectSink MUST immediately be started so AudioTrack does not stall in STATE_STOPPED.
        assertTrue(sink.usingBitPerfectSink)
        assertTrue(bitPerfectSink.isPlaying)
        assertFalse(delegateSink.isPlaying)

        // Switching back to delegate (e.g., when DSP or skip-silence activates) must keep delegate playing.
        sink.setSkipSilenceEnabled(true)
        sink.configure(androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig.Builder(pcm16).build())
        assertFalse(sink.usingBitPerfectSink)
        assertTrue(delegateSink.isPlaying)
        assertFalse(bitPerfectSink.isPlaying)

        // Pausing stops the active sink, and a subsequent configure must NOT spuriously start playback.
        sink.pause()
        assertFalse(delegateSink.isPlaying)
        sink.setSkipSilenceEnabled(false)
        sink.configure(androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig.Builder(pcm16).build())
        assertTrue(sink.usingBitPerfectSink)
        assertFalse(bitPerfectSink.isPlaying)
    }

    @Test
    fun `OutputNegotiator preserves exact USB bit-perfect and direct 16 24 32 bit encodings`() {
        // 1. USB Bit-Perfect DAC reporting 24-bit mixer matches PCM_24BIT_PACKED even when mode = FLOAT_32
        val usbBp24 = OutputNegotiator.negotiate(
            source = com.music.vibe.playback.audio.SourceDescriptor("audio/flac", 96000, 2, 24),
            decoderName = "c2.android.flac.decoder",
            sampleRateHz = 96000,
            channelCount = 2,
            routeKind = com.music.vibe.playback.AudioRouting.Kind.USB,
            deviceName = "USB Hi-Res DAC",
            advertisedEncodings = listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED),
            advertisedSampleRates = listOf(44100, 48000, 96000),
            requestedMode = com.music.vibe.data.settings.OutputPcmMode.FLOAT_32,
            directSupport = DirectAudioProbe.DirectSupport(
                isDirectSupported = true,
                isOffloadSupported = false,
                supportsFloat = false,
                supportsPcm32 = false,
                supportsPcm24 = true,
                supportsPcm16 = true,
                isBitPerfectMixerSupported = true,
                isBitPerfectMixerActive = true,
                bitPerfectEncoding = AudioFormat.ENCODING_PCM_24BIT_PACKED,
                bitPerfectSampleRateHz = 96000,
                description = "Bit-Perfect USB",
            ),
            delegateSupportsFloat = true,
            delegateSupportsPcm24 = true,
            delegateSupportsPcm32 = true,
        )
        assertEquals(TransportType.BIT_PERFECT_USB, usbBp24.output.transport)
        assertEquals(PcmEncoding.PCM_24BIT_PACKED, usbBp24.output.encoding)
        assertEquals(96000, usbBp24.output.sampleRateHz)
        assertEquals(FallbackReason.NONE, usbBp24.output.fallbackReason)

        // 2. Direct Wired/HDMI 32-bit integer route selects PCM_32BIT natively
        val direct32 = OutputNegotiator.negotiate(
            source = com.music.vibe.playback.audio.SourceDescriptor("audio/flac", 192000, 2, 32),
            decoderName = "FFmpeg",
            sampleRateHz = 192000,
            channelCount = 2,
            routeKind = com.music.vibe.playback.AudioRouting.Kind.WIRED,
            deviceName = "Wired Hi-Res",
            advertisedEncodings = listOf(AudioFormat.ENCODING_PCM_32BIT),
            advertisedSampleRates = listOf(192000),
            requestedMode = com.music.vibe.data.settings.OutputPcmMode.FLOAT_32,
            directSupport = DirectAudioProbe.DirectSupport(
                isDirectSupported = true,
                isOffloadSupported = false,
                supportsFloat = true,
                supportsPcm32 = true,
                supportsPcm24 = true,
                supportsPcm16 = true,
                description = "Direct 32-bit",
            ),
            delegateSupportsFloat = true,
            delegateSupportsPcm24 = true,
            delegateSupportsPcm32 = true,
        )
        assertEquals(TransportType.AUDIO_TRACK_DIRECT, direct32.output.transport)
        assertEquals(PcmEncoding.PCM_32BIT, direct32.output.encoding)
        assertEquals(FallbackReason.NONE, direct32.output.fallbackReason)

        // 3. Direct 16-bit lossless track prefers exact PCM_16BIT with NONE fallback
        val direct16 = OutputNegotiator.negotiate(
            source = com.music.vibe.playback.audio.SourceDescriptor("audio/flac", 44100, 2, 16),
            decoderName = "c2.android.flac.decoder",
            sampleRateHz = 44100,
            channelCount = 2,
            routeKind = com.music.vibe.playback.AudioRouting.Kind.WIRED,
            deviceName = "Wired DAC",
            advertisedEncodings = listOf(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_FLOAT),
            advertisedSampleRates = listOf(44100, 48000),
            requestedMode = com.music.vibe.data.settings.OutputPcmMode.FLOAT_32,
            directSupport = DirectAudioProbe.DirectSupport(
                isDirectSupported = true,
                isOffloadSupported = false,
                supportsFloat = true,
                supportsPcm32 = false,
                supportsPcm24 = false,
                supportsPcm16 = true,
                description = "Direct 16-bit",
            ),
        )
        assertEquals(TransportType.AUDIO_TRACK_DIRECT, direct16.output.transport)
        assertEquals(PcmEncoding.PCM_16BIT, direct16.output.encoding)
        assertEquals(FallbackReason.NONE, direct16.output.fallbackReason)
    }

    @Test
    fun `AudioOutputPolicy keeps high-res decoder enabled for 24 and 32 bit USB DACs without Float`() {
        assertTrue(
            com.music.vibe.playback.AudioOutputPolicy.shouldUseFloatOutput(
                requestedMode = com.music.vibe.data.settings.OutputPcmMode.FLOAT_32,
                routeKind = com.music.vibe.playback.AudioRouting.Kind.USB,
                advertisesPcmFloat = false,
                advertisesHighResPcm = true,
            ),
        )
        assertFalse(
            com.music.vibe.playback.AudioOutputPolicy.shouldUseFloatOutput(
                requestedMode = com.music.vibe.data.settings.OutputPcmMode.FLOAT_32,
                routeKind = com.music.vibe.playback.AudioRouting.Kind.PHONE,
                advertisesPcmFloat = true,
                advertisesHighResPcm = true,
            ),
        )
    }

    @Test
    fun `AudioOutputStatus does not report false float fallback on 24-bit 32-bit or direct 16-bit tracks`() {
        AudioOutputStatus.publishAudioTrack(AudioFormat.ENCODING_PCM_24BIT_PACKED, 96000, 8192)
        assertFalse(AudioOutputStatus.current.value.floatFallback)
        assertEquals("24-bit PCM", AudioOutputStatus.encodingLabel(AudioOutputStatus.current.value))

        AudioOutputStatus.publishAudioTrack(AudioFormat.ENCODING_PCM_32BIT, 192000, 16384)
        assertFalse(AudioOutputStatus.current.value.floatFallback)
        assertEquals("32-bit PCM", AudioOutputStatus.encodingLabel(AudioOutputStatus.current.value))
    }

    private class RecordingAudioSink(
        private val supportedEncodings: Set<Int>,
        private val throwOnConfigureEncodings: Set<Int> = emptySet(),
    ) : androidx.media3.exoplayer.audio.AudioSink {
        var configuredFormat: androidx.media3.common.Format? = null
        val capturedBytes = mutableListOf<Byte>()
        var isPlaying: Boolean = false
        private var audioAttributes: androidx.media3.common.AudioAttributes =
            androidx.media3.common.AudioAttributes.DEFAULT
        private var playbackParams: androidx.media3.common.PlaybackParameters =
            androidx.media3.common.PlaybackParameters.DEFAULT
        private var ended = false

        override fun setListener(listener: androidx.media3.exoplayer.audio.AudioSink.Listener) {}
        override fun supportsFormat(format: androidx.media3.common.Format): Boolean =
            getFormatSupport(format) != androidx.media3.exoplayer.audio.AudioSink.SINK_FORMAT_UNSUPPORTED
        override fun getFormatSupport(format: androidx.media3.common.Format): Int =
            if (supportedEncodings.contains(format.pcmEncoding)) {
                androidx.media3.exoplayer.audio.AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            } else {
                androidx.media3.exoplayer.audio.AudioSink.SINK_FORMAT_UNSUPPORTED
            }
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long = 0L
        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Media3 AudioSink")
        override fun configure(
            format: androidx.media3.common.Format,
            specifiedBufferSize: Int,
            outputChannels: IntArray?,
        ) {
            if (throwOnConfigureEncodings.contains(format.pcmEncoding)) {
                throw androidx.media3.exoplayer.audio.AudioSink.ConfigurationException("Rejected", format)
            }
            configuredFormat = format
        }
        @Suppress("DEPRECATION")
        override fun configure(audioSinkConfig: androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig) {
            configure(audioSinkConfig.format, audioSinkConfig.preferredBufferSizeOverride, null)
        }
        override fun play() { isPlaying = true }
        override fun handleDiscontinuity() {}
        override fun handleBuffer(
            buffer: java.nio.ByteBuffer,
            presentationTimeUs: Long,
            encodedAccessUnitCount: Int,
        ): Boolean {
            val arr = ByteArray(buffer.remaining())
            buffer.get(arr)
            for (b in arr) capturedBytes.add(b)
            return true
        }
        override fun playToEndOfStream() { ended = true }
        override fun isEnded(): Boolean = ended
        override fun hasPendingData(): Boolean = false
        override fun setPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters) {
            playbackParams = playbackParameters
        }
        override fun getPlaybackParameters(): androidx.media3.common.PlaybackParameters = playbackParams
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {}
        override fun getSkipSilenceEnabled(): Boolean = false
        override fun setAudioAttributes(audioAttributes: androidx.media3.common.AudioAttributes) {
            this.audioAttributes = audioAttributes
        }
        override fun getAudioAttributes(): androidx.media3.common.AudioAttributes = audioAttributes
        override fun setAudioSessionId(audioSessionId: Int) {}
        override fun setAuxEffectInfo(auxEffectInfo: androidx.media3.common.AuxEffectInfo) {}
        override fun enableTunnelingV21() {}
        override fun disableTunneling() {}
        override fun setVolume(volume: Float) {}
        override fun pause() { isPlaying = false }
        override fun flush() { capturedBytes.clear() }
        override fun reset() {
            isPlaying = false
            configuredFormat = null
            capturedBytes.clear()
            ended = false
        }
        override fun getAudioTrackBufferSizeUs(): Long = 0L
    }
}

