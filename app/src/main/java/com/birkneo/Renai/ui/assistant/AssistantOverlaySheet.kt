package com.birkneo.Renai.ui.assistant

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ai.assistant.AssistantInferenceManager
import com.birkneo.Renai.ai.assistant.AssistantUiState
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiStaggeredCapsuleEntrance

/**
 * Floating Material 3 Expressive Digital Assistant Overlay Sheet.
 *
 * Designed in Renai's signature SmoothPillyPilly capsule architecture (`28.dp`–`36.dp` pills,
 * tactile elastic press modifiers, and spring-physics morphing). Operates seamlessly over
 * any foreground Android app via `GemmaAssistantSession` or as an in-app quick assistant sheet.
 */
@Composable
fun AssistantOverlaySheet(
    manager: AssistantInferenceManager,
    onDismissOverlay: () -> Unit,
    onOpenInFullChat: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by manager.uiState.collectAsState()
    val view = LocalView.current
    val context = LocalContext.current
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Auto-scroll to the bottom as messages or streaming tokens arrive
    LaunchedEffect(uiState.messages.size, uiState.streamingText) {
        val totalItems = uiState.messages.size + if (uiState.isGenerating || uiState.streamingText.isNotEmpty()) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onDismissOverlay()
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp)
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* Consume taps inside the capsule archipelago */ },
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Top Floating Status & Handoff Pill Island
            AssistantHeaderIsland(
                uiState = uiState,
                onToggleAutoSpeak = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    manager.toggleAutoSpeak()
                },
                onNewSession = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    manager.startNewOverlaySession()
                },
                onOpenInFullChat = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (uiState.sessionId.isNotEmpty()) {
                        onOpenInFullChat(uiState.sessionId)
                    }
                },
                onClose = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onDismissOverlay()
                },
                modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 0)
            )

            // 2. Screen Context & Quick Action Capsule Row
            AssistantQuickActionsRow(
                uiState = uiState,
                onToggleScreenContext = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    manager.toggleAttachScreenContext()
                },
                onToggleScreenshot = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    manager.toggleAttachScreenshot()
                },
                onQuickPrompt = { prompt, forceScreen ->
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    manager.submitPrompt(promptText = prompt, forceIncludeScreenContext = forceScreen)
                },
                modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 1)
            )

            // 3. Morphing Conversation & Live Streaming Capsule
            val hasConversation = uiState.messages.isNotEmpty() ||
                uiState.isGenerating ||
                uiState.streamingText.isNotEmpty() ||
                uiState.modelLoadingProgress != null ||
                !uiState.error.isNullOrBlank()

            AnimatedVisibility(
                visible = hasConversation,
                enter = fadeIn(tween(220)) + expandVertically(
                    animationSpec = spring(
                        dampingRatio = 0.80f,
                        stiffness = 360f
                    )
                ),
                exit = fadeOut(tween(160)) + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(30.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    tonalElevation = 4.dp,
                    shadowElevation = 14.dp,
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 390.dp)
                        .animateContentSize(animationSpec = RenaiMotion.FluidSizeSpring)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (uiState.modelLoadingProgress != null) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = uiState.statusLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                LinearProgressIndicator(
                                    progress = { uiState.modelLoadingProgress ?: 0f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        if (!uiState.error.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = uiState.error ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = uiState.messages,
                                key = { it.id }
                            ) { msg ->
                                AssistantMessageCapsule(
                                    message = msg,
                                    isSpeaking = uiState.isSpeaking,
                                    onCopy = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        copyTextToClipboard(context, msg.text)
                                    },
                                    onSpeak = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        manager.speakMessage(msg.text)
                                    }
                                )
                            }

                            if (uiState.isGenerating || uiState.streamingText.isNotEmpty()) {
                                item(key = "assistant_live_stream") {
                                    AssistantStreamingBubble(
                                        streamingText = uiState.streamingText,
                                        isThinking = uiState.isThinking,
                                        statusLabel = uiState.statusLabel
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Bottom Multimodal Input & Voice Capsule Island
            AssistantInputCapsule(
                inputText = inputText,
                onInputChanged = { inputText = it },
                uiState = uiState,
                onToggleVoice = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (uiState.isListening) {
                        manager.stopVoiceInput(commitTranscript = true)
                    } else {
                        manager.startVoiceInput()
                    }
                },
                onSendOrStop = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (uiState.isGenerating) {
                        manager.stopGeneration()
                    } else if (inputText.isNotBlank()) {
                        val toSend = inputText
                        inputText = ""
                        manager.submitPrompt(toSend)
                    } else if (uiState.isListening) {
                        manager.stopVoiceInput(commitTranscript = true)
                    }
                },
                modifier = Modifier.renaiStaggeredCapsuleEntrance(index = 2)
            )
        }
    }
}

@Composable
private fun AssistantHeaderIsland(
    uiState: AssistantUiState,
    onToggleAutoSpeak: () -> Unit,
    onNewSession: () -> Unit,
    onOpenInFullChat: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "AssistantPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(780),
            repeatMode = RepeatMode.Reverse
        ),
        label = "StatusDotScale"
    )

    val statusDotColor by animateColorAsState(
        targetValue = when {
            uiState.error != null -> MaterialTheme.colorScheme.error
            uiState.isListening -> MaterialTheme.colorScheme.tertiary
            uiState.isGenerating -> MaterialTheme.colorScheme.primary
            uiState.isModelLoaded -> Color(0xFF34C759)
            else -> MaterialTheme.colorScheme.outline
        },
        label = "StatusDotColor"
    )

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Status Capsule
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
            tonalElevation = 4.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .graphicsLayer {
                            val s = if (uiState.isGenerating || uiState.isListening) pulseScale else 1f
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(statusDotColor)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Renai Assistant",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (uiState.isGenerating) {
                            "${uiState.statusLabel} • Runs in background if closed"
                        } else {
                            uiState.statusLabel
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Auto-Speak TTS Toggle
                IconButton(
                    onClick = onToggleAutoSpeak,
                    modifier = Modifier
                        .size(34.dp)
                        .renaiElasticPress()
                ) {
                    Icon(
                        imageVector = if (uiState.autoSpeakEnabled) AppIcons.VolumeUp else Icons.Rounded.VolumeOff,
                        contentDescription = "Toggle Voice Readout",
                        tint = if (uiState.autoSpeakEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Reset / New Overlay Session
                IconButton(
                    onClick = onNewSession,
                    modifier = Modifier
                        .size(34.dp)
                        .renaiElasticPress()
                ) {
                    Icon(
                        imageVector = AppIcons.Reset,
                        contentDescription = "New Assistant Session",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Right Handoff ("Open in Full Chat") & Dismiss Island
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
            tonalElevation = 4.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier.height(48.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Surface(
                    onClick = onOpenInFullChat,
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .height(36.dp)
                        .renaiElasticPress()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open in Full Chat",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Full Chat",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(38.dp)
                        .renaiElasticPress()
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = "Dismiss Overlay",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantQuickActionsRow(
    uiState: AssistantUiState,
    onToggleScreenContext: () -> Unit,
    onToggleScreenshot: () -> Unit,
    onQuickPrompt: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!uiState.screenContextSummary.isNullOrBlank()) {
            val active = uiState.attachScreenContext
            Surface(
                onClick = onToggleScreenContext,
                shape = RoundedCornerShape(20.dp),
                color = if (active) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.88f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                ),
                modifier = Modifier
                    .height(36.dp)
                    .renaiElasticPress()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ScreenshotMonitor,
                        contentDescription = null,
                        tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (active) "Screen Context Attached" else "Attach Screen Text",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            QuickChipPill(
                label = "Summarize Screen",
                onClick = {
                    onQuickPrompt("Summarize what is currently on my screen clearly and concisely.", true)
                }
            )
        }

        if (!uiState.capturedScreenshotPath.isNullOrBlank()) {
            val active = uiState.attachScreenshot
            Surface(
                onClick = onToggleScreenshot,
                shape = RoundedCornerShape(20.dp),
                color = if (active) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.88f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (active) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                ),
                modifier = Modifier
                    .height(36.dp)
                    .renaiElasticPress()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Image,
                        contentDescription = null,
                        tint = if (active) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (active) "Screenshot Attached" else "Attach Screenshot",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        QuickChipPill(
            label = "Key Takeaways",
            onClick = {
                onQuickPrompt(
                    "Give me the top 3 key takeaways or action items from this context.",
                    !uiState.screenContextSummary.isNullOrBlank()
                )
            }
        )

        QuickChipPill(
            label = "Draft Reply",
            onClick = {
                onQuickPrompt(
                    "Draft a concise, natural reply based on the current conversation or screen.",
                    !uiState.screenContextSummary.isNullOrBlank()
                )
            }
        )

        QuickChipPill(
            label = "Explain Simply",
            onClick = {
                onQuickPrompt(
                    "Explain the main concept here in simple, practical terms.",
                    !uiState.screenContextSummary.isNullOrBlank()
                )
            }
        )
    }
}

@Composable
private fun QuickChipPill(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
        tonalElevation = 2.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .height(36.dp)
            .renaiElasticPress()
            .renaiOrbitalBorder(
                isPill = true,
                borderWidth = 0.95.dp,
                baseAlpha = 0.14f,
                glowAlpha = 0.36f,
                phaseOffsetDegrees = (kotlin.math.abs(label.hashCode()) % 360).toFloat()
            )
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun AssistantMessageCapsule(
    message: ChatMessage,
    isSpeaking: Boolean,
    onCopy: () -> Unit,
    onSpeak: () -> Unit
) {
    val isUser = message.role == MessageRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 22.dp,
                topEnd = 22.dp,
                bottomStart = if (isUser) 22.dp else 8.dp,
                bottomEnd = if (isUser) 8.dp else 22.dp
            ),
            color = if (isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            },
            border = if (!isUser) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            } else null,
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    lineHeight = 20.sp
                )

                if (!isUser && message.text.isNotBlank()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = onCopy,
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            modifier = Modifier
                                .height(26.dp)
                                .renaiElasticPress()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Copy,
                                    contentDescription = "Copy",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Copy",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Surface(
                            onClick = onSpeak,
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            modifier = Modifier
                                .height(26.dp)
                                .renaiElasticPress()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSpeaking) AppIcons.Stop else AppIcons.VolumeUp,
                                    contentDescription = "Speak",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (isSpeaking) "Stop" else "Speak",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantStreamingBubble(
    streamingText: String,
    isThinking: Boolean,
    statusLabel: String
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = RenaiMotion.FluidSizeSpring)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isThinking || streamingText.isBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (streamingText.isNotBlank()) {
                Text(
                    text = streamingText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 20.sp
                )
            }
        }
    }
}

@Composable
private fun AssistantInputCapsule(
    inputText: String,
    onInputChanged: (String) -> Unit,
    uiState: AssistantUiState,
    onToggleVoice: () -> Unit,
    onSendOrStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val micScale by animateFloatAsState(
        targetValue = if (uiState.isListening) {
            1f + (uiState.micAmplitude.coerceIn(0f, 1f) * 0.25f)
        } else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "MicPulseScale"
    )

    Surface(
        shape = RoundedCornerShape(34.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
        shadowElevation = 16.dp,
        border = BorderStroke(
            width = 1.dp,
            color = if (uiState.isListening) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            }
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Live Voice Mic Button
            Surface(
                onClick = onToggleVoice,
                shape = CircleShape,
                color = if (uiState.isListening) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.75f)
                },
                modifier = Modifier
                    .size(44.dp)
                    .graphicsLayer {
                        scaleX = micScale
                        scaleY = micScale
                    }
                    .renaiElasticPress()
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (uiState.isListening) AppIcons.Audio else AppIcons.Mic,
                        contentDescription = "Voice Input",
                        tint = if (uiState.isListening) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Text Input or Live Partial Speech Transcript
            Box(modifier = Modifier.weight(1f)) {
                if (uiState.isListening && inputText.isEmpty()) {
                    Text(
                        text = uiState.partialTranscript.ifBlank { "Listening... speak now" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)
                    )
                } else {
                    TextField(
                        value = inputText,
                        onValueChange = onInputChanged,
                        placeholder = {
                            Text(
                                text = "Ask Renai anything...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        },
                        singleLine = false,
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onSendOrStop() }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Send / Stop Generation Capsule Button
            val canAct = uiState.isGenerating || inputText.isNotBlank() || uiState.isListening
            AnimatedContent(
                targetState = uiState.isGenerating,
                transitionSpec = {
                    (scaleIn(spring(dampingRatio = 0.7f, stiffness = 400f)) + fadeIn()) togetherWith
                        (scaleOut() + fadeOut())
                },
                label = "SendOrStopMorph"
            ) { generating ->
                Surface(
                    onClick = onSendOrStop,
                    enabled = canAct,
                    shape = CircleShape,
                    color = when {
                        generating -> MaterialTheme.colorScheme.errorContainer
                        canAct -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .renaiElasticPress(enabled = canAct)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (generating) AppIcons.Stop else AppIcons.Send,
                            contentDescription = if (generating) "Stop Generation" else "Send Prompt",
                            tint = when {
                                generating -> MaterialTheme.colorScheme.onErrorContainer
                                canAct -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Renai Assistant Response", text))
}
