package com.birkneo.Renai.ui.workspace

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.birkneo.Renai.data.workspace.WorkspaceProjectArchiveCodec
import com.birkneo.Renai.ui.chat.*
import com.birkneo.Renai.ui.workspace.components.*
import com.birkneo.Renai.ui.workspace.models.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WorkspaceScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val view = LocalView.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val exportProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val archiveBytes = withContext(Dispatchers.Default) {
                        viewModel.exportActiveWorkspaceProjectArchive()
                            ?: error("There is no active workspace project to export.")
                    }
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri, "w")
                            ?: error("Could not open the selected export location.")
                        output.use { it.write(archiveBytes) }
                    }
                }.onSuccess {
                    Toast.makeText(context, "Workspace project exported", Toast.LENGTH_SHORT).show()
                }.onFailure { error ->
                    viewModel.reportWorkspacePersistenceError(error.message ?: "Could not export this workspace project.")
                }
            }
        }
    }

    val importProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("Could not open the selected workspace archive.")
                        input.use(WorkspaceProjectArchiveCodec::decode)
                    }
                }.onSuccess(viewModel::importWorkspaceProjectArchive)
                    .onFailure { error ->
                        viewModel.reportWorkspacePersistenceError(error.message ?: "Could not import this workspace project.")
                    }
            }
        }
    }

    // Initialize Workspace state and disk persistence
    LaunchedEffect(Unit) {
        viewModel.initWorkspaceIfNeeded()
    }

    // Memory Watchdog: Release LiteRT inference context on screen exit
    DisposableEffect(Unit) {
        onDispose {
            viewModel.closeWorkspace()
        }
    }

    // Dynamic Pane History Stack for Back Navigation
    val paneHistory = remember { mutableStateListOf(WorkspacePane.AGENT_HUB) }
    val activePane = paneHistory.last()

    BackHandler(enabled = paneHistory.size > 1) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        paneHistory.removeAt(paneHistory.size - 1)
    }

    // Collect ViewModel State Flows (Optimized to prevent UI thrashing and preserve data across rotation)
    val projects by viewModel.workspaceProjects.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    val activeProjectFiles by viewModel.activeProjectFiles.collectAsStateWithLifecycle()
    val activeFileId by viewModel.activeWorkspaceFileId.collectAsStateWithLifecycle()

    val userPrompt by viewModel.workspaceAgentPrompt.collectAsStateWithLifecycle()
    val agentOutputText by viewModel.workspaceAgentOutputText.collectAsStateWithLifecycle()
    val pendingAgentDiffs by viewModel.workspacePendingAgentDiffs.collectAsStateWithLifecycle()
    val persistenceError by viewModel.workspacePersistenceError.collectAsStateWithLifecycle()
    val isAgentGenerating by viewModel.isWorkspaceAgentGenerating.collectAsStateWithLifecycle()
    val agentSteps by viewModel.workspaceAgentSteps.collectAsStateWithLifecycle()
    val traceEvents by viewModel.workspaceAgentEvents.collectAsStateWithLifecycle()

    val ttftMs by viewModel.ttftMs.collectAsStateWithLifecycle()
    val generationSpeed by viewModel.generationSpeed.collectAsStateWithLifecycle()
    val activeModelPath by viewModel.settingsManager.modelPath.collectAsStateWithLifecycle(initialValue = "")
    val homeWallpaperPath by viewModel.settingsManager.homeWallpaperPath.collectAsStateWithLifecycle(initialValue = null)

    val activeFile = remember(activeProjectFiles, activeFileId) {
        activeProjectFiles.find { it.id == activeFileId } ?: activeProjectFiles.firstOrNull()
    }

    var showCreateProjectDialog by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var selectedTemplate by remember { mutableStateOf(ProjectTemplate.KOTLIN_ANDROID) }

    fun handleRunPrompt(prompt: String) {
        if (paneHistory.last() != WorkspacePane.AGENT_HUB) {
            paneHistory.add(WorkspacePane.AGENT_HUB)
        }
        viewModel.runWorkspaceAgentPrompt(prompt)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (!homeWallpaperPath.isNullOrBlank()) {
            AsyncImage(
                model = homeWallpaperPath,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(15.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.40f))
            )
        }

        Scaffold(
            containerColor = if (!homeWallpaperPath.isNullOrBlank()) Color.Transparent else MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { padding ->
            Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
            ) {
                // Main Content Pane below dual-row floating header
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = 114.dp)
                ) {
                    persistenceError?.let { errorMsg ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = errorMsg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.clearWorkspacePersistenceError() }) {
                                    Text("Dismiss", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (activePane) {
                            WorkspacePane.AGENT_HUB -> AgentHubPane(
                                activeFiles = activeProjectFiles,
                                activeFile = activeFile,
                                userPrompt = userPrompt,
                                agentSteps = agentSteps,
                                traceEvents = traceEvents,
                                agentOutputText = agentOutputText,
                                isGenerating = isAgentGenerating,
                                pendingDiffCount = pendingAgentDiffs.size,
                                onSendMessage = { prompt -> handleRunPrompt(prompt) },
                                onStopMessage = { viewModel.stopWorkspaceAgent() },
                                onApplyProposedCode = { fileName, code ->
                                    viewModel.stageAgentFileProposal(fileName, code)
                                    if (paneHistory.last() != WorkspacePane.FILES) {
                                        paneHistory.add(WorkspacePane.FILES)
                                    }
                                },
                                onOpenDiffReview = { filePath ->
                                    val matchingFile = activeProjectFiles.find {
                                        it.path.equals(filePath, ignoreCase = true) ||
                                            it.path.endsWith("/$filePath", ignoreCase = true)
                                    }
                                    matchingFile?.let { viewModel.selectWorkspaceFile(it.id) }
                                    if (paneHistory.last() != WorkspacePane.FILES) {
                                        paneHistory.add(WorkspacePane.FILES)
                                    }
                                }
                            )

                            WorkspacePane.FILES -> ProjectFilesPane(
                                files = activeProjectFiles,
                                activeFileId = activeFileId,
                                onSelectFile = { viewModel.selectWorkspaceFile(it) },
                                onCreateFile = { name, content -> viewModel.createWorkspaceFile(name, content) },
                                onDeleteFile = { fileId -> viewModel.deleteWorkspaceFile(fileId) },
                                onUpdateFileContent = { fileId, content -> viewModel.updateWorkspaceFileContent(fileId, content) },
                                pendingAgentDiffs = pendingAgentDiffs,
                                onAcceptAgentDiff = { fileId, newContent -> viewModel.acceptAgentDiff(fileId, newContent) },
                                onDiscardAgentDiff = { fileId -> viewModel.discardAgentDiff(fileId) }
                            )

                            WorkspacePane.WORKFLOWS -> AgenticWorkflowsPane(
                                activeFile = activeFile,
                                onRunWorkflow = { prompt -> handleRunPrompt(prompt) }
                            )

                            WorkspacePane.VITALS -> AgentTracePane(
                                ttftMs = ttftMs,
                                generationSpeed = generationSpeed,
                                activeModelPath = activeModelPath,
                                agentSteps = agentSteps,
                                traceEvents = traceEvents,
                                activeFiles = activeProjectFiles
                            )
                        }
                    }
                }

                // Floating Header Pill Bubble at Top
                activeProject?.let { currentProj ->
                    WorkspaceFloatingHeader(
                        activeProject = currentProj,
                        projects = projects,
                        onSelectProject = { viewModel.selectWorkspaceProject(it) },
                        onCreateProjectClick = { showCreateProjectDialog = true },
                        onDeleteProjectClick = { viewModel.deleteWorkspaceProject(it.id) },
                        onImportProjectClick = { importProjectLauncher.launch(arrayOf("application/json")) },
                        onExportProjectClick = {
                            val safeName = currentProj.name
                                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                .take(80)
                                .ifBlank { "workspace" }
                            exportProjectLauncher.launch("$safeName.renai-workspace.json")
                        },
                        activePane = activePane,
                        onSelectPane = { selectedPane ->
                            if (selectedPane != activePane) {
                                paneHistory.add(selectedPane)
                            }
                        },
                        fileCount = activeProjectFiles.size,
                        pendingDiffCount = pendingAgentDiffs.size,
                        isGenerating = isAgentGenerating,
                        onBack = {
                            if (paneHistory.size > 1) {
                                paneHistory.removeAt(paneHistory.size - 1)
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
        }
    }

    if (showCreateProjectDialog) {
        AlertDialog(
            onDismissRequest = { showCreateProjectDialog = false },
            title = { Text("Create Workspace Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Project Name:")
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it },
                        singleLine = true,
                        placeholder = { Text("e.g. My Android App") }
                    )

                    Text("Project Template:")
                    ProjectTemplate.entries.forEach { tmpl ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedTemplate = tmpl }
                        ) {
                            RadioButton(
                                selected = selectedTemplate == tmpl,
                                onClick = { selectedTemplate = tmpl }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(tmpl.displayName)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newProjectName.isNotBlank()) {
                            viewModel.createWorkspaceProject(
                                name = newProjectName.trim(),
                                description = selectedTemplate.displayName,
                                template = selectedTemplate
                            )
                            newProjectName = ""
                            showCreateProjectDialog = false
                        }
                    }
                ) {
                    Text("Create Project")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateProjectDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
