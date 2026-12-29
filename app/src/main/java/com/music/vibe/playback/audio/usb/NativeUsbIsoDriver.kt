package com.music.vibe.playback.audio.usb

import android.util.Log
import java.nio.ByteBuffer

/**
 * JNI bridge over `vibe_usb_isoc` (Linux `usbdevfs` UAC 1.0 / 2.0 isochronous engine).
 *
 * Keeps raw PCM bytes completely outside Android's AudioFlinger mixer, volume scaler,
 * effects pipeline, and software resampler once Android USB host permission is granted.
 */
object NativeUsbIsoDriver {

    private const val TAG = "NativeUsbIsoDriver"

    val isLoaded: Boolean = try {
        System.loadLibrary("vibe_usb_isoc")
        true
    } catch (t: Throwable) {
        Log.w(TAG, "vibe_usb_isoc native library unavailable: ${t.message}")
        false
    }

    private var handle: Long = 0L

    @Synchronized
    fun open(
        fd: Int,
        controlInterfaceNumber: Int,
        streamingInterfaceNumber: Int,
        altSetting: Int,
        outEndpointAddress: Int,
        feedbackEndpointAddress: Int,
        maxPacketSize: Int,
        interval: Int,
        uacVersion: Int,
        clockSourceId: Int,
        sampleRateHz: Int,
        channelCount: Int,
        bytesPerSample: Int,
        isHighSpeed: Boolean,
    ): Boolean {
        if (!isLoaded || fd < 0) return false
        if (handle == 0L) handle = nativeCreate()
        if (handle == 0L) return false
        return nativeOpen(
            handle = handle,
            fd = fd,
            controlInterfaceNumber = controlInterfaceNumber,
            streamingInterfaceNumber = streamingInterfaceNumber,
            altSetting = altSetting,
            outEndpointAddress = outEndpointAddress,
            feedbackEndpointAddress = feedbackEndpointAddress,
            maxPacketSize = maxPacketSize,
            interval = interval,
            uacVersion = uacVersion,
            clockSourceId = clockSourceId,
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
            bytesPerSample = bytesPerSample,
            isHighSpeed = isHighSpeed,
        )
    }

    fun writeDirectBuffer(buffer: ByteBuffer): Int {
        val h = handle
        if (!isLoaded || h == 0L || !buffer.isDirect) return -1
        val remaining = buffer.remaining()
        if (remaining <= 0) return 0
        val written = nativeWriteDirectBuffer(h, buffer, buffer.position(), remaining)
        if (written > 0) {
            buffer.position(buffer.position() + written)
        }
        return written
    }

    @Synchronized
    fun flush() {
        if (isLoaded && handle != 0L) nativeFlush(handle)
    }

    @Synchronized
    fun close() {
        if (isLoaded && handle != 0L) nativeClose(handle)
    }

    val isOpen: Boolean
        get() = isLoaded && handle != 0L && nativeIsOpen(handle)

    val framesSubmitted: Long
        get() = if (isLoaded && handle != 0L) nativeGetFramesSubmitted(handle) else 0L

    val underrunCount: Long
        get() = if (isLoaded && handle != 0L) nativeGetUnderrunCount(handle) else 0L

    val lastError: Int
        get() = if (isLoaded && handle != 0L) nativeGetLastError(handle) else 0

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeOpen(
        handle: Long,
        fd: Int,
        controlInterfaceNumber: Int,
        streamingInterfaceNumber: Int,
        altSetting: Int,
        outEndpointAddress: Int,
        feedbackEndpointAddress: Int,
        maxPacketSize: Int,
        interval: Int,
        uacVersion: Int,
        clockSourceId: Int,
        sampleRateHz: Int,
        channelCount: Int,
        bytesPerSample: Int,
        isHighSpeed: Boolean,
    ): Boolean
    private external fun nativeWriteDirectBuffer(
        handle: Long,
        directBuffer: ByteBuffer,
        byteOffset: Int,
        byteCount: Int,
    ): Int
    private external fun nativeFlush(handle: Long)
    private external fun nativeClose(handle: Long)
    private external fun nativeIsOpen(handle: Long): Boolean
    private external fun nativeGetFramesSubmitted(handle: Long): Long
    private external fun nativeGetUnderrunCount(handle: Long): Long
    private external fun nativeGetLastError(handle: Long): Int
}
