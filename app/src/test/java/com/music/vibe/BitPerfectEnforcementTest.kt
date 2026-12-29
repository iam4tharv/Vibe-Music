package com.music.vibe

import android.media.AudioFormat
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.music.vibe.playback.AudioOutputStatus
import com.music.vibe.playback.AudioRouting
import com.music.vibe.playback.EqualizerProcessor
import com.music.vibe.playback.LoudnessProcessor
import com.music.vibe.playback.TransitionFilterProcessor
import com.music.vibe.playback.audio.BitPerfectBadgeState
import com.music.vibe.playback.audio.BitPerfectLockState
import com.music.vibe.playback.audio.DspChain
import com.music.vibe.playback.audio.FallbackReason
import com.music.vibe.playback.audio.PcmEncoding
import com.music.vibe.playback.audio.PcmHashVerifier
import com.music.vibe.playback.audio.PrecisionAudioSink
import com.music.vibe.playback.audio.TransportType
import com.music.vibe.playback.audio.usb.UacDescriptorParser
import com.music.vibe.playback.manualCurve
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class BitPerfectEnforcementTest {

    @Before
    fun setUp() {
        AudioOutputStatus.reset()
    }

    @After
    fun tearDown() {
        AudioOutputStatus.reset()
    }

    @Test
    fun `strict mode hard locks volume, speed, skip silence, and aux effects`() {
        var lastVolume = -1f
        var lastParams = PlaybackParameters(2f)
        var lastSkipSilence = true
        var lastAux: AuxEffectInfo? = null

        val fakeDelegate = recordingSink(
            onVolume = { lastVolume = it },
            onPlaybackParameters = { lastParams = it },
            onSkipSilence = { lastSkipSilence = it },
            onAuxEffect = { lastAux = it },
        )

        val sink = PrecisionAudioSink(
            delegate = fakeDelegate,
            dspChain = DspChain(),
            enableFloatOutput = true,
            bitPerfectModeProvider = { true },
            isAudible = { true },
        )

        sink.setVolume(0.2f)
        sink.setPlaybackParameters(PlaybackParameters(1.5f, 1.2f))
        sink.setSkipSilenceEnabled(true)
        sink.setAuxEffectInfo(AuxEffectInfo(42, 0.75f))

        assertEquals(1f, lastVolume, 0f)
        assertEquals(PlaybackParameters.DEFAULT, lastParams)
        assertEquals(PlaybackParameters.DEFAULT, sink.playbackParameters)
        assertFalse(lastSkipSilence)
        assertEquals(AuxEffectInfo.NO_AUX_EFFECT_ID, lastAux?.effectId)
        assertEquals(0f, lastAux?.sendLevel ?: -1f, 0f)
    }

    @Test
    fun `strict mode does not silently promote PCM 16-bit to float and reports exact`() {
        val fakeDelegate = recordingSink()
        val sink = PrecisionAudioSink(
            delegate = fakeDelegate,
            dspChain = DspChain(),
            enableFloatOutput = true,
            preferredOutputEncodingProvider = { PcmEncoding.PCM_FLOAT },
            targetSampleRateProvider = { 48_000 },
            bitPerfectModeProvider = { true },
            isAudible = { true },
        )

        val format16 = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(44_100)
            .setChannelCount(2)
            .build()

        sink.configure(format16, 0, null)

        assertEquals(PcmEncoding.PCM_16BIT, sink.inputPcmEncoding)
        assertEquals(PcmEncoding.PCM_16BIT, sink.targetOutputEncoding)
        assertEquals(44_100, AudioOutputStatus.current.value.actualSampleRateHz)
        assertFalse(AudioOutputStatus.current.value.resamplerActive)
        assertTrue(AudioOutputStatus.current.value.outputExact)
    }

    @Test
    fun `hash verifier matches identical buffers, catches 1-LSB flip, gain scale, and computes SHA-256`() {
        val verifier = PcmHashVerifier()
        val buf = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 4096) buf.put(i, ((i * 37) and 0xFF).toByte())
        buf.position(0).limit(4096)

        assertTrue(verifier.recordPassthrough(buf, 0, 4096, frames = 1024, nowMs = 100L))
        var snap = verifier.snapshot()
        assertTrue(snap.hasData)
        assertTrue(snap.hashesMatch)
        assertEquals(1024L, snap.verifiedFrames)
        assertEquals(0L, snap.mismatchCount)

        // Feed > 256 KB so SHA-256 window fingerprint is computed
        val chunk = ByteBuffer.allocateDirect(32 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until chunk.capacity()) chunk.put(i, ((i * 13) and 0xFF).toByte())
        chunk.position(0).limit(chunk.capacity())
        repeat(9) { idx ->
            assertTrue(verifier.recordPassthrough(chunk, 0, chunk.capacity(), frames = 8192, nowMs = 200L + idx))
        }
        snap = verifier.snapshot()
        assertTrue("Expected 12-hex SHA-256 fingerprint, got ${snap.windowSha256Short}", snap.windowSha256Short.length == 12)
        assertTrue(snap.hashesMatch)

        // Flip a single LSB
        val originalInHash = verifier.hashBufferSlice(buf, 0, 4096)
        val mutated = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 4096) mutated.put(i, buf.get(i))
        mutated.put(128, (mutated.get(128).toInt() xor 1).toByte())
        mutated.position(0).limit(4096)

        assertFalse(
            verifier.recordPair(
                inHash = originalInHash,
                outBuffer = mutated,
                outStartPos = 0,
                outByteCount = 4096,
                frames = 1024,
                mode = PcmHashVerifier.WideningMode.EXACT,
                nowMs = 500L,
            ),
        )
        snap = verifier.snapshot()
        assertFalse(snap.hashesMatch)
        assertEquals(1L, snap.mismatchCount)

        // Catch gain scaling (0.9999f)
        val scaledVerifier = PcmHashVerifier()
        val fBuf = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN)
        val sBuf = ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 64) {
            val sample = 0.5f * ((i % 7) - 3) / 3f
            fBuf.putFloat(i * 4, sample)
            sBuf.putFloat(i * 4, sample * 0.9999f)
        }
        fBuf.position(0).limit(256)
        sBuf.position(0).limit(256)
        val inH = scaledVerifier.hashBufferSlice(fBuf, 0, 256)
        assertFalse(
            scaledVerifier.recordPair(
                inHash = inH,
                outBuffer = sBuf,
                outStartPos = 0,
                outByteCount = 256,
                frames = 32,
                mode = PcmHashVerifier.WideningMode.EXACT,
            ),
        )
        assertFalse(scaledVerifier.snapshot().hashesMatch)
    }

    @Test
    fun `computeBadgeState accurately reports OFF, VERIFIED, OS_FALLBACK, and MISMATCH`() {
        val allLocked = BitPerfectLockState(
            strictModeEnabled = true,
            unityVolumeLocked = true,
            speedLocked = true,
            dspBypassed = true,
            crossfadeDisabled = true,
            resamplerBypassed = true,
            skipSilenceDisabled = true,
            auxEffectsDetached = true,
        )
        val verifiedPcm = PcmHashVerifier.VerificationSnapshot(
            hasData = true,
            hashesMatch = true,
            verifiedFrames = 4096L,
            mismatchCount = 0L,
        )
        val mismatchedPcm = verifiedPcm.copy(hashesMatch = false, mismatchCount = 1L)

        // OFF
        assertEquals(
            BitPerfectBadgeState.OFF,
            AudioOutputStatus.computeBadgeState(AudioOutputStatus.Snapshot()),
        )

        // VERIFIED via USB isochronous
        assertEquals(
            BitPerfectBadgeState.VERIFIED_BIT_PERFECT,
            AudioOutputStatus.computeBadgeState(
                AudioOutputStatus.Snapshot(
                    routeKind = AudioRouting.Kind.USB,
                    bitPerfectLocks = allLocked,
                    isIsochronousUsbActive = true,
                    outputExact = true,
                    sourceSampleRateHz = 96_000,
                    actualSampleRateHz = 96_000,
                    pcmVerification = verifiedPcm,
                ),
            ),
        )

        // VERIFIED via Android 14+ Bit-Perfect Mixer
        assertEquals(
            BitPerfectBadgeState.VERIFIED_BIT_PERFECT,
            AudioOutputStatus.computeBadgeState(
                AudioOutputStatus.Snapshot(
                    routeKind = AudioRouting.Kind.USB,
                    bitPerfectLocks = allLocked,
                    bitPerfectMixerActive = true,
                    outputExact = true,
                    sourceSampleRateHz = 44_100,
                    actualSampleRateHz = 44_100,
                    pcmVerification = verifiedPcm,
                ),
            ),
        )

        // VERIFIED via AAudio Exclusive
        assertEquals(
            BitPerfectBadgeState.VERIFIED_BIT_PERFECT,
            AudioOutputStatus.computeBadgeState(
                AudioOutputStatus.Snapshot(
                    transportType = TransportType.AAUDIO_EXCLUSIVE,
                    bitPerfectLocks = allLocked,
                    outputExact = true,
                    sourceSampleRateHz = 48_000,
                    actualSampleRateHz = 48_000,
                    pcmVerification = verifiedPcm,
                ),
            ),
        )

        // OS FALLBACK when shared mixer active
        assertEquals(
            BitPerfectBadgeState.APP_EXACT_OS_FALLBACK,
            AudioOutputStatus.computeBadgeState(
                AudioOutputStatus.Snapshot(
                    transportType = TransportType.AUDIO_TRACK,
                    bitPerfectLocks = allLocked,
                    outputExact = true,
                    pcmVerification = verifiedPcm,
                ),
            ),
        )

        // MISMATCH when PCM hash fails
        assertEquals(
            BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED,
            AudioOutputStatus.computeBadgeState(
                AudioOutputStatus.Snapshot(
                    transportType = TransportType.AAUDIO_EXCLUSIVE,
                    bitPerfectLocks = allLocked,
                    outputExact = true,
                    pcmVerification = mismatchedPcm,
                ),
            ),
        )

        // MISMATCH when a lock drops
        assertEquals(
            BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED,
            AudioOutputStatus.computeBadgeState(
                AudioOutputStatus.Snapshot(
                    transportType = TransportType.AAUDIO_EXCLUSIVE,
                    bitPerfectLocks = allLocked.copy(unityVolumeLocked = false),
                    outputExact = true,
                    pcmVerification = verifiedPcm,
                ),
            ),
        )
    }

    @Test
    fun `UacDescriptorParser parses UAC 1 and UAC 2 descriptors and selects exact subslot width`() {
        // Synthetic UAC 1.0 descriptor with 16-bit (alt 1) and 24-bit (alt 2) stereo endpoints
        val uac1 = byteArrayOf(
            // Audio Control Interface 0
            9, 0x04, 0, 0, 0, 0x01, 0x01, 0x00, 0,
            // Audio Streaming Interface 1, Alt 1 (16-bit, 44.1 / 48 kHz)
            9, 0x04, 1, 1, 1, 0x01, 0x02, 0x00, 0,
            14, 0x24, 0x02, 0x01, 2, 2, 16, 2,
            0x44, 0xAC.toByte(), 0x00, // 44100
            0x80.toByte(), 0xBB.toByte(), 0x00, // 48000
            9, 0x05, 0x01, 0x05, 0xC4.toByte(), 0x00, 0x01, 0, 0,
            // Audio Streaming Interface 1, Alt 2 (24-bit packed, 48 / 96 kHz + feedback EP)
            9, 0x04, 1, 2, 2, 0x01, 0x02, 0x00, 0,
            14, 0x24, 0x02, 0x01, 2, 3, 24, 2,
            0x80.toByte(), 0xBB.toByte(), 0x00, // 48000
            0x00, 0x77, 0x01, // 96000
            9, 0x05, 0x01, 0x05, 0x50, 0x02, 0x01, 0, 0,
            9, 0x05, 0x82.toByte(), 0x11, 0x03, 0x00, 0x01, 0, 0,
        )

        val alts1 = UacDescriptorParser.parse(uac1)
        assertEquals(2, alts1.size)
        val best16 = UacDescriptorParser.selectBestAltSetting(alts1, 44_100, 2, 2)
        assertNotNull(best16)
        assertEquals(1, best16?.altSetting)
        assertEquals(2, best16?.subslotBytes)

        val best24 = UacDescriptorParser.selectBestAltSetting(alts1, 96_000, 2, 3)
        assertNotNull(best24)
        assertEquals(2, best24?.altSetting)
        assertEquals(3, best24?.subslotBytes)
        assertEquals(0x82, best24?.feedbackEndpointAddress)

        // Synthetic UAC 2.0 descriptor with Clock Source ID = 0x10 and 32-bit subslot
        val uac2 = byteArrayOf(
            // Audio Control Interface 0 (proto 0x20)
            9, 0x04, 0, 0, 0, 0x01, 0x01, 0x20, 0,
            // Clock Source descriptor (id = 0x10)
            8, 0x24, 0x0A, 0x10, 0x03, 0x00, 0x00, 0x00,
            // Audio Streaming Interface 1, Alt 1 (proto 0x20)
            9, 0x04, 1, 1, 1, 0x01, 0x02, 0x20, 0,
            // AS_GENERAL (16 bytes, bNrChannels at offset 10 = 2)
            16, 0x24, 0x01, 0x01, 0x00, 0x01, 0x01, 0x00, 0x00, 0x00, 0x02, 0x00, 0x00, 0x00, 0x00, 0x00,
            // Format Type I (subslot=4, bitRes=32)
            6, 0x24, 0x02, 0x01, 4, 32,
            // OUT Isoc Endpoint
            7, 0x05, 0x03, 0x05, 0x00, 0x02, 0x01,
        )

        val alts2 = UacDescriptorParser.parse(uac2)
        assertEquals(1, alts2.size)
        val u2 = alts2.first()
        assertEquals(2, u2.uacVersion)
        assertEquals(0x10, u2.clockSourceId)
        assertEquals(2, u2.channels)
        assertEquals(4, u2.subslotBytes)
        assertEquals(32, u2.bitResolution)
        assertEquals(0x03, u2.outEndpointAddress)
    }

    @Test
    fun `TransitionFilterProcessor bypassImmediately opens filters unlike setCutoffs 0f 0f`() {
        val filter = TransitionFilterProcessor()
        filter.configure(48_000, 2)

        // Old buggy call clamps low-pass down to MIN_HZ (10 Hz) and keeps isFiltering true.
        filter.setCutoffs(0f, 0f)
        assertTrue(filter.isFiltering)

        // New bypassImmediately() fully opens both filters and clears state.
        filter.bypassImmediately()
        assertFalse(filter.isFiltering)
    }

    @Test
    fun `EqualizerProcessor bypassImmediately disables EQ without gliding`() {
        val eq = EqualizerProcessor()
        eq.configure(48_000, 2)
        val boostCurve = manualCurve(listOf(6f, 0f, 0f, 0f, 0f, 0f, 0f))
        eq.setTuning(enabled = true, curve = boostCurve, balance = 0.25f)
        assertTrue(eq.isEnabled)

        eq.bypassImmediately()
        assertFalse(eq.isEnabled)
    }

    @Test
    fun `LoudnessProcessor bypassImmediately restores unity gain and inactive state`() {
        val loudness = LoudnessProcessor()
        loudness.configure(48_000, 2)
        loudness.setBlendTrim(0.5f)
        assertTrue(loudness.isActive)

        loudness.bypassImmediately()
        assertFalse(loudness.isActive)
    }

    @Test
    fun `publishBitPerfectMixerActive promotes badge to VERIFIED and clears fallback`() {
        val allLocked = BitPerfectLockState(
            strictModeEnabled = true,
            unityVolumeLocked = true,
            speedLocked = true,
            dspBypassed = true,
            crossfadeDisabled = true,
            resamplerBypassed = true,
            skipSilenceDisabled = true,
            auxEffectsDetached = true,
        )
        AudioOutputStatus.publishBitPerfectLocks(allLocked)
        AudioOutputStatus.publishBitPerfectMixerRevoked("temporarily declined")
        assertFalse(AudioOutputStatus.current.value.bitPerfectMixerActive)

        AudioOutputStatus.publishBitPerfectMixerActive(true)
        val snap = AudioOutputStatus.current.value
        assertTrue(snap.bitPerfectMixerActive)
        assertEquals(FallbackReason.NONE, snap.fallbackReason)
        assertEquals(null, snap.fallbackDetail)

        // Once PCM hash verification confirms exact samples and output is exact, badge promotes to VERIFIED.
        AudioOutputStatus.publishOutputExactness(exact = true, detail = "PCM 16-bit (Bit-Identical)")
        AudioOutputStatus.publishPcmVerification(
            PcmHashVerifier.VerificationSnapshot(
                hasData = true,
                hashesMatch = true,
                verifiedFrames = 2048L,
                mismatchCount = 0L,
            ),
        )
        assertEquals(BitPerfectBadgeState.VERIFIED_BIT_PERFECT, AudioOutputStatus.current.value.badgeState)
    }

    @Test
    fun `PrecisionAudioSink applies strict hardware locks once instead of every handleBuffer`() {
        var volumeCalls = 0
        var speedCalls = 0
        val fakeDelegate = recordingSink(
            onVolume = { volumeCalls++ },
            onPlaybackParameters = { speedCalls++ },
        )
        val sink = PrecisionAudioSink(
            delegate = fakeDelegate,
            dspChain = DspChain(),
            enableFloatOutput = true,
            bitPerfectModeProvider = { true },
            isAudible = { true },
        )

        val format16 = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(44_100)
            .setChannelCount(2)
            .build()

        sink.configure(format16, 0, null)
        val volumeCallsAfterConfigure = volumeCalls
        val speedCallsAfterConfigure = speedCalls
        assertEquals(1, volumeCallsAfterConfigure)
        assertEquals(1, speedCallsAfterConfigure)

        val buf = ByteBuffer.allocateDirect(1024).order(ByteOrder.LITTLE_ENDIAN)
        repeat(10) { idx ->
            buf.position(0).limit(1024)
            sink.handleBuffer(buf, idx * 5_805L, 1)
        }

        assertEquals(volumeCallsAfterConfigure, volumeCalls)
        assertEquals(speedCallsAfterConfigure, speedCalls)
    }

    private fun recordingSink(
        onVolume: (Float) -> Unit = {},
        onPlaybackParameters: (PlaybackParameters) -> Unit = {},
        onSkipSilence: (Boolean) -> Unit = {},
        onAuxEffect: (AuxEffectInfo) -> Unit = {},
    ): AudioSink = Proxy.newProxyInstance(
        AudioSink::class.java.classLoader,
        arrayOf(AudioSink::class.java),
    ) { _, method, args ->
        when (method.name) {
            "setVolume" -> {
                onVolume(args[0] as Float)
                Unit
            }
            "setPlaybackParameters" -> {
                onPlaybackParameters(args[0] as PlaybackParameters)
                Unit
            }
            "getPlaybackParameters" -> PlaybackParameters.DEFAULT
            "setSkipSilenceEnabled" -> {
                onSkipSilence(args[0] as Boolean)
                Unit
            }
            "setAuxEffectInfo" -> {
                onAuxEffect(args[0] as AuxEffectInfo)
                Unit
            }
            "supportsFormat" -> true
            "getFormatSupport" -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            "handleBuffer" -> true
            "hasPendingData" -> false
            "isEnded" -> false
            "getCurrentPositionUs" -> 0L
            "getAudioTrackBufferSizeUs" -> C.TIME_UNSET
            "getAudioCapabilities" -> null
            "getFormatOffloadSupport" -> androidx.media3.exoplayer.audio.AudioOffloadSupport.DEFAULT_UNSUPPORTED
            "toString" -> "FakeAudioSink"
            "hashCode" -> 0
            "equals" -> false
            else -> {
                val rt = method.returnType
                when {
                    rt == Boolean::class.javaPrimitiveType -> false
                    rt == Int::class.javaPrimitiveType -> 0
                    rt == Long::class.javaPrimitiveType -> 0L
                    rt == Float::class.javaPrimitiveType -> 0f
                    rt == Double::class.javaPrimitiveType -> 0.0
                    else -> Unit
                }
            }
        }
    } as AudioSink
}
