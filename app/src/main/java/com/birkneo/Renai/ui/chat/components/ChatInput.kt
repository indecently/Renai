package com.birkneo.Renai.ui.chat.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiMotion
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiActiveCapsuleBorder
import com.birkneo.Renai.ui.theme.renaiCelebrationSheen
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import kotlinx.coroutines.launch

@Composable
fun MediaPreviewItem(
    uri: String,
    type: String,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
        shadowElevation = 4.dp,
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .size(76.dp)
            .renaiElasticPress(0.94f)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (type == "image") {
                AsyncImage(
                    model = uri,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.9f), CircleShape)
            ) {
                Icon(AppIcons.Close, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
fun WaveformVisualizer(
    amplitude: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary
) {
    val barCount = 40
    val amplitudes = remember { FloatArray(barCount) }
    var redrawTrigger by remember { mutableLongStateOf(0L) }

    LaunchedEffect(amplitude) {
        for (i in amplitudes.indices.reversed()) {
            if (i > 0) amplitudes[i] = amplitudes[i - 1]
        }
        amplitudes[0] = amplitude.coerceIn(0.05f, 1.0f)
        redrawTrigger++
    }

    Canvas(modifier = modifier) {
        val _trigger = redrawTrigger
        val barWidth = size.width / barCount
        val centerY = size.height / 2f

        for (index in amplitudes.indices) {
            val amp = amplitudes[index]
            val h = (amp * size.height).coerceAtLeast(4f)
            val x = index * barWidth
            drawRoundRect(
                color = color.copy(alpha = (1f - index.toFloat() / barCount).coerceIn(0.3f, 1f)),
                topLeft = Offset(x + 2f, centerY - h / 2),
                size = Size(barWidth - 4f, h),
                cornerRadius = CornerRadius(4f, 4f)
            )
        }
    }
}

internal enum class RightActionMode {
    SENDING,
    STOP,
    SEND,
    VOICE_AND_MIC
}

internal fun resolveRightActionMode(
    isGenerating: Boolean,
    text: String,
    hasAttachment: Boolean,
    isSending: Boolean = false
): RightActionMode = when {
    isGenerating -> RightActionMode.STOP
    isSending -> RightActionMode.SENDING
    text.isNotBlank() || hasAttachment -> RightActionMode.SEND
    else -> RightActionMode.VOICE_AND_MIC
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInput(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onCameraClick: () -> Unit,
    onGalleryClick: () -> Unit,
    onDocumentClick: () -> Unit,
    onRecordToggle: (Boolean) -> Unit,
    isReasoningMode: Boolean,
    onReasoningToggle: (Boolean) -> Unit,
    isGenerating: Boolean,
    isSending: Boolean = false,
    isRecording: Boolean,
    amplitude: Float,
    enabled: Boolean,
    hasAttachment: Boolean,
    onVoiceCallClick: (() -> Unit)? = null,
    sessionId: String = ""
) {
    val recordingScale by animateFloatAsState(
        targetValue = if (isRecording) 1.16f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 380f),
        label = "recording_scale"
    )
    val recordingColor by animateColorAsState(
        targetValue = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        animationSpec = tween(220),
        label = "recording_color"
    )
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var showAttachmentMenu by remember { mutableStateOf(false) }

    // Expulsion / Sprouting Impulse when pressing Send
    val sendSproutScaleY = remember { Animatable(1f) }
    val sendSproutOffsetY = remember { Animatable(0f) }

    // Thinking Chip Liquid Glow & Bounce
    val thinkingScale by animateFloatAsState(
        targetValue = if (isReasoningMode) 1.06f else 1f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 420f),
        label = "ThinkingScale"
    )
    val thinkingBgColor by animateColorAsState(
        targetValue = if (isReasoningMode) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(220),
        label = "ThinkingBgColor"
    )

    // Recording Aura Pulse
    val infiniteTransition = rememberInfiniteTransition(label = "RecordingAura")
    val auraAlpha by infiniteTransition.animateFloat(
        initialValue = 0.12f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "AuraAlpha"
    )

    val rightMode = remember(isGenerating, isSending, text, hasAttachment) {
        resolveRightActionMode(isGenerating, text, hasAttachment, isSending)
    }

    Column(
        modifier = Modifier
            .background(Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .graphicsLayer {
                scaleY = sendSproutScaleY.value
                translationY = sendSproutOffsetY.value
            }
    ) {
        // The "Big Pill" Shell (original full size 36.dp rounded pill)
        val activeShellColor = when {
            isRecording -> MaterialTheme.colorScheme.error
            isGenerating -> MaterialTheme.colorScheme.tertiary
            isReasoningMode -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outlineVariant
        }
        Surface(
            shape = RoundedCornerShape(36.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shadowElevation = 8.dp,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = RenaiMotion.FluidSizeSpring)
                .renaiOrbitalBorder(
                    cornerRadius = 36.dp,
                    borderWidth = 1.dp,
                    baseAlpha = 0f,
                    glowAlpha = 0.28f,
                    phaseOffsetDegrees = 160f,
                    enabled = !(isGenerating || isRecording || isReasoningMode)
                )
                .renaiActiveCapsuleBorder(
                    active = isGenerating || isRecording || isReasoningMode,
                    primaryColor = activeShellColor,
                    secondaryColor = activeShellColor.copy(alpha = 0.25f),
                    cornerRadius = 36.dp,
                    borderWidth = 1.5.dp
                ),
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = if (isRecording) {
                    MaterialTheme.colorScheme.error.copy(alpha = auraAlpha + 0.2f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 6.dp, vertical = 8.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 1. Far Left: Plus (+) Button (40.dp circle)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .renaiElasticPress(0.88f, enabled = enabled && !isGenerating)
                        .clip(CircleShape)
                        .clickable(enabled = enabled && !isGenerating) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            showAttachmentMenu = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        AppIcons.Add,
                        contentDescription = "Add attachment",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    DropdownMenu(
                        expanded = showAttachmentMenu,
                        onDismissRequest = { showAttachmentMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add photo") },
                            leadingIcon = { Icon(AppIcons.Image, contentDescription = null) },
                            onClick = {
                                showAttachmentMenu = false
                                onGalleryClick()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Attach document") },
                            leadingIcon = { Icon(AppIcons.Code, contentDescription = null) },
                            onClick = {
                                showAttachmentMenu = false
                                onDocumentClick()
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                // 2. Middle: Original-sized "Ask anything..." Insert Text Pill (52.dp single-line height, expands up to 4 lines)
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .animateContentSize(animationSpec = RenaiMotion.FluidSizeSpring),
                    shape = RoundedCornerShape(28.dp),
                    color = if (isRecording) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = auraAlpha)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = if (isRecording) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        }
                    )
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (isRecording) {
                            WaveformVisualizer(
                                amplitude = amplitude,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            BasicTextField(
                                value = text,
                                onValueChange = onTextChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .padding(start = 13.dp, end = 5.dp, top = 8.dp, bottom = 8.dp),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                singleLine = text.isEmpty(),
                                maxLines = if (text.isEmpty()) 1 else 4,
                                enabled = enabled && !isGenerating,
                                decorationBox = { innerTextField ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Box(
                                            modifier = Modifier.weight(1f),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            if (text.isEmpty()) {
                                                Text(
                                                    text = "Ask anything...",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Clip
                                                )
                                            }
                                            innerTextField()
                                        }

                                        Spacer(modifier = Modifier.width(4.dp))

                                        // Thinking Pill Toggle (32.dp height inside the 52.dp text pill)
                                        Surface(
                                            onClick = {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                onReasoningToggle(!isReasoningMode)
                                            },
                                            shape = CircleShape,
                                            color = thinkingBgColor,
                                            border = if (isReasoningMode)
                                                androidx.compose.foundation.BorderStroke(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                                )
                                            else
                                                null,
                                            modifier = Modifier
                                                .height(32.dp)
                                                .graphicsLayer {
                                                    scaleX = thinkingScale
                                                    scaleY = thinkingScale
                                                }
                                                .renaiCelebrationSheen(
                                                    triggered = isReasoningMode,
                                                    sheenColor = MaterialTheme.colorScheme.primary,
                                                    cornerRadius = 16.dp
                                                )
                                                .renaiElasticPress(0.92f)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 8.dp)
                                            ) {
                                                Icon(
                                                    AppIcons.Psychology,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp),
                                                    tint = if (isReasoningMode)
                                                        MaterialTheme.colorScheme.primary
                                                    else
                                                        MaterialTheme.colorScheme.outline
                                                )
                                                Spacer(modifier = Modifier.width(3.dp))
                                                Text(
                                                    text = "Thinking",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    color = if (isReasoningMode)
                                                        MaterialTheme.colorScheme.primary
                                                    else
                                                        MaterialTheme.colorScheme.outline
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(4.dp))

                                        // Camera Button (32.dp Box inside the 52.dp text pill)
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .renaiElasticPress(0.88f, enabled = enabled && !isGenerating)
                                                .clip(CircleShape)
                                                .clickable(enabled = enabled && !isGenerating) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                    onCameraClick()
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                AppIcons.Camera,
                                                contentDescription = "Camera",
                                                tint = MaterialTheme.colorScheme.outline,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(5.dp))

                // 3. Far Right: Expressive Morphing Action Buttons (40.dp circles)
                AnimatedContent(
                    targetState = rightMode,
                    transitionSpec = {
                        (scaleIn(
                            initialScale = 0.68f,
                            animationSpec = spring(dampingRatio = 0.62f, stiffness = 440f)
                        ) + fadeIn(tween(150))) togetherWith
                            (scaleOut(
                                targetScale = 0.68f,
                                animationSpec = tween(120)
                            ) + fadeOut(tween(110)))
                    },
                    label = "RightActionMorph"
                ) { mode ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        when (mode) {
                            RightActionMode.SENDING -> {
                                Box(
                                    modifier = Modifier.size(40.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            RightActionMode.STOP -> {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .renaiElasticPress(0.88f)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.errorContainer, CircleShape)
                                        .clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            onStop()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        AppIcons.Stop,
                                        contentDescription = "Stop",
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            RightActionMode.VOICE_AND_MIC -> {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .scale(recordingScale)
                                        .clip(CircleShape)
                                        .background(
                                            recordingColor.copy(alpha = if (isRecording) auraAlpha else 0.12f),
                                            CircleShape
                                        )
                                        .pointerInput(Unit) {
                                            awaitEachGesture {
                                                awaitFirstDown()
                                                if (enabled) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                    onRecordToggle(true)
                                                }
                                                waitForUpOrCancellation()
                                                if (enabled) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                    onRecordToggle(false)
                                                }
                                            }
                                        }
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = if (isRecording) {
                                                "Stop voice recording"
                                            } else {
                                                "Record a voice note, up to ten minutes"
                                            }
                                            role = Role.Button
                                            onClick(label = if (isRecording) "Stop recording" else "Start recording") {
                                                if (!enabled) return@onClick false
                                                onRecordToggle(!isRecording)
                                                true
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        AppIcons.Mic,
                                        contentDescription = null,
                                        tint = recordingColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                if (onVoiceCallClick != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .then(
                                                if (sessionId.isNotBlank()) {
                                                    Modifier.renaiSharedCapsuleBounds(
                                                        key = RenaiSharedKeys.voiceCallCapsule(sessionId),
                                                        clipCornerRadius = 20.dp,
                                                        zIndexInOverlay = 3f
                                                    )
                                                } else Modifier
                                            )
                                            .renaiElasticPress(0.88f)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), CircleShape)
                                            .clickable {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                onVoiceCallClick()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Audio,
                                            contentDescription = "Start Live Voice Call",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }

                            RightActionMode.SEND -> {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .renaiElasticPress(0.88f, enabled = enabled)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                                        .clickable(enabled = enabled) {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            scope.launch {
                                                launch {
                                                    sendSproutScaleY.snapTo(0.93f)
                                                    sendSproutScaleY.animateTo(
                                                        targetValue = 1f,
                                                        animationSpec = spring(
                                                            dampingRatio = 0.52f,
                                                            stiffness = 480f
                                                        )
                                                    )
                                                }
                                                launch {
                                                    sendSproutOffsetY.snapTo(-10f)
                                                    sendSproutOffsetY.animateTo(
                                                        targetValue = 0f,
                                                        animationSpec = spring(
                                                            dampingRatio = 0.56f,
                                                            stiffness = 440f
                                                        )
                                                    )
                                                }
                                            }
                                            onSend()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        AppIcons.Send,
                                        contentDescription = "Send",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
