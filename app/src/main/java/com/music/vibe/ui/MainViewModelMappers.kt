package com.music.vibe.ui

import com.music.vibe.data.model.BrowseItem
import com.music.vibe.data.model.BrowseType
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.SPOTIFY_PENDING_PREFIX
import com.music.vibe.data.model.SearchResult
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.podcast.ItunesShow
import com.music.vibe.data.podcast.PodcastShelfCache
import com.music.vibe.data.spotify.SpotifyTrack
import org.json.JSONObject

/**
 * Pure podcast, iTunes, Spotify, and artwork mapping extensions extracted from
 * [MainViewModel] so model conversions stay isolated from UI state flows.
 */
internal fun JSONObject.toLikedShowShelfItem(
    itunesShows: MutableMap<String, ItunesShow>,
): ShelfItem {
    val collectionId = optString("collectionId")
    val name = optString("name")
    val artist = optString("artist")
    val artwork = optString("artwork").takeIf { it.isNotBlank() }
    val feedUrl = optString("feedUrl")
    val genre = optString("genre").takeIf { it.isNotBlank() }
    val trackCount = optInt("trackCount")
    if (collectionId.isNotBlank() && feedUrl.isNotBlank()) {
        itunesShows.putIfAbsent(
            collectionId,
            ItunesShow(
                collectionId = collectionId,
                name = name,
                artist = artist,
                artworkUrl = artwork,
                feedUrl = feedUrl,
                genre = genre,
                trackCount = trackCount,
            ),
        )
    }
    return ShelfItem(
        title = name,
        subtitle = artist,
        thumbnailUrl = artwork,
        videoId = null,
        browseId = "itunes:$collectionId",
    )
}

internal fun JSONObject.toRecentEpisodeShelf(): ShelfItem {
    val url = optString("url")
    val title = optString("title")
    val show = optString("show")
    val artwork = optString("artwork").takeIf { it.isNotBlank() }
    val collectionId = optString("collectionId").takeIf { it.isNotBlank() }
    return ShelfItem(
        title = title,
        subtitle = show,
        thumbnailUrl = artwork,
        videoId = url,
        browseId = collectionId?.let { if (it.startsWith("MPSP") || it.startsWith("VL")) it else "itunes:$it" },
    )
}

internal fun JSONObject.toRecentSongModel(): Song {
    val collectionId = optString("collectionId").takeIf { it.isNotBlank() }
    val videoUrl = optString("podcastVideoUrl").takeIf { it.isNotBlank() }
    val isVid = optBoolean("isVideo", videoUrl != null)
    return Song(
        videoId = optString("url"),
        title = optString("title"),
        artist = optString("show"),
        thumbnailUrl = optString("artwork").takeIf { it.isNotBlank() },
        durationText = optString("durationText").takeIf { it.isNotBlank() },
        publishedDate = optString("publishedDate").takeIf { it.isNotBlank() },
        albumId = collectionId?.let { if (it.startsWith("MPSP") || it.startsWith("VL")) it else "itunes:$it" },
        albumName = optString("show").takeIf { it.isNotBlank() },
        isVideo = isVid,
        isVideoOrigin = isVid,
        podcastVideoUrl = videoUrl,
    )
}

internal fun Song.toEpisodeShelf(): ShelfItem = ShelfItem(
    title = title,
    subtitle = listOfNotNull(
        artist.takeIf { it.isNotBlank() },
        publishedDate?.takeIf { it.isNotBlank() },
        durationText?.takeIf { it.isNotBlank() },
    ).joinToString(" · "),
    thumbnailUrl = thumbnailUrl,
    videoId = videoId,
    browseId = albumId,
)

internal fun List<PodcastShelfCache.Shelf>.toPodcastHomeShelves(
    itunesShows: MutableMap<String, ItunesShow>,
): List<HomeShelf> =
    mapNotNull { shelf ->
        shelf.shows.forEach { itunesShows[it.collectionId] = it }
        val items = shelf.shows.map { it.toShelfItem() }
        if (items.isEmpty()) null else HomeShelf(title = shelf.title, items = items)
    }

internal fun ItunesShow.toShelfItem(): ShelfItem = ShelfItem(
    title = name,
    subtitle = artist,
    thumbnailUrl = artworkUrl,
    videoId = null,
    browseId = "itunes:$collectionId",
)

internal fun ItunesShow.toPodcastBrowse(): SearchResult.Browse = SearchResult.Browse(
    BrowseItem(
        browseId = "itunes:$collectionId",
        title = name,
        subtitle = artist,
        thumbnailUrl = artworkUrl,
        type = BrowseType.PODCAST,
    ),
)

internal fun SpotifyTrack.toPendingSong(): Song = Song(
    videoId = SPOTIFY_PENDING_PREFIX + id,
    title = title,
    artist = artist,
    thumbnailUrl = imageUrl,
    durationText = durationMs.takeIf { it > 0 }?.let { ms ->
        "%d:%02d".format(ms / 60000, ms / 1000 % 60)
    },
    albumName = album,
)

internal fun List<Song>.withArtworkFallback(fallback: String?): List<Song> {
    if (fallback == null) return this
    return map { if (it.thumbnailUrl == null) it.copy(thumbnailUrl = fallback) else it }
}
