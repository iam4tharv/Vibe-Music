package com.music.vibe.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.vibe.R
import com.music.vibe.download.DownloadState
import com.music.vibe.download.Downloads

/**
 * The download button on a podcast episode and an audiobook chapter.
 *
 * Each button subscribes only to its own entry via [derivedStateOf] so progress
 * updates on one episode do not recompose the rest of the feed.
 */
@Composable
fun MediaDownloadButton(
    videoId: String,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeState = Downloads.active.collectAsStateWithLifecycle()
    val savedState = Downloads.saved.collectAsStateWithLifecycle()
    val entry by remember(videoId) { derivedStateOf { activeState.value[videoId] } }
    val isSaved by remember(videoId) { derivedStateOf { savedState.value[videoId] != null } }
    when (val state = entry) {
        is DownloadState.Queued -> IconButton(onClick = { Downloads.cancel(videoId) }, modifier = modifier) {
            Icon(
                imageVector = Icons.Rounded.Downloading,
                contentDescription = stringResource(R.string.cancel),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        is DownloadState.Running -> IconButton(onClick = { Downloads.cancel(videoId) }, modifier = modifier) {
            Box(contentAlignment = Alignment.Center) {
                if (state.fraction > 0f) {
                    CircularProgressIndicator(
                        progress = { state.fraction },
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Downloading,
                        contentDescription = stringResource(R.string.download),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        is DownloadState.Failed -> IconButton(onClick = onDownload, modifier = modifier) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = stringResource(R.string.retry),
                tint = MaterialTheme.colorScheme.error,
            )
        }
        null -> if (isSaved) {
            IconButton(onClick = {}, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.DownloadDone,
                    contentDescription = stringResource(R.string.saved_to_downloads),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        } else {
            IconButton(onClick = onDownload, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = stringResource(R.string.download),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
