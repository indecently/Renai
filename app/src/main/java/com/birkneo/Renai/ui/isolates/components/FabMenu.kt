package com.birkneo.Renai.ui.isolates.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import kotlinx.coroutines.delay

@Composable
fun FabMenu(
    isGenerating: Boolean,
    bottomSearchBar: Boolean,
    onNewSession: (isIncognito: Boolean, preallocatedSessionId: String) -> Unit,
    workspaceEnabled: Boolean = false,
    imageGenerationInProgress: Boolean = false,
    onOpenWorkspace: () -> Unit = {},
    onOpenImageGeneration: () -> Unit = {},
    onImportConversationArchive: () -> Unit = {}
) {
    val view = LocalView.current
    var isFabExpanded by remember { mutableStateOf(false) }

    // Pre-allocated session IDs so the Regular Chat & Incognito Chat pills can bind
    // directly into SharedTransitionLayout and morph into the new ChatScreen!
    val pendingRegularSessionId = remember { java.util.UUID.randomUUID().toString() }
    val pendingIncognitoSessionId = remember { java.util.UUID.randomUUID().toString() }
    var launchingIncognito by remember { mutableStateOf<Boolean?>(null) }

    val rotation by animateFloatAsState(
        targetValue = if (isFabExpanded) 45f else 0f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 360f),
        label = "FabRotation"
    )

    val fabContainerColor by animateColorAsState(
        targetValue = when {
            isGenerating -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            isFabExpanded -> MaterialTheme.colorScheme.surfaceContainerHighest
            else -> MaterialTheme.colorScheme.primaryContainer
        },
        label = "FabContainerColor"
    )

    val fabContentColor by animateColorAsState(
        targetValue = when {
            isGenerating -> MaterialTheme.colorScheme.outline
            isFabExpanded -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onPrimaryContainer
        },
        label = "FabContentColor"
    )

    val alignment = if (bottomSearchBar) Alignment.BottomCenter else Alignment.BottomEnd
    val baseBottomPadding = if (bottomSearchBar) 92.dp else 18.dp

    val cascadeEnter = slideInVertically(
        initialOffsetY = { it / 2 },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 400f)
    ) + scaleIn(
        initialScale = 0.80f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 400f)
    ) + fadeIn()

    val cascadeExit = slideOutVertically(
        targetOffsetY = { it / 2 },
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f)
    ) + scaleOut(targetScale = 0.84f) + fadeOut()

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = isFabExpanded,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.30f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        isFabExpanded = false
                    }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                horizontalAlignment = if (bottomSearchBar) Alignment.CenterHorizontally else Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(alignment)
                    .padding(bottom = baseBottomPadding + 74.dp)
            ) {
                var showSecond by remember { mutableStateOf(false) }
                var showThird by remember { mutableStateOf(false) }
                var showFourth by remember { mutableStateOf(false) }
                var showFifth by remember { mutableStateOf(false) }

                LaunchedEffect(isFabExpanded) {
                    if (isFabExpanded) {
                        delay(45)
                        showSecond = true
                        delay(45)
                        showThird = true
                        delay(45)
                        showFourth = true
                        delay(45)
                        showFifth = true
                    } else {
                        showSecond = false
                        showThird = false
                        showFourth = false
                        showFifth = false
                    }
                }

                AnimatedVisibility(
                    visible = showFifth && launchingIncognito == null,
                    enter = cascadeEnter,
                    exit = cascadeExit
                ) {
                    ExtendedFabItem(
                        label = "Import Chat Archive",
                        icon = AppIcons.Upload,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        phaseOffsetDegrees = 200f,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            isFabExpanded = false
                            onImportConversationArchive()
                        }
                    )
                }

                if (workspaceEnabled && !imageGenerationInProgress) {
                    AnimatedVisibility(
                        visible = showFourth && launchingIncognito == null,
                        enter = cascadeEnter,
                        exit = cascadeExit
                    ) {
                        ExtendedFabItem(
                            label = "Workspace",
                            icon = AppIcons.Code,
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            phaseOffsetDegrees = 150f,
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                isFabExpanded = false
                                onOpenWorkspace()
                            }
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showThird && launchingIncognito == null,
                    enter = cascadeEnter,
                    exit = cascadeExit
                ) {
                    ExtendedFabItem(
                        label = "Image Studio",
                        icon = AppIcons.Image,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        phaseOffsetDegrees = 100f,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            isFabExpanded = false
                            onOpenImageGeneration()
                        }
                    )
                }

                AnimatedVisibility(
                    visible = !imageGenerationInProgress && (showSecond || launchingIncognito == true),
                    enter = cascadeEnter,
                    exit = cascadeExit
                ) {
                    ExtendedFabItem(
                        label = "Incognito Chat",
                        icon = AppIcons.VisibilityOff,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        phaseOffsetDegrees = 50f,
                        modifier = Modifier.renaiSharedCapsuleBounds(
                            key = RenaiSharedKeys.sessionContainer(pendingIncognitoSessionId),
                            clipCornerRadius = 28.dp,
                            zIndexInOverlay = 2f
                        ),
                        onClick = {
                            if (launchingIncognito == null) {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                launchingIncognito = true
                                onNewSession(true, pendingIncognitoSessionId)
                            }
                        }
                    )
                }

                AnimatedVisibility(
                    visible = !imageGenerationInProgress && (isFabExpanded || launchingIncognito == false),
                    enter = cascadeEnter,
                    exit = cascadeExit
                ) {
                    ExtendedFabItem(
                        label = "Regular Chat",
                        icon = AppIcons.ChatOutline,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        phaseOffsetDegrees = 0f,
                        modifier = Modifier.renaiSharedCapsuleBounds(
                            key = RenaiSharedKeys.sessionContainer(pendingRegularSessionId),
                            clipCornerRadius = 28.dp,
                            zIndexInOverlay = 2f
                        ),
                        onClick = {
                            if (launchingIncognito == null) {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                launchingIncognito = false
                                onNewSession(false, pendingRegularSessionId)
                            }
                        }
                    )
                }
            }

            // SmoothPillyPilly Circular Capsule FAB with orbital ring
            Surface(
                onClick = {
                    if (!isGenerating) {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        isFabExpanded = !isFabExpanded
                    }
                },
                shape = CircleShape,
                color = fabContainerColor,
                contentColor = fabContentColor,
                shadowElevation = 8.dp,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(alignment)
                    .padding(bottom = baseBottomPadding)
                    .size(58.dp)
                    .renaiElasticPress(0.90f, enabled = !isGenerating)
                    .renaiOrbitalBorder(
                        isCircle = true,
                        borderWidth = 1.5.dp,
                        baseAlpha = 0.22f,
                        glowAlpha = if (isGenerating) 0.18f else 0.62f,
                        phaseOffsetDegrees = 30f,
                        enabled = !isGenerating
                    )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        AppIcons.Add,
                        contentDescription = "Create options",
                        modifier = Modifier
                            .size(26.dp)
                            .rotate(rotation)
                    )
                }
            }
        }
    }
}
