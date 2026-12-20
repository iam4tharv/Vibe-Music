package com.music.vibe.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.data.model.Song
import com.music.vibe.data.model.artworkAt
import com.music.vibe.ui.graphics.forHardwareDisplay
import com.music.vibe.ui.player.rememberRemoteArtworkUrl

/**
 * Remembers a Coil [ImageRequest] constrained to the exact display [sizePx],
 * with hardware bitmaps enabled (`allowHardware(true)` on Android), lower-resolution
 * thumbnail URL hints (`w<sizePx>-h<sizePx>`) for lists/cards, and crossfade
 * enabled only on small list items (`sizePx <= ROW_ART_PX`).
 *
 * Remembering the [ImageRequest] avoids creating a new request instance on
 * recomposition (since [ImageRequest] does not implement value equality on its
 * size resolver).
 */
@Composable
fun rememberSizedArtworkRequest(
    url: String?,
    sizePx: Int = ROW_ART_PX,
    crossfadeSmallOnly: Boolean = true,
): ImageRequest? {
    val context = LocalPlatformContext.current
    val sizedUrl = remember(url, sizePx) { url.artworkAt(sizePx) }
    return remember(context, sizedUrl, sizePx, crossfadeSmallOnly) {
        sizedUrl?.let { targetUrl ->
            ImageRequest.Builder(context)
                .data(targetUrl)
                .size(sizePx)
                .forHardwareDisplay()
                .crossfade(if (crossfadeSmallOnly && sizePx <= ROW_ART_PX) 100 else 0)
                .build()
        }
    }
}

/**
 * Convenience overload for a [Song] that resolves remote fallback artwork first
 * and returns a sized, hardware-backed [ImageRequest] at [sizePx].
 */
@Composable
fun rememberSongArtworkRequest(
    song: Song,
    sizePx: Int = ROW_ART_PX,
    crossfadeSmallOnly: Boolean = true,
): ImageRequest? {
    val resolvedUrl = rememberRemoteArtworkUrl(song)
    return rememberSizedArtworkRequest(
        url = resolvedUrl,
        sizePx = sizePx,
        crossfadeSmallOnly = crossfadeSmallOnly,
    )
}
