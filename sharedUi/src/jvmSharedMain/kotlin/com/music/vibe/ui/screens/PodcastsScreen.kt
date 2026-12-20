package com.music.vibe.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.UiState
import com.music.vibe.sharedui.resources.Res
import com.music.vibe.sharedui.resources.podcasts
import com.music.vibe.sharedui.resources.podcasts_empty
import com.music.vibe.sharedui.resources.retry
import com.music.vibe.sharedui.resources.search_podcasts
import com.music.vibe.sharedui.resources.search_results
import com.music.vibe.sharedui.resources.your_shows
import com.music.vibe.ui.components.MessageState
import com.music.vibe.ui.components.PAGE_GUTTER
import com.music.vibe.ui.components.PillTextField
import com.music.vibe.ui.components.PullToRefresh
import com.music.vibe.ui.components.ShimmerBox
import org.jetbrains.compose.resources.stringResource

/**
 * The podcast shows the account follows, plus user shelves (Continue listening,
 * Liked podcasts, Episodes for later) and discoverable Apple Podcast categories.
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
    /** Discoverable shelves (recommended + categories), rendered like the home feed. */
    sections: UiState<List<HomeShelf>> = UiState.Success(emptyList()),
    /** Podcasts-page search bar (the main search covers songs; this one covers podcasts). */
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    searchResults: UiState<List<ShelfItem>> = UiState.Success(emptyList()),
    /** "Continue where you left off" — recently played episodes. */
    continueShelf: HomeShelf? = null,
    /** Starred shows. */
    likedShelf: HomeShelf? = null,
    /** Episodes put aside ("Episodes for later"). */
    laterShelf: HomeShelf? = null,
    /**
     * Holding a card on one of the listener's own shelves — the episode
     * shelves open the episode menu for that card.
     */
    onOwnShelfItemLongPress: ((ShelfItem) -> Unit)? = null,
    /**
     * The arrow at the end of "Continue listening"'s heading: opens the full
     * list of played episodes.
     */
    onOpenContinueListening: (() -> Unit)? = null,
) {
    PullToRefresh(
        refreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = podcastColumns(maxWidth)
            LazyColumn(
                state = listState,
                contentPadding = contentPadding,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (showTitle) {
                    item(key = "podcasts:title", contentType = "header") {
                        Text(
                            text = stringResource(Res.string.podcasts),
                            style = MaterialTheme.typography.displayLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(
                                start = PAGE_GUTTER,
                                end = PAGE_GUTTER,
                                top = 8.dp,
                                bottom = 14.dp,
                            ),
                        )
                    }
                }

                // Scoped podcast search bar.
                item(key = "podcasts:search", contentType = "search") {
                    PillTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = stringResource(Res.string.search_podcasts),
                        modifier = Modifier
                            .padding(horizontal = PAGE_GUTTER)
                            .padding(bottom = 10.dp),
                    )
                }

                if (searchQuery.isNotBlank()) {
                    // Search results replace the shelves while a query is active.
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
                            val hits = r.data.distinctBy { it.browseId ?: it.title }
                            if (hits.isEmpty()) {
                                item(key = "search:empty") {
                                    MessageState(stringResource(Res.string.podcasts_empty))
                                }
                            } else {
                                item(key = "search:header", contentType = "section_header") {
                                    SectionHeader(stringResource(Res.string.search_results))
                                }
                                val rows = hits.chunked(columns)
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
                        }
                    }
                } else {
                    // The user's own shelves first: Continue listening, Liked podcasts,
                    // Episodes for later — then the discoverable categories.
                    listOfNotNull(continueShelf, likedShelf, laterShelf).forEach { shelf ->
                        item(key = "own:${shelf.title}", contentType = "shelf") {
                            val isContinue = shelf === continueShelf
                            Shelf(
                                shelf = shelf,
                                onItemClick = onShowClick,
                                onItemLongPress = onOwnShelfItemLongPress?.let { { item -> it(item) } },
                                onHeaderNavigate = if (isContinue) onOpenContinueListening else null,
                            )
                        }
                    }

                    // Discoverable shelves — recommended podcasts and one shelf per category.
                    if (sections is UiState.Success && sections.data.isNotEmpty()) {
                        items(
                            items = sections.data,
                            key = { "section:${it.title}" },
                            contentType = { "shelf" },
                        ) { shelf ->
                            Shelf(shelf = shelf, onItemClick = onShowClick)
                        }
                    }

                    when (state) {
                        UiState.Loading -> item(key = "shows:loading") { PodcastSkeletonRows(columns) }
                        is UiState.Error -> item(key = "shows:error") {
                            MessageState(
                                state.message,
                                actionLabel = stringResource(Res.string.retry),
                                onAction = onRetry,
                            )
                        }
                        is UiState.Success -> {
                            val shows = state.data.distinctBy { it.browseId ?: it.title }
                            if (shows.isEmpty()) {
                                if (sections !is UiState.Success || sections.data.isEmpty()) {
                                    item(key = "shows:empty") {
                                        MessageState(stringResource(Res.string.podcasts_empty))
                                    }
                                }
                            } else {
                                item(key = "shows:header", contentType = "section_header") {
                                    SectionHeader(stringResource(Res.string.your_shows))
                                }
                                val rows = shows.chunked(columns)
                                items(
                                    items = rows,
                                    key = { row -> "show_row:" + (row.first().browseId ?: row.first().title) },
                                    contentType = { "podcast_row" },
                                ) { row ->
                                    PodcastShowRow(
                                        row = row,
                                        columns = columns,
                                        onShowClick = onShowClick,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PodcastShowRow(
    row: List<ShelfItem>,
    columns: Int,
    onShowClick: (ShelfItem) -> Unit,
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

private fun podcastColumns(available: Dp): Int {
    val row = available - PAGE_GUTTER * 2
    return ((row + PODCAST_SPACING) / (PODCAST_MIN_CARD_WIDTH + PODCAST_SPACING))
        .toInt()
        .coerceIn(2, PODCAST_MAX_COLUMNS)
}

private val PODCAST_SPACING = 12.dp
private val PODCAST_MIN_CARD_WIDTH = 150.dp
private const val PODCAST_MAX_COLUMNS = 4
