//! Fused single-pass ultra-precision audio DSP chain in Rust:
//!
//! AudioBlock(Float32)
//!   -> Stage 1: Spatial Mid/Side Widener + Delayed Low-Pass Crossfeed
//!   -> Stage 2: 10-Band Parametric SVF Equalizer (64-bit f64 integrators, per-sample gliding)
//!   -> Stage 3: 24 dB/oct 4th-Order Butterworth LPF/HPF SVF (f64) + Tape Echo Delay
//!   -> Stage 4: Loudness Normalization + Crossfade Trim + True-Peak Soft-Knee Limiter
//!
//! When all stages are idle, returns immediately without touching a single sample
//! to preserve bit-perfect lossless pass-through.

use crate::eq_math::{
    FilterKind, EQ_SLOTS_META, LOUDNESS_GLIDE_SECONDS, LOUDNESS_LIMIT_CEILING, LOUDNESS_MIN_TRIM,
    LOUDNESS_RELEASE_SECONDS,
};
pub use crate::eq_math::EQ_SLOTS;
use std::f64::consts::PI;

const TRANSITION_STAGES: usize = 2;
const BUTTERWORTH_Q: [f64; TRANSITION_STAGES] = [0.54120, 1.30656];

const OPEN_HZ: f64 = 20_000.0;
const OFF_HZ: f64 = 20.0;
const MIN_HZ: f64 = 10.0;
const MAX_CUTOFF_FRACTION: f64 = 0.45;
const SETTLED_HZ: f64 = 1.0;
const SETTLED_DB: f64 = 0.01;
const SETTLED_BALANCE: f64 = 0.0005;
const MIN_Q: f64 = 0.05;
const DENORMAL_FLOOR: f64 = 1e-18;

// Spatial constants matching SpatialAudioProcessor
const SPATIAL_DELAY_MS: f64 = 0.35;
const SPATIAL_WIDTH_GAIN: f64 = 2.5;
const SPATIAL_OUTPUT_GAIN: f64 = 0.82;
const SPATIAL_CROSSFEED_GAIN: f64 = 0.2;
const SPATIAL_LOWPASS_COEFF: f64 = 0.3;

// Echo constants matching TransitionFilterProcessor
const ECHO_FEEDBACK: f64 = 0.4;
const ECHO_WET: f64 = 0.5;
const ECHO_LOW_PASS_HZ: f64 = 3500.0;
const ECHO_HIGH_PASS_HZ: f64 = 250.0;
const MAX_ECHO_SECONDS: f64 = 1.0;

// Loudness & True-Peak Limiter constants
const LIMIT_CEILING: f64 = LOUDNESS_LIMIT_CEILING;
const LIMIT_KNEE_START: f64 = 0.94;
const GLIDE_SECONDS: f64 = LOUDNESS_GLIDE_SECONDS;
const RELEASE_SECONDS: f64 = LOUDNESS_RELEASE_SECONDS;
const EQ_GLIDE_SECONDS: f64 = 0.018;
const TRANSITION_GLIDE_SECONDS: f64 = 0.030;
const LOUDNESS_SETTLED: f64 = 1e-5;

#[derive(Clone, Copy)]
pub struct DspParamsSnapshot {
    pub spatial_enabled: bool,
    pub eq_gains_db: [f32; EQ_SLOTS],
    pub eq_qs: [f32; EQ_SLOTS],
    pub eq_preamp_db: f32,
    pub eq_balance: f32,
    pub transition_low_pass_hz: f32,
    pub transition_high_pass_hz: f32,
    pub echo_engaged: bool,
    pub echo_delay_seconds: f32,
    pub echo_send: f32,
    pub echo_dry: f32,
    pub echo_generation: i32,
    pub loudness_gain: f32,
    pub loudness_trim: f32,
    pub loudness_snap: bool,
}

pub struct FusedDspChain {
    sample_rate: u32,
    channels: usize,

    // Spatial state
    spatial_delay_l: Vec<f64>,
    spatial_delay_r: Vec<f64>,
    spatial_delay_idx: usize,
    spatial_lp_l: f64,
    spatial_lp_r: f64,

    // EQ state (64-bit f64 integrators for ultra-clean sub-bass precision)
    eq_cur_gain: [f64; EQ_SLOTS],
    eq_cur_q: [f64; EQ_SLOTS],
    eq_cur_preamp: f64,
    eq_cur_balance: f64,
    eq_state: Vec<f64>, // [channels * EQ_SLOTS * 2]
    eq_running: [bool; EQ_SLOTS],
    eq_glide_coef: f64,

    // Transition filter state (64-bit f64)
    trans_cur_low_hz: f64,
    trans_cur_high_hz: f64,
    trans_low_state: Vec<f64>,  // [channels * STAGES * 2]
    trans_high_state: Vec<f64>, // [channels * STAGES * 2]
    trans_dirty: bool,
    trans_glide_coef: f64,

    // Tape echo state
    echo_ring: Vec<f64>,
    echo_seen_gen: i32,
    echo_delay_frames: usize,
    echo_pos: usize,
    echo_send: f64,
    echo_dry: f64,
    echo_low: Vec<f64>,
    echo_high: Vec<f64>,
    echo_low_coef: f64,
    echo_high_coef: f64,

    // Loudness + 4-point Hermite inter-sample True-Peak limiter state
    loud_cur_gain: f64,
    loud_cur_trim: f64,
    loud_reduction: f64,
    loud_glide_coef: f64,
    loud_release_coef: f64,
    // 3 previous scaled samples per channel for cubic Hermite inter-sample peak estimation
    tp_hist: Vec<[f64; 3]>,

    // Reusable audio-thread JNI scratch buffer to avoid per-block heap allocation
    scratch_buf: Vec<f32>,
}

impl FusedDspChain {
    pub fn new() -> Self {
        Self {
            sample_rate: 0,
            channels: 0,
            spatial_delay_l: Vec::new(),
            spatial_delay_r: Vec::new(),
            spatial_delay_idx: 0,
            spatial_lp_l: 0.0,
            spatial_lp_r: 0.0,
            eq_cur_gain: [0.0; EQ_SLOTS],
            eq_cur_q: [0.707; EQ_SLOTS],
            eq_cur_preamp: 0.0,
            eq_cur_balance: 0.0,
            eq_state: Vec::new(),
            eq_running: [false; EQ_SLOTS],
            eq_glide_coef: 1.0,
            trans_cur_low_hz: OPEN_HZ,
            trans_cur_high_hz: OFF_HZ,
            trans_low_state: Vec::new(),
            trans_high_state: Vec::new(),
            trans_dirty: false,
            trans_glide_coef: 1.0,
            echo_ring: Vec::new(),
            echo_seen_gen: -1,
            echo_delay_frames: 0,
            echo_pos: 0,
            echo_send: 0.0,
            echo_dry: 1.0,
            echo_low: Vec::new(),
            echo_high: Vec::new(),
            echo_low_coef: 0.0,
            echo_high_coef: 0.0,
            loud_cur_gain: 1.0,
            loud_cur_trim: 1.0,
            loud_reduction: 1.0,
            loud_glide_coef: 1.0,
            loud_release_coef: 1.0,
            tp_hist: Vec::new(),
            scratch_buf: Vec::new(),
        }
    }

    /// Provides a mutable scratch buffer of at least `len` samples, reusing heap capacity.
    pub fn borrow_scratch(&mut self, len: usize) -> &mut [f32] {
        if self.scratch_buf.len() < len {
            self.scratch_buf.resize(len, 0.0);
        }
        &mut self.scratch_buf[..len]
    }

    pub fn configure(&mut self, sample_rate: u32, channels: usize) {
        self.sample_rate = sample_rate;
        let ch = channels.clamp(1, 8);
        self.channels = ch;

        let sr = sample_rate as f64;
        self.eq_glide_coef = one_pole_time(EQ_GLIDE_SECONDS, sr);
        self.trans_glide_coef = one_pole_time(TRANSITION_GLIDE_SECONDS, sr);
        self.loud_glide_coef = one_pole_time(GLIDE_SECONDS, sr);
        self.loud_release_coef = one_pole_time(RELEASE_SECONDS, sr);
        self.echo_low_coef = one_pole_hz(ECHO_LOW_PASS_HZ, sr);
        self.echo_high_coef = one_pole_hz(ECHO_HIGH_PASS_HZ, sr);

        if ch == 2 && sample_rate > 0 {
            let delay_samples = ((sr * SPATIAL_DELAY_MS / 1000.0).round() as usize).max(1);
            self.spatial_delay_l.resize(delay_samples, 0.0);
            self.spatial_delay_r.resize(delay_samples, 0.0);
        } else {
            self.spatial_delay_l.clear();
            self.spatial_delay_r.clear();
        }

        self.eq_state.resize(ch * EQ_SLOTS * 2, 0.0);
        self.trans_low_state.resize(ch * TRANSITION_STAGES * 2, 0.0);
        self.trans_high_state.resize(ch * TRANSITION_STAGES * 2, 0.0);
        self.echo_low.resize(ch, 0.0);
        self.echo_high.resize(ch, 0.0);
        self.tp_hist.resize(ch, [0.0; 3]);

        self.flush();
    }

    pub fn flush(&mut self) {
        self.spatial_delay_l.fill(0.0);
        self.spatial_delay_r.fill(0.0);
        self.spatial_delay_idx = 0;
        self.spatial_lp_l = 0.0;
        self.spatial_lp_r = 0.0;

        self.eq_state.fill(0.0);
        self.eq_running.fill(false);

        self.trans_low_state.fill(0.0);
        self.trans_high_state.fill(0.0);
        self.trans_dirty = false;

        self.echo_seen_gen = self.echo_seen_gen.wrapping_sub(1);
        self.echo_low.fill(0.0);
        self.echo_high.fill(0.0);

        self.loud_reduction = 1.0;
        for h in &mut self.tp_hist {
            *h = [0.0; 3];
        }
    }

    pub fn process_in_place(&mut self, samples: &mut [f32], frames: usize, params: &DspParamsSnapshot) {
        let ch = self.channels;
        if frames == 0 || ch == 0 || self.sample_rate == 0 || samples.len() < frames * ch {
            return;
        }

        // Fast bit-perfect check before touching any sample.
        let spatial_on = params.spatial_enabled && ch == 2 && !self.spatial_delay_l.is_empty();
        let eq_active = self.is_eq_active(params);
        let trans_active = self.is_transition_active(params);
        let loud_active = self.is_loudness_active(params);

        if !spatial_on && !eq_active && !trans_active && !loud_active {
            if self.trans_dirty {
                self.trans_low_state.fill(0.0);
                self.trans_high_state.fill(0.0);
                self.trans_dirty = false;
            }
            return;
        }

        // Stage 1: Spatial Mid/Side + Crossfeed
        if spatial_on {
            self.process_spatial(samples, frames);
        }

        // Stage 2: 10-Band Parametric SVF EQ (f64 integrators, per-sample gliding)
        if eq_active {
            self.process_eq(samples, frames, params);
        } else {
            for slot in 0..EQ_SLOTS {
                if self.eq_running[slot] {
                    self.clear_eq_slot(slot);
                    self.eq_running[slot] = false;
                }
            }
        }

        // Stage 3: 24 dB/oct Butterworth Transition Filters + Tape Echo
        if trans_active {
            self.process_transition(samples, frames, params);
        } else if self.trans_dirty {
            self.trans_low_state.fill(0.0);
            self.trans_high_state.fill(0.0);
            self.trans_dirty = false;
        }

        // Stage 4: Loudness Normalization + True-Peak Soft-Knee Limiter
        if loud_active {
            self.process_loudness(samples, frames, params);
        }
    }

    fn process_spatial(&mut self, samples: &mut [f32], frames: usize) {
        let delay_len = self.spatial_delay_l.len();
        let mut idx = self.spatial_delay_idx;
        let mut lp_l = self.spatial_lp_l;
        let mut lp_r = self.spatial_lp_r;

        for f in 0..frames {
            let base = f * 2;
            let l = samples[base] as f64;
            let r = samples[base + 1] as f64;

            let mid = 0.5 * (l + r);
            let side = 0.5 * (l - r) * SPATIAL_WIDTH_GAIN;
            let wide_l = (mid + side) * SPATIAL_OUTPUT_GAIN;
            let wide_r = (mid - side) * SPATIAL_OUTPUT_GAIN;

            let delayed_l = self.spatial_delay_l[idx];
            let delayed_r = self.spatial_delay_r[idx];
            self.spatial_delay_l[idx] = wide_l;
            self.spatial_delay_r[idx] = wide_r;
            idx += 1;
            if idx == delay_len {
                idx = 0;
            }

            lp_l += SPATIAL_LOWPASS_COEFF * (delayed_l - lp_l);
            lp_r += SPATIAL_LOWPASS_COEFF * (delayed_r - lp_r);

            samples[base] = (wide_l + lp_r * SPATIAL_CROSSFEED_GAIN) as f32;
            samples[base + 1] = (wide_r + lp_l * SPATIAL_CROSSFEED_GAIN) as f32;
        }

        self.spatial_delay_idx = idx;
        self.spatial_lp_l = if lp_l.abs() < DENORMAL_FLOOR { 0.0 } else { lp_l };
        self.spatial_lp_r = if lp_r.abs() < DENORMAL_FLOOR { 0.0 } else { lp_r };
    }

    fn is_eq_active(&self, p: &DspParamsSnapshot) -> bool {
        if (p.eq_balance as f64).abs() >= SETTLED_BALANCE
            || (p.eq_preamp_db as f64).abs() >= SETTLED_DB
            || (self.eq_cur_balance - p.eq_balance as f64).abs() >= SETTLED_BALANCE
            || (self.eq_cur_preamp - p.eq_preamp_db as f64).abs() >= SETTLED_DB
        {
            return true;
        }
        for i in 0..EQ_SLOTS {
            if (p.eq_gains_db[i] as f64).abs() >= SETTLED_DB
                || (self.eq_cur_gain[i] - p.eq_gains_db[i] as f64).abs() >= SETTLED_DB
                || self.eq_running[i]
            {
                return true;
            }
        }
        false
    }

    fn process_eq(&mut self, samples: &mut [f32], frames: usize, p: &DspParamsSnapshot) {
        let ch = self.channels;
        let sr = self.sample_rate as f64;
        let glide = self.eq_glide_coef;

        // Per-sample smooth parameter gliding with 16-sample coefficient refresh (sub-0.35ms at 48kHz)
        // for zero zipper noise even on fast slider drags.
        let mut a1 = [0.0_f64; EQ_SLOTS];
        let mut a2 = [0.0_f64; EQ_SLOTS];
        let mut a3 = [0.0_f64; EQ_SLOTS];
        let mut m0 = [1.0_f64; EQ_SLOTS];
        let mut m1 = [0.0_f64; EQ_SLOTS];
        let mut m2 = [0.0_f64; EQ_SLOTS];
        let mut active_slots = [0usize; EQ_SLOTS];
        let mut ch_gain = [1.0_f64; 8];

        const SUB_BLOCK: usize = 16;
        let mut offset = 0usize;
        while offset < frames {
            let sub = (frames - offset).min(SUB_BLOCK);
            let sub_glide = 1.0 - (1.0 - glide).powi(sub as i32);

            let mut active_count = 0usize;
            for slot in 0..EQ_SLOTS {
                let tgt_g = p.eq_gains_db[slot] as f64;
                let tgt_q = (p.eq_qs[slot] as f64).max(MIN_Q);
                self.eq_cur_gain[slot] += (tgt_g - self.eq_cur_gain[slot]) * sub_glide;
                let from_q = self.eq_cur_q[slot].max(MIN_Q).ln();
                self.eq_cur_q[slot] = (from_q + (tgt_q.ln() - from_q) * sub_glide).exp();

                if self.eq_cur_gain[slot].abs() >= SETTLED_DB {
                    let amp = 10.0_f64.powf(self.eq_cur_gain[slot] / 40.0);
                    let q = self.eq_cur_q[slot].max(MIN_Q);
                    let meta = EQ_SLOTS_META[slot];
                    let freq = meta.frequency_hz.clamp(MIN_HZ, sr * MAX_CUTOFF_FRACTION);
                    let base = (PI * freq / sr).tan();
                    let (g, k) = match meta.kind {
                        FilterKind::LowShelf => {
                            // Low shelf (slots 0 @ 60 Hz, 7 @ 250 Hz)
                            m0[slot] = 1.0;
                            m1[slot] = (1.0 / q) * (amp - 1.0);
                            m2[slot] = amp * amp - 1.0;
                            (base / amp.sqrt(), 1.0 / q)
                        }
                        FilterKind::HighShelf => {
                            // High shelf (slots 6 @ 14 kHz, 9 @ 4 kHz)
                            m0[slot] = amp * amp;
                            m1[slot] = (1.0 / q) * (1.0 - amp) * amp;
                            m2[slot] = 1.0 - amp * amp;
                            (base * amp.sqrt(), 1.0 / q)
                        }
                        FilterKind::Bell => {
                            // Peaking bell (slots 1..=5, 8)
                            let k = 1.0 / (q * amp);
                            m0[slot] = 1.0;
                            m1[slot] = k * (amp * amp - 1.0);
                            m2[slot] = 0.0;
                            (base, k)
                        }
                    };
                    let d = 1.0 / (1.0 + g * (g + k));
                    a1[slot] = d;
                    a2[slot] = g * d;
                    a3[slot] = g * g * d;
                    active_slots[active_count] = slot;
                    active_count += 1;
                    self.eq_running[slot] = true;
                } else if self.eq_running[slot] {
                    self.clear_eq_slot(slot);
                    self.eq_running[slot] = false;
                }
            }

            self.eq_cur_preamp += (p.eq_preamp_db as f64 - self.eq_cur_preamp) * sub_glide;
            self.eq_cur_balance += (p.eq_balance as f64 - self.eq_cur_balance) * sub_glide;
            let preamp = 10.0_f64.powf(self.eq_cur_preamp / 20.0);
            if ch == 2 {
                ch_gain[0] = preamp * (1.0 - self.eq_cur_balance).min(1.0);
                ch_gain[1] = preamp * (1.0 + self.eq_cur_balance).min(1.0);
            } else {
                for g in ch_gain.iter_mut().take(ch) {
                    *g = preamp;
                }
            }

            for f in offset..(offset + sub) {
                let base = f * ch;
                for c in 0..ch {
                    let mut x = samples[base + c] as f64;
                    for idx in 0..active_count {
                        let slot = active_slots[idx];
                        let si = (c * EQ_SLOTS + slot) * 2;
                        let ic1 = self.eq_state[si];
                        let ic2 = self.eq_state[si + 1];
                        let v3 = x - ic2;
                        let v1 = a1[slot] * ic1 + a2[slot] * v3;
                        let v2 = ic2 + a2[slot] * ic1 + a3[slot] * v3;
                        self.eq_state[si] = 2.0 * v1 - ic1;
                        self.eq_state[si + 1] = 2.0 * v2 - ic2;
                        x = m0[slot] * x + m1[slot] * v1 + m2[slot] * v2;
                    }
                    samples[base + c] = (x * ch_gain[c]) as f32;
                }
            }

            // Flush denormals
            for idx in 0..active_count {
                let slot = active_slots[idx];
                for c in 0..ch {
                    let si = (c * EQ_SLOTS + slot) * 2;
                    if self.eq_state[si].abs() < DENORMAL_FLOOR {
                        self.eq_state[si] = 0.0;
                    }
                    if self.eq_state[si + 1].abs() < DENORMAL_FLOOR {
                        self.eq_state[si + 1] = 0.0;
                    }
                }
            }

            offset += sub;
        }
    }

    fn clear_eq_slot(&mut self, slot: usize) {
        for c in 0..self.channels {
            let si = (c * EQ_SLOTS + slot) * 2;
            self.eq_state[si] = 0.0;
            self.eq_state[si + 1] = 0.0;
        }
    }

    fn is_transition_active(&self, p: &DspParamsSnapshot) -> bool {
        p.echo_engaged
            || (p.transition_low_pass_hz as f64) < OPEN_HZ
            || (p.transition_high_pass_hz as f64) > OFF_HZ
            || self.trans_cur_low_hz < OPEN_HZ - SETTLED_HZ
            || self.trans_cur_high_hz > OFF_HZ + SETTLED_HZ
    }

    fn process_transition(&mut self, samples: &mut [f32], frames: usize, p: &DspParamsSnapshot) {
        let ch = self.channels;
        let sr = self.sample_rate as f64;
        let tgt_low = (p.transition_low_pass_hz as f64).clamp(MIN_HZ, OPEN_HZ);
        let tgt_high = (p.transition_high_pass_hz as f64).clamp(OFF_HZ, 2000.0);

        let filter_parked = tgt_low >= OPEN_HZ
            && tgt_high <= OFF_HZ
            && self.trans_cur_low_hz >= OPEN_HZ - SETTLED_HZ
            && self.trans_cur_high_hz <= OFF_HZ + SETTLED_HZ;

        if !filter_parked {
            self.trans_dirty = true;
            let mut low_a1 = [0.0_f64; TRANSITION_STAGES];
            let mut low_a2 = [0.0_f64; TRANSITION_STAGES];
            let mut low_a3 = [0.0_f64; TRANSITION_STAGES];
            let mut high_a1 = [0.0_f64; TRANSITION_STAGES];
            let mut high_a2 = [0.0_f64; TRANSITION_STAGES];
            let mut high_a3 = [0.0_f64; TRANSITION_STAGES];
            let mut high_k = [0.0_f64; TRANSITION_STAGES];

            const SUB_BLOCK: usize = 16;
            let mut offset = 0usize;
            while offset < frames {
                let sub = (frames - offset).min(SUB_BLOCK);
                let sub_glide = 1.0 - (1.0 - self.trans_glide_coef).powi(sub as i32);

                let from_l = self.trans_cur_low_hz.max(MIN_HZ).ln();
                self.trans_cur_low_hz = (from_l + (tgt_low.ln() - from_l) * sub_glide).exp();
                let from_h = self.trans_cur_high_hz.max(MIN_HZ).ln();
                self.trans_cur_high_hz = (from_h + (tgt_high.ln() - from_h) * sub_glide).exp();

                let low_on = self.trans_cur_low_hz < OPEN_HZ - SETTLED_HZ;
                let high_on = self.trans_cur_high_hz > OFF_HZ + SETTLED_HZ;

                if low_on {
                    let g = (PI * self.trans_cur_low_hz.clamp(MIN_HZ, sr * MAX_CUTOFF_FRACTION) / sr).tan();
                    for s in 0..TRANSITION_STAGES {
                        let k = 1.0 / BUTTERWORTH_Q[s];
                        let a1 = 1.0 / (1.0 + g * (g + k));
                        low_a1[s] = a1;
                        low_a2[s] = g * a1;
                        low_a3[s] = g * g * a1;
                    }
                }
                if high_on {
                    let g = (PI * self.trans_cur_high_hz.clamp(MIN_HZ, sr * MAX_CUTOFF_FRACTION) / sr).tan();
                    for s in 0..TRANSITION_STAGES {
                        let k = 1.0 / BUTTERWORTH_Q[s];
                        let a1 = 1.0 / (1.0 + g * (g + k));
                        high_a1[s] = a1;
                        high_a2[s] = g * a1;
                        high_a3[s] = g * g * a1;
                        high_k[s] = k;
                    }
                }

                for f in offset..(offset + sub) {
                    let base = f * ch;
                    for c in 0..ch {
                        let mut x = samples[base + c] as f64;
                        if low_on {
                            for s in 0..TRANSITION_STAGES {
                                let si = (c * TRANSITION_STAGES + s) * 2;
                                let ic1 = self.trans_low_state[si];
                                let ic2 = self.trans_low_state[si + 1];
                                let v3 = x - ic2;
                                let v1 = low_a1[s] * ic1 + low_a2[s] * v3;
                                let v2 = ic2 + low_a2[s] * ic1 + low_a3[s] * v3;
                                self.trans_low_state[si] = 2.0 * v1 - ic1;
                                self.trans_low_state[si + 1] = 2.0 * v2 - ic2;
                                x = v2;
                            }
                        }
                        if high_on {
                            for s in 0..TRANSITION_STAGES {
                                let si = (c * TRANSITION_STAGES + s) * 2;
                                let ic1 = self.trans_high_state[si];
                                let ic2 = self.trans_high_state[si + 1];
                                let v3 = x - ic2;
                                let v1 = high_a1[s] * ic1 + high_a2[s] * v3;
                                let v2 = ic2 + high_a2[s] * ic1 + high_a3[s] * v3;
                                self.trans_high_state[si] = 2.0 * v1 - ic1;
                                self.trans_high_state[si + 1] = 2.0 * v2 - ic2;
                                x -= high_k[s] * v1 + v2;
                            }
                        }
                        samples[base + c] = x as f32;
                    }
                }
                offset += sub;
            }
        } else if self.trans_dirty {
            self.trans_low_state.fill(0.0);
            self.trans_high_state.fill(0.0);
            self.trans_dirty = false;
        }

        // Tape echo out
        if p.echo_engaged {
            if self.echo_seen_gen != p.echo_generation {
                self.echo_seen_gen = p.echo_generation;
                let delay_frames = ((p.echo_delay_seconds as f64).clamp(0.0, MAX_ECHO_SECONDS) * sr) as usize;
                let needed = delay_frames * ch;
                if self.echo_ring.len() < needed {
                    self.echo_ring.resize(needed, 0.0);
                }
                self.echo_delay_frames = delay_frames;
                if needed > 0 {
                    self.echo_ring[..needed].fill(0.0);
                }
                self.echo_low.fill(0.0);
                self.echo_high.fill(0.0);
                self.echo_pos = 0;
                self.echo_send = 0.0;
                self.echo_dry = 1.0;
            }

            let tgt_send = (p.echo_send as f64).clamp(0.0, 1.0);
            let tgt_dry = (p.echo_dry as f64).clamp(0.0, 1.0);
            let send_step = (tgt_send - self.echo_send) / frames as f64;
            let dry_step = (tgt_dry - self.echo_dry) / frames as f64;
            let mut send = self.echo_send;
            let mut dry = self.echo_dry;

            if self.echo_delay_frames == 0 {
                for f in 0..frames {
                    dry += dry_step;
                    let base = f * ch;
                    for c in 0..ch {
                        samples[base + c] = (samples[base + c] as f64 * dry) as f32;
                    }
                }
            } else {
                let delay = self.echo_delay_frames;
                let mut pos = self.echo_pos;
                let low_c = self.echo_low_coef;
                let high_c = self.echo_high_coef;
                for f in 0..frames {
                    send += send_step;
                    dry += dry_step;
                    let base = f * ch;
                    let ring_base = pos * ch;
                    for c in 0..ch {
                        let inp = samples[base + c] as f64;
                        let delayed = self.echo_ring[ring_base + c];
                        let darker = self.echo_low[c] + low_c * (delayed - self.echo_low[c]);
                        self.echo_low[c] = darker;
                        let rumble = self.echo_high[c] + high_c * (darker - self.echo_high[c]);
                        self.echo_high[c] = rumble;
                        self.echo_ring[ring_base + c] = inp * send + (darker - rumble) * ECHO_FEEDBACK;
                        samples[base + c] = (inp * dry + delayed * ECHO_WET) as f32;
                    }
                    pos += 1;
                    if pos == delay {
                        pos = 0;
                    }
                }
                self.echo_pos = pos;
            }
            self.echo_send = tgt_send;
            self.echo_dry = tgt_dry;
        }
    }

    fn is_loudness_active(&self, p: &DspParamsSnapshot) -> bool {
        let tgt_gain = p.loudness_gain as f64;
        let tgt_trim = (p.loudness_trim as f64).clamp(LOUDNESS_MIN_TRIM, 1.0);
        if p.loudness_snap {
            return (tgt_gain - 1.0).abs() > 1e-6 || tgt_trim < 1.0;
        }
        !((tgt_gain - 1.0).abs() <= 1e-6
            && tgt_trim >= 1.0
            && (self.loud_cur_gain - 1.0).abs() < LOUDNESS_SETTLED
            && self.loud_cur_trim >= 1.0 - LOUDNESS_SETTLED
            && self.loud_reduction >= 1.0 - LOUDNESS_SETTLED)
    }

    fn process_loudness(&mut self, samples: &mut [f32], frames: usize, p: &DspParamsSnapshot) {
        let ch = self.channels;
        let tgt_gain = p.loudness_gain as f64;
        let tgt_trim = (p.loudness_trim as f64).clamp(LOUDNESS_MIN_TRIM, 1.0);
        if p.loudness_snap {
            self.loud_cur_gain = tgt_gain;
            self.loud_cur_trim = tgt_trim;
        }

        let mut gain = self.loud_cur_gain;
        let mut trim = self.loud_cur_trim;
        let mut gr = self.loud_reduction;
        let glide = self.loud_glide_coef;
        let release = self.loud_release_coef;

        for f in 0..frames {
            gain += (tgt_gain - gain) * glide;
            trim += (tgt_trim - trim) * glide;
            let scale = gain * trim;

            // 4x oversampled cubic Hermite True-Peak estimation across all channels.
            let base = f * ch;
            let mut peak = 0.0_f64;
            for c in 0..ch {
                let y3 = samples[base + c] as f64 * scale;
                let h = &mut self.tp_hist[c];
                let y0 = h[0];
                let y1 = h[1];
                let y2 = h[2];
                h[0] = y1;
                h[1] = y2;
                h[2] = y3;

                peak = peak.max(y3.abs()).max(y2.abs());
                // Estimate mid-point inter-sample peak (t = 0.5) via Catmull-Rom spline
                let mid = 0.5625 * (y1 + y2) - 0.0625 * (y0 + y3);
                peak = peak.max(mid.abs());
            }

            // Smooth soft-knee gain reduction above LIMIT_KNEE_START, hard-capped at LIMIT_CEILING
            let wanted = if peak > LIMIT_CEILING {
                LIMIT_CEILING / peak
            } else if peak > LIMIT_KNEE_START {
                let over = (peak - LIMIT_KNEE_START) / (LIMIT_CEILING - LIMIT_KNEE_START);
                let target_peak = LIMIT_KNEE_START + (LIMIT_CEILING - LIMIT_KNEE_START) * (over - 0.25 * over * over);
                (target_peak / peak).min(1.0)
            } else {
                1.0
            };

            gr = if wanted < gr {
                wanted
            } else {
                gr + (wanted - gr) * release
            };

            let applied = scale * gr;
            for c in 0..ch {
                samples[base + c] = (samples[base + c] as f64 * applied) as f32;
            }
        }

        self.loud_cur_gain = gain;
        self.loud_cur_trim = trim;
        self.loud_reduction = gr;
    }
}

fn one_pole_time(seconds: f64, sample_rate: f64) -> f64 {
    if sample_rate <= 0.0 || seconds <= 0.0 {
        1.0
    } else {
        1.0 - (-1.0 / (seconds * sample_rate)).exp()
    }
}

fn one_pole_hz(hz: f64, sample_rate: f64) -> f64 {
    if sample_rate <= 0.0 {
        0.0
    } else {
        1.0 - (-2.0 * PI * hz / sample_rate).exp()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn idle_params() -> DspParamsSnapshot {
        DspParamsSnapshot {
            spatial_enabled: false,
            eq_gains_db: [0.0; EQ_SLOTS],
            eq_qs: [0.707; EQ_SLOTS],
            eq_preamp_db: 0.0,
            eq_balance: 0.0,
            transition_low_pass_hz: OPEN_HZ as f32,
            transition_high_pass_hz: OFF_HZ as f32,
            echo_engaged: false,
            echo_delay_seconds: 0.0,
            echo_send: 0.0,
            echo_dry: 1.0,
            echo_generation: 0,
            loudness_gain: 1.0,
            loudness_trim: 1.0,
            loudness_snap: false,
        }
    }

    #[test]
    fn bit_exact_when_idle() {
        let mut chain = FusedDspChain::new();
        chain.configure(48000, 2);
        let original = vec![0.123456_f32, -0.654321, 0.9999695, -1.0];
        let mut buf = original.clone();
        chain.process_in_place(&mut buf, 2, &idle_params());
        assert_eq!(buf, original);
    }
}
