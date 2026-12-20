package com.music.vibe.ui.components.backdrop.effects

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asComposeRenderEffect
import com.music.vibe.ui.components.backdrop.BackdropEffectScope
import com.music.vibe.ui.components.backdrop.asAndroidRuntimeShader
import com.music.vibe.ui.components.backdrop.internal.RoundedRectRefractionShaderString
import com.music.vibe.ui.components.backdrop.internal.RoundedRectRefractionWithDispersionShaderString
import kotlin.math.min

fun BackdropEffectScope.blur(radius: Float) {
    if (!radius.isFinite() || radius <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val blurEffect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
    val current = renderEffect
    renderEffect = if (current != null) {
        RenderEffect.createChainEffect(blurEffect, current.asAndroidRenderEffect()).asComposeRenderEffect()
    } else {
        blurEffect.asComposeRenderEffect()
    }
}

private data class ColorControlsKey(val saturation: Float, val brightness: Float, val contrast: Float)
private val colorFilterCache = java.util.concurrent.ConcurrentHashMap<ColorControlsKey, ColorMatrixColorFilter>(8)

fun BackdropEffectScope.colorControls(
    saturation: Float = 1f,
    brightness: Float = 0f,
    contrast: Float = 1f
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    if (!saturation.isFinite() || !brightness.isFinite() || !contrast.isFinite()) return
    if (saturation == 1f && brightness == 0f && contrast == 1f) return

    val key = ColorControlsKey(saturation, brightness, contrast)
    val filter = colorFilterCache[key] ?: run {
        val matrix = ColorMatrix().apply {
            if (saturation != 1f) {
                setSaturation(saturation)
            }
            if (contrast != 1f || brightness != 0f) {
                val translate = ((-0.5f * contrast + 0.5f) + brightness) * 255f
                val contrastBrightness = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                )
                postConcat(contrastBrightness)
            }
        }
        ColorMatrixColorFilter(matrix).also {
            if (colorFilterCache.size < 32) colorFilterCache[key] = it
        }
    }

    val colorEffect = RenderEffect.createColorFilterEffect(filter)
    val current = renderEffect
    renderEffect = if (current != null) {
        RenderEffect.createChainEffect(colorEffect, current.asAndroidRenderEffect()).asComposeRenderEffect()
    } else {
        colorEffect.asComposeRenderEffect()
    }
}

fun BackdropEffectScope.lens(
    refractionHeight: Float,
    refractionAmount: Float,
    depthEffect: Boolean = false,
    chromaticAberration: Boolean = false,
    dispersionIntensity: Float = 1f,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    if (!size.isSpecified || !size.width.isFinite() || !size.height.isFinite()) return
    if (size.width <= 1f || size.height <= 1f) return
    if (!refractionHeight.isFinite() || refractionHeight <= 0f) return
    if (!refractionAmount.isFinite() || refractionAmount <= 0f) return

    val safeDispersion = if (dispersionIntensity.isFinite()) dispersionIntensity else 0f
    val useDispersion = chromaticAberration && safeDispersion > 0.01f
    val shader = if (useDispersion) {
        obtainRuntimeShader(
            key = "RoundedRectRefractionWithDispersion",
            string = RoundedRectRefractionWithDispersionShaderString,
        )
    } else {
        obtainRuntimeShader(
            key = "RoundedRectRefraction",
            string = RoundedRectRefractionShaderString,
        )
    }

    val scale = (if (contentScale.isFinite()) contentScale else 1f).coerceIn(0.05f, 1f)
    val unscaledWidth = size.width / scale
    val unscaledHeight = size.height / scale
    if (!unscaledWidth.isFinite() || !unscaledHeight.isFinite() || unscaledWidth <= 0f || unscaledHeight <= 0f) {
        return
    }
    val unscaledSize = Size(unscaledWidth, unscaledHeight)
    val outline = shape.createOutline(unscaledSize, layoutDirection, this)
    val maxCorner = (min(size.width, size.height) * 0.5f).coerceAtLeast(0f)
    var tl = 0f
    var tr = 0f
    var br = 0f
    var bl = 0f
    if (outline is Outline.Rounded) {
        val rr = outline.roundRect
        val tlRaw = rr.topLeftCornerRadius.x * scale
        val trRaw = rr.topRightCornerRadius.x * scale
        val brRaw = rr.bottomRightCornerRadius.x * scale
        val blRaw = rr.bottomLeftCornerRadius.x * scale
        if (tlRaw.isFinite()) tl = tlRaw.coerceIn(0f, maxCorner)
        if (trRaw.isFinite()) tr = trRaw.coerceIn(0f, maxCorner)
        if (brRaw.isFinite()) br = brRaw.coerceIn(0f, maxCorner)
        if (blRaw.isFinite()) bl = blRaw.coerceIn(0f, maxCorner)
    }

    val safePadding = if (padding.isFinite()) padding else 0f
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("offset", -safePadding, -safePadding)
    shader.setFloatUniform("cornerRadii", tl, tr, br, bl)
    shader.setFloatUniform("refractionHeight", refractionHeight.coerceAtMost(maxCorner.coerceAtLeast(1f)))
    shader.setFloatUniform("refractionAmount", refractionAmount)
    shader.setFloatUniform("depthEffect", if (depthEffect) 0.5f else 0f)
    if (useDispersion) {
        shader.setFloatUniform("chromaticAberration", safeDispersion.coerceIn(0f, 2f))
    }

    val lensEffect = RenderEffect.createRuntimeShaderEffect(shader.asAndroidRuntimeShader(), "content")
    val current = renderEffect
    renderEffect = if (current != null) {
        RenderEffect.createChainEffect(lensEffect, current.asAndroidRenderEffect()).asComposeRenderEffect()
    } else {
        lensEffect.asComposeRenderEffect()
    }
}
