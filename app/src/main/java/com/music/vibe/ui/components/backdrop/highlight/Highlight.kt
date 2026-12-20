package com.music.vibe.ui.components.backdrop.highlight

import android.os.Build
import androidx.annotation.FloatRange
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.vibe.ui.components.backdrop.RuntimeShaderCacheImpl
import com.music.vibe.ui.components.backdrop.asComposeShader
import com.music.vibe.ui.components.backdrop.internal.FresnelSpecularHighlightShaderString
import com.music.vibe.ui.components.backdrop.internal.ShapeProvider
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Immutable
data class Highlight(
    val radius: Dp = 1.25f.dp,
    val color: Color = Color.White.copy(alpha = 0.36f),
    @param:FloatRange(from = 0.0, to = 1.0) val alpha: Float = 1f,
    val angleDegrees: Float = 45f,
    val falloff: Float = 1.4f,
    val fresnelStrength: Float = 0.55f,
    val blendMode: BlendMode = DrawScope.DefaultBlendMode
) {
    companion object {
        @Stable
        val Default: Highlight = Highlight()
    }
}

internal data class HighlightElement(
    val shapeProvider: ShapeProvider,
    val highlight: () -> Highlight?
) : ModifierNodeElement<HighlightNode>() {

    override fun create(): HighlightNode = HighlightNode(shapeProvider, highlight)

    override fun update(node: HighlightNode) {
        node.shapeProvider = shapeProvider
        node.highlight = highlight
        node.invalidateDraw()
    }
}

internal class HighlightNode(
    var shapeProvider: ShapeProvider,
    var highlight: () -> Highlight?
) : Modifier.Node(), DrawModifierNode {

    private val shaderCache = RuntimeShaderCacheImpl()
    private val paint = Paint()

    override fun ContentDrawScope.draw() {
        drawContent()

        val spec = highlight() ?: return
        val effectiveAlpha = (spec.alpha * spec.color.alpha).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return
        if (effectiveAlpha <= 0.002f || !size.isSpecified || !size.width.isFinite() || !size.height.isFinite() || size.width <= 1f || size.height <= 1f) return

        val outline = shapeProvider.shape.createOutline(size, layoutDirection, this)
        val effectiveColor = spec.color.copy(alpha = effectiveAlpha)
        val safeAngle = if (spec.angleDegrees.isFinite()) spec.angleDegrees else 45f
        val angleRad = (safeAngle * (PI / 180.0)).toFloat()
        val rimWidthPx = spec.radius.toPx().takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val shader = shaderCache.obtainRuntimeShader(
                key = "FresnelSpecularHighlight",
                string = FresnelSpecularHighlightShaderString,
            )
            val maxCorner = min(size.width, size.height) * 0.5f
            val (tl, tr, br, bl) = when (outline) {
                is Outline.Rounded -> {
                    val rr = outline.roundRect
                    listOf(
                        rr.topLeftCornerRadius.x.coerceIn(0f, maxCorner),
                        rr.topRightCornerRadius.x.coerceIn(0f, maxCorner),
                        rr.bottomRightCornerRadius.x.coerceIn(0f, maxCorner),
                        rr.bottomLeftCornerRadius.x.coerceIn(0f, maxCorner),
                    )
                }
                else -> listOf(0f, 0f, 0f, 0f)
            }

            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("cornerRadii", tl, tr, br, bl)
            shader.setColorUniform("color", effectiveColor)
            shader.setFloatUniform("angle", angleRad)
            shader.setFloatUniform("falloff", spec.falloff.coerceIn(0.4f, 4f))
            shader.setFloatUniform("rimWidth", rimWidthPx)
            shader.setFloatUniform("fresnelStrength", spec.fresnelStrength.coerceIn(0f, 1.5f))

            paint.shader = shader.asComposeShader()
            paint.blendMode = spec.blendMode
            drawContext.canvas.drawOutline(outline, paint)
        } else {
            val dx = cos(angleRad) * size.width * 0.5f
            val dy = sin(angleRad) * size.height * 0.5f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val brush = Brush.linearGradient(
                0f to effectiveColor.copy(alpha = effectiveAlpha * 0.95f),
                0.5f to effectiveColor.copy(alpha = effectiveAlpha * 0.16f),
                1f to effectiveColor.copy(alpha = effectiveAlpha * 0.52f),
                start = center - Offset(dx, dy),
                end = center + Offset(dx, dy),
            )
            drawOutline(
                outline = outline,
                brush = brush,
                style = Stroke(width = rimWidthPx),
                blendMode = spec.blendMode,
            )
        }
    }

    override fun onDetach() {
        shaderCache.clear()
        paint.shader = null
    }
}
