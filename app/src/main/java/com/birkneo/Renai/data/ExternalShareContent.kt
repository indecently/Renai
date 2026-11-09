package com.birkneo.Renai.data

const val EXTERNAL_SHARE_SEND_ACTION = "android.intent.action.SEND"
const val MAX_SHARED_TEXT_CHARACTERS = 16_000

data class ExternalShareContent(
    val text: String? = null,
    val imageUri: String? = null
)

/** Extracts bounded text and a single image URI from Android's plain-text/image share action. */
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
    val textAllowed = normalizedMimeType == "text/plain" || imageUri != null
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

    return ExternalShareContent(text = text, imageUri = imageUri)
        .takeIf { it.text != null || it.imageUri != null }
}
