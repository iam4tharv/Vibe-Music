package com.music.vibe.data.bestpart

import com.music.vibe.data.lyrics.LyricLine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure on-device signal processing for detecting and musically snapping the
 * "Best Part" of a track from YouTube's Most Replayed heatmap or synced lyrics.
 *
 * Intentionally holds zero Android framework dependencies so every stage is
 * deterministic and fast to test on the JVM.
 */
object BestPart {
    /** Ignore peaks or chorus candidates inside the opening 5 seconds. */
    const val SKIP_HEAD_MS = 5_000L

    /** Ignore peaks or chorus candidates inside the closing 30 seconds. */
    const val SKIP_TAIL_MS = 30_000L

    /** Tracks shorter than 60 seconds do not get an automatic jump point. */
    const val MIN_SONG_MS = 60_000L

    /** Minimum relative rise above the rolling baseline required to accept a peak. */
    const val MIN_RISE = 0.08f

    /** Minimum absolute lift above the rolling baseline required to reject flat noise. */
    const val MIN_LIFT = 0.03f

    /** Half-width of the rolling median baseline window (±45 seconds). */
    const val TREND_HALF_MS = 45_000.0

    private const val MIN_MARKERS = 10
    private const val SMOOTH_HALF_MS = 4_500.0
    private const val TREND_FLOOR = 0.05f

    private const val LYRIC_LOOKBACK_MS = 4_000L
    private const val LYRIC_LOOKAHEAD_MS = 1_500L
    private const val LYRIC_AFTER_PENALTY_MS = 1_500L
    private const val LYRIC_LEAD_IN_MS = 250L
    private const val DEFAULT_LEAD_IN_MS = 1_000L
    private const val CHORUS_WALKBACK_LIMIT = 3
    private const val MIN_CHORUS_LINE_CHARS = 4

    /** Steady beat-grid summary used for 4-beat bar boundary snapping. */
    data class Tempo(
        val bpm: Float,
        val periodMs: Double,
        val firstBeatMs: Long,
        val steady: Boolean,
    )

    private data class RawMarker(
        val startMs: Long,
        val durationMs: Long,
        val intensity: Float,
    )

    /**
     * Recursively searches a YouTube InnerTube `next` JSON payload for a
     * `macroMarkersListEntity` carrying `markersList.markerType == "MARKER_TYPE_HEATMAP"`.
     */
    fun parse(res: JsonObject): Heatmap? {
        val markersList = findHeatmapMarkersList(res) ?: return null
        val markersArray = markersList["markers"]?.jsonArray ?: return null
        if (markersArray.size < MIN_MARKERS) return null

        val parsed = ArrayList<RawMarker>(markersArray.size)
        for (element in markersArray) {
            val obj = element as? JsonObject ?: continue
            val startMs = obj["startMillis"].asLongOrNull() ?: continue
            val durationMs = obj["durationMillis"].asLongOrNull() ?: 0L
            val intensity = obj["intensityScoreNormalized"].asFloatOrNull() ?: continue
            if (!intensity.isFinite()) continue
            parsed.add(
                RawMarker(
                    startMs = startMs,
                    durationMs = durationMs,
                    intensity = intensity.coerceIn(0f, 1f),
                ),
            )
        }
        if (parsed.size < MIN_MARKERS) return null

        parsed.sortBy { it.startMs }
        val positiveDurations = parsed.mapNotNull { it.durationMs.takeIf { d -> d > 0L } }.sorted()
        if (positiveDurations.isEmpty()) return null
        val segmentMs = positiveDurations[positiveDurations.size / 2]
        if (segmentMs <= 0L) return null

        return Heatmap(
            segmentMs = segmentMs,
            intensity = parsed.map { it.intensity },
        )
    }

    /**
     * Locates the onset timestamp (ms) of the most prominent mid-song engagement
     * peak in [h], or returns null when the track is too short or the curve is flat.
     */
    fun peakMs(h: Heatmap, durationMs: Long = 0L): Long? {
        val n = h.intensity.size
        if (n < MIN_MARKERS || h.segmentMs <= 0L) return null

        val totalMs = if (durationMs > 0L) durationMs else h.durationMs
        if (totalMs < MIN_SONG_MS) return null

        val seg = h.segmentMs.toDouble()
        val half = (SMOOTH_HALF_MS / seg).roundToInt().coerceAtLeast(1)

        // 1. 9-second boxcar moving average.
        val smooth = FloatArray(n)
        for (i in 0 until n) {
            val from = (i - half).coerceAtLeast(0)
            val to = (i + half).coerceAtMost(n - 1)
            var sum = 0f
            for (j in from..to) sum += h.intensity[j]
            smooth[i] = sum / (to - from + 1)
        }

        // 2. ±45-second rolling median baseline, skipping index 0 (YouTube's intro spike).
        val wide = (TREND_HALF_MS / seg).roundToInt().coerceAtLeast(1)
        val trend = FloatArray(n)
        val scratch = FloatArray((2 * wide + 1).coerceAtMost(n))
        for (i in 0 until n) {
            val from = (i - wide).coerceAtLeast(1)
            val to = (i + wide).coerceAtMost(n - 1)
            if (from > to) {
                trend[i] = smooth[i]
            } else {
                var count = 0
                for (j in from..to) {
                    scratch[count++] = smooth[j]
                }
                scratch.sort(0, count)
                trend[i] = if (count % 2 == 1) {
                    scratch[count / 2]
                } else {
                    (scratch[count / 2 - 1] + scratch[count / 2]) * 0.5f
                }
            }
        }

        fun rise(index: Int): Float =
            smooth[index] / trend[index].coerceAtLeast(TREND_FLOOR) - 1f

        val head = maxOf(SKIP_HEAD_MS, 2L * h.segmentMs)
        val tail = totalMs - SKIP_TAIL_MS
        if (head >= tail) return null

        var peak = -1
        var peakRise = Float.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val ts = i * h.segmentMs
            if (ts < head || ts > tail) continue
            val r = rise(i)
            if (r > peakRise) {
                peakRise = r
                peak = i
            }
        }
        if (peak < 0) return null

        // Reject flat curves with insufficient relative rise or absolute lift.
        if (peakRise < MIN_RISE || (smooth[peak] - trend[peak]) < MIN_LIFT) {
            return null
        }

        // Walk backward along the smoothed curve to where the rise drops below half-peak.
        val floorRise = peakRise * 0.5f
        var start = peak
        while (start > 0 && (start - 1) * h.segmentMs >= head && rise(start - 1) >= floorRise) {
            start--
        }

        // Scan forward on the raw curve to strip out boxcar lookahead smear and land on true onset.
        var onset = start
        for (i in start..peak) {
            val rawRise = h.intensity[i] / trend[i].coerceAtLeast(TREND_FLOOR) - 1f
            if (rawRise >= floorRise) {
                onset = i
                break
            }
        }

        return onset * h.segmentMs
    }

    /**
     * Synced-lyrics chorus fallback: finds the earliest recurring chorus phrase
     * outside the opening/closing guard windows and walks back up to 3 lines to
     * the start of that chorus stanza.
     */
    fun chorusMs(lines: List<LyricLine>, durationMs: Long): Long? {
        if (durationMs in 1 until MIN_SONG_MS) return null
        val timed = lines.filter { !it.isGap && it.timeMs >= 0L && it.text.isNotBlank() }
        if (timed.size < 4) return null
        // Guard against unsynced lyrics whose timestamps are all 0.
        if (timed.none { it.timeMs > 0L }) return null

        val normalized = timed.map { normalizeLyric(it.text) }
        val counts = HashMap<String, Int>(timed.size)
        for (norm in normalized) {
            if (norm.length >= MIN_CHORUS_LINE_CHARS) {
                counts[norm] = (counts[norm] ?: 0) + 1
            }
        }
        val most = counts.values.maxOrNull() ?: return null
        if (most < 2) return null

        val limit = if (durationMs > 0L) durationMs - SKIP_TAIL_MS else Long.MAX_VALUE
        if (limit <= SKIP_HEAD_MS) return null

        val earliest = timed.indices.firstOrNull { i ->
            val ts = timed[i].timeMs
            val norm = normalized[i]
            ts in SKIP_HEAD_MS..limit && (counts[norm] ?: 0) == most
        } ?: return null

        var start = earliest
        var steps = 0
        val minStanzaCount = maxOf(2, most - 1)
        while (start > 0 && steps < CHORUS_WALKBACK_LIMIT) {
            val prev = start - 1
            if (timed[prev].timeMs < SKIP_HEAD_MS) break
            val prevCount = counts[normalized[prev]] ?: 0
            if (prevCount >= minStanzaCount) {
                start = prev
                steps++
            } else {
                break
            }
        }
        return timed[start].timeMs
    }

    /**
     * Snaps [targetMs] to a natural musical boundary so playback never jumps in mid-word:
     * 1. Synced lyric line start within `[-4s, +1.5s]` (slightly preferring earlier lines),
     *    returned with a 250 ms breath lead-in.
     * 2. 4-beat bar boundary when [tempo] has a steady beat grid.
     * 3. 1-second lead-in fallback.
     */
    fun snap(
        targetMs: Long,
        lineStarts: List<Long>,
        tempo: Tempo?,
    ): Long {
        if (targetMs <= 0L) return 0L

        // 1. Lyric line start snap.
        val minLine = targetMs - LYRIC_LOOKBACK_MS
        val maxLine = targetMs + LYRIC_LOOKAHEAD_MS
        var bestLine: Long? = null
        var bestCost = Long.MAX_VALUE
        for (start in lineStarts) {
            if (start < minLine || start > maxLine) continue
            val cost = abs(start - targetMs) + if (start > targetMs) LYRIC_AFTER_PENALTY_MS else 0L
            if (cost < bestCost) {
                bestCost = cost
                bestLine = start
            }
        }
        if (bestLine != null) {
            return (bestLine - LYRIC_LEAD_IN_MS).coerceAtLeast(0L)
        }

        // 2. Steady 4-beat bar boundary snap.
        if (tempo != null && tempo.bpm > 0f && tempo.steady && tempo.firstBeatMs >= 0L && tempo.periodMs > 0.0) {
            val barMs = 4.0 * tempo.periodMs
            val bars = floor((targetMs - tempo.firstBeatMs) / barMs).toLong()
            if (bars >= 0L) {
                return (tempo.firstBeatMs + bars * barMs).roundToLong().coerceAtLeast(0L)
            }
        }

        // 3. Clean 1-second lead-in fallback.
        return (targetMs - DEFAULT_LEAD_IN_MS).coerceAtLeast(0L)
    }

    private fun normalizeLyric(text: String): String = buildString(text.length) {
        for (ch in text) {
            if (ch.isLetterOrDigit()) append(ch.lowercaseChar())
        }
    }

    private fun findHeatmapMarkersList(element: JsonElement): JsonObject? = when (element) {
        is JsonObject -> {
            val entity = element["macroMarkersListEntity"] as? JsonObject
            if (entity != null) {
                val list = entity["markersList"] as? JsonObject
                if (list != null && list["markerType"]?.jsonPrimitive?.contentOrNull == "MARKER_TYPE_HEATMAP") {
                    return list
                }
            }
            for (value in element.values) {
                val found = findHeatmapMarkersList(value)
                if (found != null) return found
            }
            null
        }
        is JsonArray -> {
            for (item in element) {
                val found = findHeatmapMarkersList(item)
                if (found != null) return found
            }
            null
        }
        else -> null
    }

    private fun JsonElement?.asLongOrNull(): Long? =
        (this as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private fun JsonElement?.asFloatOrNull(): Float? {
        val primitive = this as? JsonPrimitive ?: return null
        return primitive.floatOrNull ?: primitive.doubleOrNull?.toFloat() ?: primitive.contentOrNull?.toFloatOrNull()
    }
}
