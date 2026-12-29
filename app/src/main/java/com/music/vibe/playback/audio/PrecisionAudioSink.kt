package com.music.vibe.playback.audio

import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.music.vibe.BuildConfig
import com.music.vibe.playback.AudioOutputStatus
import com.music.vibe.playback.audio.usb.DirectAudioOutput
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Precision audio sink intercepting decoder PCM buffers before Media3's internal
 * processing pipeline can degrade Vibe Music's signal chain.
 *
 * Architecture:
 * - Zero-interference Bit-Identical path (when DSP & resampler are inactive and encodings match or
 *   use pure integer MSB widening): decoder PCM -> [PcmBoundary.transferDirect] / direct buffer
 *   passthrough -> [BitPerfectAudioTrackSink] (16/24/32-bit int or Float32, zero AudioProcessors).
 * - Precision DSP / Resampler path (when EQ, Spatial, Loudness, Crossfade, or Sinc resampling
 *   is active): decoder PCM -> [PcmBoundary.decode] -> [AudioBlock] (Float32) -> [HighPrecisionResampler]
 *   -> [DspChain] -> [PcmBoundary.encode] -> active sink ([BitPerfectAudioTrackSink] or [delegate]).
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PrecisionAudioSink(
    private val delegate: AudioSink,
    val dspChain: DspChain,
    private val enableFloatOutput: Boolean,
    val directAudioOutput: DirectAudioOutput? = null,
    private val preferredOutputEncodingProvider: ((Format) -> PcmEncoding?)? = null,
    private val targetSampleRateProvider: ((Format) -> Int)? = null,
    private val bitPerfectModeProvider: () -> Boolean = { false },
    private val usbDirectModeProvider: () -> Boolean = { false },
    private val isAudible: () -> Boolean = { true },
    private val bitPerfectSink: AudioSink? = null,
    private val onBeforeConfigureDirectTrack: ((sampleRateHz: Int, channelCount: Int, targetEncoding: PcmEncoding) -> Unit)? = null,
) : ForwardingAudioSink(delegate) {

    /** Whether the precision path is currently active for the configured format. */
    var isPrecisionActive: Boolean = false
        private set

    /** The PCM encoding format of the incoming decoder buffers when precision mode is active. */
    var inputPcmEncoding: PcmEncoding? = null
        private set

    /** The target PCM encoding format written to the active sink when precision mode is active. */
    var targetOutputEncoding: PcmEncoding? = null
        private set

    /** The format passed to the most recent [configure] invocation. */
    var activeFormat: Format? = null
        private set

    /** True when the zero-AudioProcessor [bitPerfectSink] owns the active `AudioTrack`. */
    var usingBitPerfectSink: Boolean = false
        private set

    /** Live dual-tap PCM integrity verifier comparing decoder input vs sink submission. */
    val hashVerifier: PcmHashVerifier = PcmHashVerifier()

    private var processCounter: Long = 0L

    /** Sample rate of the incoming source format. */
    private var configuredSampleRate: Int = 0

    /** Sample rate written to the output sink (may differ when in-app resampling is active). */
    private var configuredOutputSampleRate: Int = 0

    private val resampler = HighPrecisionResampler()

    private var audioBlock: AudioBlock = AudioBlock(
        channelCount = AudioBlock.DEFAULT_CHANNELS,
        capacityFrames = DEFAULT_CAPACITY_FRAMES,
    )

    private var resampledBlock: AudioBlock = AudioBlock(
        channelCount = AudioBlock.DEFAULT_CHANNELS,
        capacityFrames = DEFAULT_CAPACITY_FRAMES * 4,
    )

    private var outputByteBuffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())

    private var usbByteBuffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())

    private var pendingPresentationTimeUs: Long = C.TIME_UNSET
    private var pendingAccessUnitCount: Int = 0

    private var timestampedInputTimeUs: Long = C.TIME_UNSET
    private var outputFramesEmittedForInput: Long = 0L

    private var streaming = false
    private var isPlaying = false
    private var skipSilenceEnabled = false

    private var processedEndUs: Long = C.TIME_UNSET
    private var strictLocksApplied: Boolean = false
    private var lastStrictMode: Boolean = false
    private var lastRequestedVolume: Float = 1f
    private var shadowMutedForUsb: Boolean = false

    init {
        if (isAudible()) {
            AudioOutputStatus.onResetPcmVerifier = { hashVerifier.reset() }
        }
    }

    private fun activeSink(): AudioSink =
        if (usingBitPerfectSink) (bitPerfectSink ?: delegate) else delegate

    private fun enforceHardwareLocks(muteShadowForUsb: Boolean = false) {
        val targetVol = if (muteShadowForUsb) 0f else 1f
        delegate.setVolume(targetVol)
        bitPerfectSink?.setVolume(targetVol)
        shadowMutedForUsb = muteShadowForUsb
        delegate.setPlaybackParameters(PlaybackParameters.DEFAULT)
        bitPerfectSink?.setPlaybackParameters(PlaybackParameters.DEFAULT)
        delegate.setSkipSilenceEnabled(false)
        bitPerfectSink?.setSkipSilenceEnabled(false)
        val noAux = AuxEffectInfo(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f)
        delegate.setAuxEffectInfo(noAux)
        bitPerfectSink?.setAuxEffectInfo(noAux)
    }

    private fun updateShadowMuteForUsb(usbDirectActive: Boolean, isBitPerfectMode: Boolean) {
        if (usbDirectActive == shadowMutedForUsb) return
        shadowMutedForUsb = usbDirectActive
        val targetVol = when {
            usbDirectActive -> 0f
            isBitPerfectMode -> 1f
            else -> lastRequestedVolume
        }
        delegate.setVolume(targetVol)
        bitPerfectSink?.setVolume(targetVol)
    }

    private fun publishLockState(strictEnabled: Boolean) {
        if (!isAudible()) return
        AudioOutputStatus.publishBitPerfectLocks(
            BitPerfectLockState(
                strictModeEnabled = strictEnabled,
                unityVolumeLocked = strictEnabled,
                speedLocked = strictEnabled,
                dspBypassed = strictEnabled,
                crossfadeDisabled = strictEnabled,
                resamplerBypassed = strictEnabled,
                skipSilenceDisabled = strictEnabled,
                auxEffectsDetached = strictEnabled,
            ),
        )
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val format = audioSinkConfig.format
        activeFormat = format

        if (shouldActivatePrecision(format)) {
            val encoding = mapToPcmEncoding(format.pcmEncoding)
            if (encoding != null) {
                val sampleRate = format.sampleRate
                val channelCount = format.channelCount
                val strictBitPerfect = bitPerfectModeProvider()
                val transitionedToStrict = strictBitPerfect && !lastStrictMode
                lastStrictMode = strictBitPerfect
                if (transitionedToStrict) {
                    hashVerifier.reset()
                    if (isAudible()) AudioOutputStatus.resetPcmVerification()
                }
                strictLocksApplied = false
                if (strictBitPerfect) {
                    val usbActiveNow = usbDirectModeProvider() && directAudioOutput?.isActive == true
                    enforceHardwareLocks(muteShadowForUsb = usbActiveNow)
                    strictLocksApplied = true
                }
                publishLockState(strictBitPerfect)
                // In strict Bit-Perfect mode, never configure in-app resampling; keep native source rate.
                val desiredOutRate = if (strictBitPerfect) {
                    sampleRate
                } else {
                    targetSampleRateProvider?.invoke(format)?.takeIf { it in 8000..384000 } ?: sampleRate
                }

                resampler.configure(sampleRate, desiredOutRate, channelCount)
                dspChain.configure(sampleRate, channelCount)

                val maxRatio = ((desiredOutRate.toDouble() / sampleRate.toDouble()).toInt() + 2).coerceIn(1, 8)
                ensureBuffers(channelCount, maxRatio)
                configuredSampleRate = sampleRate
                configuredOutputSampleRate = desiredOutRate

                val targetEncoding = resolveTargetEncoding(
                    inputEncoding = encoding,
                    preferred = if (strictBitPerfect) encoding else preferredOutputEncodingProvider?.invoke(format),
                    format = format,
                )

                val usbOpened = if (usbDirectModeProvider()) {
                    directAudioOutput?.configure(desiredOutRate, channelCount, targetEncoding) == true
                } else {
                    directAudioOutput?.release()
                    false
                }
                val usbDirectNow = usbOpened && directAudioOutput?.isActive == true
                updateShadowMuteForUsb(usbDirectNow, strictBitPerfect)
                if (isAudible()) {
                    AudioOutputStatus.publishIsochronousUsbActive(
                        usbOpened && directAudioOutput?.isIsochronousActive == true,
                    )
                }

                // Attempt candidate encodings in precision order; 24-bit and 32-bit integer tracks
                // use bitPerfectSink (AudioTrackAudioOutputProvider) while Float32 / 16-bit can use
                // bitPerfectSink (when DSP/skip-silence are inactive) or delegate (DefaultAudioSink).
                val candidateEncodings = buildCandidateSequence(targetEncoding, encoding)
                for (candidate in candidateEncodings) {
                    if (tryConfigureCandidate(
                            audioSinkConfig = audioSinkConfig,
                            format = format,
                            inputEncoding = encoding,
                            candidateEncoding = candidate,
                            sampleRate = sampleRate,
                            channelCount = channelCount,
                        )
                    ) {
                        return
                    }
                }

                isPrecisionActive = false
                inputPcmEncoding = null
                targetOutputEncoding = null
                usingBitPerfectSink = false
            }
        }

        // Fallback / legacy mode: forward configuration unchanged to delegate.
        isPrecisionActive = false
        inputPcmEncoding = null
        targetOutputEncoding = null
        usingBitPerfectSink = false
        configuredSampleRate = 0
        configuredOutputSampleRate = 0
        resampler.reset()
        directAudioOutput?.release()
        if (isAudible()) {
            AudioOutputStatus.publishOutputExactness(
                exact = false,
                detail = "${encodingLabel(format.pcmEncoding)} is not linear PCM",
            )
            AudioOutputStatus.publishDsp(
                decoderOutputEncoding = null,
                dspFormat = "Legacy PCM",
                dspAvailable = false,
            )
        }
        bitPerfectSink?.reset()
        delegate.configure(audioSinkConfig)
        if (isPlaying) {
            delegate.play()
        }
        logConfig(
            precisionActive = false,
            inputEncoding = format.pcmEncoding.toString(),
            sampleRate = format.sampleRate,
            outputSampleRate = format.sampleRate,
            channelCount = format.channelCount,
            targetOutputEncoding = "NONE",
            enableFloatOutput = enableFloatOutput,
            delegateEncoding = format.pcmEncoding,
        )
    }

    private fun buildCandidateSequence(
        primary: PcmEncoding,
        inputEncoding: PcmEncoding,
    ): List<PcmEncoding> {
        val strict = bitPerfectModeProvider()
        val list = mutableListOf(primary)
        if (strict && !list.contains(inputEncoding)) {
            list.add(0, inputEncoding)
        }
        when (inputEncoding) {
            PcmEncoding.PCM_32BIT -> {
                list.add(PcmEncoding.PCM_32BIT)
                list.add(PcmEncoding.PCM_24BIT_PACKED)
                list.add(PcmEncoding.PCM_FLOAT)
                list.add(PcmEncoding.PCM_16BIT)
            }
            PcmEncoding.PCM_24BIT_PACKED -> {
                list.add(PcmEncoding.PCM_24BIT_PACKED)
                list.add(PcmEncoding.PCM_32BIT)
                list.add(PcmEncoding.PCM_FLOAT)
                list.add(PcmEncoding.PCM_16BIT)
            }
            PcmEncoding.PCM_FLOAT -> {
                list.add(PcmEncoding.PCM_FLOAT)
                list.add(PcmEncoding.PCM_16BIT)
            }
            PcmEncoding.PCM_16BIT -> {
                list.add(PcmEncoding.PCM_16BIT)
                if (!strict) {
                    list.add(PcmEncoding.PCM_24BIT_PACKED)
                    list.add(PcmEncoding.PCM_32BIT)
                }
            }
        }
        return list.distinct()
    }

    private fun shouldUseBitPerfectSinkFor(candidateEncoding: PcmEncoding): Boolean {
        val bpSink = bitPerfectSink ?: return false
        if (candidateEncoding == PcmEncoding.PCM_24BIT_PACKED ||
            candidateEncoding == PcmEncoding.PCM_32BIT
        ) {
            return true
        }
        val canBypassSkipSilence = bitPerfectModeProvider() || !skipSilenceEnabled
        if (canBypassSkipSilence && (!dspChain.isAnyActive() || bitPerfectModeProvider())) {
            val testFmt = activeFormat?.buildUpon()
                ?.setPcmEncoding(candidateEncoding.toMedia3PcmEncoding())
                ?.build()
            if (testFmt != null && bpSink.supportsFormat(testFmt)) {
                return true
            }
        }
        return false
    }

    private fun tryConfigureCandidate(
        audioSinkConfig: AudioSink.AudioSinkConfig,
        format: Format,
        inputEncoding: PcmEncoding,
        candidateEncoding: PcmEncoding,
        sampleRate: Int,
        channelCount: Int,
    ): Boolean {
        val preferBp = shouldUseBitPerfectSinkFor(candidateEncoding)
        val sinksToTry = buildList {
            if (preferBp && bitPerfectSink != null) add(true to bitPerfectSink)
            if (candidateEncoding == PcmEncoding.PCM_FLOAT || candidateEncoding == PcmEncoding.PCM_16BIT) {
                add(false to delegate)
            }
        }

        val sinkFormat = format.buildUpon()
            .setSampleRate(sampleRate)
            .setPcmEncoding(candidateEncoding.toMedia3PcmEncoding())
            .build()

        @Suppress("DEPRECATION")
        val sinkConfig = AudioSink.AudioSinkConfig.Builder(sinkFormat)
            .setPreferredBufferSizeOverride(audioSinkConfig.preferredBufferSizeOverride)
            .setOutputChannelMapping(audioSinkConfig.outputChannelMapping)
            .setTimeline(audioSinkConfig.timeline)
            .setMediaPeriodId(audioSinkConfig.mediaPeriodId)
            .build()

        for ((isBpSink, targetSink) in sinksToTry) {
            if (isBpSink && targetSink.getFormatSupport(sinkFormat) == AudioSink.SINK_FORMAT_UNSUPPORTED) {
                continue
            }
            try {
                // Pin Android 14+ Bit-Perfect Mixer attributes to match this exact AudioTrack format
                // before opening the AudioTrack so MIXER_BEHAVIOR_BIT_PERFECT activates cleanly.
                onBeforeConfigureDirectTrack?.invoke(sampleRate, channelCount, candidateEncoding)

                if (isBpSink) {
                    delegate.reset()
                } else {
                    bitPerfectSink?.reset()
                }
                targetSink.configure(sinkConfig)
                usingBitPerfectSink = isBpSink
                if (isPlaying) {
                    targetSink.play()
                }
                inputPcmEncoding = inputEncoding
                targetOutputEncoding = candidateEncoding
                isPrecisionActive = true
                publishTelemetry(inputEncoding, candidateEncoding)
                logConfig(
                    precisionActive = true,
                    inputEncoding = inputEncoding.name,
                    sampleRate = sampleRate,
                    outputSampleRate = sampleRate,
                    channelCount = channelCount,
                    targetOutputEncoding = candidateEncoding.name,
                    enableFloatOutput = enableFloatOutput,
                    delegateEncoding = sinkFormat.pcmEncoding,
                )
                return true
            } catch (_: Exception) {
                // Continue to next sink/encoding fallback cleanly
            }
        }
        return false
    }

    override fun handleBuffer(
        inputBuffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        val sink = activeSink()
        if (!isPrecisionActive) {
            return sink.handleBuffer(inputBuffer, presentationTimeUs, encodedAccessUnitCount)
        }

        val inEncoding = inputPcmEncoding ?: return sink.handleBuffer(
            inputBuffer,
            presentationTimeUs,
            encodedAccessUnitCount,
        )
        val outEncoding = targetOutputEncoding ?: return sink.handleBuffer(
            inputBuffer,
            presentationTimeUs,
            encodedAccessUnitCount,
        )

        val channelCount = audioBlock.channelCount
        val bytesPerFrame = inEncoding.bytesPerFrame(channelCount)
        if (bytesPerFrame <= 0) return true
        streaming = true

        // 1. Drain pending output from previous cycle if sink had backpressure
        if (outputByteBuffer.hasRemaining()) {
            val consumed = sink.handleBuffer(
                outputByteBuffer,
                pendingPresentationTimeUs,
                pendingAccessUnitCount,
            )
            if (!consumed || outputByteBuffer.hasRemaining()) {
                return false
            }
        }

        if (presentationTimeUs != timestampedInputTimeUs) {
            timestampedInputTimeUs = presentationTimeUs
            outputFramesEmittedForInput = 0L
        }

        val isBitPerfectMode = bitPerfectModeProvider()
        val usbOut = if (usbDirectModeProvider()) directAudioOutput?.takeIf { it.isActive } else null
        val usbDirectActive = usbOut != null
        if (isBitPerfectMode != lastStrictMode) {
            lastStrictMode = isBitPerfectMode
            strictLocksApplied = false
            if (isBitPerfectMode) {
                hashVerifier.reset()
                if (isAudible()) AudioOutputStatus.resetPcmVerification()
            }
            publishLockState(isBitPerfectMode)
        }
        if (isBitPerfectMode && !strictLocksApplied) {
            enforceHardwareLocks(muteShadowForUsb = usbDirectActive)
            strictLocksApplied = true
        } else {
            updateShadowMuteForUsb(usbDirectActive, isBitPerfectMode)
        }
        val bypassDsp = isBitPerfectMode || !dspChain.isAnyActive()
        val effectiveResamplerActive = !isBitPerfectMode && resampler.isActive
        val verifierPublisher: ((PcmHashVerifier.VerificationSnapshot) -> Unit)? =
            if (isAudible()) AudioOutputStatus::publishPcmVerification else null

        // 2A. Zero-Copy, Zero-Math Bit-Identical Passthrough Fast Path:
        // When DSP and resampler are inactive, input & output encodings match, and no userspace USB
        // mirror is active, pass the decoder's exact ByteBuffer straight to the AudioTrack sink.
        if (bypassDsp &&
            !effectiveResamplerActive &&
            inEncoding == outEncoding &&
            !usbDirectActive &&
            inputBuffer.remaining() >= bytesPerFrame &&
            inputBuffer.remaining() % bytesPerFrame == 0
        ) {
            val startPos = inputBuffer.position()
            val remainingBefore = inputBuffer.remaining()
            val inHash = hashVerifier.hashBufferSlice(inputBuffer, startPos, remainingBefore)
            val blockTimeUs = advanceTimestamp(presentationTimeUs, outputFramesEmittedForInput, configuredSampleRate)
            val blockAccessUnits = if (outputFramesEmittedForInput == 0L) encodedAccessUnitCount else 0
            val consumed = sink.handleBuffer(inputBuffer, blockTimeUs, blockAccessUnits)
            val bytesConsumed = (remainingBefore - inputBuffer.remaining()).coerceAtLeast(0)
            val framesConsumed = bytesConsumed / bytesPerFrame
            if (framesConsumed > 0) {
                val preConsumedHash = if (bytesConsumed == remainingBefore) {
                    inHash
                } else {
                    hashVerifier.hashBufferSlice(inputBuffer, startPos, bytesConsumed)
                }
                hashVerifier.recordPair(
                    inHash = preConsumedHash,
                    outBuffer = inputBuffer,
                    outStartPos = startPos,
                    outByteCount = bytesConsumed,
                    frames = framesConsumed,
                    mode = PcmHashVerifier.WideningMode.EXACT,
                    onPublish = verifierPublisher,
                )
                if (blockTimeUs != C.TIME_UNSET && configuredSampleRate > 0) {
                    processedEndUs = blockTimeUs + Util.sampleCountToDurationUs(framesConsumed.toLong(), configuredSampleRate)
                    outputFramesEmittedForInput += framesConsumed
                }
            }
            return consumed && !inputBuffer.hasRemaining()
        }

        // 2B. Pure Integer Direct Copy / Lossless Container Widening Path (Zero Float32):
        // Handles 16->24, 16->32, 24->32 bit-shifts or USB direct streaming without floating-point math.
        if (bypassDsp &&
            !effectiveResamplerActive &&
            PcmBoundary.canTransferIntLossless(inEncoding, outEncoding)
        ) {
            val wideningMode = if (inEncoding == outEncoding) {
                PcmHashVerifier.WideningMode.EXACT
            } else {
                PcmHashVerifier.WideningMode.LOSSLESS_MSB_ZERO_PAD
            }
            while (inputBuffer.remaining() >= bytesPerFrame) {
                val availableFrames = inputBuffer.remaining() / bytesPerFrame
                if (availableFrames <= 0) break
                val framesToRead = minOf(availableFrames, DEFAULT_CAPACITY_FRAMES)
                val inStartPos = inputBuffer.position()
                val inBytes = framesToRead * bytesPerFrame
                val inHash = hashVerifier.hashBufferSlice(inputBuffer, inStartPos, inBytes)

                outputByteBuffer.clear()
                val transferredFrames = PcmBoundary.transferDirect(
                    inputBuffer = inputBuffer,
                    srcEncoding = inEncoding,
                    outputBuffer = outputByteBuffer,
                    dstEncoding = outEncoding,
                    channelCount = channelCount,
                    maxFrames = framesToRead,
                )
                if (transferredFrames <= 0) break
                outputByteBuffer.flip()

                hashVerifier.recordPair(
                    inHash = inHash,
                    outBuffer = outputByteBuffer,
                    outStartPos = outputByteBuffer.position(),
                    outByteCount = outputByteBuffer.remaining(),
                    frames = transferredFrames,
                    mode = wideningMode,
                    onPublish = verifierPublisher,
                )

                if (usbOut != null) {
                    val dup = outputByteBuffer.duplicate().order(outputByteBuffer.order())
                    val written = usbOut.write(dup)
                    if (written < 0) {
                        usbOut.release()
                        if (isAudible()) AudioOutputStatus.publishIsochronousUsbActive(false)
                    }
                }

                val blockTimeUs = advanceTimestamp(presentationTimeUs, outputFramesEmittedForInput, configuredSampleRate)
                if (blockTimeUs != C.TIME_UNSET && configuredSampleRate > 0) {
                    processedEndUs = blockTimeUs + Util.sampleCountToDurationUs(transferredFrames.toLong(), configuredSampleRate)
                }
                val blockAccessUnits = if (outputFramesEmittedForInput == 0L) encodedAccessUnitCount else 0
                pendingPresentationTimeUs = blockTimeUs
                pendingAccessUnitCount = blockAccessUnits
                outputFramesEmittedForInput += transferredFrames

                val consumed = sink.handleBuffer(
                    outputByteBuffer,
                    blockTimeUs,
                    blockAccessUnits,
                )
                if (!consumed || outputByteBuffer.hasRemaining()) {
                    return false
                }
            }
            if (inputBuffer.remaining() in 1 until bytesPerFrame) {
                inputBuffer.position(inputBuffer.limit())
            }
            return !inputBuffer.hasRemaining() && !outputByteBuffer.hasRemaining()
        }

        // 2C. Precision Float32 DSP / Resampler Path:
        while (inputBuffer.remaining() >= bytesPerFrame) {
            val availableFrames = inputBuffer.remaining() / bytesPerFrame
            if (availableFrames <= 0) break

            val framesToRead = minOf(availableFrames, audioBlock.capacityFrames)
            val inStartPos = inputBuffer.position()
            val inBytes = framesToRead * bytesPerFrame
            val inHash = hashVerifier.hashBufferSlice(inputBuffer, inStartPos, inBytes)
            val decodedFrames = PcmBoundary.decode(
                inputBuffer = inputBuffer,
                encoding = inEncoding,
                destinationBlock = audioBlock,
                maxFrames = framesToRead,
            )
            if (decodedFrames <= 0) break

            if (BuildConfig.DEBUG) {
                processCounter++
                if (processCounter == 1L || processCounter % 500L == 0L) {
                    try {
                        Log.d(
                            TAG,
                            "handleBuffer() #$processCounter precisionActive=$isPrecisionActive " +
                                "inEnc=${inEncoding.name} outEnc=${outEncoding.name} " +
                                "inSr=$configuredSampleRate outSr=$configuredOutputSampleRate frames=$decodedFrames",
                        )
                    } catch (_: Throwable) {
                    }
                }
            }

            if (!bypassDsp) {
                dspChain.process(audioBlock)
            }

            outputByteBuffer.clear()
            PcmBoundary.encode(
                sourceBlock = audioBlock,
                encoding = outEncoding,
                outputBuffer = outputByteBuffer,
                dither = !bypassDsp,
            )
            outputByteBuffer.flip()

            hashVerifier.recordPair(
                inHash = inHash,
                outBuffer = outputByteBuffer,
                outStartPos = outputByteBuffer.position(),
                outByteCount = outputByteBuffer.remaining(),
                frames = decodedFrames,
                mode = if (!bypassDsp || effectiveResamplerActive || inEncoding != outEncoding) {
                    PcmHashVerifier.WideningMode.ALTERED
                } else {
                    PcmHashVerifier.WideningMode.EXACT
                },
                onPublish = verifierPublisher,
            )

            if (usbOut != null) {
                if (effectiveResamplerActive) {
                    resampler.process(audioBlock, resampledBlock)
                    if (resampledBlock.frameCount > 0) {
                        usbByteBuffer.clear()
                        PcmBoundary.encode(
                            sourceBlock = resampledBlock,
                            encoding = outEncoding,
                            outputBuffer = usbByteBuffer,
                            dither = true,
                        )
                        usbByteBuffer.flip()
                        val written = usbOut.write(usbByteBuffer)
                        if (written < 0) {
                            usbOut.release()
                            if (isAudible()) AudioOutputStatus.publishIsochronousUsbActive(false)
                        }
                    }
                } else {
                    val dup = outputByteBuffer.duplicate().order(outputByteBuffer.order())
                    val written = usbOut.write(dup)
                    if (written < 0) {
                        usbOut.release()
                        if (isAudible()) AudioOutputStatus.publishIsochronousUsbActive(false)
                    }
                }
            }

            val blockTimeUs = advanceTimestamp(presentationTimeUs, outputFramesEmittedForInput, configuredSampleRate)
            if (blockTimeUs != C.TIME_UNSET && configuredSampleRate > 0) {
                processedEndUs = blockTimeUs + Util.sampleCountToDurationUs(decodedFrames.toLong(), configuredSampleRate)
            }
            val blockAccessUnits = if (outputFramesEmittedForInput == 0L) encodedAccessUnitCount else 0
            pendingPresentationTimeUs = blockTimeUs
            pendingAccessUnitCount = blockAccessUnits
            outputFramesEmittedForInput += decodedFrames

            val consumed = sink.handleBuffer(
                outputByteBuffer,
                blockTimeUs,
                blockAccessUnits,
            )

            if (!consumed || outputByteBuffer.hasRemaining()) {
                return false
            }
        }

        if (inputBuffer.remaining() in 1 until bytesPerFrame) {
            inputBuffer.position(inputBuffer.limit())
        }

        return !inputBuffer.hasRemaining() && !outputByteBuffer.hasRemaining()
    }

    private fun advanceTimestamp(presentationTimeUs: Long, frames: Long, sampleRate: Int): Long {
        if (frames <= 0L || sampleRate <= 0 || presentationTimeUs == C.TIME_UNSET) {
            return presentationTimeUs
        }
        return presentationTimeUs + Util.sampleCountToDurationUs(frames, sampleRate)
    }

    override fun setListener(listener: AudioSink.Listener) {
        delegate.setListener(listener)
        bitPerfectSink?.setListener(listener)
    }

    override fun setPlayerId(playerId: PlayerId?) {
        delegate.setPlayerId(playerId)
        bitPerfectSink?.setPlayerId(playerId)
    }

    override fun setClock(clock: Clock) {
        delegate.setClock(clock)
        bitPerfectSink?.setClock(clock)
    }

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        delegate.setAudioAttributes(audioAttributes)
        bitPerfectSink?.setAudioAttributes(audioAttributes)
    }

    override fun setAudioSessionId(audioSessionId: Int) {
        delegate.setAudioSessionId(audioSessionId)
        bitPerfectSink?.setAudioSessionId(audioSessionId)
    }

    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) {
        val effective = if (bitPerfectModeProvider()) {
            AuxEffectInfo(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f)
        } else {
            auxEffectInfo
        }
        delegate.setAuxEffectInfo(effective)
        bitPerfectSink?.setAuxEffectInfo(effective)
    }

    override fun setPreferredDevice(audioDeviceInfo: android.media.AudioDeviceInfo?) {
        delegate.setPreferredDevice(audioDeviceInfo)
        bitPerfectSink?.setPreferredDevice(audioDeviceInfo)
    }

    override fun setVirtualDeviceId(virtualDeviceId: Int) {
        delegate.setVirtualDeviceId(virtualDeviceId)
        bitPerfectSink?.setVirtualDeviceId(virtualDeviceId)
    }

    override fun setVolume(volume: Float) {
        lastRequestedVolume = volume
        val effective = when {
            shadowMutedForUsb -> 0f
            bitPerfectModeProvider() -> 1f
            else -> volume
        }
        delegate.setVolume(effective)
        bitPerfectSink?.setVolume(effective)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        val effective = if (bitPerfectModeProvider()) PlaybackParameters.DEFAULT else playbackParameters
        delegate.setPlaybackParameters(effective)
        bitPerfectSink?.setPlaybackParameters(effective)
    }

    override fun getPlaybackParameters(): PlaybackParameters =
        if (bitPerfectModeProvider()) PlaybackParameters.DEFAULT else activeSink().playbackParameters

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        val effective = if (bitPerfectModeProvider()) false else skipSilenceEnabled
        this.skipSilenceEnabled = effective
        delegate.setSkipSilenceEnabled(effective)
        bitPerfectSink?.setSkipSilenceEnabled(effective)
    }

    override fun getSkipSilenceEnabled(): Boolean =
        activeSink().skipSilenceEnabled

    override fun getAudioAttributes(): AudioAttributes =
        activeSink().audioAttributes ?: AudioAttributes.DEFAULT

    override fun getAudioCapabilities(): AudioCapabilities? =
        activeSink().audioCapabilities

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        activeSink().getFormatOffloadSupport(format)

    override fun getAudioTrackBufferSizeUs(): Long =
        activeSink().audioTrackBufferSizeUs

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        if (streaming) dspChain.onStreamBoundary()
        delegate.setOutputStreamOffsetUs(outputStreamOffsetUs)
        bitPerfectSink?.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = activeSink().getCurrentPositionUs(sourceEnded)
        val processed = processedEndUs
        if (position != AudioSink.CURRENT_POSITION_NOT_SET && processed != C.TIME_UNSET) {
            dspChain.transition.leadUs = (processed - position).coerceAtLeast(0L)
        }
        return position
    }

    override fun flush() {
        processedEndUs = C.TIME_UNSET
        dspChain.transition.leadUs = 0L
        streaming = false
        outputByteBuffer.clear()
        outputByteBuffer.flip()
        audioBlock.clear()
        resampledBlock.clear()
        pendingPresentationTimeUs = C.TIME_UNSET
        pendingAccessUnitCount = 0
        timestampedInputTimeUs = C.TIME_UNSET
        outputFramesEmittedForInput = 0L
        if (isPrecisionActive) {
            resampler.flush()
            dspChain.flush()
        }
        directAudioOutput?.flush()
        delegate.flush()
        bitPerfectSink?.flush()
    }

    override fun reset() {
        processedEndUs = C.TIME_UNSET
        dspChain.transition.leadUs = 0L
        streaming = false
        isPlaying = false
        processCounter = 0L
        outputByteBuffer.clear()
        outputByteBuffer.flip()
        audioBlock.clear()
        resampledBlock.clear()
        pendingPresentationTimeUs = C.TIME_UNSET
        pendingAccessUnitCount = 0
        timestampedInputTimeUs = C.TIME_UNSET
        outputFramesEmittedForInput = 0L
        if (isPrecisionActive) {
            resampler.reset()
            dspChain.reset()
        }
        isPrecisionActive = false
        usingBitPerfectSink = false
        inputPcmEncoding = null
        targetOutputEncoding = null
        activeFormat = null
        configuredSampleRate = 0
        configuredOutputSampleRate = 0
        directAudioOutput?.release()
        strictLocksApplied = false
        shadowMutedForUsb = false
        hashVerifier.reset()
        if (isAudible()) {
            AudioOutputStatus.publishIsochronousUsbActive(false)
            AudioOutputStatus.publishPcmVerification(PcmHashVerifier.VerificationSnapshot())
            AudioOutputStatus.publishOutputExactness(exact = false, detail = null)
            AudioOutputStatus.publishResampler(
                sourceRateHz = 0,
                outputRateHz = 0,
                active = false,
                type = null,
                cutoffHz = null,
            )
            AudioOutputStatus.publishDsp(
                decoderOutputEncoding = null,
                dspFormat = "Float32",
                dspAvailable = true,
            )
        }
        delegate.reset()
        bitPerfectSink?.reset()
    }

    override fun release() {
        reset()
        delegate.release()
        bitPerfectSink?.release()
    }

    override fun play() {
        isPlaying = true
        activeSink().play()
    }

    override fun pause() {
        isPlaying = false
        activeSink().pause()
    }

    override fun handleDiscontinuity() {
        activeSink().handleDiscontinuity()
    }

    override fun playToEndOfStream() {
        val sink = activeSink()
        if (isPrecisionActive && outputByteBuffer.hasRemaining()) {
            sink.handleBuffer(outputByteBuffer, pendingPresentationTimeUs, pendingAccessUnitCount)
        }
        sink.playToEndOfStream()
    }

    override fun isEnded(): Boolean {
        if (isPrecisionActive && outputByteBuffer.hasRemaining()) {
            return false
        }
        return activeSink().isEnded()
    }

    override fun hasPendingData(): Boolean {
        if (isPrecisionActive && outputByteBuffer.hasRemaining()) {
            return true
        }
        return activeSink().hasPendingData()
    }

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        if (shouldActivatePrecision(format)) {
            if (bitPerfectSink != null &&
                bitPerfectSink.getFormatSupport(format) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            ) {
                return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            }
            val pcm16Format = format.buildUpon()
                .setPcmEncoding(C.ENCODING_PCM_16BIT)
                .build()
            val floatFormat = format.buildUpon()
                .setPcmEncoding(C.ENCODING_PCM_FLOAT)
                .build()
            val pcm16Playable =
                delegate.getFormatSupport(pcm16Format) != AudioSink.SINK_FORMAT_UNSUPPORTED
            val floatIsNative = floatIsNative(floatFormat)

            if (format.pcmEncoding == C.ENCODING_PCM_FLOAT) {
                return when {
                    floatIsNative -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
                    pcm16Playable -> AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
                    else -> AudioSink.SINK_FORMAT_UNSUPPORTED
                }
            }
            if (floatIsNative || pcm16Playable) {
                return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            }
        }
        return delegate.getFormatSupport(format)
    }

    private fun floatIsNative(floatFormat: Format): Boolean =
        enableFloatOutput &&
            ((bitPerfectSink?.getFormatSupport(floatFormat) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY) ||
                delegate.getFormatSupport(floatFormat) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY)

    private fun isEncodingDirectlySupported(format: Format, encoding: PcmEncoding): Boolean {
        val testFormat = format.buildUpon().setPcmEncoding(encoding.toMedia3PcmEncoding()).build()
        return when (encoding) {
            PcmEncoding.PCM_24BIT_PACKED, PcmEncoding.PCM_32BIT ->
                bitPerfectSink?.getFormatSupport(testFormat) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            PcmEncoding.PCM_FLOAT -> floatIsNative(testFormat)
            PcmEncoding.PCM_16BIT ->
                (bitPerfectSink?.getFormatSupport(testFormat) != AudioSink.SINK_FORMAT_UNSUPPORTED) ||
                    (delegate.getFormatSupport(testFormat) != AudioSink.SINK_FORMAT_UNSUPPORTED)
        }
    }

    private fun resolveTargetEncoding(
        inputEncoding: PcmEncoding,
        preferred: PcmEncoding?,
        format: Format,
    ): PcmEncoding {
        val floatFormat = format.buildUpon()
            .setPcmEncoding(C.ENCODING_PCM_FLOAT)
            .build()

        if (preferred != null) {
            if (isEncodingDirectlySupported(format, preferred)) {
                return preferred
            }
            // Lossless fallback hierarchy from preferred encoding
            when (preferred) {
                PcmEncoding.PCM_32BIT -> {
                    if (floatIsNative(floatFormat)) return PcmEncoding.PCM_FLOAT
                    if (isEncodingDirectlySupported(format, PcmEncoding.PCM_24BIT_PACKED)) return PcmEncoding.PCM_24BIT_PACKED
                    return PcmEncoding.PCM_16BIT
                }
                PcmEncoding.PCM_24BIT_PACKED -> {
                    if (isEncodingDirectlySupported(format, PcmEncoding.PCM_32BIT)) return PcmEncoding.PCM_32BIT
                    if (floatIsNative(floatFormat)) return PcmEncoding.PCM_FLOAT
                    return PcmEncoding.PCM_16BIT
                }
                PcmEncoding.PCM_FLOAT -> {
                    if (isEncodingDirectlySupported(format, PcmEncoding.PCM_32BIT)) return PcmEncoding.PCM_32BIT
                    if (isEncodingDirectlySupported(format, PcmEncoding.PCM_24BIT_PACKED)) return PcmEncoding.PCM_24BIT_PACKED
                    return PcmEncoding.PCM_16BIT
                }
                PcmEncoding.PCM_16BIT -> return PcmEncoding.PCM_16BIT
            }
        }

        return when (inputEncoding) {
            PcmEncoding.PCM_32BIT -> when {
                isEncodingDirectlySupported(format, PcmEncoding.PCM_32BIT) -> PcmEncoding.PCM_32BIT
                floatIsNative(floatFormat) -> PcmEncoding.PCM_FLOAT
                isEncodingDirectlySupported(format, PcmEncoding.PCM_24BIT_PACKED) -> PcmEncoding.PCM_24BIT_PACKED
                else -> PcmEncoding.PCM_16BIT
            }
            PcmEncoding.PCM_24BIT_PACKED -> when {
                isEncodingDirectlySupported(format, PcmEncoding.PCM_24BIT_PACKED) -> PcmEncoding.PCM_24BIT_PACKED
                isEncodingDirectlySupported(format, PcmEncoding.PCM_32BIT) -> PcmEncoding.PCM_32BIT
                floatIsNative(floatFormat) -> PcmEncoding.PCM_FLOAT
                else -> PcmEncoding.PCM_16BIT
            }
            PcmEncoding.PCM_FLOAT -> when {
                floatIsNative(floatFormat) -> PcmEncoding.PCM_FLOAT
                isEncodingDirectlySupported(format, PcmEncoding.PCM_32BIT) -> PcmEncoding.PCM_32BIT
                isEncodingDirectlySupported(format, PcmEncoding.PCM_24BIT_PACKED) -> PcmEncoding.PCM_24BIT_PACKED
                else -> PcmEncoding.PCM_16BIT
            }
            PcmEncoding.PCM_16BIT -> when {
                bitPerfectModeProvider() -> PcmEncoding.PCM_16BIT
                enableFloatOutput && floatIsNative(floatFormat) -> PcmEncoding.PCM_FLOAT
                else -> PcmEncoding.PCM_16BIT
            }
        }
    }

    private fun shouldActivatePrecision(format: Format): Boolean {
        val sampleMimeType = format.sampleMimeType
        if (sampleMimeType != null && sampleMimeType != MimeTypes.AUDIO_RAW) return false
        if (!Util.isEncodingLinearPcm(format.pcmEncoding)) return false
        if (mapToPcmEncoding(format.pcmEncoding) == null) return false
        if (format.channelCount !in 1..MAX_CHANNELS) return false
        if (format.sampleRate <= 0) return false
        return true
    }

    private fun ensureBuffers(channelCount: Int, maxResampleRatio: Int) {
        if (audioBlock.channelCount != channelCount) {
            audioBlock = AudioBlock(channelCount = channelCount, capacityFrames = DEFAULT_CAPACITY_FRAMES)
        } else {
            audioBlock.reset(0)
        }

        val resampledCap = (DEFAULT_CAPACITY_FRAMES * maxResampleRatio).coerceAtLeast(DEFAULT_CAPACITY_FRAMES)
        if (resampledBlock.channelCount != channelCount || resampledBlock.capacityFrames < resampledCap) {
            resampledBlock = AudioBlock(channelCount = channelCount, capacityFrames = resampledCap)
        } else {
            resampledBlock.reset(0)
        }

        val outputCapBytes = DEFAULT_CAPACITY_FRAMES * channelCount * PcmEncoding.PCM_FLOAT.bytesPerSample
        if (outputByteBuffer.capacity() < outputCapBytes && !outputByteBuffer.hasRemaining()) {
            outputByteBuffer = ByteBuffer.allocateDirect(outputCapBytes).order(ByteOrder.nativeOrder())
            outputByteBuffer.clear()
            outputByteBuffer.flip()
        } else if (!outputByteBuffer.hasRemaining()) {
            outputByteBuffer.clear()
            outputByteBuffer.flip()
        }

        val requiredUsbCapacity = resampledBlock.capacityFrames * channelCount * PcmEncoding.PCM_FLOAT.bytesPerSample
        if (usbByteBuffer.capacity() < requiredUsbCapacity) {
            usbByteBuffer = ByteBuffer.allocateDirect(requiredUsbCapacity).order(ByteOrder.nativeOrder())
        }
        usbByteBuffer.clear()
        usbByteBuffer.flip()
    }

    private fun publishOutputExactness(source: PcmEncoding, target: PcmEncoding) {
        val isResampling = !bitPerfectModeProvider() && resampler.isActive
        val isDspActive = !bitPerfectModeProvider() && dspChain.isAnyActive()
        val exactSameFormat = source == target && !isResampling && !isDspActive
        val losslessWidened = !exactSameFormat &&
            !isResampling &&
            !isDspActive &&
            PcmBoundary.canTransferIntLossless(source, target)
        val sourceLabel = encodingLabel(mapFromPcmEncoding(source))
        val targetLabel = encodingLabel(mapFromPcmEncoding(target))
        val detail = when {
            exactSameFormat -> "$sourceLabel (Bit-Identical)"
            losslessWidened -> "$sourceLabel → $targetLabel (Lossless MSB zero-pad)"
            isResampling ->
                "$sourceLabel → $targetLabel (${configuredSampleRate / 1000.0}k → ${configuredOutputSampleRate / 1000.0}k Sinc)"
            isDspActive ->
                "$sourceLabel → $targetLabel (DSP active)"
            source == PcmEncoding.PCM_32BIT ->
                "$sourceLabel → $targetLabel (hardware/OS capped below 32-bit int)"
            else -> "$sourceLabel → $targetLabel (encoding converted)"
        }
        AudioOutputStatus.publishOutputExactness(exact = exactSameFormat, detail = detail)
    }

    private fun publishTelemetry(inEncoding: PcmEncoding, outEncoding: PcmEncoding) {
        if (!isAudible()) return
        publishOutputExactness(inEncoding, outEncoding)
        val strictMode = bitPerfectModeProvider()
        val effectiveResamplerActive = !strictMode && resampler.isActive
        AudioOutputStatus.publishResampler(
            sourceRateHz = configuredSampleRate,
            outputRateHz = configuredOutputSampleRate,
            active = effectiveResamplerActive,
            type = if (effectiveResamplerActive) HighPrecisionResampler.TYPE_LABEL else "None",
            cutoffHz = if (effectiveResamplerActive) resampler.cutoffHz else null,
        )
        val bypass = (strictMode || !dspChain.isAnyActive()) &&
            !effectiveResamplerActive &&
            PcmBoundary.canTransferIntLossless(inEncoding, outEncoding)
        val dspFormat = when {
            bypass && inEncoding == outEncoding -> "Bypassed (Bit-Identical)"
            bypass -> "Bypassed (${inEncoding.bitDepth}-bit → ${outEncoding.bitDepth}-bit)"
            else -> "Float32"
        }
        AudioOutputStatus.publishDsp(
            decoderOutputEncoding = encodingLabel(mapFromPcmEncoding(inEncoding)),
            dspFormat = dspFormat,
            dspAvailable = true,
        )
    }

    private fun logConfig(
        precisionActive: Boolean,
        inputEncoding: String,
        sampleRate: Int,
        outputSampleRate: Int,
        channelCount: Int,
        targetOutputEncoding: String,
        enableFloatOutput: Boolean,
        delegateEncoding: Int,
    ) {
        if (BuildConfig.DEBUG) {
            try {
                Log.d(
                    TAG,
                    "configure() precisionActive=$precisionActive bpSink=$usingBitPerfectSink inputEncoding=$inputEncoding " +
                        "sr=$sampleRate outSr=$outputSampleRate ch=$channelCount " +
                        "targetOutputEncoding=$targetOutputEncoding enableFloatOutput=$enableFloatOutput " +
                        "delegateEncoding=$delegateEncoding",
                )
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val TAG = "PrecisionAudioSink"
        const val DEFAULT_CAPACITY_FRAMES: Int = 4096
        const val MAX_CHANNELS: Int = 8

        fun encodingLabel(pcmEncoding: Int): String = when (pcmEncoding) {
            C.ENCODING_PCM_16BIT -> "16-bit PCM"
            C.ENCODING_PCM_24BIT -> "24-bit PCM"
            C.ENCODING_PCM_32BIT -> "32-bit PCM"
            C.ENCODING_PCM_FLOAT -> "Float32"
            else -> "Non-PCM"
        }

        fun mapToPcmEncoding(pcmEncoding: Int): PcmEncoding? = when (pcmEncoding) {
            C.ENCODING_PCM_16BIT -> PcmEncoding.PCM_16BIT
            C.ENCODING_PCM_24BIT -> PcmEncoding.PCM_24BIT_PACKED
            C.ENCODING_PCM_32BIT -> PcmEncoding.PCM_32BIT
            C.ENCODING_PCM_FLOAT -> PcmEncoding.PCM_FLOAT
            else -> null
        }

        fun mapFromPcmEncoding(pcmEncoding: PcmEncoding): Int = when (pcmEncoding) {
            PcmEncoding.PCM_16BIT -> C.ENCODING_PCM_16BIT
            PcmEncoding.PCM_24BIT_PACKED -> C.ENCODING_PCM_24BIT
            PcmEncoding.PCM_32BIT -> C.ENCODING_PCM_32BIT
            PcmEncoding.PCM_FLOAT -> C.ENCODING_PCM_FLOAT
        }

        fun PcmEncoding.toMedia3PcmEncoding(): Int = mapFromPcmEncoding(this)
    }
}
