package com.birkneo.Renai.ai.images

import android.content.Context
import android.graphics.Bitmap
import com.birkneo.Renai.util.HuggingFaceClient
import com.google.mediapipe.framework.image.BitmapExtractor
import com.google.mediapipe.tasks.vision.imagegenerator.CompatibleImageGeneratorOptions
import com.google.mediapipe.tasks.vision.imagegenerator.ImageGenerator
import java.io.BufferedOutputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LocalImageGenerationState(
    val modelInstalled: Boolean = false,
    val isDownloading: Boolean = false,
    val isInstalling: Boolean = false,
    val downloadProgress: Float = 0f,
    val isGenerating: Boolean = false,
    val generationProgress: Float = 0f,
    val generatedImages: List<GeneratedImageRecord> = emptyList(),
    val error: String? = null
)

data class GeneratedImageRecord(
    val imagePath: String,
    val prompt: String,
    val createdAt: Long,
    val seed: Int? = null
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
        private const val MAX_GENERATED_IMAGES = 24
        private val GENERATED_FILE_NAME = Regex("[0-9a-fA-F-]{36}\\.png")
    }

    private val applicationContext = context.applicationContext
    private val client = HuggingFaceClient()
    private val rootDirectory = File(applicationContext.filesDir, "image-generation")
    private val modelDirectory = File(rootDirectory, MODEL_DIRECTORY_NAME)
    private val archiveFile = File(rootDirectory, MODEL_ARCHIVE_NAME)
    private val generatedDirectory = File(rootDirectory, "generated")
    private val generatedHistoryFile = File(rootDirectory, "generated-images.json")
    private val modelOperationMutex = Mutex()
    private val generationMutex = Mutex()
    private val historyMutex = Mutex()
    private val _state = MutableStateFlow(
        LocalImageGenerationState(
            modelInstalled = isMediaPipeImageModelDirectoryValid(modelDirectory),
            generatedImages = readGeneratedImages()
        )
    )
    val state: StateFlow<LocalImageGenerationState> = _state.asStateFlow()

    fun isModelInstalled(): Boolean = isMediaPipeImageModelDirectoryValid(modelDirectory)

    fun reportError(message: String) {
        _state.value = _state.value.copy(error = message)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    suspend fun installModel() = modelOperationMutex.withLock {
        installModelLocked()
    }

    private suspend fun installModelLocked() {
        if (isModelInstalled()) {
            _state.value = LocalImageGenerationState(
                modelInstalled = true,
                generatedImages = _state.value.generatedImages
            )
            return
        }
        withContext(Dispatchers.IO) {
            try {
                rootDirectory.mkdirs()
                val freeBytes = rootDirectory.usableSpace
                if (freeBytes < MINIMUM_FREE_SPACE_BYTES) {
                    throw IllegalStateException("Free at least 6.5 GB of storage before downloading this image model.")
                }

                _state.value = _state.value.copy(
                    modelInstalled = false,
                    isDownloading = true,
                    isInstalling = false,
                    downloadProgress = 0f,
                    error = null
                )
                val expectedArchiveSha256 = client.fetchModelTree(MODEL_REPOSITORY)
                    .firstOrNull { it.rfilename == MODEL_ARCHIVE_NAME }
                    ?.lfs
                    ?.checksumSha256
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Could not verify the local image model archive. Please try again later.")
                val downloaded = client.downloadModel(
                    modelId = MODEL_REPOSITORY,
                    fileName = MODEL_ARCHIVE_NAME,
                    destFile = archiveFile,
                    expectedSha256 = expectedArchiveSha256
                ) { progress ->
                    _state.value = _state.value.copy(isDownloading = true, downloadProgress = progress)
                }
                currentCoroutineContext().ensureActive()
                if (!downloaded || !archiveFile.isFile || archiveFile.length() < MODEL_ARCHIVE_SIZE_BYTES * 9 / 10) {
                    throw IllegalStateException("Image model download did not complete. Partial download data is kept so it can resume.")
                }

                _state.value = _state.value.copy(isDownloading = false, isInstalling = true)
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
                _state.value = _state.value.copy(
                    modelInstalled = true,
                    isDownloading = false,
                    isInstalling = false,
                    downloadProgress = 0f,
                    error = null
                )
            } catch (cancelled: CancellationException) {
                _state.value = _state.value.copy(
                    modelInstalled = isModelInstalled(),
                    isDownloading = false,
                    isInstalling = false,
                    downloadProgress = 0f
                )
                throw cancelled
            } catch (error: Exception) {
                _state.value = _state.value.copy(
                    modelInstalled = isModelInstalled(),
                    isDownloading = false,
                    isInstalling = false,
                    error = error.message ?: "Could not install the local image model."
                )
            }
        }
    }

    suspend fun generate(prompt: String, seed: Int? = null): String {
        check(generationMutex.tryLock()) { "Image generation is already running." }
        return try {
            generateOnDevice(prompt, seed)
        } finally {
            generationMutex.unlock()
        }
    }

    private suspend fun generateOnDevice(prompt: String, seed: Int?): String = withContext(Dispatchers.Default) {
        require(prompt.isNotBlank()) { "Enter a description for the image." }
        check(isModelInstalled()) { "Download the local image model in Settings before generating." }
        _state.value = _state.value.copy(
            modelInstalled = true,
            isGenerating = true,
            generationProgress = 0f,
            error = null
        )
        var generator: ImageGenerator? = null
        try {
            // Reclaim any unreferenced heap/native buffers before initializing the ~3.5 GB
            // MediaPipe Stable Diffusion OpenCL graph.
            System.gc()
            System.runFinalization()
            val options = CompatibleImageGeneratorOptions(modelDirectory.absolutePath)
            generator = ImageGenerator.createFromOptions(applicationContext, options)
            val generationSeed = seed ?: UUID.randomUUID().hashCode()
            generator.setInputs(prompt.trim().take(2_000), DEFAULT_STEPS, generationSeed)

            var result: com.google.mediapipe.tasks.vision.imagegenerator.ImageGeneratorResult? = null
            for (step in 1..DEFAULT_STEPS) {
                currentCoroutineContext().ensureActive()
                result = generator.execute(false)
                _state.value = _state.value.copy(generationProgress = step.toFloat() / DEFAULT_STEPS)
            }
            val bitmap = BitmapExtractor.extract(requireNotNull(result).generatedImage())
            val generatedImage = try {
                withContext(Dispatchers.IO) { persistBitmap(bitmap, prompt.trim().take(2_000), generationSeed) }
            } finally {
                bitmap.recycle()
            }
            historyMutex.withLock {
                val updatedHistory = (listOf(generatedImage) + _state.value.generatedImages)
                    .distinctBy { it.imagePath }
                    .take(MAX_GENERATED_IMAGES)
                try {
                    withContext(Dispatchers.IO) { persistGeneratedImageIndex(updatedHistory) }
                } catch (error: Exception) {
                    File(generatedImage.imagePath).delete()
                    throw error
                }
                val retainedPaths = updatedHistory.mapTo(mutableSetOf()) { it.imagePath }
                _state.value.generatedImages
                    .filterNot { it.imagePath in retainedPaths }
                    .forEach { File(it.imagePath).delete() }
                _state.value = _state.value.copy(
                    modelInstalled = true,
                    isGenerating = false,
                    generationProgress = 0f,
                    generatedImages = updatedHistory,
                    error = null
                )
            }
            com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
                subsystem = "image_gen",
                name = "generated",
                message = "Image generated (${generatedImage.imagePath})",
                attributes = mapOf("seed" to generationSeed.toString(), "steps" to DEFAULT_STEPS.toString())
            )
            generatedImage.imagePath
        } catch (cancelled: CancellationException) {
            _state.value = _state.value.copy(
                modelInstalled = true,
                isGenerating = false,
                generationProgress = 0f
            )
            throw cancelled
        } catch (error: Exception) {
            _state.value = _state.value.copy(
                modelInstalled = isModelInstalled(),
                isGenerating = false,
                generationProgress = 0f,
                error = error.message ?: "Local image generation failed."
            )
            throw error
        } finally {
            runCatching { generator?.close() }
        }
    }

    suspend fun removeModel() = modelOperationMutex.withLock {
        // Keep the lifecycle lock before the generation lock to avoid deleting weights that a
        // MediaPipe generator has already opened but has not yet published as busy in StateFlow.
        generationMutex.withLock {
            withContext(Dispatchers.IO) {
                check(!_state.value.isGenerating && !_state.value.isDownloading && !_state.value.isInstalling) {
                    "Wait for the current image task to finish before removing the model."
                }
                modelDirectory.deleteRecursively()
                archiveFile.delete()
                File(archiveFile.parentFile, "${archiveFile.name}.etag").delete()
                File(archiveFile.parentFile, "${archiveFile.name}.download").delete()
                _state.value = _state.value.copy(modelInstalled = false)
            }
        }
    }

    suspend fun deleteGeneratedImage(imagePath: String) = withContext(Dispatchers.IO) {
        historyMutex.withLock {
            val record = _state.value.generatedImages.firstOrNull { it.imagePath == imagePath } ?: return@withLock
            val imageFile = File(record.imagePath).canonicalFile
            require(imageFile.parentFile == generatedDirectory.canonicalFile &&
                GENERATED_FILE_NAME.matches(imageFile.name)
            ) { "The selected image is not managed by RenAI." }
            val updatedHistory = _state.value.generatedImages.filterNot { it.imagePath == imagePath }
            persistGeneratedImageIndex(updatedHistory)
            _state.value = _state.value.copy(generatedImages = updatedHistory)
            imageFile.delete()
        }
    }

    private fun persistBitmap(bitmap: Bitmap, prompt: String, seed: Int): GeneratedImageRecord {
        generatedDirectory.mkdirs()
        val imageFile = File(generatedDirectory, "${UUID.randomUUID()}.png")
        val tempFile = File(generatedDirectory, "${imageFile.name}.tmp")
        try {
            FileOutputStream(tempFile).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Could not encode the generated image." }
                output.fd.sync()
            }
            try {
                Files.move(tempFile.toPath(), imageFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tempFile.toPath(), imageFile.toPath())
            }
        } finally {
            tempFile.delete()
        }
        return GeneratedImageRecord(imageFile.absolutePath, prompt, System.currentTimeMillis(), seed)
    }

    private fun readGeneratedImages(): List<GeneratedImageRecord> {
        val indexedImages = if (!generatedHistoryFile.isFile) emptyList() else runCatching {
            val json = JSONArray(generatedHistoryFile.readText())
            (0 until json.length()).mapNotNull { index ->
                val item = json.optJSONObject(index) ?: return@mapNotNull null
                val fileName = item.optString("file")
                if (!GENERATED_FILE_NAME.matches(fileName)) return@mapNotNull null
                val imageFile = File(generatedDirectory, fileName).canonicalFile
                if (imageFile.parentFile != generatedDirectory.canonicalFile || !imageFile.isFile) return@mapNotNull null
                GeneratedImageRecord(
                    imagePath = imageFile.absolutePath,
                    prompt = item.optString("prompt").take(2_000),
                    createdAt = item.optLong("createdAt"),
                    seed = generatedImageSeedFromHistoryValue(item.opt("seed"))
                )
            }
        }.getOrDefault(emptyList())
        val indexedPaths = indexedImages.mapTo(mutableSetOf()) { it.imagePath }
        val recoveredImages = generatedDirectory.listFiles().orEmpty()
            .filter { file ->
                if (!file.isFile) return@filter false
                if (file.name.endsWith(".tmp")) {
                    file.delete()
                    return@filter false
                }
                file.extension.equals("png", ignoreCase = true) &&
                    GENERATED_FILE_NAME.matches(file.name) &&
                    file.absolutePath !in indexedPaths && file.length() > 0
            }
            .map { file ->
                GeneratedImageRecord(
                    imagePath = file.canonicalPath,
                    prompt = "Recovered image",
                    createdAt = file.lastModified(),
                    seed = null
                )
            }
        val allImages = (indexedImages + recoveredImages).distinctBy { it.imagePath }
        val retained = allImages.sortedByDescending { it.createdAt }.take(MAX_GENERATED_IMAGES)
        val retainedPaths = retained.mapTo(mutableSetOf()) { it.imagePath }
        allImages.filterNot { it.imagePath in retainedPaths }.forEach { File(it.imagePath).delete() }
        return retained
    }

    private fun persistGeneratedImageIndex(images: List<GeneratedImageRecord>) {
        val json = JSONArray()
        images.forEach { image ->
            val item = JSONObject()
                .put("file", File(image.imagePath).name)
                .put("prompt", image.prompt)
                .put("createdAt", image.createdAt)
            image.seed?.let { item.put("seed", it) }
            json.put(item)
        }
        val tempFile = File(rootDirectory, "${generatedHistoryFile.name}.tmp")
        FileOutputStream(tempFile).use { output ->
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        try {
            Files.move(
                tempFile.toPath(),
                generatedHistoryFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempFile.toPath(), generatedHistoryFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tempFile.delete()
        }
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

internal fun generatedImageSeedFromHistoryValue(value: Any?): Int? =
    (value as? Number)
        ?.toLong()
        ?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }
        ?.toInt()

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
