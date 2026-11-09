package com.birkneo.Renai.util

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Test

class ModelFileStoragePolicyTest {
    @Test
    fun containedModelFilesRejectPathsOutsideTheModelDirectoryAndDeduplicate() {
        val tempRoot = Files.createTempDirectory("renai-model-files-").toFile()
        try {
            val models = File(tempRoot, "models").apply { mkdirs() }
            val safe = File(models, "owner_repo.gguf").apply { writeText("model") }
            val outside = File(tempRoot, "outside.gguf").apply { writeText("keep") }
            val traversal = File(models, "../outside.gguf")
            val missing = File(models, "missing.gguf")

            val result = ModelFileStoragePolicy.containedModelFiles(
                models,
                listOf(safe, safe, outside, traversal, missing)
            )

            assertEquals(listOf(safe.canonicalFile), result)
            assertTrue(outside.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun repositorySelectionIncludesOnlyItsModelAndShards() {
        assertTrue(ModelFileStoragePolicy.belongsToHuggingFaceRepository("owner_repo.litertlm", "owner_repo"))
        assertTrue(ModelFileStoragePolicy.belongsToHuggingFaceRepository("owner_repo__model-00002.gguf", "owner_repo"))
        assertFalse(ModelFileStoragePolicy.belongsToHuggingFaceRepository("owner_repo-v2.gguf", "owner_repo"))
        assertFalse(ModelFileStoragePolicy.belongsToHuggingFaceRepository("other_repo.gguf", "owner_repo"))
    }

    @Test
    fun containedModelFilesRejectSymlinksToOtherModelFiles() {
        val tempRoot = Files.createTempDirectory("renai-model-symlinks-").toFile()
        try {
            val models = File(tempRoot, "models").apply { mkdirs() }
            val actualModel = File(models, "other_repo.gguf").apply { writeText("keep") }
            val selectedAlias = File(models, "selected_repo.gguf")
            try {
                Files.createSymbolicLink(selectedAlias.toPath(), actualModel.toPath())
            } catch (error: Exception) {
                assumeNoException("Symbolic links are unavailable in this environment", error)
            }

            val targets = ModelFileStoragePolicy.containedModelFiles(models, listOf(selectedAlias))

            assertTrue(targets.isEmpty())
            assertTrue(actualModel.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
