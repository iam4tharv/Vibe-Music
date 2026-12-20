pub mod aligner;
pub mod analysis;
pub mod dsd_prep;
pub mod dsp_chain;
pub mod eq_math;
pub mod jni_bridge;
pub mod jni_extensions;
pub mod lyrics;
pub mod matcher;
pub mod palette;
pub mod pcm;
pub mod resampler;
pub mod taggers;

/// ABI contract version checked by Kotlin at library load time.
pub const ABI_VERSION: i32 = 2;

/// Capability bitmask advertised by `vibe_dsp_rs`.
pub const CAP_CORE_AUDIO: i32 = 1 << 0;
pub const CAP_EQ_MATH: i32 = 1 << 1;
pub const CAP_TAGGERS: i32 = 1 << 2;
pub const CAP_LYRICS: i32 = 1 << 3;
pub const CAP_MATCHER: i32 = 1 << 4;
pub const CAP_PALETTE: i32 = 1 << 5;
pub const CAP_ANALYSIS: i32 = 1 << 6;

pub const ALL_CAPABILITIES: i32 = CAP_CORE_AUDIO
    | CAP_EQ_MATH
    | CAP_TAGGERS
    | CAP_LYRICS
    | CAP_MATCHER
    | CAP_PALETTE
    | CAP_ANALYSIS;
