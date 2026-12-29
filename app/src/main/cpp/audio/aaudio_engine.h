#ifndef VIBEMUSIC_AAUDIO_ENGINE_H
#define VIBEMUSIC_AAUDIO_ENGINE_H

#include <aaudio/AAudio.h>
#include <atomic>
#include <cstdint>

namespace vibe {

// Mirror values matching Kotlin PcmEncoding bit-depth mapping:
// 0 = PCM_I16, 1 = PCM_I24_PACKED, 2 = PCM_I32, 3 = PCM_FLOAT
enum class PcmFormatCode : int32_t {
    PCM_I16 = 0,
    PCM_I24_PACKED = 1,
    PCM_I32 = 2,
    PCM_FLOAT = 3,
};

class AAudioEngine {
public:
    AAudioEngine();
    ~AAudioEngine();

    bool open(int32_t sampleRate, int32_t channelCount, int32_t framesPerBurst);
    bool openPcm(
        int32_t sampleRate,
        int32_t channelCount,
        int32_t framesPerBurst,
        int32_t formatCode,
        bool requireExclusive
    );
    bool start();
    bool pause();
    bool flush();
    bool stop();
    void close();

    int32_t write(const float* buffer, int32_t numFrames, int64_t timeoutNanoseconds);
    int32_t writeRaw(const void* buffer, int32_t numFrames, int64_t timeoutNanoseconds);

    int32_t getSampleRate() const { return sampleRate_; }
    int32_t getChannelCount() const { return channelCount_; }
    int32_t getFormatCode() const { return formatCode_; }
    int32_t getBytesPerFrame() const { return bytesPerFrame_; }
    bool isExclusive() const { return isExclusive_; }
    int32_t getFramesPerBurst() const { return framesPerBurst_; }
    int32_t getBufferSizeInFrames() const;
    int32_t getXRunCount() const;
    bool isRunning() const { return isRunning_.load(); }

    static aaudio_format_t toAAudioFormat(int32_t formatCode);
    static int32_t fromAAudioFormat(aaudio_format_t format);
    static int32_t bytesPerSampleFor(int32_t formatCode);

private:
    AAudioStream* stream_ = nullptr;
    int32_t sampleRate_ = 48000;
    int32_t channelCount_ = 2;
    int32_t framesPerBurst_ = 256;
    int32_t formatCode_ = static_cast<int32_t>(PcmFormatCode::PCM_FLOAT);
    int32_t bytesPerFrame_ = 8;
    bool isExclusive_ = false;
    std::atomic<bool> isRunning_{false};
};

} // namespace vibe

#endif // VIBEMUSIC_AAUDIO_ENGINE_H
