package com.iconkit.animated

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.unit.Dp
import com.iconkit.core.ColorIcon

sealed interface IconMotion {
    data class Rotate(val degrees: Float = 360f) : IconMotion
    data class Scale(val from: Float = 0.8f) : IconMotion
    data class Fade(val from: Float = 0f) : IconMotion
}

/** A new trigger starts a run. A null trigger or disabled animation shows the static icon. */
@Composable
fun AnimatedIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    trigger: Any?,
    motion: IconMotion,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    durationMillis: Int = 240,
    onProgress: ((Float) -> Unit)? = null,
) {
    AnimateProgress(trigger, enabled, durationMillis, onProgress) { fraction ->
        val transform = if (fraction < 1f) Modifier.graphicsLayer {
            when (motion) {
                is IconMotion.Rotate -> rotationZ = motion.degrees * (fraction - 1f)
                is IconMotion.Scale -> {
                    val scale = motion.from + (1f - motion.from) * fraction
                    scaleX = scale
                    scaleY = scale
                }
                is IconMotion.Fade -> alpha = motion.from + (1f - motion.from) * fraction
            }
        } else Modifier
        ColorIcon(imageVector, contentDescription, modifier.then(transform))
    }
}

/** Reveals a single stroked path in its viewport coordinates. */
@Composable
fun AnimatedStrokeIcon(
    pathData: List<PathNode>,
    stroke: Brush,
    strokeWidth: Float,
    width: Dp,
    height: Dp,
    viewportWidth: Float,
    viewportHeight: Float,
    contentDescription: String?,
    trigger: Any?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    durationMillis: Int = 240,
) {
    require(strokeWidth.isFinite() && strokeWidth > 0f)
    AnimateProgress(trigger, enabled, durationMillis, null) { fraction ->
        val vector = remember(pathData, stroke, strokeWidth, width, height, viewportWidth, viewportHeight, fraction) {
            ImageVector.Builder("Animated stroke", width, height, viewportWidth, viewportHeight)
                .addPath(
                    pathData = pathData,
                    stroke = stroke,
                    strokeLineWidth = strokeWidth,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    trimPathEnd = fraction,
                )
                .build()
        }
        ColorIcon(vector, contentDescription, modifier)
    }
}

@Composable
private fun AnimateProgress(
    trigger: Any?,
    enabled: Boolean,
    durationMillis: Int,
    onProgress: ((Float) -> Unit)?,
    content: @Composable (Float) -> Unit,
) {
    require(durationMillis > 0)
    val animate = enabled && trigger != null
    key(trigger, animate, durationMillis) {
        val progress = remember { Animatable(if (animate) 0f else 1f) }
        val fraction = progress.value
        if (onProgress != null) SideEffect { onProgress(fraction) }
        LaunchedEffect(progress) {
            if (animate) progress.animateTo(1f, tween(durationMillis, easing = LinearEasing))
        }
        content(fraction)
    }
}
