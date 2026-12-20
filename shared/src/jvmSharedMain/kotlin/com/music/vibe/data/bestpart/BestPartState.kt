package com.music.vibe.data.bestpart

/**
 * Snapshot of the currently resolved "Best part" for the active track.
 *
 * [startMs] is stored in the song's **lyrics timeline** so it aligns seamlessly
 * with synced lyrics and adjusts cleanly whenever `lyricsOffsetMs` changes.
 */
data class BestPartCurrent(
    val videoId: String,
    /** Highlight start in the song's lyrics timeline (ms). */
    val startMs: Long,
    /** True when [startMs] was explicitly saved by the listener. */
    val isMine: Boolean,
    /** Playback position (ms) when this highlight first became known for the current play. */
    val knownAtMs: Long = 0L,
    /** True when an automatic highlight (heatmap or chorus) exists to reset back to. */
    val hasAutomatic: Boolean = !isMine,
)
