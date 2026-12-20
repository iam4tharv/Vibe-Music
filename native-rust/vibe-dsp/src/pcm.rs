//! High-speed PCM ByteBuffer <-> Float32 codec with optional Triangular-PDF (TPDF)
//! audio dithering for 16-bit and 24-bit quantization.

pub const ENC_PCM_16: i32 = 1;
pub const ENC_PCM_24_PACKED: i32 = 2;
pub const ENC_PCM_32: i32 = 3;
pub const ENC_PCM_FLOAT: i32 = 4;

/// Fast audio-grade XorShift64* PRNG for Triangular-PDF (TPDF) dithering.
pub struct TpdfDither {
    state: u64,
}

impl TpdfDither {
    pub fn new(seed: u64) -> Self {
        Self {
            state: if seed == 0 { 0x9E37_79B9_7F4A_7C15 } else { seed },
        }
    }

    #[inline(always)]
    fn next_u32(&mut self) -> u32 {
        let mut x = self.state;
        x ^= x >> 12;
        x ^= x << 25;
        x ^= x >> 27;
        self.state = x;
        ((x.wrapping_mul(0x2545_F491_4F6C_DD1D)) >> 32) as u32
    }

    /// Returns a zero-mean triangular-PDF value in `[-1.0, +1.0]` (1 LSB peak-to-peak dither).
    #[inline(always)]
    pub fn next_triangular(&mut self) -> f32 {
        // Two independent uniform variates in [0, 1) -> difference has triangular PDF in (-1, +1)
        const INV_24: f32 = 1.0 / 16_777_216.0;
        let u1 = (self.next_u32() >> 8) as f32 * INV_24;
        let u2 = (self.next_u32() >> 8) as f32 * INV_24;
        u1 - u2
    }
}

#[inline(always)]
fn sanitize_float(f: f32) -> f32 {
    if f.is_nan() {
        0.0
    } else if f == f32::INFINITY {
        1.0
    } else if f == f32::NEG_INFINITY {
        -1.0
    } else {
        f
    }
}

pub fn decode_pcm(src: &[u8], encoding: i32, dst: &mut [f32], total_samples: usize) -> usize {
    let count = total_samples.min(dst.len());
    match encoding {
        ENC_PCM_16 => {
            let max_s = count.min(src.len() / 2);
            const INV: f32 = 1.0 / 32768.0;
            for i in 0..max_s {
                let off = i * 2;
                let s = i16::from_le_bytes([src[off], src[off + 1]]);
                dst[i] = s as f32 * INV;
            }
            max_s
        }
        ENC_PCM_24_PACKED => {
            let max_s = count.min(src.len() / 3);
            const INV: f32 = 1.0 / 8_388_608.0;
            for i in 0..max_s {
                let off = i * 3;
                let b0 = src[off] as i32;
                let b1 = (src[off + 1] as i32) << 8;
                let b2 = ((src[off + 2] as i8) as i32) << 16;
                dst[i] = (b0 | b1 | b2) as f32 * INV;
            }
            max_s
        }
        ENC_PCM_32 => {
            let max_s = count.min(src.len() / 4);
            const INV: f64 = 1.0 / 2_147_483_648.0;
            for i in 0..max_s {
                let off = i * 4;
                let s = i32::from_le_bytes([src[off], src[off + 1], src[off + 2], src[off + 3]]);
                dst[i] = (s as f64 * INV) as f32;
            }
            max_s
        }
        ENC_PCM_FLOAT => {
            let max_s = count.min(src.len() / 4);
            for i in 0..max_s {
                let off = i * 4;
                let f = f32::from_le_bytes([src[off], src[off + 1], src[off + 2], src[off + 3]]);
                dst[i] = sanitize_float(f);
            }
            max_s
        }
        _ => 0,
    }
}

pub fn encode_pcm(
    src: &[f32],
    encoding: i32,
    dst: &mut [u8],
    total_samples: usize,
    dither_enabled: bool,
    dither: &mut TpdfDither,
) -> usize {
    let count = total_samples.min(src.len());
    match encoding {
        ENC_PCM_16 => {
            let max_s = count.min(dst.len() / 2);
            for i in 0..max_s {
                let f = src[i];
                let sample = if f.is_nan() {
                    0i16
                } else {
                    let mut scaled = f * 32768.0;
                    if dither_enabled {
                        scaled += dither.next_triangular();
                    }
                    if scaled <= -32768.0 {
                        i16::MIN
                    } else if scaled >= 32767.0 {
                        i16::MAX
                    } else {
                        scaled.round() as i16
                    }
                };
                let bytes = sample.to_le_bytes();
                let off = i * 2;
                dst[off] = bytes[0];
                dst[off + 1] = bytes[1];
            }
            max_s
        }
        ENC_PCM_24_PACKED => {
            let max_s = count.min(dst.len() / 3);
            for i in 0..max_s {
                let f = src[i];
                let sample = if f.is_nan() {
                    0i32
                } else {
                    let mut scaled = f * 8_388_608.0;
                    if dither_enabled {
                        scaled += dither.next_triangular();
                    }
                    if scaled <= -8_388_608.0 {
                        -8_388_608
                    } else if scaled >= 8_388_607.0 {
                        8_388_607
                    } else {
                        scaled.round() as i32
                    }
                };
                let off = i * 3;
                dst[off] = (sample & 0xFF) as u8;
                dst[off + 1] = ((sample >> 8) & 0xFF) as u8;
                dst[off + 2] = ((sample >> 16) & 0xFF) as u8;
            }
            max_s
        }
        ENC_PCM_32 => {
            let max_s = count.min(dst.len() / 4);
            for i in 0..max_s {
                let f = src[i];
                let sample = if f.is_nan() {
                    0i32
                } else {
                    let scaled = f as f64 * 2_147_483_648.0;
                    if scaled <= -2_147_483_648.0 {
                        i32::MIN
                    } else if scaled >= 2_147_483_647.0 {
                        i32::MAX
                    } else {
                        scaled.round() as i32
                    }
                };
                let bytes = sample.to_le_bytes();
                let off = i * 4;
                dst[off..off + 4].copy_from_slice(&bytes);
            }
            max_s
        }
        ENC_PCM_FLOAT => {
            let max_s = count.min(dst.len() / 4);
            for i in 0..max_s {
                let bytes = sanitize_float(src[i]).to_le_bytes();
                let off = i * 4;
                dst[off..off + 4].copy_from_slice(&bytes);
            }
            max_s
        }
        _ => 0,
    }
}

/// Batched 16-bit little-endian interleaved PCM -> mono float32 downmix in `[-1, 1]`.
/// Callers should dispatch only large contiguous buffers to amortize JNI overhead.
pub fn downmix_pcm16_to_mono(src: &[u8], channels: usize, dst: &mut [f32]) -> usize {
    let ch = channels.max(1);
    let frame_bytes = ch * 2;
    let frames = (src.len() / frame_bytes).min(dst.len());
    const INV_32768: f32 = 1.0 / 32768.0;
    let inv_scale = INV_32768 / (ch as f32);

    if ch == 1 {
        for f in 0..frames {
            let off = f * 2;
            let s = i16::from_le_bytes([src[off], src[off + 1]]);
            dst[f] = s as f32 * INV_32768;
        }
    } else if ch == 2 {
        for f in 0..frames {
            let off = f * 4;
            let l = i16::from_le_bytes([src[off], src[off + 1]]) as i32;
            let r = i16::from_le_bytes([src[off + 2], src[off + 3]]) as i32;
            dst[f] = (l + r) as f32 * inv_scale;
        }
    } else {
        for f in 0..frames {
            let frame_off = f * frame_bytes;
            let mut sum = 0i32;
            for c in 0..ch {
                let off = frame_off + c * 2;
                sum += i16::from_le_bytes([src[off], src[off + 1]]) as i32;
            }
            dst[f] = sum as f32 * inv_scale;
        }
    }
    frames
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pcm16_round_trips_bit_exact_without_dither() {
        let samples_i16: Vec<i16> = vec![i16::MIN, -12345, -1, 0, 1, 12345, i16::MAX];
        let mut raw_in = Vec::with_capacity(samples_i16.len() * 2);
        for &s in &samples_i16 {
            raw_in.extend_from_slice(&s.to_le_bytes());
        }
        let mut floats = vec![0.0_f32; samples_i16.len()];
        decode_pcm(&raw_in, ENC_PCM_16, &mut floats, samples_i16.len());

        let mut raw_out = vec![0u8; raw_in.len()];
        let mut dither = TpdfDither::new(42);
        encode_pcm(&floats, ENC_PCM_16, &mut raw_out, samples_i16.len(), false, &mut dither);
        assert_eq!(raw_in, raw_out);
    }

    #[test]
    fn downmix_pcm16_stereo_averages_channels() {
        let samples: [i16; 4] = [16_384, -16_384, 32_767, 32_767];
        let mut bytes = Vec::with_capacity(8);
        for s in samples {
            bytes.extend_from_slice(&s.to_le_bytes());
        }
        let mut out = [0.0_f32; 2];
        let frames = downmix_pcm16_to_mono(&bytes, 2, &mut out);
        assert_eq!(frames, 2);
        assert!(out[0].abs() < 1e-6);
        assert!((out[1] - (32_767.0 / 32_768.0)).abs() < 1e-6);
    }
}
