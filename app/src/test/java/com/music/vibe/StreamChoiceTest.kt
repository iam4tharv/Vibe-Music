package com.music.vibe

import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.sources.SourceStream
import com.music.vibe.data.sources.StreamFormat
import com.music.vibe.playback.StreamChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamChoiceTest {

    private val trackIds = listOf("vid_a", "vid_b", "vid_c", "vid_d", "vid_refuse")

    private fun dummyStream(url: String = "https://example.com/audio.flac") = SourceStream(
        url = url,
        format = StreamFormat(codec = "flac", kbps = 950, sampleRateHz = 44100, bitDepth = 16),
        durationSec = 210,
        sourceConfigId = "tidal",
    )

    @After
    fun tearDown() {
        trackIds.forEach { StreamChoice.forget(it) }
    }

    @Test
    fun pinnedChoice_satisfies_respectsTierHierarchyAndAtmos() {
        val highPin = StreamChoice.PinnedChoice(
            stream = dummyStream(),
            at = 0L,
            substituted = true,
            resolvedTier = AudioQuality.HIGH,
            dolbyAtmos = false,
            fullCheckCompleted = true,
        )
        assertTrue(highPin.satisfies(AudioQuality.LOW, requiredAtmos = false))
        assertTrue(highPin.satisfies(AudioQuality.MEDIUM, requiredAtmos = false))
        assertTrue(highPin.satisfies(AudioQuality.HIGH, requiredAtmos = false))
        assertTrue(highPin.satisfies(AudioQuality.HIGH, requiredAtmos = true))
        assertFalse(highPin.satisfies(AudioQuality.LOSSLESS, requiredAtmos = false))
        assertFalse(highPin.satisfies(AudioQuality.LOSSLESS, requiredAtmos = true))

        val losslessAtmosPin = highPin.copy(resolvedTier = AudioQuality.LOSSLESS, dolbyAtmos = true)
        assertTrue(losslessAtmosPin.satisfies(AudioQuality.LOSSLESS, requiredAtmos = true))
        assertFalse(losslessAtmosPin.satisfies(AudioQuality.LOSSLESS, requiredAtmos = false))
        // Downward reuse still works when user drops quality below LOSSLESS
        assertTrue(losslessAtmosPin.satisfies(AudioQuality.HIGH, requiredAtmos = false))

        val losslessStereoPin = highPin.copy(resolvedTier = AudioQuality.LOSSLESS, dolbyAtmos = false)
        assertTrue(losslessStereoPin.satisfies(AudioQuality.LOSSLESS, requiredAtmos = false))
        assertFalse(losslessStereoPin.satisfies(AudioQuality.LOSSLESS, requiredAtmos = true))
    }

    @Test
    fun remember_matching_andForget_roundTrip() {
        val stream = dummyStream("https://example.com/track.m3u8")
        StreamChoice.remember(
            videoId = "vid_a",
            stream = stream,
            substituted = true,
            resolvedTier = AudioQuality.LOSSLESS,
            dolbyAtmos = false,
            fullCheckCompleted = true,
        )

        assertTrue(StreamChoice.isSubstitute("vid_a"))
        assertTrue(StreamChoice.isFullCheckCompleted("vid_a"))
        assertNotNull(StreamChoice.matching("vid_a", AudioQuality.LOSSLESS, requiredAtmos = false))
        assertNull(StreamChoice.matching("vid_a", AudioQuality.LOSSLESS, requiredAtmos = true))
        assertNotNull(StreamChoice.matching("vid_a", AudioQuality.HIGH, requiredAtmos = false))

        StreamChoice.forget("vid_a")
        assertNull(StreamChoice.of("vid_a"))
        assertFalse(StreamChoice.isSubstitute("vid_a"))
        assertFalse(StreamChoice.isFullCheckCompleted("vid_a"))
    }

    @Test
    fun clearMismatchedUpcoming_keepsActiveAndMatching_removesStale() {
        val s = dummyStream()
        // Active playing track at MEDIUM -> must NOT be cleared even when required becomes LOSSLESS.
        StreamChoice.remember("vid_a", s, substituted = false, resolvedTier = AudioQuality.MEDIUM, dolbyAtmos = false, fullCheckCompleted = true)
        // Upcoming track already at LOSSLESS(atmos=false) -> matches -> keep.
        StreamChoice.remember("vid_b", s, substituted = true, resolvedTier = AudioQuality.LOSSLESS, dolbyAtmos = false, fullCheckCompleted = true)
        // Upcoming track at HIGH -> mismatched -> remove.
        StreamChoice.remember("vid_c", s, substituted = true, resolvedTier = AudioQuality.HIGH, dolbyAtmos = false, fullCheckCompleted = true)
        // Upcoming track at LOSSLESS(atmos=true) -> atmos mismatch -> remove.
        StreamChoice.remember("vid_d", s, substituted = true, resolvedTier = AudioQuality.LOSSLESS, dolbyAtmos = true, fullCheckCompleted = true)

        val cleared = StreamChoice.clearMismatchedUpcoming(
            keepIds = setOf("vid_a"),
            requiredTier = AudioQuality.LOSSLESS,
            requiredAtmos = false,
        )

        assertEquals(2, cleared)
        assertNotNull("Active track pin must stay intact", StreamChoice.of("vid_a"))
        assertNotNull("Matching upcoming pin must stay intact", StreamChoice.of("vid_b"))
        assertNull("Mismatched lower-tier upcoming pin must be cleared", StreamChoice.of("vid_c"))
        assertNull("Mismatched Atmos upcoming pin must be cleared", StreamChoice.of("vid_d"))
    }

    @Test
    fun refuseSubstitutes_marksVideoRefused() {
        assertFalse(StreamChoice.substitutesRefused("vid_refuse"))
        StreamChoice.refuseSubstitutes("vid_refuse")
        assertTrue(StreamChoice.substitutesRefused("vid_refuse"))
    }
}
