package com.music.vibe.data.bestpart

/**
 * Pure visibility window rules for the floating "Best part" chip in Now Playing.
 *
 * The chip shows during the opening 30 seconds of a track, extends up to 15 seconds
 * after late discovery (hard-capped at 45 seconds), and hides automatically once
 * playback comes within 3 seconds of the best part itself.
 */
object BestPartButton {
    /** Base opening visibility window from track start. */
    const val FIRST_MS = 30_000L

    /** Grace window after late discovery so a slow fetch still gives the listener time to tap. */
    const val AFTER_KNOWN_MS = 15_000L

    /** Hard ceiling past which the opening chip never lingers. */
    const val LATEST_MS = 45_000L

    /** Minimum remaining lead-time before [startMs] required to show the jump chip. */
    const val AHEAD_MS = 3_000L

    /**
     * Returns true when the floating chip should be shown at audio position [atMs]
     * for a best part located at audio position [startMs], discovered at [knownAtMs].
     */
    fun shows(
        atMs: Long,
        startMs: Long,
        knownAtMs: Long = 0L,
    ): Boolean {
        if (atMs < 0L || startMs <= 0L) return false
        if (startMs - atMs < AHEAD_MS) return false
        val safeKnown = knownAtMs.coerceAtLeast(0L)
        val deadline = maxOf(FIRST_MS, safeKnown + AFTER_KNOWN_MS).coerceAtMost(LATEST_MS)
        return atMs < deadline
    }

    /**
     * Maps playback position to a small discrete phase (`0`, `1`, or `2`) so
     * Compose `derivedStateOf` only invalidates at actual visibility boundaries
     * rather than on every playhead tick.
     *
     * - `0`: hidden (no highlight, past opening window, or already within [AHEAD_MS] of target)
     * - `1`: visible in the base opening window (`atMs < FIRST_MS`)
     * - `2`: visible in the late-discovery extension window (`FIRST_MS <= atMs < deadline`)
     */
    fun phase(
        atMs: Long,
        startMs: Long?,
        knownAtMs: Long = 0L,
    ): Int {
        if (startMs == null || !shows(atMs, startMs, knownAtMs)) return 0
        return if (atMs < FIRST_MS) 1 else 2
    }
}
