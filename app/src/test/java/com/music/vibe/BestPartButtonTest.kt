package com.music.vibe

import com.music.vibe.data.bestpart.BestPartButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BestPartButtonTest {

    @Test
    fun shows_duringOpeningThirtySecondsWhenKnownEarly() {
        val startMs = 75_000L
        assertTrue(BestPartButton.shows(atMs = 0L, startMs = startMs, knownAtMs = 0L))
        assertTrue(BestPartButton.shows(atMs = 15_000L, startMs = startMs, knownAtMs = 2_000L))
        assertTrue(BestPartButton.shows(atMs = 29_999L, startMs = startMs, knownAtMs = 0L))
        assertFalse(BestPartButton.shows(atMs = 30_000L, startMs = startMs, knownAtMs = 0L))
        assertFalse(BestPartButton.shows(atMs = 35_000L, startMs = startMs, knownAtMs = 5_000L))
    }

    @Test
    fun shows_extendsUpToFifteenSecondsAfterLateDiscoveryCappedAtFortyFiveSeconds() {
        val startMs = 90_000L
        // Discovered at 24s => deadline = min(45s, max(30s, 24s + 15s)) = 39s
        assertTrue(BestPartButton.shows(atMs = 38_999L, startMs = startMs, knownAtMs = 24_000L))
        assertFalse(BestPartButton.shows(atMs = 39_000L, startMs = startMs, knownAtMs = 24_000L))

        // Discovered at 35s => 35s + 15s = 50s, hard-capped at 45s
        assertTrue(BestPartButton.shows(atMs = 44_999L, startMs = startMs, knownAtMs = 35_000L))
        assertFalse(BestPartButton.shows(atMs = 45_000L, startMs = startMs, knownAtMs = 35_000L))

        // Discrete phase distinguishes base window (1) vs late extension (2) vs hidden (0)
        assertEquals(1, BestPartButton.phase(atMs = 20_000L, startMs = startMs, knownAtMs = 24_000L))
        assertEquals(2, BestPartButton.phase(atMs = 35_000L, startMs = startMs, knownAtMs = 24_000L))
        assertEquals(0, BestPartButton.phase(atMs = 40_000L, startMs = startMs, knownAtMs = 24_000L))
    }

    @Test
    fun shows_hidesWithinThreeSecondsOfOrPastBestPart() {
        val startMs = 20_000L
        assertTrue(BestPartButton.shows(atMs = 16_999L, startMs = startMs, knownAtMs = 0L))
        assertTrue(BestPartButton.shows(atMs = 17_000L, startMs = startMs, knownAtMs = 0L))
        assertFalse(BestPartButton.shows(atMs = 17_001L, startMs = startMs, knownAtMs = 0L))
        assertFalse(BestPartButton.shows(atMs = 20_000L, startMs = startMs, knownAtMs = 0L))
        assertFalse(BestPartButton.shows(atMs = 25_000L, startMs = startMs, knownAtMs = 0L))
    }
}
