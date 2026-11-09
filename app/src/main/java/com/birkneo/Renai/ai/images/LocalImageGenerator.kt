package com.birkneo.Renai.ai.images

import android.content.Context
import android.graphics.Bitmap
import com.birkneo.Renai.util.HuggingFaceClient
import com.birkneo.Renai.util.MediaPersistenceManager
import com.google.mediapipe.framework.image.BitmapExtractor
import com.google.mediapipe.tasks.vision.imagegenerator.ImageGenerator
import java.io.BufferedOutputStream
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class LocalImageGenerationState(
    val modelInstalled: Boolean = false,
    val isDownloading: Boolean = false,
    val isInstalling: Boolean = false,
    val downloadProgress: Float = 0f,
    val isGenerating: Boolean = false,
    val generationProgress: Float = 0f,
    val error: String? = null
)

/** Runs Stable Diffusion locally through MediaPipe ImageGenerator; the network is used only to fetch weights. */
class LocalImageGenerator(private val context: Context) {
    companion object {
        const val MODEL_REPOSITORY = "cuesetac/sd15-mediapipe"
        const val MODEL_ARCHIVE_NAME = "sd15-mediapipe.zip"
        const val MODEL_ARCHIVE_SIZE_BYTES = 2_067_658_596L
        const val MINIMUM_FREE_SPACE_BYTES = 6_500_000_000L
        const val DEFAULT_STEPS = 20

        private const val MODEL_DIRECTORY_NAME = "sd15_bins"
    }

    private val applicationContext = context.applicationContext
    private val client = HuggingFaceClient()
    private val rootDirectory = File(applicationContext.filesDir, "image-generation")
    private val modelDirectory = File(rootDirectory, MODEL_DIRECTORY_NAME)
    private val archiveFile = File(rootDirectory, MODEL_ARCHIVE_NAME)
    private val _state = MutableStateFlow(LocalImageGenerationState(modelInstalled = isMediaPipeImageModelDirectoryValid(modelDirectory)))
    val state: StateFlow<LocalImageGenerationState> = _state.asStateFlow()

    fun isModelInstalled(): Boolean = isMediaPipeImageModelDirectoryValid(modelDirectory)

    fun reportError(message: String) {
        _state.value = _state.value.copy(error = message)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    suspend fun installModel() {
        if (isModelInstalled()) {
            _state.value = LocalImageGenerationState(modelInstalled = true)
            return
        }
        withContext(Dispatchers.IO) {
            try {
                rootDirectory.mkdirs()
                val freeBytes = rootDirectory.usableSpace
                if (freeBytes < MINIMUM_FREE_SPACE_BYTES) {
                    throw IllegalStateException("Free at least 4.5 GB of storage before downloading this image model.")
                }

                _state.value = LocalImageGenerationState(isDownloading = true)
                val downloaded = client.downloadModel(MODEL_REPOSITORY, MODEL_ARCHIVE_NAME, archiveFile) { progress ->
                    _state.value = LocalImageGenerationState(isDownloading = true, downloadProgress = progress)
                }
                currentCoroutineContext().ensureActive()
                if (!downloaded || !archiveFile.isFile || archiveFile.length() < MODEL_ARCHIVE_SIZE_BYTES * 9 / 10) {
                    throw IllegalStateException("Image model download did not complete. Partial download data is kept so it can resume.")
                }

                _state.value = LocalImageGenerationState(modelInstalled = false, isInstalling = true)
                val stagingDirectory = File(rootDirectory, ".image-model-staging-${UUID.randomUUID()}")
                try {
                    extractArchiveSafely(archiveFile, stagingDirectory)
                    val extractedModel = File(stagingDirectory, MODEL_DIRECTORY_NAME)
                    require(isMediaPipeImageModelDirectoryValid(extractedModel)) {
                        "The downloaded archive does not contain a valid MediaPipe Stable Diffusion model."
                    }
                    promoteDirectory(extractedModel, modelDirectory)
                } finally {
                    stagingDirectory.deleteRecursively()
                }
                archiveFile.delete()
                File(archiveFile.parentFile, "${archiveFile.name}.etag").delete()
                _state.value = LocalImageGenerationState(modelInstalled = true)
            } catch (cancelled: CancellationException) {
                _state.value = LocalImageGenerationState(modelInstalled = isModelInstalled())
                throw cancelled
            } catch (error: Exception) {
                _state.value = LocalImageGenerationState(
                    modelInstalled = isModelInstalled(),
                    error = error.message ?: "Could not install the local image model."
                )
            }
        }
    }

    suspend fun generate(prompt: String): String = withContext(Dispatchers.Default) {
        require(prompt.isNotBlank()) { "Enter a description for the image." }
        check(isModelInstalled()) { "Download the local image model in Settings before generating." }
        _state.value = LocalImageGenerationState(modelInstalled = true, isGenerating = true)
        var generator: ImageGenerator? = null
        try {
            val options = ImageGenerator.ImageGeneratorOptions.builder()
                .setImageGeneratorModelDirectory(modelDirectory.absolutePath)
                .build()
            generator = ImageGenerator.createFromOptions(applicationContext, options)
            generator.setInputs(prompt.trim().take(2_000), DEFAULT_STEPS, UUID.randomUUID().hashCode())

            var result: com.google.mediapipe.tasks.vision.imagegenerator.ImageGeneratorResult? = null
            for (step in 1..DEFAULT_STEPS) {
                currentCoroutineContext().ensureActive()
                result = generator.execute(false)
                _state.value = LocalImageGenerationState(
                    modelInstalled = true,
                    isGenerating = true,
                    generationProgress = step.toFloat() / DEFAULT_STEPS
                )
            }
            val bitmap = BitmapExtractor.extract(requireNotNull(result).generatedImage())
            val output = try {
                persistBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
            _state.value = LocalImageGenerationState(modelInstalled = true)
            output
        } catch (cancelled: CancellationException) {
            _state.value = LocalImageGenerationState(modelInstalled = true)
            throw cancelled
        } catch (error: Exception) {
            _state.value = LocalImageGenerationState(
                modelInstalled = isModelInstalled(),
                error = error.message ?: "Local image generation failed."
            )
            throw error
        } finally {
            runCatching { generator?.close() }
        }
    }

    suspend fun removeModel() = withContext(Dispatchers.IO) {
        check(!_state.value.isGenerating && !_state.value.isDownloading && !_state.value.isInstalling) {
            "Wait for the current image task to finish before removing the model."
        }
        modelDirectory.deleteRecursively()
        archiveFile.delete()
        File(archiveFile.parentFile, "${archiveFile.name}.etag").delete()
        File(archiveFile.parentFile, "${archiveFile.name}.download").delete()
        _state.value = LocalImageGenerationState(modelInstalled = false)
    }

    private fun persistBitmap(bitmap: Bitmap): String {
        val bytes = java.io.ByteArrayOutputStream().use { buffer ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer)) { "Could not encode the generated image." }
            buffer.toByteArray()
        }
        val file = MediaPersistenceManager.copyStreamToManagedMedia(
            input = ByteArrayInputStream(bytes),
            mediaDirectory = File(applicationContext.filesDir, "media"),
            extension = "png"
        ) ?: error("Could not save the generated image to this device.")
        return file.absolutePath
    }

    private fun promoteDirectory(source: File, target: File) {
        val backup = File(rootDirectory, ".image-model-old-${UUID.randomUUID()}")
        if (target.exists() && !target.renameTo(backup)) {
            throw IllegalStateException("Could not replace the existing local image model.")
        }
        if (!source.renameTo(target)) {
            if (backup.exists()) backup.renameTo(target)
            throw IllegalStateException("Could not activate the downloaded local image model.")
        }
        backup.deleteRecursively()
    }

    private suspend fun extractArchiveSafely(archive: File, destination: File) =
        extractImageModelArchiveSafely(archive, destination)
}

internal suspend fun extractImageModelArchiveSafely(archive: File, destination: File) {
    val canonicalRoot = destination.canonicalFile
    var entryCount = 0
    var extractedBytes = 0L
    destination.mkdirs()
    ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val entry = zip.nextEntry ?: break
            entryCount++
            require(entryCount <= 20_000) { "Image model archive contains too many entries." }
            val outputFile = File(destination, entry.name).canonicalFile
            val rootPrefix = canonicalRoot.path + File.separator
            require(outputFile.path == canonicalRoot.path || outputFile.path.startsWith(rootPrefix)) {
                "Image model archive contains an unsafe file path."
            }
            if (entry.isDirectory) {
                outputFile.mkdirs()
            } else {
                outputFile.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(outputFile)).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = zip.read(buffer)
                        if (read < 0) break
                        extractedBytes += read
                        require(extractedBytes <= 5_000_000_000L) { "Image model archive expands beyond the supported size." }
                        output.write(buffer, 0, read)
                    }
                }
            }
            zip.closeEntry()
        }
    }
}

internal fun isMediaPipeImageModelDirectoryValid(directory: File): Boolean {
    if (!directory.isDirectory) return false
    val hasTokenizer = File(directory, "bpe_simple_vocab_16e6.txt").isFile
    val hasWeights = directory.walkTopDown().any { it.isFile && it.extension.equals("bin", ignoreCase = true) }
    return hasTokenizer && hasWeights
}
