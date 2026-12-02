package com.birkneo.Renai.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireHeroShowcase
import com.birkneo.Renai.ui.startup.AppStartupPhase
import com.birkneo.Renai.ui.startup.AppStartupState
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiMotion
import kotlinx.coroutines.flow.StateFlow

/**
 * Full-screen, opaque application-wide startup loading screen shown on cold boot.
 *
 * Keeps the user visually anchored while:
 * 1. Core services, Room DB, DataStore, and Dreadmire assets initialize off the main thread.
 * 2. The underlying Compose UI mounts, renders initial frames, and settles cleanly.
 * 3. Any configured local AI model loads into memory without competing with first-frame UI work.
 * 4. Post-load frames stabilize before revealing the interactive interface.
 */
@Composable
fun AppBootLoadingScreen(
    startupStateFlow: StateFlow<AppStartupState>
) {
    val startupState by startupStateFlow.collectAsState()

    BackHandler(enabled = startupState.isBootActive) {
        // Consume back presses during initial boot so startup cannot be interrupted mid-load.
    }

    AnimatedVisibility(
        visible = startupState.isBootActive,
        enter = EnterTransition.None,
        exit = fadeOut(tween(durationMillis = 360, easing = RenaiMotion.ExpressiveExitEasing)) +
            scaleOut(
                targetScale = 1.03f,
                animationSpec = tween(durationMillis = 360, easing = RenaiMotion.ExpressiveExitEasing)
            )
    ) {
        val colorScheme = MaterialTheme.colorScheme
        val animatedProgress by animateFloatAsState(
            targetValue = startupState.progress.coerceIn(0f, 1f),
            animationSpec = spring(dampingRatio = 0.88f, stiffness = 280f),
            label = "BootProgress"
        )

        val mascotState = when (startupState.phase) {
            AppStartupPhase.INITIALIZING_SYSTEM -> DreadmireAnimationState.REVIEW
            AppStartupPhase.WARMING_UI -> DreadmireAnimationState.WAITING
            AppStartupPhase.LOADING_MODEL -> {
                if ((startupState.modelProgress ?: 0f) >= 0.99f) {
                    DreadmireAnimationState.JUMPING
                } else {
                    DreadmireAnimationState.THINKING
                }
            }
            AppStartupPhase.STABILIZING -> DreadmireAnimationState.JUMPING
            AppStartupPhase.READY -> DreadmireAnimationState.WAVING
        }

        val mascotBadge = when (startupState.phase) {
            AppStartupPhase.INITIALIZING_SYSTEM -> "Booting System"
            AppStartupPhase.WARMING_UI -> "Settling Interface"
            AppStartupPhase.LOADING_MODEL -> "Loading Local Model"
            AppStartupPhase.STABILIZING -> "Finalizing"
            AppStartupPhase.READY -> "Ready"
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            colorScheme.background,
                            colorScheme.surfaceVariant.copy(alpha = 0.18f),
                            colorScheme.background
                        )
                    )
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = colorScheme.primaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(
                        width = 1.dp,
                        color = colorScheme.primary.copy(alpha = 0.16f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Welcome,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = colorScheme.primary
                        )
                        Text(
                            text = "RENAI",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = colorScheme.onPrimaryContainer
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                DreadmireHeroShowcase(
                    state = mascotState,
                    spriteSize = 128.dp,
                    statusBadgeText = mascotBadge,
                    interactiveTap = false
                )

                Spacer(modifier = Modifier.height(28.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = colorScheme.surfaceVariant.copy(alpha = 0.36f),
                    border = BorderStroke(
                        width = 1.dp,
                        color = colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AnimatedContent(
                            targetState = startupState.statusTitle,
                            transitionSpec = {
                                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                            },
                            label = "BootTitle"
                        ) { title ->
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onBackground,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        AnimatedContent(
                            targetState = startupState.statusDetail,
                            transitionSpec = {
                                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                            },
                            label = "BootDetail"
                        ) { detail ->
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(CircleShape),
                                color = colorScheme.primary,
                                trackColor = colorScheme.surfaceVariant
                            )
                            Text(
                                text = "${(animatedProgress * 100f).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.primary
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        BootStagePills(
                            phase = startupState.phase,
                            hasModelToPreload = startupState.hasModelToPreload
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BootStagePills(
    phase: AppStartupPhase,
    hasModelToPreload: Boolean
) {
    val thirdLabel = if (hasModelToPreload) "Model" else "Launch"
    val thirdIcon = if (hasModelToPreload) AppIcons.Model else AppIcons.Check
    val thirdActive = if (hasModelToPreload) {
        phase == AppStartupPhase.LOADING_MODEL
    } else {
        phase == AppStartupPhase.STABILIZING
    }
    val thirdComplete = if (hasModelToPreload) {
        phase == AppStartupPhase.STABILIZING || phase == AppStartupPhase.READY
    } else {
        phase == AppStartupPhase.READY
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BootStageChip(
            modifier = Modifier.weight(1f),
            label = "System",
            icon = AppIcons.Storage,
            isActive = phase == AppStartupPhase.INITIALIZING_SYSTEM,
            isComplete = phase.ordinal > AppStartupPhase.INITIALIZING_SYSTEM.ordinal
        )
        BootStageChip(
            modifier = Modifier.weight(1f),
            label = "Interface",
            icon = AppIcons.Palette,
            isActive = phase == AppStartupPhase.WARMING_UI,
            isComplete = phase.ordinal > AppStartupPhase.WARMING_UI.ordinal
        )
        BootStageChip(
            modifier = Modifier.weight(1f),
            label = thirdLabel,
            icon = thirdIcon,
            isActive = thirdActive,
            isComplete = thirdComplete
        )
    }
}

@Composable
private fun BootStageChip(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector,
    isActive: Boolean,
    isComplete: Boolean
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = when {
            isComplete -> colorScheme.primaryContainer.copy(alpha = 0.7f)
            isActive -> colorScheme.primary.copy(alpha = 0.16f)
            else -> colorScheme.surface.copy(alpha = 0.55f)
        },
        animationSpec = tween(220),
        label = "BootChipContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            isComplete -> colorScheme.onPrimaryContainer
            isActive -> colorScheme.primary
            else -> colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
        },
        animationSpec = tween(220),
        label = "BootChipContent"
    )
    val borderColor: Color = when {
        isActive -> colorScheme.primary.copy(alpha = 0.45f)
        isComplete -> colorScheme.primary.copy(alpha = 0.2f)
        else -> colorScheme.outlineVariant.copy(alpha = 0.25f)
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(width = 1.dp, color = borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = if (isComplete) AppIcons.Check else icon,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = contentColor
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isActive || isComplete) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
