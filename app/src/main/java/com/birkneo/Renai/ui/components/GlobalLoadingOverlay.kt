package com.birkneo.Renai.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireHeroShowcase
import com.birkneo.Renai.ui.startup.AppStartupState
import kotlinx.coroutines.flow.StateFlow

@Composable
fun GlobalLoadingOverlay(
    statusFlow: StateFlow<ModelStatus>,
    startupStateFlow: StateFlow<AppStartupState>? = null
) {
    val status by statusFlow.collectAsState()
    val isBootActive = if (startupStateFlow != null) {
        val startupState by startupStateFlow.collectAsState()
        startupState.isBootActive
    } else {
        false
    }
    val isLoading = !isBootActive && status is ModelStatus.Loading
    
    AnimatedVisibility(
        visible = isLoading,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f))
                // Intercept all touch events
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(32.dp)
            ) {
                val currentStatus = status
                val pct = if (currentStatus is ModelStatus.Loading) {
                    ((currentStatus.progress) * 100).toInt()
                } else 0

                DreadmireHeroShowcase(
                    state = if (pct >= 100) DreadmireAnimationState.JUMPING else DreadmireAnimationState.THINKING,
                    spriteSize = 112.dp,
                    statusBadgeText = null,
                    interactiveTap = false
                )

                Spacer(modifier = Modifier.height(20.dp))

                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 4.dp
                )
                Spacer(modifier = Modifier.height(20.dp))
                
                val loadingText = if (currentStatus is ModelStatus.Loading) {
                    if (currentStatus.progress >= 1.0f) "IM DOING STUFF BRO..."
                    else "ITS INSIDE ME... $pct%"
                } else ""
                
                Text(
                    text = loadingText,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                
                Spacer(modifier = Modifier.height(8.dp))
                
                Text(
                    text = "The first known political cartoon is Egyptian, and shows Hatshepsut, the only woman pharaoh, pegging her lover and chief architect Senmut..",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
