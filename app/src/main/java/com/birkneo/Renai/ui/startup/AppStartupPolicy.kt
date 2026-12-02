package com.birkneo.Renai.ui.startup

import java.io.File

/**
 * Identifies which root UI surface has finished composing and rendering initial frames
 * beneath the boot loading screen.
 */
enum class StartupUiTarget {
    LOCK_SCREEN,
    MAIN_APP
}

/**
 * Ordered cold-boot startup phases for Renai's application-wide loading flow.
 *
 * System services, storage, visual assets, and the underlying Compose UI are initialized
 * and settled *before* heavy native/GPU model loading begins, keeping the post-load UI
 * responsive and jank-free.
 */
enum class AppStartupPhase(
    val defaultTitle: String,
    val defaultDetail: String
) {
    INITIALIZING_SYSTEM(
        defaultTitle = "Initializing System",
        defaultDetail = "Preparing local storage, preferences, and runtime assets…"
    ),
    WARMING_UI(
        defaultTitle = "Preparing Interface",
        defaultDetail = "Settling layout, theme, and visual frames before model load…"
    ),
    LOADING_MODEL(
        defaultTitle = "Loading AI Model",
        defaultDetail = "Starting local inference engine…"
    ),
    STABILIZING(
        defaultTitle = "Finalizing Setup",
        defaultDetail = "Stabilizing interface after initialization…"
    ),
    READY(
        defaultTitle = "Ready",
        defaultDetail = "All systems ready."
    )
}

/**
 * Immutable snapshot driving [com.birkneo.Renai.ui.components.AppBootLoadingScreen].
 */
data class AppStartupState(
    val phase: AppStartupPhase = AppStartupPhase.INITIALIZING_SYSTEM,
    val progress: Float = AppStartupPolicy.SYSTEM_INIT_BASE_PROGRESS,
    val statusTitle: String = phase.defaultTitle,
    val statusDetail: String = phase.defaultDetail,
    val modelProgress: Float? = null,
    val hasModelToPreload: Boolean = false
) {
    val isBootActive: Boolean
        get() = phase != AppStartupPhase.READY
}

/**
 * Pure policy & timing constants governing cold-boot initialization and UI settle windows.
 */
object AppStartupPolicy {
    const val SYSTEM_INIT_BASE_PROGRESS = 0.08f
    const val SYSTEM_INIT_ASSETS_PROGRESS = 0.20f
    const val SYSTEM_INIT_DONE_PROGRESS = 0.30f

    const val UI_WARMUP_START_PROGRESS = 0.34f
    const val UI_WARMUP_SETTLING_PROGRESS = 0.40f
    const val UI_WARMUP_DONE_PROGRESS = 0.45f

    const val MODEL_LOAD_START_PROGRESS = 0.45f
    const val MODEL_LOAD_END_PROGRESS = 0.94f
    const val STABILIZING_PROGRESS = 0.98f

    /**
     * Deliberate settle window after the underlying UI renders its initial frames,
     * allowing Compose layout, DataStore/Room collectors, and RenderThread shaders
     * to settle before heavy native model allocation starts.
     */
    const val UI_SETTLE_WINDOW_MS = 550L

    /**
     * Settle window after unlocking from [com.birkneo.Renai.ui.components.LockScreen]
     * so the lock-to-app morph and home screen finish laying out before model load.
     */
    const val POST_UNLOCK_UI_SETTLE_WINDOW_MS = 500L

    /**
     * Brief settle beat after model load finishes so GC and RenderThread recover
     * before the boot loading screen fades out.
     */
    const val POST_MODEL_SETTLE_WINDOW_MS = 220L

    /**
     * Safety timeout when awaiting Compose frame callbacks so headless/test environments never hang.
     */
    const val UI_RENDER_WAIT_TIMEOUT_MS = 1_500L
    const val POST_MODEL_FRAME_WAIT_TIMEOUT_MS = 600L

    fun mapModelProgressToBootProgress(modelProgress: Float): Float {
        val clamped = modelProgress.coerceIn(0f, 1f)
        return MODEL_LOAD_START_PROGRESS + (MODEL_LOAD_END_PROGRESS - MODEL_LOAD_START_PROGRESS) * clamped
    }

    fun modelLoadDetail(modelProgress: Float): String {
        val clamped = modelProgress.coerceIn(0f, 1f)
        val pct = (clamped * 100f).toInt()
        return if (clamped >= 1.0f) {
            "Finalizing model runtime and memory…"
        } else {
            "Loading local model weights ($pct%)…"
        }
    }

    fun isModelAlreadyLoaded(
        resolvedModelPath: String?,
        alreadyLoadedPath: String?
    ): Boolean {
        if (resolvedModelPath.isNullOrBlank() || alreadyLoadedPath.isNullOrBlank()) return false
        if (resolvedModelPath == alreadyLoadedPath) return true
        val resolvedCanonical = runCatching { File(resolvedModelPath).canonicalPath }.getOrNull()
        val loadedCanonical = runCatching { File(alreadyLoadedPath).canonicalPath }.getOrNull()
        return resolvedCanonical != null && resolvedCanonical == loadedCanonical
    }

    fun shouldAutoLoadModelAtBoot(
        lockEnabled: Boolean,
        isUnlocked: Boolean,
        isTransientUnlock: Boolean,
        resolvedModelPath: String?,
        alreadyLoadedPath: String?
    ): Boolean {
        if (resolvedModelPath.isNullOrBlank()) return false
        if (lockEnabled && !isUnlocked && !isTransientUnlock) return false
        return !isModelAlreadyLoaded(resolvedModelPath, alreadyLoadedPath)
    }
}
