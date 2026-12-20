package com.music.vibe.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HistoryToggleOff
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.vibe.R
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.data.model.Song
import com.music.vibe.download.DownloadState
import com.music.vibe.download.Downloads
import com.music.vibe.ui.theme.rememberArtworkPalette

/**
 * Actions menu for a podcast episode (download, smart download, like episode,
 * save to "Episodes for later", and remove from "Continue listening").
 */
@Composable
fun PodcastEpisodeSheet(
    episode: Song,
    isLiked: Boolean,
    isLater: Boolean,
    isInContinueListening: Boolean,
    onDownload: () -> Unit,
    onSmartDownload: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleLater: () -> Unit,
    onRemoveFromContinueListening: () -> Unit,
    modifier: Modifier = Modifier,
    presentation: SongActionsPresentation = SongActionsPresentation.Sheet,
    isVideoMode: Boolean = false,
    onToggleVideoAudio: (() -> Unit)? = null,
    podcastVideoEnabled: Boolean? = null,
    onTogglePodcastVideoEnabled: (() -> Unit)? = null,
) {
    val menu = presentation == SongActionsPresentation.Menu
    val palette = if (menu) {
        neutralMenuPalette()
    } else {
        rememberArtworkPalette(episode.thumbnailUrl, artPx = ROW_ART_PX)
    }
    val active by Downloads.active.collectAsStateWithLifecycle()
    val saved by Downloads.saved.collectAsStateWithLifecycle()

    val rows: @Composable ColumnScope.() -> Unit = {
        if (onToggleVideoAudio != null || (podcastVideoEnabled != null && onTogglePodcastVideoEnabled != null)) {
            onToggleVideoAudio?.let { toggle ->
                ActionRow(
                    icon = if (isVideoMode) Icons.Rounded.Headphones else Icons.Rounded.SmartDisplay,
                    label = stringResource(
                        if (isVideoMode) R.string.podcast_switch_to_audio else R.string.podcast_watch_video,
                    ),
                    subtitle = stringResource(R.string.podcast_keep_your_place),
                    accent = palette.accent,
                    labelColor = palette.onBackground,
                    subtitleColor = palette.onBackgroundVariant,
                    onClick = toggle,
                )
            }
            if (podcastVideoEnabled != null && onTogglePodcastVideoEnabled != null) {
                ActionRow(
                    icon = if (podcastVideoEnabled) Icons.Rounded.SmartDisplay else Icons.Rounded.VideocamOff,
                    label = stringResource(R.string.podcast_video_enabled),
                    subtitle = stringResource(R.string.podcast_video_enabled_subtitle),
                    value = stringResource(
                        if (podcastVideoEnabled) R.string.podcast_video_on else R.string.podcast_video_off,
                    ),
                    accent = palette.accent,
                    labelColor = palette.onBackground,
                    subtitleColor = palette.onBackgroundVariant,
                    onClick = onTogglePodcastVideoEnabled,
                )
            }
            GroupSeparator(palette)
        }

        when (val state = active[episode.videoId]) {
            is DownloadState.Queued -> ActionRow(
                icon = Icons.Rounded.Downloading,
                label = stringResource(R.string.queued),
                value = stringResource(R.string.cancel),
                accent = palette.accent,
                labelColor = palette.onBackground,
                subtitleColor = palette.onBackgroundVariant,
                onClick = { Downloads.cancel(episode.videoId) },
            )
            is DownloadState.Running -> ActionRow(
                icon = Icons.Rounded.Downloading,
                label = stringResource(R.string.download_notification_title),
                value = if (state.fraction > 0f) "${(state.fraction * 100).toInt()}%" else null,
                accent = palette.accent,
                labelColor = palette.onBackground,
                subtitleColor = palette.onBackgroundVariant,
                onClick = { Downloads.cancel(episode.videoId) },
            )
            is DownloadState.Failed -> ActionRow(
                icon = Icons.Rounded.Downloading,
                label = state.reason,
                value = stringResource(R.string.retry),
                tint = MaterialTheme.colorScheme.error,
                accent = palette.accent,
                labelColor = palette.onBackground,
                subtitleColor = palette.onBackgroundVariant,
                onClick = onDownload,
            )
            null -> if (saved[episode.videoId] != null) {
                ActionRow(
                    icon = Icons.Rounded.DownloadDone,
                    label = stringResource(R.string.saved_to_downloads),
                    tint = palette.accent,
                    accent = palette.accent,
                    labelColor = palette.onBackground,
                    subtitleColor = palette.onBackgroundVariant,
                    onClick = {},
                )
            } else {
                ActionRow(
                    icon = Icons.Rounded.Download,
                    label = stringResource(R.string.download_episode),
                    accent = palette.accent,
                    labelColor = palette.onBackground,
                    subtitleColor = palette.onBackgroundVariant,
                    onClick = onDownload,
                )
            }
        }

        ActionRow(
            icon = Icons.Rounded.AutoAwesome,
            label = stringResource(R.string.smart_download),
            subtitle = stringResource(R.string.smart_download_cover),
            accent = palette.accent,
            labelColor = palette.onBackground,
            subtitleColor = palette.onBackgroundVariant,
            onClick = onSmartDownload,
        )

        GroupSeparator(palette)

        ActionRow(
            icon = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            label = stringResource(if (isLiked) R.string.unlike_episode else R.string.like_episode),
            tint = if (isLiked) palette.accent else null,
            accent = palette.accent,
            labelColor = palette.onBackground,
            subtitleColor = palette.onBackgroundVariant,
            onClick = onToggleLike,
        )
        ActionRow(
            icon = if (isLater) Icons.Rounded.BookmarkRemove else Icons.Rounded.BookmarkAdd,
            label = stringResource(
                if (isLater) R.string.remove_from_episodes_for_later else R.string.add_to_episodes_for_later,
            ),
            tint = if (isLater) palette.accent else null,
            accent = palette.accent,
            labelColor = palette.onBackground,
            subtitleColor = palette.onBackgroundVariant,
            onClick = onToggleLater,
        )

        if (isInContinueListening) {
            ActionRow(
                icon = Icons.Rounded.HistoryToggleOff,
                label = stringResource(R.string.remove_from_continue_listening),
                accent = palette.accent,
                labelColor = palette.onBackground,
                subtitleColor = palette.onBackgroundVariant,
                onClick = onRemoveFromContinueListening,
            )
        }
    }

    if (menu) {
        CompositionLocalProvider(LocalActionRowStyle provides ActionRowStyle.Menu) {
            Column(
                modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                content = rows,
            )
        }
        return
    }

    CompositionLocalProvider(LocalActionRowStyle provides ActionRowStyle.Sheet) {
        TintedSheet(
            palette = palette,
            imageUrl = episode.thumbnailUrl,
            modifier = modifier,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val shape = RoundedCornerShape(8.dp)
                AsyncImage(
                    model = rememberSizedArtworkRequest(episode.thumbnailUrl, ROW_ART_PX),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(shape)
                        .thumbnailBorder(shape)
                        .background(palette.elevated),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = episode.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        episode.artist.takeIf { it.isNotBlank() },
                        episode.publishedDate,
                        episode.durationText,
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.onBackgroundVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
            rows()
            Spacer(Modifier.height(24.dp))
        }
    }
}
