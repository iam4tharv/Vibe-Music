/*
 * The glass rendering itself is Kyant0/backdrop (Apache-2.0), vendored at
 * [com.music.vibe.ui.components.backdrop] — see that package for the
 * upstream attribution. This file is the integration glue, adapted from
 * EchoMusicApp/Echo-Music's GlassEffectConfig/Modifier.liquidGlass
 * (GPL-3.0), cut down from Echo's full per-component/vibrancy-slider config
 * to the single on/off switch Vibe Music exposes in Settings. It is used by the
 * floating nav bar and, while enabled, the app-wide floating top controls.
 */
package com.music.vibe.ui.components

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.ui.components.backdrop.Backdrop
import com.music.vibe.ui.components.backdrop.BackdropEffectScope
import com.music.vibe.ui.components.backdrop.backdrops.LayerBackdrop
import com.music.vibe.ui.components.backdrop.drawBackdrop
import com.music.vibe.ui.components.backdrop.effects.blur
import com.music.vibe.ui.components.backdrop.effects.colorControls
import com.music.vibe.ui.components.backdrop.effects.lens
import com.music.vibe.ui.components.backdrop.highlight.Highlight
import com.music.vibe.ui.components.backdrop.highlight.HighlightElement
import com.music.vibe.ui.components.backdrop.internal.ShapeProvider
import com.music.vibe.ui.components.backdrop.shadow.Shadow

import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Whether the liquid glass nav bar is turned on — see [AppSettings.liquidGlass]. */
val LocalLiquidGlassEnabled = staticCompositionLocalOf { false }

/** The backdrop content (app UI) that a liquid glass surface samples from. */
val LocalAppBackdrop = staticCompositionLocalOf<Backdrop> { error("No AppBackdrop provided") }

/**
 * Root-provided policy indicating whether live backdrop capture/blur should
 * automatically fall back to a lightweight translucent surface (due to user
 * Performance Mode, Reduce Dynamic Blur, low-end hardware, Android < 12, or
 * active system Battery Saver).
 *
 * Provided once at the app root so individual glass surfaces do not subscribe
 * to multiple StateFlows on every call site.
 */
val LocalPerformanceTranslucentSurface = compositionLocalOf<Boolean?> { null }

/**
 * Where a [liquidGlass] surface composed under it also records the glass it
 * draws — the sampled, blurred and tinted backdrop, without its rim or shadow —
 * so a lens above it can refract that surface rather than the page behind it.
 * The tab bar's travelling selection pill is the one reader; see
 * [com.music.vibe.ui.components.floatingtabbar.GlassSelectionPill].
 */
internal val LocalGlassExport = compositionLocalOf<LayerBackdrop?> { null }

/**
 * The backdrop blur pipeline requires [android.graphics.RenderEffect] on a
 * [android.graphics.RenderNode], available from Android 12 (API 31).
 */
fun isGlassSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

/** Cached low-RAM / low-core device check so composition never queries system services repeatedly. */
@Volatile
private var cachedIsLowRam: Boolean? = null

fun isLowRamDevice(context: Context): Boolean {
    cachedIsLowRam?.let { return it }
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)
    val totalRamMb = memInfo.totalMem / (1024L * 1024L)
    val lowRam = am?.isLowRamDevice == true ||
        (totalRamMb in 1L..3200L) ||
        Runtime.getRuntime().availableProcessors() <= 4
    cachedIsLowRam = lowRam
    return lowRam
}

/** Observes system Battery Saver state without polling. */
@Composable
fun rememberPowerSaveMode(): Boolean {
    val context = LocalContext.current
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    var powerSave by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    DisposableEffect(context, powerManager) {
        if (powerManager == null) return@DisposableEffect onDispose {}
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                powerSave = powerManager.isPowerSaveMode
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        runCatching { context.registerReceiver(receiver, filter) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return powerSave
}

/**
 * True when live backdrop capture/blur should be swapped for a fast translucent surface:
 * - Performance Mode ([AppSettings.highPerformanceMode]) is active
 * - Reduce Dynamic Blur ([AppSettings.reduceDynamicBlur]) is active
 * - System Battery Saver mode is active
 * - Device is below Android 12 (API 31) where RenderEffect is slow/unavailable
 * - Device is a low-RAM / entry-level hardware device
 */
@Composable
fun shouldUsePerformanceTranslucentSurface(): Boolean {
    LocalPerformanceTranslucentSurface.current?.let { return it }
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val highPerformanceMode by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    return reduceDynamicBlur ||
        highPerformanceMode ||
        !isGlassSupported() ||
        isLowRamDevice(context)
}

/** Apple-matched defaults (Echo's GlassEffectConfig()), fixed rather than user sliders. */
private const val VIBRANCY = 1f
private const val LENS_MAX_DP = 48f
private const val MIN_SURFACE_OPACITY = 0.22f
private const val MAX_SURFACE_OPACITY = 0.42f

private val DefaultGlassShadow: () -> Shadow? = { Shadow.Default }

/**
 * Resolution fraction the glass surface records and processes its backdrop at.
 *
 * Downscaled to 0.25f (quarter-scale per axis, 16x fewer pixels) and upscaled on draw,
 * with a lower effective blur radius so mid-range GPUs stay locked at 90/120fps.
 */
private const val GLASS_RESOLUTION_SCALE = 0.25f

/**
 * Maximum effective blur radius in dp before downscaling, keeping the Gaussian kernel
 * compact while remaining visually indistinguishable after upscaling.
 */
private const val MAX_EFFECTIVE_BLUR_DP = 14f

/**
 * The hairline along a bar's edge, and what stands in for the glass rim
 * wherever the glass itself is not drawn.
 */
internal val GLASS_EDGE_WIDTH = 0.5.dp
internal val GLASS_EDGE_COLOR = Color.White.copy(alpha = 0.10f)

/**
 * Icon and label colour for content sitting on a glass surface.
 */
@Composable
fun glassContentColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color.Black else Color.White

/**
 * Selected-tab indicator colour for a glass surface: the inverse of
 * [glassContentColor] so the pill reads as a shaded scrim.
 */
@Composable
fun glassIndicatorColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color.White else Color.Black

/**
 * A lightweight visual match for liquid glass over a stable background.
 *
 * Keeps the translucent tint, tilt-reactive Fresnel rim highlight, and hairline as
 * [liquidGlass], without backdrop capture or blur passes.
 */
@Composable
fun Modifier.lightweightLiquidGlass(
    shape: CornerBasedShape,
    fallbackColor: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
): Modifier {
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported()
    val tiltEnabled by AppSettings.liquidGlassTiltHighlight.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val tiltState = if (useGlass && tiltEnabled && !reduceAnimation) LocalGlassTiltState.current else null
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val glassTint = if (isLight) Color(0xFFFAFAFA) else Color(0xFF171620)
    val rimColor = if (isLight) Color.White.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.34f)
    val shapeProvider = remember(shape) { ShapeProvider { shape } }
    val highlightProvider = remember(rimColor, tiltState) {
        {
            Highlight(
                radius = 1.25.dp,
                color = rimColor,
                angleDegrees = tiltState?.angleDegrees ?: 45f,
                fresnelStrength = 0.52f + (tiltState?.fresnelBoost ?: 0f),
            )
        }
    }

    return clip(shape)
        .background(
            color = if (useGlass) glassTint.copy(alpha = 0.78f) else fallbackColor,
            shape = shape,
        )
        .then(
            if (useGlass) {
                HighlightElement(
                    shapeProvider = shapeProvider,
                    highlight = highlightProvider,
                )
            } else {
                Modifier
            },
        )
        .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, shape)
}

/**
 * Renders this composable as an optical liquid glass surface sampling [LocalAppBackdrop]:
 * vibrancy boost, frost blur, rounded-rect SDF refraction with 7-band chromatic
 * dispersion, adaptive surface tint, and tilt-reactive Fresnel specular rim lighting.
 *
 * Automatically swaps to [lightweightLiquidGlass] (solid translucent surface with rim highlight)
 * when Performance Mode or Reduce Dynamic Blur is enabled, on low-RAM devices, or below Android 12.
 */
@Composable
fun Modifier.liquidGlass(shape: CornerBasedShape): Modifier {
    if (shouldUsePerformanceTranslucentSurface()) {
        return lightweightLiquidGlass(
            shape = shape,
            fallbackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        )
    }
    val blurDp by AppSettings.liquidGlassBlurDp.collectAsStateWithLifecycle()
    val refraction by AppSettings.liquidGlassRefraction.collectAsStateWithLifecycle()
    val dispersion by AppSettings.liquidGlassDispersion.collectAsStateWithLifecycle()
    val tiltEnabled by AppSettings.liquidGlassTiltHighlight.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val tiltState = if (tiltEnabled && !reduceAnimation) LocalGlassTiltState.current else null

    val backdrop = LocalAppBackdrop.current
    val exportedBackdrop = LocalGlassExport.current
    val density = LocalDensity.current
    val effectiveBlurDp = (blurDp * 0.65f).coerceAtMost(MAX_EFFECTIVE_BLUR_DP)
    val blurPx = with(density) { effectiveBlurDp.dp.toPx() } * GLASS_RESOLUTION_SCALE
    val lensHeightPx = with(density) { (10f + 22f * refraction).dp.toPx() } * GLASS_RESOLUTION_SCALE
    val lensAmountPx = with(density) { (refraction * LENS_MAX_DP).dp.toPx() } * GLASS_RESOLUTION_SCALE
    val dispersionStrength = (dispersion * 1.45f).coerceIn(0f, 1.8f)

    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val surfaceTintColor = if (isLight) Color(0xFFFAFAFA) else Color(0xFF121212)
    val rimColor = if (isLight) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.36f)
    // Scale tint opacity gently with blur so crystal-clear low-blur presets stay refractive.
    val blurFraction = (blurDp / AppSettings.MAX_LIQUID_GLASS_BLUR_DP).coerceIn(0f, 1f)
    val surfaceOpacity = MIN_SURFACE_OPACITY + (MAX_SURFACE_OPACITY - MIN_SURFACE_OPACITY) * blurFraction

    val shapeLambda = remember<() -> Shape>(shape) { { shape } }
    val effectsLambda = remember<BackdropEffectScope.() -> Unit>(
        blurPx,
        lensHeightPx,
        lensAmountPx,
        dispersionStrength,
    ) {
        {
            colorControls(
                saturation = 1f + 0.5f * VIBRANCY,
                contrast = 1.04f,
            )
            if (blurPx > 0.25f) {
                blur(blurPx)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && lensAmountPx > 0.25f) {
                lens(
                    refractionHeight = lensHeightPx,
                    refractionAmount = lensAmountPx,
                    depthEffect = true,
                    chromaticAberration = dispersionStrength > 0.02f,
                    dispersionIntensity = dispersionStrength,
                )
            }
        }
    }
    val highlightProvider = remember<() -> Highlight?>(rimColor, tiltState) {
        {
            Highlight(
                radius = 1.25.dp,
                color = rimColor,
                angleDegrees = tiltState?.angleDegrees ?: 45f,
                fresnelStrength = 0.56f + (tiltState?.fresnelBoost ?: 0f),
            )
        }
    }
    val fill = surfaceTintColor.copy(alpha = surfaceOpacity)
    val onDrawSurfaceLambda = remember<DrawScope.() -> Unit>(fill) {
        {
            drawRect(color = fill, size = size)
        }
    }

    return drawBackdrop(
        backdrop = backdrop,
        shape = shapeLambda,
        effects = effectsLambda,
        highlight = highlightProvider,
        shadow = DefaultGlassShadow,
        onDrawSurface = onDrawSurfaceLambda,
        exportedBackdrop = exportedBackdrop,
        backdropScale = GLASS_RESOLUTION_SCALE,
    )
}
