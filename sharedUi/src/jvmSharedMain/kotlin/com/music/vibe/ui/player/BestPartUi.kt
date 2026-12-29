package com.music.vibe.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.vibe.data.bestpart.BestPartButton
import com.music.vibe.data.bestpart.BestPartCurrent
import com.music.vibe.data.model.Song
import com.music.vibe.playback.PlaybackPosition
import com.music.vibe.sharedui.resources.*
import com.music.vibe.ui.components.optimizedHazeEffect
import com.music.vibe.ui.haptics.Haptic
import com.music.vibe.ui.haptics.rememberHaptics
import com.music.vibe.ui.utils.containSheetGestures
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val BestPartSheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
private val BestPartCardShape = RoundedCornerShape(18.dp)
private val BestPartScrimColor = Color.Black.copy(alpha = 0.5f)
private val BestPartSheetMaxWidth = 640.dp
private val BestPartWarmAccent = Color(0xFFFFB74D)
private val BestPartGlassFill = Color(0x990C0E14)
private val BestPartGlassBorder = Color.White.copy(alpha = 0.20f)
private const val BEST_PART_NUDGE_MS = 5_000L
private const val BEST_PART_DISMISS_FRACTION = 0.25f

/**
 * Liquid Glass floating pill overlaid on album artwork during the opening
 * window of an eligible track, jumping straight to the song's most replayed
 * or listener-picked section.
 *
 * Visibility is derived into a discrete phase (`0`, `1`, `2`) so periodic
 * playhead ticks only recompose when crossing a visibility boundary.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BestPartChip(
    bestPart: BestPartCurrent?,
    position: PlaybackPosition,
    lyricsOffsetMs: Int,
    enabled: Boolean,
    controlsLocked: Boolean,
    onJump: (Long) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val audioStartMs = bestPart?.let { adjustedLyricsSeekTarget(it.startMs, lyricsOffsetMs) }
    val knownAtMs = bestPart?.knownAtMs ?: 0L
    val phase by remember(position, audioStartMs, knownAtMs, enabled, controlsLocked) {
        derivedStateOf {
            if (!enabled || controlsLocked || audioStartMs == null) {
                0
            } else {
                BestPartButton.phase(
                    atMs = position.positionMs,
                    startMs = audioStartMs,
                    knownAtMs = knownAtMs,
                )
            }
        }
    }
    val visible = phase > 0 && bestPart != null && audioStartMs != null
    val isMine = bestPart?.isMine == true
    val chipLabel = stringResource(if (isMine) Res.string.your_best_part else Res.string.best_part)
    val chipCd = stringResource(Res.string.best_part_chip_cd)
    val pillBorder = if (isMine) {
        BestPartWarmAccent.copy(alpha = 0.48f)
    } else {
        BestPartGlassBorder
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                scaleIn(
                    initialScale = 0.90f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                ) +
                slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 3 },
            exit = fadeOut(tween(180)) +
                slideOutVertically(tween(180)) { it / 3 },
        ) {
            val startLabel = audioStartMs?.let(::formatBestPartTime)
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .testTag("best_part_chip")
                    .semantics { contentDescription = chipCd }
                    .combinedClickable(
                        onClick = {
                            audioStartMs?.let { target ->
                                haptics.play(Haptic.Tap)
                                onJump(target)
                            }
                        },
                        onLongClick = {
                            haptics.play(Haptic.Select)
                            onEdit()
                        },
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(BestPartGlassFill)
                        .border(
                            width = 0.75.dp,
                            color = pillBorder,
                            shape = CircleShape,
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = if (isMine) {
                            Icons.Rounded.LocalFireDepartment
                        } else {
                            Icons.Outlined.LocalFireDepartment
                        },
                        contentDescription = null,
                        tint = if (isMine) BestPartWarmAccent else Color.White.copy(alpha = 0.94f),
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = chipLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.1.sp,
                        ),
                        color = Color.White.copy(alpha = 0.96f),
                        maxLines = 1,
                    )
                    if (startLabel != null) {
                        Text(
                            text = "· $startLabel",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = if (isMine) {
                                BestPartWarmAccent.copy(alpha = 0.92f)
                            } else {
                                Color.White.copy(alpha = 0.74f)
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Bottom sheet editor for saving, previewing, or resetting a listener's
 * personal "Best part" timestamp for [song].
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
internal fun BestPartSheet(
    song: Song,
    current: BestPartCurrent?,
    position: PlaybackPosition,
    durationMs: Long,
    lyricsOffsetMs: Int,
    hazeState: HazeState,
    onPreviewSeek: (Long) -> Unit,
    onSave: (Long) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val effectiveDurationMs = durationMs.coerceAtLeast(2_000L)
    val maxSelectMs = (effectiveDurationMs - 1_000L).coerceAtLeast(1_000L)
    val savedMineLyricsMs = remember(song.videoId, current?.isMine, current?.startMs) {
        PlayerPlatform.host.bestPartMine(song.videoId)
    }
    val hasMine = savedMineLyricsMs != null

    var autoLyricsMs by remember(song.videoId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(song.videoId, effectiveDurationMs) {
        autoLyricsMs = PlayerPlatform.host.automaticBestPartMs(song, effectiveDurationMs)
    }
    val hasAutomatic = (current?.hasAutomatic == true) || (autoLyricsMs != null)

    val initialAudioMs = remember(song.videoId, savedMineLyricsMs, current?.startMs, lyricsOffsetMs) {
        val seedLyricsMs = savedMineLyricsMs ?: current?.takeIf { it.videoId == song.videoId }?.startMs
        val raw = if (seedLyricsMs != null) {
            adjustedLyricsSeekTarget(seedLyricsMs, lyricsOffsetMs)
        } else {
            position.positionMs
        }
        raw.coerceIn(0L, maxSelectMs)
    }
    var draftAudioMs by remember(song.videoId) { mutableLongStateOf(initialAudioMs) }

    var drag by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    val drawerOffset by animateFloatAsState(
        targetValue = drag,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "bestPartDrawerOffset",
    )
    val scrimAlpha = if (height > 0) {
        (1f - drawerOffset / height).coerceIn(0f, 1f)
    } else {
        1f
    }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val reduceDynamicBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()

    val statusText = when {
        hasMine -> stringResource(Res.string.best_part_saved_status)
        hasAutomatic -> stringResource(Res.string.best_part_auto_status)
        else -> stringResource(Res.string.best_part_pick_status)
    }
    val autoMarkFraction = autoLyricsMs?.let {
        val audioAuto = adjustedLyricsSeekTarget(it, lyricsOffsetMs)
        (audioAuto.toFloat() / maxSelectMs.toFloat()).coerceIn(0f, 1f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .containSheetGestures()
            .background(BestPartScrimColor.copy(alpha = BestPartScrimColor.alpha * scrimAlpha))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it },
            exit = slideOutVertically(tween(180)) { it },
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = BestPartSheetMaxWidth)
                    .fillMaxWidth()
                    .onSizeChanged { height = it.height }
                    .offset { IntOffset(0, drawerOffset.roundToInt()) }
                    .clip(BestPartSheetShape)
                    .then(
                        if (reduceDynamicBlur) {
                            Modifier.background(Color(0xFF121212))
                        } else {
                            Modifier
                                .optimizedHazeEffect(
                                    state = hazeState,
                                    style = HazeMaterials.regular(Color(0xFF141414)),
                                )
                                .background(Color(0xFF121212).copy(alpha = 0.92f))
                        },
                    )
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {},
                    )
                    .pointerInput(height) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (height > 0 && drag > height * BEST_PART_DISMISS_FRACTION) {
                                    onDismiss()
                                } else {
                                    drag = 0f
                                }
                            },
                            onDragCancel = { drag = 0f },
                        ) { _, delta -> drag = (drag + delta).coerceAtLeast(0f) }
                    }
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp)
                    .padding(top = 10.dp, bottom = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .padding(bottom = 12.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.25f)),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocalFireDepartment,
                        contentDescription = null,
                        tint = BestPartWarmAccent,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = stringResource(Res.string.your_best_part),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = Color.White,
                    )
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.58f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, top = 3.dp, bottom = 14.dp),
                )

                // Timestamp readout + full-track scrubber + quick-adjust pills
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(BestPartCardShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(horizontal = 14.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = formatBestPartTime(draftAudioMs),
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = Color.White,
                        modifier = Modifier.testTag("best_part_sheet_timestamp"),
                    )
                    Spacer(Modifier.height(10.dp))
                    ThinSlider(
                        value = (draftAudioMs.toFloat() / maxSelectMs.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            draftAudioMs = (frac * maxSelectMs).roundToLong().coerceIn(0L, maxSelectMs)
                        },
                        bestMark = autoMarkFraction,
                        idleHeight = 7.dp,
                        activeHeight = 11.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("best_part_sheet_slider"),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset(y = (-6).dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatBestPartTime(0L),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = Color.White.copy(alpha = 0.5f),
                        )
                        Text(
                            text = formatBestPartTime(maxSelectMs),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = Color.White.copy(alpha = 0.5f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NudgePill(
                            label = stringResource(Res.string.best_part_minus_5s),
                            tag = "best_part_minus_5s",
                            onClick = {
                                haptics.play(Haptic.Select)
                                draftAudioMs = (draftAudioMs - BEST_PART_NUDGE_MS).coerceIn(0L, maxSelectMs)
                            },
                        )
                        NudgePill(
                            label = stringResource(Res.string.best_part_plus_5s),
                            tag = "best_part_plus_5s",
                            onClick = {
                                haptics.play(Haptic.Select)
                                draftAudioMs = (draftAudioMs + BEST_PART_NUDGE_MS).coerceIn(0L, maxSelectMs)
                            },
                        )
                        NudgePill(
                            label = stringResource(
                                Res.string.best_part_now,
                                formatBestPartTime(position.positionMs.coerceIn(0L, maxSelectMs)),
                            ),
                            tag = "best_part_now_pill",
                            onClick = {
                                haptics.play(Haptic.Select)
                                draftAudioMs = position.positionMs.coerceIn(0L, maxSelectMs)
                            },
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Preview & Save primary row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = {
                            haptics.play(Haptic.Tap)
                            onPreviewSeek(draftAudioMs)
                        },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.12f),
                        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.16f)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("best_part_preview_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(Res.string.best_part_listen_from_here),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            haptics.play(Haptic.Tap)
                            val lyricsTimelineMs = adjustedLyricsPosition(draftAudioMs, lyricsOffsetMs)
                            onSave(lyricsTimelineMs)
                            onDismiss()
                        },
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier
                            .weight(0.72f)
                            .heightIn(min = 48.dp)
                            .testTag("best_part_save_button"),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(Res.string.best_part_save),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFF111111),
                                maxLines = 1,
                            )
                        }
                    }
                }

                if (hasMine) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .testTag("best_part_reset_button")
                            .clickable {
                                haptics.play(Haptic.Tap)
                                onReset()
                                onDismiss()
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (hasAutomatic) {
                                    Res.string.best_part_reset_auto
                                } else {
                                    Res.string.best_part_forget_mine
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NudgePill(
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.White.copy(alpha = 0.11f),
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.15f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
            )
        }
    }
}

private fun formatBestPartTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1_000L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(java.util.Locale.ROOT, hours, minutes, seconds)
    } else {
        "%d:%02d".format(java.util.Locale.ROOT, minutes, seconds)
    }
}
