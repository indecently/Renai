package com.birkneo.Renai.ui.chat.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ui.theme.RenaiNeuralWave

@Composable
fun ModelStatusIndicator(
    status: ModelStatus,
    isGenerating: Boolean = false,
    isThinking: Boolean = false,
    isRecording: Boolean = false,
    isCompressing: Boolean = false,
    isSpeaking: Boolean = false,
    isSearchingWeb: Boolean = false,
    isReadingWebPage: Boolean = false
) {
    val text = when {
        status is ModelStatus.Error -> "Model Error"
        status is ModelStatus.Loading -> {
            if (status.progress >= 1.0f) {
                "Initializing AI..."
            } else {
                "Loading... ${(status.progress * 100).toInt()}%"
            }
        }
        status is ModelStatus.NotLoaded -> "Model Not Loaded"
        isRecording -> "Listening..."
        isSearchingWeb -> "Searching the Web..."
        isReadingWebPage -> "Reading Web Page..."
        isGenerating && isThinking -> "Thinking..."
        isGenerating -> "Responding..."
        isCompressing -> "Distilling Memory..."
        isSpeaking -> "Speaking Aloud..."
        else -> "Model Ready"
    }

    val targetColor = when {
        status is ModelStatus.Error -> MaterialTheme.colorScheme.error
        status is ModelStatus.Loading -> MaterialTheme.colorScheme.primary
        status is ModelStatus.NotLoaded -> MaterialTheme.colorScheme.outline
        isRecording -> MaterialTheme.colorScheme.error
        isSearchingWeb || isReadingWebPage || isGenerating || isCompressing -> MaterialTheme.colorScheme.tertiary
        isSpeaking -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondary
    }

    val color by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 280),
        label = "statusDotColor"
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
        when {
            status is ModelStatus.Loading -> {
                val progress = status.progress.coerceIn(0.05f, 1f)
                Canvas(modifier = Modifier.size(11.dp)) {
                    val strokePx = 1.6.dp.toPx()
                    drawCircle(
                        color = color.copy(alpha = 0.22f),
                        style = Stroke(width = strokePx)
                    )
                    drawArc(
                        color = color,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }
            }
            isRecording -> {
                val transition = rememberInfiniteTransition(label = "StatusRecordPulse")
                val pulse by transition.animateFloat(
                    initialValue = 0.55f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(680, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "RecordPulse"
                )
                Canvas(modifier = Modifier.size(10.dp)) {
                    drawCircle(color = color.copy(alpha = 0.28f * pulse), radius = size.minDimension * 0.5f)
                    drawCircle(color = color, radius = size.minDimension * 0.28f)
                }
            }
            isSearchingWeb || isReadingWebPage -> {
                val transition = rememberInfiniteTransition(label = "StatusWebOrbit")
                val angle by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(1100, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "WebOrbitAngle"
                )
                Canvas(modifier = Modifier.size(11.dp)) {
                    val strokePx = 1.5.dp.toPx()
                    drawArc(
                        color = color,
                        startAngle = angle,
                        sweepAngle = 210f,
                        useCenter = false,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                    drawCircle(color = color.copy(alpha = 0.7f), radius = 1.8.dp.toPx())
                }
            }
            isGenerating || isCompressing || isSpeaking -> {
                RenaiNeuralWave(
                    color = color,
                    modifier = Modifier.size(width = 13.dp, height = 10.dp),
                    barCount = 3,
                    isActive = true
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
        }
        Spacer(modifier = Modifier.width(6.dp))
        AnimatedContent(
            targetState = text,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "statusIndicatorText"
        ) { currentText ->
            Text(
                text = currentText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
