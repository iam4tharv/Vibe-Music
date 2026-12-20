package com.music.vibe.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.music.vibe.data.model.NOTIFICATION_ART_PX
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.guava.future
import java.io.IOException

/**
 * Media3 [BitmapLoader] backed by the app's shared Coil [SingletonImageLoader].
 *
 * Replaces Media3's default `DataSourceBitmapLoader` (`HttpURLConnection`) so
 * media notifications and legacy sessions share the UI's OkHttp stack, 200 MB
 * disk cache, WebDAV/SMB fetchers, and gracefully fall back when a resized
 * YouTube/Google artwork URL returns HTTP 400.
 */
@OptIn(UnstableApi::class)
internal class CoilBitmapLoader(
    context: Context,
) : BitmapLoader {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun supportsMimeType(mimeType: String): Boolean =
        Util.isBitmapFactorySupportedMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        scope.future {
            BitmapFactory.decodeByteArray(data, 0, data.size)
                ?: throw IOException("Could not decode notification artwork bytes (${data.size} bytes)")
        }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        scope.future {
            val candidates = buildCandidateUris(uri)
            var lastError: Throwable? = null
            for (candidate in candidates) {
                val request = ImageRequest.Builder(appContext)
                    .data(candidate)
                    .size(NOTIFICATION_ART_PX)
                    .allowHardware(false)
                    .build()
                when (val result = SingletonImageLoader.get(appContext).execute(request)) {
                    is SuccessResult -> return@future result.image.toBitmap()
                    is ErrorResult -> lastError = result.throwable
                }
            }
            throw IOException(
                "Could not load notification artwork: ${lastError?.message ?: "unknown error"}",
                lastError,
            )
        }

    internal companion object {
        /**
         * Returns ordered URI candidates to try for [uri].
         *
         * If a Google `lh3.googleusercontent.com` / `yt3.ggpht.com` URL fails
         * (e.g. HTTP 400 from incompatible crop flags after size substitution),
         * retries with a clean `=s544` parameter and then the bare base URL.
         * If an `i.ytimg.com` URL fails (e.g. expired `?sqp=...` signature),
         * retries without its query string.
         */
        fun buildCandidateUris(uri: Uri): List<Uri> {
            val raw = uri.toString()
            if (raw.isBlank()) return listOf(uri)
            val result = linkedSetOf(uri)
            val host = uri.host?.lowercase().orEmpty()
            when {
                host.endsWith("googleusercontent.com") || host.endsWith("ggpht.com") -> {
                    val eqIdx = raw.lastIndexOf('=')
                    if (eqIdx > raw.lastIndexOf('/')) {
                        val base = raw.substring(0, eqIdx)
                        result.add(Uri.parse("$base=s$NOTIFICATION_ART_PX"))
                        result.add(Uri.parse(base))
                    }
                }
                host.endsWith("ytimg.com") -> {
                    val qIdx = raw.indexOf('?')
                    if (qIdx > 0) {
                        result.add(Uri.parse(raw.substring(0, qIdx)))
                    }
                }
            }
            return result.toList()
        }
    }
}
