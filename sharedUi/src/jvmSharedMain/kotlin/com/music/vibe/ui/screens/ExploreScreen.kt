package com.music.vibe.ui.screens

import com.music.vibe.sharedui.resources.*
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.vibe.data.model.CARD_ART_PX
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.MoodGenre
import com.music.vibe.data.model.MoodGenreSection
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.UiState
import com.music.vibe.data.model.artworkAt
import com.music.vibe.ui.components.MessageState
import com.music.vibe.ui.components.PAGE_GUTTER
import com.music.vibe.ui.components.PullToRefresh
import com.music.vibe.ui.components.ShimmerBox
import com.music.vibe.ui.components.feedSkeleton
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(
    state: UiState<List<MoodGenreSection>>,
    gridState: LazyGridState,
    onCategoryClick: (MoodGenre) -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    /** The big "Explore" heading; the desktop's pages carry none. */
    showTitle: Boolean = true,
    /** Notifies the caller of currently visible mood/genre categories for lazy artwork loading. */
    onVisibleCategoriesChanged: (List<MoodGenre>) -> Unit = {},
) {
    // Moods and genres read as one grid; the server's grouping only decides the order.
    val categories = remember(state) {
        if (state is UiState.Success) {
            state.data.flatMap(MoodGenreSection::items)
                .distinctBy { it.browseId to it.params }
        } else {
            emptyList()
        }
    }
    val categoriesByKey = remember(categories) {
        categories.associateBy { "${it.browseId}|${it.params}" }
    }
    val currentCategoriesByKey by rememberUpdatedState(categoriesByKey)
    val currentOnVisibleCategoriesChanged by rememberUpdatedState(onVisibleCategoriesChanged)
    val hasCategories = categories.isNotEmpty()

    LaunchedEffect(gridState, hasCategories, refreshing) {
        if (!hasCategories || refreshing) return@LaunchedEffect
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                info.key as? String
            }
        }
            .distinctUntilChanged()
            .collect { visibleKeys ->
                val visible = visibleKeys.mapNotNull { key ->
                    currentCategoriesByKey[key]
                }
                currentOnVisibleCategoriesChanged(visible)
            }
    }

    DisposableEffect(Unit) {
        onDispose {
            currentOnVisibleCategoriesChanged(emptyList())
        }
    }

    PullToRefresh(
        refreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = moodColumns(maxWidth)
            val layoutDirection = LocalLayoutDirection.current
            val gridContentPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection) + PAGE_GUTTER,
                end = contentPadding.calculateEndPadding(layoutDirection) + PAGE_GUTTER,
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding() + MOOD_SPACING,
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = gridState,
                contentPadding = gridContentPadding,
                horizontalArrangement = Arrangement.spacedBy(MOOD_SPACING),
                verticalArrangement = Arrangement.spacedBy(MOOD_SPACING),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (showTitle) {
                    item(key = EXPLORE_TITLE_KEY, span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = stringResource(Res.string.explore),
                            style = MaterialTheme.typography.displayLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            // 14dp under the title (2dp + 12dp grid spacing), the same gap
                            // Library leaves above its first card (8dp title + 6dp Replay row).
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                        )
                    }
                }
                when (state) {
                    UiState.Loading -> item(key = EXPLORE_SKELETON_KEY, span = { GridItemSpan(maxLineSpan) }) {
                        ExploreSkeletonRows(columns)
                    }
                    is UiState.Error -> item(key = EXPLORE_ERROR_KEY, span = { GridItemSpan(maxLineSpan) }) {
                        MessageState(state.message, actionLabel = stringResource(Res.string.retry), onAction = onRetry)
                    }
                    is UiState.Success -> {
                        items(
                            items = categories,
                            key = { "${it.browseId}|${it.params}" },
                            contentType = { "mood_genre_card" },
                        ) { item ->
                            MoodGenreCard(
                                item = item,
                                onClick = { onCategoryClick(item) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A solid stripe down the left and the category's cover filling the rest,
 * redrawn as a duotone of the stripe's colour so every card reads as one
 * tinted sleeve rather than a photo pasted onto a swatch.
 */
@Composable
private fun MoodGenreCard(
    item: MoodGenre,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tone = remember(item.stripeColor, item.title) { moodTone(item) }
    Box(
        modifier = modifier
            .aspectRatio(MOOD_CARD_ASPECT)
            .clip(MOOD_CARD_SHAPE)
            .background(tone.stripe)
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(1f - MOOD_STRIPE_FRACTION)
                .background(tone.gradient),
        ) {
            item.thumbnailUrl?.let { artwork ->
                AsyncImage(
                    model = com.music.vibe.ui.components.rememberSizedArtworkRequest(artwork, CARD_ART_PX),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = tone.duotone,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        // Pale stripes (Energize's cream, Feel good's mint) would swallow
        // white type; a soft shade under the title keeps it legible.
        Box(
            Modifier
                .matchParentSize()
                .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .24f), .62f to Color.Transparent)),
        )
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium.copy(
                shadow = Shadow(Color.Black.copy(alpha = .35f), offset = Offset(0f, 1f), blurRadius = 6f),
            ),
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

private class MoodTone(
    val stripe: Color,
    val gradient: Brush,
    val duotone: ColorFilter,
)

private fun moodTone(item: MoodGenre): MoodTone {
    val base = item.stripeColor?.let { Color(it.toInt()) } ?: fallbackMoodColor(item.title)
    // YouTube's palette is already pastel; a touch of black keeps it from
    // glowing against the black page.
    val stripe = lerp(base, Color.Black, .08f)
    val shadow = lerp(base, Color.Black, .62f)
    val mid = lerp(base, Color.Black, .34f)
    val highlight = lerp(base, Color.White, .22f)
    return MoodTone(
        stripe = stripe,
        gradient = Brush.linearGradient(
            colors = listOf(mid, shadow, lerp(shadow, highlight, .35f)),
            start = Offset.Zero,
            end = Offset(420f, 260f),
        ),
        duotone = duotone(shadow, highlight),
    )
}

/**
 * Maps each pixel's luminance onto the ramp [shadow] to [highlight]. Offsets
 * are in 0..255, which Compose honours on Skia too (it rescales them).
 */
private fun duotone(shadow: Color, highlight: Color): ColorFilter {
    fun channel(from: Float, to: Float): FloatArray {
        val span = to - from
        return floatArrayOf(span * .299f, span * .587f, span * .114f, 0f, from * 255f)
    }
    return ColorFilter.colorMatrix(
        ColorMatrix(
            channel(shadow.red, highlight.red) +
                channel(shadow.green, highlight.green) +
                channel(shadow.blue, highlight.blue) +
                floatArrayOf(0f, 0f, 0f, 1f, 0f),
        ),
    )
}

/** For a button that came without YouTube's colour: muted, never neon. */
private fun fallbackMoodColor(title: String): Color = when ((title.hashCode() and Int.MAX_VALUE) % 8) {
    0 -> Color(0xFFCC6A55)
    1 -> Color(0xFFC07A92)
    2 -> Color(0xFF9C8AC0)
    3 -> Color(0xFF8090C8)
    4 -> Color(0xFFD0A060)
    5 -> Color(0xFF6A88B0)
    6 -> Color(0xFF7AAED0)
    else -> Color(0xFF86B890)
}

/** Gap between mood cards, in both directions. */
private val MOOD_SPACING = 12.dp

private val MOOD_CARD_SHAPE = RoundedCornerShape(18.dp)

/** Width over height; a two-column phone row lands at about 100dp tall. */
private const val MOOD_CARD_ASPECT = 1.72f

/** How much of the card the solid stripe covers before the artwork starts. */
private const val MOOD_STRIPE_FRACTION = .28f

/**
 * The narrowest a mood card is let get before the row drops a column.
 *
 * Pitched so every phone still gets its two (the widest, 448dp, has room for
 * 1.8 of these), while a tablet or a window lays out as many as fit rather
 * than two cards each half a screen wide.
 */
private val MOOD_MIN_CARD_WIDTH = 220.dp

private const val EXPLORE_TITLE_KEY = "explore_title"
private const val EXPLORE_SKELETON_KEY = "explore_skeleton"
private const val EXPLORE_ERROR_KEY = "explore_error"

private const val MOOD_MAX_COLUMNS = 6

private fun moodColumns(available: Dp): Int {
    val row = available - PAGE_GUTTER * 2
    return ((row + MOOD_SPACING) / (MOOD_MIN_CARD_WIDTH + MOOD_SPACING)).toInt().coerceIn(2, MOOD_MAX_COLUMNS)
}

@Composable
private fun ExploreSkeletonRows(columns: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(MOOD_SPACING)) {
        repeat(6) {
            Row(horizontalArrangement = Arrangement.spacedBy(MOOD_SPACING)) {
                repeat(columns) {
                    ShimmerBox(Modifier.weight(1f).aspectRatio(MOOD_CARD_ASPECT), MOOD_CARD_SHAPE)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoodGenrePlaylistsScreen(
    title: String,
    state: UiState<List<HomeShelf>>,
    listState: LazyListState,
    onItemClick: (ShelfItem) -> Unit,
    onRetry: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        modifier = modifier.fillMaxSize(),
    ) {
        item {
            Text(
                text = title,
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = PAGE_GUTTER, vertical = 8.dp),
            )
        }
        when (state) {
            UiState.Loading -> feedSkeleton()
            is UiState.Error -> item {
                MessageState(state.message, actionLabel = stringResource(Res.string.retry), onAction = onRetry)
            }
            is UiState.Success -> items(
                items = state.data,
                key = { it.title },
                contentType = { "explore_shelf" },
            ) { shelf ->
                Shelf(shelf = shelf, onItemClick = onItemClick)
            }
        }
    }
}
