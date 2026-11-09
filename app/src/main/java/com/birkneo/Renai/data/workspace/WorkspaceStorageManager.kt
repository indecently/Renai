package com.birkneo.Renai.data.workspace

import android.content.Context
import android.util.Log
import com.birkneo.Renai.ui.workspace.models.ProjectTemplate
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persists Workspace Projects and Files to disk under context.filesDir/workspaces/
 * using Mutex-serialized, atomic temp-file writes and explicit error reporting.
 */
class WorkspaceStorageManager(
    private val context: Context? = null,
    private val customRootDir: File? = null
) {
    private val storageMutex = Mutex()

    @Volatile
    var lastPersistenceError: String? = null
        private set

    private val workspacesDir: File
        get() {
            val base = customRootDir ?: File(requireNotNull(context).filesDir, "workspaces")
            if (!base.exists()) {
                base.mkdirs()
            }
            return base
        }

    private val projectsJsonFile: File
        get() = File(workspacesDir, "projects.json")

    private fun projectDirectory(projectId: String): File {
        require(SAFE_PROJECT_ID.matches(projectId)) { "Invalid workspace project id." }
        val root = workspacesDir.canonicalFile
        val projectDirectory = File(root, projectId).canonicalFile
        require(projectDirectory.parentFile == root) { "Workspace project path escapes its storage root." }
        return projectDirectory
    }

    companion object {
        private const val TAG = "WorkspaceStorageManager"
        private val SAFE_PROJECT_ID = Regex("[A-Za-z0-9_-]{1,128}")
        private val prettyJson = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
        }

        /**
         * Writes [content] atomically to [targetFile] by writing and fsyncing a sibling
         * `.tmp` file first, then atomically replacing [targetFile].
         */
        internal fun writeTextAtomically(targetFile: File, content: String): Result<Unit> {
            return try {
                val parent = targetFile.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    return Result.failure(
                        java.io.IOException("Failed to create parent directory: ${parent.absolutePath}")
                    )
                }
                val tempFile = File(parent ?: File("."), "${targetFile.name}.tmp.${System.nanoTime()}")
                try {
                    FileOutputStream(tempFile).use { fos ->
                        fos.write(content.toByteArray(Charsets.UTF_8))
                        fos.flush()
                        try {
                            fos.fd.sync()
                        } catch (_: Throwable) {}
                    }
                    try {
                        Files.move(
                            tempFile.toPath(),
                            targetFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE
                        )
                    } catch (_: Exception) {
                        Files.move(
                            tempFile.toPath(),
                            targetFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                    Result.success(Unit)
                } finally {
                    if (tempFile.exists()) {
                        tempFile.delete()
                    }
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun loadProjects(): List<WorkspaceProject> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            if (!projectsJsonFile.exists()) {
                val defaultProjects = listOf(
                    WorkspaceProject(
                        name = "Android Kotlin App",
                        description = "Modern Compose App",
                        template = ProjectTemplate.KOTLIN_ANDROID
                    ),
                    WorkspaceProject(
                        name = "Local Python Agent",
                        description = "Autonomous AI Agent Script",
                        template = ProjectTemplate.PYTHON_SCRIPT
                    )
                )
                saveProjectsUnlocked(defaultProjects)
                return@withLock defaultProjects
            }

            try {
                val text = projectsJsonFile.readText(Charsets.UTF_8)
                val array = prettyJson.parseToJsonElement(text).jsonArray
                val list = mutableListOf<WorkspaceProject>()
                for (element in array) {
                    val obj = element.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: continue
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: continue
                    val description = obj["description"]?.jsonPrimitive?.contentOrNull ?: ""
                    val templateName = obj["template"]?.jsonPrimitive?.contentOrNull ?: ProjectTemplate.KOTLIN_ANDROID.name
                    val template = runCatching { ProjectTemplate.valueOf(templateName) }
                        .getOrDefault(ProjectTemplate.KOTLIN_ANDROID)
                    val createdAt = obj["createdAt"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()
                    val updatedAt = obj["updatedAt"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()
                    list.add(
                        WorkspaceProject(
                            id = id,
                            name = name,
                            description = description,
                            template = template,
                            createdAt = createdAt,
                            updatedAt = updatedAt
                        )
                    )
                }
                if (list.isEmpty()) {
                    val defaultProjects = listOf(
                        WorkspaceProject(
                            name = "Android Kotlin App",
                            description = "Modern Compose App",
                            template = ProjectTemplate.KOTLIN_ANDROID
                        )
                    )
                    saveProjectsUnlocked(defaultProjects)
                    return@withLock defaultProjects
                }
                lastPersistenceError = null
                list
            } catch (e: Exception) {
                val msg = "Failed to load workspace projects: ${e.message ?: e.javaClass.simpleName}"
                lastPersistenceError = msg
                try {
                    Log.e(TAG, msg, e)
                } catch (_: Throwable) {}
                emptyList()
            }
        }
    }

    suspend fun saveProjects(projects: List<WorkspaceProject>): Result<Unit> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            saveProjectsUnlocked(projects)
        }
    }

    private fun saveProjectsUnlocked(projects: List<WorkspaceProject>): Result<Unit> {
        return try {
            val array = buildJsonArray {
                projects.forEach { proj ->
                    add(
                        buildJsonObject {
                            put("id", proj.id)
                            put("name", proj.name)
                            put("description", proj.description)
                            put("template", proj.template.name)
                            put("createdAt", proj.createdAt)
                            put("updatedAt", proj.updatedAt)
                        }
                    )
                }
            }
            val jsonString = prettyJson.encodeToString(kotlinx.serialization.json.JsonArray.serializer(), array)
            val writeResult = writeTextAtomically(projectsJsonFile, jsonString)
            writeResult.fold(
                onSuccess = {
                    lastPersistenceError = null
                    Result.success(Unit)
                },
                onFailure = { e ->
                    val msg = "Failed to save workspace projects: ${e.message ?: e.javaClass.simpleName}"
                    lastPersistenceError = msg
                    try {
                        Log.e(TAG, msg, e)
                    } catch (_: Throwable) {}
                    Result.failure(e)
                }
            )
        } catch (e: Exception) {
            val msg = "Failed to serialize workspace projects: ${e.message ?: e.javaClass.simpleName}"
            lastPersistenceError = msg
            try {
                Log.e(TAG, msg, e)
            } catch (_: Throwable) {}
            Result.failure(e)
        }
    }

    suspend fun deleteProject(projectId: String): Result<Unit> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            try {
                val projDir = projectDirectory(projectId)
                if (projDir.exists() && !projDir.deleteRecursively()) {
                    return@withLock Result.failure(
                        java.io.IOException("Failed to delete workspace project directory.")
                    )
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun loadFilesForProject(project: WorkspaceProject): List<WorkspaceFile> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            val projDir = try {
                projectDirectory(project.id).also { if (!it.exists()) it.mkdirs() }
            } catch (error: Exception) {
                lastPersistenceError = "Invalid workspace project path: ${error.message ?: error.javaClass.simpleName}"
                return@withLock emptyList()
            }
            val indexFile = File(projDir, "files.json")

            if (!indexFile.exists()) {
                val defaultFile = WorkspaceFile(
                    projectId = project.id,
                    path = project.template.defaultFileName,
                    content = project.template.defaultContent,
                    language = project.template.language
                )
                val defaultList = listOf(defaultFile)
                saveFilesForProjectUnlocked(project.id, defaultList)
                return@withLock defaultList
            }

            try {
                val text = indexFile.readText(Charsets.UTF_8)
                val array = prettyJson.parseToJsonElement(text).jsonArray
                val list = mutableListOf<WorkspaceFile>()
                for (element in array) {
                    val obj = element.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: continue
                    val projectId = obj["projectId"]?.jsonPrimitive?.contentOrNull ?: project.id
                    val path = obj["path"]?.jsonPrimitive?.contentOrNull ?: continue
                    val content = obj["content"]?.jsonPrimitive?.contentOrNull ?: ""
                    val language = obj["language"]?.jsonPrimitive?.contentOrNull ?: "kotlin"
                    list.add(
                        WorkspaceFile(
                            id = id,
                            projectId = projectId,
                            path = path,
                            content = content,
                            language = language
                        )
                    )
                }
                if (list.isEmpty()) {
                    val defaultFile = WorkspaceFile(
                        projectId = project.id,
                        path = project.template.defaultFileName,
                        content = project.template.defaultContent,
                        language = project.template.language
                    )
                    val defaultList = listOf(defaultFile)
                    saveFilesForProjectUnlocked(project.id, defaultList)
                    return@withLock defaultList
                }
                lastPersistenceError = null
                list
            } catch (e: Exception) {
                val msg = "Failed to load files for project '${project.name}': ${e.message ?: e.javaClass.simpleName}"
                lastPersistenceError = msg
                try {
                    Log.e(TAG, msg, e)
                } catch (_: Throwable) {}
                emptyList()
            }
        }
    }

    suspend fun loadAgentProposals(projectId: String): List<WorkspaceAgentProposal> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            val file = try {
                File(projectDirectory(projectId), "agent-proposals.json")
            } catch (error: Exception) {
                lastPersistenceError = "Invalid workspace project path: ${error.message ?: error.javaClass.simpleName}"
                return@withLock emptyList()
            }
            if (!file.exists()) return@withLock emptyList()
            try {
                val array = prettyJson.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonArray
                val proposals = array.mapNotNull { element ->
                    val obj = element.jsonObject
                    val path = obj["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                    WorkspaceAgentProposal(
                        path = path,
                        content = obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        isDelete = obj["isDelete"]?.jsonPrimitive?.booleanOrNull ?: false,
                        isNewFile = obj["isNewFile"]?.jsonPrimitive?.booleanOrNull ?: false,
                        baseContentHash = obj["baseContentHash"]?.jsonPrimitive?.contentOrNull
                    )
                }
                lastPersistenceError = null
                proposals
            } catch (error: Exception) {
                val message = "Failed to load pending agent proposals for project '$projectId': ${error.message ?: error.javaClass.simpleName}"
                lastPersistenceError = message
                try { Log.e(TAG, message, error) } catch (_: Throwable) {}
                emptyList()
            }
        }
    }

    suspend fun saveAgentProposals(
        projectId: String,
        proposals: List<WorkspaceAgentProposal>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            saveAgentProposalsUnlocked(projectId, proposals)
        }
    }

    private fun saveAgentProposalsUnlocked(
        projectId: String,
        proposals: List<WorkspaceAgentProposal>
    ): Result<Unit> {
        return try {
            val directory = projectDirectory(projectId)
            if (!directory.exists() && !directory.mkdirs()) {
                return Result.failure(java.io.IOException("Failed to create project directory."))
            }
            val array = buildJsonArray {
                proposals.forEach { proposal ->
                    add(buildJsonObject {
                        put("path", proposal.path)
                        put("content", proposal.content)
                        put("isDelete", proposal.isDelete)
                        put("isNewFile", proposal.isNewFile)
                        proposal.baseContentHash?.let { put("baseContentHash", it) }
                    })
                }
            }
            val json = prettyJson.encodeToString(kotlinx.serialization.json.JsonArray.serializer(), array)
            writeTextAtomically(File(directory, "agent-proposals.json"), json).fold(
                onSuccess = {
                    lastPersistenceError = null
                    Result.success(Unit)
                },
                onFailure = { error ->
                    val message = "Failed to save pending agent proposals for project '$projectId': ${error.message ?: error.javaClass.simpleName}"
                    lastPersistenceError = message
                    try { Log.e(TAG, message, error) } catch (_: Throwable) {}
                    Result.failure(error)
                }
            )
        } catch (error: Exception) {
            val message = "Failed to serialize pending agent proposals for project '$projectId': ${error.message ?: error.javaClass.simpleName}"
            lastPersistenceError = message
            try { Log.e(TAG, message, error) } catch (_: Throwable) {}
            Result.failure(error)
        }
    }

    /** Imports files, staged proposals, and the project index under one storage lock. */
    suspend fun importProject(
        archive: WorkspaceProjectArchive,
        existingProjects: List<WorkspaceProject>
    ): Result<WorkspaceProject> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            var createdDirectory: File? = null
            val result = runCatching {
                WorkspaceProjectArchiveCodec.validate(archive)
                val existingIds = existingProjects.mapTo(HashSet()) { it.id }
                var project = WorkspaceProject(
                    name = archive.name,
                    description = archive.description,
                    template = archive.template
                )
                while (project.id in existingIds || projectDirectory(project.id).exists()) {
                    project = project.copy(id = UUID.randomUUID().toString())
                }
                val directory = projectDirectory(project.id)
                check(!directory.exists()) { "A workspace project with the generated ID already exists." }
                createdDirectory = directory

                val importedFiles = archive.files.map { file ->
                    WorkspaceFile(
                        projectId = project.id,
                        path = file.path,
                        content = file.content,
                        language = file.language
                    )
                }
                val filesResult = saveFilesForProjectUnlocked(project.id, importedFiles)
                check(filesResult.isSuccess) {
                    filesResult.exceptionOrNull()?.message ?: "Failed to save imported workspace files."
                }
                val proposalResult = saveAgentProposalsUnlocked(project.id, archive.proposals)
                check(proposalResult.isSuccess) {
                    proposalResult.exceptionOrNull()?.message ?: "Failed to save imported review proposals."
                }
                val projectResult = saveProjectsUnlocked(existingProjects + project)
                check(projectResult.isSuccess) {
                    projectResult.exceptionOrNull()?.message ?: "Failed to add imported project to the workspace list."
                }
                project
            }
            result.fold(
                onSuccess = {
                    lastPersistenceError = null
                    Result.success(it)
                },
                onFailure = { error ->
                    val cleanupSucceeded = createdDirectory?.let { directory ->
                        !directory.exists() || directory.deleteRecursively()
                    } ?: true
                    val message = error.message ?: "Failed to import the workspace project."
                    lastPersistenceError = if (cleanupSucceeded) message else "$message Imported files could not be fully cleaned up."
                    Result.failure(IllegalStateException(lastPersistenceError, error))
                }
            )
        }
    }

    suspend fun saveFilesForProject(projectId: String, files: List<WorkspaceFile>): Result<Unit> = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            saveFilesForProjectUnlocked(projectId, files)
        }
    }

    private fun saveFilesForProjectUnlocked(projectId: String, files: List<WorkspaceFile>): Result<Unit> {
        return try {
            val projDir = projectDirectory(projectId).also { if (!it.exists()) it.mkdirs() }
            val indexFile = File(projDir, "files.json")
            val array = buildJsonArray {
                files.forEach { file ->
                    add(
                        buildJsonObject {
                            put("id", file.id)
                            put("projectId", file.projectId)
                            put("path", file.path)
                            put("content", file.content)
                            put("language", file.language)
                        }
                    )
                }
            }
            val jsonString = prettyJson.encodeToString(kotlinx.serialization.json.JsonArray.serializer(), array)
            val writeResult = writeTextAtomically(indexFile, jsonString)
            writeResult.fold(
                onSuccess = {
                    lastPersistenceError = null
                    Result.success(Unit)
                },
                onFailure = { e ->
                    val msg = "Failed to save files for project '$projectId': ${e.message ?: e.javaClass.simpleName}"
                    lastPersistenceError = msg
                    try {
                        Log.e(TAG, msg, e)
                    } catch (_: Throwable) {}
                    Result.failure(e)
                }
            )
        } catch (e: Exception) {
            val msg = "Failed to serialize files for project '$projectId': ${e.message ?: e.javaClass.simpleName}"
            lastPersistenceError = msg
            try {
                Log.e(TAG, msg, e)
            } catch (_: Throwable) {}
            Result.failure(e)
        }
    }
}
