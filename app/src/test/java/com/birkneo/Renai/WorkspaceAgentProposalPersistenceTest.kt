package com.birkneo.Renai

import com.birkneo.Renai.data.workspace.WorkspaceAgentProposal
import com.birkneo.Renai.data.workspace.WorkspaceStorageManager
import com.birkneo.Renai.ui.chat.AGENT_PROPOSED_DELETE_SENTINEL
import com.birkneo.Renai.ui.chat.restoreWorkspaceAgentProposals
import com.birkneo.Renai.ui.chat.workspaceContentHash
import com.birkneo.Renai.ui.chat.workspaceProposalBaselineMatches
import com.birkneo.Renai.ui.chat.updateWorkspaceFileSnapshot
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class WorkspaceAgentProposalPersistenceTest {

    @Test
    fun editorSnapshotUpdatesOnlyTheMatchingProjectFile() {
        val source = listOf(
            WorkspaceFile(id = "source-file", projectId = "source", path = "Main.kt", content = "old", language = "kotlin"),
            WorkspaceFile(id = "other-file", projectId = "other", path = "Main.kt", content = "other", language = "kotlin")
        )

        val updated = updateWorkspaceFileSnapshot("source", source, "source-file", "new")

        assertEquals("new", updated?.first()?.content)
        assertEquals("other", updated?.last()?.content)
        assertNull(updateWorkspaceFileSnapshot("other", source, "source-file", "wrong project"))
    }

    @Test
    fun proposalsSurviveReloadAndCanBeClearedAfterReview() = runBlocking {
        val root = Files.createTempDirectory("renai-agent-proposals-").toFile()
        try {
            val storage = WorkspaceStorageManager(context = null, customRootDir = root)
            val proposals = listOf(
                WorkspaceAgentProposal(
                    path = "src/Main.kt",
                    content = "fun main() = println(\"ready\")",
                    isNewFile = false,
                    baseContentHash = "sha256:original"
                ),
                WorkspaceAgentProposal(
                    path = "src/New.kt",
                    content = "class NewType",
                    isNewFile = true
                ),
                WorkspaceAgentProposal(
                    path = "README.md",
                    isDelete = true
                )
            )

            assertTrue(storage.saveAgentProposals("project", proposals).isSuccess)
            assertEquals(proposals, storage.loadAgentProposals("project"))
            assertTrue(storage.saveAgentProposals("project", emptyList()).isSuccess)
            assertTrue(storage.loadAgentProposals("project").isEmpty())
            assertTrue(File(root, "project/agent-proposals.json").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun corruptProposalFileReportsPersistenceError() = runBlocking {
        val root = Files.createTempDirectory("renai-agent-proposals-corrupt-").toFile()
        try {
            val projectDirectory = File(root, "project").apply { mkdirs() }
            File(projectDirectory, "agent-proposals.json").writeText("{not valid json")
            val storage = WorkspaceStorageManager(context = null, customRootDir = root)

            assertTrue(storage.loadAgentProposals("project").isEmpty())
            assertTrue(storage.lastPersistenceError?.contains("pending agent proposals") == true)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun projectTraversalIdsCannotReadWriteOrDeleteOutsideWorkspaceRoot() = runBlocking {
        val root = Files.createTempDirectory("renai-workspace-boundary-").toFile()
        val outside = File(root.parentFile, "${root.name}-outside-${UUID.randomUUID()}").apply { mkdirs() }
        val sentinel = File(outside, "keep.txt").apply { writeText("preserve") }
        try {
            val storage = WorkspaceStorageManager(context = null, customRootDir = root)
            val traversalId = "../${outside.name}"
            val invalidProject = WorkspaceProject(
                id = traversalId,
                name = "Invalid",
                description = ""
            )

            assertTrue(storage.deleteProject(traversalId).isFailure)
            assertTrue(storage.saveAgentProposals(traversalId, emptyList()).isFailure)
            assertTrue(storage.saveFilesForProject(traversalId, emptyList()).isFailure)
            assertTrue(storage.loadAgentProposals(traversalId).isEmpty())
            assertTrue(storage.loadFilesForProject(invalidProject).isEmpty())
            assertTrue(sentinel.exists())
            assertEquals("preserve", sentinel.readText())
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun deleteProjectRemovesItsContainedWorkspaceDirectory() = runBlocking {
        val root = Files.createTempDirectory("renai-workspace-delete-").toFile()
        val projectDirectory = File(root, "project-1/src").apply { mkdirs() }
        File(projectDirectory, "Main.kt").writeText("fun main() = Unit")
        try {
            val storage = WorkspaceStorageManager(context = null, customRootDir = root)

            assertTrue(storage.deleteProject("project-1").isSuccess)
            assertFalse(File(root, "project-1").exists())
            assertTrue(root.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun restoresReviewStateAndDropsProposalsAlreadyAppliedOrStale() {
        val baseFile = WorkspaceFile(
            id = "base-id",
            projectId = "project",
            path = "src/Main.kt",
            content = "old content",
            language = "kotlin"
        )
        val acceptedFile = WorkspaceFile(
            id = "accepted-id",
            projectId = "project",
            path = "src/Accepted.kt",
            content = "already applied",
            language = "kotlin"
        )
        val deleteFile = WorkspaceFile(
            id = "delete-id",
            projectId = "project",
            path = "src/Deleted.kt",
            content = "to be removed",
            language = "kotlin"
        )

        val restored = restoreWorkspaceAgentProposals(
            projectId = "project",
            persistedFiles = listOf(baseFile, acceptedFile, deleteFile),
            proposals = listOf(
                WorkspaceAgentProposal(
                    "src/Main.kt",
                    "new content",
                    baseContentHash = workspaceContentHash("old content")
                ),
                WorkspaceAgentProposal("src/New.kt", "new file content", isNewFile = true),
                WorkspaceAgentProposal("src/Deleted.kt", isDelete = true),
                WorkspaceAgentProposal("src/AlreadyDeleted.kt", isDelete = true),
                WorkspaceAgentProposal("src/Accepted.kt", "already applied")
            )
        )

        assertEquals("new content", restored.pendingDiffs["base-id"])
        assertEquals(
            workspaceContentHash("old content"),
            restored.pendingBaseContentHashes["base-id"]
        )
        val draftId = restored.pendingNewFileIds.single()
        val draft = restored.files.single { it.id == draftId }
        assertEquals("src/New.kt", draft.path)
        assertEquals("new file content", restored.pendingDiffs[draftId])
        assertEquals(AGENT_PROPOSED_DELETE_SENTINEL, restored.pendingDiffs.values.single { it == AGENT_PROPOSED_DELETE_SENTINEL })
        assertEquals(setOf("base-id", draftId, "delete-id"), restored.pendingDiffs.keys.toSet())
    }

    @Test
    fun proposalBaselineRejectsChangesMadeAfterStaging() {
        val baselineHash = workspaceContentHash("before review")

        assertTrue(workspaceProposalBaselineMatches(baselineHash, "before review"))
        assertFalse(workspaceProposalBaselineMatches(baselineHash, "user edit during review"))
        assertTrue(
            "Legacy proposals without a fingerprint remain reviewable",
            workspaceProposalBaselineMatches(null, "legacy")
        )
    }
}
