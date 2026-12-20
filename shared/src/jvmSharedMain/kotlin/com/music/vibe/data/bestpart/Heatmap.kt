package com.music.vibe.data.bestpart

import java.util.Locale

/**
 * YouTube's "Most replayed" engagement curve for a video, sampled into uniform
 * buckets of [segmentMs] milliseconds with normalized intensities in `0f..1f`.
 */
data class Heatmap(
    val segmentMs: Long,
    val intensity: List<Float>,
) {
    /** Total duration covered by the heatmap buckets in milliseconds. */
    val durationMs: Long
        get() = segmentMs * intensity.size

    /**
     * Compact comma-separated representation for local database persistence.
     * Rounded to 4 decimals in [Locale.ROOT] so serialization is locale-safe.
     */
    fun encode(): String = intensity.joinToString(",") { value ->
        String.format(Locale.ROOT, "%.4f", value.coerceIn(0f, 1f))
    }

    companion object {
        /**
         * Decodes a persisted [encode] string back into a [Heatmap].
         * Returns null when [segmentMs] is non-positive or [encoded] is empty/malformed.
         */
        fun decode(segmentMs: Long, encoded: String): Heatmap? {
            if (segmentMs <= 0L || encoded.isBlank()) return null
            val parts = encoded.split(',')
            val values = ArrayList<Float>(parts.size)
            for (part in parts) {
                val parsed = part.trim().toFloatOrNull() ?: return null
                if (!parsed.isFinite()) return null
                values.add(parsed.coerceIn(0f, 1f))
            }
            if (values.isEmpty()) return null
            return Heatmap(segmentMs = segmentMs, intensity = values)
        }
    }
}
