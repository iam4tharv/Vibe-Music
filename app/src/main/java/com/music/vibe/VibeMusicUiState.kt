package com.music.vibe

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import com.music.vibe.auth.WebSessionMode
import com.music.vibe.data.AppLaunchTracker
import com.music.vibe.data.audiobook.Audiobook
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.UiState
import com.music.vibe.data.model.UserPlaylist
import com.music.vibe.data.sources.SourceConfig
import com.music.vibe.data.stats.Backup
import com.music.vibe.ui.components.BrowseTarget
import com.music.vibe.ui.components.HeldItem
import com.music.vibe.ui.components.LongPressOrigin
import com.music.vibe.ui.replay.ReplayStoryPage
import com.music.vibe.ui.screens.DiscordDialog
import com.music.vibe.ui.screens.SettingsNavigationState
import com.music.vibe.ui.screens.rememberSettingsNavigationState

/**
 * Centralized UI navigation, overlay, dialog, and sheet state for [VibeMusicApp].
 *
 * Extracted out of [VibeMusicApp] to keep composable methods compact enough for ART
 * AOT/JIT compilation while preserving every [rememberSaveable] state across
 * configuration changes.
 */
@Stable
internal class VibeMusicUiState(
    selectedTabState: MutableIntState,
    showSettingsState: MutableState<Boolean>,
    showReplayState: MutableState<Boolean>,
    replayLandingPageState: MutableState<ReplayStoryPage>,
    replayStoryState: MutableState<ReplayStoryPage?>,
    showReplayShareState: MutableState<Boolean>,
    replaySharePageState: MutableState<ReplayStoryPage?>,
    settingsSubScreenState: MutableState<String?>,
    val settingsNav: SettingsNavigationState,
    showAccountScrobblingState: MutableState<Boolean>,
    showSourcesState: MutableState<Boolean>,
    showListenTogetherState: MutableState<Boolean>,
    showEqualizerState: MutableState<Boolean>,
    updateDialogShownState: MutableState<Boolean>,
    showUpdateBannerState: MutableState<Boolean>,
    activeJamInviteCodeState: MutableState<String?>,
    activeJamInviteServerState: MutableState<String?>,
    itunesPodcastIdState: MutableState<String?>,
    podcastSortNewestState: MutableState<Boolean>,
    showContinueListeningState: MutableState<Boolean>,
    showAudiobooksState: MutableState<Boolean>,
    audiobookQueryState: MutableState<String>,
    initialReleasePrompt: AppLaunchTracker.LaunchPromptState?,
) {
    var selectedTab by selectedTabState
    var showNowPlaying by mutableStateOf(false)
    var webSession by mutableStateOf<WebSessionMode?>(null)
    var showSettings by showSettingsState
    var showReplay by showReplayState
    var replayLandingPage by replayLandingPageState
    var replayStory by replayStoryState
    var showReplayShare by showReplayShareState
    var replaySharePage by replaySharePageState
    var settingsSubScreen by settingsSubScreenState
    var showAccountScrobbling by showAccountScrobblingState
    var showSources by showSourcesState
    var showListenTogether by showListenTogetherState
    var showEqualizer by showEqualizerState
    var showSpotifyCanvasAuth by mutableStateOf(false)

    var itunesPodcastId by itunesPodcastIdState
    var podcastSortNewest by podcastSortNewestState
    var showContinueListening by showContinueListeningState
    var continueListeningQuery by mutableStateOf("")
    var showAudiobooks by showAudiobooksState
    var audiobookQuery by audiobookQueryState
    var openAudiobook by mutableStateOf<Audiobook?>(null)
    var episodeMenu by mutableStateOf<Song?>(null)
    var episodeMenuOrigin by mutableStateOf<HeldItem?>(null)

    var editingSource by mutableStateOf<SourceConfig?>(null)
    var confirmJioSaavn by mutableStateOf(false)
    var editingPartyServer by mutableStateOf(false)
    var showHistory by mutableStateOf(false)
    var libraryShowAll by mutableStateOf<HomeShelf?>(null)
    var detailActiveShelf by mutableStateOf<HomeShelf?>(null)
    var librarySortMenuOpen by mutableStateOf(false)
    var showLyricsSources by mutableStateOf(false)
    var showAppLanguage by mutableStateOf(false)
    var showTranslationLanguage by mutableStateOf(false)
    var showAccountSelector by mutableStateOf(false)
    var showListenBrainzLogin by mutableStateOf(false)
    var showLastfmLogin by mutableStateOf(false)
    var showWebDavEditor by mutableStateOf(false)
    var showSmbEditor by mutableStateOf(false)
    var showDownloadManager by mutableStateOf(false)
    var showDiscord by mutableStateOf(false)
    var showSpotify by mutableStateOf(false)
    var showDiscordLogin by mutableStateOf(false)
    var discordDialog by mutableStateOf<DiscordDialog?>(null)

    var songActions by mutableStateOf<Song?>(null)
    var showLyricsOffset by mutableStateOf(false)
    var showBestPartSheet by mutableStateOf(false)
    var requestLyricsShare by mutableStateOf(false)
    var menuFromPlayer by mutableStateOf(false)
    var songMenuOrigin by mutableStateOf<HeldItem?>(null)
    var linksLoading by mutableStateOf(false)

    var playlistTarget by mutableStateOf<Song?>(null)
    var batchPlaylistTarget by mutableStateOf<List<Song>?>(null)
    var selectionTriggerSong by mutableStateOf<Song?>(null)
    var selectionTriggerPage by mutableStateOf(false)
    var creatingPlaylist by mutableStateOf(false)
    var showSpotifyImportDialog by mutableStateOf(false)

    var browseActions by mutableStateOf<BrowseTarget?>(null)
    var browseMenuOrigin by mutableStateOf<HeldItem?>(null)
    var browseRenameInSheet by mutableStateOf(false)
    var reorderTarget by mutableStateOf<UserPlaylist?>(null)
    var reorderEntries by mutableStateOf<UiState<List<Song>>>(UiState.Loading)
    var reorderSaving by mutableStateOf(false)

    var searchFocusRequested by mutableStateOf(false)
    val searchFieldFocus = FocusRequester()
    var songSortMenuOpen by mutableStateOf(false)

    var updateDialogShown by updateDialogShownState
    var showUpdateDialog by mutableStateOf(false)
    var showUpdateBanner by showUpdateBannerState
    var releasePromptState by mutableStateOf(initialReleasePrompt)
    var backupRestoreSummary by mutableStateOf<Backup.Summary?>(null)

    var activeJamInviteCode by activeJamInviteCodeState
    var activeJamInviteServer by activeJamInviteServerState

    val openSongMenu: (Song) -> Unit = { song ->
        menuFromPlayer = false
        songMenuOrigin = LongPressOrigin.consume()
        songActions = song
    }

    val openEpisodeMenu: (Song) -> Unit = { episode ->
        episodeMenuOrigin = LongPressOrigin.consume()
        episodeMenu = episode
    }

    val openBrowseMenu: (BrowseTarget) -> Unit = { target ->
        browseMenuOrigin = LongPressOrigin.consume()
        browseRenameInSheet = false
        browseActions = target
    }

    fun clearOverlaysForNavigation() {
        showSettings = false
        settingsNav.reset()
        showAccountScrobbling = false
        showSources = false
        showListenTogether = false
        showEqualizer = false
        showReplay = false
        settingsSubScreen = null
        showHistory = false
        libraryShowAll = null
        itunesPodcastId = null
        showContinueListening = false
        showAudiobooks = false
        openAudiobook = null
    }
}

@Composable
internal fun rememberVibeMusicUiState(context: Context): VibeMusicUiState {
    val selectedTabState = rememberSaveable { mutableIntStateOf(0) }
    val showSettingsState = rememberSaveable { mutableStateOf(false) }
    val showReplayState = rememberSaveable { mutableStateOf(false) }
    val replayLandingPageState = rememberSaveable { mutableStateOf(ReplayStoryPage.INTRO) }
    val replayStoryState = rememberSaveable { mutableStateOf<ReplayStoryPage?>(null) }
    val showReplayShareState = rememberSaveable { mutableStateOf(false) }
    val replaySharePageState = rememberSaveable { mutableStateOf<ReplayStoryPage?>(null) }
    val settingsSubScreenState = rememberSaveable { mutableStateOf<String?>(null) }
    val settingsNav = rememberSettingsNavigationState()
    val showAccountScrobblingState = rememberSaveable { mutableStateOf(false) }
    val showSourcesState = rememberSaveable { mutableStateOf(false) }
    val showListenTogetherState = rememberSaveable { mutableStateOf(false) }
    val showEqualizerState = rememberSaveable { mutableStateOf(false) }
    val updateDialogShownState = rememberSaveable { mutableStateOf(false) }
    val showUpdateBannerState = rememberSaveable { mutableStateOf(false) }
    val activeJamInviteCodeState = rememberSaveable { mutableStateOf<String?>(null) }
    val activeJamInviteServerState = rememberSaveable { mutableStateOf<String?>(null) }
    val itunesPodcastIdState = rememberSaveable { mutableStateOf<String?>(null) }
    val podcastSortNewestState = rememberSaveable { mutableStateOf(true) }
    val showContinueListeningState = rememberSaveable { mutableStateOf(false) }
    val showAudiobooksState = rememberSaveable { mutableStateOf(false) }
    val audiobookQueryState = rememberSaveable { mutableStateOf("") }
    val initialReleasePrompt = remember {
        AppLaunchTracker.checkLaunchPrompt(
            context = context,
            currentVersionCode = BuildConfig.VERSION_CODE,
            currentVersionName = BuildConfig.VERSION_NAME,
        )
    }
    return remember(settingsNav) {
        VibeMusicUiState(
            selectedTabState = selectedTabState,
            showSettingsState = showSettingsState,
            showReplayState = showReplayState,
            replayLandingPageState = replayLandingPageState,
            replayStoryState = replayStoryState,
            showReplayShareState = showReplayShareState,
            replaySharePageState = replaySharePageState,
            settingsSubScreenState = settingsSubScreenState,
            settingsNav = settingsNav,
            showAccountScrobblingState = showAccountScrobblingState,
            showSourcesState = showSourcesState,
            showListenTogetherState = showListenTogetherState,
            showEqualizerState = showEqualizerState,
            updateDialogShownState = updateDialogShownState,
            showUpdateBannerState = showUpdateBannerState,
            activeJamInviteCodeState = activeJamInviteCodeState,
            activeJamInviteServerState = activeJamInviteServerState,
            itunesPodcastIdState = itunesPodcastIdState,
            podcastSortNewestState = podcastSortNewestState,
            showContinueListeningState = showContinueListeningState,
            showAudiobooksState = showAudiobooksState,
            audiobookQueryState = audiobookQueryState,
            initialReleasePrompt = initialReleasePrompt,
        )
    }
}
