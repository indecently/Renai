package com.birkneo.Renai.ui.chat

import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.agent.AgentLoopOrchestrator
import com.birkneo.Renai.data.workspace.WorkspaceAgentProposal
import com.birkneo.Renai.data.workspace.WorkspaceProjectArchive
import com.birkneo.Renai.data.workspace.WorkspaceProjectArchiveCodec
import com.birkneo.Renai.debug.withDebugLock
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.workspace.models.AgentStep
import com.birkneo.Renai.ui.workspace.models.ProjectTemplate
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.security.MessageDigest
import java.nio.charset.StandardCharsets

/**
 * Sentinel value stored in [_workspacePendingAgentDiffs] when the AI agent proposes
 * deleting a workspace file. The file is NOT deleted until the user explicitly accepts.
 */
const val AGENT_PROPOSED_DELETE_SENTINEL = "__RENAI_AGENT_PROPOSED_DELETE__"

internal val _workspaceProjects = MutableStateFlow<List<WorkspaceProject>>(emptyList())
val ChatViewModel.workspaceProjects: StateFlow<List<WorkspaceProject>> get() = _workspaceProjects.asStateFlow()

internal val _activeProject = MutableStateFlow<WorkspaceProject?>(null)
val ChatViewModel.activeProject: StateFlow<WorkspaceProject?> get() = _activeProject.asStateFlow()

internal val _activeProjectFiles = MutableStateFlow<List<WorkspaceFile>>(emptyList())
val ChatViewModel.activeProjectFiles: StateFlow<List<WorkspaceFile>> get() = _activeProjectFiles.asStateFlow()

internal val _activeWorkspaceFileId = MutableStateFlow<String?>(null)
val ChatViewModel.activeWorkspaceFileId: StateFlow<String?> get() = _activeWorkspaceFileId.asStateFlow()

internal val _workspaceAgentPrompt = MutableStateFlow("")
val ChatViewModel.workspaceAgentPrompt: StateFlow<String> get() = _workspaceAgentPrompt.asStateFlow()

internal val _workspaceAgentOutputText = MutableStateFlow("")
val ChatViewModel.workspaceAgentOutputText: StateFlow<String> get() = _workspaceAgentOutputText.asStateFlow()

internal val _workspacePendingAgentDiffs = MutableStateFlow<Map<String, String>>(emptyMap())
val ChatViewModel.workspacePendingAgentDiffs: StateFlow<Map<String, String>> get() = _workspacePendingAgentDiffs.asStateFlow()

/**
 * Tracks IDs of ephemeral draft files created by agent proposals (`create_file` or `stage_edit` on a new path)
 * that have NOT yet been accepted by the user or persisted to disk.
 */
internal val _workspacePendingNewFileIds = MutableStateFlow<Set<String>>(emptySet())
val ChatViewModel.workspacePendingNewFileIds: StateFlow<Set<String>> get() = _workspacePendingNewFileIds.asStateFlow()

internal val _workspacePendingAgentBaseHashes = MutableStateFlow<Map<String, String>>(emptyMap())

internal fun workspaceContentHash(content: String): String = MessageDigest.getInstance("SHA-256")
    .digest(content.toByteArray(StandardCharsets.UTF_8))
    .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

internal fun workspaceProposalBaselineMatches(baseHash: String?, currentContent: String): Boolean =
    baseHash == null || baseHash == workspaceContentHash(currentContent)

internal val _workspacePersistenceError = MutableStateFlow<String?>(null)
val ChatViewModel.workspacePersistenceError: StateFlow<String?> get() = _workspacePersistenceError.asStateFlow()

internal val _isWorkspaceAgentGenerating = MutableStateFlow(false)
val ChatViewModel.isWorkspaceAgentGenerating: StateFlow<Boolean> get() = _isWorkspaceAgentGenerating.asStateFlow()

internal var activeAgentJob: Job? = null
internal var activeProjectLoadJob: Job? = null
private val pendingAgentProposalSaveJobs = ConcurrentHashMap<String, Job>()
private val workspaceProjectOperationsMutex = Mutex()
internal val projectLoadGeneration = AtomicLong(0L)
private val workspaceAgentRunGeneration = AtomicLong(0L)
private val workspaceAgentPublicationLock = Any()
internal var agentOrchestratorInstance: AgentLoopOrchestrator? = null
private val orchestratorLock = Any()

val ChatViewModel.agentOrchestrator: AgentLoopOrchestrator
    get() = synchronized(orchestratorLock) {
        if (agentOrchestratorInstance == null) {
            agentOrchestratorInstance = AgentLoopOrchestrator(gemmaInference)
        }
        agentOrchestratorInstance!!
    }

val ChatViewModel.workspaceAgentSteps: StateFlow<List<AgentStep>>
    get() = agentOrchestrator.executionTrace.steps

val ChatViewModel.workspaceAgentEvents: StateFlow<List<com.birkneo.Renai.ai.agent.TraceEvent>>
    get() = agentOrchestrator.executionTrace.events

fun ChatViewModel.clearWorkspacePersistenceError() {
    _workspacePersistenceError.value = null
}

fun ChatViewModel.reportWorkspacePersistenceError(message: String) {
    _workspacePersistenceError.value = message
}

private fun inferWorkspaceLanguage(fileName: String): String {
    val ext = fileName.substringAfterLast('.', "txt").lowercase()
    return when (ext) {
        "kt", "kts" -> "kotlin"
        "java" -> "java"
        "py" -> "python"
        "js", "ts", "jsx", "tsx" -> "javascript"
        "html", "htm" -> "html"
        "css" -> "css"
        "xml" -> "xml"
        "json" -> "json"
        "sh", "bash" -> "shell"
        else -> "markdown"
    }
}

private fun persistedOnlyFiles(files: List<WorkspaceFile>): List<WorkspaceFile> {
    val pendingNewIds = _workspacePendingNewFileIds.value
    return if (pendingNewIds.isEmpty()) files else files.filter { it.id !in pendingNewIds }
}

internal fun updateWorkspaceFileSnapshot(
    projectId: String,
    files: List<WorkspaceFile>,
    fileId: String,
    newContent: String
): List<WorkspaceFile>? {
    val index = files.indexOfFirst { it.id == fileId && it.projectId == projectId }
    if (index == -1) return null
    return files.toMutableList().also { updated ->
        updated[index] = updated[index].copy(content = newContent)
    }
}

private fun workspaceAgentProposalSnapshot(
    files: List<WorkspaceFile>,
    pendingDiffs: Map<String, String>,
    pendingNewFileIds: Set<String>,
    pendingBaseHashes: Map<String, String>
): List<WorkspaceAgentProposal> {
    val filesById = files.associateBy { it.id }
    return pendingDiffs.mapNotNull { (fileId, proposedContent) ->
        val file = filesById[fileId] ?: return@mapNotNull null
        val isDelete = proposedContent == AGENT_PROPOSED_DELETE_SENTINEL
        WorkspaceAgentProposal(
            path = file.path,
            content = proposedContent.takeUnless { isDelete }.orEmpty(),
            isDelete = isDelete,
            isNewFile = fileId in pendingNewFileIds,
            baseContentHash = pendingBaseHashes[fileId] ?: workspaceContentHash(file.content)
        )
    }
}

/** Captures the active project and its review queue as a portable archive. */
fun ChatViewModel.exportActiveWorkspaceProjectArchive(): ByteArray? {
    val project = _activeProject.value ?: return null
    val files = persistedOnlyFiles(_activeProjectFiles.value)
    val proposals = workspaceAgentProposalSnapshot(
        _activeProjectFiles.value,
        _workspacePendingAgentDiffs.value,
        _workspacePendingNewFileIds.value,
        _workspacePendingAgentBaseHashes.value
    )
    return WorkspaceProjectArchiveCodec.encode(project, files, proposals)
}

/** Imports a project as a new workspace entry and opens it after every part is persisted. */
fun ChatViewModel.importWorkspaceProjectArchive(archive: WorkspaceProjectArchive) {
    viewModelScope.launch(Dispatchers.IO) {
        workspaceProjectOperationsMutex.withLock {
            val currentProjects = _workspaceProjects.value
            val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
            val result = storage.importProject(archive, currentProjects)
            result.fold(
                onSuccess = { project ->
                    _workspaceProjects.value = currentProjects + project
                    _workspacePersistenceError.value = null
                    selectWorkspaceProject(project)
                },
                onFailure = { error ->
                    _workspacePersistenceError.value = error.message ?: "Failed to import workspace project."
                }
            )
        }
    }
}

internal data class RestoredAgentProposalState(
    val files: List<WorkspaceFile>,
    val pendingDiffs: Map<String, String>,
    val pendingNewFileIds: Set<String>,
    val pendingBaseContentHashes: Map<String, String>
)

internal fun restoreWorkspaceAgentProposals(
    projectId: String,
    persistedFiles: List<WorkspaceFile>,
    proposals: List<WorkspaceAgentProposal>
): RestoredAgentProposalState {
    val restoredFiles = persistedFiles.toMutableList()
    val restoredDiffs = LinkedHashMap<String, String>()
    val restoredNewFileIds = LinkedHashSet<String>()
    val restoredBaseHashes = LinkedHashMap<String, String>()
    for (proposal in proposals) {
        val existing = restoredFiles.firstOrNull {
            it.path.equals(proposal.path, ignoreCase = true) ||
                it.path.endsWith("/${proposal.path}", ignoreCase = true) ||
                proposal.path.endsWith("/${it.path}", ignoreCase = true)
        }
        if (existing == null && proposal.isDelete) continue
        if (existing != null && !proposal.isDelete && existing.content == proposal.content) continue
        val target = existing ?: WorkspaceFile(
            projectId = projectId,
            path = proposal.path,
            content = "",
            language = inferWorkspaceLanguage(proposal.path)
        ).also {
            restoredFiles.add(it)
            restoredNewFileIds.add(it.id)
        }
        restoredDiffs[target.id] = if (proposal.isDelete) {
            AGENT_PROPOSED_DELETE_SENTINEL
        } else {
            proposal.content
        }
        restoredBaseHashes[target.id] = proposal.baseContentHash
            ?: workspaceContentHash(existing?.content.orEmpty())
    }
    return RestoredAgentProposalState(restoredFiles, restoredDiffs, restoredNewFileIds, restoredBaseHashes)
}

fun ChatViewModel.initWorkspaceIfNeeded() {
    viewModelScope.launch(Dispatchers.IO) {
        val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
        val loadedProjects = storage.loadProjects()
        storage.lastPersistenceError?.let { _workspacePersistenceError.value = it }
        _workspaceProjects.value = loadedProjects
        if (_activeProject.value == null && loadedProjects.isNotEmpty()) {
            selectWorkspaceProject(loadedProjects.first())
        }
    }
}

/**
 * Selects a Workspace project while cancelling any in-flight load job and verifying
 * generation + active project ID before mutating [_activeProjectFiles] to prevent stale race conditions.
 */
fun ChatViewModel.selectWorkspaceProject(project: WorkspaceProject) {
    stopWorkspaceAgent()
    val generation = synchronized(workspaceAgentPublicationLock) {
        activeProjectLoadJob?.cancel()
        val loadGeneration = projectLoadGeneration.incrementAndGet()
        _activeProject.value = project
        _activeProjectFiles.value = emptyList()
        _activeWorkspaceFileId.value = null
        _workspacePendingAgentDiffs.value = emptyMap()
        _workspacePendingNewFileIds.value = emptySet()
        _workspacePendingAgentBaseHashes.value = emptyMap()
        _workspaceAgentPrompt.value = ""
        _workspaceAgentOutputText.value = ""
        agentOrchestrator.executionTrace.reset()
        loadGeneration
    }

    activeProjectLoadJob = viewModelScope.launch(Dispatchers.IO) {
        val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
        val files = storage.loadFilesForProject(project)
        val proposals = storage.loadAgentProposals(project.id)
        storage.lastPersistenceError?.let { _workspacePersistenceError.value = it }

        // Guard against stale load results if the user switched projects while IO was in flight
        if (!isActive || projectLoadGeneration.get() != generation || _activeProject.value?.id != project.id) {
            return@launch
        }
        val restored = restoreWorkspaceAgentProposals(project.id, files, proposals)
        _activeProjectFiles.value = restored.files
        _workspacePendingAgentDiffs.value = restored.pendingDiffs
        _workspacePendingNewFileIds.value = restored.pendingNewFileIds
        _workspacePendingAgentBaseHashes.value = restored.pendingBaseContentHashes
        _activeWorkspaceFileId.value = restored.pendingDiffs.keys.firstOrNull() ?: files.firstOrNull()?.id
        if (restored.pendingDiffs.size != proposals.size) persistAgentProposals(project)
    }
}

private fun ChatViewModel.persistAgentProposals(project: WorkspaceProject) {
    val proposals = workspaceAgentProposalSnapshot(
        _activeProjectFiles.value,
        _workspacePendingAgentDiffs.value,
        _workspacePendingNewFileIds.value,
        _workspacePendingAgentBaseHashes.value
    )
    pendingAgentProposalSaveJobs[project.id]?.cancel()
    pendingAgentProposalSaveJobs[project.id] = viewModelScope.launch(Dispatchers.IO) {
        val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
        storage.saveAgentProposals(project.id, proposals).onFailure { error ->
            if (_activeProject.value?.id == project.id) {
                _workspacePersistenceError.value = error.message ?: "Failed to save pending agent proposals."
            }
        }
    }
}

fun ChatViewModel.selectWorkspaceFile(fileId: String) {
    _activeWorkspaceFileId.value = fileId
}

fun ChatViewModel.createWorkspaceProject(name: String, description: String, template: ProjectTemplate) {
    viewModelScope.launch(Dispatchers.IO) {
        workspaceProjectOperationsMutex.withLock {
            val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
            val newProject = WorkspaceProject(
                name = name,
                description = description,
                template = template
            )
            val defaultFile = WorkspaceFile(
                projectId = newProject.id,
                path = template.defaultFileName,
                content = template.defaultContent,
                language = template.language
            )
            val fileResult = storage.saveFilesForProject(newProject.id, listOf(defaultFile))
            if (fileResult.isFailure) {
                val saveError = fileResult.exceptionOrNull()?.message ?: "Failed to save default project files."
                val cleanupResult = storage.deleteProject(newProject.id)
                _workspacePersistenceError.value = if (cleanupResult.isFailure) {
                    "$saveError Project-file cleanup also failed: ${cleanupResult.exceptionOrNull()?.message ?: "unknown error"}"
                } else {
                    saveError
                }
                return@withLock
            }

            val updatedProjects = _workspaceProjects.value + newProject
            val projectsResult = storage.saveProjects(updatedProjects)
            if (projectsResult.isFailure) {
                val saveError = projectsResult.exceptionOrNull()?.message ?: "Failed to save workspace projects."
                val cleanupResult = storage.deleteProject(newProject.id)
                _workspacePersistenceError.value = if (cleanupResult.isFailure) {
                    "$saveError Project-file cleanup also failed: ${cleanupResult.exceptionOrNull()?.message ?: "unknown error"}"
                } else {
                    saveError
                }
                return@withLock
            }

            _workspaceProjects.value = updatedProjects
            _workspacePersistenceError.value = null
            selectWorkspaceProject(newProject)
        }
    }
}

fun ChatViewModel.deleteWorkspaceProject(projectId: String) {
    viewModelScope.launch(Dispatchers.IO) {
        workspaceProjectOperationsMutex.withLock {
            val currentProjects = _workspaceProjects.value
            if (currentProjects.size <= 1 || currentProjects.none { it.id == projectId }) return@withLock

            val wasActive = _activeProject.value?.id == projectId
            if (wasActive) stopWorkspaceAgent()

            val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
            val updatedProjects = currentProjects.filterNot { it.id == projectId }
            val saveResult = storage.saveProjects(updatedProjects)
            if (saveResult.isFailure) {
                _workspacePersistenceError.value = saveResult.exceptionOrNull()?.message
                    ?: "Failed to save workspace projects."
                return@withLock
            }

            _workspaceProjects.value = updatedProjects
            pendingAgentProposalSaveJobs.remove(projectId)?.cancelAndJoin()
            if (_activeProject.value?.id == projectId) {
                selectWorkspaceProject(updatedProjects.first())
            }

            val deleteResult = storage.deleteProject(projectId)
            if (deleteResult.isFailure) {
                _workspacePersistenceError.value =
                    "Project removed from the list, but its stored files could not be deleted: " +
                        (deleteResult.exceptionOrNull()?.message ?: "unknown error")
            } else {
                _workspacePersistenceError.value = null
            }
        }
    }
}

fun ChatViewModel.createWorkspaceFile(fileName: String, content: String) {
    val project = _activeProject.value ?: return
    viewModelScope.launch(Dispatchers.IO) {
        val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
        val lang = inferWorkspaceLanguage(fileName)
        val newFile = WorkspaceFile(
            projectId = project.id,
            path = fileName,
            content = content,
            language = lang
        )
        val updatedFiles = _activeProjectFiles.value + newFile
        _activeProjectFiles.value = updatedFiles
        _activeWorkspaceFileId.value = newFile.id
        storage.saveFilesForProject(project.id, persistedOnlyFiles(updatedFiles)).onFailure { e ->
            _workspacePersistenceError.value = e.message ?: "Failed to save file '$fileName'."
        }
    }
}

fun ChatViewModel.updateWorkspaceFileContent(fileId: String, newContent: String) {
    val project = _activeProject.value ?: return
    val updatedFiles = updateWorkspaceFileSnapshot(
        projectId = project.id,
        files = _activeProjectFiles.value,
        fileId = fileId,
        newContent = newContent
    ) ?: return
    _activeProjectFiles.value = updatedFiles
    _workspacePendingNewFileIds.value = _workspacePendingNewFileIds.value - fileId
    val filesToPersist = persistedOnlyFiles(updatedFiles)
    val loadGeneration = projectLoadGeneration.get()

    viewModelScope.launch(Dispatchers.IO) {
        val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
        storage.saveFilesForProject(project.id, filesToPersist).onFailure { e ->
            if (_activeProject.value?.id == project.id && projectLoadGeneration.get() == loadGeneration) {
                _workspacePersistenceError.value = e.message ?: "Failed to save updated file content."
            }
        }
    }
}

fun ChatViewModel.deleteWorkspaceFile(fileId: String) {
    val project = _activeProject.value ?: return
    val sourceFiles = _activeProjectFiles.value
    if (sourceFiles.none { it.id == fileId }) return
    val updatedFiles = sourceFiles.filterNot { it.id == fileId }
    val remainingDiffs = _workspacePendingAgentDiffs.value - fileId
    val remainingNewIds = _workspacePendingNewFileIds.value - fileId
    val remainingBaseHashes = _workspacePendingAgentBaseHashes.value - fileId
    val filesToPersist = updatedFiles.filterNot { it.id in remainingNewIds }
    val remainingProposals = workspaceAgentProposalSnapshot(
        updatedFiles,
        remainingDiffs,
        remainingNewIds,
        remainingBaseHashes
    )
    val loadGeneration = projectLoadGeneration.get()

    viewModelScope.launch(Dispatchers.IO) {
        val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
        val result = storage.saveFilesForProject(project.id, filesToPersist)
        if (result.isFailure) {
            if (_activeProject.value?.id == project.id) {
                _workspacePersistenceError.value = result.exceptionOrNull()?.message ?: "Failed to persist file deletion."
            }
            return@launch
        }
        if (_activeProject.value?.id == project.id && projectLoadGeneration.get() == loadGeneration) {
            _activeProjectFiles.value = updatedFiles
            _workspacePendingAgentDiffs.value = remainingDiffs
            _workspacePendingNewFileIds.value = remainingNewIds
            _workspacePendingAgentBaseHashes.value = remainingBaseHashes
            if (_activeWorkspaceFileId.value == fileId) {
                _activeWorkspaceFileId.value = updatedFiles.firstOrNull()?.id
            }
        }
        storage.saveAgentProposals(project.id, remainingProposals).onFailure { error ->
            if (_activeProject.value?.id == project.id) {
                _workspacePersistenceError.value = error.message ?: "Failed to clear a deleted file's agent proposal."
            }
        }
    }
}

/**
 * Stages a review-first file creation or edit proposal without persisting to disk
 * until the user explicitly confirms via [acceptAgentDiff].
 */
internal fun ChatViewModel.stageAgentFileProposal(fileName: String, proposedContent: String) {
    val project = _activeProject.value ?: return
    val existingFile = _activeProjectFiles.value.find {
        it.path.equals(fileName, ignoreCase = true) || it.path.endsWith("/$fileName")
    }
    if (existingFile != null) {
        _workspacePendingAgentDiffs.value = _workspacePendingAgentDiffs.value + (existingFile.id to proposedContent)
        _workspacePendingAgentBaseHashes.value = _workspacePendingAgentBaseHashes.value +
            (existingFile.id to workspaceContentHash(existingFile.content))
        _activeWorkspaceFileId.value = existingFile.id
    } else {
        // Ephemeral draft file (content = "" baseline) so the user can review and accept/discard before disk write
        val draftFile = WorkspaceFile(
            projectId = project.id,
            path = fileName,
            content = "",
            language = inferWorkspaceLanguage(fileName)
        )
        _workspacePendingNewFileIds.value = _workspacePendingNewFileIds.value + draftFile.id
        _activeProjectFiles.value = _activeProjectFiles.value + draftFile
        _workspacePendingAgentDiffs.value = _workspacePendingAgentDiffs.value + (draftFile.id to proposedContent)
        _workspacePendingAgentBaseHashes.value = _workspacePendingAgentBaseHashes.value +
            (draftFile.id to workspaceContentHash(draftFile.content))
        _activeWorkspaceFileId.value = draftFile.id
    }
    persistAgentProposals(project)
}

/**
 * Stages a review-first file deletion proposal without deleting from disk
 * until the user explicitly confirms via [acceptAgentDiff].
 */
internal fun ChatViewModel.stageAgentDeleteProposal(path: String) {
    val existingFile = _activeProjectFiles.value.find {
        it.path.equals(path, ignoreCase = true) || it.path.endsWith("/$path")
    } ?: return
    _workspacePendingAgentDiffs.value = _workspacePendingAgentDiffs.value + (existingFile.id to AGENT_PROPOSED_DELETE_SENTINEL)
    _workspacePendingAgentBaseHashes.value = _workspacePendingAgentBaseHashes.value +
        (existingFile.id to workspaceContentHash(existingFile.content))
    _activeWorkspaceFileId.value = existingFile.id
    _activeProject.value?.let(::persistAgentProposals)
}

fun ChatViewModel.runWorkspaceAgentPrompt(userPrompt: String) {
    val project = _activeProject.value ?: return
    val allFiles = _activeProjectFiles.value
    val activeFile = allFiles.find { it.id == _activeWorkspaceFileId.value } ?: allFiles.firstOrNull()

    stopWorkspaceAgent()
    val runGeneration = synchronized(workspaceAgentPublicationLock) {
        val generation = workspaceAgentRunGeneration.incrementAndGet()
        _workspaceAgentPrompt.value = userPrompt
        _workspaceAgentOutputText.value = ""
        _isWorkspaceAgentGenerating.value = true
        generation
    }

    val orchestrator = agentOrchestrator
    fun isCurrentRun(): Boolean =
        workspaceAgentRunGeneration.get() == runGeneration && _activeProject.value?.id == project.id

    activeAgentJob = viewModelScope.launch(Dispatchers.Default) {
        try {
            modelOperationMutex.withDebugLock("modelOperationMutex", "runWorkspaceAgentPrompt") {
                orchestrator.executeTask(
                    project = project,
                    activeFile = activeFile,
                    allFiles = allFiles,
                    userTask = userPrompt,
                    onOutputToken = { token ->
                        synchronized(workspaceAgentPublicationLock) {
                            if (isCurrentRun()) _workspaceAgentOutputText.value += token
                        }
                    },
                    onPendingDiff = { fileName, code ->
                        synchronized(workspaceAgentPublicationLock) {
                            if (isCurrentRun()) stageAgentFileProposal(fileName, code)
                        }
                    },
                    onCreateFile = { fileName, code ->
                        synchronized(workspaceAgentPublicationLock) {
                            if (isCurrentRun()) stageAgentFileProposal(fileName, code)
                        }
                    },
                    onDeleteFile = { path ->
                        synchronized(workspaceAgentPublicationLock) {
                            if (isCurrentRun()) stageAgentDeleteProposal(path)
                        }
                    },
                    filesProvider = { _activeProjectFiles.value },
                    workspaceRagPipeline = GemmaContainer.getWorkspaceRagPipeline(getApplication()),
                    onMetrics = { ttft, speed ->
                        synchronized(workspaceAgentPublicationLock) {
                            if (isCurrentRun()) {
                                _ttftMs.value = ttft
                                _generationSpeed.value = speed
                            }
                        }
                    }
                )
            }
        } finally {
            synchronized(workspaceAgentPublicationLock) {
                if (workspaceAgentRunGeneration.get() == runGeneration) {
                    activeAgentJob = null
                    _isWorkspaceAgentGenerating.value = false
                }
            }
        }
    }
}

fun ChatViewModel.acceptAgentDiff(fileId: String, newContent: String) {
    val project = _activeProject.value ?: return
    val sourceFiles = _activeProjectFiles.value
    val targetFile = sourceFiles.firstOrNull { it.id == fileId } ?: return
    val baseHash = _workspacePendingAgentBaseHashes.value[fileId]
    if (!workspaceProposalBaselineMatches(baseHash, targetFile.content)) {
        _workspacePersistenceError.value =
            "This file changed after the agent proposal was staged. Discard it or ask the agent to regenerate before accepting."
        return
    }
    val isDelete = newContent == AGENT_PROPOSED_DELETE_SENTINEL
    val updatedFiles = if (isDelete) {
        sourceFiles.filterNot { it.id == fileId }
    } else {
        sourceFiles.map { if (it.id == fileId) it.copy(content = newContent) else it }
    }
    val remainingDiffs = _workspacePendingAgentDiffs.value - fileId
    val remainingNewIds = _workspacePendingNewFileIds.value - fileId
    val remainingBaseHashes = _workspacePendingAgentBaseHashes.value - fileId
    val filesToPersist = updatedFiles.filterNot { it.id in remainingNewIds }
    val remainingProposals = workspaceAgentProposalSnapshot(
        updatedFiles,
        remainingDiffs,
        remainingNewIds,
        remainingBaseHashes
    )
    val loadGeneration = projectLoadGeneration.get()

    viewModelScope.launch(Dispatchers.IO) {
        val storage = GemmaContainer.getWorkspaceStorageManager(getApplication())
        val saveFilesResult = storage.saveFilesForProject(project.id, filesToPersist)
        if (saveFilesResult.isFailure) {
            _workspacePersistenceError.value = saveFilesResult.exceptionOrNull()?.message
                ?: "Failed to save the accepted agent change."
            return@launch
        }

        if (_activeProject.value?.id == project.id && projectLoadGeneration.get() == loadGeneration) {
            _activeProjectFiles.value = updatedFiles
            _workspacePendingAgentDiffs.value = remainingDiffs
            _workspacePendingNewFileIds.value = remainingNewIds
            _workspacePendingAgentBaseHashes.value = remainingBaseHashes
            if (_activeWorkspaceFileId.value == fileId) {
                _activeWorkspaceFileId.value = updatedFiles.firstOrNull()?.id
            }
        }

        storage.saveAgentProposals(project.id, remainingProposals).onFailure { error ->
            if (_activeProject.value?.id == project.id) {
                _workspacePersistenceError.value = error.message ?: "Accepted changes, but could not clear the saved review proposal."
            }
        }
    }
}

fun ChatViewModel.discardAgentDiff(fileId: String, removeDraftIfNew: Boolean = true) {
    _workspacePendingAgentDiffs.value = _workspacePendingAgentDiffs.value - fileId
    _workspacePendingAgentBaseHashes.value = _workspacePendingAgentBaseHashes.value - fileId
    if (removeDraftIfNew && fileId in _workspacePendingNewFileIds.value) {
        _workspacePendingNewFileIds.value = _workspacePendingNewFileIds.value - fileId
        val updated = _activeProjectFiles.value.filterNot { it.id == fileId }
        _activeProjectFiles.value = updated
        if (_activeWorkspaceFileId.value == fileId) {
            _activeWorkspaceFileId.value = updated.firstOrNull()?.id
        }
    }
    _activeProject.value?.let(::persistAgentProposals)
}

fun ChatViewModel.stopWorkspaceAgent() {
    synchronized(workspaceAgentPublicationLock) {
        workspaceAgentRunGeneration.incrementAndGet()
        activeAgentJob?.cancel()
        activeAgentJob = null
        _isWorkspaceAgentGenerating.value = false
    }
}

fun ChatViewModel.closeWorkspace() {
    stopWorkspaceAgent()
    stopSpeaking()
    viewModelScope.launch {
        modelOperationMutex.withLock {
            gemmaInference.cleanupMediaCache()
            if (_modelStatus.value !is com.birkneo.Renai.ai.ModelStatus.Ready) return@withLock
            gemmaInference.loadMutex.withLock {
                engineMutex.withLock {
                    if (_modelStatus.value is com.birkneo.Renai.ai.ModelStatus.Ready) {
                        gemmaInference.resetConversation()
                    }
                }
            }
        }
    }
}
