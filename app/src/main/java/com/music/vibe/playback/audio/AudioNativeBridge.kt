package com.music.vibe.playback.audio

import android.content.Context
import android.media.AudioManager
import android.util.Log
import java.nio.ByteBuffer

/**
 * Kotlin JNI Bridge to the native C++ AAudio implementation (`vibe_aaudio`).
 *
 * Supports both Float32 and exact integer linear PCM (`PCM_I16`, `PCM_I24_PACKED`, `PCM_I32`)
 * with optional strict `AAUDIO_SHARING_MODE_EXCLUSIVE` enforcement to bypass AudioFlinger.
 */
object AudioNativeBridge {

    private const val TAG = "AudioNativeBridge"

    const val FORMAT_PCM_I16 = 0
    const val FORMAT_PCM_I24_PACKED = 1
    const val FORMAT_PCM_I32 = 2
    const val FORMAT_PCM_FLOAT = 3

    var isLoaded: Boolean = false
        private set

    var isInitialized: Boolean = false
        private set

    var hardwareSampleRate: Int = 48000
        private set

    var hardwareFramesPerBurst: Int = 256
        private set

    init {
        try {
            System.loadLibrary("vibe_aaudio")
            isLoaded = true
            Log.i(TAG, "vibe_aaudio native library loaded successfully")
        } catch (t: Throwable) {
            Log.w(TAG, "vibe_aaudio native library could not be loaded: ${t.message}")
            isLoaded = false
        }
    }

    fun formatCodeFor(encoding: PcmEncoding): Int = when (encoding) {
        PcmEncoding.PCM_16BIT -> FORMAT_PCM_I16
        PcmEncoding.PCM_24BIT_PACKED -> FORMAT_PCM_I24_PACKED
        PcmEncoding.PCM_32BIT -> FORMAT_PCM_I32
        PcmEncoding.PCM_FLOAT -> FORMAT_PCM_FLOAT
    }

    fun queryHardwareParams(context: Context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val rateStr = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
        val burstStr = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
        hardwareSampleRate = rateStr?.toIntOrNull() ?: 48000
        hardwareFramesPerBurst = burstStr?.toIntOrNull() ?: 256
        Log.i(TAG, "Queried AudioManager: hardwareSampleRate=$hardwareSampleRate Hz, burst=$hardwareFramesPerBurst")
    }

    @Synchronized
    fun initStream(
        sampleRate: Int = hardwareSampleRate,
        channelCount: Int = 2,
        framesPerBurst: Int = hardwareFramesPerBurst,
    ): Boolean = initPcmStream(
        sampleRate = sampleRate,
        channelCount = channelCount,
        framesPerBurst = framesPerBurst,
        encoding = PcmEncoding.PCM_FLOAT,
        requireExclusive = false,
    )

    @Synchronized
    fun initPcmStream(
        sampleRate: Int,
        channelCount: Int,
        framesPerBurst: Int = hardwareFramesPerBurst,
        encoding: PcmEncoding,
        requireExclusive: Boolean,
    ): Boolean {
        if (!isLoaded) return false
        val targetRate = if (sampleRate > 0) sampleRate else hardwareSampleRate
        val targetBurst = if (framesPerBurst > 0) framesPerBurst else hardwareFramesPerBurst
        val formatCode = formatCodeFor(encoding)

        val success = try {
            nativeInitPcm(targetRate, channelCount, targetBurst, formatCode, requireExclusive)
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "libvibe_aaudio.so missing nativeInitPcm (rebuild native libs with NDK): ${e.message}")
            false
        }
        isInitialized = success
        if (success) {
            val mode = if (isExclusive()) "EXCLUSIVE (MMAP Bypass)" else "SHARED"
            Log.i(
                TAG,
                "AAudio stream initialized at ${getSampleRate()} Hz, fmt=${getFormatCode()}, " +
                    "burst=${getFramesPerBurst()}, mode=$mode",
            )
        } else {
            Log.w(
                TAG,
                "AAudio stream init failed at $targetRate Hz fmt=$encoding requireExclusive=$requireExclusive",
            )
        }
        return success
    }

    @Synchronized
    fun start(): Boolean = isLoaded && isInitialized && nativeStart()

    @Synchronized
    fun pause(): Boolean = isLoaded && isInitialized && nativePause()

    @Synchronized
    fun flush(): Boolean = isLoaded && isInitialized && nativeFlush()

    @Synchronized
    fun stop(): Boolean = isLoaded && isInitialized && nativeStop()

    @Synchronized
    fun close() {
        if (isLoaded) nativeClose()
        isInitialized = false
    }

    fun write(data: FloatArray, offset: Int, numFrames: Int, timeoutNs: Long = 100_000_000L): Int {
        if (!isLoaded || !isInitialized || numFrames <= 0) return 0
        return nativeWrite(data, offset, numFrames, timeoutNs)
    }

    fun writeDirectBuffer(
        directBuffer: ByteBuffer,
        numFrames: Int,
        timeoutNs: Long = 100_000_000L,
    ): Int {
        if (!isLoaded || !isInitialized || !directBuffer.isDirect || numFrames <= 0) return 0
        return try {
            nativeWriteDirectBuffer(directBuffer, directBuffer.position(), numFrames, timeoutNs)
        } catch (_: UnsatisfiedLinkError) {
            0
        }
    }

    fun isExclusive(): Boolean = isLoaded && isInitialized && nativeIsExclusive()

    fun getSampleRate(): Int = if (!isLoaded || !isInitialized) hardwareSampleRate else nativeGetSampleRate()

    fun getFormatCode(): Int = if (!isLoaded || !isInitialized) {
        -1
    } else {
        try {
            nativeGetFormatCode()
        } catch (_: UnsatisfiedLinkError) {
            -1
        }
    }

    fun getFramesPerBurst(): Int = if (!isLoaded || !isInitialized) hardwareFramesPerBurst else nativeGetFramesPerBurst()

    fun getXRunCount(): Int = if (!isLoaded || !isInitialized) 0 else nativeGetXRunCount()

    private external fun nativeInit(sampleRate: Int, channelCount: Int, framesPerBurst: Int): Boolean
    private external fun nativeInitPcm(
        sampleRate: Int,
        channelCount: Int,
        framesPerBurst: Int,
        formatCode: Int,
        requireExclusive: Boolean,
    ): Boolean
    private external fun nativeStart(): Boolean
    private external fun nativePause(): Boolean
    private external fun nativeFlush(): Boolean
    private external fun nativeStop(): Boolean
    private external fun nativeClose()
    private external fun nativeWrite(data: FloatArray, offset: Int, numFrames: Int, timeoutNs: Long): Int
    private external fun nativeWriteDirectBuffer(
        directBuffer: ByteBuffer,
        byteOffset: Int,
        numFrames: Int,
        timeoutNs: Long,
    ): Int
    private external fun nativeIsExclusive(): Boolean
    private external fun nativeGetSampleRate(): Int
    private external fun nativeGetFormatCode(): Int
    private external fun nativeGetFramesPerBurst(): Int
    private external fun nativeGetXRunCount(): Int
}
