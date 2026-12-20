//! Exact port of `androidx.palette` 1.0.0 `ColorCutQuantizer` + WCAG luminance and
//! artwork seed extraction (dominant, vibrant, bottom-edge wash, top-band luminance, scrim alpha).
//!
//! Matches `PaletteQuantizer.kt` and `ArtworkPalette.kt` step for step: 112x112
//! nearest-neighbour downscale, RGB555 histogram, box-volume priority queue, and default
//! filter (near-black, near-white, and red I-line).

use std::collections::BinaryHeap;

const RESIZE_BITMAP_AREA: usize = 112 * 112;
const QUANTIZE_WORD_WIDTH: u32 = 5;
const QUANTIZE_WORD_MASK: u32 = (1 << QUANTIZE_WORD_WIDTH) - 1;
const SWATCH_COUNT: usize = 24;
const EDGE_BAND: f64 = 0.18;
const TOP_BAND: f64 = 0.10;
const PLAYER_STATUS_SCRIM_MIN_ALPHA: f32 = 0.16;
const PLAYER_STATUS_SCRIM_MAX_ALPHA: f32 = 0.65;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Swatch {
    pub rgb: u32,
    pub population: u32,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ArtworkSeed {
    pub dominant_rgb: u32,
    pub vibrant_rgb: u32,
    pub edge_rgb: u32,
    pub top_band_luminance: f32,
    pub scrim_alpha: f32,
}

#[derive(Clone, Copy)]
enum ColorComponent {
    Red,
    Green,
    Blue,
}

#[derive(Clone, Copy)]
struct Vbox {
    lower: usize,
    upper: usize,
    population: u32,
    min_r: u32,
    max_r: u32,
    min_g: u32,
    max_g: u32,
    min_b: u32,
    max_b: u32,
}

impl Vbox {
    fn volume(&self) -> u32 {
        (self.max_r - self.min_r + 1)
            * (self.max_g - self.min_g + 1)
            * (self.max_b - self.min_b + 1)
    }

    fn can_split(&self) -> bool {
        1 + self.upper - self.lower > 1
    }

    fn fit(lower: usize, upper: usize, colors: &[u32], hist: &[u32]) -> Self {
        let mut min_r = u32::MAX;
        let mut min_g = u32::MAX;
        let mut min_b = u32::MAX;
        let mut max_r = 0u32;
        let mut max_g = 0u32;
        let mut max_b = 0u32;
        let mut pop = 0u32;
        for &c in &colors[lower..=upper] {
            pop += hist[c as usize];
            let r = q_red(c);
            let g = q_green(c);
            let b = q_blue(c);
            min_r = min_r.min(r);
            max_r = max_r.max(r);
            min_g = min_g.min(g);
            max_g = max_g.max(g);
            min_b = min_b.min(b);
            max_b = max_b.max(b);
        }
        Self { lower, upper, population: pop, min_r, max_r, min_g, max_g, min_b, max_b }
    }

    fn longest_dim(&self) -> ColorComponent {
        let rl = self.max_r - self.min_r;
        let gl = self.max_g - self.min_g;
        let bl = self.max_b - self.min_b;
        if rl >= gl && rl >= bl {
            ColorComponent::Red
        } else if gl >= rl && gl >= bl {
            ColorComponent::Green
        } else {
            ColorComponent::Blue
        }
    }

    fn split(&mut self, colors: &mut [u32], hist: &[u32]) -> Self {
        let dim = self.longest_dim();
        modify_octet(colors, dim, self.lower, self.upper);
        colors[self.lower..=self.upper].sort_unstable();
        modify_octet(colors, dim, self.lower, self.upper);

        let mid = self.population / 2;
        let mut count = 0u32;
        let mut split_point = self.lower;
        for (idx, &c) in colors[self.lower..=self.upper].iter().enumerate() {
            count += hist[c as usize];
            if count >= mid {
                split_point = (self.lower + idx).min(self.upper.saturating_sub(1));
                break;
            }
        }
        let new_box = Self::fit(split_point + 1, self.upper, colors, hist);
        *self = Self::fit(self.lower, split_point, colors, hist);
        new_box
    }

    fn average_color(&self, colors: &[u32], hist: &[u32]) -> Swatch {
        let mut rs = 0u64;
        let mut gs = 0u64;
        let mut bs = 0u64;
        let mut total = 0u64;
        for &c in &colors[self.lower..=self.upper] {
            let count = hist[c as usize] as u64;
            total += count;
            rs += count * q_red(c) as u64;
            gs += count * q_green(c) as u64;
            bs += count * q_blue(c) as u64;
        }
        if total == 0 {
            return Swatch { rgb: 0xFF00_0000, population: 0 };
        }
        let rm = (rs as f32 / total as f32).round() as u32;
        let gm = (gs as f32 / total as f32).round() as u32;
        let bm = (bs as f32 / total as f32).round() as u32;
        Swatch { rgb: approx_rgb888(rm, gm, bm), population: total as u32 }
    }
}

impl PartialEq for Vbox {
    fn eq(&self, other: &Self) -> bool {
        self.volume() == other.volume()
    }
}
impl Eq for Vbox {}
impl PartialOrd for Vbox {
    fn partial_cmp(&self, other: &Self) -> Option<std::cmp::Ordering> {
        Some(self.cmp(other))
    }
}
impl Ord for Vbox {
    fn cmp(&self, other: &Self) -> std::cmp::Ordering {
        self.volume().cmp(&other.volume())
    }
}

fn modify_octet(colors: &mut [u32], dim: ColorComponent, lower: usize, upper: usize) {
    match dim {
        ColorComponent::Red => {}
        ColorComponent::Green => {
            for c in &mut colors[lower..=upper] {
                *c = (q_green(*c) << (QUANTIZE_WORD_WIDTH * 2))
                    | (q_red(*c) << QUANTIZE_WORD_WIDTH)
                    | q_blue(*c);
            }
        }
        ColorComponent::Blue => {
            for c in &mut colors[lower..=upper] {
                *c = (q_blue(*c) << (QUANTIZE_WORD_WIDTH * 2))
                    | (q_green(*c) << QUANTIZE_WORD_WIDTH)
                    | q_red(*c);
            }
        }
    }
}

#[inline]
fn q_red(c: u32) -> u32 {
    (c >> (QUANTIZE_WORD_WIDTH * 2)) & QUANTIZE_WORD_MASK
}
#[inline]
fn q_green(c: u32) -> u32 {
    (c >> QUANTIZE_WORD_WIDTH) & QUANTIZE_WORD_MASK
}
#[inline]
fn q_blue(c: u32) -> u32 {
    c & QUANTIZE_WORD_MASK
}
#[inline]
fn modify_width(val: u32, cur: u32, target: u32) -> u32 {
    let v = if target > cur {
        val << (target - cur)
    } else {
        val >> (cur - target)
    };
    v & ((1 << target) - 1)
}
#[inline]
fn quantize_rgb888(argb: u32) -> u32 {
    let r = modify_width((argb >> 16) & 0xFF, 8, QUANTIZE_WORD_WIDTH);
    let g = modify_width((argb >> 8) & 0xFF, 8, QUANTIZE_WORD_WIDTH);
    let b = modify_width(argb & 0xFF, 8, QUANTIZE_WORD_WIDTH);
    (r << (QUANTIZE_WORD_WIDTH * 2)) | (g << QUANTIZE_WORD_WIDTH) | b
}
#[inline]
fn approx_rgb888(r: u32, g: u32, b: u32) -> u32 {
    0xFF00_0000
        | (modify_width(r, QUANTIZE_WORD_WIDTH, 8) << 16)
        | (modify_width(g, QUANTIZE_WORD_WIDTH, 8) << 8)
        | modify_width(b, QUANTIZE_WORD_WIDTH, 8)
}
#[inline]
fn approx_q(c: u32) -> u32 {
    approx_rgb888(q_red(c), q_green(c), q_blue(c))
}

/// Converts packed ARGB into `(H in [0, 360], S in [0, 1], L in [0, 1])`.
pub fn rgb_to_hsl(argb: u32) -> [f32; 3] {
    let r = ((argb >> 16) & 0xFF) as f32 / 255.0;
    let g = ((argb >> 8) & 0xFF) as f32 / 255.0;
    let b = (argb & 0xFF) as f32 / 255.0;
    let max = r.max(g.max(b));
    let min = r.min(g.min(b));
    let delta = max - min;
    let l = (max + min) * 0.5;
    let (mut h, s) = if delta == 0.0 {
        (0.0, 0.0)
    } else {
        let hue = if max == r {
            ((g - b) / delta) % 6.0
        } else if max == g {
            ((b - r) / delta) + 2.0
        } else {
            ((r - g) / delta) + 4.0
        };
        let sat = delta / (1.0 - (2.0 * l - 1.0).abs()).max(1e-6);
        (hue * 60.0, sat)
    };
    h %= 360.0;
    if h < 0.0 {
        h += 360.0;
    }
    [h.clamp(0.0, 360.0), s.clamp(0.0, 1.0), l.clamp(0.0, 1.0)]
}

fn should_ignore(rgb: u32, use_default_filter: bool) -> bool {
    if !use_default_filter {
        return false;
    }
    let hsl = rgb_to_hsl(rgb);
    let is_black = hsl[2] <= 0.05;
    let is_white = hsl[2] >= 0.95;
    let near_red_i_line = (10.0..=37.0).contains(&hsl[0]) && hsl[1] <= 0.82;
    is_black || is_white || near_red_i_line
}

fn scale_down_pixels(pixels: &[u32], width: usize, height: usize) -> Vec<u32> {
    let area = width.saturating_mul(height);
    if area <= RESIZE_BITMAP_AREA {
        return pixels[..area.min(pixels.len())].to_vec();
    }
    let ratio = (RESIZE_BITMAP_AREA as f64 / area as f64).sqrt();
    let sw = (width as f64 * ratio).ceil().max(1.0) as usize;
    let sh = (height as f64 * ratio).ceil().max(1.0) as usize;
    let mut out = Vec::with_capacity(sw * sh);
    for y in 0..sh {
        let sy = (((y as f64 + 0.5) * height as f64 / sh as f64) as usize).min(height - 1);
        for x in 0..sw {
            let sx = (((x as f64 + 0.5) * width as f64 / sw as f64) as usize).min(width - 1);
            out.push(pixels[sy * width + sx]);
        }
    }
    out
}

/// Computes quantized swatches matching `androidx.palette` 1.0.0.
pub fn palette_swatches(pixels: &[u32], width: usize, height: usize, max_colors: usize, clear_filters: bool) -> Vec<Swatch> {
    if width == 0 || height == 0 || max_colors == 0 || pixels.len() < width.saturating_mul(height) {
        return Vec::new();
    }
    let scaled = scale_down_pixels(pixels, width, height);
    let mut hist = vec![0u32; 1 << (QUANTIZE_WORD_WIDTH * 3)];
    for &p in &scaled {
        hist[quantize_rgb888(p) as usize] += 1;
    }

    let use_filter = !clear_filters;
    let mut colors = Vec::new();
    for (color, count) in hist.iter_mut().enumerate() {
        if *count > 0 && should_ignore(approx_q(color as u32), use_filter) {
            *count = 0;
        }
        if *count > 0 {
            colors.push(color as u32);
        }
    }
    if colors.is_empty() {
        return Vec::new();
    }
    if colors.len() <= max_colors {
        return colors
            .into_iter()
            .map(|c| Swatch { rgb: approx_q(c), population: hist[c as usize] })
            .collect();
    }

    let mut heap = BinaryHeap::with_capacity(max_colors);
    heap.push(Vbox::fit(0, colors.len() - 1, &colors, &hist));
    while heap.len() < max_colors {
        if let Some(mut vbox) = heap.pop() {
            if vbox.can_split() {
                let sibling = vbox.split(&mut colors, &hist);
                heap.push(sibling);
                heap.push(vbox);
            } else {
                heap.push(vbox);
                break;
            }
        } else {
            break;
        }
    }

    heap.into_iter()
        .map(|v| v.average_color(&colors, &hist))
        .filter(|s| !should_ignore(s.rgb, use_filter))
        .collect()
}

/// WCAG relative luminance in linear light (`[0, 1]`).
#[inline]
pub fn relative_luminance(argb: u32) -> f32 {
    fn linear(ch: u32) -> f64 {
        let s = ch as f64 / 255.0;
        if s <= 0.04045 { s / 12.92 } else { ((s + 0.055) / 1.055).powf(2.4) }
    }
    let lum = 0.2126 * linear((argb >> 16) & 0xFF)
        + 0.7152 * linear((argb >> 8) & 0xFF)
        + 0.0722 * linear(argb & 0xFF);
    lum as f32
}

pub fn top_band_scrim_alpha(luminance: f32) -> f32 {
    let l = if luminance.is_finite() { luminance.clamp(0.0, 1.0) } else { 0.0 };
    PLAYER_STATUS_SCRIM_MIN_ALPHA + (PLAYER_STATUS_SCRIM_MAX_ALPHA - PLAYER_STATUS_SCRIM_MIN_ALPHA) * l
}

/// Computes the complete `ArtworkSeed` in one pass from raw ARGB pixels.
pub fn extract_artwork_seed(pixels: &[u32], width: usize, height: usize) -> Option<ArtworkSeed> {
    if width == 0 || height == 0 || pixels.len() < width.checked_mul(height)? {
        return None;
    }
    let all = palette_swatches(pixels, width, height, SWATCH_COUNT, true);
    if all.is_empty() {
        return None;
    }
    let filtered = palette_swatches(pixels, width, height, SWATCH_COUNT, false);
    let accent_candidates = if filtered.is_empty() { &all } else { &filtered };

    let dominant = all.iter().max_by_key(|s| s.population)?;
    let vibrant = accent_candidates.iter().max_by(|a, b| {
        let sa = rgb_to_hsl(a.rgb)[1] * (a.population as f32).sqrt();
        let sb = rgb_to_hsl(b.rgb)[1] * (b.population as f32).sqrt();
        sa.total_cmp(&sb)
    })?;

    // Bottom edge flat mean (18% height)
    let edge_rows = ((height as f64 * EDGE_BAND) as usize).clamp(1, height);
    let edge_start = (height - edge_rows) * width;
    let edge_slice = &pixels[edge_start..height * width];
    let mut r_sum = 0u64;
    let mut g_sum = 0u64;
    let mut b_sum = 0u64;
    for &p in edge_slice {
        r_sum += ((p >> 16) & 0xFF) as u64;
        g_sum += ((p >> 8) & 0xFF) as u64;
        b_sum += (p & 0xFF) as u64;
    }
    let ec = edge_slice.len().max(1) as u64;
    let edge_rgb = 0xFF00_0000
        | (((r_sum / ec) as u32) << 16)
        | (((g_sum / ec) as u32) << 8)
        | ((b_sum / ec) as u32);

    // Top band WCAG relative luminance (10% height)
    let top_rows = ((height as f64 * TOP_BAND) as usize).clamp(1, height);
    let top_slice = &pixels[..top_rows * width];
    let top_lum = if top_slice.is_empty() {
        0.0
    } else {
        (top_slice.iter().map(|&p| relative_luminance(p) as f64).sum::<f64>()
            / top_slice.len() as f64) as f32
    };

    Some(ArtworkSeed {
        dominant_rgb: dominant.rgb,
        vibrant_rgb: vibrant.rgb,
        edge_rgb,
        top_band_luminance: top_lum,
        scrim_alpha: top_band_scrim_alpha(top_lum),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn luminance_and_scrim_bounds() {
        assert!((relative_luminance(0xFF00_0000) - 0.0).abs() < 1e-6);
        assert!((relative_luminance(0xFFFF_FFFF) - 1.0).abs() < 1e-5);
        assert!((top_band_scrim_alpha(0.0) - 0.16).abs() < 1e-6);
        assert!((top_band_scrim_alpha(1.0) - 0.65).abs() < 1e-6);
    }

    #[test]
    fn seed_extracts_dominant_vibrant_and_edge_mean() {
        let w = 10usize;
        let h = 10usize;
        let mut pixels = vec![0xFF10_2080u32; w * h];
        for i in 0..10 {
            pixels[i] = 0xFFFF_FFFF; // bright top band
        }
        let seed = extract_artwork_seed(&pixels, w, h).expect("valid seed");
        assert!(seed.top_band_luminance > 0.9);
        assert_eq!(seed.edge_rgb, 0xFF10_2080);
    }

    #[test]
    fn rejects_invalid_dimensions() {
        assert!(extract_artwork_seed(&[0; 4], 10, 10).is_none());
        assert!(palette_swatches(&[], 0, 0, 24, true).is_empty());
    }
}
