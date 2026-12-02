package com.birkneo.Renai.ui.onboarding.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireHeroShowcase
import com.birkneo.Renai.ui.theme.AppIcons

@Composable
fun ModelSetupPage(
    modelStatus: ModelStatus,
    onLoadClick: () -> Unit,
    compatibilityReport: com.birkneo.Renai.util.DeviceCompatibilityChecker.CompatibilityReport? = null,
    onDeferModelSetup: (() -> Unit)? = null
) {
    val view = LocalView.current
    val mascotState = when (modelStatus) {
        is ModelStatus.Ready -> DreadmireAnimationState.JUMPING
        is ModelStatus.Loading -> DreadmireAnimationState.THINKING
        is ModelStatus.Error -> DreadmireAnimationState.FAILED
        is ModelStatus.NotLoaded -> DreadmireAnimationState.WAITING
    }
    val statusBadge = when (modelStatus) {
        is ModelStatus.Ready -> "Engine Verified & Ready"
        is ModelStatus.Loading -> "Loading Neural Weights..."
        is ModelStatus.Error -> "Model Load Issue"
        is ModelStatus.NotLoaded -> "Select a .litertlm Brain"
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        DreadmireHeroShowcase(
            state = mascotState,
            spriteSize = 104.dp,
            statusBadgeText = statusBadge
        )
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "Pick a brain",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Renai runs natively on 64-bit ARM (Android 15+). Select a local .litertlm / .bin model file, or finish onboarding and download one from Hugging Face in Settings.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 22.sp
        )
        
        Spacer(modifier = Modifier.height(16.dp))

        compatibilityReport?.let { report ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (report.warnings.isEmpty())
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                    else
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)
                )
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Hardware & Storage Check: ${if (report.isAbiSupported) "arm64-v8a Verified" else "Unsupported ABI"} • ${report.formattedFreeStorageGb} Free • ${report.formattedTotalRamGb} RAM",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (report.warnings.isNotEmpty()) {
                        report.warnings.forEach { warning ->
                            Text(
                                text = "• $warning",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    } else {
                        Text(
                            text = "Device meets all Android 15+ NPU/GPU and storage requirements for local models.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            shadowElevation = 1.dp
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (modelStatus is ModelStatus.Ready) {
                    Icon(
                        AppIcons.Check, 
                        contentDescription = null, 
                        tint = MaterialTheme.colorScheme.secondary, 
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        "AI Engine Ready!", 
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, 
                        color = MaterialTheme.colorScheme.secondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    if (modelStatus is ModelStatus.Error) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                        ) {
                            Text(
                                text = modelStatus.message,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(12.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    val hasEnoughStorage = compatibilityReport?.hasMinimumImportStorage ?: true

                    Button(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onLoadClick()
                        },
                        enabled = modelStatus !is ModelStatus.Loading && hasEnoughStorage,
                        shape = RoundedCornerShape(28.dp), // Pill Shape
                        modifier = Modifier.height(56.dp).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp)
                    ) {
                        Icon(AppIcons.Upload, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            if (modelStatus is ModelStatus.Error) "Try Another Model" else "Select Local Model File",
                            fontWeight = FontWeight.Bold, 
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    if (onDeferModelSetup != null && modelStatus !is ModelStatus.Loading) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                onDeferModelSetup()
                            }
                        ) {
                            Text(
                                "Set up or download model later in Settings",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = modelStatus is ModelStatus.Loading,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    val status = modelStatus as? ModelStatus.Loading
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(modifier = Modifier.height(24.dp))
                        LinearProgressIndicator(
                            progress = { status?.progress ?: 0f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            "Processing: ${((status?.progress ?: 0f) * 100).toInt()}%", 
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
