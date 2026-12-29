# Native audio libraries for Vibe Music.
#
# Automix DSP analysis (log-mel, vocal STFT, resampling, structure/key/BPM)
# lives in Rust (`native-rust/vibe-dsp`) with a pure-Kotlin fallback in `:shared`.
# The orphaned `vibemusic_analysis` C++ target was removed because its external
# `native/analyzer/*.cpp` source tree is no longer part of this repository.

cmake_minimum_required(VERSION 3.22.1)
project(vibemusic_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_library(log-lib log)

# 16KB page-size support (Android 15+ 16KB kernels, Play requirement): align
# LOAD segments to 16KB. A superset of 4KB alignment, so 4KB devices are
# unaffected. APK-side alignment of uncompressed .so files is handled by AGP.

# DSD playback (DSF/DFF). The decimator turns 1-bit DSD into float PCM for
# DsdExtractor; DST is the lossless compression SACD rips use inside DFF.
# DST is LGPL (see dsd/dst/NOTICE.md), so it is a library of its own that can
# be rebuilt or swapped without touching the rest.
add_library(vibemusic_dsd SHARED dsd/dsd_decimator.cpp)
target_compile_options(vibemusic_dsd PRIVATE -O3 -fno-fast-math -ffp-contract=off -fvisibility=hidden)
target_link_options(vibemusic_dsd PRIVATE "-Wl,-z,max-page-size=16384")

add_library(vibemusic_dst SHARED dsd/dst/decoder.c dsd/dst/jni.cpp)
target_compile_options(vibemusic_dst PRIVATE -O3 -fno-strict-aliasing -fvisibility=hidden)
target_link_options(vibemusic_dst PRIVATE "-Wl,-z,max-page-size=16384")

# Native AAudio Direct Audio Engine (MMAP / Exclusive Mixer Bypass)
find_library(aaudio-lib aaudio)

add_library(vibe_aaudio SHARED
    native-audio.cpp
    audio/aaudio_engine.cpp
    jni/aaudio_jni.cpp
)
target_include_directories(vibe_aaudio PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)
target_compile_options(vibe_aaudio PRIVATE -O3 -fvisibility=hidden)
target_link_libraries(vibe_aaudio ${aaudio-lib} ${log-lib})
target_link_options(vibe_aaudio PRIVATE "-Wl,-z,max-page-size=16384")

# Native Linux usbdevfs UAC 1.0/2.0 Isochronous USB DAC driver
add_library(vibe_usb_isoc SHARED
    usb/usb_isoc_driver.cpp
    jni/usb_isoc_jni.cpp
)
target_include_directories(vibe_usb_isoc PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)
target_compile_options(vibe_usb_isoc PRIVATE -O3 -fvisibility=hidden)
target_link_libraries(vibe_usb_isoc ${log-lib})
target_link_options(vibe_usb_isoc PRIVATE "-Wl,-z,max-page-size=16384")
