package com.music.vibe.playback.audio.usb

/**
 * Pure-Kotlin USB Audio Class (UAC 1.0 / 2.0) raw configuration descriptor parser.
 *
 * Extracts alternate settings, exact PCM subslot/bit-resolution widths, OUT isochronous
 * endpoints, optional asynchronous feedback IN endpoints, UAC 2.0 Clock Source IDs, and
 * discrete sample rates so [DefaultDirectAudioOutput] can configure [NativeUsbIsoDriver]
 * for bit-exact hardware playback without guessing.
 */
object UacDescriptorParser {

    data class StreamAltSetting(
        val controlInterfaceNumber: Int,
        val streamingInterfaceNumber: Int,
        val altSetting: Int,
        val uacVersion: Int,
        val clockSourceId: Int,
        val channels: Int,
        val subslotBytes: Int,
        val bitResolution: Int,
        val outEndpointAddress: Int,
        val outMaxPacketSize: Int,
        val outInterval: Int,
        val feedbackEndpointAddress: Int = -1,
        val discreteSampleRates: List<Int> = emptyList(),
        val minSampleRate: Int = 0,
        val maxSampleRate: Int = 0,
    ) {
        fun supportsRate(sampleRateHz: Int): Boolean = when {
            discreteSampleRates.isNotEmpty() -> sampleRateHz in discreteSampleRates
            minSampleRate > 0 && maxSampleRate >= minSampleRate ->
                sampleRateHz in minSampleRate..maxSampleRate
            else -> true
        }
    }

    private const val DESC_INTERFACE = 0x04
    private const val DESC_ENDPOINT = 0x05
    private const val DESC_CS_INTERFACE = 0x24
    private const val USB_CLASS_AUDIO = 0x01
    private const val USB_SUBCLASS_CONTROL = 0x01
    private const val USB_SUBCLASS_STREAMING = 0x02
    private const val UAC2_CLOCK_SOURCE = 0x0A
    private const val UAC_AS_FORMAT_TYPE = 0x02

    fun parse(rawDescriptors: ByteArray): List<StreamAltSetting> {
        val results = mutableListOf<StreamAltSetting>()
        var controlIfaceNum = 0
        var clockSourceId = 0
        var currentIfaceNum = -1
        var currentAlt = 0
        var currentSubclass = -1
        var currentProtocol = 0

        var channels = 0
        var subslotBytes = 0
        var bitResolution = 0
        var discreteRates = mutableListOf<Int>()
        var minRate = 0
        var maxRate = 0
        var outEpAddr = -1
        var outMaxPacket = 0
        var outInterval = 1
        var fbEpAddr = -1

        fun flushCurrent() {
            if (currentSubclass == USB_SUBCLASS_STREAMING && outEpAddr >= 0 && subslotBytes in 2..4) {
                val uacVer = if (currentProtocol == 0x20) 2 else 1
                results.add(
                    StreamAltSetting(
                        controlInterfaceNumber = controlIfaceNum,
                        streamingInterfaceNumber = currentIfaceNum,
                        altSetting = currentAlt,
                        uacVersion = uacVer,
                        clockSourceId = clockSourceId,
                        channels = if (channels > 0) channels else 2,
                        subslotBytes = subslotBytes,
                        bitResolution = if (bitResolution > 0) bitResolution else subslotBytes * 8,
                        outEndpointAddress = outEpAddr,
                        outMaxPacketSize = outMaxPacket,
                        outInterval = outInterval.coerceAtLeast(1),
                        feedbackEndpointAddress = fbEpAddr,
                        discreteSampleRates = discreteRates.toList(),
                        minSampleRate = minRate,
                        maxSampleRate = maxRate,
                    ),
                )
            }
        }

        var idx = 0
        while (idx + 2 <= rawDescriptors.size) {
            val len = rawDescriptors[idx].toInt() and 0xFF
            if (len < 2 || idx + len > rawDescriptors.size) break
            val type = rawDescriptors[idx + 1].toInt() and 0xFF

            when (type) {
                DESC_INTERFACE -> if (len >= 9) {
                    flushCurrent()
                    val ifaceNum = rawDescriptors[idx + 2].toInt() and 0xFF
                    val alt = rawDescriptors[idx + 3].toInt() and 0xFF
                    val cls = rawDescriptors[idx + 5].toInt() and 0xFF
                    val sub = rawDescriptors[idx + 6].toInt() and 0xFF
                    val proto = rawDescriptors[idx + 7].toInt() and 0xFF
                    if (cls == USB_CLASS_AUDIO && sub == USB_SUBCLASS_CONTROL) {
                        controlIfaceNum = ifaceNum
                    }
                    currentIfaceNum = if (cls == USB_CLASS_AUDIO) ifaceNum else -1
                    currentAlt = alt
                    currentSubclass = if (cls == USB_CLASS_AUDIO) sub else -1
                    currentProtocol = proto
                    channels = 0
                    subslotBytes = 0
                    bitResolution = 0
                    discreteRates = mutableListOf()
                    minRate = 0
                    maxRate = 0
                    outEpAddr = -1
                    outMaxPacket = 0
                    outInterval = 1
                    fbEpAddr = -1
                }

                DESC_CS_INTERFACE -> if (len >= 3) {
                    val subtype = rawDescriptors[idx + 2].toInt() and 0xFF
                    if (currentSubclass == USB_SUBCLASS_CONTROL && subtype == UAC2_CLOCK_SOURCE && len >= 4) {
                        clockSourceId = rawDescriptors[idx + 3].toInt() and 0xFF
                    } else if (currentSubclass == USB_SUBCLASS_STREAMING && subtype == UAC_AS_FORMAT_TYPE) {
                        if (currentProtocol == 0x20 && len >= 6) {
                            // UAC 2.0 Type I format descriptor
                            subslotBytes = rawDescriptors[idx + 4].toInt() and 0xFF
                            bitResolution = rawDescriptors[idx + 5].toInt() and 0xFF
                        } else if (len >= 8) {
                            // UAC 1.0 Type I format descriptor
                            channels = rawDescriptors[idx + 4].toInt() and 0xFF
                            subslotBytes = rawDescriptors[idx + 5].toInt() and 0xFF
                            bitResolution = rawDescriptors[idx + 6].toInt() and 0xFF
                            val samFreqType = rawDescriptors[idx + 7].toInt() and 0xFF
                            if (samFreqType == 0 && len >= 14) {
                                minRate = readU24Le(rawDescriptors, idx + 8)
                                maxRate = readU24Le(rawDescriptors, idx + 11)
                            } else {
                                for (r in 0 until samFreqType) {
                                    val off = idx + 8 + r * 3
                                    if (off + 3 <= idx + len) {
                                        discreteRates.add(readU24Le(rawDescriptors, off))
                                    }
                                }
                            }
                        }
                    } else if (currentSubclass == USB_SUBCLASS_STREAMING && subtype == 0x01 && currentProtocol == 0x20 && len >= 11) {
                        // UAC 2.0 AS_GENERAL carries bNrChannels at offset 10.
                        channels = rawDescriptors[idx + 10].toInt() and 0xFF
                    }
                }

                DESC_ENDPOINT -> if (currentSubclass == USB_SUBCLASS_STREAMING && len >= 7) {
                    val epAddr = rawDescriptors[idx + 2].toInt() and 0xFF
                    val attrs = rawDescriptors[idx + 3].toInt() and 0xFF
                    val maxPkt = (rawDescriptors[idx + 4].toInt() and 0xFF) or
                        ((rawDescriptors[idx + 5].toInt() and 0xFF) shl 8)
                    val interval = rawDescriptors[idx + 6].toInt() and 0xFF
                    val isIsoc = (attrs and 0x03) == 0x01
                    val isOut = (epAddr and 0x80) == 0
                    val usage = (attrs ushr 4) and 0x03
                    if (isIsoc && isOut && (outEpAddr < 0 || maxPkt > outMaxPacket)) {
                        outEpAddr = epAddr
                        outMaxPacket = maxPkt and 0x07FF // strip HS mult bits for payload math
                        outInterval = interval
                    } else if (isIsoc && !isOut && (usage == 0x01 || fbEpAddr < 0)) {
                        fbEpAddr = epAddr
                    }
                }
            }
            idx += len
        }
        flushCurrent()
        return results
    }

    /**
     * Picks the best alternate setting matching exact `(sampleRateHz, channelCount, bytesPerSample)`,
     * preferring lossless wider subslot only if exact width isn't advertised.
     */
    fun selectBestAltSetting(
        alts: List<StreamAltSetting>,
        sampleRateHz: Int,
        channelCount: Int,
        bytesPerSample: Int,
    ): StreamAltSetting? {
        val eligible = alts.filter {
            it.channels == channelCount &&
                it.subslotBytes >= bytesPerSample &&
                it.supportsRate(sampleRateHz)
        }
        return eligible.minWithOrNull(
            compareBy<StreamAltSetting> { if (it.subslotBytes == bytesPerSample) 0 else 1 }
                .thenBy { it.subslotBytes }
                .thenBy { if (it.feedbackEndpointAddress >= 0) 0 else 1 }
                .thenByDescending { it.outMaxPacketSize },
        )
    }

    private fun readU24Le(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16)
}
