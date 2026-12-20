package com.music.vibe

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Upgrade
import com.music.vibe.data.listentogether.ServerConnectionState
import com.music.vibe.ui.performance.applyWindowPerformanceMode
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.music.vibe.auth.DiscordLoginScreen
import com.music.vibe.auth.WebSessionMode
import com.music.vibe.auth.YtMusicLoginScreen
import com.music.vibe.data.AppUpdateChecker
import com.music.vibe.data.LocalMediaRepository
import com.music.vibe.data.listentogether.JamInviteLink
import com.music.vibe.data.listentogether.ListenTogether
import com.music.vibe.data.listentogether.partyQueueIndexOf
import com.music.vibe.data.NerdStats
import com.music.vibe.data.TrackLog
import com.music.vibe.data.innertube.InnertubeParser
import com.music.vibe.data.model.BrowseType
import com.music.vibe.data.model.HomeShelf
import com.music.vibe.data.model.LikeStatus
import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.SearchFilter
import com.music.vibe.data.model.SearchResult
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.hasPodcastVideo
import com.music.vibe.data.model.isPodcastOrAudiobook
import com.music.vibe.data.model.isUnresolvedSpotify
import com.music.vibe.data.model.DetailPage
import com.music.vibe.data.model.MoodGenre
import com.music.vibe.data.model.UiState
import com.music.vibe.data.model.UserPlaylist
import androidx.compose.foundation.layout.BoxScope
import com.music.vibe.auth.GoogleAccountSession
import com.music.vibe.data.model.Account
import com.music.vibe.data.model.EntityType
import com.music.vibe.data.model.SearchHistoryEntity
import com.music.vibe.data.spotify.LocalPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.music.vibe.data.model.durationMillis
import com.music.vibe.data.scrobbling.LastFM
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.LibrarySort
import com.music.vibe.data.settings.PodcastLibrary
import com.music.vibe.data.settings.ThemeMode
import com.music.vibe.ui.components.AccountProfileSelector
import com.music.vibe.ui.components.PodcastEpisodeSheet
import com.music.vibe.ui.components.SpotifyImportAlert
import com.music.vibe.ui.components.SpotifyImportBanner
import com.music.vibe.data.spotify.SpotifyImportManager
import com.music.vibe.data.spotify.SpotifyImportState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.music.vibe.ui.screens.AUDIOBOOKS_BROWSE_ID
import com.music.vibe.ui.screens.AccountAndScrobblingScreen
import com.music.vibe.ui.screens.DiscordDialog
import com.music.vibe.ui.screens.DiscordDialogHost
import com.music.vibe.ui.screens.DiscordScreen
import com.music.vibe.ui.screens.EqualizerScreen
import com.music.vibe.ui.screens.HistoryScreen
import com.music.vibe.ui.screens.LibraryReplayEntry
import com.music.vibe.ui.screens.libraryDeviceItems
import com.music.vibe.ui.screens.SPOTIFY_BROWSE_ID
import com.music.vibe.ui.screens.libraryLinks
import com.music.vibe.ui.screens.CACHE_FOLDER_BROWSE_ID
import com.music.vibe.ui.screens.ListenTogetherScreen
import com.music.vibe.ui.screens.PartyServerEditor
import com.music.vibe.ui.screens.SettingsNavigationState
import com.music.vibe.ui.screens.SettingsScreen
import com.music.vibe.ui.screens.rememberSettingsNavigationState
import com.music.vibe.ui.screens.SourceEditorAlert
import com.music.vibe.ui.screens.SourcesScreen
import com.music.vibe.data.sources.TrackMatcher
import com.music.vibe.ui.screens.SpotifyCanvasAuthScreen
import com.music.vibe.ui.screens.SpotifyLibraryScreen
import com.music.vibe.data.spotify.SPOTIFY_PAGE_PREFIX
import com.music.vibe.playback.AudioCache
import com.music.vibe.playback.LinkRequest
import com.music.vibe.playback.MusicLink
import com.music.vibe.playback.OriginalVersion
import com.music.vibe.playback.PlayerDeepLink
import com.music.vibe.playback.QueueBuilder
import com.music.vibe.playback.QueueCoordinator
import com.music.vibe.playback.QueueCoordinator.asQueueEntry
import com.music.vibe.playback.QueueTimeline
import com.music.vibe.playback.QueueShuffle
import com.music.vibe.playback.QueueSource
import com.music.vibe.data.model.QueueTier
import com.music.vibe.playback.autoplayEnabledFor
import com.music.vibe.playback.autoplaySectionStart
import com.music.vibe.playback.beginRadioQueue
import com.music.vibe.playback.commitRadioQueue
import com.music.vibe.playback.fromAutoplay
import com.music.vibe.playback.hasYouTubeOriginal
import com.music.vibe.playback.loadAutoplayTracks
import com.music.vibe.playback.playSongs
import com.music.vibe.playback.toMediaItem
import com.music.vibe.playback.toSong
import com.music.vibe.playback.toDirectYouTubeMediaItem
import com.music.vibe.playback.toggleAutoplay
import com.music.vibe.playback.toggleShuffle
import com.music.vibe.playback.upgradeQuality
import com.music.vibe.playback.revertToOriginal
import com.music.vibe.playback.swapToVersion
import com.music.vibe.playback.smart.VersionAudioAligner
import com.music.vibe.download.DownloadSession
import com.music.vibe.download.DownloadStore
import com.music.vibe.download.MediaTagger
import com.music.vibe.download.DownloadTarget
import com.music.vibe.download.Downloads
import com.music.vibe.ui.components.BrowseActionsSheet
import com.music.vibe.ui.components.BrowseTarget
import com.music.vibe.ui.components.ConfirmationAlert
import com.music.vibe.ui.components.DownloadManagerSheet
import com.music.vibe.ui.components.PlaylistPickerSheet
import com.music.vibe.ui.components.ReorderPlaylistSheet
import com.music.vibe.ui.components.LongPressOrigin
import com.music.vibe.ui.components.SongActionsPresentation
import com.music.vibe.ui.components.SongActionsSheet
import com.music.vibe.ui.components.HeldContextMenu
import com.music.vibe.ui.components.HeldItem
import androidx.media3.session.MediaController
import com.music.vibe.playback.PlayerState
import com.music.vibe.playback.QualityUpgrade
import com.music.vibe.playback.rememberMediaController
import com.music.vibe.playback.rememberPlayerState
import com.music.vibe.playback.setQueueDragActive
import com.music.vibe.ui.MainViewModel
import com.music.vibe.ui.SearchSource
import com.music.vibe.ui.components.BottomFadeScrim
import com.music.vibe.ui.components.FloatingBarsTapGuard
import com.music.vibe.ui.components.BottomTab
import com.music.vibe.ui.components.FLOATING_BAR_MAX_WIDTH
import com.music.vibe.ui.components.FloatingBottomBar
import com.music.vibe.ui.components.GlassNavBar
import com.music.vibe.ui.components.floatingtabbar.FloatingTabBarScrollConnection
import com.music.vibe.ui.components.floatingtabbar.rememberFloatingTabBarScrollConnection
import com.music.vibe.ui.components.FrostedTopBar
import com.music.vibe.ui.components.LastfmLoginAlert
import com.music.vibe.ui.components.LocalAppBackdrop
import com.music.vibe.ui.components.LocalGlassTiltState
import com.music.vibe.ui.components.LocalLiquidGlassEnabled
import com.music.vibe.ui.components.LocalPerformanceTranslucentSurface
import com.music.vibe.ui.components.isLowRamDevice
import com.music.vibe.ui.components.rememberPowerSaveMode
import com.music.vibe.ui.components.rememberGlassTiltState
import com.music.vibe.ui.components.backdrop.backdrops.LayerBackdrop
import com.music.vibe.ui.components.backdrop.backdrops.layerBackdrop
import com.music.vibe.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.music.vibe.ui.components.isGlassSupported
import com.music.vibe.data.sources.SourceConfig
import com.music.vibe.data.sources.SourceKind
import com.music.vibe.data.sources.SourceRegistry
import com.music.vibe.ui.components.ListenBrainzTokenAlert
import com.music.vibe.ui.components.MiniPlayer
import com.music.vibe.ui.components.QueueActionNotice
import com.music.vibe.ui.components.QueueActionNoticeHost
import com.music.vibe.ui.components.TopBarAccountButton
import com.music.vibe.ui.screens.SegmentedControl
import com.music.vibe.ui.components.SearchField
import com.music.vibe.sharedui.resources.Res as SharedRes
import com.music.vibe.sharedui.resources.search_hint
import com.music.vibe.sharedui.resources.search_library_hint
import com.music.vibe.ui.components.TopBarDownloadButton
import com.music.vibe.ui.components.optimizedHazeEffect
import com.music.vibe.ui.components.topBarContentPadding
import com.music.vibe.ui.components.AppLanguageDialog
import com.music.vibe.ui.components.TranslationLanguageDialog
import com.music.vibe.ui.components.LyricsSourcesDialog
import com.music.vibe.ui.components.ServerEditorHost
import com.music.vibe.ui.components.UpdateAvailableDialog
import com.music.vibe.ui.components.ReleasePromptDialog
import com.music.vibe.ui.components.BackupRestoreSummaryDialog
import com.music.vibe.data.AppLaunchTracker
import com.music.vibe.ui.components.WebDavConflictAlert
import com.music.vibe.ui.components.FieldConfig
import com.music.vibe.ui.icons.VibeMusicIcons
import androidx.media3.common.Player
import com.music.vibe.data.YtMusicRepository
import com.music.vibe.ui.player.NowPlayingScreen
import com.music.vibe.ui.player.PlayerSheetMotion
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import com.music.vibe.ui.components.MiniPlayerPull
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.layout.onSizeChanged
import com.music.vibe.ui.player.LocalPlayerDock
import com.music.vibe.ui.player.PlayerDock
import com.music.vibe.ui.screens.DetailScreen
import com.music.vibe.ui.screens.ExploreScreen
import com.music.vibe.ui.screens.LocalMusicScreen
import com.music.vibe.ui.screens.HomeScreen
import com.music.vibe.ui.screens.rememberHomeGreeting
import com.music.vibe.ui.screens.LibraryGridPage
import com.music.vibe.ui.screens.LibraryScreen
import com.music.vibe.ui.screens.MoodGenrePlaylistsScreen
import com.music.vibe.ui.screens.SearchScreen
import com.music.vibe.data.settings.SongSort
import com.music.vibe.data.stats.ReplayPeriod
import com.music.vibe.ui.replay.ReplayScreen
import com.music.vibe.ui.replay.ReplayState
import com.music.vibe.ui.replay.cards
import com.music.vibe.ui.replay.ReplayShareSheet
import com.music.vibe.ui.replay.ReplayStories
import com.music.vibe.ui.replay.ReplayStoryPage
import com.music.vibe.ui.replay.rememberReplayState
import androidx.compose.ui.graphics.luminance
import com.music.vibe.ui.theme.ArtworkPalette
import com.music.vibe.ui.theme.NeonGlassTokens
import com.music.vibe.ui.theme.VibeMusicTheme
import com.music.vibe.ui.theme.rememberArtworkPalette
import com.music.vibe.data.canvas.AppleArtistArtRepository
import com.music.vibe.data.canvas.keyColors
import com.music.vibe.ui.theme.SystemBarIcons
import com.music.vibe.ui.utils.guardSheetFromContentTouches
import com.music.vibe.ui.utils.rememberIosOverscrollFactory
import com.music.vibe.ui.performance.findBestPerformanceDisplayMode
import com.music.vibe.ui.performance.resolvePerformanceRefreshRate
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.util.Locale

/** A full first screen of a native YouTube Music radio before AutoPlay tops it up. */
/** How much of an artist page's header scrolls away before the top fade begins. */
private const val TOP_FADE_START = 0.55f

/** How much of the header's height the fade takes to reach full strength. */
private const val TOP_FADE_RAMP = 0.3f

private const val INITIAL_RADIO_TRACKS = 24

internal fun shouldSkipAfterDislike(
    previousStatus: LikeStatus,
    targetVideoId: String,
    currentVideoId: String?,
): Boolean = previousStatus != LikeStatus.DISLIKE && targetVideoId == currentVideoId


class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        val appContext = applicationContext
        window.decorView.post {
            com.music.vibe.playback.AlwaysOnMediaNotification.ensureForegroundServiceStarted(appContext)
        }
        DownloadStore.markSafIndexDirty()
        Downloads.scheduleFolderValidation(appContext, allowReset = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Before the composition, so a cold launch from a widget's artwork has
        // the request already standing by the time VibeMusicApp first reads it.
        PlayerDeepLink.consume(intent)
        JamInviteLink.consume(intent)
        // Likewise for a link tapped or shared from another app — see [MusicLink].
        MusicLink.consume(intent)
        handleNotificationUrl(intent, deferExternalLaunch = true)
        val appContext = applicationContext
        (application as? VibeMusicApplication)?.container?.applicationScope?.launch {
            com.music.vibe.data.firebase.FirebaseAuthManager.init(appContext)
            com.music.vibe.data.firebase.FirebaseAnalyticsManager.init(appContext)
            SpotifyImportManager.init(appContext)
            com.music.vibe.playback.audio.aaudio.AAudioDirectEngine.queryHardwareParams(appContext)
        }
        setContent {
            val theme by AppSettings.themeMode.collectAsStateWithLifecycle()
            val highPerformance by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
            val liquidGlassEnabled by AppSettings.liquidGlass.collectAsStateWithLifecycle()
            val iosOverscrollFactory = rememberIosOverscrollFactory()
            val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
            val composeView = LocalView.current
            LaunchedEffect(highPerformance, performanceRefreshRate, composeView) {
                composeView.post {
                    applyPerformanceMode(highPerformance, performanceRefreshRate, composeView)
                }
            }
            val darkTheme = when (theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            VibeMusicTheme(darkTheme = darkTheme) {
                val windowBackground = MaterialTheme.colorScheme.background
                val paintBackdrop: ContentDrawScope.() -> Unit = remember(windowBackground) {
                    {
                        drawRect(windowBackground)
                        drawContent()
                    }
                }
                val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
                val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
                val tiltHighlightEnabled by AppSettings.liquidGlassTiltHighlight.collectAsStateWithLifecycle()
                val powerSaveMode = rememberPowerSaveMode()
                val performanceTranslucentSurface = reduceDynamicBlur ||
                    highPerformance ||
                    powerSaveMode ||
                    !isGlassSupported() ||
                    isLowRamDevice(this@MainActivity)
                val glassTiltState = rememberGlassTiltState(
                    enabled = liquidGlassEnabled &&
                        !performanceTranslucentSurface &&
                        tiltHighlightEnabled &&
                        !reduceAnimation,
                )
                val appBackdrop = rememberLayerBackdrop(onDraw = paintBackdrop)
                CompositionLocalProvider(
                    LocalOverscrollFactory provides iosOverscrollFactory,
                    LocalLiquidGlassEnabled provides liquidGlassEnabled,
                    LocalPerformanceTranslucentSurface provides performanceTranslucentSurface,
                    LocalAppBackdrop provides appBackdrop,
                    LocalGlassTiltState provides glassTiltState,
                ) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        VibeMusicApp(
                            darkTheme = darkTheme,
                            windowWidth = maxWidth,
                            windowHeight = maxHeight,
                            appBackdrop = appBackdrop,
                        )
                    }
                }
            }
        }
    }

    /**
     * Requests the device's highest available refresh rate (e.g., 120Hz) via
     * Activity.window.preferredDisplayModeId and preferredRefreshRate, ensuring
     * the UI rendering pipeline is not capped at 60Hz.
     */
    private fun applyPerformanceMode(enabled: Boolean, refreshRate: Int, composeView: View) {
        applyWindowPerformanceMode(window, enabled, refreshRate, composeView)
    }

    override fun onResume() {
        super.onResume()
        window.decorView.post {
            applyPerformanceMode(
                enabled = AppSettings.highPerformanceMode.value,
                refreshRate = AppSettings.performanceRefreshRate.value,
                composeView = window.decorView,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        PlayerDeepLink.consume(intent)
        JamInviteLink.consume(intent)
        MusicLink.consume(intent)
        handleNotificationUrl(intent, deferExternalLaunch = false)
    }

    private fun handleNotificationUrl(intent: Intent?, deferExternalLaunch: Boolean = false) {
        val rawUrl = com.music.vibe.data.firebase.NotificationUrlHandler.consumeUrlExtra(intent)
            ?: return
        val externalUri = com.music.vibe.data.firebase.NotificationUrlHandler
            .routeToInAppOrExternalUri(rawUrl)
            ?: return

        val launchExternal: () -> Unit = {
            val browsableIntent = Intent(Intent.ACTION_VIEW, externalUri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { startActivity(browsableIntent) }
                .onFailure {
                    val fallbackIntent = Intent(Intent.ACTION_VIEW, externalUri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { startActivity(fallbackIntent) }
                }
            Unit
        }
        if (deferExternalLaunch) {
            window.decorView.post(launchExternal)
        } else {
            launchExternal()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VibeMusicApp(
    darkTheme: Boolean,
    windowWidth: Dp,
    windowHeight: Dp,
    appBackdrop: LayerBackdrop,
    viewModel: MainViewModel = viewModel(),
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val hazeState = remember { HazeState() }
    val glassActive = LocalLiquidGlassEnabled.current && isGlassSupported()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val glassSamplesBackdrop = glassActive && !reduceDynamicBlur
    val navBarScroll = rememberFloatingTabBarScrollConnection()
    val uiState = rememberVibeMusicUiState(context)

    val playerDock = remember { PlayerDock() }
    val playerSheetScope = rememberCoroutineScope()
    val playerSheetMotion = remember(uiState) {
        PlayerSheetMotion(
            scope = playerSheetScope,
            dock = playerDock,
            shown = { uiState.showNowPlaying },
            setShown = { uiState.showNowPlaying = it },
        )
    }
    playerSheetMotion.windowInfo = LocalWindowInfo.current
    val reducePlayerMotion by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val activeDock = playerDock.takeIf { !reducePlayerMotion }
    playerSheetMotion.flingVelocity = with(LocalDensity.current) { PLAYER_PULL_FLING_VELOCITY.toPx() }
    val dismissPlayer: () -> Unit = {
        if (reducePlayerMotion) uiState.showNowPlaying = false else playerSheetMotion.close()
    }

    val openPlayerRequested by PlayerDeepLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(openPlayerRequested) {
        if (openPlayerRequested) {
            if (reducePlayerMotion) uiState.showNowPlaying = true else playerSheetMotion.open()
            PlayerDeepLink.handled()
        }
    }

    val partyState by ListenTogether.state.collectAsStateWithLifecycle()
    val listenBrainzToken by AppSettings.listenBrainzToken.collectAsStateWithLifecycle()

    SystemBarIcons(dark = !darkTheme && !uiState.showNowPlaying && !uiState.showReplay && uiState.replayStory == null)

    val updateNotice by viewModel.updateAvailable.collectAsStateWithLifecycle()
    LaunchedEffect(updateNotice) {
        if (updateNotice != null && !uiState.updateDialogShown) {
            uiState.updateDialogShown = true
            uiState.showUpdateBanner = true
        }
    }

    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedMoodGenre by viewModel.selectedMoodGenre.collectAsStateWithLifecycle()
    val selectedHomeChip by viewModel.selectedHomeChip.collectAsStateWithLifecycle()
    val searchSource by viewModel.searchSource.collectAsStateWithLifecycle()
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    val incomingJamInvite by JamInviteLink.pending.collectAsStateWithLifecycle()

    LaunchedEffect(incomingJamInvite) {
        val invite = incomingJamInvite ?: return@LaunchedEffect
        uiState.activeJamInviteCode = invite.code
        uiState.activeJamInviteServer = invite.serverUrl
        dismissPlayer()
        uiState.showReplay = false
        uiState.replayStory = null
        uiState.showReplayShare = false
        uiState.showAccountScrobbling = false
        uiState.showSources = false
        uiState.showEqualizer = false
        uiState.showHistory = false
        uiState.showDiscord = false
        uiState.showSpotify = false
        uiState.libraryShowAll = null
        viewModel.clearDetail()
        uiState.webSession = null
        uiState.showSettings = true
        uiState.showListenTogether = true
        JamInviteLink.handled()
    }
    LaunchedEffect(signedIn, uiState.activeJamInviteCode) {
        if (signedIn && uiState.activeJamInviteCode != null) {
            uiState.showSettings = true
            uiState.showListenTogether = true
        }
    }

    val account by viewModel.account.collectAsStateWithLifecycle()
    val selectedChannelName by viewModel.selectedChannelName.collectAsStateWithLifecycle()
    val detailStack by viewModel.detailStack.collectAsStateWithLifecycle()
    val detail = detailStack.lastOrNull()
    val isLocalDetail = detail?.browseId.isDeviceFolder()
    val detailSongSorts by AppSettings.detailSongSorts.collectAsStateWithLifecycle()
    val songSort = detail?.browseId?.let { detailSongSorts[it] } ?: SongSort.DEFAULT
    val likeStatuses by viewModel.likeStatuses.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSmartMixes()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(detail) { if (detail != null) uiState.showSettings = false }
    LaunchedEffect(detail?.browseId) { uiState.detailActiveShelf = null }
    LaunchedEffect(uiState.showSettings) {
        if (!uiState.showSettings) {
            uiState.showAccountScrobbling = false
            uiState.showSpotify = false
        }
    }

    val savedDownloads by Downloads.saved.collectAsStateWithLifecycle()
    val webdavUrl by AppSettings.webdavUrl.collectAsStateWithLifecycle()
    val savedCollections by Downloads.collections.collectAsStateWithLifecycle()
    val downloadedReleases = remember(savedCollections, savedDownloads) {
        Downloads.savedReleases()
    }
    val localPlaylists by com.music.vibe.data.spotify.LocalPlaylistStore.playlists.collectAsStateWithLifecycle()
    val localPlaylistItems = localPlaylists.map { playlist ->
        ShelfItem(
            title = playlist.title,
            subtitle = stringResource(R.string.local_playlist_subtitle, playlist.songs.size),
            thumbnailUrl = playlist.songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl,
            videoId = null,
            browseId = playlist.browseId,
        )
    }
    val downloadIdFor: (String?) -> String? = { id ->
        id?.let { Downloads.recordIdOf(it) ?: it }?.takeIf { it in savedCollections }
    }

    VibeMusicLocalDetailReloadEffects(
        viewModel = viewModel,
        detailBrowseId = detail?.browseId,
        detailIsLoading = detail?.songs is UiState.Loading,
        webdavUrl = webdavUrl,
    )

    val controller = rememberMediaController()
    val player = rememberPlayerState(controller)
    val awaitingPartyStart by ListenTogether.awaitingStart.collectAsStateWithLifecycle()
    val playPauseBusy = player.isLoading || awaitingPartyStart
    val controlsLocked = partyState.controlsLocked

    VibeMusicLyricsAutoReloadEffect(
        viewModel = viewModel,
        player = player,
        showNowPlaying = uiState.showNowPlaying,
    )

    val podcastsEnabled by AppSettings.podcastsEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(podcastsEnabled) {
        if (!podcastsEnabled && uiState.selectedTab == TAB_PODCASTS) {
            uiState.selectedTab = TAB_HOME
        }
    }

    val scrollState = rememberVibeMusicScrollAndChromeState(
        viewModel = viewModel,
        selectedTab = uiState.selectedTab,
        podcastsEnabled = podcastsEnabled,
        selectedMoodGenre = selectedMoodGenre,
        showSettings = uiState.showSettings,
        showAccountScrobbling = uiState.showAccountScrobbling,
        showReplay = uiState.showReplay,
        replayLandingPage = uiState.replayLandingPage,
        detailStack = detailStack,
        showContinueListening = uiState.showContinueListening,
        itunesPodcastId = uiState.itunesPodcastId?.toString(),
        showAudiobooks = uiState.showAudiobooks,
        openAudiobookPresent = uiState.openAudiobook != null,
    )
    val scope = rememberCoroutineScope()

    val versionSwitch = rememberVibeMusicVersionSwitchController(
        scope = scope,
        controller = controller,
        player = player,
        inParty = partyState.inParty,
    )

    val playback = rememberVibeMusicPlaybackController(
        context = context,
        viewModel = viewModel,
        scope = scope,
        controller = controller,
        player = player,
        detailBrowseId = detail?.browseId,
        downloadIdFor = downloadIdFor,
        openSongMenu = uiState.openSongMenu,
        openBrowseMenu = uiState.openBrowseMenu,
        queueLabel = scrollState.queueLabel,
    )

    VibeMusicSpotifyImportEffect(
        context = context,
        viewModel = viewModel,
        signedIn = signedIn,
        isSpotifyImportDialogOpen = { uiState.showSpotifyImportDialog },
        onDismissSpotifyImportDialog = { uiState.showSpotifyImportDialog = false },
        onShowQueueNotice = playback.showQueueNotice,
    )

    VibeMusicExternalLinkEffect(
        context = context,
        viewModel = viewModel,
        controller = controller,
        playback = playback,
        sharedLinkLabel = scrollState.sharedLinkLabel,
        searchLabel = scrollState.searchLabel,
        dismissPlayer = dismissPlayer,
        onSelectSearchTab = { uiState.selectedTab = TAB_SEARCH },
    )

    val downloadActions = rememberVibeMusicDownloadActions(
        context = context,
        viewModel = viewModel,
        uiState = uiState,
        playback = playback,
        player = player,
        scope = scope,
        onOpenSpotify = { uiState.showSpotify = true },
    )

    val listPadding = PaddingValues(
        top = topBarContentPadding(),
        bottom = if (player.song != null) 210.dp else 140.dp,
    )

    val appleArtVersion by AppleArtistArtRepository.updates.collectAsStateWithLifecycle()
    val detailApple = remember(detail?.title, detail?.type, appleArtVersion) {
        detail?.takeIf { it.type == BrowseType.ARTIST }
            ?.let { AppleArtistArtRepository.cached(it.title) }
    }
    val detailPalette = rememberArtworkPalette(
        imageUrl = detailApple?.heroUrl ?: detail?.thumbnailUrl,
        keyColors = detailApple?.keyColors(),
    )

    val replayOpen = uiState.showReplay || uiState.replayStory != null || uiState.showReplayShare ||
        (uiState.selectedTab == TAB_LIBRARY && detail == null && !uiState.showSettings)
    val (replay, setReplayPeriod) = rememberReplayState(replayOpen)
    val replayCards = remember(replay.summary) {
        replay.summary?.takeUnless { it.isEmpty }?.cards(context).orEmpty()
    }

    val playerShowing = uiState.showNowPlaying
    var links by remember { mutableStateOf<Song?>(null) }
    LaunchedEffect(player.song?.videoId, playerShowing) {
        links = null
        uiState.linksLoading = false
        if (!playerShowing) return@LaunchedEffect
        val current = player.song ?: return@LaunchedEffect
        if (current.isPodcastOrAudiobook) return@LaunchedEffect
        if (current.albumId != null && current.artistId != null) return@LaunchedEffect
        uiState.linksLoading = true
        links = YtMusicRepository.trackLinks(current.videoId).getOrNull()
        uiState.linksLoading = false
    }
    val playerSong = player.song?.let { current ->
        val extra = links?.takeIf { it.videoId == current.videoId } ?: return@let current
        current.copy(
            artistId = current.artistId ?: extra.artistId,
            albumId = current.albumId ?: extra.albumId,
            albumName = current.albumName ?: extra.albumName,
        )
    }
    LaunchedEffect(playerSong) {
        if (playerSong != null && uiState.songActions?.videoId == playerSong.videoId) {
            uiState.songActions = playerSong
        }
    }

    val nowPlaying: @Composable (Song) -> Unit = { song ->
        VibeMusicNowPlayingContent(
            song = song,
            context = context,
            viewModel = viewModel,
            scope = scope,
            uiState = uiState,
            controller = controller,
            player = player,
            versionSwitch = versionSwitch,
            playback = playback,
            account = account,
            signedIn = signedIn,
            likeStatuses = likeStatuses,
            playPauseBusy = playPauseBusy,
            windowWidth = windowWidth,
            windowHeight = windowHeight,
            queueLabel = scrollState.queueLabel,
            dismissPlayer = dismissPlayer,
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        VibeMusicBackHandlersHost(
            context = context,
            viewModel = viewModel,
            uiState = uiState,
            detailPresent = detail != null,
            selectedMoodGenrePresent = selectedMoodGenre != null,
            selectedHomeChipPresent = selectedHomeChip != null,
        )

        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                VibeMusicMainContent(
                    context = context,
                    viewModel = viewModel,
                    scope = scope,
                    windowWidth = windowWidth,
                    uiState = uiState,
                    scrollState = scrollState,
                    playback = playback,
                    downloadActions = downloadActions,
                    player = player,
                    detailStack = detailStack,
                    detail = detail,
                    signedIn = signedIn,
                    account = account,
                    selectedChannelName = selectedChannelName,
                    selectedMoodGenre = selectedMoodGenre,
                    selectedHomeChip = selectedHomeChip,
                    searchSource = searchSource,
                    songSort = songSort,
                    webdavUrl = webdavUrl,
                    savedCollections = savedCollections,
                    downloadedReleases = downloadedReleases,
                    localPlaylistItems = localPlaylistItems,
                    downloadIdFor = downloadIdFor,
                    replay = replay,
                    setReplayPeriod = setReplayPeriod,
                    replayCards = replayCards,
                    hazeState = hazeState,
                    appBackdrop = appBackdrop,
                    glassActive = glassActive,
                    glassSamplesBackdrop = glassSamplesBackdrop,
                    reduceDynamicBlur = reduceDynamicBlur,
                    navBarScroll = navBarScroll,
                    listPadding = listPadding,
                )

                VibeMusicChromeAndSubScreensHost(
                    context = context,
                    viewModel = viewModel,
                    uiState = uiState,
                    scrollState = scrollState,
                    playback = playback,
                    controller = controller,
                    player = player,
                    detail = detail,
                    isLocalDetail = isLocalDetail,
                    detailPalette = detailPalette,
                    selectedMoodGenre = selectedMoodGenre,
                    query = query,
                    searchSource = searchSource,
                    updateNotice = updateNotice,
                    signedIn = signedIn,
                    account = account,
                    selectedChannelName = selectedChannelName,
                    replay = replay,
                    setReplayPeriod = setReplayPeriod,
                    hazeState = hazeState,
                    glassActive = glassActive,
                    navBarScroll = navBarScroll,
                    playPauseBusy = playPauseBusy,
                    reducePlayerMotion = reducePlayerMotion,
                    playerSheetMotion = playerSheetMotion,
                    controlsLocked = controlsLocked,
                    activeDock = activeDock,
                    listPadding = listPadding,
                )
            }
        }

        val playerRaised = uiState.showNowPlaying && playerSong != null

        VibeMusicNowPlayingAndReplayOverlay(
            playerRaised = playerRaised,
            playerSong = playerSong,
            reducePlayerMotion = reducePlayerMotion,
            playerSheetMotion = playerSheetMotion,
            playerDock = playerDock,
            activeDock = activeDock,
            onDismissNowPlaying = { uiState.showNowPlaying = false },
            nowPlaying = nowPlaying,
            replay = replay,
            accountName = account?.name.orEmpty(),
            replayStory = uiState.replayStory,
            onDismissReplayStory = { uiState.replayStory = null },
            onShareReplayStory = { card ->
                uiState.replaySharePage = card
                uiState.showReplayShare = true
            },
            showReplayShare = uiState.showReplayShare,
            replaySharePage = uiState.replaySharePage,
            onDismissReplayShare = { uiState.showReplayShare = false },
        )

        VibeMusicSongActionsHost(
            context = context,
            clipboard = clipboard,
            viewModel = viewModel,
            scope = scope,
            hazeState = hazeState,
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

        VibeMusicOverlaysAndDialogsHost(
            context = context,
            viewModel = viewModel,
            scope = scope,
            hazeState = hazeState,
            glassActive = glassActive,
            uiState = uiState,
            player = player,
            versionSwitch = versionSwitch,
            playback = playback,
            downloadActions = downloadActions,
            signedIn = signedIn,
            detail = detail,
            songSort = songSort,
            updateNotice = updateNotice,
            localPlaylists = localPlaylists,
        )
    }
}

@Composable
private fun VibeMusicBackHandlersHost(
    context: Context,
    viewModel: MainViewModel,
    uiState: VibeMusicUiState,
    detailPresent: Boolean,
    selectedMoodGenrePresent: Boolean,
    selectedHomeChipPresent: Boolean,
) {
    VibeMusicBackHandlers(
        context = context,
        viewModel = viewModel,
        selectedTab = uiState.selectedTab,
        onSelectHomeTab = { uiState.selectedTab = TAB_HOME },
        detailPresent = detailPresent,
        selectedMoodGenrePresent = selectedMoodGenrePresent,
        selectedHomeChipPresent = selectedHomeChipPresent,
        showReplay = uiState.showReplay,
        replayStoryPresent = uiState.replayStory != null,
        showReplayShare = uiState.showReplayShare,
        onDismissReplayShare = { uiState.showReplayShare = false },
        onDismissReplayStory = { uiState.replayStory = null },
        onDismissReplay = {
            if (uiState.settingsSubScreen == "replay") {
                uiState.showReplay = false
                uiState.settingsSubScreen = null
            } else {
                uiState.showReplay = false
            }
        },
        showDiscord = uiState.showDiscord,
        onDismissDiscord = { uiState.showDiscord = false },
        showSpotify = uiState.showSpotify,
        onDismissSpotify = { uiState.showSpotify = false },
        showAccountScrobbling = uiState.showAccountScrobbling,
        onDismissAccountScrobbling = {
            uiState.showAccountScrobbling = false
            if (uiState.settingsSubScreen == "account_scrobbling") uiState.settingsSubScreen = null
        },
        showSources = uiState.showSources,
        onDismissSources = {
            uiState.showSources = false
            if (uiState.settingsSubScreen == "sources") uiState.settingsSubScreen = null
        },
        showListenTogether = uiState.showListenTogether,
        onDismissListenTogether = {
            uiState.showListenTogether = false
            if (uiState.settingsSubScreen == "listen_together") uiState.settingsSubScreen = null
        },
        showEqualizer = uiState.showEqualizer,
        onDismissEqualizer = {
            uiState.showEqualizer = false
            if (uiState.settingsSubScreen == "equalizer") uiState.settingsSubScreen = null
        },
        showSettings = uiState.showSettings,
        settingsNav = uiState.settingsNav,
        onDismissSettings = {
            uiState.showSettings = false
            uiState.settingsNav.reset()
            if (!detailPresent && !uiState.showReplay) uiState.selectedTab = TAB_HOME
        },
        showHistory = uiState.showHistory,
        onDismissHistory = { uiState.showHistory = false },
        releasePromptState = uiState.releasePromptState,
        onDismissReleasePrompt = { uiState.releasePromptState = null },
        backupRestoreSummaryPresent = uiState.backupRestoreSummary != null,
        onDismissBackupSummary = { uiState.backupRestoreSummary = null },
        showUpdateDialog = uiState.showUpdateDialog,
        onDismissUpdateDialog = { uiState.showUpdateDialog = false },
        showListenBrainzLogin = uiState.showListenBrainzLogin,
        onDismissListenBrainzLogin = { uiState.showListenBrainzLogin = false },
        showLastfmLogin = uiState.showLastfmLogin,
        onDismissLastfmLogin = { uiState.showLastfmLogin = false },
        discordDialogPresent = uiState.discordDialog != null,
        onDismissDiscordDialog = { uiState.discordDialog = null },
        editingSourcePresent = uiState.editingSource != null,
        onDismissEditingSource = { uiState.editingSource = null },
        editingPartyServer = uiState.editingPartyServer,
        onDismissEditingPartyServer = { uiState.editingPartyServer = false },
        libraryShowAllPresent = uiState.libraryShowAll != null,
        onDismissLibraryShowAll = { uiState.libraryShowAll = null },
        detailActiveShelfPresent = uiState.detailActiveShelf != null,
        onDismissDetailActiveShelf = { uiState.detailActiveShelf = null },
        openAudiobookPresent = uiState.openAudiobook != null,
        onDismissOpenAudiobook = {
            uiState.openAudiobook = null
            viewModel.closeAudiobook()
        },
        showAudiobooks = uiState.showAudiobooks,
        onDismissAudiobooks = {
            uiState.showAudiobooks = false
            uiState.audiobookQuery = ""
        },
        itunesPodcastPresent = uiState.itunesPodcastId != null,
        onDismissItunesPodcast = {
            uiState.itunesPodcastId = null
            viewModel.closeItunesPodcast()
        },
        showContinueListening = uiState.showContinueListening,
        onDismissContinueListening = {
            uiState.showContinueListening = false
            uiState.continueListeningQuery = ""
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.VibeMusicChromeAndSubScreensHost(
    context: Context,
    viewModel: MainViewModel,
    uiState: VibeMusicUiState,
    scrollState: VibeMusicScrollAndChromeState,
    playback: VibeMusicPlaybackController,
    controller: MediaController?,
    player: PlayerState,
    detail: DetailPage?,
    isLocalDetail: Boolean,
    detailPalette: ArtworkPalette,
    selectedMoodGenre: MoodGenre?,
    query: String,
    searchSource: SearchSource,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    signedIn: Boolean,
    account: Account?,
    selectedChannelName: String?,
    replay: ReplayState,
    setReplayPeriod: (ReplayPeriod) -> Unit,
    hazeState: HazeState,
    glassActive: Boolean,
    navBarScroll: FloatingTabBarScrollConnection,
    playPauseBusy: Boolean,
    reducePlayerMotion: Boolean,
    playerSheetMotion: PlayerSheetMotion,
    controlsLocked: Boolean,
    activeDock: PlayerDock?,
    listPadding: PaddingValues,
) {
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val librarySort by AppSettings.librarySort.collectAsStateWithLifecycle()
    val spotifyImportState by SpotifyImportManager.state.collectAsStateWithLifecycle()

    VibeMusicSettingsSubScreenOverlays(
        activeSubScreen = uiState.settingsSubScreen.takeUnless { uiState.showDiscord || uiState.showSpotify },
        signedIn = signedIn,
        account = account,
        selectedChannelName = selectedChannelName,
        activeJamInviteCode = uiState.activeJamInviteCode,
        activeJamInviteServer = uiState.activeJamInviteServer,
        onJamInviteHandled = {
            uiState.activeJamInviteCode = null
            uiState.activeJamInviteServer = null
        },
        onSignInFromSettings = {
            uiState.settingsSubScreen = null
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
        onEditSource = { uiState.editingSource = it },
        onEditWebDav = { uiState.showWebDavEditor = true },
        onEditSmb = { uiState.showSmbEditor = true },
        onConfirmJioSaavn = { uiState.confirmJioSaavn = true },
        onEditPartyServer = { uiState.editingPartyServer = true },
        showReplay = uiState.showReplay && !uiState.showReplayShare,
        replay = replay,
        onReplayPeriodChange = setReplayPeriod,
        onOpenReplayStory = { uiState.replayStory = it },
        onPlayReplaySong = { song ->
            playback.playRadio(song, QueueSource(scrollState.replayLabel, PlaybackSourceType.REPLAY))
        },
        onOpenReplayArtist = { id, name ->
            uiState.settingsSubScreen = null
            uiState.showReplay = false
            playback.openByName(id, name, null, BrowseType.ARTIST)
        },
        onOpenReplayAlbum = { id, title, artist, art ->
            uiState.settingsSubScreen = null
            uiState.showReplay = false
            playback.openByName(id, title, artist, BrowseType.ALBUM, art)
        },
        onShareReplay = {
            uiState.replaySharePage = null
            uiState.showReplayShare = true
        },
        replayListState = scrollState.replayListState,
        replayLandingPage = uiState.replayLandingPage,
        contentPadding = listPadding,
    )

    val itunesShow by viewModel.itunesShow.collectAsStateWithLifecycle()

    VibeMusicChrome(
        context = context,
        viewModel = viewModel,
        detail = detail,
        isLocalDetail = isLocalDetail,
        detailPalette = detailPalette,
        detailListStates = scrollState.detailListStates,
        detailActiveShelf = uiState.detailActiveShelf,
        onDismissDetailActiveShelf = { uiState.detailActiveShelf = null },
        homeListState = scrollState.homeListState,
        selectedTab = uiState.selectedTab,
        selectedTabIndex = scrollState.selectedTabIndex,
        tabs = scrollState.tabs,
        onSelectTab = { index ->
            val tabId = scrollState.visibleTabDefs.getOrNull(index)?.first ?: TAB_HOME
            viewModel.clearDetail()
            viewModel.closeMoodGenre()
            if (tabId == TAB_HOME) {
                viewModel.clearHomeChip()
            }
            uiState.clearOverlaysForNavigation()
            uiState.selectedTab = tabId

            if (tabId == TAB_SEARCH) {
                viewModel.onQueryChange("")
                uiState.searchFocusRequested = true
            }
        },
        libraryShowAll = uiState.libraryShowAll,
        onDismissLibraryShowAll = { uiState.libraryShowAll = null },
        openAudiobookTitle = uiState.openAudiobook?.title,
        onDismissOpenAudiobook = {
            uiState.openAudiobook = null
            viewModel.closeAudiobook()
        },
        showAudiobooks = uiState.showAudiobooks,
        onDismissAudiobooks = {
            uiState.showAudiobooks = false
            uiState.audiobookQuery = ""
        },
        itunesPodcastPresent = uiState.itunesPodcastId != null,
        itunesShowName = itunesShow?.name,
        onDismissItunesPodcast = {
            uiState.itunesPodcastId = null
            viewModel.closeItunesPodcast()
        },
        showContinueListening = uiState.showContinueListening,
        onDismissContinueListening = {
            uiState.showContinueListening = false
            uiState.continueListeningQuery = ""
        },
        selectedMoodGenre = selectedMoodGenre,
        showSpotify = uiState.showSpotify,
        onDismissSpotify = { uiState.showSpotify = false },
        showDiscord = uiState.showDiscord,
        onDismissDiscord = { uiState.showDiscord = false },
        showHistory = uiState.showHistory,
        onOpenHistory = {
            uiState.showHistory = true
            viewModel.loadHistory()
        },
        onDismissHistory = { uiState.showHistory = false },
        showSettings = uiState.showSettings,
        onOpenSettings = { uiState.showSettings = true },
        onDismissSettings = {
            uiState.showSettings = false
            uiState.settingsNav.reset()
        },
        settingsNav = uiState.settingsNav,
        settingsSubScreen = uiState.settingsSubScreen,
        onDismissSettingsSubScreen = { uiState.settingsSubScreen = null },
        showAccountScrobbling = uiState.showAccountScrobbling,
        onDismissAccountScrobbling = {
            uiState.showAccountScrobbling = false
            if (uiState.settingsSubScreen == "account_scrobbling") uiState.settingsSubScreen = null
        },
        showSources = uiState.showSources,
        onDismissSources = {
            uiState.showSources = false
            if (uiState.settingsSubScreen == "sources") uiState.settingsSubScreen = null
        },
        showListenTogether = uiState.showListenTogether,
        onDismissListenTogether = {
            uiState.showListenTogether = false
            if (uiState.settingsSubScreen == "listen_together") uiState.settingsSubScreen = null
        },
        showEqualizer = uiState.showEqualizer,
        onDismissEqualizer = {
            uiState.showEqualizer = false
            if (uiState.settingsSubScreen == "equalizer") uiState.settingsSubScreen = null
        },
        showReplay = uiState.showReplay,
        onDismissReplay = {
            uiState.showReplay = false
            if (uiState.settingsSubScreen == "replay") uiState.settingsSubScreen = null
        },
        replayScrolled = scrollState.replayScrolled,
        detailScrolled = scrollState.detailScrolled,
        scrolled = scrollState.scrolled,
        hazeState = hazeState,
        refreshing = scrollState.currentFeed != null && scrollState.currentFeed in refreshing,
        pullFraction = { scrollState.currentPull?.distanceFraction ?: 0f },
        query = query,
        searchSource = searchSource,
        searchFocusRequested = uiState.searchFocusRequested,
        onSearchFocusHandled = { uiState.searchFocusRequested = false },
        searchFieldFocus = uiState.searchFieldFocus,
        updateNotice = updateNotice,
        onOpenUpdateDialog = { uiState.showUpdateDialog = true },
        librarySort = librarySort,
        librarySortMenuOpen = uiState.librarySortMenuOpen,
        onLibrarySortMenuOpenChange = { uiState.librarySortMenuOpen = it },
        onOpenSongSortMenu = { uiState.songSortMenuOpen = true },
        onOpenDownloadManager = { uiState.showDownloadManager = true },
        signedIn = signedIn,
        account = account,
        onOpenAccountSelector = {
            viewModel.loadChannels()
            uiState.showAccountSelector = true
        },
        glassActive = glassActive,
        navBarScroll = navBarScroll,
        player = player,
        playPauseBusy = playPauseBusy,
        onTogglePlayPause = playback.togglePlayPause,
        onNext = { controller?.seekToNextMediaItem() },
        onPrevious = { controller?.seekToPrevious() },
        reducePlayerMotion = reducePlayerMotion,
        onShowNowPlaying = { uiState.showNowPlaying = true },
        playerSheetMotion = playerSheetMotion,
        controlsLocked = controlsLocked,
        onBlockedControl = playback.showHostOnlyNotice,
        activeDock = activeDock,
        showSpotifyImportDialog = uiState.showSpotifyImportDialog,
        spotifyImportState = spotifyImportState,
        onOpenSpotifyImportDialog = { uiState.showSpotifyImportDialog = true },
        queueNotice = playback.queueNotice,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.VibeMusicOverlaysAndDialogsHost(
    context: Context,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    hazeState: HazeState,
    glassActive: Boolean,
    uiState: VibeMusicUiState,
    player: PlayerState,
    versionSwitch: VibeMusicVersionSwitchController,
    playback: VibeMusicPlaybackController,
    downloadActions: VibeMusicDownloadActions,
    signedIn: Boolean,
    detail: DetailPage?,
    songSort: SongSort,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    localPlaylists: List<LocalPlaylist>,
) {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val playlistsLoading by viewModel.playlistsLoading.collectAsStateWithLifecycle()
    val googleAccounts by viewModel.googleAccounts.collectAsStateWithLifecycle()
    val activeAccountId by viewModel.activeAccountId.collectAsStateWithLifecycle()
    val activeProfileId by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val listenBrainzToken by AppSettings.listenBrainzToken.collectAsStateWithLifecycle()

    VibeMusicUtilitySheets(
        context = context,
        viewModel = viewModel,
        hazeState = hazeState,
        signedIn = signedIn,
        showDownloadManager = uiState.showDownloadManager,
        onDismissDownloadManager = {
            uiState.showDownloadManager = false
            DownloadSession.markSeen()
        },
        playlistTarget = uiState.playlistTarget,
        batchPlaylistTarget = uiState.batchPlaylistTarget,
        creatingPlaylist = uiState.creatingPlaylist,
        onDismissPlaylistPicker = {
            uiState.playlistTarget = null
            uiState.batchPlaylistTarget = null
            uiState.creatingPlaylist = false
        },
        localPlaylists = localPlaylists,
        playlists = playlists,
        playlistsLoading = playlistsLoading,
        showSpotifyImportDialog = uiState.showSpotifyImportDialog,
        onDismissSpotifyImport = { uiState.showSpotifyImportDialog = false },
        showQueueNotice = playback.showQueueNotice,
    )

    VibeMusicBrowseActionsOverlay(
        context = context,
        viewModel = viewModel,
        scope = scope,
        hazeState = hazeState,
        signedIn = signedIn,
        playlists = playlists,
        detail = detail,
        browseActions = uiState.browseActions,
        onDismissBrowseActions = { uiState.browseActions = null },
        browseMenuOrigin = uiState.browseMenuOrigin,
        onClearBrowseMenuOrigin = { uiState.browseMenuOrigin = null },
        browseRenameInSheet = uiState.browseRenameInSheet,
        onBrowseRenameInSheetChange = { uiState.browseRenameInSheet = it },
        withBrowseSongs = playback.withBrowseSongs,
        play = playback.play,
        playSongsNext = playback.playSongsNext,
        addSongsToQueue = playback.addSongsToQueue,
        startDownload = downloadActions.startDownload,
        onStartReorder = { p ->
            uiState.reorderTarget = p
            uiState.reorderEntries = UiState.Loading
            uiState.reorderSaving = false
            viewModel.loadPlaylistEntries(p) { result ->
                if (uiState.reorderTarget != p) return@loadPlaylistEntries
                uiState.reorderEntries = result.fold(
                    onSuccess = { UiState.Success(it) },
                    onFailure = { UiState.Error(context.getString(R.string.failed)) },
                )
            }
        },
        onSelectTracks = { uiState.selectionTriggerPage = true },
    )

    VibeMusicDialogsAndAuthOverlays(
        context = context,
        viewModel = viewModel,
        scope = scope,
        hazeState = hazeState,
        glassActive = glassActive,
        reorderTarget = uiState.reorderTarget,
        reorderEntries = uiState.reorderEntries,
        reorderSaving = uiState.reorderSaving,
        onReorderSavingChange = { uiState.reorderSaving = it },
        onDismissReorder = { uiState.reorderTarget = null },
        queueConflictPrompt = playback.queueConflictPrompt,
        onDismissQueueConflict = { playback.queueConflictPrompt = null },
        onPlayOneOff = playback.playOneOff,
        showQueueNotice = playback.showQueueNotice,
        webSession = uiState.webSession,
        onDismissWebSession = { uiState.webSession = null },
        onSignedInSelectLibrary = { uiState.selectedTab = 2 },
        googleAccounts = googleAccounts,
        activeAccountId = activeAccountId,
        activeProfileId = activeProfileId,
        updateNotice = updateNotice,
        showUpdateBanner = uiState.showUpdateBanner,
        onDismissUpdateBanner = { uiState.showUpdateBanner = false },
        showUpdateDialog = uiState.showUpdateDialog,
        onOpenUpdateDialog = {
            uiState.showUpdateBanner = false
            uiState.showUpdateDialog = true
        },
        onDismissUpdateDialog = { uiState.showUpdateDialog = false },
        releasePromptState = uiState.releasePromptState,
        onDismissReleasePrompt = { uiState.releasePromptState = null },
        backupRestoreSummary = uiState.backupRestoreSummary,
        onDismissBackupSummary = { uiState.backupRestoreSummary = null },
        showLyricsSources = uiState.showLyricsSources,
        onDismissLyricsSources = { uiState.showLyricsSources = false },
        songSortMenuOpen = uiState.songSortMenuOpen,
        songSort = songSort,
        detailBrowseId = detail?.browseId,
        onDismissSongSortMenu = { uiState.songSortMenuOpen = false },
        showAccountSelector = uiState.showAccountSelector,
        onDismissAccountSelector = { uiState.showAccountSelector = false },
        onAddAccountFromSelector = {
            uiState.showAccountSelector = false
            uiState.webSession = WebSessionMode.SIGN_IN
        },
        onOpenSettingsFromSelector = {
            uiState.showAccountSelector = false
            uiState.showSettings = true
        },
        showAppLanguage = uiState.showAppLanguage,
        onDismissAppLanguage = { uiState.showAppLanguage = false },
        showTranslationLanguage = uiState.showTranslationLanguage,
        onDismissTranslationLanguage = { uiState.showTranslationLanguage = false },
        showListenBrainzLogin = uiState.showListenBrainzLogin,
        listenBrainzToken = listenBrainzToken,
        onDismissListenBrainzLogin = { uiState.showListenBrainzLogin = false },
        showLastfmLogin = uiState.showLastfmLogin,
        onDismissLastfmLogin = { uiState.showLastfmLogin = false },
        showWebDavEditor = uiState.showWebDavEditor,
        onDismissWebDavEditor = { uiState.showWebDavEditor = false },
        showSmbEditor = uiState.showSmbEditor,
        onDismissSmbEditor = { uiState.showSmbEditor = false },
        showDiscordLogin = uiState.showDiscordLogin,
        onDismissDiscordLogin = { uiState.showDiscordLogin = false },
        showSpotifyCanvasAuth = uiState.showSpotifyCanvasAuth,
        onDismissSpotifyCanvasAuth = { uiState.showSpotifyCanvasAuth = false },
        discordDialog = uiState.discordDialog,
        onDismissDiscordDialog = { uiState.discordDialog = null },
        editingPartyServer = uiState.editingPartyServer,
        onDismissPartyServerEditor = { uiState.editingPartyServer = false },
        editingSource = uiState.editingSource,
        onDismissSourceEditor = { uiState.editingSource = null },
        confirmJioSaavn = uiState.confirmJioSaavn,
        onDismissConfirmJioSaavn = { uiState.confirmJioSaavn = false },
    )

    val episodeMenuBody: @Composable (Song, SongActionsPresentation) -> Unit = { song, presentation ->
        val isLiked = viewModel.isEpisodeLiked(song.videoId)
        val isLater = viewModel.isEpisodeLater(song.videoId)
        val isInContinueListening = viewModel.isEpisodeInContinueListening(song.videoId)
        val podcastVideoEnabled by AppSettings.podcastVideoEnabled.collectAsStateWithLifecycle()
        val isCurrentEpisode = player.song?.videoId == song.videoId
        val effectiveEpisode = if (isCurrentEpisode) {
            versionSwitch.resolveEffectiveSong(
                song = song,
                podcastVideoEnabled = podcastVideoEnabled,
            )
        } else {
            song
        }
        PodcastEpisodeSheet(
            episode = song,
            presentation = presentation,
            isLiked = isLiked,
            isLater = isLater,
            isInContinueListening = isInContinueListening,
            isVideoMode = effectiveEpisode.isVideo,
            onToggleVideoAudio = if (isCurrentEpisode && song.hasPodcastVideo) {
                {
                    versionSwitch.toggleVersionFromMenu(song)
                    uiState.episodeMenu = null
                }
            } else {
                null
            },
            podcastVideoEnabled = if (song.hasPodcastVideo) podcastVideoEnabled else null,
            onTogglePodcastVideoEnabled = if (song.hasPodcastVideo) {
                {
                    AppSettings.setPodcastVideoEnabled(!podcastVideoEnabled)
                    uiState.episodeMenu = null
                }
            } else {
                null
            },
            onDownload = {
                downloadActions.startDownload(listOf(song), null)
                uiState.episodeMenu = null
            },
            onSmartDownload = {
                playback.smartDownloadPodcast(
                    anchor = song,
                    openShowId = uiState.itunesPodcastId,
                    startDownload = downloadActions.startDownload,
                )
                uiState.episodeMenu = null
            },
            onToggleLike = {
                viewModel.toggleEpisodeLiked(song)
                uiState.episodeMenu = null
            },
            onToggleLater = {
                viewModel.toggleEpisodeLater(song)
                uiState.episodeMenu = null
            },
            onRemoveFromContinueListening = {
                viewModel.removeRecentEpisode(song.videoId)
                uiState.episodeMenu = null
            },
        )
    }

    uiState.episodeMenu?.takeIf { uiState.episodeMenuOrigin == null }?.let { song ->
        ModalBottomSheet(
            onDismissRequest = { uiState.episodeMenu = null },
            containerColor = Color.Transparent,
            scrimColor = Color.Black.copy(alpha = 0.64f),
            dragHandle = null,
        ) {
            episodeMenuBody(song, SongActionsPresentation.Sheet)
        }
    }
    HeldContextMenu(
        item = uiState.episodeMenu,
        held = uiState.episodeMenuOrigin,
        hazeState = hazeState,
        onDismiss = { uiState.episodeMenu = null },
        onPreviewClick = {},
    ) { song ->
        episodeMenuBody(song, SongActionsPresentation.Menu)
    }
    LaunchedEffect(uiState.episodeMenu == null) {
        if (uiState.episodeMenu == null) uiState.episodeMenuOrigin = null
    }
}

@Composable
private fun VibeMusicSettingsSubScreenOverlays(
    activeSubScreen: String?,
    signedIn: Boolean,
    account: Account?,
    selectedChannelName: String?,
    activeJamInviteCode: String?,
    activeJamInviteServer: String?,
    onJamInviteHandled: () -> Unit,
    onSignInFromSettings: () -> Unit,
    onSwitchChannel: () -> Unit,
    onSignOut: () -> Unit,
    onOpenListenBrainzLogin: () -> Unit,
    onOpenLastfmLogin: () -> Unit,
    onOpenDiscord: () -> Unit,
    onOpenSpotify: () -> Unit,
    onEditSource: (SourceConfig) -> Unit,
    onEditWebDav: () -> Unit,
    onEditSmb: () -> Unit,
    onConfirmJioSaavn: () -> Unit,
    onEditPartyServer: () -> Unit,
    showReplay: Boolean,
    replay: ReplayState,
    onReplayPeriodChange: (ReplayPeriod) -> Unit,
    onOpenReplayStory: (ReplayStoryPage) -> Unit,
    onPlayReplaySong: (Song) -> Unit,
    onOpenReplayArtist: (String?, String) -> Unit,
    onOpenReplayAlbum: (String?, String, String?, String?) -> Unit,
    onShareReplay: () -> Unit,
    replayListState: LazyListState,
    replayLandingPage: ReplayStoryPage,
    contentPadding: PaddingValues,
) {
    when (activeSubScreen) {
        "account_scrobbling" -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                AccountAndScrobblingScreen(
                    signedIn = signedIn,
                    account = account,
                    channelName = selectedChannelName,
                    onSignIn = onSignInFromSettings,
                    onSwitchChannel = onSwitchChannel,
                    onSignOut = onSignOut,
                    onOpenListenBrainzLogin = onOpenListenBrainzLogin,
                    onOpenLastfmLogin = onOpenLastfmLogin,
                    onOpenDiscord = onOpenDiscord,
                    onOpenSpotify = onOpenSpotify,
                    contentPadding = contentPadding,
                )
            }
        }
        "sources" -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                SourcesScreen(
                    contentPadding = contentPadding,
                    onEditSource = onEditSource,
                    onEditWebDav = onEditWebDav,
                    onEditSmb = onEditSmb,
                    onConfirmJioSaavn = onConfirmJioSaavn,
                )
            }
        }
        "listen_together" -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                ListenTogetherScreen(
                    signedIn = signedIn,
                    inviteCode = activeJamInviteCode,
                    inviteServer = activeJamInviteServer,
                    onInviteHandled = onJamInviteHandled,
                    onSignIn = onSignInFromSettings,
                    contentPadding = contentPadding,
                    onEditServer = onEditPartyServer,
                )
            }
        }
        "equalizer" -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                EqualizerScreen(contentPadding = contentPadding)
            }
        }
        "replay" -> {
            if (showReplay) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ReplayScreen(
                        state = replay,
                        holder = account?.name.orEmpty(),
                        onPeriodChange = onReplayPeriodChange,
                        onOpenStory = onOpenReplayStory,
                        onPlaySong = onPlayReplaySong,
                        onOpenArtist = onOpenReplayArtist,
                        onOpenAlbum = onOpenReplayAlbum,
                        onShare = onShareReplay,
                        contentPadding = contentPadding,
                        listState = replayListState,
                        landingPage = replayLandingPage,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VibeMusicNowPlayingAndReplayOverlay(
    playerRaised: Boolean,
    playerSong: Song?,
    reducePlayerMotion: Boolean,
    playerSheetMotion: PlayerSheetMotion,
    playerDock: PlayerDock,
    activeDock: PlayerDock?,
    onDismissNowPlaying: () -> Unit,
    nowPlaying: @Composable (Song) -> Unit,
    replay: ReplayState,
    accountName: String,
    replayStory: ReplayStoryPage?,
    onDismissReplayStory: () -> Unit,
    onShareReplayStory: (ReplayStoryPage) -> Unit,
    showReplayShare: Boolean,
    replaySharePage: ReplayStoryPage?,
    onDismissReplayShare: () -> Unit,
) {
    if (playerRaised && playerSong != null) {
        val sheetDensity = LocalDensity.current
        val confirmSheetValue: (SheetValue) -> Boolean = { value ->
            if (value == SheetValue.Hidden && !reducePlayerMotion) {
                playerSheetMotion.close()
                false
            } else {
                true
            }
        }
        val nowPlayingSheetState = rememberSaveable(
            saver = SheetState.Saver(
                skipPartiallyExpanded = true,
                confirmValueChange = confirmSheetValue,
                density = sheetDensity,
                skipHiddenState = false,
            ),
        ) {
            SheetState(
                skipPartiallyExpanded = true,
                density = sheetDensity,
                initialValue = if (playerSheetMotion.holding || reducePlayerMotion) SheetValue.Expanded else SheetValue.Hidden,
                confirmValueChange = confirmSheetValue,
            )
        }
        DisposableEffect(nowPlayingSheetState) {
            playerSheetMotion.sheet = nowPlayingSheetState
            playerDock.sheetOffset = playerSheetMotion::position
            onDispose {
                playerDock.sheetOffset = null
                playerSheetMotion.onSheetGone()
            }
        }
        ModalBottomSheet(
            onDismissRequest = onDismissNowPlaying,
            sheetState = nowPlayingSheetState,
            scrimColor = if (reducePlayerMotion) BottomSheetDefaults.ScrimColor else Color.Transparent,
            shape = PlayerSheetShape,
            containerColor = Color.Transparent,
            dragHandle = null,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            sheetMaxWidth = Dp.Unspecified,
            properties = ModalBottomSheetProperties(shouldDismissOnBackPress = reducePlayerMotion),
        ) {
            BackHandler(enabled = !reducePlayerMotion) { playerSheetMotion.close() }
            val sheetView = LocalView.current
            val sheetWindow = (sheetView.parent as? DialogWindowProvider)?.window
            val highPerformance by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
            val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
            DisposableEffect(sheetWindow, reducePlayerMotion, highPerformance, performanceRefreshRate) {
                if (!reducePlayerMotion) playerSheetMotion.attachWindow(sheetWindow)
                if (sheetWindow != null) {
                    applyWindowPerformanceMode(sheetWindow, highPerformance, performanceRefreshRate, sheetView)
                }
                onDispose { }
            }
            Box(
                Modifier
                    .offset { IntOffset(0, playerSheetMotion.contentOffsetPx()) }
                    .drawBehind {
                        val open = playerDock.openFraction()
                        if (!reducePlayerMotion && open > 0f && !(open >= 1f && playerDock.attached)) {
                            val top = playerSheetMotion.position().takeUnless { it.isNaN() } ?: 0f
                            drawRect(
                                color = Color.Black.copy(alpha = PLAYER_SCRIM_ALPHA * open),
                                topLeft = Offset(0f, -top.toInt().toFloat()),
                                size = Size(size.width, size.height),
                            )
                        }
                    }
                    .guardSheetFromContentTouches(nowPlayingSheetState)
                    .onSizeChanged {
                        playerDock.sheetTravel = it.height.toFloat()
                        playerSheetMotion.laidOut = true
                    },
            ) {
                CompositionLocalProvider(LocalPlayerDock provides activeDock) {
                    nowPlaying(playerSong)
                }
            }
        }
    }

    replayStory?.let { start ->
        replay.summary?.takeUnless { it.isEmpty }?.let { summary ->
            ReplayStories(
                summary = summary,
                start = start,
                onClose = onDismissReplayStory,
                onShare = onShareReplayStory,
                paused = showReplayShare,
            )
        }
    }

    if (showReplayShare) {
        replay.summary?.takeUnless { it.isEmpty }?.let { summary ->
            ModalBottomSheet(
                onDismissRequest = onDismissReplayShare,
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                ReplayShareSheet(
                    summary = summary,
                    holder = accountName,
                    memberSince = replay.memberSince,
                    page = replaySharePage,
                    onDismiss = onDismissReplayShare,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VibeMusicUtilitySheets(
    context: Context,
    viewModel: MainViewModel,
    hazeState: HazeState,
    signedIn: Boolean,
    showDownloadManager: Boolean,
    onDismissDownloadManager: () -> Unit,
    playlistTarget: Song?,
    batchPlaylistTarget: List<Song>?,
    creatingPlaylist: Boolean,
    onDismissPlaylistPicker: () -> Unit,
    localPlaylists: List<LocalPlaylist>,
    playlists: List<UserPlaylist>,
    playlistsLoading: Boolean,
    showSpotifyImportDialog: Boolean,
    onDismissSpotifyImport: () -> Unit,
    showQueueNotice: (String) -> Unit,
) {
    if (showDownloadManager) {
        BackHandler(onBack = onDismissDownloadManager)
        ModalBottomSheet(
            onDismissRequest = onDismissDownloadManager,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            DownloadManagerSheet(onDismiss = onDismissDownloadManager)
        }
    }

    if (playlistTarget != null || batchPlaylistTarget != null || creatingPlaylist) {
        val localUserPlaylists = remember(localPlaylists) {
            localPlaylists.map { lp ->
                UserPlaylist(
                    playlistId = lp.id,
                    title = lp.title,
                    subtitle = "${lp.songs.size} songs",
                    thumbnailUrl = lp.songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl,
                )
            }
        }
        val combinedPlaylists = remember(localUserPlaylists, playlists) {
            localUserPlaylists + playlists
        }
        val headerSong = when {
            playlistTarget != null -> playlistTarget
            batchPlaylistTarget != null && batchPlaylistTarget.size == 1 -> batchPlaylistTarget.first()
            batchPlaylistTarget != null && batchPlaylistTarget.isNotEmpty() -> batchPlaylistTarget.first().copy(
                title = context.resources.getQuantityString(
                    R.plurals.song_count_plural,
                    batchPlaylistTarget.size,
                    batchPlaylistTarget.size,
                ),
                artist = batchPlaylistTarget.joinToString(", ") { it.title }.take(60),
            )
            else -> null
        }
        ModalBottomSheet(
            onDismissRequest = onDismissPlaylistPicker,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            PlaylistPickerSheet(
                playlists = combinedPlaylists,
                loading = playlistsLoading,
                song = headerSong,
                startCreating = playlistTarget == null && batchPlaylistTarget == null,
                onAdd = { picked ->
                    if (batchPlaylistTarget != null) {
                        viewModel.addSongsToPlaylists(picked, batchPlaylistTarget) { notice ->
                            showQueueNotice(notice)
                        }
                    } else if (playlistTarget != null) {
                        viewModel.addSongsToPlaylists(picked, listOf(playlistTarget)) { notice ->
                            showQueueNotice(notice)
                        }
                    }
                    onDismissPlaylistPicker()
                },
                onCreate = { title, privacy ->
                    if (batchPlaylistTarget != null) {
                        viewModel.createPlaylistWithVideoIds(
                            title = title,
                            privacy = privacy,
                            videoIds = batchPlaylistTarget.map { it.videoId },
                            songs = batchPlaylistTarget,
                        )
                    } else {
                        viewModel.createPlaylist(title, privacy, playlistTarget)
                    }
                    onDismissPlaylistPicker()
                },
            )
        }
    }

    if (showSpotifyImportDialog) {
        BackHandler(onBack = onDismissSpotifyImport)
        SpotifyImportAlert(
            hazeState = hazeState,
            signedIn = signedIn,
            onImported = { title, privacy, songs ->
                viewModel.createPlaylistWithVideoIds(
                    title,
                    privacy,
                    songs.map { it.videoId },
                    songs,
                ) { browseId, pTitle, savedLocally ->
                    showQueueNotice(
                        context.getString(
                            if (savedLocally && signedIn) R.string.spotify_import_local_fallback
                            else R.string.spotify_import_done,
                            pTitle,
                        ),
                    )
                    browseId?.let { id ->
                        viewModel.openDetail(id, pTitle, "${songs.size} songs", songs.firstOrNull()?.thumbnailUrl)
                    }
                }
            },
            onDismiss = onDismissSpotifyImport,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VibeMusicBrowseActionsOverlay(
    context: Context,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    hazeState: HazeState,
    signedIn: Boolean,
    playlists: List<UserPlaylist>,
    detail: DetailPage?,
    browseActions: BrowseTarget?,
    onDismissBrowseActions: () -> Unit,
    browseMenuOrigin: HeldItem?,
    onClearBrowseMenuOrigin: () -> Unit,
    browseRenameInSheet: Boolean,
    onBrowseRenameInSheetChange: (Boolean) -> Unit,
    withBrowseSongs: (BrowseTarget, (List<Song>) -> Unit) -> Unit,
    play: (List<Song>, Int) -> Unit,
    playSongsNext: (List<Song>) -> Unit,
    addSongsToQueue: (List<Song>) -> Unit,
    startDownload: (List<Song>, DownloadTarget?) -> Unit,
    onStartReorder: (UserPlaylist) -> Unit,
    onSelectTracks: () -> Unit,
) {
    val browseMenuBody: @Composable (BrowseTarget, SongActionsPresentation) -> Unit = { target, presentation ->
        val act: ((List<Song>) -> Unit) -> () -> Unit = { action ->
            {
                onDismissBrowseActions()
                withBrowseSongs(target, action)
            }
        }
        LaunchedEffect(target.browseId) {
            viewModel.resolvePlaylistOwnership(target.browseId)
        }
        val ownedPlaylists by viewModel.playlistOwned.collectAsStateWithLifecycle()
        val playlist = target.browseId
            ?.takeIf { signedIn && ownedPlaylists[it] == true }
            ?.let { id -> playlists.firstOrNull { it.browseId == id } }
        val remote = target.browseId?.startsWith("local:") == false
        val pinnedPlaylists by AppSettings.pinnedPlaylists.collectAsStateWithLifecycle()
        val pinnableId = target.browseId?.takeIf { target.type == BrowseType.PLAYLIST }
        BrowseActionsSheet(
            target = target.copy(playlist = playlist),
            presentation = presentation,
            onRenameInSheet = {
                onBrowseRenameInSheetChange(true)
                onClearBrowseMenuOrigin()
            },
            startRenaming = browseRenameInSheet,
            onPlayNext = act(playSongsNext),
            onAddToQueue = act(addSongsToQueue),
            onPlay = act { songs -> play(songs, 0) }.takeIf { target.fromCard },
            onShuffle = act { songs ->
                QueueShuffle.enableForNextQueue()
                play(songs, songs.indices.random())
            }.takeIf { target.fromCard },
            onOpen = target.browseId
                ?.takeIf { target.fromCard }
                ?.let { id ->
                    {
                        onDismissBrowseActions()
                        viewModel.openDetail(
                            browseId = id,
                            title = target.title,
                            subtitle = target.subtitle,
                            thumbnailUrl = target.thumbnailUrl,
                            type = target.type,
                        )
                    }
                },
            onDownloadAll = act { songs ->
                startDownload(
                    songs,
                    target.browseId
                        ?.takeIf { target.type != BrowseType.ARTIST }
                        ?.let { id ->
                            DownloadTarget(
                                id = id,
                                title = target.title,
                                subtitle = target.subtitle,
                                thumbnailUrl = target.thumbnailUrl,
                                playlist = target.type == BrowseType.PLAYLIST,
                            )
                        },
                )
            }.takeIf { remote },
            onShare = target.browseId
                ?.takeIf { remote && (target.type == BrowseType.ALBUM || target.type == BrowseType.PLAYLIST) }
                ?.let { id ->
                    {
                        val url = if (target.type == BrowseType.PLAYLIST) {
                            "https://music.youtube.com/playlist?list=${id.removePrefix("VL")}"
                        } else {
                            "https://music.youtube.com/browse/$id"
                        }
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, url)
                        }
                        context.startActivity(Intent.createChooser(sendIntent, target.title))
                        onDismissBrowseActions()
                    }
                },
            isPinned = pinnableId != null && pinnableId in pinnedPlaylists,
            onTogglePin = pinnableId?.let { id ->
                {
                    val nowPinned = AppSettings.togglePinnedPlaylist(id)
                    if (!nowPinned && id !in pinnedPlaylists) {
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.pinned_playlist_limit,
                                AppSettings.MAX_PINNED_PLAYLISTS,
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    onDismissBrowseActions()
                }
            },
            onRename = playlist?.let { p ->
                { name: String ->
                    onDismissBrowseActions()
                    viewModel.renamePlaylist(p, name)
                }
            },
            onReorder = playlist?.let { p ->
                {
                    onDismissBrowseActions()
                    onStartReorder(p)
                }
            },
            onDelete = playlist?.let { p ->
                {
                    onDismissBrowseActions()
                    viewModel.deletePlaylist(p)
                }
            },
            onDeleteDownload = target.downloadId?.let { id ->
                {
                    onDismissBrowseActions()
                    scope.launch { Downloads.deleteCollection(context, id) }
                }
            },
            onSelectTracks = if (!target.fromCard && detail != null && detail.type != BrowseType.ARTIST) {
                {
                    onDismissBrowseActions()
                    onSelectTracks()
                }
            } else {
                null
            },
        )
    }
    browseActions?.takeIf { browseMenuOrigin == null }?.let { target ->
        ModalBottomSheet(
            onDismissRequest = onDismissBrowseActions,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            browseMenuBody(target, SongActionsPresentation.Sheet)
        }
    }
    HeldContextMenu(
        item = browseActions,
        held = browseMenuOrigin,
        hazeState = hazeState,
        onDismiss = onDismissBrowseActions,
        onPreviewClick = { target ->
            target.browseId?.let { id ->
                onDismissBrowseActions()
                viewModel.openDetail(
                    browseId = id,
                    title = target.title,
                    subtitle = target.subtitle,
                    thumbnailUrl = target.thumbnailUrl,
                    type = target.type,
                )
            }
        },
    ) { target ->
        browseMenuBody(target, SongActionsPresentation.Menu)
    }
    LaunchedEffect(browseActions == null) {
        if (browseActions == null) {
            onClearBrowseMenuOrigin()
            onBrowseRenameInSheetChange(false)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.VibeMusicDialogsAndAuthOverlays(
    context: Context,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    hazeState: HazeState,
    glassActive: Boolean,
    reorderTarget: UserPlaylist?,
    reorderEntries: UiState<List<Song>>,
    reorderSaving: Boolean,
    onReorderSavingChange: (Boolean) -> Unit,
    onDismissReorder: () -> Unit,
    queueConflictPrompt: Triple<Song, QueueSource, Int>?,
    onDismissQueueConflict: () -> Unit,
    onPlayOneOff: (Song, QueueSource, Boolean) -> Unit,
    showQueueNotice: (String) -> Unit,
    webSession: WebSessionMode?,
    onDismissWebSession: () -> Unit,
    onSignedInSelectLibrary: () -> Unit,
    googleAccounts: List<GoogleAccountSession>,
    activeAccountId: String?,
    activeProfileId: String?,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    showUpdateBanner: Boolean,
    onDismissUpdateBanner: () -> Unit,
    showUpdateDialog: Boolean,
    onOpenUpdateDialog: () -> Unit,
    onDismissUpdateDialog: () -> Unit,
    releasePromptState: AppLaunchTracker.LaunchPromptState?,
    onDismissReleasePrompt: () -> Unit,
    backupRestoreSummary: com.music.vibe.data.stats.Backup.Summary?,
    onDismissBackupSummary: () -> Unit,
    showLyricsSources: Boolean,
    onDismissLyricsSources: () -> Unit,
    songSortMenuOpen: Boolean,
    songSort: SongSort,
    detailBrowseId: String?,
    onDismissSongSortMenu: () -> Unit,
    showAccountSelector: Boolean,
    onDismissAccountSelector: () -> Unit,
    onAddAccountFromSelector: () -> Unit,
    onOpenSettingsFromSelector: () -> Unit,
    showAppLanguage: Boolean,
    onDismissAppLanguage: () -> Unit,
    showTranslationLanguage: Boolean,
    onDismissTranslationLanguage: () -> Unit,
    showListenBrainzLogin: Boolean,
    listenBrainzToken: String,
    onDismissListenBrainzLogin: () -> Unit,
    showLastfmLogin: Boolean,
    onDismissLastfmLogin: () -> Unit,
    showWebDavEditor: Boolean,
    onDismissWebDavEditor: () -> Unit,
    showSmbEditor: Boolean,
    onDismissSmbEditor: () -> Unit,
    showDiscordLogin: Boolean,
    onDismissDiscordLogin: () -> Unit,
    showSpotifyCanvasAuth: Boolean,
    onDismissSpotifyCanvasAuth: () -> Unit,
    discordDialog: DiscordDialog?,
    onDismissDiscordDialog: () -> Unit,
    editingPartyServer: Boolean,
    onDismissPartyServerEditor: () -> Unit,
    editingSource: SourceConfig?,
    onDismissSourceEditor: () -> Unit,
    confirmJioSaavn: Boolean,
    onDismissConfirmJioSaavn: () -> Unit,
) {
    reorderTarget?.let { target ->
        val keepSheetStill = remember {
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
                override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
            }
        }
        ModalBottomSheet(
            onDismissRequest = onDismissReorder,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            ReorderPlaylistSheet(
                modifier = Modifier.nestedScroll(keepSheetStill),
                playlist = target,
                entries = reorderEntries,
                saving = reorderSaving,
                onClose = onDismissReorder,
                onSave = { reordered ->
                    val original = (reorderEntries as? UiState.Success)?.data.orEmpty()
                    onReorderSavingChange(true)
                    viewModel.reorderPlaylist(target, original, reordered) { saved ->
                        onReorderSavingChange(false)
                        showQueueNotice(
                            context.getString(if (saved) R.string.playlist_reordered else R.string.reorder_failed),
                        )
                        if (saved && reorderTarget == target) onDismissReorder()
                    }
                },
            )
        }
    }

    queueConflictPrompt?.let { (song, source, count) ->
        AlertDialog(
            onDismissRequest = onDismissQueueConflict,
            title = { Text(stringResource(R.string.up_next_prompt_title, count)) },
            text = {
                Text(
                    stringResource(
                        R.string.up_next_prompt_body,
                        count,
                        song.title,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDismissQueueConflict()
                        onPlayOneOff(song, source, true)
                    },
                ) {
                    Text(stringResource(R.string.keep_queue))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onDismissQueueConflict) {
                        Text(stringResource(R.string.cancel))
                    }
                    TextButton(
                        onClick = {
                            onDismissQueueConflict()
                            onPlayOneOff(song, source, false)
                        },
                    ) {
                        Text(stringResource(R.string.clear_queue))
                    }
                }
            },
        )
    }

    webSession?.let { mode ->
        BackHandler(onBack = onDismissWebSession)
        var captureRequest by remember(mode) { mutableIntStateOf(0) }
        var captureFailed by remember(mode) { mutableStateOf(false) }
        var pageReady by remember(mode) { mutableStateOf(false) }
        var confirmingProfile by remember(mode) { mutableStateOf(false) }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismissWebSession) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when (mode) {
                                WebSessionMode.SIGN_IN -> stringResource(R.string.sign_in_youtube_music)
                                WebSessionMode.SWITCH_CHANNEL -> stringResource(R.string.choose_profile)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        if (pageReady) {
                            val hintText = when {
                                captureFailed -> stringResource(R.string.profile_unavailable)
                                confirmingProfile -> stringResource(R.string.checking)
                                mode == WebSessionMode.SWITCH_CHANNEL -> stringResource(R.string.switch_profile_hint)
                                else -> stringResource(R.string.checking)
                            }
                            Text(
                                text = hintText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                    val showProfileAction = pageReady && (
                        mode == WebSessionMode.SWITCH_CHANNEL ||
                            captureFailed ||
                            confirmingProfile
                        )
                    if (showProfileAction) {
                        TextButton(
                            onClick = {
                                captureFailed = false
                                confirmingProfile = true
                                captureRequest++
                            },
                            enabled = !confirmingProfile,
                        ) {
                            Text(
                                if (confirmingProfile) stringResource(R.string.checking)
                                else stringResource(R.string.use_this_profile),
                            )
                        }
                    }
                }
                YtMusicLoginScreen(
                    mode = mode,
                    initialCookie = if (mode == WebSessionMode.SWITCH_CHANNEL) {
                        googleAccounts.firstOrNull { it.accountId == activeAccountId }?.cookie
                    } else null,
                    captureRequest = captureRequest,
                    onPageReady = { pageReady = it },
                    onAutoCaptureStarted = {
                        captureFailed = false
                        confirmingProfile = true
                    },
                    onCaptureUnavailable = {
                        confirmingProfile = false
                        captureFailed = true
                    },
                    onCaptured = { session ->
                        viewModel.onWebSession(session, mode) { accepted ->
                            confirmingProfile = false
                            if (accepted) {
                                onDismissWebSession()
                                if (mode == WebSessionMode.SIGN_IN) onSignedInSelectLibrary()
                            } else {
                                captureFailed = true
                            }
                        }
                    },
                )
            }
        }
    }

    AnimatedVisibility(
        visible = showUpdateBanner && updateNotice != null && !showUpdateDialog,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 16.dp, vertical = if (glassActive) 84.dp else 116.dp)
            .widthIn(max = 520.dp),
    ) {
        updateNotice?.let { update ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenUpdateDialog),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Upgrade,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.update_available, update.version),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val notePreview = update.notes
                            ?.lines()
                            ?.firstOrNull { it.isNotBlank() }
                            ?.removePrefix("#")
                            ?.trim()
                        Text(
                            text = notePreview ?: stringResource(R.string.update_available_body, update.version),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onOpenUpdateDialog,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.software_update),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onDismissUpdateBanner,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }

    val openExternalUrl: (String) -> Unit = { rawUrl ->
        val safeUrl = com.music.vibe.data.firebase.NotificationUrlHandler.normalizeExternalLink(rawUrl)
        if (safeUrl == null) {
            Toast.makeText(context, context.getString(R.string.couldnt_open_link), Toast.LENGTH_SHORT).show()
        } else {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.couldnt_open_link), Toast.LENGTH_SHORT).show()
            }
        }
    }

    var lastShownUpdate by remember { mutableStateOf<AppUpdateChecker.UpdateInfo?>(null) }
    if (updateNotice != null) {
        lastShownUpdate = updateNotice
    }
    val displayedUpdate = updateNotice ?: lastShownUpdate
    UpdateAvailableDialog(
        version = displayedUpdate?.version.orEmpty(),
        notes = displayedUpdate?.notes,
        hazeState = hazeState,
        visible = showUpdateDialog && displayedUpdate != null,
        onDismiss = onDismissUpdateDialog,
        onDownload = {
            val update = displayedUpdate ?: return@UpdateAvailableDialog
            if (update.apkUrl != null) {
                scope.launch { AppUpdateChecker.downloadApk(context) }
            } else {
                openExternalUrl(update.releaseUrl)
                onDismissUpdateDialog()
            }
        },
        onCancelDownload = { AppUpdateChecker.cancelDownload() },
        onInstall = {
            val ready = AppUpdateChecker.download.value as? AppUpdateChecker.DownloadState.Ready
            ready?.let { AppUpdateChecker.installApk(context, it.file) }
        },
        onOpenReleasePage = {
            val update = displayedUpdate ?: return@UpdateAvailableDialog
            AppUpdateChecker.resetDownload()
            openExternalUrl(update.releaseUrl)
            onDismissUpdateDialog()
        },
        onOpenUrl = openExternalUrl,
    )

    ReleasePromptDialog(
        promptState = releasePromptState,
        hazeState = hazeState,
        onDismiss = {
            releasePromptState?.let { prompt ->
                AppLaunchTracker.acknowledgeLaunchPrompt(
                    context = context,
                    versionCode = prompt.versionCode,
                    versionName = prompt.versionName,
                )
            }
            onDismissReleasePrompt()
        },
        onOpenUrl = openExternalUrl,
    )

    BackupRestoreSummaryDialog(
        summary = backupRestoreSummary,
        hazeState = hazeState,
        onDismiss = onDismissBackupSummary,
    )

    LyricsSourcesDialog(
        hazeState = hazeState,
        visible = showLyricsSources,
        onDismiss = onDismissLyricsSources,
    )

    if (songSortMenuOpen) {
        BackHandler(onBack = onDismissSongSortMenu)
        FrostedSortMenu(
            hazeState = hazeState,
            selected = songSort,
            onSelect = { option ->
                detailBrowseId?.let { AppSettings.setDetailSongSort(it, option) }
                onDismissSongSortMenu()
            },
            onFlipDateDirection = {
                detailBrowseId?.let { browseId ->
                    val next = when (songSort) {
                        SongSort.DATE_ADDED_DESC -> SongSort.DATE_ADDED_ASC
                        SongSort.DATE_ADDED_ASC -> SongSort.DATE_ADDED_DESC
                        else -> SongSort.DATE_ADDED_DESC
                    }
                    AppSettings.setDetailSongSort(browseId, next)
                }
            },
            onDismiss = onDismissSongSortMenu,
        )
    }

    if (showAccountSelector) {
        BackHandler(onBack = onDismissAccountSelector)
        AccountProfileSelector(
            accounts = googleAccounts,
            activeAccountId = activeAccountId,
            activeProfileId = activeProfileId,
            hazeState = hazeState,
            onSelect = { selected, profile -> viewModel.selectProfile(selected.accountId, profile.profileId) },
            onAddAccount = onAddAccountFromSelector,
            onRemoveAccount = { selected ->
                viewModel.removeAccount(selected.accountId)
                onDismissAccountSelector()
            },
            onOpenSettings = onOpenSettingsFromSelector,
            onDismiss = onDismissAccountSelector,
        )
    }

    if (showAppLanguage) {
        BackHandler(onBack = onDismissAppLanguage)
        AppLanguageDialog(
            hazeState = hazeState,
            onDismiss = onDismissAppLanguage,
        )
    }

    if (showTranslationLanguage) {
        BackHandler(onBack = onDismissTranslationLanguage)
        TranslationLanguageDialog(
            hazeState = hazeState,
            onDismiss = onDismissTranslationLanguage,
        )
    }

    if (showListenBrainzLogin) {
        var tokenInput by remember { mutableStateOf(listenBrainzToken) }
        ListenBrainzTokenAlert(
            hazeState = hazeState,
            tokenInput = tokenInput,
            onTokenInputChange = { tokenInput = it },
            onSave = {
                AppSettings.setListenBrainzToken(tokenInput.trim())
                onDismissListenBrainzLogin()
            },
            onDismiss = onDismissListenBrainzLogin,
        )
    }

    if (showLastfmLogin) {
        var usernameInput by remember { mutableStateOf("") }
        var passwordInput by remember { mutableStateOf("") }
        var lastfmError by remember { mutableStateOf<String?>(null) }
        var lastfmLoading by remember { mutableStateOf(false) }
        LastfmLoginAlert(
            hazeState = hazeState,
            usernameInput = usernameInput,
            onUsernameInputChange = { usernameInput = it },
            passwordInput = passwordInput,
            onPasswordInputChange = { passwordInput = it },
            error = lastfmError,
            loading = lastfmLoading,
            onSignIn = {
                lastfmLoading = true
                lastfmError = null
                scope.launch {
                    try {
                        LastFM.initialize(
                            apiKey = AppSettings.lastfmApiKey.value,
                            secret = AppSettings.lastfmSecret.value,
                        )
                        LastFM.getMobileSession(usernameInput.trim(), passwordInput)
                            .onSuccess { auth ->
                                AppSettings.setLastfmSessionKey(auth.session.key)
                                AppSettings.setLastfmUsername(auth.session.name)
                                AppSettings.setLastfmEnabled(true)
                                onDismissLastfmLogin()
                            }
                            .onFailure { e ->
                                lastfmError = e.message ?: context.getString(R.string.login_failed)
                            }
                    } catch (e: Exception) {
                        lastfmError = e.message ?: context.getString(R.string.login_failed)
                    } finally {
                        lastfmLoading = false
                    }
                }
            },
            onDismiss = { if (!lastfmLoading) onDismissLastfmLogin() },
        )
    }

    if (showWebDavEditor) {
        BackHandler(onBack = onDismissWebDavEditor)
        ServerEditorHost(
            hazeState = hazeState,
            title = stringResource(R.string.webdav),
            description = stringResource(R.string.webdav_description),
            fields = listOf(
                FieldConfig(
                    initial = AppSettings.webdavUrl.value,
                    placeholder = stringResource(R.string.webdav_server_url_hint),
                    keyboardType = KeyboardType.Uri,
                ),
                FieldConfig(
                    initial = AppSettings.webdavUsername.value,
                    placeholder = stringResource(R.string.username),
                ),
                FieldConfig(
                    initial = AppSettings.webdavPassword.value,
                    placeholder = stringResource(R.string.password),
                    keyboardType = KeyboardType.Password,
                    isPassword = true,
                ),
            ),
            canSubmit = { it[0].isNotBlank() },
            testFailedRes = R.string.webdav_test_failed,
            onTest = { (url, username, password) ->
                com.music.vibe.data.webdav.WebDavRepository.testConnection(
                    url.trim(),
                    username.trim(),
                    password,
                )
            },
            onSave = { (url, username, password) ->
                AppSettings.setWebDavUrl(url.trim())
                AppSettings.setWebDavUsername(username.trim())
                AppSettings.setWebDavPassword(password)
                onDismissWebDavEditor()
            },
            onDismiss = onDismissWebDavEditor,
        )
    }

    if (showSmbEditor) {
        BackHandler(onBack = onDismissSmbEditor)
        ServerEditorHost(
            hazeState = hazeState,
            title = stringResource(R.string.smb),
            description = stringResource(R.string.smb_description),
            fields = listOf(
                FieldConfig(
                    initial = AppSettings.smbHost.value,
                    placeholder = stringResource(R.string.smb_server_hint),
                    keyboardType = KeyboardType.Uri,
                ),
                FieldConfig(
                    initial = AppSettings.smbShare.value,
                    placeholder = stringResource(R.string.smb_share_hint),
                ),
                FieldConfig(
                    initial = AppSettings.smbBasePath.value,
                    placeholder = stringResource(R.string.smb_folder_hint),
                ),
                FieldConfig(
                    initial = AppSettings.smbUsername.value,
                    placeholder = stringResource(R.string.username),
                ),
                FieldConfig(
                    initial = AppSettings.smbPassword.value,
                    placeholder = stringResource(R.string.password),
                    keyboardType = KeyboardType.Password,
                    isPassword = true,
                ),
            ),
            canSubmit = { it[0].isNotBlank() && it[1].isNotBlank() },
            testFailedRes = R.string.smb_test_failed,
            onTest = { (host, share, folder, username, password) ->
                com.music.vibe.data.smb.SmbRepository.testConnection(
                    host.trim(),
                    share.trim(),
                    folder.trim(),
                    username.trim(),
                    password,
                )
            },
            onSave = { (host, share, folder, username, password) ->
                AppSettings.setSmbHost(host.trim())
                AppSettings.setSmbShare(share.trim())
                AppSettings.setSmbBasePath(folder.trim())
                AppSettings.setSmbUsername(username.trim())
                AppSettings.setSmbPassword(password)
                onDismissSmbEditor()
            },
            onDismiss = onDismissSmbEditor,
        )
    }

    val uploadConflict by com.music.vibe.data.webdav.WebDavUploads.conflict.collectAsStateWithLifecycle()
    uploadConflict?.let { req ->
        var applyToAll by remember(req) { mutableStateOf(false) }
        val answer: (com.music.vibe.data.webdav.WebDavUploads.Choice) -> Unit = { choice ->
            req.answer.complete(
                com.music.vibe.data.webdav.WebDavUploads.Resolution(choice, applyToAll),
            )
        }
        BackHandler { answer(com.music.vibe.data.webdav.WebDavUploads.Choice.SKIP) }
        WebDavConflictAlert(
            hazeState = hazeState,
            fileName = req.fileName,
            showApplyToAll = req.remaining > 0,
            applyToAll = applyToAll,
            onApplyToAllChange = { applyToAll = it },
            onOverwrite = { answer(com.music.vibe.data.webdav.WebDavUploads.Choice.OVERWRITE) },
            onKeepBoth = { answer(com.music.vibe.data.webdav.WebDavUploads.Choice.KEEP_BOTH) },
            onSkip = { answer(com.music.vibe.data.webdav.WebDavUploads.Choice.SKIP) },
            onDismiss = { answer(com.music.vibe.data.webdav.WebDavUploads.Choice.SKIP) },
        )
    }

    if (showDiscordLogin) {
        BackHandler(onBack = onDismissDiscordLogin)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismissDiscordLogin) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        "Sign in to Discord",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                DiscordLoginScreen(
                    onTokenCaptured = { token ->
                        AppSettings.setDiscordToken(token)
                        onDismissDiscordLogin()
                    },
                )
            }
        }
    }

    if (showSpotifyCanvasAuth) {
        BackHandler(onBack = onDismissSpotifyCanvasAuth)
        SpotifyCanvasAuthScreen(onNavigateUp = onDismissSpotifyCanvasAuth)
    }

    discordDialog?.let { which ->
        DiscordDialogHost(
            which = which,
            hazeState = hazeState,
            onDismiss = onDismissDiscordDialog,
        )
    }

    if (editingPartyServer) {
        PartyServerEditor(
            hazeState = hazeState,
            onDismiss = onDismissPartyServerEditor,
        )
    }

    editingSource?.let { config ->
        SourceEditorAlert(
            hazeState = hazeState,
            config = config,
            onDismiss = onDismissSourceEditor,
            onSaved = onDismissSourceEditor,
            onDelete = {
                SourceRegistry.remove(config.id)
                onDismissSourceEditor()
            },
            scope = scope,
        )
    }

    if (confirmJioSaavn) {
        ConfirmationAlert(
            hazeState = hazeState,
            title = stringResource(R.string.enable_jiosaavn),
            description = stringResource(R.string.jiosaavn_mismatch_warning),
            confirmLabel = stringResource(R.string.enable_anyway),
            onConfirm = {
                SourceRegistry.configs.value
                    .firstOrNull { it.kind == SourceKind.JIOSAAVN }
                    ?.let { SourceRegistry.setEnabled(it.id, true) }
                onDismissConfirmJioSaavn()
            },
            onDismiss = onDismissConfirmJioSaavn,
        )
    }
}

@Composable
private fun VibeMusicBackHandlers(
    context: Context,
    viewModel: MainViewModel,
    selectedTab: Int,
    onSelectHomeTab: () -> Unit,
    detailPresent: Boolean,
    selectedMoodGenrePresent: Boolean,
    selectedHomeChipPresent: Boolean,
    showReplay: Boolean,
    replayStoryPresent: Boolean,
    showReplayShare: Boolean,
    onDismissReplayShare: () -> Unit,
    onDismissReplayStory: () -> Unit,
    onDismissReplay: () -> Unit,
    showDiscord: Boolean,
    onDismissDiscord: () -> Unit,
    showSpotify: Boolean,
    onDismissSpotify: () -> Unit,
    showAccountScrobbling: Boolean,
    onDismissAccountScrobbling: () -> Unit,
    showSources: Boolean,
    onDismissSources: () -> Unit,
    showListenTogether: Boolean,
    onDismissListenTogether: () -> Unit,
    showEqualizer: Boolean,
    onDismissEqualizer: () -> Unit,
    showSettings: Boolean,
    settingsNav: SettingsNavigationState,
    onDismissSettings: () -> Unit,
    showHistory: Boolean,
    onDismissHistory: () -> Unit,
    releasePromptState: AppLaunchTracker.LaunchPromptState?,
    onDismissReleasePrompt: () -> Unit,
    backupRestoreSummaryPresent: Boolean,
    onDismissBackupSummary: () -> Unit,
    showUpdateDialog: Boolean,
    onDismissUpdateDialog: () -> Unit,
    showListenBrainzLogin: Boolean,
    onDismissListenBrainzLogin: () -> Unit,
    showLastfmLogin: Boolean,
    onDismissLastfmLogin: () -> Unit,
    discordDialogPresent: Boolean,
    onDismissDiscordDialog: () -> Unit,
    editingSourcePresent: Boolean,
    onDismissEditingSource: () -> Unit,
    editingPartyServer: Boolean,
    onDismissEditingPartyServer: () -> Unit,
    libraryShowAllPresent: Boolean,
    onDismissLibraryShowAll: () -> Unit,
    detailActiveShelfPresent: Boolean,
    onDismissDetailActiveShelf: () -> Unit,
    openAudiobookPresent: Boolean,
    onDismissOpenAudiobook: () -> Unit,
    showAudiobooks: Boolean,
    onDismissAudiobooks: () -> Unit,
    itunesPodcastPresent: Boolean,
    onDismissItunesPodcast: () -> Unit,
    showContinueListening: Boolean,
    onDismissContinueListening: () -> Unit,
) {
    BackHandler(enabled = showReplayShare, onBack = onDismissReplayShare)
    BackHandler(enabled = replayStoryPresent && !showReplayShare, onBack = onDismissReplayStory)
    BackHandler(
        enabled = showReplay && !replayStoryPresent && !showReplayShare,
        onBack = onDismissReplay,
    )
    BackHandler(
        enabled = openAudiobookPresent && !showSettings && !showReplay,
        onBack = onDismissOpenAudiobook,
    )
    BackHandler(
        enabled = showAudiobooks && !openAudiobookPresent && !detailPresent && !showSettings && !showReplay,
        onBack = onDismissAudiobooks,
    )
    BackHandler(
        enabled = itunesPodcastPresent && !detailPresent && !showSettings && !showReplay,
        onBack = onDismissItunesPodcast,
    )
    BackHandler(
        enabled = showContinueListening && !itunesPodcastPresent && !detailPresent && !showSettings && !showReplay,
        onBack = onDismissContinueListening,
    )
    BackHandler(
        enabled = detailPresent && !showSettings && !showAccountScrobbling && !showSources && !showListenTogether &&
            !showEqualizer && !showReplay,
    ) { viewModel.closeDetail() }
    BackHandler(enabled = selectedMoodGenrePresent && !detailPresent && !showSettings && !showReplay) {
        viewModel.closeMoodGenre()
    }
    BackHandler(
        enabled = selectedHomeChipPresent && selectedTab == TAB_HOME && !detailPresent &&
            !showSettings && !showReplay && !showAccountScrobbling && !showSpotify &&
            !showSources && !showListenTogether && !showEqualizer && !showHistory &&
            !openAudiobookPresent && !showAudiobooks && !itunesPodcastPresent && !showContinueListening,
    ) {
        viewModel.clearHomeChip()
    }
    BackHandler(enabled = showDiscord, onBack = onDismissDiscord)
    BackHandler(enabled = showSpotify && !detailPresent, onBack = onDismissSpotify)
    BackHandler(enabled = showAccountScrobbling && !showDiscord && !showSpotify, onBack = onDismissAccountScrobbling)
    BackHandler(enabled = showSources, onBack = onDismissSources)
    BackHandler(enabled = showListenTogether, onBack = onDismissListenTogether)
    BackHandler(enabled = showEqualizer, onBack = onDismissEqualizer)
    val settingsBaseActive = showSettings && !showSpotify && !showAccountScrobbling && !showSources &&
        !showListenTogether && !showEqualizer && !showReplay
    BackHandler(
        enabled = settingsBaseActive && settingsNav.hasSelectedCategory,
        onBack = settingsNav::dismissCategory,
    )
    BackHandler(
        enabled = settingsBaseActive && !settingsNav.hasSelectedCategory && settingsNav.isSearchActive,
        onBack = settingsNav::clearSearch,
    )
    BackHandler(
        enabled = settingsBaseActive && !settingsNav.hasSelectedCategory && !settingsNav.isSearchActive,
        onBack = onDismissSettings,
    )
    BackHandler(
        enabled = !detailPresent && !showSettings && !showAccountScrobbling && !showSpotify &&
            !showSources && !showListenTogether && !showEqualizer && !showReplay && !selectedMoodGenrePresent &&
            !openAudiobookPresent && !showAudiobooks && !itunesPodcastPresent && !showContinueListening &&
            selectedTab != TAB_HOME,
        onBack = onSelectHomeTab,
    )
    BackHandler(enabled = releasePromptState != null) {
        releasePromptState?.let { prompt ->
            AppLaunchTracker.acknowledgeLaunchPrompt(
                context = context,
                versionCode = prompt.versionCode,
                versionName = prompt.versionName,
            )
        }
        onDismissReleasePrompt()
    }
    BackHandler(enabled = backupRestoreSummaryPresent, onBack = onDismissBackupSummary)
    BackHandler(enabled = showUpdateDialog, onBack = onDismissUpdateDialog)
    BackHandler(enabled = showListenBrainzLogin, onBack = onDismissListenBrainzLogin)
    BackHandler(enabled = showLastfmLogin, onBack = onDismissLastfmLogin)
    BackHandler(enabled = discordDialogPresent, onBack = onDismissDiscordDialog)
    BackHandler(enabled = editingSourcePresent, onBack = onDismissEditingSource)
    BackHandler(enabled = editingPartyServer, onBack = onDismissEditingPartyServer)
    BackHandler(enabled = showHistory, onBack = onDismissHistory)
    BackHandler(enabled = libraryShowAllPresent && !detailPresent, onBack = onDismissLibraryShowAll)
    BackHandler(enabled = detailActiveShelfPresent, onBack = onDismissDetailActiveShelf)
}

@Composable
private fun BoxScope.VibeMusicChrome(
    context: Context,
    viewModel: MainViewModel,
    detail: DetailPage?,
    isLocalDetail: Boolean,
    detailPalette: ArtworkPalette,
    detailListStates: MutableMap<String, LazyListState>,
    detailActiveShelf: HomeShelf?,
    onDismissDetailActiveShelf: () -> Unit,
    homeListState: LazyListState,
    selectedTab: Int,
    selectedTabIndex: Int,
    tabs: List<BottomTab>,
    onSelectTab: (Int) -> Unit,
    libraryShowAll: HomeShelf?,
    onDismissLibraryShowAll: () -> Unit,
    openAudiobookTitle: String?,
    onDismissOpenAudiobook: () -> Unit,
    showAudiobooks: Boolean,
    onDismissAudiobooks: () -> Unit,
    itunesPodcastPresent: Boolean,
    itunesShowName: String?,
    onDismissItunesPodcast: () -> Unit,
    showContinueListening: Boolean,
    onDismissContinueListening: () -> Unit,
    selectedMoodGenre: MoodGenre?,
    showSpotify: Boolean,
    onDismissSpotify: () -> Unit,
    showDiscord: Boolean,
    onDismissDiscord: () -> Unit,
    showHistory: Boolean,
    onOpenHistory: () -> Unit,
    onDismissHistory: () -> Unit,
    showSettings: Boolean,
    onOpenSettings: () -> Unit,
    onDismissSettings: () -> Unit,
    settingsNav: SettingsNavigationState,
    settingsSubScreen: String?,
    onDismissSettingsSubScreen: () -> Unit,
    showAccountScrobbling: Boolean,
    onDismissAccountScrobbling: () -> Unit,
    showSources: Boolean,
    onDismissSources: () -> Unit,
    showListenTogether: Boolean,
    onDismissListenTogether: () -> Unit,
    showEqualizer: Boolean,
    onDismissEqualizer: () -> Unit,
    showReplay: Boolean,
    onDismissReplay: () -> Unit,
    replayScrolled: Boolean,
    detailScrolled: Boolean,
    scrolled: Boolean,
    hazeState: HazeState,
    refreshing: Boolean,
    pullFraction: () -> Float,
    query: String,
    searchSource: SearchSource,
    searchFocusRequested: Boolean,
    onSearchFocusHandled: () -> Unit,
    searchFieldFocus: FocusRequester,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    onOpenUpdateDialog: () -> Unit,
    librarySort: LibrarySort,
    librarySortMenuOpen: Boolean,
    onLibrarySortMenuOpenChange: (Boolean) -> Unit,
    onOpenSongSortMenu: () -> Unit,
    onOpenDownloadManager: () -> Unit,
    signedIn: Boolean,
    account: Account?,
    onOpenAccountSelector: () -> Unit,
    glassActive: Boolean,
    navBarScroll: FloatingTabBarScrollConnection,
    player: PlayerState,
    playPauseBusy: Boolean,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    reducePlayerMotion: Boolean,
    onShowNowPlaying: () -> Unit,
    playerSheetMotion: PlayerSheetMotion,
    controlsLocked: Boolean,
    onBlockedControl: () -> Unit,
    activeDock: PlayerDock?,
    showSpotifyImportDialog: Boolean,
    spotifyImportState: SpotifyImportState,
    onOpenSpotifyImportDialog: () -> Unit,
    queueNotice: QueueActionNotice?,
) {
    val isDetailVisible = detail != null &&
        (detail.type == BrowseType.ALBUM ||
            detail.type == BrowseType.PLAYLIST ||
            detail.type == BrowseType.ARTIST) &&
        !isLocalDetail && !showDiscord && !showHistory && !showSettings &&
        !showAccountScrobbling && !showSources && !showListenTogether && !showEqualizer && !showReplay
    val chromePageColor = if (isDetailVisible) {
        detailPalette.background
    } else {
        MaterialTheme.colorScheme.background
    }
    val isHomeVisible = selectedTab == TAB_HOME && detail == null &&
        libraryShowAll == null && !showSpotify && !showDiscord && !showHistory &&
        !showSettings && !showAccountScrobbling && !showSources &&
        !showListenTogether && !showEqualizer && !showReplay &&
        openAudiobookTitle == null && !showAudiobooks && !itunesPodcastPresent && !showContinueListening
    val artistListState = detail
        ?.takeIf { isDetailVisible && it.type == BrowseType.ARTIST }
        ?.let { detailListStates.getOrPut(it.browseId) { LazyListState() } }
    val topFadeAlpha by remember(artistListState, isHomeVisible, homeListState) {
        derivedStateOf {
            if (isHomeVisible) {
                when {
                    homeListState.firstVisibleItemIndex > 1 -> 1f
                    homeListState.firstVisibleItemIndex == 1 -> {
                        (0.45f + homeListState.firstVisibleItemScrollOffset / 180f).coerceIn(0f, 1f)
                    }
                    else -> {
                        (homeListState.firstVisibleItemScrollOffset / 220f).coerceIn(0f, 1f)
                    }
                }
            } else {
                val list = artistListState ?: return@derivedStateOf 1f
                if (list.firstVisibleItemIndex > 0) return@derivedStateOf 1f
                val header = list.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.size?.toFloat()
                    ?: return@derivedStateOf 0f
                ((list.firstVisibleItemScrollOffset - header * TOP_FADE_START) /
                    (header * TOP_FADE_RAMP)).coerceIn(0f, 1f)
            }
        }
    }
    BottomFadeScrim(
        pageColor = chromePageColor,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .rotate(180f)
            .graphicsLayer { alpha = topFadeAlpha },
    )

    FrostedTopBar(
        title = when {
            showSpotify && detail == null -> stringResource(R.string.spotify)
            showDiscord -> "Discord"
            showHistory -> stringResource(R.string.history)
            libraryShowAll != null && detail == null -> libraryShowAll.title
            showAccountScrobbling -> stringResource(R.string.account_scrobbling)
            showSources -> stringResource(R.string.sources)
            showListenTogether -> stringResource(R.string.listen_together)
            showEqualizer -> stringResource(R.string.equalizer)
            showReplay -> stringResource(R.string.replay)
            showSettings && settingsNav.selectedCategory != null ->
                settingsNav.selectedCategory?.let { stringResource(it.titleRes) } ?: stringResource(R.string.settings)
            showSettings -> stringResource(R.string.settings)
            openAudiobookTitle != null -> openAudiobookTitle
            showAudiobooks && detail == null -> stringResource(R.string.audiobooks)
            itunesPodcastPresent && detail == null -> itunesShowName ?: stringResource(R.string.podcasts)
            showContinueListening && detail == null -> stringResource(R.string.continue_listening)
            detail != null && detailActiveShelf != null -> detailActiveShelf.title
            detail != null -> detail.title
            selectedMoodGenre != null -> selectedMoodGenre.title
            else -> tabs.getOrNull(selectedTabIndex)?.let {
                if (it.label == "Play") stringResource(R.string.listen_now) else it.label
            }.orEmpty()
        },
        transparentBackdrop = true,
        artworkPageChrome = true,
        backButtonHazeState = hazeState,
        trailingTitle = if (detail != null && detailActiveShelf != null) detail.title else null,
        scrolled = when {
            showSettings || showAccountScrobbling || showSources || showListenTogether ||
                showEqualizer ||
                showDiscord || showHistory ||
                openAudiobookTitle != null ||
                (showAudiobooks && detail == null) ||
                (itunesPodcastPresent && detail == null) ||
                (libraryShowAll != null && detail == null) ||
                (detail != null && detailActiveShelf != null) ||
                selectedMoodGenre != null -> true
            showReplay -> replayScrolled
            detail != null -> detailScrolled
            else -> scrolled || selectedTab == TAB_SEARCH
        },
        refreshing = refreshing,
        pullFraction = pullFraction,
        onBack = when {
            showSpotify && detail == null -> onDismissSpotify
            showDiscord -> onDismissDiscord
            showHistory -> onDismissHistory
            libraryShowAll != null && detail == null -> onDismissLibraryShowAll
            showAccountScrobbling -> onDismissAccountScrobbling
            showSources -> onDismissSources
            showListenTogether -> onDismissListenTogether
            showEqualizer -> onDismissEqualizer
            showReplay -> onDismissReplay
            settingsSubScreen != null -> onDismissSettingsSubScreen
            showSettings && settingsNav.hasSelectedCategory -> settingsNav::dismissCategory
            showSettings && settingsNav.isSearchActive -> settingsNav::clearSearch
            showSettings -> onDismissSettings
            openAudiobookTitle != null -> onDismissOpenAudiobook
            showAudiobooks && detail == null -> onDismissAudiobooks
            itunesPodcastPresent && detail == null -> onDismissItunesPodcast
            showContinueListening && detail == null -> onDismissContinueListening
            detailActiveShelf != null -> onDismissDetailActiveShelf
            detail != null -> ({ viewModel.closeDetail(); Unit })
            selectedMoodGenre != null -> ({ viewModel.closeMoodGenre(); Unit })
            else -> null
        },
        modifier = Modifier.align(Alignment.TopCenter),
        accessory = if (
            selectedTab == TAB_SEARCH && detail == null && selectedMoodGenre == null &&
            libraryShowAll == null && !showSettings && !showAccountScrobbling &&
            !showSources && !showListenTogether && !showEqualizer && !showDiscord &&
            !showHistory && !showReplay && openAudiobookTitle == null &&
            !showAudiobooks && !itunesPodcastPresent && !showContinueListening
        ) {
            {
                val keyboard = LocalSoftwareKeyboardController.current
                LaunchedEffect(searchFocusRequested) {
                    if (searchFocusRequested) {
                        searchFieldFocus.requestFocus()
                        keyboard?.show()
                        onSearchFocusHandled()
                    }
                }
                SearchField(
                    query = query,
                    onQueryChange = viewModel::onQueryChange,
                    onSubmit = viewModel::submitSearch,
                    focusRequester = searchFieldFocus,
                    placeholder = org.jetbrains.compose.resources.stringResource(
                        if (searchSource == SearchSource.LIBRARY) {
                            SharedRes.string.search_library_hint
                        } else {
                            SharedRes.string.search_hint
                        },
                    ),
                )
            }
        } else null,
        actions = {
            if (showListenTogether) {
                val partyServerStatus by ListenTogether.serverConnectionState.collectAsStateWithLifecycle()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    when (val state = partyServerStatus) {
                        is ServerConnectionState.CustomFallback -> {
                            Icon(
                                Icons.Rounded.CloudOff,
                                contentDescription = stringResource(R.string.listen_together_top_bar_fallback, stringResource(R.string.listen_together_ping, state.latencyMs)),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.listen_together_ping, state.latencyMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                            )
                        }
                        is ServerConnectionState.CustomOnline -> {
                            Text(
                                text = stringResource(R.string.listen_together_ping, state.latencyMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                        is ServerConnectionState.DefaultOnline -> {
                            Text(
                                text = stringResource(R.string.listen_together_ping, state.latencyMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                        ServerConnectionState.Checking -> {
                            Text(
                                text = stringResource(R.string.listen_together_server_checking),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        ServerConnectionState.Offline -> {
                            Text(
                                text = stringResource(R.string.listen_together_server_offline_dash),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (!showSettings && !showAccountScrobbling && !showSources && !showListenTogether && !showEqualizer &&
                detail == null && selectedTab == TAB_HOME
            ) {
                updateNotice?.let { update ->
                    IconButton(onClick = onOpenUpdateDialog) {
                        Icon(
                            Icons.Rounded.Upgrade,
                            contentDescription = stringResource(R.string.update_available, update.version),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (!showSettings && !showAccountScrobbling) {
                if (!showHistory && !showReplay && !showDiscord && libraryShowAll == null &&
                    detail == null && selectedTab == TAB_LIBRARY
                ) {
                    IconButton(onClick = onOpenHistory) {
                        Icon(
                            Icons.Rounded.History,
                            contentDescription = stringResource(R.string.listening_history),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                if (libraryShowAll != null && detail == null) {
                    Box {
                        IconButton(onClick = { onLibrarySortMenuOpenChange(true) }) {
                            Icon(
                                Icons.Rounded.Sort,
                                contentDescription = stringResource(R.string.sort_library),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        DropdownMenu(
                            expanded = librarySortMenuOpen,
                            onDismissRequest = { onLibrarySortMenuOpenChange(false) },
                        ) {
                            LibrarySort.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.localizedLabel()) },
                                    trailingIcon = if (option == librarySort) {
                                        { Icon(Icons.Rounded.Check, contentDescription = null) }
                                    } else null,
                                    onClick = {
                                        AppSettings.setLibrarySort(option)
                                        onLibrarySortMenuOpenChange(false)
                                    },
                                )
                            }
                        }
                    }
                }
                if (detail != null && !isLocalDetail && detail.type != BrowseType.ARTIST) {
                    IconButton(onClick = onOpenSongSortMenu) {
                        Icon(
                            Icons.Rounded.Sort,
                            contentDescription = stringResource(R.string.sort_songs),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                if (detail != null && !isLocalDetail && detail.type == BrowseType.ARTIST &&
                    detailActiveShelf == null && detail.browseId.startsWith("UC")
                ) {
                    IconButton(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "https://music.youtube.com/channel/${detail.browseId}",
                                )
                            }
                            context.startActivity(Intent.createChooser(sendIntent, detail.title))
                        },
                    ) {
                        Icon(
                            Icons.Rounded.IosShare,
                            contentDescription = stringResource(R.string.share),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                TopBarDownloadButton(onClick = onOpenDownloadManager)
                TopBarAccountButton(
                    account = account,
                    onClick = {
                        if (signedIn) onOpenAccountSelector() else onOpenSettings()
                    },
                    onSwipeProfile = { forward -> viewModel.stepProfile(forward) },
                )
            }
        },
    )

    BottomFadeScrim(
        withMiniPlayer = player.song != null,
        pageColor = chromePageColor,
        modifier = Modifier.align(Alignment.BottomCenter),
    )

    val floatingBarsHeight = remember { mutableIntStateOf(0) }
    FloatingBarsTapGuard(
        barsHeight = { floatingBarsHeight.intValue },
        modifier = Modifier.align(Alignment.BottomCenter),
    )

    val isDarkChrome = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val songArtUrl = player.song?.thumbnailUrl?.takeIf { it.isNotBlank() }
    val songBarPalette = rememberArtworkPalette(
        imageUrl = songArtUrl,
        dark = isDarkChrome,
    )
    val barNeon = remember(songBarPalette, songArtUrl, isDarkChrome) {
        NeonGlassTokens.songNeonColors(
            palette = songBarPalette,
            hasArtwork = songArtUrl != null,
            isDark = isDarkChrome,
        )
    }

    if (glassActive) Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .widthIn(max = FLOATING_BAR_MAX_WIDTH)
            .fillMaxWidth()
            .onSizeChanged { floatingBarsHeight.intValue = it.height },
    ) {
        if (!showSpotifyImportDialog) {
            SpotifyImportBanner(
                state = spotifyImportState,
                signedIn = signedIn,
                onExpandDialog = onOpenSpotifyImportDialog,
            )
        }
        QueueActionNoticeHost(queueNotice)
        GlassNavBar(
            tabs = tabs,
            selectedIndex = selectedTabIndex,
            onTabSelected = onSelectTab,
            scrollConnection = navBarScroll,
            song = player.song,
            isPlaying = player.isPlaying,
            isLoading = playPauseBusy,
            onPlayPause = onTogglePlayPause,
            onNext = onNext,
            onPrevious = onPrevious,
            onExpand = if (reducePlayerMotion) onShowNowPlaying else playerSheetMotion::open,
            controlsLocked = controlsLocked,
            onBlockedControl = onBlockedControl,
            dock = activeDock,
            pull = playerSheetMotion.takeIf { !reducePlayerMotion },
            modifier = Modifier.fillMaxWidth(),
            neon = barNeon,
        )
    } else Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .widthIn(max = FLOATING_BAR_MAX_WIDTH)
            .fillMaxWidth()
            .onSizeChanged { floatingBarsHeight.intValue = it.height },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!showSpotifyImportDialog) {
            SpotifyImportBanner(
                state = spotifyImportState,
                signedIn = signedIn,
                onExpandDialog = onOpenSpotifyImportDialog,
            )
        }
        QueueActionNoticeHost(queueNotice)
        player.song?.let { song ->
            MiniPlayer(
                song = song,
                isPlaying = player.isPlaying,
                isLoading = playPauseBusy,
                hazeState = hazeState,
                onPlayPause = onTogglePlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                onExpand = if (reducePlayerMotion) onShowNowPlaying else playerSheetMotion::open,
                controlsLocked = controlsLocked,
                onBlockedControl = onBlockedControl,
                dock = activeDock,
                pull = playerSheetMotion.takeIf { !reducePlayerMotion },
                modifier = Modifier.fillMaxWidth(),
                neon = barNeon,
            )
            Spacer(Modifier.height(8.dp))
        }
        FloatingBottomBar(
            tabs = tabs,
            selectedIndex = selectedTabIndex,
            hazeState = hazeState,
            onTabSelected = onSelectTab,
            neon = barNeon,
        )
    }
}

@Composable
private fun VibeMusicLocalDetailReloadEffects(
    viewModel: MainViewModel,
    detailBrowseId: String?,
    detailIsLoading: Boolean,
    webdavUrl: String,
) {
    val savedDownloads by Downloads.saved.collectAsStateWithLifecycle()
    val savedCollections by Downloads.collections.collectAsStateWithLifecycle()
    val localMusicFolderUri by AppSettings.localMusicFolderUri.collectAsStateWithLifecycle()
    val filterNonMusicAudio by AppSettings.filterNonMusicAudio.collectAsStateWithLifecycle()
    val smbHost by AppSettings.smbHost.collectAsStateWithLifecycle()
    LaunchedEffect(savedDownloads, savedCollections, detailBrowseId) {
        val open = detailBrowseId ?: return@LaunchedEffect
        if (!detailIsLoading &&
            (open == "local:downloads" || open == CACHE_FOLDER_BROWSE_ID || Downloads.recordIdOf(open) != null ||
                com.music.vibe.data.spotify.LocalPlaylistStore.getPlaylist(open) != null)
        ) {
            viewModel.reloadLocalDetail(open)
        }
    }
    LaunchedEffect(localMusicFolderUri, filterNonMusicAudio) {
        if (detailBrowseId == "local:all") {
            viewModel.reloadLocalDetail("local:all")
        }
    }
    LaunchedEffect(webdavUrl) {
        if (detailBrowseId == com.music.vibe.data.webdav.WebDavConfig.BROWSE_ID) {
            viewModel.reloadLocalDetail(com.music.vibe.data.webdav.WebDavConfig.BROWSE_ID)
        }
    }
    LaunchedEffect(smbHost) {
        if (detailBrowseId == com.music.vibe.data.smb.SmbConfig.BROWSE_ID) {
            viewModel.reloadLocalDetail(com.music.vibe.data.smb.SmbConfig.BROWSE_ID)
        }
    }
}

@Composable
private fun VibeMusicSpotifyImportEffect(
    context: Context,
    viewModel: MainViewModel,
    signedIn: Boolean,
    isSpotifyImportDialogOpen: () -> Boolean,
    onDismissSpotifyImportDialog: () -> Unit,
    onShowQueueNotice: (String) -> Unit,
) {
    val latestSignedIn by rememberUpdatedState(signedIn)
    val latestIsDialogOpen by rememberUpdatedState(isSpotifyImportDialogOpen)
    val latestDismissDialog by rememberUpdatedState(onDismissSpotifyImportDialog)
    val latestShowNotice by rememberUpdatedState(onShowQueueNotice)
    LaunchedEffect(Unit) {
        SpotifyImportManager.events.collect { event ->
            viewModel.loadPlaylists()
            viewModel.loadLibrary()
            val message = when {
                event.isPartial -> context.getString(
                    R.string.spotify_import_partial_done,
                    event.matchedCount,
                    event.totalCount,
                    event.title,
                )
                event.savedLocally && latestSignedIn -> context.getString(
                    R.string.spotify_import_local_fallback,
                    event.title,
                )
                else -> context.getString(
                    R.string.spotify_import_done,
                    event.title,
                )
            }
            latestShowNotice(message)
            val currentImportState = SpotifyImportManager.state.value
            val hasUnmatched = (currentImportState as? SpotifyImportState.Completed)
                ?.unmatchedTracks?.isNotEmpty() == true
            if (latestIsDialogOpen() && !hasUnmatched) {
                latestDismissDialog()
                event.browseId?.let { id ->
                    viewModel.openDetail(
                        id,
                        event.title,
                        "${event.songs.size} songs",
                        event.songs.firstOrNull()?.thumbnailUrl,
                    )
                }
                SpotifyImportManager.dismissCompleted()
            }
        }
    }
}

@Composable
private fun VibeMusicLyricsAutoReloadEffect(
    viewModel: MainViewModel,
    player: PlayerState,
    showNowPlaying: Boolean,
) {
    val syncedLyricsEnabled by AppSettings.syncedLyrics.collectAsStateWithLifecycle()
    val lyricsSources by AppSettings.lyricsSources.collectAsStateWithLifecycle()
    val lyricsSourceOrder by AppSettings.lyricsSourceOrder.collectAsStateWithLifecycle()
    val prioritizeSyllableSync by AppSettings.prioritizeSyllableSync.collectAsStateWithLifecycle()
    val paxSenixApiKey by AppSettings.paxSenixApiKey.collectAsStateWithLifecycle()
    LaunchedEffect(
        player.song?.videoId,
        player.song?.title,
        player.song?.artist,
        player.durationMs,
        syncedLyricsEnabled,
        lyricsSources,
        lyricsSourceOrder,
        prioritizeSyllableSync,
        paxSenixApiKey,
        showNowPlaying,
        player.isPlaying,
    ) {
        if (!showNowPlaying && !player.isPlaying) return@LaunchedEffect
        player.song?.let {
            viewModel.loadLyrics(
                videoId = it.videoId,
                title = it.title,
                artist = it.artist,
                durationMs = player.durationMs.takeIf { ms -> ms > 0L } ?: it.durationMillis(),
                album = it.albumName,
                localUri = it.localUri,
                skipLyrics = it.isPodcastOrAudiobook,
            )
        }
    }
}

@Stable
internal class VibeMusicDownloadActions(
    val onSearchSourceChange: (SearchSource) -> Unit,
    val onLibraryItemClick: (ShelfItem) -> Unit,
    val startDownload: (List<Song>, DownloadTarget?) -> Unit,
    val downloadSong: (Song) -> Unit,
)

@Composable
internal fun rememberVibeMusicDownloadActions(
    context: Context,
    viewModel: MainViewModel,
    uiState: VibeMusicUiState,
    playback: VibeMusicPlaybackController,
    player: PlayerState,
    scope: CoroutineScope,
    onOpenSpotify: () -> Unit,
): VibeMusicDownloadActions {
    var downloadPending by remember { mutableStateOf<List<Song>>(emptyList()) }
    var downloadPendingFrom by remember { mutableStateOf<DownloadTarget?>(null) }
    val notifyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            com.music.vibe.playback.AlwaysOnMediaNotification.ensureForegroundServiceStarted(context)
        }
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val songs = downloadPending
        val from = downloadPendingFrom
        downloadPending = emptyList()
        downloadPendingFrom = null
        when {
            songs.isEmpty() -> Unit
            granted -> {
                songs.forEach { Downloads.enqueue(context, it, from?.title) }
                if (from != null) Downloads.markRequested(from.id, songs.map { it.videoId })
            }
            else -> Toast
                .makeText(context, context.getString(R.string.storage_required_save), Toast.LENGTH_SHORT)
                .show()
        }
    }
    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.reloadLocalDetail("local:all")
            viewModel.reloadLocalDetail("local:downloads")
            viewModel.loadLibrarySongs()
        } else {
            Toast.makeText(context, context.getString(R.string.storage_required_read), Toast.LENGTH_SHORT).show()
        }
    }
    val mediaPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val onSearchSourceChange: (SearchSource) -> Unit = { source ->
        if (source == SearchSource.LIBRARY && !LocalMediaRepository.hasStoragePermission(context)) {
            mediaPermissionLauncher.launch(mediaPermission)
        }
        viewModel.setSearchSource(source)
    }
    val onLibraryItemClick: (ShelfItem) -> Unit = { item ->
        val videoId = item.videoId
        if (videoId != null && (videoId.startsWith("http://") || videoId.startsWith("https://"))) {
            val song = Song(
                videoId = videoId,
                title = item.title,
                artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                albumId = item.browseId,
                thumbnailUrl = item.thumbnailUrl,
            )
            viewModel.recordPodcastPlay(song)
            playback.playWithResume(
                listOf(song),
                0,
                QueueSource(context.getString(R.string.podcasts), PlaybackSourceType.PODCASTS),
            )
        } else {
            item.browseId?.let { id ->
                if (id == SPOTIFY_BROWSE_ID) {
                    onOpenSpotify()
                    return@let
                }
                if (id == AUDIOBOOKS_BROWSE_ID) {
                    uiState.showAudiobooks = true
                    viewModel.loadAudiobooks(uiState.audiobookQuery.trim().ifEmpty { null })
                    return@let
                }
                if (id.startsWith("itunes:")) {
                    val collectionId = id.removePrefix("itunes:").takeIf { it.isNotBlank() }
                    if (collectionId != null) {
                        uiState.itunesPodcastId = collectionId
                        viewModel.openItunesPodcast(collectionId)
                    }
                    return@let
                }
                if ((id == "local:all" || id == "local:downloads") && !LocalMediaRepository.hasStoragePermission(context)) {
                    mediaPermissionLauncher.launch(mediaPermission)
                }
                viewModel.openDetail(
                    browseId = id,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                )
            }
        }
    }
    val startDownload: (List<Song>, DownloadTarget?) -> Unit = { requested, from ->
        val saved = Downloads.saved.value
        val songs = requested
            .filter { it.videoId !in saved }
            .map { song ->
                val cover = from?.thumbnailUrl
                if (song.thumbnailUrl.isNullOrBlank() && !cover.isNullOrBlank()) {
                    song.copy(thumbnailUrl = cover)
                } else {
                    song
                }
            }
        val blocked = songs.isNotEmpty() && !AppSettings.downloadsAllowedNow
        if (songs.isNotEmpty() && !blocked) {
            val needsStorage = AppSettings.exportDownloads.value && DownloadStore.needsLegacyPermission() &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) != PackageManager.PERMISSION_GRANTED

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }

            if (needsStorage) {
                downloadPending = songs
                downloadPendingFrom = from
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                songs.forEach { Downloads.enqueue(context, it, from?.title) }
                if (from != null) Downloads.markRequested(from.id, songs.map { it.videoId })
            }
        }
        if (from != null && !blocked) {
            Downloads.rememberCollection(from, requested)
            if (!from.thumbnailUrl.isNullOrBlank()) {
                scope.launch(Dispatchers.IO) {
                    MediaTagger.cacheArtwork(context.applicationContext, from.thumbnailUrl)
                        ?.let { Downloads.rememberCollectionArtwork(from.id, it) }
                }
            }
        }
        when {
            blocked -> Toast.makeText(
                context,
                context.getString(R.string.wifi_only_download_refusal),
                Toast.LENGTH_LONG,
            ).show()
            requested.size > 1 -> {
                val message = if (songs.isEmpty()) {
                    context.getString(R.string.already_downloaded)
                } else {
                    context.resources.getQuantityString(
                        R.plurals.downloading_song_count,
                        songs.size,
                        songs.size,
                    )
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val downloadSong: (Song) -> Unit = { song ->
        val withDuration = if (song.durationMillis() <= 0L &&
            player.song?.videoId == song.videoId && player.durationMs > 0L
        ) {
            song.copy(durationText = formatDurationText(player.durationMs))
        } else {
            song
        }
        startDownload(listOf(withDuration), null)
    }
    return VibeMusicDownloadActions(
        onSearchSourceChange = onSearchSourceChange,
        onLibraryItemClick = onLibraryItemClick,
        startDownload = startDownload,
        downloadSong = downloadSong,
    )
}



