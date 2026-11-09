package com.birkneo.Renai.ui.settings

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ai.LocalModelAssessmentState
import com.birkneo.Renai.ui.mascot.DreadmireInteractivePlayground
import com.birkneo.Renai.ui.settings.components.InferenceParameterRow
import com.birkneo.Renai.ui.theme.AppIcons
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    
    val verboseLogging by viewModel.settingsManager.verboseLogging.collectAsState(initial = false)
    val workspaceEnabled by viewModel.workspaceEnabled.collectAsState()
    val temperature by viewModel.settingsManager.temperature.collectAsState(initial = 0.8)
    val topK by viewModel.settingsManager.topK.collectAsState(initial = 40)
    val topP by viewModel.settingsManager.topP.collectAsState(initial = 0.95)

    val livePromptLogging by viewModel.settingsManager.livePromptLogging.collectAsState(initial = false)
    val lastRawPrompt by viewModel.lastRawPrompt.collectAsState()
    val lastContextSummary by viewModel.lastContextSummary.collectAsState()
    val ttftMs by viewModel.ttftMs.collectAsState()
    val generationSpeed by viewModel.generationSpeed.collectAsState()
    val modelAssessment by viewModel.localModelAssessment.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Developer Options", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            
            LoggingAndSystemControlCard(
                verboseLogging = verboseLogging,
                onVerboseLoggingChange = { 
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    viewModel.setVerboseLogging(it) 
                },
                onNukeClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    viewModel.nukeDatabase()
                    onBack()
                }
            )

            DeveloperWorkspaceCard(
                workspaceEnabled = workspaceEnabled,
                onWorkspaceEnabledChange = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    viewModel.setWorkspaceEnabled(it)
                }
            )

            ModelHyperparametersCard(
                temperature = temperature,
                onTemperatureChange = { 
                    scope.launch { viewModel.settingsManager.setTemperature(it) }
                },
                topK = topK,
                onTopKChange = { 
                    scope.launch { viewModel.settingsManager.setTopK(it) }
                },
                topP = topP,
                onTopPChange = { 
                    scope.launch { viewModel.settingsManager.setTopP(it) }
                },
                onConfigUpdate = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    viewModel.updateInferenceConfig()
                }
            )

            LocalModelAssessmentCard(
                state = modelAssessment,
                onRun = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    viewModel.runLocalModelAssessment()
                }
            )

            AIInferenceInspectorCard(
                livePromptLogging = livePromptLogging,
                onLivePromptLoggingChange = { 
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    viewModel.setLivePromptLogging(it) 
                },
                lastRawPrompt = lastRawPrompt,
                lastContextSummary = lastContextSummary
            )

            InferenceVitalsCard(
                ttftMs = ttftMs,
                generationSpeed = generationSpeed
            )

            DreadmireInteractivePlayground(
                title = "Dreadmire Sprite & Gaze Inspector",
                subtitle = "Extended 8×11 sheet (1536×2288) • 9 action rows + 16-angle look matrix"
            )

            DeveloperInfoCard(
                title = "Device Information",
                items = listOf(
                    "Model" to Build.MODEL,
                    "Manufacturer" to Build.MANUFACTURER,
                    "SDK Version" to Build.VERSION.SDK_INT.toString(),
                    "Android Version" to Build.VERSION.RELEASE
                )
            )

            DeveloperInfoCard(
                title = "Runtime Information",
                items = listOf(
                    "Architecture" to System.getProperty("os.arch").orEmpty(),
                    "Processors" to Runtime.getRuntime().availableProcessors().toString()
                )
            )

            Text(
                text = "Advanced developer tools will appear here in future updates.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 16.dp, bottom = 32.dp)
            )
        }
    }
}

@Composable
private fun LocalModelAssessmentCard(
    state: LocalModelAssessmentState,
    onRun: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Local Model Assessment", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(
                "Run three repeatable on-device checks for arithmetic, exact structured output, and sorting. Responses stay local.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when (state) {
                LocalModelAssessmentState.Idle -> Unit
                LocalModelAssessmentState.Running -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Running checks on the loaded model…", style = MaterialTheme.typography.labelMedium)
                }
                is LocalModelAssessmentState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                is LocalModelAssessmentState.Complete -> {
                    val passed = state.results.count { it.passed }
                    Text("$passed of ${state.results.size} checks passed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    state.results.forEach { result ->
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                imageVector = if (result.passed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = if (result.passed) "Passed" else "Did not pass",
                                tint = if (result.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${result.name} · ${result.responseTimeMs} ms", style = MaterialTheme.typography.labelLarge)
                                if (!result.passed) Text(result.output.ifBlank { "No response" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Button(
                onClick = onRun,
                enabled = state != LocalModelAssessmentState.Running,
                modifier = Modifier.align(Alignment.End)
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (state is LocalModelAssessmentState.Complete) "Run again" else "Run assessment")
            }
        }
    }
}

@Composable
fun LoggingAndSystemControlCard(
    verboseLogging: Boolean,
    onVerboseLoggingChange: (Boolean) -> Unit,
    onNukeClick: () -> Unit
) {
    var showConfirmDialog by remember { mutableStateOf(false) }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Nuke Database?") },
            text = { Text("This will permanently delete ALL chat sessions and messages. This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onNukeClick()
                        showConfirmDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("NUKE EVERYTHING")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = "Logging & System Control",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Enable Verbose System Logs", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = verboseLogging, onCheckedChange = onVerboseLoggingChange)
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = { showConfirmDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                shape = RoundedCornerShape(28.dp)
            ) {
                Icon(AppIcons.Delete, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Clear Local Chat Cache / DB")
            }
        }
    }
}

@Composable
fun DeveloperWorkspaceCard(
    workspaceEnabled: Boolean,
    onWorkspaceEnabledChange: (Boolean) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    AppIcons.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Developer Workspace",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Enable Mobile Workspace", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Adds Workspace option to the Speed Access Bar (SAB) on home screen for agentic coding workflows.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(checked = workspaceEnabled, onCheckedChange = onWorkspaceEnabledChange)
            }
        }
    }
}

@Composable
fun ModelHyperparametersCard(
    temperature: Double,
    onTemperatureChange: (Double) -> Unit,
    topK: Int,
    onTopKChange: (Int) -> Unit,
    topP: Double,
    onTopPChange: (Double) -> Unit,
    onConfigUpdate: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                text = "Model Hyperparameters",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            InferenceParameterRow(
                title = "Temperature",
                description = "Higher values = more creative/random; Lower = more deterministic.",
                value = temperature.toFloat(),
                valueRange = 0f..2f,
                onValueChange = { 
                    onTemperatureChange(it.toDouble())
                    onConfigUpdate()
                }
            )

            InferenceParameterRow(
                title = "Top-K",
                description = "Sample from the top K most likely tokens. Set to 1 for greedy decoding (fixes low-tier GPU crashes).",
                value = topK.toFloat(),
                valueRange = 1f..100f,
                isInteger = true,
                onValueChange = { 
                    onTopKChange(it.toInt())
                    onConfigUpdate()
                }
            )

            InferenceParameterRow(
                title = "Top-P",
                description = "Nucleus sampling: cumulative probability threshold.",
                value = topP.toFloat(),
                valueRange = 0f..1f,
                onValueChange = { 
                    onTopPChange(it.toDouble())
                    onConfigUpdate()
                }
            )
        }
    }
}

@Composable
fun AIInferenceInspectorCard(
    livePromptLogging: Boolean,
    onLivePromptLoggingChange: (Boolean) -> Unit,
    lastRawPrompt: String,
    lastContextSummary: String
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = "AI Inference Inspector",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Enable Live Prompt Logging", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = livePromptLogging, onCheckedChange = onLivePromptLoggingChange)
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(16.dp))

            val placeholder = "Prompt logging disabled. Turn on switch to inspect active session data."
            
            InspectionSection(
                label = "Last Sent Raw Prompt", 
                content = if (livePromptLogging) lastRawPrompt else placeholder,
                enabled = livePromptLogging
            )
            Spacer(modifier = Modifier.height(12.dp))
            InspectionSection(
                label = "Active Context Summary", 
                content = if (livePromptLogging) lastContextSummary else placeholder,
                enabled = livePromptLogging
            )
        }
    }
}

@Composable
private fun InspectionSection(label: String, content: String, enabled: Boolean = true) {
    var expanded by remember { mutableStateOf(false) }
    
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = if (expanded) 300.dp else 80.dp)
                .then(if (enabled) Modifier.clickable { expanded = !expanded } else Modifier)
        ) {
            Box(modifier = Modifier.padding(8.dp).verticalScroll(rememberScrollState())) {
                Text(
                    text = if (content.isEmpty() && enabled) "(No data from last run)" else content,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

@Composable
fun InferenceVitalsCard(
    ttftMs: Long,
    generationSpeed: Float
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = "Inference Vitals",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                VitalItem(label = "TTFT", value = "$ttftMs ms")
                VerticalDivider(modifier = Modifier.height(40.dp), color = MaterialTheme.colorScheme.outlineVariant)
                VitalItem(label = "Generation Speed", value = String.format(Locale.US, "%.1f t/s", generationSpeed))
            }
        }
    }
}

@Composable
private fun VitalItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun DeveloperInfoCard(
    title: String,
    items: List<Pair<String, String>>
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(12.dp))
            items.forEach { (key, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = key, style = MaterialTheme.typography.bodyMedium)
                    Text(text = value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
