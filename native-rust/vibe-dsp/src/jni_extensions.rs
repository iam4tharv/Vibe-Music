//! Modular zero-panic JNI bindings for `com.music.vibe.playback.audio.RustCoreBridge`.
//!
//! Every entry point validates bounds and returns null/empty/sentinel on error instead of
//! calling `.unwrap()` or `.expect()`, keeping `panic = "abort"` builds non-fatal.

use crate::analysis;
use crate::eq_math::{self, EQ_SLOTS, RESPONSE_POINTS};
use crate::lyrics;
use crate::matcher::{self, MatchCandidate, MatchTarget};
use crate::palette;
use crate::taggers::{self, TagMetadata};
use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray, JString};
use jni::sys::{jboolean, jdouble, jfloat, jint, jlong};
use jni::JNIEnv;

fn opt_string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(|js| js.into())
}

fn byte_vec(env: &JNIEnv, arr: &JByteArray) -> Option<Vec<u8>> {
    if arr.is_null() {
        return None;
    }
    let len = env.get_array_length(arr).ok()? as usize;
    let mut i8_buf = vec![0i8; len];
    if env.get_byte_array_region(arr, 0, &mut i8_buf).is_err() {
        return None;
    }
    Some(i8_buf.into_iter().map(|b| b as u8).collect())
}

fn to_jbyte_array<'local>(env: &JNIEnv<'local>, data: &[u8]) -> JByteArray<'local> {
    let Ok(arr) = env.new_byte_array(data.len() as i32) else {
        return JByteArray::default();
    };
    if !data.is_empty() {
        let i8_slice: Vec<i8> = data.iter().map(|&b| b as i8).collect();
        let _ = env.set_byte_array_region(&arr, 0, &i8_slice);
    }
    arr
}

fn to_jfloat_array<'local>(env: &JNIEnv<'local>, data: &[f32]) -> JFloatArray<'local> {
    let Ok(arr) = env.new_float_array(data.len() as i32) else {
        return JFloatArray::default();
    };
    if !data.is_empty() {
        let _ = env.set_float_array_region(&arr, 0, data);
    }
    arr
}

// ── EQ Curve & Loudness Math ─────────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeEqPreamp(
    env: JNIEnv,
    _class: JClass,
    gains_db: JFloatArray,
    qs: JFloatArray,
) -> jfloat {
    let mut g = [0.0_f32; EQ_SLOTS];
    let mut q = [0.707_f32; EQ_SLOTS];
    if env.get_float_array_region(&gains_db, 0, &mut g).is_err()
        || env.get_float_array_region(&qs, 0, &mut q).is_err()
    {
        return 0.0;
    }
    eq_math::preamp_for(&g, &q)
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeEqResponseCurve<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    gains_db: JFloatArray<'local>,
    qs: JFloatArray<'local>,
) -> JFloatArray<'local> {
    let mut g = [0.0_f32; EQ_SLOTS];
    let mut q = [0.707_f32; EQ_SLOTS];
    if env.get_float_array_region(&gains_db, 0, &mut g).is_err()
        || env.get_float_array_region(&qs, 0, &mut q).is_err()
    {
        return JFloatArray::default();
    }
    let mut curve = [0.0_f32; RESPONSE_POINTS];
    eq_math::response_curve(&g, &q, &mut curve);
    to_jfloat_array(&env, &curve)
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeBlendTrim(
    _env: JNIEnv,
    _class: JClass,
    in_gain: jdouble,
    out_gain: jdouble,
) -> jfloat {
    eq_math::blend_trim_for(in_gain, out_gain) as jfloat
}

// ── Binary Media Taggers (FLAC / MP4 / WebM) ─────────────────────────────────

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeTagFlacHeader<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    head: JByteArray<'local>,
    title: JString<'local>,
    artist: JString<'local>,
    album: JString<'local>,
    lyrics_str: JString<'local>,
    word_lyrics: JString<'local>,
    word_field: JString<'local>,
    cover: JByteArray<'local>,
    cover_mime: JString<'local>,
) -> JByteArray<'local> {
    let Some(head_bytes) = byte_vec(&env, &head) else { return JByteArray::default() };
    let title_s = opt_string(&mut env, &title).unwrap_or_default();
    let artist_s = opt_string(&mut env, &artist).unwrap_or_default();
    let album_s = opt_string(&mut env, &album);
    let lyrics_s = opt_string(&mut env, &lyrics_str);
    let words_s = opt_string(&mut env, &word_lyrics);
    let field_s = opt_string(&mut env, &word_field).unwrap_or_default();
    let cover_b = byte_vec(&env, &cover);
    let mime_s = opt_string(&mut env, &cover_mime).unwrap_or_else(|| "image/jpeg".to_string());

    let meta = TagMetadata {
        title: &title_s,
        artist: &artist_s,
        album: album_s.as_deref(),
        lyrics: lyrics_s.as_deref(),
        word_lyrics: words_s.as_deref(),
        word_lyrics_field: &field_s,
        cover: cover_b.as_deref(),
        cover_mime: &mime_s,
        cover_is_png: false,
    };
    let Some(rewrite) = taggers::tag_flac_header(&head_bytes, &meta) else {
        return JByteArray::default();
    };
    // Wire format: [audio_start: u32 LE] + metadata bytes.
    let mut packed = Vec::with_capacity(4 + rewrite.metadata.len());
    packed.extend_from_slice(&(rewrite.audio_start as u32).to_le_bytes());
    packed.extend_from_slice(&rewrite.metadata);
    to_jbyte_array(&env, &packed)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeTagMp4<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
    title: JString<'local>,
    artist: JString<'local>,
    album: JString<'local>,
    lyrics_str: JString<'local>,
    word_lyrics: JString<'local>,
    word_field: JString<'local>,
    cover: JByteArray<'local>,
    cover_is_png: jboolean,
) -> JByteArray<'local> {
    let Some(input) = byte_vec(&env, &bytes) else { return JByteArray::default() };
    let title_s = opt_string(&mut env, &title).unwrap_or_default();
    let artist_s = opt_string(&mut env, &artist).unwrap_or_default();
    let album_s = opt_string(&mut env, &album);
    let lyrics_s = opt_string(&mut env, &lyrics_str);
    let words_s = opt_string(&mut env, &word_lyrics);
    let field_s = opt_string(&mut env, &word_field).unwrap_or_default();
    let cover_b = byte_vec(&env, &cover);

    let meta = TagMetadata {
        title: &title_s,
        artist: &artist_s,
        album: album_s.as_deref(),
        lyrics: lyrics_s.as_deref(),
        word_lyrics: words_s.as_deref(),
        word_lyrics_field: &field_s,
        cover: cover_b.as_deref(),
        cover_mime: if cover_is_png != 0 { "image/png" } else { "image/jpeg" },
        cover_is_png: cover_is_png != 0,
    };
    let Some(out) = taggers::tag_mp4(&input, &meta) else {
        return JByteArray::default();
    };
    to_jbyte_array(&env, &out)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeTagWebm<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
    title: JString<'local>,
    artist: JString<'local>,
    album: JString<'local>,
    lyrics_str: JString<'local>,
    word_lyrics: JString<'local>,
    word_field: JString<'local>,
    cover: JByteArray<'local>,
    cover_mime: JString<'local>,
) -> JByteArray<'local> {
    let Some(input) = byte_vec(&env, &bytes) else { return JByteArray::default() };
    let title_s = opt_string(&mut env, &title).unwrap_or_default();
    let artist_s = opt_string(&mut env, &artist).unwrap_or_default();
    let album_s = opt_string(&mut env, &album);
    let lyrics_s = opt_string(&mut env, &lyrics_str);
    let words_s = opt_string(&mut env, &word_lyrics);
    let field_s = opt_string(&mut env, &word_field).unwrap_or_default();
    let cover_b = byte_vec(&env, &cover);
    let mime_s = opt_string(&mut env, &cover_mime).unwrap_or_else(|| "image/jpeg".to_string());

    let meta = TagMetadata {
        title: &title_s,
        artist: &artist_s,
        album: album_s.as_deref(),
        lyrics: lyrics_s.as_deref(),
        word_lyrics: words_s.as_deref(),
        word_lyrics_field: &field_s,
        cover: cover_b.as_deref(),
        cover_mime: &mime_s,
        cover_is_png: false,
    };
    let Some(out) = taggers::tag_webm(&input, &meta) else {
        return JByteArray::default();
    };
    to_jbyte_array(&env, &out)
}

// ── Lyrics Parsing (Enhanced A2 LRC & TTML) ──────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeParseEnhancedLrc<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    lrc: JString<'local>,
) -> JByteArray<'local> {
    let Some(text) = opt_string(&mut env, &lrc) else { return JByteArray::default() };
    let lines = lyrics::parse_enhanced_lrc(&text);
    if lines.is_empty() {
        return JByteArray::default();
    }
    to_jbyte_array(&env, &lyrics::encode_lines_binary(&lines))
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeParseTtml<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ttml: JString<'local>,
) -> JByteArray<'local> {
    let Some(text) = opt_string(&mut env, &ttml) else { return JByteArray::default() };
    let lines = lyrics::parse_ttml(&text);
    if lines.is_empty() {
        return JByteArray::default();
    }
    to_jbyte_array(&env, &lyrics::encode_lines_binary(&lines))
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeDecodeEntities<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    input: JString<'local>,
) -> JString<'local> {
    let Some(text) = opt_string(&mut env, &input) else {
        return JString::default();
    };
    let decoded = lyrics::decode_entities(&text);
    env.new_string(decoded).unwrap_or_default()
}

// ── Track Matching & Kana Romaji ─────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeRomajiOf<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    input: JString<'local>,
) -> JString<'local> {
    let Some(text) = opt_string(&mut env, &input) else {
        return JString::default();
    };
    env.new_string(matcher::romaji_of(&text)).unwrap_or_default()
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeScoreCandidate(
    mut env: JNIEnv,
    _class: JClass,
    cand_title: JString,
    cand_artist: JString,
    cand_duration: JString,
    cand_album: JString,
    cand_explicit: jint, // -1 unknown, 0 clean, 1 explicit
    tgt_title: JString,
    tgt_artist: JString,
    tgt_duration_sec: jint, // < 0 unknown
    tgt_album: JString,
    tgt_explicit: jint,
    tgt_is_video: jboolean,
) -> jint {
    let ct = opt_string(&mut env, &cand_title).unwrap_or_default();
    let ca = opt_string(&mut env, &cand_artist).unwrap_or_default();
    let cd = opt_string(&mut env, &cand_duration).unwrap_or_default();
    let calb = opt_string(&mut env, &cand_album);
    let tt = opt_string(&mut env, &tgt_title).unwrap_or_default();
    let ta = opt_string(&mut env, &tgt_artist).unwrap_or_default();
    let talb = opt_string(&mut env, &tgt_album);

    let cand = MatchCandidate {
        title: &ct,
        artist: &ca,
        duration_text: &cd,
        album: calb.as_deref(),
        is_explicit: match cand_explicit {
            0 => Some(false),
            1 => Some(true),
            _ => None,
        },
    };
    let target = MatchTarget {
        title: &tt,
        artist: &ta,
        duration_sec: (tgt_duration_sec >= 0).then_some(tgt_duration_sec),
        album: talb.as_deref(),
        is_explicit: match tgt_explicit {
            0 => Some(false),
            1 => Some(true),
            _ => None,
        },
        is_video: tgt_is_video != 0,
    };
    matcher::score_candidate(&cand, &target).unwrap_or(i32::MIN)
}

// ── Artwork Palette & Luminance ──────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeExtractArtworkSeed<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    width: jint,
    height: jint,
) -> JIntArray<'local> {
    if width <= 0 || height <= 0 {
        return JIntArray::default();
    }
    let Ok(len) = env.get_array_length(&pixels) else { return JIntArray::default() };
    let mut i32_buf = vec![0i32; len as usize];
    if env.get_int_array_region(&pixels, 0, &mut i32_buf).is_err() {
        return JIntArray::default();
    }
    let u32_buf: Vec<u32> = i32_buf.into_iter().map(|p| p as u32).collect();
    let Some(seed) = palette::extract_artwork_seed(&u32_buf, width as usize, height as usize) else {
        return JIntArray::default();
    };
    let packed = [
        seed.dominant_rgb as i32,
        seed.vibrant_rgb as i32,
        seed.edge_rgb as i32,
        seed.top_band_luminance.to_bits() as i32,
        seed.scrim_alpha.to_bits() as i32,
    ];
    let Ok(out) = env.new_int_array(5) else { return JIntArray::default() };
    let _ = env.set_int_array_region(&out, 0, &packed);
    out
}

// ── Automix Analysis Engine ──────────────────────────────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeComputeMel<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    samples: JFloatArray<'local>,
    sample_rate: jdouble,
) -> JFloatArray<'local> {
    let Ok(len) = env.get_array_length(&samples) else { return JFloatArray::default() };
    let mut buf = vec![0.0_f32; len as usize];
    if env.get_float_array_region(&samples, 0, &mut buf).is_err() {
        return JFloatArray::default();
    }
    let Some(mel) = analysis::compute_mel_spectrogram(&buf, sample_rate) else {
        return JFloatArray::default();
    };
    to_jfloat_array(&env, &mel)
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeComputeVocalStft<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    left: JFloatArray<'local>,
    right: JFloatArray<'local>,
    sample_rate: jdouble,
) -> JFloatArray<'local> {
    let Ok(ll) = env.get_array_length(&left) else { return JFloatArray::default() };
    let Ok(rl) = env.get_array_length(&right) else { return JFloatArray::default() };
    if ll != rl {
        return JFloatArray::default();
    }
    let mut l_buf = vec![0.0_f32; ll as usize];
    let mut r_buf = vec![0.0_f32; rl as usize];
    if env.get_float_array_region(&left, 0, &mut l_buf).is_err()
        || env.get_float_array_region(&right, 0, &mut r_buf).is_err()
    {
        return JFloatArray::default();
    }
    let Some(stft) = analysis::compute_vocal_stft(&l_buf, &r_buf, sample_rate) else {
        return JFloatArray::default();
    };
    to_jfloat_array(&env, &stft)
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeResampleMono<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    samples: JFloatArray<'local>,
    in_rate: jdouble,
    out_rate: jdouble,
) -> JFloatArray<'local> {
    let Ok(len) = env.get_array_length(&samples) else { return JFloatArray::default() };
    let mut buf = vec![0.0_f32; len as usize];
    if env.get_float_array_region(&samples, 0, &mut buf).is_err() {
        return JFloatArray::default();
    }
    let out = analysis::resample_mono(&buf, in_rate, out_rate);
    to_jfloat_array(&env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_music_vibe_playback_audio_RustCoreBridge_nativeAnalyzeStructure<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    samples: JFloatArray<'local>,
    sample_rate: jdouble,
    duration: jdouble,
) -> JByteArray<'local> {
    let Ok(len) = env.get_array_length(&samples) else { return JByteArray::default() };
    let mut buf = vec![0.0_f32; len as usize];
    if env.get_float_array_region(&samples, 0, &mut buf).is_err() {
        return JByteArray::default();
    }
    let Some(s) = analysis::analyze_structure(&buf, sample_rate, duration) else {
        return JByteArray::default();
    };
    // Compact LE binary payload: 12 f64 scalars + key_len: u32 + key_utf8 + e_count: u32 + (t,e)* + le_count: u32 + (t,e)*.
    let mut out = Vec::with_capacity(128 + s.energy_curve.len() * 16 + s.low_energy_curve.len() * 16);
    for v in [
        s.duration,
        s.bpm,
        s.beat_interval,
        s.first_beat,
        s.beat_confidence,
        s.key_confidence,
        s.audible_start,
        s.intro_end,
        s.outro_start,
        s.content_end,
        s.mix_in,
        s.mix_out,
    ] {
        out.extend_from_slice(&v.to_le_bytes());
    }
    let kb = s.key.as_bytes();
    out.extend_from_slice(&(kb.len() as u32).to_le_bytes());
    out.extend_from_slice(kb);
    out.extend_from_slice(&(s.energy_curve.len() as u32).to_le_bytes());
    for (t, e) in s.energy_curve {
        out.extend_from_slice(&t.to_le_bytes());
        out.extend_from_slice(&e.to_le_bytes());
    }
    out.extend_from_slice(&(s.low_energy_curve.len() as u32).to_le_bytes());
    for (t, e) in s.low_energy_curve {
        out.extend_from_slice(&t.to_le_bytes());
        out.extend_from_slice(&e.to_le_bytes());
    }
    to_jbyte_array(&env, &out)
}

#[allow(dead_code)]
fn _keep_jlong_import(_: jlong) {}
