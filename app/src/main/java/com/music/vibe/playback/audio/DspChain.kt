package com.music.vibe.playback.audio

import android.util.Log
import com.music.vibe.BuildConfig
import com.music.vibe.playback.EqualizerProcessor
import com.music.vibe.playback.LoudnessProcessor
import com.music.vibe.playback.SpatialAudioProcessor
import com.music.vibe.playback.TransitionFilterProcessor

/**
 * Composite DSP chain executing Vibe Music's custom audio processors in their canonical sequence:
 *
 * AudioBlock(Float32) -> SpatialAudioProcessor -> EqualizerProcessor
 *   -> TransitionFilterProcessor -> LoudnessProcessor -> AudioBlock(Float32)
 *
 * When the native Rust SIMD library (`vibe_dsp_rs`) is loaded, executes all four stages in a
 * single fused native pass with 64-bit internal SVF accumulators, per-sample gliding, and
 * oversampled True-Peak limiting. Otherwise runs the upgraded 64-bit Kotlin processor chain.
 *
 * When all stages are idle, returns immediately without modifying a single sample, preserving
 * bit-exact pass-through for untouched lossless streams.
 */
class DspChain(
    val spatial: SpatialAudioProcessor = SpatialAudioProcessor(),
    val equalizer: EqualizerProcessor = EqualizerProcessor(),
    val transition: TransitionFilterProcessor = TransitionFilterProcessor(),
    val loudness: LoudnessProcessor = LoudnessProcessor(),
) : FloatAudioProcessor {

    private var currentSampleRate: Int = 0
    private var processCounter: Long = 0L
    private var nativeHandle: Long = 0L

    override fun configure(sampleRate: Int, channelCount: Int) {
        this.currentSampleRate = sampleRate
        spatial.configure(sampleRate, channelCount)
        equalizer.configure(sampleRate, channelCount)
        transition.configure(sampleRate, channelCount)
        loudness.configure(sampleRate, channelCount)

        if (RustDspBridge.isLoaded) {
            if (nativeHandle == 0L) {
                nativeHandle = RustDspBridge.createDspChain()
            }
            if (nativeHandle != 0L) {
                RustDspBridge.configureDspChain(nativeHandle, sampleRate, channelCount)
            }
        }
    }

    /** A new track has begun gaplessly on this sink; see [LoudnessProcessor.onStreamBoundary]. */
    fun onStreamBoundary() {
        loudness.onStreamBoundary()
    }

    /** True when any DSP stage in the chain is actively modifying audio samples. */
    fun isAnyActive(): Boolean =
        spatial.enabled || equalizer.isEnabled || transition.isFiltering || loudness.isActive

    override fun process(block: AudioBlock) {
        if (block.frameCount == 0 || !isAnyActive()) return

        if (BuildConfig.DEBUG) {
            processCounter++
            if (processCounter == 1L || processCounter % 500L == 0L) {
                try {
                    val count = processCounter
                    val frames = block.frameCount
                    val sr = currentSampleRate
                    val spatialOn = spatial.enabled
                    val eqOn = equalizer.isEnabled
                    val transitionOn = transition.isFiltering
                    Log.d(
                        TAG,
                        "process() #$count engine=${RustDspBridge.engineLabel} frames=$frames sr=$sr " +
                            "spatial=$spatialOn eq=$eqOn transition=$transitionOn",
                    )
                } catch (_: Throwable) {
                }
            }
        }

        val handle = nativeHandle
        if (handle != 0L && RustDspBridge.isLoaded) {
            val handled = RustDspBridge.processDspChain(
                handle = handle,
                samples = block.samples,
                frames = block.frameCount,
                spatialEnabled = spatial.enabled,
                eqGains = equalizer.targetGainsDbSnapshot,
                eqQs = equalizer.targetQsSnapshot,
                eqPreampDb = equalizer.targetPreampDbSnapshot,
                eqBalance = equalizer.targetBalanceSnapshot,
                lowPassHz = transition.targetLowPassHzSnapshot,
                highPassHz = transition.targetHighPassHzSnapshot,
                echoEngaged = transition.echoEngagedSnapshot,
                echoDelaySec = transition.echoDelaySecondsSnapshot,
                echoSend = transition.echoTargetSendSnapshot,
                echoDry = transition.echoTargetDrySnapshot,
                echoGen = transition.echoGenerationSnapshot,
                loudGain = loudness.currentTargetGainSnapshot(),
                loudTrim = loudness.currentTargetTrimSnapshot,
                loudSnap = loudness.consumeSnapFlag(),
            )
            if (handled) return
        }

        spatial.process(block)
        equalizer.process(block)
        transition.process(block)
        loudness.process(block)
    }

    @Suppress("DEPRECATION")
    override fun flush() {
        val handle = nativeHandle
        if (handle != 0L) RustDspBridge.flushDspChain(handle)
        spatial.flush()
        equalizer.flush()
        transition.flush()
        loudness.flush()
    }

    override fun reset() {
        val handle = nativeHandle
        if (handle != 0L) {
            RustDspBridge.destroyDspChain(handle)
            nativeHandle = 0L
        }
        processCounter = 0L
        spatial.reset()
        equalizer.reset()
        transition.reset()
        loudness.reset()
    }

    companion object {
        private const val TAG = "DspChain"
    }
}
