package com.birkneo.Renai.ui.chat.components

import android.media.MediaPlayer
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.theme.AppIcons

@Composable
fun AudioPlayer(uri: String, contentColor: Color, containerColor: Color) {
    val context = LocalContext.current
    val view = LocalView.current
    var isPlaying by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            player?.release()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (isPlaying) {
                    player?.pause()
                    isPlaying = false
                } else {
                    if (player == null) {
                        player = MediaPlayer.create(context, Uri.parse(uri))?.apply {
                            setOnCompletionListener {
                                isPlaying = false
                            }
                        }
                    }
                    player?.start()
                    isPlaying = true
                }
            },
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                if (isPlaying) AppIcons.Pause else AppIcons.Play,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = contentColor
            )
        }
        Spacer(modifier = Modifier.width(8.dp))

        val transition = rememberInfiniteTransition(label = "player_bars")
        val barHeight by transition.animateFloat(
            initialValue = 4f,
            targetValue = 12f,
            animationSpec = infiniteRepeatable(
                animation = tween(500),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bar_height"
        )

        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(15) { index ->
                val h = if (isPlaying) (barHeight * (1 + index % 3 * 0.5f)) else 4f
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(h.dp)
                        .clip(CircleShape)
                        .background(contentColor.copy(alpha = 0.6f))
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = "Voice", color = contentColor, style = MaterialTheme.typography.labelSmall)
    }
}
