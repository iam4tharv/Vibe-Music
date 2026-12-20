package com.music.vibe.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.abs

/**
 * Neon accent palette derived from a track's artwork.
 *
 * **No new allocations in draw:** every gradient [Brush] exposed by this class is
 * memoized on the instance and invalidated only when [primary], [secondary], or
 * [tertiary] change (i.e. a new [SongNeonColors] instance is constructed).
 */
@Immutable
data class SongNeonColors(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
) {
    private val cacheLock = Any()
    private val sheenCache = HashMap<Long, Brush>(8)
    private val borderCache = HashMap<Long, Brush>(8)

    val spectrumBrush: Brush = Brush.linearGradient(
        colors = listOf(primary, secondary, tertiary),
    )

    val pearlescentBrush: Brush = Brush.horizontalGradient(
        colors = listOf(
            lerp(Color(0xFFE7F1F6), primary, 0.24f),
            lerp(Color(0xFFECE8F7), secondary, 0.20f),
            lerp(Color(0xFFF6EFE9), tertiary, 0.22f),
        ),
    )

    fun sheenBrush(isDark: Boolean, intensity: Float = 1f): Brush {
        val q = kotlin.math.round(intensity * 100f).toInt()
        val key = (q.toLong() shl 1) or (if (isDark) 1L else 0L)
        synchronized(cacheLock) {
            sheenCache[key]?.let { return it }
            val scaled = q / 100f
            val built = Brush.linearGradient(
                colors = listOf(
                    primary.copy(alpha = ((if (isDark) 0.18f else 0.11f) * scaled).coerceIn(0f, 0.45f)),
                    secondary.copy(alpha = ((if (isDark) 0.20f else 0.12f) * scaled).coerceIn(0f, 0.48f)),
                    tertiary.copy(alpha = ((if (isDark) 0.16f else 0.09f) * scaled).coerceIn(0f, 0.42f)),
                ),
                start = Offset(0f, 0f),
                end = Offset(900f, 240f),
            )
            sheenCache[key] = built
            return built
        }
    }

    fun borderBrush(isDark: Boolean, intensity: Float = 1f): Brush {
        val q = kotlin.math.round(intensity * 100f).toInt()
        val key = (q.toLong() shl 1) or (if (isDark) 1L else 0L)
        synchronized(cacheLock) {
            borderCache[key]?.let { return it }
            val scaled = q / 100f
            val built = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = ((if (isDark) 0.28f else 0.68f) * scaled).coerceIn(0f, 0.85f)),
                    primary.copy(alpha = ((if (isDark) 0.62f else 0.44f) * scaled).coerceIn(0f, 0.92f)),
                    secondary.copy(alpha = ((if (isDark) 0.54f else 0.38f) * scaled).coerceIn(0f, 0.88f)),
                    tertiary.copy(alpha = ((if (isDark) 0.44f else 0.30f) * scaled).coerceIn(0f, 0.82f)),
                ),
            )
            borderCache[key] = built
            return built
        }
    }
}

/**
 * Shared iridescent neon-glass palette tokens used across the redesigned Home screen
 * and floating chrome (account ring, mood pills, sign-in CTA, bottom bar, and active tab icons).
 */
object NeonGlassTokens {
    val NeonCyan = Color(0xFF4BE1EC)
    val NeonViolet = Color(0xFF9C6BFF)
    val NeonMagenta = Color(0xFFF357A8)
    val NeonAmber = Color(0xFFF7B267)

    val NeonVioletDeep = Color(0xFF4A1C8E)
    val NeonIndigoDeep = Color(0xFF1E1038)

    val DefaultSongNeonColors = SongNeonColors(
        primary = NeonCyan,
        secondary = NeonViolet,
        tertiary = NeonMagenta,
    )

    val SpectrumColors = listOf(
        NeonCyan,
        NeonViolet,
        NeonMagenta,
        NeonAmber,
    )

    val WaveformColors = listOf(
        NeonCyan,
        Color(0xFFA98BFF),
        NeonMagenta,
    )

    val RingBrush: Brush = Brush.linearGradient(
        colors = listOf(
            NeonCyan,
            NeonViolet,
            NeonMagenta,
            NeonAmber,
        ),
    )

    val SpectrumBrush: Brush = Brush.linearGradient(
        colors = listOf(
            NeonCyan,
            NeonViolet,
            NeonMagenta,
        ),
    )

    val PearlescentButtonBrush: Brush = Brush.horizontalGradient(
        colors = listOf(
            Color(0xFFCDE9F0),
            Color(0xFFDCD3EE),
            Color(0xFFF1E4D5),
        ),
    )

    fun songNeonColors(
        palette: ArtworkPalette?,
        hasArtwork: Boolean,
        isDark: Boolean,
    ): SongNeonColors {
        if (!hasArtwork || palette == null) return DefaultSongNeonColors
        val accentHsl = palette.accent.toHsl()
        val washHsl = palette.wash.toHsl()

        val primary = palette.accent.neonBoost(
            minSaturation = 0.72f,
            targetLightness = if (isDark) 0.58f else 0.46f,
        )
        val hueDiff = abs(accentHsl[0] - washHsl[0]).let { diff ->
            if (diff > 180f) 360f - diff else diff
        }
        val secondary = if (washHsl[1] >= 0.14f && hueDiff >= 26f) {
            palette.wash.neonBoost(
                minSaturation = 0.68f,
                targetLightness = if (isDark) 0.54f else 0.48f,
            )
        } else {
            primary.shiftHue(
                degrees = 46f,
                minSaturation = 0.72f,
                targetLightness = if (isDark) 0.56f else 0.48f,
            )
        }
        val tertiary = primary.shiftHue(
            degrees = -52f,
            minSaturation = 0.72f,
            targetLightness = if (isDark) 0.60f else 0.48f,
        )
        return SongNeonColors(
            primary = primary,
            secondary = secondary,
            tertiary = tertiary,
        )
    }
}

private fun Color.toHsl(): FloatArray {
    val r = red.coerceIn(0f, 1f)
    val g = green.coerceIn(0f, 1f)
    val b = blue.coerceIn(0f, 1f)

    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min

    var h = 0f
    val l = (max + min) / 2f
    val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))

    if (delta != 0f) {
        h = when (max) {
            r -> ((g - b) / delta) % 6f
            g -> (b - r) / delta + 2f
            else -> (r - g) / delta + 4f
        }
        h *= 60f
        if (h < 0f) h += 360f
    }
    return floatArrayOf(h, s, l)
}

private fun hslToColor(h: Float, s: Float, l: Float, alpha: Float = 1f): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = l - c / 2f

    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = alpha,
    )
}

fun Color.shiftHue(
    degrees: Float,
    minSaturation: Float = 0.70f,
    targetLightness: Float = 0.56f,
): Color {
    val hsl = toHsl()
    var h = (hsl[0] + degrees) % 360f
    if (h < 0f) h += 360f
    val s = maxOf(hsl[1], minSaturation).coerceIn(0f, 0.94f)
    val l = targetLightness.coerceIn(0.32f, 0.68f)
    return hslToColor(h, s, l, alpha)
}

/**
 * Boosts chroma and clamps lightness on an artwork-derived color so dynamic
 * top atmospheric gradients retain rich neon depth without turning muddy or washed out.
 */
fun Color.neonBoost(
    minSaturation: Float = 0.64f,
    targetLightness: Float = 0.44f,
): Color {
    val hsl = toHsl()
    // Near-achromatic artwork falls back cleanly toward deep electric violet.
    val h = if (hsl[1] < 0.08f) 268f else hsl[0]
    val s = maxOf(hsl[1], minSaturation).coerceIn(0f, 0.92f)
    val adjustedL = ((hsl[2] * 0.45f) + (targetLightness * 0.55f)).coerceIn(0.24f, 0.64f)
    return hslToColor(h, s, adjustedL, alpha)
}
