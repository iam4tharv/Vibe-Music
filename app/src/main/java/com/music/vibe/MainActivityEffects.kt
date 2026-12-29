package com.music.vibe

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.vibe.data.LocalMediaRepository
import com.music.vibe.data.innertube.InnertubeParser
import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.durationMillis
import com.music.vibe.data.model.isPodcastOrAudiobook
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.spotify.LocalPlaylistStore
import com.music.vibe.data.spotify.SpotifyImportManager
import com.music.vibe.data.spotify.SpotifyImportState
import com.music.vibe.download.DownloadStore
import com.music.vibe.download.DownloadTarget
import com.music.vibe.download.Downloads
import com.music.vibe.download.MediaTagger
import com.music.vibe.playback.PlayerState
import com.music.vibe.playback.QueueSource
import com.music.vibe.ui.MainViewModel
import com.music.vibe.ui.SearchSource
import com.music.vibe.ui.screens.AUDIOBOOKS_BROWSE_ID
import com.music.vibe.ui.screens.CACHE_FOLDER_BROWSE_ID
import com.music.vibe.ui.screens.SPOTIFY_BROWSE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Side-effect composables and download/permission action holders extracted from
 * [MainActivity] to keep the activity root focused on shell composition and navigation.
 */
@Composable
internal fun VibeMusicLocalDetailReloadEffects(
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
                LocalPlaylistStore.getPlaylist(open) != null)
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
internal fun VibeMusicSpotifyImportEffect(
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
internal fun VibeMusicLyricsAutoReloadEffect(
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
