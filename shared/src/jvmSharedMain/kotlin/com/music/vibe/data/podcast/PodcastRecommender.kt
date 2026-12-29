package com.music.vibe.data.podcast

import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.PodcastEpisodeItem
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.hasPodcastVideo
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

/**
 * YouTube Music-style client-side Podcast recommendation, ranking, and feed
 * personalization engine.
 *
 * Combines live YouTube Music Innertube podcast shelves (when available) with
 * listener signals from liked shows, followed YTM shows, play recency, episode
 * completion progress, saved episodes, and time-of-day context.
 */
object PodcastRecommender {

    data class RecentShowSignal(
        val id: String,
        val name: String,
        val genre: String? = null,
        val artist: String = "",
        val lastPlayedMs: Long = 0L,
        val isLiked: Boolean = false,
    )

    data class RecentEpisodeSignal(
        val song: Song,
        val showId: String = "",
        val showName: String = song.artist,
        val lastPlayedMs: Long = 0L,
        val progressFraction: Float = 0f,
        val isListened: Boolean = false,
        val isLiked: Boolean = false,
        val isSavedForLater: Boolean = false,
    )

    data class UserPodcastSignals(
        val likedShows: List<ItunesShow> = emptyList(),
        val followedYtmShows: List<ShelfItem> = emptyList(),
        val recentShows: List<RecentShowSignal> = emptyList(),
        val recentEpisodes: List<RecentEpisodeSignal> = emptyList(),
        val savedEpisodes: List<Song> = emptyList(),
        val likedEpisodes: List<Song> = emptyList(),
        val musicInterestHints: List<String> = emptyList(),
    )

    data class TasteProfile(
        val genreWeights: Map<String, Double>,
        val tokenWeights: Map<String, Double>,
        val artistWeights: Map<String, Double>,
        val followedShowIds: Set<String>,
        val followedTitlesNormalized: Set<String>,
        val anchorShow: ItunesShow?,
        val hasPersonalHistory: Boolean,
    )

    data class DatedShowEpisode(
        val show: ItunesShow,
        val song: Song,
        val epochMs: Long?,
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "from", "that", "this", "your", "you",
        "podcast", "podcasts", "show", "shows", "daily", "weekly", "episode",
        "episodes", "official", "live", "radio", "network", "media", "audio",
        "news", "present", "presents", "about", "into", "over", "after",
    )

    private val TOPIC_KEYWORDS: Map<String, Set<String>> = mapOf(
        "news" to setOf("news", "daily", "politics", "world", "briefing", "today", "npr", "bbc", "nyt", "global"),
        "technology" to setOf("tech", "technology", "ai", "software", "code", "coding", "gadget", "verge", "developer", "cyber"),
        "true crime" to setOf("crime", "murder", "mystery", "detective", "cold", "case", "forensic", "trial", "criminal"),
        "comedy" to setOf("comedy", "funny", "laugh", "humor", "standup", "banter", "conan", "improv", "joke"),
        "business" to setOf("business", "finance", "money", "market", "startup", "founder", "invest", "economy", "ceo"),
        "science" to setOf("science", "space", "physics", "biology", "neuroscience", "nature", "research", "cosmos", "lab"),
        "health fitness" to setOf("health", "fitness", "wellness", "sleep", "mind", "mental", "nutrition", "huberman", "workout"),
        "sports" to setOf("sports", "nba", "nfl", "soccer", "football", "f1", "formula", "cricket", "tennis", "espn"),
        "history" to setOf("history", "war", "ancient", "empire", "century", "historical", "past", "carlin"),
        "arts" to setOf("arts", "design", "culture", "music", "book", "books", "literature", "creative", "museum"),
        "education" to setOf("education", "learn", "language", "explain", "explained", "course", "university", "stuff"),
        "tv film" to setOf("tv", "film", "movie", "movies", "cinema", "review", "hollywood", "series", "pop"),
    )

    fun buildProfile(
        signals: UserPodcastSignals,
        nowMs: Long = System.currentTimeMillis(),
    ): TasteProfile {
        val genreWeights = LinkedHashMap<String, Double>()
        val tokenWeights = LinkedHashMap<String, Double>()
        val artistWeights = LinkedHashMap<String, Double>()
        val followedIds = HashSet<String>()
        val followedTitles = HashSet<String>()

        fun addTokens(text: String?, weight: Double) {
            if (text.isNullOrBlank() || weight <= 0.0) return
            tokenize(text).forEach { token ->
                tokenWeights[token] = (tokenWeights[token] ?: 0.0) + weight
                TOPIC_KEYWORDS.forEach { (category, keywords) ->
                    if (token in keywords) {
                        genreWeights[category] = (genreWeights[category] ?: 0.0) + weight * 0.65
                    }
                }
            }
        }

        fun addGenre(genre: String?, weight: Double) {
            if (genre.isNullOrBlank() || weight <= 0.0) return
            val norm = normalizeText(genre)
            genreWeights[norm] = (genreWeights[norm] ?: 0.0) + weight
            TOPIC_KEYWORDS.keys.forEach { cat ->
                if (norm.contains(cat) || cat.contains(norm)) {
                    genreWeights[cat] = (genreWeights[cat] ?: 0.0) + weight * 0.85
                }
            }
            addTokens(genre, weight * 0.7)
        }

        signals.likedShows.forEach { show ->
            followedIds += show.collectionId
            followedTitles += normalizeText(show.name)
            addGenre(show.genre, 3.5)
            addTokens(show.name, 2.4)
            val normArtist = normalizeText(show.artist)
            if (normArtist.isNotBlank()) {
                artistWeights[normArtist] = (artistWeights[normArtist] ?: 0.0) + 2.8
            }
        }

        signals.followedYtmShows.forEach { show ->
            show.browseId?.let { followedIds += it }
            followedTitles += normalizeText(show.title)
            addTokens(show.title, 2.2)
            addTokens(show.subtitle, 1.4)
        }

        signals.recentShows.forEach { show ->
            followedIds += show.id
            followedTitles += normalizeText(show.name)
            val ageDays = ((nowMs - show.lastPlayedMs).coerceAtLeast(0L)) / 86_400_000.0
            val decay = exp(-ageDays / 14.0)
            val weight = (if (show.isLiked) 3.0 else 2.2) * decay
            addGenre(show.genre, weight)
            addTokens(show.name, weight * 0.85)
            val normArtist = normalizeText(show.artist)
            if (normArtist.isNotBlank()) {
                artistWeights[normArtist] = (artistWeights[normArtist] ?: 0.0) + weight
            }
        }

        signals.recentEpisodes.forEach { ep ->
            val ageDays = ((nowMs - ep.lastPlayedMs).coerceAtLeast(0L)) / 86_400_000.0
            val decay = exp(-ageDays / 12.0)
            val completionMultiplier = when {
                ep.isListened || ep.progressFraction >= 0.85f -> 1.35
                ep.progressFraction >= 0.10f -> 1.10
                ep.progressFraction > 0f -> 0.85
                else -> 0.90
            }
            val bonus = (if (ep.isLiked) 0.5 else 0.0) + (if (ep.isSavedForLater) 0.4 else 0.0)
            val weight = (1.6 * completionMultiplier + bonus) * decay
            addTokens(ep.showName, weight)
            addTokens(ep.song.title, weight * 0.55)
        }

        (signals.savedEpisodes + signals.likedEpisodes).forEach { ep ->
            addTokens(ep.artist, 1.4)
            addTokens(ep.title, 0.7)
        }

        signals.musicInterestHints.take(15).forEach { hint ->
            addTokens(hint, 0.35)
        }

        val anchor = signals.likedShows.firstOrNull()
            ?: signals.recentShows.firstOrNull { recent ->
                recent.id.isNotBlank() && recent.name.isNotBlank() && !recent.id.startsWith("MPSP")
            }?.let { recent ->
                ItunesShow(
                    collectionId = recent.id,
                    name = recent.name,
                    artist = recent.artist,
                    artworkUrl = null,
                    feedUrl = "",
                    genre = recent.genre,
                    trackCount = 0,
                )
            }

        val hasHistory = signals.likedShows.isNotEmpty() ||
            signals.followedYtmShows.isNotEmpty() ||
            signals.recentShows.isNotEmpty() ||
            signals.recentEpisodes.isNotEmpty()

        return TasteProfile(
            genreWeights = genreWeights,
            tokenWeights = tokenWeights,
            artistWeights = artistWeights,
            followedShowIds = followedIds,
            followedTitlesNormalized = followedTitles,
            anchorShow = anchor,
            hasPersonalHistory = hasHistory,
        )
    }

    /**
     * Ranks episodes for "Continue listening": active unfinished episodes first,
     * weighted by recency and completion state.
     */
    fun rankContinueListening(
        candidates: List<RecentEpisodeSignal>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<PodcastEpisodeItem> {
        if (candidates.isEmpty()) return emptyList()
        return candidates
            .distinctBy { it.song.videoId }
            .sortedByDescending { ep ->
                val ageHours = ((nowMs - ep.lastPlayedMs).coerceAtLeast(0L)) / 3_600_000.0
                val recency = exp(-ageHours / 96.0)
                val resumeMultiplier = when {
                    !ep.isListened && ep.progressFraction in 0.01f..0.89f -> 1.55
                    !ep.isListened -> 1.25
                    else -> 0.45
                }
                val savedBonus = if (ep.isSavedForLater || ep.isLiked) 0.2 else 0.0
                recency * resumeMultiplier + savedBonus
            }
            .map { ep ->
                val showBrowseId = when {
                    ep.showId.startsWith("MPSP") || ep.showId.startsWith("VL") -> ep.showId
                    ep.showId.isNotBlank() -> "itunes:${ep.showId}"
                    else -> ep.song.albumId
                }
                PodcastEpisodeItem(
                    song = ep.song,
                    showBrowseId = showBrowseId,
                    showTitle = ep.showName.ifBlank { ep.song.artist },
                    publishedEpochMs = ep.lastPlayedMs.takeIf { it > 0L },
                    progressFraction = if (ep.isListened) 1f else ep.progressFraction.coerceIn(0f, 1f),
                    isListened = ep.isListened,
                    isSaved = ep.isSavedForLater,
                )
            }
    }

    /**
     * Ranks fresh episodes across followed and trending shows ("New episodes" /
     * "Latest episodes"), balancing recency with show variety so one daily show
     * doesn't crowd out the listener's other shows.
     */
    fun rankLatestEpisodes(
        episodes: List<DatedShowEpisode>,
        profile: TasteProfile,
        progressByVideoId: Map<String, Float> = emptyMap(),
        listenedVideoIds: Set<String> = emptySet(),
        savedVideoIds: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = 24,
    ): List<PodcastEpisodeItem> {
        if (episodes.isEmpty()) return emptyList()
        data class ScoredEpisode(
            val item: PodcastEpisodeItem,
            val baseScore: Double,
            val showKey: String,
        )

        val scored = episodes
            .distinctBy { it.song.videoId }
            .map { ep ->
                val epoch = ep.epochMs ?: (nowMs - 30L * 86_400_000L)
                val ageDays = ((nowMs - epoch).coerceAtLeast(0L)) / 86_400_000.0
                val recency = exp(-ageDays / 10.0)
                val followed = ep.show.collectionId in profile.followedShowIds ||
                    normalizeText(ep.show.name) in profile.followedTitlesNormalized
                val showBoost = if (followed) 1.35 else 1.0
                val isListened = ep.song.videoId in listenedVideoIds
                val progress = if (isListened) 1f else (progressByVideoId[ep.song.videoId] ?: 0f)
                val completionPenalty = if (isListened) 0.55 else if (progress > 0.02f) 1.15 else 1.0
                val base = (recency * 0.72 + 0.28) * showBoost * completionPenalty

                val item = PodcastEpisodeItem(
                    song = ep.song,
                    showBrowseId = "itunes:${ep.show.collectionId}",
                    showTitle = ep.show.name,
                    publishedEpochMs = ep.epochMs,
                    progressFraction = progress.coerceIn(0f, 1f),
                    isListened = isListened,
                    isSaved = ep.song.videoId in savedVideoIds,
                )
                ScoredEpisode(
                    item = item,
                    baseScore = base,
                    showKey = ep.show.collectionId.ifBlank { normalizeText(ep.show.name) },
                )
            }
            .sortedByDescending { it.baseScore }
            .toMutableList()

        // Rerank greedily with gentle per-show diminishing factor so 3+ different
        // shows stay represented in the top column of "New episodes".
        val result = ArrayList<PodcastEpisodeItem>(limit.coerceAtMost(scored.size))
        val showCounts = HashMap<String, Int>()
        while (scored.isNotEmpty() && result.size < limit) {
            var bestIdx = 0
            var bestAdjusted = Double.NEGATIVE_INFINITY
            for (i in scored.indices) {
                val cand = scored[i]
                val count = showCounts[cand.showKey] ?: 0
                val diversityMultiplier = 1.0 / (1.0 + 0.40 * count)
                val adjusted = cand.baseScore * diversityMultiplier
                if (adjusted > bestAdjusted) {
                    bestAdjusted = adjusted
                    bestIdx = i
                }
            }
            val picked = scored.removeAt(bestIdx)
            showCounts[picked.showKey] = (showCounts[picked.showKey] ?: 0) + 1
            result += picked.item
        }
        return result
    }

    /**
     * Ranks podcast categories dynamically using the listener's profile plus
     * time-of-day priors (News/Tech/Business in the morning; Comedy/True Crime/
     * History/Arts in the evening).
     */
    fun rankCategories(
        categories: List<Pair<String, String>>,
        profile: TasteProfile,
        hourOfDay: Int,
    ): List<Pair<String, String>> {
        val todBoost = timeOfDayCategoryBoosts(hourOfDay)
        return categories.withIndex().sortedByDescending { (idx, entry) ->
            val (title, query) = entry
            val normTitle = normalizeText(title)
            val normQuery = normalizeText(query)
            val genreScore = (profile.genreWeights[normQuery] ?: 0.0) +
                (profile.genreWeights[normTitle] ?: 0.0)
            val tokenScore = tokenize("$title $query").sumOf { profile.tokenWeights[it] ?: 0.0 } * 0.4
            val tod = todBoost[normQuery] ?: 0.0
            val baselinePrior = (categories.size - idx) * 0.03
            genreScore * 1.5 + tokenScore + tod + baselinePrior
        }.map { it.value }
    }

    /**
     * Scores and orders candidate shows for "Recommended podcasts", prioritizing
     * personal affinity, fresh non-followed discoveries, and creator diversity.
     */
    fun recommendShows(
        candidates: List<ItunesShow>,
        profile: TasteProfile,
        hourOfDay: Int,
        excludeFollowed: Boolean = true,
        limit: Int = 20,
    ): List<ItunesShow> {
        if (candidates.isEmpty()) return emptyList()
        val todBoost = timeOfDayCategoryBoosts(hourOfDay)
        data class ScoredShow(val show: ItunesShow, val score: Double, val artistKey: String)

        val deduped = candidates.distinctBy { it.collectionId }
        val filtered = if (excludeFollowed && profile.followedShowIds.isNotEmpty()) {
            val fresh = deduped.filterNot { show ->
                show.collectionId in profile.followedShowIds ||
                    normalizeText(show.name) in profile.followedTitlesNormalized
            }
            if (fresh.size >= (limit / 2).coerceAtLeast(6)) fresh else deduped
        } else {
            deduped
        }

        val scored = filtered.mapIndexed { idx, show ->
            val genreNorm = normalizeText(show.genre.orEmpty())
            val genreScore = profile.genreWeights[genreNorm] ?: TOPIC_KEYWORDS.entries.firstOrNull { (cat, keys) ->
                genreNorm.contains(cat) || tokenize(show.name).any { it in keys }
            }?.let { profile.genreWeights[it.key] } ?: 0.0

            val tokens = tokenize("${show.name} ${show.artist} ${show.genre.orEmpty()}")
            val tokenOverlap = tokens.sumOf { profile.tokenWeights[it] ?: 0.0 }.coerceAtMost(8.0)

            val artistNorm = normalizeText(show.artist)
            val artistAffinity = profile.artistWeights[artistNorm] ?: 0.0

            val depthBoost = ln((show.trackCount.coerceAtLeast(0) + 1).toDouble()) * 0.22
            val chartPrior = ((filtered.size - idx).toDouble() / filtered.size.coerceAtLeast(1)) * 0.75
            val tod = TOPIC_KEYWORDS.entries.sumOf { (cat, keys) ->
                val matches = genreNorm.contains(cat) || tokens.any { it in keys }
                if (matches) (todBoost[cat] ?: 0.0) else 0.0
            }
            val alreadyFollowedPenalty = if (
                show.collectionId in profile.followedShowIds ||
                normalizeText(show.name) in profile.followedTitlesNormalized
            ) -2.5 else 0.45

            val score = genreScore * 1.45 +
                tokenOverlap * 0.85 +
                artistAffinity * 1.1 +
                depthBoost +
                chartPrior +
                tod +
                alreadyFollowedPenalty

            ScoredShow(show, score, artistNorm.ifBlank { show.collectionId })
        }.sortedByDescending { it.score }

        val picked = ArrayList<ItunesShow>(limit.coerceAtMost(scored.size))
        val artistCounts = HashMap<String, Int>()
        val overflow = ArrayList<ItunesShow>()
        for (entry in scored) {
            if (picked.size >= limit) break
            val count = artistCounts[entry.artistKey] ?: 0
            if (count < 2) {
                picked += entry.show
                artistCounts[entry.artistKey] = count + 1
            } else {
                overflow += entry.show
            }
        }
        if (picked.size < limit && overflow.isNotEmpty()) {
            picked.addAll(overflow.take(limit - picked.size))
        }
        return picked
    }

    /**
     * Merges YouTube Music's live Innertube podcast shelves (if any) with the
     * client-side personalized shelves cleanly, eliminating duplicate shelves.
     */
    fun mergeYtmAndCatalogShelves(
        ytmShelves: List<HomeShelf>,
        personalizedShelves: List<HomeShelf>,
    ): List<HomeShelf> {
        if (ytmShelves.isEmpty()) return personalizedShelves
        if (personalizedShelves.isEmpty()) return ytmShelves
        val out = ArrayList<HomeShelf>(ytmShelves.size + personalizedShelves.size)
        val seenTitles = HashSet<String>()
        val seenKeys = HashSet<String>()

        fun addIfDistinct(shelf: HomeShelf) {
            val cleanItems = shelf.items.filter { item ->
                val normTitle = normalizeText(item.title)
                normTitle.isNotBlank()
            }
            if (cleanItems.isEmpty()) return
            val titleKey = normalizeText(shelf.title)
            if (!seenTitles.add(titleKey)) return
            val itemKeys = cleanItems.mapNotNullTo(HashSet()) { it.browseId ?: it.videoId ?: normalizeText(it.title) }
            val overlap = itemKeys.count { it in seenKeys }
            if (itemKeys.size >= 4 && overlap >= (itemKeys.size * 0.7)) return
            seenKeys.addAll(itemKeys)
            out += shelf.copy(items = cleanItems)
        }

        // Put personalized anchor recommendations alongside YTM's feed seamlessly.
        val ytmFirst = ytmShelves.take(2)
        val ytmRest = ytmShelves.drop(2)
        ytmFirst.forEach(::addIfDistinct)
        personalizedShelves.take(2).forEach(::addIfDistinct)
        ytmRest.forEach(::addIfDistinct)
        personalizedShelves.drop(2).forEach(::addIfDistinct)
        return out
    }

    private fun timeOfDayCategoryBoosts(hourOfDay: Int): Map<String, Double> = when (hourOfDay) {
        in 5..10 -> mapOf(
            "news" to 0.90,
            "business" to 0.65,
            "technology" to 0.55,
            "health fitness" to 0.35,
        )
        in 11..16 -> mapOf(
            "technology" to 0.60,
            "science" to 0.55,
            "education" to 0.50,
            "sports" to 0.45,
            "business" to 0.35,
        )
        else -> mapOf(
            "comedy" to 0.80,
            "true crime" to 0.70,
            "history" to 0.50,
            "tv film" to 0.45,
            "arts" to 0.35,
        )
    }

    private fun tokenize(text: String): List<String> =
        normalizeText(text)
            .split(' ')
            .filter { it.length >= 3 && it !in STOP_WORDS }

    private fun normalizeText(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
