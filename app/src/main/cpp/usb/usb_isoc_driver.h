#ifndef VIBEMUSIC_USB_ISOC_DRIVER_H
#define VIBEMUSIC_USB_ISOC_DRIVER_H

#include <atomic>
#include <cstdint>
#include <mutex>
#include <thread>
#include <vector>

namespace vibe {

struct UsbIsocConfig {
    int32_t fd = -1;
    int32_t controlInterfaceNumber = 0;
    int32_t streamingInterfaceNumber = 1;
    int32_t altSetting = 1;
    int32_t outEndpointAddress = 0x01;
    int32_t feedbackEndpointAddress = -1; // -1 if synchronous / adaptive / none
    int32_t maxPacketSize = 512;
    int32_t intervalMsOrUframes = 1; // 1 for 1ms packets (FS), 1..4 for HS microframes
    int32_t uacVersion = 2;          // 1 or 2
    int32_t clockSourceId = 0;       // UAC2 Clock Source entity ID
    int32_t sampleRateHz = 48000;
    int32_t channelCount = 2;
    int32_t bytesPerSample = 2;      // 2 (16b), 3 (24b packed), 4 (32b)
    bool isHighSpeed = true;         // true = 8000 uframes/s, false = 1000 frames/s
};

/**
 * Native userspace USB Audio Class (UAC 1.0 / 2.0) isochronous streaming engine
 * built directly on Linux usbdevfs ioctls (`USBDEVFS_SUBMITURB` / `USBDEVFS_REAPURBNDELAY`).
 *
 * Moves raw decoded PCM bytes straight to the USB DAC without passing through
 * Android AudioFlinger, volume scaling, effects, or software resampling.
 */
class UsbIsocDriver {
public:
    UsbIsocDriver();
    ~UsbIsocDriver();

    bool open(const UsbIsocConfig& config);
    int32_t write(const uint8_t* data, int32_t byteCount);
    void flush();
    void close();

    bool isOpen() const { return isOpen_.load(); }
    int64_t getFramesSubmitted() const { return framesSubmitted_.load(); }
    int64_t getUnderrunCount() const { return underrunCount_.load(); }
    int32_t getLastError() const { return lastError_.load(); }
    int32_t getSampleRateHz() const { return config_.sampleRateHz; }
    int32_t getBytesPerFrame() const { return bytesPerFrame_; }

private:
    bool detachKernelDriver(int fd, int iface);
    void reattachKernelDriver(int fd, int iface);
    bool setSampleRate(int fd, const UsbIsocConfig& cfg);
    void writerLoop();

    // Single-producer (audio thread) / single-consumer (USB URB thread) ring buffer.
    size_t ringRead(uint8_t* dst, size_t maxBytes);
    size_t ringWrite(const uint8_t* src, size_t byteCount);
    size_t ringAvailableRead() const;

    std::mutex lifecycleMutex_;
    UsbIsocConfig config_{};
    int dupFd_ = -1;
    int32_t bytesPerFrame_ = 4;
    bool interfaceClaimed_ = false;
    bool detachedKernel_ = false;

    std::vector<uint8_t> ring_;
    size_t ringCapacity_ = 0;
    std::atomic<size_t> writePos_{0};
    std::atomic<size_t> readPos_{0};

    std::atomic<bool> isOpen_{false};
    std::atomic<bool> running_{false};
    std::atomic<int64_t> framesSubmitted_{0};
    std::atomic<int64_t> underrunCount_{0};
    std::atomic<int32_t> lastError_{0};
    std::atomic<int32_t> feedbackQ16_{0}; // Async DAC clock feedback in 16.16 samples/packet

    std::thread writerThread_;
};

} // namespace vibe

#endif // VIBEMUSIC_USB_ISOC_DRIVER_H
