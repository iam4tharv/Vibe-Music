package com.music.vibe.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.music.vibe.data.model.Song
import com.music.vibe.data.podcast.ItunesShow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

/**
 * The user's podcast state: liked shows, episodes saved for later, and the
 * recently played shows / episodes that populate the "Continue" shelf.
 *
 * Persisted in a dedicated SharedPreferences file so it survives restarts
 * without touching the main song database.
 */
object PodcastLibrary {

    private const val PREF_FILE = "bitchord_podcast_library"
    private const val KEY_LIKED = "liked_shows"
    private const val KEY_LATER = "episodes_for_later"
    private const val KEY_LIKED_EP = "liked_episodes"
    private const val KEY_RECENT = "recent_shows"
    private const val KEY_RECENT_EP = "recent_episodes"
    private const val RECENT_CAP = 30
    /**
     * How many played episodes are remembered.
     *
     * Fifty, because the "Continue listening" page behind the shelf's arrow
     * is the whole history the listener can reach back into — and a shelf
     * that keeps twelve of them is a shelf that has forgotten more than it
     * shows.
     */
    private const val RECENT_EP_CAP = 50

    private lateinit var prefs: SharedPreferences

    // collectionId -> JSONObject{collectionId, name, artist, artwork, feedUrl}
    private val liked = LinkedHashMap<String, JSONObject>()

    // url (videoId) -> JSONObject{url, title, show, artwork}
    private val later = LinkedHashMap<String, JSONObject>()

    // url (videoId) -> JSONObject{url, title, show, artwork}
    private val likedEps = LinkedHashMap<String, JSONObject>()

    // collectionId -> JSONObject{collectionId, name, artwork, feedUrl, lastPlayedMs}
    private val recent = LinkedHashMap<String, JSONObject>()

    // url (videoId) -> JSONObject{url, title, show, artwork, collectionId, feedUrl, lastPlayedMs}
    private val recentEps = LinkedHashMap<String, JSONObject>()

    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PodcastLibraryWriter").apply { isDaemon = true }
    }
    private val savePending = AtomicBoolean(false)

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        loadList(KEY_LIKED).forEach { o -> o.optString("collectionId").takeIf { it.isNotBlank() }?.let { liked[it] = o } }
        loadList(KEY_LATER).forEach { o -> o.optString("url").takeIf { it.isNotBlank() }?.let { later[it] = o } }
        loadList(KEY_LIKED_EP).forEach { o -> o.optString("url").takeIf { it.isNotBlank() }?.let { likedEps[it] = o } }
        loadList(KEY_RECENT).forEach { o -> o.optString("collectionId").takeIf { it.isNotBlank() }?.let { recent[it] = o } }
        loadList(KEY_RECENT_EP).forEach { o -> o.optString("url").takeIf { it.isNotBlank() }?.let { recentEps[it] = o } }
    }

    private fun loadList(key: String): List<JSONObject> = runCatching {
        val arr = JSONArray(prefs.getString(key, null) ?: return emptyList())
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun save() {
        if (!::prefs.isInitialized) return
        if (!savePending.compareAndSet(false, true)) return
        writer.execute {
            savePending.set(false)
            runCatching { writeNow() }
        }
    }

    private fun writeNow() {
        val likedSnap: List<JSONObject>
        val laterSnap: List<JSONObject>
        val likedEpSnap: List<JSONObject>
        val recentSnap: List<JSONObject>
        val recentEpSnap: List<JSONObject>
        synchronized(this) {
            likedSnap = liked.values.toList()
            laterSnap = later.values.toList()
            likedEpSnap = likedEps.values.toList()
            recentSnap = recent.values.toList()
            recentEpSnap = recentEps.values.toList()
        }
        prefs.edit()
            .putString(KEY_LIKED, JSONArray(likedSnap).toString())
            .putString(KEY_LATER, JSONArray(laterSnap).toString())
            .putString(KEY_LIKED_EP, JSONArray(likedEpSnap).toString())
            .putString(KEY_RECENT, JSONArray(recentSnap).toString())
            .putString(KEY_RECENT_EP, JSONArray(recentEpSnap).toString())
            .apply()
    }

    // --- liked shows ---
    @Synchronized
    fun toggleLikedShow(show: ItunesShow) {
        if (liked.containsKey(show.collectionId)) {
            liked.remove(show.collectionId)
        } else {
            liked[show.collectionId] = JSONObject()
                .put("collectionId", show.collectionId)
                .put("name", show.name)
                .put("artist", show.artist)
                .put("artwork", show.artworkUrl ?: "")
                .put("feedUrl", show.feedUrl)
                .put("genre", show.genre ?: "")
                .put("trackCount", show.trackCount)
        }
        save()
    }

    @Synchronized
    fun isLikedShow(collectionId: String): Boolean = liked.containsKey(collectionId)

    @Synchronized
    fun likedShows(): List<JSONObject> = liked.values.toList().reversed()

    @Synchronized
    fun likedItunesShows(): List<ItunesShow> = liked.values.toList().reversed().mapNotNull { o ->
        val id = o.optString("collectionId").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val name = o.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        ItunesShow(
            collectionId = id,
            name = name,
            artist = o.optString("artist"),
            artworkUrl = o.optString("artwork").takeIf { it.isNotBlank() },
            feedUrl = o.optString("feedUrl"),
            genre = o.optString("genre").takeIf { it.isNotBlank() },
            trackCount = o.optInt("trackCount"),
        )
    }

    // --- episodes for later ---
    @Synchronized
    fun toggleEpisodeLater(song: Song) {
        if (later.containsKey(song.videoId)) {
            later.remove(song.videoId)
        } else {
            later[song.videoId] = episodeRecord(song)
        }
        save()
    }

    @Synchronized
    fun isEpisodeLater(url: String): Boolean = later.containsKey(url)

    @Synchronized
    fun laterEpisodes(): List<Song> = later.values.toList().reversed().map { it.toStoredEpisodeSong() }

    /** Take one episode out of "Episodes for later", leaving the rest alone. */
    @Synchronized
    fun removeLaterEpisode(url: String) {
        if (later.remove(url) != null) save()
    }

    // --- liked episodes ---
    /**
     * Like or unlike an episode.
     *
     * A show can be liked from its own page and an episode can be liked from
     * the episode's menu; both are worth keeping, and neither is the other's
     * business — a listener can love a show and skip every episode in it.
     *
     * A liked episode is also an episode put aside: starring it is how a
     * listener says "this one, later", and the shelf that answers that is
     * "Episodes for later". So the star and the shelf are the same act, and
     * unstarring takes the episode back out of the shelf.
     */
    @Synchronized
    fun toggleEpisodeLiked(song: Song) {
        if (likedEps.containsKey(song.videoId)) {
            likedEps.remove(song.videoId)
            later.remove(song.videoId)
        } else {
            val record = episodeRecord(song)
            likedEps[song.videoId] = record
            later[song.videoId] = record
        }
        save()
    }

    @Synchronized
    fun isEpisodeLiked(url: String): Boolean = likedEps.containsKey(url)

    @Synchronized
    fun likedEpisodes(): List<Song> = likedEps.values.toList().reversed().map { it.toStoredEpisodeSong() }

    private fun JSONObject.toStoredEpisodeSong(): Song {
        val videoUrl = optString("podcastVideoUrl").takeIf { it.isNotBlank() }
        val isVid = optBoolean("isVideo", videoUrl != null)
        return Song(
            videoId = optString("url"),
            title = optString("title"),
            artist = optString("show"),
            thumbnailUrl = optString("artwork").takeIf { s -> s.isNotBlank() },
            durationText = optString("durationText").takeIf { s -> s.isNotBlank() },
            publishedDate = optString("publishedDate").takeIf { s -> s.isNotBlank() },
            albumId = optString("albumId").takeIf { s -> s.isNotBlank() },
            albumName = optString("albumName").takeIf { s -> s.isNotBlank() },
            isVideo = isVid,
            isVideoOrigin = isVid,
            podcastVideoUrl = videoUrl,
        )
    }

    private fun episodeRecord(song: Song) = JSONObject()
        .put("url", song.videoId)
        .put("title", song.title)
        .put("show", song.artist)
        .put("artwork", song.thumbnailUrl ?: "")
        .put("durationText", song.durationText ?: "")
        .put("publishedDate", song.publishedDate ?: "")
        .put("albumId", song.albumId ?: "")
        .put("albumName", song.albumName ?: "")
        .put("podcastVideoUrl", song.podcastVideoUrl ?: "")
        .put("isVideo", song.isVideoOrigin)

    // --- recent shows (Continue) ---
    @Synchronized
    fun recordRecentShow(
        collectionId: String,
        name: String,
        artwork: String?,
        feedUrl: String? = null,
        artist: String = "",
        genre: String? = null,
    ) {
        if (collectionId.isBlank()) return
        val existing = recent[collectionId]
        recent.remove(collectionId)
        recent[collectionId] = JSONObject()
            .put("collectionId", collectionId)
            .put("name", name)
            .put("artist", artist.ifBlank { existing?.optString("artist").orEmpty() })
            .put("genre", genre ?: existing?.optString("genre").orEmpty())
            .put("artwork", artwork ?: "")
            .put("feedUrl", feedUrl ?: "")
            .put("lastPlayedMs", System.currentTimeMillis())
        while (recent.size > RECENT_CAP) {
            val eldest = recent.entries.minByOrNull { it.value.optLong("lastPlayedMs") }?.key
            if (eldest != null) recent.remove(eldest) else break
        }
        save()
    }

    @Synchronized
    fun recentShows(): List<JSONObject> = recent.values.sortedByDescending { it.optLong("lastPlayedMs") }

    // --- recent episodes (Continue listening = resume the exact episode) ---
    @Synchronized
    fun recordRecentEpisode(collectionId: String, showName: String, artwork: String?, feedUrl: String?, song: Song) {
        recentEps.remove(song.videoId)
        recentEps[song.videoId] = JSONObject()
            .put("url", song.videoId)
            .put("title", song.title)
            .put("show", showName)
            .put("artwork", artwork ?: "")
            .put("collectionId", collectionId)
            .put("feedUrl", feedUrl ?: "")
            .put("durationText", song.durationText ?: "")
            .put("publishedDate", song.publishedDate ?: "")
            .put("podcastVideoUrl", song.podcastVideoUrl ?: "")
            .put("isVideo", song.isVideoOrigin)
            .put("lastPlayedMs", System.currentTimeMillis())
        while (recentEps.size > RECENT_EP_CAP) {
            val eldest = recentEps.entries.minByOrNull { it.value.optLong("lastPlayedMs") }?.key
            if (eldest != null) recentEps.remove(eldest) else break
        }
        save()
    }

    @Synchronized
    fun recentEpisodes(): List<JSONObject> = recentEps.values.sortedByDescending { it.optLong("lastPlayedMs") }

    /**
     * Take one episode out of "Continue listening".
     *
     * The shelf is a list of what was played, and what was played is not a
     * verdict: a listener who has finished with an episode wants it gone from
     * the shelf, not for the app to keep offering it as the next thing to
     * resume.
     */
    @Synchronized
    fun removeRecentEpisode(url: String) {
        if (recentEps.remove(url) != null) save()
    }

    /**
     * The last episode listened to in one show, newest first.
     *
     * This is what a smart download is built around: the episode the listener
     * is actually on, and the ones that came after it.
     */
    @Synchronized
    fun lastListenedEpisode(collectionId: String): JSONObject? =
        recentEpisodes().firstOrNull { it.optString("collectionId") == collectionId }

    /**
     * Rebuild an [ItunesShow] from what we persisted, so a saved show opens
     * even when the in-memory search cache is cold ("Show not found").
     */
    @Synchronized
    fun showInfo(collectionId: String): ItunesShow? {
        val o = liked[collectionId]
            ?: recent[collectionId]
            ?: recentEps.values.firstOrNull { it.optString("collectionId") == collectionId }
            ?: return null
        val feed = o.optString("feedUrl")
        return ItunesShow(
            collectionId = collectionId,
            name = o.optString("name").ifBlank { o.optString("show") },
            artist = o.optString("artist").ifBlank { o.optString("show") },
            artworkUrl = o.optString("artwork").takeIf { it.isNotBlank() },
            feedUrl = feed,
            genre = null,
            trackCount = 0,
        ).takeIf { it.feedUrl.isNotBlank() }
    }
}
