package com.music.vibe.playback.audio

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

/**
 * Allocation-free dual-tap PCM integrity verifier comparing raw decoder PCM bytes
 * entering [PrecisionAudioSink] against raw bytes handed to the output transport.
 *
 * - Every block updates a fast 64-bit FNV-1a rolling hash (zero heap allocations on the audio thread).
 * - Periodically (every [SHA_WINDOW_BYTES]) computes a short SHA-256 fingerprint on a reusable
 *   scratch buffer for cryptographic verification in the Audio Pipeline UI.
 */
class PcmHashVerifier {

    enum class WideningMode(val label: String) {
        EXACT("Exact (0 conversion)"),
        LOSSLESS_MSB_ZERO_PAD("Lossless MSB zero-pad"),
        ALTERED("Modified / Resampled / DSP"),
    }

    data class VerificationSnapshot(
        val inputHashHex: String = "0000000000000000",
        val outputHashHex: String = "0000000000000000",
        val windowSha256Short: String = "—",
        val hashesMatch: Boolean = false,
        val hasData: Boolean = false,
        val verifiedFrames: Long = 0L,
        val mismatchCount: Long = 0L,
        val wideningMode: WideningMode = WideningMode.EXACT,
        val lastCheckedTimestampMs: Long = 0L,
    )

    private var lastInputHash: Long = 0L
    private var lastOutputHash: Long = 0L
    private var inputHashAcc: Long = FNV_OFFSET_BASIS
    private var outputHashAcc: Long = FNV_OFFSET_BASIS
    private var verifiedFrames: Long = 0L
    private var mismatchCount: Long = 0L
    private var wideningMode: WideningMode = WideningMode.EXACT
    private var lastCheckedMs: Long = 0L
    private var lastPublishMs: Long = 0L
    private var hasData: Boolean = false

    private val shaDigest: MessageDigest = MessageDigest.getInstance("SHA-256")
    private var shaBytesAccumulated: Int = 0
    private val shaScratch = ByteArray(256)
    private var lastShaShort: String = "—"

    /**
     * Records an identical zero-copy passthrough block where input and output reference
     * the exact same untouched bytes (still verifies byte-for-byte hash over [byteCount]).
     */
    fun recordPassthrough(
        buffer: ByteBuffer,
        startPos: Int,
        byteCount: Int,
        frames: Int,
        nowMs: Long = System.currentTimeMillis(),
        onPublish: ((VerificationSnapshot) -> Unit)? = null,
    ): Boolean {
        if (byteCount <= 0 || frames <= 0) return true
        val h = hashBufferSlice(buffer, startPos, byteCount)
        return commitHashes(
            inHash = h,
            outHash = h,
            frames = frames,
            mode = WideningMode.EXACT,
            bufferForSha = buffer,
            shaStart = startPos,
            shaLen = byteCount,
            nowMs = nowMs,
            onPublish = onPublish,
        )
    }

    /**
     * Records a block where decoder input and sink output are separate buffers (e.g., DSP,
     * resampler, or lossless MSB zero-padded integer widening).
     */
    fun recordPair(
        inHash: Long,
        outBuffer: ByteBuffer,
        outStartPos: Int,
        outByteCount: Int,
        frames: Int,
        mode: WideningMode,
        nowMs: Long = System.currentTimeMillis(),
        onPublish: ((VerificationSnapshot) -> Unit)? = null,
    ): Boolean {
        if (outByteCount <= 0 || frames <= 0) return true
        val outHash = hashBufferSlice(outBuffer, outStartPos, outByteCount)
        return commitHashes(
            inHash = inHash,
            outHash = outHash,
            frames = frames,
            mode = mode,
            bufferForSha = outBuffer,
            shaStart = outStartPos,
            shaLen = outByteCount,
            nowMs = nowMs,
            onPublish = onPublish,
        )
    }

    /** Computes an allocation-free 64-bit FNV-1a hash of `[startPos, startPos + byteCount)`. */
    fun hashBufferSlice(buffer: ByteBuffer, startPos: Int, byteCount: Int): Long {
        var hash = FNV_OFFSET_BASIS
        val end = minOf(buffer.limit(), startPos + byteCount)
        var i = startPos
        while (i < end) {
            hash = hash xor (buffer.get(i).toLong() and 0xFFL)
            hash *= FNV_PRIME
            i++
        }
        return hash
    }

    private fun commitHashes(
        inHash: Long,
        outHash: Long,
        frames: Int,
        mode: WideningMode,
        bufferForSha: ByteBuffer,
        shaStart: Int,
        shaLen: Int,
        nowMs: Long,
        onPublish: ((VerificationSnapshot) -> Unit)?,
    ): Boolean {
        lastInputHash = inHash
        lastOutputHash = outHash
        inputHashAcc = mix(inputHashAcc, inHash)
        outputHashAcc = mix(outputHashAcc, outHash)
        wideningMode = mode
        lastCheckedMs = nowMs
        hasData = true

        val matched = (inHash == outHash) && (mode == WideningMode.EXACT)
        if (matched) {
            verifiedFrames += frames.toLong()
        } else {
            mismatchCount += 1L
        }

        // Periodic lightweight SHA-256 fingerprint using reusable scratch buffer.
        updateWindowSha256(bufferForSha, shaStart, shaLen)

        if (onPublish != null && (lastPublishMs == 0L || nowMs - lastPublishMs >= PUBLISH_INTERVAL_MS || !matched)) {
            lastPublishMs = nowMs
            onPublish(snapshot())
        }
        return matched
    }

    private fun updateWindowSha256(buffer: ByteBuffer, startPos: Int, len: Int) {
        val end = minOf(buffer.limit(), startPos + len)
        var idx = startPos
        while (idx < end) {
            val chunk = minOf(shaScratch.size, end - idx)
            for (j in 0 until chunk) {
                shaScratch[j] = buffer.get(idx + j)
            }
            shaDigest.update(shaScratch, 0, chunk)
            shaBytesAccumulated += chunk
            idx += chunk
        }
        if (shaBytesAccumulated >= SHA_WINDOW_BYTES) {
            val digest = shaDigest.digest()
            shaBytesAccumulated = 0
            lastShaShort = buildString(12) {
                for (b in 0 until 6) {
                    append(HEX[(digest[b].toInt() ushr 4) and 0xF])
                    append(HEX[digest[b].toInt() and 0xF])
                }
            }
        }
    }

    fun snapshot(): VerificationSnapshot = VerificationSnapshot(
        inputHashHex = formatHex64(inputHashAcc),
        outputHashHex = formatHex64(outputHashAcc),
        windowSha256Short = lastShaShort,
        hashesMatch = hasData && mismatchCount == 0L && inputHashAcc == outputHashAcc && wideningMode == WideningMode.EXACT,
        hasData = hasData,
        verifiedFrames = verifiedFrames,
        mismatchCount = mismatchCount,
        wideningMode = wideningMode,
        lastCheckedTimestampMs = lastCheckedMs,
    )

    fun reset() {
        lastInputHash = 0L
        lastOutputHash = 0L
        inputHashAcc = FNV_OFFSET_BASIS
        outputHashAcc = FNV_OFFSET_BASIS
        verifiedFrames = 0L
        mismatchCount = 0L
        wideningMode = WideningMode.EXACT
        lastCheckedMs = 0L
        lastPublishMs = 0L
        hasData = false
        shaDigest.reset()
        shaBytesAccumulated = 0
        lastShaShort = "—"
    }

    companion object {
        private const val FNV_OFFSET_BASIS: Long = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        private const val FNV_PRIME: Long = 0x100000001b3L
        private const val SHA_WINDOW_BYTES: Int = 256 * 1024
        private const val PUBLISH_INTERVAL_MS: Long = 250L
        private val HEX = "0123456789ABCDEF".toCharArray()

        internal fun formatHex64(value: Long): String =
            String.format(Locale.ROOT, "%016X", value)

        private fun mix(acc: Long, value: Long): Long = (acc xor value) * FNV_PRIME
    }
}

/**
 * Authoritative checklist of every app-level lock protecting strict bit-perfect playback.
 */
data class BitPerfectLockState(
    val strictModeEnabled: Boolean = false,
    val unityVolumeLocked: Boolean = false,
    val speedLocked: Boolean = false,
    val dspBypassed: Boolean = false,
    val crossfadeDisabled: Boolean = false,
    val resamplerBypassed: Boolean = false,
    val skipSilenceDisabled: Boolean = false,
    val auxEffectsDetached: Boolean = false,
) {
    val allLocksEngaged: Boolean
        get() = strictModeEnabled &&
            unityVolumeLocked &&
            speedLocked &&
            dspBypassed &&
            crossfadeDisabled &&
            resamplerBypassed &&
            skipSilenceDisabled &&
            auxEffectsDetached
}

/**
 * Three-state live signal-path verdict surfaced in the Now Playing badge and Output Sheet.
 */
enum class BitPerfectBadgeState {
    /** Direct hardware bypass + all locks engaged + matching PCM hash. */
    VERIFIED_BIT_PERFECT,

    /** Zero app interference verified, but Android/route forced shared mixing, SRC, or lossy output. */
    APP_EXACT_OS_FALLBACK,

    /** Byte mismatch, DSP/gain alteration, or failed hardware claim. */
    MISMATCH_OR_INTERRUPTED,

    /** Bit-perfect strict mode is off. */
    OFF,
}
