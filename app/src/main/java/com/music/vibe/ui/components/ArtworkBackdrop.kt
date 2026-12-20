package com.music.vibe.ui.components

import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import com.music.vibe.data.model.CARD_ART_PX
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.data.model.artworkAt
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.ui.theme.ArtworkPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * In-memory cache of pre-blurred static artwork bitmaps so [ArtworkBackdrop]
 * blurs each cover once off the UI thread and draws a static [ImageBitmap]
 * instead of attaching a live 72dp [android.graphics.RenderEffect] over
 * scrolling lists or sheets.
 */
private object BlurredArtworkCache {
    private const val BLUR_SAMPLE_PX = 48
    private const val BLUR_RADIUS = 7
    private const val BLUR_PASSES = 3

    private val cache = LruCache<String, ImageBitmap>(20)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(key, bitmap) }
    }

    fun blurOnce(source: Bitmap): ImageBitmap {
        val scaled = Bitmap.createBitmap(BLUR_SAMPLE_PX, BLUR_SAMPLE_PX, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(scaled)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
            source,
            null,
            android.graphics.Rect(0, 0, BLUR_SAMPLE_PX, BLUR_SAMPLE_PX),
            paint,
        )
        val w = BLUR_SAMPLE_PX
        val h = BLUR_SAMPLE_PX
        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)

        repeat(BLUR_PASSES) {
            boxBlurHorizontal(pixels, temp, w, h, BLUR_RADIUS)
            boxBlurVertical(temp, pixels, w, h, BLUR_RADIUS)
        }
        scaled.setPixels(pixels, 0, w, 0, 0, w, h)
        return scaled.asImageBitmap()
    }

    /** Linear-time O(W*H) horizontal sliding-window box blur. */
    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val kernel = radius * 2 + 1
        val lastX = w - 1
        for (y in 0 until h) {
            val rowOffset = y * w
            var r = 0
            var g = 0
            var b = 0
            for (k in -radius..radius) {
                val c = src[rowOffset + k.coerceIn(0, lastX)]
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (x in 0 until w) {
                dst[rowOffset + x] = (0xFF shl 24) or ((r / kernel) shl 16) or ((g / kernel) shl 8) or (b / kernel)
                val outC = src[rowOffset + (x - radius).coerceIn(0, lastX)]
                val inC = src[rowOffset + (x + radius + 1).coerceIn(0, lastX)]
                r += ((inC shr 16) and 0xFF) - ((outC shr 16) and 0xFF)
                g += ((inC shr 8) and 0xFF) - ((outC shr 8) and 0xFF)
                b += (inC and 0xFF) - (outC and 0xFF)
            }
        }
    }

    /** Linear-time O(W*H) vertical sliding-window box blur. */
    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val kernel = radius * 2 + 1
        val lastY = h - 1
        for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (k in -radius..radius) {
                val c = src[k.coerceIn(0, lastY) * w + x]
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = (0xFF shl 24) or ((r / kernel) shl 16) or ((g / kernel) shl 8) or (b / kernel)
                val outC = src[(y - radius).coerceIn(0, lastY) * w + x]
                val inC = src[(y + radius + 1).coerceIn(0, lastY) * w + x]
                r += ((inC shr 16) and 0xFF) - ((outC shr 16) and 0xFF)
                g += ((inC shr 8) and 0xFF) - ((outC shr 8) and 0xFF)
                b += (inC and 0xFF) - (outC and 0xFF)
            }
        }
    }
}

/**
 * The colour a surface takes from the artwork it is about: a flat tint
 * everywhere, with the artwork itself blurred once into a cached static
 * bitmap across the top and dissolved down into that tint.
 */
@Composable
fun ArtworkBackdrop(
    palette: ArtworkPalette,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    /** How far down the surface the blurred artwork reaches. */
    washFraction: Float = 0.72f,
    /**
     * The artwork size to fetch; defaults to [ROW_ART_PX] because the backdrop
     * is downsampled to a 48x48 pre-blurred static bitmap anyway.
     */
    artPx: Int = CARD_ART_PX,
) {
    val context = LocalContext.current
    val canBlur = !shouldUsePerformanceTranslucentSurface()

    val fetchUrl = remember(imageUrl, artPx) {
        imageUrl?.artworkAt(minOf(artPx, ROW_ART_PX))
    }
    var blurredBitmap by remember(fetchUrl) {
        mutableStateOf(fetchUrl?.let(BlurredArtworkCache::get))
    }

    LaunchedEffect(fetchUrl, canBlur) {
        if (!canBlur || fetchUrl == null || blurredBitmap != null) return@LaunchedEffect
        val computed = withContext(Dispatchers.Default) {
            BlurredArtworkCache.get(fetchUrl)?.let { return@withContext it }
            val request = ImageRequest.Builder(context)
                .data(fetchUrl)
                .size(Size(64, 64))
                .allowHardware(false)
                .build()
            val result = SingletonImageLoader.get(context).execute(request)
            val rawBitmap = (result as? SuccessResult)?.image?.toBitmap() ?: return@withContext null
            BlurredArtworkCache.blurOnce(rawBitmap).also {
                BlurredArtworkCache.put(fetchUrl, it)
            }
        }
        if (computed != null) {
            blurredBitmap = computed
        }
    }

    Box(modifier.background(palette.background)) {
        val bitmap = blurredBitmap
        if (canBlur && bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(washFraction),
            )
        }
        val isDark = palette.background.luminance() < 0.5f
        val alpha0 = if (isDark) 0.52f else 0.36f
        val alpha1 = if (isDark) 0.68f else 0.55f
        val alpha2 = if (isDark) 0.90f else 0.85f

        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to palette.background.copy(alpha = alpha0),
                        0.20f to palette.background.copy(alpha = alpha1),
                        0.55f to palette.background.copy(alpha = alpha2),
                        washFraction to palette.background,
                    ),
                ),
        )
    }
}
