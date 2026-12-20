//! JNI bindings for `com.music.vibe.playback.audio.RustDspBridge`.
//! All entry points guard against panics and null handles so native errors never crash the app.

use crate::{aligner, dsd_prep, ABI_VERSION, ALL_CAPABILITIES};
use crate::dsp_chain::{DspParamsSnapshot, FusedDspChain, EQ_SLOTS};
use crate::pcm::{self, TpdfDither};
use crate::resampler::KaiserResampler;
use jni::objects::{JByteArray, JByteBuffer, JClass, JDoubleArray, JFloatArray};
use jni::sys::{jboolean, jdouble, jfloat, jint, jlong};
use jni::JNIEnv;
use std::sync::Mutex;

static GLOBAL_DITHER: Mutex<Option<TpdfDither>> = Mutex::new(None);

fn with_dither<F, R>(f: F) -> R
where
    F: FnOnce(&mut TpdfDither) -> R,
{
    let mut guard = GLOBAL_DITHER.lock().unwrap_or_else(|e| e.into_inner());
    let dither = guard.get_or_insert_with(|| TpdfDither::new(0x5649_4245_4453_5031));
    f(dither)
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeAbiVersion(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    ABI_VERSION
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeCapabilities(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    ALL_CAPABILITIES
}

// ── 128-Tap Kaiser Sinc Resampler ────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeCreateResampler(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    Box::into_raw(Box::new(KaiserResampler::new())) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeConfigureResampler(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    in_rate: jint,
    out_rate: jint,
    channels: jint,
) {
    if handle == 0 {
        return;
    }
    let resampler = unsafe { &mut *(handle as *mut KaiserResampler) };
    resampler.configure(in_rate.max(0) as u32, out_rate.max(0) as u32, channels.max(1) as usize);
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeProcessResampler(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    input: JFloatArray,
    in_frames: jint,
    output: JFloatArray,
    max_out_frames: jint,
) -> jint {
    if handle == 0 || in_frames <= 0 || max_out_frames <= 0 {
        return 0;
    }
    let resampler = unsafe { &mut *(handle as *mut KaiserResampler) };
    let Ok(in_len) = env.get_array_length(&input) else { return 0 };
    let Ok(out_len) = env.get_array_length(&output) else { return 0 };
    let mut in_buf = vec![0.0_f32; in_len as usize];
    if env.get_float_array_region(&input, 0, &mut in_buf).is_err() {
        return 0;
    }
    let mut out_buf = vec![0.0_f32; out_len as usize];
    let written = resampler.process(&in_buf, in_frames as usize, &mut out_buf, max_out_frames as usize);
    if written > 0 {
        let written_samples = (written * resampler.channels().max(1)).min(out_len as usize);
        let _ = env.set_float_array_region(&output, 0, &out_buf[..written_samples]);
    }
    written as jint
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeFlushResampler(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle == 0 {
        return;
    }
    let resampler = unsafe { &mut *(handle as *mut KaiserResampler) };
    resampler.flush();
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeDestroyResampler(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe { drop(Box::from_raw(handle as *mut KaiserResampler)) };
    }
}

// ── Fused 64-Bit DSP Chain ───────────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeCreateDspChain(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    Box::into_raw(Box::new(FusedDspChain::new())) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeConfigureDspChain(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    sample_rate: jint,
    channels: jint,
) {
    if handle == 0 {
        return;
    }
    let chain = unsafe { &mut *(handle as *mut FusedDspChain) };
    chain.configure(sample_rate.max(0) as u32, channels.max(1) as usize);
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeProcessDspChain(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    samples: JFloatArray,
    frames: jint,
    spatial_enabled: jboolean,
    eq_gains: JFloatArray,
    eq_qs: JFloatArray,
    eq_preamp_db: jfloat,
    eq_balance: jfloat,
    low_pass_hz: jfloat,
    high_pass_hz: jfloat,
    echo_engaged: jboolean,
    echo_delay_sec: jfloat,
    echo_send: jfloat,
    echo_dry: jfloat,
    echo_gen: jint,
    loud_gain: jfloat,
    loud_trim: jfloat,
    loud_snap: jboolean,
) {
    if handle == 0 || frames <= 0 {
        return;
    }
    let chain = unsafe { &mut *(handle as *mut FusedDspChain) };

    let mut gains = [0.0_f32; EQ_SLOTS];
    let mut qs = [0.707_f32; EQ_SLOTS];
    let _ = env.get_float_array_region(&eq_gains, 0, &mut gains);
    let _ = env.get_float_array_region(&eq_qs, 0, &mut qs);

    let params = DspParamsSnapshot {
        spatial_enabled: spatial_enabled != 0,
        eq_gains_db: gains,
        eq_qs: qs,
        eq_preamp_db,
        eq_balance,
        transition_low_pass_hz: low_pass_hz,
        transition_high_pass_hz: high_pass_hz,
        echo_engaged: echo_engaged != 0,
        echo_delay_seconds: echo_delay_sec,
        echo_send,
        echo_dry,
        echo_generation: echo_gen,
        loudness_gain: loud_gain,
        loudness_trim: loud_trim,
        loudness_snap: loud_snap != 0,
    };

    let Ok(arr_len) = env.get_array_length(&samples) else { return };
    if arr_len <= 0 {
        return;
    }
    let buf = chain.borrow_scratch(arr_len as usize);
    if env.get_float_array_region(&samples, 0, buf).is_err() {
        return;
    }
    chain.process_in_place(buf, frames as usize, &params);
    let _ = env.set_float_array_region(&samples, 0, buf);
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeFlushDspChain(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle == 0 {
        return;
    }
    let chain = unsafe { &mut *(handle as *mut FusedDspChain) };
    chain.flush();
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeDestroyDspChain(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe { drop(Box::from_raw(handle as *mut FusedDspChain)) };
    }
}

// ── Direct ByteBuffer PCM Codec + TPDF Dither ────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeDecodePcmDirect(
    env: JNIEnv,
    _class: JClass,
    input_buf: JByteBuffer,
    byte_offset: jint,
    byte_len: jint,
    encoding: jint,
    dst: JFloatArray,
    total_samples: jint,
) -> jint {
    if byte_offset < 0 || byte_len <= 0 || total_samples <= 0 {
        return 0;
    }
    let Ok(ptr) = env.get_direct_buffer_address(&input_buf) else { return 0 };
    let Ok(cap) = env.get_direct_buffer_capacity(&input_buf) else { return 0 };
    let start = byte_offset as usize;
    let len = byte_len as usize;
    if start + len > cap {
        return 0;
    }
    let src = unsafe { std::slice::from_raw_parts(ptr.add(start), len) };
    let mut floats = vec![0.0_f32; total_samples as usize];
    let decoded = pcm::decode_pcm(src, encoding, &mut floats, total_samples as usize);
    if decoded > 0 {
        let _ = env.set_float_array_region(&dst, 0, &floats[..decoded]);
    }
    decoded as jint
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeEncodePcmDirect(
    env: JNIEnv,
    _class: JClass,
    src: JFloatArray,
    src_offset: jint,
    total_samples: jint,
    encoding: jint,
    output_buf: JByteBuffer,
    byte_offset: jint,
    byte_cap: jint,
    dither_enabled: jboolean,
) -> jint {
    if src_offset < 0 || total_samples <= 0 || byte_offset < 0 || byte_cap <= 0 {
        return 0;
    }
    let Ok(ptr) = env.get_direct_buffer_address(&output_buf) else { return 0 };
    let Ok(cap) = env.get_direct_buffer_capacity(&output_buf) else { return 0 };
    let start = byte_offset as usize;
    let len = byte_cap as usize;
    if start + len > cap {
        return 0;
    }
    let mut floats = vec![0.0_f32; total_samples as usize];
    if env.get_float_array_region(&src, src_offset, &mut floats).is_err() {
        return 0;
    }
    let dst = unsafe { std::slice::from_raw_parts_mut(ptr.add(start), len) };
    let written = with_dither(|d| {
        pcm::encode_pcm(&floats, encoding, dst, total_samples as usize, dither_enabled != 0, d)
    });
    written as jint
}

// ── FFT Audio Aligner ────────────────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeComputeEnergyEnvelope<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    samples: JFloatArray<'local>,
    sample_rate: jdouble,
    hop_ms: jdouble,
    win_ms: jdouble,
) -> JFloatArray<'local> {
    let Ok(len) = env.get_array_length(&samples) else {
        return JFloatArray::default();
    };
    let mut buf = vec![0.0_f32; len as usize];
    if env.get_float_array_region(&samples, 0, &mut buf).is_err() {
        return JFloatArray::default();
    }
    let env_vec = aligner::compute_energy_envelope(&buf, sample_rate, hop_ms, win_ms);
    let Ok(out) = env.new_float_array(env_vec.len() as i32) else {
        return JFloatArray::default();
    };
    if !env_vec.is_empty() {
        let _ = env.set_float_array_region(&out, 0, &env_vec);
    }
    out
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeCrossCorrelate<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    source_env: JFloatArray<'local>,
    target_env: JFloatArray<'local>,
    hop_ms: jdouble,
    max_lag_sec: jdouble,
) -> JDoubleArray<'local> {
    let Ok(out) = env.new_double_array(4) else {
        return JDoubleArray::default();
    };
    let Ok(n) = env.get_array_length(&source_env) else { return out };
    let Ok(m) = env.get_array_length(&target_env) else { return out };
    let mut src = vec![0.0_f32; n as usize];
    let mut tgt = vec![0.0_f32; m as usize];
    if env.get_float_array_region(&source_env, 0, &mut src).is_err()
        || env.get_float_array_region(&target_env, 0, &mut tgt).is_err()
    {
        return out;
    }
    let corr = aligner::cross_correlate(&src, &tgt, hop_ms, max_lag_sec);
    let packed = [
        corr.lag_frames as f64,
        corr.confidence,
        corr.floor as f64,
        corr.ceiling as f64,
    ];
    let _ = env.set_double_array_region(&out, 0, &packed);
    out
}

// ── DSD Byte Normalization ───────────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeNormalizeDsdBlock(
    env: JNIEnv,
    _class: JClass,
    src_bytes: JByteArray,
    dst_bytes: JByteArray,
    frame_count: jint,
    channels: jint,
    is_dsf: jboolean,
    block_bytes: jint,
    lsb_first: jboolean,
) -> jint {
    if frame_count <= 0 || channels <= 0 {
        return 0;
    }
    let Ok(src_len) = env.get_array_length(&src_bytes) else { return 0 };
    let Ok(dst_len) = env.get_array_length(&dst_bytes) else { return 0 };
    let mut src_i8 = vec![0i8; src_len as usize];
    if env.get_byte_array_region(&src_bytes, 0, &mut src_i8).is_err() {
        return 0;
    }
    let src_u8: &[u8] = unsafe { std::slice::from_raw_parts(src_i8.as_ptr() as *const u8, src_i8.len()) };
    let mut dst_u8 = vec![0u8; dst_len as usize];
    let written = dsd_prep::normalize_dsd_block(
        src_u8,
        &mut dst_u8,
        frame_count as usize,
        channels as usize,
        is_dsf != 0,
        block_bytes.max(0) as usize,
        lsb_first != 0,
    );
    if written > 0 {
        let dst_i8: &[i8] = unsafe { std::slice::from_raw_parts(dst_u8.as_ptr() as *const i8, written) };
        let _ = env.set_byte_array_region(&dst_bytes, 0, dst_i8);
    }
    written as jint
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeDstCrc32(
    env: JNIEnv,
    _class: JClass,
    bytes: JByteArray,
    offset: jint,
    length: jint,
) -> jint {
    if offset < 0 || length <= 0 {
        return 0;
    }
    let Ok(arr_len) = env.get_array_length(&bytes) else { return 0 };
    let start = offset as usize;
    let len = length as usize;
    if start + len > arr_len as usize {
        return 0;
    }
    let mut slice_i8 = vec![0i8; len];
    if env.get_byte_array_region(&bytes, offset, &mut slice_i8).is_err() {
        return 0;
    }
    let slice_u8: &[u8] = unsafe { std::slice::from_raw_parts(slice_i8.as_ptr() as *const u8, len) };
    dsd_prep::dst_crc32(slice_u8) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustDspBridge_nativeDownmixPcm16MonoDirect(
    env: JNIEnv,
    _class: JClass,
    input_buf: JByteBuffer,
    byte_offset: jint,
    byte_len: jint,
    channels: jint,
    dst: JFloatArray,
    dst_offset: jint,
    max_frames: jint,
) -> jint {
    if byte_offset < 0 || byte_len <= 0 || channels <= 0 || dst_offset < 0 || max_frames <= 0 {
        return 0;
    }
    let Ok(ptr) = env.get_direct_buffer_address(&input_buf) else { return 0 };
    let Ok(cap) = env.get_direct_buffer_capacity(&input_buf) else { return 0 };
    let start = byte_offset as usize;
    let len = byte_len as usize;
    if start + len > cap {
        return 0;
    }
    let Ok(dst_len) = env.get_array_length(&dst) else { return 0 };
    let d_off = dst_offset as usize;
    let max_f = max_frames as usize;
    if d_off + max_f > dst_len as usize {
        return 0;
    }
    let src = unsafe { std::slice::from_raw_parts(ptr.add(start), len) };
    let mut out = vec![0.0_f32; max_f];
    let frames = pcm::downmix_pcm16_to_mono(src, channels as usize, &mut out);
    if frames > 0 {
        let _ = env.set_float_array_region(&dst, dst_offset, &out[..frames]);
    }
    frames as jint
}
