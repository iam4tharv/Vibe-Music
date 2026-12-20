package com.music.vibe

import com.music.vibe.data.bestpart.BestPart
import com.music.vibe.data.bestpart.Heatmap
import com.music.vibe.data.lyrics.LyricLine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BestPartTest {

    @Test
    fun parse_extractsAndSortsHeatmapMarkersFromNestedInnerTubeResponse() {
        val markers = (0 until 12).reversed().joinToString(",") { i ->
            """
            {
              "startMillis": "${i * 2000}",
              "durationMillis": "2000",
              "intensityScoreNormalized": ${if (i == 6) 1.25 else i * 0.08}
            }
            """.trimIndent()
        }
        val payload = Json.parseToJsonElement(
            """
            {
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "mutations": [
                    {
                      "payload": {
                        "macroMarkersListEntity": {
                          "markersList": {
                            "markerType": "MARKER_TYPE_HEATMAP",
                            "markers": [$markers]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent(),
        ).jsonObject

        val heatmap = BestPart.parse(payload)
        assertNotNull(heatmap)
        assertEquals(2_000L, heatmap!!.segmentMs)
        assertEquals(12, heatmap.intensity.size)
        assertEquals(0.0f, heatmap.intensity.first(), 1e-4f)
        // Clamped to 1.0f even when input exceeds 1.0
        assertEquals(1.0f, heatmap.intensity[6], 1e-4f)
        assertEquals(24_000L, heatmap.durationMs)
    }

    @Test
    fun parse_rejectsShortOrNonHeatmapMarkerLists() {
        val tooShort = Json.parseToJsonElement(
            """
            {
              "macroMarkersListEntity": {
                "markersList": {
                  "markerType": "MARKER_TYPE_HEATMAP",
                  "markers": [
                    {"startMillis": "0", "durationMillis": "2000", "intensityScoreNormalized": 0.5},
                    {"startMillis": "2000", "durationMillis": "2000", "intensityScoreNormalized": 0.8}
                  ]
                }
              }
            }
            """.trimIndent(),
        ).jsonObject
        assertNull(BestPart.parse(tooShort))

        val wrongType = Json.parseToJsonElement(
            """
            {
              "macroMarkersListEntity": {
                "markersList": {
                  "markerType": "MARKER_TYPE_CHAPTERS",
                  "markers": []
                }
              }
            }
            """.trimIndent(),
        ).jsonObject
        assertNull(BestPart.parse(wrongType))
    }

    @Test
    fun peakMs_ignoresIntroSpikeAndFindsMidSongPeak() {
        // 180 seconds at 1s per segment: huge intro spike at 0..2s, true hook at 75..92s
        val values = MutableList(180) { 0.20f }
        values[0] = 1.0f
        values[1] = 0.95f
        values[2] = 0.85f
        for (s in 75..92) values[s] = 0.90f

        val peak = BestPart.peakMs(Heatmap(segmentMs = 1_000L, intensity = values))
        assertNotNull(peak)
        assertTrue("Expected onset near 75s, got $peak ms", peak!! in 73_000L..77_000L)
    }

    @Test
    fun peakMs_rejectsFlatCurvesAndShortTracks() {
        val flat = Heatmap(segmentMs = 2_000L, intensity = List(90) { 0.35f })
        assertNull(BestPart.peakMs(flat))

        val tinyRipple = Heatmap(
            segmentMs = 2_000L,
            intensity = List(90) { i -> if (i in 35..40) 0.36f else 0.35f },
        )
        assertNull(BestPart.peakMs(tinyRipple))

        val shortTrack = Heatmap(
            segmentMs = 1_000L,
            intensity = List(45) { i -> if (i in 15..25) 0.95f else 0.1f },
        )
        assertNull(BestPart.peakMs(shortTrack))
    }

    @Test
    fun peakMs_walksBackFromPeakToRisingOnset() {
        // 200 seconds: steady baseline 0.2, gradual rise from 80s..90s peaking at 90..96s
        val values = MutableList(200) { 0.20f }
        for (s in 80..89) {
            values[s] = 0.20f + (s - 79) * 0.07f // rises from 0.27 -> 0.90
        }
        for (s in 90..96) values[s] = 0.95f

        val onset = BestPart.peakMs(Heatmap(segmentMs = 1_000L, intensity = values))
        assertNotNull(onset)
        // Peak is at ~92s; onset should walk back onto the rising ramp well before 90s
        assertTrue("Expected onset on rising ramp (81s..88s), got $onset ms", onset!! in 81_000L..88_000L)
    }

    @Test
    fun chorusMs_findsEarliestRecurringChorusAndWalksBackToStanzaStart() {
        val lines = listOf(
            LyricLine(2_000L, "Intro tag line"),
            LyricLine(12_000L, "First verse line one"),
            LyricLine(18_000L, "First verse line two"),
            LyricLine(42_000L, "Take me to the skyline"),
            LyricLine(46_000L, "Dancing in the neon lights"),
            LyricLine(50_000L, "Never gonna let you go"),
            LyricLine(80_000L, "Second verse line one"),
            LyricLine(86_000L, "Second verse line two"),
            LyricLine(102_000L, "Take me to the skyline"),
            LyricLine(106_000L, "Dancing in the neon lights"),
            LyricLine(110_000L, "Never gonna let you go"),
            LyricLine(145_000L, "Never gonna let you go"),
        )

        // "Never gonna let you go" has highest freq (3), preceded by two lines of freq 2 (>= most - 1)
        val chorus = BestPart.chorusMs(lines, durationMs = 190_000L)
        assertEquals(42_000L, chorus)
    }

    @Test
    fun snap_prefersEarlierLyricLineWithBreathLeadIn() {
        val lineStarts = listOf(58_500L, 60_500L)
        // target = 60_000:
        // 58_500 -> cost = 1_500
        // 60_500 -> cost = 500 + 1_500 penalty = 2_000
        val snapped = BestPart.snap(targetMs = 60_000L, lineStarts = lineStarts, tempo = null)
        assertEquals(58_250L, snapped)
    }

    @Test
    fun snap_alignsToFourBeatBarWhenNoLyricLineMatchesAndTempoIsSteady() {
        // 120 BPM => periodMs = 500.0 => 4-beat bar = 2000ms, firstBeatMs = 500ms
        // Bars at: 500, 2500, 4500, ..., 60500, 62500
        val tempo = BestPart.Tempo(
            bpm = 120f,
            periodMs = 500.0,
            firstBeatMs = 500L,
            steady = true,
        )
        val snapped = BestPart.snap(targetMs = 61_800L, lineStarts = emptyList(), tempo = tempo)
        assertEquals(60_500L, snapped)
    }

    @Test
    fun snap_fallsBackToOneSecondLeadInWhenNoLyricsOrSteadyTempo() {
        val unsteady = BestPart.Tempo(bpm = 120f, periodMs = 500.0, firstBeatMs = 500L, steady = false)
        assertEquals(59_000L, BestPart.snap(60_000L, emptyList(), unsteady))
        assertEquals(59_000L, BestPart.snap(60_000L, emptyList(), null))
        assertEquals(0L, BestPart.snap(400L, emptyList(), null))
    }

    @Test
    fun heatmapEncodeDecode_roundTripsCleanly() {
        val original = Heatmap(
            segmentMs = 2_150L,
            intensity = listOf(0.0f, 0.1234f, 0.5678f, 1.0f),
        )
        val encoded = original.encode()
        val decoded = Heatmap.decode(original.segmentMs, encoded)
        assertNotNull(decoded)
        assertEquals(original.segmentMs, decoded!!.segmentMs)
        assertEquals(original.intensity.size, decoded.intensity.size)
        for (i in original.intensity.indices) {
            assertEquals(original.intensity[i], decoded.intensity[i], 1e-4f)
        }
        assertNull(Heatmap.decode(0L, encoded))
        assertNull(Heatmap.decode(2_000L, ""))
    }
}
