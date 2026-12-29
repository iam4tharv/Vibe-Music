#include "aaudio_engine.h"
#include <android/api-level.h>
#include <android/log.h>

#define TAG "AAudioEngineNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace vibe {

namespace {
constexpr aaudio_format_t kFormatPcmI24Packed = static_cast<aaudio_format_t>(3);
constexpr aaudio_format_t kFormatPcmI32 = static_cast<aaudio_format_t>(4);
} // namespace

AAudioEngine::AAudioEngine() = default;

AAudioEngine::~AAudioEngine() {
    close();
}

aaudio_format_t AAudioEngine::toAAudioFormat(int32_t formatCode) {
    switch (static_cast<PcmFormatCode>(formatCode)) {
        case PcmFormatCode::PCM_I16:
            return AAUDIO_FORMAT_PCM_I16;
        case PcmFormatCode::PCM_I24_PACKED:
            return kFormatPcmI24Packed;
        case PcmFormatCode::PCM_I32:
            return kFormatPcmI32;
        case PcmFormatCode::PCM_FLOAT:
        default:
            return AAUDIO_FORMAT_PCM_FLOAT;
    }
}

int32_t AAudioEngine::fromAAudioFormat(aaudio_format_t format) {
    if (format == AAUDIO_FORMAT_PCM_I16) return static_cast<int32_t>(PcmFormatCode::PCM_I16);
    if (format == kFormatPcmI24Packed) return static_cast<int32_t>(PcmFormatCode::PCM_I24_PACKED);
    if (format == kFormatPcmI32) return static_cast<int32_t>(PcmFormatCode::PCM_I32);
    if (format == AAUDIO_FORMAT_PCM_FLOAT) return static_cast<int32_t>(PcmFormatCode::PCM_FLOAT);
    return -1;
}

int32_t AAudioEngine::bytesPerSampleFor(int32_t formatCode) {
    switch (static_cast<PcmFormatCode>(formatCode)) {
        case PcmFormatCode::PCM_I16: return 2;
        case PcmFormatCode::PCM_I24_PACKED: return 3;
        case PcmFormatCode::PCM_I32: return 4;
        case PcmFormatCode::PCM_FLOAT:
        default: return 4;
    }
}

bool AAudioEngine::open(int32_t sampleRate, int32_t channelCount, int32_t framesPerBurst) {
    return openPcm(
        sampleRate,
        channelCount,
        framesPerBurst,
        static_cast<int32_t>(PcmFormatCode::PCM_FLOAT),
        /*requireExclusive=*/false
    );
}

bool AAudioEngine::openPcm(
    int32_t sampleRate,
    int32_t channelCount,
    int32_t framesPerBurst,
    int32_t formatCode,
    bool requireExclusive
) {
    close();

    if ((formatCode == static_cast<int32_t>(PcmFormatCode::PCM_I24_PACKED) ||
         formatCode == static_cast<int32_t>(PcmFormatCode::PCM_I32)) &&
        android_get_device_api_level() < 31) {
        LOGW("High-res integer AAudio format %d requires API 31+ (device API=%d)",
             formatCode, android_get_device_api_level());
        return false;
    }

    const int32_t reqRate = (sampleRate > 0) ? sampleRate : 48000;
    const int32_t reqChannels = (channelCount > 0) ? channelCount : 2;
    const int32_t reqBurst = (framesPerBurst > 0) ? framesPerBurst : 256;
    const aaudio_format_t reqFormat = toAAudioFormat(formatCode);

    AAudioStreamBuilder* builder = nullptr;
    aaudio_result_t result = AAudio_createStreamBuilder(&builder);
    if (result != AAUDIO_OK || builder == nullptr) {
        LOGE("Failed to create AAudioStreamBuilder: %s", AAudio_convertResultToText(result));
        return false;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setFormat(builder, reqFormat);
    AAudioStreamBuilder_setSampleRate(builder, reqRate);
    AAudioStreamBuilder_setChannelCount(builder, reqChannels);
    AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_EXCLUSIVE);
    AAudioStreamBuilder_setBufferCapacityInFrames(builder, reqBurst * 4);

    if (android_get_device_api_level() >= 29) {
        AAudioStreamBuilder_setAllowedCapturePolicy(builder, AAUDIO_ALLOW_CAPTURE_BY_NONE);
    }

    result = AAudioStreamBuilder_openStream(builder, &stream_);
    if (result != AAUDIO_OK) {
        if (requireExclusive) {
            LOGW("Strict exclusive AAudio open failed (%s); rejecting SHARED fallback",
                 AAudio_convertResultToText(result));
            AAudioStreamBuilder_delete(builder);
            stream_ = nullptr;
            return false;
        }
        LOGW("Exclusive AAudioStream open failed: %s; falling back to SHARED low-latency mode",
             AAudio_convertResultToText(result));
        AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
        result = AAudioStreamBuilder_openStream(builder, &stream_);
        if (result != AAUDIO_OK) {
            LOGE("Shared AAudioStream open also failed: %s", AAudio_convertResultToText(result));
            AAudioStreamBuilder_delete(builder);
            stream_ = nullptr;
            return false;
        }
    }

    AAudioStreamBuilder_delete(builder);

    const aaudio_sharing_mode_t actualMode = AAudioStream_getSharingMode(stream_);
    const aaudio_format_t actualFormat = AAudioStream_getFormat(stream_);
    const int32_t actualRate = AAudioStream_getSampleRate(stream_);
    const int32_t actualChannels = AAudioStream_getChannelCount(stream_);
    const int32_t actualFormatCode = fromAAudioFormat(actualFormat);

    // In strict exclusive mode, refuse any silent sample-rate, channel, or format conversion.
    if (requireExclusive &&
        (actualMode != AAUDIO_SHARING_MODE_EXCLUSIVE ||
         actualFormat != reqFormat ||
         actualRate != reqRate ||
         actualChannels != reqChannels)) {
        LOGW("Strict AAudio mismatch: req=(sr=%d ch=%d fmt=%d excl=1) actual=(sr=%d ch=%d fmt=%d mode=%d)",
             reqRate, reqChannels, static_cast<int>(reqFormat),
             actualRate, actualChannels, static_cast<int>(actualFormat), static_cast<int>(actualMode));
        AAudioStream_close(stream_);
        stream_ = nullptr;
        return false;
    }

    isExclusive_ = (actualMode == AAUDIO_SHARING_MODE_EXCLUSIVE);
    sampleRate_ = actualRate;
    channelCount_ = actualChannels;
    framesPerBurst_ = AAudioStream_getFramesPerBurst(stream_);
    formatCode_ = (actualFormatCode >= 0) ? actualFormatCode : formatCode;
    bytesPerFrame_ = bytesPerSampleFor(formatCode_) * channelCount_;

    LOGI("AAudioStream opened: %d Hz, %d ch, fmt=%d, burst=%d, mode=%s",
         sampleRate_, channelCount_, formatCode_, framesPerBurst_,
         isExclusive_ ? "EXCLUSIVE (MMAP Bypass)" : "SHARED");

    return true;
}

bool AAudioEngine::start() {
    if (!stream_) return false;
    aaudio_stream_state_t state = AAudioStream_getState(stream_);
    if (state == AAUDIO_STREAM_STATE_STARTED) {
        isRunning_.store(true);
        return true;
    }
    aaudio_result_t result = AAudioStream_requestStart(stream_);
    if (result == AAUDIO_OK) {
        isRunning_.store(true);
        return true;
    }
    LOGE("AAudioStream_requestStart failed: %s", AAudio_convertResultToText(result));
    return false;
}

bool AAudioEngine::pause() {
    if (!stream_) return false;
    isRunning_.store(false);
    return AAudioStream_requestPause(stream_) == AAUDIO_OK;
}

bool AAudioEngine::flush() {
    if (!stream_) return false;
    return AAudioStream_requestFlush(stream_) == AAUDIO_OK;
}

bool AAudioEngine::stop() {
    if (!stream_) return false;
    isRunning_.store(false);
    return AAudioStream_requestStop(stream_) == AAUDIO_OK;
}

void AAudioEngine::close() {
    isRunning_.store(false);
    if (stream_) {
        AAudioStream_close(stream_);
        stream_ = nullptr;
    }
    isExclusive_ = false;
}

int32_t AAudioEngine::write(const float* buffer, int32_t numFrames, int64_t timeoutNanoseconds) {
    return writeRaw(buffer, numFrames, timeoutNanoseconds);
}

int32_t AAudioEngine::writeRaw(const void* buffer, int32_t numFrames, int64_t timeoutNanoseconds) {
    if (!stream_ || !buffer || numFrames <= 0) return 0;
    aaudio_result_t result = AAudioStream_write(stream_, buffer, numFrames, timeoutNanoseconds);
    if (result < 0) {
        LOGW("AAudioStream_write returned error: %s", AAudio_convertResultToText(result));
        return result;
    }
    return result;
}

int32_t AAudioEngine::getBufferSizeInFrames() const {
    if (!stream_) return 0;
    return AAudioStream_getBufferSizeInFrames(stream_);
}

int32_t AAudioEngine::getXRunCount() const {
    if (!stream_) return 0;
    return AAudioStream_getXRunCount(stream_);
}

} // namespace vibe
