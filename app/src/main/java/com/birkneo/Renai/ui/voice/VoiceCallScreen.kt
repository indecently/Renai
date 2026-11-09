package com.birkneo.Renai.ui.voice

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.birkneo.Renai.ui.theme.RenaiSharedKeys
import com.birkneo.Renai.ui.theme.renaiSharedCapsuleBounds
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.accompanist.permissions.shouldShowRationale
import kotlinx.coroutines.launch

/**
 * Modern Full-Duplex Conversational Voice Call Screen (`VoiceCallScreen.kt`).
 *
 * Strictly zero mascot / zero Dreadmire: features a deep obsidian-and-indigo atmospheric canvas
 * centered around [VoiceOrbVisualizer], live LTM + Episodic RAG memory recall telemetry pills,
 * real-time streaming subtitles, instant barge-in interruption, and quick voice persona switching.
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

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF070913),
            Color(0xFF0E1226),
            Color(0xFF090B16)
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .renaiSharedCapsuleBounds(
                key = RenaiSharedKeys.voiceCallCapsule(sessionId),
                clipCornerRadius = 36.dp,
                zIndexInOverlay = 3f
            )
            .background(backgroundBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. TOP TELEMETRY & LTM RAG MEMORY HEADER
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
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (callState) {
                                            VoiceCallState.LISTENING -> Color(0xFF00E5FF)
                                            VoiceCallState.SPEAKING -> Color(0xFFFF6E7F)
                                            VoiceCallState.RETRIEVING_MEMORY -> Color(0xFF00E676)
                                            VoiceCallState.THINKING -> Color(0xFFB388FF)
                                            else -> Color(0xFF90A4AE)
                                        }
                                    )
                            )
                            Text(
                                text = formatCallDuration(callSeconds),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }

                    // Active Neural Voice Persona Pill
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier.clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            showVoicePickerSheet = true
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.RecordVoiceOver,
                                contentDescription = null,
                                tint = Color(0xFFB388FF),
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "${activeVoice.displayName} • ${String.format("%.1fx", ttsSpeed)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.92f)
                            )
                        }
                    }
                }

                // Extended Context LTM + Episodic RAG Telemetry Pill
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF1A2238).copy(alpha = 0.78f),
                    border = BorderStroke(1.dp, Color(0xFF00E676).copy(alpha = 0.28f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = Color(0xFF00E676),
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
                            color = Color(0xFFA7FFEB),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 2. CENTERPIECE: 60 FPS MULTI-HARMONIC ACOUSTIC FLUID ORB & STATUS
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.weight(1f)
            ) {
                VoiceOrbVisualizer(
                    callState = callState,
                    micAmplitude = micAmplitude,
                    ttsAmplitude = ttsAmplitude,
                    orbSize = 276.dp,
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

                Spacer(modifier = Modifier.height(16.dp))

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
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = st.statusSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 3. LIVE STREAMING TRANSCRIPT & SUBTITLE GLASS CARD
                val displayedUserText = when {
                    callState == VoiceCallState.LISTENING && partialStt.isNotBlank() -> partialStt
                    userSubtitle.isNotBlank() -> userSubtitle
                    else -> ""
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 180.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White.copy(alpha = 0.06f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (displayedUserText.isNotBlank()) {
                            Text(
                                text = "“$displayedUserText”",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF84FFFF),
                                textAlign = TextAlign.Center
                            )
                        }

                        if (aiSubtitle.isNotBlank()) {
                            Text(
                                text = aiSubtitle,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.95f),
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
                                color = Color.White.copy(alpha = 0.50f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                if (!recordAudioPermission.status.isGranted) {
                    TextButton(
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
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF84FFFF))
                    ) {
                        Text(
                            if (recordAudioPermission.status.shouldShowRationale) {
                                "Grant microphone access"
                            } else {
                                "Open app settings"
                            }
                        )
                    }
                }
            }

            // 4. BOTTOM CALL CONTROL DOCK (Glassmorphic Capsule)
            Surface(
                shape = RoundedCornerShape(36.dp),
                color = Color.White.copy(alpha = 0.09f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Mute / Unmute Button
                    FilledTonalIconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            viewModel.toggleVoiceCallMute()
                        },
                        modifier = Modifier.size(56.dp),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (isMuted) {
                                Color(0xFFFF5252).copy(alpha = 0.28f)
                            } else {
                                Color.White.copy(alpha = 0.12f)
                            },
                            contentColor = if (isMuted) Color(0xFFFF8A80) else Color.White
                        )
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            contentDescription = if (isMuted) "Unmute" else "Mute",
                            modifier = Modifier.size(24.dp)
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
                        modifier = Modifier.size(56.dp),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color(0xFF7C4DFF).copy(alpha = 0.28f),
                            contentColor = Color(0xFFB388FF)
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
                        modifier = Modifier.size(56.dp),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color.White.copy(alpha = 0.12f),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Voice Persona & Speed",
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    // End Call Button (Crimson Pill)
                    Button(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            viewModel.endVoiceCall()
                            onEndCall()
                        },
                        shape = RoundedCornerShape(28.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFF1744),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
                        modifier = Modifier.height(56.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CallEnd,
                            contentDescription = "End Call",
                            modifier = Modifier.size(22.dp)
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
                containerColor = Color(0xFF121629),
                contentColor = Color.White
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Live Call Voice & Cadence",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "Active Engine: $ttsEngineLabel",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF84FFFF)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KokoroVoice.entries.forEach { voice ->
                            val selected = voice == activeVoice
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    scope.launch {
                                        settingsManager.setTtsPrimaryVoice(voice.id)
                                    }
                                },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF0A0D18)) }
                                } else null,
                                label = {
                                    Text(
                                        text = voice.displayName,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color.White.copy(alpha = 0.08f),
                                    labelColor = Color.White.copy(alpha = 0.88f),
                                    selectedContainerColor = Color(0xFF84FFFF),
                                    selectedLabelColor = Color(0xFF0A0D18)
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = Color.White.copy(alpha = 0.24f),
                                    selectedBorderColor = Color(0xFF84FFFF)
                                ),
                                shape = RoundedCornerShape(20.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.Speed, contentDescription = null, tint = Color(0xFFB388FF), modifier = Modifier.size(18.dp))
                            Text(
                                text = "Speaking Speed",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                        Text(
                            text = String.format("%.2fx", ttsSpeed),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFB388FF)
                        )
                    }

                    Slider(
                        value = ttsSpeed,
                        onValueChange = { scope.launch { settingsManager.setTtsSpeed(it) } },
                        valueRange = 0.7f..1.5f
                    )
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
