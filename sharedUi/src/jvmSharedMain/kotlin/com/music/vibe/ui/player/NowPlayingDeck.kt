package com.music.vibe.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.request.ImageRequest
import com.music.vibe.data.bestpart.BestPartCurrent
import com.music.vibe.data.lyrics.LyricLine
import com.music.vibe.data.lyrics.LyricsSource
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.isPodcastOrAudiobook
import com.music.vibe.playback.PlaybackPosition
import com.music.vibe.ui.LyricsProviderState
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi

/**
 * Overlays, portrait deck, and inline lyrics/queue panels extracted from
 * [NowPlayingScreen] to keep the main player composable focused on
 * choreography and gesture transitions.
 */
@Composable
@OptIn(ExperimentalHazeApi::class, ExperimentalHazeMaterialsApi::class)
internal fun NowPlayingOverlays(
    song: Song,
    artRequest: ImageRequest,
    accountName: String?,
    playerHaze: HazeState,
    isPlaying: Boolean,
    isLoading: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    shown: () -> Float,
    hasPrevious: Boolean,
    hasNext: Boolean,
    controlsLocked: Boolean,
    lyricsSource: LyricsSource?,
    lyricsProviderStates: Map<LyricsSource, LyricsProviderState>,
    onSelectLyricsProvider: (LyricsSource) -> Unit,
    lyricsOffsetOpen: Boolean,
    onDismissLyricsOffset: () -> Unit,
    lyricsOffsetMs: Int,
    activeBestPart: BestPartCurrent?,
    showBestPartSheet: Boolean,
    onDismissBestPartSheet: () -> Unit,
    showAudioOutput: Boolean,
    onDismissAudioOutput: () -> Unit,
    showLyricsProviders: Boolean,
    onDismissLyricsProviders: () -> Unit,
    showAudioPipeline: Boolean,
    onOpenAudioPipeline: () -> Unit,
    onDismissAudioPipeline: () -> Unit,
    showCast: Boolean,
    onOpenCast: () -> Unit,
    onDismissCast: () -> Unit,
    showListenTogetherMembers: Boolean,
    onDismissListenTogetherMembers: () -> Unit,
    onManageListenTogether: () -> Unit,
    lyricsShare: LyricsShareRequest?,
    onDismissLyricsShare: () -> Unit,
    videoFullscreenActive: Boolean,
    videoFullscreenLandscape: Boolean,
    onToggleVideoFullscreenLandscape: () -> Unit,
    onExitVideoFullscreen: () -> Unit,
    onSeek: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onSwitchToAudio: (() -> Unit)?,
) {
    if (showAudioOutput) {
        AudioOutputSheet(
            hazeState = playerHaze,
            accountName = accountName,
            onDismiss = onDismissAudioOutput,
            onOpenPipeline = onOpenAudioPipeline,
            onOpenCast = onOpenCast,
            showAudioPipeline = !song.isPodcastOrAudiobook,
        )
    }
    if (showLyricsProviders) {
        LyricsProviderSheet(
            hazeState = playerHaze,
            currentSource = lyricsSource,
            states = lyricsProviderStates,
            onSelect = onSelectLyricsProvider,
            onDismiss = onDismissLyricsProviders,
        )
    }
    if (showAudioPipeline && !song.isPodcastOrAudiobook) {
        AudioPipelineDialog(
            hazeState = playerHaze,
            isPlaying = isPlaying,
            onDismiss = onDismissAudioPipeline,
        )
    }
    if (showCast) {
        PlayerPlatform.host.CastDialog(
            hazeState = playerHaze,
            onDismiss = onDismissCast,
        )
    }
    if (showListenTogetherMembers) {
        ListenTogetherMembersSheet(
            hazeState = playerHaze,
            onDismiss = onDismissListenTogetherMembers,
            onManage = onManageListenTogether,
        )
    }
    if (lyricsOffsetOpen) {
        LyricsOffsetSheet(
            hazeState = playerHaze,
            onDismiss = onDismissLyricsOffset,
        )
    }
    if (showBestPartSheet) {
        BestPartSheet(
            song = song,
            current = activeBestPart,
            position = position,
            durationMs = durationMs,
            lyricsOffsetMs = lyricsOffsetMs,
            hazeState = playerHaze,
            onPreviewSeek = onSeek,
            onSave = { lyricsMs ->
                PlayerPlatform.host.setBestPartMine(
                    song = song,
                    ms = lyricsMs,
                    durationMs = durationMs,
                    positionMs = position.positionMs,
                )
            },
            onReset = {
                PlayerPlatform.host.setBestPartMine(
                    song = song,
                    ms = null,
                    durationMs = durationMs,
                    positionMs = position.positionMs,
                )
            },
            onDismiss = onDismissBestPartSheet,
        )
    }
    lyricsShare?.let { request ->
        PlayerPlatform.host.LyricsShareSheet(
            hazeState = playerHaze,
            request = request,
            onDismiss = onDismissLyricsShare,
        )
    }
    if (videoFullscreenActive) {
        FullscreenMusicVideoOverlay(
            song = song,
            artRequest = artRequest,
            isPlaying = isPlaying,
            isLoading = isLoading,
            position = position,
            durationMs = durationMs,
            shown = shown,
            hasPrevious = hasPrevious,
            hasNext = hasNext,
            controlsLocked = controlsLocked,
            onPlayPause = onPlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onScrub = onScrub,
            onScrubFinished = onScrubFinished,
            onSwitchToAudio = onSwitchToAudio,
            onExitFullscreen = onExitVideoFullscreen,
            forceLandscape = videoFullscreenLandscape,
            onToggleLandscape = onToggleVideoFullscreenLandscape,
        )
    }
}

@Composable
internal fun PortraitPlayerDeck(
    song: Song,
    isPlaying: Boolean,
    isLoading: Boolean,
    audioVersionSwitching: Boolean,
    versionSwitching: Boolean,
    mixing: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    shown: () -> Float,
    scrub: PlayerScrub,
    volume: PlayerVolume,
    hasPrevious: Boolean,
    pastRestartPoint: Boolean,
    hasNext: Boolean,
    controlsLocked: Boolean,
    lyricsOpen: Boolean,
    lyricsControlsOpen: Boolean,
    queueOpen: Boolean,
    queueControlsOpen: Boolean,
    syncedLyricsEnabled: Boolean,
    lyricsUnavailable: Boolean,
    lyricsLoadingText: String,
    lyricsTranslation: LyricsTranslationUi,
    lyricsPlayhead: LyricPlayhead,
    lyricPicker: LyricsPicker,
    activeBestPart: BestPartCurrent?,
    lyricsOffsetMs: Int,
    bestPartButtonEnabled: Boolean,
    bestMark: Float?,
    hideVolumeBar: Boolean,
    controlSpread: Dp,
    spotifyCanvasPresentation: Boolean,
    spotifyCanvasControlsOpen: Boolean,
    spotifyCanvasDeckHeight: Dp,
    onSpotifyCanvasDeckHeightChange: (Dp) -> Unit,
    playerDeckReveal: Animatable<Float, AnimationVector1D>,
    fadeIn: () -> Boolean,
    onOpenLyrics: () -> Unit,
    onOpenLyricsProviders: () -> Unit,
    onOpenBestPartSheet: () -> Unit,
    onSeek: (Long) -> Unit,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
    playerActions: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    SlidingPlayerDeck(
        visible = !lyricPicker.picking &&
            (!lyricsOpen || lyricsControlsOpen) &&
            (!queueOpen || queueControlsOpen) &&
            (!spotifyCanvasPresentation || spotifyCanvasControlsOpen || mixing),
        reveal = playerDeckReveal,
        fadeIn = fadeIn,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.onSizeChanged { size ->
                if (spotifyCanvasPresentation) {
                    val measuredHeight = with(density) { size.height.toDp() }
                    if (measuredHeight != spotifyCanvasDeckHeight) {
                        onSpotifyCanvasDeckHeightChange(measuredHeight)
                    }
                }
            },
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = PLAYER_MAX_WIDTH)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!lyricsOpen && syncedLyricsEnabled) {
                    CurrentLyricStrip(
                        lines = lyricsTranslation.displayedLyrics,
                        trackKey = song.videoId,
                        playhead = lyricsPlayhead,
                        isPlaying = isPlaying && position.advancing,
                        durationMs = durationMs,
                        lyricsUnavailable = lyricsUnavailable,
                        loadingText = lyricsLoadingText,
                        onClick = onOpenLyrics,
                    )
                }
                if (!lyricsOpen && !syncedLyricsEnabled && !song.isPodcastOrAudiobook) {
                    Text(
                        text = "\u00A0",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationY = 6.dp.toPx() }
                            .padding(vertical = 4.dp),
                    )
                }
                if (lyricsOpen) {
                    LyricsStatusWithChange(
                        status = lyricsTranslation.status,
                        onStatusClick = onOpenLyricsProviders,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationY = 6.dp.toPx() }
                            .padding(vertical = 4.dp),
                    )
                }
                val transitionWindow by PlayerSettings.smartTransitionWindow.collectAsStateWithLifecycle()
                PlayerScrubber(
                    shown = shown,
                    durationMs = durationMs,
                    loading = versionSwitching,
                    mixing = mixing && !scrub.scrubbing,
                    transitionWindow = if (song.isPodcastOrAudiobook) {
                        null
                    } else {
                        transitionWindow
                            ?.takeIf { !scrub.scrubbing && it.end > it.start }
                            ?.let { it.start..it.end }
                    },
                    bestMark = bestMark.takeIf { !scrub.scrubbing },
                    onScrub = onScrub,
                    onScrubFinished = onScrubFinished,
                ) {
                    PlaybackQualityLabel(
                        song = song,
                        isLoading = isLoading,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 8.dp),
                    )
                }

                Spacer(Modifier.height(8.dp + controlSpread / 2))

                TransportRow(
                    isPlaying = isPlaying,
                    isLoading = isLoading || audioVersionSwitching,
                    previousEnabled = !controlsLocked &&
                        (hasPrevious || pastRestartPoint),
                    nextEnabled = !controlsLocked && hasNext,
                    onPrevious = onPrevious,
                    onPlayPause = onPlayPause,
                    onNext = onNext,
                )

                Spacer(Modifier.height(12.dp + controlSpread / 2))

                if (!hideVolumeBar) {
                    VolumeRow(
                        value = { volume.level.value },
                        onValueChange = onVolumeChange,
                        onValueChangeFinished = onVolumeChangeFinished,
                    )
                } else {
                    Spacer(Modifier.height(VOLUME_ROW_HEIGHT))
                }

                Spacer(Modifier.height(6.dp))

                playerActions()
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
internal fun BoxScope.PortraitInlinePanels(
    song: Song,
    lyrics: List<LyricLine>?,
    lyricsUnavailable: Boolean,
    lyricsOpen: Boolean,
    lyricsControlsOpen: Boolean,
    onLyricsControlsOpenChange: (Boolean) -> Unit,
    onLyricsScrollingChange: (Boolean) -> Unit,
    lyricsTranslation: LyricsTranslationUi,
    lyricsPlayhead: LyricPlayhead,
    lyricPicker: LyricsPicker,
    lyricsShareEnabled: Boolean,
    startLyricsSharePick: () -> Unit,
    seekToLyric: (Long) -> Unit,
    isPlaying: Boolean,
    position: PlaybackPosition,
    collapseDone: Boolean,
    playerPrewarmStage: Int,
    panelFade: Animatable<Float, AnimationVector1D>,
    queue: List<Song>,
    queueIndex: Int,
    autoplayEnabled: Boolean,
    controlsLocked: Boolean,
    queueOpen: Boolean,
    queueShowing: Boolean,
    queueDragging: Boolean,
    queueSlide: MutableFloatState,
    onJumpTo: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onMoveInQueue: (Int, Int) -> Unit,
    onClearQueue: () -> Unit,
    onQueueScrollingChange: (Boolean) -> Unit,
    onQueueDragActiveChange: (Boolean) -> Unit,
    onQueueControlsOpenChange: (Boolean) -> Unit,
) {
    val lyricsPanelVisible = lyricsOpen && collapseDone
    if (lyricsPanelVisible || playerPrewarmStage >= 2) {
        LyricsTranslationMotion(
            trigger = lyricsTranslation.transition,
            reduceMotion = lyricsTranslation.reduceMotion,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = HEADER_HEIGHT)
                .offset {
                    if (lyricsPanelVisible) IntOffset.Zero else IntOffset(100_000, 0)
                }
                .graphicsLayer { alpha = if (lyricsPanelVisible) panelFade.value else 0f },
        ) { particleProgress ->
            LyricsPanel(
                lines = lyrics.orEmpty(),
                subLines = lyricsTranslation.subLines,
                trackKey = song.videoId,
                playhead = lyricsPlayhead,
                looking = !lyricsUnavailable,
                isPlaying = isPlaying && position.advancing,
                active = lyricsPanelVisible,
                onSeekToLine = seekToLyric,
                controlsOpen = lyricsControlsOpen,
                onRevealControls = { onLyricsControlsOpenChange(true) },
                onHideControls = { onLyricsControlsOpenChange(false) },
                translationProgress = particleProgress,
                onScrollingChange = onLyricsScrollingChange,
                canPick = lyricsShareEnabled,
                picking = lyricPicker.picking,
                picked = lyricPicker.picks,
                onPickLine = lyricPicker.pick,
                onTogglePick = lyricPicker.toggle,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val translateShown = lyricsPanelVisible && lyricsControlsOpen
        val translateFade by animateFloatAsState(
            targetValue = if (translateShown) 1f else 0f,
            animationSpec = tween(if (translateShown) 220 else 160),
            label = "translateFade",
        )
        if (translateFade > 0.01f && !lyricPicker.picking) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .graphicsLayer { alpha = translateFade },
            ) {
                RomanizationToggleButton(
                    state = lyricsTranslation.romanizationState,
                    showingRomanization = lyricsTranslation.showingRomanization,
                    enabled = translateShown && !lyrics.isNullOrEmpty(),
                    onClick = lyricsTranslation.toggleRomanization,
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .graphicsLayer { alpha = translateFade },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (lyricsShareEnabled) {
                    LyricsShareToggleButton(
                        enabled = translateShown && !lyrics.isNullOrEmpty(),
                        onClick = startLyricsSharePick,
                    )
                }
                TranslationToggleButton(
                    state = lyricsTranslation.translationState,
                    showingTranslation = lyricsTranslation.showingTranslation,
                    enabled = translateShown && !lyrics.isNullOrEmpty(),
                    onClick = lyricsTranslation.toggleTranslation,
                )
            }
        }
        if (lyricPicker.picking) {
            LyricsPickBar(
                shareEnabled = lyricPicker.picks.isNotEmpty(),
                onCancel = lyricPicker.cancel,
                onShare = lyricPicker.share,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    val queuePanelVisible = !lyricsOpen &&
        (queueDragging || (queueOpen && queueShowing && collapseDone))
    if (queuePanelVisible || playerPrewarmStage >= 3) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = HEADER_HEIGHT)
                .offset {
                    if (queuePanelVisible) IntOffset.Zero else IntOffset(100_000, 0)
                }
                .graphicsLayer {
                    alpha = if (!queuePanelVisible) {
                        0f
                    } else if (queueDragging) {
                        ((queueSlide.floatValue - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    } else {
                        panelFade.value
                    }
                    translationY = if (queuePanelVisible) {
                        (1f - queueSlide.floatValue) * 26.dp.toPx()
                    } else {
                        0f
                    }
                },
        ) {
            InlineQueue(
                queue = queue,
                currentIndex = queueIndex,
                autoplayEnabled = autoplayEnabled,
                controlsLocked = controlsLocked,
                onJumpTo = onJumpTo,
                onRemove = onRemoveFromQueue,
                onMove = onMoveInQueue,
                onClear = onClearQueue,
                onScrollingChange = onQueueScrollingChange,
                onDragActiveChange = onQueueDragActiveChange,
                collapsePlayerOnScroll = true,
                onRevealPlayer = { onQueueControlsOpenChange(true) },
                onHidePlayer = { onQueueControlsOpenChange(false) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}
