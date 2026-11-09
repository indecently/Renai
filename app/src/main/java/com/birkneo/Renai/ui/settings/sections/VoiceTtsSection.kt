package com.birkneo.Renai.ui.settings.sections

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ai.tts.KokoroVoice
import com.birkneo.Renai.ai.tts.NeuralTtsModelStatus
import com.birkneo.Renai.ai.tts.TtsEngineTier
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.settings.components.InferenceParameterRow
import com.birkneo.Renai.ui.settings.components.SettingsSection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceTtsSection(
    viewModel: ChatViewModel,
    settingsManager: SettingsManager,
    scope: CoroutineScope,
    expanded: Boolean,
    onExpandToggle: () -> Unit
) {
    val view = LocalView.current

    val tierId by settingsManager.ttsEngineTier.collectAsState(initial = TtsEngineTier.KOKORO_82M_INT8.id)
    val primaryVoiceId by settingsManager.ttsPrimaryVoice.collectAsState(initial = KokoroVoice.AF_HEART.id)
    val secondaryVoiceId by settingsManager.ttsSecondaryVoice.collectAsState(initial = null)
    val voiceBlend by settingsManager.ttsVoiceBlend.collectAsState(initial = 0.0f)
    val ttsSpeed by settingsManager.ttsSpeed.collectAsState(initial = 1.0f)
    val autoSpeak by settingsManager.ttsAutoSpeak.collectAsState(initial = false)

    val ttsModelStatus by viewModel.ttsModelStatus.collectAsState()
    val isSpeaking by viewModel.isSpeaking.collectAsState()
    val isSynthesizing by viewModel.isTtsSynthesizing.collectAsState()

    val selectedTier = remember(tierId) { TtsEngineTier.fromId(tierId) }
    val selectedVoice = remember(primaryVoiceId) { KokoroVoice.fromId(primaryVoiceId) }
    val selectedSecondaryVoice = remember(secondaryVoiceId) {
        secondaryVoiceId?.takeIf { it.isNotBlank() }?.let { KokoroVoice.fromId(it) }
    }

    LaunchedEffect(selectedTier, expanded) {
        if (expanded) {
            viewModel.refreshNeuralTtsStatus(selectedTier)
        }
    }

    SettingsSection(
        icon = Icons.Rounded.RecordVoiceOver,
        title = "Neural Voice & TTS (Kokoro-82M)",
        expanded = expanded,
        onExpandToggle = onExpandToggle
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Engine Tier Selector Cards
            Text(
                text = "Speech Synthesis Engine",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            TtsEngineTier.entries.forEach { tier ->
                val isSelected = selectedTier == tier
                val isDownloaded = remember(tier, ttsModelStatus) {
                    viewModel.ttsManager.modelManager.isTierDownloaded(tier)
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            scope.launch {
                                settingsManager.setTtsEngineTier(tier.id)
                                viewModel.refreshNeuralTtsStatus(tier)
                            }
                        },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        }
                    ),
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        scope.launch {
                                            settingsManager.setTtsEngineTier(tier.id)
                                            viewModel.refreshNeuralTtsStatus(tier)
                                        }
                                    }
                                )
                                Column {
                                    Text(
                                        text = tier.displayName,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = tier.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (tier != TtsEngineTier.SYSTEM_FALLBACK) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isDownloaded) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                ) {
                                    Text(
                                        text = if (isDownloaded) "Ready" else "~${tier.approxSizeMb} MB",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isDownloaded) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // Download / Delete / Progress bar inside selected neural tier
                        if (isSelected && tier != TtsEngineTier.SYSTEM_FALLBACK) {
                            when (val st = ttsModelStatus) {
                                is NeuralTtsModelStatus.Downloading -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = st.stageLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = "${(st.progress * 100).toInt()}%",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            TextButton(
                                                onClick = {
                                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                    viewModel.cancelNeuralTtsModelDownload()
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                            ) {
                                                Text("Cancel", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        LinearProgressIndicator(
                                            progress = { st.progress },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                        )
                                    }
                                }
                                is NeuralTtsModelStatus.Ready -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            val mb = st.sizeBytes / (1024 * 1024)
                                            Text(
                                                text = "Installed on device (${mb} MB • 24kHz ONNX)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                viewModel.deleteNeuralTtsModel(tier)
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "Delete TTS Model",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    if (st is NeuralTtsModelStatus.Error) {
                                        Text(
                                            text = st.message,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            viewModel.downloadNeuralTtsModel(tier, selectedVoice)
                                        },
                                        shape = RoundedCornerShape(20.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            Icons.Rounded.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Download ${tier.displayName} (~${tier.approxSizeMb} MB)",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Voice Persona Selection (For Kokoro-82M & KittenTTS Nano)
            if (selectedTier != TtsEngineTier.SYSTEM_FALLBACK) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Primary Voice Persona",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${selectedVoice.displayName} (${selectedVoice.badge}) — ${selectedVoice.description}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KokoroVoice.entries.forEach { voice ->
                            val isSelected = selectedVoice == voice
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    scope.launch {
                                        settingsManager.setTtsPrimaryVoice(voice.id)
                                    }
                                },
                                label = {
                                    Text(
                                        text = voice.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                shape = RoundedCornerShape(20.dp)
                            )
                        }
                    }
                }

                // 3. Optional Voice Style Blender (Linear interpolation of [1, 256] style vectors)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Voice Style Blending",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (selectedSecondaryVoice == null || voiceBlend <= 0.01f) {
                                        "Pure ${selectedVoice.displayName} (100%)"
                                    } else {
                                        "${((1f - voiceBlend) * 100).toInt()}% ${selectedVoice.displayName} + ${(voiceBlend * 100).toInt()}% ${selectedSecondaryVoice.displayName}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedSecondaryVoice == null,
                                onClick = {
                                    scope.launch {
                                        settingsManager.setTtsSecondaryVoice(null)
                                        settingsManager.setTtsVoiceBlend(0f)
                                    }
                                },
                                label = { Text("None", style = MaterialTheme.typography.labelSmall) },
                                shape = RoundedCornerShape(16.dp)
                            )
                            KokoroVoice.entries.filter { it != selectedVoice }.forEach { secVoice ->
                                FilterChip(
                                    selected = selectedSecondaryVoice == secVoice,
                                    onClick = {
                                        scope.launch {
                                            settingsManager.setTtsSecondaryVoice(secVoice.id)
                                            if (voiceBlend < 0.05f) {
                                                settingsManager.setTtsVoiceBlend(0.35f)
                                            }
                                        }
                                    },
                                    label = { Text("+ ${secVoice.displayName}", style = MaterialTheme.typography.labelSmall) },
                                    shape = RoundedCornerShape(16.dp)
                                )
                            }
                        }

                        if (selectedSecondaryVoice != null) {
                            Slider(
                                value = voiceBlend,
                                onValueChange = { ratio ->
                                    scope.launch { settingsManager.setTtsVoiceBlend(ratio) }
                                },
                                valueRange = 0.05f..0.95f
                            )
                        }
                    }
                }
            }

            // 4. Speech Speed & Auto-Speak Toggle
            InferenceParameterRow(
                title = "Speech Cadence Speed",
                description = "Adjust playback speed (${String.format("%.2fx", ttsSpeed)}).",
                value = ttsSpeed,
                valueRange = 0.6f..1.6f,
                isInteger = false,
                onValueChange = { scope.launch { settingsManager.setTtsSpeed(it) } }
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Auto-Speak Responses",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Automatically read aloud assistant replies upon completion.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 16.sp
                        )
                    }
                    Switch(
                        checked = autoSpeak,
                        onCheckedChange = { enabled ->
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            scope.launch { settingsManager.setTtsAutoSpeak(enabled) }
                        }
                    )
                }
            }

            // 5. Live Voice Preview Button
            OutlinedButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (isSpeaking) {
                        viewModel.stopSpeaking()
                    } else {
                        viewModel.previewTtsVoice(
                            "Yo! I am Dreadmire, speaking with ${selectedVoice.displayName} at twenty four kilohertz."
                        )
                    }
                },
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                if (isSynthesizing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Synthesizing Neural Audio...")
                } else if (isSpeaking) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Stop Voice Preview")
                } else {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Test ${selectedVoice.displayName} Voice")
                }
            }
        }
    }
}
