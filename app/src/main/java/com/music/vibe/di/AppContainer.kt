package com.music.vibe.di

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.music.vibe.auth.AuthStore
import com.music.vibe.data.LocalMediaRepository
import com.music.vibe.data.YtMusicRepository
import com.music.vibe.data.canvas.CanvasCache
import com.music.vibe.data.canvas.SpotifyToken
import com.music.vibe.data.db.VibeDatabase
import com.music.vibe.data.innertube.AndroidStreamHooks
import com.music.vibe.data.listentogether.ListenTogether
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.MediaProgress
import com.music.vibe.data.settings.PodcastLibrary
import com.music.vibe.data.settings.SearchHistory
import com.music.vibe.data.sources.SourceRegistry
import com.music.vibe.data.stats.ArtistFacts
import com.music.vibe.data.stats.ListeningStats
import com.music.vibe.download.Downloads
import com.music.vibe.playback.AudioCache
import com.music.vibe.playback.LastPlayed
import com.music.vibe.playback.OriginalVersion
import com.music.vibe.playback.PartyPersonalQueueStash
import com.music.vibe.playback.audio.LosslessOutput
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Injectable coroutine dispatchers so repositories, ViewModels, and services
 * can be tested deterministically without hardcoded `Dispatchers.IO`.
 */
data class DispatcherProvider(
    val io: CoroutineDispatcher = Dispatchers.IO,
    val default: CoroutineDispatcher = Dispatchers.Default,
    val main: CoroutineDispatcher = Dispatchers.Main,
)

/**
 * Lightweight dependency injection container managing application-scoped
 * database, coroutine scope, dispatchers, and core repositories/stores.
 *
 * Replaces scattered unmanaged `CoroutineScope(SupervisorJob() + Dispatchers.IO)`
 * allocations and untyped `.init(context)` sequences with a single structured
 * graph owned by [com.music.vibe.VibeMusicApplication].
 */
class AppContainer(
    context: Context,
    val dispatchers: DispatcherProvider = DispatcherProvider(),
    databaseOverride: VibeDatabase? = null,
) {
    val appContext: Context = context.applicationContext

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.io)

    val database: VibeDatabase by lazy { databaseOverride ?: VibeDatabase.getInstance(appContext) }

    val authStore: AuthStore by lazy { AuthStore(appContext) }

    val youTubeRepository: YtMusicRepository = YtMusicRepository

    val localMediaRepository: LocalMediaRepository = LocalMediaRepository

    /**
     * Initializes application stores without stalling the main thread on
     * SQLite migrations, disk scans, or Keystore round trips.
     */
    @OptIn(UnstableApi::class)
    fun initializeCoreStores() {
        AppSettings.init(appContext, authStore)
        LosslessOutput.init(appContext)
        ListenTogether.init(appContext)
        AudioCache.init(appContext)
        SourceRegistry.expectInit()
        // Move SQLite open/migration and disk-backed store loads off the main
        // thread so Application.onCreate() never stalls first-frame rendering.
        applicationScope.launch(dispatchers.io) {
            PodcastLibrary.init(appContext)
            MediaProgress.init(appContext)
            // Warm the SQLite database & run any legacy migration once on IO
            // before DAO-backed stores read from it.
            database
            SearchHistory.init(appContext)
            LastPlayed.init(appContext)
            PartyPersonalQueueStash.init(appContext)
            OriginalVersion.init(appContext)
            Downloads.init(appContext)
            ListeningStats.init(appContext)
        }
        applicationScope.launch(dispatchers.io) {
            AndroidStreamHooks.initInnerTubeX(appContext)
        }
        applicationScope.launch(dispatchers.io) {
            SourceRegistry.init(appContext)
            CanvasCache.init(appContext)
            ArtistFacts.init(appContext)
            SpotifyToken.init(appContext)
        }
    }

    fun close() {
        applicationScope.cancel()
    }

    companion object {
        @Volatile
        private var current: AppContainer? = null

        private val fallbackScope: CoroutineScope by lazy {
            CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }

        val appScope: CoroutineScope
            get() = current?.applicationScope ?: fallbackScope

        fun get(context: Context): AppContainer {
            return current ?: synchronized(this) {
                current ?: AppContainer(context.applicationContext).also { current = it }
            }
        }

        internal fun install(container: AppContainer) {
            current = container
        }

        internal fun setInstance(container: AppContainer) {
            current = container
        }
    }
}
