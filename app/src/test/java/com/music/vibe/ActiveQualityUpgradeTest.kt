package com.music.vibe

import android.net.Uri
import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.Song
import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.sources.SourceRegistry
import com.music.vibe.data.sources.SourceResolver
import com.music.vibe.data.sources.SourceStream
import com.music.vibe.data.sources.StreamFormat
import com.music.vibe.data.sources.StreamRequest
import com.music.vibe.data.sources.TrackMatcher
import com.music.vibe.playback.ActiveQualityUpgrade
import com.music.vibe.playback.QualityUpgrade
import com.music.vibe.playback.QueueSource
import com.music.vibe.playback.QueueTimeline
import com.music.vibe.playback.toMediaItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActiveQualityUpgradeTest {

    private val opus64 = StreamFormat(codec = "opus", kbps = 64)
    private val opus160 = StreamFormat(codec = "opus", kbps = 160)
    private val aac128 = StreamFormat(codec = "aac", kbps = 128)
    private val mp3192 = StreamFormat(codec = "mp3", kbps = 192)
    private val aac320 = StreamFormat(codec = "aac", kbps = 320)
    private val flac = StreamFormat(codec = "flac", kbps = 950, sampleRateHz = 44100, bitDepth = 16)
    private val atmos = StreamFormat(codec = "eac3-joc", kbps = 768)

    @After
    fun tearDown() {
        QualityUpgrade.forgetLastSession()
    }

    @Test
    fun isHigherQualityConfigured_detectsUpwardAndAtmosTransitionsOnly() {
        assertTrue(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.LOW, prevAtmos = false,
                AudioQuality.MEDIUM, newAtmos = false,
            ),
        )
        assertTrue(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.MEDIUM, prevAtmos = false,
                AudioQuality.HIGH, newAtmos = false,
            ),
        )
        assertTrue(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.HIGH, prevAtmos = false,
                AudioQuality.LOSSLESS, newAtmos = false,
            ),
        )
        assertTrue(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.LOSSLESS, prevAtmos = false,
                AudioQuality.LOSSLESS, newAtmos = true,
            ),
        )

        // Atmos toggle outside LOSSLESS does not trigger mid-playback upgrade
        assertFalse(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.HIGH, prevAtmos = false,
                AudioQuality.HIGH, newAtmos = true,
            ),
        )
        // Unchanged or downward transitions do not trigger
        assertFalse(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.HIGH, prevAtmos = false,
                AudioQuality.HIGH, newAtmos = false,
            ),
        )
        assertFalse(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.LOSSLESS, prevAtmos = false,
                AudioQuality.HIGH, newAtmos = false,
            ),
        )
        assertFalse(
            ActiveQualityUpgrade.isHigherQualityConfigured(
                AudioQuality.LOSSLESS, prevAtmos = true,
                AudioQuality.LOSSLESS, newAtmos = false,
            ),
        )
    }

    @Test
    fun isAlreadySatisfied_respectsTierAndAtmosTarget() {
        assertFalse(ActiveQualityUpgrade.isAlreadySatisfied(null, AudioQuality.MEDIUM, requiredAtmos = false))

        assertTrue(ActiveQualityUpgrade.isAlreadySatisfied(atmos, AudioQuality.LOSSLESS, requiredAtmos = true))
        assertTrue(ActiveQualityUpgrade.isAlreadySatisfied(flac, AudioQuality.LOSSLESS, requiredAtmos = false))
        assertFalse(ActiveQualityUpgrade.isAlreadySatisfied(flac, AudioQuality.LOSSLESS, requiredAtmos = true))

        assertTrue(ActiveQualityUpgrade.isAlreadySatisfied(aac320, AudioQuality.HIGH, requiredAtmos = false))
        assertFalse(ActiveQualityUpgrade.isAlreadySatisfied(aac320, AudioQuality.LOSSLESS, requiredAtmos = false))

        assertTrue(ActiveQualityUpgrade.isAlreadySatisfied(opus160, AudioQuality.MEDIUM, requiredAtmos = false))
        assertFalse(ActiveQualityUpgrade.isAlreadySatisfied(opus160, AudioQuality.HIGH, requiredAtmos = false))

        assertFalse(ActiveQualityUpgrade.isAlreadySatisfied(opus64, AudioQuality.MEDIUM, requiredAtmos = false))
        assertTrue(ActiveQualityUpgrade.isAlreadySatisfied(opus64, AudioQuality.LOW, requiredAtmos = false))
    }

    @Test
    fun isBetterCandidate_preventsPointlessAndDownwardSwaps() {
        assertTrue(ActiveQualityUpgrade.isBetterCandidate(flac, opus160))
        assertTrue(ActiveQualityUpgrade.isBetterCandidate(flac, aac320))
        assertTrue(ActiveQualityUpgrade.isBetterCandidate(atmos, flac))
        assertTrue(ActiveQualityUpgrade.isBetterCandidate(aac320, opus160))

        // Lossless must never swap for another lossless copy; Atmos never swaps for Atmos or stereo.
        assertFalse(ActiveQualityUpgrade.isBetterCandidate(flac, flac))
        assertFalse(ActiveQualityUpgrade.isBetterCandidate(atmos, atmos))
        assertFalse(ActiveQualityUpgrade.isBetterCandidate(flac, atmos))
        assertFalse(ActiveQualityUpgrade.isBetterCandidate(aac320, flac))

        // Marginal or identical lossy bitrates are rejected.
        assertFalse(ActiveQualityUpgrade.isBetterCandidate(mp3192, opus160))
        assertFalse(ActiveQualityUpgrade.isBetterCandidate(aac320, aac320))
    }

    @Test
    fun isYouTubeBitrateUpgrade_upgradesLowBitrateOnly() {
        assertTrue(ActiveQualityUpgrade.isYouTubeBitrateUpgrade(160, opus64, AudioQuality.LOW))
        assertTrue(ActiveQualityUpgrade.isYouTubeBitrateUpgrade(128, StreamFormat("opus", 54), AudioQuality.LOW))
        assertTrue(ActiveQualityUpgrade.isYouTubeBitrateUpgrade(160, playing = null, previousTier = AudioQuality.LOW))

        assertFalse(ActiveQualityUpgrade.isYouTubeBitrateUpgrade(160, aac128, AudioQuality.MEDIUM))
        assertFalse(ActiveQualityUpgrade.isYouTubeBitrateUpgrade(96, opus64, AudioQuality.LOW))
        assertFalse(ActiveQualityUpgrade.isYouTubeBitrateUpgrade(160, playing = null, previousTier = AudioQuality.MEDIUM))
        assertFalse(ActiveQualityUpgrade.isYouTubeBitrateUpgrade(256, flac, AudioQuality.HIGH))
    }

    @Test
    fun forcedStream_supportsSourceUrisAndMultipleUpgradeGenerations() {
        val mediaKey = SourceRegistry.trackKey("addon_1", "trk_99")
        val hifiStream = SourceStream(
            url = "https://cdn.example.com/high.m4a",
            format = aac320,
            sourceConfigId = "addon_1",
        )
        val losslessStream = SourceStream(
            url = "https://cdn.example.com/lossless.flac",
            format = flac,
            sourceConfigId = "addon_1",
        )

        val uriGen1 = Uri.parse(QualityUpgrade.upgradedUri("vibemusic://source?s=addon_1&t=trk_99"))
        QualityUpgrade.force(mediaKey, hifiStream, tag = QualityUpgrade.cacheTag(uriGen1))
        assertEquals(hifiStream.url, QualityUpgrade.forcedStream(uriGen1)?.url)

        val uriGen2 = Uri.parse(QualityUpgrade.upgradedUri(uriGen1.toString()))
        QualityUpgrade.force(mediaKey, losslessStream, tag = QualityUpgrade.cacheTag(uriGen2))
        assertEquals(hifiStream.url, QualityUpgrade.forcedStream(uriGen1)?.url)
        assertEquals(losslessStream.url, QualityUpgrade.forcedStream(uriGen2)?.url)

        // Failed gen-2 audition cleans gen-2 without breaking active gen-1 playback.
        QualityUpgrade.unforceTag(mediaKey, QualityUpgrade.cacheTag(uriGen2))
        QualityUpgrade.force(mediaKey, hifiStream, tag = QualityUpgrade.cacheTag(uriGen1))
        assertEquals(hifiStream.url, QualityUpgrade.forcedStream(uriGen1)?.url)

        QualityUpgrade.forget(mediaKey)
        assertNull(QualityUpgrade.forcedStream(uriGen1))
    }

    @Test
    fun podcasts_areExcludedFromQualityUpgradesAndCrossSourceSubstitution() = runBlocking {
        val ytPodcast = Song(
            videoId = "podYt123456",
            title = "Top 5 Female Actors",
            artist = "The Top 5 Podcast",
            thumbnailUrl = null,
            durationText = "1:53:01",
            fromAutoplay = false,
            playbackSourceType = PlaybackSourceType.PODCASTS,
        )
        val rssPodcast = Song(
            videoId = "https://feeds.example.com/episodes/ep42.mp3",
            title = "Episode 42",
            artist = "Daily Tech Show",
            thumbnailUrl = null,
            durationText = "45:00",
            publishedDate = "Dec 10",
            fromAutoplay = false,
        )
        val normalSong = Song(
            videoId = "songYt12345",
            title = "Midnight City",
            artist = "M83",
            thumbnailUrl = null,
            durationText = "4:03",
            fromAutoplay = false,
        )

        val ytPodcastTarget = TrackMatcher.targetOf(ytPodcast)
        assertTrue(ytPodcastTarget.isPodcast)
        assertTrue(TrackMatcher.targetOf(rssPodcast).isPodcast)
        assertFalse(TrackMatcher.targetOf(normalSong).isPodcast)

        // Watch URI carries &p=1 for YouTube Music podcasts and SourceResolver.targetIn reads it back.
        val podcastUri = ytPodcast.toMediaItem().localConfiguration?.uri
        assertEquals("1", podcastUri?.getQueryParameter("p"))
        assertTrue(SourceResolver.targetIn(podcastUri!!).isPodcast)

        val normalUri = normalSong.toMediaItem().localConfiguration?.uri
        assertNull(normalUri?.getQueryParameter("p"))
        assertFalse(SourceResolver.targetIn(normalUri!!).isPodcast)

        // QualityUpgrade refuses podcasts even when explicitly asked by hand or with an in-flight lookup.
        QualityUpgrade.askByHand(ytPodcast.videoId)
        assertFalse(QualityUpgrade.couldStillUpgrade(ytPodcast.videoId, podcastUri))

        val inFlight = CompletableDeferred<SourceStream?>()
        assertFalse(
            QualityUpgrade.settledForLess(
                mediaId = ytPodcast.videoId,
                target = ytPodcastTarget,
                inFlight = inFlight,
                playing = opus160,
            ),
        )
        assertTrue(inFlight.isCancelled)
        assertFalse(QualityUpgrade.isPending(ytPodcast.videoId))

        // SourceResolver immediately short-circuits all upgrade/substitution/download lookups for podcasts.
        assertNull(SourceResolver.substituteForYouTube(ytPodcastTarget))
        assertNull(SourceResolver.fallbackForBlockedYouTube(ytPodcastTarget))
        assertNull(SourceResolver.preloadForQuality(ytPodcastTarget, AudioQuality.LOSSLESS))
        assertNull(SourceResolver.prefetchSubstitute(ytPodcastTarget))
        assertNull(SourceResolver.upgradeFor(ytPodcastTarget, playing = opus160))
        assertNull(SourceResolver.forDownload(ytPodcastTarget, StreamRequest.Lossless))

        // QueueTimeline preserves PODCASTS type even when queued from a generic browse or history surface.
        val queued = QueueTimeline.buildContextQueue(
            currentTimeline = emptyList(),
            currentIndex = -1,
            newContextSongs = listOf(ytPodcast),
            selectedIndex = 0,
            contextSource = QueueSource("History", PlaybackSourceType.HISTORY),
        )
        assertEquals(PlaybackSourceType.PODCASTS, queued.timeline.first().playbackSourceType)
    }
}
