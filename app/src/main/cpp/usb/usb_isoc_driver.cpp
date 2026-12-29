#include "usb_isoc_driver.h"

#include <android/log.h>
#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <pthread.h>
#include <sched.h>
#include <sys/ioctl.h>
#include <unistd.h>

#define TAG "UsbIsocDriver"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace vibe {

namespace {

constexpr int kNumUrbs = 4;
constexpr int kPacketsPerUrb = 8;

constexpr uint8_t kUacReqSetCur = 0x01;
constexpr uint8_t kUac1TypeClassEndpoint = 0x22;
constexpr uint8_t kUac2TypeClassInterface = 0x21;
constexpr uint16_t kCsSamplingFreqControl = 0x0100;

struct UrbSlot {
    struct usbdevfs_urb* urb = nullptr;
    std::vector<uint8_t> payload;
    bool inFlight = false;
};

void allocUrbSlot(UrbSlot& slot, int numPackets, size_t maxPayloadBytes) {
    const size_t urbSize =
        sizeof(struct usbdevfs_urb) + numPackets * sizeof(struct usbdevfs_iso_packet_desc);
    slot.urb = static_cast<struct usbdevfs_urb*>(std::calloc(1, urbSize));
    slot.payload.assign(maxPayloadBytes, 0);
    slot.inFlight = false;
}

void freeUrbSlot(UrbSlot& slot) {
    if (slot.urb) {
        std::free(slot.urb);
        slot.urb = nullptr;
    }
    slot.payload.clear();
    slot.inFlight = false;
}

} // namespace

UsbIsocDriver::UsbIsocDriver() = default;

UsbIsocDriver::~UsbIsocDriver() {
    close();
}

bool UsbIsocDriver::detachKernelDriver(int fd, int iface) {
    struct usbdevfs_ioctl cmd{};
    cmd.ifno = iface;
    cmd.ioctl_code = USBDEVFS_DISCONNECT;
    cmd.data = nullptr;
    const int rc = ioctl(fd, USBDEVFS_IOCTL, &cmd);
    if (rc < 0 && errno != ENODATA && errno != EINVAL) {
        LOGW("USBDEVFS_DISCONNECT iface=%d errno=%d (%s)", iface, errno, std::strerror(errno));
        return false;
    }
    return rc >= 0;
}

void UsbIsocDriver::reattachKernelDriver(int fd, int iface) {
    struct usbdevfs_ioctl cmd{};
    cmd.ifno = iface;
    cmd.ioctl_code = USBDEVFS_CONNECT;
    cmd.data = nullptr;
    ioctl(fd, USBDEVFS_IOCTL, &cmd);
}

bool UsbIsocDriver::setSampleRate(int fd, const UsbIsocConfig& cfg) {
    uint8_t rateBytes[4] = {
        static_cast<uint8_t>(cfg.sampleRateHz & 0xFF),
        static_cast<uint8_t>((cfg.sampleRateHz >> 8) & 0xFF),
        static_cast<uint8_t>((cfg.sampleRateHz >> 16) & 0xFF),
        static_cast<uint8_t>((cfg.sampleRateHz >> 24) & 0xFF),
    };

    struct usbdevfs_ctrltransfer ctrl{};
    if (cfg.uacVersion >= 2 && cfg.clockSourceId > 0) {
        // UAC 2.0 Clock Source CS_SAM_FREQ_CONTROL (4-byte LE)
        ctrl.bRequestType = kUac2TypeClassInterface;
        ctrl.bRequest = kUacReqSetCur;
        ctrl.wValue = kCsSamplingFreqControl;
        ctrl.wIndex = static_cast<uint16_t>((cfg.clockSourceId << 8) | (cfg.controlInterfaceNumber & 0xFF));
        ctrl.wLength = 4;
        ctrl.timeout = 1000;
        ctrl.data = rateBytes;
    } else {
        // UAC 1.0 Endpoint SAMPLING_FREQ_CONTROL (3-byte LE)
        ctrl.bRequestType = kUac1TypeClassEndpoint;
        ctrl.bRequest = kUacReqSetCur;
        ctrl.wValue = kCsSamplingFreqControl;
        ctrl.wIndex = static_cast<uint16_t>(cfg.outEndpointAddress & 0xFF);
        ctrl.wLength = 3;
        ctrl.timeout = 1000;
        ctrl.data = rateBytes;
    }

    const int rc = ioctl(fd, USBDEVFS_CONTROL, &ctrl);
    if (rc < 0) {
        LOGW("SET_CUR sampleRate=%d (uac=%d clock=%d) failed errno=%d (%s)",
             cfg.sampleRateHz, cfg.uacVersion, cfg.clockSourceId, errno, std::strerror(errno));
        return false;
    }
    LOGI("Configured USB DAC sample rate=%d Hz (UAC %d.0)", cfg.sampleRateHz, cfg.uacVersion);
    return true;
}

bool UsbIsocDriver::open(const UsbIsocConfig& config) {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (isOpen_.load()) {
        // Release any active session cleanly before reconfiguring.
        running_.store(false);
        if (writerThread_.joinable()) {
            writerThread_.join();
        }
        if (dupFd_ >= 0) {
            if (interfaceClaimed_) {
                struct usbdevfs_setinterface resetAlt{
                    static_cast<unsigned int>(config_.streamingInterfaceNumber), 0};
                ioctl(dupFd_, USBDEVFS_SETINTERFACE, &resetAlt);
                int iface = config_.streamingInterfaceNumber;
                ioctl(dupFd_, USBDEVFS_RELEASEINTERFACE, &iface);
                if (detachedKernel_) {
                    reattachKernelDriver(dupFd_, iface);
                }
            }
            ::close(dupFd_);
            dupFd_ = -1;
        }
        interfaceClaimed_ = false;
        detachedKernel_ = false;
        isOpen_.store(false);
    }

    if (config.fd < 0 || config.sampleRateHz <= 0 || config.channelCount <= 0 ||
        config.bytesPerSample <= 0 || config.maxPacketSize <= 0) {
        lastError_.store(EINVAL);
        return false;
    }

    // Duplicate Android's UsbDeviceConnection FD so our thread owns an independent lifecycle.
    const int dupFd = ::dup(config.fd);
    if (dupFd < 0) {
        lastError_.store(errno);
        LOGE("dup(usbFd) failed: %s", std::strerror(errno));
        return false;
    }

    config_ = config;
    dupFd_ = dupFd;
    bytesPerFrame_ = config.channelCount * config.bytesPerSample;
    lastError_.store(0);
    framesSubmitted_.store(0);
    underrunCount_.store(0);
    feedbackQ16_.store(0);

    // Detach kernel snd-usb-audio driver on the AudioStreaming interface so usbdevfs can submit URBs.
    detachedKernel_ = detachKernelDriver(dupFd_, config_.streamingInterfaceNumber);

    int iface = config_.streamingInterfaceNumber;
    if (ioctl(dupFd_, USBDEVFS_CLAIMINTERFACE, &iface) < 0) {
        lastError_.store(errno);
        LOGE("USBDEVFS_CLAIMINTERFACE(%d) failed: %s", iface, std::strerror(errno));
        if (detachedKernel_) reattachKernelDriver(dupFd_, iface);
        ::close(dupFd_);
        dupFd_ = -1;
        detachedKernel_ = false;
        return false;
    }
    interfaceClaimed_ = true;

    struct usbdevfs_setinterface setAlt{
        static_cast<unsigned int>(config_.streamingInterfaceNumber),
        static_cast<unsigned int>(config_.altSetting),
    };
    if (ioctl(dupFd_, USBDEVFS_SETINTERFACE, &setAlt) < 0) {
        lastError_.store(errno);
        LOGE("USBDEVFS_SETINTERFACE(iface=%d, alt=%d) failed: %s",
             config_.streamingInterfaceNumber, config_.altSetting, std::strerror(errno));
        ioctl(dupFd_, USBDEVFS_RELEASEINTERFACE, &iface);
        if (detachedKernel_) reattachKernelDriver(dupFd_, iface);
        ::close(dupFd_);
        dupFd_ = -1;
        interfaceClaimed_ = false;
        detachedKernel_ = false;
        return false;
    }

    // Best-effort rate configuration; some single-rate DACs reject SET_CUR harmlessly.
    setSampleRate(dupFd_, config_);

    // Allocate ~250ms lock-free ring buffer rounded to whole PCM frames.
    const size_t targetFrames = static_cast<size_t>(config_.sampleRateHz / 4);
    ringCapacity_ = std::max<size_t>(targetFrames, 4096) * bytesPerFrame_;
    ring_.assign(ringCapacity_, 0);
    writePos_.store(0, std::memory_order_release);
    readPos_.store(0, std::memory_order_release);

    isOpen_.store(true);
    running_.store(true);
    writerThread_ = std::thread(&UsbIsocDriver::writerLoop, this);
    return true;
}

size_t UsbIsocDriver::ringAvailableRead() const {
    const size_t w = writePos_.load(std::memory_order_acquire);
    const size_t r = readPos_.load(std::memory_order_acquire);
    return (w >= r) ? (w - r) : (ringCapacity_ - (r - w));
}

size_t UsbIsocDriver::ringWrite(const uint8_t* src, size_t byteCount) {
    if (!src || byteCount == 0 || ringCapacity_ == 0) return 0;
    const size_t w = writePos_.load(std::memory_order_relaxed);
    const size_t r = readPos_.load(std::memory_order_acquire);
    const size_t used = (w >= r) ? (w - r) : (ringCapacity_ - (r - w));
    const size_t freeSpace = (ringCapacity_ - 1) - used;
    const size_t toWrite = std::min(byteCount, freeSpace);
    const size_t aligned = toWrite - (toWrite % static_cast<size_t>(bytesPerFrame_));
    if (aligned == 0) return 0;

    const size_t first = std::min(aligned, ringCapacity_ - w);
    std::memcpy(ring_.data() + w, src, first);
    const size_t second = aligned - first;
    if (second > 0) {
        std::memcpy(ring_.data(), src + first, second);
    }
    writePos_.store((w + aligned) % ringCapacity_, std::memory_order_release);
    return aligned;
}

size_t UsbIsocDriver::ringRead(uint8_t* dst, size_t maxBytes) {
    if (!dst || maxBytes == 0 || ringCapacity_ == 0) return 0;
    const size_t avail = ringAvailableRead();
    const size_t toRead = std::min(maxBytes, avail);
    const size_t aligned = toRead - (toRead % static_cast<size_t>(bytesPerFrame_));
    if (aligned == 0) return 0;

    const size_t r = readPos_.load(std::memory_order_relaxed);
    const size_t first = std::min(aligned, ringCapacity_ - r);
    std::memcpy(dst, ring_.data() + r, first);
    const size_t second = aligned - first;
    if (second > 0) {
        std::memcpy(dst + first, ring_.data(), second);
    }
    readPos_.store((r + aligned) % ringCapacity_, std::memory_order_release);
    return aligned;
}

int32_t UsbIsocDriver::write(const uint8_t* data, int32_t byteCount) {
    if (!isOpen_.load() || !data || byteCount <= 0) return -1;
    const size_t written = ringWrite(data, static_cast<size_t>(byteCount));
    return static_cast<int32_t>(written);
}

void UsbIsocDriver::flush() {
    readPos_.store(writePos_.load(std::memory_order_acquire), std::memory_order_release);
}

void UsbIsocDriver::close() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    running_.store(false);
    isOpen_.store(false);

    if (writerThread_.joinable()) {
        writerThread_.join();
    }

    if (dupFd_ >= 0) {
        if (interfaceClaimed_) {
            struct usbdevfs_setinterface resetAlt{
                static_cast<unsigned int>(config_.streamingInterfaceNumber), 0};
            ioctl(dupFd_, USBDEVFS_SETINTERFACE, &resetAlt);
            int iface = config_.streamingInterfaceNumber;
            ioctl(dupFd_, USBDEVFS_RELEASEINTERFACE, &iface);
            if (detachedKernel_) {
                reattachKernelDriver(dupFd_, iface);
            }
        }
        ::close(dupFd_);
        dupFd_ = -1;
    }

    interfaceClaimed_ = false;
    detachedKernel_ = false;
    ring_.clear();
    ringCapacity_ = 0;
}

void UsbIsocDriver::writerLoop() {
    // Request real-time scheduling when allowed by OEM kernel policy.
    struct sched_param sp{};
    sp.sched_priority = 2;
    pthread_setschedparam(pthread_self(), SCHED_FIFO, &sp);

    const int packetsPerSec = config_.isHighSpeed
        ? (8000 / std::max(1, config_.intervalMsOrUframes))
        : 1000;
    const double nominalFramesPerPacket =
        static_cast<double>(config_.sampleRateHz) / static_cast<double>(packetsPerSec);
    double frameAccumulator = 0.0;

    std::vector<UrbSlot> outSlots(kNumUrbs);
    const size_t maxPayload = static_cast<size_t>(kPacketsPerUrb) * config_.maxPacketSize;
    for (auto& slot : outSlots) {
        allocUrbSlot(slot, kPacketsPerUrb, maxPayload);
    }

    UrbSlot fbSlot{};
    const bool hasFeedback = (config_.feedbackEndpointAddress >= 0);
    if (hasFeedback) {
        allocUrbSlot(fbSlot, 1, 4);
    }

    auto fillAndSubmitOut = [&](UrbSlot& slot) -> bool {
        struct usbdevfs_urb* urb = slot.urb;
        std::memset(urb, 0, sizeof(struct usbdevfs_urb));
        urb->type = USBDEVFS_URB_TYPE_ISO;
        urb->endpoint = static_cast<unsigned char>(config_.outEndpointAddress);
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        urb->buffer = slot.payload.data();
        urb->number_of_packets = kPacketsPerUrb;
        urb->usercontext = &slot;

        const int32_t fbQ16 = feedbackQ16_.load(std::memory_order_relaxed);
        const double framesPerPacket = (fbQ16 > 0)
            ? (static_cast<double>(fbQ16) / 65536.0)
            : nominalFramesPerPacket;

        size_t offset = 0;
        int64_t urbFrames = 0;
        for (int p = 0; p < kPacketsPerUrb; ++p) {
            frameAccumulator += framesPerPacket;
            int frames = static_cast<int>(frameAccumulator);
            frameAccumulator -= frames;
            const int maxFramesInPacket = config_.maxPacketSize / bytesPerFrame_;
            if (frames > maxFramesInPacket) frames = maxFramesInPacket;
            if (frames < 0) frames = 0;

            const size_t packetBytes = static_cast<size_t>(frames) * bytesPerFrame_;
            const size_t got = ringRead(slot.payload.data() + offset, packetBytes);
            if (got < packetBytes) {
                std::memset(slot.payload.data() + offset + got, 0, packetBytes - got);
                if (framesSubmitted_.load(std::memory_order_relaxed) > 0) {
                    underrunCount_.fetch_add(1, std::memory_order_relaxed);
                }
            }
            urb->iso_frame_desc[p].length = static_cast<unsigned int>(packetBytes);
            urb->iso_frame_desc[p].actual_length = 0;
            urb->iso_frame_desc[p].status = 0;
            offset += packetBytes;
            urbFrames += frames;
        }
        urb->buffer_length = static_cast<int>(offset);

        if (ioctl(dupFd_, USBDEVFS_SUBMITURB, urb) < 0) {
            lastError_.store(errno);
            LOGE("USBDEVFS_SUBMITURB OUT failed: %s", std::strerror(errno));
            return false;
        }
        slot.inFlight = true;
        framesSubmitted_.fetch_add(urbFrames, std::memory_order_relaxed);
        return true;
    };

    auto submitFeedback = [&]() {
        if (!hasFeedback || fbSlot.inFlight) return;
        struct usbdevfs_urb* urb = fbSlot.urb;
        std::memset(urb, 0, sizeof(struct usbdevfs_urb));
        std::memset(fbSlot.payload.data(), 0, fbSlot.payload.size());
        urb->type = USBDEVFS_URB_TYPE_ISO;
        urb->endpoint = static_cast<unsigned char>(config_.feedbackEndpointAddress);
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        urb->buffer = fbSlot.payload.data();
        urb->buffer_length = 4;
        urb->number_of_packets = 1;
        urb->iso_frame_desc[0].length = 4;
        urb->usercontext = &fbSlot;
        if (ioctl(dupFd_, USBDEVFS_SUBMITURB, urb) == 0) {
            fbSlot.inFlight = true;
        }
    };

    for (auto& slot : outSlots) {
        if (!running_.load()) break;
        if (!fillAndSubmitOut(slot)) {
            running_.store(false);
            break;
        }
    }
    if (running_.load()) {
        submitFeedback();
    }

    struct pollfd pfd{};
    pfd.fd = dupFd_;
    pfd.events = POLLOUT;

    while (running_.load()) {
        const int pr = poll(&pfd, 1, 20);
        if (pr < 0) {
            if (errno == EINTR) continue;
            lastError_.store(errno);
            break;
        }
        struct usbdevfs_urb* reaped = nullptr;
        while (ioctl(dupFd_, USBDEVFS_REAPURBNDELAY, &reaped) == 0 && reaped != nullptr) {
            auto* slot = static_cast<UrbSlot*>(reaped->usercontext);
            if (!slot) continue;
            slot->inFlight = false;

            if (hasFeedback && slot == &fbSlot) {
                const uint32_t actual = reaped->iso_frame_desc[0].actual_length;
                if (actual == 4) {
                    // UAC 2.0 16.16 fixed-point feedback
                    uint32_t q16 = static_cast<uint32_t>(fbSlot.payload[0]) |
                        (static_cast<uint32_t>(fbSlot.payload[1]) << 8) |
                        (static_cast<uint32_t>(fbSlot.payload[2]) << 16) |
                        (static_cast<uint32_t>(fbSlot.payload[3]) << 24);
                    if (q16 > 0) feedbackQ16_.store(static_cast<int32_t>(q16), std::memory_order_relaxed);
                } else if (actual == 3) {
                    // UAC 1.0 10.14 fixed-point feedback -> shift to 16.16
                    uint32_t q14 = static_cast<uint32_t>(fbSlot.payload[0]) |
                        (static_cast<uint32_t>(fbSlot.payload[1]) << 8) |
                        (static_cast<uint32_t>(fbSlot.payload[2]) << 16);
                    if (q14 > 0) feedbackQ16_.store(static_cast<int32_t>(q14 << 2), std::memory_order_relaxed);
                }
                if (running_.load()) submitFeedback();
            } else if (running_.load()) {
                if (!fillAndSubmitOut(*slot)) {
                    running_.store(false);
                    break;
                }
            }
        }
    }

    // Discard and reap any remaining in-flight URBs before releasing the interface.
    for (auto& slot : outSlots) {
        if (slot.inFlight && slot.urb) {
            ioctl(dupFd_, USBDEVFS_DISCARDURB, slot.urb);
        }
    }
    if (hasFeedback && fbSlot.inFlight && fbSlot.urb) {
        ioctl(dupFd_, USBDEVFS_DISCARDURB, fbSlot.urb);
    }
    for (int tries = 0; tries < 32; ++tries) {
        bool anyInFlight = fbSlot.inFlight;
        for (const auto& slot : outSlots) {
            if (slot.inFlight) anyInFlight = true;
        }
        if (!anyInFlight) break;
        struct usbdevfs_urb* reaped = nullptr;
        if (ioctl(dupFd_, USBDEVFS_REAPURBNDELAY, &reaped) == 0 && reaped != nullptr) {
            auto* slot = static_cast<UrbSlot*>(reaped->usercontext);
            if (slot) slot->inFlight = false;
        } else {
            usleep(1000);
        }
    }

    for (auto& slot : outSlots) freeUrbSlot(slot);
    if (hasFeedback) freeUrbSlot(fbSlot);
}

} // namespace vibe
