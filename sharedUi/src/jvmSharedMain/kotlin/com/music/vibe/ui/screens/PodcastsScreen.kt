package com.music.vibe.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.vibe.data.model.CARD_ART_PX
import com.music.vibe.data.model.HomeChip
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.PodcastEpisodeItem
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.UiState
import com.music.vibe.data.model.hasPodcastVideo
import com.music.vibe.sharedui.resources.Res
import com.music.vibe.sharedui.resources.continue_listening
import com.music.vibe.sharedui.resources.episodes_for_later
import com.music.vibe.sharedui.resources.listened
import com.music.vibe.sharedui.resources.more
import com.music.vibe.sharedui.resources.podcasts
import com.music.vibe.sharedui.resources.podcasts_chip_all
import com.music.vibe.sharedui.resources.podcasts_empty
import com.music.vibe.sharedui.resources.podcasts_new_episodes
import com.music.vibe.sharedui.resources.podcasts_new_episodes_empty
import com.music.vibe.sharedui.resources.podcasts_play_episode
import com.music.vibe.sharedui.resources.podcasts_save_episode
import com.music.vibe.sharedui.resources.podcasts_saved_empty
import com.music.vibe.sharedui.resources.podcasts_saved_episode
import com.music.vibe.sharedui.resources.podcasts_your_shows_empty
import com.music.vibe.sharedui.resources.resume
import com.music.vibe.sharedui.resources.retry
import com.music.vibe.sharedui.resources.search_podcasts
import com.music.vibe.sharedui.resources.search_results
import com.music.vibe.sharedui.resources.your_shows
import com.music.vibe.ui.components.MessageState
import com.music.vibe.ui.components.PAGE_GUTTER
import com.music.vibe.ui.components.PillTextField
import com.music.vibe.ui.components.PlayingAccent
import com.music.vibe.ui.components.PullToRefresh
import com.music.vibe.ui.components.SearchPlayingBars
import com.music.vibe.ui.components.ShelfRow
import com.music.vibe.ui.components.ShimmerBox
import com.music.vibe.ui.components.contextClick
import com.music.vibe.ui.components.feedMoreSkeleton
import com.music.vibe.ui.components.feedSkeleton
import com.music.vibe.ui.components.longPressMenuClickable
import com.music.vibe.ui.components.rememberSizedArtworkRequest
import com.music.vibe.ui.components.thumbnailBorder
import com.music.vibe.ui.components.trackColumnWidth
import com.music.vibe.ui.icons.VibeMusicIcons
import com.music.vibe.ui.theme.ArtworkPalette
import com.music.vibe.ui.theme.NeonGlassTokens
import com.music.vibe.ui.theme.SongNeonColors
import com.music.vibe.ui.theme.neonBoost
import com.music.vibe.ui.theme.rememberArtworkPalette
import org.jetbrains.compose.resources.stringResource

private const val PODCAST_FILTER_NEW_EPISODES = "podcast_filter:new_episodes"
private const val PODCAST_FILTER_SAVED = "podcast_filter:saved"
private const val PODCAST_FILTER_SHOWS = "podcast_filter:shows"
private const val NEW_EPISODES_PER_COLUMN = 3

private enum class PodcastFilterMode {
    ALL,
    NEW_EPISODES,
    SAVED,
    SHOWS,
    TOPIC,
}

/**
 * YouTube Music-style Podcasts screen with atmospheric artwork wash,
 * frosted topic/filter chips, rich Continue Listening episode cards,
 * swipeable New Episodes columns, Your Shows, and personalized shelves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastsScreen(
    state: UiState<List<ShelfItem>>,
    listState: LazyListState,
    onShowClick: (ShelfItem) -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    /** The big "Podcasts" heading; the desktop's pages carry none. */
    showTitle: Boolean = true,
    /** Discoverable shelves (recommended + categories + YTM shelves). */
    sections: UiState<List<HomeShelf>> = UiState.Success(emptyList()),
    /** Podcasts-page search bar. */
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    searchResults: UiState<List<ShelfItem>> = UiState.Success(emptyList()),
    /** Legacy shelves kept defaulted for backwards compatibility. */
    continueShelf: HomeShelf? = null,
    likedShelf: HomeShelf? = null,
    laterShelf: HomeShelf? = null,
    onOwnShelfItemLongPress: ((ShelfItem) -> Unit)? = null,
    onOpenContinueListening: (() -> Unit)? = null,
    /** YouTube Music Podcasts additions (all optional/defaulted). */
    chips: List<HomeChip> = emptyList(),
    selectedChip: HomeChip? = null,
    onChipClick: ((HomeChip?) -> Unit)? = null,
    continueEpisodes: List<PodcastEpisodeItem> = emptyList(),
    latestEpisodes: List<PodcastEpisodeItem> = emptyList(),
    savedEpisodes: List<PodcastEpisodeItem> = emptyList(),
    yourShows: List<ShelfItem> = emptyList(),
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    onEpisodeClick: ((List<PodcastEpisodeItem>, Int, String) -> Unit)? = null,
    onToggleSaveEpisode: ((Song) -> Unit)? = null,
    onEpisodeDownload: ((Song) -> Unit)? = null,
    onEpisodeMenu: ((Song) -> Unit)? = null,
    onSectionMoreClick: ((HomeShelf) -> Unit)? = null,
    onLoadMore: (() -> Unit)? = null,
    loadingMore: Boolean = false,
) {
    val leadArtUrl = remember(currentSong, continueEpisodes, latestEpisodes, sections, state) {
        currentSong?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: continueEpisodes.firstOrNull { !it.song.thumbnailUrl.isNullOrBlank() }?.song?.thumbnailUrl
            ?: latestEpisodes.firstOrNull { !it.song.thumbnailUrl.isNullOrBlank() }?.song?.thumbnailUrl
            ?: (sections as? UiState.Success)?.data?.firstNotNullOfOrNull { shelf ->
                shelf.items.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
            }
            ?: (state as? UiState.Success)?.data?.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
    }
    var lastArtUrl by remember { mutableStateOf(leadArtUrl) }
    LaunchedEffect(leadArtUrl) {
        if (leadArtUrl != null) lastArtUrl = leadArtUrl
    }
    val activeHeaderArtUrl = leadArtUrl ?: lastArtUrl
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val headerPalette = rememberArtworkPalette(
        imageUrl = activeHeaderArtUrl,
        dark = isDark,
        artPx = CARD_ART_PX,
    )
    val neon = remember(headerPalette, activeHeaderArtUrl, isDark) {
        NeonGlassTokens.songNeonColors(
            palette = headerPalette,
            hasArtwork = activeHeaderArtUrl != null,
            isDark = isDark,
        )
    }
    val scrollFadeState = remember(listState) {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 1 -> 0f
                listState.firstVisibleItemIndex == 1 ->
                    (1f - (listState.firstVisibleItemScrollOffset / 600f)).coerceIn(0f, 0.45f)
                else ->
                    (1f - (listState.firstVisibleItemScrollOffset / 900f)).coerceIn(0.35f, 1f)
            }
        }
    }

    val filterMode = when (selectedChip?.browseId) {
        null -> PodcastFilterMode.ALL
        PODCAST_FILTER_NEW_EPISODES -> PodcastFilterMode.NEW_EPISODES
        PODCAST_FILTER_SAVED -> PodcastFilterMode.SAVED
        PODCAST_FILTER_SHOWS -> PodcastFilterMode.SHOWS
        else -> PodcastFilterMode.TOPIC
    }

    val mergedYourShows = remember(yourShows, state, likedShelf) {
        if (yourShows.isNotEmpty()) {
            yourShows.distinctBy { it.browseId ?: it.title }
        } else {
            val fromState = (state as? UiState.Success)?.data.orEmpty()
            val fromLiked = likedShelf?.items.orEmpty()
            (fromState + fromLiked).distinctBy { it.browseId ?: it.title }
        }
    }

    val continueLabel = stringResource(Res.string.continue_listening)
    val newEpisodesLabel = stringResource(Res.string.podcasts_new_episodes)
    val savedLabel = stringResource(Res.string.episodes_for_later)
    val yourShowsLabel = stringResource(Res.string.your_shows)

    PullToRefresh(
        refreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            val columns = podcastColumns(maxWidth)
            val episodeColWidth = trackColumnWidth(maxWidth)

            PodcastTopArtworkGradient(
                palette = headerPalette,
                neon = neon,
                hasArtwork = activeHeaderArtUrl != null,
                isDark = isDark,
                scrollFadeProvider = { scrollFadeState.value },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(480.dp)
                    .align(Alignment.TopCenter),
            )

            LazyColumn(
                state = listState,
                contentPadding = contentPadding,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (showTitle) {
                    item(key = "podcasts:title", contentType = "header") {
                        Text(
                            text = stringResource(Res.string.podcasts),
                            style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.W800),
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(
                                start = PAGE_GUTTER,
                                end = PAGE_GUTTER,
                                top = 8.dp,
                                bottom = 12.dp,
                            ),
                        )
                    }
                }

                item(key = "podcasts:search", contentType = "search") {
                    PillTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = stringResource(Res.string.search_podcasts),
                        modifier = Modifier
                            .testTag("podcast_search_input")
                            .padding(horizontal = PAGE_GUTTER)
                            .padding(bottom = 10.dp),
                    )
                }

                if (searchQuery.isNotBlank()) {
                    when (val r = searchResults) {
                        UiState.Loading -> item(key = "search:loading") { PodcastSkeletonRows(columns) }
                        is UiState.Error -> item(key = "search:error") {
                            MessageState(
                                r.message,
                                actionLabel = stringResource(Res.string.retry),
                                onAction = { onSearchQueryChange(searchQuery) },
                            )
                        }
                        is UiState.Success -> {
                            val hits = r.data.distinctBy { it.videoId ?: it.browseId ?: it.title }
                            if (hits.isEmpty()) {
                                item(key = "search:empty") {
                                    MessageState(stringResource(Res.string.podcasts_empty))
                                }
                            } else {
                                val episodes = hits.filter { it.videoId != null }
                                val shows = hits.filter { it.videoId == null }
                                if (shows.isNotEmpty()) {
                                    item(key = "search:shows_header", contentType = "section_header") {
                                        SectionHeader(stringResource(Res.string.search_results))
                                    }
                                    val rows = shows.chunked(columns)
                                    items(
                                        items = rows,
                                        key = { row -> "search_row:" + (row.first().browseId ?: row.first().title) },
                                        contentType = { "podcast_row" },
                                    ) { row ->
                                        PodcastShowRow(
                                            row = row,
                                            columns = columns,
                                            onShowClick = onShowClick,
                                        )
                                    }
                                }
                                if (episodes.isNotEmpty()) {
                                    item(key = "search:episodes_header", contentType = "section_header") {
                                        SectionHeader(newEpisodesLabel)
                                    }
                                    itemsIndexed(
                                        items = episodes,
                                        key = { idx, item -> "search_ep:${item.videoId ?: idx}" },
                                        contentType = { _, _ -> "podcast_episode_row" },
                                    ) { index, item ->
                                        val asEpisode = remember(item) { item.toEpisodeItem() }
                                        val isCurrent = currentSong?.videoId == asEpisode.song.videoId
                                        PodcastEpisodeRow(
                                            item = asEpisode,
                                            isCurrent = isCurrent,
                                            isPlaying = isCurrent && isPlaying,
                                            onClick = {
                                                if (onEpisodeClick != null) {
                                                    val allEps = episodes.map { it.toEpisodeItem() }
                                                    onEpisodeClick(allEps, index, searchQuery)
                                                } else {
                                                    onShowClick(item)
                                                }
                                            },
                                            onToggleSave = onToggleSaveEpisode?.let { { it(asEpisode.song) } },
                                            onMenuClick = {
                                                when {
                                                    onEpisodeMenu != null -> onEpisodeMenu(asEpisode.song)
                                                    onOwnShelfItemLongPress != null -> onOwnShelfItemLongPress(item)
                                                }
                                            },
                                            modifier = Modifier.padding(horizontal = PAGE_GUTTER),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (chips.isNotEmpty() && onChipClick != null) {
                        item(key = "podcasts:chips", contentType = "chips") {
                            PodcastFilterChipsRow(
                                allLabel = stringResource(Res.string.podcasts_chip_all),
                                chips = chips,
                                selectedChip = selectedChip,
                                onChipClick = onChipClick,
                                neon = neon,
                                isDark = isDark,
                            )
                        }
                    }

                    when (filterMode) {
                        PodcastFilterMode.NEW_EPISODES -> {
                            if (latestEpisodes.isEmpty()) {
                                item(key = "filter:new_episodes_empty") {
                                    MessageState(stringResource(Res.string.podcasts_new_episodes_empty))
                                }
                            } else {
                                item(key = "filter:new_episodes_header", contentType = "section_header") {
                                    SectionHeader(newEpisodesLabel)
                                }
                                itemsIndexed(
                                    items = latestEpisodes,
                                    key = { _, ep -> "new_ep_full:${ep.song.videoId}" },
                                    contentType = { _, _ -> "podcast_episode_card" },
                                ) { index, ep ->
                                    val isCurrent = currentSong?.videoId == ep.song.videoId
                                    PodcastRichEpisodeListCard(
                                        item = ep,
                                        isCurrent = isCurrent,
                                        isPlaying = isCurrent && isPlaying,
                                        onPlay = {
                                            onEpisodeClick?.invoke(latestEpisodes, index, newEpisodesLabel)
                                                ?: onShowClick(ep.toShelfItem())
                                        },
                                        onToggleSave = onToggleSaveEpisode?.let { { it(ep.song) } },
                                        onMenu = {
                                            onEpisodeMenu?.invoke(ep.song)
                                                ?: onOwnShelfItemLongPress?.invoke(ep.toShelfItem())
                                        },
                                    )
                                }
                            }
                        }

                        PodcastFilterMode.SAVED -> {
                            val effectiveSaved = if (savedEpisodes.isNotEmpty()) {
                                savedEpisodes
                            } else {
                                laterShelf?.items.orEmpty().map { it.toEpisodeItem(saved = true) }
                            }
                            if (effectiveSaved.isEmpty()) {
                                item(key = "filter:saved_empty") {
                                    MessageState(stringResource(Res.string.podcasts_saved_empty))
                                }
                            } else {
                                item(key = "filter:saved_header", contentType = "section_header") {
                                    SectionHeader(savedLabel)
                                }
                                itemsIndexed(
                                    items = effectiveSaved,
                                    key = { _, ep -> "saved_ep_full:${ep.song.videoId}" },
                                    contentType = { _, _ -> "podcast_episode_card" },
                                ) { index, ep ->
                                    val isCurrent = currentSong?.videoId == ep.song.videoId
                                    PodcastRichEpisodeListCard(
                                        item = ep,
                                        isCurrent = isCurrent,
                                        isPlaying = isCurrent && isPlaying,
                                        onPlay = {
                                            onEpisodeClick?.invoke(effectiveSaved, index, savedLabel)
                                                ?: onShowClick(ep.toShelfItem())
                                        },
                                        onToggleSave = onToggleSaveEpisode?.let { { it(ep.song) } },
                                        onMenu = {
                                            onEpisodeMenu?.invoke(ep.song)
                                                ?: onOwnShelfItemLongPress?.invoke(ep.toShelfItem())
                                        },
                                    )
                                }
                            }
                        }

                        PodcastFilterMode.SHOWS -> {
                            if (mergedYourShows.isEmpty()) {
                                if (state is UiState.Loading) {
                                    item(key = "filter:shows_loading") { PodcastSkeletonRows(columns) }
                                } else {
                                    item(key = "filter:shows_empty") {
                                        MessageState(stringResource(Res.string.podcasts_your_shows_empty))
                                    }
                                }
                            } else {
                                item(key = "filter:shows_header", contentType = "section_header") {
                                    SectionHeader(yourShowsLabel)
                                }
                                val rows = mergedYourShows.chunked(columns)
                                items(
                                    items = rows,
                                    key = { row -> "shows_grid:" + (row.first().browseId ?: row.first().title) },
                                    contentType = { "podcast_row" },
                                ) { row ->
                                    PodcastShowRow(
                                        row = row,
                                        columns = columns,
                                        onShowClick = onShowClick,
                                        onLongPress = onOwnShelfItemLongPress,
                                    )
                                }
                            }
                        }

                        PodcastFilterMode.TOPIC -> {
                            when (sections) {
                                UiState.Loading -> feedSkeleton(firstIsHero = false)
                                is UiState.Error -> item(key = "topic:error") {
                                    MessageState(
                                        sections.message,
                                        actionLabel = stringResource(Res.string.retry),
                                        onAction = onRetry,
                                    )
                                }
                                is UiState.Success -> {
                                    if (sections.data.isEmpty()) {
                                        item(key = "topic:empty") {
                                            MessageState(stringResource(Res.string.podcasts_empty))
                                        }
                                    } else {
                                        items(
                                            items = sections.data,
                                            key = { "topic_section:${it.title}" },
                                            contentType = { "shelf" },
                                        ) { shelf ->
                                            PodcastSectionShelf(
                                                shelf = shelf,
                                                episodeColWidth = episodeColWidth,
                                                currentSong = currentSong,
                                                isPlaying = isPlaying,
                                                onShowClick = onShowClick,
                                                onEpisodeClick = onEpisodeClick,
                                                onToggleSaveEpisode = onToggleSaveEpisode,
                                                onEpisodeMenu = onEpisodeMenu,
                                                onSectionMoreClick = onSectionMoreClick,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        PodcastFilterMode.ALL -> {
                            // 1. Continue listening (rich progress cards, matching YTM Podcasts top shelf)
                            if (continueEpisodes.isNotEmpty()) {
                                item(key = "ytm:continue_listening", contentType = "continue_shelf") {
                                    ContinueListeningCarousel(
                                        title = continueLabel,
                                        episodes = continueEpisodes,
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                        onOpenAll = onOpenContinueListening,
                                        onPlay = { index ->
                                            onEpisodeClick?.invoke(continueEpisodes, index, continueLabel)
                                                ?: onShowClick(continueEpisodes[index].toShelfItem())
                                        },
                                        onToggleSave = onToggleSaveEpisode,
                                        onMenu = { song ->
                                            onEpisodeMenu?.invoke(song)
                                                ?: onOwnShelfItemLongPress?.invoke(
                                                    continueEpisodes.firstOrNull { it.song.videoId == song.videoId }?.toShelfItem()
                                                        ?: return@ContinueListeningCarousel,
                                                )
                                        },
                                    )
                                }
                            } else if (continueShelf != null && continueShelf.items.isNotEmpty()) {
                                item(key = "own:${continueShelf.title}", contentType = "shelf") {
                                    Shelf(
                                        shelf = continueShelf,
                                        onItemClick = onShowClick,
                                        onItemLongPress = onOwnShelfItemLongPress,
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                        onHeaderNavigate = onOpenContinueListening,
                                    )
                                }
                            }

                            // 2. New episodes (YTM 3-row multi-column swipeable feed)
                            if (latestEpisodes.isNotEmpty()) {
                                item(key = "ytm:new_episodes", contentType = "new_episodes_shelf") {
                                    NewEpisodesCarousel(
                                        title = newEpisodesLabel,
                                        episodes = latestEpisodes,
                                        columnWidth = episodeColWidth,
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                        onOpenAll = onChipClick?.let { click ->
                                            chips.firstOrNull { it.browseId == PODCAST_FILTER_NEW_EPISODES }?.let { chip ->
                                                { click(chip) }
                                            }
                                        },
                                        onPlay = { index ->
                                            onEpisodeClick?.invoke(latestEpisodes, index, newEpisodesLabel)
                                                ?: onShowClick(latestEpisodes[index].toShelfItem())
                                        },
                                        onToggleSave = onToggleSaveEpisode,
                                        onMenu = onEpisodeMenu,
                                    )
                                }
                            }

                            // 3. Your shows (followed + recently listened shows carousel)
                            if (mergedYourShows.isNotEmpty()) {
                                item(key = "ytm:your_shows", contentType = "shelf") {
                                    Shelf(
                                        shelf = HomeShelf(title = yourShowsLabel, items = mergedYourShows),
                                        onItemClick = onShowClick,
                                        onItemLongPress = onOwnShelfItemLongPress,
                                        onHeaderNavigate = onChipClick?.let { click ->
                                            chips.firstOrNull { it.browseId == PODCAST_FILTER_SHOWS }?.let { chip ->
                                                { click(chip) }
                                            }
                                        },
                                    )
                                }
                            }

                            // 4. Episodes for later (saved episodes)
                            if (laterShelf != null && laterShelf.items.isNotEmpty()) {
                                item(key = "own:${laterShelf.title}", contentType = "shelf") {
                                    Shelf(
                                        shelf = laterShelf,
                                        onItemClick = onShowClick,
                                        onItemLongPress = onOwnShelfItemLongPress,
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                        onHeaderNavigate = onChipClick?.let { click ->
                                            chips.firstOrNull { it.browseId == PODCAST_FILTER_SAVED }?.let { chip ->
                                                { click(chip) }
                                            }
                                        },
                                    )
                                }
                            }

                            // 5. Recommended, Because you listen to <Show>, Live YTM shelves & ranked categories
                            when (sections) {
                                UiState.Loading -> feedSkeleton(firstIsHero = false)
                                is UiState.Error -> {
                                    if (continueEpisodes.isEmpty() && latestEpisodes.isEmpty() && mergedYourShows.isEmpty()) {
                                        item(key = "sections:error") {
                                            MessageState(
                                                sections.message,
                                                actionLabel = stringResource(Res.string.retry),
                                                onAction = onRetry,
                                            )
                                        }
                                    }
                                }
                                is UiState.Success -> {
                                    if (sections.data.isEmpty() &&
                                        continueEpisodes.isEmpty() &&
                                        latestEpisodes.isEmpty() &&
                                        mergedYourShows.isEmpty()
                                    ) {
                                        item(key = "podcasts:all_empty") {
                                            MessageState(stringResource(Res.string.podcasts_empty))
                                        }
                                    } else {
                                        items(
                                            items = sections.data,
                                            key = { "section:${it.title}" },
                                            contentType = { "shelf" },
                                        ) { shelf ->
                                            PodcastSectionShelf(
                                                shelf = shelf,
                                                episodeColWidth = episodeColWidth,
                                                currentSong = currentSong,
                                                isPlaying = isPlaying,
                                                onShowClick = onShowClick,
                                                onEpisodeClick = onEpisodeClick,
                                                onToggleSaveEpisode = onToggleSaveEpisode,
                                                onEpisodeMenu = onEpisodeMenu,
                                                onSectionMoreClick = onSectionMoreClick,
                                            )
                                        }
                                        if (loadingMore) {
                                            feedMoreSkeleton()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (onLoadMore != null && filterMode == PodcastFilterMode.ALL && searchQuery.isBlank() && sections is UiState.Success) {
        val loadMore by rememberUpdatedState(onLoadMore)
        LaunchedEffect(listState, loadingMore) {
            snapshotFlow {
                val layout = listState.layoutInfo
                (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
            }.collect { (lastVisible, total) ->
                if (!loadingMore && total > 0 && lastVisible >= total - 3) loadMore()
            }
        }
    }
}

@Composable
private fun PodcastTopArtworkGradient(
    palette: ArtworkPalette,
    neon: SongNeonColors,
    hasArtwork: Boolean,
    isDark: Boolean,
    scrollFadeProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val bg = MaterialTheme.colorScheme.background
    val baseAccent = if (hasArtwork) {
        palette.accent.neonBoost(minSaturation = 0.62f, targetLightness = if (isDark) 0.42f else 0.58f)
    } else if (isDark) {
        NeonGlassTokens.NeonVioletDeep
    } else {
        MaterialTheme.colorScheme.primary
    }
    val baseWash = if (hasArtwork) {
        palette.wash.neonBoost(minSaturation = 0.52f, targetLightness = if (isDark) 0.28f else 0.72f)
    } else if (isDark) {
        NeonGlassTokens.NeonIndigoDeep
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val secondaryGlow = if (hasArtwork) {
        neon.secondary.copy(alpha = if (isDark) 0.20f else 0.10f)
    } else {
        NeonGlassTokens.NeonMagenta.copy(alpha = if (isDark) 0.20f else 0.08f)
    }

    val topAlpha = if (isDark) 0.68f else 0.24f
    val midAlpha = if (isDark) 0.54f else 0.28f
    val lowAlpha = if (isDark) 0.22f else 0.10f

    val verticalBrush = remember(baseAccent, baseWash, bg, isDark) {
        Brush.verticalGradient(
            0.00f to baseAccent.copy(alpha = topAlpha),
            0.28f to baseWash.copy(alpha = midAlpha),
            0.66f to baseWash.copy(alpha = lowAlpha),
            1.00f to bg.copy(alpha = 0f),
        )
    }
    val radialBrush = remember(baseAccent, secondaryGlow) {
        Brush.radialGradient(
            colors = listOf(baseAccent.copy(alpha = topAlpha * 0.65f), Color.Transparent),
            center = Offset(240f, 100f),
            radius = 900f,
        )
    }

    Box(
        modifier = modifier
            .graphicsLayer { alpha = scrollFadeProvider() }
            .background(brush = verticalBrush)
            .background(brush = radialBrush),
    )
}

@Composable
private fun PodcastFilterChipsRow(
    allLabel: String,
    chips: List<HomeChip>,
    selectedChip: HomeChip?,
    onChipClick: (HomeChip?) -> Unit,
    neon: SongNeonColors,
    isDark: Boolean,
) {
    val pillShape = remember { RoundedCornerShape(percent = 50) }
    val baseFill = remember(isDark) {
        if (isDark) Color(0xFF171620).copy(alpha = 0.80f) else Color(0xFFF3F3FA).copy(alpha = 0.88f)
    }
    val contentColor = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface
    val unselectedSheen = neon.sheenBrush(isDark = isDark, intensity = 0.85f)
    val selectedSheen = neon.sheenBrush(isDark = isDark, intensity = 1.48f)
    val unselectedBorder = neon.borderBrush(isDark = isDark, intensity = 0.90f)
    val selectedBorder = neon.borderBrush(isDark = isDark, intensity = 1.55f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PAGE_GUTTER, vertical = 4.dp)
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PodcastChipPill(
            label = allLabel,
            selected = selectedChip == null,
            pillShape = pillShape,
            baseFill = baseFill,
            sheen = if (selectedChip == null) selectedSheen else unselectedSheen,
            border = if (selectedChip == null) selectedBorder else unselectedBorder,
            contentColor = contentColor,
            onClick = { onChipClick(null) },
            modifier = Modifier.testTag("podcast_chip_all"),
        )
        chips.forEach { chip ->
            key(chip.browseId + ":" + chip.title) {
                val selected = selectedChip != null &&
                    selectedChip.browseId == chip.browseId &&
                    selectedChip.title.equals(chip.title, ignoreCase = true)
                PodcastChipPill(
                    label = chip.title,
                    selected = selected,
                    pillShape = pillShape,
                    baseFill = baseFill,
                    sheen = if (selected) selectedSheen else unselectedSheen,
                    border = if (selected) selectedBorder else unselectedBorder,
                    contentColor = contentColor,
                    onClick = { onChipClick(chip) },
                    modifier = Modifier.testTag("podcast_chip_${chip.title.lowercase().replace(' ', '_')}"),
                )
            }
        }
    }
}

@Composable
private fun PodcastChipPill(
    label: String,
    selected: Boolean,
    pillShape: RoundedCornerShape,
    baseFill: Color,
    sheen: Brush,
    border: Brush,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(pillShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(36.dp)
                .clip(pillShape)
                .background(baseFill, pillShape)
                .background(sheen, pillShape)
                .border(
                    width = if (selected) 1.5.dp else 0.95.dp,
                    brush = border,
                    shape = pillShape,
                )
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                ),
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ContinueListeningCarousel(
    title: String,
    episodes: List<PodcastEpisodeItem>,
    currentSong: Song?,
    isPlaying: Boolean,
    onOpenAll: (() -> Unit)?,
    onPlay: (Int) -> Unit,
    onToggleSave: ((Song) -> Unit)?,
    onMenu: ((Song) -> Unit)?,
) {
    Column(Modifier.padding(bottom = 22.dp)) {
        SectionHeader(title = title, onNavigate = onOpenAll)
        ShelfRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                items = episodes,
                key = { _, ep -> "continue_card:${ep.song.videoId}" },
                contentType = { _, _ -> "continue_episode_card" },
            ) { index, item ->
                val isCurrent = currentSong?.videoId == item.song.videoId
                ContinueEpisodeCard(
                    item = item,
                    isCurrent = isCurrent,
                    isPlaying = isCurrent && isPlaying,
                    onPlay = { onPlay(index) },
                    onToggleSave = onToggleSave?.let { { it(item.song) } },
                    onMenu = onMenu?.let { { it(item.song) } },
                )
            }
        }
    }
}

@Composable
private fun ContinueEpisodeCard(
    item: PodcastEpisodeItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onToggleSave: (() -> Unit)?,
    onMenu: (() -> Unit)?,
) {
    val cardShape = RoundedCornerShape(16.dp)
    val remainingMs = item.remainingMs
    val statusText = when {
        item.isListened -> stringResource(Res.string.listened)
        remainingMs != null && remainingMs >= 60_000L -> "${stringResource(Res.string.resume)} · ${formatCompactDuration(remainingMs)}"
        item.song.durationText != null -> item.song.durationText.orEmpty()
        else -> ""
    }

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f),
        modifier = Modifier
            .width(304.dp)
            .clip(cardShape)
            .border(
                width = 0.75.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                shape = cardShape,
            )
            .clickable(onClick = onPlay)
            .testTag("continue_episode_card_${item.song.videoId}"),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PodcastArtworkBox(
                    artworkUrl = item.song.thumbnailUrl,
                    hasVideo = item.song.hasPodcastVideo,
                    isCurrent = isCurrent,
                    isPlaying = isPlaying,
                    size = 64.dp,
                    cornerRadius = 10.dp,
                )
                Column(Modifier.weight(1f)) {
                    val showName = item.showTitle.ifBlank { item.song.artist }
                    if (showName.isNotBlank()) {
                        Text(
                            text = showName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                    }
                    Text(
                        text = item.song.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isCurrent) PlayingAccent else MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (item.progressFraction > 0f || item.isListened) {
                PodcastProgressTrack(
                    fraction = if (item.isListened) 1f else item.progressFraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onBackground)
                        .clickable(onClick = onPlay)
                        .size(34.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(Res.string.podcasts_play_episode),
                        tint = MaterialTheme.colorScheme.background,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (item.isListened) PlayingAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onToggleSave != null) {
                    IconButton(onClick = onToggleSave) {
                        Icon(
                            imageVector = if (item.isSaved) VibeMusicIcons.BookmarkFilled else VibeMusicIcons.Bookmark,
                            contentDescription = stringResource(
                                if (item.isSaved) Res.string.podcasts_saved_episode else Res.string.podcasts_save_episode,
                            ),
                            tint = if (item.isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (onMenu != null) {
                    IconButton(onClick = onMenu) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(Res.string.more),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NewEpisodesCarousel(
    title: String,
    episodes: List<PodcastEpisodeItem>,
    columnWidth: Dp,
    currentSong: Song?,
    isPlaying: Boolean,
    onOpenAll: (() -> Unit)?,
    onPlay: (Int) -> Unit,
    onToggleSave: ((Song) -> Unit)?,
    onMenu: ((Song) -> Unit)?,
) {
    val indexed = remember(episodes) { episodes.mapIndexed { idx, ep -> idx to ep } }
    val columns = remember(indexed) { indexed.chunked(NEW_EPISODES_PER_COLUMN) }

    Column(Modifier.padding(bottom = 22.dp)) {
        SectionHeader(title = title, onNavigate = onOpenAll)
        ShelfRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                items = columns,
                key = { col -> "new_ep_col:" + (col.firstOrNull()?.second?.song?.videoId ?: col.hashCode()) },
                contentType = { "new_episode_column" },
            ) { col ->
                Column(
                    modifier = Modifier.width(columnWidth),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    col.forEach { (episodeIndex, ep) ->
                        val isCurrent = currentSong?.videoId == ep.song.videoId
                        PodcastEpisodeRow(
                            item = ep,
                            isCurrent = isCurrent,
                            isPlaying = isCurrent && isPlaying,
                            onClick = { onPlay(episodeIndex) },
                            onToggleSave = onToggleSave?.let { { it(ep.song) } },
                            onMenuClick = onMenu?.let { { it(ep.song) } },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PodcastEpisodeRow(
    item: PodcastEpisodeItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggleSave: (() -> Unit)?,
    onMenuClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val metaParts = remember(item) {
        buildList {
            val showName = item.showTitle.ifBlank { item.song.artist }
            if (showName.isNotBlank()) add(showName)
            item.song.publishedDate?.takeIf { it.isNotBlank() }?.let(::add)
            item.song.durationText?.takeIf { it.isNotBlank() }?.let(::add)
        }.joinToString(" · ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .longPressMenuClickable(onClick = onClick, onLongClick = onMenuClick)
            .contextClick(onMenuClick)
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PodcastArtworkBox(
            artworkUrl = item.song.thumbnailUrl,
            hasVideo = item.song.hasPodcastVideo,
            isCurrent = isCurrent,
            isPlaying = isPlaying,
            size = 56.dp,
            cornerRadius = 8.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.song.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) PlayingAccent else MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (metaParts.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = metaParts,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.progressFraction > 0f && !item.isListened) {
                Spacer(Modifier.height(5.dp))
                PodcastProgressTrack(
                    fraction = item.progressFraction,
                    modifier = Modifier.fillMaxWidth(0.72f),
                )
            }
        }
        if (onToggleSave != null) {
            IconButton(onClick = onToggleSave) {
                Icon(
                    imageVector = if (item.isSaved) VibeMusicIcons.BookmarkFilled else VibeMusicIcons.Bookmark,
                    contentDescription = stringResource(
                        if (item.isSaved) Res.string.podcasts_saved_episode else Res.string.podcasts_save_episode,
                    ),
                    tint = if (item.isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        if (onMenuClick != null) {
            IconButton(onClick = onMenuClick) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(Res.string.more),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PodcastRichEpisodeListCard(
    item: PodcastEpisodeItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onToggleSave: (() -> Unit)?,
    onMenu: (() -> Unit)?,
) {
    val cardShape = RoundedCornerShape(14.dp)
    val meta = remember(item) {
        buildList {
            val showName = item.showTitle.ifBlank { item.song.artist }
            if (showName.isNotBlank()) add(showName)
            item.song.publishedDate?.takeIf { it.isNotBlank() }?.let(::add)
            val remainingMs = item.remainingMs
            if (item.isListened) {
                add("✓")
            } else if (remainingMs != null && remainingMs >= 60_000L) {
                add(formatCompactDuration(remainingMs))
            } else {
                item.song.durationText?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }.joinToString(" · ")
    }

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAGE_GUTTER, vertical = 4.dp)
            .clip(cardShape)
            .clickable(onClick = onPlay),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PodcastArtworkBox(
                    artworkUrl = item.song.thumbnailUrl,
                    hasVideo = item.song.hasPodcastVideo,
                    isCurrent = isCurrent,
                    isPlaying = isPlaying,
                    size = 60.dp,
                    cornerRadius = 10.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.song.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isCurrent) PlayingAccent else MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (meta.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onToggleSave != null) {
                    IconButton(onClick = onToggleSave) {
                        Icon(
                            imageVector = if (item.isSaved) VibeMusicIcons.BookmarkFilled else VibeMusicIcons.Bookmark,
                            contentDescription = stringResource(
                                if (item.isSaved) Res.string.podcasts_saved_episode else Res.string.podcasts_save_episode,
                            ),
                            tint = if (item.isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (onMenu != null) {
                    IconButton(onClick = onMenu) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(Res.string.more),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            if (item.progressFraction > 0f || item.isListened) {
                Spacer(Modifier.height(8.dp))
                PodcastProgressTrack(
                    fraction = if (item.isListened) 1f else item.progressFraction,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PodcastSectionShelf(
    shelf: HomeShelf,
    episodeColWidth: Dp,
    currentSong: Song?,
    isPlaying: Boolean,
    onShowClick: (ShelfItem) -> Unit,
    onEpisodeClick: ((List<PodcastEpisodeItem>, Int, String) -> Unit)?,
    onToggleSaveEpisode: ((Song) -> Unit)?,
    onEpisodeMenu: ((Song) -> Unit)?,
    onSectionMoreClick: ((HomeShelf) -> Unit)?,
) {
    val allEpisodes = shelf.items.isNotEmpty() && shelf.items.all { it.videoId != null }
    if (allEpisodes && onEpisodeClick != null) {
        val episodes = remember(shelf.items) { shelf.items.map { it.toEpisodeItem() } }
        val indexed = remember(episodes) { episodes.mapIndexed { idx, ep -> idx to ep } }
        val columns = remember(indexed) { indexed.chunked(NEW_EPISODES_PER_COLUMN) }
        Column(Modifier.padding(bottom = 22.dp)) {
            SectionHeader(
                title = shelf.title,
                subtitle = shelf.subtitle,
                onNavigate = onSectionMoreClick?.takeIf { shelf.moreBrowseId != null }?.let { cb ->
                    { cb(shelf) }
                },
            )
            ShelfRow(
                contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(
                    items = columns,
                    key = { col -> "${shelf.title}:col:" + (col.firstOrNull()?.second?.song?.videoId ?: col.hashCode()) },
                    contentType = { "section_episode_column" },
                ) { col ->
                    Column(
                        modifier = Modifier.width(episodeColWidth),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        col.forEach { (idx, ep) ->
                            val isCurrent = currentSong?.videoId == ep.song.videoId
                            PodcastEpisodeRow(
                                item = ep,
                                isCurrent = isCurrent,
                                isPlaying = isCurrent && isPlaying,
                                onClick = { onEpisodeClick(episodes, idx, shelf.title) },
                                onToggleSave = onToggleSaveEpisode?.let { { it(ep.song) } },
                                onMenuClick = onEpisodeMenu?.let { { it(ep.song) } },
                            )
                        }
                    }
                }
            }
        }
    } else {
        Shelf(
            shelf = shelf,
            onItemClick = onShowClick,
            currentSong = currentSong,
            isPlaying = isPlaying,
            onHeaderNavigate = onSectionMoreClick?.takeIf { shelf.moreBrowseId != null }?.let { cb ->
                { cb(shelf) }
            },
        )
    }
}

@Composable
private fun PodcastArtworkBox(
    artworkUrl: String?,
    hasVideo: Boolean,
    isCurrent: Boolean,
    isPlaying: Boolean,
    size: Dp,
    cornerRadius: Dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .thumbnailBorder(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        AsyncImage(
            model = rememberSizedArtworkRequest(artworkUrl, ROW_ART_PX),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (hasVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = VibeMusicIcons.VideoEpisode,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
        if (isCurrent && isPlaying) {
            SearchPlayingBars(Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun PodcastProgressTrack(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .height(3.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(PlayingAccent),
            )
        }
    }
}

@Composable
private fun PodcastShowRow(
    row: List<ShelfItem>,
    columns: Int,
    onShowClick: (ShelfItem) -> Unit,
    onLongPress: ((ShelfItem) -> Unit)? = null,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(PODCAST_SPACING),
        modifier = Modifier
            .padding(horizontal = PAGE_GUTTER)
            .padding(bottom = PODCAST_SPACING),
    ) {
        row.forEach { item ->
            ShelfCard(
                item = item,
                onClick = { onShowClick(item) },
                onLongPress = onLongPress?.let { { it(item) } },
                modifier = Modifier.weight(1f),
            )
        }
        repeat(columns - row.size) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun PodcastSkeletonRows(columns: Int) {
    Column(Modifier.padding(horizontal = PAGE_GUTTER)) {
        repeat(4) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(PODCAST_SPACING),
                modifier = Modifier.padding(bottom = PODCAST_SPACING),
            ) {
                repeat(columns) {
                    ShimmerBox(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f),
                    )
                }
            }
        }
    }
}

private fun ShelfItem.toEpisodeItem(saved: Boolean = false): PodcastEpisodeItem =
    PodcastEpisodeItem(
        song = Song(
            videoId = videoId.orEmpty(),
            title = title,
            artist = subtitle,
            albumId = browseId,
            thumbnailUrl = thumbnailUrl,
        ),
        showBrowseId = browseId,
        showTitle = subtitle,
        isSaved = saved,
    )

private fun PodcastEpisodeItem.toShelfItem(): ShelfItem =
    ShelfItem(
        title = song.title,
        subtitle = showTitle.ifBlank { song.artist },
        thumbnailUrl = song.thumbnailUrl,
        videoId = song.videoId,
        browseId = showBrowseId ?: song.albumId,
    )

private fun formatCompactDuration(ms: Long): String {
    val totalMinutes = (ms / 60_000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        hours > 0L && mins > 0L -> "${hours}h ${mins}m"
        hours > 0L -> "${hours}h"
        else -> "${mins}m"
    }
}

private fun podcastColumns(available: Dp): Int {
    val row = available - PAGE_GUTTER * 2
    return ((row + PODCAST_SPACING) / (PODCAST_MIN_CARD_WIDTH + PODCAST_SPACING))
        .toInt()
        .coerceIn(2, PODCAST_MAX_COLUMNS)
}

private val PODCAST_SPACING = 12.dp
private val PODCAST_MIN_CARD_WIDTH = 150.dp
private const val PODCAST_MAX_COLUMNS = 4
