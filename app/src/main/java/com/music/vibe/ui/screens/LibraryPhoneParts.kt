package com.music.vibe.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.vibe.R
import com.music.vibe.sharedui.resources.Res
import com.music.vibe.sharedui.resources.spotify_logo
import com.music.vibe.data.model.ShelfItem
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.download.Downloads
import com.music.vibe.download.SavedCollection
import com.music.vibe.ui.components.PAGE_GUTTER
import com.music.vibe.ui.components.ReplayCardRowSkeleton
import com.music.vibe.ui.replay.ReplayCardRow
import com.music.vibe.ui.replay.ReplayHeroCard
import com.music.vibe.ui.replay.ReplayStoryPage

/** The Library's way in to LibriVox's public-domain books. */
const val AUDIOBOOKS_BROWSE_ID = "librivox:books"

// The phone's halves of the shared Library page: its list of folders, what
// sits on its "On device" shelf, and the way in to Replay at its head.

/**
 * The phone's folders, drawn as a list under the Replay cards: Downloads and
 * Local Music, Audiobooks, the song cache when Settings has it shown, and the
 * two remote libraries it can reach.
 */
@Composable
fun libraryLinks(): List<LibraryLink> {
    val webdavConfigured by AppSettings.webdavUrl.collectAsStateWithLifecycle()
    val smbHost by AppSettings.smbHost.collectAsStateWithLifecycle()
    val smbShare by AppSettings.smbShare.collectAsStateWithLifecycle()
    val showCacheFolder by AppSettings.showCacheFolder.collectAsStateWithLifecycle()
    val spotifyConnected by AppSettings.spotifySpdcToken.collectAsStateWithLifecycle()
    fun link(icon: ImageVector, title: String, subtitle: String, browseId: String) = LibraryLink(
        item = ShelfItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = null,
            videoId = null,
            browseId = browseId,
        ),
        icon = icon,
    )
    val downloadsLabel = stringResource(R.string.downloads)
    val downloadedSongsLabel = stringResource(R.string.downloaded_songs)
    val localMusicLabel = stringResource(R.string.local_music)
    val audioFilesOnDeviceLabel = stringResource(R.string.audio_files_on_device)
    val audiobooksLabel = stringResource(R.string.audiobooks)
    val audiobooksSubtitleLabel = stringResource(R.string.audiobooks_subtitle)
    val cachedSongsLabel = stringResource(R.string.cached_songs)
    val cachedSongsSubtitleLabel = stringResource(R.string.cached_songs_subtitle)
    val webdavLabel = stringResource(R.string.webdav)
    val webdavSubtitleLabel = stringResource(R.string.webdav_subtitle)
    val smbLabel = stringResource(R.string.smb)
    val smbSubtitleLabel = stringResource(R.string.smb_subtitle)
    val spotifyLabel = stringResource(R.string.spotify)
    val spotifyLibrarySubtitleLabel = stringResource(R.string.spotify_library_subtitle)
    return remember(
        showCacheFolder, webdavConfigured, smbHost, smbShare, spotifyConnected,
        downloadsLabel, downloadedSongsLabel, localMusicLabel, audioFilesOnDeviceLabel,
        audiobooksLabel, audiobooksSubtitleLabel, cachedSongsLabel, cachedSongsSubtitleLabel,
        webdavLabel, webdavSubtitleLabel, smbLabel, smbSubtitleLabel,
        spotifyLabel, spotifyLibrarySubtitleLabel,
    ) {
        listOfNotNull(
            link(
                Icons.Rounded.Download,
                downloadsLabel,
                downloadedSongsLabel,
                "local:downloads",
            ),
            link(
                Icons.Rounded.Folder,
                localMusicLabel,
                audioFilesOnDeviceLabel,
                "local:all",
            ),
            link(
                Icons.Rounded.MenuBook,
                audiobooksLabel,
                audiobooksSubtitleLabel,
                AUDIOBOOKS_BROWSE_ID,
            ),
            link(
                Icons.Rounded.Storage,
                cachedSongsLabel,
                cachedSongsSubtitleLabel,
                CACHE_FOLDER_BROWSE_ID,
            ).takeIf { showCacheFolder },
            link(
                Icons.Rounded.Cloud,
                webdavLabel,
                webdavSubtitleLabel,
                com.music.vibe.data.webdav.WebDavConfig.BROWSE_ID,
            ).takeIf { webdavConfigured.isNotBlank() },
            link(
                Icons.Rounded.Lan,
                smbLabel,
                smbSubtitleLabel,
                com.music.vibe.data.smb.SmbConfig.BROWSE_ID,
            ).takeIf { smbHost.isNotBlank() && smbShare.isNotBlank() },
            link(
                Icons.Rounded.Cloud,
                spotifyLabel,
                spotifyLibrarySubtitleLabel,
                SPOTIFY_BROWSE_ID,
            ).takeIf { spotifyConnected.isNotBlank() }?.copy(logo = Res.drawable.spotify_logo),
        )
    }
}

/**
 * The phone's "On device" shelf: the playlists and albums downloaded whole —
 * the same promise the folders above it make, here, now, without a network.
 * Nothing is truncated: the shelf is a row that scrolls, so "all of them"
 * costs nothing.
 */
@Composable
fun libraryDeviceItems(downloadedReleases: List<SavedCollection>): List<ShelfItem> {
    val downloadedPlaylist = stringResource(R.string.downloaded_playlist)
    return remember(downloadedReleases, downloadedPlaylist) {
        downloadedReleases.map { release ->
            ShelfItem(
                title = release.title,
                subtitle = release.subtitle.ifBlank { if (release.playlist) downloadedPlaylist else "" },
                thumbnailUrl = release.thumbnailUrl,
                videoId = null,
                browseId = Downloads.pageIdFor(release.id),
            )
        }
    }
}

/** The Library row that opens the connected Spotify account; handled by the app, not a browse page. */
const val SPOTIFY_BROWSE_ID = "app:spotify"

/** The Cached songs folder's page id — one of the `local:` device folders. */
const val CACHE_FOLDER_BROWSE_ID = "local:cache"

/**
 * The phone's way in to Replay: its row of headline cards, placeholders for
 * them while the history is read, and nothing at all while there is not yet
 * enough listening to deal them — Settings still opens Replay either way.
 */
@Composable
fun LibraryReplayEntry(
    cards: List<ReplayHeroCard>,
    loading: Boolean,
    holder: String,
    memberSince: String?,
    onOpenReplay: (ReplayStoryPage) -> Unit,
) {
    if (loading) {
        ReplayCardRowSkeleton()
    } else if (cards.isNotEmpty()) {
        ReplayCardRow(
            cards = cards,
            holder = holder,
            memberSince = memberSince,
            onCardClick = onOpenReplay,
            modifier = Modifier.padding(vertical = 6.dp),
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
        )
    }
}
