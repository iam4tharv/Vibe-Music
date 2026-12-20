package com.music.vibe.ui.screens

import com.music.vibe.ui.components.contextClick
import com.music.vibe.ui.AppUi
import com.music.vibe.sharedui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.DrawableResource
import androidx.compose.foundation.Image
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import com.music.vibe.ui.components.longPressMenuClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import com.music.vibe.ui.components.ShelfRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.minimumInteractiveComponentSize
import com.music.vibe.ui.icons.VibeMusicIcons
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.music.vibe.data.model.CARD_ART_PX
import com.music.vibe.data.model.HEADER_ART_PX
import com.music.vibe.data.model.HomeChip
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.UiState
import java.util.Locale
import com.music.vibe.data.model.artworkAt
import com.music.vibe.data.settings.LibraryViewType
import com.music.vibe.ui.components.HERO_CARD_RATIO
import com.music.vibe.ui.components.MessageState
import com.music.vibe.ui.components.PAGE_GUTTER
import com.music.vibe.ui.components.RowMoreButton
import com.music.vibe.ui.components.PlayingAccent
import com.music.vibe.ui.components.PullToRefresh
import com.music.vibe.ui.components.SHELF_CARD_WIDTH
import com.music.vibe.ui.components.SearchPlayingBars
import com.music.vibe.ui.components.SignInBanner
import com.music.vibe.ui.components.feedMoreSkeleton
import com.music.vibe.ui.components.feedSkeleton
import com.music.vibe.ui.components.recentlyPlayedSkeleton
import com.music.vibe.ui.components.heroCardWidth
import com.music.vibe.ui.components.thumbnailBorder
import com.music.vibe.ui.components.trackColumnWidth
import com.music.vibe.ui.player.MeshGradientBackground
import com.music.vibe.ui.player.MeshPalette
import com.music.vibe.ui.theme.ArtworkPalette
import com.music.vibe.ui.theme.NeonGlassTokens
import com.music.vibe.ui.theme.SongNeonColors
import com.music.vibe.ui.theme.neonBoost
import com.music.vibe.ui.theme.rememberArtworkPalette

/** How far the Listen now heading and feed sit above the shared top inset. */
private val HOME_TITLE_LIFT = 28.dp

private const val RECENTS_TITLE = "Recents"
private const val RECENT_TRACKS_PER_COLUMN = 4

private fun ShelfItem.matchesCurrentlyPlaying(song: Song?): Boolean {
    song ?: return false
    if (videoId == null) return false
    return videoId == song.videoId || (title == song.title && subtitle == song.artist)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: UiState<List<HomeShelf>>,
    listState: LazyListState,
    /** The tapped item and the recommendation shelf it came from. */
    onItemClick: (ShelfItem, String) -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    /** The page's heading, or null for none — the desktop's pages carry no heading. */
    title: String?,
    signedIn: Boolean = true,
    onSignIn: (() -> Unit)? = null,
    /**
     * Holding a card rather than tapping it. Every card on the feed answers,
     * whichever kind it is: the caller reads the item the same way it does for
     * a tap, so a track card opens the track menu and a card that points at a
     * collection opens the album / playlist one.
     */
    onItemLongPress: ((ShelfItem) -> Unit)? = null,
    // Explore doesn't page — only Home has a continuation worth following.
    onLoadMore: (() -> Unit)? = null,
    loadingMore: Boolean = false,
    recentlyPlayedLoading: Boolean = false,
    /**
     * Whether the feed's first shelf gets the big full-bleed cards. The phone
     * leads with them; on a window as wide as a desktop's they are posters, so
     * there every shelf is the ordinary row.
     */
    leadHero: Boolean = true,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    chips: List<HomeChip> = emptyList(),
    selectedChip: HomeChip? = null,
    onChipClick: ((HomeChip) -> Unit)? = null,
) {
    val recentsViewType by AppUi.host.homeRecentsViewType.collectAsStateWithLifecycle()

    // Resolve the album art that drives the YouTube Music-style top gradient:
    // 1. Currently playing song's artwork, falling back to
    // 2. First available artwork in the Home feed shelves.
    // Held in `lastFeedArtUrl` so switching mood chips or refreshing never flashes flat black.
    val firstShelfArtUrl = remember(state) {
        (state as? UiState.Success)?.data
            ?.firstNotNullOfOrNull { shelf ->
                shelf.items.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
            }
    }
    var lastFeedArtUrl by remember { mutableStateOf(firstShelfArtUrl) }
    LaunchedEffect(firstShelfArtUrl) {
        if (firstShelfArtUrl != null) {
            lastFeedArtUrl = firstShelfArtUrl
        }
    }
    val activeHeaderArtUrl = currentSong?.thumbnailUrl?.takeIf { it.isNotBlank() }
        ?: firstShelfArtUrl
        ?: lastFeedArtUrl
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val headerPalette = rememberArtworkPalette(
        imageUrl = activeHeaderArtUrl,
        dark = isDark,
        artPx = CARD_ART_PX,
    )
    val songNeon = remember(headerPalette, activeHeaderArtUrl, isDark) {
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
            val trackColWidth = trackColumnWidth(maxWidth)
            val heroWidth = heroCardWidth(maxWidth)

            HomeTopArtworkGradient(
                palette = headerPalette,
                neon = songNeon,
                hasArtwork = activeHeaderArtUrl != null,
                isDark = isDark,
                scrollFadeProvider = { scrollFadeState.value },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(520.dp)
                    .align(Alignment.TopCenter),
            )

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // The heading sits higher than the other tabs' first row: pull the
                // whole feed up by [HOME_TITLE_LIFT] with it.
                contentPadding = if (title != null) {
                    PaddingValues(
                        top = (contentPadding.calculateTopPadding() - HOME_TITLE_LIFT).coerceAtLeast(0.dp),
                        bottom = contentPadding.calculateBottomPadding(),
                    )
                } else {
                    contentPadding
                },
            ) {
                if (title != null) {
                    item(key = "home_title") { HomeTitle(title) }
                }
                if (chips.isNotEmpty() && onChipClick != null) {
                    item(key = "home_mood_chips") {
                        HomeMoodChipsRow(
                            chips = chips,
                            selectedChip = selectedChip,
                            onChipClick = onChipClick,
                            neon = songNeon,
                            isDark = isDark,
                        )
                    }
                }
                if (!signedIn && onSignIn != null) {
                    item(key = "home_sign_in_banner") {
                        SignInBanner(
                            onSignIn = onSignIn,
                            neon = songNeon,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
                when (state) {
                    is UiState.Loading -> {
                        if (recentlyPlayedLoading) {
                            recentlyPlayedSkeleton(listLayout = recentsViewType == LibraryViewType.LIST)
                            // Recents owns the leading layout while its request is
                            // pending, so the feed behind it starts with ordinary
                            // shelf placeholders rather than another hero card.
                            feedSkeleton(firstIsHero = false)
                        } else {
                            feedSkeleton(firstIsHero = leadHero)
                        }
                    }
                    is UiState.Error -> item {
                        MessageState(state.message, actionLabel = stringResource(Res.string.retry), onAction = onRetry)
                    }
                    is UiState.Success -> {
                        if (recentlyPlayedLoading) {
                            recentlyPlayedSkeleton(listLayout = recentsViewType == LibraryViewType.LIST)
                        }
                        // The loading skeleton already owns the hero slot. Until
                        // Recently Played lands, every real shelf must retain its
                        // compact-card layout instead of briefly becoming a hero.
                        itemsIndexedShelves(
                            shelves = state.data,
                            onItemClick = onItemClick,
                            onItemLongPress = onItemLongPress,
                            currentSong = currentSong,
                            isPlaying = isPlaying,
                            firstIsHero = leadHero && !recentlyPlayedLoading,
                            recentsViewType = recentsViewType,
                            onRecentsViewTypeToggle = {
                                AppUi.host.setHomeRecentsViewType(
                                    if (recentsViewType == LibraryViewType.LIST) {
                                        LibraryViewType.GRID
                                    } else {
                                        LibraryViewType.LIST
                                    },
                                )
                            },
                            trackColumnWidth = trackColWidth,
                            heroCardWidth = heroWidth,
                        )
                        if (loadingMore) feedMoreSkeleton()
                    }
                }
            }
        }
    }

    val platformContext = LocalPlatformContext.current
    if (state is UiState.Success) {
        val shelves = state.data
        LaunchedEffect(shelves) {
            withContext(Dispatchers.IO) {
                val imageLoader = SingletonImageLoader.get(platformContext)
                val prefetchUrls = shelves.flatMap { shelf ->
                    shelf.items.mapNotNull { item ->
                        val url = item.thumbnailUrl
                        if (!url.isNullOrBlank()) {
                            url.artworkAt(CARD_ART_PX) ?: url.artworkAt(HEADER_ART_PX) ?: url.artworkAt(ROW_ART_PX)
                        } else null
                    }
                }.distinct().take(16)

                val prefetchDispatcher = Dispatchers.IO.limitedParallelism(2)
                for (batch in prefetchUrls.chunked(2)) {
                    // Back off while user is actively scrolling or flinging to keep 60/120fps UI rendering smooth
                    while (listState.isScrollInProgress) {
                        delay(350)
                    }
                    batch.map { url ->
                        async(prefetchDispatcher) {
                            runCatching {
                                val request = ImageRequest.Builder(platformContext)
                                    .data(url)
                                    .build()
                                imageLoader.enqueue(request)
                            }
                        }
                    }.awaitAll()
                    delay(80)
                }
            }
        }
    }

    if (onLoadMore != null && state is UiState.Success) {
        val loadMore by rememberUpdatedState(onLoadMore)
        // Re-checked on every layout change, rather than on the rising edge of
        // "the tail is in view". A page that appends only a shelf or two leaves
        // the list still near its end, so an edge-triggered effect would never
        // fire a second time: the feed dead-ended at the bottom with no
        // skeleton and no request in flight to explain it. Restarting on
        // [loadingMore] re-checks the moment a page settles, so the next one is
        // asked for while the tail is still on screen to show it loading.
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

/**
 * Recents mirrors the artist page's top-tracks pager. Any other lead shelf keeps
 * Apple's full-bleed treatment, while the remaining shelves use square cards.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexedShelves(
    shelves: List<HomeShelf>,
    onItemClick: (ShelfItem, String) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
    currentSong: Song?,
    isPlaying: Boolean,
    firstIsHero: Boolean = true,
    recentsViewType: LibraryViewType,
    onRecentsViewTypeToggle: () -> Unit,
    trackColumnWidth: Dp,
    heroCardWidth: Dp,
) {
    shelves.forEachIndexed { index, shelf ->
        val contentType = if (index == 0 && shelf.title.equals(RECENTS_TITLE, ignoreCase = true)) {
            "recent_shelf"
        } else if (index == 0 && firstIsHero) {
            "hero_shelf"
        } else {
            "standard_shelf"
        }
        item(key = shelf.title + index, contentType = contentType) {
            val openItem: (ShelfItem) -> Unit = remember(shelf.title, onItemClick) {
                { item -> onItemClick(item, shelf.title) }
            }
            if (index == 0 && shelf.title.equals(RECENTS_TITLE, ignoreCase = true)) {
                RecentShelf(
                    shelf = shelf,
                    onItemClick = openItem,
                    onItemLongPress = onItemLongPress,
                    currentSong = currentSong,
                    isPlaying = isPlaying,
                    viewType = recentsViewType,
                    onViewTypeToggle = onRecentsViewTypeToggle,
                    columnWidth = trackColumnWidth,
                    heroCardWidth = heroCardWidth,
                )
            } else if (index == 0 && firstIsHero) {
                HeroShelf(
                    shelf = shelf,
                    onItemClick = openItem,
                    onItemLongPress = onItemLongPress,
                    currentSong = currentSong,
                    isPlaying = isPlaying,
                    cardWidth = heroCardWidth,
                )
            } else {
                Shelf(
                    shelf = shelf,
                    onItemClick = openItem,
                    onItemLongPress = onItemLongPress,
                    currentSong = currentSong,
                    isPlaying = isPlaying,
                )
            }
        }
    }
}

/** The same four-rows-per-page treatment used by an artist's Top songs. */
@Composable
private fun RecentShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
    currentSong: Song?,
    isPlaying: Boolean,
    viewType: LibraryViewType,
    onViewTypeToggle: () -> Unit,
    columnWidth: Dp,
    heroCardWidth: Dp,
) {
    Column(Modifier.padding(bottom = 26.dp)) {
        RecentSectionHeader(
            title = shelf.title,
            subtitle = shelf.subtitle,
            viewType = viewType,
            onViewTypeToggle = onViewTypeToggle,
        )
        if (viewType == LibraryViewType.LIST) {
            val columns = remember(shelf.items) { shelf.items.chunked(RECENT_TRACKS_PER_COLUMN) }
            ShelfRow(
                contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(
                    items = columns,
                    key = { chunk -> chunk.firstOrNull()?.let { it.videoId ?: it.browseId ?: it.title } ?: chunk.hashCode() },
                    contentType = { "recent_track_column" },
                ) { column ->
                    Column(Modifier.width(columnWidth)) {
                        column.forEach { item ->
                            val isCurrent = item.matchesCurrentlyPlaying(currentSong)
                            RecentTrackRow(
                                item = item,
                                onClick = { onItemClick(item) },
                                onLongPress = onItemLongPress?.let { { it(item) } },
                                isCurrent = isCurrent,
                                isPlaying = isCurrent && isPlaying,
                            )
                        }
                    }
                }
            }
        } else {
            ShelfRow(
                contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(
                    items = shelf.items,
                    key = { it.videoId ?: it.browseId ?: (it.title + "_" + it.thumbnailUrl) },
                    contentType = { "recent_hero_card" },
                ) { item ->
                    val isCurrent = item.matchesCurrentlyPlaying(currentSong)
                    HeroCard(
                        item = item,
                        onClick = { onItemClick(item) },
                        onLongPress = onItemLongPress?.let { { it(item) } },
                        modifier = Modifier.width(heroCardWidth),
                        isCurrent = isCurrent,
                        isPlaying = isCurrent && isPlaying,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentSectionHeader(
    title: String,
    subtitle: String,
    viewType: LibraryViewType,
    onViewTypeToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .padding(horizontal = PAGE_GUTTER, vertical = 10.dp)
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(onClick = onViewTypeToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (viewType == LibraryViewType.LIST) {
                    VibeMusicIcons.GridView
                } else {
                    VibeMusicIcons.ListView
                },
                contentDescription = stringResource(
                    if (viewType == LibraryViewType.LIST) {
                        Res.string.switch_to_grid_view
                    } else {
                        Res.string.switch_to_list_view
                    },
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun RecentTrackRow(
    item: ShelfItem,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?,
    isCurrent: Boolean,
    isPlaying: Boolean,
) {
    CompactTrackRow(
        title = item.title,
        subtitle = item.subtitle,
        thumbnailUrl = item.thumbnailUrl,
        onClick = onClick,
        onLongPress = onLongPress,
        isCurrent = isCurrent,
        isPlaying = isPlaying,
    )
}

/**
 * One row of Recents' four-to-a-column pager. Public so the desktop artist page
 * can list its top songs the same way.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CompactTrackRow(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .contextClick(onLongPress)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp)) {
            AsyncImage(
                model = com.music.vibe.ui.components.rememberSizedArtworkRequest(thumbnailUrl, ROW_ART_PX),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .thumbnailBorder(RoundedCornerShape(7.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            if (isCurrent && isPlaying) SearchPlayingBars(Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) PlayingAccent else MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onLongPress != null) {
            RowMoreButton(onClick = onLongPress)
        }
    }
}

/**
 * Listen now's large heading, with the glowing neon waveform mark stacked above it.
 *
 * Only the home tab carries it — the top bar no longer shows the logo, so this
 * is where the app's mark lives. Its height is taken from the heading's own
 * font size rather than a fixed dp, so the two keep their proportion under the
 * system font scale.
 */
@Composable
private fun HomeTitle(title: String, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.displayLarge
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val markHeight = with(LocalDensity.current) { (style.fontSize * 1.15f).toDp() }
    val greetingColor = if (isDark) Color(0xFFE0DCE8) else MaterialTheme.colorScheme.onBackground

    Column(modifier = modifier.padding(horizontal = PAGE_GUTTER, vertical = 8.dp)) {
        NeonWaveformMark(
            modifier = Modifier
                .testTag("vibe_home_logo")
                .padding(bottom = 12.dp)
                .size(width = markHeight * 1.36f, height = markHeight),
        )
        Text(
            text = title,
            style = style.copy(fontWeight = FontWeight.W800),
            color = greetingColor,
        )
    }
}

/**
 * Glowing hollow double-walled neon V-waveform emblem rendered natively in Compose Canvas,
 * matching the nested V monogram, top-right curl, flanking pulse waves, and cyan-to-magenta
 * diagonal bloom from the reference visual.
 */
@Composable
private fun NeonWaveformMark(modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cachedDrawModifier = remember(isDark) {
        Modifier.drawWithCache {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) {
                return@drawWithCache onDrawBehind { }
            }

            fun x(sx: Float): Float = w * (0.02f + sx * 0.96f)
            fun y(sy: Float): Float = h * (0.07f + sy * 0.86f)

            val outerWidth = (h * 0.068f).coerceAtLeast(3.0f)
            val innerWidth = (outerWidth * 0.44f).coerceAtLeast(1.25f)

            val layerPaint = Paint()
            val path1Main = Path().apply {
                moveTo(x(0.000f), y(0.514f))
                lineTo(x(0.052f), y(0.514f))
                cubicTo(x(0.088f), y(0.514f), x(0.100f), y(0.315f), x(0.132f), y(0.315f))
                cubicTo(x(0.168f), y(0.315f), x(0.192f), y(0.785f), x(0.228f), y(0.785f))
                cubicTo(x(0.256f), y(0.785f), x(0.264f), y(0.520f), x(0.258f), y(0.410f))
                cubicTo(x(0.252f), y(0.280f), x(0.244f), y(0.140f), x(0.250f), y(0.062f))
                cubicTo(x(0.256f), y(0.004f), x(0.280f), y(-0.002f), x(0.302f), y(-0.002f))
                cubicTo(x(0.328f), y(-0.002f), x(0.346f), y(0.016f), x(0.360f), y(0.068f))
                lineTo(x(0.474f), y(0.635f))
                cubicTo(x(0.486f), y(0.692f), x(0.498f), y(0.692f), x(0.510f), y(0.635f))
                lineTo(x(0.646f), y(0.068f))
                cubicTo(x(0.662f), y(0.010f), x(0.684f), y(-0.002f), x(0.710f), y(-0.002f))
                cubicTo(x(0.738f), y(-0.002f), x(0.758f), y(0.028f), x(0.754f), y(0.082f))
            }

            val topRightCurlCap = Path().apply {
                moveTo(x(0.754f), y(0.064f))
                lineTo(x(0.754f), y(0.098f))
            }

            val topLeftArchClear = Path().apply {
                moveTo(x(0.250f), y(0.110f))
                lineTo(x(0.250f), y(0.062f))
                cubicTo(x(0.256f), y(0.004f), x(0.280f), y(-0.002f), x(0.302f), y(-0.002f))
                cubicTo(x(0.328f), y(-0.002f), x(0.346f), y(0.016f), x(0.360f), y(0.068f))
                lineTo(x(0.375f), y(0.140f))
            }

            val path2Left = Path().apply {
                moveTo(x(0.275f), y(0.072f))
                lineTo(x(0.456f), y(0.922f))
            }

            val crossingClear = Path().apply {
                moveTo(x(0.322f), y(0.310f))
                lineTo(x(0.456f), y(0.922f))
            }

            val path2ApexToSpike = Path().apply {
                moveTo(x(0.456f), y(0.922f))
                cubicTo(x(0.474f), y(1.002f), x(0.510f), y(1.002f), x(0.528f), y(0.922f))
                lineTo(x(0.723f), y(0.236f))
                lineTo(x(0.735f), y(0.236f))
                lineTo(x(0.752f), y(0.430f))
            }

            val path2Right = Path().apply {
                moveTo(x(0.748f), y(0.390f))
                lineTo(x(0.770f), y(0.672f))
                cubicTo(x(0.776f), y(0.728f), x(0.800f), y(0.728f), x(0.812f), y(0.672f))
                lineTo(x(0.850f), y(0.415f))
                cubicTo(x(0.862f), y(0.358f), x(0.896f), y(0.358f), x(0.908f), y(0.415f))
                cubicTo(x(0.922f), y(0.478f), x(0.934f), y(0.514f), x(0.964f), y(0.514f))
                lineTo(x(1.000f), y(0.514f))
            }

            val glowGradient = Brush.linearGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFF56F2FF),
                    0.48f to Color(0xFFAD87FF),
                    1.00f to Color(0xFFFF74E6),
                ),
                start = Offset(w * 0.16f, h * 0.92f),
                end = Offset(w * 0.86f, h * 0.10f),
            )

            val wallGradient = Brush.linearGradient(
                colorStops = if (isDark) {
                    arrayOf(
                        0.00f to Color(0xFFCFFEFF),
                        0.46f to Color(0xFFEEE8FF),
                        1.00f to Color(0xFFFFDEFC),
                    )
                } else {
                    arrayOf(
                        0.00f to Color(0xFF00A8C8),
                        0.46f to Color(0xFF7B4DFF),
                        1.00f to Color(0xFFD6258F),
                    )
                },
                start = Offset(w * 0.16f, h * 0.92f),
                end = Offset(w * 0.86f, h * 0.10f),
            )

            val glowOuterAlpha = if (isDark) 0.22f else 0.14f
            val glowInnerAlpha = if (isDark) 0.44f else 0.26f
            val glowOuterRound = Stroke(width = outerWidth * 3.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val glowOuterSquare = Stroke(width = outerWidth * 3.1f, cap = StrokeCap.Square, join = StrokeJoin.Round)
            val glowOuterBevel = Stroke(width = outerWidth * 3.1f, cap = StrokeCap.Butt, join = StrokeJoin.Bevel)
            val glowInnerRound = Stroke(width = outerWidth * 1.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val glowInnerSquare = Stroke(width = outerWidth * 1.85f, cap = StrokeCap.Square, join = StrokeJoin.Round)
            val glowInnerBevel = Stroke(width = outerWidth * 1.85f, cap = StrokeCap.Butt, join = StrokeJoin.Bevel)

            val outerRound = Stroke(width = outerWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val outerButt = Stroke(width = outerWidth, cap = StrokeCap.Butt, join = StrokeJoin.Round)
            val outerSquare = Stroke(width = outerWidth, cap = StrokeCap.Square, join = StrokeJoin.Round)
            val outerSpike = Stroke(width = outerWidth, cap = StrokeCap.Butt, join = StrokeJoin.Bevel)

            val innerRound = Stroke(width = innerWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val innerSquare = Stroke(width = innerWidth, cap = StrokeCap.Square, join = StrokeJoin.Round)
            val innerSpike = Stroke(width = innerWidth, cap = StrokeCap.Butt, join = StrokeJoin.Bevel)
            val crossingClearStroke = Stroke(width = outerWidth * 1.06f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val saveBounds = Rect(Offset.Zero, size)

            onDrawBehind {
                drawPath(path = path1Main, brush = glowGradient, alpha = glowOuterAlpha, style = glowOuterRound)
                drawPath(path = topRightCurlCap, brush = glowGradient, alpha = glowOuterAlpha, style = glowOuterSquare)
                drawPath(path = path2Left, brush = glowGradient, alpha = glowOuterAlpha, style = glowOuterRound)
                drawPath(path = path2ApexToSpike, brush = glowGradient, alpha = glowOuterAlpha, style = glowOuterBevel)
                drawPath(path = path2Right, brush = glowGradient, alpha = glowOuterAlpha, style = glowOuterRound)

                drawPath(path = path1Main, brush = glowGradient, alpha = glowInnerAlpha, style = glowInnerRound)
                drawPath(path = topRightCurlCap, brush = glowGradient, alpha = glowInnerAlpha, style = glowInnerSquare)
                drawPath(path = path2Left, brush = glowGradient, alpha = glowInnerAlpha, style = glowInnerRound)
                drawPath(path = path2ApexToSpike, brush = glowGradient, alpha = glowInnerAlpha, style = glowInnerBevel)
                drawPath(path = path2Right, brush = glowGradient, alpha = glowInnerAlpha, style = glowInnerRound)

                drawContext.canvas.saveLayer(saveBounds, layerPaint)
                try {
                    drawPath(path = path1Main, brush = wallGradient, alpha = 0.97f, style = outerRound)
                    drawPath(path = topRightCurlCap, brush = wallGradient, alpha = 0.97f, style = outerSquare)
                    drawPath(path = path1Main, color = Color.Transparent, blendMode = BlendMode.Clear, style = innerRound)
                    drawPath(path = topRightCurlCap, color = Color.Transparent, blendMode = BlendMode.Clear, style = innerSquare)

                    drawPath(
                        path = crossingClear,
                        color = Color.Transparent,
                        blendMode = BlendMode.Clear,
                        style = crossingClearStroke,
                    )

                    drawPath(path = path2Left, brush = wallGradient, alpha = 0.97f, style = outerButt)
                    drawPath(path = path2ApexToSpike, brush = wallGradient, alpha = 0.97f, style = outerSpike)
                    drawPath(path = path2Right, brush = wallGradient, alpha = 0.97f, style = outerRound)

                    drawPath(path = path2Left, color = Color.Transparent, blendMode = BlendMode.Clear, style = innerRound)
                    drawPath(path = path2ApexToSpike, color = Color.Transparent, blendMode = BlendMode.Clear, style = innerSpike)
                    drawPath(path = path2Right, color = Color.Transparent, blendMode = BlendMode.Clear, style = innerRound)

                    drawPath(path = topLeftArchClear, color = Color.Transparent, blendMode = BlendMode.Clear, style = innerRound)
                } finally {
                    drawContext.canvas.restore()
                }
            }
        }
    }
    Box(modifier = modifier.then(cachedDrawModifier))
}

/**
 * Dynamic top atmospheric neon gradient that amplifies hues from the currently playing
 * track's album art (or lead Home item artwork) into a deep multi-layered glow that
 * dissolves seamlessly into the page background.
 */
@Composable
private fun HomeTopArtworkGradient(
    palette: ArtworkPalette,
    neon: SongNeonColors,
    hasArtwork: Boolean,
    isDark: Boolean,
    scrollFadeProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val bg = MaterialTheme.colorScheme.background
    val baseAccent = if (hasArtwork) {
        palette.accent.neonBoost(minSaturation = 0.66f, targetLightness = if (isDark) 0.44f else 0.58f)
    } else if (isDark) {
        NeonGlassTokens.NeonVioletDeep
    } else {
        MaterialTheme.colorScheme.primary
    }
    val baseWash = if (hasArtwork) {
        palette.wash.neonBoost(minSaturation = 0.56f, targetLightness = if (isDark) 0.30f else 0.72f)
    } else if (isDark) {
        NeonGlassTokens.NeonIndigoDeep
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val secondaryGlow = if (hasArtwork) {
        neon.secondary.copy(alpha = if (isDark) 0.22f else 0.10f)
    } else {
        NeonGlassTokens.NeonMagenta.copy(alpha = if (isDark) 0.22f else 0.08f)
    }

    val topAlpha = if (isDark) 0.74f else 0.28f
    val midAlpha = if (isDark) 0.62f else 0.34f
    val lowAlpha = if (isDark) 0.26f else 0.12f

    val verticalBrush = remember(baseAccent, baseWash, bg, isDark) {
        Brush.verticalGradient(
            0.00f to baseAccent.copy(alpha = topAlpha),
            0.28f to baseWash.copy(alpha = midAlpha),
            0.66f to baseWash.copy(alpha = lowAlpha),
            1.00f to bg.copy(alpha = 0f),
        )
    }
    val primaryRadialBrush = remember(baseAccent, baseWash, isDark) {
        Brush.radialGradient(
            colors = listOf(
                baseAccent.copy(alpha = topAlpha * 0.72f),
                baseWash.copy(alpha = midAlpha * 0.38f),
                Color.Transparent,
            ),
            center = Offset(220f, 120f),
            radius = 980f,
        )
    }
    val secondaryRadialBrush = remember(secondaryGlow) {
        Brush.radialGradient(
            colors = listOf(
                secondaryGlow,
                Color.Transparent,
            ),
            center = Offset(920f, 80f),
            radius = 760f,
        )
    }

    Box(
        modifier = modifier
            .graphicsLayer { alpha = scrollFadeProvider() }
            .background(brush = verticalBrush)
            .background(brush = primaryRadialBrush)
            .background(brush = secondaryRadialBrush),
    )
}

/**
 * Horizontally scrollable glass mood pills (`Relax`, `Workout`, `Energize`, `Feel good`)
 * matching the Sign-In card's frosted iridescent sheen and dynamic song-derived neon borders.
 */
@Composable
private fun HomeMoodChipsRow(
    chips: List<HomeChip>,
    selectedChip: HomeChip?,
    onChipClick: (HomeChip) -> Unit,
    neon: SongNeonColors,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val pillShape = remember { RoundedCornerShape(percent = 50) }
    val baseFill = remember(isDark) {
        if (isDark) {
            Color(0xFF171620).copy(alpha = 0.80f)
        } else {
            Color(0xFFF3F3FA).copy(alpha = 0.88f)
        }
    }
    val contentColor = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface
    val unselectedSheen = neon.sheenBrush(isDark = isDark, intensity = 0.88f)
    val selectedSheen = neon.sheenBrush(isDark = isDark, intensity = 1.48f)
    val unselectedBorder = neon.borderBrush(isDark = isDark, intensity = 0.92f)
    val selectedBorder = neon.borderBrush(isDark = isDark, intensity = 1.55f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PAGE_GUTTER, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            key(chip.title) {
                val selected = selectedChip != null &&
                    selectedChip.title.equals(chip.title, ignoreCase = true)
                val clickHandler = remember(chip, onChipClick) { { onChipClick(chip) } }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(pillShape)
                        .clickable(onClick = clickHandler),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .height(38.dp)
                            .clip(pillShape)
                            .background(baseFill, pillShape)
                            .background(if (selected) selectedSheen else unselectedSheen, pillShape)
                            .border(
                                width = if (selected) 1.5.dp else 0.95.dp,
                                brush = if (selected) selectedBorder else unselectedBorder,
                                shape = pillShape,
                            )
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = chip.title,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            ),
                            color = contentColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shared by the home feed, Explore and Library so headings line up across tabs.
 *
 * [onShowAll] is only ever set on Library, whose rows stop at five cards
 * rather than running the shelf's whole length — see [LibraryGridShelf].
 * Home and Explore never pass it, so their heading is unchanged.
 */
@Composable
internal fun SectionHeader(
    title: String,
    subtitle: String = "",
    onShowAll: (() -> Unit)? = null,
    onNavigate: (() -> Unit)? = null,
) {
    val displayTitle = localizeShelfTitle(title)
    val displaySubtitle = localizeShelfSubtitle(subtitle)
    Row(
        modifier = Modifier
            .padding(horizontal = PAGE_GUTTER, vertical = 10.dp)
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (displaySubtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = displaySubtitle.uppercase(Locale.getDefault()),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.85.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onShowAll != null) {
            Text(
                text = stringResource(Res.string.show_all),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(onClick = onShowAll)
                    .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            )
        } else if (onNavigate != null) {
            Icon(
                imageVector = VibeMusicIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(24.dp)
                    .clickable(onClick = onNavigate),
            )
        }
    }
}
@Composable
internal fun localizeShelfTitle(title: String): String {
    val trimmed = title.trim()
    return when {
        trimmed.equals("Recents", ignoreCase = true) ||
            trimmed.equals("Recently played", ignoreCase = true) ||
            trimmed.equals("Gần đây", ignoreCase = true) ||
            trimmed.equals("最近", ignoreCase = true) ->
            stringResource(Res.string.shelf_recents)
        trimmed.equals("Playlists", ignoreCase = true) ||
            trimmed.equals("Danh sách phát", ignoreCase = true) ||
            trimmed.equals("再生リスト", ignoreCase = true) ->
            stringResource(Res.string.playlists)
        trimmed.equals("Albums", ignoreCase = true) ||
            trimmed.equals("Album", ignoreCase = true) ||
            trimmed.equals("アルバム", ignoreCase = true) ->
            stringResource(Res.string.albums)
        trimmed.equals("Artists", ignoreCase = true) ||
            trimmed.equals("Nghệ sĩ", ignoreCase = true) ||
            trimmed.equals("アーティスト", ignoreCase = true) ->
            stringResource(Res.string.artists)
        trimmed.equals("Subscriptions", ignoreCase = true) ||
            trimmed.equals("Đã đăng ký", ignoreCase = true) ||
            trimmed.equals("登録チャンネル", ignoreCase = true) ->
            stringResource(Res.string.subscriptions)
        trimmed.equals("Trending community playlists", ignoreCase = true) ||
            trimmed.equals("Danh sách phát cộng đồng thịnh hành", ignoreCase = true) ||
            trimmed.equals("Danh sách phát thịnh hành trong cộng đồng người dùng", ignoreCase = true) ||
            trimmed.equals("急上昇のコミュニティ再生リスト", ignoreCase = true) ->
            stringResource(Res.string.shelf_trending_community_playlists)
        trimmed.equals("Featured playlists for you", ignoreCase = true) ||
            trimmed.equals("Danh sách phát đề xuất cho bạn", ignoreCase = true) ||
            trimmed.equals("Danh sách phát nổi bật dành cho bạn", ignoreCase = true) ||
            trimmed.equals("おすすめの再生リスト", ignoreCase = true) ->
            stringResource(Res.string.shelf_featured_playlists_for_you)
        trimmed.equals("Quick picks", ignoreCase = true) ||
            trimmed.equals("Lựa chọn nhanh", ignoreCase = true) ||
            trimmed.equals("Chọn nhanh đài phát", ignoreCase = true) ||
            trimmed.equals("クイック ミックス", ignoreCase = true) ->
            stringResource(Res.string.shelf_quick_picks)
        trimmed.equals("Listen again", ignoreCase = true) ||
            trimmed.equals("Nghe lại", ignoreCase = true) ||
            trimmed.equals("もう一度聴く", ignoreCase = true) ->
            stringResource(Res.string.shelf_listen_again)
        trimmed.equals("Mixed for you", ignoreCase = true) ||
            trimmed.equals("Dành riêng cho bạn", ignoreCase = true) ||
            trimmed.equals("ミックス", ignoreCase = true) ->
            stringResource(Res.string.shelf_mixed_for_you)
        trimmed.startsWith("Similar to", ignoreCase = true) -> {
            val rest = trimmed.substring(10).trim()
            stringResource(Res.string.shelf_similar_to, rest)
        }
        trimmed.startsWith("Tương tự như", ignoreCase = true) -> {
            val rest = trimmed.substring(12).trim()
            stringResource(Res.string.shelf_similar_to, rest)
        }
        trimmed.equals("Forgotten favorites", ignoreCase = true) ||
            trimmed.equals("Giai điệu quen thuộc", ignoreCase = true) ||
            trimmed.equals("よく聴いたお気に入りの曲", ignoreCase = true) ->
            stringResource(Res.string.shelf_forgotten_favorites)
        trimmed.equals("Recommended music videos", ignoreCase = true) ||
            trimmed.equals("Video âm nhạc đề xuất", ignoreCase = true) ||
            trimmed.equals("おすすめのミュージック ビデオ", ignoreCase = true) ->
            stringResource(Res.string.shelf_recommended_music_videos)
        trimmed.equals("From your library", ignoreCase = true) ||
            trimmed.equals("Từ thư viện của bạn", ignoreCase = true) ||
            trimmed.equals("ライブラリから", ignoreCase = true) ->
            stringResource(Res.string.shelf_from_your_library)
        trimmed.equals("Charts", ignoreCase = true) ||
            trimmed.equals("Bảng xếp hạng", ignoreCase = true) ||
            trimmed.equals("チャート", ignoreCase = true) ->
            stringResource(Res.string.shelf_charts)
        trimmed.equals("New releases", ignoreCase = true) ||
            trimmed.equals("Bản phát hành mới", ignoreCase = true) ||
            trimmed.equals("最新リリース", ignoreCase = true) ->
            stringResource(Res.string.shelf_new_releases)
        trimmed.equals("Top music videos", ignoreCase = true) ||
            trimmed.equals("Video âm nhạc hàng đầu", ignoreCase = true) ||
            trimmed.equals("人気のミュージック ビデオ", ignoreCase = true) ->
            stringResource(Res.string.shelf_top_music_videos)
        trimmed.equals("For you", ignoreCase = true) ||
            trimmed.equals("Dành cho bạn", ignoreCase = true) ||
            trimmed.equals("あなたへのおすすめ", ignoreCase = true) ->
            stringResource(Res.string.shelf_for_you)
        trimmed.equals("Hits today", ignoreCase = true) ||
            trimmed.equals("Today's Hits", ignoreCase = true) ||
            trimmed.equals("Bản hit hôm nay", ignoreCase = true) ||
            trimmed.equals("今日のヒット曲", ignoreCase = true) ->
            stringResource(Res.string.shelf_hits_today)
        trimmed.equals("Artists on the rise", ignoreCase = true) ||
            trimmed.equals("Nghệ sĩ đang lên", ignoreCase = true) ->
            stringResource(Res.string.shelf_artists_on_the_rise)
        trimmed.equals("Concerts", ignoreCase = true) ||
            trimmed.equals("Buổi hòa nhạc", ignoreCase = true) ||
            trimmed.equals("コンサート", ignoreCase = true) ->
            stringResource(Res.string.shelf_concerts)
        trimmed.startsWith("Shorts", ignoreCase = true) ||
            trimmed.equals("Shorts nổi bật", ignoreCase = true) ||
            trimmed.equals("ショート", ignoreCase = true) ->
            stringResource(Res.string.shelf_shorts)
        trimmed.equals("Trending", ignoreCase = true) ||
            trimmed.equals("Thịnh hành", ignoreCase = true) ||
            trimmed.equals("急上昇", ignoreCase = true) ->
            stringResource(Res.string.shelf_trending)
        else -> title
    }
}
@Composable
internal fun localizeShelfSubtitle(subtitle: String): String {
    val trimmed = subtitle.trim()
    return when {
        trimmed.equals("TOP TUNES RIGHT NOW", ignoreCase = true) ||
            trimmed.equals("Top tunes right now", ignoreCase = true) ||
            trimmed.equals("Giai điệu hàng đầu hiện nay", ignoreCase = true) ||
            trimmed.equals("注目の曲", ignoreCase = true) ->
            stringResource(Res.string.shelf_top_tunes_right_now)
        trimmed.equals("From the community", ignoreCase = true) ||
            trimmed.equals("Từ cộng đồng", ignoreCase = true) ||
            trimmed.equals("コミュニティより", ignoreCase = true) ->
            stringResource(Res.string.shelf_from_the_community)
        trimmed.equals("YouTube Charts", ignoreCase = true) ||
            trimmed.equals("Bảng xếp hạng YouTube", ignoreCase = true) ||
            trimmed.equals("YouTube チャート", ignoreCase = true) ->
            stringResource(Res.string.shelf_youtube_charts)
        else -> subtitle
    }
}

@Composable
internal fun localizeCardSubtitle(subtitle: String): String {
    if (subtitle.isBlank()) return subtitle
    val songLabel = stringResource(Res.string.shelf_song_item)
    val singleLabel = stringResource(Res.string.shelf_single)
    val chartLabel = stringResource(Res.string.shelf_chart)
    val playlistLabel = stringResource(Res.string.playlist)
    val viewsFormat = stringResource(Res.string.card_views_format, "___CNT___")
    val playsFormat = stringResource(Res.string.card_plays_format, "___CNT___")
    val songsFormat = stringResource(Res.string.card_songs_format, "___CNT___")

    return remember(subtitle, songLabel, singleLabel, chartLabel, playlistLabel, viewsFormat, playsFormat, songsFormat) {
        val delimiter = " • "
        val parts = subtitle.split(delimiter)
        val localizedParts = parts.map { part ->
            val trimmed = part.trim()
            val lower = trimmed.lowercase(Locale.ROOT)
            when {
                trimmed.equals("Song", ignoreCase = true) || trimmed.equals("Titre", ignoreCase = true) ||
                    trimmed.equals("Bài hát", ignoreCase = true) || trimmed.equals("曲", ignoreCase = true) -> songLabel
                trimmed.equals("Single", ignoreCase = true) || trimmed.equals("Đĩa đơn", ignoreCase = true) ||
                    trimmed.equals("シングル", ignoreCase = true) -> singleLabel
                trimmed.equals("Chart", ignoreCase = true) || trimmed.equals("Bảng xếp hạng", ignoreCase = true) ||
                    trimmed.equals("チャート", ignoreCase = true) -> chartLabel
                trimmed.equals("Playlist", ignoreCase = true) || trimmed.equals("Danh sách phát", ignoreCase = true) ||
                    trimmed.equals("再生リスト", ignoreCase = true) -> playlistLabel
                lower.endsWith(" views") || lower.endsWith(" view") || lower.endsWith(" lượt xem") ||
                    lower.endsWith(" 回視聴") || lower.endsWith("回視聴") -> {
                    val count = trimmed.substringBeforeLast(' ', "").trim()
                    if (count.any { it.isDigit() }) viewsFormat.replace("___CNT___", count) else part
                }
                lower.endsWith(" plays") || lower.endsWith(" play") || lower.endsWith(" lượt phát") ||
                    lower.endsWith(" 回再生") || lower.endsWith("回再生") -> {
                    val count = trimmed.substringBeforeLast(' ', "").trim()
                    if (count.any { it.isDigit() }) playsFormat.replace("___CNT___", count) else part
                }
                lower.endsWith(" songs") || lower.endsWith(" song") || lower.endsWith(" bài hát") ||
                    lower.endsWith(" 曲") || lower.endsWith("曲") -> {
                    val count = trimmed.substringBeforeLast(' ', "").trim()
                    if (count.any { it.isDigit() }) songsFormat.replace("___CNT___", count) else part
                }
                else -> part
            }
        }
        localizedParts.joinToString(delimiter)
    }
}

@Composable
private fun HeroShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)? = null,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    cardWidth: Dp,
) {
    Column(Modifier.padding(bottom = 26.dp)) {
        SectionHeader(shelf.title, shelf.subtitle)
        ShelfRow(
            state = rememberLazyListState(),
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(
                items = shelf.items,
                key = { it.videoId ?: it.browseId ?: (it.title + "_" + it.thumbnailUrl) },
                contentType = { "hero_card" },
            ) { item ->
                val isCurrent = item.matchesCurrentlyPlaying(currentSong)
                HeroCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongPress = onItemLongPress?.let { { it(item) } },
                    modifier = Modifier.width(cardWidth),
                    isCurrent = isCurrent,
                    isPlaying = isCurrent && isPlaying,
                )
            }
        }
    }
}

/** Big card: artwork with the caption laid over a scrim, as on Listen Now. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroCard(
    item: ShelfItem,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    val cardShape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .aspectRatio(HERO_CARD_RATIO)
            .clip(cardShape)
            .border(0.75.dp, Color.White.copy(alpha = 0.14f), cardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .contextClick(onLongPress),
    ) {
        AsyncImage(
            model = com.music.vibe.ui.components.rememberSizedArtworkRequest(item.thumbnailUrl, CARD_ART_PX),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // Visual play badge in the top-left corner; card tap/long-press behavior remains unified.
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp)
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.36f))
                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(18.dp),
            )
        }
        if (isCurrent && isPlaying) SearchPlayingBars(Modifier.align(Alignment.Center))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.36f to Color.Black.copy(alpha = 0.44f),
                        1.00f to Color.Black.copy(alpha = 0.88f),
                    ),
                )
                .padding(start = 16.dp, end = 16.dp, top = 44.dp, bottom = 16.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = if (isCurrent) PlayingAccent else Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                val displaySubtitle = localizeCardSubtitle(item.subtitle)
                Text(
                    text = displaySubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.80f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * [leadingCard] rides at the head of the row, ahead of the content — the
 * Library tab's "New playlist" tile, which belongs among the playlists rather
 * than in a bar somewhere above them. [onItemLongPress] opens the album /
 * playlist menu, and is null only where a card points at something with no
 * track list behind it to act on.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Shelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)? = null,
    leadingCard: (@Composable () -> Unit)? = null,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    onHeaderNavigate: (() -> Unit)? = null,
) {
    Column(Modifier.padding(bottom = 26.dp)) {
        SectionHeader(shelf.title, shelf.subtitle, onNavigate = onHeaderNavigate)
        ShelfRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            leadingCard?.let { card -> item(key = "leading", contentType = "leading_card") { card() } }
            items(
                items = shelf.items,
                key = { it.videoId ?: it.browseId ?: (it.title + "_" + it.thumbnailUrl) },
                contentType = { "shelf_card" },
            ) { item ->
                val isCurrent = item.matchesCurrentlyPlaying(currentSong)
                ShelfCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongPress = onItemLongPress?.let { { it(item) } },
                    isCurrent = isCurrent,
                    isPlaying = isCurrent && isPlaying,
                )
            }
        }
    }
}

/**
 * A card that isn't a thing yet — the dashed "New playlist" tile at the head
 * of the Library's playlist row, sized to sit in line with the covers beside
 * it rather than as a button bolted above them.
 */
@Composable
internal fun NewShelfCard(
    icon: ImageVector,
    label: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.width(SHELF_CARD_WIDTH),
    /** A full-colour mark drawn in place of [icon], for a card that stands for a brand. */
    logo: DrawableResource? = null,
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (logo != null) {
                // The mark is a disc with the bars cut out, so tinting it
                // leaves the bars clear: white on dark, black on light.
                Icon(
                    painter = painterResource(logo),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(44.dp),
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A device-folder card: mesh gradient in the folder's colours with its glyph
 * on top. One composable for local music, WebDAV and SMB rather than three
 * copies of the same box.
 */
@Composable
private fun ServiceCard(colors: List<Color>, trackKey: String, icon: ImageVector) {
    val palette = remember { MeshPalette(colors) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        MeshGradientBackground(
            palette = palette,
            trackKey = trackKey,
            continuous = true,
            blurRadius = 24.dp,
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(40.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfCard(
    item: ShelfItem,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier.width(SHELF_CARD_WIDTH),
    /** Set on a Library playlist card that's in [AppSettings.pinnedPlaylists][com.music.vibe.data.settings.AppSettings.pinnedPlaylists]. */
    isPinned: Boolean = false,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    Column(
        modifier = modifier
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .contextClick(onLongPress),
    ) {
        when (item.browseId) {
            "local:downloads" -> {
                val palette = remember { MeshPalette(listOf(Color(0xFF1E3C72), Color(0xFF2A5298))) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    MeshGradientBackground(
                        palette = palette,
                        trackKey = "local:downloads",
                        continuous = true,
                        blurRadius = 24.dp,
                    )
                    Icon(
                        imageVector = VibeMusicIcons.Download,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
            "local:all" -> ServiceCard(
                colors = listOf(Color(0xFF134E5E), Color(0xFF71B280)),
                trackKey = "local:all",
                icon = Icons.Rounded.LibraryMusic,
            )
            "local:cache" -> ServiceCard(
                colors = listOf(Color(0xFF42275A), Color(0xFF734B6D)),
                trackKey = "local:cache",
                icon = Icons.Rounded.Cached,
            )
            "local:webdav" -> ServiceCard(
                colors = listOf(Color(0xFF3A1C71), Color(0xFFD76D77)),
                trackKey = "local:webdav",
                icon = Icons.Rounded.Folder,
            )
            "local:smb" -> ServiceCard(
                colors = listOf(Color(0xFF0F2027), Color(0xFF2C5364)),
                trackKey = "local:smb",
                icon = Icons.Rounded.Storage,
            )
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .thumbnailBorder(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    AsyncImage(
                        model = com.music.vibe.ui.components.rememberSizedArtworkRequest(item.thumbnailUrl, CARD_ART_PX),
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isCurrent && isPlaying) SearchPlayingBars(Modifier.align(Alignment.Center))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isPinned) {
                Icon(
                    imageVector = VibeMusicIcons.Pin,
                    contentDescription = stringResource(Res.string.pinned),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) PlayingAccent else MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        val displaySubtitle = localizeCardSubtitle(item.subtitle)
        Text(
            text = displaySubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
