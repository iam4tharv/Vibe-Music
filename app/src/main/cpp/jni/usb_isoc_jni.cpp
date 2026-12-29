#include <jni.h>
#include "../usb/usb_isoc_driver.h"

using namespace vibe;

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeCreate(
        JNIEnv* /* env */, jobject /* thiz */) {
    return reinterpret_cast<jlong>(new UsbIsocDriver());
}

JNIEXPORT void JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeDestroy(
        JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    delete driver;
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeOpen(
        JNIEnv* /* env */, jobject /* thiz */,
        jlong handle,
        jint fd,
        jint controlInterfaceNumber,
        jint streamingInterfaceNumber,
        jint altSetting,
        jint outEndpointAddress,
        jint feedbackEndpointAddress,
        jint maxPacketSize,
        jint interval,
        jint uacVersion,
        jint clockSourceId,
        jint sampleRateHz,
        jint channelCount,
        jint bytesPerSample,
        jboolean isHighSpeed) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    if (!driver) return JNI_FALSE;

    UsbIsocConfig cfg{};
    cfg.fd = fd;
    cfg.controlInterfaceNumber = controlInterfaceNumber;
    cfg.streamingInterfaceNumber = streamingInterfaceNumber;
    cfg.altSetting = altSetting;
    cfg.outEndpointAddress = outEndpointAddress;
    cfg.feedbackEndpointAddress = feedbackEndpointAddress;
    cfg.maxPacketSize = maxPacketSize;
    cfg.intervalMsOrUframes = interval;
    cfg.uacVersion = uacVersion;
    cfg.clockSourceId = clockSourceId;
    cfg.sampleRateHz = sampleRateHz;
    cfg.channelCount = channelCount;
    cfg.bytesPerSample = bytesPerSample;
    cfg.isHighSpeed = (isHighSpeed == JNI_TRUE);

    return driver->open(cfg) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeWriteDirectBuffer(
        JNIEnv* env, jobject /* thiz */,
        jlong handle, jobject directBuffer, jint byteOffset, jint byteCount) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    if (!driver || !directBuffer || byteOffset < 0 || byteCount <= 0) return -1;
    auto* base = static_cast<uint8_t*>(env->GetDirectBufferAddress(directBuffer));
    const jlong cap = env->GetDirectBufferCapacity(directBuffer);
    if (!base || byteOffset + static_cast<jlong>(byteCount) > cap) return -1;
    return driver->write(base + byteOffset, byteCount);
}

JNIEXPORT void JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeFlush(
        JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    if (driver) driver->flush();
}

JNIEXPORT void JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeClose(
        JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    if (driver) driver->close();
}

JNIEXPORT jboolean JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeIsOpen(
        JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    return (driver && driver->isOpen()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeGetFramesSubmitted(
        JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    return driver ? driver->getFramesSubmitted() : 0L;
}

JNIEXPORT jlong JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeGetUnderrunCount(
        JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    return driver ? driver->getUnderrunCount() : 0L;
}

JNIEXPORT jint JNICALL
Java_com_music_vibe_playback_audio_usb_NativeUsbIsoDriver_nativeGetLastError(
        JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    auto* driver = reinterpret_cast<UsbIsocDriver*>(handle);
    return driver ? driver->getLastError() : 0;
}

} // extern "C"
