package com.birkneo.Renai.ui.images

import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ui.chat.ChatViewModel
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

fun ChatViewModel.downloadLocalImageModel() {
    if (localImageGenerationState.value.modelInstalled || localImageGenerationState.value.isDownloading ||
        localImageGenerationState.value.isInstalling
    ) return
    imageModelInstallJob?.cancel()
    imageModelInstallJob = viewModelScope.launch {
        localImageGenerator.installModel()
    }
}

fun ChatViewModel.cancelLocalImageModelDownload() {
    imageModelInstallJob?.cancel()
    imageModelInstallJob = null
}

fun ChatViewModel.removeLocalImageModel() {
    viewModelScope.launch {
        runCatching { localImageGenerator.removeModel() }
            .onFailure { error -> clearOrSetLocalImageGenerationError(error.message ?: "Could not remove the local image model.") }
    }
}

fun ChatViewModel.cancelLocalImageGeneration() {
    localImageGenerationJob?.cancel()
    localImageGenerationJob = null
}

fun ChatViewModel.generateLocalImage(prompt: String) {
    if (localImageGenerationState.value.isGenerating) return
    if (_isGenerating.value) {
        localImageGenerator.reportError("Wait for the current chat response to finish before generating an image.")
        return
    }
    if (_modelStatus.value is ModelStatus.Loading) {
        localImageGenerator.reportError("Wait for the chat model to finish loading before generating an image.")
        return
    }
    localImageGenerationJob = viewModelScope.launch {
        val chatModelToRestore = if (_modelStatus.value is ModelStatus.Ready) {
            gemmaInference.getLoadedModelPath()
        } else {
            null
        }
        try {
            if (chatModelToRestore != null) {
                gemmaInference.close()
                inferenceSessionId = null
                _modelStatus.value = ModelStatus.NotLoaded
                ModelPersistenceService.stop(getApplication())
            }

            localImageGenerator.generate(prompt)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.e("LocalImageGeneration", "On-device image generation failed", error)
            clearOrSetLocalImageGenerationError(error.message ?: "Local image generation failed.")
        } finally {
            if (chatModelToRestore != null && File(chatModelToRestore).exists()) {
                loadModel(chatModelToRestore)
            }
        }
    }
}

fun ChatViewModel.deleteGeneratedImage(imagePath: String) {
    viewModelScope.launch {
        runCatching { localImageGenerator.deleteGeneratedImage(imagePath) }
            .onFailure { error -> clearOrSetLocalImageGenerationError(error.message ?: "Could not delete this image.") }
    }
}

fun ChatViewModel.clearLocalImageGenerationError() {
    localImageGenerator.clearError()
}

private fun ChatViewModel.clearOrSetLocalImageGenerationError(message: String) {
    localImageGenerator.reportError(message)
}
