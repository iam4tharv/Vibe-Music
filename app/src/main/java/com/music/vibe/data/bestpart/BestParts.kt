package com.music.vibe.data.bestpart

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.music.vibe.data.db.VibeDatabase
import com.music.vibe.data.innertube.Innertube
import com.music.vibe.data.lyrics.LyricLine
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.isPodcastOrAudiobook
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.playback.smart.AnalysisStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Orchestrates on-device "Best Part" resolution, asymmetric heatmap caching,
 * background queue prefetch, synced-lyrics refinement, and per-song custom
 * listener overrides.
 *
 * All timestamps stored and exposed in [current] live in the song's **lyrics
 * timeline** so they remain aligned with synced lyrics whenever `lyricsOffsetMs`
 * changes.
 */
object BestParts {
    private const val TAG = "BestParts"
    private const val MINE_PREFS_NAME = "best_part_mine"

    private const val VALID_TTL_MS = 30L * 24 * 60 * 60 * 1000 // 30 days
    private const val EMPTY_TTL_MS = 7L * 24 * 60 * 60 * 1000 // 7 days

    private const val START_PLAY_WAIT_MS = 3_000L
    private const val START_POLL_MS = 150L
    private const val ACTIVE_FETCH_TIMEOUT_MS = 10_000L
    private const val PREFETCH_TIMEOUT_MS = 15_000L
    private const val PLAY_FROM_BEST_TIMEOUT_MS = 5_000L
    private const val PREFETCH_COUNT = 2
    private const val MAX_LYRICS_CACHE = 32

    private val YT_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val overrideMapSerializer = MapSerializer(String.serializer(), Long.serializer())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var minePrefs: SharedPreferences? = null

    @Volatile
    private var analysisStore: AnalysisStore? = null

    @Volatile
    private var activeVideoId: String? = null

    @Volatile
    private var activeDurationMs: Long = 0L

    private val heatCache = ConcurrentHashMap<String, Heatmap>()
    private val noneCache = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = ConcurrentHashMap<String, Deferred<Heatmap?>>()
    private val lyricsCache = ConcurrentHashMap<String, List<LyricLine>>()

    private val _current = MutableStateFlow<BestPartCurrent?>(null)
    val current: StateFlow<BestPartCurrent?> = _current.asStateFlow()

    private val _mineVersion = MutableStateFlow(0)
    val mineVersion: StateFlow<Int> = _mineVersion.asStateFlow()

    @Volatile
    private var songJob: Job? = null

    @Volatile
    private var prefetchJob: Job? = null

    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
        }
        if (minePrefs == null) {
            minePrefs = app.getSharedPreferences(MINE_PREFS_NAME, Context.MODE_PRIVATE)
        }
        if (analysisStore == null) {
            analysisStore = AnalysisStore { app.filesDir }
        }
        scope.launch {
            val now = System.currentTimeMillis()
            database()?.heatmapDao?.deleteExpired(
                validCutoffMs = now - VALID_TTL_MS,
                emptyCutoffMs = now - EMPTY_TTL_MS,
            )
        }
    }

    private fun database(): VibeDatabase? =
        VibeDatabase.peekInstance() ?: appContext?.let { VibeDatabase.getInstance(it) }

    private fun prefs(): SharedPreferences? = minePrefs

    /**
     * Returns true when [song] is eligible for a YouTube heatmap fetch.
     * Skips local-only files without a YouTube video id and live streams.
     */
    fun hasHeat(song: Song): Boolean {
        if (song.isPodcastOrAudiobook) return false
        if (!YT_VIDEO_ID.matches(song.videoId)) return false
        if (isLiveTrack(song)) return false
        return true
    }

    /** True when [song] is eligible for "Play from the best part" actions. */
    fun isEligibleForBestPart(song: Song): Boolean {
        if (song.isPodcastOrAudiobook) return false
        if (isLiveTrack(song)) return false
        val parsedDur = parseDurationMs(song.durationText)
        if (parsedDur > 0L && parsedDur < BestPart.MIN_SONG_MS) return false
        return hasHeat(song) || mine(song.videoId) != null || !lyricsCache[song.videoId].isNullOrEmpty()
    }

    fun isLiveTrack(song: Song): Boolean {
        val dur = song.durationText?.trim() ?: return false
        return dur.equals("LIVE", ignoreCase = true)
    }

    /** Reads the listener's saved override for [songId] in the lyrics timeline, or null. */
    fun mine(songId: String): Long? {
        val p = prefs() ?: return null
        if (!p.contains(songId)) return null
        return p.getLong(songId, -1L).takeIf { it >= 0L }
    }

    /**
     * Saves or clears the listener's custom best-part timestamp (in the song's lyrics timeline).
     * Immediately updates [current] when [song] is the active track.
     */
    fun setMine(song: Song, ms: Long?, durationMs: Long = 0L, positionMs: Long = 0L) {
        val p = prefs() ?: return
        val clamped = ms?.coerceAtLeast(0L)
        p.edit().apply {
            if (clamped == null) remove(song.videoId) else putLong(song.videoId, clamped)
        }.apply()
        _mineVersion.value = _mineVersion.value + 1

        if (activeVideoId == song.videoId) {
            val dur = if (durationMs > 0L) durationMs else activeDurationMs
            val heat = heatCache[song.videoId]
            val auto = automaticStart(song, heat, dur)
            val prev = _current.value?.takeIf { it.videoId == song.videoId }
            val resolved = clamped ?: auto
            _current.value = resolved?.let {
                BestPartCurrent(
                    videoId = song.videoId,
                    startMs = it,
                    isMine = clamped != null,
                    knownAtMs = prev?.knownAtMs ?: positionMs.coerceAtLeast(0L),
                    hasAutomatic = auto != null,
                )
            }
        }
    }

    /** Computes the automatic (non-override) highlight for [song], optionally fetching the heatmap. */
    suspend fun automaticMs(song: Song, durationMs: Long = 0L, fetch: Boolean = false): Long? {
        val heat = if (hasHeat(song)) heatmap(song.videoId, fetch = fetch) else null
        return automaticStart(song, heat, durationMs)
    }

    /**
     * Resolves a heatmap through memory -> SQLite -> YouTube desktop WEB `next`.
     * Transient network failures return null without writing a negative cache entry.
     */
    suspend fun heatmap(videoId: String, fetch: Boolean = true): Heatmap? {
        if (!YT_VIDEO_ID.matches(videoId)) return null
        heatCache[videoId]?.let { return it }
        if (videoId in noneCache) return null

        val now = System.currentTimeMillis()
        val stored = withContext(Dispatchers.IO) { database()?.heatmapDao?.get(videoId) }
        if (stored != null) {
            val isEmpty = stored.intensity.isEmpty() || stored.segmentMs <= 0L
            val ttl = if (isEmpty) EMPTY_TTL_MS else VALID_TTL_MS
            if (now - stored.fetchedAt < ttl) {
                if (isEmpty) {
                    noneCache.add(videoId)
                    return null
                }
                val decoded = Heatmap.decode(stored.segmentMs, stored.intensity)
                if (decoded != null) {
                    heatCache[videoId] = decoded
                    return decoded
                }
            }
        }

        if (!fetch) return null

        val existing = inFlight[videoId]
        val deferred = if (existing != null && existing.isActive) {
            existing
        } else {
            val created = scope.async { fetchAndCacheHeatmap(videoId) }
            inFlight.putIfAbsent(videoId, created)?.takeIf { it.isActive } ?: created
        }
        return try {
            deferred.await()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "heatmap($videoId) await failed: ${t.message}")
            null
        }
    }

    private suspend fun fetchAndCacheHeatmap(videoId: String): Heatmap? {
        return try {
            val fetched = Innertube.heatmap(videoId)
            val now = System.currentTimeMillis()
            if (fetched != null) {
                heatCache[videoId] = fetched
                noneCache.remove(videoId)
                database()?.heatmapDao?.upsert(
                    videoId = videoId,
                    segmentMs = fetched.segmentMs,
                    intensity = fetched.encode(),
                    fetchedAt = now,
                )
            } else {
                noneCache.add(videoId)
                database()?.heatmapDao?.upsert(
                    videoId = videoId,
                    segmentMs = 0L,
                    intensity = "",
                    fetchedAt = now,
                )
            }
            fetched
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            // Do NOT poison SQLite or noneCache on transient network/HTTP errors.
            Log.w(TAG, "heatmap fetch failed for $videoId (not cached): ${t.message}")
            null
        } finally {
            inFlight.remove(videoId)
        }
    }

    /**
     * Computes the best-part timestamp (lyrics timeline) for [song] given an
     * already-loaded [heat] and optional listener override [own].
     */
    fun startFor(
        song: Song,
        heat: Heatmap?,
        own: Long? = mine(song.videoId),
        durationMs: Long = 0L,
    ): Long? {
        if (own != null) return own
        return automaticStart(song, heat, durationMs)
    }

    private fun automaticStart(song: Song, heat: Heatmap?, durationMs: Long): Long? {
        val dur = effectiveDurationMs(song, heat, durationMs)
        val lines = lyricsCache[song.videoId].orEmpty()
        val lineStarts = timedLineStarts(lines)
        val tempo = tempoFor(song.videoId)

        val peak = heat?.let { BestPart.peakMs(it, dur) }
        if (peak != null) {
            return BestPart.snap(peak, lineStarts, tempo)
        }

        val chorus = BestPart.chorusMs(lines, dur)
        if (chorus != null) {
            return BestPart.snap(chorus, lineStarts, tempo)
        }
        return null
    }

    /**
     * Called when playback transitions to [song].
     *
     * Immediately publishes any saved override, then waits up to 3 seconds for
     * playback to actually start before fetching a heatmap (10 s timeout), guarding
     * against stale track transitions.
     */
    fun onSongStarted(
        song: Song,
        currentSongId: () -> String?,
        isPlaying: () -> Boolean,
        positionMs: () -> Long,
        durationMs: () -> Long,
    ) {
        songJob?.cancel()
        activeVideoId = song.videoId
        activeDurationMs = durationMs().coerceAtLeast(parseDurationMs(song.durationText))

        if (song.isPodcastOrAudiobook) {
            _current.value = null
            return
        }

        val own = mine(song.videoId)
        val cachedHeat = heatCache[song.videoId]
        val cachedAuto = automaticStart(song, cachedHeat, activeDurationMs)
        val immediate = own ?: cachedAuto

        _current.value = immediate?.let {
            BestPartCurrent(
                videoId = song.videoId,
                startMs = it,
                isMine = own != null,
                knownAtMs = positionMs().coerceAtLeast(0L),
                hasAutomatic = cachedAuto != null,
            )
        }

        if (!hasHeat(song)) return
        if (cachedHeat != null || song.videoId in noneCache) return

        songJob = scope.launch {
            // Wait up to 3 seconds for actual playback so rapid skips do not spam network requests.
            // Player callbacks read Media3/ExoPlayer state, which must execute on the main thread.
            var waited = 0L
            while (waited < START_PLAY_WAIT_MS) {
                val (currentId, playing) = withContext(Dispatchers.Main.immediate) {
                    currentSongId() to isPlaying()
                }
                if (currentId != song.videoId) return@launch
                if (playing) break
                delay(START_POLL_MS)
                waited += START_POLL_MS
            }
            if (withContext(Dispatchers.Main.immediate) { currentSongId() } != song.videoId) {
                return@launch
            }

            val heat = withTimeoutOrNull(ACTIVE_FETCH_TIMEOUT_MS) {
                heatmap(song.videoId, fetch = true)
            }
            val (postFetchId, liveDurationMs, livePositionMs) = withContext(Dispatchers.Main.immediate) {
                Triple(
                    currentSongId(),
                    durationMs(),
                    positionMs().coerceAtLeast(0L),
                )
            }
            if (postFetchId != song.videoId) return@launch

            val dur = liveDurationMs.coerceAtLeast(activeDurationMs)
            if (dur > 0L) activeDurationMs = dur
            val latestOwn = mine(song.videoId)
            val auto = automaticStart(song, heat, dur)
            val resolved = latestOwn ?: auto
            if (resolved != null) {
                val existing = _current.value?.takeIf { it.videoId == song.videoId }
                _current.value = BestPartCurrent(
                    videoId = song.videoId,
                    startMs = resolved,
                    isMine = latestOwn != null,
                    knownAtMs = existing?.knownAtMs ?: livePositionMs,
                    hasAutomatic = auto != null,
                )
            }
        }
    }

    /** Clears active track state when playback stops completely. */
    fun onPlaybackCleared() {
        songJob?.cancel()
        prefetchJob?.cancel()
        activeVideoId = null
        activeDurationMs = 0L
        _current.value = null
    }

    /**
     * Warms up heatmaps for up to the next 2 eligible queue tracks in the background.
     * Skips when on a metered/data-saver connection or when a track is already cached.
     */
    fun prefetch(upcoming: List<Song>) {
        prefetchJob?.cancel()
        if (upcoming.isEmpty()) return
        if (AppSettings.meteredConnection.value == true) return
        val targets = upcoming.filter { hasHeat(it) }.distinctBy { it.videoId }.take(PREFETCH_COUNT)
        if (targets.isEmpty()) return

        prefetchJob = scope.launch {
            for (song in targets) {
                if (AppSettings.meteredConnection.value == true) break
                if (heatCache.containsKey(song.videoId) || song.videoId in noneCache) continue
                withTimeoutOrNull(PREFETCH_TIMEOUT_MS) {
                    heatmap(song.videoId, fetch = true)
                }
            }
        }
    }

    /**
     * Called when synced lyrics finish loading for [song].
     * Re-snaps any existing heatmap onset to a lyric line start, or activates the
     * synced-lyrics chorus fallback when no heatmap is available.
     */
    fun refine(
        song: Song,
        lines: List<LyricLine>,
        durationMs: Long,
        positionMs: () -> Long,
    ) {
        if (song.isPodcastOrAudiobook || lines.isEmpty()) return
        if (lyricsCache.size >= MAX_LYRICS_CACHE && !lyricsCache.containsKey(song.videoId)) {
            lyricsCache.keys.firstOrNull()?.let { lyricsCache.remove(it) }
        }
        lyricsCache[song.videoId] = lines

        if (activeVideoId != song.videoId) return
        val dur = durationMs.coerceAtLeast(activeDurationMs)
        if (dur > 0L) activeDurationMs = dur

        scope.launch {
            val heat = heatmap(song.videoId, fetch = false)
            if (activeVideoId != song.videoId) return@launch

            val own = mine(song.videoId)
            val auto = automaticStart(song, heat, dur)
            val existing = _current.value?.takeIf { it.videoId == song.videoId }
            val resolved = own ?: auto ?: return@launch
            val knownAt = existing?.knownAtMs ?: withContext(Dispatchers.Main.immediate) {
                positionMs().coerceAtLeast(0L)
            }

            _current.value = BestPartCurrent(
                videoId = song.videoId,
                startMs = resolved,
                isMine = own != null,
                knownAtMs = knownAt,
                hasAutomatic = auto != null,
            )
        }
    }

    /**
     * Resolves the best-part timestamp (in lyrics timeline) for the "Play from the best part"
     * track menu action, with a bounded 5-second timeout.
     */
    suspend fun resolveForPlay(song: Song, durationMs: Long = 0L): Long? {
        mine(song.videoId)?.let { return it }
        if (!hasHeat(song)) {
            return automaticStart(song, heat = null, durationMs = durationMs)
        }
        val heat = withTimeoutOrNull(PLAY_FROM_BEST_TIMEOUT_MS) {
            heatmap(song.videoId, fetch = true)
        }
        return automaticStart(song, heat, durationMs)
    }

    /** Serializes all saved user overrides (`videoId -> ms`) for [Backup]. */
    fun exportJson(): String? {
        val p = prefs() ?: return null
        val map = LinkedHashMap<String, Long>()
        for ((key, value) in p.all) {
            val ms = (value as? Number)?.toLong() ?: continue
            if (key.isNotBlank() && ms >= 0L) map[key] = ms
        }
        if (map.isEmpty()) return null
        return runCatching { json.encodeToString(overrideMapSerializer, map) }.getOrNull()
    }

    /** Restores saved user overrides (`videoId -> ms`) from [Backup]. */
    fun importJson(raw: String?) {
        val p = prefs() ?: return
        if (raw.isNullOrBlank()) return
        val decoded = runCatching { json.decodeFromString(overrideMapSerializer, raw) }.getOrNull()
            ?: return
        p.edit().apply {
            clear()
            for ((videoId, ms) in decoded) {
                if (videoId.isNotBlank() && ms >= 0L) putLong(videoId, ms)
            }
        }.apply()
        _mineVersion.value = _mineVersion.value + 1
    }

    private fun effectiveDurationMs(song: Song, heat: Heatmap?, durationMs: Long): Long {
        if (durationMs > 0L) return durationMs
        val fromText = parseDurationMs(song.durationText)
        if (fromText > 0L) return fromText
        return heat?.durationMs ?: 0L
    }

    private fun timedLineStarts(lines: List<LyricLine>): List<Long> {
        val timed = lines.filter { !it.isGap && it.timeMs >= 0L && it.text.isNotBlank() }
        if (timed.none { it.timeMs > 0L }) return emptyList()
        return timed.map { it.timeMs }
    }

    private fun tempoFor(videoId: String): BestPart.Tempo? {
        val analysis = runCatching { analysisStore?.load(videoId) }.getOrNull() ?: return null
        if (!analysis.isUsable || analysis.bpm <= 0.0) return null
        val periodMs = if (analysis.beatInterval > 0.0) {
            analysis.beatInterval * 1000.0
        } else {
            60_000.0 / analysis.bpm
        }
        val firstBeatMs = (analysis.firstBeat * 1000.0).toLong().coerceAtLeast(0L)
        val steady = analysis.beatConfidence >= 0.45
        return BestPart.Tempo(
            bpm = analysis.bpm.toFloat(),
            periodMs = periodMs,
            firstBeatMs = firstBeatMs,
            steady = steady,
        )
    }

    internal fun parseDurationMs(durationText: String?): Long {
        val clean = durationText?.trim().orEmpty()
        if (clean.isEmpty()) return 0L
        val parts = clean.split(':').map { it.trim().toLongOrNull() ?: return 0L }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1_000L
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1_000L
            else -> 0L
        }
    }
}
