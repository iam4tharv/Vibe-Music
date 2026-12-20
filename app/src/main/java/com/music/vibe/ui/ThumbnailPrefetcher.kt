package com.music.vibe.ui

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Precision
import com.music.vibe.data.model.CARD_ART_PX
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.data.model.SearchResult
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.artworkAt
import java.util.Collections

/**
 * Lightweight, bounded thumbnail prefetcher that warms Coil 3's memory and disk
 * caches ahead of scrolling for Home shelves, Detail pages, and Search results.
 *
 * Uses the exact same [ROW_ART_PX] and [CARD_ART_PX] URL sizes that the UI rows
 * and cards request, so prefetched entries hit the memory cache directly with
 * zero duplicate fetches.
 */
object ThumbnailPrefetcher {

    private const val MAX_SEEN = 512
    private const val MAX_PER_HOME_BATCH = 24
    private const val MAX_PER_LIST = 18

    private val seen: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(MAX_SEEN + 1, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>): Boolean =
                    size > MAX_SEEN
            },
        ),
    )

    fun prefetchShelves(context: Context, shelves: List<HomeShelf>) {
        if (shelves.isEmpty()) return
        val urls = buildList(MAX_PER_HOME_BATCH) {
            for (shelf in shelves) {
                for (item in shelf.items) {
                    val sized = item.thumbnailUrl.artworkAt(CARD_ART_PX) ?: continue
                    add(sized)
                    if (size >= MAX_PER_HOME_BATCH) return@buildList
                }
            }
        }
        enqueue(context, urls, CARD_ART_PX)
    }

    fun prefetchSongs(context: Context, songs: List<Song>, px: Int = ROW_ART_PX) {
        if (songs.isEmpty()) return
        val urls = songs.asSequence()
            .mapNotNull { it.artworkAt(px) }
            .distinct()
            .take(MAX_PER_LIST)
            .toList()
        enqueue(context, urls, px)
    }

    fun prefetchSearchResults(context: Context, rows: List<SearchResult>) {
        if (rows.isEmpty()) return
        val urls = rows.asSequence()
            .mapNotNull { row ->
                when (row) {
                    is SearchResult.TopTrack -> row.song.artworkAt(CARD_ART_PX)
                    is SearchResult.Track -> row.song.artworkAt(ROW_ART_PX)
                    is SearchResult.Browse -> row.item.thumbnailUrl.artworkAt(ROW_ART_PX)
                }
            }
            .distinct()
            .take(MAX_PER_LIST)
            .toList()
        enqueue(context, urls, ROW_ART_PX)
    }

    private fun enqueue(context: Context, urls: List<String>, px: Int) {
        if (urls.isEmpty()) return
        val appContext = context.applicationContext
        val loader = SingletonImageLoader.get(appContext)
        for (url in urls) {
            if (!seen.add(url)) continue
            val request = ImageRequest.Builder(appContext)
                .data(url)
                .size(px, px)
                .precision(Precision.INEXACT)
                .build()
            loader.enqueue(request)
        }
    }
}
