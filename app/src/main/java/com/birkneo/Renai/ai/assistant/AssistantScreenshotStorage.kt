package com.birkneo.Renai.ai.assistant

import java.io.File

/** Cleanup helper for screenshot files written by pre-managed-media app versions. */
internal object AssistantScreenshotStorage {
    private val legacyScreenshotName = Regex("assistant_screen_[0-9]+\\.jpg")

    fun cleanupUnreferencedLegacyScreenshots(mediaDirectory: File, referencedPaths: Set<String>): Int {
        val root = runCatching { mediaDirectory.canonicalFile }.getOrNull() ?: return 0
        if (!root.isDirectory) return 0
        val referencedCanonicalPaths = referencedPaths.mapNotNullTo(mutableSetOf()) { path ->
            runCatching { File(path).canonicalPath }.getOrNull()
        }
        return root.listFiles().orEmpty()
            .filter { file ->
                file.isFile &&
                    file.parentFile == root &&
                    legacyScreenshotName.matches(file.name) &&
                    runCatching { file.canonicalPath !in referencedCanonicalPaths }.getOrDefault(false)
            }
            .count(File::delete)
    }
}
