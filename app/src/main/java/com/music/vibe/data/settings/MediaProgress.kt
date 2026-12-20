package com.music.vibe.data.settings

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * Per-item playback progress for long-form media (podcast episodes,
 * audiobook chapters). Keyed by [Song.videoId] — which for RSS episodes
 * and LibriVox chapters is the audio URL itself.
 *
 * Persisted in a dedicated SharedPreferences file. An item is marked
 * "listened" once playback reaches [LISTENED_FRACTION] of its duration.
 */
object MediaProgress {

    private const val PREF_FILE = "bitchord_media_progress"
    private const val KEY = "progress"
    private const val LISTENED_FRACTION = 0.90f

    private lateinit var prefs: SharedPreferences

    private data class Entry(
        val posMs: Long,
        val durMs: Long,
        val listened: Boolean,
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    /**
     * Serialises the JSON off the main thread.
     *
     * [record] is called from the player's progress ticker on Main; building a
     * `JSONObject` over every recorded episode and chapter and handing the
     * string to `SharedPreferences.apply()` still constructs that string on the
     * caller's thread before `apply()` queues the disk write. Coalescing onto
     * one background worker keeps the main thread down to an in-memory map put.
     */
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MediaProgressWriter").apply { isDaemon = true }
    }
    private val savePending = AtomicBoolean(false)

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        load()
    }

    private fun load() {
        val raw = prefs.getString(KEY, null) ?: return
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { id ->
                val e = obj.getJSONObject(id)
                entries[id] = Entry(e.optLong("pos"), e.optLong("dur"), e.optBoolean("listened"))
            }
        }
    }

    /**
     * Queue a write of the current [entries]. The in-memory map, which every
     * reader uses, is already up to date when this returns; only the copy on
     * disk follows a moment later. Saves that arrive while one is still queued
     * are folded into it, since it reads the map when it runs.
     */
    private fun save() {
        if (!::prefs.isInitialized) return
        if (!savePending.compareAndSet(false, true)) return
        writer.execute {
            savePending.set(false)
            runCatching { writeNow() }
        }
    }

    private fun writeNow() {
        val obj = JSONObject()
        entries.forEach { (id, e) ->
            obj.put(id, JSONObject().put("pos", e.posMs).put("dur", e.durMs).put("listened", e.listened))
        }
        prefs.edit().putString(KEY, obj.toString()).apply()
    }

    @Synchronized
    fun record(id: String, posMs: Long, durMs: Long) {
        if (id.isBlank() || durMs <= 0L) return
        val prev = entries[id]
        val clampedPos = posMs.coerceAtLeast(0L)
        val effectiveDur = if (durMs > 0L) durMs else (prev?.durMs ?: 0L)
        val listened = (prev?.listened == true) ||
            (effectiveDur > 0L && clampedPos >= effectiveDur * LISTENED_FRACTION)
        entries[id] = Entry(clampedPos, effectiveDur, listened)
        save()
    }

    fun positionMs(id: String): Long = entries[id]?.posMs?.takeIf { it > 0 } ?: 0L

    fun durationMs(id: String): Long = entries[id]?.durMs ?: 0L

    fun isListened(id: String): Boolean = entries[id]?.listened == true

    /** 0..1 progress, null when nothing recorded. */
    fun fraction(id: String): Float? {
        val e = entries[id] ?: return null
        if (e.durMs <= 0L) return null
        return (e.posMs.toFloat() / e.durMs.toFloat()).coerceIn(0f, 1f)
    }

    fun clear(id: String) {
        if (entries.remove(id) != null) save()
    }
}
