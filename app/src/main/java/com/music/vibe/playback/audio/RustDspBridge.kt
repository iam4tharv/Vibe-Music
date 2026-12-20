package com.music.vibe.playback.audio

import android.util.Log
import java.nio.ByteBuffer

/**
 * Safe JNI facade to Vibe Music's Rust SIMD audio & signal-processing crate (`vibe_dsp_rs`).
 *
 * When `libvibe_dsp_rs.so` is packaged in `jniLibs`, audio resampling (128-tap/1024-phase NEON
 * Kaiser sinc), the fused 64-bit SVF DSP chain, direct-buffer TPDF-dithered PCM encoding/decoding,
 * FFT track-version cross-correlation, and DSD byte normalization execute natively in Rust.
 *
 * When the `.so` is absent (for example in JVM unit tests or environments without `cargo-ndk`),
 * [isLoaded] is `false` and every caller transparently runs Vibe Music's upgraded high-precision
 * pure-Kotlin fallback without throwing.
 */
object RustDspBridge {
    private const val TAG = "RustDspBridge"

    const val ENC_PCM_16 = 1
    const val ENC_PCM_24_PACKED = 2
    const val ENC_PCM_32 = 3
    const val ENC_PCM_FLOAT = 4

    /** ABI contract version matching `ABI_VERSION` in `native-rust/vibe-dsp/src/lib.rs`. */
    const val EXPECTED_ABI_VERSION = 2

    const val CAP_CORE_AUDIO = 1 shl 0
    const val CAP_EQ_MATH = 1 shl 1
    const val CAP_TAGGERS = 1 shl 2
    const val CAP_LYRICS = 1 shl 3
    const val CAP_MATCHER = 1 shl 4
    const val CAP_PALETTE = 1 shl 5
    const val CAP_ANALYSIS = 1 shl 6

    @Volatile
    var isLoaded: Boolean = false
        private set

    @Volatile
    var capabilities: Int = 0
        private set

    fun isCapable(capabilityBit: Int): Boolean =
        isLoaded && (capabilities and capabilityBit) != 0

    val engineLabel: String
        get() = if (isLoaded) "Rust Native SIMD (vibe_dsp_rs v$EXPECTED_ABI_VERSION)" else "Upgraded 64-bit Kotlin DSP"

    init {
        val loaded = try {
            System.loadLibrary("vibe_dsp_rs")
            val abi = nativeAbiVersion()
            if (abi != EXPECTED_ABI_VERSION) {
                Log.w(
                    TAG,
                    "Native Rust ABI mismatch (found=$abi, expected=$EXPECTED_ABI_VERSION); falling back to Kotlin",
                )
                capabilities = 0
                false
            } else {
                capabilities = nativeCapabilities()
                Log.i(
                    TAG,
                    "Loaded native Rust engine (libvibe_dsp_rs.so, abi=$abi, caps=0x${capabilities.toString(16)})",
                )
                true
            }
        } catch (t: Throwable) {
            Log.i(TAG, "Native Rust audio library not bundled (${t.message}); using upgraded 64-bit Kotlin fallback")
            capabilities = 0
            false
        }
        isLoaded = loaded
    }

    // ── 128-Tap Kaiser Sinc Resampler ────────────────────────────────────────

    fun createResampler(): Long =
        if (isLoaded) runCatching { nativeCreateResampler() }.getOrDefault(0L) else 0L

    fun configureResampler(handle: Long, inRate: Int, outRate: Int, channels: Int) {
        if (isLoaded && handle != 0L) {
            nativeConfigureResampler(handle, inRate, outRate, channels)
        }
    }

    fun processResampler(
        handle: Long,
        input: FloatArray,
        inFrames: Int,
        output: FloatArray,
        maxOutFrames: Int,
    ): Int {
        if (!isLoaded || handle == 0L) return -1
        return nativeProcessResampler(handle, input, inFrames, output, maxOutFrames)
    }

    fun flushResampler(handle: Long) {
        if (isLoaded && handle != 0L) nativeFlushResampler(handle)
    }

    fun destroyResampler(handle: Long) {
        if (isLoaded && handle != 0L) nativeDestroyResampler(handle)
    }

    // ── Fused 64-Bit DSP Chain ───────────────────────────────────────────────

    fun createDspChain(): Long =
        if (isLoaded) runCatching { nativeCreateDspChain() }.getOrDefault(0L) else 0L

    fun configureDspChain(handle: Long, sampleRate: Int, channels: Int) {
        if (isLoaded && handle != 0L) {
            nativeConfigureDspChain(handle, sampleRate, channels)
        }
    }

    fun processDspChain(
        handle: Long,
        samples: FloatArray,
        frames: Int,
        spatialEnabled: Boolean,
        eqGains: FloatArray,
        eqQs: FloatArray,
        eqPreampDb: Float,
        eqBalance: Float,
        lowPassHz: Float,
        highPassHz: Float,
        echoEngaged: Boolean,
        echoDelaySec: Float,
        echoSend: Float,
        echoDry: Float,
        echoGen: Int,
        loudGain: Float,
        loudTrim: Float,
        loudSnap: Boolean,
    ): Boolean {
        if (!isLoaded || handle == 0L) return false
        nativeProcessDspChain(
            handle,
            samples,
            frames,
            spatialEnabled,
            eqGains,
            eqQs,
            eqPreampDb,
            eqBalance,
            lowPassHz,
            highPassHz,
            echoEngaged,
            echoDelaySec,
            echoSend,
            echoDry,
            echoGen,
            loudGain,
            loudTrim,
            loudSnap,
        )
        return true
    }

    fun flushDspChain(handle: Long) {
        if (isLoaded && handle != 0L) nativeFlushDspChain(handle)
    }

    fun destroyDspChain(handle: Long) {
        if (isLoaded && handle != 0L) nativeDestroyDspChain(handle)
    }

    // ── Direct ByteBuffer PCM Codec + TPDF Dither ────────────────────────────

    fun decodePcmDirect(
        inputBuffer: ByteBuffer,
        byteOffset: Int,
        byteLen: Int,
        encoding: PcmEncoding,
        dst: FloatArray,
        totalSamples: Int,
    ): Int {
        if (!isLoaded || !inputBuffer.isDirect) return -1
        return nativeDecodePcmDirect(
            inputBuffer,
            byteOffset,
            byteLen,
            encodingCode(encoding),
            dst,
            totalSamples,
        )
    }

    fun encodePcmDirect(
        src: FloatArray,
        srcOffset: Int,
        totalSamples: Int,
        encoding: PcmEncoding,
        outputBuffer: ByteBuffer,
        byteOffset: Int,
        byteCap: Int,
        ditherEnabled: Boolean,
    ): Int {
        if (!isLoaded || !outputBuffer.isDirect) return -1
        return nativeEncodePcmDirect(
            src,
            srcOffset,
            totalSamples,
            encodingCode(encoding),
            outputBuffer,
            byteOffset,
            byteCap,
            ditherEnabled,
        )
    }

    // ── FFT Audio Aligner ────────────────────────────────────────────────────

    fun computeEnergyEnvelope(
        samples: FloatArray,
        sampleRate: Double,
        hopMs: Double,
        winMs: Double,
    ): FloatArray? {
        if (!isLoaded) return null
        return runCatching {
            nativeComputeEnergyEnvelope(samples, sampleRate, hopMs, winMs)
        }.getOrNull()
    }

    fun crossCorrelate(
        sourceEnv: FloatArray,
        targetEnv: FloatArray,
        hopMs: Double,
        maxLagSec: Double,
    ): DoubleArray? {
        if (!isLoaded) return null
        return runCatching {
            nativeCrossCorrelate(sourceEnv, targetEnv, hopMs, maxLagSec)
        }.getOrNull()?.takeIf { it.size == 4 }
    }

    // ── DSD Byte Normalization ───────────────────────────────────────────────

    fun normalizeDsdBlock(
        srcBytes: ByteArray,
        dstBytes: ByteArray,
        frameCount: Int,
        channels: Int,
        isDsf: Boolean,
        blockBytes: Int,
        lsbFirst: Boolean,
    ): Int {
        if (!isLoaded) return -1
        return nativeNormalizeDsdBlock(
            srcBytes,
            dstBytes,
            frameCount,
            channels,
            isDsf,
            blockBytes,
            lsbFirst,
        )
    }

    fun dstCrc32(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Int? {
        if (!isLoaded) return null
        if (offset < 0 || length < 0 || offset + length > bytes.size) return null
        if (length == 0) return 0
        return runCatching { nativeDstCrc32(bytes, offset, length) }.getOrNull()
    }

    fun downmixPcm16MonoDirect(
        inputBuffer: ByteBuffer,
        byteOffset: Int,
        byteLen: Int,
        channels: Int,
        dst: FloatArray,
        dstOffset: Int,
        maxFrames: Int,
    ): Int {
        if (!isLoaded || !inputBuffer.isDirect) return -1
        return nativeDownmixPcm16MonoDirect(
            inputBuffer,
            byteOffset,
            byteLen,
            channels,
            dst,
            dstOffset,
            maxFrames,
        )
    }

    private fun encodingCode(encoding: PcmEncoding): Int = when (encoding) {
        PcmEncoding.PCM_16BIT -> ENC_PCM_16
        PcmEncoding.PCM_24BIT_PACKED -> ENC_PCM_24_PACKED
        PcmEncoding.PCM_32BIT -> ENC_PCM_32
        PcmEncoding.PCM_FLOAT -> ENC_PCM_FLOAT
    }

    // ── JNI External Declarations ────────────────────────────────────────────

    @JvmStatic private external fun nativeAbiVersion(): Int
    @JvmStatic private external fun nativeCapabilities(): Int

    @JvmStatic private external fun nativeCreateResampler(): Long
    @JvmStatic private external fun nativeConfigureResampler(handle: Long, inRate: Int, outRate: Int, channels: Int)
    @JvmStatic private external fun nativeProcessResampler(
        handle: Long,
        input: FloatArray,
        inFrames: Int,
        output: FloatArray,
        maxOutFrames: Int,
    ): Int
    @JvmStatic private external fun nativeFlushResampler(handle: Long)
    @JvmStatic private external fun nativeDestroyResampler(handle: Long)

    @JvmStatic private external fun nativeCreateDspChain(): Long
    @JvmStatic private external fun nativeConfigureDspChain(handle: Long, sampleRate: Int, channels: Int)
    @JvmStatic private external fun nativeProcessDspChain(
        handle: Long,
        samples: FloatArray,
        frames: Int,
        spatialEnabled: Boolean,
        eqGains: FloatArray,
        eqQs: FloatArray,
        eqPreampDb: Float,
        eqBalance: Float,
        lowPassHz: Float,
        highPassHz: Float,
        echoEngaged: Boolean,
        echoDelaySec: Float,
        echoSend: Float,
        echoDry: Float,
        echoGen: Int,
        loudGain: Float,
        loudTrim: Float,
        loudSnap: Boolean,
    )
    @JvmStatic private external fun nativeFlushDspChain(handle: Long)
    @JvmStatic private external fun nativeDestroyDspChain(handle: Long)

    @JvmStatic private external fun nativeDecodePcmDirect(
        inputBuf: ByteBuffer,
        byteOffset: Int,
        byteLen: Int,
        encoding: Int,
        dst: FloatArray,
        totalSamples: Int,
    ): Int
    @JvmStatic private external fun nativeEncodePcmDirect(
        src: FloatArray,
        srcOffset: Int,
        totalSamples: Int,
        encoding: Int,
        outputBuf: ByteBuffer,
        byteOffset: Int,
        byteCap: Int,
        ditherEnabled: Boolean,
    ): Int

    @JvmStatic private external fun nativeComputeEnergyEnvelope(
        samples: FloatArray,
        sampleRate: Double,
        hopMs: Double,
        winMs: Double,
    ): FloatArray
    @JvmStatic private external fun nativeCrossCorrelate(
        sourceEnv: FloatArray,
        targetEnv: FloatArray,
        hopMs: Double,
        maxLagSec: Double,
    ): DoubleArray

    @JvmStatic private external fun nativeNormalizeDsdBlock(
        srcBytes: ByteArray,
        dstBytes: ByteArray,
        frameCount: Int,
        channels: Int,
        isDsf: Boolean,
        blockBytes: Int,
        lsbFirst: Boolean,
    ): Int

    @JvmStatic private external fun nativeDstCrc32(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ): Int

    @JvmStatic private external fun nativeDownmixPcm16MonoDirect(
        inputBuf: ByteBuffer,
        byteOffset: Int,
        byteLen: Int,
        channels: Int,
        dst: FloatArray,
        dstOffset: Int,
        maxFrames: Int,
    ): Int
}
