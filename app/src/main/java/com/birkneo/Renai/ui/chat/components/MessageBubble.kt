package com.birkneo.Renai.ui.chat.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireSprite
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.theme.RenaiNeuralWave
import com.birkneo.Renai.ui.theme.renaiActiveCapsuleBorder
import com.birkneo.Renai.ui.theme.renaiCelebrationSheen
import com.birkneo.Renai.ui.theme.renaiElasticPress
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun StreamingPlaceholder() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DreadmireSprite(
            state = DreadmireAnimationState.THINKING,
            modifier = Modifier.size(32.dp),
            interactiveTap = false,
            cropFocusUpperBody = false
        )
        Spacer(modifier = Modifier.width(10.dp))

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
            border = BorderStroke(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            )
        ) {
            RenaiNeuralWave(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .size(width = 20.dp, height = 12.dp),
                barCount = 4,
                isActive = true
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    message: ChatMessage,
    onLongClick: () -> Unit,
    onSpeak: (String) -> Unit = {},
    isSpeakingThisMessage: Boolean = false,
    showAnimatedMascot: Boolean = true,
    lookAngleDegrees: Float? = null,
    canRegenerate: Boolean = false,
    onEdit: (String) -> Unit = {},
    onCopy: () -> Unit = {},
    onBranch: () -> Unit = {},
    canBranch: Boolean = true,
    onDelete: () -> Unit = {},
    onRegenerate: () -> Unit = {},
    onUrlClick: ((String) -> Unit)? = null,
    isFreshUserPrompt: Boolean = false,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val isUser = message.role == MessageRole.USER
    var showEditDialog by remember { mutableStateOf(false) }
    var showRegenerateDialog by remember { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }
    val alignment = if (isUser) Alignment.End else Alignment.Start

    // Organic Prompt Sprouting: newly sent user prompts bud upward from the "Big Pill" input
    val sproutProgress = remember(message.id) { Animatable(if (isFreshUserPrompt) 0f else 1f) }
    LaunchedEffect(message.id, isFreshUserPrompt) {
        if (isFreshUserPrompt && sproutProgress.value < 1f) {
            sproutProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 360f)
            )
        }
    }

    // Single-shot gentle reveal on message appearance (avoids per-token coroutine churn during inference)
    val streamingRevealAlpha = remember(message.id) { Animatable(if (message.isStreaming) 0.75f else 1f) }
    LaunchedEffect(message.id) {
        if (streamingRevealAlpha.value < 1f) {
            streamingRevealAlpha.animateTo(1f, tween(220, easing = RenaiMotion.ExpressiveSpatialEasing))
        }
    }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500)
            copiedFeedback = false
        }
    }

    val userContainerColor = MaterialTheme.colorScheme.primary
    val contentColor = if (isUser) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val audioContainerColor = if (isUser) {
        userContainerColor.copy(alpha = 0.9f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 0.dp)
            .graphicsLayer {
                if (isFreshUserPrompt) {
                    val p = sproutProgress.value
                    val scale = 0.82f + (0.18f * p)
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - p) * 44.dp.toPx()
                    alpha = p.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.90f, 1.0f)
                }
            },
        horizontalAlignment = alignment
    ) {
        if (isUser) {
            // USER MESSAGE: Rounded capsule bubble with asymmetric anchor corner
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp)
            ) {
                val bubbleShape = RoundedCornerShape(
                    topStart = 22.dp,
                    topEnd = 22.dp,
                    bottomStart = 22.dp,
                    bottomEnd = 6.dp
                )

                Surface(
                    modifier = Modifier
                        .widthIn(max = 300.dp, min = 44.dp)
                        .renaiCelebrationSheen(
                            triggered = copiedFeedback,
                            sheenColor = MaterialTheme.colorScheme.onPrimary,
                            cornerRadius = 22.dp
                        )
                        .renaiElasticPress(0.96f)
                        .animateContentSize(animationSpec = RenaiMotion.FluidSizeSpring),
                    shape = bubbleShape,
                    color = userContainerColor,
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    ),
                    tonalElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    copiedFeedback = true
                                    onLongClick()
                                }
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        message.documentName?.let { name ->
                            DocumentAttachmentBadge(name = name, contentColor = contentColor)
                            if (message.text.isNotBlank() || message.imageUri != null || message.audioUri != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }

                        message.imageUri?.let { uri ->
                            AsyncImage(
                                model = uri,
                                contentDescription = "Attached Image",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(RoundedCornerShape(14.dp)),
                                contentScale = ContentScale.Crop
                            )
                            if (message.text.isNotBlank()) Spacer(modifier = Modifier.height(10.dp))
                        }

                        message.audioUri?.let { uri ->
                            AudioPlayer(uri = uri, contentColor = contentColor, containerColor = audioContainerColor)
                            if (message.text.isNotBlank()) Spacer(modifier = Modifier.height(8.dp))
                        }

                        if (message.text.isNotBlank()) {
                            RichMessageContent(
                                text = message.text,
                                isUser = true,
                                contentColor = contentColor,
                                onUrlClick = onUrlClick
                            )
                        }
                    }
                }
            }
        } else {
            // ASSISTANT MESSAGE: Full-width borderless layout directly on the chat background
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
            ) {
                val isSearchingWeb = message.isThinking && message.text.startsWith("Searching web", ignoreCase = true)
                val isReadingWebPage = message.isThinking && message.text.startsWith("Reading web page", ignoreCase = true)
                val isInferenceError = message.text.contains("[Inference Error", ignoreCase = true)

                val messageMascotState = remember(
                    message.isThinking,
                    message.isStreaming,
                    message.text,
                    isSpeakingThisMessage,
                    copiedFeedback
                ) {
                    when {
                        copiedFeedback -> DreadmireAnimationState.JUMPING
                        isInferenceError -> DreadmireAnimationState.FAILED
                        isSearchingWeb -> DreadmireAnimationState.RUNNING_RIGHT
                        isReadingWebPage -> DreadmireAnimationState.REVIEW
                        message.isThinking || message.isStreaming -> DreadmireAnimationState.THINKING
                        isSpeakingThisMessage -> DreadmireAnimationState.WAVING
                        message.text.contains("http://") || message.text.contains("https://") -> DreadmireAnimationState.REVIEW
                        else -> DreadmireAnimationState.IDLE
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                ) {
                    if (showAnimatedMascot) {
                        DreadmireSprite(
                            state = messageMascotState,
                            lookAngleDegrees = if (messageMascotState == DreadmireAnimationState.IDLE) lookAngleDegrees else null,
                            modifier = Modifier.size(32.dp),
                            interactiveTap = true,
                            cropFocusUpperBody = false
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isInferenceError -> MaterialTheme.colorScheme.error
                                        message.isThinking || message.isStreaming -> MaterialTheme.colorScheme.tertiary
                                        else -> MaterialTheme.colorScheme.primary
                                    }
                                )
                        )
                    }
                    Text(
                        text = "Assistant",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                    AnimatedVisibility(
                        visible = isSpeakingThisMessage,
                        enter = scaleIn(spring(dampingRatio = 0.65f, stiffness = 420f)) + fadeIn(),
                        exit = scaleOut() + fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = "Speaking",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = message.isStreaming && !message.isThinking && !isSpeakingThisMessage,
                        enter = scaleIn(spring(dampingRatio = 0.65f, stiffness = 420f)) + fadeIn(),
                        exit = scaleOut() + fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                RenaiNeuralWave(
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(width = 10.dp, height = 8.dp),
                                    barCount = 3,
                                    isActive = true
                                )
                                Text(
                                    text = "Streaming",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }

                // Full-width Content Area with seamless Thinking Pill -> Prose morph
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                copiedFeedback = true
                                onLongClick()
                            }
                        )
                        .padding(vertical = 2.dp)
                        .animateContentSize(animationSpec = RenaiMotion.FluidSizeSpring)
                ) {
                    AnimatedContent(
                        targetState = message.isThinking,
                        transitionSpec = {
                            (fadeIn(tween(220, easing = RenaiMotion.ExpressiveSpatialEasing)) +
                                scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.80f, stiffness = 380f))) togetherWith
                                (fadeOut(tween(150)) + scaleOut(targetScale = 0.94f))
                        },
                        label = "ThinkingToProseMorph"
                    ) { thinking ->
                        if (thinking) {
                            val thinkingLabel = message.text.takeIf { it.isNotBlank() } ?: "Thinking..."

                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f)
                                ),
                                modifier = Modifier.renaiActiveCapsuleBorder(
                                    active = true,
                                    primaryColor = MaterialTheme.colorScheme.primary,
                                    secondaryColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f),
                                    cornerRadius = 18.dp,
                                    borderWidth = 1.25.dp
                                )
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    RenaiNeuralWave(
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(width = 16.dp, height = 12.dp),
                                        barCount = 3,
                                        isActive = true
                                    )
                                    Text(
                                        text = thinkingLabel,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        alpha = streamingRevealAlpha.value
                                    }
                            ) {
                                message.imageUri?.let { uri ->
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                        border = BorderStroke(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                        )
                                    ) {
                                        AsyncImage(
                                            model = uri,
                                            contentDescription = "Attached Image",
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(220.dp)
                                                .clip(RoundedCornerShape(16.dp)),
                                            contentScale = ContentScale.Crop
                                        )
                                    }
                                    if (message.text.isNotBlank()) Spacer(modifier = Modifier.height(10.dp))
                                }

                                message.audioUri?.let { uri ->
                                    AudioPlayer(uri = uri, contentColor = contentColor, containerColor = audioContainerColor)
                                    if (message.text.isNotBlank()) Spacer(modifier = Modifier.height(8.dp))
                                }

                                if (message.text.isNotBlank()) {
                                    RichMessageContent(
                                        text = message.text,
                                        isUser = false,
                                        contentColor = contentColor,
                                        onUrlClick = onUrlClick
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Compact Floating Action Pill Bar
        AnimatedVisibility(
            visible = (message.text.isNotBlank() || message.imageUri != null || message.audioUri != null || message.documentName != null) &&
                !message.isStreaming && !message.isThinking,
            enter = fadeIn(tween(200)) + expandVertically(spring(dampingRatio = 0.75f, stiffness = 380f)) +
                scaleIn(initialScale = 0.88f, animationSpec = spring(dampingRatio = 0.72f, stiffness = 400f)),
            exit = fadeOut(tween(140)) + shrinkVertically()
        ) {
            Row(
                modifier = Modifier
                    .padding(
                        top = 6.dp,
                        start = if (!isUser) 2.dp else 0.dp,
                        end = if (isUser) 4.dp else 0.dp
                    ),
                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
                    ),
                    modifier = Modifier.renaiElasticPress(0.95f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        // Copy Button with 360° Spring Check Morph
                        IconButton(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                copiedFeedback = true
                                onCopy()
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            AnimatedContent(
                                targetState = copiedFeedback,
                                transitionSpec = {
                                    (scaleIn(spring(dampingRatio = 0.55f, stiffness = 450f)) + fadeIn(tween(140))) togetherWith
                                        (scaleOut(tween(110)) + fadeOut(tween(110)))
                                },
                                label = "CopyIconMorph"
                            ) { copied ->
                                Icon(
                                    if (copied) AppIcons.Check else AppIcons.Copy,
                                    contentDescription = "Copy",
                                    tint = if (copied) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                    },
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        if (canBranch) {
                            IconButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    onBranch()
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    AppIcons.Branch,
                                    contentDescription = "Branch from this message",
                                    tint = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.78f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        if (!isUser) {
                            IconButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    onSpeak(message.text)
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    if (isSpeakingThisMessage) AppIcons.Stop else AppIcons.VolumeUp,
                                    contentDescription = if (isSpeakingThisMessage) "Stop Speaking" else "Read Aloud",
                                    tint = if (isSpeakingThisMessage) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                    },
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        if (!isUser) {
                            IconButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    showEditDialog = true
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    AppIcons.Edit,
                                    contentDescription = "Edit",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        if (!isUser && canRegenerate) {
                            IconButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    showRegenerateDialog = true
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    AppIcons.Reset,
                                    contentDescription = "Regenerate Response",
                                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                onDelete()
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                AppIcons.Delete,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.65f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRegenerateDialog) {
        AlertDialog(
            onDismissRequest = { showRegenerateDialog = false },
            icon = {
                Icon(
                    imageVector = AppIcons.Reset,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("Regenerate Response") },
            text = { Text("Regenerate this response? This will replace the current output.") },
            confirmButton = {
                Button(onClick = {
                    onRegenerate()
                    showRegenerateDialog = false
                }) {
                    Text("Regenerate")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRegenerateDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showEditDialog) {
        EditMessageDialog(
            initialText = message.text,
            onDismiss = { showEditDialog = false },
            onConfirm = {
                onEdit(it)
                showEditDialog = false
            }
        )
    }
}

@Composable
private fun DocumentAttachmentBadge(name: String, contentColor: androidx.compose.ui.graphics.Color) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = contentColor.copy(alpha = 0.12f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(AppIcons.Code, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
            Text(
                text = name,
                color = contentColor,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun EditMessageDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Response") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp),
                shape = RoundedCornerShape(16.dp)
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(text) }) {
                Text("Save Changes")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
