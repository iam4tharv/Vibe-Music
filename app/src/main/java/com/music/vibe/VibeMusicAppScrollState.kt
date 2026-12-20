package com.music.vibe

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import com.music.vibe.data.model.DetailPage
import com.music.vibe.data.model.MoodGenre
import com.music.vibe.ui.MainViewModel
import com.music.vibe.ui.components.BottomTab
import com.music.vibe.ui.icons.VibeMusicIcons
import com.music.vibe.ui.replay.ReplayStoryPage

@OptIn(ExperimentalMaterial3Api::class)
@Stable
internal class VibeMusicScrollAndChromeState(
    val homeListState: LazyListState,
    val podcastListState: LazyListState,
    val continueListeningListState: LazyListState,
    val exploreGridState: LazyGridState,
    val moodGenreListState: LazyListState,
    val libraryListState: LazyListState,
    val historyListState: LazyListState,
    val libraryShowAllGridState: LazyGridState,
    val searchListState: LazyListState,
    val homePull: PullToRefreshState,
    val podcastPull: PullToRefreshState,
    val explorePull: PullToRefreshState,
    val libraryPull: PullToRefreshState,
    val replayListState: LazyListState,
    val detailListStates: MutableMap<String, LazyListState>,
    val currentFeed: MainViewModel.Feed?,
    val currentPull: PullToRefreshState?,
    val scrolled: Boolean,
    val replayScrolled: Boolean,
    val detailScrolled: Boolean,
    val tabs: List<BottomTab>,
    val visibleTabDefs: List<Pair<Int, BottomTab>>,
    val selectedTabIndex: Int,
    val searchLabel: String,
    val historyLabel: String,
    val replayLabel: String,
    val queueLabel: String,
    val sharedLinkLabel: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberVibeMusicScrollAndChromeState(
    viewModel: MainViewModel,
    selectedTab: Int,
    podcastsEnabled: Boolean,
    selectedMoodGenre: MoodGenre?,
    showSettings: Boolean,
    showAccountScrobbling: Boolean,
    showReplay: Boolean,
    replayLandingPage: ReplayStoryPage,
    detailStack: List<DetailPage>,
    showContinueListening: Boolean = false,
    itunesPodcastId: String? = null,
    showAudiobooks: Boolean = false,
    openAudiobookPresent: Boolean = false,
): VibeMusicScrollAndChromeState {
    val detail = detailStack.lastOrNull()
    val homeListState = rememberLazyListState()
    val podcastListState = rememberLazyListState()
    val continueListeningListState = rememberLazyListState()
    val exploreGridState = rememberLazyGridState()
    val moodGenreListState = rememberLazyListState()
    val libraryListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val libraryShowAllGridState = rememberLazyGridState()
    val searchListState = rememberLazyListState()

    val currentListState = when {
        showContinueListening && detail == null -> continueListeningListState
        selectedTab == TAB_HOME -> homeListState
        selectedTab == TAB_PODCASTS -> podcastListState
        selectedTab == TAB_LIBRARY -> libraryListState
        else -> searchListState
    }

    val homePull = rememberPullToRefreshState()
    val podcastPull = rememberPullToRefreshState()
    val explorePull = rememberPullToRefreshState()
    val libraryPull = rememberPullToRefreshState()

    val currentFeed = when {
        showSettings || showAccountScrobbling || detail != null ||
            showContinueListening || itunesPodcastId != null ||
            showAudiobooks || openAudiobookPresent -> null
        selectedTab == TAB_HOME -> MainViewModel.Feed.HOME
        selectedTab == TAB_PODCASTS -> MainViewModel.Feed.PODCASTS
        selectedTab == TAB_LIBRARY -> MainViewModel.Feed.LIBRARY
        else -> null
    }

    LaunchedEffect(currentFeed) {
        if (currentFeed == MainViewModel.Feed.HOME) viewModel.onHomeShown()
        if (currentFeed == MainViewModel.Feed.PODCASTS) viewModel.ensurePodcastsLoaded()
        if (currentFeed == MainViewModel.Feed.LIBRARY) viewModel.onLibraryShown()
    }

    val currentPull = when (currentFeed) {
        MainViewModel.Feed.HOME -> homePull
        MainViewModel.Feed.PODCASTS -> podcastPull
        MainViewModel.Feed.EXPLORE -> explorePull
        MainViewModel.Feed.LIBRARY -> libraryPull
        null -> null
    }

    val scrolled by remember(currentListState) {
        derivedStateOf {
            val listState = currentListState
            listState != null && (
                listState.firstVisibleItemIndex > 0 ||
                    listState.firstVisibleItemScrollOffset > 24
                )
        }
    }

    val replayListState = remember(showReplay, replayLandingPage) { LazyListState() }
    val replayScrolled by remember(replayListState) {
        derivedStateOf {
            replayListState.firstVisibleItemIndex > 0 ||
                replayListState.firstVisibleItemScrollOffset > 24
        }
    }

    val detailListStates = remember { mutableMapOf<String, LazyListState>() }
    val fallbackDetailListState = remember { LazyListState() }
    val detailListState = detail?.browseId?.let { browseId ->
        detailListStates.getOrPut(browseId) { LazyListState() }
    } ?: fallbackDetailListState

    LaunchedEffect(detailStack.map { it.browseId }) {
        detailListStates.keys.retainAll(detailStack.mapTo(HashSet()) { it.browseId })
    }

    val detailTitleDrop = with(LocalDensity.current) { DETAIL_TITLE_DROP.toPx() }
    val detailScrolled by remember(detailListState, detailTitleDrop) {
        derivedStateOf {
            detailListState.firstVisibleItemIndex > 0 ||
                detailListState.firstVisibleItemScrollOffset > detailTitleDrop
        }
    }

    val homeLabel = stringResource(R.string.home)
    val podcastsLabel = stringResource(R.string.podcasts)
    val libraryLabel = stringResource(R.string.library)
    val searchLabel = stringResource(R.string.search)
    val historyLabel = stringResource(R.string.history)
    val replayLabel = stringResource(R.string.replay)
    val queueLabel = stringResource(R.string.queue)
    val sharedLinkLabel = stringResource(R.string.shared_link)
    val tabDefs = remember(homeLabel, podcastsLabel, libraryLabel, searchLabel) {
        listOf(
            TAB_HOME to BottomTab(homeLabel, VibeMusicIcons.Home),
            TAB_PODCASTS to BottomTab(podcastsLabel, Icons.Rounded.GraphicEq),
            TAB_LIBRARY to BottomTab(libraryLabel, VibeMusicIcons.TabLibrary),
            TAB_SEARCH to BottomTab(searchLabel, VibeMusicIcons.TabSearch),
        )
    }
    val visibleTabDefs = remember(tabDefs, podcastsEnabled) {
        tabDefs.filter { it.first != TAB_PODCASTS || podcastsEnabled }
    }
    val tabs = remember(visibleTabDefs) { visibleTabDefs.map { it.second } }
    val selectedTabIndex = visibleTabDefs.indexOfFirst { it.first == selectedTab }.coerceAtLeast(0)

    return VibeMusicScrollAndChromeState(
        homeListState = homeListState,
        podcastListState = podcastListState,
        continueListeningListState = continueListeningListState,
        exploreGridState = exploreGridState,
        moodGenreListState = moodGenreListState,
        libraryListState = libraryListState,
        historyListState = historyListState,
        libraryShowAllGridState = libraryShowAllGridState,
        searchListState = searchListState,
        homePull = homePull,
        podcastPull = podcastPull,
        explorePull = explorePull,
        libraryPull = libraryPull,
        replayListState = replayListState,
        detailListStates = detailListStates,
        currentFeed = currentFeed,
        currentPull = currentPull,
        scrolled = scrolled,
        replayScrolled = replayScrolled,
        detailScrolled = detailScrolled,
        tabs = tabs,
        visibleTabDefs = visibleTabDefs,
        selectedTabIndex = selectedTabIndex,
        searchLabel = searchLabel,
        historyLabel = historyLabel,
        replayLabel = replayLabel,
        queueLabel = queueLabel,
        sharedLinkLabel = sharedLinkLabel,
    )
}
