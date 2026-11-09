package com.birkneo.Renai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalShareContentTest {
    @Test
    fun parsesTextAndAddsNonDuplicateSubject() {
        val share = parseExternalShare(
            action = EXTERNAL_SHARE_SEND_ACTION,
            mimeType = "text/plain",
            sharedText = "https://example.test/article",
            subject = "Article title",
            streamUri = null
        )

        assertEquals("Article title\n\nhttps://example.test/article", share?.text)
        assertNull(share?.imageUri)
        assertNull(share?.audioUri)
    }

    @Test
    fun parsesOneImageAndItsOptionalCaption() {
        val share = parseExternalShare(
            action = EXTERNAL_SHARE_SEND_ACTION,
            mimeType = "image/jpeg",
            sharedText = "Caption",
            subject = null,
            streamUri = "content://shared/image/42"
        )

        assertEquals("Caption", share?.text)
        assertEquals("content://shared/image/42", share?.imageUri)
        assertNull(share?.audioUri)
    }

    @Test
    fun parsesWavAudioAndItsOptionalCaption() {
        val share = parseExternalShare(
            action = EXTERNAL_SHARE_SEND_ACTION,
            mimeType = "audio/x-wav; charset=binary",
            sharedText = "Transcribe this recording",
            subject = null,
            streamUri = "content://shared/audio/42"
        )

        assertEquals("Transcribe this recording", share?.text)
        assertEquals("content://shared/audio/42", share?.audioUri)
        assertNull(share?.imageUri)
    }

    @Test
    fun rejectsUnsupportedActionAndEmptyPayload() {
        assertNull(parseExternalShare("android.intent.action.VIEW", "text/plain", "text", null, null))
        assertNull(parseExternalShare(EXTERNAL_SHARE_SEND_ACTION, "text/plain", " ", null, null))
        assertNull(parseExternalShare(EXTERNAL_SHARE_SEND_ACTION, "image/jpeg", null, null, null))
        assertNull(parseExternalShare(EXTERNAL_SHARE_SEND_ACTION, "audio/mpeg", null, null, "content://shared/audio/43"))
    }

    @Test
    fun truncatesLargeSharedTextToTheComposerLimit() {
        val share = parseExternalShare(
            action = EXTERNAL_SHARE_SEND_ACTION,
            mimeType = "text/plain",
            sharedText = "x".repeat(MAX_SHARED_TEXT_CHARACTERS + 100),
            subject = null,
            streamUri = null
        )

        assertEquals(MAX_SHARED_TEXT_CHARACTERS, share?.text?.length)
        assertTrue(share?.text?.endsWith("[Shared text truncated]") == true)
    }
}
