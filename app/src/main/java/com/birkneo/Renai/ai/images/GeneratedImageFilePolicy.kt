package com.birkneo.Renai.ai.images

import java.io.File

private val GENERATED_PNG_NAME = Regex("[0-9a-fA-F-]{36}\\.png")

internal fun resolveManagedGeneratedImageFile(generatedDirectory: File, imagePath: String): File {
    val root = generatedDirectory.canonicalFile
    val image = File(imagePath).canonicalFile
    require(
        image.isFile && image.length() > 0L &&
            image.parentFile == root &&
            GENERATED_PNG_NAME.matches(image.name)
    ) { "This generated image is no longer available." }
    return image
}
