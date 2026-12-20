package com.music.vibe

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.music.vibe.data.NerdStats
import com.music.vibe.data.TrackLog
import com.music.vibe.data.YtMusicRepository
import com.music.vibe.data.bestpart.BestParts
import com.music.vibe.data.listentogether.ListenTogether
import com.music.vibe.data.model.Account
import com.music.vibe.data.model.BrowseType
import com.music.vibe.data.model.DetailPage
import com.music.vibe.data.model.LikeStatus
import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.hasPodcastVideo
import com.music.vibe.data.model.isPodcastOrAudiobook
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.spotify.LocalPlaylistStore
import com.music.vibe.data.webdav.WebDavConfig
import com.music.vibe.data.webdav.WebDavUploads
import com.music.vibe.playback.OriginalVersion
import com.music.vibe.playback.PlayerState
import com.music.vibe.playback.QueueCoordinator
import com.music.vibe.playback.QueueShuffle
import com.music.vibe.playback.autoplayEnabledFor
import com.music.vibe.playback.hasYouTubeOriginal
import com.music.vibe.playback.revertToOriginal
import com.music.vibe.playback.setQueueDragActive
import com.music.vibe.playback.toggleAutoplay
import com.music.vibe.playback.toggleShuffle
import com.music.vibe.playback.upgradeQuality
import com.music.vibe.ui.MainViewModel
import com.music.vibe.ui.components.HeldContextMenu
import com.music.vibe.ui.components.SongActionsPresentation
import com.music.vibe.ui.components.SongActionsSheet
import com.music.vibe.ui.player.NowPlayingScreen
import com.music.vibe.ui.replay.ReplayStoryPage
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun VibeMusicNowPlayingContent(
    song: Song,
    context: Context,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    uiState: VibeMusicUiState,
    controller: MediaController?,
    player: PlayerState,
    versionSwitch: VibeMusicVersionSwitchController,
    playback: VibeMusicPlaybackController,
    account: Account?,
    signedIn: Boolean,
    likeStatuses: Map<String, LikeStatus>,
    playPauseBusy: Boolean,
    windowWidth: Dp,
    windowHeight: Dp,
    queueLabel: String,
    dismissPlayer: () -> Unit,
) {
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val lyricsSource by viewModel.lyricsSource.collectAsStateWithLifecycle()
    val lyricsChecked by viewModel.lyricsChecked.collectAsStateWithLifecycle()
    val lyricsProviderStates by viewModel.lyricsProviderStates.collectAsStateWithLifecycle()
    val shuffleEnabled by QueueShuffle.enabled.collectAsStateWithLifecycle()
    val autoplay by AppSettings.autoplay.collectAsStateWithLifecycle()
    val preferMusicOnly by AppSettings.preferMusicOnly.collectAsStateWithLifecycle()
    val podcastVideoEnabled by AppSettings.podcastVideoEnabled.collectAsStateWithLifecycle()
    val partyState by ListenTogether.state.collectAsStateWithLifecycle()
    val autoplayEnabled = autoplayEnabledFor(partyState, autoplay)

    val effectiveSong = versionSwitch.resolveEffectiveSong(
        song = song,
        preferMusicOnly = preferMusicOnly,
        podcastVideoEnabled = podcastVideoEnabled,
    )
    val displayedSong = playback.activeRadioSeed
        ?.takeIf { (videoId, _) -> effectiveSong.radioName == null && videoId == effectiveSong.videoId }
        ?.let { (videoId, name) ->
            effectiveSong.copy(
                radioName = name,
                playbackSource = name,
                playbackSourceType = PlaybackSourceType.SHARED_LINK,
                playbackSourceId = videoId,
            )
        }
        ?: effectiveSong

    val playedBy = partyState
        .takeIf { it.inParty && it.playback.track?.videoId == displayedSong.videoId }
        ?.playback
        ?.let { playbackInfo ->
            playbackInfo.startedByName?.takeIf(String::isNotBlank)
                ?: partyState.members.firstOrNull {
                    it.memberId == playbackInfo.startedBy
                }?.displayName?.takeIf(String::isNotBlank)
        }

    NowPlayingScreen(
        song = displayedSong,
        playedBy = playedBy,
        accountName = account?.name,
        windowWidth = windowWidth,
        windowHeight = windowHeight,
        isPlaying = player.isPlaying,
        isLoading = playPauseBusy,
        position = player.position,
        durationMs = player.durationMs,
        audioVersionSwitching = versionSwitch.switchingAudioVersion,
        qualityUpgraded = player.isQualityUpgraded,
        onPlayPause = { playback.togglePlayPause() },
        onNext = { controller?.seekToNextMediaItem() },
        onPrevious = { controller?.seekToPrevious() },
        onBlockedControl = playback.showHostOnlyNotice,
        onSeekFraction = { fraction ->
            controller?.let { mediaController ->
                val duration = mediaController.duration
                if (duration > 0) {
                    mediaController.seekTo(
                        (fraction * duration).toLong()
                            .coerceIn(0L, (duration - SEEK_END_GUARD_MS).coerceAtLeast(0L)),
                    )
                }
            }
        },
        onSeek = { target ->
            controller?.let { mediaController ->
                val duration = mediaController.duration
                mediaController.seekTo(
                    if (duration > 0) {
                        target.coerceIn(0L, (duration - SEEK_END_GUARD_MS).coerceAtLeast(0L))
                    } else {
                        target.coerceAtLeast(0L)
                    },
                )
            }
        },
        queue = player.queue,
        queueIndex = player.queueIndex,
        hasPrevious = player.hasPrevious,
        hasNext = player.hasNext,
        repeatMode = player.repeatMode,
        shuffleEnabled = shuffleEnabled,
        autoplayEnabled = autoplayEnabled,
        signedIn = signedIn,
        likeStatus = likeStatuses[song.videoId] ?: LikeStatus.INDIFFERENT,
        onToggleLike = { viewModel.toggleLike(song.videoId) },
        onToggleShuffle = { controller?.toggleShuffle() },
        onCycleRepeat = {
            controller?.let {
                val next = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                AppSettings.setRepeatMode(next)
                it.repeatMode = next
            }
        },
        onToggleAutoplay = { controller?.toggleAutoplay() },
        onJumpTo = { index ->
            controller?.let { c -> QueueCoordinator.jumpToQueueItem(c, index, player.queue) }
        },
        onRemoveFromQueue = { controller?.removeMediaItem(it) },
        onMoveInQueue = { from, to -> controller?.moveMediaItem(from, to) },
        onQueueDragActiveChange = { active -> controller?.setQueueDragActive(active) },
        onOpenMenu = {
            if (song.videoId.startsWith("http://") || song.videoId.startsWith("https://")) {
                uiState.openEpisodeMenu(song)
            } else {
                uiState.menuFromPlayer = true
                uiState.songMenuOrigin = null
                uiState.songActions = song
            }
        },
        onOpenAlbum = { id ->
            dismissPlayer()
            viewModel.openDetail(
                id,
                song.albumName ?: song.title,
                song.artist,
                song.thumbnailUrl,
                BrowseType.ALBUM,
            )
        },
        onOpenArtist = { id, name ->
            if (song.isPodcastOrAudiobook && id == null) {
                val sourceId = displayedSong.playbackSourceId
                if (sourceId != null && sourceId.startsWith("itunes:")) {
                    val collectionId = sourceId.removePrefix("itunes:").takeIf { it.isNotBlank() }
                    if (collectionId != null) {
                        dismissPlayer()
                        uiState.itunesPodcastId = collectionId
                        viewModel.openItunesPodcast(collectionId)
                    }
                }
            } else {
                dismissPlayer()
                if (id != null) {
                    viewModel.openDetail(
                        id,
                        name,
                        context.getString(R.string.artist),
                        null,
                        BrowseType.ARTIST,
                    )
                } else {
                    scope.launch {
                        val found = YtMusicRepository.findArtistPageId(name).getOrNull()
                        if (found != null) {
                            viewModel.openDetail(
                                found,
                                name,
                                context.getString(R.string.artist),
                                null,
                                BrowseType.ARTIST,
                            )
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.couldnt_find, name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            }
        },
        onOpenPlaybackSource = openSource@{
            val sourceType = displayedSong.playbackSourceType ?: PlaybackSourceType.QUEUE
            val sourceTitle = displayedSong.playbackSource
                ?: displayedSong.albumName
                ?: queueLabel
            val sourceId = displayedSong.playbackSourceId

            dismissPlayer()
            viewModel.clearDetail()
            uiState.showSettings = false
            uiState.showAccountScrobbling = false
            uiState.showSources = false
            uiState.showListenTogether = false
            uiState.showEqualizer = false
            uiState.showReplay = false
            uiState.settingsSubScreen = null
            uiState.showHistory = false
            uiState.showDiscord = false
            uiState.showSpotify = false
            uiState.libraryShowAll = null
            uiState.itunesPodcastId = null
            uiState.showContinueListening = false
            uiState.showAudiobooks = false
            uiState.openAudiobook = null

            when (sourceType) {
                PlaybackSourceType.BROWSE -> {
                    val id = sourceId ?: return@openSource
                    viewModel.closeMoodGenre()
                    viewModel.openDetail(id, sourceTitle)
                }
                PlaybackSourceType.HOME -> {
                    viewModel.closeMoodGenre()
                    uiState.selectedTab = TAB_HOME
                }
                PlaybackSourceType.SEARCH -> {
                    viewModel.closeMoodGenre()
                    uiState.selectedTab = TAB_SEARCH
                }
                PlaybackSourceType.HISTORY -> uiState.showHistory = true
                PlaybackSourceType.REPLAY -> {
                    uiState.replayLandingPage = ReplayStoryPage.INTRO
                    uiState.showReplay = true
                }
                PlaybackSourceType.PODCASTS, PlaybackSourceType.EXPLORE -> {
                    if (sourceId != null && sourceId.startsWith("itunes:")) {
                        val collectionId = sourceId.removePrefix("itunes:").takeIf { it.isNotBlank() }
                        if (collectionId != null) {
                            uiState.itunesPodcastId = collectionId
                            viewModel.openItunesPodcast(collectionId)
                            return@openSource
                        }
                    }
                    uiState.selectedTab = TAB_PODCASTS
                }
                PlaybackSourceType.SHARED_LINK -> {
                    val id = sourceId ?: return@openSource
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://music.youtube.com/watch?v=$id"),
                        ),
                    )
                }
                PlaybackSourceType.QUEUE -> Unit
            }
        },
        lyrics = lyrics,
        lyricsSource = lyricsSource,
        lyricsProviderStates = lyricsProviderStates,
        onSelectLyricsProvider = viewModel::selectLyricsProvider,
        lyricsUnavailable = lyricsChecked && lyrics.isNullOrEmpty(),
        lyricsOffsetOpen = uiState.showLyricsOffset,
        onDismissLyricsOffset = { uiState.showLyricsOffset = false },
        bestPartSheetOpen = uiState.showBestPartSheet,
        onDismissBestPartSheet = { uiState.showBestPartSheet = false },
        lyricsShareRequested = uiState.requestLyricsShare,
        onConsumeLyricsShareRequest = { uiState.requestLyricsShare = false },
        onListenTogether = {
            dismissPlayer()
            uiState.showSettings = true
            uiState.showListenTogether = true
        },
        onClearQueue = {
            controller?.let { c -> QueueCoordinator.clearUserQueue(c) }
        },
        onSwitchToAudio = if (displayedSong.isVideo && !versionSwitch.switchingAudioVersion) {
            { versionSwitch.switchToAudioFromPlayer(song, displayedSong) }
        } else {
            null
        },
        onSwitchToVideo = if (!displayedSong.isVideo && song.hasPodcastVideo && !partyState.inParty) {
            { versionSwitch.switchPodcastToVideo(song) }
        } else {
            null
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VibeMusicSongActionsHost(
    context: Context,
    clipboard: ClipboardManager,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    hazeState: HazeState,
    uiState: VibeMusicUiState,
    controller: MediaController?,
    player: PlayerState,
    versionSwitch: VibeMusicVersionSwitchController,
    playback: VibeMusicPlaybackController,
    downloadActions: VibeMusicDownloadActions,
    detail: DetailPage?,
    signedIn: Boolean,
    likeStatuses: Map<String, LikeStatus>,
    webdavUrl: String,
    controlsLocked: Boolean,
    dismissPlayer: () -> Unit,
) {
    uiState.songActions?.takeIf { uiState.songMenuOrigin == null }?.let { song ->
        ModalBottomSheet(
            onDismissRequest = { uiState.songActions = null },
            containerColor = Color.Transparent,
            scrimColor = Color.Black.copy(alpha = 0.64f),
            dragHandle = null,
        ) {
            VibeMusicSongActionsMenuBody(
                song = song,
                presentation = SongActionsPresentation.Sheet,
                context = context,
                clipboard = clipboard,
                viewModel = viewModel,
                scope = scope,
                uiState = uiState,
                controller = controller,
                player = player,
                versionSwitch = versionSwitch,
                playback = playback,
                downloadActions = downloadActions,
                detail = detail,
                signedIn = signedIn,
                likeStatuses = likeStatuses,
                webdavUrl = webdavUrl,
                controlsLocked = controlsLocked,
                dismissPlayer = dismissPlayer,
            )
        }
    }

    HeldContextMenu(
        item = uiState.songActions,
        held = uiState.songMenuOrigin,
        hazeState = hazeState,
        onDismiss = { uiState.songActions = null },
        onPreviewClick = { song ->
            song.albumId?.let { id ->
                uiState.songActions = null
                viewModel.openDetail(
                    id,
                    song.albumName ?: song.title,
                    song.artist,
                    song.thumbnailUrl,
                    BrowseType.ALBUM,
                )
            }
        },
    ) { song ->
        VibeMusicSongActionsMenuBody(
            song = song,
            presentation = SongActionsPresentation.Menu,
            context = context,
            clipboard = clipboard,
            viewModel = viewModel,
            scope = scope,
            uiState = uiState,
            controller = controller,
            player = player,
            versionSwitch = versionSwitch,
            playback = playback,
            downloadActions = downloadActions,
            detail = detail,
            signedIn = signedIn,
            likeStatuses = likeStatuses,
            webdavUrl = webdavUrl,
            controlsLocked = controlsLocked,
            dismissPlayer = dismissPlayer,
        )
    }

    LaunchedEffect(uiState.songActions == null) {
        if (uiState.songActions == null) uiState.songMenuOrigin = null
    }
}

@Composable
private fun VibeMusicSongActionsMenuBody(
    song: Song,
    presentation: SongActionsPresentation,
    context: Context,
    clipboard: ClipboardManager,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    uiState: VibeMusicUiState,
    controller: MediaController?,
    player: PlayerState,
    versionSwitch: VibeMusicVersionSwitchController,
    playback: VibeMusicPlaybackController,
    downloadActions: VibeMusicDownloadActions,
    detail: DetailPage?,
    signedIn: Boolean,
    likeStatuses: Map<String, LikeStatus>,
    webdavUrl: String,
    controlsLocked: Boolean,
    dismissPlayer: () -> Unit,
) {
    val pinnedToOriginal by OriginalVersion.pinned.collectAsStateWithLifecycle()
    val qualityUpgradesInFlight by NerdStats.racingLossless.collectAsStateWithLifecycle()
    val fromPlayer = uiState.menuFromPlayer
    val share: () -> Unit = {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=${song.videoId}")
        }
        context.startActivity(Intent.createChooser(sendIntent, song.title))
        uiState.songActions = null
    }
    val openPage: (String, String, String, BrowseType) -> Unit = { id, title, sub, type ->
        uiState.songActions = null
        dismissPlayer()
        val art = song.thumbnailUrl.takeUnless { type == BrowseType.ARTIST }
        viewModel.openDetail(id, title, sub, art, type)
    }

    val preferMusicOnly by AppSettings.preferMusicOnly.collectAsStateWithLifecycle()
    val podcastVideoEnabled by AppSettings.podcastVideoEnabled.collectAsStateWithLifecycle()
    val menuIsAudioVersion = versionSwitch.isAudioVersionForMenu(
        song = song,
        preferMusicOnly = preferMusicOnly,
        podcastVideoEnabled = podcastVideoEnabled,
    )
    val onToggleVersion: (() -> Unit)? = if (fromPlayer &&
        versionSwitch.hasAlternateVersion &&
        !versionSwitch.switchingAudioVersion &&
        controller?.currentMediaItem?.mediaId == song.videoId
    ) {
        {
            uiState.songActions = null
            versionSwitch.toggleVersionFromMenu(song)
        }
    } else {
        null
    }

    LaunchedEffect(song.videoId) { viewModel.loadSongMenu(song.videoId) }

    val editable = viewModel.editablePlaylist(detail?.browseId)
        ?.takeIf { !fromPlayer && song.setVideoId != null }

    val bestPartSavedTimeText = if (fromPlayer && !song.isPodcastOrAudiobook) {
        val mineVersion by BestParts.mineVersion.collectAsStateWithLifecycle()
        val offset by AppSettings.lyricsOffsetMs.collectAsStateWithLifecycle()
        remember(song.videoId, mineVersion, offset) {
            BestParts.mine(song.videoId)?.let { savedLyricsMs ->
                val audioMs = (savedLyricsMs + offset.toLong()).coerceAtLeast(0L)
                val totalSec = audioMs / 1_000L
                "%d:%02d".format(Locale.ROOT, totalSec / 60L, totalSec % 60L)
            }
        }
    } else {
        null
    }

    val lyricsForShare = if (fromPlayer && !song.isPodcastOrAudiobook) {
        viewModel.lyrics.collectAsStateWithLifecycle().value
    } else {
        null
    }

    SongActionsSheet(
        song = song,
        presentation = presentation,
        signedIn = signedIn,
        likeStatus = likeStatuses[song.videoId] ?: LikeStatus.INDIFFERENT,
        onPlayNext = { playback.playNext(song); uiState.songActions = null },
        onAddToQueue = { playback.addToQueue(song); uiState.songActions = null },
        onStartRadio = if (song.isPodcastOrAudiobook) {
            null
        } else {
            { playback.startRadio(song); uiState.songActions = null }
        },
        onDownload = { downloadActions.downloadSong(song) },
        onUploadToWebDav =
            if (WebDavConfig.isConfigured(webdavUrl) && WebDavUploads.isUploadable(song)) {
                {
                    uiState.songActions = null
                    playback.uploadToWebDav(listOf(song))
                }
            } else {
                null
            },
        onToggleLike = { viewModel.toggleLike(song.videoId) },
        onToggleDislike = if (song.isPodcastOrAudiobook) {
            null
        } else {
            {
                val previousStatus = viewModel.toggleDislike(song.videoId)
                if (
                    previousStatus != null &&
                    shouldSkipAfterDislike(
                        previousStatus = previousStatus,
                        targetVideoId = song.videoId,
                        currentVideoId = player.song?.videoId,
                    )
                ) {
                    controller?.seekToNextMediaItem()
                }
            }
        },
        onAddToPlaylist = {
            uiState.songActions = null
            viewModel.loadPlaylists()
            uiState.playlistTarget = song
        },
        onRemoveFromPlaylist = editable?.let {
            {
                uiState.songActions = null
                viewModel.removeFromPlaylist(it.browseId, song)
            }
        } ?: detail?.browseId?.takeIf { !fromPlayer && LocalPlaylistStore.isLocalPlaylist(it) }?.let { localId ->
            {
                uiState.songActions = null
                viewModel.removeSongsFromPlaylist(localId, listOf(song))
            }
        },
        onSelectTrack = if (!fromPlayer && detail != null && detail.type != BrowseType.ARTIST) {
            {
                uiState.songActions = null
                uiState.selectionTriggerSong = song
            }
        } else {
            null
        },
        onOpenAlbum = { id ->
            openPage(
                id,
                song.albumName ?: song.title,
                song.artist,
                BrowseType.ALBUM,
            )
        },
        onOpenArtist = { id ->
            openPage(id, song.artist, context.getString(R.string.artist), BrowseType.ARTIST)
        },
        resolvingLinks = fromPlayer && uiState.linksLoading,
        showSleepTimer = fromPlayer,
        onRollbackToOriginal = if (fromPlayer &&
            !song.isPodcastOrAudiobook &&
            song.hasYouTubeOriginal() &&
            song.localUri == null &&
            song.videoId !in pinnedToOriginal &&
            !playingYouTubesOwn(song.videoId, controller) &&
            controller?.currentMediaItem?.mediaId == song.videoId
        ) {
            {
                controller.revertToOriginal()
                uiState.songActions = null
            }
        } else {
            null
        },
        onUpgradeQuality = if (fromPlayer &&
            !song.isPodcastOrAudiobook &&
            (song.videoId in pinnedToOriginal || playingYouTubesOwn(song.videoId, controller)) &&
            song.localUri == null &&
            controller?.currentMediaItem?.mediaId == song.videoId
        ) {
            {
                controller.upgradeQuality()
                uiState.songActions = null
            }
        } else {
            null
        },
        upgradeQualityInProgress = fromPlayer && !song.isPodcastOrAudiobook && song.videoId in qualityUpgradesInFlight,
        onToggleAudioVersion = onToggleVersion,
        isAudioVersion = menuIsAudioVersion,
        podcastVideoEnabled = if (fromPlayer && song.hasPodcastVideo) podcastVideoEnabled else null,
        onTogglePodcastVideoEnabled = if (fromPlayer && song.hasPodcastVideo) {
            {
                AppSettings.setPodcastVideoEnabled(!podcastVideoEnabled)
                uiState.songActions = null
            }
        } else {
            null
        },
        onShare = share.takeIf { song.videoId.isNotBlank() },
        onCopyLog = if (fromPlayer) {
            {
                uiState.songActions = null
                scope.launch {
                    val text = TrackLog.forTrack(song, NerdStats.current.value)
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(
                        context,
                        context.resources.getQuantityString(
                            R.plurals.log_copied_line_count,
                            text.lineSequence().count(),
                            text.lineSequence().count(),
                        ),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        } else {
            null
        },
        onPlayFromBestPart = if (!fromPlayer && !controlsLocked && BestParts.isEligibleForBestPart(song)) {
            {
                uiState.songActions = null
                playback.playFromBestPart(song)
            }
        } else {
            null
        },
        onEditBestPart = if (fromPlayer && !song.isPodcastOrAudiobook && !controlsLocked && !BestParts.isLiveTrack(song)) {
            {
                uiState.songActions = null
                uiState.showBestPartSheet = true
            }
        } else {
            null
        },
        bestPartSavedTimeText = bestPartSavedTimeText,
        onLyricsOffset = if (fromPlayer && !song.isPodcastOrAudiobook) {
            {
                uiState.songActions = null
                uiState.showLyricsOffset = true
            }
        } else {
            null
        },
        onShareLyrics = if (fromPlayer && !song.isPodcastOrAudiobook && !lyricsForShare.isNullOrEmpty()) {
            {
                uiState.songActions = null
                uiState.requestLyricsShare = true
            }
        } else {
            null
        },
    )
}
