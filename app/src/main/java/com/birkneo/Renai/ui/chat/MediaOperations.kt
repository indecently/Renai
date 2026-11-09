package com.birkneo.Renai.ui.chat

import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.LocalView
import com.birkneo.Renai.data.TextDocumentAttachment
import com.birkneo.Renai.di.GemmaContainer
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

fun ChatViewModel.startRecording() {
    val file = File(getApplication<android.app.Application>().cacheDir, "audio_${UUID.randomUUID()}.wav")
    val started = audioRecorder.start(file) { message ->
        viewModelScope.launch {
            if (currentAudioFile != file || !_isRecording.value) return@launch
            _messageSendError.value = message
            stopRecording()
        }
    }
    currentAudioFile = file.takeIf { started }
    _isRecording.value = started
}

fun ChatViewModel.stopRecording() {
    val stoppingFile = currentAudioFile
    _isRecording.value = false
    viewModelScope.launch {
        audioRecorder.stopAndFinalize(stoppingFile)
        if (currentAudioFile != stoppingFile) return@launch
        val uri = stoppingFile
            ?.takeIf { it.isFile && it.length() > WAV_HEADER_BYTES }
            ?.toURI()
            ?.toString()
        _pendingAudioUri.value = uri
        currentAudioFile = null
        // PRACTICAL FIX: Clear pending image when audio recording is captured
        _pendingImageUri.value = null
    }
}

internal fun ChatViewModel.discardActiveRecording() {
    val recordingFile = currentAudioFile ?: return
    currentAudioFile = null
    _isRecording.value = false
    GemmaContainer.discardTemporaryRecording(getApplication(), recordingFile)
}

private const val WAV_HEADER_BYTES = 44L

fun ChatViewModel.setPendingImage(uri: String?) {
    _pendingImageUri.value = uri
    _messageSendError.value = null
    // PRACTICAL FIX: Prevent OpenCL crash by enforcing one media type per prompt
    if (uri != null) _pendingAudioUri.value = null
}

fun ChatViewModel.setPendingAudio(uri: String?) {
    _pendingAudioUri.value = uri
    _messageSendError.value = null
    // PRACTICAL FIX: Prevent OpenCL crash by enforcing one media type per prompt
    if (uri != null) _pendingImageUri.value = null
}

fun ChatViewModel.setPendingTextDocument(document: TextDocumentAttachment?) {
    _pendingTextDocument.value = document
    _textDocumentError.value = null
    _messageSendError.value = null
}

fun ChatViewModel.setTextDocumentError(message: String?) {
    _textDocumentError.value = message
}

internal fun ChatViewModel.clearPendingAttachments() {
    _pendingImageUri.value = null
    _pendingAudioUri.value = null
    _pendingTextDocument.value = null
    _textDocumentError.value = null
    _messageSendError.value = null
}
