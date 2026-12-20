package com.music.vibe.playback

import com.music.vibe.data.YtMusicRepository
import com.music.vibe.data.listentogether.ListenTogether
import com.music.vibe.data.model.SearchFilter
import com.music.vibe.data.model.SearchResult
import com.music.vibe.data.model.QueueTier
import com.music.vibe.data.model.Song
import com.music.vibe.data.sources.SourceRegistry
import com.music.vibe.data.sources.TrackMatcher
import com.music.vibe.playback.QueueCoordinator.asQueueEntry
import kotlinx.coroutines.CancellationException

/** Most AutoPlay-suggested tracks kept queued ahead of the current one at once. */
const val MAX_QUEUED_AUTOPLAY = 10

/**
 * Whether AutoPlay is on for the music this device is playing.
 *
 * In a party it is the party's setting and not this phone's: AutoPlay is shared
 * there, so one member's preference cannot be what decides. [localPreference] is
 * `AppSettings.autoplay` and applies everywhere else.
 *
 * Shared by the playback service and by every surface that draws the toggle,
 * because they went their own ways once and the result was a button that lied:
 * the player read the local preference while the service obeyed the party's, so
 * a listener could sit under "AutoPlay on" getting no suggestions at all, press
 * it, and watch the label stay exactly as it was.
 */
fun autoplayEnabledFor(party: ListenTogether.State, localPreference: Boolean): Boolean =
    if (party.inParty) party.playback.autoplayEnabled else localPreference

/**
 * The one device in a party that tops the queue up, or null if there is none.
 *
 * Everybody runs this over the same membership and gets the same answer, which
 * is what stops five phones appending five different sets of suggestions to one
 * queue. The host supplies while it is connected; otherwise the lowest member id
 * takes over, chosen for being stable rather than for meaning anything.
 *
 * Except in a party locked to its host, where there is no stand-in. The server
 * refuses a `queueAdd` from a listener outright — `host_only`, whatever the
 * listener believes it is doing — so electing one produced a control that was
 * always refused, an error on that listener's phone and suggestions for nobody.
 * Returning null instead lets AutoPlay wait for the host, which is what the
 * party's own policy already says should happen.
 */
fun autoplaySupplierId(party: ListenTogether.State): String? {
    if (!party.inParty) return null
    val host = party.members.firstOrNull { it.isHost && it.connected }?.memberId
    if (party.hostOnlyControl) return host
    return host ?: party.members.asSequence()
        .filter { it.connected }
        .minByOrNull { it.memberId }
        ?.memberId
}

/**
 * Whether AutoPlay should forget its last seed and try the current track again.
 *
 * A completed load normally leaves its seed behind to de-duplicate the several
 * player callbacks caused by one queue edit. If that edit leaves the current
 * track with nothing after it, however, the seed is no longer useful: keeping
 * it would make an enabled AutoPlay queue stay empty forever.
 */
fun autoplayQueueNeedsRefresh(
    enabled: Boolean,
    repeatAll: Boolean,
    currentIndex: Int,
    itemCount: Int,
    loadInProgress: Boolean,
): Boolean = enabled &&
    !repeatAll &&
    !loadInProgress &&
    currentIndex >= 0 &&
    currentIndex == itemCount - 1

/**
 * Finds the YouTube id that should seed AutoPlay for a song. Module tracks do not
 * carry YouTube ids, so they are matched on YouTube before the radio request.
 */
suspend fun youtubeSeedFor(song: Song): String? {
    if (SourceRegistry.parseTrackKey(song.videoId) == null &&
        song.videoId.isNotBlank() &&
        !song.videoId.startsWith("content://") &&
        !song.videoId.startsWith("file://")
    ) {
        return song.videoId
    }
    val target = TrackMatcher.targetOf(song)
    for (query in TrackMatcher.queries(target)) {
        val candidates = YtMusicRepository.search(query, SearchFilter.SONGS)
            .getOrNull()
            ?.filterIsInstance<SearchResult.Track>()
            ?.map { it.song }
            .orEmpty()
        val matched = TrackMatcher.best(candidates, target) ?: candidates.firstOrNull()
        if (matched != null && matched.videoId.isNotBlank()) {
            return matched.videoId
        }
    }
    return null
}

/**
 * Loads, de-duplicates and resolves one AutoPlay batch. The playback service is
 * the only caller for the AutoPlay toggle; the player UI's explicit radio start
 * uses this same helper for its initial station batch.
 */
suspend fun loadAutoplayTracks(
    existing: List<Song>,
    seedSong: Song,
    limit: Int = MAX_QUEUED_AUTOPLAY,
): Result<List<Song>> {
    val seed = youtubeSeedFor(seedSong)
    var lastError: Throwable? = null
    var extra = emptyList<Song>()

    if (seed != null) {
        val radioResult = YtMusicRepository.radio(seed)
        val related = radioResult.getOrElse {
            lastError = it
            emptyList()
        }
        if (related.isNotEmpty()) {
            extra = QueueBuilder.extend(existing, related, limit)
        }
    }

    // Fallback if RDAMVM radio returned only the seed song or failed (e.g. non-music video ID or catalogue track)
    if (extra.isEmpty()) {
        val queries = listOfNotNull(
            "${seedSong.title} ${seedSong.artist}".trim().takeIf { it.isNotBlank() },
            seedSong.artist.trim().takeIf { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) },
            seedSong.title.trim().takeIf { it.isNotBlank() },
        ).distinct()

        for (query in queries) {
            val searchTracks = YtMusicRepository.search(query, SearchFilter.SONGS)
                .getOrNull()
                ?.filterIsInstance<SearchResult.Track>()
                ?.map { it.song }
                .orEmpty()
            if (searchTracks.isEmpty()) continue

            // Try seeding radio from the first canonical YouTube Music song match if different from initial seed
            val altSeed = searchTracks.firstOrNull { it.videoId.isNotBlank() && it.videoId != seed }?.videoId
            if (altSeed != null) {
                val altRelated = YtMusicRepository.radio(altSeed).getOrNull().orEmpty()
                if (altRelated.isNotEmpty()) {
                    extra = QueueBuilder.extend(existing, altRelated, limit)
                    if (extra.isNotEmpty()) break
                }
            }

            extra = QueueBuilder.extend(existing, searchTracks, limit)
            if (extra.isNotEmpty()) break
        }
    }

    if (extra.isEmpty()) {
        return lastError?.let { Result.failure(it) } ?: Result.success(emptyList())
    }

    return Result.success(extra.map {
        it.copy(
            radioName = seedSong.radioName,
            playbackSource = seedSong.playbackSource,
            playbackSourceType = seedSong.playbackSourceType,
            playbackSourceId = seedSong.playbackSourceId,
        ).asQueueEntry(QueueTier.AUTOPLAY)
    })
}
