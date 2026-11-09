package com.birkneo.Renai.data.workspace

import com.birkneo.Renai.ui.workspace.models.ProjectTemplate
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class ArchivedWorkspaceFile(
    val path: String,
    val content: String,
    val language: String
)

data class WorkspaceProjectArchive(
    val name: String,
    val description: String,
    val template: ProjectTemplate,
    val files: List<ArchivedWorkspaceFile>,
    val proposals: List<WorkspaceAgentProposal>
)

/** Versioned, bounded interchange format for moving a local Workspace project between installs. */
object WorkspaceProjectArchiveCodec {
    const val MAX_ARCHIVE_BYTES = 32 * 1024 * 1024
    private const val FORMAT_ID = "com.birkneo.renai.workspace"
    private const val CURRENT_VERSION = 1
    private const val MAX_FILES = 512
    private const val MAX_PROPOSALS = 512
    private const val MAX_PATH_LENGTH = 512
    private const val MAX_LANGUAGE_LENGTH = 40
    private const val MAX_NAME_LENGTH = 100
    private const val MAX_DESCRIPTION_LENGTH = 500
    private val json = Json { prettyPrint = false }

    fun encode(
        project: WorkspaceProject,
        files: List<WorkspaceFile>,
        proposals: List<WorkspaceAgentProposal>
    ): ByteArray {
        require(files.all { it.projectId == project.id }) { "Project contains files from another workspace." }
        val archive = WorkspaceProjectArchive(
            name = project.name,
            description = project.description,
            template = project.template,
            files = files.map { ArchivedWorkspaceFile(it.path, it.content, it.language) },
            proposals = proposals
        )
        validate(archive)

        val root = buildJsonObject {
            put("format", FORMAT_ID)
            put("version", CURRENT_VERSION)
            put("project", buildJsonObject {
                put("name", archive.name)
                put("description", archive.description)
                put("template", archive.template.name)
            })
            put("files", buildJsonArray {
                archive.files.forEach { file ->
                    add(buildJsonObject {
                        put("path", file.path)
                        put("content", file.content)
                        put("language", file.language)
                    })
                }
            })
            put("proposals", buildJsonArray {
                archive.proposals.forEach { proposal ->
                    add(buildJsonObject {
                        put("path", proposal.path)
                        put("content", proposal.content)
                        put("isDelete", proposal.isDelete)
                        put("isNewFile", proposal.isNewFile)
                        proposal.baseContentHash?.let { put("baseContentHash", it) }
                    })
                }
            })
        }
        val bytes = json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), root)
            .toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_ARCHIVE_BYTES) { "Workspace export exceeds the 32 MB archive limit." }
        return bytes
    }

    fun decode(input: InputStream): WorkspaceProjectArchive {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            require(total <= MAX_ARCHIVE_BYTES) { "Workspace archive exceeds the 32 MB limit." }
            output.write(buffer, 0, read)
        }
        return decode(output.toByteArray())
    }

    fun decode(bytes: ByteArray): WorkspaceProjectArchive {
        require(bytes.size <= MAX_ARCHIVE_BYTES) { "Workspace archive exceeds the 32 MB limit." }
        val text = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes))
            .toString()
        val root = json.parseToJsonElement(text).jsonObject
        require(root["format"]?.jsonPrimitive?.contentOrNull == FORMAT_ID) {
            "This file is not a RenAI Workspace archive."
        }
        val version = root["version"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        require(version == CURRENT_VERSION) { "This Workspace archive version is not supported." }

        val project = root["project"]?.jsonObject ?: error("Workspace archive is missing project details.")
        val templateName = project["template"]?.jsonPrimitive?.contentOrNull
            ?: error("Workspace archive is missing its project template.")
        val template = runCatching { ProjectTemplate.valueOf(templateName) }
            .getOrElse { error("Workspace archive contains an unknown project template.") }
        val files = root["files"]?.jsonArray?.map { element ->
            val file = element.jsonObject
            ArchivedWorkspaceFile(
                path = file["path"]?.jsonPrimitive?.contentOrNull ?: error("Workspace archive contains a file without a path."),
                content = file["content"]?.jsonPrimitive?.contentOrNull ?: "",
                language = file["language"]?.jsonPrimitive?.contentOrNull ?: error("Workspace archive contains a file without a language.")
            )
        } ?: error("Workspace archive is missing its file list.")
        val proposals = root["proposals"]?.jsonArray?.map { element ->
            val proposal = element.jsonObject
            WorkspaceAgentProposal(
                path = proposal["path"]?.jsonPrimitive?.contentOrNull ?: error("Workspace archive contains a proposal without a path."),
                content = proposal["content"]?.jsonPrimitive?.contentOrNull ?: "",
                isDelete = proposal.booleanValueOrDefault("isDelete"),
                isNewFile = proposal.booleanValueOrDefault("isNewFile"),
                baseContentHash = proposal["baseContentHash"]?.jsonPrimitive?.contentOrNull
            )
        } ?: emptyList()
        val archive = WorkspaceProjectArchive(
            name = project["name"]?.jsonPrimitive?.contentOrNull ?: error("Workspace archive is missing its project name."),
            description = project["description"]?.jsonPrimitive?.contentOrNull ?: "",
            template = template,
            files = files,
            proposals = proposals
        )
        validate(archive)
        return archive
    }

    internal fun validate(archive: WorkspaceProjectArchive) {
        require(archive.name.isNotBlank() && archive.name.length <= MAX_NAME_LENGTH && !archive.name.hasControlCharacters()) {
            "Workspace project name must be 1–100 printable characters."
        }
        require(archive.description.length <= MAX_DESCRIPTION_LENGTH && !archive.description.hasControlCharacters()) {
            "Workspace project description is too long or contains control characters."
        }
        require(archive.files.size <= MAX_FILES) { "Workspace archive contains too many files." }
        require(archive.proposals.size <= MAX_PROPOSALS) { "Workspace archive contains too many pending proposals." }

        val filePaths = HashSet<String>()
        var contentBytes = 0L
        archive.files.forEach { file ->
            validateRelativePath(file.path)
            require(filePaths.add(file.path.lowercase(Locale.ROOT))) { "Workspace archive contains duplicate file paths." }
            require(file.language.isNotBlank() && file.language.length <= MAX_LANGUAGE_LENGTH && !file.language.hasControlCharacters()) {
                "Workspace archive contains an invalid file language."
            }
            contentBytes += utf8ByteLength(file.content, MAX_ARCHIVE_BYTES - contentBytes)
        }
        val proposalPaths = HashSet<String>()
        archive.proposals.forEach { proposal ->
            validateRelativePath(proposal.path)
            require(proposalPaths.add(proposal.path.lowercase(Locale.ROOT))) { "Workspace archive contains duplicate proposal paths." }
            require(!proposal.isDelete || proposal.content.isEmpty()) { "A delete proposal cannot contain replacement text." }
            require(proposal.baseContentHash == null ||
                (proposal.baseContentHash.length <= 128 && !proposal.baseContentHash.hasControlCharacters())) {
                "Workspace archive contains an invalid proposal baseline hash."
            }
            contentBytes += utf8ByteLength(proposal.content, MAX_ARCHIVE_BYTES - contentBytes)
        }
        require(contentBytes <= MAX_ARCHIVE_BYTES) { "Workspace archive content exceeds the 32 MB limit." }
    }

    private fun validateRelativePath(path: String) {
        require(path.isNotBlank() && path.length <= MAX_PATH_LENGTH && !path.hasControlCharacters()) {
            "Workspace archive contains an invalid file path."
        }
        require(!path.startsWith('/') && !path.startsWith('\\') && '\\' !in path && ':' !in path) {
            "Workspace archive file paths must be relative."
        }
        require(path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }) {
            "Workspace archive contains a path traversal segment."
        }
    }

    private fun utf8ByteLength(value: String, remainingLimit: Long): Long {
        var byteCount = 0L
        var index = 0
        while (index < value.length) {
            val current = value[index]
            byteCount += when {
                current.code <= 0x7f -> 1
                current.code <= 0x7ff -> 2
                current.isHighSurrogate() -> {
                    require(index + 1 < value.length && value[index + 1].isLowSurrogate()) {
                        "Workspace archive contains malformed Unicode text."
                    }
                    index++
                    4
                }
                current.isLowSurrogate() -> error("Workspace archive contains malformed Unicode text.")
                else -> 3
            }
            require(byteCount <= remainingLimit) { "Workspace archive content exceeds the 32 MB limit." }
            index++
        }
        return byteCount
    }

    private fun String.hasControlCharacters(): Boolean = any { it.code < 0x20 || it.code == 0x7f }

    private fun kotlinx.serialization.json.JsonObject.booleanValueOrDefault(key: String): Boolean {
        val value = this[key] ?: return false
        return value.jsonPrimitive.booleanOrNull
            ?: error("Workspace archive contains an invalid '$key' flag.")
    }
}
