package com.birkneo.Renai.ui.isolates.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.DarkColorScheme
import com.birkneo.Renai.ui.theme.LightColorScheme
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiElasticPress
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
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    var isFabExpanded by remember { mutableStateOf(false) }

    // Pre-allocated session IDs so the Regular Chat & Incognito Chat pills can bind
    // directly into SharedTransitionLayout and morph into the new ChatScreen!
    val pendingRegularSessionId = remember { java.util.UUID.randomUUID().toString() }
    val pendingIncognitoSessionId = remember { java.util.UUID.randomUUID().toString() }
    var launchingIncognito by remember { mutableStateOf<Boolean?>(null) }

    val menuColorScheme = remember(isDark) {
        if (isDark) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicLightColorScheme(context) else LightColorScheme
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(context) else DarkColorScheme
        }
    }

    val rotation by animateFloatAsState(
        targetValue = if (isFabExpanded) 45f else 0f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 360f),
        label = "FabRotation"
    )

    val alignment = if (bottomSearchBar) Alignment.BottomCenter else Alignment.BottomEnd
    val baseBottomPadding = if (bottomSearchBar) 92.dp else 16.dp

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
                    .background(Color.Black.copy(alpha = 0.28f))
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .align(alignment)
                    .padding(bottom = baseBottomPadding + 72.dp)
            ) {
                var showSecond by remember { mutableStateOf(false) }
                var showThird by remember { mutableStateOf(false) }
                var showFourth by remember { mutableStateOf(false) }
                var showFifth by remember { mutableStateOf(false) }

                LaunchedEffect(isFabExpanded) {
                    if (isFabExpanded) {
                        delay(55)
                        showSecond = true
                        delay(55)
                        showThird = true
                        delay(55)
                        showFourth = true
                        delay(55)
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
                        containerColor = menuColorScheme.secondaryContainer,
                        contentColor = menuColorScheme.onSecondaryContainer,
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
                            containerColor = menuColorScheme.tertiary,
                            contentColor = menuColorScheme.onTertiary,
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
                        containerColor = menuColorScheme.tertiaryContainer,
                        contentColor = menuColorScheme.onTertiaryContainer,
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
                        containerColor = menuColorScheme.secondary,
                        contentColor = menuColorScheme.onSecondary,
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
                        containerColor = menuColorScheme.primary,
                        contentColor = menuColorScheme.onPrimary,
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

            FloatingActionButton(
                onClick = {
                    if (!isGenerating) {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        isFabExpanded = !isFabExpanded
                    }
                },
                modifier = Modifier
                    .align(alignment)
                    .padding(bottom = baseBottomPadding)
                    .renaiElasticPress(0.90f),
                containerColor = if (isGenerating) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                else if (isFabExpanded) MaterialTheme.colorScheme.surfaceVariant else menuColorScheme.primary,
                contentColor = if (isGenerating) MaterialTheme.colorScheme.outline
                else if (isFabExpanded) MaterialTheme.colorScheme.onSurfaceVariant else menuColorScheme.onPrimary
            ) {
                Icon(
                    AppIcons.Add,
                    contentDescription = "Create options",
                    modifier = Modifier.rotate(rotation)
                )
            }
        }
    }
}
