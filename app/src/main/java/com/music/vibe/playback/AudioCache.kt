package com.music.vibe.playback

import android.content.Context
import android.media.MediaDataSource
import android.net.Uri
import android.os.SystemClock
import com.music.vibe.data.TrackLog
import com.music.vibe.playback.smart.AutomixAnalysisSource
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import java.io.IOException
import com.music.vibe.data.innertube.StreamResolver
import com.music.vibe.data.model.Song
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.sources.DeviceCodecs
import com.music.vibe.data.sources.SourceKind
import com.music.vibe.data.sources.SourceRegistry
import com.music.vibe.data.sources.SourceResolver
import com.music.vibe.data.sources.SourceStream
import com.music.vibe.data.sources.TrackMatcher
import com.music.vibe.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * On-disk cache of the audio itself, and the read-ahead that fills it.
 *
 * Two problems, one cache:
 *
 *  - **Seeking.** Everything played is written to disk on the way through, so
 *    seeking back is always a file read. Seeking *forward* past what the
 *    player has buffered is the gap, and it closes once a track is on disk in
 *    full — which is why read-ahead fetches whole tracks rather than openings.
 *  - **Track changes.** The next track needs a stream URL resolved (an
 *    Innertube round trip, plus running YouTube's player JavaScript to
 *    de-obfuscate the `n` parameter) before its first byte can even be asked
 *    for. Fetching its opening ahead of time moves all of that off the gap
 *    between songs.
 *
 * The cache is keyed by videoId, not by URL: googlevideo URLs are single-use,
 * expire within hours, and differ between resolves of the same track, so
 * keying on them would cache every track afresh on every play. Because
 * [CacheDataSource] sits *outside* the resolving data source it sees the
 * original `vibemusic://watch?v=<id>` request, and a cache hit never resolves a
 * URL at all.
 */
@UnstableApi
object AudioCache {

    private const val TAG = "VibeMusic"

    /**
     * The disk budget, straight from [AppSettings] — 512MB by default, roughly
     * 150 tracks at the highest bitrate offered, adjustable up to 10GB — or
     * unlimited — from Settings. Least-recently-used entries are dropped past it, so it's a
     * ceiling rather than something the listener has to manage day to day.
     */
    private val evictor = DynamicLruCacheEvictor(AppSettings.DEFAULT_CACHE_LIMIT_BYTES)

    /**
     * How much of the next track to fetch. About 50 seconds at 160kbps — long
     * enough that playback starts instantly and keeps going while the rest
     * streams, without spending the listener's data on a track they may well
     * skip past.
     */
    private const val PRELOAD_BYTES = 1L * 1024 * 1024

    /**
     * Size of each range the whole-track fetch asks for.
     *
     * Ranges, not one long read, because googlevideo paces a continuous
     * response down to roughly playback speed after the first megabyte or so —
     * a track fetched that way finishes caching around the time it finishes
     * playing, which is far too late to be worth anything to a seek. Bounded
     * ranges are served at line rate: two megabytes lands in about a third of a
     * second on this connection, against seventy seconds streamed.
     */
    private const val CHUNK_BYTES = 2L * 1024 * 1024

    /**
     * What [cacheWholeOnce] risks before committing to a whole [CHUNK_BYTES].
     *
     * Sized to answer one question — did this write land at all — as cheaply
     * as that question can be asked, not to be worth anything on its own.
     */
    private const val LOCK_PROBE_BYTES = 64L * 1024

    /**
     * How far into a rendition [cachedPrefixBytes] looks when its real length
     * isn't known yet. Only an upper bound on the answer, so it costs nothing
     * to set well past the half-minute of audio any caller actually wants —
     * eight megabytes covers that even for lossless.
     */
    private const val HEAD_PROBE_BYTES = 8L * 1024 * 1024

    /**
     * What [requestAnalysisHead] asks for when the track's real size can't be
     * had.
     *
     * Twelve seconds of audio is what the head pass needs and four megabytes
     * clears that for anything short of lossless. Only reached when
     * [StreamResolver] cannot say how long the file is, which is rare — it has
     * just resolved the stream — and a blind request is the one case where
     * spending more would be the listener's data spent on a guess.
     */
    private const val MAX_ANALYSIS_HEAD_BYTES = 4L * 1024 * 1024

    /**
     * The most [requestAnalysisHead] will pull for one track when its size *is*
     * known.
     *
     * A bound rather than "the whole file, always": a substituted lossless
     * rendition runs to thirty or forty megabytes, and the analyzer only ever
     * reads the head and the tail. Sixteen covers every YouTube Opus stream in
     * full — a ten-minute track at 160 kbps is twelve — which is the case this
     * exists for.
     *
     * Taking the whole file in one request is also what keeps the entry
     * single-sourced; see [analysisHeadSize].
     */
    private const val MAX_ANALYSIS_TRACK_BYTES = 16L * 1024 * 1024

    /**
     * How long [renditionKeysFor]'s answer is reused. Short enough that a
     * rendition which just started downloading is picked up well inside the
     * several seconds an analysis takes anyway.
     */
    private const val RENDITION_KEYS_TTL_MS = 5_000L

    /** Short debounce after track start so rapid skips never fire preload requests. */
    private const val PRELOAD_DEBOUNCE_MS = 1_500L

    /** Grace period before byte pre-caching next #1 so active-track startup buffering is never starved. */
    private const val BYTE_PREFETCH_GRACE_MS = 3_500L

    /** Upper bound per track for full chosen-quality preload resolution (covers slow lossless addons). */
    private const val PRELOAD_RESOLVE_TIMEOUT_MS = 25_000L

    /** How long to leave the player alone with an entry before trying again. */
    private const val RETRY_DELAY_MS = 5_000L

    /** Enough to cover a hand-over, not enough to keep chasing a lost race. */
    private const val MAX_ATTEMPTS = 4

    /** Spacing between next #1 and next #2 URL resolves so network work stays bounded. */
    private const val QUEUE_RESOLVE_STAGGER_MS = 300L

    /** Upcoming tracks resolved by [prefetchQueue]: next #1 (URL + bytes) and next #2 (URL only). */
    const val QUEUE_DEPTH = 2

    @Volatile
    private var appContext: Context? = null
    private val initLock = Any()
    private lateinit var cache: SimpleCache

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun ensureCache(): SimpleCache {
        if (::cache.isInitialized) return cache
        return synchronized(initLock) {
            if (::cache.isInitialized) return@synchronized cache
            val ctx = requireNotNull(appContext) { "AudioCache.init(context) must be called first" }
            evictor.maxBytes = AppSettings.audioCacheLimitBytes.value
            val created = SimpleCache(
                File(ctx.cacheDir, "audio"),
                evictor,
                StandaloneDatabaseProvider(ctx),
            )
            cache = created
            created
        }
    }

    /**
     * Kept in the app's cache directory: this is disposable by definition, and
     * that is where the system and the "clear cache" button expect to reclaim
     * it from. [SimpleCache] copes with files disappearing underneath it by
     * dropping the spans that named them.
     *
     * Runs [SimpleCache] + [StandaloneDatabaseProvider] creation on [Dispatchers.IO]
     * so cold-start never stalls the main thread scanning the disk cache index.
     */
    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        evictor.maxBytes = AppSettings.audioCacheLimitBytes.value
        scope.launch {
            val activeCache = ensureCache()
            val state = ctx.getSharedPreferences(CACHE_STATE_PREFS, Context.MODE_PRIVATE)
            if (state.getInt(KEY_MATCHING_SCHEMA, 0) < MATCHING_SCHEMA) {
                val stale = activeCache.keys.filter { it.endsWith(ALT_SUFFIX) }
                stale.forEach { runCatching { activeCache.removeResource(it) } }
                state.edit().putInt(KEY_MATCHING_SCHEMA, MATCHING_SCHEMA).apply()
                TrackLog.d(TAG, "invalidated ${stale.size} source cache entries after matcher upgrade")
            }
            dropForeignEntries(keep = emptySet())
            AppSettings.audioCacheLimitBytes.collect { maxBytes ->
                evictor.maxBytes = maxBytes
                evictor.applyNow(activeCache)
            }
        }
    }

    /** Drops everything on disk. The listener asked; no grace period. */
    fun clear(onComplete: () -> Unit = {}) {
        cancel()
        analysisHeads.clear()
        analysisHeadsInFlight.clear()
        analysisHeadWant.clear()
        renditionKeys.clear()
        scope.launch {
            val activeCache = if (::cache.isInitialized) cache else if (appContext != null) ensureCache() else null
            activeCache?.keys?.toList()?.forEach { runCatching { activeCache.removeResource(it) } }
            _contentsChanged.value++
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    /**
     * Throws away everything held for the track [uri] plays, so the next open
     * fetches it again from the top.
     *
     * For when what is on disk is the problem rather than the network: a
     * half-written entry, or one filled from two different files and now
     * unreadable at the seam. Nothing here can tell which of those it is
     * looking at, so every rendition of the track goes — the `#alt` and
     * `#hifi` siblings as well as the entry named — and the cost is a
     * re-download rather than a track that cannot be played at all.
     *
     * A key still locked by a live reader can't be removed; that throw is
     * caught rather than prevented, because the alternative is holding a lock
     * of our own across the player's teardown.
     *
     * Runs on the caller's thread rather than off in [scope], so that a caller
     * about to re-open the track can be sure the old bytes are gone first.
     * Call it off the main thread.
     */
    fun discard(uri: Uri) {
        if (!::cache.isInitialized) return
        val exact = keyFactory.buildCacheKey(DataSpec(uri))
        val about = mediaIdIn(uri)
        val family = uri.getQueryParameter("v")?.let { videoId ->
            cache.keys.filter { it == videoId || it.startsWith("$videoId#") }
        } ?: emptyList()
        (family + exact).distinct().forEach { key ->
            runCatching { cache.removeResource(key) }
                .onSuccess { TrackLog.d(TAG, "discarded cache entry $key", about = about) }
                .onFailure { TrackLog.d(TAG, "cache entry $key still in use: ${it.message}", about = about) }
        }
    }

    /**
     * Throws away only the rendition [uri] names, leaving the track's other
     * entries where they are.
     */
    fun discardRendition(uri: Uri) {
        if (!::cache.isInitialized) return
        val key = keyFactory.buildCacheKey(DataSpec(uri))
        runCatching { cache.removeResource(key) }
            .onSuccess { TrackLog.d(TAG, "discarded unused rendition $key", about = mediaIdIn(uri)) }
            .onFailure { TrackLog.d(TAG, "rendition $key still in use: ${it.message}", about = mediaIdIn(uri)) }
    }

    /**
     * Throws away one named rendition of [uri] because its bytes cannot be
     * decoded, so the next attempt starts from a clean copy.
     *
     * The analyzer can tell a corrupt file from a merely incomplete one — a
     * container that reports two and a half minutes and decodes fourteen seconds
     * is not still downloading — but until this existed, knowing that led
     * nowhere. It recorded the rendition as bad and moved on, the bytes stayed on
     * disk looking complete, and every later attempt (including after a restart,
     * which clears that memory) re-read the same file and reached the same
     * answer. Two tracks were observed stuck that way permanently.
     *
     * Refuses to touch the rendition the player is currently reading from, whose
     * bytes are by definition fine — the decode that failed was of a *sibling*
     * copy. [Cache.removeResource] would also throw on the live entry's lock, but
     * relying on that would mean asking for playback's bytes to be deleted and
     * being saved by a race.
     *
     * Runs on the caller's thread; call it off the main one.
     *
     * @return true when the bytes are actually gone, which the caller must treat
     *   as "stop holding this key against the track" — a copy that no longer
     *   exists cannot be the reason to refuse the one replacing it.
     */
    fun discardBadRendition(uri: Uri, key: String): Boolean {
        if (!::cache.isInitialized) return false
        val about = mediaIdIn(uri)
        if (key == keyFactory.buildCacheKey(DataSpec(uri))) {
            TrackLog.d(TAG, "keeping undecodable rendition $key: it is the one playing", about = about)
            return false
        }
        return runCatching { cache.removeResource(key) }
            .onSuccess {
                TrackLog.d(TAG, "discarded undecodable rendition $key", about = about)
                // Deleting the bytes is only half of it. The head fetch runs once
                // per track per session, so without this the entry it just made
                // room for is never refilled and the discard buys nothing.
                uri.getQueryParameter("v")?.let(analysisHeads::remove)
            }
            .onFailure {
                TrackLog.d(TAG, "undecodable rendition $key still in use: ${it.message}", about = about)
            }
            .isSuccess
    }

    /**
     * Active/crossfading media IDs whose cache key must stay anchored to their
     * currently pinned stream tier even if Settings changes mid-song.
     */
    private val activePlaybackIds = ConcurrentHashMap.newKeySet<String>()

    fun setActivePlaybackIds(ids: Set<String>) {
        activePlaybackIds.clear()
        activePlaybackIds.addAll(ids)
    }

    /** Quality-tier suffix used to partition disk cache entries by bitrate/tier and Atmos state. */
    internal fun tierSuffix(quality: AudioQuality, atmosEnabled: Boolean): String = when (quality) {
        AudioQuality.LOW -> "low"
        AudioQuality.MEDIUM -> "med"
        AudioQuality.HIGH -> "high"
        AudioQuality.LOSSLESS -> if (atmosEnabled) "lossless" else "lossless-noatmos"
    }

    /** Explicit tier cache key for [baseKey] at [quality] and [atmosEnabled]. */
    internal fun tierKey(baseKey: String, quality: AudioQuality, atmosEnabled: Boolean): String =
        "$baseKey#${tierSuffix(quality, atmosEnabled)}"

    private fun atmosEnabledNow(): Boolean = DeviceCodecs.playsDolbyAtmos && AppSettings.dolbyAtmos.value

    private fun hasCachedBytesAtStart(key: String): Boolean {
        if (!::cache.isInitialized) return false
        return runCatching { cache.getCachedLength(key, 0, 1) > 0L }.getOrDefault(false)
    }

    /**
     * Finds an existing cached entry for [baseKey] at an equal or higher quality
     * tier than [requiredTier] (respecting [atmosEnabled]), or null if none exists.
     *
     * Legacy untagged entries (plain [baseKey] or `#alt`) are treated as unknown /
     * lowest tier: they are never reused when a higher quality (`MEDIUM` / `HIGH` /
     * `LOSSLESS`) is requested, causing playback to bypass them safely without
     * wiping the disk cache.
     */
    /**
     * Ordered list of cache keys that satisfy [requiredTier] (highest tier first).
     * Pure helper shared by [reusableCachedKeyAtOrAbove] and JVM unit tests.
     */
    internal fun candidateKeysAtOrAbove(
        baseKey: String,
        requiredTier: AudioQuality,
        atmosEnabled: Boolean,
        hifiRecordedTier: AudioQuality? = null,
    ): List<String> = buildList {
        // Highest tier down to requiredTier.
        for (tier in AudioQuality.entries.reversed()) {
            if (tier < requiredTier) break
            if (tier == AudioQuality.LOSSLESS) {
                add(tierKey(baseKey, AudioQuality.LOSSLESS, atmosEnabled))
                // Non-Atmos lossless is always safe to reuse downward even when Atmos is off;
                // when Atmos is on, still allow reusing lossless-noatmos if requested < LOSSLESS.
                if (requiredTier < AudioQuality.LOSSLESS && atmosEnabled) {
                    add(tierKey(baseKey, AudioQuality.LOSSLESS, false))
                }
                // Previous explicit hifi upgrade cache entry also counts as lossless/top tier
                // when its metadata records LOSSLESS or higher.
                if (hifiRecordedTier != null && hifiRecordedTier >= requiredTier &&
                    (requiredTier != AudioQuality.LOSSLESS || atmosEnabled)
                ) {
                    add("$baseKey#hifi")
                }
            } else {
                add(tierKey(baseKey, tier, atmosEnabled))
            }
        }
        // Legacy untagged entries are treated as unknown/lowest tier -> only eligible at LOW.
        if (requiredTier == AudioQuality.LOW) {
            add(baseKey)
        }
    }

    fun reusableCachedKeyAtOrAbove(
        baseKey: String,
        requiredTier: AudioQuality,
        atmosEnabled: Boolean,
    ): String? {
        if (!::cache.isInitialized) return null
        val hifiTier = recordedTierOf("$baseKey#hifi")
        val candidates = candidateKeysAtOrAbove(
            baseKey = baseKey,
            requiredTier = requiredTier,
            atmosEnabled = atmosEnabled,
            hifiRecordedTier = hifiTier,
        )
        return candidates.firstOrNull(::hasCachedBytesAtStart)
    }

    private fun recordedTierOf(key: String): AudioQuality? {
        if (!::cache.isInitialized) return null
        val raw = runCatching { cache.getContentMetadata(key).get(META_QUALITY_TIER, null as String?) }
            .getOrNull() ?: return null
        return runCatching { AudioQuality.valueOf(raw) }.getOrNull()
    }

    /**
     * Whether disk cache already holds audio for [mediaId] at an equal or higher
     * quality tier than [requiredTier] (respecting [atmosEnabled]).
     */
    fun hasCachedAtOrAbove(
        mediaId: String,
        requiredTier: AudioQuality = AppSettings.effectiveAudioQuality,
        atmosEnabled: Boolean = atmosEnabledNow(),
    ): Boolean {
        val base = cacheKeyBaseOf(mediaId)
        return reusableCachedKeyAtOrAbove(base, requiredTier, atmosEnabled) != null
    }

    /**
     * Resolves the disk cache key for a request, partitioned by [AudioQuality] tier
     * and Dolby Atmos state so bytes of different bitrates/containers never mix.
     */
    private val keyFactory = CacheKeyFactory { spec ->
        val uri = spec.uri
        val videoId = uri.getQueryParameter("v")
        when {
            videoId != null -> {
                // Automix analysis-only Opus requests stay isolated on the plain videoId key.
                if (AutomixAnalysisSource.requestsYouTubeOpus(
                        uri.getQueryParameter(AutomixAnalysisSource.OPUS_QUERY_PARAMETER),
                    )
                ) {
                    videoId
                } else {
                    val rendition = QualityUpgrade.cacheTag(uri)
                    if (rendition != null) {
                        "$videoId#$rendition"
                    } else {
                        selectTieredKey(mediaId = videoId, baseKey = videoId)
                    }
                }
            }
            uri.authority == "source" -> {
                val source = uri.getQueryParameter("s")
                val track = uri.getQueryParameter("t")
                if (source != null && track != null) {
                    val base = "$source|$track"
                    val rendition = QualityUpgrade.cacheTag(uri)
                    if (rendition != null) {
                        "$base#$rendition"
                    } else {
                        selectTieredKey(mediaId = SourceRegistry.trackKey(source, track), baseKey = base)
                    }
                } else {
                    spec.key ?: uri.toString()
                }
            }
            else -> spec.key ?: uri.toString()
        }
    }

    private fun selectTieredKey(mediaId: String, baseKey: String): String {
        val requiredTier = AppSettings.effectiveAudioQuality
        val atmosEnabled = atmosEnabledNow()
        val pinned = StreamChoice.entryOf(mediaId)
        // If this track is actively playing/crossfading, or has a valid pin that
        // satisfies the current setting, stay anchored to the pin's exact tier bucket
        // so continuation reads never cross into another bitrate/container.
        if (pinned != null && (mediaId in activePlaybackIds || pinned.satisfies(requiredTier, atmosEnabled))) {
            return tierKey(baseKey, pinned.resolvedTier, pinned.dolbyAtmos)
        }
        val targetKey = tierKey(baseKey, requiredTier, atmosEnabled)
        val reusable = reusableCachedKeyAtOrAbove(baseKey, requiredTier, atmosEnabled)
        if (reusable != null) {
            if (reusable != targetKey) {
                TrackLog.d(TAG, "[Cache] reusing higher-tier entry $reusable for requested $requiredTier", about = mediaId)
            }
            return reusable
        }
        // Check if a lower-tier or legacy untagged copy exists that we are bypassing.
        if (::cache.isInitialized) {
            val lowerExists = hasCachedBytesAtStart(baseKey) ||
                hasCachedBytesAtStart("$baseKey$ALT_SUFFIX") ||
                AudioQuality.entries.any { tier ->
                    tier < requiredTier && hasCachedBytesAtStart(tierKey(baseKey, tier, atmosEnabled))
                }
            if (lowerExists) {
                TrackLog.d(TAG, "[Cache] bypassing lower/untagged cache for $mediaId; target=$targetKey", about = mediaId)
            }
        }
        return targetKey
    }

    /**
     * Which kind of server a cache entry's bytes came from, as recorded by
     * [recordServed].
     *
     * Only [YOUTUBE] and [JIOSAAVN] are kept on disk once a track stops
     * playing — they are what the player reaches first, before any addon
     * has answered, so they are the copies worth having instantly next time.
     * Everything else — an addon's or a module's stream, a lossless upgrade
     * from one of them — is [OTHER]: cached while it plays, so seeking and
     * Automix's analysis work exactly as before, then dropped by
     * [dropForeignEntries].
     *
     * The origin alone is not what the Cached songs folder shows. An entry is
     * listed only once the player has actually played the track from it
     * ([META_PLAYED]) — not for Automix's own YouTube Opus copy
     * ([META_ANALYSIS]), which is a separate download made for analysis even
     * while the track plays from JioSaavn or an addon, and not for read-ahead
     * of a track the queue never reached.
     */
    enum class Origin { YOUTUBE, JIOSAAVN, OTHER }

    /** One track in the Cached songs folder. */
    data class CachedSong(
        val song: Song,
        val origin: Origin,
        /** Bytes on disk across every kept rendition of the track. */
        val bytes: Long,
        /** When any of those bytes were last read or written, epoch millis. */
        val lastUsedMs: Long,
    )

    private val _contentsChanged = MutableStateFlow(0)

    /** Bumped whenever the cache is emptied, so an open Cached songs folder can re-read itself. */
    val contentsChanged: StateFlow<Int> = _contentsChanged.asStateFlow()

    /**
     * What the queue said about the tracks the cache is about to hold.
     *
     * The resolver seam [recordServed] runs at only has a DataSpec in hand —
     * a read-ahead URI is nothing but a video id — so the title and artwork
     * the folder shows are noted here by the player as tracks are queued
     * up and become current. Bounded: only tracks near the playhead are ever
     * being written.
     */
    private val notedSongs = ConcurrentHashMap<String, Song>()

    /**
     * Tracks that have become current this session — the ones playback has
     * really played. Read by [recordServed] for entries whose first bytes
     * arrive after the track became current.
     */
    private val playedIds = ConcurrentHashMap.newKeySet<String>()

    /**
     * Remembers [songs]' metadata for the cache entries they are about to
     * fill, and backfills it into any entry already tagged without it.
     */
    fun noteSongs(songs: List<Song>) {
        val playable = songs.filter { it.localUri == null && it.videoId.isNotBlank() }
        if (playable.isEmpty()) return
        if (notedSongs.size > MAX_NOTED_SONGS) notedSongs.clear()
        playable.forEach { notedSongs[it.videoId] = it }
        if (!::cache.isInitialized) return
        scope.launch {
            val keys = cache.keys
            playable.forEach { song ->
                val base = cacheKeyBaseOf(song.videoId)
                keys.filter { it == base || it.startsWith("$base#") }.forEach { key ->
                    runCatching {
                        val meta = cache.getContentMetadata(key)
                        if (meta.get(META_ORIGIN, null as String?) == null) return@runCatching
                        if (meta.get(META_TITLE, null as String?) != null &&
                            meta.get(META_ART, null as String?) != null
                        ) {
                            return@runCatching
                        }
                        cache.applyContentMetadataMutations(
                            key,
                            ContentMetadataMutations().also { describe(it, song, null) },
                        )
                    }
                }
            }
        }
    }

    /**
     * The track [song] just became current, playing from [uri]: marks the
     * entry the player reads it from as played — see [Origin].
     *
     * The key comes from the same [keyFactory] the player's [CacheDataSource]
     * uses, so it names exactly the rendition playback is reading, never a
     * sibling copy something else wrote. A track replayed entirely from disk
     * never reaches [recordServed], so this is also what keeps such a replay
     * counted. If the entry doesn't exist yet, [recordServed] marks it as its
     * first bytes arrive.
     */
    fun notePlayed(song: Song, uri: Uri?) {
        if (song.localUri != null || song.videoId.isBlank()) return
        if (playedIds.size > MAX_NOTED_SONGS) playedIds.clear()
        playedIds += song.videoId
        noteSongs(listOf(song))
        if (!::cache.isInitialized || uri?.scheme != "vibemusic") return
        scope.launch {
            val key = keyFactory.buildCacheKey(DataSpec(uri))
            runCatching {
                val meta = cache.getContentMetadata(key)
                if (meta.get(META_ORIGIN, null as String?) == null) return@runCatching
                if (meta.get(META_PLAYED, null as String?) != null) return@runCatching
                cache.applyContentMetadataMutations(
                    key,
                    ContentMetadataMutations().set(META_PLAYED, "1"),
                )
            }
        }
    }

    /**
     * Tags the cache entry [spec] is filling with who is serving it.
     *
     * Called from the player's resolving data source, the one place where the
     * `vibemusic://` request and the real stream URL it resolved to are both in
     * hand — see PlaybackService. [CacheDataSource] has already put the cache
     * key it is writing under into [DataSpec.key], so the tag lands on exactly
     * the entry being filled, whichever rendition that is.
     *
     * Stored in the entry's own content metadata rather than a side table:
     * it is evicted, discarded and cleared together with the bytes it
     * describes, and there is nothing to keep in step.
     */
    fun recordServed(spec: DataSpec, servedUrl: String) {
        if (!::cache.isInitialized) return
        if (spec.uri.scheme != "vibemusic") return
        val mediaId = mediaIdIn(spec.uri) ?: return
        val key = spec.key ?: keyFactory.buildCacheKey(spec)
        val origin = originOf(spec.uri, mediaId, servedUrl)
        val song = notedSongs[mediaId]
        // Automix's analysis-only read: its own YouTube Opus download, made
        // whatever the track is actually playing from. Never playback.
        val analysis = AutomixAnalysisSource.requestsYouTubeOpus(
            spec.uri.getQueryParameter(AutomixAnalysisSource.OPUS_QUERY_PARAMETER),
        )
        runCatching {
            val meta = cache.getContentMetadata(key)
            fun has(name: String) = meta.get(name, null as String?) != null
            val usedByPlayback = has(META_PLAYBACK) || !analysis
            val played = has(META_PLAYED) || (!analysis && mediaId in playedIds)
            val servedTier = if (QualityUpgrade.cacheTag(spec.uri) != null) {
                AppSettings.effectiveAudioQuality
            } else {
                StreamChoice.entryOf(mediaId)?.resolvedTier ?: AppSettings.effectiveAudioQuality
            }
            val tagged = meta.get(META_ORIGIN, null as String?) == origin.name &&
                meta.get(META_MEDIA_ID, null as String?) == mediaId &&
                meta.get(META_QUALITY_TIER, null as String?) == servedTier.name &&
                has(META_PLAYBACK) == usedByPlayback &&
                (usedByPlayback || has(META_ANALYSIS)) &&
                has(META_PLAYED) == played
            // Every re-open — a seek, a continuation fetch — passes through
            // here. Only write when something would actually change.
            if (tagged && (song == null || has(META_TITLE))) return
            cache.applyContentMetadataMutations(
                key,
                ContentMetadataMutations().also { mutations ->
                    mutations.set(META_ORIGIN, origin.name)
                    mutations.set(META_MEDIA_ID, mediaId)
                    mutations.set(META_QUALITY_TIER, servedTier.name)
                    if (usedByPlayback) mutations.set(META_PLAYBACK, "1") else mutations.set(META_ANALYSIS, "1")
                    if (played) mutations.set(META_PLAYED, "1")
                    describe(mutations, song, spec.uri)
                },
            )
        }.onFailure {
            TrackLog.d(TAG, "could not tag cache entry $key: ${it.message}", about = mediaId)
        }
    }

    /**
     * Whose file [servedUrl] is.
     *
     * The host settles it for the two kinds that are kept: YouTube only ever
     * hands out googlevideo URLs and JioSaavn its own CDN. The source that was
     * chosen is the fallback, for a JioSaavn URL on a host this doesn't know
     * — read in the same order the resolver answers in: an upgrade's stream,
     * then a source-backed track's own source, then the choice already
     * serving the track. Anything not positively one of the two is [Origin.OTHER].
     */
    private fun originOf(uri: Uri, mediaId: String, servedUrl: String): Origin {
        val host = runCatching { Uri.parse(servedUrl).host }.getOrNull()?.lowercase(Locale.ROOT).orEmpty()
        if (host.endsWith("googlevideo.com") || host.endsWith("youtube.com")) return Origin.YOUTUBE
        if (host.endsWith("saavncdn.com") || host.endsWith("jiosaavn.com")) return Origin.JIOSAAVN
        val upgrade = QualityUpgrade.forcedStream(uri)
        val configId = when {
            upgrade != null -> upgrade.sourceConfigId
            uri.getQueryParameter("s") != null -> uri.getQueryParameter("s")
            else -> StreamChoice.of(mediaId)?.sourceConfigId
        }
        val kind = configId?.let { SourceRegistry.config(it)?.kind }
        return if (kind == SourceKind.JIOSAAVN) Origin.JIOSAAVN else Origin.OTHER
    }

    /** Writes what the folder shows about a track into [mutations]. */
    private fun describe(mutations: ContentMetadataMutations, song: Song?, uri: Uri?) {
        val title = song?.title?.takeIf { it.isNotBlank() } ?: uri?.getQueryParameter("n")
        val artist = song?.artist?.takeIf { it.isNotBlank() } ?: uri?.getQueryParameter("a")
        val album = song?.albumName?.takeIf { it.isNotBlank() } ?: uri?.getQueryParameter("l")
        val duration = song?.durationText
            ?: uri?.getQueryParameter("d")?.toIntOrNull()?.let { "%d:%02d".format(Locale.ROOT, it / 60, it % 60) }
        title?.takeIf { it.isNotBlank() }?.let { mutations.set(META_TITLE, it) }
        artist?.takeIf { it.isNotBlank() }?.let { mutations.set(META_ARTIST, it) }
        album?.takeIf { it.isNotBlank() }?.let { mutations.set(META_ALBUM, it) }
        duration?.takeIf { it.isNotBlank() }?.let { mutations.set(META_DURATION, it) }
        song?.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { mutations.set(META_ART, it) }
    }

    /**
     * Every track the player has played from YouTube or JioSaavn audio that is
     * still on disk, most recently used first — what the Cached songs folder
     * lists. Only the entries playback read from count; see [Origin].
     *
     * A track owns up to several entries (see [keyFactory]); they are folded
     * into one row. Spans are checked against the disk rather than trusted:
     * the system's "Clear cache" deletes the files underneath a running
     * [SimpleCache], which goes on believing in them until it next reads one.
     */
    suspend fun cachedSongs(): List<CachedSong> = withContext(Dispatchers.IO) {
        if (!::cache.isInitialized) return@withContext emptyList()
        class Entry(val origin: Origin, val meta: ContentMetadata, val bytes: Long, val touched: Long)
        val byTrack = LinkedHashMap<String, MutableList<Entry>>()
        for (key in cache.keys) {
            val meta = runCatching { cache.getContentMetadata(key) }.getOrNull() ?: continue
            val origin = meta.get(META_ORIGIN, null as String?)
                ?.let { runCatching { Origin.valueOf(it) }.getOrNull() }
                ?: continue
            if (origin == Origin.OTHER) continue
            if (meta.get(META_PLAYED, null as String?) == null) continue
            val mediaId = meta.get(META_MEDIA_ID, null as String?) ?: continue
            val spans = cache.getCachedSpans(key).filter { it.isCached && it.file?.exists() == true }
            val bytes = spans.sumOf { it.length }
            if (bytes <= 0L) continue
            val touched = spans.maxOf { it.lastTouchTimestamp }
            byTrack.getOrPut(mediaId) { mutableListOf() } += Entry(origin, meta, bytes, touched)
        }
        byTrack.map { (mediaId, entries) ->
            fun field(name: String): String? =
                entries.firstNotNullOfOrNull { it.meta.get(name, null as String?)?.takeIf(String::isNotBlank) }
            val bytes = entries.sumOf { it.bytes }
            val lastUsed = entries.maxOf { it.touched }
            val origin = entries.maxBy { it.bytes }.origin
            val noted = notedSongs[mediaId]
            val art = field(META_ART) ?: noted?.thumbnailUrl
                ?: mediaId.takeIf { SourceRegistry.parseTrackKey(it) == null }
                    ?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
            CachedSong(
                song = Song(
                    videoId = mediaId,
                    title = field(META_TITLE) ?: noted?.title?.takeIf(String::isNotBlank) ?: mediaId,
                    artist = field(META_ARTIST) ?: noted?.artist.orEmpty(),
                    thumbnailUrl = art,
                    durationText = field(META_DURATION) ?: noted?.durationText,
                    albumName = field(META_ALBUM) ?: noted?.albumName,
                    // The row's second line: where the copy came from and
                    // what it costs on disk.
                    downloadFormat = "${origin.label} · ${formatBytes(bytes)}",
                    localDateAddedSeconds = lastUsed / 1000,
                ),
                origin = origin,
                bytes = bytes,
                lastUsedMs = lastUsed,
            )
        }.sortedByDescending { it.lastUsedMs }
    }

    /**
     * Drops every entry an addon or module filled ([Origin.OTHER]), and every
     * copy Automix downloaded for analysis alone that playback never read,
     * except the ones belonging to [keep] — the tracks around the playhead,
     * whose bytes are still being read, seeked through and analysed.
     *
     * This is what "only the YouTube and JioSaavn audio that played is cached"
     * means in practice: the bytes an addon serves pass through the cache so
     * playback behaves the same as ever, and leave it once the track does.
     * Analysis results are kept in their own store, so the analysis-only
     * audio has done its job by then.
     */
    fun dropForeignEntries(keep: Set<String>) {
        if (!::cache.isInitialized) return
        scope.launch {
            var dropped = 0
            cache.keys.toList().forEach { key ->
                val meta = runCatching { cache.getContentMetadata(key) }.getOrNull() ?: return@forEach
                val foreign = meta.get(META_ORIGIN, null as String?) == Origin.OTHER.name
                val analysisOnly = meta.get(META_ANALYSIS, null as String?) != null &&
                    meta.get(META_PLAYBACK, null as String?) == null &&
                    meta.get(META_PLAYED, null as String?) == null
                if (!foreign && !analysisOnly) return@forEach
                val mediaId = meta.get(META_MEDIA_ID, null as String?)
                if (mediaId != null && mediaId in keep) return@forEach
                runCatching { cache.removeResource(key) }
                    .onSuccess {
                        dropped++
                        mediaId?.let { id ->
                            analysisHeads.remove(id)
                            analysisHeadWant.remove(id)
                            renditionKeys.remove(id)
                        }
                    }
                    .onFailure { TrackLog.d(TAG, "unkept cache entry $key still in use: ${it.message}") }
            }
            if (dropped > 0) TrackLog.d(TAG, "dropped $dropped addon / analysis-only cache entries")
        }
    }

    /** The part of a cache key that names the track, before any `#rendition`; see [keyFactory]. */
    private fun cacheKeyBaseOf(mediaId: String): String =
        SourceRegistry.parseTrackKey(mediaId)?.let { (source, track) -> "$source|$track" } ?: mediaId

    private val Origin.label: String
        get() = when (this) {
            Origin.YOUTUBE -> SourceKind.YOUTUBE.label
            Origin.JIOSAAVN -> SourceKind.JIOSAAVN.label
            Origin.OTHER -> "Addon"
        }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) "%.1f GB".format(Locale.ROOT, mb / 1024) else "%.1f MB".format(Locale.ROOT, mb)
    }

    private const val META_ORIGIN = "bc_origin"
    private const val META_MEDIA_ID = "bc_media_id"
    private const val META_TITLE = "bc_title"
    private const val META_ARTIST = "bc_artist"
    private const val META_ALBUM = "bc_album"
    private const val META_DURATION = "bc_duration"
    private const val META_ART = "bc_art"

    /** Set once a non-analysis request — the player or its read-ahead — has read this entry. */
    private const val META_PLAYBACK = "bc_playback"

    /** Set on an entry Automix's analysis-only YouTube Opus fetch filled. */
    private const val META_ANALYSIS = "bc_analysis"

    /** Set once the player has played the track from this entry. */
    private const val META_PLAYED = "bc_played"
    private const val META_QUALITY_TIER = "bc_quality_tier"
    private const val MAX_NOTED_SONGS = 256

    private const val CACHE_STATE_PREFS = "audio_cache_state"
    private const val KEY_MATCHING_SCHEMA = "matching_schema"
    private const val MATCHING_SCHEMA = 2
    private const val ALT_SUFFIX = "#alt"

    /**
     * Wraps [upstream] so everything played is written to disk on the way
     * through, and anything already there is served without a request.
     * Local file and content URIs bypass disk caching to prevent redundant writes.
     */
    fun playbackFactory(upstream: DataSource.Factory): DataSource.Factory = DataSource.Factory {
        val cacheDs = cacheFactory(upstream).createDataSource()
        val upstreamDs = upstream.createDataSource()
        object : DataSource {
            private var activeDs: DataSource = cacheDs

            override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
                cacheDs.addTransferListener(transferListener)
                upstreamDs.addTransferListener(transferListener)
            }

            override fun open(dataSpec: DataSpec): Long {
                val scheme = dataSpec.uri.scheme
                activeDs = if (scheme == "file" || scheme == "content" || scheme == "http" || scheme == "https") {
                    upstreamDs
                } else {
                    cacheDs
                }
                return activeDs.open(dataSpec)
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                activeDs.read(buffer, offset, length)

            override fun getUri(): Uri? = activeDs.uri

            override fun close() {
                activeDs.close()
            }
        }
    }

    private fun cacheFactory(upstream: DataSource.Factory) = CacheDataSource.Factory()
        .setCache(ensureCache())
        .setUpstreamDataSourceFactory(upstream)
        .setCacheKeyFactory(keyFactory)
        // A cache write that fails (full disk, evicted mid-write) should drop
        // to streaming, not surface as a playback error.
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /**
     * As [cacheFactory], minus [CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR] —
     * for [fetch] alone, never for playback.
     */
    private fun readAheadCacheFactory(upstream: DataSource.Factory) = CacheDataSource.Factory()
        .setCache(ensureCache())
        .setUpstreamDataSourceFactory(upstream)
        .setCacheKeyFactory(keyFactory)

    /** Set once the player exists; read-ahead resolves streams the same way. */
    private var upstreamFactory: DataSource.Factory? = null

    fun setUpstream(factory: DataSource.Factory) {
        upstreamFactory = factory
    }

    private var job: Job? = null
    @Volatile
    private var pendingQueue: List<String> = emptyList()
    @Volatile
    private var pendingSignature: PreloadSignature? = null

    data class PreloadSignature(
        val quality: AudioQuality,
        val dolbyAtmos: Boolean,
        val preferMusicOnly: Boolean,
        val upcomingIds: List<String>,
    )

    /**
     * Quality-first queue preloader.
     *
     * - Debounces ~1.5s so rapid skips do not trigger network work.
     * - Resolves full chosen-quality URLs (including slower lossless/Atmos sources)
     *   for the next 2 tracks sequentially.
     * - For next #1: pins the stream in [StreamChoice], notifies [onManifestResolved]
     *   if it is an HLS/DASH manifest so its queue item MIME is pre-bound before
     *   transition, and caches audio bytes on disk after a grace delay so active
     *   track startup buffering is never starved.
     * - For next #2: resolves and pins only (no audio byte download).
     * - If chosen quality is unavailable, warms and pins the fallback URL with
     *   `fullCheckCompleted = true` so playback starts cleanly with no post-start re-check.
     */
    fun prefetchQueue(
        upcoming: List<Upcoming>,
        quality: AudioQuality = AppSettings.effectiveAudioQuality,
        dolbyAtmos: Boolean = atmosEnabledNow(),
        preferMusicOnly: Boolean = AppSettings.preferMusicOnly.value,
        onManifestResolved: ((mediaId: String, mimeType: String) -> Unit)? = null,
    ) {
        val window = upcoming.take(QUEUE_DEPTH)
        val mediaIds = window.map { it.mediaId }
        val signature = PreloadSignature(
            quality = quality,
            dolbyAtmos = dolbyAtmos,
            preferMusicOnly = preferMusicOnly,
            upcomingIds = mediaIds,
        )
        if (signature == pendingSignature) return
        TrackLog.d(
            TAG,
            "[Preload] queue signature changed -> quality=$quality atmos=$dolbyAtmos next=${mediaIds.joinToString()}",
        )
        pendingSignature = signature
        pendingQueue = mediaIds
        job?.cancel()
        if (window.isEmpty()) {
            job = null
            return
        }

        job = scope.launch {
            delay(PRELOAD_DEBOUNCE_MS)
            ensureActive()
            if (pendingSignature != signature) return@launch
            SourceRegistry.awaitInitialized()
            ensureActive()
            if (pendingSignature != signature) return@launch
            val substitutable = SourceResolver.canSubstituteForYouTube(quality)

            TrackLog.d(TAG, "[Preload] start for ${mediaIds.size} upcoming tracks at $quality (atmos=$dolbyAtmos)")

            for ((index, entry) in window.withIndex()) {
                ensureActive()
                if (pendingSignature != signature) return@launch
                val mediaId = entry.mediaId
                // Local files, saved downloads, and direct HTTP/HTTPS podcast/audiobook streams bypass remote resolution and disk cache entirely.
                if (entry.isLocal || mediaId in Downloads.saved.value || mediaId.startsWith("http://") || mediaId.startsWith("https://")) {
                    TrackLog.d(TAG, "[Preload] skipping local/downloaded #$index ($mediaId)", about = mediaId)
                    continue
                }
                val isSourceTrack = SourceRegistry.parseTrackKey(mediaId) != null
                val pinnedToYouTube = !isSourceTrack && OriginalVersion.isPinned(mediaId)

                // If disk cache already holds an equal or higher tier copy, no remote resolve needed.
                if (!pinnedToYouTube && hasCachedAtOrAbove(mediaId, quality, dolbyAtmos)) {
                    TrackLog.d(TAG, "[Preload] cache hit >= $quality for #$index ($mediaId)", about = mediaId)
                    // Still notify manifest MIME if an existing matching pin knows one.
                    StreamChoice.matching(mediaId, quality, dolbyAtmos)?.manifestMime?.let { mime ->
                        onManifestResolved?.invoke(mediaId, mime)
                    }
                    continue
                }

                // Reuse an already-completed matching pin if still fresh.
                val existingPin = StreamChoice.matching(mediaId, quality, dolbyAtmos)
                    ?.takeIf { it.fullCheckCompleted }

                val resolvedChoice: StreamChoice.PinnedChoice? = if (existingPin != null) {
                    TrackLog.d(TAG, "[Preload] pin hit for #$index ($mediaId) at ${existingPin.resolvedTier}", about = mediaId)
                    existingPin.manifestMime?.let { mime -> onManifestResolved?.invoke(mediaId, mime) }
                    existingPin
                } else {
                    resolveAndPinUpcoming(
                        entry = entry,
                        index = index,
                        quality = quality,
                        dolbyAtmos = dolbyAtmos,
                        substitutable = substitutable,
                        pinnedToYouTube = pinnedToYouTube,
                        signature = signature,
                        onManifestResolved = onManifestResolved,
                    )
                }

                ensureActive()
                if (pendingSignature != signature) return@launch

                // Cache audio bytes ONLY for next #1 (index == 0), never for next #2,
                // and skip byte caching for manifests (HLS/DASH segments are handled by Media3).
                if (index == 0 &&
                    resolvedChoice != null &&
                    resolvedChoice.manifestMime == null &&
                    !pinnedToYouTube &&
                    !isSourceTrack
                ) {
                    val targetKey = tierKey(cacheKeyBaseOf(mediaId), resolvedChoice.resolvedTier, resolvedChoice.dolbyAtmos)
                    val watchUri = Uri.parse(
                        if (entry.target.isPodcast) "vibemusic://watch?v=$mediaId&p=1"
                        else "vibemusic://watch?v=$mediaId",
                    )
                    launch(TrackLog.about(mediaId)) {
                        delay(BYTE_PREFETCH_GRACE_MS)
                        ensureActive()
                        if (pendingSignature != signature) return@launch
                        TrackLog.d(TAG, "[Preload] byte-caching next #1 ($mediaId) under $targetKey", about = mediaId)
                        fetch(targetKey, watchUri, 0, PRELOAD_BYTES, pinKey = true)
                        if (pendingSignature == signature) {
                            fetchWhole(mediaId, targetKey, watchUri, signature)
                        }
                    }
                }

                if (index + 1 < window.size) {
                    delay(QUEUE_RESOLVE_STAGGER_MS)
                }
            }

            TrackLog.d(TAG, "[Preload] finish URL pass for ${mediaIds.joinToString()} at $quality")
        }
    }

    private suspend fun resolveAndPinUpcoming(
        entry: Upcoming,
        index: Int,
        quality: AudioQuality,
        dolbyAtmos: Boolean,
        substitutable: Boolean,
        pinnedToYouTube: Boolean,
        signature: PreloadSignature,
        onManifestResolved: ((mediaId: String, mimeType: String) -> Unit)?,
    ): StreamChoice.PinnedChoice? {
        val mediaId = entry.mediaId
        val sourceKey = SourceRegistry.parseTrackKey(mediaId)
        if (sourceKey != null) {
            val stream = withTimeoutOrNull(PRELOAD_RESOLVE_TIMEOUT_MS) {
                runCatching {
                    SourceResolver.resolve(sourceKey.first, sourceKey.second, entry.target)
                }.getOrNull()
            }
            if (pendingSignature != signature) return null
            if (stream != null) {
                val manifestMime = StreamContainer.manifestMimeOf(stream.url)
                StreamChoice.remember(
                    videoId = mediaId,
                    stream = stream,
                    substituted = false,
                    resolvedTier = quality,
                    dolbyAtmos = dolbyAtmos,
                    fullCheckCompleted = true,
                    manifestMime = manifestMime,
                )
                manifestMime?.let { onManifestResolved?.invoke(mediaId, it) }
                TrackLog.d(
                    TAG,
                    "[Preload] pinned source #$index ($mediaId) at ${stream.format.summary} (manifest=${manifestMime != null})",
                    about = mediaId,
                )
                return StreamChoice.entryOf(mediaId)
            }
            return null
        }

        // Reverted tracks stay pinned to YouTube: warm YouTube URL only.
        if (pinnedToYouTube) {
            runCatching { StreamResolver.resolve(mediaId) }
                .onSuccess { url ->
                    if (pendingSignature != signature) return null
                    val headers = StreamResolver.mediaHeadersFor(url)
                    StreamChoice.remember(
                        videoId = mediaId,
                        stream = SourceStream(url, headers = headers),
                        substituted = false,
                        resolvedTier = AudioQuality.MEDIUM,
                        dolbyAtmos = false,
                        fullCheckCompleted = true,
                        manifestMime = null,
                    )
                    TrackLog.d(TAG, "[Preload] warmed OriginalVersion YouTube URL for #$index ($mediaId)", about = mediaId)
                }
                .onFailure { TrackLog.d(TAG, "[Preload] OriginalVersion warm-up skipped $mediaId: ${it.message}", about = mediaId) }
            return StreamChoice.entryOf(mediaId)
        }

        // Full chosen-quality resolution when higher-ranked sources are permitted.
        if (substitutable && !entry.target.isPodcast && !StreamChoice.substitutesRefused(mediaId)) {
            val resolved = withTimeoutOrNull(PRELOAD_RESOLVE_TIMEOUT_MS) {
                runCatching { SourceResolver.preloadForQuality(entry.target, quality) }
                    .onFailure { TrackLog.d(TAG, "[Preload] full lookup failed for $mediaId: ${it.message}", about = mediaId) }
                    .getOrNull()
            }
            if (pendingSignature != signature) return null
            if (resolved != null) {
                val manifestMime = StreamContainer.manifestMimeOf(resolved.url)
                StreamChoice.remember(
                    videoId = mediaId,
                    stream = resolved,
                    substituted = true,
                    resolvedTier = quality,
                    dolbyAtmos = dolbyAtmos,
                    fullCheckCompleted = true,
                    manifestMime = manifestMime,
                )
                manifestMime?.let { onManifestResolved?.invoke(mediaId, it) }
                TrackLog.d(
                    TAG,
                    "[Preload] pinned #$index ($mediaId) for $quality -> ${resolved.format.summary} (manifest=${manifestMime != null})",
                    about = mediaId,
                )
                return StreamChoice.entryOf(mediaId)
            }
            TrackLog.d(TAG, "[Preload] chosen quality $quality unavailable for #$index ($mediaId); warming YouTube fallback", about = mediaId)
        }

        // Fallback or YouTube-tier (LOW/MEDIUM): warm YouTube URL and mark full check completed.
        val ytResult = runCatching { StreamResolver.resolve(mediaId) }
        val ytUrl = ytResult
            .onFailure { TrackLog.d(TAG, "[Preload] YouTube warm-up failed for $mediaId: ${it.message}", about = mediaId) }
            .getOrNull()
        if (ytUrl == null) {
            val ytError = ytResult.exceptionOrNull()
            if (ytError is StreamResolver.PermanentlyUnplayableException &&
                !entry.target.isVideo &&
                !entry.target.isPodcast &&
                !StreamChoice.substitutesRefused(mediaId)
            ) {
                val alreadyTried = if (substitutable) {
                    SourceRegistry.activeForQuality(quality)
                        .filterNot { it.kind == SourceKind.YOUTUBE }
                        .mapTo(mutableSetOf()) { it.configId }
                } else {
                    emptySet()
                }
                val rescued = withTimeoutOrNull(PRELOAD_RESOLVE_TIMEOUT_MS) {
                    runCatching {
                        SourceResolver.fallbackForBlockedYouTube(entry.target, excludeConfigIds = alreadyTried)
                    }.getOrNull()
                }
                if (pendingSignature != signature) return null
                if (rescued != null) {
                    val manifestMime = StreamContainer.manifestMimeOf(rescued.url)
                    StreamChoice.remember(
                        videoId = mediaId,
                        stream = rescued,
                        substituted = true,
                        resolvedTier = quality,
                        dolbyAtmos = dolbyAtmos,
                        fullCheckCompleted = true,
                        manifestMime = manifestMime,
                    )
                    manifestMime?.let { onManifestResolved?.invoke(mediaId, it) }
                    TrackLog.d(
                        TAG,
                        "[Preload] pinned YouTube-blocked fallback #$index ($mediaId) -> ${rescued.format.summary}",
                        about = mediaId,
                    )
                    return StreamChoice.entryOf(mediaId)
                }
            }
            return null
        }
        if (pendingSignature != signature) return null
        val headers = StreamResolver.mediaHeadersFor(ytUrl)
        StreamChoice.remember(
            videoId = mediaId,
            stream = SourceStream(ytUrl, headers = headers),
            substituted = false,
            resolvedTier = quality,
            dolbyAtmos = dolbyAtmos,
            fullCheckCompleted = true,
            manifestMime = null,
        )
        TrackLog.d(TAG, "[Preload] pinned YouTube fallback #$index ($mediaId) (fullCheckCompleted=true, tier=$quality)", about = mediaId)
        return StreamChoice.entryOf(mediaId)
    }

    /**
     * A queued track as read-ahead needs it.
     */
    data class Upcoming(
        val mediaId: String,
        val target: TrackMatcher.Target,
        val isLocal: Boolean = false,
    )

    /**
     * Nothing to read ahead for once playback stops or settings invalidate the queue.
     */
    fun cancel() {
        pendingQueue = emptyList()
        pendingSignature = null
        job?.cancel()
        job = null
    }

    /**
     * Gets the whole of [videoId] onto disk under [cacheKey], a range at a time.
     */
    private suspend fun fetchWhole(
        videoId: String,
        cacheKey: String,
        uri: Uri,
        signature: PreloadSignature,
    ) {
        repeat(MAX_ATTEMPTS) {
            if (pendingSignature != signature || pendingQueue.firstOrNull() != videoId) {
                TrackLog.d(TAG, "[Preload] $videoId is no longer the read-ahead target; stopping", about = videoId)
                return
            }
            if (cacheWholeOnce(videoId, cacheKey, uri, signature)) return
            delay(RETRY_DELAY_MS)
        }
        TrackLog.d(TAG, "[Preload] stopped short of caching $videoId in full under $cacheKey", about = videoId)
    }

    /** @return true once every range of [videoId] is on disk under [cacheKey]. */
    private suspend fun cacheWholeOnce(
        videoId: String,
        cacheKey: String,
        uri: Uri,
        signature: PreloadSignature,
    ): Boolean {
        val total = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
            .takeIf { it > 0L }
            ?: runCatching {
                if (!StreamChoice.isSubstitute(videoId)) StreamResolver.contentLength(videoId) else null
            }.getOrNull()
            ?: return true // Opening PRELOAD_BYTES is already cached when upstream length is unknown.

        var position = 0L
        while (position < total) {
            if (pendingSignature != signature || pendingQueue.firstOrNull() != videoId) return false
            val length = minOf(CHUNK_BYTES, total - position)
            if (cache.getCachedBytes(cacheKey, position, length) < length) {
                fetch(cacheKey, uri, position, length, pinKey = true)
                if (cache.getCachedBytes(cacheKey, position, length) < length) return false
            }
            position += length
        }
        return true
    }

    /**
     * Pulls [length] bytes of whatever [uri] names into the cache, under [uri]'s
     * own key rather than the plain videoId.
     *
     * For the opening of a rendition that is about to be swapped in — see
     * [PlaybackService][com.music.vibe.playback.PlaybackService]'s audition.
     * A player preparing a progressive source has to parse the container from
     * byte zero before it can seek anywhere, and for a FLAC that is not a few
     * bytes: STREAMINFO, the seek table, the tags and an embedded cover can run
     * to hundreds of kilobytes. Measured here, the audition itself cached only
     * `[0, 8192)` before seeking away to the playing position, so the real
     * player's very first read after the swap — the one nothing can start
     * without — was a cache miss and a round trip to the CDN, in silence.
     *
     * Call it *before* the audition rather than alongside: Media3 locks a cache
     * entry to one writer, and two writers on the same rendition means one of
     * them spends the listener's data caching nothing.
     */
    /**
     * What is actually on disk for [uri]'s rendition, as a log line.
     *
     * Here because "the audition cached it" is an assumption that has already
     * been wrong once, and the only place it can be checked is against the
     * cache itself: a swap that lands on bytes the audition was supposed to
     * have fetched looks, from the player's side, exactly like one that lands
     * on bytes it never reached.
     */
    fun cachedSummary(uri: Uri): String {
        val key = keyFactory.buildCacheKey(DataSpec(uri))
        val spans = cache.getCachedSpans(key).filter { it.isCached }
        if (spans.isEmpty()) return "$key holds nothing"
        val total = spans.sumOf { it.length }
        val ranges = spans.sortedBy { it.position }
            .joinToString(" ") { "[${it.position},${it.position + it.length})" }
        return "$key holds ${total / 1024}kB in ${spans.size} spans: $ranges"
    }

    suspend fun warmRange(uri: Uri, position: Long, length: Long) {
        val key = keyFactory.buildCacheKey(DataSpec(uri))
        fetch(key, uri, position, length)
    }

    /**
     * Video ids whose analysis copy has already been asked for this session.
     *
     * A set, not a size: the fetch is sized once from the track's real length
     * rather than grown into over several rounds — see [analysisHeadSize].
     * Cleared for a track whose copy turns out to be undecodable, so discarding
     * it leads to a fresh pull rather than to nothing.
     */
    private val analysisHeads = ConcurrentHashMap<String, Boolean>()

    /** Video ids with a head fetch in the air, so a tick cannot stack another on top. */
    private val analysisHeadsInFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * How many bytes each track's last round asked for — the only way for
     * [awaitAnalysisHead] to tell a finished head from one the round left
     * part-written. See [alignmentHeadComplete].
     */
    private val analysisHeadWant = ConcurrentHashMap<String, Long>()

    /**
     * Pulls [uri]'s recording onto disk under the plain YouTube key, so Smart
     * Fade has something to measure; sized by [analysisHeadSize].
     *
     * ## Why the analyzer has to ask for this
     *
     * Nothing else fetches a track's opening early enough. The analyzer can only
     * read bytes some other part of the app happened to write, at the offsets it
     * happened to need, and neither of the two writers produces a head in time:
     *
     *  - Read-ahead's *byte* half is switched off outright whenever source
     *    substitution is on — see [prefetchQueue] — so a track that has never
     *    been played holds nothing at all until it starts playing. Measured, the
     *    next track's analysis then lands eleven to forty seconds late, which is
     *    after the transition it was meant to inform and sometimes after the
     *    track has started.
     *  - A quality upgrade fetches its rendition from the swap point onward, so
     *    the upgraded copy's first seconds are a region nothing downloads on its
     *    own, and the copy it replaced is discarded. A track that plays lossless
     *    from the start is therefore permanently unmeasurable however long it
     *    sits in the cache.
     *
     * ## Why this one is safe when [prefetchQueue]'s bytes are not
     *
     * The hazard read-ahead was disabled over is a key that disagrees with its
     * contents. [keyFactory] decides between `videoId` and `videoId#alt` from
     * the *global* substitution setting rather than from what a request actually
     * resolved to, so a fetch built from an id alone — which always resolves to
     * YouTube, carrying none of the title and artist a substitution is matched
     * on — wrote Opus bytes into the entry playback was filling from another
     * source. That is what produced `No valid varint length mask found` at the
     * seam.
     *
     * Here the key is pinned to the plain videoId rather than derived, so the
     * bytes and the entry they land in are both unambiguously YouTube's, and the
     * `#alt` and `#<rendition>` entries are untouched. The analyzer reaches this
     * copy through [renditionsOf] and cross-checks its container duration before
     * borrowing a beat grid across renditions, so a substituted source that
     * turns out to be a different cut is caught there.
     *
     * ## Why it fetches once, at full size
     *
     * An earlier version started at a megabyte and grew the request on each
     * later call, so that a track whose first attempt did not decode was not
     * stuck forever. That cured the dead end and caused a worse fault: every
     * round resolves the stream again, and the second round skips what is
     * already cached and writes the *remainder of a different rendition* into the
     * same entry. See [analysisHeadSize].
     *
     * The dead end it was solving is now answered from the other side. A copy
     * that cannot be decoded is deleted rather than remembered — see
     * [discardBadRendition] — which both frees the entry and re-arms this, so the
     * retry is a clean pull instead of a larger read of the same bad bytes.
     *
     * A no-op for anything that isn't a YouTube-backed track.
     */
    /**
     * Enough of a YouTube Opus head to decode the opening window
     * [com.music.vibe.playback.smart.VersionAudioAligner] measures.
     */
    const val MIN_ALIGNMENT_PREFIX_BYTES = 800L * 1024

    /**
     * How many passes [awaitAnalysisHead] may start at a head. One is the
     * normal case; the rest exist for a round that ends part-written, which is
     * the failure worth spending a fetch on again.
     */
    private const val MAX_ALIGNMENT_HEAD_ROUNDS = 3

    /**
     * Gap kept before a retry claims the track again. Claiming and registering
     * the claim are two statements in [requestAnalysisHead]; without a gap, a
     * wait that looked between them could take the claim away and set off a
     * second fetch alongside the one it was trying to join.
     */
    private const val HEAD_ROUND_SETTLE_MS = 500L

    /**
     * Pulls the analysis head for [uri] if needed and waits until enough of
     * the opening is on disk to align two versions of a track.
     *
     * "Enough" is the whole opening a round asked for, or
     * [MIN_ALIGNMENT_PREFIX_BYTES] for a head that was grown elsewhere. What it
     * deliberately does *not* accept is part of a round that gave up halfway —
     * a head that decodes for a handful of seconds caps how far the two cuts
     * may be slid against each other, so a thirty-second difference comes back
     * as an eight-second search reporting whatever noise it found. Handing
     * that over as a measurement is how a swap ends up landing near the wrong
     * second while looking like it worked, so the wait pulls again instead.
     *
     * @return whether the opening is fully on disk, `false` once no further
     *   round can improve on it — the deadline passed, or
     *   [MAX_ALIGNMENT_HEAD_ROUNDS] rounds all came up short.
     */
    suspend fun awaitAnalysisHead(uri: Uri, timeoutMs: Long = 20_000L): Boolean {
        if (!::cache.isInitialized) return false
        val videoId = uri.getQueryParameter("v") ?: return false
        if (alignmentHeadComplete(videoId)) return true
        val opus = Uri.parse(AutomixAnalysisSource.opusUri(videoId))
        // A previous round that wrote nothing would otherwise block retries
        // for the rest of the session.
        if (videoId !in analysisHeadsInFlight) {
            analysisHeads.remove(videoId)
        }
        requestAnalysisHead(opus)
        var rounds = 1
        var askedAt = SystemClock.elapsedRealtime()
        val deadline = askedAt + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (alignmentHeadComplete(videoId)) return true
            if (videoId !in analysisHeadsInFlight) {
                if (rounds >= MAX_ALIGNMENT_HEAD_ROUNDS) return alignmentHeadComplete(videoId)
                val now = SystemClock.elapsedRealtime()
                if (now - askedAt >= HEAD_ROUND_SETTLE_MS) {
                    // A round that got as far as its lock probe — the few
                    // dozen kilobytes written before the stream underneath
                    // them was refused — used to count as bytes on disk and
                    // block every later attempt, so the wait sat out the
                    // whole deadline against a head that was never going to
                    // grow and the switch went ahead unaligned. Below
                    // [MIN_ALIGNMENT_PREFIX_BYTES] there is nothing here a
                    // measurement can act on, so the round may try again, and
                    // each retry runs [clearPartialHead] first — which is what
                    // keeps a part-written entry from splicing two encodings.
                    // [MAX_ALIGNMENT_HEAD_ROUNDS] still bounds how often.
                    if (alignmentPrefixBytes(videoId) < MIN_ALIGNMENT_PREFIX_BYTES) {
                        analysisHeads.remove(videoId)
                        requestAnalysisHead(opus)
                        rounds++
                    }
                    askedAt = now
                }
            }
            delay(40)
        }
        return alignmentHeadComplete(videoId)
    }

    /**
     * Whether [videoId]'s opening is as complete as it is ever going to be:
     * past [MIN_ALIGNMENT_PREFIX_BYTES], or as much as the round asked for once
     * that round has stopped writing.
     *
     * [analysisHeadWant] is what was actually asked for, recorded when it was
     * asked, because the wait cannot otherwise tell "finished" from "stopped
     * early" — both look like bytes on disk.
     */
    private fun alignmentHeadComplete(videoId: String): Boolean {
        val held = alignmentPrefixBytes(videoId)
        if (held >= MIN_ALIGNMENT_PREFIX_BYTES) return true
        val want = analysisHeadWant[videoId] ?: return false
        if (videoId in analysisHeadsInFlight) return false
        return held >= want
    }

    /**
     * The figure [VersionAudioAligner] opens by: the largest same-source
     * (non-`#alt`) copy when it is big enough to measure, and the largest copy
     * of any kind otherwise. A substitute can be a different cut of the same
     * song, so it is only worth waiting on when nothing else is on disk — and
     * asking the same question here as there is what makes "ready" mean
     * "openable with exactly these bytes".
     */
    private fun alignmentPrefixBytes(videoId: String): Long {
        val watch = Uri.parse("vibemusic://watch?v=$videoId")
        val opus = Uri.parse(AutomixAnalysisSource.opusUri(videoId))
        val renditions = renditionsOf(watch)
        val sameSource = renditions
            .filter { !it.key.endsWith("#alt") }
            .maxOfOrNull { it.cachedPrefix } ?: 0L
        if (sameSource >= MIN_ALIGNMENT_PREFIX_BYTES) return sameSource
        return maxOf(
            cachedPrefixBytes(opus),
            cachedPrefixBytes(watch),
            renditions.maxOfOrNull { it.cachedPrefix } ?: 0L,
        )
    }

    fun requestAnalysisHead(uri: Uri) {
        // Each of these gates used to stop a head dead with nothing in the
        // log to show for it: an unwired cache or upstream looked from the
        // outside exactly like a network that refuses everything.
        if (!::cache.isInitialized) {
            TrackLog.w(TAG, "analysis head for $uri not started: cache is not initialised")
            return
        }
        if (upstreamFactory == null) {
            TrackLog.w(TAG, "analysis head for $uri not started: no upstream yet")
            return
        }
        val videoId = uri.getQueryParameter("v") ?: return
        // One round per track per session, and it is sized correctly up front
        // rather than grown into. See [analysisHeadSize] for why growing it was
        // the wrong shape.
        if (analysisHeads.putIfAbsent(videoId, true) != null) return
        // Checked before the round is claimed, so the playback thread pays a set
        // lookup per tick rather than queueing coroutines four times a second on
        // top of a fetch that is still running.
        if (!analysisHeadsInFlight.add(videoId)) return
        scope.launch {
            try {
                val total = runCatching { StreamResolver.contentLength(videoId) }
                    .onFailure {
                        TrackLog.w(TAG, "contentLength failed for $videoId: ${it.message}", videoId)
                    }
                    .getOrNull() ?: 0L
                val want = analysisHeadSize(total)
                analysisHeadWant[videoId] = want
                TrackLog.w(
                    TAG,
                    "analysis head round for $videoId: total=$total want=$want " +
                        "held=${alignmentPrefixBytes(videoId)}",
                    videoId,
                )
                if (!clearPartialHead(videoId, want)) {
                    TrackLog.w(TAG, "analysis head round for $videoId skipped: partial is held elsewhere", videoId)
                    return@launch
                }
                fetch(
                    cacheKey = videoId,
                    // Do not inherit a JioSaavn/lossless StreamChoice from
                    // playback. The base key is reserved for the lightweight
                    // YouTube Opus copy used by Automix analysis.
                    uri = Uri.parse(AutomixAnalysisSource.opusUri(videoId)),
                    position = 0,
                    length = want,
                    pinKey = true,
                )
                if (alignmentPrefixBytes(videoId) < MIN_ALIGNMENT_PREFIX_BYTES) {
                    // The plain Opus copy would not come: on the networks where
                    // its googlevideo resolve fails it never does, while
                    // playback of the very same track is unbothered because it
                    // reads whichever source the substitution chose — which is
                    // also exactly what the direction that *works* measures
                    // against. So when the pinned copy comes up short, pull
                    // that copy instead: alignment opens the fullest copy on
                    // disk anyway, and a failed head here otherwise costs the
                    // whole switch its smart align while the swap goes ahead
                    // regardless.
                    pull(
                        videoId,
                        Uri.parse("vibemusic://watch?v=$videoId"),
                        0,
                        want,
                        /* pinKey = */ false,
                    )
                }
                if (total > 0) recordContentLength(videoId, total)
                val held = alignmentPrefixBytes(videoId)
                if (held < MIN_ALIGNMENT_PREFIX_BYTES) {
                    // The one line that says *this* fetch failed, as opposed to
                    // the read-ahead chatter around it: every cause below
                    // already logs its own message at debug, but nothing said
                    // where a round ended or what it had to work with.
                    TrackLog.w(
                        TAG,
                        "analysis head for $videoId came up short: " +
                            "held=$held want=$want total=$total " +
                            "(cause in the read-ahead lines around this one)",
                        videoId,
                    )
                }
            } finally {
                analysisHeadsInFlight.remove(videoId)
            }
        }
    }

    /**
     * How much of a track to pull for the analyzer, decided once from its real
     * size.
     *
     * This used to start at a megabyte and grow by [HEAD_ESCALATION] on each
     * later call, which was the wrong shape for a reason this file documents
     * elsewhere — see [discardRendition]. Each round resolves the stream again,
     * and YouTube does not promise the same rendition twice. Round one wrote a
     * megabyte of one encoding; round two skipped what was already cached and
     * wrote the *remainder of a different one* into the same entry. The result is
     * a contiguous, correctly sized, complete-looking file that decodes for a few
     * seconds and then stops at the seam — which is exactly what two tracks were
     * observed doing, one decoding 14.4s of a 153s container and another 35.5s of
     * 211.5s, both while the cache called them complete.
     *
     * One resolve, one range, one encoding. [StreamResolver] has the length
     * already, from resolving the stream, so asking first costs nothing.
     */
    private fun analysisHeadSize(total: Long): Long =
        if (total > 0) minOf(total, MAX_ANALYSIS_TRACK_BYTES) else MAX_ANALYSIS_HEAD_BYTES

    /**
     * Makes sure [videoId]'s entry is either empty or already covers [want]
     * before anything writes to it.
     *
     * A part-filled entry is the seam hazard in [analysisHeadSize] waiting to
     * happen: whatever is there came from an earlier resolve — a fetch this
     * session cancelled, or a round from a build that still escalated — and
     * filling the gap would splice a second encoding onto it. Cheaper to throw
     * the prefix away and pull one clean copy.
     *
     * @return false when the caller should not fetch: either the entry is
     *   already complete enough, or it is held by a live reader and cannot be
     *   cleared, in which case writing would create the very seam this avoids.
     */
    private fun clearPartialHead(videoId: String, want: Long): Boolean {
        val held = cache.getCachedBytes(videoId, 0, want)
        if (held <= 0L) return true
        if (held >= want) return false
        return runCatching { cache.removeResource(videoId) }
            .onSuccess {
                TrackLog.d(TAG, "cleared partial analysis head for $videoId ($held of $want)", about = videoId)
            }
            .onFailure {
                TrackLog.d(TAG, "partial head for $videoId is in use: ${it.message}", about = videoId)
            }
            .isSuccess
    }

    /**
     * Writes [videoId]'s real size into its cache metadata, which a bounded
     * fetch does not.
     *
     * Media3 records a resource's length from a response that describes the
     * whole resource. [requestAnalysisHead] asks for a megabyte, so the response
     * describes a megabyte, and the entry is left with no length at all — which
     * is not a cosmetic gap. Everything downstream divides by it: the analyzer
     * ranks renditions by how much *audio* each holds, so a length of zero makes
     * a freshly fetched head score zero seconds and lose to any sibling holding
     * a sliver of an unusable one. That is how a track whose opening had just
     * been downloaded went on reading as having nothing.
     *
     * Cheap because [StreamResolver] has the number already: it was read to
     * resolve the stream this fetch just pulled from.
     */
    private fun recordContentLength(videoId: String, total: Long) {
        if (ContentMetadata.getContentLength(cache.getContentMetadata(videoId)) > 0) return
        if (total <= 0) return
        runCatching {
            cache.applyContentMetadataMutations(
                videoId,
                ContentMetadataMutations().apply { ContentMetadataMutations.setContentLength(this, total) },
            )
        }.onFailure { TrackLog.d(TAG, "could not record length for $videoId: ${it.message}", about = videoId) }
    }

    /**
     * True once every byte of [uri]'s rendition is on disk.
     *
     * Automix's analyzer needs this before it can safely decode a track: a
     * partially fetched file may not even have a parsable container, and
     * analysing the head of a track whose tail hasn't arrived would produce a
     * grid for audio the listener will never reach through that transition.
     *
     * Reads the content length Media3 already recorded against this cache key
     * (from the upstream response, the first time anything read this rendition)
     * rather than re-deriving it per source type — unlike [cacheWholeOnce],
     * which only knows how to ask [StreamResolver] for a YouTube videoId's
     * length, this works for anything that has ever been opened through
     * [cacheFactory], YouTube or not.
     */
    fun isFullyCached(uri: Uri): Boolean {
        val contentLength = contentLengthOf(uri)
        if (contentLength <= 0) return false
        // [Cache.getCachedLength], not [Cache.getCachedBytes]. The latter counts
        // every cached byte in the span *however it is scattered*, so a
        // rendition with holes in it — which is the normal result of seeking
        // around a track while read-ahead fills the rest in behind you — reports
        // the same total as a complete one. The decoder does not skip holes: it
        // stops at the first, and the analyzer then reads the entire missing
        // remainder as trailing silence and places the mix-out anchor there.
        // That is how a four-minute track came to be analysed as ending at
        // 61 seconds and transitioned out of at 56. Contiguous-from-zero is what
        // "fully cached" was always meant to mean.
        return cachedPrefixBytes(uri) >= contentLength
    }

    /**
     * The full size of [uri]'s rendition in bytes, or 0 when it isn't known yet.
     *
     * Read from the content metadata Media3 recorded from the upstream response
     * the first time anything opened this rendition, so it is available well
     * before the bytes are.
     */
    fun contentLengthOf(uri: Uri): Long {
        if (!::cache.isInitialized) return 0L
        val key = keyFactory.buildCacheKey(DataSpec(uri))
        return ContentMetadata.getContentLength(cache.getContentMetadata(key)).coerceAtLeast(0L)
    }

    /**
     * How many bytes of [uri]'s rendition are on disk *contiguously from the
     * start*, which is the only measure a head-only decode can act on: a
     * rendition holding its last megabyte and nothing else has plenty of cached
     * bytes and no parsable beginning.
     *
     * Zero when the rendition's length isn't known yet, when nothing is cached,
     * or when the cached region doesn't start at byte 0.
     */
    fun cachedPrefixBytes(uri: Uri): Long {
        if (!::cache.isInitialized) return 0L
        val key = keyFactory.buildCacheKey(DataSpec(uri))
        // Probed over a fixed span rather than the content length. The length is
        // only recorded once something has *opened* the rendition, and the whole
        // point of this measurement is a track nothing has opened yet — read-
        // ahead has written its opening bytes and nothing else has touched it.
        // Requiring the length here made this return zero for exactly the
        // tracks it exists to describe.
        val probe = contentLengthOf(uri).takeIf { it > 0 } ?: HEAD_PROBE_BYTES
        // Negative means "this many bytes of hole", i.e. position 0 isn't cached at all.
        return cache.getCachedLength(key, 0, probe).coerceAtLeast(0L)
    }

    /**
     * One rendition of a recording, as Automix's analyzer sees it.
     *
     * [key] is a cache key, not a URI: the point of this type is to name a
     * rendition the *player* is not using, which no URI in hand refers to.
     */
    data class Rendition(val key: String, val contentLength: Long, val cachedPrefix: Long) {
        val isComplete: Boolean get() = contentLength > 0 && cachedPrefix >= contentLength
    }

    /**
     * Every rendition of [uri]'s recording that is on disk, cheapest first.
     *
     * One videoId owns up to three cache entries — the Opus stream YouTube
     * serves, a substituted source's copy (`#alt`), and a quality upgrade
     * (`#<rendition>`); see [keyFactory]. They hold the same *music*, so an
     * analysis of any of them describes all of them, and analysing the smallest
     * one costs a fraction of what the largest does. This is what lets a track
     * be analysed off a 3 MB Opus stream that finished downloading a minute ago
     * instead of waiting on the 40 MB FLAC that replaced it.
     *
     * Ordered by size because decode time tracks bytes, and because the
     * lightest complete rendition is the one that was available earliest.
     *
     * Callers must still check the durations agree before treating two
     * renditions as interchangeable — see [TrackAnalyzer]. A `#alt` entry comes
     * from a different source and can be a different cut of the same song,
     * where a shared beat grid would put every anchor seconds off.
     */
    fun renditionsOf(uri: Uri): List<Rendition> {
        if (!::cache.isInitialized) return emptyList()
        val videoId = uri.getQueryParameter("v")
            ?: return listOfNotNull(renditionFor(keyFactory.buildCacheKey(DataSpec(uri))))
        return renditionKeysFor(videoId)
            .mapNotNull(::renditionFor)
            .sortedBy { it.contentLength }
    }

    /**
     * Which cache keys belong to [videoId], memoized.
     *
     * [SimpleCache.getKeys] copies the entire key set on every call, and this
     * runs on the main thread twice per crossfade tick — four times a second,
     * against a cache holding every track ever played. Which *renditions* exist
     * changes only when a new one starts downloading, so it is safe to hold for
     * a few seconds; how much of each is on disk is not memoized and is still
     * read fresh every time.
     */
    private fun renditionKeysFor(videoId: String): List<String> {
        val now = SystemClock.elapsedRealtime()
        renditionKeys[videoId]?.let { (at, keys) ->
            if (now - at < RENDITION_KEYS_TTL_MS) return keys
        }
        val keys = cache.keys.filter { it == videoId || it.startsWith("$videoId#") }
        // An empty answer is never remembered. The head round asks this
        // question a moment before it starts writing — to log `held=` — and
        // a five-second "no keys" memo taken then hides the very bytes it is
        // about to write from [renditionsOf], while [alignmentPrefixBytes]'s
        // direct reads see them the moment they land and open the gate. The
        // aligner, which goes only through this list, would then measure an
        // empty disk for the rest of the memo's life: the switch fails, the
        // retap five seconds later succeeds, and the wait in between is this
        // entry. Cold is the one state where the list is guaranteed to change
        // next, so cold is the one state that cannot be cached.
        if (keys.isNotEmpty()) {
            renditionKeys[videoId] = now to keys
        } else {
            renditionKeys.remove(videoId)
        }
        return keys
    }

    private val renditionKeys = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    /** The cache key [uri] itself resolves to right now — the rendition the player is using. */
    fun cacheKeyOf(uri: Uri): String = keyFactory.buildCacheKey(DataSpec(uri))

    private fun renditionFor(key: String): Rendition? {
        val contentLength =
            ContentMetadata.getContentLength(cache.getContentMetadata(key)).coerceAtLeast(0L)
        val probe = contentLength.takeIf { it > 0 } ?: HEAD_PROBE_BYTES
        val prefix = cache.getCachedLength(key, 0, probe).coerceAtLeast(0L)
        return if (prefix <= 0L) null else Rendition(key, contentLength, prefix)
    }

    /**
     * A reader over one named [Rendition], whatever the player is currently
     * using.
     *
     * The key is pinned rather than derived, because [keyFactory] resolves a
     * YouTube URI to whichever rendition is live *now* — which is precisely the
     * heavy one this exists to avoid reading. The URI is still passed along for
     * [CacheDataSource] to open against; only the key decides which bytes come
     * back.
     */
    fun renditionDataSource(uri: Uri, rendition: Rendition): MediaDataSource =
        CacheMediaDataSource(
            CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(NoUpstream)
                .setCacheKeyFactory { rendition.key }
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource(),
            uri,
        )

    /**
     * A random-access reader over [uri]'s cached bytes, for the analyzer to hand
     * to [android.media.MediaExtractor]. Null when the rendition isn't fully
     * cached yet — analysis always treats that as "not ready" rather than
     * reading a partial file.
     *
     * The returned source only ever reads from disk: its upstream throws if
     * touched at all, which should never happen once [isFullyCached] is true.
     * Callers must [MediaDataSource.close] it.
     */
    fun mediaDataSource(uri: Uri): MediaDataSource? {
        if (!isFullyCached(uri)) return null
        return CacheMediaDataSource(cacheFactory(NoUpstream).createDataSource(), uri)
    }

    /**
     * The same reader over a rendition that is still downloading, for Smart
     * Fade's head-only pass.
     *
     * Nothing here truncates explicitly: a read into a region that hasn't
     * arrived reaches [NoUpstream], which throws, and [CacheMediaDataSource]
     * turns that into an end-of-stream. So a partially cached rendition presents
     * itself to [android.media.MediaExtractor] as a short file that stops where
     * the cache does, which is exactly what a head-only decode wants. Its
     * declared size is still the real one, so a container whose header describes
     * the whole track parses normally.
     *
     * Callers must check [cachedPrefixBytes] first — this only refuses the case
     * where the rendition has no beginning on disk at all. Callers must
     * [MediaDataSource.close] it.
     */
    fun headMediaDataSource(uri: Uri): MediaDataSource? {
        if (cachedPrefixBytes(uri) <= 0L) return null
        return CacheMediaDataSource(cacheFactory(NoUpstream).createDataSource(), uri)
    }

    /**
     * Never fetches. For a fully cached rendition nothing should reach this; for
     * a partially cached one, throwing is how a read past the cached prefix
     * becomes an end-of-stream instead of a download.
     */
    private object NoUpstream : DataSource.Factory {
        override fun createDataSource(): DataSource = object : DataSource {
            override fun addTransferListener(transferListener: TransferListener) {}
            override fun open(dataSpec: DataSpec): Long =
                throw IOException("Automix analysis reads only cached bytes; no upstream is wired up")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                throw IOException("Automix analysis reads only cached bytes; no upstream is wired up")
            override fun getUri(): Uri? = null
            override fun close() {}
        }
    }

    /**
     * Adapts a Media3 [DataSource] (reading only from [cache]) to the
     * [MediaDataSource] interface [android.media.MediaExtractor] wants.
     *
     * Keeps the underlying source open across consecutive sequential reads —
     * the pattern MediaExtractor actually uses — and only reopens at a new
     * position when the read pattern jumps, e.g. a seek.
     */
    private class CacheMediaDataSource(
        private val dataSource: DataSource,
        private val uri: Uri,
    ) : MediaDataSource() {
        private var isOpen = false
        private var openPosition = -1L

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (!isOpen || position != openPosition) {
                closeUpstream()
                val available = try {
                    dataSource.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
                } catch (error: IOException) {
                    return -1
                }
                isOpen = true
                openPosition = position
                if (available == 0L) return -1
            }
            val count = try {
                dataSource.read(buffer, offset, size)
            } catch (error: IOException) {
                closeUpstream()
                return -1
            }
            if (count == C.RESULT_END_OF_INPUT) {
                closeUpstream()
                return -1
            }
            openPosition += count
            return count
        }

        override fun getSize(): Long {
            closeUpstream()
            return try {
                dataSource.open(DataSpec(uri))
            } catch (error: IOException) {
                -1L
            } finally {
                closeUpstream()
            }
        }

        override fun close() {
            closeUpstream()
        }

        private fun closeUpstream() {
            if (isOpen) {
                runCatching { dataSource.close() }
                isOpen = false
            }
        }
    }

    /**
     * Pulls [length] bytes of [videoId] from [position] into the cache.
     * [CacheWriter] fetches only the gaps, so a range already partly on disk —
     * from a track played earlier, or skipped back to — costs only the rest.
     */
    private suspend fun fetch(videoId: String, position: Long, length: Long) =
        fetch(videoId, Uri.parse("vibemusic://watch?v=$videoId"), position, length)

    /**
     * [pinKey] forces the write to land under [cacheKey] instead of wherever
     * [keyFactory] would put it.
     *
     * Worth spelling out because the two are not otherwise the same thing:
     * [cacheKey] is only consulted for the "is this already here" check below,
     * while the entry actually written is chosen by [keyFactory] from the spec —
     * and [keyFactory] answers partly from the global substitution setting, not
     * from what this request resolves to. A caller that knows exactly what it is
     * fetching, as [requestAnalysisHead] does, is better off saying so than
     * letting a global decide on its behalf.
     */
    private suspend fun fetch(
        cacheKey: String,
        uri: Uri,
        position: Long,
        length: Long,
        pinKey: Boolean = false,
    ) {
        if (upstreamFactory == null) return
        if (cache.getCachedBytes(cacheKey, position, length) >= length) return

        // A cheap first knock rather than the whole range on the door.
        // Losing this entry to another writer isn't something
        // [CacheDataSource] surfaces as a failure — it quietly falls through
        // to the network and hands the bytes to nobody, which looks exactly
        // like a real fetch until the write is checked afterwards, because
        // that check has always been the only way to tell "nobody's home"
        // from "got it". Measured without this: a read-ahead fetch that had
        // lost that race read a full [CHUNK_BYTES] from the network, found
        // nothing had landed, and paid that again on every one of
        // [MAX_ATTEMPTS] retries — nine megabytes for a track that was never
        // going to cache, because whoever held the entry held it the whole
        // time. A small probe reaches the same verdict for a fraction of
        // the cost, and only a probe that actually lands is worth following
        // with the rest of the range.
        if (length > LOCK_PROBE_BYTES) {
            pull(cacheKey, uri, position, LOCK_PROBE_BYTES, pinKey)
            if (cache.getCachedBytes(cacheKey, position, LOCK_PROBE_BYTES) < LOCK_PROBE_BYTES) return
        }
        pull(cacheKey, uri, position, length, pinKey)
    }

    /** The actual network pull behind [fetch], unconditional and unchecked. */
    private suspend fun pull(cacheKey: String, uri: Uri, position: Long, length: Long, pinKey: Boolean) {
        val upstream = upstreamFactory ?: return

        // Whose track this is, taken off the URI rather than off [cacheKey]:
        // the key splits a track's renditions apart on purpose, and reading
        // ahead is the clearest case there is of work logged nowhere near the
        // track it is for. See [TrackLog.about].
        val about = mediaIdIn(uri)
        // Read-ahead is the app's largest consumer of bandwidth and, until this
        // line existed, its most invisible: whole tracks were pulled down while
        // a listener waited on a resolve for the track in front of them, and
        // nothing in the log said so. Bracketing it is what makes the overlap
        // between "reading ahead" and "waiting for sound" readable at all.
        val fetchStart = SystemClock.elapsedRealtime()
        TrackLog.d(TAG, "read-ahead fetching $cacheKey [$position, ${position + length})", about = about)

        val source = readAheadCacheFactory(upstream)
            .apply { if (pinKey) setCacheKeyFactory { cacheKey } }
            .createDataSource()
        val spec = DataSpec.Builder()
            .setUri(uri)
            .setPosition(position)
            .setLength(length)
            .build()
        val writer = CacheWriter(source, spec, /* temporaryBuffer = */ null, /* listener = */ null)

        runCatching {
            withContext(Dispatchers.IO) {
                // CacheWriter blocks in a read loop and checks this flag between
                // reads; cancelling the coroutine alone would leave it running.
                val handle = coroutineContext.job.invokeOnCompletion { writer.cancel() }
                try {
                    writer.cache()
                } finally {
                    handle.dispose()
                }
            }
        }.onFailure {
            // Expected on a skip, and never worth failing playback over — see
            // [readAheadCacheFactory] for why this is now also the ordinary
            // shape of losing the race to the player.
            TrackLog.d(TAG, "read-ahead stopped for $cacheKey: ${it.message}", about = about)
        }.onSuccess {
            TrackLog.d(
                TAG,
                "read-ahead fetched $cacheKey [$position, ${position + length}) in " +
                    "${SystemClock.elapsedRealtime() - fetchStart}ms",
                about = about,
            )
        }
    }
}
