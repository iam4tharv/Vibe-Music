package com.music.vibe

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.music.vibe.auth.AuthStore
import com.music.vibe.auth.EncryptedPrefs
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.sources.SourceStream
import com.music.vibe.data.sources.StreamFormat
import com.music.vibe.playback.AudioCache
import com.music.vibe.playback.StreamChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioCacheTierTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EncryptedPrefs.resetForTest()
        AppSettings.init(context, AuthStore(context))
        AudioCache.setActivePlaybackIds(emptySet())
    }

    @After
    fun tearDown() {
        AudioCache.setActivePlaybackIds(emptySet())
        StreamChoice.forget("vid_active")
        StreamChoice.forget("vid_upcoming")
        EncryptedPrefs.resetForTest()
    }

    @Test
    fun tierSuffixAndKey_partitionAllQualitiesAndAtmos() {
        assertEquals("low", AudioCache.tierSuffix(AudioQuality.LOW, atmosEnabled = false))
        assertEquals("med", AudioCache.tierSuffix(AudioQuality.MEDIUM, atmosEnabled = false))
        assertEquals("high", AudioCache.tierSuffix(AudioQuality.HIGH, atmosEnabled = true))
        assertEquals("lossless", AudioCache.tierSuffix(AudioQuality.LOSSLESS, atmosEnabled = true))
        assertEquals("lossless-noatmos", AudioCache.tierSuffix(AudioQuality.LOSSLESS, atmosEnabled = false))

        assertEquals("abc#high", AudioCache.tierKey("abc", AudioQuality.HIGH, atmosEnabled = false))
        assertEquals("abc#lossless", AudioCache.tierKey("abc", AudioQuality.LOSSLESS, atmosEnabled = true))
        assertEquals("abc#lossless-noatmos", AudioCache.tierKey("abc", AudioQuality.LOSSLESS, atmosEnabled = false))
    }

    @Test
    fun candidateKeysAtOrAbove_enforcesDownwardReuseAndBypassesLowerOrLegacy() {
        // LOSSLESS + Atmos ON: strictly Atmos lossless (+ hifi if recorded LOSSLESS), never non-Atmos or lower or legacy.
        val losslessAtmos = AudioCache.candidateKeysAtOrAbove(
            baseKey = "track1",
            requiredTier = AudioQuality.LOSSLESS,
            atmosEnabled = true,
            hifiRecordedTier = AudioQuality.LOSSLESS,
        )
        assertEquals(listOf("track1#lossless", "track1#hifi"), losslessAtmos)

        // LOSSLESS + Atmos OFF: strictly lossless-noatmos, never Atmos lossless or hifi or legacy.
        val losslessNoAtmos = AudioCache.candidateKeysAtOrAbove(
            baseKey = "track1",
            requiredTier = AudioQuality.LOSSLESS,
            atmosEnabled = false,
            hifiRecordedTier = AudioQuality.LOSSLESS,
        )
        assertEquals(listOf("track1#lossless-noatmos"), losslessNoAtmos)

        // HIGH + Atmos ON: reuses lossless & lossless-noatmos & high downward; bypasses med, low, and legacy untagged.
        val highCandidates = AudioCache.candidateKeysAtOrAbove(
            baseKey = "track1",
            requiredTier = AudioQuality.HIGH,
            atmosEnabled = true,
            hifiRecordedTier = null,
        )
        assertEquals(
            listOf("track1#lossless", "track1#lossless-noatmos", "track1#high"),
            highCandidates,
        )
        assertFalse(highCandidates.contains("track1#med"))
        assertFalse(highCandidates.contains("track1#low"))
        assertFalse(highCandidates.contains("track1"))

        // LOW: allows higher tiers downward AND legacy untagged baseKey as last fallback.
        val lowCandidates = AudioCache.candidateKeysAtOrAbove(
            baseKey = "track1",
            requiredTier = AudioQuality.LOW,
            atmosEnabled = false,
        )
        assertEquals(
            listOf("track1#lossless-noatmos", "track1#high", "track1#med", "track1#low", "track1"),
            lowCandidates,
        )
    }

    @Test
    fun cacheKeyOf_anchorsActiveTrackPin_andUpdatesStaleUpcomingTrack() {
        val stream = SourceStream(
            url = "https://example.com/a.m4a",
            format = StreamFormat(codec = "aac", kbps = 256),
            durationSec = 180,
            sourceConfigId = "yt",
        )

        AppSettings.setAudioQualityWifi(AudioQuality.LOSSLESS)
        AppSettings.setAudioQualityCellular(AudioQuality.LOSSLESS)
        AppSettings.setDolbyAtmos(false)

        // Active track was pinned at HIGH before user changed quality to LOSSLESS -> stays anchored to #high.
        StreamChoice.remember(
            videoId = "vid_active",
            stream = stream,
            substituted = false,
            resolvedTier = AudioQuality.HIGH,
            dolbyAtmos = false,
            fullCheckCompleted = true,
        )
        AudioCache.setActivePlaybackIds(setOf("vid_active"))
        assertEquals(
            "vid_active#high",
            AudioCache.cacheKeyOf(Uri.parse("vibemusic://watch?v=vid_active")),
        )

        // Upcoming non-active track pinned at MEDIUM when setting is LOSSLESS -> moves to lossless-noatmos key.
        StreamChoice.remember(
            videoId = "vid_upcoming",
            stream = stream,
            substituted = false,
            resolvedTier = AudioQuality.MEDIUM,
            dolbyAtmos = false,
            fullCheckCompleted = true,
        )
        assertEquals(
            "vid_upcoming#lossless-noatmos",
            AudioCache.cacheKeyOf(Uri.parse("vibemusic://watch?v=vid_upcoming")),
        )

        // Explicit manual upgrade rendition tag bypasses tier partitioning into its own #hifi bucket.
        assertEquals(
            "vid_upcoming#hifi",
            AudioCache.cacheKeyOf(Uri.parse("vibemusic://watch?v=vid_upcoming&q=hifi")),
        )

        // Automix Opus analysis stays isolated on plain videoId key.
        assertEquals(
            "vid_upcoming",
            AudioCache.cacheKeyOf(Uri.parse("vibemusic://watch?v=vid_upcoming&automix_opus=1")),
        )
        assertTrue(AudioCache.tierKey("vid_upcoming", AudioQuality.LOSSLESS, false).endsWith("#lossless-noatmos"))
    }
}
