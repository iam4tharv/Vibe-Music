package com.music.vibe.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.vibe.R
import com.music.vibe.data.model.CARD_ART_PX
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.UiState
import com.music.vibe.data.model.hasPodcastVideo
import com.music.vibe.data.podcast.ItunesShow
import com.music.vibe.data.settings.MediaProgress
import com.music.vibe.ui.components.MediaDownloadButton
import com.music.vibe.ui.components.MessageState
import com.music.vibe.ui.components.PAGE_GUTTER
import com.music.vibe.ui.components.PlayingAccent
import com.music.vibe.ui.components.rememberSizedArtworkRequest
import com.music.vibe.ui.components.thumbnailBorder
import com.music.vibe.ui.icons.VibeMusicIcons
import com.music.vibe.ui.theme.neonBoost
import com.music.vibe.ui.theme.rememberArtworkPalette

/**
 * Podcast show detail page styled in the spirit of YouTube Music:
 * atmospheric artwork header, Follow & Play Latest pills, Smart Download,
 * and rich episode cards with progress bars and video badges.
 */
@Composable
fun ItunesPodcastScreen(
    show: ItunesShow?,
    episodes: UiState<List<Song>>,
    onPlay: (List<Song>, Int) -> Unit,
    onRetry: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    isLikedShow: Boolean = false,
    onToggleLikeShow: () -> Unit = {},
    sortNewestFirst: Boolean = true,
    onToggleSort: () -> Unit = {},
    onDownload: (Song) -> Unit = {},
    onEpisodeMenu: (Song) -> Unit = {},
    onSmartDownload: () -> Unit = {},
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = rememberArtworkPalette(
        imageUrl = show?.artworkUrl,
        dark = isDark,
        artPx = CARD_ART_PX,
    )
    val bg = MaterialTheme.colorScheme.background
    val topBrush = remember(palette, show?.artworkUrl, bg, isDark) {
        val accent = if (!show?.artworkUrl.isNullOrBlank()) {
            palette.accent.neonBoost(minSaturation = 0.58f, targetLightness = if (isDark) 0.42f else 0.56f)
        } else {
            palette.accent
        }
        val wash = palette.wash.neonBoost(minSaturation = 0.48f, targetLightness = if (isDark) 0.28f else 0.72f)
        Brush.verticalGradient(
            0.00f to accent.copy(alpha = if (isDark) 0.56f else 0.24f),
            0.45f to wash.copy(alpha = if (isDark) 0.28f else 0.14f),
            1.00f to bg.copy(alpha = 0f),
        )
    }

    val episodeList = (episodes as? UiState.Success)?.data.orEmpty()
    val sorted = remember(episodeList, sortNewestFirst) {
        if (sortNewestFirst) episodeList else episodeList.reversed()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(topBrush),
        )

        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            LazyColumn(
                contentPadding = contentPadding,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (show != null) {
                    item(key = "podcast:show_header", contentType = "show_header") {
                        PodcastShowHeroHeader(
                            show = show,
                            episodeCount = episodeList.size.takeIf { it > 0 } ?: show.trackCount,
                            isLikedShow = isLikedShow,
                            canPlayLatest = sorted.isNotEmpty(),
                            onToggleLikeShow = onToggleLikeShow,
                            onPlayLatest = { if (sorted.isNotEmpty()) onPlay(sorted, 0) },
                            onSmartDownload = onSmartDownload,
                        )
                    }
                }

                when (episodes) {
                    UiState.Loading -> item(key = "podcast:loading") {
                        MessageState(stringResource(R.string.podcast_episodes_loading))
                    }
                    is UiState.Error -> item(key = "podcast:error") {
                        MessageState(
                            episodes.message,
                            actionLabel = stringResource(R.string.retry),
                            onAction = onRetry,
                        )
                    }
                    is UiState.Success -> {
                        if (sorted.isEmpty()) {
                            item(key = "podcast:empty") {
                                MessageState(stringResource(R.string.podcast_episodes_empty))
                            }
                        } else {
                            item(key = "podcast:sort_toggle", contentType = "sort_bar") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = PAGE_GUTTER, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.podcasts_episode_count, sorted.size),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                    TextButton(
                                        onClick = onToggleSort,
                                        modifier = Modifier.testTag("podcast_sort_toggle"),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (sortNewestFirst) R.string.newest_first else R.string.oldest_first,
                                            ),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            itemsIndexed(
                                items = sorted,
                                key = { _, song -> song.videoId },
                                contentType = { _, _ -> "podcast_episode" },
                            ) { index, song ->
                                PodcastDetailEpisodeCard(
                                    song = song,
                                    showArtworkUrl = show?.artworkUrl,
                                    index = index,
                                    onPlay = { onPlay(sorted, index) },
                                    onDownload = { onDownload(song) },
                                    onMenu = { onEpisodeMenu(song) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PodcastShowHeroHeader(
    show: ItunesShow,
    episodeCount: Int,
    isLikedShow: Boolean,
    canPlayLatest: Boolean,
    onToggleLikeShow: () -> Unit,
    onPlayLatest: () -> Unit,
    onSmartDownload: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAGE_GUTTER, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val coverShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .size(108.dp)
                    .clip(coverShape)
                    .thumbnailBorder(coverShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                AsyncImage(
                    model = rememberSizedArtworkRequest(show.artworkUrl, CARD_ART_PX),
                    contentDescription = show.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = show.name,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (show.artist.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = show.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val subMeta = buildList {
                    show.genre?.takeIf { it.isNotBlank() }?.let(::add)
                    if (episodeCount > 0) add(stringResource(R.string.podcasts_episode_count, episodeCount))
                }.joinToString(" · ")
                if (subMeta.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subMeta,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canPlayLatest) {
                Button(
                    onClick = onPlayLatest,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("podcast_play_latest_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.podcasts_play_latest),
                        maxLines = 1,
                    )
                }
            }

            OutlinedButton(
                onClick = onToggleLikeShow,
                shape = CircleShape,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("podcast_follow_button"),
            ) {
                Icon(
                    imageVector = if (isLikedShow) VibeMusicIcons.Check else VibeMusicIcons.Plus,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(
                        if (isLikedShow) R.string.podcasts_following else R.string.podcasts_follow,
                    ),
                    maxLines = 1,
                )
            }

            if (canPlayLatest) {
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onSmartDownload,
                    modifier = Modifier.testTag("podcast_smart_download_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = stringResource(R.string.smart_download),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PodcastDetailEpisodeCard(
    song: Song,
    showArtworkUrl: String?,
    index: Int,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onMenu: () -> Unit,
) {
    val cardShape = RoundedCornerShape(14.dp)
    val listened = MediaProgress.isListened(song.videoId)
    val frac = MediaProgress.fraction(song.videoId)
    val posMs = MediaProgress.positionMs(song.videoId)

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAGE_GUTTER, vertical = 4.dp)
            .clip(cardShape)
            .border(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                shape = cardShape,
            )
            .clickable(onClick = onPlay)
            .testTag("podcast_detail_episode_${song.videoId}"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val artShape = RoundedCornerShape(9.dp)
                val artUrl = song.thumbnailUrl ?: showArtworkUrl
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(artShape)
                        .thumbnailBorder(artShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!artUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = rememberSizedArtworkRequest(artUrl, ROW_ART_PX),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    val meta = listOfNotNull(song.publishedDate, song.durationText).joinToString(" · ")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (song.hasPodcastVideo) {
                            Icon(
                                imageVector = Icons.Rounded.SmartDisplay,
                                contentDescription = stringResource(R.string.podcast_video_badge_short),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (listened) {
                            Text(
                                text = stringResource(R.string.media_listened),
                                style = MaterialTheme.typography.labelSmall,
                                color = PlayingAccent,
                                maxLines = 1,
                            )
                        } else if (frac != null && frac > 0f && posMs > 0L) {
                            Text(
                                text = stringResource(R.string.media_resume, formatMs(posMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                MediaDownloadButton(
                    videoId = song.videoId,
                    onDownload = onDownload,
                )
                IconButton(onClick = onMenu) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.episode_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (listened || (frac != null && frac > 0f)) {
                val progress = if (listened) 1f else (frac ?: 0f).coerceIn(0f, 1f)
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(PlayingAccent),
                    )
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).toInt()
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
