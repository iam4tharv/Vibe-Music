package com.music.vibe

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.vibe.auth.WebSessionMode
import com.music.vibe.data.AppLaunchTracker
import com.music.vibe.data.YtMusicRepository
import com.music.vibe.data.innertube.InnertubeParser
import com.music.vibe.data.model.Account
import com.music.vibe.data.model.BrowseType
import com.music.vibe.data.model.DetailPage
import com.music.vibe.data.model.EntityType
import com.music.vibe.data.model.HomeChip
import com.music.vibe.data.model.MoodGenre
import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.SearchFilter
import com.music.vibe.data.model.SearchHistoryEntity
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.UiState
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.MediaProgress
import com.music.vibe.data.settings.PodcastLibrary
import com.music.vibe.data.settings.SongSort
import com.music.vibe.data.spotify.LocalPlaylistStore
import com.music.vibe.data.spotify.SPOTIFY_PAGE_PREFIX
import com.music.vibe.data.webdav.WebDavConfig
import com.music.vibe.download.Downloads
import com.music.vibe.download.SavedCollection
import com.music.vibe.playback.PlayerState
import com.music.vibe.playback.QueueShuffle
import com.music.vibe.playback.QueueSource
import com.music.vibe.ui.MainViewModel
import com.music.vibe.ui.SearchSource
import com.music.vibe.ui.components.BrowseTarget
import com.music.vibe.ui.components.backdrop.backdrops.LayerBackdrop
import com.music.vibe.ui.components.backdrop.backdrops.layerBackdrop
import com.music.vibe.ui.components.floatingtabbar.FloatingTabBarScrollConnection
import com.music.vibe.ui.components.isGlassSupported
import com.music.vibe.ui.components.topBarContentPadding
import com.music.vibe.ui.replay.ReplayHeroCard
import com.music.vibe.ui.replay.ReplayScreen
import com.music.vibe.ui.replay.ReplayState
import com.music.vibe.ui.replay.ReplayStoryPage
import com.music.vibe.ui.screens.AccountAndScrobblingScreen
import com.music.vibe.ui.screens.AudiobookScreen
import com.music.vibe.ui.screens.AudiobooksScreen
import com.music.vibe.ui.screens.ContinueListeningScreen
import com.music.vibe.ui.screens.DetailScreen
import com.music.vibe.ui.screens.DiscordScreen
import com.music.vibe.ui.screens.EqualizerScreen
import com.music.vibe.ui.screens.HistoryScreen
import com.music.vibe.ui.screens.HomeScreen
import com.music.vibe.ui.screens.ItunesPodcastScreen
import com.music.vibe.ui.screens.LibraryGridPage
import com.music.vibe.ui.screens.LibraryReplayEntry
import com.music.vibe.ui.screens.LibraryScreen
import com.music.vibe.ui.screens.ListenTogetherScreen
import com.music.vibe.ui.screens.LocalMusicScreen
import com.music.vibe.ui.screens.PodcastsScreen
import com.music.vibe.ui.screens.SearchScreen
import com.music.vibe.ui.screens.SegmentedControl
import com.music.vibe.ui.screens.SettingsScreen
import com.music.vibe.ui.screens.SourcesScreen
import com.music.vibe.ui.screens.SpotifyLibraryScreen
import com.music.vibe.ui.screens.libraryDeviceItems
import com.music.vibe.ui.screens.libraryLinks
import com.music.vibe.ui.screens.rememberHomeGreeting
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VibeMusicMainContent(
    context: Context,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    windowWidth: Dp,
    uiState: VibeMusicUiState,
    scrollState: VibeMusicScrollAndChromeState,
    playback: VibeMusicPlaybackController,
    downloadActions: VibeMusicDownloadActions,
    player: PlayerState,
    detailStack: List<DetailPage>,
    detail: DetailPage?,
    signedIn: Boolean,
    account: Account?,
    selectedChannelName: String?,
    selectedMoodGenre: MoodGenre?,
    selectedHomeChip: HomeChip?,
    searchSource: SearchSource,
    songSort: SongSort,
    webdavUrl: String,
    savedCollections: Map<String, SavedCollection>,
    downloadedReleases: List<SavedCollection>,
    localPlaylistItems: List<ShelfItem>,
    downloadIdFor: (String?) -> String?,
    replay: ReplayState,
    setReplayPeriod: (com.music.vibe.data.stats.ReplayPeriod) -> Unit,
    replayCards: List<ReplayHeroCard>,
    hazeState: HazeState,
    appBackdrop: LayerBackdrop,
    glassActive: Boolean,
    glassSamplesBackdrop: Boolean,
    reduceDynamicBlur: Boolean,
    navBarScroll: FloatingTabBarScrollConnection,
    listPadding: PaddingValues,
) {
    val targetState = when {
        uiState.showSpotify && detail == null -> "spotify"
        uiState.showDiscord -> "discord"
        uiState.showHistory -> "history"
        uiState.libraryShowAll != null && detail == null -> "library_show_all"
        uiState.settingsSubScreen != null -> "settings"
        uiState.showAccountScrobbling -> "account_scrobbling"
        uiState.showSources -> "sources"
        uiState.showListenTogether -> "listen_together"
        uiState.showEqualizer -> "equalizer"
        uiState.showSettings -> "settings"
        uiState.showReplay -> "replay"
        uiState.openAudiobook != null -> "audiobook"
        uiState.showAudiobooks && detail == null -> "audiobooks"
        uiState.itunesPodcastId != null && detail == null -> "itunespodcast"
        uiState.showContinueListening && detail == null -> "continue_listening"
        detail != null -> detail.browseId
        else -> "$TAB_KEY${uiState.selectedTab}"
    }

    val performanceTranslucent = com.music.vibe.ui.components.shouldUsePerformanceTranslucentSurface()
    val needsGlassBackdrop = (
        uiState.releasePromptState != null ||
            uiState.backupRestoreSummary != null ||
            uiState.showUpdateDialog ||
            uiState.showLyricsSources
        ) && !performanceTranslucent

    AnimatedContent(
        targetState = targetState,
        transitionSpec = {
            val tabSwap = initialState.startsWith(TAB_KEY) && targetState.startsWith(TAB_KEY)
            val libraryTabKey = "$TAB_KEY$TAB_LIBRARY"
            val libraryShowAllSwap = (initialState == "library_show_all" && targetState == libraryTabKey) ||
                (targetState == "library_show_all" && initialState == libraryTabKey)
            if (tabSwap || libraryShowAllSwap) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                fadeIn(tween(180)) togetherWith fadeOut(tween(180))
            }
        },
        modifier = Modifier
            .then(
                if (!performanceTranslucent && (!glassActive || !glassSamplesBackdrop)) {
                    Modifier.hazeSource(hazeState)
                } else {
                    Modifier
                },
            )
            .then(
                if (glassActive || needsGlassBackdrop) {
                    Modifier
                        .then(
                            if (!performanceTranslucent && (glassSamplesBackdrop || needsGlassBackdrop)) {
                                Modifier.layerBackdrop(appBackdrop)
                            } else {
                                Modifier
                            },
                        )
                        .then(if (glassActive) Modifier.nestedScroll(navBarScroll) else Modifier)
                } else {
                    Modifier
                },
            ),
        label = "content",
    ) { key ->
        val live = detailStack.lastOrNull()?.takeIf {
            it.browseId == key && key != "settings" && key != "account_scrobbling" &&
                key != "discord" && key != "replay" && key != "history" &&
                key != "library_show_all" && key != "audiobook" &&
                key != "audiobooks" && key != "itunespodcast" &&
                key != "continue_listening"
        }
        val held = remember(key) { mutableStateOf(live) }
        if (live != null) held.value = live
        val page = held.value
        val pageDetailListState = remember(key) {
            scrollState.detailListStates.getOrPut(key) { LazyListState() }
        }

        when {
            key in UTILITY_PAGE_KEYS -> VibeMusicUtilityAndSettingsPage(
                key = key,
                context = context,
                viewModel = viewModel,
                windowWidth = windowWidth,
                uiState = uiState,
                scrollState = scrollState,
                playback = playback,
                downloadActions = downloadActions,
                player = player,
                signedIn = signedIn,
                account = account,
                selectedChannelName = selectedChannelName,
                replay = replay,
                setReplayPeriod = setReplayPeriod,
                listPadding = listPadding,
            )
            page != null && page.browseId.isDeviceFolder() -> VibeMusicLocalFolderDetailPage(
                page = page,
                context = context,
                viewModel = viewModel,
                scope = scope,
                uiState = uiState,
                playback = playback,
                player = player,
                webdavUrl = webdavUrl,
                savedCollections = savedCollections,
                listPadding = listPadding,
            )
            page != null -> VibeMusicRemoteDetailPage(
                page = page,
                viewModel = viewModel,
                uiState = uiState,
                playback = playback,
                downloadActions = downloadActions,
                player = player,
                pageDetailListState = pageDetailListState,
                signedIn = signedIn,
                songSort = songSort,
                downloadIdFor = downloadIdFor,
                listPadding = listPadding,
            )
            else -> VibeMusicTabPage(
                tabIndex = key.removePrefix(TAB_KEY).toIntOrNull() ?: uiState.selectedTab,
                context = context,
                viewModel = viewModel,
                uiState = uiState,
                scrollState = scrollState,
                playback = playback,
                downloadActions = downloadActions,
                player = player,
                signedIn = signedIn,
                account = account,
                selectedChannelName = selectedChannelName,
                selectedMoodGenre = selectedMoodGenre,
                selectedHomeChip = selectedHomeChip,
                searchSource = searchSource,
                downloadIdFor = downloadIdFor,
                replay = replay,
                replayCards = replayCards,
                downloadedReleases = downloadedReleases,
                localPlaylistItems = localPlaylistItems,
                listPadding = listPadding,
            )
        }
    }
}

private val UTILITY_PAGE_KEYS = setOf(
    "history",
    "library_show_all",
    "replay",
    "spotify",
    "discord",
    "account_scrobbling",
    "sources",
    "listen_together",
    "equalizer",
    "settings",
    "audiobook",
    "audiobooks",
    "itunespodcast",
    "continue_listening",
)

@Composable
private fun VibeMusicUtilityAndSettingsPage(
    key: String,
    context: Context,
    viewModel: MainViewModel,
    windowWidth: Dp,
    uiState: VibeMusicUiState,
    scrollState: VibeMusicScrollAndChromeState,
    playback: VibeMusicPlaybackController,
    downloadActions: VibeMusicDownloadActions,
    player: PlayerState,
    signedIn: Boolean,
    account: Account?,
    selectedChannelName: String?,
    replay: ReplayState,
    setReplayPeriod: (com.music.vibe.data.stats.ReplayPeriod) -> Unit,
    listPadding: PaddingValues,
) {
    when (key) {
        "history" -> {
            val historyState by viewModel.history.collectAsStateWithLifecycle()
            HistoryScreen(
                state = historyState,
                listState = scrollState.historyListState,
                currentSong = player.song,
                isPlaying = player.isPlaying,
                onSongClick = { songs, index ->
                    playback.playFrom(songs, index, QueueSource(scrollState.historyLabel, PlaybackSourceType.HISTORY))
                },
                onSongLongPress = uiState.openSongMenu,
                onSongSwipe = playback.onSongSwipe,
                onRetry = viewModel::loadHistory,
                contentPadding = listPadding,
            )
        }
        "library_show_all" -> {
            uiState.libraryShowAll?.let { shelf ->
                LibraryGridPage(
                    shelf = shelf,
                    gridState = scrollState.libraryShowAllGridState,
                    onItemClick = downloadActions.onLibraryItemClick,
                    onItemLongPress = playback.onBrowseLongPress,
                    onNewPlaylist = if (shelf.title == YtMusicRepository.PLAYLISTS_SHELF) {
                        { uiState.creatingPlaylist = true }
                    } else {
                        null
                    },
                    contentPadding = listPadding,
                )
            }
        }
        "replay" -> ReplayScreen(
            state = replay,
            holder = account?.name.orEmpty(),
            onPeriodChange = setReplayPeriod,
            onOpenStory = { uiState.replayStory = it },
            onPlaySong = { song ->
                playback.playRadio(song, QueueSource(scrollState.replayLabel, PlaybackSourceType.REPLAY))
            },
            onOpenArtist = { id, name ->
                uiState.showReplay = false
                playback.openByName(id, name, null, BrowseType.ARTIST)
            },
            onOpenAlbum = { id, title, artist, art ->
                uiState.showReplay = false
                playback.openByName(id, title, artist, BrowseType.ALBUM, art)
            },
            onShare = {
                uiState.replaySharePage = null
                uiState.showReplayShare = true
            },
            contentPadding = listPadding,
            listState = scrollState.replayListState,
            landingPage = uiState.replayLandingPage,
        )
        "spotify" -> SpotifyLibraryScreen(
            onOpenPlaylist = { playlist ->
                viewModel.openDetail(
                    browseId = SPOTIFY_PAGE_PREFIX + playlist.id,
                    title = playlist.name,
                    subtitle = playlist.owner ?: context.getString(R.string.spotify),
                    thumbnailUrl = playlist.imageUrl,
                    type = BrowseType.PLAYLIST,
                )
            },
            contentPadding = listPadding,
        )
        "discord" -> DiscordScreen(
            song = player.song,
            position = player.position,
            durationMs = player.durationMs,
            onOpenLogin = { uiState.showDiscordLogin = true },
            onOpenDialog = { uiState.discordDialog = it },
            contentPadding = listPadding,
        )
        "account_scrobbling" -> AccountAndScrobblingScreen(
            signedIn = signedIn,
            account = account,
            channelName = selectedChannelName,
            onSignIn = {
                uiState.showAccountScrobbling = false
                uiState.showSettings = false
                uiState.webSession = WebSessionMode.SIGN_IN
            },
            onSwitchChannel = {
                viewModel.loadChannels()
                uiState.showAccountSelector = true
            },
            onSignOut = { viewModel.signOut() },
            onOpenListenBrainzLogin = { uiState.showListenBrainzLogin = true },
            onOpenLastfmLogin = { uiState.showLastfmLogin = true },
            onOpenDiscord = { uiState.showDiscord = true },
            onOpenSpotify = { uiState.showSpotify = true },
            contentPadding = listPadding,
        )
        "sources" -> SourcesScreen(
            contentPadding = listPadding,
            onEditSource = { uiState.editingSource = it },
            onEditWebDav = { uiState.showWebDavEditor = true },
            onEditSmb = { uiState.showSmbEditor = true },
            onConfirmJioSaavn = { uiState.confirmJioSaavn = true },
        )
        "listen_together" -> ListenTogetherScreen(
            signedIn = signedIn,
            inviteCode = uiState.activeJamInviteCode,
            inviteServer = uiState.activeJamInviteServer,
            onInviteHandled = {
                uiState.activeJamInviteCode = null
                uiState.activeJamInviteServer = null
            },
            onSignIn = {
                uiState.showListenTogether = false
                uiState.showSettings = false
                uiState.webSession = WebSessionMode.SIGN_IN
            },
            contentPadding = listPadding,
            onEditServer = { uiState.editingPartyServer = true },
        )
        "equalizer" -> EqualizerScreen(contentPadding = listPadding)
        "settings" -> SettingsScreen(
            windowWidth = windowWidth,
            signedIn = signedIn,
            account = account,
            onSignIn = {
                uiState.showSettings = false
                uiState.webSession = WebSessionMode.SIGN_IN
            },
            onSignOut = { viewModel.signOut() },
            onAccountScrobbling = {
                uiState.settingsSubScreen = "account_scrobbling"
                uiState.showAccountScrobbling = true
            },
            onEqualizer = {
                uiState.settingsSubScreen = "equalizer"
                uiState.showEqualizer = true
            },
            onOpenReplay = {
                uiState.settingsSubScreen = "replay"
                uiState.replayLandingPage = ReplayStoryPage.INTRO
                uiState.showReplay = true
            },
            onLyricsSources = { uiState.showLyricsSources = true },
            onTranslationLanguage = { uiState.showTranslationLanguage = true },
            onSources = {
                uiState.settingsSubScreen = "sources"
                uiState.showSources = true
            },
            onListenTogether = {
                uiState.settingsSubScreen = "listen_together"
                uiState.showListenTogether = true
            },
            onSpotifyCanvasAuth = { uiState.showSpotifyCanvasAuth = true },
            onAppLanguage = { uiState.showAppLanguage = true },
            onOpenUpdateDialog = { uiState.showUpdateDialog = true },
            onShowWhatsNew = {
                uiState.releasePromptState = AppLaunchTracker.LaunchPromptState(
                    type = AppLaunchTracker.LaunchPromptType.UPDATE,
                    versionCode = BuildConfig.VERSION_CODE,
                    versionName = BuildConfig.VERSION_NAME,
                )
            },
            onBackupRestored = { summary ->
                viewModel.syncFromAuthStore()
                uiState.backupRestoreSummary = summary
            },
            contentPadding = listPadding,
            navState = uiState.settingsNav,
        )
        "audiobook" -> {
            val audiobookChapters by viewModel.audiobookChapters.collectAsStateWithLifecycle()
            uiState.openAudiobook?.let { book ->
                val audiobookSong = { c: com.music.vibe.data.audiobook.AudiobookChapter ->
                    Song(
                        videoId = c.audioUrl,
                        title = c.title,
                        artist = book.author.ifBlank { book.title },
                        albumName = book.title,
                        thumbnailUrl = book.coverUrl,
                        durationText = c.seconds?.let { com.music.vibe.ui.screens.formatRuntime(it) },
                    )
                }
                AudiobookScreen(
                    book = book,
                    chapters = audiobookChapters,
                    onPlayChapter = { idx ->
                        val chapters = (audiobookChapters as? UiState.Success)?.data.orEmpty()
                        if (chapters.isNotEmpty()) {
                            val songs = chapters.map(audiobookSong)
                            playback.playWithResume(
                                songs,
                                idx.coerceIn(0, songs.lastIndex),
                                QueueSource(book.title, PlaybackSourceType.PODCASTS),
                            )
                        }
                    },
                    onRetry = { viewModel.openAudiobook(book) },
                    onDownloadChapter = { chapter ->
                        downloadActions.startDownload(listOf(audiobookSong(chapter)), null)
                    },
                    onDownloadBook = { chapters ->
                        downloadActions.startDownload(chapters.map(audiobookSong), null)
                    },
                    contentPadding = listPadding,
                )
            }
        }
        "audiobooks" -> {
            val audiobooks by viewModel.audiobooks.collectAsStateWithLifecycle()
            AudiobooksScreen(
                state = audiobooks,
                query = uiState.audiobookQuery,
                onQueryChange = {
                    uiState.audiobookQuery = it
                    viewModel.loadAudiobooks(it)
                },
                onOpenBook = { book ->
                    uiState.openAudiobook = book
                    viewModel.openAudiobook(book)
                },
                onRetry = { viewModel.loadAudiobooks(uiState.audiobookQuery) },
                contentPadding = listPadding,
            )
        }
        "itunespodcast" -> {
            val itunesShow by viewModel.itunesShow.collectAsStateWithLifecycle()
            val itunesEpisodes by viewModel.itunesEpisodes.collectAsStateWithLifecycle()
            val showId = uiState.itunesPodcastId
            val isLikedShow = showId != null && viewModel.isLikedShow(showId)
            ItunesPodcastScreen(
                show = itunesShow,
                episodes = itunesEpisodes,
                sortNewestFirst = uiState.podcastSortNewest,
                onToggleSort = { uiState.podcastSortNewest = !uiState.podcastSortNewest },
                isLikedShow = isLikedShow,
                onToggleLikeShow = { itunesShow?.let { viewModel.toggleLikedShow(it) } },
                onSmartDownload = {
                    playback.smartDownloadPodcast(
                        anchor = null,
                        openShowId = showId,
                        startDownload = downloadActions.startDownload,
                    )
                },
                onPlay = { sorted, idx ->
                    val song = sorted.getOrNull(idx) ?: return@ItunesPodcastScreen
                    val showTitle = itunesShow?.name ?: song.artist
                    viewModel.recordPodcastPlay(song)
                    playback.playWithResume(
                        sorted,
                        idx,
                        QueueSource(showTitle, PlaybackSourceType.PODCASTS, "itunes:$showId"),
                    )
                },
                onRetry = viewModel::reloadItunesEpisodes,
                onDownload = { song -> downloadActions.startDownload(listOf(song), null) },
                onEpisodeMenu = { song -> uiState.openEpisodeMenu(song) },
                contentPadding = listPadding,
            )
        }
        "continue_listening" -> {
            val continueListeningEpisodes by viewModel.continueListeningEpisodes.collectAsStateWithLifecycle()
            val continueListeningTitle = stringResource(R.string.continue_listening)
            ContinueListeningScreen(
                episodes = continueListeningEpisodes,
                query = uiState.continueListeningQuery,
                onQueryChange = { uiState.continueListeningQuery = it },
                listState = scrollState.continueListeningListState,
                onPlay = { song ->
                    viewModel.recordPodcastPlay(song)
                    playback.playWithResume(
                        listOf(song),
                        0,
                        QueueSource(continueListeningTitle, PlaybackSourceType.PODCASTS),
                    )
                },
                onRemove = { song ->
                    viewModel.removeRecentEpisode(song.videoId)
                },
                onMore = { song ->
                    uiState.openEpisodeMenu(song)
                },
                contentPadding = listPadding,
            )
        }
    }
}

@Composable
private fun VibeMusicLocalFolderDetailPage(
    page: DetailPage,
    context: Context,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    uiState: VibeMusicUiState,
    playback: VibeMusicPlaybackController,
    player: PlayerState,
    webdavUrl: String,
    savedCollections: Map<String, SavedCollection>,
    listPadding: PaddingValues,
) {
    val localState = page.songs
    val localSongs = (localState as? UiState.Success)?.data.orEmpty()
    val downloadCollections = remember(localSongs, savedCollections) {
        if (page.browseId == "local:downloads") {
            Downloads.collectionsAmong(localSongs)
        } else {
            emptyList()
        }
    }
    LocalMusicScreen(
        songs = localSongs,
        collections = downloadCollections,
        isDownloads = page.browseId == "local:downloads",
        currentSong = player.song,
        isPlaying = player.isPlaying,
        onDeleteDownloads = { selected ->
            scope.launch {
                selected.forEach { song -> Downloads.delete(context, song.videoId) }
            }
        },
        onUploadToWebDav = if (WebDavConfig.isConfigured(webdavUrl)) {
            { selected -> playback.uploadToWebDav(selected) }
        } else {
            null
        },
        onBatchAddToQueue = playback.addSongsToQueue,
        onBatchAddToPlaylist = { songs ->
            viewModel.loadPlaylists()
            uiState.batchPlaylistTarget = songs
        },
        selectionTriggerSong = uiState.selectionTriggerSong,
        selectionTriggerPage = uiState.selectionTriggerPage,
        onSelectionTriggerHandled = {
            uiState.selectionTriggerSong = null
            uiState.selectionTriggerPage = false
        },
        onSongClick = { songs, index ->
            playback.playFrom(
                songs,
                index,
                QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId),
            )
        },
        onSongLongPress = uiState.openSongMenu,
        onSongSwipe = playback.onSongSwipe,
        onShuffle = { songs ->
            QueueShuffle.enableForNextQueue()
            playback.playFrom(
                songs,
                songs.indices.random(),
                QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId),
            )
        },
        emptyMessage = (localState as? UiState.Error)?.message,
        onCollectionLongPress = { label, grouped ->
            val downloadId = downloadCollections.firstOrNull {
                it.title == label && it.songs == grouped
            }?.id
            uiState.openBrowseMenu(
                BrowseTarget(
                    browseId = null,
                    title = label,
                    subtitle = grouped.firstOrNull()?.artist.orEmpty()
                        .takeUnless { it == label }
                        .orEmpty(),
                    thumbnailUrl = grouped.firstOrNull()?.thumbnailUrl,
                    songs = grouped,
                    downloadId = downloadId,
                ),
            )
        },
        contentPadding = listPadding,
    )
}

@Composable
private fun VibeMusicRemoteDetailPage(
    page: DetailPage,
    viewModel: MainViewModel,
    uiState: VibeMusicUiState,
    playback: VibeMusicPlaybackController,
    downloadActions: VibeMusicDownloadActions,
    player: PlayerState,
    pageDetailListState: LazyListState,
    signedIn: Boolean,
    songSort: SongSort,
    downloadIdFor: (String?) -> String?,
    listPadding: PaddingValues,
) {
    val releaseLibrary by viewModel.releaseLibrary.collectAsStateWithLifecycle()
    val withAlbum: (Song) -> Song = { song ->
        if (page.type == BrowseType.ALBUM) {
            song.copy(albumName = song.albumName ?: page.title)
        } else {
            song
        }
    }
    val canRemoveFromPage = viewModel.editablePlaylist(page.browseId) != null ||
        LocalPlaylistStore.isLocalPlaylist(page.browseId) ||
        Downloads.recordIdOf(page.browseId) != null ||
        page.browseId == "local:downloads"
    DetailScreen(
        page = page,
        currentSong = player.song,
        isPlaying = player.isPlaying,
        listState = pageDetailListState,
        activeShelf = uiState.detailActiveShelf,
        onActiveShelfChange = { uiState.detailActiveShelf = it },
        onBatchAddToQueue = { songs -> playback.addSongsToQueue(songs.map(withAlbum)) },
        onBatchAddToPlaylist = { songs ->
            viewModel.loadPlaylists()
            uiState.batchPlaylistTarget = songs.map(withAlbum)
        },
        onBatchDownload = { songs ->
            downloadActions.startDownload(songs.map(withAlbum), null)
        },
        onBatchRemove = if (canRemoveFromPage) {
            { songs, indices ->
                viewModel.removeSongsFromPlaylist(page.browseId, songs, indices)
            }
        } else {
            null
        },
        selectionTriggerSong = uiState.selectionTriggerSong,
        selectionTriggerPage = uiState.selectionTriggerPage,
        onSelectionTriggerHandled = {
            uiState.selectionTriggerSong = null
            uiState.selectionTriggerPage = false
        },
        onSongClick = { songs, index ->
            playback.playFrom(
                songs,
                index,
                QueueSource(
                    page.title,
                    if (page.type == BrowseType.PODCAST) PlaybackSourceType.PODCASTS else PlaybackSourceType.BROWSE,
                    page.browseId,
                ),
            )
        },
        onSongLongPress = { uiState.openSongMenu(withAlbum(it)) },
        onSongSwipe = playback.onSongSwipe,
        onShuffle = { songs ->
            QueueShuffle.enableForNextQueue()
            playback.playFrom(
                songs,
                songs.indices.random(),
                QueueSource(
                    page.title,
                    if (page.type == BrowseType.PODCAST) PlaybackSourceType.PODCASTS else PlaybackSourceType.BROWSE,
                    page.browseId,
                ),
            )
        },
        onSectionItemClick = { item ->
            item.browseId?.let { id ->
                viewModel.openDetail(
                    browseId = id,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    type = BrowseType.ALBUM,
                )
            }
        },
        onSectionItemLongPress = playback.onBrowseLongPress,
        onMore = { songs ->
            uiState.browseActions = BrowseTarget(
                browseId = page.browseId,
                title = page.title,
                subtitle = page.subtitle,
                thumbnailUrl = page.thumbnailUrl,
                type = page.type,
                songs = songs.map(withAlbum),
                fromCard = false,
                downloadId = downloadIdFor(page.browseId),
            )
        },
        onArtistClick = { id, name ->
            viewModel.openDetail(id, name, "Artist", null, BrowseType.ARTIST)
        },
        onAddSuggested = { song -> viewModel.addSuggestedSong(page.browseId, song) },
        onToggleLibrary = if (signedIn) {
            { viewModel.toggleLibrary(page.browseId) }
        } else {
            null
        },
        onToggleSubscription = if (signedIn) {
            { viewModel.toggleSubscription(page.browseId) }
        } else {
            null
        },
        releaseLibrary = releaseLibrary,
        onLoadReleaseLibrary = viewModel::loadReleaseLibrary,
        onToggleReleaseLibrary = if (signedIn) {
            viewModel::toggleReleaseLibrary
        } else {
            null
        },
        songSort = songSort,
        contentPadding = listPadding,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VibeMusicTabPage(
    tabIndex: Int,
    context: Context,
    viewModel: MainViewModel,
    uiState: VibeMusicUiState,
    scrollState: VibeMusicScrollAndChromeState,
    playback: VibeMusicPlaybackController,
    downloadActions: VibeMusicDownloadActions,
    player: PlayerState,
    signedIn: Boolean,
    account: Account?,
    selectedChannelName: String?,
    selectedMoodGenre: MoodGenre?,
    selectedHomeChip: HomeChip?,
    searchSource: SearchSource,
    downloadIdFor: (String?) -> String?,
    replay: ReplayState,
    replayCards: List<ReplayHeroCard>,
    downloadedReleases: List<SavedCollection>,
    localPlaylistItems: List<ShelfItem>,
    listPadding: PaddingValues,
) {
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val podcastsEnabled by AppSettings.podcastsEnabled.collectAsStateWithLifecycle()
    val podcastLikedShelf by viewModel.podcastLikedShelf.collectAsStateWithLifecycle()
    val podcastLaterShelf by viewModel.podcastLaterShelf.collectAsStateWithLifecycle()
    when (tabIndex) {
        TAB_HOME -> {
            val homeState by viewModel.home.collectAsStateWithLifecycle()
            val homeLoadingMore by viewModel.homeLoadingMore.collectAsStateWithLifecycle()
            val homeRecentlyPlayedLoading by viewModel.homeRecentlyPlayedLoading.collectAsStateWithLifecycle()
            val homeChips by viewModel.homeChips.collectAsStateWithLifecycle()
            HomeScreen(
                state = homeState,
                listState = scrollState.homeListState,
                currentSong = player.song,
                isPlaying = player.isPlaying,
                title = rememberHomeGreeting(selectedChannelName?.takeIf { it.isNotBlank() } ?: account?.name),
                signedIn = signedIn,
                onSignIn = { uiState.webSession = WebSessionMode.SIGN_IN },
                chips = homeChips,
                selectedChip = selectedHomeChip,
                onChipClick = viewModel::selectHomeChip,
                onItemClick = { item, shelfTitle ->
                    val song = playback.shelfSong(item)
                    val browseId = item.browseId
                    when {
                        song != null -> playback.playRadio(
                            song,
                            QueueSource(shelfTitle, PlaybackSourceType.HOME),
                        )
                        browseId != null -> viewModel.openDetail(
                            browseId = browseId,
                            title = item.title,
                            subtitle = item.subtitle,
                            thumbnailUrl = item.thumbnailUrl,
                        )
                    }
                },
                onItemLongPress = playback.onShelfLongPress,
                onRetry = viewModel::loadHome,
                refreshing = MainViewModel.Feed.HOME in refreshing,
                onRefresh = { viewModel.refresh(MainViewModel.Feed.HOME) },
                pullState = scrollState.homePull,
                contentPadding = listPadding,
                onLoadMore = viewModel::loadMoreHome,
                loadingMore = homeLoadingMore,
                recentlyPlayedLoading = homeRecentlyPlayedLoading && selectedHomeChip == null,
            )
        }
        TAB_PODCASTS -> {
            val podcastsState by viewModel.podcasts.collectAsStateWithLifecycle()
            val podcastSections by viewModel.podcastSections.collectAsStateWithLifecycle()
            val podcastChips by viewModel.podcastChips.collectAsStateWithLifecycle()
            val selectedPodcastChip by viewModel.selectedPodcastChip.collectAsStateWithLifecycle()
            val podcastLoadingMore by viewModel.podcastLoadingMore.collectAsStateWithLifecycle()
            val podcastContinueItems by viewModel.podcastContinueItems.collectAsStateWithLifecycle()
            val podcastLatestEpisodes by viewModel.podcastLatestEpisodes.collectAsStateWithLifecycle()
            val podcastLaterItems by viewModel.podcastLaterItems.collectAsStateWithLifecycle()
            val yourShowsShelf by viewModel.yourShowsShelf.collectAsStateWithLifecycle()
            val podcastQuery by viewModel.podcastQuery.collectAsStateWithLifecycle()
            val podcastSearchResults by viewModel.podcastSearchResults.collectAsStateWithLifecycle()
            val podcastContinueShelf by viewModel.podcastContinueShelf.collectAsStateWithLifecycle()
            val podcastsLabel = stringResource(R.string.podcasts)
            PodcastsScreen(
                state = podcastsState,
                sections = podcastSections,
                chips = podcastChips,
                selectedChip = selectedPodcastChip,
                onChipClick = viewModel::selectPodcastChip,
                continueEpisodes = podcastContinueItems,
                latestEpisodes = podcastLatestEpisodes,
                savedEpisodes = podcastLaterItems,
                yourShows = yourShowsShelf,
                currentSong = player.song,
                isPlaying = player.isPlaying,
                searchQuery = podcastQuery,
                onSearchQueryChange = viewModel::onPodcastQueryChange,
                searchResults = podcastSearchResults,
                continueShelf = podcastContinueShelf,
                likedShelf = podcastLikedShelf,
                laterShelf = podcastLaterShelf,
                listState = scrollState.podcastListState,
                onEpisodeClick = { episodes, index, queueTitle ->
                    val songs = episodes.map { it.song }
                    val picked = songs.getOrNull(index) ?: return@PodcastsScreen
                    viewModel.recordPodcastPlay(picked)
                    val title = queueTitle.ifBlank { podcastsLabel }
                    playback.playWithResume(
                        songs,
                        index,
                        QueueSource(title, PlaybackSourceType.PODCASTS),
                    )
                },
                onToggleSaveEpisode = viewModel::toggleEpisodeLater,
                onEpisodeDownload = { song -> downloadActions.startDownload(listOf(song), null) },
                onEpisodeMenu = { song -> uiState.openEpisodeMenu(song) },
                onShowClick = { item ->
                    val videoId = item.videoId
                    val browseId = item.browseId
                    when {
                        videoId != null -> {
                            val song = Song(
                                videoId = videoId,
                                title = item.title,
                                artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                                albumId = item.browseId,
                                thumbnailUrl = item.thumbnailUrl,
                            )
                            viewModel.recordPodcastPlay(song)
                            if (videoId.startsWith("http://") || videoId.startsWith("https://")) {
                                playback.playWithResume(
                                    listOf(song),
                                    0,
                                    QueueSource(podcastsLabel, PlaybackSourceType.PODCASTS),
                                )
                            } else {
                                playback.playRadio(
                                    song,
                                    QueueSource(podcastsLabel, PlaybackSourceType.PODCASTS),
                                )
                            }
                        }
                        browseId != null && browseId.startsWith("itunes:") -> {
                            val collectionId = browseId.removePrefix("itunes:").takeIf { it.isNotBlank() }
                            if (collectionId != null) {
                                uiState.itunesPodcastId = collectionId
                                viewModel.openItunesPodcast(collectionId)
                            }
                        }
                        browseId != null -> viewModel.openDetail(
                            browseId = browseId,
                            title = item.title,
                            subtitle = item.subtitle,
                            thumbnailUrl = item.thumbnailUrl,
                            type = BrowseType.PODCAST,
                        )
                    }
                },
                onSectionMoreClick = { shelf ->
                    val id = shelf.moreBrowseId ?: return@PodcastsScreen
                    if (id.startsWith("itunes:")) {
                        val collectionId = id.removePrefix("itunes:").takeIf { it.isNotBlank() }
                        if (collectionId != null) {
                            uiState.itunesPodcastId = collectionId
                            viewModel.openItunesPodcast(collectionId)
                        }
                    } else {
                        viewModel.openDetail(
                            browseId = id,
                            title = shelf.title,
                            subtitle = shelf.subtitle,
                            thumbnailUrl = shelf.items.firstOrNull()?.thumbnailUrl,
                            type = BrowseType.PODCAST,
                        )
                    }
                },
                onOwnShelfItemLongPress = { item ->
                    val videoId = item.videoId
                    if (videoId != null) {
                        uiState.openEpisodeMenu(
                            Song(
                                videoId = videoId,
                                title = item.title,
                                artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                                albumId = item.browseId,
                                thumbnailUrl = item.thumbnailUrl,
                            ),
                        )
                    } else {
                        playback.onShelfLongPress(item)
                    }
                },
                onOpenContinueListening = {
                    uiState.continueListeningQuery = ""
                    uiState.showContinueListening = true
                },
                onLoadMore = viewModel::loadMorePodcasts,
                loadingMore = podcastLoadingMore,
                onRetry = viewModel::loadPodcasts,
                refreshing = MainViewModel.Feed.PODCASTS in refreshing,
                onRefresh = { viewModel.refresh(MainViewModel.Feed.PODCASTS) },
                pullState = scrollState.podcastPull,
                contentPadding = listPadding,
            )
        }
        TAB_SEARCH -> {
            val query by viewModel.query.collectAsStateWithLifecycle()
            val filter by viewModel.filter.collectAsStateWithLifecycle()
            val results by viewModel.results.collectAsStateWithLifecycle()
            val searchLoadingMore by viewModel.searchLoadingMore.collectAsStateWithLifecycle()
            val searchScrollReset by viewModel.searchScrollReset.collectAsStateWithLifecycle()
            val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
            val searchSuggestions by viewModel.suggestions.collectAsStateWithLifecycle()
            val typeaheadResults by viewModel.typeaheadResults.collectAsStateWithLifecycle()
            val libraryResults by viewModel.libraryResults.collectAsStateWithLifecycle()
            val availableSearchFilters = remember(podcastsEnabled) {
                if (podcastsEnabled) SearchFilter.entries else SearchFilter.entries.filter { it != SearchFilter.PODCASTS }
            }
            SearchScreen(
                query = query,
                onQueryChange = viewModel::onQueryChange,
                filter = filter,
                availableFilters = availableSearchFilters,
                currentSong = player.song,
                isPlaying = player.isPlaying,
                onFilterChange = viewModel::onFilterChange,
                results = results,
                loadingMore = searchLoadingMore,
                onLoadMore = viewModel::loadMoreSearchResults,
                listState = scrollState.searchListState,
                scrollResetTrigger = searchScrollReset,
                focusRequested = uiState.searchFocusRequested,
                onFocusHandled = { uiState.searchFocusRequested = false },
                onSongClick = { songs, index ->
                    songs.getOrNull(index)?.let { song ->
                        viewModel.recordEntity(
                            SearchHistoryEntity(
                                id = song.videoId,
                                title = song.title,
                                subtitle = song.artist.ifEmpty { "" },
                                artworkUrl = song.thumbnailUrl,
                                entityType = EntityType.TRACK,
                            ),
                        )
                        playback.playRadio(song, QueueSource(scrollState.searchLabel, PlaybackSourceType.SEARCH))
                    }
                },
                onSongLongPress = uiState.openSongMenu,
                onSongSwipe = playback.onSongSwipe,
                onTopResultPlay = { song ->
                    viewModel.recordEntity(
                        SearchHistoryEntity(
                            id = song.videoId,
                            title = song.title,
                            subtitle = song.artist.ifEmpty { "" },
                            artworkUrl = song.thumbnailUrl,
                            entityType = EntityType.TRACK,
                        ),
                    )
                    playback.playRadio(song, QueueSource(scrollState.searchLabel, PlaybackSourceType.SEARCH))
                },
                onTopResultPlaylist = { song ->
                    viewModel.recordEntity(
                        SearchHistoryEntity(
                            id = song.videoId,
                            title = song.title,
                            subtitle = song.artist.ifEmpty { "" },
                            artworkUrl = song.thumbnailUrl,
                            entityType = EntityType.TRACK,
                        ),
                    )
                    viewModel.loadPlaylists()
                    uiState.playlistTarget = song
                },
                onBrowseClick = { item ->
                    if (item.browseId.startsWith("itunes:")) {
                        val collectionId = item.browseId.removePrefix("itunes:").takeIf { it.isNotBlank() }
                        if (collectionId != null) {
                            uiState.itunesPodcastId = collectionId
                            viewModel.openItunesPodcast(collectionId)
                        }
                        return@SearchScreen
                    }
                    viewModel.recordEntity(
                        SearchHistoryEntity(
                            id = item.browseId,
                            title = item.title,
                            subtitle = item.subtitle.ifBlank { "" },
                            artworkUrl = item.thumbnailUrl,
                            entityType = when (item.type) {
                                BrowseType.ALBUM -> EntityType.ALBUM
                                BrowseType.ARTIST -> EntityType.ARTIST
                                BrowseType.PLAYLIST -> EntityType.PLAYLIST
                                else -> EntityType.TRACK
                            },
                        ),
                    )
                    viewModel.openDetail(
                        browseId = item.browseId,
                        title = item.title,
                        subtitle = item.subtitle,
                        thumbnailUrl = item.thumbnailUrl,
                        type = item.type,
                    )
                },
                onBrowseLongPress = { item ->
                    if (item.type != BrowseType.ARTIST && !item.browseId.startsWith("itunes:")) {
                        uiState.openBrowseMenu(
                            BrowseTarget(
                                browseId = item.browseId,
                                title = item.title,
                                subtitle = item.subtitle,
                                thumbnailUrl = item.thumbnailUrl,
                                type = item.type,
                                downloadId = downloadIdFor(item.browseId),
                            ),
                        )
                    }
                },
                history = searchHistory,
                suggestions = searchSuggestions,
                typeaheadResults = typeaheadResults,
                onSubmit = viewModel::submitSearch,
                onSuggestionClick = viewModel::searchFor,
                onHistoryClick = { entity ->
                    when (entity.entityType) {
                        EntityType.TRACK -> {
                            playback.playRadio(
                                Song(
                                    videoId = entity.id,
                                    title = entity.title,
                                    artist = entity.subtitle,
                                    thumbnailUrl = entity.artworkUrl,
                                ),
                                QueueSource(entity.title, PlaybackSourceType.SEARCH),
                            )
                        }
                        EntityType.ALBUM, EntityType.ARTIST, EntityType.PLAYLIST -> {
                            viewModel.openDetail(
                                browseId = entity.id,
                                title = entity.title,
                                subtitle = entity.subtitle,
                                thumbnailUrl = entity.artworkUrl,
                            )
                        }
                    }
                },
                onHistoryRemove = viewModel::removeSearch,
                onHistoryClear = viewModel::clearSearchHistory,
                onTypeaheadLongPress = uiState.openSongMenu,
                contentPadding = listPadding,
                topPadding = topBarContentPadding(),
                showField = false,
                sourceSwitcher = {
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.search_source_youtube),
                            stringResource(R.string.library),
                        ),
                        selectedIndex = searchSource.ordinal,
                        onSelect = { index -> downloadActions.onSearchSourceChange(SearchSource.entries[index]) },
                    )
                },
                searchingLibrary = searchSource == SearchSource.LIBRARY,
                libraryResults = libraryResults,
                onLibrarySongClick = { songs, index ->
                    playback.playFrom(
                        songs,
                        index,
                        QueueSource(
                            context.getString(R.string.local_music),
                            PlaybackSourceType.BROWSE,
                            "local:all",
                        ),
                    )
                },
            )
        }
        else -> {
            val libraryState by viewModel.library.collectAsStateWithLifecycle()
            val smartMixes by viewModel.smartMixes.collectAsStateWithLifecycle()
            LibraryScreen(
                signedIn = signedIn,
                state = libraryState,
                listState = scrollState.libraryListState,
                onShelfItemClick = downloadActions.onLibraryItemClick,
                onShelfItemLongPress = playback.onBrowseLongPress,
                onNewPlaylist = { uiState.creatingPlaylist = true },
                onImportSpotifyPlaylist = { uiState.showSpotifyImportDialog = true },
                onShowAll = { shelf -> uiState.libraryShowAll = shelf },
                replay = {
                    LibraryReplayEntry(
                        cards = replayCards,
                        loading = replay.loading,
                        holder = account?.name.orEmpty(),
                        memberSince = replay.memberSince,
                        onOpenReplay = { page ->
                            uiState.replayLandingPage = page
                            uiState.showReplay = true
                        },
                    )
                },
                onSignIn = { uiState.webSession = WebSessionMode.SIGN_IN },
                onRetry = viewModel::loadLibrary,
                refreshing = MainViewModel.Feed.LIBRARY in refreshing,
                onRefresh = { viewModel.refresh(MainViewModel.Feed.LIBRARY) },
                pullState = scrollState.libraryPull,
                contentPadding = listPadding,
                links = libraryLinks(),
                deviceItems = libraryDeviceItems(downloadedReleases) + localPlaylistItems,
                smartMixes = smartMixes,
                podcastShelves = remember(podcastsEnabled, podcastLikedShelf, podcastLaterShelf) {
                    if (podcastsEnabled) listOfNotNull(podcastLikedShelf, podcastLaterShelf) else emptyList()
                },
            )
        }
    }
}
