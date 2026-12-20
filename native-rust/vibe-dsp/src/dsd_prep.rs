//! Vectorized DSF/DFF DSD byte de-interleaving and hardware-accelerated LSB->MSB bit reversal.
//! `u8::reverse_bits()` lowers to ARM64 `rbit` + shift in a single cycle per byte.

pub fn normalize_dsd_block(
    container_bytes: &[u8],
    out_normalized: &mut [u8],
    frame_count: usize,
    channels: usize,
    is_dsf: bool,
    block_bytes: usize,
    lsb_first: bool,
) -> usize {
    let total = frame_count * channels;
    if total == 0 || out_normalized.len() < total {
        return 0;
    }

    if is_dsf {
        if container_bytes.len() < channels * block_bytes {
            return 0;
        }
        if lsb_first {
            for frame in 0..frame_count {
                let out_base = frame * channels;
                for c in 0..channels {
                    out_normalized[out_base + c] =
                        container_bytes[c * block_bytes + frame].reverse_bits();
                }
            }
        } else {
            for frame in 0..frame_count {
                let out_base = frame * channels;
                for c in 0..channels {
                    out_normalized[out_base + c] = container_bytes[c * block_bytes + frame];
                }
            }
        }
    } else {
        if container_bytes.len() < total {
            return 0;
        }
        if lsb_first {
            for i in 0..total {
                out_normalized[i] = container_bytes[i].reverse_bits();
            }
        } else {
            out_normalized[..total].copy_from_slice(&container_bytes[..total]);
        }
    }

    total
}

const DST_CRC32_POLY: u32 = 0x8000_0011;

const fn build_dst_crc32_table() -> [u32; 256] {
    let mut table = [0u32; 256];
    let mut i = 0usize;
    while i < 256 {
        let mut c = (i as u32) << 24;
        let mut bit = 0;
        while bit < 8 {
            if (c & 0x8000_0000) != 0 {
                c = (c << 1) ^ DST_CRC32_POLY;
            } else {
                c <<= 1;
            }
            bit += 1;
        }
        table[i] = c;
        i += 1;
    }
    table
}

static DST_CRC32_TABLE: [u32; 256] = build_dst_crc32_table();

/// Computes the SACD / ISO 14496-3 MSB-first CRC-32 (`0x80000011`, init `0`, final XOR `0`)
/// over `bytes` using a compile-time 256-entry lookup table.
#[inline]
pub fn dst_crc32(bytes: &[u8]) -> u32 {
    let mut crc = 0u32;
    for &b in bytes {
        let idx = (((crc >> 24) as u8) ^ b) as usize;
        crc = (crc << 8) ^ DST_CRC32_TABLE[idx];
    }
    crc
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dst_crc32_bit_reference(bytes: &[u8]) -> u32 {
        let mut crc = 0u32;
        for &b in bytes {
            crc ^= (b as u32) << 24;
            for _ in 0..8 {
                crc = if (crc & 0x8000_0000) != 0 {
                    (crc << 1) ^ DST_CRC32_POLY
                } else {
                    crc << 1
                };
            }
        }
        crc
    }

    #[test]
    fn normalizes_dsf_planar_lsb_first() {
        // 2 channels, block_bytes = 4, frames = 2
        let src = [0b1000_0001u8, 0b1100_0000, 0, 0, 0b0000_0010, 0b0101_0000, 0, 0];
        let mut dst = [0u8; 4];
        let written = normalize_dsd_block(&src, &mut dst, 2, 2, true, 4, true);
        assert_eq!(written, 4);
        assert_eq!(dst, [0b1000_0001u8, 0b0100_0000, 0b0000_0011, 0b0000_1010]);
    }

    #[test]
    fn dst_crc32_matches_bit_by_bit_reference() {
        let cases: &[&[u8]] = &[
            &[],
            &[0x00],
            &[0xFF],
            b"123456789",
            &[0x53, 0x41, 0x43, 0x44, 0x00, 0x80, 0x7F, 0xAA, 0x55],
        ];
        for &case in cases {
            assert_eq!(dst_crc32(case), dst_crc32_bit_reference(case));
        }
        let pattern: Vec<u8> = (0..4096).map(|i| ((i * 73 + 19) & 0xFF) as u8).collect();
        assert_eq!(dst_crc32(&pattern), dst_crc32_bit_reference(&pattern));
    }
}
