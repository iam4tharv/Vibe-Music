/*
 * Copyright (C) 2026 Vibe Music Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */

package com.music.vibe.playback.audio.usb

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import com.music.vibe.playback.audio.PcmEncoding
import java.nio.ByteBuffer

/**
 * Isolated abstraction for direct USB hardware audio streaming.
 *
 * Supports both true native Linux `usbdevfs` UAC 1.0/2.0 isochronous DAC streaming (via
 * [NativeUsbIsoDriver]) and bulk-endpoint USB audio devices. When direct streaming is inactive,
 * unavailable, or unpermitted, Vibe Music cleanly falls back to
 * [com.music.vibe.playback.audio.PrecisionAudioSink] and AudioTrack/AAudio.
 */
interface DirectAudioOutput {

    /** Whether direct hardware streaming is active and ready to accept audio frames. */
    val isActive: Boolean

    /** True when the active stream uses the native UAC isochronous driver. */
    val isIsochronousActive: Boolean get() = false

    /** Exact PCM encoding accepted by the active USB alternate setting, when known. */
    val activeEncoding: PcmEncoding? get() = null

    /** Current hardware probe diagnosis. */
    val probeResult: DirectUsbProbeResult

    fun configure(
        sampleRate: Int,
        channelCount: Int,
        encoding: PcmEncoding,
    ): Boolean

    fun write(buffer: ByteBuffer): Int

    fun flush()

    fun release()
}

/**
 * Userspace USB Audio Class (UAC 1.0 / UAC 2.0) driver.
 *
 * Priority:
 * 1. Native Linux `usbdevfs` isochronous URB streaming ([NativeUsbIsoDriver]) using the exact
 *    parsed UAC alternate setting, Clock Source ID, and async feedback endpoint.
 * 2. Userspace bulk endpoint transfer for non-isochronous USB audio accessories.
 */
class DefaultDirectAudioOutput(
    private val context: Context? = null,
    override var probeResult: DirectUsbProbeResult = DirectUsbProbeResult.notPresent(),
) : DirectAudioOutput {

    private var connection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var outEndpoint: UsbEndpoint? = null
    private var transferScratch = ByteArray(4096)

    @Volatile
    override var isActive: Boolean = false
        private set

    @Volatile
    override var isIsochronousActive: Boolean = false
        private set

    @Volatile
    override var activeEncoding: PcmEncoding? = null
        private set

    @Synchronized
    override fun configure(sampleRate: Int, channelCount: Int, encoding: PcmEncoding): Boolean {
        val ctx = context ?: return false
        release()

        val usbManager = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        val device = UsbDirectManager.findAudioUsbDevice(ctx) ?: return false
        probeResult = UsbDirectManager.probe(ctx)
        if (!usbManager.hasPermission(device)) {
            UsbDirectManager.requestPermissionIfNeeded(ctx)
            return false
        }

        val conn = runCatching { usbManager.openDevice(device) }.getOrNull() ?: return false

        // 1. Try native Linux usbdevfs UAC 1.0/2.0 isochronous engine first.
        if (NativeUsbIsoDriver.isLoaded && tryOpenIsochronous(conn, device, sampleRate, channelCount, encoding)) {
            connection = conn
            isActive = true
            isIsochronousActive = true
            activeEncoding = encoding
            probeResult = probeResult.copy(isInterfaceClaimed = true)
            Log.i(TAG, "Opened native USB isochronous driver for ${device.productName} @ $sampleRate Hz ($encoding)")
            return true
        }

        // 2. Fallback: bulk OUT endpoint for non-isochronous USB audio devices.
        if (tryOpenBulk(conn, device, sampleRate)) {
            connection = conn
            isActive = true
            isIsochronousActive = false
            activeEncoding = encoding
            probeResult = probeResult.copy(isInterfaceClaimed = true)
            Log.i(TAG, "Opened bulk USB Audio driver for ${device.productName} @ $sampleRate Hz")
            return true
        }

        runCatching { conn.close() }
        return false
    }

    private fun tryOpenIsochronous(
        conn: UsbDeviceConnection,
        device: UsbDevice,
        sampleRate: Int,
        channelCount: Int,
        encoding: PcmEncoding,
    ): Boolean {
        val raw = runCatching { conn.rawDescriptors }.getOrNull() ?: return false
        val alts = UacDescriptorParser.parse(raw)
        if (alts.isEmpty()) return false

        val bytesPerSample = when (encoding) {
            PcmEncoding.PCM_16BIT -> 2
            PcmEncoding.PCM_24BIT_PACKED -> 3
            PcmEncoding.PCM_32BIT, PcmEncoding.PCM_FLOAT -> 4
        }
        val selected = UacDescriptorParser.selectBestAltSetting(
            alts = alts,
            sampleRateHz = sampleRate,
            channelCount = channelCount,
            bytesPerSample = bytesPerSample,
        ) ?: return false

        // Only open exact-width matching alt settings here; widening happens cleanly upstream.
        if (selected.subslotBytes != bytesPerSample) return false

        val isHighSpeed = selected.uacVersion >= 2 || selected.outMaxPacketSize > 1023 ||
            selected.outInterval <= 4
        return NativeUsbIsoDriver.open(
            fd = conn.fileDescriptor,
            controlInterfaceNumber = selected.controlInterfaceNumber,
            streamingInterfaceNumber = selected.streamingInterfaceNumber,
            altSetting = selected.altSetting,
            outEndpointAddress = selected.outEndpointAddress,
            feedbackEndpointAddress = selected.feedbackEndpointAddress,
            maxPacketSize = selected.outMaxPacketSize,
            interval = selected.outInterval,
            uacVersion = selected.uacVersion,
            clockSourceId = selected.clockSourceId,
            sampleRateHz = sampleRate,
            channelCount = channelCount,
            bytesPerSample = bytesPerSample,
            isHighSpeed = isHighSpeed,
        )
    }

    private fun tryOpenBulk(
        conn: UsbDeviceConnection,
        device: UsbDevice,
        sampleRate: Int,
    ): Boolean {
        var bestIface: UsbInterface? = null
        var bestEndpoint: UsbEndpoint? = null
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO && iface.interfaceSubclass == 2) {
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                        ep.direction == UsbConstants.USB_DIR_OUT &&
                        (bestEndpoint == null || ep.maxPacketSize > bestEndpoint.maxPacketSize)
                    ) {
                        bestEndpoint = ep
                        bestIface = iface
                    }
                }
            }
        }
        val targetIface = bestIface ?: return false
        val targetEndpoint = bestEndpoint ?: return false

        val claimed = runCatching { conn.claimInterface(targetIface, true) }.getOrDefault(false)
        if (!claimed) return false

        runCatching { conn.setInterface(targetIface) }

        val rateBytes = byteArrayOf(
            (sampleRate and 0xFF).toByte(),
            ((sampleRate shr 8) and 0xFF).toByte(),
            ((sampleRate shr 16) and 0xFF).toByte(),
        )
        runCatching {
            conn.controlTransfer(
                0x22,
                0x01,
                0x0100,
                targetEndpoint.address,
                rateBytes,
                rateBytes.size,
                200,
            )
        }

        claimedInterface = targetIface
        outEndpoint = targetEndpoint
        return true
    }

    @Synchronized
    override fun write(buffer: ByteBuffer): Int {
        if (!isActive) return -1
        if (isIsochronousActive) {
            val written = NativeUsbIsoDriver.writeDirectBuffer(buffer)
            return if (written < 0) -1 else written
        }

        val conn = connection ?: return -1
        val ep = outEndpoint ?: return -1
        val remaining = buffer.remaining()
        if (remaining <= 0) return 0

        if (transferScratch.size < remaining) {
            transferScratch = ByteArray(remaining.coerceAtLeast(4096))
        }
        val pos = buffer.position()
        buffer.get(transferScratch, 0, remaining)

        val packetSize = ep.maxPacketSize.coerceAtLeast(192)
        var offset = 0
        while (offset < remaining) {
            val chunk = minOf(packetSize, remaining - offset)
            val written = conn.bulkTransfer(ep, transferScratch, offset, chunk, 50)
            if (written < 0) {
                buffer.position(pos + offset)
                return if (offset > 0) offset else -1
            }
            offset += chunk
        }
        return offset
    }

    @Synchronized
    override fun flush() {
        if (isIsochronousActive) {
            NativeUsbIsoDriver.flush()
        }
    }

    @Synchronized
    override fun release() {
        val wasIso = isIsochronousActive
        isActive = false
        isIsochronousActive = false
        activeEncoding = null
        if (wasIso) {
            NativeUsbIsoDriver.close()
        }
        val conn = connection
        val iface = claimedInterface
        connection = null
        claimedInterface = null
        outEndpoint = null
        if (conn != null) {
            if (iface != null) {
                runCatching { conn.releaseInterface(iface) }
            }
            runCatching { conn.close() }
        }
    }

    companion object {
        private const val TAG = "DirectAudioOutput"
    }
}
