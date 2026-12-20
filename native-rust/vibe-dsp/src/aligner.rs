//! Native FFT-accelerated RMS envelope extraction and normalized cross-correlation
//! for Vibe Music's VersionAudioAligner (Studio Audio <-> Music Video cut alignment).

use rustfft::{num_complex::Complex, FftPlanner};

pub fn compute_energy_envelope(samples: &[f32], sample_rate: f64, hop_ms: f64, win_ms: f64) -> Vec<f32> {
    let hop_samples = ((sample_rate * (hop_ms / 1000.0)) as usize).max(1);
    let win_samples = ((sample_rate * (win_ms / 1000.0)) as usize).max(hop_samples);
    if samples.len() <= win_samples {
        return Vec::new();
    }
    let num_frames = (samples.len() - win_samples) / hop_samples;
    let mut env = Vec::with_capacity(num_frames);

    for i in 0..num_frames {
        let start = i * hop_samples;
        let end = (start + win_samples).min(samples.len());
        let slice = &samples[start..end];
        let mut sum_sq = 0.0_f64;
        for &s in slice {
            let v = s as f64;
            sum_sq += v * v;
        }
        env.push((sum_sq / slice.len() as f64).sqrt() as f32);
    }
    env
}

pub struct CorrelationResult {
    pub lag_frames: i32,
    pub confidence: f64,
    pub floor: i32,
    pub ceiling: i32,
}

pub fn cross_correlate(
    source_env: &[f32],
    target_env: &[f32],
    hop_ms: f64,
    max_lag_sec: f64,
) -> CorrelationResult {
    if source_env.is_empty() || target_env.is_empty() {
        return CorrelationResult {
            lag_frames: 0,
            confidence: 0.0,
            floor: 0,
            ceiling: 0,
        };
    }

    let max_lag_frames = (max_lag_sec * 1000.0 / hop_ms) as i32;
    let min_overlap_frames = (3.0 * 1000.0 / hop_ms) as i32;

    let n = source_env.len() as i32;
    let m = target_env.len() as i32;
    let min_lag = (-max_lag_frames).max(-(n - min_overlap_frames));
    let max_lag = max_lag_frames.min(m - min_overlap_frames);

    let cross_terms = cross_terms_by_lag(source_env, target_env);

    let mut src_prefix = vec![0.0_f64; source_env.len() + 1];
    let mut src_sq_prefix = vec![0.0_f64; source_env.len() + 1];
    for (i, &val) in source_env.iter().enumerate() {
        let v = val as f64;
        src_prefix[i + 1] = src_prefix[i] + v;
        src_sq_prefix[i + 1] = src_sq_prefix[i] + v * v;
    }

    let mut tgt_prefix = vec![0.0_f64; target_env.len() + 1];
    let mut tgt_sq_prefix = vec![0.0_f64; target_env.len() + 1];
    for (i, &val) in target_env.iter().enumerate() {
        let v = val as f64;
        tgt_prefix[i + 1] = tgt_prefix[i] + v;
        tgt_sq_prefix[i + 1] = tgt_sq_prefix[i] + v * v;
    }

    let mut best_lag = 0i32;
    let mut best_corr = -1.0_f64;

    for lag in min_lag..=max_lag {
        let src_start = (-lag).max(0) as usize;
        let tgt_start = lag.max(0) as usize;
        let overlap_len = (source_env.len() - src_start).min(target_env.len() - tgt_start);
        if (overlap_len as i32) < min_overlap_frames {
            continue;
        }

        let ol = overlap_len as f64;
        let sum_src = src_prefix[src_start + overlap_len] - src_prefix[src_start];
        let sum_tgt = tgt_prefix[tgt_start + overlap_len] - tgt_prefix[tgt_start];
        let sum_src_sq = src_sq_prefix[src_start + overlap_len] - src_sq_prefix[src_start];
        let sum_tgt_sq = tgt_sq_prefix[tgt_start + overlap_len] - tgt_sq_prefix[tgt_start];

        let cross_idx = (lag + n - 1) as usize;
        let num = cross_terms[cross_idx] - sum_src * sum_tgt / ol;
        let den_src = sum_src_sq - sum_src * sum_src / ol;
        let den_tgt = sum_tgt_sq - sum_tgt * sum_tgt / ol;
        let denom = (den_src * den_tgt).max(0.0).sqrt();

        if denom > 1e-6 {
            let r = num / denom;
            if r > best_corr {
                best_corr = r;
                best_lag = lag;
            }
        }
    }

    CorrelationResult {
        lag_frames: best_lag,
        confidence: best_corr,
        floor: min_lag,
        ceiling: max_lag,
    }
}

fn cross_terms_by_lag(source: &[f32], target: &[f32]) -> Vec<f64> {
    let n = source.len();
    let m = target.len();
    let fft_len = (n + m).next_power_of_two();

    let mut planner = FftPlanner::<f64>::new();
    let fft_fwd = planner.plan_fft_forward(fft_len);
    let fft_inv = planner.plan_fft_inverse(fft_len);

    let mut src_buf = vec![Complex::new(0.0_f64, 0.0_f64); fft_len];
    for (i, &v) in source.iter().enumerate() {
        src_buf[i].re = v as f64;
    }
    let mut tgt_buf = vec![Complex::new(0.0_f64, 0.0_f64); fft_len];
    for (i, &v) in target.iter().enumerate() {
        tgt_buf[i].re = v as f64;
    }

    fft_fwd.process(&mut src_buf);
    fft_fwd.process(&mut tgt_buf);

    for i in 0..fft_len {
        src_buf[i] = src_buf[i].conj() * tgt_buf[i];
    }

    fft_inv.process(&mut src_buf);

    let inv_len = 1.0 / fft_len as f64;
    let mut result = vec![0.0_f64; n + m - 1];
    for lag in -((n as isize) - 1)..(m as isize) {
        let bin = lag.rem_euclid(fft_len as isize) as usize;
        result[(lag + (n as isize) - 1) as usize] = src_buf[bin].re * inv_len;
    }
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recovers_exact_shifted_lag() {
        let mut src = vec![0.0_f32; 600];
        let mut tgt = vec![0.0_f32; 600];
        for i in 100..400 {
            let v = ((i as f32) * 0.13).sin().abs() + 0.3 * ((i as f32) * 0.037).cos().abs();
            src[i] = v;
            if i + 45 < tgt.len() {
                tgt[i + 45] = v;
            }
        }
        let corr = cross_correlate(&src, &tgt, 10.0, 40.0);
        assert_eq!(corr.lag_frames, 45);
        assert!(corr.confidence > 0.99);
    }
}
