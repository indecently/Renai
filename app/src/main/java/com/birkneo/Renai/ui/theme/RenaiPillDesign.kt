package com.birkneo.Renai.ui.theme

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SweepGradient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared root orbital clock (`0f..360f`) provided once in [LocalGemmaChatTheme].
 * Reading [State.value] inside `drawWithContent` invalidates only the draw phase,
 * avoiding recomposition and layout churn across pill lists.
 */
val LocalRenaiOrbitalAngleState = compositionLocalOf<State<Float>?> { null }

@Composable
fun rememberRenaiOrbitalAngleState(): State<Float> {
    val transition = rememberInfiniteTransition(label = "RenaiRootOrbitalClock")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "RenaiRootOrbitalAngle"
    )
}

private class OrbitalSweepCache {
    var width: Float = -1f
    var height: Float = -1f
    var shader: SweepGradient? = null
    val matrix = Matrix()
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
}

/**
 * Draws a continuous, silky angular color ribbon orbiting around the perimeter of a capsule pill
 * ([isPill] = true or [cornerRadius]) or circular pill icon ([isCircle] = true).
 *
 * Uses theme-derived `primary`, `secondary`, and `tertiary` hues via a cached [SweepGradient]
 * rotated with a [Matrix] inside `drawWithContent` so per-frame updates perform zero allocations
 * and never look harsh or pixelated.
 */
fun Modifier.renaiOrbitalBorder(
    cornerRadius: Dp = 28.dp,
    isCircle: Boolean = false,
    isPill: Boolean = false,
    borderWidth: Dp = 1.dp,
    primaryColor: Color = Color.Unspecified,
    secondaryColor: Color = Color.Unspecified,
    tertiaryColor: Color = Color.Unspecified,
    baseColor: Color = Color.Unspecified,
    baseAlpha: Float = 0.14f,
    glowAlpha: Float = 0.44f,
    phaseOffsetDegrees: Float = 0f,
    enabled: Boolean = true
): Modifier = composed {
    if (!enabled) return@composed this

    val colorScheme = MaterialTheme.colorScheme
    val resolvedPrimary = if (primaryColor != Color.Unspecified) primaryColor else colorScheme.primary
    val resolvedSecondary = if (secondaryColor != Color.Unspecified) secondaryColor else colorScheme.secondary
    val resolvedTertiary = if (tertiaryColor != Color.Unspecified) tertiaryColor else colorScheme.tertiary
    val resolvedBase = if (baseColor != Color.Unspecified) baseColor else colorScheme.outlineVariant

    val sharedAngleState = LocalRenaiOrbitalAngleState.current
    val angleState = sharedAngleState ?: rememberRenaiOrbitalAngleState()

    val sweepColors = remember(resolvedPrimary, resolvedSecondary, resolvedTertiary, glowAlpha) {
        val alpha = glowAlpha.coerceIn(0f, 1f)
        intArrayOf(
            Color.Transparent.toArgb(),
            resolvedSecondary.copy(alpha = alpha * 0.42f).toArgb(),
            resolvedPrimary.copy(alpha = alpha).toArgb(),
            resolvedTertiary.copy(alpha = alpha * 0.68f).toArgb(),
            Color.Transparent.toArgb(),
            resolvedTertiary.copy(alpha = alpha * 0.28f).toArgb(),
            resolvedSecondary.copy(alpha = alpha * 0.56f).toArgb(),
            Color.Transparent.toArgb(),
            Color.Transparent.toArgb()
        )
    }
    val sweepPositions = remember {
        floatArrayOf(0.00f, 0.10f, 0.21f, 0.31f, 0.44f, 0.60f, 0.72f, 0.85f, 1.00f)
    }

    val cache = remember(sweepColors) { OrbitalSweepCache() }

    this.drawWithContent {
        drawContent()
        if (size.width <= 0f || size.height <= 0f) return@drawWithContent

        val strokePx = borderWidth.toPx().coerceAtLeast(1f)
        val inset = strokePx * 0.5f
        val drawW = (size.width - strokePx).coerceAtLeast(1f)
        val drawH = (size.height - strokePx).coerceAtLeast(1f)

        val cx = size.width * 0.5f
        val cy = size.height * 0.5f

        var shader = cache.shader
        if (shader == null || cache.width != size.width || cache.height != size.height) {
            shader = SweepGradient(cx, cy, sweepColors, sweepPositions)
            cache.shader = shader
            cache.width = size.width
            cache.height = size.height
        }

        val angleDeg = (angleState.value + phaseOffsetDegrees) % 360f
        cache.matrix.setRotate(angleDeg, cx, cy)
        shader.setLocalMatrix(cache.matrix)

        cache.strokePaint.shader = shader
        cache.strokePaint.strokeWidth = strokePx

        cache.haloPaint.shader = shader
        cache.haloPaint.strokeWidth = strokePx * 2.1f
        cache.haloPaint.alpha = 52 // ~0.20 outer atmospheric softness

        val strokeStyle = Stroke(width = strokePx)

        if (isCircle) {
            val circleRadius = ((size.minDimension - strokePx) * 0.5f).coerceAtLeast(1f)
            if (baseAlpha > 0f) {
                drawCircle(
                    color = resolvedBase.copy(alpha = baseAlpha),
                    radius = circleRadius,
                    style = strokeStyle
                )
            }
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawCircle(cx, cy, circleRadius, cache.haloPaint)
                canvas.nativeCanvas.drawCircle(cx, cy, circleRadius, cache.strokePaint)
            }
        } else {
            val radiusPx = if (isPill) {
                drawH * 0.5f
            } else {
                cornerRadius.toPx().coerceAtMost(drawH * 0.5f)
            }
            val corner = CornerRadius(radiusPx, radiusPx)
            val topLeft = Offset(inset, inset)
            val rectSize = Size(drawW, drawH)

            if (baseAlpha > 0f) {
                drawRoundRect(
                    color = resolvedBase.copy(alpha = baseAlpha),
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = corner,
                    style = strokeStyle
                )
            }
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRoundRect(
                    inset,
                    inset,
                    size.width - inset,
                    size.height - inset,
                    radiusPx,
                    radiusPx,
                    cache.haloPaint
                )
                canvas.nativeCanvas.drawRoundRect(
                    inset,
                    inset,
                    size.width - inset,
                    size.height - inset,
                    radiusPx,
                    radiusPx,
                    cache.strokePaint
                )
            }
        }
    }
}

/**
 * Signature circular pill icon badge with tonal container fill and subtle orbital rim.
 */
@Composable
fun RenaiPillIconBadge(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    borderWidth: Dp = 1.15.dp,
    baseAlpha: Float = 0.16f,
    glowAlpha: Float = 0.48f,
    phaseOffsetDegrees: Float = 0f,
    orbitalEnabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor)
            .renaiOrbitalBorder(
                isCircle = true,
                borderWidth = borderWidth,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                tertiaryColor = tertiaryColor,
                baseAlpha = baseAlpha,
                glowAlpha = glowAlpha,
                phaseOffsetDegrees = phaseOffsetDegrees,
                enabled = orbitalEnabled
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/**
 * Convenience overload for icon-centered [RenaiPillIconBadge].
 */
@Composable
fun RenaiPillIconBadge(
    icon: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
    iconTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    borderWidth: Dp = 1.15.dp,
    baseAlpha: Float = 0.16f,
    glowAlpha: Float = 0.48f,
    phaseOffsetDegrees: Float = 0f,
    orbitalEnabled: Boolean = true
) {
    RenaiPillIconBadge(
        modifier = modifier,
        size = size,
        containerColor = containerColor,
        primaryColor = primaryColor,
        secondaryColor = secondaryColor,
        tertiaryColor = tertiaryColor,
        borderWidth = borderWidth,
        baseAlpha = baseAlpha,
        glowAlpha = glowAlpha,
        phaseOffsetDegrees = phaseOffsetDegrees,
        orbitalEnabled = orbitalEnabled
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(iconSize)
        )
    }
}
