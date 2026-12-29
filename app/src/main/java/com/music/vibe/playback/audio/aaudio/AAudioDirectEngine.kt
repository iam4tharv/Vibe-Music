package com.music.vibe.playback.audio.aaudio

import android.content.Context
import com.music.vibe.playback.audio.AudioNativeBridge
import com.music.vibe.playback.audio.PcmEncoding
import java.nio.ByteBuffer

/**
 * Kotlin facade over the unified native C++ AAudio Engine (`vibe_aaudio` via [AudioNativeBridge]).
 *
 * Ensures a single coordinated native engine instance without duplicate JNI symbol tables or
 * competing exclusive AAudio streams, supporting exact integer PCM (`I16`, `I24_PACKED`, `I32`)
 * as well as `Float32`.
 */
object AAudioDirectEngine {

    val isInitialized: Boolean
        get() = AudioNativeBridge.isInitialized

    val isExclusive: Boolean
        get() = AudioNativeBridge.isExclusive()

    val activeSampleRate: Int
        get() = AudioNativeBridge.getSampleRate()

    val activeFormatCode: Int
        get() = AudioNativeBridge.getFormatCode()

    val activeFramesPerBurst: Int
        get() = AudioNativeBridge.getFramesPerBurst()

    val hardwareNativeSampleRate: Int
        get() = AudioNativeBridge.hardwareSampleRate

    val hardwareFramesPerBurst: Int
        get() = AudioNativeBridge.hardwareFramesPerBurst

    fun queryHardwareParams(context: Context) {
        AudioNativeBridge.queryHardwareParams(context)
    }

    @Synchronized
    fun open(sampleRate: Int = hardwareNativeSampleRate, channelCount: Int = 2): Boolean =
        AudioNativeBridge.initStream(
            sampleRate = sampleRate,
            channelCount = channelCount,
            framesPerBurst = hardwareFramesPerBurst,
        )

    @Synchronized
    fun openStrictPcm(
        sampleRate: Int,
        channelCount: Int,
        encoding: PcmEncoding,
        requireExclusive: Boolean = true,
    ): Boolean = AudioNativeBridge.initPcmStream(
        sampleRate = sampleRate,
        channelCount = channelCount,
        framesPerBurst = hardwareFramesPerBurst,
        encoding = encoding,
        requireExclusive = requireExclusive,
    )

    @Synchronized
    fun start(): Boolean = AudioNativeBridge.start()

    @Synchronized
    fun pause(): Boolean = AudioNativeBridge.pause()

    @Synchronized
    fun flush(): Boolean = AudioNativeBridge.flush()

    @Synchronized
    fun stop(): Boolean = AudioNativeBridge.stop()

    @Synchronized
    fun close() {
        AudioNativeBridge.close()
    }

    fun write(floatData: FloatArray, offset: Int, numFrames: Int, timeoutNs: Long = 100_000_000L): Int =
        AudioNativeBridge.write(floatData, offset, numFrames, timeoutNs)

    fun writeDirectBuffer(
        directBuffer: ByteBuffer,
        numFrames: Int,
        timeoutNs: Long = 100_000_000L,
    ): Int = AudioNativeBridge.writeDirectBuffer(directBuffer, numFrames, timeoutNs)

    fun getXRunCount(): Int = AudioNativeBridge.getXRunCount()
}
