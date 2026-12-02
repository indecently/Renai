package com.birkneo.Renai.ui.voice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.chat.VoiceCallState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Modern 60 FPS Multi-Harmonic Acoustic Fluid Orb & Frequency Ring Visualizer for
 * Renai's Conversational Voice Mode (Strictly Zero Mascot / Zero Dreadmire).
 *
 * Dynamically morphs its geometry, harmonic wave lobes, and radial luminescence across
 * every phase of a live voice-to-voice call:
 * - [VoiceCallState.LISTENING]: Electric Cyan / Indigo reactive ripples driven by [micAmplitude].
 * - [VoiceCallState.RETRIEVING_MEMORY]: Deep Emerald / Teal synaptic memory pulse rings.
 * - [VoiceCallState.THINKING]: Swirling Violet / Magenta orbital plasma filaments.
 * - [VoiceCallState.SPEAKING]: Warm Coral / Violet / Gold 7-harmonic fluid lobes driven by 24kHz [ttsAmplitude].
 * - [VoiceCallState.MUTED]: Subtle dimmed Slate breathing ring.
 */
@Composable
fun VoiceOrbVisualizer(
    callState: VoiceCallState,
    micAmplitude: Float,
    ttsAmplitude: Float,
    onOrbClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSize: Dp = 270.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voice_orb_infinite")

    val phasePrimary by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_phase_primary"
    )

    val phaseSecondary by infiniteTransition.animateFloat(
        initialValue = (2.0 * PI).toFloat(),
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_phase_secondary"
    )

    val activeEnergyTarget = when (callState) {
        VoiceCallState.SPEAKING -> ttsAmplitude.coerceIn(0.08f, 1.0f)
        VoiceCallState.LISTENING -> micAmplitude.coerceIn(0.05f, 1.0f)
        VoiceCallState.RETRIEVING_MEMORY -> 0.48f
        VoiceCallState.THINKING -> 0.56f
        VoiceCallState.MUTED -> 0.02f
        VoiceCallState.IDLE -> 0.12f
        VoiceCallState.MICROPHONE_ERROR -> 0.12f
    }

    val smoothedEnergy by animateFloatAsState(
        targetValue = activeEnergyTarget,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "orb_smoothed_energy"
    )

    val colorScheme = MaterialTheme.colorScheme

    val primaryColor by animateColorAsState(
        targetValue = when (callState) {
            VoiceCallState.LISTENING -> colorScheme.primary
            VoiceCallState.RETRIEVING_MEMORY -> colorScheme.tertiary
            VoiceCallState.THINKING -> lerp(colorScheme.primary, colorScheme.tertiary, 0.52f)
            VoiceCallState.SPEAKING -> lerp(colorScheme.tertiary, colorScheme.primary, 0.3f)
            VoiceCallState.MUTED -> colorScheme.outline
            VoiceCallState.IDLE -> colorScheme.secondary
            VoiceCallState.MICROPHONE_ERROR -> colorScheme.error
        },
        animationSpec = tween(420),
        label = "orb_primary_color"
    )

    val secondaryColor by animateColorAsState(
        targetValue = when (callState) {
            VoiceCallState.LISTENING -> colorScheme.secondary
            VoiceCallState.RETRIEVING_MEMORY -> lerp(colorScheme.tertiary, colorScheme.secondary, 0.45f)
            VoiceCallState.THINKING -> colorScheme.tertiary
            VoiceCallState.SPEAKING -> colorScheme.primary
            VoiceCallState.MUTED -> colorScheme.surfaceVariant
            VoiceCallState.IDLE -> colorScheme.primaryContainer
            VoiceCallState.MICROPHONE_ERROR -> lerp(colorScheme.error, colorScheme.tertiary, 0.35f)
        },
        animationSpec = tween(420),
        label = "orb_secondary_color"
    )

    val coreGlowColor by animateColorAsState(
        targetValue = when (callState) {
            VoiceCallState.SPEAKING -> lerp(colorScheme.tertiary, Color.White, 0.42f)
            VoiceCallState.LISTENING -> lerp(colorScheme.primary, Color.White, 0.45f)
            VoiceCallState.RETRIEVING_MEMORY -> lerp(colorScheme.tertiary, Color.White, 0.45f)
            VoiceCallState.THINKING -> lerp(colorScheme.secondary, Color.White, 0.4f)
            VoiceCallState.MICROPHONE_ERROR -> colorScheme.errorContainer
            else -> lerp(colorScheme.primary, Color.White, 0.35f)
        },
        animationSpec = tween(420),
        label = "orb_core_color"
    )

    val reusablePath1 = remember { Path() }
    val reusablePath2 = remember { Path() }
    val reusablePath3 = remember { Path() }

    Box(
        modifier = modifier
            .size(orbSize)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onOrbClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.27f
            val dynamicRadius = baseRadius * (1f + smoothedEnergy * 0.34f)

            // 1. Deep Ambient Radial Aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.36f + smoothedEnergy * 0.24f),
                        secondaryColor.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.minDimension * (0.48f + smoothedEnergy * 0.08f)
                ),
                radius = size.minDimension * 0.50f,
                center = center
            )

            // 2. Concentric Acoustic Ripple Rings (during Listening / Speaking / Memory Recall)
            val ringCount = 3
            for (rIdx in 1..ringCount) {
                val ringPhase = ((phasePrimary / (2f * PI.toFloat())) + rIdx * 0.33f) % 1f
                val ringRadius = dynamicRadius + ringPhase * (size.minDimension * 0.21f)
                val ringAlpha = ((1f - ringPhase) * (0.14f + smoothedEnergy * 0.32f)).coerceIn(0f, 0.55f)
                drawCircle(
                    color = if (rIdx % 2 == 0) secondaryColor.copy(alpha = ringAlpha) else primaryColor.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = (2.2f - rIdx * 0.4f).dp.toPx())
                )
            }

            // 3. Outer Harmonic Fluid Ribbon (Layer 3)
            buildHarmonicBlobPath(
                path = reusablePath3,
                center = center,
                baseRadius = dynamicRadius * 1.12f,
                energy = smoothedEnergy,
                phase = phaseSecondary,
                lobes = if (callState == VoiceCallState.SPEAKING) 7 else 5,
                harmonicScale = 0.16f
            )
            drawPath(
                path = reusablePath3,
                brush = Brush.linearGradient(
                    colors = listOf(
                        secondaryColor.copy(alpha = 0.32f),
                        primaryColor.copy(alpha = 0.22f)
                    )
                )
            )
            drawPath(
                path = reusablePath3,
                color = secondaryColor.copy(alpha = 0.65f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )

            // 4. Mid Harmonic Fluid Shell (Layer 2)
            buildHarmonicBlobPath(
                path = reusablePath2,
                center = center,
                baseRadius = dynamicRadius * 0.98f,
                energy = smoothedEnergy,
                phase = phasePrimary * 1.3f,
                lobes = if (callState == VoiceCallState.THINKING) 6 else 4,
                harmonicScale = 0.14f
            )
            drawPath(
                path = reusablePath2,
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.72f),
                        secondaryColor.copy(alpha = 0.42f)
                    ),
                    center = center,
                    radius = dynamicRadius * 1.15f
                )
            )

            // 5. Inner Core Luminescence Blob (Layer 1)
            buildHarmonicBlobPath(
                path = reusablePath1,
                center = center,
                baseRadius = dynamicRadius * 0.76f,
                energy = smoothedEnergy * 0.85f,
                phase = -phasePrimary * 1.7f,
                lobes = 3,
                harmonicScale = 0.10f
            )
            drawPath(
                path = reusablePath1,
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.88f),
                        coreGlowColor.copy(alpha = 0.85f),
                        primaryColor.copy(alpha = 0.75f)
                    ),
                    center = Offset(
                        center.x + cos(phasePrimary) * 8f,
                        center.y + sin(phasePrimary) * 8f
                    ),
                    radius = dynamicRadius * 0.85f
                )
            )

            // 6. Radial Frequency Bars around the equator when actively Speaking or Listening
            if (callState == VoiceCallState.SPEAKING || callState == VoiceCallState.LISTENING) {
                drawEquatorialSpectrumTicks(
                    center = center,
                    innerRadius = dynamicRadius * 1.18f,
                    energy = smoothedEnergy,
                    phase = phasePrimary,
                    color = coreGlowColor
                )
            }
        }
    }
}

private fun buildHarmonicBlobPath(
    path: Path,
    center: Offset,
    baseRadius: Float,
    energy: Float,
    phase: Float,
    lobes: Int,
    harmonicScale: Float
) {
    path.reset()
    val steps = 96
    val angleStep = (2.0 * PI) / steps

    for (i in 0..steps) {
        val theta = (i * angleStep).toFloat()
        val wave1 = sin(theta * lobes + phase)
        val wave2 = cos(theta * (lobes + 2) - phase * 1.4f)
        val wave3 = sin(theta * 2f + phase * 0.7f)

        val displacement = baseRadius * harmonicScale * (0.25f + energy * 0.95f) *
            (0.55f * wave1 + 0.30f * wave2 + 0.15f * wave3)

        val r = baseRadius + displacement
        val x = center.x + r * cos(theta)
        val y = center.y + r * sin(theta)

        if (i == 0) {
            path.moveTo(x, y)
        } else {
            path.lineTo(x, y)
        }
    }
    path.close()
}

private fun DrawScope.drawEquatorialSpectrumTicks(
    center: Offset,
    innerRadius: Float,
    energy: Float,
    phase: Float,
    color: Color
) {
    val tickCount = 36
    val step = (2.0 * PI) / tickCount
    for (i in 0 until tickCount) {
        val angle = (i * step).toFloat()
        val harmonic = (0.35f + 0.65f * kotlin.math.abs(sin(angle * 4f + phase * 2f))) * energy
        val tickLength = (4.dp.toPx()) + (18.dp.toPx() * harmonic)

        val start = Offset(
            x = center.x + innerRadius * cos(angle),
            y = center.y + innerRadius * sin(angle)
        )
        val end = Offset(
            x = center.x + (innerRadius + tickLength) * cos(angle),
            y = center.y + (innerRadius + tickLength) * sin(angle)
        )
        drawLine(
            color = color.copy(alpha = (0.25f + harmonic * 0.65f).coerceIn(0.15f, 0.85f)),
            start = start,
            end = end,
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}
