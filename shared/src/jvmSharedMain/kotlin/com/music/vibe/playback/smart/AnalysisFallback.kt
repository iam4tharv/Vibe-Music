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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Optional native accelerator hooks (populated by `RustCoreBridge.installAllHooks()`).
 * When no native library is loaded, callers fall back cleanly to [AnalysisFallback].
 */
object AnalysisNativeHooks {
    @Volatile var computeMel: ((samples: FloatArray, sampleRate: Double) -> FloatArray?)? = null
    @Volatile var computeVocalStft: ((left: FloatArray, right: FloatArray, sampleRate: Double) -> FloatArray?)? = null
    @Volatile var resampleMono: ((samples: FloatArray, inRate: Double, outRate: Double) -> FloatArray?)? = null
    @Volatile var analyzeStructure: ((samples: FloatArray, sampleRate: Double, duration: Double) -> TrackFeatures.Features?)? = null
}

/**
 * Pure-Kotlin mirror of `native-rust/vibe-dsp/src/analysis.rs` so Automix spectrogram,
 * vocal STFT, resampling, beat peak-picking, and structural analysis function accurately
 * in JVM tests and builds without `libvibe_dsp_rs.so` or the legacy C++ analyzer.
 */
object AnalysisFallback {

    const val MEL_SAMPLE_RATE = 22_050.0
    const val MEL_N_FFT = 1024
    const val MEL_HOP = 441
    const val MEL_BANDS = 128
    private const val MEL_F_MIN = 30.0
    private const val MEL_F_MAX = 11_000.0

    const val VOCAL_SAMPLE_RATE = 44_100.0
    const val VOCAL_N_FFT = 4096
    const val VOCAL_HOP = 1024
    const val VOCAL_BINS = VOCAL_N_FFT / 2 + 1

    const val ANALYSIS_SAMPLE_RATE = 11_025.0

    private const val BEAT_PEAK_WINDOW = 7
    private const val MIN_BEATS = 8
    private const val MIN_TEMPO = 40.0
    private const val MAX_TEMPO = 220.0

    private val KRUMHANSL_MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val KRUMHANSL_MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    private val KEY_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    private val melWindow by lazy { periodicHann(MEL_N_FFT) }
    private val vocalWindow by lazy { periodicHann(VOCAL_N_FFT) }
    private val melBank by lazy { buildSlaneyFilterbank(MEL_N_FFT, MEL_SAMPLE_RATE, MEL_BANDS, MEL_F_MIN, MEL_F_MAX) }

    fun resampleMono(samples: FloatArray, inputRate: Double, outputRate: Double): FloatArray {
        if (samples.isEmpty() || !inputRate.isFinite() || !outputRate.isFinite() || inputRate <= 0.0 || outputRate <= 0.0) {
            return FloatArray(0)
        }
        if (abs(inputRate - outputRate) < 1e-6) return samples.copyOf()
        val ratio = inputRate / outputRate
        val outLen = max(1, (samples.size * outputRate / inputRate).roundToInt())
        val out = FloatArray(outLen)
        // Windowed-sinc (16-tap Hann-windowed lowpass sinc) avoids aliasing on downsampling.
        val cutoff = min(1.0, outputRate / inputRate) * 0.95
        val halfTaps = 8
        for (i in 0 until outLen) {
            val center = i * ratio
            val base = center.toInt()
            var acc = 0.0
            var weightSum = 0.0
            for (k in -halfTaps..halfTaps) {
                val idx = base + k
                val x = center - idx
                val sinc = if (abs(x) < 1e-9) cutoff else sin(PI * cutoff * x) / (PI * x)
                val winPos = (k + halfTaps + 0.5) / (2 * halfTaps + 1)
                val hann = 0.5 - 0.5 * cos(2.0 * PI * winPos)
                val w = sinc * hann
                val sample = samples[idx.coerceIn(0, samples.lastIndex)].toDouble()
                acc += sample * w
                weightSum += w
            }
            out[i] = if (abs(weightSum) > 1e-9) (acc / weightSum).toFloat() else 0f
        }
        return out
    }

    fun computeMel(samples: FloatArray, sampleRate: Double): FloatArray? {
        if (samples.isEmpty() || abs(sampleRate - MEL_SAMPLE_RATE) > 1.0) return null
        val pad = MEL_N_FFT / 2
        val paddedLen = samples.size + 2 * pad
        if (paddedLen < MEL_N_FFT) return null
        val frames = (paddedLen - MEL_N_FFT) / MEL_HOP + 1
        val nBins = MEL_N_FFT / 2 + 1
        val re = DoubleArray(MEL_N_FFT)
        val im = DoubleArray(MEL_N_FFT)
        val mag = DoubleArray(nBins)
        val out = FloatArray(frames * MEL_BANDS)
        val win = melWindow
        val bank = melBank

        for (f in 0 until frames) {
            val start = f * MEL_HOP - pad
            for (i in 0 until MEL_N_FFT) {
                re[i] = reflectSample(samples, start + i).toDouble() * win[i]
                im[i] = 0.0
            }
            fftInPlace(re, im)
            for (b in 0 until nBins) {
                mag[b] = sqrt(re[b] * re[b] + im[b] * im[b])
            }
            val rowOffset = f * MEL_BANDS
            for (m in 0 until MEL_BANDS) {
                val band = bank[m]
                var sum = 0.0
                for (entry in band) {
                    sum += mag[entry.bin] * entry.weight
                }
                out[rowOffset + m] = ln1p(1000.0 * sum).toFloat()
            }
        }
        return out
    }

    fun computeVocalStft(left: FloatArray, right: FloatArray, sampleRate: Double): FloatArray? {
        if (left.isEmpty() || left.size != right.size || abs(sampleRate - VOCAL_SAMPLE_RATE) > 1.0) return null
        val pad = VOCAL_N_FFT / 2
        val paddedLen = left.size + 2 * pad
        if (paddedLen < VOCAL_N_FFT) return null
        val frames = (paddedLen - VOCAL_N_FFT) / VOCAL_HOP + 1
        val out = FloatArray(2 * VOCAL_BINS * frames)
        val re = DoubleArray(VOCAL_N_FFT)
        val im = DoubleArray(VOCAL_N_FFT)
        val win = vocalWindow
        val channels = arrayOf(left, right)

        for (c in 0..1) {
            val chan = channels[c]
            val chanBase = c * VOCAL_BINS
            for (f in 0 until frames) {
                val start = f * VOCAL_HOP - pad
                for (i in 0 until VOCAL_N_FFT) {
                    re[i] = reflectSample(chan, start + i).toDouble() * win[i]
                    im[i] = 0.0
                }
                fftInPlace(re, im)
                for (b in 0 until VOCAL_BINS) {
                    out[(chanBase + b) * frames + f] = sqrt(re[b] * re[b] + im[b] * im[b]).toFloat()
                }
            }
        }
        return out
    }

    fun pickBeatPeaks(logits: FloatArray): DoubleArray {
        val half = BEAT_PEAK_WINDOW / 2
        val n = logits.size
        val peaks = ArrayList<Int>()
        for (i in 0 until n) {
            val v = logits[i]
            if (v <= 0f || !v.isFinite()) continue
            var isMax = true
            for (off in -half..half) {
                val nb = i + off
                if (nb in 0 until n && logits[nb] > v) {
                    isMax = false
                    break
                }
            }
            if (isMax) peaks.add(i)
        }
        val deduped = ArrayList<Int>()
        var idx = 0
        while (idx < peaks.size) {
            var mean = peaks[idx].toDouble()
            var count = 1
            while (idx + 1 < peaks.size && peaks[idx + 1] - mean <= 1.0) {
                idx++
                count++
                mean += (peaks[idx] - mean) / count
            }
            deduped.add(mean.roundToInt())
            idx++
        }
        return DoubleArray(deduped.size) { k ->
            val frame = deduped[k]
            if (frame == 0 || frame + 1 >= n) {
                frame.toDouble()
            } else {
                val l = logits[frame - 1].toDouble()
                val c = logits[frame].toDouble()
                val r = logits[frame + 1].toDouble()
                val denom = l - 2.0 * c + r
                if (abs(denom) <= 1e-9) frame.toDouble() else frame + (0.5 * (l - r) / denom).coerceIn(-0.5, 0.5)
            }
        }
    }

    fun tempoFromBeats(beats: DoubleArray): Double {
        if (beats.size < MIN_BEATS) return 0.0
        val gaps = DoubleArray(beats.size - 1) { beats[it + 1] - beats[it] }
        val rough = median(gaps)
        if (rough <= 0.0) return 0.0
        val kept = gaps.filter { abs(it - rough) <= rough * 0.2 }.toDoubleArray()
        val interval = median(if (kept.size >= 4) kept else gaps)
        if (interval <= 0.0) return 0.0
        val bpm = 60.0 / interval
        return if (bpm in MIN_TEMPO..MAX_TEMPO) bpm else 0.0
    }

    fun analyzeStructure(samples: FloatArray, sampleRate: Double, durationHint: Double): TrackFeatures.Features? {
        if (samples.isEmpty() || !sampleRate.isFinite() || sampleRate <= 0.0) return null
        val duration = if (durationHint.isFinite() && durationHint > 0.0) durationHint else samples.size / sampleRate
        val hop = max(1, (sampleRate * 0.1).roundToInt())
        val lpAlpha = 1.0 - exp(-2.0 * PI * 200.0 / sampleRate)
        var lpState = 0.0

        val energy = ArrayList<EnergySample>()
        val lowEnergy = ArrayList<EnergySample>()
        var peakRms = 0.0
        var start = 0
        while (start < samples.size) {
            val end = min(start + hop, samples.size)
            var sq = 0.0
            var lsq = 0.0
            for (i in start until end) {
                val x = samples[i].toDouble()
                lpState += lpAlpha * (x - lpState)
                sq += x * x
                lsq += lpState * lpState
            }
            val n = (end - start).toDouble()
            val rms = sqrt(sq / n)
            val lrms = sqrt(lsq / n)
            peakRms = max(peakRms, rms)
            val t = start / sampleRate
            energy.add(EnergySample(t, rms))
            lowEnergy.add(EnergySample(t, lrms))
            start = end
        }

        val thresh = peakRms * 0.05
        val audibleStart = energy.firstOrNull { it.energy >= thresh }?.time ?: 0.0
        val contentEnd = energy.lastOrNull { it.energy >= thresh }?.time ?: duration
        val introEnd = min(audibleStart + min(duration * 0.12, 18.0), contentEnd)
        val outroStart = max(contentEnd - min(duration * 0.12, 24.0), introEnd)
        val mixIn = min(audibleStart + 4.0, introEnd)
        val mixOut = max(contentEnd - 8.0, outroStart)

        val onset = DoubleArray(energy.size)
        for (i in 1 until energy.size) {
            onset[i] = max(0.0, energy[i].energy - energy[i - 1].energy)
        }
        val minLag = (60.0 / MAX_TEMPO * 10.0).roundToInt()
        val maxLag = min((60.0 / MIN_TEMPO * 10.0).roundToInt(), onset.size / 2)
        var bestLag = 0
        var bestAc = 0.0
        var sumAc = 0.0
        var lags = 0
        if (maxLag > minLag) {
            for (lag in minLag..maxLag) {
                var acc = 0.0
                for (i in 0 until (onset.size - lag)) acc += onset[i] * onset[i + lag]
                sumAc += acc
                lags++
                if (acc > bestAc) {
                    bestAc = acc
                    bestLag = lag
                }
            }
        }
        val avgAc = if (lags > 0) sumAc / lags else 0.0
        val bpm = if (bestLag > 0 && bestAc > 0.0) (600.0 / bestLag).coerceIn(MIN_TEMPO, MAX_TEMPO) else 0.0
        val beatInterval = if (bpm > 0.0) 60.0 / bpm else 0.0
        val beatConfidence = if (avgAc > 1e-12) ((bestAc / avgAc - 1.0) / 3.0).coerceIn(0.0, 0.9) else 0.0
        val (key, keyConfidence) = estimateKey(samples, sampleRate)

        val inv = if (peakRms > 1e-9) 1.0 / peakRms else 0.0
        val maxLow = lowEnergy.maxOfOrNull { it.energy } ?: 0.0
        val invLow = if (maxLow > 1e-9) 1.0 / maxLow else 0.0
        return TrackFeatures.Features(
            duration = duration,
            bpm = bpm,
            beatInterval = beatInterval,
            firstBeat = audibleStart,
            beatConfidence = beatConfidence,
            key = key,
            keyConfidence = keyConfidence,
            audibleStartTime = audibleStart,
            pickupTime = audibleStart,
            introEndTime = introEnd,
            outroStartTime = outroStart,
            contentEndTime = contentEnd,
            mixInTime = mixIn,
            mixOutTime = mixOut,
            vocalProbability = 0.0,
            downbeats = emptyList(),
            phraseBoundaries = emptyList(),
            vocalActivityMask = emptyList(),
            energyCurve = energy.map { EnergySample(it.time, (it.energy * inv).coerceIn(0.0, 1.0)) },
            lowEnergyCurve = lowEnergy.map { EnergySample(it.time, (it.energy * invLow).coerceIn(0.0, 1.0)) },
            mixInCandidates = emptyList(),
            mixOutCandidates = emptyList(),
        )
    }

    private fun estimateKey(samples: FloatArray, sr: Double): Pair<String, Double> {
        val nFft = 2048
        if (samples.size < nFft) return "" to 0.0
        val chroma = DoubleArray(12)
        val win = periodicHann(nFft)
        val re = DoubleArray(nFft)
        val im = DoubleArray(nFft)
        val step = max(1, (samples.size - nFft) / nFft / 60) * nFft
        var pos = 0
        while (pos + nFft <= samples.size) {
            for (i in 0 until nFft) {
                re[i] = samples[pos + i].toDouble() * win[i]
                im[i] = 0.0
            }
            fftInPlace(re, im)
            for (b in 1..(nFft / 2)) {
                val hz = b * sr / nFft
                if (hz !in 60.0..2000.0) continue
                val midi = 69.0 + 12.0 * log2(hz / 440.0)
                val pc = ((midi.roundToInt() % 12) + 12) % 12
                chroma[pc] += sqrt(re[b] * re[b] + im[b] * im[b])
            }
            pos += step
        }
        val meanC = chroma.average()
        var bestName = ""
        var bestR = -1.0
        var secondR = -1.0
        for (shift in 0 until 12) {
            for (isMinor in booleanArrayOf(false, true)) {
                val profile = if (isMinor) KRUMHANSL_MINOR else KRUMHANSL_MAJOR
                val meanP = profile.average()
                var num = 0.0
                var dc = 0.0
                var dp = 0.0
                for (i in 0 until 12) {
                    val a = chroma[(i + shift) % 12] - meanC
                    val b = profile[i] - meanP
                    num += a * b
                    dc += a * a
                    dp += b * b
                }
                val den = sqrt(dc * dp)
                val r = if (den <= 1e-12) 0.0 else num / den
                if (r > bestR) {
                    secondR = bestR
                    bestR = r
                    bestName = "${KEY_NAMES[shift]} ${if (isMinor) "minor" else "major"}"
                } else if (r > secondR) {
                    secondR = r
                }
            }
        }
        return bestName to (bestR - max(secondR, 0.0)).coerceIn(0.0, 1.0)
    }

    private fun periodicHann(n: Int): DoubleArray =
        DoubleArray(n) { i -> 0.5 - 0.5 * cos(2.0 * PI * i / n) }

    private fun reflectSample(samples: FloatArray, idx: Int): Float {
        val n = samples.size
        if (n <= 1) return samples.firstOrNull() ?: 0f
        var i = idx
        while (i < 0 || i >= n) {
            i = if (i < 0) -i else 2 * n - 2 - i
        }
        return samples[i]
    }

    private fun hzToMelSlaney(hz: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (hz >= minLogHz) minLogMel + ln(hz / minLogHz) / logStep else hz / fSp
    }

    private fun melToHzSlaney(mel: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (mel >= minLogMel) minLogHz * exp(logStep * (mel - minLogMel)) else fSp * mel
    }

    private class MelWeight(val bin: Int, val weight: Double)

    private fun buildSlaneyFilterbank(
        nFft: Int,
        sr: Double,
        nMels: Int,
        fMin: Double,
        fMax: Double,
    ): Array<Array<MelWeight>> {
        val nBins = nFft / 2 + 1
        val melMin = hzToMelSlaney(fMin)
        val melMax = hzToMelSlaney(fMax)
        val pts = DoubleArray(nMels + 2) { i ->
            melToHzSlaney(melMin + (melMax - melMin) * i / (nMels + 1))
        }
        return Array(nMels) { m ->
            val lower = pts[m]
            val center = pts[m + 1]
            val upper = pts[m + 2]
            val norm = if (upper > lower) 2.0 / (upper - lower) else 1.0
            val weights = ArrayList<MelWeight>()
            for (b in 0 until nBins) {
                val hz = b * sr / nFft
                val w = when {
                    hz in lower..center && center > lower -> (hz - lower) / (center - lower)
                    hz > center && hz <= upper && upper > center -> (upper - hz) / (upper - center)
                    else -> 0.0
                }
                if (w > 0.0) weights.add(MelWeight(b, w * norm))
            }
            weights.toTypedArray()
        }
    }

    private fun median(values: DoubleArray): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.copyOf().also { it.sort() }
        return sorted[sorted.size / 2]
    }

    /** Iterative radix-2 Cooley-Tukey in-place FFT (length must be a power of 2). */
    internal fun fftInPlace(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len
            val wLenRe = cos(angle)
            val wLenIm = sin(angle)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
