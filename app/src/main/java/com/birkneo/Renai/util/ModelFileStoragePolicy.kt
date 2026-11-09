package com.birkneo.Renai.util

import java.io.File
import java.nio.file.Files

internal object ModelFileStoragePolicy {
    fun containedModelFiles(modelsDirectory: File, candidates: Iterable<File>): List<File> {
        val canonicalDirectory = runCatching { modelsDirectory.canonicalFile }.getOrNull() ?: return emptyList()
        return candidates.mapNotNull { candidate ->
            if (runCatching { Files.isSymbolicLink(candidate.toPath()) }.getOrDefault(true)) {
                return@mapNotNull null
            }
            runCatching { candidate.canonicalFile }.getOrNull()
        }
            .distinct()
            .filter { file -> file.isFile && file.parentFile == canonicalDirectory }
    }

    fun belongsToHuggingFaceRepository(fileName: String, sanitizedRepositoryId: String): Boolean =
        fileName == "$sanitizedRepositoryId.litertlm" ||
            fileName == "$sanitizedRepositoryId.gguf" ||
            fileName.startsWith("${sanitizedRepositoryId}__")
}
