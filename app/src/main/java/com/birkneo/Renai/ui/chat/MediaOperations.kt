package com.birkneo.Renai.ui.chat

import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.launch
import java.io.File

fun ChatViewModel.startRecording() {
    val file = File(getApplication<android.app.Application>().cacheDir, "audio_${System.currentTimeMillis()}.wav")
    currentAudioFile = file
    audioRecorder.start(file)
    _isRecording.value = true
}

fun ChatViewModel.stopRecording() {
    viewModelScope.launch {
        audioRecorder.stopAndFinalize()
        _isRecording.value = false
        val uri = currentAudioFile?.toURI()?.toString()
        _pendingAudioUri.value = uri
        // PRACTICAL FIX: Clear pending image when audio recording is captured
        _pendingImageUri.value = null
    }
}

fun ChatViewModel.setPendingImage(uri: String?) {
    _pendingImageUri.value = uri
    // PRACTICAL FIX: Prevent OpenCL crash by enforcing one media type per prompt
    if (uri != null) _pendingAudioUri.value = null
}

fun ChatViewModel.setPendingAudio(uri: String?) {
    _pendingAudioUri.value = uri
    // PRACTICAL FIX: Prevent OpenCL crash by enforcing one media type per prompt
    if (uri != null) _pendingImageUri.value = null
}
