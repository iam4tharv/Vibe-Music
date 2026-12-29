/*
 * Copyright (C) 2026 Vibe Music Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */

package com.music.vibe.playback

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import com.music.vibe.data.settings.OutputPcmMode
import com.music.vibe.playback.audio.BitPerfectBadgeState
import com.music.vibe.playback.audio.BitPerfectLockState
import com.music.vibe.playback.audio.DirectAudioProbe
import com.music.vibe.playback.audio.FallbackReason
import com.music.vibe.playback.audio.OutputNegotiationResult
import com.music.vibe.playback.audio.PcmEncoding
import com.music.vibe.playback.audio.PcmHashVerifier
import com.music.vibe.playback.audio.TransportType
import com.music.vibe.playback.audio.bluetooth.BluetoothTelemetry
import com.music.vibe.playback.audio.usb.DirectUsbProbeResult
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Live facts about the Android output route and negotiated audio pipeline,
 * kept separate from source-format statistics.
 */
object AudioOutputStatus {
    data class Snapshot(
        val sink: String = "AudioTrack",
        val requestedPcmMode: OutputPcmMode = OutputPcmMode.FLOAT_32,
        val deviceName: String = "System default",
        val activeDeviceId: Int? = null,
        val sampleRatesHz: IntArray = IntArray(0),
        val encodings: IntArray = IntArray(0),
        val isUsb: Boolean = false,
        val routeKind: AudioRouting.Kind = AudioRouting.Kind.PHONE,
        val requestedTransportType: TransportType = TransportType.AUDIO_TRACK,
        val transportType: TransportType = TransportType.AUDIO_TRACK,
        val actualEncoding: Int? = null,
        val actualSampleRateHz: Int? = null,
        val sourceSampleRateHz: Int? = null,
        val resamplerActive: Boolean = false,
        val resamplerType: String? = null,
        val resamplerCutoffHz: Int? = null,
        val bitPerfectMixerSupported: Boolean = false,
        val bitPerfectMixerActive: Boolean = false,
        val floatFallback: Boolean = false,
        val fallbackReason: FallbackReason = FallbackReason.NONE,
        val fallbackDetail: String? = null,
        val systemMixerRateHz: Int? = null,
        val decoderName: String? = null,
        val bufferSize: Int? = null,
        val decoderOutputEncoding: String? = null,
        val dspFormat: String = "Float32",
        val dspAvailable: Boolean = true,
        val directUsbProbe: DirectUsbProbeResult? = null,
        val directSupport: DirectAudioProbe.DirectSupport? = null,
        val directPlaybackSupported: Boolean = false,
        val directPlaybackSelected: Boolean = false,
        val directPlaybackRequested: Boolean = false,
        val directPlaybackActual: Boolean = false,
        val directPlaybackRejected: Boolean = false,
        val directPlaybackDetail: String? = null,
        val halFormat: String? = null,
        val usbEndpointFormat: String? = null,
        val bluetoothTelemetry: BluetoothTelemetry? = null,
        val bluetoothProfile: String? = null,
        val negotiationResult: OutputNegotiationResult? = null,
        val outputExact: Boolean = false,
        val outputExactDetail: String? = null,
        val loudnessGainDb: Float? = null,
        val loudnessLufs: Float? = null,
        val pcmVerification: PcmHashVerifier.VerificationSnapshot = PcmHashVerifier.VerificationSnapshot(),
        val bitPerfectLocks: BitPerfectLockState = BitPerfectLockState(),
        val badgeState: BitPerfectBadgeState = BitPerfectBadgeState.OFF,
        val isIsochronousUsbActive: Boolean = false,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Snapshot) return false
            return sink == other.sink &&
                requestedPcmMode == other.requestedPcmMode &&
                deviceName == other.deviceName &&
                activeDeviceId == other.activeDeviceId &&
                sampleRatesHz.contentEquals(other.sampleRatesHz) &&
                encodings.contentEquals(other.encodings) &&
                isUsb == other.isUsb &&
                routeKind == other.routeKind &&
                requestedTransportType == other.requestedTransportType &&
                transportType == other.transportType &&
                actualEncoding == other.actualEncoding &&
                actualSampleRateHz == other.actualSampleRateHz &&
                sourceSampleRateHz == other.sourceSampleRateHz &&
                resamplerActive == other.resamplerActive &&
                resamplerType == other.resamplerType &&
                resamplerCutoffHz == other.resamplerCutoffHz &&
                bitPerfectMixerSupported == other.bitPerfectMixerSupported &&
                bitPerfectMixerActive == other.bitPerfectMixerActive &&
                floatFallback == other.floatFallback &&
                fallbackReason == other.fallbackReason &&
                fallbackDetail == other.fallbackDetail &&
                systemMixerRateHz == other.systemMixerRateHz &&
                decoderName == other.decoderName &&
                bufferSize == other.bufferSize &&
                decoderOutputEncoding == other.decoderOutputEncoding &&
                dspFormat == other.dspFormat &&
                dspAvailable == other.dspAvailable &&
                directUsbProbe == other.directUsbProbe &&
                directSupport == other.directSupport &&
                directPlaybackSupported == other.directPlaybackSupported &&
                directPlaybackSelected == other.directPlaybackSelected &&
                directPlaybackRequested == other.directPlaybackRequested &&
                directPlaybackActual == other.directPlaybackActual &&
                directPlaybackRejected == other.directPlaybackRejected &&
                directPlaybackDetail == other.directPlaybackDetail &&
                halFormat == other.halFormat &&
                usbEndpointFormat == other.usbEndpointFormat &&
                bluetoothTelemetry == other.bluetoothTelemetry &&
                bluetoothProfile == other.bluetoothProfile &&
                negotiationResult == other.negotiationResult &&
                outputExact == other.outputExact &&
                outputExactDetail == other.outputExactDetail &&
                loudnessGainDb == other.loudnessGainDb &&
                loudnessLufs == other.loudnessLufs &&
                pcmVerification == other.pcmVerification &&
                bitPerfectLocks == other.bitPerfectLocks &&
                badgeState == other.badgeState &&
                isIsochronousUsbActive == other.isIsochronousUsbActive
        }

        override fun hashCode(): Int {
            var result = sink.hashCode()
            result = 31 * result + requestedPcmMode.hashCode()
            result = 31 * result + deviceName.hashCode()
            result = 31 * result + (activeDeviceId ?: 0)
            result = 31 * result + sampleRatesHz.contentHashCode()
            result = 31 * result + encodings.contentHashCode()
            result = 31 * result + isUsb.hashCode()
            result = 31 * result + routeKind.hashCode()
            result = 31 * result + requestedTransportType.hashCode()
            result = 31 * result + transportType.hashCode()
            result = 31 * result + (actualEncoding ?: 0)
            result = 31 * result + (actualSampleRateHz ?: 0)
            result = 31 * result + (sourceSampleRateHz ?: 0)
            result = 31 * result + resamplerActive.hashCode()
            result = 31 * result + (resamplerType?.hashCode() ?: 0)
            result = 31 * result + (resamplerCutoffHz ?: 0)
            result = 31 * result + bitPerfectMixerSupported.hashCode()
            result = 31 * result + bitPerfectMixerActive.hashCode()
            result = 31 * result + floatFallback.hashCode()
            result = 31 * result + fallbackReason.hashCode()
            result = 31 * result + (fallbackDetail?.hashCode() ?: 0)
            result = 31 * result + (systemMixerRateHz ?: 0)
            result = 31 * result + (decoderName?.hashCode() ?: 0)
            result = 31 * result + (bufferSize ?: 0)
            result = 31 * result + (decoderOutputEncoding?.hashCode() ?: 0)
            result = 31 * result + dspFormat.hashCode()
            result = 31 * result + dspAvailable.hashCode()
            result = 31 * result + (directUsbProbe?.hashCode() ?: 0)
            result = 31 * result + (directSupport?.hashCode() ?: 0)
            result = 31 * result + directPlaybackSupported.hashCode()
            result = 31 * result + directPlaybackSelected.hashCode()
            result = 31 * result + directPlaybackRequested.hashCode()
            result = 31 * result + directPlaybackActual.hashCode()
            result = 31 * result + directPlaybackRejected.hashCode()
            result = 31 * result + (directPlaybackDetail?.hashCode() ?: 0)
            result = 31 * result + (halFormat?.hashCode() ?: 0)
            result = 31 * result + (usbEndpointFormat?.hashCode() ?: 0)
            result = 31 * result + (bluetoothTelemetry?.hashCode() ?: 0)
            result = 31 * result + (bluetoothProfile?.hashCode() ?: 0)
            result = 31 * result + (negotiationResult?.hashCode() ?: 0)
            result = 31 * result + outputExact.hashCode()
            result = 31 * result + (outputExactDetail?.hashCode() ?: 0)
            result = 31 * result + (loudnessGainDb?.hashCode() ?: 0)
            result = 31 * result + (loudnessLufs?.hashCode() ?: 0)
            result = 31 * result + pcmVerification.hashCode()
            result = 31 * result + bitPerfectLocks.hashCode()
            result = 31 * result + badgeState.hashCode()
            result = 31 * result + isIsochronousUsbActive.hashCode()
            return result
        }
    }

    val current = MutableStateFlow(Snapshot())

    fun publish(
        manager: AudioManager,
        requestedPcmMode: OutputPcmMode,
        preferred: AudioDeviceInfo?,
        floatEnabled: Boolean,
        routeKind: AudioRouting.Kind? = null,
        directUsbProbe: DirectUsbProbeResult? = null,
        directSupport: DirectAudioProbe.DirectSupport? = null,
        bluetoothTelemetry: BluetoothTelemetry? = null,
        systemMixerRateHz: Int? = null,
    ) {
        val device = preferred ?: manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.isSink }
        val isUsbDevice = device?.type in setOf(
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
        )
        val computedRouteKind = routeKind ?: when {
            isUsbDevice -> AudioRouting.Kind.USB
            device?.type in setOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,
                AudioDeviceInfo.TYPE_BLE_BROADCAST,
                AudioDeviceInfo.TYPE_HEARING_AID,
            ) -> AudioRouting.Kind.BLUETOOTH
            device?.type in setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_LINE_ANALOG,
                AudioDeviceInfo.TYPE_AUX_LINE,
            ) -> AudioRouting.Kind.WIRED
            device?.type in setOf(
                AudioDeviceInfo.TYPE_HDMI,
                AudioDeviceInfo.TYPE_HDMI_ARC,
            ) -> AudioRouting.Kind.HDMI
            else -> AudioRouting.Kind.PHONE
        }

        val bluetoothProfile = when (device?.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "A2DP"
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
            -> "LE Audio"
            AudioDeviceInfo.TYPE_HEARING_AID -> "Hearing Aid"
            else -> null
        }

        val isAAudioActive = com.music.vibe.playback.audio.AudioNativeBridge.isInitialized ||
            com.music.vibe.playback.audio.aaudio.AAudioDirectEngine.isInitialized
        val isAAudioExclusive = (com.music.vibe.playback.audio.AudioNativeBridge.isInitialized && com.music.vibe.playback.audio.AudioNativeBridge.isExclusive()) ||
            com.music.vibe.playback.audio.aaudio.AAudioDirectEngine.isExclusive
        val isBitPerfectApi = directSupport?.isBitPerfectMixerActive == true || directSupport?.isBitPerfectMixerSupported == true
        val isDirectUsbViable = directUsbProbe?.isViable == true && isUsbDevice
        val isDirectAudioTrack = directSupport?.isDirectSupported == true && computedRouteKind != AudioRouting.Kind.PHONE
        val transport = when {
            isAAudioActive && isAAudioExclusive -> TransportType.AAUDIO_EXCLUSIVE
            isAAudioActive -> TransportType.AAUDIO_SHARED
            isUsbDevice && isBitPerfectApi -> TransportType.BIT_PERFECT_USB
            isDirectUsbViable -> TransportType.DIRECT_USB
            isDirectAudioTrack -> TransportType.AUDIO_TRACK_DIRECT
            else -> TransportType.AUDIO_TRACK
        }

        val supportsRequestedHighRes = floatEnabled ||
            directSupport?.supportsPcm32 == true ||
            directSupport?.supportsPcm24 == true ||
            isBitPerfectApi ||
            isDirectUsbViable
        val fallback = requestedPcmMode == OutputPcmMode.FLOAT_32 && !supportsRequestedHighRes
        val (reason, detail) = when {
            isBitPerfectApi || isDirectUsbViable -> Pair(FallbackReason.NONE, null)
            computedRouteKind == AudioRouting.Kind.PHONE && fallback ->
                Pair(FallbackReason.ROUTE_LIMITATION, "Speaker output capped at 16-bit to avoid OEM mixer distortion")
            computedRouteKind == AudioRouting.Kind.USB && fallback ->
                Pair(
                    if (directUsbProbe?.isViable == false) FallbackReason.DIRECT_USB_UNAVAILABLE else FallbackReason.ROUTE_LIMITATION,
                    directUsbProbe?.diagnosticReason ?: "USB route does not advertise high-res or Float32 output",
                )
            computedRouteKind == AudioRouting.Kind.BLUETOOTH && fallback -> {
                val btCode = bluetoothTelemetry?.codecName?.let { " ($it)" }.orEmpty()
                Pair(FallbackReason.ROUTE_LIMITATION, "Bluetooth route$btCode does not advertise Float32 output")
            }
            fallback ->
                Pair(FallbackReason.ROUTE_LIMITATION, "${computedRouteKind.name} route does not advertise high-res or Float32")
            else ->
                Pair(FallbackReason.NONE, null)
        }

        val baseSnapshot = current.value.copy(
            requestedPcmMode = requestedPcmMode,
            deviceName = device?.productName?.toString()?.ifBlank { null } ?: "System default",
            activeDeviceId = device?.id,
            sampleRatesHz = device?.sampleRates ?: IntArray(0),
            encodings = device?.encodings ?: IntArray(0),
            isUsb = isUsbDevice,
            bluetoothProfile = bluetoothProfile,
            routeKind = computedRouteKind,
            requestedTransportType = transport,
            transportType = transport,
            bitPerfectMixerSupported = directSupport?.isBitPerfectMixerSupported == true,
            bitPerfectMixerActive = directSupport?.isBitPerfectMixerActive == true,
            floatFallback = fallback,
            fallbackReason = reason,
            fallbackDetail = detail,
            systemMixerRateHz = systemMixerRateHz ?: if (isUsbDevice && !isDirectAudioTrack && !isDirectUsbViable && !isBitPerfectApi) 48000 else null,
            directUsbProbe = directUsbProbe,
            directSupport = directSupport,
            directPlaybackSupported = directSupport?.isDirectSupported == true,
            directPlaybackSelected = isDirectAudioTrack || isBitPerfectApi,
            directPlaybackDetail = directSupport?.description,
            bluetoothTelemetry = bluetoothTelemetry,
        )
        current.value = evaluateActualPath(baseSnapshot)
    }

    fun publishNegotiation(result: OutputNegotiationResult) {
        val baseSnapshot = current.value.copy(
            negotiationResult = result,
            routeKind = result.route.kind,
            requestedTransportType = result.output.transport,
            transportType = result.output.transport,
            directPlaybackSupported = result.route.directSupport.isDirectSupported,
            directPlaybackSelected = result.output.isDirect && result.output.transport != TransportType.DIRECT_USB,
            directPlaybackDetail = result.route.directSupport.description,
            directSupport = result.route.directSupport,
            bitPerfectMixerSupported = result.route.directSupport.isBitPerfectMixerSupported,
            bitPerfectMixerActive = result.route.directSupport.isBitPerfectMixerActive,
            deviceName = if (result.route.deviceName.isNotBlank()) result.route.deviceName else current.value.deviceName,
            isUsb = result.route.kind == AudioRouting.Kind.USB,
            sampleRatesHz = if (result.route.advertisedSampleRates.isNotEmpty()) {
                result.route.advertisedSampleRates.toIntArray()
            } else {
                current.value.sampleRatesHz
            },
            encodings = if (result.route.advertisedEncodings.isNotEmpty()) {
                result.route.advertisedEncodings.toIntArray()
            } else {
                current.value.encodings
            },
            bluetoothProfile = if (result.route.kind == AudioRouting.Kind.BLUETOOTH) current.value.bluetoothProfile else null,
            bluetoothTelemetry = if (result.route.kind == AudioRouting.Kind.BLUETOOTH) result.route.bluetoothTelemetry else null,
            fallbackReason = result.output.fallbackReason,
            fallbackDetail = result.output.fallbackDetail,
            systemMixerRateHz = result.output.systemMixerRateHz,
        )
        current.value = evaluateActualPath(baseSnapshot)
    }

    fun onTrackTransition() {
        current.value = current.value.copy(
            decoderName = null,
            decoderOutputEncoding = null,
            outputExact = false,
            outputExactDetail = null,
            loudnessGainDb = null,
            loudnessLufs = null,
        )
    }

    fun publishDecoder(decoderName: String?) {
        current.value = current.value.copy(decoderName = decoderName)
    }

    fun publishDsp(
        decoderOutputEncoding: String?,
        dspFormat: String = "Float32",
        dspAvailable: Boolean = true,
    ) {
        current.value = current.value.copy(
            decoderOutputEncoding = decoderOutputEncoding,
            dspFormat = dspFormat,
            dspAvailable = dspAvailable,
        )
    }

    fun publishResampler(
        sourceRateHz: Int,
        outputRateHz: Int,
        active: Boolean,
        type: String?,
        cutoffHz: Int?,
    ) {
        current.value = current.value.copy(
            sourceSampleRateHz = sourceRateHz.takeIf { it > 0 },
            actualSampleRateHz = outputRateHz.takeIf { it > 0 } ?: current.value.actualSampleRateHz,
            resamplerActive = active,
            resamplerType = type,
            resamplerCutoffHz = cutoffHz,
        )
    }

    fun publishOutputExactness(exact: Boolean, detail: String?) {
        current.value = current.value.copy(
            outputExact = exact,
            outputExactDetail = detail,
        )
    }

    fun publishLoudness(gainDb: Float?, lufs: Float?) {
        val snapshot = current.value
        if (snapshot.loudnessGainDb == gainDb && snapshot.loudnessLufs == lufs) return
        current.value = snapshot.copy(loudnessGainDb = gainDb, loudnessLufs = lufs)
    }

    fun publishPcmVerification(verification: PcmHashVerifier.VerificationSnapshot) {
        val snap = current.value.copy(pcmVerification = verification)
        current.value = snap.copy(badgeState = computeBadgeState(snap))
    }

    fun publishBitPerfectLocks(locks: BitPerfectLockState) {
        val snap = current.value.copy(bitPerfectLocks = locks)
        current.value = snap.copy(badgeState = computeBadgeState(snap))
    }

    fun publishIsochronousUsbActive(active: Boolean) {
        val snap = current.value.copy(isIsochronousUsbActive = active)
        current.value = snap.copy(badgeState = computeBadgeState(snap))
    }

    fun publishBitPerfectMixerActive(active: Boolean, detail: String? = null) {
        val snap = current.value.copy(
            bitPerfectMixerActive = active,
            fallbackReason = if (active) FallbackReason.NONE else current.value.fallbackReason,
            fallbackDetail = if (active) null else (detail ?: current.value.fallbackDetail),
        )
        current.value = snap.copy(badgeState = computeBadgeState(snap))
    }

    fun publishBitPerfectMixerRevoked(detail: String) {
        val snap = current.value.copy(
            bitPerfectMixerActive = false,
            fallbackReason = FallbackReason.OS_LIMITATION,
            fallbackDetail = detail,
        )
        current.value = snap.copy(badgeState = computeBadgeState(snap))
    }

    /** Optional hook registered by the active sink so the UI "Reset Counters" action clears it. */
    @Volatile
    var onResetPcmVerifier: (() -> Unit)? = null

    fun resetPcmVerification() {
        onResetPcmVerifier?.invoke()
        val snap = current.value.copy(pcmVerification = PcmHashVerifier.VerificationSnapshot())
        current.value = snap.copy(badgeState = computeBadgeState(snap))
    }

    internal fun computeBadgeState(snapshot: Snapshot): BitPerfectBadgeState {
        if (!snapshot.bitPerfectLocks.strictModeEnabled) return BitPerfectBadgeState.OFF
        val verification = snapshot.pcmVerification
        if (verification.hasData && !verification.hashesMatch) {
            return BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED
        }
        val hardwareBypassActive = snapshot.bitPerfectMixerActive ||
            snapshot.isIsochronousUsbActive ||
            snapshot.transportType == TransportType.AAUDIO_EXCLUSIVE ||
            snapshot.transportType == TransportType.DIRECT_USB ||
            (snapshot.transportType == TransportType.AUDIO_TRACK_DIRECT && snapshot.directPlaybackActual)
        val noResample = !snapshot.resamplerActive &&
            (snapshot.sourceSampleRateHz == null ||
                snapshot.actualSampleRateHz == null ||
                snapshot.sourceSampleRateHz == snapshot.actualSampleRateHz)
        return when {
            hardwareBypassActive &&
                noResample &&
                snapshot.bitPerfectLocks.allLocksEngaged &&
                snapshot.outputExact &&
                (!verification.hasData || verification.hashesMatch) ->
                BitPerfectBadgeState.VERIFIED_BIT_PERFECT
            snapshot.bitPerfectLocks.allLocksEngaged &&
                (!verification.hasData || verification.hashesMatch) ->
                BitPerfectBadgeState.APP_EXACT_OS_FALLBACK
            else ->
                BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED
        }
    }

    fun publishAudioTrack(encoding: Int, sampleRateHz: Int, bufferSize: Int? = null) {
        val snap = current.value
        val isHighResOrFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT ||
            encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED ||
            encoding == AudioFormat.ENCODING_PCM_32BIT
        val intentionalDirect16 = encoding == AudioFormat.ENCODING_PCM_16BIT &&
            snap.negotiationResult?.output?.let {
                it.encoding == PcmEncoding.PCM_16BIT && it.fallbackReason == FallbackReason.NONE
            } == true
        val baseSnapshot = snap.copy(
            actualEncoding = encoding,
            actualSampleRateHz = sampleRateHz,
            bufferSize = bufferSize ?: snap.bufferSize,
            floatFallback = snap.requestedPcmMode == OutputPcmMode.FLOAT_32 &&
                !isHighResOrFloat &&
                !intentionalDirect16,
        )
        current.value = evaluateActualPath(baseSnapshot)
    }

    internal fun evaluateActualPath(snapshot: Snapshot): Snapshot {
        if (snapshot.transportType == TransportType.DIRECT_USB ||
            snapshot.requestedTransportType == TransportType.DIRECT_USB
        ) {
            return snapshot.copy(
                transportType = TransportType.DIRECT_USB,
                directPlaybackRequested = true,
                directPlaybackActual = true,
                directPlaybackRejected = false,
                directPlaybackSelected = false,
                systemMixerRateHz = null,
                halFormat = null,
            )
        }

        if (snapshot.transportType == TransportType.BIT_PERFECT_USB ||
            snapshot.requestedTransportType == TransportType.BIT_PERFECT_USB ||
            snapshot.bitPerfectMixerActive
        ) {
            return snapshot.copy(
                transportType = TransportType.BIT_PERFECT_USB,
                directPlaybackRequested = true,
                directPlaybackActual = true,
                directPlaybackRejected = false,
                directPlaybackSelected = true,
                systemMixerRateHz = null,
                halFormat = null,
            )
        }

        val directSupport = snapshot.directSupport
            ?: snapshot.negotiationResult?.route?.directSupport

        val directSupported = directSupport?.isDirectSupported == true

        val requestedDirect = snapshot.requestedTransportType == TransportType.AUDIO_TRACK_DIRECT ||
            snapshot.directPlaybackSelected ||
            snapshot.negotiationResult?.output?.isDirect == true ||
            (directSupported && snapshot.routeKind != AudioRouting.Kind.PHONE)

        val sampleRate = snapshot.actualSampleRateHz
            ?: snapshot.negotiationResult?.output?.sampleRateHz
            ?: snapshot.negotiationResult?.source?.sampleRateHz

        val encoding = snapshot.actualEncoding
            ?: when (snapshot.negotiationResult?.output?.encoding) {
                PcmEncoding.PCM_FLOAT -> AudioFormat.ENCODING_PCM_FLOAT
                PcmEncoding.PCM_24BIT_PACKED -> AudioFormat.ENCODING_PCM_24BIT_PACKED
                PcmEncoding.PCM_32BIT -> AudioFormat.ENCODING_PCM_32BIT
                PcmEncoding.PCM_16BIT -> AudioFormat.ENCODING_PCM_16BIT
                null -> null
            }

        val sampleRates = if (snapshot.sampleRatesHz.isNotEmpty()) {
            snapshot.sampleRatesHz
        } else {
            snapshot.negotiationResult?.route?.advertisedSampleRates?.toIntArray() ?: intArrayOf()
        }
        val encodings = if (snapshot.encodings.isNotEmpty()) {
            snapshot.encodings
        } else {
            snapshot.negotiationResult?.route?.advertisedEncodings?.toIntArray() ?: intArrayOf()
        }

        val rateMatchesDescriptors = sampleRates.isEmpty() ||
            sampleRate == null ||
            sampleRates.contains(sampleRate)
        val encodingMatchesDescriptors = encodings.isEmpty() ||
            encoding == null ||
            encodings.contains(encoding)

        val defaultMixerRate = snapshot.systemMixerRateHz ?: 48000

        return when (snapshot.routeKind) {
            AudioRouting.Kind.PHONE -> {
                snapshot.copy(
                    transportType = TransportType.AUDIO_TRACK,
                    directPlaybackRequested = false,
                    directPlaybackActual = false,
                    directPlaybackRejected = false,
                    directPlaybackSelected = false,
                    systemMixerRateHz = defaultMixerRate,
                    halFormat = "PCM24 packed",
                    usbEndpointFormat = null,
                )
            }
            AudioRouting.Kind.USB -> {
                val sampleRateSupported = rateMatchesDescriptors || directSupported
                val encodingSupported = encodingMatchesDescriptors || directSupported
                val isFloatPcm = encoding == AudioFormat.ENCODING_PCM_FLOAT

                val maxUsbRate = sampleRates.maxOrNull() ?: 48000
                val usbEnc = when {
                    encodings.contains(AudioFormat.ENCODING_PCM_32BIT) -> "PCM32"
                    encodings.contains(AudioFormat.ENCODING_PCM_24BIT_PACKED) -> "PCM24"
                    encodings.contains(AudioFormat.ENCODING_PCM_FLOAT) -> "Float32"
                    encodings.contains(AudioFormat.ENCODING_PCM_16BIT) -> "PCM16"
                    else -> "PCM16"
                }
                val usbEndpointStr = "$usbEnc / $maxUsbRate Hz"

                val encodingVerifiedDirect = when (encoding) {
                    AudioFormat.ENCODING_PCM_FLOAT -> directSupport?.supportsFloat == true
                    AudioFormat.ENCODING_PCM_32BIT -> directSupport?.supportsPcm32 == true
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> directSupport?.supportsPcm24 == true
                    AudioFormat.ENCODING_PCM_16BIT -> directSupport?.supportsPcm16 == true || directSupported
                    null -> directSupported
                    else -> directSupported
                }

                val isGenuineDirect = requestedDirect &&
                    directSupported &&
                    sampleRateSupported &&
                    encodingSupported &&
                    encodingVerifiedDirect

                if (snapshot.isIsochronousUsbActive) {
                    snapshot.copy(
                        transportType = TransportType.DIRECT_USB,
                        directPlaybackRequested = true,
                        directPlaybackActual = true,
                        directPlaybackRejected = false,
                        directPlaybackSelected = true,
                        systemMixerRateHz = null,
                        halFormat = null,
                        usbEndpointFormat = usbEndpointStr,
                        fallbackReason = FallbackReason.NONE,
                        fallbackDetail = null,
                    )
                } else if (isGenuineDirect) {
                    snapshot.copy(
                        transportType = TransportType.AUDIO_TRACK_DIRECT,
                        directPlaybackRequested = true,
                        directPlaybackActual = true,
                        directPlaybackRejected = false,
                        directPlaybackSelected = true,
                        systemMixerRateHz = null,
                        halFormat = null,
                        usbEndpointFormat = usbEndpointStr,
                    )
                } else if (requestedDirect || directSupported) {
                    snapshot.copy(
                        transportType = TransportType.AUDIO_TRACK,
                        directPlaybackRequested = true,
                        directPlaybackActual = false,
                        directPlaybackRejected = true,
                        directPlaybackSelected = false,
                        systemMixerRateHz = defaultMixerRate,
                        halFormat = "PCM24 packed",
                        usbEndpointFormat = usbEndpointStr,
                        fallbackReason = FallbackReason.ROUTE_LIMITATION,
                        fallbackDetail = "Direct playback unavailable for active USB device",
                    )
                } else {
                    snapshot.copy(
                        transportType = TransportType.AUDIO_TRACK,
                        directPlaybackRequested = false,
                        directPlaybackActual = false,
                        directPlaybackRejected = false,
                        directPlaybackSelected = false,
                        systemMixerRateHz = defaultMixerRate,
                        halFormat = "PCM24 packed",
                        usbEndpointFormat = usbEndpointStr,
                    )
                }
            }
            AudioRouting.Kind.BLUETOOTH -> {
                snapshot.copy(
                    transportType = TransportType.AUDIO_TRACK,
                    directPlaybackRequested = false,
                    directPlaybackActual = false,
                    directPlaybackRejected = false,
                    directPlaybackSelected = false,
                    systemMixerRateHz = defaultMixerRate,
                    halFormat = "PCM24 packed",
                    usbEndpointFormat = null,
                )
            }
            else -> {
                val isGenuineDirect = requestedDirect &&
                    directSupported &&
                    rateMatchesDescriptors

                if (isGenuineDirect) {
                    snapshot.copy(
                        transportType = TransportType.AUDIO_TRACK_DIRECT,
                        directPlaybackRequested = true,
                        directPlaybackActual = true,
                        directPlaybackRejected = false,
                        directPlaybackSelected = true,
                        systemMixerRateHz = null,
                        halFormat = null,
                        usbEndpointFormat = null,
                    )
                } else {
                    snapshot.copy(
                        transportType = TransportType.AUDIO_TRACK,
                        directPlaybackRequested = requestedDirect,
                        directPlaybackActual = false,
                        directPlaybackRejected = requestedDirect,
                        directPlaybackSelected = false,
                        systemMixerRateHz = defaultMixerRate,
                        halFormat = "PCM24 packed",
                        usbEndpointFormat = null,
                        fallbackReason = if (requestedDirect) FallbackReason.ROUTE_LIMITATION else snapshot.fallbackReason,
                        fallbackDetail = if (requestedDirect) "Direct playback unavailable for active ${snapshot.routeKind.name} device" else snapshot.fallbackDetail,
                    )
                }
            }
        }.let { evaluated ->
            evaluated.copy(badgeState = computeBadgeState(evaluated))
        }
    }

    fun reset() {
        current.value = Snapshot()
    }

    fun encodingLabel(snapshot: Snapshot): String = when (snapshot.actualEncoding) {
        AudioFormat.ENCODING_PCM_FLOAT -> "32-bit float"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit PCM"
        AudioFormat.ENCODING_PCM_32BIT -> "32-bit PCM"
        AudioFormat.ENCODING_PCM_16BIT -> if (snapshot.floatFallback) "16-bit fallback" else "16-bit PCM"
        null -> if (snapshot.floatFallback) "16-bit fallback" else snapshot.requestedPcmMode.label
        else -> "PCM (${snapshot.actualEncoding})"
    }
}
