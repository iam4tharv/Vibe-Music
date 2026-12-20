/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard).
 *
 * Copyright (C) 2026 SFG545 (original Orchard implementation)
 * Copyright (C) 2026 Kushagra Singh (Vibe Music adaptation)
 *
 * This program is distributed under the GNU Affero General Public License,
 * version 3 or later. See LICENSE for details.
 */

//! Unified Automix signal-processing & audio analysis engine in Rust.
//!
//! Uses `rustfft` (already bundled in `vibe_dsp_rs`) and reuses `KaiserResampler`,
//! eliminating the missing external C++ `vibemusic_analysis` source tree:
//! - Beat This! Slaney 128-band log-mel spectrogram (22,050 Hz, n_fft 1024, hop 441)
//! - open-unmix planar stereo STFT (44,100 Hz, n_fft 4096, hop 1024, bin-major [2, 2049, frames])
//! - Parabolic-refined beat peak-picking, median tempo, and confidence
//! - Whole-track energy/low-energy envelope, autocorrelation BPM, Krumhansl key, and cue points

use crate::resampler::KaiserResampler;
use rustfft::num_complex::Complex;
use rustfft::FftPlanner;
use std::f64::consts::PI;

pub const MEL_SAMPLE_RATE: f64 = 22_050.0;
pub const MEL_N_FFT: usize = 1024;
pub const MEL_HOP: usize = 441;
pub const MEL_BANDS: usize = 128;
pub const MEL_F_MIN: f64 = 30.0;
pub const MEL_F_MAX: f64 = 11_000.0;

pub const VOCAL_SAMPLE_RATE: f64 = 44_100.0;
pub const VOCAL_N_FFT: usize = 4096;
pub const VOCAL_HOP: usize = 1024;
pub const VOCAL_BINS: usize = VOCAL_N_FFT / 2 + 1;

pub const ANALYSIS_SAMPLE_RATE: f64 = 11_025.0;

const BEAT_PEAK_WINDOW: usize = 7;
const MIN_BEATS: usize = 8;
const MIN_TEMPO: f64 = 40.0;
const MAX_TEMPO: f64 = 220.0;

const KRUMHANSL_MAJOR: [f64; 12] = [6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88];
const KRUMHANSL_MINOR: [f64; 12] = [6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17];
const KEY_NAMES: [&str; 12] = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"];

/// Offline mono anti-aliased Kaiser-sinc resampling (reuses `KaiserResampler`).
pub fn resample_mono(samples: &[f32], input_rate: f64, output_rate: f64) -> Vec<f32> {
    if samples.is_empty() || !input_rate.is_finite() || !output_rate.is_finite() || input_rate <= 0.0 || output_rate <= 0.0 {
        return Vec::new();
    }
    if (input_rate - output_rate).abs() < 1e-6 {
        return samples.to_vec();
    }
    let ratio = output_rate / input_rate;
    let est_out = ((samples.len() as f64) * ratio).ceil() as usize + 256;
    let mut out = vec![0.0_f32; est_out];
    let mut resampler = KaiserResampler::new();
    resampler.configure(input_rate.round() as u32, output_rate.round() as u32, 1);
    let written = resampler.process(samples, samples.len(), &mut out, est_out);
    out.truncate(written);
    out
}

/// Slaney mel scale conversion (linear below 1000 Hz, logarithmic above).
fn hz_to_mel_slaney(hz: f64) -> f64 {
    let f_min = 0.0;
    let f_sp = 200.0 / 3.0;
    let min_log_hz = 1000.0;
    let min_log_mel = (min_log_hz - f_min) / f_sp;
    let logstep = (6.4_f64).ln() / 27.0;
    if hz >= min_log_hz {
        min_log_mel + (hz / min_log_hz).ln() / logstep
    } else {
        (hz - f_min) / f_sp
    }
}

fn mel_to_hz_slaney(mel: f64) -> f64 {
    let f_min = 0.0;
    let f_sp = 200.0 / 3.0;
    let min_log_hz = 1000.0;
    let min_log_mel = (min_log_hz - f_min) / f_sp;
    let logstep = (6.4_f64).ln() / 27.0;
    if mel >= min_log_mel {
        min_log_hz * (logstep * (mel - min_log_mel)).exp()
    } else {
        f_min + f_sp * mel
    }
}

fn periodic_hann(n: usize) -> Vec<f64> {
    (0..n)
        .map(|i| 0.5 - 0.5 * (2.0 * PI * i as f64 / n as f64).cos())
        .collect()
}

fn reflect_sample(samples: &[f32], idx: isize) -> f32 {
    if samples.is_empty() {
        return 0.0;
    }
    let n = samples.len() as isize;
    if n == 1 {
        return samples[0];
    }
    let mut i = idx;
    while i < 0 || i >= n {
        if i < 0 {
            i = -i;
        } else {
            i = 2 * n - 2 - i;
        }
    }
    samples[i as usize]
}

fn build_slaney_filterbank(n_fft: usize, sr: f64, n_mels: usize, f_min: f64, f_max: f64) -> Vec<Vec<(usize, f64)>> {
    let n_bins = n_fft / 2 + 1;
    let mel_min = hz_to_mel_slaney(f_min);
    let mel_max = hz_to_mel_slaney(f_max);
    let mut pts = Vec::with_capacity(n_mels + 2);
    for i in 0..=(n_mels + 1) {
        let m = mel_min + (mel_max - mel_min) * (i as f64) / ((n_mels + 1) as f64);
        pts.push(mel_to_hz_slaney(m));
    }
    let mut bank = Vec::with_capacity(n_mels);
    for m in 0..n_mels {
        let lower = pts[m];
        let center = pts[m + 1];
        let upper = pts[m + 2];
        let norm = if upper > lower { 2.0 / (upper - lower) } else { 1.0 };
        let mut weights = Vec::new();
        for b in 0..n_bins {
            let hz = b as f64 * sr / n_fft as f64;
            let w = if hz >= lower && hz <= center && center > lower {
                (hz - lower) / (center - lower)
            } else if hz > center && hz <= upper && upper > center {
                (upper - hz) / (upper - center)
            } else {
                0.0
            };
            if w > 0.0 {
                weights.push((b, w * norm));
            }
        }
        bank.push(weights);
    }
    bank
}

/// Computes row-major `[frames, 128]` log-mel spectrogram matching Beat This! expectations.
pub fn compute_mel_spectrogram(samples: &[f32], sample_rate: f64) -> Option<Vec<f32>> {
    if samples.is_empty() || (sample_rate - MEL_SAMPLE_RATE).abs() > 1.0 {
        return None;
    }
    let pad = MEL_N_FFT / 2;
    let padded_len = samples.len().checked_add(2 * pad)?;
    if padded_len < MEL_N_FFT {
        return None;
    }
    let frames = (padded_len - MEL_N_FFT) / MEL_HOP + 1;
    let n_bins = MEL_N_FFT / 2 + 1;
    let window = periodic_hann(MEL_N_FFT);
    let bank = build_slaney_filterbank(MEL_N_FFT, sample_rate, MEL_BANDS, MEL_F_MIN, MEL_F_MAX);

    let mut planner = FftPlanner::<f64>::new();
    let fft = planner.plan_fft_forward(MEL_N_FFT);
    let mut buf = vec![Complex::new(0.0_f64, 0.0_f64); MEL_N_FFT];
    let mut mag = vec![0.0_f64; n_bins];
    let mut out = Vec::with_capacity(frames.checked_mul(MEL_BANDS)?);

    for f in 0..frames {
        let start = (f * MEL_HOP) as isize - pad as isize;
        for (i, w) in window.iter().enumerate() {
            let s = reflect_sample(samples, start + i as isize) as f64;
            buf[i] = Complex::new(s * w, 0.0);
        }
        fft.process(&mut buf);
        for b in 0..n_bins {
            mag[b] = (buf[b].re * buf[b].re + buf[b].im * buf[b].im).sqrt();
        }
        for band in &bank {
            let mut sum = 0.0_f64;
            for &(b, w) in band {
                sum += mag[b] * w;
            }
            out.push((1000.0 * sum).ln_1p() as f32);
        }
    }
    Some(out)
}

/// Computes bin-major `[2, 2049, frames]` magnitude STFT matching open-unmix expectations.
pub fn compute_vocal_stft(left: &[f32], right: &[f32], rate: f64) -> Option<Vec<f32>> {
    if left.is_empty() || left.len() != right.len() || (rate - VOCAL_SAMPLE_RATE).abs() > 1.0 {
        return None;
    }
    let pad = VOCAL_N_FFT / 2;
    let padded_len = left.len().checked_add(2 * pad)?;
    if padded_len < VOCAL_N_FFT {
        return None;
    }
    let frames = (padded_len - VOCAL_N_FFT) / VOCAL_HOP + 1;
    let total = 2usize.checked_mul(VOCAL_BINS)?.checked_mul(frames)?;
    let window = periodic_hann(VOCAL_N_FFT);

    let mut planner = FftPlanner::<f64>::new();
    let fft = planner.plan_fft_forward(VOCAL_N_FFT);
    let mut buf = vec![Complex::new(0.0_f64, 0.0_f64); VOCAL_N_FFT];
    let mut out = vec![0.0_f32; total];

    let channels = [left, right];
    for (c, chan) in channels.iter().enumerate() {
        for f in 0..frames {
            let start = (f * VOCAL_HOP) as isize - pad as isize;
            for (i, w) in window.iter().enumerate() {
                let s = reflect_sample(chan, start + i as isize) as f64;
                buf[i] = Complex::new(s * w, 0.0);
            }
            fft.process(&mut buf);
            for b in 0..VOCAL_BINS {
                let m = (buf[b].re * buf[b].re + buf[b].im * buf[b].im).sqrt() as f32;
                out[(c * VOCAL_BINS + b) * frames + f] = m;
            }
        }
    }
    Some(out)
}

fn median(values: &[f64]) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    let mut sorted = values.to_vec();
    sorted.sort_by(|a, b| a.total_cmp(b));
    sorted[sorted.len() / 2]
}

/// Local-maximum peak picking over 7-frame window with tie collapse and parabolic refinement.
pub fn pick_beat_peaks(logits: &[f32]) -> Vec<f64> {
    let half = (BEAT_PEAK_WINDOW / 2) as isize;
    let n = logits.len() as isize;
    let mut peaks = Vec::new();
    for i in 0..logits.len() {
        let v = logits[i];
        if v <= 0.0 || !v.is_finite() {
            continue;
        }
        let mut is_max = true;
        for off in -half..=half {
            let nb = i as isize + off;
            if nb >= 0 && nb < n && logits[nb as usize] > v {
                is_max = false;
                break;
            }
        }
        if is_max {
            peaks.push(i);
        }
    }

    let mut deduped = Vec::new();
    let mut idx = 0usize;
    while idx < peaks.len() {
        let mut mean = peaks[idx] as f64;
        let mut count = 1usize;
        while idx + 1 < peaks.len() && (peaks[idx + 1] as f64 - mean) <= 1.0 {
            idx += 1;
            count += 1;
            mean += (peaks[idx] as f64 - mean) / count as f64;
        }
        deduped.push(mean.round() as usize);
        idx += 1;
    }

    deduped
        .into_iter()
        .map(|frame| {
            if frame == 0 || frame + 1 >= logits.len() {
                return frame as f64;
            }
            let l = logits[frame - 1] as f64;
            let c = logits[frame] as f64;
            let r = logits[frame + 1] as f64;
            let denom = l - 2.0 * c + r;
            if denom.abs() <= 1e-9 {
                frame as f64
            } else {
                frame as f64 + (0.5 * (l - r) / denom).clamp(-0.5, 0.5)
            }
        })
        .collect()
}

pub fn tempo_from_beats(beats: &[f64]) -> f64 {
    if beats.len() < MIN_BEATS {
        return 0.0;
    }
    let gaps: Vec<f64> = beats.windows(2).map(|w| w[1] - w[0]).collect();
    let rough = median(&gaps);
    if rough <= 0.0 {
        return 0.0;
    }
    let kept: Vec<f64> = gaps
        .iter()
        .copied()
        .filter(|&g| (g - rough).abs() <= rough * 0.2)
        .collect();
    let interval = median(if kept.len() >= 4 { &kept } else { &gaps });
    if interval <= 0.0 {
        return 0.0;
    }
    let bpm = 60.0 / interval;
    if (MIN_TEMPO..=MAX_TEMPO).contains(&bpm) { bpm } else { 0.0 }
}

pub fn grid_confidence(beats: &[f64], peak_logits: &[f64]) -> f64 {
    if beats.len() < MIN_BEATS {
        return 0.0;
    }
    let gaps: Vec<f64> = beats.windows(2).map(|w| w[1] - w[0]).collect();
    let interval = median(&gaps);
    if interval <= 0.0 {
        return 0.0;
    }
    let regular = gaps.iter().filter(|&&g| (g - interval).abs() <= interval * 0.1).count() as f64 / gaps.len() as f64;
    let strength = 1.0 / (1.0 + (-(median(peak_logits) - 0.5)).exp());
    (0.35 + 0.4 * regular + 0.25 * strength).clamp(0.0, 0.95)
}

/// Compact summary returned by structural analysis (no JSON string overhead required).
#[derive(Clone, Debug)]
pub struct StructuralSummary {
    pub duration: f64,
    pub bpm: f64,
    pub beat_interval: f64,
    pub first_beat: f64,
    pub beat_confidence: f64,
    pub key: String,
    pub key_confidence: f64,
    pub audible_start: f64,
    pub intro_end: f64,
    pub outro_start: f64,
    pub content_end: f64,
    pub mix_in: f64,
    pub mix_out: f64,
    pub energy_curve: Vec<(f64, f64)>,
    pub low_energy_curve: Vec<(f64, f64)>,
}

fn estimate_key(samples: &[f32], sr: f64) -> (String, f64) {
    let n_fft = 2048usize;
    let hop = 2048usize;
    if samples.len() < n_fft {
        return (String::new(), 0.0);
    }
    let mut chroma = [0.0_f64; 12];
    let window = periodic_hann(n_fft);
    let mut planner = FftPlanner::<f64>::new();
    let fft = planner.plan_fft_forward(n_fft);
    let mut buf = vec![Complex::new(0.0_f64, 0.0_f64); n_fft];
    let mut pos = 0usize;
    let max_frames = 60usize;
    let step = ((samples.len() - n_fft) / hop / max_frames).max(1) * hop;
    while pos + n_fft <= samples.len() {
        for i in 0..n_fft {
            buf[i] = Complex::new(samples[pos + i] as f64 * window[i], 0.0);
        }
        fft.process(&mut buf);
        for b in 1..=(n_fft / 2) {
            let hz = b as f64 * sr / n_fft as f64;
            if !(60.0..=2000.0).contains(&hz) {
                continue;
            }
            let midi = 69.0 + 12.0 * (hz / 440.0).log2();
            let pc = ((midi.round() as i32) % 12 + 12) % 12;
            let mag = (buf[b].re * buf[b].re + buf[b].im * buf[b].im).sqrt();
            chroma[pc as usize] += mag;
        }
        pos += step;
    }

    let corr = |profile: &[f64; 12], shift: usize| -> f64 {
        let mean_c = chroma.iter().sum::<f64>() / 12.0;
        let mean_p = profile.iter().sum::<f64>() / 12.0;
        let mut num = 0.0;
        let mut dc = 0.0;
        let mut dp = 0.0;
        for i in 0..12 {
            let a = chroma[(i + shift) % 12] - mean_c;
            let b = profile[i] - mean_p;
            num += a * b;
            dc += a * a;
            dp += b * b;
        }
        let den = (dc * dp).sqrt();
        if den <= 1e-12 { 0.0 } else { num / den }
    };

    let mut best_name = String::new();
    let mut best_r = -1.0_f64;
    let mut second_r = -1.0_f64;
    for shift in 0..12 {
        for (is_minor, profile) in [(false, &KRUMHANSL_MAJOR), (true, &KRUMHANSL_MINOR)] {
            let r = corr(profile, shift);
            if r > best_r {
                second_r = best_r;
                best_r = r;
                best_name = format!("{} {}", KEY_NAMES[shift], if is_minor { "minor" } else { "major" });
            } else if r > second_r {
                second_r = r;
            }
        }
    }
    let conf = (best_r - second_r.max(0.0)).clamp(0.0, 1.0);
    (best_name, conf)
}

/// Computes whole-track structural features, energy curves, BPM, key, and cue points.
pub fn analyze_structure(samples: &[f32], sr: f64, duration_hint: f64) -> Option<StructuralSummary> {
    if samples.is_empty() || !sr.is_finite() || sr <= 0.0 {
        return None;
    }
    let duration = if duration_hint.is_finite() && duration_hint > 0.0 {
        duration_hint
    } else {
        samples.len() as f64 / sr
    };
    let hop = ((sr * 0.1).round() as usize).max(1);
    let lp_alpha = 1.0 - (-2.0 * PI * 200.0 / sr).exp();
    let mut lp_state = 0.0_f64;

    let mut energy = Vec::new();
    let mut low_energy = Vec::new();
    let mut peak_rms = 0.0_f64;
    let mut start = 0usize;
    while start < samples.len() {
        let end = (start + hop).min(samples.len());
        let mut sq = 0.0_f64;
        let mut lsq = 0.0_f64;
        for &s in &samples[start..end] {
            let x = s as f64;
            lp_state += lp_alpha * (x - lp_state);
            sq += x * x;
            lsq += lp_state * lp_state;
        }
        let n = (end - start) as f64;
        let rms = (sq / n).sqrt();
        let lrms = (lsq / n).sqrt();
        peak_rms = peak_rms.max(rms);
        let t = start as f64 / sr;
        energy.push((t, rms));
        low_energy.push((t, lrms));
        start = end;
    }

    let thresh = peak_rms * 0.05;
    let audible_start = energy.iter().find(|&&(_, e)| e >= thresh).map(|&(t, _)| t).unwrap_or(0.0);
    let content_end = energy.iter().rev().find(|&&(_, e)| e >= thresh).map(|&(t, _)| t).unwrap_or(duration);

    let intro_end = (audible_start + (duration * 0.12).min(18.0)).min(content_end);
    let outro_start = (content_end - (duration * 0.12).min(24.0)).max(intro_end);
    let mix_in = (audible_start + 4.0).min(intro_end);
    let mix_out = (content_end - 8.0).max(outro_start);

    // Autocorrelation tempo estimate on onset strength (positive energy flux).
    let mut onset = Vec::with_capacity(energy.len());
    onset.push(0.0);
    for w in energy.windows(2) {
        onset.push((w[1].1 - w[0].1).max(0.0));
    }
    let min_lag = (60.0 / MAX_TEMPO * 10.0).round() as usize;
    let max_lag = ((60.0 / MIN_TEMPO * 10.0).round() as usize).min(onset.len() / 2);
    let mut best_lag = 0usize;
    let mut best_ac = 0.0_f64;
    let mut sum_ac = 0.0_f64;
    let mut lags = 0usize;
    if max_lag > min_lag {
        for lag in min_lag..=max_lag {
            let mut acc = 0.0_f64;
            for i in 0..(onset.len() - lag) {
                acc += onset[i] * onset[i + lag];
            }
            sum_ac += acc;
            lags += 1;
            if acc > best_ac {
                best_ac = acc;
                best_lag = lag;
            }
        }
    }
    let avg_ac = if lags > 0 { sum_ac / lags as f64 } else { 0.0 };
    let bpm = if best_lag > 0 && best_ac > 0.0 {
        (600.0 / best_lag as f64).clamp(MIN_TEMPO, MAX_TEMPO)
    } else {
        0.0
    };
    let beat_interval = if bpm > 0.0 { 60.0 / bpm } else { 0.0 };
    let beat_confidence = if avg_ac > 1e-12 {
        ((best_ac / avg_ac - 1.0) / 3.0).clamp(0.0, 0.9)
    } else {
        0.0
    };

    let (key, key_confidence) = estimate_key(samples, sr);

    // Normalize energy curves to [0, 1] when non-silent.
    let inv = if peak_rms > 1e-9 { 1.0 / peak_rms } else { 0.0 };
    let norm_e = energy.into_iter().map(|(t, e)| (t, (e * inv).clamp(0.0, 1.0))).collect();
    let max_low = low_energy.iter().map(|&(_, e)| e).fold(0.0_f64, f64::max);
    let inv_low = if max_low > 1e-9 { 1.0 / max_low } else { 0.0 };
    let norm_le = low_energy.into_iter().map(|(t, e)| (t, (e * inv_low).clamp(0.0, 1.0))).collect();

    Some(StructuralSummary {
        duration,
        bpm,
        beat_interval,
        first_beat: audible_start,
        beat_confidence,
        key,
        key_confidence,
        audible_start,
        intro_end,
        outro_start,
        content_end,
        mix_in,
        mix_out,
        energy_curve: norm_e,
        low_energy_curve: norm_le,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mel_spectrogram_produces_exact_128_bands() {
        let len = (MEL_SAMPLE_RATE * 1.0) as usize;
        let sine: Vec<f32> = (0..len)
            .map(|i| (2.0 * PI * 440.0 * i as f64 / MEL_SAMPLE_RATE).sin() as f32)
            .collect();
        let mel = compute_mel_spectrogram(&sine, MEL_SAMPLE_RATE).expect("valid mel");
        assert_eq!(mel.len() % MEL_BANDS, 0);
        assert!(mel.iter().all(|v| v.is_finite() && *v >= 0.0));
    }

    #[test]
    fn vocal_stft_produces_bin_major_stereo_shape() {
        let len = 8192usize;
        let left = vec![0.25_f32; len];
        let right = vec![-0.25_f32; len];
        let stft = compute_vocal_stft(&left, &right, VOCAL_SAMPLE_RATE).expect("valid stft");
        assert_eq!(stft.len() % (2 * VOCAL_BINS), 0);
        assert!(stft.iter().all(|v| v.is_finite()));
    }

    #[test]
    fn beat_peak_picker_refines_subframe_and_finds_120_bpm() {
        let mut logits = vec![-1.0_f32; 500];
        for b in (25..475).step_by(25) {
            logits[b] = 3.0; // 50 fps -> 25 frames = 0.5s = 120 BPM
        }
        let peaks = pick_beat_peaks(&logits);
        assert!(peaks.len() >= 16);
        let beat_secs: Vec<f64> = peaks.iter().map(|&f| f / 50.0).collect();
        let bpm = tempo_from_beats(&beat_secs);
        assert!((bpm - 120.0).abs() < 1.0, "got bpm {bpm}");
    }

    #[test]
    fn structural_analysis_handles_simple_signal() {
        let sr = ANALYSIS_SAMPLE_RATE;
        let len = (sr * 4.0) as usize;
        let signal: Vec<f32> = (0..len)
            .map(|i| (2.0 * PI * 440.0 * i as f64 / sr).sin() as f32 * 0.5)
            .collect();
        let res = analyze_structure(&signal, sr, 4.0).expect("valid summary");
        assert!(res.content_end > res.audible_start);
        assert!(!res.energy_curve.is_empty());
        assert!(!res.key.is_empty());
    }
}
