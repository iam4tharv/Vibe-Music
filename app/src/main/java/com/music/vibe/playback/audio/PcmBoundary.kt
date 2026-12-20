package com.music.vibe.playback.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * High-performance, zero-allocation boundary layer converting raw PCM byte buffers
 * to and from canonical [AudioBlock] Float32 representations.
 *
 * Delegates direct ByteBuffer conversions to the native Rust SIMD codec ([RustDspBridge])
 * when loaded, and falls back transparently to zero-allocation Kotlin loops.
 *
 * Supports optional Triangular-PDF (TPDF) audio dithering when quantizing DSP-processed
 * Float32 samples to 16-bit or 24-bit integer PCM (disabled by default so bit-perfect
 * pass-through stays byte-identical).
 */
object PcmBoundary {

    /** Audio-thread-local XorShift64* PRNG state for zero-allocation TPDF dithering. */
    private val ditherState = ThreadLocal.withInitial { LongArray(1) { 0x9E37_79B9_7F4A_7C15UL.toLong() } }

    /**
     * Returns a zero-mean Triangular-PDF (TPDF) dither sample in `(-1.0f, +1.0f)` (1 LSB peak-to-peak).
     */
    internal fun nextTpdf(): Float {
        val holder = ditherState.get() ?: LongArray(1) { 0x9E37_79B9_7F4A_7C15UL.toLong() }.also {
            ditherState.set(it)
        }
        var s = holder[0]
        // First uniform variate in [0, 1)
        s = s xor (s ushr 12)
        s = s xor (s shl 25)
        s = s xor (s ushr 27)
        val u1 = (((s * 0x2545_F491_4F6C_DD1DL) ushr 40).toInt()) * (1.0f / 16_777_216.0f)
        // Second independent uniform variate in [0, 1)
        s = s xor (s ushr 12)
        s = s xor (s shl 25)
        s = s xor (s ushr 27)
        val u2 = (((s * 0x2545_F491_4F6C_DD1DL) ushr 40).toInt()) * (1.0f / 16_777_216.0f)
        holder[0] = s
        return u1 - u2
    }

    /**
     * Returns `true` when [src] can be transferred to [dst] bit-for-bit without entering
     * `Float32` (either identical encoding byte copy or exact MSB-aligned integer widening).
     */
    fun canTransferIntLossless(src: PcmEncoding, dst: PcmEncoding): Boolean = when {
        src == dst -> true
        src == PcmEncoding.PCM_16BIT && (dst == PcmEncoding.PCM_24BIT_PACKED || dst == PcmEncoding.PCM_32BIT) -> true
        src == PcmEncoding.PCM_24BIT_PACKED && dst == PcmEncoding.PCM_32BIT -> true
        else -> false
    }

    /**
     * Transfers up to [maxFrames] PCM frames directly from [inputBuffer] ([srcEncoding]) to
     * [outputBuffer] ([dstEncoding]) with zero Float32 conversion and zero dithering.
     *
     * - When `srcEncoding == dstEncoding`: copies raw bytes bit-for-bit untouched.
     * - When widening integer bit depth (`16->24`, `16->32`, `24->32`): shifts bits cleanly
     *   in integer domain so every original bit reaches the MSB unchanged with zero LSBs.
     *
     * @return number of frames transferred.
     */
    fun transferDirect(
        inputBuffer: ByteBuffer,
        srcEncoding: PcmEncoding,
        outputBuffer: ByteBuffer,
        dstEncoding: PcmEncoding,
        channelCount: Int,
        maxFrames: Int,
    ): Int {
        require(canTransferIntLossless(srcEncoding, dstEncoding)) {
            "Lossless direct transfer unsupported from $srcEncoding to $dstEncoding"
        }
        val inBytesPerFrame = srcEncoding.bytesPerFrame(channelCount)
        val outBytesPerFrame = dstEncoding.bytesPerFrame(channelCount)
        if (inBytesPerFrame <= 0 || outBytesPerFrame <= 0) return 0

        val availableInFrames = inputBuffer.remaining() / inBytesPerFrame
        val availableOutFrames = outputBuffer.remaining() / outBytesPerFrame
        val framesToWrite = minOf(availableInFrames, availableOutFrames, maxFrames)
        if (framesToWrite <= 0) return 0

        if (srcEncoding == dstEncoding) {
            val bytesToCopy = framesToWrite * inBytesPerFrame
            val slice = inputBuffer.slice()
            slice.limit(bytesToCopy)
            outputBuffer.put(slice)
            inputBuffer.position(inputBuffer.position() + bytesToCopy)
            return framesToWrite
        }

        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val totalSamples = framesToWrite * channelCount
        when {
            srcEncoding == PcmEncoding.PCM_16BIT && dstEncoding == PcmEncoding.PCM_24BIT_PACKED -> {
                for (i in 0 until totalSamples) {
                    val b0 = inputBuffer.get()
                    val b1 = inputBuffer.get()
                    outputBuffer.put(0)
                    outputBuffer.put(b0)
                    outputBuffer.put(b1)
                }
            }
            srcEncoding == PcmEncoding.PCM_16BIT && dstEncoding == PcmEncoding.PCM_32BIT -> {
                for (i in 0 until totalSamples) {
                    val b0 = inputBuffer.get()
                    val b1 = inputBuffer.get()
                    outputBuffer.put(0)
                    outputBuffer.put(0)
                    outputBuffer.put(b0)
                    outputBuffer.put(b1)
                }
            }
            srcEncoding == PcmEncoding.PCM_24BIT_PACKED && dstEncoding == PcmEncoding.PCM_32BIT -> {
                for (i in 0 until totalSamples) {
                    val b0 = inputBuffer.get()
                    val b1 = inputBuffer.get()
                    val b2 = inputBuffer.get()
                    outputBuffer.put(0)
                    outputBuffer.put(b0)
                    outputBuffer.put(b1)
                    outputBuffer.put(b2)
                }
            }
        }
        return framesToWrite
    }

    /**
     * Decodes PCM bytes from [inputBuffer] into [destinationBlock].
     *
     * Incomplete trailing bytes (less than a complete frame) are left unconsumed in
     * [inputBuffer], allowing streaming decoders to prepend them to subsequent reads.
     */
    fun decode(
        inputBuffer: ByteBuffer,
        encoding: PcmEncoding,
        destinationBlock: AudioBlock,
        maxFrames: Int = destinationBlock.capacityFrames,
    ): Int {
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val channelCount = destinationBlock.channelCount
        val bytesPerFrame = encoding.bytesPerFrame(channelCount)
        if (bytesPerFrame <= 0) {
            destinationBlock.reset(0)
            return 0
        }

        val availableFrames = inputBuffer.remaining() / bytesPerFrame
        val framesToRead = minOf(availableFrames, maxFrames, destinationBlock.capacityFrames)
        if (framesToRead <= 0) {
            destinationBlock.reset(0)
            return 0
        }

        val totalSamples = framesToRead * channelCount
        val bytesToConsume = framesToRead * bytesPerFrame

        if (RustDspBridge.isLoaded && inputBuffer.isDirect) {
            val pos = inputBuffer.position()
            val decodedSamples = RustDspBridge.decodePcmDirect(
                inputBuffer = inputBuffer,
                byteOffset = pos,
                byteLen = bytesToConsume,
                encoding = encoding,
                dst = destinationBlock.samples,
                totalSamples = totalSamples,
            )
            if (decodedSamples == totalSamples) {
                inputBuffer.position(pos + bytesToConsume)
                destinationBlock.reset(framesToRead)
                return framesToRead
            }
        }

        var dstIdx = 0
        val dst = destinationBlock.samples
        when (encoding) {
            PcmEncoding.PCM_16BIT -> {
                val inv = 1.0f / 32768.0f
                for (i in 0 until totalSamples) {
                    dst[dstIdx++] = inputBuffer.getShort().toFloat() * inv
                }
            }
            PcmEncoding.PCM_24BIT_PACKED -> {
                val inv = 1.0f / 8388608.0f
                for (i in 0 until totalSamples) {
                    val b0 = inputBuffer.get().toInt() and 0xFF
                    val b1 = inputBuffer.get().toInt() and 0xFF
                    val b2 = inputBuffer.get().toInt() // sign-extended
                    val sample24 = (b2 shl 16) or (b1 shl 8) or b0
                    dst[dstIdx++] = sample24.toFloat() * inv
                }
            }
            PcmEncoding.PCM_32BIT -> {
                val inv = 1.0 / 2147483648.0
                for (i in 0 until totalSamples) {
                    dst[dstIdx++] = (inputBuffer.getInt().toDouble() * inv).toFloat()
                }
            }
            PcmEncoding.PCM_FLOAT -> {
                for (i in 0 until totalSamples) {
                    dst[dstIdx++] = sanitizeFloat(inputBuffer.getFloat())
                }
            }
        }

        destinationBlock.reset(framesToRead)
        return framesToRead
    }

    /**
     * Encodes Float32 samples from [sourceBlock] into [outputBuffer] in the target [encoding].
     *
     * When [dither] is `true` and [encoding] is 16-bit or 24-bit integer PCM, applies
     * Triangular-PDF (TPDF) dithering to eliminate harmonic quantization distortion.
     * Leave [dither] as `false` for untouched bit-perfect pass-through.
     */
    fun encode(
        sourceBlock: AudioBlock,
        encoding: PcmEncoding,
        outputBuffer: ByteBuffer,
        startFrame: Int = 0,
        framesToEncode: Int = sourceBlock.frameCount - startFrame,
        dither: Boolean = false,
    ): Int {
        outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val channelCount = sourceBlock.channelCount
        val bytesPerFrame = encoding.bytesPerFrame(channelCount)
        if (bytesPerFrame <= 0) return 0

        require(startFrame >= 0 && startFrame <= sourceBlock.frameCount) {
            "startFrame ($startFrame) out of bounds for frameCount ${sourceBlock.frameCount}"
        }
        val availableSourceFrames = sourceBlock.frameCount - startFrame
        val requestedFrames = minOf(framesToEncode, availableSourceFrames)
        val availableOutputFrames = outputBuffer.remaining() / bytesPerFrame
        val framesToWrite = minOf(requestedFrames, availableOutputFrames)
        if (framesToWrite <= 0) return 0

        var srcIdx = startFrame * channelCount
        val totalSamples = framesToWrite * channelCount
        val bytesToWrite = framesToWrite * bytesPerFrame

        if (RustDspBridge.isLoaded && outputBuffer.isDirect) {
            val pos = outputBuffer.position()
            val encodedSamples = RustDspBridge.encodePcmDirect(
                src = sourceBlock.samples,
                srcOffset = srcIdx,
                totalSamples = totalSamples,
                encoding = encoding,
                outputBuffer = outputBuffer,
                byteOffset = pos,
                byteCap = bytesToWrite,
                ditherEnabled = dither,
            )
            if (encodedSamples == totalSamples) {
                outputBuffer.position(pos + bytesToWrite)
                return framesToWrite
            }
        }

        val src = sourceBlock.samples
        when (encoding) {
            PcmEncoding.PCM_16BIT -> {
                if (dither) {
                    for (i in 0 until totalSamples) {
                        outputBuffer.putShort(clamp16FromFloatDithered(src[srcIdx++]))
                    }
                } else {
                    for (i in 0 until totalSamples) {
                        outputBuffer.putShort(clamp16FromFloat(src[srcIdx++]))
                    }
                }
            }
            PcmEncoding.PCM_24BIT_PACKED -> {
                if (dither) {
                    for (i in 0 until totalSamples) {
                        val sample24 = clamp24FromFloatDithered(src[srcIdx++])
                        outputBuffer.put((sample24 and 0xFF).toByte())
                        outputBuffer.put(((sample24 ushr 8) and 0xFF).toByte())
                        outputBuffer.put(((sample24 ushr 16) and 0xFF).toByte())
                    }
                } else {
                    for (i in 0 until totalSamples) {
                        val sample24 = clamp24FromFloat(src[srcIdx++])
                        outputBuffer.put((sample24 and 0xFF).toByte())
                        outputBuffer.put(((sample24 ushr 8) and 0xFF).toByte())
                        outputBuffer.put(((sample24 ushr 16) and 0xFF).toByte())
                    }
                }
            }
            PcmEncoding.PCM_32BIT -> {
                for (i in 0 until totalSamples) {
                    outputBuffer.putInt(clamp32FromFloat(src[srcIdx++]))
                }
            }
            PcmEncoding.PCM_FLOAT -> {
                for (i in 0 until totalSamples) {
                    outputBuffer.putFloat(sanitizeFloat(src[srcIdx++]))
                }
            }
        }

        return framesToWrite
    }

    /** Clamps and quantizes a normalized Float32 sample to a signed 16-bit Short. */
    fun clamp16FromFloat(f: Float): Short {
        if (f.isNaN()) return 0
        val scaled = f * 32768.0f
        if (scaled <= -32768.0f) return Short.MIN_VALUE
        if (scaled >= 32767.0f) return Short.MAX_VALUE
        return Math.round(scaled).toShort()
    }

    /** Clamps and quantizes with Triangular-PDF dithering to a signed 16-bit Short. */
    fun clamp16FromFloatDithered(f: Float): Short {
        if (f.isNaN()) return 0
        val scaled = f * 32768.0f + nextTpdf()
        if (scaled <= -32768.0f) return Short.MIN_VALUE
        if (scaled >= 32767.0f) return Short.MAX_VALUE
        return Math.round(scaled).toShort()
    }

    /** Clamps and quantizes a normalized Float32 sample to a signed 24-bit Int (-8388608..8388607). */
    fun clamp24FromFloat(f: Float): Int {
        if (f.isNaN()) return 0
        val scaled = f * 8388608.0f
        if (scaled <= -8388608.0f) return -8388608
        if (scaled >= 8388607.0f) return 8388607
        return Math.round(scaled)
    }

    /** Clamps and quantizes with Triangular-PDF dithering to a signed 24-bit Int. */
    fun clamp24FromFloatDithered(f: Float): Int {
        if (f.isNaN()) return 0
        val scaled = f * 8388608.0f + nextTpdf()
        if (scaled <= -8388608.0f) return -8388608
        if (scaled >= 8388607.0f) return 8388607
        return Math.round(scaled)
    }

    /** Clamps and quantizes a normalized Float32 sample to a signed 32-bit Int. */
    fun clamp32FromFloat(f: Float): Int {
        if (f.isNaN()) return 0
        val scaled = f.toDouble() * 2147483648.0
        if (scaled <= -2147483648.0) return Int.MIN_VALUE
        if (scaled >= 2147483647.0) return Int.MAX_VALUE
        return Math.round(scaled).toInt()
    }

    /** Sanitizes floating point samples, converting NaN to 0.0f and clamping infinities to +/-1.0f. */
    fun sanitizeFloat(f: Float): Float {
        if (f.isNaN()) return 0.0f
        if (f == Float.POSITIVE_INFINITY) return 1.0f
        if (f == Float.NEGATIVE_INFINITY) return -1.0f
        return f
    }
}
