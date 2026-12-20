package com.music.vibe.playback

import com.music.vibe.data.NerdStats
import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.sources.SourceResolver
import com.music.vibe.data.sources.StreamFormat

/**
 * Pure policy helpers for automatically upgrading the active track when the
 * user raises audio quality settings or enables Dolby Atmos mid-playback.
 */
object ActiveQualityUpgrade {

    /**
     * Returns true when changing from ([prevQuality], [prevAtmos]) to
     * ([newQuality], [newAtmos]) increases the configured quality target.
     */
    fun isHigherQualityConfigured(
        prevQuality: AudioQuality,
        prevAtmos: Boolean,
        newQuality: AudioQuality,
        newAtmos: Boolean,
    ): Boolean {
        if (newQuality > prevQuality) return true
        return newQuality == prevQuality &&
            newQuality == AudioQuality.LOSSLESS &&
            !prevAtmos &&
            newAtmos
    }

    /**
     * Returns true when [playing] already meets ([requiredTier], [requiredAtmos])
     * and no mid-song upgrade check is needed.
     */
    fun isAlreadySatisfied(
        playing: StreamFormat?,
        requiredTier: AudioQuality,
        requiredAtmos: Boolean,
    ): Boolean {
        if (playing == null) return false
        if (playing.isDolbyAtmos) return true
        return when (requiredTier) {
            AudioQuality.LOW -> true
            AudioQuality.MEDIUM -> playing.isLossless == true || (playing.kbps ?: 0) > NerdStats.LOW_QUALITY_MAX_KBPS
            AudioQuality.HIGH -> playing.isLossless == true || (playing.kbps ?: 0) >= NerdStats.HI_QUALITY_KBPS
            AudioQuality.LOSSLESS -> playing.isLossless == true && !requiredAtmos
        }
    }

    /**
     * Returns true when [candidate] is genuinely higher quality than [playing]
     * and worth a brief mid-song swap.
     */
    fun isBetterCandidate(
        candidate: StreamFormat,
        playing: StreamFormat?,
    ): Boolean {
        if (playing?.isDolbyAtmos == true) return false
        if (playing?.isLossless == true) return candidate.isDolbyAtmos
        if (candidate.isDolbyAtmos || candidate.isLossless == true) return true
        val candidateKbps = candidate.kbps ?: return false
        if (playing?.kbps == null) return candidateKbps >= NerdStats.HI_QUALITY_KBPS
        return SourceResolver.worthSwapping(candidate, playing)
    }

    /**
     * Returns true when a newly resolved YouTube stream at [candidateKbps]
     * meaningfully improves upon a low-bitrate stream currently playing.
     */
    fun isYouTubeBitrateUpgrade(
        candidateKbps: Int,
        playing: StreamFormat?,
        previousTier: AudioQuality? = null,
    ): Boolean {
        if (candidateKbps < YOUTUBE_UPGRADE_MIN_KBPS) return false
        if (playing?.isDolbyAtmos == true || playing?.isLossless == true) return false
        val currentKbps = playing?.kbps
        return if (currentKbps != null) {
            currentKbps <= NerdStats.LOW_QUALITY_MAX_KBPS &&
                candidateKbps - currentKbps >= YOUTUBE_UPGRADE_MIN_GAIN_KBPS
        } else {
            previousTier == AudioQuality.LOW
        }
    }

    private const val YOUTUBE_UPGRADE_MIN_KBPS = 110
    private const val YOUTUBE_UPGRADE_MIN_GAIN_KBPS = 48
}
