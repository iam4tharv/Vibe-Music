#!/usr/bin/env bash
# Compiles the Vibe Music Rust SIMD Audio & DSP Engine (vibe_dsp_rs)
# into app/src/main/jniLibs for arm64-v8a and armeabi-v7a with Android 15+
# 16KB ELF page-size alignment.
#
# Prerequisites:
#   rustup target add aarch64-linux-android armv7-linux-androideabi
#   cargo install cargo-ndk
#   export ANDROID_NDK_HOME=/path/to/android-ndk

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CRATE_DIR="${ROOT_DIR}/native-rust/vibe-dsp"
OUT_DIR="${ROOT_DIR}/app/src/main/jniLibs"

if ! command -v cargo >/dev/null 2>&1; then
  echo "[vibe_dsp_rs] cargo not found; skipping native Rust build (Kotlin fallback active)."
  exit 0
fi

if ! cargo ndk --version >/dev/null 2>&1; then
  echo "[vibe_dsp_rs] cargo-ndk not found (install via 'cargo install cargo-ndk'); skipping native Rust build."
  exit 0
fi

mkdir -p "${OUT_DIR}"

echo "[vibe_dsp_rs] Building release .so libraries for arm64-v8a and armeabi-v7a (16 KB ELF aligned)..."
RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384" \
cargo ndk \
  --manifest-path "${CRATE_DIR}/Cargo.toml" \
  -t arm64-v8a \
  -t armeabi-v7a \
  --platform 26 \
  -o "${OUT_DIR}" \
  build --release

echo "[vibe_dsp_rs] Built libvibe_dsp_rs.so into ${OUT_DIR}"
