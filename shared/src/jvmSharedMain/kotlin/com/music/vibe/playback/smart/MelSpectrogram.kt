/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard).
 *
 * Copyright (C) 2026 SFG545 (original Orchard implementation)
 * Copyright (C) 2026 Kushagra Singh (Vibe Music adaptation)
 *
 * Orchard's original source is licensed under the GNU Affero General Public
 * License, version 3 or later. Per AGPLv3 section 13, this file is combined
 * here into Vibe Music -- a work licensed under the GNU General Public
 * License, version 3 or later -- and remains itself governed by the AGPLv3
 * as part of that combination.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero
 * General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.music.vibe.playback.smart

/**
 * The log-mel front end the Beat This! model expects, backed by the native analyzer.
 *
 * Every constant is dictated by the trained network rather than chosen: it was trained on
 * torchaudio's MelSpectrogram at 22,050 Hz with n_fft 1024, hop 441 (so exactly 50 frames per
 * second), 128 Slaney mel bands from 30 Hz to 11 kHz, and `log1p(1000 * magnitude)`. A front end
 * that differs even in window convention feeds the model something it has never seen, which is why
 * this is a port of the native C++ rather than a reimplementation.
 *
 * [sampleRate] is required, not preferred: audio at any other rate is refused rather than
 * resampled here, because resampling belongs upstream where full-bandwidth samples still exist.
 */
object MelSpectrogram {

    /** True when any backend (Rust native, legacy C++, or pure-Kotlin fallback) is ready. */
    val available: Boolean get() = true

    /** Mel bands per frame; the model's input width. */
    val mels: Int by lazy { if (NativeAnalysisLibrary.available) nativeMelCount() else AnalysisFallback.MEL_BANDS }

    /** The only sample rate the front end accepts. */
    val sampleRate: Double by lazy { if (NativeAnalysisLibrary.available) nativeSampleRate() else AnalysisFallback.MEL_SAMPLE_RATE }

    /** Samples between frame starts; 441 at 22,050 Hz is exactly 20 ms. */
    val hop: Int by lazy { if (NativeAnalysisLibrary.available) nativeHop() else AnalysisFallback.MEL_HOP }

    /** Frames per second of output, which is what beat times are derived from. */
    val frameRate: Double get() = sampleRate / hop

    /**
     * Computes the spectrogram for contiguous mono float PCM at [sampleRate].
     * Prefers Rust SIMD (`AnalysisNativeHooks`), then legacy C++ if present,
     * and falls back transparently to [AnalysisFallback].
     */
    fun compute(samples: FloatArray, sampleRate: Double = this.sampleRate): Spectrogram? {
        if (samples.isEmpty()) return null
        val values = AnalysisNativeHooks.computeMel?.invoke(samples, sampleRate)
            ?: (if (NativeAnalysisLibrary.available) runCatching { nativeCompute(samples, sampleRate) }.getOrNull()?.takeIf { it.isNotEmpty() } else null)
            ?: AnalysisFallback.computeMel(samples, sampleRate)
            ?: return null
        if (values.isEmpty() || values.size % mels != 0) return null
        return Spectrogram(values = values, frames = values.size / mels, mels = mels)
    }

    /**
     * A flattened spectrogram, row-major over frames: frame `f` band `b` lives at
     * `f * mels + b`. Flat because the only consumer hands it straight to an ONNX tensor of
     * shape `[1, frames, mels]`.
     */
    data class Spectrogram(val values: FloatArray, val frames: Int, val mels: Int) {
        /** Seconds covered, useful for turning frame indices back into track times. */
        val durationSeconds: Double get() = frames / (sampleRate / hop)

        override fun equals(other: Any?): Boolean =
            this === other ||
                (other is Spectrogram && frames == other.frames && mels == other.mels &&
                    values.contentEquals(other.values))

        override fun hashCode(): Int = 31 * (31 * values.contentHashCode() + frames) + mels
    }

    /**
     * Converts mono float PCM to [sampleRate], the only rate [compute] accepts.
     * Prefers Rust Kaiser-sinc (`AnalysisNativeHooks`), then legacy C++, then [AnalysisFallback].
     */
    fun resample(samples: FloatArray, inputRate: Double, outputRate: Double = sampleRate): FloatArray? {
        if (samples.isEmpty() || inputRate <= 0 || outputRate <= 0) return null
        return AnalysisNativeHooks.resampleMono?.invoke(samples, inputRate, outputRate)
            ?: (if (NativeAnalysisLibrary.available) runCatching { nativeResample(samples, inputRate, outputRate) }.getOrNull()?.takeIf { it.isNotEmpty() } else null)
            ?: AnalysisFallback.resampleMono(samples, inputRate, outputRate).takeIf { it.isNotEmpty() }
    }

    @JvmStatic private external fun nativeCompute(samples: FloatArray, sampleRate: Double): FloatArray
    @JvmStatic private external fun nativeResample(
        samples: FloatArray,
        inputRate: Double,
        outputRate: Double,
    ): FloatArray
    @JvmStatic private external fun nativeMelCount(): Int
    @JvmStatic private external fun nativeSampleRate(): Double
    @JvmStatic private external fun nativeHop(): Int
}
