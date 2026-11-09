package com.birkneo.Renai.data

const val EXTERNAL_SHARE_SEND_ACTION = "android.intent.action.SEND"
const val MAX_SHARED_TEXT_CHARACTERS = 16_000
private val SUPPORTED_SHARED_AUDIO_MIME_TYPES = setOf("audio/wav", "audio/x-wav")
private val SUPPORTED_SHARED_DOCUMENT_MIME_TYPES = setOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/json",
    "application/xml",
    "text/xml",
    "text/csv",
    "text/markdown",
    "text/plain"
)

data class ExternalShareContent(
    val text: String? = null,
    val imageUri: String? = null,
    val audioUri: String? = null,
    val documentUri: String? = null,
    val document: TextDocumentAttachment? = null
)

/** Extracts bounded text and one supported image, WAV, or locally readable document from Android's send action. */
fun parseExternalShare(
    action: String?,
    mimeType: String?,
    sharedText: CharSequence?,
    subject: CharSequence?,
    streamUri: String?
): ExternalShareContent? {
    if (action != EXTERNAL_SHARE_SEND_ACTION) return null

    val normalizedMimeType = mimeType?.substringBefore(';')?.trim()?.lowercase()
    val imageUri = streamUri?.trim()?.takeIf { normalizedMimeType?.startsWith("image/") == true && it.isNotEmpty() }
    val audioUri = streamUri?.trim()?.takeIf {
        normalizedMimeType in SUPPORTED_SHARED_AUDIO_MIME_TYPES && it.isNotEmpty()
    }
    val documentUri = streamUri?.trim()?.takeIf {
        it.isNotEmpty() && (normalizedMimeType in SUPPORTED_SHARED_DOCUMENT_MIME_TYPES ||
            normalizedMimeType?.startsWith("text/") == true)
    }
    val textAllowed = normalizedMimeType == "text/plain" || imageUri != null || audioUri != null || documentUri != null
    val text = if (textAllowed) {
        val body = sharedText?.toString()?.trim().orEmpty()
        val title = subject?.toString()?.trim().orEmpty()
        val combined = when {
            body.isBlank() -> title
            title.isBlank() || body.contains(title) -> body
            else -> "$title\n\n$body"
        }
        combined.takeIf(String::isNotBlank)?.let { value ->
            val truncationMarker = "\n[Shared text truncated]"
            if (value.length <= MAX_SHARED_TEXT_CHARACTERS) value
            else value.take(MAX_SHARED_TEXT_CHARACTERS - truncationMarker.length) + truncationMarker
        }
    } else {
        null
    }

    return ExternalShareContent(
        text = text,
        imageUri = imageUri,
        audioUri = audioUri,
        documentUri = documentUri
    ).takeIf { it.text != null || it.imageUri != null || it.audioUri != null || it.documentUri != null }
}
