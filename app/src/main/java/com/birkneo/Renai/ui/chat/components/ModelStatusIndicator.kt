package com.birkneo.Renai.ui.chat.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ai.ModelStatus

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
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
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
