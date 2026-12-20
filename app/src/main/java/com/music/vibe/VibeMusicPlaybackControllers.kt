package com.music.vibe

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.vibe.data.TrackLog
import com.music.vibe.data.YtMusicRepository
import com.music.vibe.data.bestpart.BestParts
import com.music.vibe.data.innertube.InnertubeParser
import com.music.vibe.data.listentogether.ListenTogether
import com.music.vibe.data.listentogether.partyQueueIndexOf
import com.music.vibe.data.model.BrowseType
import com.music.vibe.data.model.PlaybackSourceType
import com.music.vibe.data.model.QueueTier
import com.music.vibe.data.model.SearchFilter
import com.music.vibe.data.model.SearchResult
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.hasPodcastVideo
import com.music.vibe.data.model.isPodcastOrAudiobook
import com.music.vibe.data.model.isUnresolvedSpotify
import com.music.vibe.data.podcast.PodcastSmartDownload
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.MediaProgress
import com.music.vibe.data.webdav.WebDavConfig
import com.music.vibe.data.webdav.WebDavUploads
import com.music.vibe.download.DownloadTarget
import com.music.vibe.playback.LinkRequest
import com.music.vibe.playback.MusicLink
import com.music.vibe.playback.PlayerState
import com.music.vibe.playback.QueueCoordinator
import com.music.vibe.playback.QueueCoordinator.asQueueEntry
import com.music.vibe.playback.QueueShuffle
import com.music.vibe.playback.QueueSource
import com.music.vibe.playback.beginRadioQueue
import com.music.vibe.playback.commitRadioQueue
import com.music.vibe.playback.fromAutoplay
import com.music.vibe.playback.loadAutoplayTracks
import com.music.vibe.playback.playSongs
import com.music.vibe.playback.smart.VersionAudioAligner
import com.music.vibe.playback.swapToVersion
import com.music.vibe.playback.toMediaItem
import com.music.vibe.playback.toSong
import com.music.vibe.ui.MainViewModel
import com.music.vibe.ui.components.BrowseTarget
import com.music.vibe.ui.components.QueueActionNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val INITIAL_RADIO_TRACKS_COUNT = 24

@Stable
internal class VibeMusicVersionSwitchController(
    private val scope: CoroutineScope,
    private val controllerProvider: () -> MediaController?,
) {
    var convertedFromVideo by mutableStateOf<Song?>(null)
    var convertedAudioId by mutableStateOf<String?>(null)
    var switchingAudioVersion by mutableStateOf(false)
    var keepVideoId by mutableStateOf<String?>(null)
    var convertedFromAudio by mutableStateOf<Song?>(null)
    var convertedVideoId by mutableStateOf<String?>(null)
    var optimisticVersionSong by mutableStateOf<Song?>(null)
    var hasAlternateVersion by mutableStateOf(false)
    var podcastAudioOnlyId by mutableStateOf<String?>(null)
    var podcastForceVideoId by mutableStateOf<String?>(null)

    fun resolveEffectiveSong(
        song: Song,
        preferMusicOnly: Boolean = AppSettings.preferMusicOnly.value,
        podcastVideoEnabled: Boolean = AppSettings.podcastVideoEnabled.value,
    ): Song {
        if (song.isPodcastOrAudiobook) {
            if (!song.hasPodcastVideo) {
                return if (song.isVideo) song.copy(isVideo = false) else song
            }
            val showVideo = when {
                podcastAudioOnlyId == song.videoId -> false
                podcastForceVideoId == song.videoId -> true
                else -> podcastVideoEnabled
            }
            return if (song.isVideo == showVideo) song else song.copy(isVideo = showVideo)
        }
        val candidate = optimisticVersionSong?.takeIf {
            it.videoId == convertedAudioId ||
                it.videoId == convertedVideoId ||
                it.videoId == keepVideoId ||
                it.videoId == YtMusicRepository.cachedAudioVersion(song.videoId)?.videoId ||
                it.videoId == YtMusicRepository.cachedVideoVersion(song.videoId)?.videoId
        } ?: song
        return if (preferMusicOnly &&
            candidate.isVideo &&
            candidate.videoId != keepVideoId &&
            candidate.videoId != convertedVideoId
        ) {
            candidate.copy(isVideo = false, isVideoOrigin = true)
        } else {
            candidate
        }
    }

    fun isAudioVersionForMenu(
        song: Song,
        preferMusicOnly: Boolean = AppSettings.preferMusicOnly.value,
        podcastVideoEnabled: Boolean = AppSettings.podcastVideoEnabled.value,
    ): Boolean {
        if (song.isPodcastOrAudiobook) {
            return !resolveEffectiveSong(song, preferMusicOnly, podcastVideoEnabled).isVideo
        }
        val currentOptimistic = optimisticVersionSong
        return if (currentOptimistic != null) {
            !currentOptimistic.isVideo
        } else {
            (!song.isVideo || (preferMusicOnly && song.videoId != keepVideoId)) &&
                convertedVideoId != song.videoId
        }
    }

    fun switchPodcastToAudio(song: Song) {
        if (!song.hasPodcastVideo) return
        podcastAudioOnlyId = song.videoId
        podcastForceVideoId = null
    }

    fun switchPodcastToVideo(song: Song) {
        if (!song.hasPodcastVideo) return
        podcastForceVideoId = song.videoId
        podcastAudioOnlyId = null
    }

    fun onPodcastVideoSettingChanged(enabled: Boolean) {
        if (enabled) {
            podcastAudioOnlyId = null
        } else {
            podcastForceVideoId = null
        }
    }

    private fun alignmentPending(sourceId: String, targetId: String): Boolean =
        AppSettings.smartVersionAlignment.value &&
            VersionAudioAligner.getCachedOffsetMs(sourceId, targetId) == null

    fun onTrackChanged(videoId: String?) {
        if (podcastAudioOnlyId != videoId) podcastAudioOnlyId = null
        if (podcastForceVideoId != videoId) podcastForceVideoId = null
        if (optimisticVersionSong?.videoId == videoId ||
            (
                optimisticVersionSong != null &&
                    videoId != convertedAudioId &&
                    videoId != convertedVideoId &&
                    videoId != keepVideoId
                )
        ) {
            optimisticVersionSong = null
        }
        if (keepVideoId != videoId) keepVideoId = null
        if (videoId != convertedAudioId) {
            convertedFromVideo = null
            convertedAudioId = null
            switchingAudioVersion = false
        }
        if (videoId != convertedVideoId) {
            convertedFromAudio = null
            convertedVideoId = null
            switchingAudioVersion = false
        }
    }

    suspend fun switchToMusicOnly(song: Song, pauseWhileResolving: Boolean) {
        val c = controllerProvider() ?: return
        val index = c.currentMediaItemIndex
        if (index !in 0 until c.mediaItemCount ||
            c.currentMediaItem?.mediaId != song.videoId ||
            switchingAudioVersion
        ) return

        val resumeAfterResolution = pauseWhileResolving && c.playWhenReady
        switchingAudioVersion = true
        keepVideoId = null
        val holdUntilAligned = AppSettings.smartVersionAlignment.value
        if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = true
        if (pauseWhileResolving) c.pause()
        try {
            TrackLog.d("Player", "audio switch requested for '${song.title}'", song.videoId)
            val audio = runCatching { YtMusicRepository.resolveAudio(song) }.getOrNull()
            val stillCurrent = c.currentMediaItemIndex == index &&
                c.currentMediaItem?.mediaId == song.videoId

            if (audio == null || audio.videoId == song.videoId) {
                TrackLog.w("Player", "audio switch found no distinct official song; using audio-only mode", song.videoId)
                if (stillCurrent) {
                    val audioOnlySameTrack = song.copy(isVideo = false, isVideoOrigin = true)
                    convertedFromVideo = song
                    convertedAudioId = song.videoId
                    optimisticVersionSong = audioOnlySameTrack
                    if (resumeAfterResolution) c.play()
                }
                return
            }
            if (!stillCurrent) {
                TrackLog.d("Player", "audio switch discarded; listener changed track", song.videoId)
                return
            }

            convertedFromVideo = song
            convertedAudioId = audio.videoId
            TrackLog.d("Player", "audio switch applying '${audio.title}' (${audio.videoId})", song.videoId)
            val target = audio.copy(
                isVideo = false,
                isVideoOrigin = true,
                queueTier = song.queueTier,
                queueEntryId = song.queueEntryId,
                radioName = song.radioName,
                playbackSource = song.playbackSource,
                playbackSourceType = song.playbackSourceType,
                playbackSourceId = song.playbackSourceId,
            )
            optimisticVersionSong = target
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            c.swapToVersion(target)
        } finally {
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            switchingAudioVersion = false
        }
    }

    suspend fun switchToVideo(song: Song, pauseWhileResolving: Boolean) {
        val c = controllerProvider() ?: return
        val index = c.currentMediaItemIndex
        if (index !in 0 until c.mediaItemCount ||
            c.currentMediaItem?.mediaId != song.videoId ||
            switchingAudioVersion
        ) return

        val resumeAfterResolution = pauseWhileResolving && c.playWhenReady
        switchingAudioVersion = true
        val holdUntilAligned = AppSettings.smartVersionAlignment.value
        if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = true
        if (pauseWhileResolving) c.pause()
        try {
            TrackLog.d("Player", "video switch requested for '${song.title}'", song.videoId)
            val video = runCatching { YtMusicRepository.resolveVideo(song) }.getOrNull()
            val stillCurrent = c.currentMediaItemIndex == index &&
                c.currentMediaItem?.mediaId == song.videoId

            if (video == null || video.videoId == song.videoId) {
                TrackLog.w("Player", "video switch found no distinct video", song.videoId)
                if (stillCurrent && resumeAfterResolution) c.play()
                return
            }
            if (!stillCurrent) {
                TrackLog.d("Player", "video switch discarded; listener changed track", song.videoId)
                return
            }

            convertedFromAudio = song
            convertedVideoId = video.videoId
            keepVideoId = video.videoId
            TrackLog.d("Player", "video switch applying '${video.title}' (${video.videoId})", song.videoId)
            val target = video.copy(
                queueTier = song.queueTier,
                queueEntryId = song.queueEntryId,
                radioName = song.radioName,
                playbackSource = song.playbackSource,
                playbackSourceType = song.playbackSourceType,
                playbackSourceId = song.playbackSourceId,
            )
            if (!holdUntilAligned || VersionAudioAligner.getCachedOffsetMs(song.videoId, target.videoId) != null) {
                optimisticVersionSong = target
            }
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            c.swapToVersion(target)
        } finally {
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            switchingAudioVersion = false
        }
    }

    fun switchToAudioFromPlayer(song: Song, displayedSong: Song) {
        if (song.isPodcastOrAudiobook || displayedSong.isPodcastOrAudiobook) {
            switchPodcastToAudio(song)
            return
        }
        val c = controllerProvider()
        val originalAudio = convertedFromAudio
        if (originalAudio != null && (
                convertedVideoId == displayedSong.videoId ||
                    convertedVideoId == song.videoId ||
                    convertedVideoId == optimisticVersionSong?.videoId
                )
        ) {
            convertedFromAudio = null
            convertedVideoId = null
            keepVideoId = null
            if (!alignmentPending(song.videoId, originalAudio.videoId)) optimisticVersionSong = originalAudio
            c?.swapToVersion(originalAudio)
        } else {
            keepVideoId = null
            val cached = YtMusicRepository.cachedAudioVersion(displayedSong.videoId)
                ?: YtMusicRepository.cachedAudioVersion(song.videoId)
            if (cached != null && cached.videoId != displayedSong.videoId &&
                !alignmentPending(song.videoId, cached.videoId)
            ) {
                optimisticVersionSong = cached.copy(
                    isVideo = false,
                    isVideoOrigin = true,
                    queueTier = displayedSong.queueTier,
                    queueEntryId = displayedSong.queueEntryId,
                    radioName = displayedSong.radioName,
                    playbackSource = displayedSong.playbackSource,
                    playbackSourceType = displayedSong.playbackSourceType,
                    playbackSourceId = displayedSong.playbackSourceId,
                )
            }
            scope.launch { switchToMusicOnly(displayedSong, pauseWhileResolving = false) }
        }
    }

    fun toggleVersionFromMenu(song: Song) {
        if (song.isPodcastOrAudiobook) {
            if (!song.hasPodcastVideo) return
            val currentlyVideo = resolveEffectiveSong(song).isVideo
            if (currentlyVideo) switchPodcastToAudio(song) else switchPodcastToVideo(song)
            return
        }
        val c = controllerProvider()
        val versionEffectiveSong = resolveEffectiveSong(song)
        val original = convertedFromVideo
        val originalAudio = convertedFromAudio
        when {
            original != null && (
                convertedAudioId == song.videoId ||
                    convertedAudioId == versionEffectiveSong.videoId ||
                    convertedAudioId == optimisticVersionSong?.videoId
                ) -> {
                keepVideoId = original.videoId
                convertedFromVideo = null
                convertedAudioId = null
                if (original.videoId == song.videoId) {
                    optimisticVersionSong = original
                } else {
                    if (!alignmentPending(song.videoId, original.videoId)) optimisticVersionSong = original
                    c?.swapToVersion(original)
                }
            }
            !versionEffectiveSong.isVideo && song.isVideo -> {
                keepVideoId = song.videoId
                convertedFromVideo = null
                convertedAudioId = null
                optimisticVersionSong = song
            }
            originalAudio != null && (
                convertedVideoId == song.videoId ||
                    convertedVideoId == versionEffectiveSong.videoId ||
                    convertedVideoId == optimisticVersionSong?.videoId
                ) -> {
                convertedFromAudio = null
                convertedVideoId = null
                keepVideoId = null
                if (!alignmentPending(song.videoId, originalAudio.videoId)) optimisticVersionSong = originalAudio
                c?.swapToVersion(originalAudio)
            }
            versionEffectiveSong.isVideo -> {
                keepVideoId = null
                val cached = YtMusicRepository.cachedAudioVersion(song.videoId)
                    ?: YtMusicRepository.cachedAudioVersion(versionEffectiveSong.videoId)
                if (cached != null && cached.videoId != song.videoId &&
                    !alignmentPending(song.videoId, cached.videoId)
                ) {
                    optimisticVersionSong = cached.copy(
                        isVideo = false,
                        isVideoOrigin = true,
                        queueTier = song.queueTier,
                        queueEntryId = song.queueEntryId,
                        radioName = song.radioName,
                        playbackSource = song.playbackSource,
                        playbackSourceType = song.playbackSourceType,
                        playbackSourceId = song.playbackSourceId,
                    )
                }
                scope.launch { switchToMusicOnly(song, pauseWhileResolving = false) }
            }
            else -> {
                val cached = YtMusicRepository.cachedVideoVersion(song.videoId)
                    ?: YtMusicRepository.cachedVideoVersion(versionEffectiveSong.videoId)
                if (cached != null && cached.videoId != song.videoId &&
                    !alignmentPending(song.videoId, cached.videoId)
                ) {
                    keepVideoId = cached.videoId
                    optimisticVersionSong = cached.copy(
                        queueTier = song.queueTier,
                        queueEntryId = song.queueEntryId,
                        radioName = song.radioName,
                        playbackSource = song.playbackSource,
                        playbackSourceType = song.playbackSourceType,
                        playbackSourceId = song.playbackSourceId,
                    )
                }
                scope.launch { switchToVideo(song, pauseWhileResolving = false) }
            }
        }
    }
}

@Composable
internal fun rememberVibeMusicVersionSwitchController(
    scope: CoroutineScope,
    controller: MediaController?,
    player: PlayerState,
    inParty: Boolean,
): VibeMusicVersionSwitchController {
    val controllerRef = remember { arrayOf<MediaController?>(null) }
    controllerRef[0] = controller
    val versionSwitch = remember(scope) {
        VibeMusicVersionSwitchController(
            scope = scope,
            controllerProvider = { controllerRef[0] },
        )
    }
    val preferMusicOnly by AppSettings.preferMusicOnly.collectAsStateWithLifecycle()
    val podcastVideoEnabled by AppSettings.podcastVideoEnabled.collectAsStateWithLifecycle()

    LaunchedEffect(player.song?.videoId) {
        versionSwitch.onTrackChanged(player.song?.videoId)
    }

    LaunchedEffect(podcastVideoEnabled) {
        versionSwitch.onPodcastVideoSettingChanged(podcastVideoEnabled)
    }

    LaunchedEffect(player.song?.videoId, preferMusicOnly) {
        val song = player.song ?: return@LaunchedEffect
        if (song.isPodcastOrAudiobook) return@LaunchedEffect
        if (preferMusicOnly && song.isVideo && song.videoId != versionSwitch.keepVideoId) {
            versionSwitch.switchToMusicOnly(song, pauseWhileResolving = true)
        }
    }

    LaunchedEffect(
        player.song?.videoId,
        player.song?.podcastVideoUrl,
        player.song?.isVideoOrigin,
        versionSwitch.convertedAudioId,
        versionSwitch.convertedVideoId,
        preferMusicOnly,
        podcastVideoEnabled,
        inParty,
    ) {
        val song = player.song
        if (song == null || inParty) {
            versionSwitch.hasAlternateVersion = false
            return@LaunchedEffect
        }
        if (song.isPodcastOrAudiobook) {
            versionSwitch.hasAlternateVersion = song.hasPodcastVideo
            return@LaunchedEffect
        }
        if ((versionSwitch.convertedFromVideo != null && versionSwitch.convertedAudioId == song.videoId) ||
            (versionSwitch.convertedFromAudio != null && versionSwitch.convertedVideoId == song.videoId) ||
            (preferMusicOnly && song.isVideo)
        ) {
            versionSwitch.hasAlternateVersion = true
            return@LaunchedEffect
        }
        versionSwitch.hasAlternateVersion = false
        val exists = withContext(Dispatchers.IO) {
            if (song.isVideo) {
                runCatching {
                    val resolved = YtMusicRepository.resolveAudio(song)
                    resolved.videoId != song.videoId
                }.getOrDefault(false)
            } else {
                runCatching {
                    YtMusicRepository.resolveVideo(song) != null
                }.getOrDefault(false)
            }
        }
        if (player.song.videoId == song.videoId) {
            versionSwitch.hasAlternateVersion = exists
        }
    }

    return versionSwitch
}

@Stable
internal class VibeMusicPlaybackController(
    private val context: Context,
    private val viewModel: MainViewModel,
    private val scope: CoroutineScope,
    private val controllerProvider: () -> MediaController?,
    private val playerProvider: () -> PlayerState,
    private val detailBrowseIdProvider: () -> String?,
    private val downloadIdFor: (String?) -> String?,
    private val openSongMenu: (Song) -> Unit,
    private val openBrowseMenu: (BrowseTarget) -> Unit,
    private val queueLabelProvider: () -> String,
    private val hostOnlyMessageProvider: () -> String,
) {
    var queueNotice by mutableStateOf<QueueActionNotice?>(null)
    private var queueNoticeId by mutableIntStateOf(0)
    var queueConflictPrompt by mutableStateOf<Triple<Song, QueueSource, Int>?>(null)
    var activeRadioSeed by mutableStateOf<Pair<String, String>?>(null)
    private var playRequestGeneration by mutableIntStateOf(0)
    private var bestPartPlayJob by mutableStateOf<Job?>(null)

    val showQueueNotice: (String) -> Unit = { message ->
        queueNoticeId += 1
        queueNotice = QueueActionNotice(queueNoticeId, message)
    }

    val showHostOnlyNotice: () -> Unit = {
        showQueueNotice(hostOnlyMessageProvider())
    }

    val refusedByHost: () -> Boolean = {
        val locked = ListenTogether.state.value.controlsLocked
        if (locked) showHostOnlyNotice()
        locked
    }

    val togglePlayPause: () -> Unit = {
        controllerProvider()?.let { c ->
            val party = ListenTogether.state.value
            if (party.controlsLocked && !party.playback.isPlaying && !c.isPlaying) {
                showHostOnlyNotice()
            } else if (c.isPlaying) {
                c.pause()
            } else {
                c.play()
            }
        }
    }

    fun uploadToWebDav(songs: List<Song>) {
        scope.launch {
            val summary = WebDavUploads.upload(context, songs)
            if (summary.total > 0) {
                showQueueNotice(
                    context.getString(
                        R.string.webdav_upload_summary,
                        summary.uploaded,
                        summary.skipped,
                        summary.failed,
                    ),
                )
            }
            if (summary.uploaded > 0 && detailBrowseIdProvider() == WebDavConfig.BROWSE_ID) {
                viewModel.reloadLocalDetail(WebDavConfig.BROWSE_ID)
            }
        }
    }

    val playFrom: (List<Song>, Int, QueueSource) -> Unit = playFrom@{ allSongs, allIndex, source ->
        if (allSongs.getOrNull(allIndex)?.isUnresolvedSpotify == true) return@playFrom
        val songs = allSongs.filterNot { it.isUnresolvedSpotify }
        val index = songs.indexOf(allSongs.getOrNull(allIndex)).coerceAtLeast(0)
        playRequestGeneration++
        activeRadioSeed = null
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controllerProvider() ?: return@launch
            val player = playerProvider()
            val currentTimeline = player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            val currentIndex = c.currentMediaItemIndex

            if (ListenTogether.state.value.inParty) {
                val selectedSong = songs.getOrNull(index) ?: return@launch
                val party = ListenTogether.state.value
                val partyQueue = party.queue.items
                val partyIndex = partyQueueIndexOf(party.queue, party.playback, party.playback.track?.videoId)
                val upcomingPartyTracks = if (partyIndex >= 0) {
                    partyQueue.drop(partyIndex + 1)
                } else {
                    emptyList()
                }
                val timeline = QueueCoordinator.buildPartyPlaybackQueue(
                    tappedSong = selectedSong,
                    source = source,
                    upcomingPartyTracks = upcomingPartyTracks,
                )
                c.playSongs(timeline, 0)
            } else {
                val result = QueueCoordinator.buildContextQueue(
                    currentTimeline = currentTimeline,
                    currentIndex = currentIndex,
                    newContextSongs = songs,
                    selectedIndex = index,
                    contextSource = source,
                )
                c.playSongs(result.timeline, result.startIndex)
            }
        }
    }

    val play: (List<Song>, Int) -> Unit = { songs, index ->
        val first = songs.getOrNull(index)
        val source = QueueSource(
            title = first?.playbackSource ?: first?.albumName ?: queueLabelProvider(),
            type = first?.playbackSourceType ?: PlaybackSourceType.QUEUE,
            id = first?.playbackSourceId,
        )
        playFrom(songs, index, source)
    }

    val playWithResume: (List<Song>, Int, QueueSource?) -> Unit = { songs, index, source ->
        val song = songs.getOrNull(index)
        if (source != null) playFrom(songs, index, source) else play(songs, index)
        if (song != null) {
            val pos = MediaProgress.positionMs(song.videoId)
            val listened = MediaProgress.isListened(song.videoId)
            if (pos > 0L && !listened) {
                scope.launch {
                    delay(1_200)
                    controllerProvider()?.let { c ->
                        if (c.currentMediaItem?.mediaId == song.videoId) {
                            c.seekTo(c.currentMediaItemIndex, pos)
                        }
                    }
                }
            }
        }
    }

    fun smartDownloadPodcast(
        anchor: Song?,
        openShowId: String?,
        startDownload: (List<Song>, DownloadTarget?) -> Unit,
    ) {
        val feed = (viewModel.itunesEpisodes.value as? com.music.vibe.data.model.UiState.Success)?.data.orEmpty()
        val played = (listOfNotNull(anchor) + viewModel.playedEpisodes()).distinctBy { it.videoId }
        val picked = PodcastSmartDownload.select(
            episodes = feed,
            played = played,
        )
        if (picked.isNotEmpty()) {
            startDownload(picked, null)
            Toast.makeText(
                context,
                context.getString(R.string.smart_download_started, picked.size),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val playFromBestPart: (Song) -> Unit = { target ->
        bestPartPlayJob?.cancel()
        bestPartPlayJob = scope.launch {
            if (refusedByHost()) return@launch
            val resolvedLyricsMs = BestParts.resolveForPlay(target)
            val audioStartMs = resolvedLyricsMs?.let {
                (it + AppSettings.lyricsOffsetMs.value.toLong()).coerceAtLeast(0L)
            }
            if (audioStartMs == null) {
                Toast.makeText(
                    context,
                    context.getString(R.string.best_part_not_found, target.title),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            val startPos = audioStartMs ?: 0L
            val c = controllerProvider() ?: return@launch
            if (c.currentMediaItem?.mediaId == target.videoId) {
                c.seekTo(startPos)
                if (!c.isPlaying) c.play()
                return@launch
            }
            val source = QueueSource(
                title = target.playbackSource ?: target.albumName ?: queueLabelProvider(),
                type = target.playbackSourceType ?: PlaybackSourceType.QUEUE,
                id = target.playbackSourceId,
            )
            val player = playerProvider()
            val currentTimeline = player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            val currentIndex = c.currentMediaItemIndex
            if (ListenTogether.state.value.inParty) {
                val party = ListenTogether.state.value
                val partyQueue = party.queue.items
                val partyIndex = partyQueueIndexOf(party.queue, party.playback, party.playback.track?.videoId)
                val upcomingPartyTracks = if (partyIndex >= 0) partyQueue.drop(partyIndex + 1) else emptyList()
                val timeline = QueueCoordinator.buildPartyPlaybackQueue(
                    tappedSong = target,
                    source = source,
                    upcomingPartyTracks = upcomingPartyTracks,
                )
                c.playSongs(timeline, 0, startPositionMs = startPos)
            } else {
                val result = QueueCoordinator.buildContextQueue(
                    currentTimeline = currentTimeline,
                    currentIndex = currentIndex,
                    newContextSongs = listOf(target),
                    selectedIndex = 0,
                    contextSource = source,
                )
                c.playSongs(result.timeline, result.startIndex, startPositionMs = startPos)
            }
        }
    }

    val playOneOff: (Song, QueueSource, Boolean) -> Unit = { song, source, preserveQueue ->
        playRequestGeneration++
        activeRadioSeed = null
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controllerProvider() ?: return@launch
            val player = playerProvider()
            val currentTimeline = player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            val currentIndex = c.currentMediaItemIndex
            val oneOffQueue = if (preserveQueue) {
                QueueCoordinator.buildOneOffQueue(
                    currentTimeline = currentTimeline,
                    currentIndex = currentIndex,
                    tappedSong = song,
                    source = source,
                )
            } else {
                listOf(
                    song.copy(
                        playbackSource = source.title,
                        playbackSourceType = source.type,
                        playbackSourceId = source.id,
                    ).asQueueEntry(QueueTier.CONTEXT),
                )
            }
            c.playSongs(oneOffQueue, 0)
        }
    }

    val playRadio: (Song, QueueSource) -> Unit = { song, source ->
        val c = controllerProvider()
        val player = playerProvider()
        val currentTimeline = if (c != null) {
            player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
        } else {
            emptyList()
        }
        val currentIndex = c?.currentMediaItemIndex ?: -1
        val upcomingCount = QueueCoordinator.upcomingUserQueue(currentTimeline, currentIndex).size
        if (upcomingCount >= 3) {
            queueConflictPrompt = Triple(song, source, upcomingCount)
        } else {
            playOneOff(song, source, true)
        }
    }

    val startRadio: (Song) -> Unit = { song ->
        val originalController = controllerProvider()
        if (originalController != null && !refusedByHost()) {
            val request = ++playRequestGeneration
            val originalManualQueue = (0 until originalController.mediaItemCount)
                .map { originalController.getMediaItemAt(it) }
                .filterNot { it.fromAutoplay }
                .map { it.mediaId }
            scope.launch {
                val seed = song.copy(
                    radioName = song.title,
                    playbackSource = song.title,
                    playbackSourceType = PlaybackSourceType.SHARED_LINK,
                    playbackSourceId = song.videoId,
                )
                val related = loadAutoplayTracks(
                    existing = listOf(seed),
                    seedSong = seed,
                    limit = INITIAL_RADIO_TRACKS_COUNT,
                ).getOrElse {
                    if (request == playRequestGeneration) {
                        Toast.makeText(context, R.string.couldnt_load_tracks, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                if (related.isEmpty()) {
                    if (request == playRequestGeneration) {
                        Toast.makeText(context, R.string.couldnt_load_tracks, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val activeController = controllerProvider() ?: return@launch
                val activeManualQueue = (0 until activeController.mediaItemCount)
                    .map { activeController.getMediaItemAt(it) }
                    .filterNot { it.fromAutoplay }
                    .map { it.mediaId }
                if (request != playRequestGeneration || activeManualQueue != originalManualQueue) {
                    return@launch
                }
                activeController.beginRadioQueue()
                val currentIndex = activeController.currentMediaItemIndex
                val currentItem = activeController.currentMediaItem
                if (currentIndex >= 0 && currentItem?.mediaId == song.videoId) {
                    if (currentIndex + 1 < activeController.mediaItemCount) {
                        activeController.removeMediaItems(currentIndex + 1, activeController.mediaItemCount)
                    }
                    if (currentIndex > 0) activeController.removeMediaItems(0, currentIndex)
                    activeController.addMediaItems(1, related.map { it.toMediaItem() })
                    activeRadioSeed = song.videoId to song.title
                } else {
                    activeRadioSeed = null
                    activeController.playSongs(listOf(seed) + related, 0)
                }
                activeController.commitRadioQueue()
                Toast.makeText(
                    context,
                    context.getString(R.string.radio_started, song.title),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun enqueueSingle(song: Song, isNext: Boolean) {
        scope.launch {
            if (refusedByHost()) return@launch
            controllerProvider()?.let { c ->
                if (ListenTogether.state.value.inParty) {
                    val upcoming = (c.mediaItemCount - (c.currentMediaItemIndex + 1)).coerceAtLeast(0)
                    if (upcoming >= 25) {
                        showQueueNotice(context.getString(R.string.party_queue_full, 25))
                        return@launch
                    }
                }
                val player = playerProvider()
                val current = c.currentMediaItem?.toSong()
                val timeline = player.queue.takeIf { q -> q.size == c.mediaItemCount }
                    ?: (0 until c.mediaItemCount).map { idx -> c.getMediaItemAt(idx).toSong() }
                val at = QueueCoordinator.findUserQueueInsertionIndex(
                    timeline = timeline,
                    currentIndex = c.currentMediaItemIndex,
                    isNext = isNext,
                )
                val queued = song.copy(
                    radioName = current?.radioName,
                    playbackSource = current?.playbackSource ?: queueLabelProvider(),
                    playbackSourceType = current?.playbackSourceType ?: PlaybackSourceType.QUEUE,
                    playbackSourceId = current?.playbackSourceId,
                ).asQueueEntry(QueueTier.USER_QUEUE)
                c.addMediaItem(at, queued.toMediaItem())
                showQueueNotice(
                    context.getString(
                        if (isNext) R.string.song_will_play_next else R.string.song_added_to_queue,
                    ),
                )
            }
        }
    }

    val addToQueue: (Song) -> Unit = { song -> enqueueSingle(song, isNext = false) }
    val playNext: (Song) -> Unit = { song -> enqueueSingle(song, isNext = true) }
    val onSongSwipe: (Song) -> Unit = { song ->
        if (AppSettings.swipeToPlayNext.value) playNext(song) else addToQueue(song)
    }

    fun openByName(
        browseId: String?,
        name: String,
        subtitle: String?,
        type: BrowseType,
        artwork: String? = null,
    ) {
        if (browseId != null) {
            val credit = subtitle ?: context.getString(
                if (type == BrowseType.ARTIST) R.string.artist else R.string.album,
            )
            viewModel.openDetail(browseId, name, credit, artwork, type)
            return
        }
        scope.launch {
            val filter = if (type == BrowseType.ARTIST) SearchFilter.ARTISTS else SearchFilter.ALBUMS
            val query = listOfNotNull(name, subtitle).joinToString(" ")
            val hit = YtMusicRepository.search(query, filter).getOrNull()
                ?.filterIsInstance<SearchResult.Browse>()
                ?.firstOrNull()
                ?.item
            if (hit == null) {
                Toast.makeText(
                    context,
                    context.getString(R.string.couldnt_find, name),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                viewModel.openDetail(
                    hit.browseId,
                    hit.title,
                    hit.subtitle,
                    hit.thumbnailUrl ?: artwork,
                    hit.type,
                )
            }
        }
    }

    val queueSongs: (List<Song>, Boolean) -> Unit = { songs, next ->
        if (songs.isNotEmpty()) {
            scope.launch {
                if (refusedByHost()) return@launch
                val c = controllerProvider()
                if (c == null || c.mediaItemCount == 0) {
                    play(songs, 0)
                } else {
                    val toAdd = if (ListenTogether.state.value.inParty) {
                        val upcoming = (c.mediaItemCount - (c.currentMediaItemIndex + 1)).coerceAtLeast(0)
                        val slotsLeft = (25 - upcoming).coerceAtLeast(0)
                        if (slotsLeft <= 0) {
                            showQueueNotice(context.getString(R.string.party_queue_full, 25))
                            return@launch
                        }
                        songs.take(slotsLeft)
                    } else {
                        songs
                    }
                    val player = playerProvider()
                    val timeline = player.queue.takeIf { q -> q.size == c.mediaItemCount }
                        ?: (0 until c.mediaItemCount).map { idx -> c.getMediaItemAt(idx).toSong() }
                    val at = QueueCoordinator.findUserQueueInsertionIndex(
                        timeline = timeline,
                        currentIndex = c.currentMediaItemIndex,
                        isNext = next,
                    )
                    val current = c.currentMediaItem?.toSong()
                    c.addMediaItems(
                        at,
                        toAdd.map {
                            it.copy(
                                radioName = current?.radioName,
                                playbackSource = current?.playbackSource ?: queueLabelProvider(),
                                playbackSourceType = current?.playbackSourceType
                                    ?: PlaybackSourceType.QUEUE,
                                playbackSourceId = current?.playbackSourceId,
                            ).asQueueEntry(QueueTier.USER_QUEUE).toMediaItem()
                        },
                    )
                    val message = context.resources.getQuantityString(
                        if (next) R.plurals.songs_will_play_next else R.plurals.songs_added_to_queue,
                        toAdd.size,
                        toAdd.size,
                    )
                    showQueueNotice(message)
                }
            }
        }
    }

    val addSongsToQueue: (List<Song>) -> Unit = { songs -> queueSongs(songs, false) }
    val playSongsNext: (List<Song>) -> Unit = { songs -> queueSongs(songs, true) }

    val onBrowseLongPress: (ShelfItem) -> Unit = { item ->
        val id = item.browseId
        val type = id?.let { viewModel.browseTypeOf(it) }
        if (id != null && type != BrowseType.ARTIST) {
            openBrowseMenu(
                BrowseTarget(
                    browseId = id,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    type = type ?: BrowseType.OTHER,
                    downloadId = downloadIdFor(id),
                ),
            )
        }
    }

    val shelfSong: (ShelfItem) -> Song? = { item ->
        item.videoId?.let { videoId ->
            Song(
                videoId = videoId,
                title = item.title,
                artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                thumbnailUrl = item.thumbnailUrl,
            )
        }
    }

    val onShelfLongPress: (ShelfItem) -> Unit = { item ->
        val song = shelfSong(item)
        if (song != null) openSongMenu(song) else onBrowseLongPress(item)
    }

    val withBrowseSongs: (BrowseTarget, (List<Song>) -> Unit) -> Unit = { target, action ->
        val stamp: (List<Song>) -> Unit = { songs ->
            action(
                songs.map { song ->
                    song.copy(
                        albumName = if (target.type == BrowseType.ALBUM) {
                            song.albumName ?: target.title
                        } else {
                            song.albumName
                        },
                        playbackSource = target.title,
                        playbackSourceType = PlaybackSourceType.BROWSE,
                        playbackSourceId = target.browseId,
                    )
                },
            )
        }
        when {
            target.songs.isNotEmpty() -> stamp(target.songs)
            target.browseId == null ->
                Toast.makeText(context, context.getString(R.string.no_tracks_here), Toast.LENGTH_SHORT).show()
            else -> viewModel.collectSongs(target.browseId, target.thumbnailUrl) { result ->
                result.fold(
                    onSuccess = stamp,
                    onFailure = {
                        val message = it.message ?: context.getString(R.string.couldnt_load_tracks)
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}

@Composable
internal fun rememberVibeMusicPlaybackController(
    context: Context,
    viewModel: MainViewModel,
    scope: CoroutineScope,
    controller: MediaController?,
    player: PlayerState,
    detailBrowseId: String?,
    downloadIdFor: (String?) -> String?,
    openSongMenu: (Song) -> Unit,
    openBrowseMenu: (BrowseTarget) -> Unit,
    queueLabel: String,
): VibeMusicPlaybackController {
    val hostOnlyMessage = stringResource(R.string.listen_together_host_only_notice)
    val controllerRef = remember { arrayOf<MediaController?>(null) }
    val playerRef = remember { arrayOf(player) }
    val detailBrowseIdRef = remember { arrayOf<String?>(null) }
    val downloadIdRef = remember { arrayOf(downloadIdFor) }
    val queueLabelRef = remember { arrayOf(queueLabel) }
    val hostOnlyRef = remember { arrayOf(hostOnlyMessage) }
    controllerRef[0] = controller
    playerRef[0] = player
    detailBrowseIdRef[0] = detailBrowseId
    downloadIdRef[0] = downloadIdFor
    queueLabelRef[0] = queueLabel
    hostOnlyRef[0] = hostOnlyMessage

    val playback = remember(context, viewModel, scope) {
        VibeMusicPlaybackController(
            context = context,
            viewModel = viewModel,
            scope = scope,
            controllerProvider = { controllerRef[0] },
            playerProvider = { playerRef[0] },
            detailBrowseIdProvider = { detailBrowseIdRef[0] },
            downloadIdFor = { downloadIdRef[0](it) },
            openSongMenu = openSongMenu,
            openBrowseMenu = openBrowseMenu,
            queueLabelProvider = { queueLabelRef[0] },
            hostOnlyMessageProvider = { hostOnlyRef[0] },
        )
    }

    LaunchedEffect(playback.queueNotice?.id) {
        val shown = playback.queueNotice ?: return@LaunchedEffect
        delay(3_000)
        if (playback.queueNotice?.id == shown.id) playback.queueNotice = null
    }

    LaunchedEffect(player.song?.videoId) {
        if (playback.activeRadioSeed?.first != player.song?.videoId) {
            playback.activeRadioSeed = null
        }
    }

    return playback
}

@Composable
internal fun VibeMusicExternalLinkEffect(
    context: Context,
    viewModel: MainViewModel,
    controller: MediaController?,
    playback: VibeMusicPlaybackController,
    sharedLinkLabel: String,
    searchLabel: String,
    dismissPlayer: () -> Unit,
    onSelectSearchTab: () -> Unit,
) {
    val linkRequest by MusicLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(linkRequest, controller) {
        val request = linkRequest ?: return@LaunchedEffect
        val session = controller ?: return@LaunchedEffect
        when (request) {
            is LinkRequest.Track -> {
                val song = YtMusicRepository.trackLinks(request.videoId).getOrNull()
                if (song == null) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.couldnt_open_link),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    playback.playRadio(
                        song,
                        QueueSource(sharedLinkLabel, PlaybackSourceType.SHARED_LINK, song.videoId),
                    )
                }
            }
            is LinkRequest.Page -> {
                dismissPlayer()
                viewModel.openDetail(request.browseId, title = "")
            }
            is LinkRequest.Search -> {
                val songs = if (!request.play) null else {
                    YtMusicRepository.search(request.query, SearchFilter.SONGS).getOrNull()
                        ?.filterIsInstance<SearchResult.Track>()
                }
                val top = songs?.firstOrNull()?.song
                if (top != null) {
                    playback.playRadio(top, QueueSource(searchLabel, PlaybackSourceType.SEARCH))
                } else {
                    dismissPlayer()
                    onSelectSearchTab()
                    viewModel.searchFor(request.query)
                }
            }
            LinkRequest.Resume -> if (session.mediaItemCount > 0) session.play()
        }
        MusicLink.handled()
    }
}
