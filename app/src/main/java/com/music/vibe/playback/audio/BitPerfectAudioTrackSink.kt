/*
 * Copyright (C) 2026 Vibe Music Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */

package com.music.vibe.playback.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioTrack
import android.os.Build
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
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Direct high-resolution PCM [AudioSink] backed by Media3's [AudioTrackAudioOutputProvider]
 * and [AudioTrackAudioOutput].
 *
 * Unlike [androidx.media3.exoplayer.audio.DefaultAudioSink], which unconditionally forces all linear
 * PCM through either `toInt16PcmAudioProcessor` or `toFloatPcmAudioProcessor` (preventing native
 * `PCM_24BIT_PACKED` or `PCM_32BIT` `AudioTrack` creation), this sink opens `AudioTrack` directly
 * with `enableHighResolutionPcmOutput = true` and zero intermediate `AudioProcessor`s — enabling true
 * bit-identical `PCM_16BIT`, `PCM_24BIT_PACKED`, `PCM_32BIT`, and `PCM_FLOAT` hardware paths
 * including Android 14+ `MIXER_BEHAVIOR_BIT_PERFECT`.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class BitPerfectAudioTrackSink(
    context: Context,
    private val audioOutputProvider: AudioOutputProvider =
        AudioTrackAudioOutputProvider.Builder(context.applicationContext).build(),
) : AudioSink {

    private var listener: AudioSink.Listener? = null
    private var playerId: PlayerId? = null
    private var clock: Clock = Clock.DEFAULT

    private var audioAttributes: AudioAttributes = AudioAttributes.DEFAULT
    private var audioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var virtualDeviceId: Int = C.INDEX_UNSET
    private var preferredDevice: AudioDeviceInfo? = null
    private var auxEffectInfo: AuxEffectInfo = AuxEffectInfo(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f)
    private var appliedAuxEffectInfo: AuxEffectInfo? = null
    private var volume: Float = 1f
    private var appliedVolume: Float? = null
    private var playbackParameters: PlaybackParameters = PlaybackParameters.DEFAULT
    private var skipSilenceEnabled: Boolean = false
    private var outputStreamOffsetUs: Long = 0L

    private var configuredFormat: Format? = null
    private var configuredOutputConfig: AudioOutputProvider.OutputConfig? = null
    private var activeOutput: AudioOutput? = null
    private var activeTrackConfig: AudioSink.AudioTrackConfig? = null

    private var pcmFrameSize: Int = 0
    private var submittedPcmBytes: Long = 0L
    private var startMediaTimeUs: Long = C.TIME_UNSET
    private var handledDiscontinuity: Boolean = false
    private var handledEndOfStream: Boolean = false
    private var playing: Boolean = false

    private val outputListener = object : AudioOutput.Listener {
        override fun onPositionAdvancing(playoutStartSystemTimeMs: Long) {
            listener?.onPositionAdvancing(playoutStartSystemTimeMs)
        }

        override fun onOffloadDataRequest() {
            listener?.onOffloadBufferEmptying()
        }

        override fun onOffloadPresentationEnded() {
            listener?.onOffloadBufferFull()
        }

        override fun onUnderrun() {
            val cfg = configuredOutputConfig
            val bufferDurationUs = if (cfg != null && cfg.sampleRate > 0 && pcmFrameSize > 0) {
                Util.sampleCountToDurationUs((cfg.bufferSize / pcmFrameSize).toLong(), cfg.sampleRate)
            } else {
                0L
            }
            listener?.onUnderrun(
                cfg?.bufferSize ?: 0,
                Util.usToMs(bufferDurationUs),
                0L,
            )
        }

        override fun onReleased() {
            val releasedTrackConfig = activeTrackConfig ?: return
            activeTrackConfig = null
            listener?.onAudioTrackReleased(releasedTrackConfig)
        }
    }

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
    }

    override fun setPlayerId(playerId: PlayerId?) {
        this.playerId = playerId
        if (playerId != null) {
            activeOutput?.setPlayerId(playerId)
        }
    }

    override fun setClock(clock: Clock) {
        this.clock = clock
        audioOutputProvider.setClock(clock)
    }

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        if (!isSupportedLinearPcm(format)) {
            return AudioSink.SINK_FORMAT_UNSUPPORTED
        }
        val support = audioOutputProvider.getFormatSupport(buildFormatConfig(format, preferredBufferSize = 0))
        return when (support.supportLevel) {
            AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            AudioOutputProvider.FORMAT_SUPPORTED_WITH_TRANSCODING -> AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
            else -> AudioSink.SINK_FORMAT_UNSUPPORTED
        }
    }

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        AudioOffloadSupport.DEFAULT_UNSUPPORTED

    override fun configure(format: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val builder = AudioSink.AudioSinkConfig.Builder(format)
            .setPreferredBufferSizeOverride(specifiedBufferSize)
        if (outputChannels != null) {
            builder.setOutputChannelMapping(
                com.google.common.primitives.ImmutableIntArray.copyOf(outputChannels),
            )
        }
        configure(builder.build())
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val format = audioSinkConfig.format
        if (!isSupportedLinearPcm(format)) {
            throw AudioSink.ConfigurationException(
                "BitPerfectAudioTrackSink only supports linear PCM (got ${format.sampleMimeType} / ${format.pcmEncoding})",
                format,
            )
        }

        val formatConfig = buildFormatConfig(format, audioSinkConfig.preferredBufferSizeOverride)
        val newOutputConfig = try {
            audioOutputProvider.getOutputConfig(formatConfig)
        } catch (e: AudioOutputProvider.ConfigurationException) {
            throw AudioSink.ConfigurationException(e, format)
        }

        if (newOutputConfig.encoding != format.pcmEncoding ||
            newOutputConfig.sampleRate != format.sampleRate
        ) {
            throw AudioSink.ConfigurationException(
                "OutputConfig altered PCM format (${format.pcmEncoding}@${format.sampleRate} -> ${newOutputConfig.encoding}@${newOutputConfig.sampleRate})",
                format,
            )
        }

        val frameSize = Util.getPcmFrameSize(newOutputConfig.encoding, format.channelCount)
        if (frameSize <= 0) {
            throw AudioSink.ConfigurationException(
                "Invalid PCM frame size for encoding=${newOutputConfig.encoding} ch=${format.channelCount}",
                format,
            )
        }

        val existingOutput = activeOutput
        val existingConfig = configuredOutputConfig
        if (existingOutput != null &&
            existingConfig != null &&
            existingOutput.canReuseAudioOutput(existingConfig, formatConfig, newOutputConfig)
        ) {
            configuredFormat = format
            configuredOutputConfig = newOutputConfig
            pcmFrameSize = frameSize
            applyRuntimeProperties(existingOutput)
            if (playing) {
                existingOutput.play()
            }
            return
        }

        releaseActiveOutput()

        val createdOutput = try {
            audioOutputProvider.getAudioOutput(newOutputConfig)
        } catch (e: AudioOutputProvider.InitializationException) {
            throw AudioSink.ConfigurationException(e, format)
        }

        createdOutput.addListener(outputListener)
        applyRuntimeProperties(createdOutput)

        activeOutput = createdOutput
        configuredFormat = format
        configuredOutputConfig = newOutputConfig
        pcmFrameSize = frameSize
        submittedPcmBytes = 0L
        startMediaTimeUs = C.TIME_UNSET
        handledDiscontinuity = false
        handledEndOfStream = false

        val assignedSessionId = createdOutput.audioSessionId
        if (audioSessionId != assignedSessionId) {
            audioSessionId = assignedSessionId
            listener?.onAudioSessionIdChanged(assignedSessionId)
        }

        val trackConfig = AudioSink.AudioTrackConfig(
            newOutputConfig.encoding,
            newOutputConfig.sampleRate,
            newOutputConfig.channelMask,
            newOutputConfig.isTunneling,
            newOutputConfig.isOffload,
            newOutputConfig.bufferSize,
        )
        activeTrackConfig = trackConfig
        listener?.onAudioTrackInitialized(trackConfig)

        if (playing) {
            createdOutput.play()
        }
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        val output = activeOutput ?: return false
        if (!buffer.hasRemaining()) {
            return true
        }

        if (playing) {
            output.play()
        }

        if (startMediaTimeUs == C.TIME_UNSET) {
            startMediaTimeUs = max(0L, presentationTimeUs)
            handledDiscontinuity = false
        } else if (handledDiscontinuity) {
            val expectedPresentationTimeUs = startMediaTimeUs + submittedFramesDurationUs()
            if (kotlin.math.abs(expectedPresentationTimeUs - presentationTimeUs) > 200_000L) {
                listener?.onPositionDiscontinuity()
            }
            handledDiscontinuity = false
        }

        val remainingBefore = buffer.remaining()
        val fullyWritten = try {
            output.write(buffer, encodedAccessUnitCount, presentationTimeUs)
        } catch (e: AudioOutput.WriteException) {
            throw AudioSink.WriteException(
                e.errorCode,
                configuredFormat ?: Format.Builder().build(),
                e.isRecoverable,
            )
        }
        val writtenBytes = (remainingBefore - buffer.remaining()).coerceAtLeast(0)
        submittedPcmBytes += writtenBytes.toLong()
        return fullyWritten && !buffer.hasRemaining()
    }

    override fun play() {
        playing = true
        activeOutput?.play()
    }

    override fun pause() {
        playing = false
        activeOutput?.pause()
    }

    override fun handleDiscontinuity() {
        handledDiscontinuity = true
    }

    override fun playToEndOfStream() {
        if (!handledEndOfStream) {
            handledEndOfStream = true
            activeOutput?.stop()
        }
    }

    override fun isEnded(): Boolean {
        val output = activeOutput ?: return true
        return handledEndOfStream && !hasPendingDataFor(output)
    }

    override fun hasPendingData(): Boolean {
        val output = activeOutput ?: return false
        return hasPendingDataFor(output)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val output = activeOutput ?: return AudioSink.CURRENT_POSITION_NOT_SET
        if (startMediaTimeUs == C.TIME_UNSET || submittedPcmBytes == 0L) {
            return AudioSink.CURRENT_POSITION_NOT_SET
        }
        return startMediaTimeUs + output.positionUs
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        this.playbackParameters = playbackParameters
        if (configuredOutputConfig?.usePlaybackParameters == true) {
            activeOutput?.setPlaybackParameters(playbackParameters)
        }
    }

    override fun getPlaybackParameters(): PlaybackParameters = playbackParameters

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        this.skipSilenceEnabled = skipSilenceEnabled
    }

    override fun getSkipSilenceEnabled(): Boolean = false

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        this.audioAttributes = audioAttributes
    }

    override fun getAudioAttributes(): AudioAttributes = audioAttributes

    override fun getAudioCapabilities(): AudioCapabilities? =
        (audioOutputProvider as? AudioTrackAudioOutputProvider)?.audioCapabilities

    override fun setAudioSessionId(audioSessionId: Int) {
        this.audioSessionId = audioSessionId
    }

    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) {
        this.auxEffectInfo = auxEffectInfo
        val output = activeOutput ?: return
        if (appliedAuxEffectInfo == auxEffectInfo) return
        appliedAuxEffectInfo = auxEffectInfo
        if (auxEffectInfo.effectId != AuxEffectInfo.NO_AUX_EFFECT_ID) {
            output.attachAuxEffect(auxEffectInfo.effectId)
            output.setAuxEffectSendLevel(auxEffectInfo.sendLevel)
        } else {
            output.setAuxEffectSendLevel(0f)
        }
    }

    override fun setPreferredDevice(audioDeviceInfo: AudioDeviceInfo?) {
        this.preferredDevice = audioDeviceInfo
        activeOutput?.setPreferredDevice(audioDeviceInfo)
    }

    override fun setVirtualDeviceId(virtualDeviceId: Int) {
        this.virtualDeviceId = virtualDeviceId
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        this.outputStreamOffsetUs = outputStreamOffsetUs
    }

    override fun getAudioTrackBufferSizeUs(): Long {
        val cfg = configuredOutputConfig ?: return C.TIME_UNSET
        if (cfg.sampleRate <= 0 || pcmFrameSize <= 0) return C.TIME_UNSET
        return Util.sampleCountToDurationUs((cfg.bufferSize / pcmFrameSize).toLong(), cfg.sampleRate)
    }

    override fun enableTunnelingV21() {
        // Not used in bit-perfect linear PCM mode.
    }

    override fun disableTunneling() {
        // Not used in bit-perfect linear PCM mode.
    }

    override fun setOffloadMode(offloadMode: Int) {
        // Bit-perfect PCM playback never enables compressed offload.
    }

    override fun setVolume(volume: Float) {
        this.volume = volume
        val output = activeOutput ?: return
        if (appliedVolume == volume) return
        appliedVolume = volume
        output.setVolume(volume)
    }

    override fun flush() {
        submittedPcmBytes = 0L
        startMediaTimeUs = C.TIME_UNSET
        handledDiscontinuity = false
        handledEndOfStream = false
        activeOutput?.flush()
    }

    override fun reset() {
        playing = false
        submittedPcmBytes = 0L
        startMediaTimeUs = C.TIME_UNSET
        handledDiscontinuity = false
        handledEndOfStream = false
        configuredFormat = null
        configuredOutputConfig = null
        pcmFrameSize = 0
        releaseActiveOutput()
    }

    override fun release() {
        reset()
        audioOutputProvider.release()
    }

    private fun releaseActiveOutput() {
        val output = activeOutput ?: return
        activeOutput = null
        appliedVolume = null
        appliedAuxEffectInfo = null
        output.removeListener(outputListener)
        val releasedTrackConfig = activeTrackConfig
        activeTrackConfig = null
        runCatching { output.release() }
        if (releasedTrackConfig != null) {
            listener?.onAudioTrackReleased(releasedTrackConfig)
        }
    }

    private fun buildFormatConfig(
        format: Format,
        preferredBufferSize: Int,
    ): AudioOutputProvider.FormatConfig {
        val resolvedBufferSize = if (preferredBufferSize > 0) {
            preferredBufferSize
        } else {
            computeJitterSafeBufferSize(format)
        }
        return AudioOutputProvider.FormatConfig.Builder(format)
            .setAudioAttributes(audioAttributes)
            .setPreferredDevice(preferredDevice)
            .setEnableHighResolutionPcmOutput(true)
            .setEnablePlaybackParameters(playbackParameters != PlaybackParameters.DEFAULT)
            .setEnableOffload(false)
            .setAudioSessionId(audioSessionId)
            .setVirtualDeviceId(virtualDeviceId)
            .setPreferredBufferSize(resolvedBufferSize)
            .build()
    }

    private fun computeJitterSafeBufferSize(format: Format): Int {
        val sampleRate = format.sampleRate
        val channelCount = format.channelCount
        val encoding = format.pcmEncoding
        if (sampleRate <= 0 || channelCount <= 0) return 0
        val frameSize = Util.getPcmFrameSize(encoding, channelCount)
        if (frameSize <= 0) return 0
        val channelConfig = Util.getAudioTrackChannelConfig(channelCount)
        if (channelConfig == android.media.AudioFormat.CHANNEL_INVALID) return 0
        val minBytes = runCatching {
            AudioTrack.getMinBufferSize(sampleRate, channelConfig, encoding)
        }.getOrDefault(0)
        if (minBytes <= 0) return 0
        val targetBytes = ((sampleRate.toLong() * TARGET_BUFFER_DURATION_MS) / 1000L * frameSize)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val maxBytes = ((sampleRate.toLong() * MAX_BUFFER_DURATION_MS) / 1000L * frameSize)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
            .coerceAtLeast(minBytes)
        val clamped = maxOf(minBytes * 4, targetBytes).coerceIn(minBytes, maxBytes)
        return ((clamped + frameSize - 1) / frameSize) * frameSize
    }

    private fun applyRuntimeProperties(output: AudioOutput) {
        output.setVolume(volume)
        appliedVolume = volume
        output.setPreferredDevice(preferredDevice)
        playerId?.let { output.setPlayerId(it) }
        if (configuredOutputConfig?.usePlaybackParameters == true) {
            output.setPlaybackParameters(playbackParameters)
        }
        if (auxEffectInfo.effectId != AuxEffectInfo.NO_AUX_EFFECT_ID) {
            output.attachAuxEffect(auxEffectInfo.effectId)
            output.setAuxEffectSendLevel(auxEffectInfo.sendLevel)
            appliedAuxEffectInfo = auxEffectInfo
        } else {
            appliedAuxEffectInfo = auxEffectInfo
        }
    }

    private fun hasPendingDataFor(output: AudioOutput): Boolean {
        if (pcmFrameSize <= 0 || submittedPcmBytes <= 0L) return false
        val writtenFrames = submittedPcmBytes / pcmFrameSize
        val playedFrames = Util.durationUsToSampleCount(output.positionUs, output.sampleRate)
        if (writtenFrames <= playedFrames) return false
        val rawTrack = (output as? AudioTrackAudioOutput)?.audioTrack
        if (rawTrack != null &&
            handledEndOfStream &&
            rawTrack.playState == AudioTrack.PLAYSTATE_STOPPED
        ) {
            return false
        }
        return true
    }

    private fun submittedFramesDurationUs(): Long {
        val rate = configuredOutputConfig?.sampleRate ?: return 0L
        if (rate <= 0 || pcmFrameSize <= 0) return 0L
        return Util.sampleCountToDurationUs(submittedPcmBytes / pcmFrameSize, rate)
    }

    private fun isSupportedLinearPcm(format: Format): Boolean {
        val mime = format.sampleMimeType
        if (mime != null && mime != MimeTypes.AUDIO_RAW) return false
        if (!Util.isEncodingLinearPcm(format.pcmEncoding)) return false
        if (format.channelCount !in 1..PrecisionAudioSink.MAX_CHANNELS) return false
        if (format.sampleRate <= 0) return false
        val minApi = when (format.pcmEncoding) {
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT -> Build.VERSION_CODES.S
            else -> Build.VERSION_CODES.LOLLIPOP
        }
        return Build.VERSION.SDK_INT >= minApi
    }

    private companion object {
        const val TARGET_BUFFER_DURATION_MS = 400L
        const val MAX_BUFFER_DURATION_MS = 750L
    }
}
