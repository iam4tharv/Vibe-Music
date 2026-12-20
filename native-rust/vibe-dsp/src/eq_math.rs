//! Authoritative 10-slot equalizer layout, response math, and loudness coefficients.
//!
//! Both the real-time SVF cascade (`dsp_chain`) and the UI curve/preamp math share
//! `EQ_SLOTS_META` so displayed curves, make-up attenuation, and processed audio always
//! agree on filter shape and corner frequency.
//!
//! Note: slots 0 and 7 are low shelves; slots 6 and 9 are high shelves.

pub const EQ_SLOTS: usize = 10;
pub const MANUAL_FIRST: usize = 0;
pub const MANUAL_COUNT: usize = 7;
pub const MANUAL_Q: f64 = 1.0;
pub const MANUAL_RANGE_DB: f64 = 12.0;

pub const TONE_LOW: usize = 7;
pub const TONE_MID: usize = 8;
pub const TONE_HIGH: usize = 9;
pub const TONE_STEPS: i32 = 5;
pub const TONE_DB_PER_STEP: f64 = 1.2;

pub const RESPONSE_POINTS: usize = 96;
pub const MIN_RESPONSE_HZ: f64 = 20.0;
pub const MAX_RESPONSE_HZ: f64 = 20_000.0;
pub const DEFAULT_Q: f64 = 0.707;

/// Loudness & limiter shared constants (matching `LoudnessProcessor.kt`).
pub const LOUDNESS_LIMIT_CEILING: f64 = 0.985;
pub const LOUDNESS_MIN_TRIM: f64 = 0.5;
pub const LOUDNESS_GLIDE_SECONDS: f64 = 0.04;
pub const LOUDNESS_RELEASE_SECONDS: f64 = 0.08;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FilterKind {
    Bell,
    LowShelf,
    HighShelf,
}

#[derive(Clone, Copy, Debug)]
pub struct FilterSlotMeta {
    pub kind: FilterKind,
    pub frequency_hz: f64,
}

/// Single source of truth for all 10 EQ slots (matches `EqLayout.slots` in Kotlin).
pub const EQ_SLOTS_META: [FilterSlotMeta; EQ_SLOTS] = [
    // Slots 0..6: manual 7-band tab (shelves at both ends).
    FilterSlotMeta { kind: FilterKind::LowShelf, frequency_hz: 60.0 },
    FilterSlotMeta { kind: FilterKind::Bell, frequency_hz: 150.0 },
    FilterSlotMeta { kind: FilterKind::Bell, frequency_hz: 400.0 },
    FilterSlotMeta { kind: FilterKind::Bell, frequency_hz: 1_000.0 },
    FilterSlotMeta { kind: FilterKind::Bell, frequency_hz: 2_500.0 },
    FilterSlotMeta { kind: FilterKind::Bell, frequency_hz: 6_000.0 },
    FilterSlotMeta { kind: FilterKind::HighShelf, frequency_hz: 14_000.0 },
    // Slots 7..9: 2D tone pad tilt pair + mid contour.
    FilterSlotMeta { kind: FilterKind::LowShelf, frequency_hz: 250.0 },
    FilterSlotMeta { kind: FilterKind::Bell, frequency_hz: 1_000.0 },
    FilterSlotMeta { kind: FilterKind::HighShelf, frequency_hz: 4_000.0 },
];

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct EqCurveData {
    pub gains_db: [f32; EQ_SLOTS],
    pub qs: [f32; EQ_SLOTS],
    pub preamp_db: f32,
}

/// Log-spaced frequency in `[20 Hz, 20 kHz]` for response curve sampling.
#[inline]
pub fn response_frequency(point: usize) -> f64 {
    if RESPONSE_POINTS <= 1 {
        return MIN_RESPONSE_HZ;
    }
    let fraction = (point as f64) / ((RESPONSE_POINTS - 1) as f64);
    MIN_RESPONSE_HZ * (MAX_RESPONSE_HZ / MIN_RESPONSE_HZ).powf(fraction)
}

/// Analog-prototype magnitude response (in dB) of one EQ section at `hz`.
/// Returns 0.0 for negligible gains or non-finite inputs so callers never propagate NaN.
pub fn section_gain_db(slot: FilterSlotMeta, gain_db: f64, q: f64, hz: f64) -> f64 {
    if !gain_db.is_finite() || !q.is_finite() || !hz.is_finite() || hz <= 0.0 {
        return 0.0;
    }
    if gain_db.abs() < 0.01 {
        return 0.0;
    }
    let safe_q = q.max(0.05);
    let a = 10.0_f64.powf(gain_db / 40.0);
    let a2 = a * a;
    let x = hz / slot.frequency_hz;
    let x2 = x * x;
    let qq = safe_q * safe_q;
    let magnitude = match slot.kind {
        FilterKind::Bell => {
            let flat = (1.0 - x2) * (1.0 - x2);
            let num = flat + x2 * a2 / qq;
            let den = flat + x2 / (a2 * qq);
            if den <= 0.0 { 1.0 } else { (num / den).sqrt() }
        }
        FilterKind::LowShelf => {
            let common = x2 * a / qq;
            let num = (a - x2) * (a - x2) + common;
            let den = (1.0 - a * x2) * (1.0 - a * x2) + common;
            if den <= 0.0 { 1.0 } else { a * (num / den).sqrt() }
        }
        FilterKind::HighShelf => {
            let common = x2 * a / qq;
            let num = (1.0 - a * x2) * (1.0 - a * x2) + common;
            let den = (a - x2) * (a - x2) + common;
            if den <= 0.0 { 1.0 } else { a * (num / den).sqrt() }
        }
    };
    if !magnitude.is_finite() || magnitude <= 0.0 {
        0.0
    } else {
        20.0 * magnitude.log10()
    }
}

/// Evaluates the summed dB response across all 10 slots at `RESPONSE_POINTS` frequencies.
pub fn response_curve(gains_db: &[f32; EQ_SLOTS], qs: &[f32; EQ_SLOTS], out: &mut [f32]) -> usize {
    let count = out.len().min(RESPONSE_POINTS);
    for (point, dst) in out.iter_mut().enumerate().take(count) {
        let hz = response_frequency(point);
        let mut sum = 0.0_f64;
        for slot in 0..EQ_SLOTS {
            sum += section_gain_db(EQ_SLOTS_META[slot], gains_db[slot] as f64, qs[slot] as f64, hz);
        }
        *dst = if sum.is_finite() { sum as f32 } else { 0.0 };
    }
    count
}

/// Make-up attenuation (always `<= 0.0`) preventing any peak of the summed cascade from clipping.
pub fn preamp_for(gains_db: &[f32; EQ_SLOTS], qs: &[f32; EQ_SLOTS]) -> f32 {
    let mut peak = 0.0_f64;
    for point in 0..RESPONSE_POINTS {
        let hz = response_frequency(point);
        let mut sum = 0.0_f64;
        for slot in 0..EQ_SLOTS {
            sum += section_gain_db(EQ_SLOTS_META[slot], gains_db[slot] as f64, qs[slot] as f64, hz);
        }
        if sum.is_finite() && sum > peak {
            peak = sum;
        }
    }
    (-peak) as f32
}

/// Builds the 7-band manual curve, keeping tone-pad slots flat.
pub fn manual_curve(bands_db: &[f32]) -> EqCurveData {
    let mut gains = [0.0_f32; EQ_SLOTS];
    let mut qs = [DEFAULT_Q as f32; EQ_SLOTS];
    for band in 0..MANUAL_COUNT {
        let raw = bands_db.get(band).copied().unwrap_or(0.0);
        let clamped = if raw.is_finite() {
            (raw as f64).clamp(-MANUAL_RANGE_DB, MANUAL_RANGE_DB) as f32
        } else {
            0.0
        };
        gains[MANUAL_FIRST + band] = clamped;
        qs[MANUAL_FIRST + band] = MANUAL_Q as f32;
    }
    let preamp_db = preamp_for(&gains, &qs);
    EqCurveData { gains_db: gains, qs, preamp_db }
}

/// Builds the 2D tone-pad curve, keeping manual slots flat.
pub fn tone_curve(x: i32, y: i32, focused: bool) -> EqCurveData {
    let mut gains = [0.0_f32; EQ_SLOTS];
    let mut qs = [DEFAULT_Q as f32; EQ_SLOTS];
    let tilt = (x.clamp(-TONE_STEPS, TONE_STEPS) as f64) * TONE_DB_PER_STEP;
    let contour = (y.clamp(-TONE_STEPS, TONE_STEPS) as f64) * TONE_DB_PER_STEP;

    gains[TONE_LOW] = (-tilt) as f32;
    gains[TONE_HIGH] = tilt as f32;
    gains[TONE_MID] = contour as f32;

    let shelf_q = if focused { 0.9_f32 } else { 0.5_f32 };
    let bell_q = if focused { 2.2_f32 } else { 0.7_f32 };
    qs[TONE_LOW] = shelf_q;
    qs[TONE_HIGH] = shelf_q;
    qs[TONE_MID] = bell_q;

    let preamp_db = preamp_for(&gains, &qs);
    EqCurveData { gains_db: gains, qs, preamp_db }
}

/// One-pole exponential smoothing coefficient `1 - exp(-1 / (seconds * rate))`.
#[inline]
pub fn one_pole_coeff(seconds: f64, sample_rate: f64) -> f64 {
    if !seconds.is_finite() || !sample_rate.is_finite() || seconds <= 0.0 || sample_rate <= 0.0 {
        1.0
    } else {
        1.0 - (-1.0 / (seconds * sample_rate)).exp()
    }
}

/// Equal-power crossfade blend trim `1 / sqrt(in_gain + out_gain)` clamped to `[MIN_TRIM, 1.0]`.
#[inline]
pub fn blend_trim_for(in_gain: f64, out_gain: f64) -> f64 {
    let sum = in_gain.max(0.0) + out_gain.max(0.0);
    if !sum.is_finite() || sum <= 1.0 {
        1.0
    } else {
        (1.0 / sum.sqrt()).clamp(LOUDNESS_MIN_TRIM, 1.0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flat_curve_needs_no_preamp() {
        let curve = manual_curve(&[0.0; 7]);
        assert_eq!(curve.preamp_db, 0.0);
        let mut resp = [0.0_f32; RESPONSE_POINTS];
        assert_eq!(response_curve(&curve.gains_db, &curve.qs, &mut resp), RESPONSE_POINTS);
        assert!(resp.iter().all(|&v| v == 0.0));
    }

    #[test]
    fn dual_shelves_present_on_both_manual_and_tone_slots() {
        assert_eq!(EQ_SLOTS_META[0].kind, FilterKind::LowShelf);
        assert_eq!(EQ_SLOTS_META[6].kind, FilterKind::HighShelf);
        assert_eq!(EQ_SLOTS_META[7].kind, FilterKind::LowShelf);
        assert_eq!(EQ_SLOTS_META[8].kind, FilterKind::Bell);
        assert_eq!(EQ_SLOTS_META[9].kind, FilterKind::HighShelf);
    }

    #[test]
    fn boost_overlapping_bands_attenuates_more_than_single_band() {
        let single = manual_curve(&[0.0, 0.0, 0.0, 6.0, 0.0, 0.0, 0.0]);
        let pair = manual_curve(&[0.0, 0.0, 6.0, 6.0, 0.0, 0.0, 0.0]);
        assert!(single.preamp_db <= -5.9);
        assert!(pair.preamp_db < single.preamp_db - 1.0);
    }

    #[test]
    fn manual_curve_clamps_and_handles_nan() {
        let curve = manual_curve(&[99.0, -99.0, f32::NAN, 3.0]);
        assert_eq!(curve.gains_db[0], 12.0);
        assert_eq!(curve.gains_db[1], -12.0);
        assert_eq!(curve.gains_db[2], 0.0);
        assert_eq!(curve.gains_db[3], 3.0);
        assert_eq!(curve.gains_db[7], 0.0);
    }

    #[test]
    fn tone_curve_tilts_oppositely_and_focuses_q() {
        let broad = tone_curve(5, -3, false);
        let focused = tone_curve(5, -3, true);
        assert!((broad.gains_db[TONE_LOW] + 6.0).abs() < 1e-5);
        assert!((broad.gains_db[TONE_HIGH] - 6.0).abs() < 1e-5);
        assert!((broad.gains_db[TONE_MID] + 3.6).abs() < 1e-5);
        assert!(focused.qs[TONE_MID] > broad.qs[TONE_MID]);
        assert!(focused.qs[TONE_LOW] > broad.qs[TONE_LOW]);
    }

    #[test]
    fn low_shelf_lifts_sub_bass_at_20hz() {
        let boost = section_gain_db(EQ_SLOTS_META[0], 6.0, 1.0, 20.0);
        assert!(boost > 5.0 && boost < 6.5, "expected ~6dB sub-bass lift, got {boost}");
    }

    #[test]
    fn high_shelf_lifts_air_at_20khz() {
        let boost = section_gain_db(EQ_SLOTS_META[6], 6.0, 1.0, 20_000.0);
        assert!(boost > 4.0 && boost < 6.5, "expected high-shelf air lift, got {boost}");
    }

    #[test]
    fn loudness_helpers_match_expected_bounds() {
        let c = one_pole_coeff(LOUDNESS_GLIDE_SECONDS, 48_000.0);
        assert!(c > 0.0 && c < 0.001);
        assert_eq!(one_pole_coeff(0.0, 48_000.0), 1.0);
        assert!((blend_trim_for(1.0, 1.0) - (1.0 / 2.0_f64.sqrt())).abs() < 1e-9);
        assert_eq!(blend_trim_for(10.0, 10.0), LOUDNESS_MIN_TRIM);
        assert_eq!(blend_trim_for(0.2, 0.2), 1.0);
    }
}
