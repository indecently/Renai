package com.birkneo.Renai.ui.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppStartupPolicyTest {

    @Test
    fun bootProgressMonotonicallyIncreasesAcrossPhases() {
        assertTrue(AppStartupPolicy.SYSTEM_INIT_BASE_PROGRESS < AppStartupPolicy.SYSTEM_INIT_ASSETS_PROGRESS)
        assertTrue(AppStartupPolicy.SYSTEM_INIT_ASSETS_PROGRESS < AppStartupPolicy.SYSTEM_INIT_DONE_PROGRESS)
        assertTrue(AppStartupPolicy.SYSTEM_INIT_DONE_PROGRESS < AppStartupPolicy.UI_WARMUP_START_PROGRESS)
        assertTrue(AppStartupPolicy.UI_WARMUP_START_PROGRESS < AppStartupPolicy.UI_WARMUP_SETTLING_PROGRESS)
        assertTrue(AppStartupPolicy.UI_WARMUP_SETTLING_PROGRESS <= AppStartupPolicy.UI_WARMUP_DONE_PROGRESS)
        assertTrue(AppStartupPolicy.UI_WARMUP_DONE_PROGRESS <= AppStartupPolicy.MODEL_LOAD_START_PROGRESS)
        assertTrue(AppStartupPolicy.MODEL_LOAD_END_PROGRESS < AppStartupPolicy.STABILIZING_PROGRESS)
        assertTrue(AppStartupPolicy.STABILIZING_PROGRESS < 1.0f)
    }

    @Test
    fun mapModelProgressToBootProgressClampsAndScalesLinearly() {
        assertEquals(
            AppStartupPolicy.MODEL_LOAD_START_PROGRESS,
            AppStartupPolicy.mapModelProgressToBootProgress(-0.5f),
            0.0001f
        )
        assertEquals(
            AppStartupPolicy.MODEL_LOAD_START_PROGRESS,
            AppStartupPolicy.mapModelProgressToBootProgress(0f),
            0.0001f
        )
        val midpoint = (AppStartupPolicy.MODEL_LOAD_START_PROGRESS + AppStartupPolicy.MODEL_LOAD_END_PROGRESS) / 2f
        assertEquals(
            midpoint,
            AppStartupPolicy.mapModelProgressToBootProgress(0.5f),
            0.0001f
        )
        assertEquals(
            AppStartupPolicy.MODEL_LOAD_END_PROGRESS,
            AppStartupPolicy.mapModelProgressToBootProgress(1f),
            0.0001f
        )
        assertEquals(
            AppStartupPolicy.MODEL_LOAD_END_PROGRESS,
            AppStartupPolicy.mapModelProgressToBootProgress(1.5f),
            0.0001f
        )
    }

    @Test
    fun shouldAutoLoadModelAtBootRespectsAppLockAndExistingModel() {
        assertFalse(
            AppStartupPolicy.shouldAutoLoadModelAtBoot(
                lockEnabled = false,
                isUnlocked = false,
                isTransientUnlock = false,
                resolvedModelPath = null,
                alreadyLoadedPath = null
            )
        )
        assertFalse(
            AppStartupPolicy.shouldAutoLoadModelAtBoot(
                lockEnabled = true,
                isUnlocked = false,
                isTransientUnlock = false,
                resolvedModelPath = "/data/models/model.litertlm",
                alreadyLoadedPath = null
            )
        )
        assertTrue(
            AppStartupPolicy.shouldAutoLoadModelAtBoot(
                lockEnabled = true,
                isUnlocked = true,
                isTransientUnlock = false,
                resolvedModelPath = "/data/models/model.litertlm",
                alreadyLoadedPath = null
            )
        )
        assertTrue(
            AppStartupPolicy.shouldAutoLoadModelAtBoot(
                lockEnabled = true,
                isUnlocked = false,
                isTransientUnlock = true,
                resolvedModelPath = "/data/models/model.litertlm",
                alreadyLoadedPath = null
            )
        )
        assertFalse(
            AppStartupPolicy.shouldAutoLoadModelAtBoot(
                lockEnabled = false,
                isUnlocked = false,
                isTransientUnlock = false,
                resolvedModelPath = "/data/models/model.litertlm",
                alreadyLoadedPath = "/data/models/model.litertlm"
            )
        )
        assertTrue(
            AppStartupPolicy.shouldAutoLoadModelAtBoot(
                lockEnabled = false,
                isUnlocked = false,
                isTransientUnlock = false,
                resolvedModelPath = "/data/models/model_b.litertlm",
                alreadyLoadedPath = "/data/models/model_a.litertlm"
            )
        )
    }

    @Test
    fun isModelAlreadyLoadedHandlesEquivalentCanonicalPaths() {
        val tempDir = Files.createTempDirectory("startup_policy_test").toFile()
        try {
            val file = File(tempDir, "model.litertlm").apply { writeText("stub") }
            val nonCanonical = File(tempDir, "./model.litertlm").absolutePath
            assertTrue(AppStartupPolicy.isModelAlreadyLoaded(file.absolutePath, nonCanonical))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun appStartupStateIsBootActiveOnlyBeforeReady() {
        assertTrue(AppStartupState(phase = AppStartupPhase.INITIALIZING_SYSTEM).isBootActive)
        assertTrue(AppStartupState(phase = AppStartupPhase.WARMING_UI).isBootActive)
        assertTrue(AppStartupState(phase = AppStartupPhase.LOADING_MODEL).isBootActive)
        assertTrue(AppStartupState(phase = AppStartupPhase.STABILIZING).isBootActive)
        assertFalse(AppStartupState(phase = AppStartupPhase.READY, progress = 1f).isBootActive)
    }

    @Test
    fun modelLoadDetailFormatsPercentageAndFinalizingState() {
        assertEquals("Loading local model weights (42%)…", AppStartupPolicy.modelLoadDetail(0.42f))
        assertEquals("Finalizing model runtime and memory…", AppStartupPolicy.modelLoadDetail(1.0f))
    }
}
