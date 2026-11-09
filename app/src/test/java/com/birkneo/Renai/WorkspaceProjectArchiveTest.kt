package com.birkneo.Renai

import com.birkneo.Renai.data.workspace.ArchivedWorkspaceFile
import com.birkneo.Renai.data.workspace.WorkspaceAgentProposal
import com.birkneo.Renai.data.workspace.WorkspaceProjectArchive
import com.birkneo.Renai.data.workspace.WorkspaceProjectArchiveCodec
import com.birkneo.Renai.data.workspace.WorkspaceStorageManager
import com.birkneo.Renai.ui.workspace.models.ProjectTemplate
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceProjectArchiveTest {
    @Test
    fun codecRoundTripsProjectFilesAndReviewProposals() {
        val project = WorkspaceProject(
            id = "source-project",
            name = "Local agent",
            description = "A portable project",
            template = ProjectTemplate.PYTHON_SCRIPT
        )
        val files = listOf(
            WorkspaceFile(
                id = "source-file",
                projectId = project.id,
                path = "src/agent.py",
                content = "print('local')\n",
                language = "python"
            )
        )
        val proposals = listOf(
            WorkspaceAgentProposal(
                path = "src/agent.py",
                content = "print('review me')\n",
                baseContentHash = "a".repeat(64)
            ),
            WorkspaceAgentProposal(path = "README.md", content = "# Draft", isNewFile = true),
            WorkspaceAgentProposal(path = "old.txt", isDelete = true)
        )

        val bytes = WorkspaceProjectArchiveCodec.encode(project, files, proposals)
        val decoded = WorkspaceProjectArchiveCodec.decode(ByteArrayInputStream(bytes))

        assertEquals(project.name, decoded.name)
        assertEquals(project.description, decoded.description)
        assertEquals(project.template, decoded.template)
        assertEquals(listOf(ArchivedWorkspaceFile("src/agent.py", "print('local')\n", "python")), decoded.files)
        assertEquals(proposals, decoded.proposals)
    }

    @Test
    fun codecRejectsTraversalPathsAndCaseInsensitiveDuplicates() {
        val traversal = archive(files = listOf(ArchivedWorkspaceFile("../secret.txt", "x", "text")))
        val validBytes = WorkspaceProjectArchiveCodec.encode(
            WorkspaceProject(name = traversal.name, description = traversal.description, template = traversal.template),
            emptyList(),
            emptyList()
        )
        val traversalJson = String(validBytes, StandardCharsets.UTF_8)
            .replace("\"files\":[]", "\"files\":[{\"path\":\"../secret.txt\",\"content\":\"x\",\"language\":\"text\"}]")

        assertTrue(runCatching {
            WorkspaceProjectArchiveCodec.decode(traversalJson.toByteArray(StandardCharsets.UTF_8))
        }.isFailure)
        assertTrue(runCatching {
            val duplicateProject = WorkspaceProject(
                id = "duplicate",
                name = "Duplicate",
                description = "",
                template = ProjectTemplate.CUSTOM
            )
            WorkspaceProjectArchiveCodec.encode(
                duplicateProject,
                listOf(
                    WorkspaceFile(projectId = "duplicate", path = "src/Main.kt", content = "", language = "kotlin"),
                    WorkspaceFile(projectId = "duplicate", path = "src/main.kt", content = "", language = "kotlin")
                ),
                emptyList()
            )
        }.isFailure)
    }

    @Test
    fun storageImportRekeysProjectAndFilesAndRestoresPendingProposals() = runBlocking {
        val root = Files.createTempDirectory("renai-workspace-archive-").toFile()
        try {
            val storage = WorkspaceStorageManager(context = null, customRootDir = root)
            val existing = WorkspaceProject(name = "Existing", description = "Keep this project")
            assertTrue(storage.saveProjects(listOf(existing)).isSuccess)
            val archive = archive(
                files = listOf(ArchivedWorkspaceFile("src/Main.kt", "fun main() = Unit", "kotlin")),
                proposals = listOf(
                    WorkspaceAgentProposal(
                        path = "src/Main.kt",
                        content = "fun main() = println(\"staged\")",
                        baseContentHash = "sha256:legacy"
                    ),
                    WorkspaceAgentProposal(path = "src/New.kt", content = "class Draft", isNewFile = true)
                )
            )

            val imported = storage.importProject(archive, listOf(existing)).getOrThrow()
            val loadedProjects = storage.loadProjects()
            val importedFiles = storage.loadFilesForProject(imported)
            val importedProposals = storage.loadAgentProposals(imported.id)

            assertEquals(listOf(existing, imported), loadedProjects)
            assertNotEquals("source-project", imported.id)
            assertEquals(imported.id, importedFiles.single().projectId)
            assertNotEquals("source-file", importedFiles.single().id)
            assertEquals(archive.files.single().path, importedFiles.single().path)
            assertEquals(archive.proposals, importedProposals)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun storageImportRejectsUnsafeArchiveWithoutChangingProjectIndex() = runBlocking {
        val root = Files.createTempDirectory("renai-workspace-archive-reject-").toFile()
        try {
            val storage = WorkspaceStorageManager(context = null, customRootDir = root)
            val existing = WorkspaceProject(name = "Existing", description = "Keep this project")
            assertTrue(storage.saveProjects(listOf(existing)).isSuccess)
            val unsafeArchive = archive(
                files = listOf(ArchivedWorkspaceFile("../../outside.txt", "not written", "text"))
            )

            assertTrue(storage.importProject(unsafeArchive, listOf(existing)).isFailure)
            assertEquals(listOf(existing), storage.loadProjects())
            assertTrue(root.listFiles().orEmpty().none { it.isDirectory })
        } finally {
            root.deleteRecursively()
        }
    }

    private fun archive(
        files: List<ArchivedWorkspaceFile> = emptyList(),
        proposals: List<WorkspaceAgentProposal> = emptyList()
    ) = WorkspaceProjectArchive(
        name = "Archive project",
        description = "Portable",
        template = ProjectTemplate.CUSTOM,
        files = files,
        proposals = proposals
    )
}
