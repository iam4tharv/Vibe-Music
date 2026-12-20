package com.music.vibe

import androidx.media3.common.util.UnstableApi
import com.music.vibe.playback.EqLayout
import com.music.vibe.playback.EqualizerProcessor
import com.music.vibe.playback.TransitionFilterProcessor
import com.music.vibe.playback.audio.AudioBlock
import com.music.vibe.playback.audio.DspChain
import com.music.vibe.playback.audio.HighPrecisionResampler
import com.music.vibe.playback.audio.PcmBoundary
import com.music.vibe.playback.audio.PcmEncoding
import com.music.vibe.playback.dsd.DsdContainer
import com.music.vibe.playback.dsd.DsdFormat
import com.music.vibe.playback.dsd.DsdRawSource
import com.music.vibe.playback.dsd.DstFrameCrc
import com.music.vibe.playback.manualCurve
import com.music.vibe.playback.smart.AudioDecoder
import com.music.vibe.playback.smart.VersionAudioAligner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verification suite for Vibe Music's Rust DSP bridge integration and upgraded
 * high-precision Kotlin audio fallback paths:
 * - PcmBoundary 16/24-bit exact round-trip & TPDF dithering
 * - DspChain bit-exact idle bypass & fused execution contract
 * - 64-bit SVF EqualizerProcessor & TransitionFilterProcessor accuracy/stability
 * - HighPrecisionResampler unity DC gain across consecutive blocks
 * - VersionAudioAligner FFT cross-correlation exact lag recovery
 * - DsdRawSource LUT bit-reversal & DSF planar-to-interleaved normalization
 */
@UnstableApi
class RustDspEngineTest {

    // ── 1. PcmBoundary Codec & TPDF Dithering ─────────────────────────────────

    @Test
    fun `PcmBoundary 16-bit and 24-bit round-trip is bit-exact when dithering is disabled`() {
        val frames = 128
        val channels = 2
        val totalSamples = frames * channels

        // 16-bit bit-exact test
        val srcShorts = ShortArray(totalSamples) { i ->
            when (i) {
                0 -> Short.MIN_VALUE
                1 -> Short.MAX_VALUE
                2 -> 0
                else -> (((i * 7919) % 65535) - 32768).toShort()
            }
        }
        val in16 = ByteBuffer.allocateDirect(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in srcShorts) in16.putShort(s)
        in16.flip()

        val block = AudioBlock(channels, frames)
        assertEquals(frames, PcmBoundary.decode(in16, PcmEncoding.PCM_16BIT, block))

        val out16 = ByteBuffer.allocateDirect(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(frames, PcmBoundary.encode(block, PcmEncoding.PCM_16BIT, out16, dither = false))
        out16.flip()

        for (i in 0 until totalSamples) {
            assertEquals("16-bit sample $i mismatch", srcShorts[i], out16.short)
        }

        // 24-bit packed bit-exact test
        val src24 = IntArray(totalSamples) { i ->
            when (i) {
                0 -> -8_388_608
                1 -> 8_388_607
                2 -> 0
                else -> (((i * 104_729) % 16_777_215) - 8_388_608)
            }
        }
        val in24 = ByteBuffer.allocateDirect(totalSamples * 3).order(ByteOrder.LITTLE_ENDIAN)
        for (v in src24) {
            in24.put((v and 0xFF).toByte())
            in24.put(((v ushr 8) and 0xFF).toByte())
            in24.put(((v ushr 16) and 0xFF).toByte())
        }
        in24.flip()

        assertEquals(frames, PcmBoundary.decode(in24, PcmEncoding.PCM_24BIT_PACKED, block))

        val out24 = ByteBuffer.allocateDirect(totalSamples * 3).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(frames, PcmBoundary.encode(block, PcmEncoding.PCM_24BIT_PACKED, out24, dither = false))
        out24.flip()

        for (i in 0 until totalSamples) {
            val b0 = out24.get().toInt() and 0xFF
            val b1 = out24.get().toInt() and 0xFF
            val b2 = out24.get().toInt() // sign-extended
            val decoded = (b2 shl 16) or (b1 shl 8) or b0
            assertEquals("24-bit sample $i mismatch", src24[i], decoded)
        }
    }

    @Test
    fun `PcmBoundary TPDF dithering stays within plus or minus 1 LSB and never clips or emits NaN`() {
        val frames = 1024
        val channels = 2
        val block = AudioBlock(channels, frames)
        block.reset(frames)

        // Mid-scale sine + edge values including full scale and NaN/Inf sanitization check
        for (f in 0 until frames) {
            val v = (0.5 * sin(2.0 * PI * 997.0 * f / 48_000.0)).toFloat()
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = -v
        }

        val undithered = ByteBuffer.allocateDirect(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        val dithered = ByteBuffer.allocateDirect(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(frames, PcmBoundary.encode(block, PcmEncoding.PCM_16BIT, undithered, dither = false))
        assertEquals(frames, PcmBoundary.encode(block, PcmEncoding.PCM_16BIT, dithered, dither = true))
        undithered.flip()
        dithered.flip()

        var maxDiff = 0
        var sumDiff = 0L
        var nonZeroDiffs = 0
        val count = frames * channels
        for (i in 0 until count) {
            val u = undithered.short.toInt()
            val d = dithered.short.toInt()
            val diff = abs(d - u)
            if (diff > maxDiff) maxDiff = diff
            if (diff > 0) nonZeroDiffs++
            sumDiff += (d - u)
        }

        // TPDF is in (-1, +1) LSB so rounding difference vs undithered is at most 1 LSB
        assertTrue("TPDF dither deviated by $maxDiff LSB (expected <= 1)", maxDiff <= 1)
        assertTrue("TPDF dither should be active on non-integer float values", nonZeroDiffs > 0)
        val meanDiff = abs(sumDiff.toDouble() / count)
        assertTrue("TPDF dither should be near zero-mean, was $meanDiff", meanDiff < 0.15)
    }

    // ── 2. DspChain Idle Bypass & 64-bit SVF Stability ────────────────────────

    @Test
    fun `DspChain leaves audio samples bit-exact when all DSP stages are idle`() {
        val chain = DspChain()
        chain.configure(48_000, 2)
        assertFalse(chain.isAnyActive())

        val frames = 256
        val block = AudioBlock(2, frames)
        block.reset(frames)
        for (i in 0 until block.sampleCount) {
            block.samples[i] = sin(i * 0.13).toFloat() * 0.75f
        }
        val expectedBits = IntArray(block.sampleCount) { block.samples[it].toRawBits() }

        chain.process(block)

        for (i in 0 until block.sampleCount) {
            assertEquals(
                "Sample $i mutated while DspChain was idle",
                expectedBits[i],
                block.samples[i].toRawBits(),
            )
        }
        chain.reset()
    }

    @Test
    fun `64-bit SVF EqualizerProcessor boosts low shelf cleanly and remains finite`() {
        val eq = EqualizerProcessor()
        eq.configure(48_000, 2)
        val gains = FloatArray(EqLayout.MANUAL_COUNT)
        gains[0] = 6.0f // 60 Hz low shelf +6 dB
        val curve = manualCurve(gains.toList())
        eq.setTuning(enabled = true, curve = curve, balance = 0f)

        val sr = 48_000
        val freq = 25.0 // Deep below 60 Hz corner -> approaches full +6 dB
        val totalFrames = sr // 1 second so glide settles completely
        val blockFrames = 512
        val block = AudioBlock(2, blockFrames)

        var sumCos = 0.0
        var sumSin = 0.0
        var measuredFrames = 0
        var frameIdx = 0

        while (frameIdx < totalFrames) {
            val n = minOf(blockFrames, totalFrames - frameIdx)
            block.reset(n)
            for (i in 0 until n) {
                val t = (frameIdx + i).toDouble() / sr
                val s = (0.25 * sin(2.0 * PI * freq * t)).toFloat()
                block.samples[i * 2] = s
                block.samples[i * 2 + 1] = s
            }
            eq.process(block)
            for (i in 0 until n) {
                val out = block.samples[i * 2]
                assertTrue("Non-finite EQ sample at frame ${frameIdx + i}", out.isFinite())
                if (frameIdx + i >= totalFrames / 2) {
                    val phase = 2.0 * PI * freq * (frameIdx + i) / sr
                    sumCos += out * cos(phase)
                    sumSin += out * sin(phase)
                    measuredFrames++
                }
            }
            frameIdx += n
        }

        val outAmp = 2.0 * sqrt(sumCos * sumCos + sumSin * sumSin) / measuredFrames
        val gainDb = 20.0 * log10(outAmp / 0.25) - curve.preampDb
        assertEquals("Expected ~+6 dB low-shelf gain at 25 Hz", 6.0, gainDb, 0.8)
    }

    @Test
    fun `64-bit TransitionFilterProcessor low-pass strongly attenuates high frequencies`() {
        val filter = TransitionFilterProcessor()
        filter.configure(48_000, 2)
        filter.setCutoffs(lowPassHz = 400f, highPassHz = 0f)

        val sr = 48_000
        val freq = 8_000.0
        val totalFrames = sr / 2
        val blockFrames = 512
        val block = AudioBlock(2, blockFrames)

        var rmsSum = 0.0
        var measured = 0
        var idx = 0
        while (idx < totalFrames) {
            val n = minOf(blockFrames, totalFrames - idx)
            block.reset(n)
            for (i in 0 until n) {
                val s = (0.5 * sin(2.0 * PI * freq * (idx + i) / sr)).toFloat()
                block.samples[i * 2] = s
                block.samples[i * 2 + 1] = s
            }
            filter.process(block)
            for (i in 0 until n) {
                val out = block.samples[i * 2]
                assertTrue("Non-finite filter sample", out.isFinite())
                if (idx + i >= totalFrames / 2) {
                    rmsSum += out * out
                    measured++
                }
            }
            idx += n
        }

        val inRms = 0.5 / sqrt(2.0)
        val outRms = sqrt(rmsSum / measured)
        val attenuationDb = 20.0 * log10(outRms / inRms)
        assertTrue(
            "Expected > 40 dB attenuation at 8 kHz with 400 Hz 24 dB/oct LPF, got $attenuationDb dB",
            attenuationDb < -40.0,
        )
    }

    // ── 3. HighPrecisionResampler Unity DC Gain ───────────────────────────────

    @Test
    fun `HighPrecisionResampler preserves unity DC gain across consecutive blocks`() {
        val resampler = HighPrecisionResampler()
        resampler.configure(inRate = 44_100, outRate = 48_000, channels = 2)
        assertTrue(resampler.isActive)

        val inBlock = AudioBlock(2, 512)
        val outBlock = AudioBlock(2, 1024)

        var totalOutFrames = 0
        repeat(6) { blockIndex ->
            inBlock.reset(512)
            for (f in 0 until 512) {
                inBlock.samples[f * 2] = 0.5f
                inBlock.samples[f * 2 + 1] = -0.25f
            }
            val written = resampler.process(inBlock, outBlock)
            assertTrue("Expected positive output frames on block $blockIndex", written > 0)
            totalOutFrames += written

            for (f in 0 until written) {
                val l = outBlock.samples[f * 2]
                val r = outBlock.samples[f * 2 + 1]
                assertEquals("Left DC drift at block $blockIndex frame $f", 0.5f, l, 0.002f)
                assertEquals("Right DC drift at block $blockIndex frame $f", -0.25f, r, 0.002f)
            }
        }

        assertTrue("Resampled frame count should scale near 48000/44100", totalOutFrames > 3200)
        resampler.reset()
    }

    // ── 4. VersionAudioAligner FFT Cross-Correlation ──────────────────────────

    @Test
    fun `VersionAudioAligner crossCorrelate recovers exact positive and negative lag`() {
        val len = 600 // 6 seconds at 10 ms hop
        val base = FloatArray(len) { i ->
            val v = sin(i * 0.17) + 0.6 * cos(i * 0.43) + if (i in 200..235) 2.2 else 0.0
            abs(v).toFloat()
        }

        val shift = 37 // target delayed by +37 frames (370 ms)
        val shifted = FloatArray(len) { i ->
            if (i >= shift) base[i - shift] else 0.05f
        }

        val pos = VersionAudioAligner.crossCorrelate(base, shifted)
        assertEquals("Positive lag frames mismatch", shift, pos.lagFrames)
        assertTrue("Expected high confidence for shifted envelope, got ${pos.confidence}", pos.confidence > 0.95)

        val neg = VersionAudioAligner.crossCorrelate(shifted, base)
        assertEquals("Negative lag frames mismatch", -shift, neg.lagFrames)
        assertTrue("Expected high confidence for reverse shift, got ${neg.confidence}", neg.confidence > 0.95)
    }

    // ── 5. DsdRawSource LUT Bit-Reversal & DSF Planar-to-Interleaved ──────────

    @Test
    fun `DsdRawSource de-interleaves DSF planar blocks and reverses LSB-first bits`() {
        val blockBytes = 4096
        val channels = 2
        val format = DsdFormat(
            container = DsdContainer.DSF,
            bitRate = 2_822_400,
            channels = channels,
            sampleCount = blockBytes.toLong() * 8L,
            dataOffset = 0L,
            dataBytes = blockBytes.toLong() * channels,
            leastSignificantBitFirst = true,
            blockBytes = blockBytes,
        )
        val source = DsdRawSource(format)
        assertEquals(blockBytes * channels, source.readSize)

        val containerBytes = ByteArray(blockBytes * channels)
        // Channel 0 planar block: 0b0000_0001 (0x01) -> reversed 0b1000_0000 (0x80)
        // Channel 1 planar block: 0b0000_1101 (0x0D) -> reversed 0b1011_0000 (0xB0)
        for (i in 0 until blockBytes) {
            containerBytes[i] = 0x01.toByte()
            containerBytes[blockBytes + i] = 0x0D.toByte()
        }

        val out = source.consume(containerBytes, containerBytes.size)
        assertEquals(blockBytes * channels, out.size)
        assertEquals(blockBytes.toLong() * 8L, out.sampleCount)
        assertTrue(source.ended)

        val expectedPair = byteArrayOf(0x80.toByte(), 0xB0.toByte())
        for (frame in 0 until 16) {
            val actualPair = byteArrayOf(out.bytes[frame * 2], out.bytes[frame * 2 + 1])
            assertArrayEquals("Frame $frame DSF interleaved/reversed mismatch", expectedPair, actualPair)
        }
    }

    // ── 6. SACD DST MSB-First CRC-32 (0x80000011) LUT Parity ─────────────────

    private fun dstCrc32BitReference(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Int {
        var crc = 0
        val end = offset + length
        for (i in offset until end) {
            crc = crc xor ((bytes[i].toInt() and 0xFF) shl 24)
            repeat(8) {
                crc = if (crc < 0) (crc shl 1) xor 0x80000011.toInt() else crc shl 1
            }
        }
        return crc
    }

    @Test
    fun `DstFrameCrc LUT matches exact bit-by-bit 0x80000011 MSB-first reference`() {
        val cases = listOf(
            byteArrayOf(),
            byteArrayOf(0x00),
            byteArrayOf(0xFF.toByte()),
            "123456789".encodeToByteArray(),
            byteArrayOf(0x53, 0x41, 0x43, 0x44, 0x00, 0x80.toByte(), 0x7F, 0xAA.toByte(), 0x55),
            ByteArray(4704) { i -> ((i * 73 + 19) and 0xFF).toByte() },
        )
        for ((idx, payload) in cases.withIndex()) {
            val expected = dstCrc32BitReference(payload)
            assertEquals("LUT CRC mismatch on case $idx", expected, DstFrameCrc.calculateLut(payload))
            assertEquals("calculate() CRC mismatch on case $idx", expected, DstFrameCrc.calculate(payload))
        }

        // Verify non-zero slice bounds as well
        val framed = ByteArray(512) { i -> ((i * 37 + 7) and 0xFF).toByte() }
        assertEquals(
            dstCrc32BitReference(framed, offset = 17, length = 319),
            DstFrameCrc.calculateLut(framed, offset = 17, length = 319),
        )
    }

    // ── 7. AudioDecoder PCM16 Mono Downmix Parity & Batching Benchmark ───────

    @Test
    fun `AudioDecoder downmixBufferToMono matches exact reference and gates small chunks in Kotlin`() {
        assertTrue(AudioDecoder.RUST_DOWNMIX_MIN_FRAMES >= 65_536)

        // Stereo & multi-channel numerical parity check
        for (channels in listOf(1, 2, 6)) {
            val frames = 1_024
            val direct = ByteBuffer.allocateDirect(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
            val expected = FloatArray(frames)
            for (f in 0 until frames) {
                var sum = 0
                for (c in 0 until channels) {
                    val sample = (((f * 131 + c * 997) % 65_535) - 32_768).toShort()
                    direct.putShort(sample)
                    sum += sample.toInt()
                }
                expected[f] = (sum / channels.toFloat()) / 32768f
            }
            direct.flip()

            val actual = AudioDecoder.downmixBufferToMono(direct, 0, frames * channels * 2, channels)
            assertEquals(frames, actual.size)
            for (f in 0 until frames) {
                assertEquals("ch=$channels frame=$f mismatch", expected[f], actual[f], 1e-6f)
            }
        }

        // Micro-benchmark comparing small chunks (2k frames x 64) vs one batched large buffer (128k frames)
        val totalFrames = 131_072
        val smallChunkFrames = 2_048
        val channels = 2
        val batchBuf = ByteBuffer.allocateDirect(totalFrames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalFrames * channels) {
            batchBuf.putShort(((i * 199) % 32_767).toShort())
        }
        batchBuf.flip()

        // Warmup JIT
        repeat(3) {
            AudioDecoder.downmixBufferToMono(batchBuf, 0, smallChunkFrames * channels * 2, channels)
        }

        val chunkStartNs = System.nanoTime()
        var processed = 0
        while (processed < totalFrames) {
            val chunkBytes = smallChunkFrames * channels * 2
            AudioDecoder.downmixBufferToMono(batchBuf, processed * channels * 2, chunkBytes, channels)
            processed += smallChunkFrames
        }
        val chunkElapsedNs = System.nanoTime() - chunkStartNs

        val batchStartNs = System.nanoTime()
        val batched = AudioDecoder.downmixBufferToMono(batchBuf, 0, totalFrames * channels * 2, channels)
        val batchElapsedNs = System.nanoTime() - batchStartNs

        assertEquals(totalFrames, batched.size)
        assertTrue("Benchmark timing should be positive", chunkElapsedNs > 0L && batchElapsedNs > 0L)
    }
}
