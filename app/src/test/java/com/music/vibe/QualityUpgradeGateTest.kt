package com.music.vibe

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.music.vibe.auth.AuthStore
import com.music.vibe.auth.EncryptedPrefs
import com.music.vibe.data.NerdStats
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.sources.SourceConfig
import com.music.vibe.data.sources.SourceKind
import com.music.vibe.data.sources.SourceRegistry
import com.music.vibe.data.sources.SourceStream
import com.music.vibe.data.sources.StreamFormat
import com.music.vibe.data.sources.TrackMatcher
import com.music.vibe.playback.QualityUpgrade
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QualityUpgradeGateTest {

    private lateinit var context: Context

    private val sampleTarget = TrackMatcher.Target(
        title = "Midnight City",
        artist = "M83",
        durationSec = 243,
        album = "Hurry Up, We're Dreaming",
        isVideo = false,
    )

    private val opus160 = StreamFormat(codec = "opus", kbps = 160)
    private val flacLossless = StreamFormat(codec = "flac", kbps = 960, sampleRateHz = 44100, bitDepth = 16)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EncryptedPrefs.resetForTest()
        AppSettings.init(context, AuthStore(context))
        AppSettings.setAudioQualityWifi(AudioQuality.LOSSLESS)
        AppSettings.setAudioQualityCellular(AudioQuality.LOSSLESS)
        AppSettings.setDolbyAtmos(false)
        SourceRegistry.init(context)
        QualityUpgrade.forgetLastSession()
    }

    @After
    fun tearDown() {
        QualityUpgrade.forgetLastSession()
        EncryptedPrefs.resetForTest()
    }

    private fun enableDummyModuleSource() {
        val existing = SourceRegistry.config("test_flac_mod")
        if (existing == null) {
            SourceRegistry.add(
                SourceConfig(
                    id = "test_flac_mod",
                    kind = SourceKind.ADDON,
                    label = "Test FLAC",
                    baseUrl = "https://example.invalid/addon",
                    enabled = true,
                ),
            )
        }
    }

    @Test
    fun automaticMultiPassFollowUps_areAlwaysDisabled() {
        assertFalse(QualityUpgrade.needsLosslessFollowUp(StreamFormat(codec = "mp3", kbps = 320)))
        assertFalse(QualityUpgrade.needsLosslessFollowUp(flacLossless))
        assertFalse(QualityUpgrade.needsLosslessFollowUp(StreamFormat(codec = "eac3-joc", kbps = 768)))
        assertFalse(QualityUpgrade.continueAfterLossySwap("vid_follow"))
    }

    @Test
    fun settledForLess_requiresActiveInFlightDeferred_andCancelsInvalidTargets() {
        enableDummyModuleSource()

        // No in-flight cold-start lookup -> rejected immediately (no background retries).
        assertFalse(
            QualityUpgrade.settledForLess(
                mediaId = "vid_no_inflight",
                target = sampleTarget,
                inFlight = null,
                playing = opus160,
            ),
        )
        assertFalse(QualityUpgrade.isPending("vid_no_inflight"))

        // Video target -> rejected and cancels in-flight Deferred.
        val videoDeferred = CompletableDeferred<SourceStream?>()
        assertFalse(
            QualityUpgrade.settledForLess(
                mediaId = "vid_music_video",
                target = sampleTarget.copy(isVideo = true),
                inFlight = videoDeferred,
                playing = opus160,
            ),
        )
        assertTrue(videoDeferred.isCancelled)
        assertFalse(QualityUpgrade.isPending("vid_music_video"))

        // Valid cold-start fallback with active in-flight Deferred -> accepted & lights racingLossless.
        val validDeferred = CompletableDeferred<SourceStream?>()
        assertTrue(
            QualityUpgrade.settledForLess(
                mediaId = "vid_cold",
                target = sampleTarget,
                inFlight = validDeferred,
                playing = opus160,
            ),
        )
        assertTrue(QualityUpgrade.isPending("vid_cold"))
        assertTrue("vid_cold" in NerdStats.racingLossless.value)
        QualityUpgrade.forget("vid_cold")
        assertTrue(validDeferred.isCancelled)
        assertFalse("vid_cold" in NerdStats.racingLossless.value)
    }

    @Test
    fun couldStillUpgrade_isBlockedAutomatically_andEnabledOnlyAfterAskByHand() {
        enableDummyModuleSource()
        val uri = Uri.parse("vibemusic://watch?v=vid_manual")

        // Automatic path must never re-adopt cached tracks.
        assertFalse(QualityUpgrade.isManual("vid_manual"))
        assertFalse(QualityUpgrade.couldStillUpgrade("vid_manual", uri))

        // Explicit user tap on "Upgrade quality" unlocks couldStillUpgrade.
        QualityUpgrade.askByHand("vid_manual")
        assertTrue(QualityUpgrade.isManual("vid_manual"))
        assertTrue(QualityUpgrade.couldStillUpgrade("vid_manual", uri))

        // Moving off the track clears manual exemption.
        QualityUpgrade.forget("vid_manual")
        assertFalse(QualityUpgrade.isManual("vid_manual"))
        assertFalse(QualityUpgrade.couldStillUpgrade("vid_manual", uri))
    }

    @Test
    fun lookAgain_coldOneShot_succeedsOnInFlightWin_andStaysOnFallbackOnMiss() = runTest {
        enableDummyModuleSource()

        // Case 1: Cold-start in-flight resolves to a better FLAC copy with matching duration.
        val winStream = SourceStream(
            url = "https://example.com/midnight.flac",
            format = flacLossless,
            durationSec = 243,
            sourceConfigId = "test_flac_mod",
        )
        val winDeferred = CompletableDeferred<SourceStream?>(winStream)
        assertTrue(
            QualityUpgrade.settledForLess(
                mediaId = "vid_win",
                target = sampleTarget,
                inFlight = winDeferred,
                playing = opus160,
            ),
        )
        val handedOff = QualityUpgrade.lookAgain("vid_win", playingDurationSec = 243, manual = false)
        assertNotNull(handedOff)
        assertEquals(winStream.url, handedOff?.url)
        assertFalse(QualityUpgrade.isPending("vid_win"))
        assertTrue(QualityUpgrade.hasAnsweredFor("vid_win"))

        // Case 2: Cold-start in-flight misses (returns null) -> stays cleanly on fallback with no retry.
        val missDeferred = CompletableDeferred<SourceStream?>().apply { complete(null) }
        assertTrue(
            QualityUpgrade.settledForLess(
                mediaId = "vid_miss",
                target = sampleTarget,
                inFlight = missDeferred,
                playing = opus160,
            ),
        )
        val result = QualityUpgrade.lookAgain("vid_miss", playingDurationSec = 243, manual = false)
        assertNull(result)
        assertFalse(QualityUpgrade.isPending("vid_miss"))
        assertTrue(QualityUpgrade.hasAnsweredFor("vid_miss"))
        assertFalse("vid_miss" in NerdStats.racingLossless.value)
    }

    @Test
    fun upgradedUri_incrementsGenerationAndStripsDirectYoutube() {
        assertEquals(
            "vibemusic://watch?v=abc&q=hifi",
            QualityUpgrade.upgradedUri("vibemusic://watch?v=abc"),
        )
        assertEquals(
            "vibemusic://watch?v=abc&q=hifi-2",
            QualityUpgrade.upgradedUri("vibemusic://watch?v=abc&q=hifi"),
        )
        assertEquals(
            "vibemusic://watch?v=abc&q=hifi",
            QualityUpgrade.upgradedUri("vibemusic://watch?v=abc&direct_youtube=1&q=original"),
        )
    }
}
