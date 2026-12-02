package com.birkneo.Renai.ui.settings.sections

import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.engine.EngineType
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.settings.components.InferenceParameterRow
import com.birkneo.Renai.ui.settings.components.SettingsLayoutGuard
import com.birkneo.Renai.ui.settings.components.SettingsSection
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ModelSection(
    viewModel: ChatViewModel,
    settingsManager: SettingsManager,
    scope: CoroutineScope,
    expanded: Boolean,
    onExpandToggle: () -> Unit,
    modelPath: String?,
    modelStatus: ModelStatus
) {
    val view = LocalView.current

    val selectedEngineStr by settingsManager.inferenceEngineType.collectAsState(initial = "LITERT")
    val liteRtAccelerator by settingsManager.computeAccelerator.collectAsState(initial = "GPU")
    val ggufAccelerator by settingsManager.ggufAccelerator.collectAsState(initial = "CPU")
    val cpuThreads by settingsManager.cpuThreadCount.collectAsState(initial = 4)
    val ggufContextLength by settingsManager.ggufContextLength.collectAsState(initial = 4096)
    val maxTokens by settingsManager.maxTokens.collectAsState(initial = 4096)
    val temperature by settingsManager.temperature.collectAsState(initial = 0.8)
    val topK by settingsManager.topK.collectAsState(initial = 40)
    val topP by settingsManager.topP.collectAsState(initial = 0.95)
    val minP by settingsManager.minP.collectAsState(initial = 0.05)
    val repeatPenalty by settingsManager.repeatPenalty.collectAsState(initial = 1.10)

    val selectedEngine = remember(selectedEngineStr) {
        EngineType.fromName(selectedEngineStr)
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            uri?.let {
                scope.launch {
                    settingsManager.setModelPath(it.toString())
                    viewModel.loadModel(it.toString())
                }
            }
        }
    )

    SettingsSection(
        icon = AppIcons.Model,
        title = "AI Engine & Hardware",
        expanded = expanded,
        onExpandToggle = onExpandToggle
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {

            // 1. Segmented Engine Switcher Capsule: LiteRT (.litertlm) vs llama.cpp (GGUF)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Inference Runtime",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val engines = listOf(
                            EngineType.LITERT to "LiteRT (.litertlm)",
                            EngineType.GGUF to "llama.cpp (GGUF)"
                        )
                        engines.forEach { (engine, label) ->
                            val isSelected = selectedEngine == engine
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(20.dp))
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        scope.launch {
                                            settingsManager.setInferenceEngineType(engine.name)
                                        }
                                    },
                                shape = RoundedCornerShape(20.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                }
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Active Model Status Card
            val activeFileName = modelPath?.takeIf { it.isNotEmpty() }?.substringAfterLast('/')
            val activeFileSize = remember(modelPath) {
                modelPath?.takeIf { it.isNotEmpty() && !it.startsWith("content://") }?.let { path ->
                    val f = File(path)
                    if (f.exists()) viewModel.formatFileSize(f.length()) else null
                }
            }
            val isModelGguf = if (!modelPath.isNullOrEmpty()) {
                EngineType.detectFromPath(modelPath) == EngineType.GGUF
            } else {
                selectedEngine == EngineType.GGUF
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .renaiOrbitalBorder(
                        cornerRadius = 28.dp,
                        borderWidth = 1.dp,
                        baseAlpha = 0.14f,
                        glowAlpha = 0.36f,
                        phaseOffsetDegrees = 60f
                    ),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(28.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RenaiPillIconBadge(
                        icon = if (modelStatus is ModelStatus.Ready) AppIcons.Check else AppIcons.Model,
                        contentDescription = null,
                        size = 40.dp,
                        iconSize = 20.dp,
                        containerColor = if (modelStatus is ModelStatus.Ready) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        iconTint = if (modelStatus is ModelStatus.Ready) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                        phaseOffsetDegrees = 140f
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = when (modelStatus) {
                                    is ModelStatus.Ready -> "Model Ready"
                                    is ModelStatus.Loading -> "Loading Model..."
                                    is ModelStatus.Error -> "Engine Error"
                                    else -> "No Model Active"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isModelGguf) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                                }
                            ) {
                                Text(
                                    text = if (isModelGguf) "GGUF" else "LiteRT",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = if (isModelGguf) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (!activeFileName.isNullOrEmpty()) {
                            Text(
                                text = buildString {
                                    append(activeFileName)
                                    if (activeFileSize != null) append(" • $activeFileSize")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (modelStatus is ModelStatus.Error) {
                            Text(
                                text = modelStatus.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(
                                text = "Select a .litertlm or .gguf model file below",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = modelStatus is ModelStatus.Loading,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                val status = modelStatus as? ModelStatus.Loading
                SettingsLayoutGuard(visible = modelStatus is ModelStatus.Loading) {
                    Column {
                        LinearProgressIndicator(
                            progress = { status?.progress ?: 0f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Initializing tensors... ${((status?.progress ?: 0f) * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        launcher.launch(arrayOf("*/*"))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(26.dp),
                    enabled = modelStatus !is ModelStatus.Loading
                ) {
                    Icon(AppIcons.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Load .litertlm / .gguf", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                if (modelStatus is ModelStatus.Ready) {
                    OutlinedButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            viewModel.unloadModel()
                        },
                        modifier = Modifier
                            .weight(0.6f)
                            .height(52.dp),
                        shape = RoundedCornerShape(26.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(AppIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Unload")
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            // 3. Hardware Backend & CPU Thread Control
            val activeAccelerator = if (selectedEngine == EngineType.GGUF) ggufAccelerator else liteRtAccelerator
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Hardware Backend",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (selectedEngine == EngineType.GGUF) {
                        "ARM KleidiAI SIMD acceleration on CPU or GPU layer offload."
                    } else {
                        "Hardware delegate for LiteRT-LM execution. Applied on model load."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = activeAccelerator == "CPU",
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            scope.launch {
                                if (selectedEngine == EngineType.GGUF) {
                                    settingsManager.setGgufAccelerator("CPU")
                                } else {
                                    settingsManager.setComputeAccelerator("CPU")
                                }
                            }
                        },
                        label = { Text(if (selectedEngine == EngineType.GGUF) "CPU (KleidiAI)" else "CPU") },
                        leadingIcon = if (activeAccelerator == "CPU") {
                            { Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        shape = RoundedCornerShape(24.dp)
                    )

                    FilterChip(
                        selected = activeAccelerator == "GPU",
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            scope.launch {
                                if (selectedEngine == EngineType.GGUF) {
                                    settingsManager.setGgufAccelerator("GPU")
                                } else {
                                    settingsManager.setComputeAccelerator("GPU")
                                }
                            }
                        },
                        label = { Text(if (selectedEngine == EngineType.GGUF) "GPU (Offload)" else "GPU (OpenCL)") },
                        leadingIcon = if (activeAccelerator == "GPU") {
                            { Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        shape = RoundedCornerShape(24.dp)
                    )

                    if (selectedEngine == EngineType.LITERT && viewModel.isNpuSupported) {
                        FilterChip(
                            selected = activeAccelerator == "NPU",
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                scope.launch { settingsManager.setComputeAccelerator("NPU") }
                            },
                            label = { Text("NPU (QNN)") },
                            leadingIcon = if (activeAccelerator == "NPU") {
                                { Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            shape = RoundedCornerShape(24.dp)
                        )
                    }
                }

                // CPU Thread Count Stepper (visible when GGUF or CPU is selected)
                AnimatedVisibility(visible = selectedEngine == EngineType.GGUF || activeAccelerator == "CPU") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "CPU Decode Threads",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "4 threads optimal for ARM big.LITTLE performance cores",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalIconButton(
                                    onClick = {
                                        if (cpuThreads > 2) {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            scope.launch { settingsManager.setCpuThreadCount(cpuThreads - 1) }
                                        }
                                    },
                                    enabled = cpuThreads > 2,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Text("-", fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    text = "$cpuThreads",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                FilledTonalIconButton(
                                    onClick = {
                                        if (cpuThreads < 8) {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            scope.launch { settingsManager.setCpuThreadCount(cpuThreads + 1) }
                                        }
                                    },
                                    enabled = cpuThreads < 8,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Text("+", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            // 4. Context Length (KV Cache Limit) with Live RAM Footprint Estimator
            val contextSteps = listOf(512, 1024, 2048, 3072, 4096, 8192)
            val activeCtx = if (selectedEngine == EngineType.GGUF) ggufContextLength else maxTokens
            val estimatedKvMb = remember(activeCtx) {
                // Approx FP16 KV cache footprint for 3B-4B SLM (~0.18 MB per token)
                (activeCtx * 0.18f).roundToInt()
            }
            val totalRamGb = remember { viewModel.getTotalDeviceRamGb() }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Context Length (KV Cache Limit)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Est. KV Cache: ~$estimatedKvMb MB • Device RAM: ${String.format(Locale.US, "%.1f", totalRamGb)} GB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    ) {
                        Text(
                            text = "$activeCtx tokens",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    contextSteps.forEach { step ->
                        val isStepSelected = activeCtx == step
                        FilterChip(
                            selected = isStepSelected,
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                scope.launch {
                                    settingsManager.setGgufContextLength(step)
                                    settingsManager.setMaxTokens(step)
                                }
                            },
                            label = {
                                Text(
                                    text = if (step >= 1024) "${step / 1024}K".takeIf { step % 1024 == 0 } ?: "$step" else "$step",
                                    fontSize = 11.sp
                                )
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            // 5. Model Sampling Suite (Temperature, Top-K, Top-P, Min-P, Repeat Penalty)
            Text(
                text = "Model Sampling Suite",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            InferenceParameterRow(
                title = "Temperature",
                description = "Controls randomness (lower = more deterministic, higher = more creative).",
                value = temperature.toFloat(),
                valueRange = 0.0f..2.0f,
                isInteger = false,
                onValueChange = { scope.launch { settingsManager.setTemperature(it.toDouble()) } }
            )

            InferenceParameterRow(
                title = "Top-K",
                description = "Limits token sampling pool to the K highest-probability candidates.",
                value = topK.toFloat(),
                valueRange = 1f..100f,
                isInteger = true,
                onValueChange = { scope.launch { settingsManager.setTopK(it.toInt()) } }
            )

            InferenceParameterRow(
                title = "Top-P (Nucleus)",
                description = "Cumulative probability cutoff for dynamic vocabulary truncation.",
                value = topP.toFloat(),
                valueRange = 0.1f..1.0f,
                isInteger = false,
                onValueChange = { scope.launch { settingsManager.setTopP(it.toDouble()) } }
            )

            InferenceParameterRow(
                title = "Min-P (SLM Tail Clipping)",
                description = "Scales truncation threshold relative to top token confidence (recommended 0.05).",
                value = minP.toFloat(),
                valueRange = 0.0f..0.5f,
                isInteger = false,
                onValueChange = { scope.launch { settingsManager.setMinP(it.toDouble()) } }
            )

            InferenceParameterRow(
                title = "Repeat Penalty",
                description = "Penalizes repetitive token loops in small quantized models (1.10 recommended).",
                value = repeatPenalty.toFloat(),
                valueRange = 1.0f..1.5f,
                isInteger = false,
                onValueChange = { scope.launch { settingsManager.setRepeatPenalty(it.toDouble()) } }
            )
        }
    }
}
