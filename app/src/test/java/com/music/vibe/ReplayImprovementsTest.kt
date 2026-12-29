package com.music.vibe

import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.Song
import com.music.vibe.data.stats.ArtistFacts
import com.music.vibe.data.stats.ListeningRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayImprovementsTest {

    @Test
    fun parseMusicBrainzGenres_prefersExactMatchAndCanonicalizesByCount() {
        val body = """
            {
              "artists": [
                {
                  "name": "Wrong Artist",
                  "score": 100,
                  "tags": [
                    { "name": "country", "count": 99 }
                  ]
                },
                {
                  "name": "Radiohead",
                  "score": 95,
                  "tags": [
                    { "name": "seen live", "count": 50 },
                    { "name": "favorites", "count": 40 },
                    { "name": "alt rock", "count": 12 },
                    { "name": "art pop", "count": 5 },
                    { "name": "alternative rock", "count": 10 },
                    { "name": "indie rock", "count": 8 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val genres = ArtistFacts.parseMusicBrainzGenres(body, "radiohead")
        assertEquals(listOf("Alternative Rock", "Indie Rock"), genres)
    }

    @Test
    fun parseMusicBrainzGenres_fallsBackToHighScoreAndRejectsLowScore() {
        val highScore = """
            {
              "artists": [
                {
                  "name": "The Weeknd",
                  "score": 92,
                  "tags": [
                    { "name": "rnb", "count": 20 },
                    { "name": "synth-pop", "count": 11 }
                  ]
                }
              ]
            }
        """.trimIndent()
        assertEquals(
            listOf("R&B", "Synthpop"),
            ArtistFacts.parseMusicBrainzGenres(highScore, "Weeknd"),
        )

        val lowScore = """
            {
              "artists": [
                {
                  "name": "Someone Else",
                  "score": 74,
                  "tags": [
                    { "name": "metal", "count": 20 }
                  ]
                }
              ]
            }
        """.trimIndent()
        assertEquals(emptyList<String>(), ArtistFacts.parseMusicBrainzGenres(lowScore, "Unknown"))
    }

    @Test
    fun shouldRecordInReplay_excludesPodcastsAndAudiobooks() {
        val musicTrack = Song(
            videoId = "dQw4w9WgXcQ",
            title = "Test Song",
            artist = "Test Artist",
            thumbnailUrl = null,
            fromAutoplay = false,
        )
        val rssPodcast = Song(
            videoId = "https://example.com/episode.mp3",
            title = "Episode 1",
            artist = "Podcast Host",
            thumbnailUrl = null,
            fromAutoplay = false,
        )
        val taggedPodcast = Song(
            videoId = "abc12345678",
            title = "Episode 2",
            artist = "Show",
            thumbnailUrl = null,
            fromAutoplay = false,
            playbackSourceType = PlaybackSourceType.PODCASTS,
        )
        val audiobook = Song(
            videoId = "xyz12345678",
            title = "Chapter 1",
            artist = "Author",
            thumbnailUrl = null,
            fromAutoplay = false,
            playbackSource = "Audiobook",
        )

        assertTrue(ListeningRecorder.shouldRecordInReplay(musicTrack))
        assertFalse(ListeningRecorder.shouldRecordInReplay(rssPodcast))
        assertFalse(ListeningRecorder.shouldRecordInReplay(taggedPodcast))
        assertFalse(ListeningRecorder.shouldRecordInReplay(audiobook))
    }
}
