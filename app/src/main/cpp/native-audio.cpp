#include <jni.h>
#include <mutex>
#include "audio/aaudio_engine.h"

namespace {

std::mutex gMutex;
vibe::AAudioEngine& engine() {
    static vibe::AAudioEngine instance;
    return instance;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeInit(
        JNIEnv* /* env */, jobject /* thiz */,
        jint sampleRate, jint channelCount, jint framesPerBurst) {
    std::lock_guard<std::mutex> lock(gMutex);
    return engine().open(sampleRate, channelCount, framesPerBurst) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeInitPcm(
        JNIEnv* /* env */, jobject /* thiz */,
        jint sampleRate, jint channelCount, jint framesPerBurst,
        jint formatCode, jboolean requireExclusive) {
    std::lock_guard<std::mutex> lock(gMutex);
    return engine().openPcm(
        sampleRate, channelCount, framesPerBurst, formatCode, requireExclusive == JNI_TRUE
    ) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeStart(
        JNIEnv* /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(gMutex);
    return engine().start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativePause(
        JNIEnv* /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(gMutex);
    return engine().pause() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeFlush(
        JNIEnv* /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(gMutex);
    return engine().flush() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeStop(
        JNIEnv* /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(gMutex);
    return engine().stop() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeClose(
        JNIEnv* /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(gMutex);
    engine().close();
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeWrite(
        JNIEnv* env, jobject /* thiz */,
        jfloatArray data, jint offset, jint numFrames, jlong timeoutNs) {
    if (!data || numFrames <= 0) return 0;
    jfloat* rawElements = env->GetFloatArrayElements(data, nullptr);
    if (!rawElements) return 0;

    const int32_t written = engine().write(rawElements + offset, numFrames, timeoutNs);
    env->ReleaseFloatArrayElements(data, rawElements, JNI_ABORT);
    return written;
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeWriteDirectBuffer(
        JNIEnv* env, jobject /* thiz */,
        jobject directBuffer, jint byteOffset, jint numFrames, jlong timeoutNs) {
    if (!directBuffer || byteOffset < 0 || numFrames <= 0) return 0;
    auto* base = static_cast<uint8_t*>(env->GetDirectBufferAddress(directBuffer));
    const jlong cap = env->GetDirectBufferCapacity(directBuffer);
    if (!base || cap <= 0) return 0;
    const int64_t bytesNeeded = static_cast<int64_t>(numFrames) * engine().getBytesPerFrame();
    if (byteOffset + bytesNeeded > cap) return -1;
    return engine().writeRaw(base + byteOffset, numFrames, timeoutNs);
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeIsExclusive(
        JNIEnv* /* env */, jobject /* thiz */) {
    return engine().isExclusive() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeGetSampleRate(
        JNIEnv* /* env */, jobject /* thiz */) {
    return engine().getSampleRate();
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeGetFormatCode(
        JNIEnv* /* env */, jobject /* thiz */) {
    return engine().getFormatCode();
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeGetFramesPerBurst(
        JNIEnv* /* env */, jobject /* thiz */) {
    return engine().getFramesPerBurst();
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_AudioNativeBridge_nativeGetXRunCount(
        JNIEnv* /* env */, jobject /* thiz */) {
    return engine().getXRunCount();
}

} // extern "C"
