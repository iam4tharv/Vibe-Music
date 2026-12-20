package com.music.vibe.playback

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import com.music.vibe.data.NerdStats
import com.music.vibe.data.TrackLog
import com.music.vibe.data.discord.DiscordRPC
import com.music.vibe.data.discord.discordAudioQualityLine
import com.music.vibe.data.model.Song
import com.music.vibe.data.scrobbling.LastFM
import com.music.vibe.data.scrobbling.ListenBrainzManager
import com.music.vibe.data.scrobbling.ScrobbleManager
import com.music.vibe.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Self-contained coordinator extracted from [PlaybackService] owning external listening
 * telemetry and presence integrations:
 *  - Last.fm [ScrobbleManager] lifecycle & settings observer
 *  - ListenBrainz playing-now / finished listen submissions
 *  - Discord Rich Presence ([DiscordRPC]) gateway connection, presence updates, and teardown
 */
internal class ScrobbleAndPresenceCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val currentPlayer: () -> ExoPlayer?,
) {
    private var scrobbleManager: ScrobbleManager? = null
    private var listenBrainzSong: Song? = null
    private var listenBrainzStartMs: Long = 0L
    private var listenBrainzDurationMs: Long? = null

    /**
     * The gateway connection publishing what's playing to Discord, or null when
     * the feature is off or no account is connected. See [DiscordRPC].
     */
    private var discordRpc: DiscordRPC? = null

    /**
     * In-flight presence push, held so a newer track change or pause cancels
     * an older network call before it can overwrite current status.
     */
    private var discordUpdateJob: Job? = null

    /**
     * Tracks whether a Discord presence has been published and not yet cleared so
     * pauses never dial Discord solely to clear an absent card.
     */
    private var discordPresenceUp = false

    fun start() {
        observeScrobbling()
        observeDiscord()
    }

    fun onIsPlayingChanged(
        isPlaying: Boolean,
        song: Song?,
        positionMs: Long,
        durationMs: Long?,
        exoPlayer: ExoPlayer,
    ) {
        scrobbleManager?.onPlayerStateChanged(isPlaying, song, durationMs)

        // ListenBrainz: "now playing" on play/resume too, not just on
        // transition — a track started from idle or resumed from pause
        // otherwise stays silent on the site.
        if (isPlaying && song != null) {
            if (listenBrainzSong?.videoId != song.videoId || listenBrainzStartMs == 0L) {
                listenBrainzSong = song
                listenBrainzStartMs = System.currentTimeMillis()
                listenBrainzDurationMs = durationMs
            } else if (listenBrainzDurationMs == null) {
                listenBrainzDurationMs = durationMs
            }
            submitListenBrainzPlayingNow(song, positionMs, durationMs)
        }

        // Discord: a pause has to clear the presence, not just stop
        // refreshing it. Discord's countdown runs on its own clock from the
        // timestamps it was given, so a presence left up while paused goes
        // on advancing through a song that has stopped — and finishes it.
        if (isPlaying) {
            pushDiscordPresence(exoPlayer)
        } else {
            clearDiscordPresence()
        }
    }

    fun onSeek(exoPlayer: ExoPlayer) {
        if (exoPlayer.isPlaying) {
            pushDiscordPresence(exoPlayer)
        }
    }

    fun onTrackTransition(
        newSong: Song?,
        durationMs: Long?,
        previousEnded: Boolean,
        isPlaying: Boolean,
    ) {
        scrobbleManager?.onSongStop()
        if (isPlaying) {
            scrobbleManager?.onSongStart(newSong, durationMs)
        }

        // ListenBrainz: submit finished for old song, playing_now for new song.
        // The finished listen only counts when the track actually ended —
        // an auto-advance, a repeat, or a crossfade at the very end. A
        // manual skip (SEEK) means the song wasn't listened to, so it must
        // not be scrobbled.
        val prevSong = listenBrainzSong
        val prevStart = listenBrainzStartMs
        if (prevSong != null && previousEnded && prevStart > 0L) {
            submitListenBrainzFinished(prevSong, prevStart, listenBrainzDurationMs)
        }
        listenBrainzSong = newSong
        listenBrainzStartMs = if (isPlaying) System.currentTimeMillis() else 0L
        listenBrainzDurationMs = durationMs
        if (newSong != null && isPlaying) {
            submitListenBrainzPlayingNow(newSong, 0L, durationMs)
        }
    }

    fun onPlaybackEnded(fallbackDurationMs: Long?) {
        // The last track finished with nothing after it, so no
        // transition will ever close it out. Scrobble it now.
        val lastSong = listenBrainzSong
        if (lastSong != null && listenBrainzStartMs > 0L) {
            val lastStart = listenBrainzStartMs
            val lastDuration = listenBrainzDurationMs ?: fallbackDurationMs
            submitListenBrainzFinished(lastSong, lastStart, lastDuration)
        }
        listenBrainzSong = null
        listenBrainzStartMs = 0L
        listenBrainzDurationMs = null
    }

    /**
     * Publishes the track [exoPlayer] is on as the user's Discord presence.
     */
    fun pushDiscordPresence(exoPlayer: ExoPlayer) {
        val rpc = discordRpc ?: return
        val song = exoPlayer.currentMediaItem?.toSong() ?: return
        val positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val durationMs = exoPlayer.duration.takeIf { it > 0 } ?: 0L
        val speed = AppSettings.playbackSpeed.value
        val audioQuality = discordAudioQualityLine(NerdStats.current.value)
            .takeIf { AppSettings.discordShowAudioQuality.value }

        discordUpdateJob?.cancel()
        discordPresenceUp = true
        discordUpdateJob = scope.launch(Dispatchers.IO) {
            rpc.updateSong(
                song = song,
                currentPlaybackTimeMillis = positionMs,
                durationMillis = durationMs,
                playbackSpeed = speed,
                useDetails = AppSettings.discordUseDetails.value,
                status = AppSettings.discordStatus.value,
                button1Text = AppSettings.discordButton1Text.value,
                button1Visible = AppSettings.discordButton1Visible.value,
                button2Text = AppSettings.discordButton2Text.value,
                button2Visible = AppSettings.discordButton2Visible.value,
                activityType = AppSettings.discordActivityType.value,
                activityName = AppSettings.discordActivityName.value,
                audioQuality = audioQuality,
            ).onFailure {
                TrackLog.d("VibeMusic", "Discord presence failed: ${it.message}", about = song.videoId)
            }
        }
    }

    /**
     * Takes the presence down while leaving the gateway socket alive for quick resume.
     */
    fun clearDiscordPresence() {
        val rpc = discordRpc ?: return
        if (!discordPresenceUp) return
        discordPresenceUp = false
        discordUpdateJob?.cancel()
        discordUpdateJob = scope.launch(Dispatchers.IO) {
            runCatching { rpc.close() }
        }
    }

    /**
     * Closes out in-progress ListenBrainz and Discord sessions on service destroy
     * using an independent IO scope so final network flushes survive [scope] cancellation.
     */
    fun destroy(finalDurationMs: Long?) {
        val lastSong = listenBrainzSong
        if (lastSong != null && listenBrainzStartMs > 0L) {
            val lbEnabled =
                AppSettings.scrobblingAvailable && AppSettings.listenBrainzEnabled.value
            val lbToken = AppSettings.listenBrainzToken.value
            if (lbEnabled && lbToken.isNotBlank()) {
                val lastStart = listenBrainzStartMs
                com.music.vibe.di.AppContainer.appScope.launch {
                    withTimeoutOrNull(DISCORD_TEARDOWN_TIMEOUT_MS) {
                        runCatching {
                            ListenBrainzManager.submitFinished(
                                lbToken,
                                lastSong,
                                lastStart,
                                System.currentTimeMillis(),
                                finalDurationMs,
                                AppSettings.listenBrainzPrimaryArtistOnly.value,
                            )
                        }
                    }
                }
            }
        }
        listenBrainzSong = null
        listenBrainzStartMs = 0L
        listenBrainzDurationMs = null

        scrobbleManager?.destroy()
        scrobbleManager = null

        discordUpdateJob?.cancel()
        discordUpdateJob = null
        discordRpc?.let { rpc ->
            discordRpc = null
            val wasUp = discordPresenceUp
            discordPresenceUp = false
            com.music.vibe.di.AppContainer.appScope.launch {
                withTimeoutOrNull(DISCORD_TEARDOWN_TIMEOUT_MS) {
                    if (wasUp) runCatching { rpc.close() }
                }
                runCatching { rpc.closeRPC() }
            }
        }
    }

    private fun observeScrobbling() {
        scope.launch {
            combine<Any, ScrobblingSnapshot>(
                AppSettings.lastfmEnabled,
                AppSettings.lastfmScrobbleEnabled,
                AppSettings.lastfmNowPlaying,
                AppSettings.lastfmPrimaryArtistOnly,
                AppSettings.lastfmSessionKey,
                AppSettings.lastfmApiKey,
                AppSettings.lastfmSecret,
                AppSettings.lastfmEndpoint,
                AppSettings.scrobbleMinDuration,
                AppSettings.scrobbleDelayPercent,
                AppSettings.scrobbleDelaySeconds,
            ) { values ->
                ScrobblingSnapshot(
                    lastfmEnabled = values[0] as Boolean,
                    scrobbleEnabled = values[1] as Boolean,
                    nowPlaying = values[2] as Boolean,
                    primaryArtistOnly = values[3] as Boolean,
                    sessionKey = values[4] as String,
                    apiKey = values[5] as String,
                    secret = values[6] as String,
                    endpoint = values[7] as String,
                    minDuration = values[8] as Int,
                    delayPercent = values[9] as Float,
                    delaySeconds = values[10] as Int,
                )
            }.collectLatest { snapshot ->
                val shouldEnable = AppSettings.scrobblingAvailable &&
                    snapshot.lastfmEnabled &&
                    snapshot.scrobbleEnabled &&
                    snapshot.sessionKey.isNotBlank() &&
                    snapshot.apiKey.isNotBlank() &&
                    snapshot.secret.isNotBlank()

                if (!shouldEnable) {
                    scrobbleManager?.destroy()
                    scrobbleManager = null
                    return@collectLatest
                }

                LastFM.configure(
                    endpoint = snapshot.endpoint.ifBlank { LastFM.DEFAULT_API_ENDPOINT },
                    apiKey = snapshot.apiKey,
                    secret = snapshot.secret,
                    sessionKey = snapshot.sessionKey,
                )
                val manager = scrobbleManager ?: ScrobbleManager(scope).also {
                    scrobbleManager = it
                }
                manager.minSongDuration = snapshot.minDuration
                manager.scrobbleDelayPercent = snapshot.delayPercent
                manager.scrobbleDelaySeconds = snapshot.delaySeconds
                manager.useNowPlaying = snapshot.nowPlaying
                manager.usePrimaryArtistOnly = snapshot.primaryArtistOnly

                currentPlayer()?.let { exoPlayer ->
                    if (exoPlayer.isPlaying) {
                        manager.onPlayerStateChanged(
                            isPlaying = true,
                            song = exoPlayer.currentMediaItem?.toSong(),
                            durationMs = exoPlayer.duration.takeIf { it > 0 },
                        )
                    }
                }
            }
        }
    }

    private fun observeDiscord() {
        scope.launch {
            combine(
                AppSettings.discordToken,
                AppSettings.discordRpcEnabled,
            ) { token, enabled -> token.takeIf { enabled && it.isNotBlank() } }
                .distinctUntilChanged()
                .collectLatest { token ->
                    discordUpdateJob?.cancel()
                    discordRpc?.let { rpc ->
                        val wasUp = discordPresenceUp
                        discordPresenceUp = false
                        withContext(Dispatchers.IO + NonCancellable) {
                            withTimeoutOrNull(DISCORD_TEARDOWN_TIMEOUT_MS) {
                                if (wasUp) runCatching { rpc.close() }
                            }
                            runCatching { rpc.closeRPC() }
                        }
                    }
                    discordRpc = null

                    if (token == null) return@collectLatest
                    discordRpc = DiscordRPC(context, token)
                    currentPlayer()?.takeIf { it.isPlaying }?.let(::pushDiscordPresence)
                }
        }

        scope.launch {
            combine<Any, List<Any>>(
                AppSettings.discordUseDetails,
                AppSettings.discordStatus,
                AppSettings.discordActivityType,
                AppSettings.discordActivityName,
                AppSettings.discordButton1Text,
                AppSettings.discordButton1Visible,
                AppSettings.discordButton2Text,
                AppSettings.discordButton2Visible,
                AppSettings.playbackSpeed,
            ) { it.toList() }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    currentPlayer()?.takeIf { p -> p.isPlaying }?.let(::pushDiscordPresence)
                }
        }

        scope.launch {
            combine(
                NerdStats.current,
                AppSettings.discordShowAudioQuality,
            ) { stats, enabled ->
                discordAudioQualityLine(stats).takeIf { enabled }
            }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    currentPlayer()?.takeIf { p -> p.isPlaying }?.let(::pushDiscordPresence)
                }
        }

        scope.launch {
            AppSettings.meteredConnection
                .drop(1)
                .collect { metered ->
                    if (metered == null) return@collect
                    val rpc = discordRpc ?: return@collect
                    withContext(Dispatchers.IO) { runCatching { rpc.wakeUp() } }
                    if (discordPresenceUp) {
                        currentPlayer()?.takeIf { p -> p.isPlaying }?.let(::pushDiscordPresence)
                    }
                }
        }
    }

    private fun submitListenBrainzFinished(song: Song, startMs: Long, durationMs: Long?) {
        val lbEnabled = AppSettings.scrobblingAvailable && AppSettings.listenBrainzEnabled.value
        val lbToken = AppSettings.listenBrainzToken.value
        if (!lbEnabled || lbToken.isBlank()) return
        val endMs = System.currentTimeMillis()
        scope.launch {
            ListenBrainzManager.submitFinished(
                lbToken,
                song,
                startMs,
                endMs,
                durationMs,
                AppSettings.listenBrainzPrimaryArtistOnly.value,
            )
        }
    }

    private fun submitListenBrainzPlayingNow(song: Song, positionMs: Long, durationMs: Long?) {
        val lbEnabled = AppSettings.scrobblingAvailable && AppSettings.listenBrainzEnabled.value
        val lbToken = AppSettings.listenBrainzToken.value
        if (!lbEnabled || lbToken.isBlank()) return
        scope.launch {
            ListenBrainzManager.submitPlayingNow(
                lbToken,
                song,
                positionMs,
                durationMs,
                AppSettings.listenBrainzPrimaryArtistOnly.value,
            )
        }
    }

    private data class ScrobblingSnapshot(
        val lastfmEnabled: Boolean,
        val scrobbleEnabled: Boolean,
        val nowPlaying: Boolean,
        val primaryArtistOnly: Boolean,
        val sessionKey: String,
        val apiKey: String,
        val secret: String,
        val endpoint: String,
        val minDuration: Int,
        val delayPercent: Float,
        val delaySeconds: Int,
    )

    companion object {
        internal const val DISCORD_TEARDOWN_TIMEOUT_MS = 3_000L
    }
}
