package com.music.vibe

import com.music.vibe.data.bestpart.BestParts
import com.music.vibe.data.canvas.CanvasRepository
import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.hasPodcastVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastVideoSwitchingTest {

    private fun newController(): VibeMusicVersionSwitchController =
        VibeMusicVersionSwitchController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            controllerProvider = { null },
        )

    @Test
    fun videoPodcast_switchesBetweenVideoAndAudioWithoutLosingTrackAndRespectsGlobalToggle() {
        val controller = newController()
        val rssVideoEpisode = Song(
            videoId = "https://cdn.example.com/ep2.mp3",
            title = "Hybrid Video Episode",
            artist = "Video Podcast Show",
            thumbnailUrl = "https://cdn.example.com/art.jpg",
            publishedDate = "Sat, 11 Oct 2025",
            isVideo = true,
            isVideoOrigin = true,
            playbackSourceType = PlaybackSourceType.PODCASTS,
            podcastVideoUrl = "https://cdn.example.com/ep2.mp4",
        )
        assertTrue(rssVideoEpisode.hasPodcastVideo)

        // Default: podcastVideoEnabled = true -> starts in video mode
        assertTrue(controller.resolveEffectiveSong(rssVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = true).isVideo)
        assertFalse(controller.isAudioVersionForMenu(rssVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = true))

        // Switch to audio-only from player without touching MediaController (zero position loss)
        controller.switchToAudioFromPlayer(rssVideoEpisode, rssVideoEpisode)
        assertFalse(controller.resolveEffectiveSong(rssVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = true).isVideo)
        assertTrue(controller.isAudioVersionForMenu(rssVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = true))

        // Switch right back to video from player
        controller.switchPodcastToVideo(rssVideoEpisode)
        assertTrue(controller.resolveEffectiveSong(rssVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = true).isVideo)

        // Turn podcast video OFF globally -> immediately sticks to audio-only
        controller.onPodcastVideoSettingChanged(enabled = false)
        assertFalse(controller.resolveEffectiveSong(rssVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = false).isVideo)

        // User can still explicitly watch one episode even while global default is off
        controller.switchPodcastToVideo(rssVideoEpisode)
        assertTrue(controller.resolveEffectiveSong(rssVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = false).isVideo)

        // Next episode resets per-episode override and respects global audio-only setting
        val ytVideoEpisode = Song(
            videoId = "ytPodVid1234",
            title = "YouTube Video Podcast",
            artist = "YT Show",
            thumbnailUrl = "https://i.ytimg.com/vi/ytPodVid1234/hqdefault.jpg",
            isVideo = true,
            isVideoOrigin = true,
            playbackSourceType = PlaybackSourceType.PODCASTS,
        )
        assertTrue(ytVideoEpisode.hasPodcastVideo)
        controller.onTrackChanged(ytVideoEpisode.videoId)
        assertFalse(controller.resolveEffectiveSong(ytVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = false).isVideo)
        assertTrue(controller.resolveEffectiveSong(ytVideoEpisode, preferMusicOnly = false, podcastVideoEnabled = true).isVideo)
    }

    @Test
    fun audioOnlyPodcasts_neverEnterVideoMode() {
        val controller = newController()
        val rssAudioOnly = Song(
            videoId = "https://cdn.example.com/ep1.mp3",
            title = "Audio Only RSS Episode",
            artist = "Audio Show",
            thumbnailUrl = "https://cdn.example.com/art.jpg",
            publishedDate = "Fri, 10 Oct 2025",
            isVideo = false,
            isVideoOrigin = false,
            playbackSourceType = PlaybackSourceType.PODCASTS,
            podcastVideoUrl = null,
        )
        val ytAudioOnlyPodcast = Song(
            videoId = "ytAudioPod99",
            title = "Square Art RSS Podcast on YTM",
            artist = "RSS Show",
            thumbnailUrl = "https://lh3.googleusercontent.com/square=w544-h544",
            isVideo = false,
            isVideoOrigin = false,
            playbackSourceType = PlaybackSourceType.PODCASTS,
        )

        assertFalse(rssAudioOnly.hasPodcastVideo)
        assertFalse(ytAudioOnlyPodcast.hasPodcastVideo)

        // Attempting to force video on audio-only shows is a no-op
        controller.switchPodcastToVideo(rssAudioOnly)
        assertFalse(controller.resolveEffectiveSong(rssAudioOnly, preferMusicOnly = false, podcastVideoEnabled = true).isVideo)
        controller.switchPodcastToVideo(ytAudioOnlyPodcast)
        assertFalse(controller.resolveEffectiveSong(ytAudioOnlyPodcast, preferMusicOnly = false, podcastVideoEnabled = true).isVideo)
    }

    @Test
    fun podcasts_skipSpotifyCanvasAndBestPartLookups() = runBlocking {
        val rssEpisode = Song(
            videoId = "https://cdn.example.com/ep5.mp3",
            title = "Top 5 Female Actors",
            artist = "The Top 5 Podcast",
            thumbnailUrl = "https://cdn.example.com/art.jpg",
            publishedDate = "Mon, 12 Oct 2025",
            playbackSourceType = PlaybackSourceType.PODCASTS,
        )
        val ytPodcastEpisode = Song(
            videoId = "dQw4w9WgXcQ",
            title = "Interview Episode",
            artist = "Talk Show Podcast",
            thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            playbackSourceType = PlaybackSourceType.PODCASTS,
        )

        assertNull(CanvasRepository.cached(rssEpisode))
        assertNull(CanvasRepository.canvasFor(rssEpisode))
        assertNull(CanvasRepository.cached(ytPodcastEpisode))
        assertNull(CanvasRepository.canvasFor(ytPodcastEpisode))

        assertFalse(BestParts.hasHeat(rssEpisode))
        assertFalse(BestParts.isEligibleForBestPart(rssEpisode))
        assertFalse(BestParts.hasHeat(ytPodcastEpisode))
        assertFalse(BestParts.isEligibleForBestPart(ytPodcastEpisode))
    }
}
