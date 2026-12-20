package com.music.vibe.playback

import android.os.SystemClock
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.sources.DeviceCodecs
import com.music.vibe.data.sources.SourceStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Which copy of a track is being served, remembered for as long as the track
 * is being served from it.
 *
 * ExoPlayer opens a source many times over one play: the initial read, a seek
 * past the buffer, a resume, and — the one that matters here — the
 * continuation fetch when playback reaches the end of what the cache holds.
 * Every one of those goes back through the resolving data source, and until
 * this existed, every one of them was free to come back with a *different*
 * answer.
 *
 * Also stores quality-tier metadata ([PinnedChoice]) so preloaded queue items
 * can start at the user's chosen quality from 0:00 without redundant post-start
 * checks, while cleanly invalidating stale upcoming pins when Settings or
 * network meteredness changes.
 */
object StreamChoice {

    data class PinnedChoice(
        val stream: SourceStream,
        val at: Long,
        val substituted: Boolean,
        val resolvedTier: AudioQuality,
        val dolbyAtmos: Boolean,
        val fullCheckCompleted: Boolean,
        val manifestMime: String? = null,
    ) {
        fun satisfies(requiredTier: AudioQuality, requiredAtmos: Boolean): Boolean {
            if (resolvedTier < requiredTier) return false
            if (requiredTier == AudioQuality.LOSSLESS && dolbyAtmos != requiredAtmos) return false
            return true
        }

        fun matchesExact(requiredTier: AudioQuality, requiredAtmos: Boolean): Boolean {
            if (resolvedTier != requiredTier) return false
            if (requiredTier == AudioQuality.LOSSLESS && dolbyAtmos != requiredAtmos) return false
            return true
        }
    }

    private val chosen = ConcurrentHashMap<String, PinnedChoice>()

    /**
     * Full pinned record for [videoId], or null if absent or expired.
     */
    fun entryOf(videoId: String): PinnedChoice? {
        val choice = chosen[videoId] ?: return null
        if (SystemClock.elapsedRealtime() - choice.at > TTL_MS) {
            chosen.remove(videoId, choice)
            return null
        }
        return choice
    }

    /**
     * Returns the pinned choice for [videoId] only if it satisfies [requiredTier]
     * and [requiredAtmos]. Expired entries are pruned automatically.
     */
    fun matching(
        videoId: String,
        requiredTier: AudioQuality = AppSettings.effectiveAudioQuality,
        requiredAtmos: Boolean = DeviceCodecs.playsDolbyAtmos && AppSettings.dolbyAtmos.value,
    ): PinnedChoice? = entryOf(videoId)?.takeIf { it.satisfies(requiredTier, requiredAtmos) }

    /**
     * The stream already serving [videoId], or null if this is the first read
     * for it — or the last one was long enough ago that its URL is no longer
     * worth trusting.
     */
    fun of(videoId: String): SourceStream? = entryOf(videoId)?.stream

    /**
     * Records [stream] as the one copy of [videoId] this play is reading, along
     * with the quality tier it was resolved for, whether a full chosen-quality
     * lookup already completed, and any manifest MIME type.
     */
    fun remember(
        videoId: String,
        stream: SourceStream,
        substituted: Boolean,
        resolvedTier: AudioQuality = AppSettings.effectiveAudioQuality,
        dolbyAtmos: Boolean = DeviceCodecs.playsDolbyAtmos && AppSettings.dolbyAtmos.value,
        fullCheckCompleted: Boolean = false,
        manifestMime: String? = StreamContainer.manifestMimeOf(stream.url),
    ) {
        if (chosen.size >= MAX_REMEMBERED) {
            val now = SystemClock.elapsedRealtime()
            chosen.entries.removeIf { now - it.value.at > TTL_MS }
            if (chosen.size >= MAX_REMEMBERED) {
                chosen.minByOrNull { it.value.at }?.let { chosen.remove(it.key, it.value) }
            }
        }
        chosen[videoId] = PinnedChoice(
            stream = stream,
            at = SystemClock.elapsedRealtime(),
            substituted = substituted,
            resolvedTier = resolvedTier,
            dolbyAtmos = dolbyAtmos,
            fullCheckCompleted = fullCheckCompleted,
            manifestMime = manifestMime,
        )
    }

    /**
     * Whether the copy currently serving [videoId] came from a source standing
     * in for YouTube.
     */
    fun isSubstitute(videoId: String): Boolean = entryOf(videoId)?.substituted == true

    /**
     * Whether a full chosen-quality check has already completed for [videoId]
     * (either finding the requested quality or confirming fallback).
     */
    fun isFullCheckCompleted(videoId: String): Boolean = entryOf(videoId)?.fullCheckCompleted == true

    /**
     * Releases [videoId] to be resolved afresh.
     */
    fun forget(videoId: String) {
        chosen.remove(videoId)
    }

    /**
     * Clears pins for upcoming (non-playing) tracks whose resolved tier or Atmos
     * setting no longer matches [requiredTier] / [requiredAtmos], leaving any
     * currently active or crossfading IDs in [keepIds] untouched.
     *
     * @return number of stale upcoming pins removed.
     */
    fun clearMismatchedUpcoming(
        keepIds: Set<String>,
        requiredTier: AudioQuality,
        requiredAtmos: Boolean,
    ): Int {
        var cleared = 0
        val iterator = chosen.entries.iterator()
        while (iterator.hasNext()) {
            val (id, choice) = iterator.next()
            if (id in keepIds) continue
            if (!choice.matchesExact(requiredTier, requiredAtmos)) {
                if (chosen.remove(id, choice)) cleared++
            }
        }
        return cleared
    }

    private val refusedSubstitutes = ConcurrentHashMap<String, Long>()

    /**
     * Stops [videoId] being substituted for [REFUSAL_MS], and sends it to
     * YouTube instead. Called from the recovery path; see
     * [PlaybackService.recoverFrom].
     */
    fun refuseSubstitutes(videoId: String) {
        if (refusedSubstitutes.size >= MAX_REMEMBERED) refusedSubstitutes.clear()
        refusedSubstitutes[videoId] = SystemClock.elapsedRealtime()
    }

    /** Whether a substitution has broken [videoId] recently enough to still count. */
    fun substitutesRefused(videoId: String): Boolean {
        val at = refusedSubstitutes[videoId] ?: return false
        if (SystemClock.elapsedRealtime() - at <= REFUSAL_MS) return true
        refusedSubstitutes.remove(videoId)
        return false
    }

    /** Long enough to outlast any one play, far short of any signed URL's life. */
    private const val TTL_MS = 15 * 60 * 1000L

    /**
     * How long a track stays off substitution after one broke it.
     */
    private const val REFUSAL_MS = 10 * 60 * 1000L

    private const val MAX_REMEMBERED = 32
}
