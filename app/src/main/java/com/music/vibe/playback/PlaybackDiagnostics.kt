package com.music.vibe.playback

import androidx.media3.common.Player

/**
 * Lightweight, thread-safe snapshot of live playback and service health for diagnostic exports.
 *
 * Updated by [PlaybackService] on lifecycle and player state changes so [LogExporter] can read
 * accurate MediaSession, foreground-service, and player state from `Dispatchers.IO` without
 * binding to the service or hopping onto the main thread.
 */
object PlaybackDiagnostics {

    const val DEFAULT_PLAYBACK_CHANNEL_ID = "vibe_music_playback"

    data class Snapshot(
        val serviceRunning: Boolean = false,
        val foregroundRunning: Boolean = false,
        val mediaSessionActive: Boolean = false,
        val playerState: Int = Player.STATE_IDLE,
        val isPlaying: Boolean = false,
        val playWhenReady: Boolean = false,
        val playbackChannelId: String = DEFAULT_PLAYBACK_CHANNEL_ID,
    ) {
        val playerStateName: String
            get() = when (playerState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN($playerState)"
            }

        val playbackStateSummary: String
            get() = when {
                !serviceRunning -> "STOPPED (service not running)"
                isPlaying -> "PLAYING"
                playerState == Player.STATE_BUFFERING -> "BUFFERING"
                playerState == Player.STATE_READY && !playWhenReady -> "PAUSED"
                playerState == Player.STATE_ENDED -> "ENDED"
                else -> "IDLE"
            }
    }

    @Volatile
    var snapshot: Snapshot = Snapshot()
        private set

    fun onServiceStarted(
        mediaSessionActive: Boolean,
        playerState: Int,
        isPlaying: Boolean,
        playWhenReady: Boolean,
        playbackChannelId: String = DEFAULT_PLAYBACK_CHANNEL_ID,
    ) {
        snapshot = snapshot.copy(
            serviceRunning = true,
            mediaSessionActive = mediaSessionActive,
            playerState = playerState,
            isPlaying = isPlaying,
            playWhenReady = playWhenReady,
            playbackChannelId = playbackChannelId,
        )
    }

    fun updatePlayerState(
        playerState: Int,
        isPlaying: Boolean,
        playWhenReady: Boolean,
        mediaSessionActive: Boolean,
    ) {
        snapshot = snapshot.copy(
            serviceRunning = true,
            mediaSessionActive = mediaSessionActive,
            playerState = playerState,
            isPlaying = isPlaying,
            playWhenReady = playWhenReady,
        )
    }

    fun updateForeground(running: Boolean) {
        snapshot = snapshot.copy(foregroundRunning = running)
    }

    fun onServiceDestroyed() {
        snapshot = Snapshot(
            serviceRunning = false,
            foregroundRunning = false,
            mediaSessionActive = false,
            playerState = Player.STATE_IDLE,
            isPlaying = false,
            playWhenReady = false,
            playbackChannelId = snapshot.playbackChannelId,
        )
    }
}
