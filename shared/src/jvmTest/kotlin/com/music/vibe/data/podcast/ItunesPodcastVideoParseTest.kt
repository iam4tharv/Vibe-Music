package com.music.vibe.data.podcast

import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.SongJsonCodec
import com.music.vibe.data.model.hasPodcastVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItunesPodcastVideoParseTest {

    private val sampleShow = ItunesShow(
        collectionId = "12345",
        name = "Tech Talk Daily",
        artist = "Host Name",
        artworkUrl = "https://cdn.example.com/art.jpg",
        feedUrl = "https://feeds.example.com/rss.xml",
        genre = "Technology",
        trackCount = 3,
    )

    @Test
    fun parseEpisodes_distinguishesAudioOnlyHybridAndVideoEnclosures() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:media="http://search.yahoo.com/mrss/"
                 xmlns:podcast="https://podcastindex.org/namespace/1.0">
              <channel>
                <title>Tech Talk Daily</title>
                <item>
                  <title>Audio Only Episode</title>
                  <pubDate>Fri, 10 Oct 2025 10:00:00 +0000</pubDate>
                  <itunes:duration>42:15</itunes:duration>
                  <enclosure url="https://cdn.example.com/ep1.mp3?src=rss" type="audio/mpeg" length="12345" />
                </item>
                <item>
                  <title>Hybrid Audio + Video Episode</title>
                  <pubDate>Sat, 11 Oct 2025 10:00:00 +0000</pubDate>
                  <itunes:duration>58:00</itunes:duration>
                  <enclosure url="https://cdn.example.com/ep2.mp3" type="audio/mpeg" length="12345" />
                  <media:content url="https://cdn.example.com/ep2_video.mp4?hd=1" type="video/mp4" medium="video" />
                </item>
                <item>
                  <title>Video Only Enclosure Episode</title>
                  <pubDate>Sun, 12 Oct 2025 10:00:00 +0000</pubDate>
                  <itunes:duration>30:00</itunes:duration>
                  <enclosure url="https://cdn.example.com/ep3.mp4" type="video/mp4" length="98765" />
                </item>
                <item>
                  <title>Alternate Enclosure Video Episode</title>
                  <pubDate>Mon, 13 Oct 2025 10:00:00 +0000</pubDate>
                  <itunes:duration>25:00</itunes:duration>
                  <enclosure url="https://cdn.example.com/ep4.m4a" type="audio/mp4" length="11111" />
                  <podcast:alternateEnclosure type="application/x-mpegurl">
                    <podcast:source uri="https://cdn.example.com/ep4/master.m3u8" />
                  </podcast:alternateEnclosure>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val episodes = ItunesPodcasts.parseEpisodes(rss, sampleShow)
        assertEquals(4, episodes.size)

        // Sorted newest first: ep4, ep3, ep2, ep1
        val altVideo = episodes[0]
        assertEquals("Alternate Enclosure Video Episode", altVideo.title)
        assertEquals("https://cdn.example.com/ep4.m4a", altVideo.videoId)
        assertEquals("https://cdn.example.com/ep4/master.m3u8", altVideo.podcastVideoUrl)
        assertTrue(altVideo.hasPodcastVideo)
        assertEquals(PlaybackSourceType.PODCASTS, altVideo.playbackSourceType)

        val videoOnly = episodes[1]
        assertEquals("Video Only Enclosure Episode", videoOnly.title)
        assertEquals("https://cdn.example.com/ep3.mp4", videoOnly.videoId)
        assertEquals("https://cdn.example.com/ep3.mp4", videoOnly.podcastVideoUrl)
        assertTrue(videoOnly.hasPodcastVideo)
        assertTrue(videoOnly.isVideo)

        val hybrid = episodes[2]
        assertEquals("Hybrid Audio + Video Episode", hybrid.title)
        assertEquals("https://cdn.example.com/ep2.mp3", hybrid.videoId)
        assertEquals("https://cdn.example.com/ep2_video.mp4?hd=1", hybrid.podcastVideoUrl)
        assertTrue(hybrid.hasPodcastVideo)

        val audioOnly = episodes[3]
        assertEquals("Audio Only Episode", audioOnly.title)
        assertEquals("https://cdn.example.com/ep1.mp3?src=rss", audioOnly.videoId)
        assertNull(audioOnly.podcastVideoUrl)
        assertFalse(audioOnly.isVideo)
        assertFalse(audioOnly.hasPodcastVideo)

        // Ensure podcastVideoUrl round-trips through SongJsonCodec
        val roundTripped = SongJsonCodec.decode(SongJsonCodec.encode(hybrid))
        assertEquals(hybrid.podcastVideoUrl, roundTripped?.podcastVideoUrl)
        assertTrue(roundTripped?.hasPodcastVideo == true)
    }
}
