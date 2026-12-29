package com.music.vibe.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.isPodcastOrAudiobook
import com.music.vibe.playback.PlaybackPosition
import com.music.vibe.sharedui.resources.Res
import com.music.vibe.sharedui.resources.music_video_badge
import com.music.vibe.sharedui.resources.podcast_video_badge
import com.music.vibe.sharedui.resources.podcast_video_unavailable
import com.music.vibe.sharedui.resources.video_exit_fullscreen
import com.music.vibe.sharedui.resources.video_fullscreen
import com.music.vibe.sharedui.resources.video_loading
import com.music.vibe.sharedui.resources.video_retry
import com.music.vibe.sharedui.resources.video_rotate
import com.music.vibe.sharedui.resources.video_switch_to_audio
import com.music.vibe.sharedui.resources.video_switch_to_video
import com.music.vibe.sharedui.resources.video_unavailable
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private val VideoCardShape = RoundedCornerShape(18.dp)
private val GlassPillColor = Color(0x990C0E14)
private val GlassBorderColor = Color.White.copy(alpha = 0.16f)
private const val HUD_AUTO_HIDE_MS = 3_500L

/**
 * Inline 16:9 widescreen music video stage rendered inside Now Playing (portrait & landscape)
 * whenever a track is in video mode (`song.isVideo == true`), replacing Spotify Canvas.
 */
@Composable
internal fun InlineMusicVideoStage(
    song: Song,
    artRequest: ImageRequest,
    onArtState: (AsyncImagePainter.State) -> Unit,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    pausedForTransition: Boolean,
    mountDecoder: Boolean,
    onExpandFullscreen: () -> Unit,
    onSwitchToAudio: (() -> Unit)? = null,
    onFrameCaptured: (ImageBitmap) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var videoRendered by remember(song.videoId) { mutableStateOf(false) }
    var videoLoading by remember(song.videoId) { mutableStateOf(true) }
    var videoError by remember(song.videoId) { mutableStateOf(false) }
    var retryToken by remember(song.videoId) { mutableIntStateOf(0) }
    var hudVisible by remember(song.videoId) { mutableStateOf(true) }
    var hudInteractionTick by remember(song.videoId) { mutableIntStateOf(0) }

    LaunchedEffect(hudVisible, isPlaying, videoRendered, hudInteractionTick) {
        if (hudVisible && isPlaying && videoRendered) {
            delay(HUD_AUTO_HIDE_MS)
            hudVisible = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .shadow(elevation = 16.dp, shape = VideoCardShape, clip = false)
            .clip(VideoCardShape)
            .background(Color.Black)
            .border(width = 0.75.dp, color = GlassBorderColor, shape = VideoCardShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                hudVisible = !hudVisible
                hudInteractionTick++
            }
            .testTag("inline_music_video_stage"),
        contentAlignment = Alignment.Center,
    ) {
        // Video thumbnail sits immediately behind the video surface to eliminate black flashes.
        AsyncImage(
            model = artRequest,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            onState = onArtState,
            modifier = Modifier.fillMaxSize(),
        )

        if (mountDecoder) {
            MusicVideoSurface(
                song = song,
                isPlaying = isPlaying,
                position = position,
                durationMs = durationMs,
                pausedForTransition = pausedForTransition,
                isFullscreen = false,
                retryToken = retryToken,
                onRenderedChanged = { videoRendered = it },
                onLoadingChanged = { videoLoading = it },
                onErrorChanged = { videoError = it },
                onFrameCaptured = onFrameCaptured,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Subtle loading indicator while resolving/buffering the music video stream.
        AnimatedVisibility(
            visible = mountDecoder && videoLoading && !videoRendered && !videoError,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(GlassPillColor)
                    .border(0.75.dp, GlassBorderColor, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = Color.White,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.video_loading),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                )
            }
        }

        // Non-destructive error recovery pill if extraction or network fails.
        AnimatedVisibility(
            visible = mountDecoder && videoError && !videoRendered,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(GlassPillColor)
                    .border(0.75.dp, GlassBorderColor, CircleShape)
                    .clickable {
                        videoError = false
                        videoLoading = true
                        retryToken++
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("video_retry_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = stringResource(Res.string.video_retry),
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${
                        stringResource(
                            if (song.isPodcastOrAudiobook) Res.string.podcast_video_unavailable
                            else Res.string.video_unavailable,
                        )
                    } · ${stringResource(Res.string.video_retry)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                )
            }
        }

        // Auto-hiding Liquid Glass overlay controls: badge, optional Audio switch, and Fullscreen button.
        AnimatedVisibility(
            visible = hudVisible || !videoRendered,
            enter = fadeIn(tween(200, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(220, easing = FastOutSlowInEasing)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.42f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.52f),
                            ),
                        ),
                    )
                    .padding(10.dp),
            ) {
                // Top-left Music Video / Video Podcast pill
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .clip(CircleShape)
                        .background(GlassPillColor)
                        .border(0.75.dp, GlassBorderColor, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SmartDisplay,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(
                            if (song.isPodcastOrAudiobook) Res.string.podcast_video_badge
                            else Res.string.music_video_badge,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                    )
                }

                // Bottom-left quick switch back to Audio version
                if (onSwitchToAudio != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .clip(CircleShape)
                            .background(GlassPillColor)
                            .border(0.75.dp, GlassBorderColor, CircleShape)
                            .clickable(onClick = onSwitchToAudio)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("video_switch_audio_button"),
                    ) {
                        Icon(
                            imageVector = if (song.isPodcastOrAudiobook) {
                                Icons.Rounded.Headphones
                            } else {
                                Icons.Rounded.MusicNote
                            },
                            contentDescription = stringResource(Res.string.video_switch_to_audio),
                            tint = Color.White,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = stringResource(Res.string.video_switch_to_audio),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                }

                // Bottom-right Fullscreen expand button (48dp touch target)
                IconButton(
                    onClick = onExpandFullscreen,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(GlassPillColor)
                        .border(0.75.dp, GlassBorderColor, CircleShape)
                        .testTag("video_fullscreen_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fullscreen,
                        contentDescription = stringResource(Res.string.video_fullscreen),
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

/**
 * Edge-to-edge fullscreen Music Video overlay with immersive system bars, landscape toggle,
 * tap-to-toggle Liquid Glass transport HUD, and live synchronized scrubbing.
 */
@Composable
internal fun FullscreenMusicVideoOverlay(
    song: Song,
    artRequest: ImageRequest,
    isPlaying: Boolean,
    isLoading: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    shown: () -> Float,
    hasPrevious: Boolean,
    hasNext: Boolean,
    controlsLocked: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onSwitchToAudio: (() -> Unit)?,
    onExitFullscreen: () -> Unit,
    forceLandscape: Boolean = false,
    onToggleLandscape: () -> Unit = {},
) {
    var hudVisible by remember { mutableStateOf(true) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }
    var videoRendered by remember(song.videoId) { mutableStateOf(false) }
    var videoLoading by remember(song.videoId) { mutableStateOf(true) }
    var videoError by remember(song.videoId) { mutableStateOf(false) }
    var retryToken by remember(song.videoId) { mutableIntStateOf(0) }

    MusicVideoFullscreenEffect(active = true, landscape = forceLandscape)
    PlayerBackHandler(enabled = true, onBack = onExitFullscreen)

    LaunchedEffect(hudVisible, isPlaying, videoRendered, hudInteractionTick) {
        if (hudVisible && isPlaying && videoRendered) {
            delay(HUD_AUTO_HIDE_MS)
            hudVisible = false
        }
    }

    val statusPadding = WindowInsets.statusBars.asPaddingValues()
    val navPadding = WindowInsets.navigationBars.asPaddingValues()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                hudVisible = !hudVisible
                hudInteractionTick++
            }
            .testTag("fullscreen_music_video_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        MusicVideoSurface(
            song = song,
            isPlaying = isPlaying,
            position = position,
            durationMs = durationMs,
            pausedForTransition = false,
            isFullscreen = true,
            retryToken = retryToken,
            onRenderedChanged = { videoRendered = it },
            onLoadingChanged = { videoLoading = it },
            onErrorChanged = { videoError = it },
            modifier = Modifier.fillMaxSize(),
        )

        // Draw artwork placeholder above the video surface while the first frame renders,
        // fading out smoothly so there is never a black flash when opening fullscreen or skipping.
        AnimatedVisibility(
            visible = !videoRendered,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            AsyncImage(
                model = artRequest,
                contentDescription = song.title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (videoLoading && !videoRendered && !videoError) {
            CircularProgressIndicator(
                strokeWidth = 2.5.dp,
                color = Color.White,
                modifier = Modifier.size(34.dp),
            )
        }

        if (videoError && !videoRendered) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(GlassPillColor)
                    .border(0.75.dp, GlassBorderColor, CircleShape)
                    .clickable {
                        videoError = false
                        videoLoading = true
                        retryToken++
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("fullscreen_video_retry_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = stringResource(Res.string.video_retry),
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${
                        stringResource(
                            if (song.isPodcastOrAudiobook) Res.string.podcast_video_unavailable
                            else Res.string.video_unavailable,
                        )
                    } · ${stringResource(Res.string.video_retry)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                )
            }
        }

        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.68f),
                                Color.Black.copy(alpha = 0.20f),
                                Color.Black.copy(alpha = 0.76f),
                            ),
                        ),
                    ),
            ) {
                // Top bar: Exit fullscreen, song title/artist, Audio switch, Orientation toggle
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(top = statusPadding.calculateTopPadding() + 12.dp, start = 16.dp, end = 16.dp),
                ) {
                    IconButton(
                        onClick = onExitFullscreen,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(GlassPillColor)
                            .border(0.75.dp, GlassBorderColor, CircleShape)
                            .testTag("video_exit_fullscreen_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FullscreenExit,
                            contentDescription = stringResource(Res.string.video_exit_fullscreen),
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    Spacer(Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (song.artist.isNotBlank()) {
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (onSwitchToAudio != null) {
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(GlassPillColor)
                                .border(0.75.dp, GlassBorderColor, CircleShape)
                                .clickable {
                                    onExitFullscreen()
                                    onSwitchToAudio()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("fullscreen_switch_audio_button"),
                        ) {
                            Icon(
                                imageVector = if (song.isPodcastOrAudiobook) {
                                    Icons.Rounded.Headphones
                                } else {
                                    Icons.Rounded.MusicNote
                                },
                                contentDescription = stringResource(Res.string.video_switch_to_audio),
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = stringResource(Res.string.video_switch_to_audio),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    IconButton(
                        onClick = {
                            onToggleLandscape()
                            hudInteractionTick++
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(GlassPillColor)
                            .border(0.75.dp, GlassBorderColor, CircleShape)
                            .testTag("video_rotate_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenRotation,
                            contentDescription = stringResource(Res.string.video_rotate),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                // Center playback transport buttons
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    IconButton(
                        onClick = {
                            onPrevious()
                            hudInteractionTick++
                        },
                        enabled = !controlsLocked && hasPrevious,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(GlassPillColor)
                            .border(0.75.dp, GlassBorderColor, CircleShape)
                            .testTag("fullscreen_video_previous_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = if (!controlsLocked && hasPrevious) 1f else 0.4f),
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    IconButton(
                        onClick = {
                            onPlayPause()
                            hudInteractionTick++
                        },
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(GlassPillColor)
                            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                            .testTag("fullscreen_video_play_pause_button"),
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                strokeWidth = 2.5.dp,
                                color = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(36.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            onNext()
                            hudInteractionTick++
                        },
                        enabled = !controlsLocked && hasNext,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(GlassPillColor)
                            .border(0.75.dp, GlassBorderColor, CircleShape)
                            .testTag("fullscreen_video_next_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = if (!controlsLocked && hasNext) 1f else 0.4f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                // Bottom scrub bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            start = 24.dp,
                            end = 24.dp,
                            bottom = navPadding.calculateBottomPadding() + 18.dp,
                        ),
                ) {
                    PlayerScrubber(
                        shown = shown,
                        durationMs = durationMs,
                        loading = isLoading,
                        mixing = false,
                        transitionWindow = null,
                        onScrub = { fraction ->
                            hudInteractionTick++
                            onScrub(fraction)
                        },
                        onScrubFinished = {
                            hudInteractionTick++
                            onScrubFinished()
                        },
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

/**
 * Compact Liquid Glass pill overlaid on album/episode artwork when an episode has
 * video available while currently playing in audio-only mode, letting the user
 * switch back to video in one tap without losing their place.
 */
@Composable
internal fun SwitchToVideoPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag("audio_switch_video_button"),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(CircleShape)
                .background(GlassPillColor)
                .border(0.75.dp, GlassBorderColor, CircleShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.SmartDisplay,
                contentDescription = stringResource(Res.string.video_switch_to_video),
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = stringResource(Res.string.video_switch_to_video),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}
