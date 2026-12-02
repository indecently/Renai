package com.birkneo.Renai.ui.voice

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ai.tts.KokoroVoice
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.chat.VoiceCallState
import com.birkneo.Renai.ui.chat.armVoiceCallListening
import com.birkneo.Renai.ui.chat.bargeInVoiceCall
import com.birkneo.Renai.ui.chat.commitVoiceCallSpeechNow
import com.birkneo.Renai.ui.chat.endVoiceCall
import com.birkneo.Renai.ui.chat.startVoiceCall
import com.birkneo.Renai.ui.chat.toggleVoiceCallMute
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiActiveCapsuleBorder
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.accompanist.permissions.shouldShowRationale
import kotlinx.coroutines.launch

/**
 * Full-Duplex Conversational Voice Call Screen (`VoiceCallScreen.kt`) styled in
 * Renai's Material Neo / SmoothPillyPilly design language.
 *
 * Adapts dynamically to [MaterialTheme.colorScheme] with atmospheric state luminescence around
 * [VoiceOrbVisualizer], orbital SmoothPillyPilly telemetry/control capsules, real-time streaming
 * transcripts, instant barge-in interruption, and quick neural voice persona switching.
 */
@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
fun VoiceCallScreen(
    sessionId: String,
    viewModel: ChatViewModel,
    onEndCall: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val settingsManager = remember { GemmaContainer.getSettingsManager(context) }
    val colorScheme = MaterialTheme.colorScheme

    val recordAudioPermission = rememberPermissionState(Manifest.permission.RECORD_AUDIO)

    val callState by viewModel.voiceCallState.collectAsState()
    val callSeconds by viewModel.voiceCallSeconds.collectAsState()
    val isMuted by viewModel.isVoiceCallMuted.collectAsState()
    val partialStt by viewModel.voiceSttPartialTranscript.collectAsState()
    val userSubtitle by viewModel.voiceCallUserSubtitle.collectAsState()
    val aiSubtitle by viewModel.voiceCallAiSubtitle.collectAsState()
    val micAmplitude by viewModel.voiceSttMicAmplitude.collectAsState()
    val ttsAmplitude by viewModel.ttsAmplitude.collectAsState()
    val memoryTelemetry by viewModel.voiceCallMemoryTelemetry.collectAsState()
    val ttsEngineLabel by viewModel.ttsEngineLabel.collectAsState()
    val isCompressingLtm by viewModel.isCompressingContext.collectAsState()

    val primaryVoiceId by settingsManager.ttsPrimaryVoice.collectAsState(initial = KokoroVoice.AF_HEART.id)
    val ttsSpeed by settingsManager.ttsSpeed.collectAsState(initial = 1.0f)
    val activeVoice = remember(primaryVoiceId) { KokoroVoice.fromId(primaryVoiceId) }

    var showVoicePickerSheet by remember { mutableStateOf(false) }

    // Request RECORD_AUDIO permission and start the voice call lifecycle
    LaunchedEffect(sessionId, recordAudioPermission.status.isGranted) {
        if (recordAudioPermission.status.isGranted) {
            viewModel.startVoiceCall(sessionId)
        } else {
            recordAudioPermission.launchPermissionRequest()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.endVoiceCall()
        }
    }

    val stateAccentColor by animateColorAsState(
        targetValue = when (callState) {
            VoiceCallState.LISTENING -> colorScheme.primary
            VoiceCallState.SPEAKING -> colorScheme.tertiary
            VoiceCallState.RETRIEVING_MEMORY -> colorScheme.tertiary
            VoiceCallState.THINKING -> colorScheme.secondary
            VoiceCallState.MICROPHONE_ERROR -> colorScheme.error
            VoiceCallState.MUTED -> colorScheme.outline
            VoiceCallState.IDLE -> colorScheme.primary
        },
        animationSpec = tween(380),
        label = "voice_state_accent"
    )

    val ambientHaloColor by animateColorAsState(
        targetValue = when (callState) {
            VoiceCallState.LISTENING -> colorScheme.primaryContainer
            VoiceCallState.SPEAKING -> colorScheme.tertiaryContainer
            VoiceCallState.RETRIEVING_MEMORY -> colorScheme.tertiaryContainer
            VoiceCallState.THINKING -> colorScheme.secondaryContainer
            VoiceCallState.MICROPHONE_ERROR -> colorScheme.errorContainer
            VoiceCallState.MUTED -> colorScheme.surfaceVariant
            VoiceCallState.IDLE -> colorScheme.primaryContainer
        },
        animationSpec = tween(420),
        label = "voice_ambient_halo"
    )

    val isTranscriptActive = callState == VoiceCallState.LISTENING ||
        callState == VoiceCallState.SPEAKING ||
        callState == VoiceCallState.THINKING

    Box(
        modifier = Modifier
            .fillMaxSize()
            .renaiSharedCapsuleBounds(
                key = RenaiSharedKeys.voiceCallCapsule(sessionId),
                clipCornerRadius = 36.dp,
                zIndexInOverlay = 3f
            )
            .background(colorScheme.background)
    ) {
        // Material Neo atmospheric backdrop with gentle state-driven radial luminescence
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        colorScheme.background,
                        colorScheme.surfaceContainerLowest,
                        colorScheme.background
                    )
                )
            )
            val haloCenter = Offset(size.width * 0.5f, size.height * 0.42f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ambientHaloColor.copy(alpha = 0.34f),
                        stateAccentColor.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = haloCenter,
                    radius = size.minDimension * 0.85f
                ),
                radius = size.minDimension * 0.85f,
                center = haloCenter
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. TOP TELEMETRY & LTM RAG MEMORY CAPSULES
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Live Call Duration Pill
                    Surface(
                        shape = CircleShape,
                        color = colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        modifier = Modifier.renaiOrbitalBorder(
                            isPill = true,
                            primaryColor = stateAccentColor,
                            secondaryColor = colorScheme.tertiary,
                            baseAlpha = 0.14f,
                            glowAlpha = 0.40f,
                            phaseOffsetDegrees = 0f
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(stateAccentColor)
                            )
                            Text(
                                text = formatCallDuration(callSeconds),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onSurface
                            )
                        }
                    }

                    // Active Neural Voice Persona Pill
                    Surface(
                        shape = CircleShape,
                        color = colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        modifier = Modifier
                            .renaiElasticPress(pressedScale = 0.96f)
                            .renaiOrbitalBorder(
                                isPill = true,
                                primaryColor = colorScheme.primary,
                                secondaryColor = colorScheme.secondary,
                                baseAlpha = 0.14f,
                                glowAlpha = 0.36f,
                                phaseOffsetDegrees = 140f
                            )
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                showVoicePickerSheet = true
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RecordVoiceOver,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "${activeVoice.displayName} • ${String.format("%.1fx", ttsSpeed)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface
                            )
                        }
                    }
                }

                // Extended Context LTM + Episodic RAG Telemetry Pill
                Surface(
                    shape = CircleShape,
                    color = colorScheme.secondaryContainer.copy(alpha = 0.78f),
                    modifier = Modifier.renaiOrbitalBorder(
                        isPill = true,
                        primaryColor = colorScheme.tertiary,
                        secondaryColor = colorScheme.secondary,
                        baseAlpha = 0.14f,
                        glowAlpha = 0.32f,
                        phaseOffsetDegrees = 230f
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        val ragSummaryText = buildString {
                            append("LTM RAG: ${memoryTelemetry.ltmAnchorsCount} facts")
                            if (memoryTelemetry.episodicRecallsCount > 0) {
                                append(" • ${memoryTelemetry.episodicRecallsCount} episodic turns")
                            }
                            if (memoryTelemetry.workspaceChunksAttached) {
                                append(" • Workspace")
                            }
                            append(if (memoryTelemetry.kvCacheWarm) " • KV Warm" else " • KV Seeded")
                            if (isCompressingLtm) {
                                append(" • Consolidating...")
                            }
                        }
                        Text(
                            text = ragSummaryText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 2. CENTERPIECE: 60 FPS MULTI-HARMONIC ACOUSTIC FLUID ORB, STATUS & TRANSCRIPT
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.weight(1f)
            ) {
                VoiceOrbVisualizer(
                    callState = callState,
                    micAmplitude = micAmplitude,
                    ttsAmplitude = ttsAmplitude,
                    orbSize = 272.dp,
                    onOrbClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        when (callState) {
                            VoiceCallState.SPEAKING, VoiceCallState.THINKING -> {
                                // Instant Barge-In when tapping the orb while AI speaks/thinks
                                viewModel.bargeInVoiceCall()
                            }
                            VoiceCallState.LISTENING -> {
                                // Commit current utterance immediately on orb tap
                                viewModel.commitVoiceCallSpeechNow()
                            }
                            VoiceCallState.MUTED -> {
                                viewModel.toggleVoiceCallMute()
                            }
                            VoiceCallState.MICROPHONE_ERROR -> {
                                viewModel.armVoiceCallListening()
                            }
                            else -> {}
                        }
                    }
                )

                Spacer(modifier = Modifier.height(14.dp))

                AnimatedContent(
                    targetState = callState,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "voice_call_state_header"
                ) { st ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = st.statusTitle,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = st.statusSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 3. LIVE STREAMING TRANSCRIPT & SUBTITLE MATERIAL NEO CAPSULE
                val displayedUserText = when {
                    callState == VoiceCallState.LISTENING && partialStt.isNotBlank() -> partialStt
                    userSubtitle.isNotBlank() -> userSubtitle
                    else -> ""
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 180.dp)
                        .renaiActiveCapsuleBorder(
                            active = isTranscriptActive,
                            primaryColor = stateAccentColor,
                            secondaryColor = colorScheme.tertiary,
                            cornerRadius = 32.dp,
                            borderWidth = 1.5.dp
                        ),
                    shape = RoundedCornerShape(32.dp),
                    color = colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
                    border = if (isTranscriptActive) {
                        null
                    } else {
                        BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.45f))
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (displayedUserText.isNotBlank()) {
                            Text(
                                text = "“$displayedUserText”",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (aiSubtitle.isNotBlank()) {
                            Text(
                                text = aiSubtitle,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                                lineHeight = 22.sp
                            )
                        } else if (displayedUserText.isBlank()) {
                            Text(
                                text = if (!recordAudioPermission.status.isGranted) {
                                    "Microphone permission is required for voice calls."
                                } else {
                                    "Start speaking anytime — your long-term memory and session context are active."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                if (!recordAudioPermission.status.isGranted) {
                    Spacer(modifier = Modifier.height(10.dp))
                    FilledTonalButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            if (recordAudioPermission.status.shouldShowRationale) {
                                recordAudioPermission.launchPermissionRequest()
                            } else {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null)
                                        )
                                    )
                                }
                            }
                        },
                        shape = CircleShape,
                        modifier = Modifier.renaiElasticPress()
                    ) {
                        Text(
                            text = if (recordAudioPermission.status.shouldShowRationale) {
                                "Grant microphone access"
                            } else {
                                "Open app settings"
                            }
                        )
                    }
                }
            }

            // 4. BOTTOM CALL CONTROL DOCK (SmoothPillyPilly Capsule)
            Surface(
                shape = CircleShape,
                color = colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .renaiOrbitalBorder(
                        isPill = true,
                        primaryColor = stateAccentColor,
                        secondaryColor = colorScheme.tertiary,
                        baseAlpha = 0.14f,
                        glowAlpha = 0.36f,
                        phaseOffsetDegrees = 70f
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Mute / Unmute Button
                    FilledTonalIconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            viewModel.toggleVoiceCallMute()
                        },
                        modifier = Modifier
                            .size(54.dp)
                            .renaiElasticPress(),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (isMuted) {
                                colorScheme.errorContainer
                            } else {
                                colorScheme.surfaceContainerHighest
                            },
                            contentColor = if (isMuted) {
                                colorScheme.onErrorContainer
                            } else {
                                colorScheme.onSurface
                            }
                        )
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            contentDescription = if (isMuted) "Unmute" else "Mute",
                            modifier = Modifier.size(23.dp)
                        )
                    }

                    // Instant Barge-In (when AI is speaking/thinking) OR Commit Speech Now (when listening)
                    FilledTonalIconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            if (callState == VoiceCallState.SPEAKING || callState == VoiceCallState.THINKING) {
                                viewModel.bargeInVoiceCall()
                            } else if (callState == VoiceCallState.LISTENING) {
                                viewModel.commitVoiceCallSpeechNow()
                            }
                        },
                        modifier = Modifier
                            .size(54.dp)
                            .renaiElasticPress(),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = colorScheme.primaryContainer,
                            contentColor = colorScheme.onPrimaryContainer
                        )
                    ) {
                        Icon(
                            imageVector = if (callState == VoiceCallState.SPEAKING || callState == VoiceCallState.THINKING) {
                                Icons.Rounded.PanTool
                            } else {
                                Icons.Rounded.Send
                            },
                            contentDescription = "Interrupt or Send Now",
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    // Voice & Speed Selector Sheet Trigger
                    FilledTonalIconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            showVoicePickerSheet = true
                        },
                        modifier = Modifier
                            .size(54.dp)
                            .renaiElasticPress(),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = colorScheme.secondaryContainer,
                            contentColor = colorScheme.onSecondaryContainer
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Voice Persona & Speed",
                            modifier = Modifier.size(23.dp)
                        )
                    }

                    // End Call Pill Button
                    Button(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            viewModel.endVoiceCall()
                            onEndCall()
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.error,
                            contentColor = colorScheme.onError
                        ),
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
                        modifier = Modifier
                            .height(54.dp)
                            .renaiElasticPress(pressedScale = 0.94f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CallEnd,
                            contentDescription = "End Call",
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "End",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Bottom Sheet for Live Voice Persona & Cadence Speed Tuning During Call
        if (showVoicePickerSheet) {
            ModalBottomSheet(
                onDismissRequest = { showVoicePickerSheet = false },
                containerColor = colorScheme.surfaceContainerLow,
                contentColor = colorScheme.onSurface,
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                dragHandle = {
                    BottomSheetDefaults.DragHandle(color = colorScheme.outlineVariant)
                }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        RenaiPillIconBadge(
                            icon = Icons.Rounded.GraphicEq,
                            containerColor = colorScheme.primaryContainer,
                            iconTint = colorScheme.onPrimaryContainer,
                            size = 44.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Live Call Voice & Cadence",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Surface(
                                shape = CircleShape,
                                color = colorScheme.secondaryContainer.copy(alpha = 0.72f)
                            ) {
                                Text(
                                    text = "Active Engine: $ttsEngineLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        KokoroVoice.entries.forEach { voice ->
                            val selected = voice == activeVoice
                            Surface(
                                shape = CircleShape,
                                color = if (selected) {
                                    colorScheme.primaryContainer
                                } else {
                                    colorScheme.surfaceContainerHigh
                                },
                                border = if (selected) {
                                    null
                                } else {
                                    BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.45f))
                                },
                                modifier = Modifier
                                    .renaiElasticPress()
                                    .then(
                                        if (selected) {
                                            Modifier.renaiOrbitalBorder(
                                                isPill = true,
                                                primaryColor = colorScheme.primary,
                                                secondaryColor = colorScheme.tertiary,
                                                baseAlpha = 0.22f,
                                                glowAlpha = 0.48f
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clip(CircleShape)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        scope.launch {
                                            settingsManager.setTtsPrimaryVoice(voice.id)
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = colorScheme.onPrimaryContainer
                                        )
                                    }
                                    Text(
                                        text = voice.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) {
                                            colorScheme.onPrimaryContainer
                                        } else {
                                            colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = colorScheme.surfaceContainerHigh
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Speed,
                                        contentDescription = null,
                                        tint = colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Speaking Speed",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.onSurface
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = String.format("%.2fx", ttsSpeed),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Slider(
                                value = ttsSpeed,
                                onValueChange = { scope.launch { settingsManager.setTtsSpeed(it) } },
                                valueRange = 0.7f..1.5f,
                                colors = SliderDefaults.colors(
                                    thumbColor = colorScheme.primary,
                                    activeTrackColor = colorScheme.primary,
                                    inactiveTrackColor = colorScheme.surfaceContainerHighest
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatCallDuration(totalSeconds: Long): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return String.format("%02d:%02d", mins, secs)
}
