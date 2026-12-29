package com.music.vibe.data.podcast

import com.music.vibe.data.innertube.InnertubeParser
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastRecommenderTest {

    private fun show(
        id: String,
        name: String,
        artist: String = "Host $id",
        genre: String = "Technology",
        trackCount: Int = 50,
    ) = ItunesShow(
        collectionId = id,
        name = name,
        artist = artist,
        artworkUrl = "https://example.com/$id.jpg",
        feedUrl = "https://example.com/$id.xml",
        genre = genre,
        trackCount = trackCount,
    )

    private fun song(
        id: String,
        title: String,
        artist: String = "Host",
    ) = Song(
        videoId = id,
        title = title,
        artist = artist,
        thumbnailUrl = null,
        albumId = "itunes:1",
        albumName = artist,
    )

    @Test
    fun rankContinueListening_prioritizesUnfinishedActiveEpisodesOverListenedOnes() {
        val now = 1_700_000_000_000L
        val finished = PodcastRecommender.RecentEpisodeSignal(
            song = song("ep_done", "Completed Episode"),
            showId = "1",
            showName = "Show A",
            lastPlayedMs = now - 300_000L, // very recent, but finished
            progressFraction = 0.98f,
            isListened = true,
        )
        val inProgress = PodcastRecommender.RecentEpisodeSignal(
            song = song("ep_active", "Halfway Episode"),
            showId = "2",
            showName = "Show B",
            lastPlayedMs = now - 3_600_000L, // 1 hour ago, halfway through
            progressFraction = 0.45f,
            isListened = false,
            isSavedForLater = true,
        )

        val ranked = PodcastRecommender.rankContinueListening(listOf(finished, inProgress), nowMs = now)
        assertEquals(listOf("ep_active", "ep_done"), ranked.map { it.song.videoId })
        assertTrue(ranked[0].isSaved)
        assertFalse(ranked[0].isListened)
        assertTrue(ranked[1].isListened)
    }

    @Test
    fun rankLatestEpisodes_balancesRecencyWithShowDiversity() {
        val now = 1_700_000_000_000L
        val dailyShow = show("1", "Daily Firehose", genre = "News")
        val indieShow = show("2", "Indie Deep Dive", genre = "Technology")
        val comedyShow = show("3", "Late Night Comedy", genre = "Comedy")

        val episodes = listOf(
            PodcastRecommender.DatedShowEpisode(dailyShow, song("d1", "Daily 1"), now - 1_000L),
            PodcastRecommender.DatedShowEpisode(dailyShow, song("d2", "Daily 2"), now - 2_000L),
            PodcastRecommender.DatedShowEpisode(dailyShow, song("d3", "Daily 3"), now - 3_000L),
            PodcastRecommender.DatedShowEpisode(indieShow, song("i1", "Indie 1"), now - 3_600_000L),
            PodcastRecommender.DatedShowEpisode(comedyShow, song("c1", "Comedy 1"), now - 7_200_000L),
        )
        val profile = PodcastRecommender.buildProfile(
            PodcastRecommender.UserPodcastSignals(likedShows = listOf(dailyShow, indieShow)),
            nowMs = now,
        )

        val ranked = PodcastRecommender.rankLatestEpisodes(episodes, profile, nowMs = now, limit = 5)
        val topThreeShows = ranked.take(3).map { it.showTitle }.toSet()
        // At least 2 distinct shows appear in the first 3-episode column instead of all 3 from Daily Firehose.
        assertTrue("Expected show diversity in top 3, got $topThreeShows", topThreeShows.size >= 2)
    }

    @Test
    fun recommendShows_boostsMatchingGenreAndRespectsCreatorDiversity() {
        val now = 1_700_000_000_000L
        val followedTech = show("100", "Followed Tech Show", artist = "Tech Net", genre = "Technology")
        val followedAi = show("101", "AI Developers Podcast", artist = "Code Guild", genre = "Technology")

        val signals = PodcastRecommender.UserPodcastSignals(
            likedShows = listOf(followedTech, followedAi),
            recentEpisodes = listOf(
                PodcastRecommender.RecentEpisodeSignal(
                    song = song("ep1", "Kotlin Multiplatform Deep Dive", "Code Guild"),
                    showId = "101",
                    showName = "AI Developers Podcast",
                    lastPlayedMs = now - 600_000L,
                    progressFraction = 0.9f,
                    isListened = true,
                ),
            ),
        )
        val profile = PodcastRecommender.buildProfile(signals, nowMs = now)

        val candidates = listOf(
            followedTech,
            show("201", "Sports Mania", artist = "SportsCo", genre = "Sports"),
            show("202", "Developer Systems Podcast", artist = "Sys Creator", genre = "Technology"),
            show("203", "Same Creator Tech 1", artist = "Repeat Host", genre = "Technology"),
            show("204", "Same Creator Tech 2", artist = "Repeat Host", genre = "Technology"),
            show("205", "Same Creator Tech 3", artist = "Repeat Host", genre = "Technology"),
            show("206", "Gadget News Weekly", artist = "Gadget Media", genre = "Technology"),
            show("207", "Startup Coding", artist = "Builder Lab", genre = "Business"),
            show("208", "Garden Club", artist = "Flora", genre = "Arts"),
        )

        val recommended = PodcastRecommender.recommendShows(
            candidates = candidates,
            profile = profile,
            hourOfDay = 14,
            excludeFollowed = true,
            limit = 6,
        )

        assertFalse(recommended.any { it.collectionId == "100" })
        assertTrue(recommended.first().genre.equals("Technology", ignoreCase = true))
        assertTrue(recommended.count { it.artist == "Repeat Host" } <= 2)
    }

    @Test
    fun rankCategories_respectsTimeOfDayAndUserAffinity() {
        val categories = ItunesPodcasts.CATEGORIES
        val emptyProfile = PodcastRecommender.buildProfile(PodcastRecommender.UserPodcastSignals())

        val morning = PodcastRecommender.rankCategories(categories, emptyProfile, hourOfDay = 7)
        val evening = PodcastRecommender.rankCategories(categories, emptyProfile, hourOfDay = 21)

        assertEquals("news", morning.first().second)
        assertEquals("comedy", evening.first().second)

        val crimeProfile = PodcastRecommender.buildProfile(
            PodcastRecommender.UserPodcastSignals(
                likedShows = listOf(show("9", "Mystery Case Files", genre = "True Crime")),
            ),
        )
        val personalizedMorning = PodcastRecommender.rankCategories(categories, crimeProfile, hourOfDay = 7)
        assertEquals("true crime", personalizedMorning.first().second)
    }

    @Test
    fun mergeYtmAndCatalogShelves_interleavesAndDeduplicates() {
        val ytmShelves = listOf(
            HomeShelf(
                title = "Popular episodes",
                items = listOf(
                    ShelfItem("Ep A", "Show 1", null, videoId = "yt1", browseId = "MPSP1"),
                ),
            ),
            HomeShelf(
                title = "Comedy shows",
                items = listOf(
                    ShelfItem("Laugh Hour", "Host", null, videoId = null, browseId = "MPSP2"),
                ),
            ),
        )
        val catalogShelves = listOf(
            HomeShelf(
                title = "Recommended",
                items = listOf(
                    ShelfItem("Tech Today", "Alex", null, videoId = null, browseId = "itunes:10"),
                ),
            ),
            // Duplicate title should be dropped cleanly
            HomeShelf(
                title = "Comedy shows",
                items = listOf(
                    ShelfItem("Duplicate Comedy", "Other", null, videoId = null, browseId = "itunes:11"),
                ),
            ),
        )

        val merged = PodcastRecommender.mergeYtmAndCatalogShelves(ytmShelves, catalogShelves)
        assertEquals(listOf("Popular episodes", "Comedy shows", "Recommended"), merged.map { it.title })
    }

    @Test
    fun innertubeParser_extractsPodcastChipAndPodcastFeed() {
        val homeJson = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "header": {
                            "chipCloudRenderer": {
                              "chips": [
                                {
                                  "chipCloudChipRenderer": {
                                    "text": { "runs": [{ "text": "Relax" }] },
                                    "navigationEndpoint": {
                                      "browseEndpoint": { "browseId": "FEmusic_home", "params": "relaxParams" }
                                    }
                                  }
                                },
                                {
                                  "chipCloudChipRenderer": {
                                    "text": { "runs": [{ "text": "Podcasts" }] },
                                    "navigationEndpoint": {
                                      "browseEndpoint": { "browseId": "FEmusic_home", "params": "podcastsParams" }
                                    }
                                  }
                                }
                              ]
                            }
                          },
                          "contents": [{
                            "musicCarouselShelfRenderer": {
                              "header": {
                                "musicCarouselShelfBasicHeaderRenderer": {
                                  "title": { "runs": [{ "text": "Popular podcasts" }] }
                                }
                              },
                              "contents": [{
                                "musicTwoRowItemRenderer": {
                                  "title": {
                                    "runs": [{
                                      "text": "The Vergecast",
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPSPP12345",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": {
                                              "pageType": "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
                                            }
                                          }
                                        }
                                      }
                                    }]
                                  },
                                  "subtitle": { "runs": [{ "text": "The Verge" }] },
                                  "thumbnailRenderer": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": { "thumbnails": [{ "url": "https://img.example.com/v.jpg", "width": 400, "height": 400 }] }
                                    }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val root = Json.parseToJsonElement(homeJson).jsonObject
        val podcastChip = InnertubeParser.parseHomePodcastChip(root)
        assertNotNull(podcastChip)
        assertEquals("Podcasts", podcastChip?.title)
        assertEquals("podcastsParams", podcastChip?.params)

        // Regular home chips exclude Podcasts so Home tabs stay focused on music moods.
        val homeChips = InnertubeParser.parseHomeChips(root)
        assertEquals(listOf("Relax"), homeChips.map { it.title })

        // Podcast home feed retains topic chips and podcast shows.
        val podcastFeed = InnertubeParser.parsePodcastHome(root)
        assertEquals(1, podcastFeed.shelves.size)
        assertEquals("Popular podcasts", podcastFeed.shelves[0].title)
        assertEquals("MPSPP12345", podcastFeed.shelves[0].items[0].browseId)
    }
}
