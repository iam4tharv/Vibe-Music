package com.music.vibe.playback

import androidx.media3.common.MediaItem
import com.music.vibe.playback.smart.FILTER_ECHO_AT
import com.music.vibe.playback.smart.FilterTransitionVariant
import com.music.vibe.playback.smart.TransitionStyle
import com.music.vibe.playback.smart.TransitionTrackInfo
import com.music.vibe.playback.smart.echoTailSeconds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure DSP shaping, fader curve, filter corner, and beat-grid helper math
 * extracted from [CrossfadeController] so transition rendering rules stay
 * isolated from dual-player lifecycle and coroutine scheduling.
 */
internal object CrossfadeCurves {

    const val FILTER_ENTRY_HZ = 7_000.0
    const val FILTER_FLOOR_HZ = 300.0
    const val BASS_SWAP_HZ = 200.0
    const val BASS_SWAP_WIDTH = 0.10

    const val SWAP_BEATS = 0.5
    const val FILTER_BASS_SWAP_AT = 0.5

    const val FILTER_FALL_SHAPE = 1.6f
    const val FILTER_RISE_SHAPE = 0.8f

    const val FALLBACK_HANDOFF_ENTRY_HZ = 900.0
    const val FALLBACK_HANDOFF_FLOOR_HZ = 1_600.0
    const val FALLBACK_HANDOFF_SHAPE = 0.8

    const val VOCAL_SAFE_ENTRY_HIGH_PASS_HZ = 2_400.0
    const val VOCAL_SAFE_ENTRY_OPEN_BY = 0.78
    const val VOCAL_SAFE_EXIT_SHAPE = 0.55
    const val VOCAL_SAFE_RISE_SHAPE = 1.65f
    const val VOCAL_SAFE_FALL_SHAPE = 0.65f

    const val ECHO_RIDE_RISE_SHAPE = 0.7f
    const val ECHO_RIDE_FALL_SHAPE = 1.35f
    const val ECHO_KILL_BEATS = 0.25
    const val ECHO_LEVEL = 0.5f
    const val ECHO_DECAY = 0.4f

    const val TEMPO_STEP_PER_BEAT = 0.0075
    const val EASE_DONE = 1e-4

    const val FILTER_SWEEP_SHAPE = 0.75
    const val ENTRY_HIGH_PASS_HZ = 1_200.0
    const val ENTRY_OPEN_BY = 0.6
    const val ENTRY_SHAPE = 0.35

    const val VOCAL_SEPARATION_FLOOR_HZ = 1_600.0
    const val VOCAL_SEPARATION_HIGH_PASS_HZ = 700.0

    const val BLEND_ENTRY_HIGH_PASS_HZ = 520.0
    const val BLEND_ENTRY_OPEN_BY = 0.45
    const val BLEND_ENTRY_CLASH_HIGH_PASS_HZ = 950.0
    const val BLEND_ENTRY_CLASH_OPEN_BY = 0.7

    const val BLEND_EXIT_CLASH_FROM = 0.12
    const val BLEND_EXIT_CLASH_LOW_PASS_HZ = 1_100.0
    const val BLEND_EXIT_FROM = 0.3
    const val BLEND_EXIT_LOW_PASS_HZ = 2_200.0

    const val HANDOFF_AT = 0.5f

    /**
     * Per-transition rendering parameters resolved once when a blend starts.
     * With [advanced] off these resolve to the classic constants; with it on
     * and a trusted beat grid, swaps and filter milestones snap to beats/bars.
     */
    internal class Render(
        val style: TransitionStyle = TransitionStyle.EQUAL_POWER,
        val bassSwap: Boolean = false,
        bassSwapFraction: Double = 0.7,
        val filterSweep: Double = 0.0,
        val filterVariant: FilterTransitionVariant = FilterTransitionVariant.SWEEP,
        val vocalOverlap: Double = 0.0,
        val advanced: Boolean = false,
        beats: Double = 0.0,
        lockPhase: Boolean = false,
        echoSeconds: Double = 0.0,
    ) {
        private val grid = if (advanced && beats >= 2.0) beats else 0.0
        val clash = vocalOverlap.coerceIn(0.0, 1.0)

        val echo = grid > 0 && echoSeconds > 0.0
        val echoSecondsF = echoSeconds.toFloat()
        val echoTailMs = (echoTailSeconds(echoSeconds) * 1000).toFloat()

        val phaseLock = advanced && lockPhase
        val swapAt = onBeat(bassSwapFraction.coerceIn(0.05, 0.95))

        val swapWidth = if (grid > 0) SWAP_BEATS / grid else 2 * BASS_SWAP_WIDTH
        val swapFrom = if (grid > 0) swapAt - swapWidth else swapAt - BASS_SWAP_WIDTH
        val entryOpenBy = onBar(
            when (filterVariant) {
                FilterTransitionVariant.SWEEP -> ENTRY_OPEN_BY
                FilterTransitionVariant.BASS_HANDOFF -> 0.38
                FilterTransitionVariant.ECHO_RIDE -> 0.52
            },
        )
        val vocalEntryOpenBy = onBar(entryOpenBy + (VOCAL_SAFE_ENTRY_OPEN_BY - entryOpenBy) * clash)
        val blendEntryOpenBy = onBar(BLEND_ENTRY_OPEN_BY + (BLEND_ENTRY_CLASH_OPEN_BY - BLEND_ENTRY_OPEN_BY) * clash)
        val blendExitFrom = onBar(BLEND_EXIT_FROM + (BLEND_EXIT_CLASH_FROM - BLEND_EXIT_FROM) * clash)
        val filterSwapAt = onBar(
            when (filterVariant) {
                FilterTransitionVariant.SWEEP -> FILTER_BASS_SWAP_AT
                FilterTransitionVariant.BASS_HANDOFF -> 0.43
                FilterTransitionVariant.ECHO_RIDE -> 0.58
            },
        )
        val filterSwapAtF = filterSwapAt.toFloat()

        val echoAt = onBar(FILTER_ECHO_AT)
        val echoFrom = if (grid > 0) echoAt - 1.0 / grid else echoAt
        val echoKill = if (grid > 0) ECHO_KILL_BEATS / grid else 0.0

        val holdFaders = (1.0 - clash).toFloat()
        val swapAtF = swapAt.toFloat()

        val handoffAt = when {
            !advanced -> HANDOFF_AT
            style == TransitionStyle.DJ_BLEND && bassSwap -> swapAtF
            style == TransitionStyle.DJ_FILTER && filterVariant == FilterTransitionVariant.BASS_HANDOFF -> filterSwapAtF
            else -> HANDOFF_AT
        }

        private fun onBeat(fraction: Double): Double =
            if (grid > 0) (round(fraction * grid) / grid).coerceIn(1.0 / grid, 1.0 - 1.0 / grid) else fraction

        private fun onBar(fraction: Double): Double =
            if (grid >= 8.0) {
                (round(fraction * grid / 4.0) * 4.0 / grid).coerceIn(4.0 / grid, 1.0 - 4.0 / grid)
            } else {
                onBeat(fraction)
            }
    }

    /** The outgoing dry level in an echo out: whole until the echo beat, gone a fraction of a beat after. */
    fun echoDry(render: Render, progress: Float): Float =
        (1.0 - ((progress - render.echoAt) / render.echoKill).coerceIn(0.0, 1.0)).toFloat()

    /** Outgoing loudness (including uncapped echo repeats) used to compute headroom trim. */
    fun outgoingLevel(render: Render, progress: Float, wallSpan: Float): Float {
        if (!render.echo) return mixFall(render, progress)
        val sinceEcho = (progress - render.echoAt.toFloat()) * wallSpan
        val repeats = if (sinceEcho > 0f) sinceEcho / (render.echoSecondsF * 1000f) else 0f
        val wet = if (sinceEcho > 0f) ECHO_LEVEL * ECHO_DECAY.pow(repeats) else 0f
        return maxOf(echoDry(render, progress), wet)
    }

    /** Where the incoming track's high-pass sits at [progress]. */
    fun entryHighPass(progress: Float, amount: Double, topHz: Double, openBy: Double): Float {
        val remaining = (1.0 - progress / openBy).coerceIn(0.0, 1.0)
        return glide(TransitionFilterProcessor.OFF_HZ.toDouble(), topHz, amount * remaining.pow(ENTRY_SHAPE))
            .toFloat()
    }

    /** Geometric interpolation between two cutoffs: [amount] 0 gives [from], 1 gives [to]. */
    fun glide(from: Double, to: Double, amount: Double): Double =
        from * (to / from).pow(amount.coerceIn(0.0, 1.0))

    /** The outgoing track's low-pass through a beat-matched blend. */
    fun blendExitLowPass(render: Render, progress: Float, clash: Double): Float {
        val from = render.blendExitFrom
        val amount = ((progress - from) / (1.0 - from)).coerceIn(0.0, 1.0)
        val floor = glide(BLEND_EXIT_LOW_PASS_HZ, BLEND_EXIT_CLASH_LOW_PASS_HZ, clash)
        return glide(TransitionFilterProcessor.OPEN_HZ.toDouble(), floor, amount).toFloat()
    }

    /** [amount] 0 leaves the low end alone; 1 lifts it out entirely. */
    fun bassCutoff(amount: Double): Float =
        glide(TransitionFilterProcessor.OFF_HZ.toDouble(), BASS_SWAP_HZ, amount).toFloat()

    /** Equal-power pair: [riseGain]² + [fallGain]² = 1, so the blend never dips. */
    fun riseGain(progress: Float): Float =
        sin(progress.coerceIn(0f, 1f) * PI.toFloat() / 2f)

    fun fallGain(progress: Float): Float =
        cos(progress.coerceIn(0f, 1f) * PI.toFloat() / 2f)

    /** Incoming fader curve for [render] at [progress]. */
    fun mixRise(render: Render, progress: Float): Float {
        if (!render.advanced) return riseGain(progress)
        val styled = when (render.style) {
            TransitionStyle.DJ_BLEND ->
                if (render.bassSwap) held(render, riseGain(progress), riseGain(progress / render.swapAtF)) else riseGain(progress)
            TransitionStyle.DJ_FILTER -> when (render.filterVariant) {
                FilterTransitionVariant.BASS_HANDOFF -> riseGain(progress / render.filterSwapAtF)
                FilterTransitionVariant.ECHO_RIDE -> riseGain(progress.pow(ECHO_RIDE_RISE_SHAPE))
                FilterTransitionVariant.SWEEP -> riseGain(progress.pow(FILTER_RISE_SHAPE))
            }
            else -> riseGain(progress)
        }
        val vocalSafe = riseGain(progress.pow(VOCAL_SAFE_RISE_SHAPE))
        return styled + (vocalSafe - styled) * render.clash.toFloat()
    }

    /** Outgoing fader curve, [mixRise]'s partner. */
    fun mixFall(render: Render, progress: Float): Float {
        if (!render.advanced) return fallGain(progress)
        if (render.echo) return 1f
        val styled = when (render.style) {
            TransitionStyle.DJ_BLEND -> {
                if (!render.bassSwap) {
                    fallGain(progress)
                } else {
                    val swap = render.swapAtF
                    held(render, fallGain(progress), if (progress <= swap) 1f else fallGain((progress - swap) / (1f - swap)))
                }
            }
            TransitionStyle.DJ_FILTER -> when (render.filterVariant) {
                FilterTransitionVariant.BASS_HANDOFF -> {
                    val swap = render.filterSwapAtF
                    if (progress <= swap) 1f else fallGain((progress - swap) / (1f - swap))
                }
                FilterTransitionVariant.ECHO_RIDE -> fallGain(progress.pow(ECHO_RIDE_FALL_SHAPE))
                FilterTransitionVariant.SWEEP -> fallGain(progress.pow(FILTER_FALL_SHAPE))
            }
            else -> fallGain(progress)
        }
        val vocalSafe = fallGain(progress.pow(VOCAL_SAFE_FALL_SHAPE))
        return styled + (vocalSafe - styled) * render.clash.toFloat()
    }

    /** [dj] as far as [Render.holdFaders] allows, the rest of the way back toward [plain]. */
    fun held(render: Render, plain: Float, dj: Float): Float = plain + (dj - plain) * render.holdFaders

    /** Beats a tempo change of [rate] takes at [TEMPO_STEP_PER_BEAT]; 0 for none. */
    fun rampStepsFor(rate: Double): Int {
        val stretch = abs(rate - 1.0)
        return if (stretch < EASE_DONE) 0 else ceil(stretch / TEMPO_STEP_PER_BEAT).toInt()
    }

    /** Shared headroom trim so overlapping tracks never sum past full scale. */
    fun headroomFor(incomingGain: Float, outgoingGain: Float): Float {
        val sum = incomingGain + outgoingGain
        return if (sum <= 1f) 1f else 1f / sqrt(sum)
    }

    /** The runtime the queue row carried via `d=`, in milliseconds, or 0 when absent. */
    fun queuedDurationMs(item: MediaItem): Long {
        val uri = item.localConfiguration?.uri ?: return 0L
        val seconds = runCatching { uri.getQueryParameter("d") }.getOrNull()?.toLongOrNull() ?: return 0L
        return if (seconds > 0) seconds * 1000L else 0L
    }

    fun MediaItem.toTransitionInfo(durationMs: Long) = TransitionTrackInfo(
        id = mediaId,
        durationMs = durationMs,
        title = mediaMetadata.title?.toString().orEmpty(),
        artist = mediaMetadata.artist?.toString().orEmpty(),
    )
}
