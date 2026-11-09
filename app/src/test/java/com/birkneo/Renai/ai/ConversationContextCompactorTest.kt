package com.birkneo.Renai.ai

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationContextCompactorTest {

    @Test
    fun digestBudgetScalesWithTheActiveContextAndStaysBounded() {
        assertEquals(800, ConversationContextCompactor.digestCharacterBudget(2_048))
        assertEquals(1_000, ConversationContextCompactor.digestCharacterBudget(3_072))
        assertEquals(1_400, ConversationContextCompactor.digestCharacterBudget(4_096))
        assertEquals(1_600, ConversationContextCompactor.digestCharacterBudget(8_192))
        assertEquals(3_200, ConversationContextCompactor.digestCharacterBudget(16_384))
        assertEquals(4_800, ConversationContextCompactor.digestCharacterBudget(32_768))
        assertEquals(6_400, ConversationContextCompactor.digestCharacterBudget(65_536))
        assertTrue(ConversationContextCompactor.digestGenerationTokenBudget(4_096) >
            ConversationContextCompactor.digestGenerationTokenBudget(2_048))
        assertEquals(832, ConversationContextCompactor.digestGenerationTokenBudget(16_384))
        assertEquals(ConversationContextCompactor.MAX_DIGEST_GENERATION_TOKENS,
            ConversationContextCompactor.digestGenerationTokenBudget(65_536))
    }

    @Test
    fun compactsOldMessagesInOrderAndKeepsRecentWindowUntouched() {
        val messages = (1L..40L).map { index ->
            ChatMessage(
                id = "m%02d".format(index),
                role = if (index % 2L == 0L) MessageRole.ASSISTANT else MessageRole.USER,
                text = "turn $index",
                timestamp = index
            )
        }.reversed()

        val selected = ConversationContextCompactor.selectMessagesToCompact(
            chronologicalMessages = messages,
            digest = ConversationContextDigest(),
            keepRecentCount = 24,
            batchSize = 12
        )

        assertEquals((1L..12L).toList(), selected.map { it.timestamp })
        assertFalse(selected.any { it.timestamp >= 17L })
    }

    @Test
    fun digestCursorPreventsRecompactingAlreadySummarizedTurns() {
        val messages = (1L..40L).map { index ->
            ChatMessage(
                id = "m%02d".format(index),
                role = MessageRole.USER,
                text = "turn $index",
                timestamp = index
            )
        }

        val selected = ConversationContextCompactor.selectMessagesToCompact(
            chronologicalMessages = messages,
            digest = ConversationContextDigest(text = "Earlier summary", throughTimestamp = 8L, throughMessageId = "m08"),
            keepRecentCount = 24,
            batchSize = 12
        )

        assertEquals((9L..16L).toList(), selected.map { it.timestamp })
    }

    @Test
    fun digestCoverageUsesTheSameTimestampAndIdOrderingAsCompaction() {
        val digest = ConversationContextDigest(
            text = "Earlier summary",
            throughTimestamp = 10L,
            throughMessageId = "m10"
        )

        assertTrue(ConversationContextCompactor.isIncludedInDigest(
            ChatMessage(id = "m09", role = MessageRole.USER, text = "older", timestamp = 10L),
            digest
        ))
        assertTrue(ConversationContextCompactor.isIncludedInDigest(
            ChatMessage(id = "m10", role = MessageRole.ASSISTANT, text = "same boundary", timestamp = 10L),
            digest
        ))
        assertFalse(ConversationContextCompactor.isIncludedInDigest(
            ChatMessage(id = "m11", role = MessageRole.USER, text = "newer", timestamp = 10L),
            digest
        ))
        assertFalse(ConversationContextCompactor.isIncludedInDigest(
            ChatMessage(id = "m09", role = MessageRole.USER, text = "empty digest", timestamp = 9L),
            ConversationContextDigest()
        ))
    }

    @Test
    fun copiedDigestCursorTracksTheEquivalentCopiedMessage() {
        val originals = listOf(
            ChatMessage(id = "c", role = MessageRole.ASSISTANT, text = "third", timestamp = 2L),
            ChatMessage(id = "b", role = MessageRole.ASSISTANT, text = "second", timestamp = 1L),
            ChatMessage(id = "a", role = MessageRole.USER, text = "first", timestamp = 1L)
        )
        val orderedOriginals = originals.sortedWith(compareBy<ChatMessage>({ it.timestamp }, { it.id }))
        val copied = listOf(
            ChatMessage(id = "copy-a", role = MessageRole.USER, text = "first", timestamp = 10L),
            ChatMessage(id = "copy-b", role = MessageRole.ASSISTANT, text = "second", timestamp = 11L),
            ChatMessage(id = "copy-c", role = MessageRole.ASSISTANT, text = "third", timestamp = 12L)
        )

        val copiedDigest = ConversationContextCompactor.rebaseDigestForCopiedMessages(
            digest = ConversationContextDigest("Earlier continuity", throughTimestamp = 1L, throughMessageId = "b"),
            originalMessages = orderedOriginals,
            copiedMessages = copied
        )

        assertEquals("copy-b", copiedDigest.throughMessageId)
        assertEquals(11L, copiedDigest.throughTimestamp)
        val nextBatch = ConversationContextCompactor.selectMessagesToCompact(
            chronologicalMessages = copied,
            digest = copiedDigest,
            keepRecentCount = 0,
            batchSize = 10
        )
        assertEquals(listOf("copy-c"), nextBatch.map { it.id })
    }

    @Test
    fun promptCarriesPriorDigestAndNewTranscript() {
        val prior = "Renai project uses a local model."
        val turns = listOf(
            ChatMessage(id = "u1", role = MessageRole.USER, text = "Keep the design stable.", timestamp = 1L)
        )

        val prompt = ConversationContextCompactor.buildPrompt(prior, turns)

        assertTrue(prompt.contains(prior))
        assertTrue(prompt.contains("Keep the design stable."))
        assertTrue(prompt.contains("Do not invent facts"))
    }

    @Test
    fun promptRequestsTheContextSpecificDigestLength() {
        val prompt = ConversationContextCompactor.buildPrompt(
            previousDigest = "Earlier decisions",
            messages = emptyList(),
            maxDigestChars = 1_400
        )

        assertTrue(prompt.contains("keep the result under 1400 characters"))
        assertTrue(prompt.contains("Earlier decisions"))
    }

    @Test
    fun promptRetainsImageAndAudioAttachmentMarkers() {
        val turns = listOf(
            ChatMessage(
                id = "image",
                role = MessageRole.USER,
                text = "What is shown?",
                imageUri = "file:///image.jpg",
                timestamp = 1L
            ),
            ChatMessage(
                id = "audio",
                role = MessageRole.USER,
                text = "",
                audioUri = "file:///audio.wav",
                timestamp = 2L
            )
        )

        val prompt = ConversationContextCompactor.buildPrompt("", turns)

        assertTrue(prompt.contains("[image attached]"))
        assertTrue(prompt.contains("[audio recording attached]"))
    }

    @Test
    fun longMessageExcerptKeepsItsBeginningAndFinalCorrection() {
        val beginning = "Initial goal: keep the transcript context available."
        val finalCorrection = "FINAL CORRECTION: Preserve the chosen behavior exactly."
        val text = beginning + "x".repeat(900) + finalCorrection
        val prompt = ConversationContextCompactor.buildPrompt(
            previousDigest = "",
            messages = listOf(ChatMessage(id = "long", role = MessageRole.USER, text = text, timestamp = 1L))
        )

        val excerpt = prompt.substringAfter("NEW OLDER TURNS:\n").substringAfter(": ")
        assertTrue(prompt.contains(beginning))
        assertTrue(prompt.contains(finalCorrection))
        assertTrue(prompt.contains("[middle omitted]"))
        assertTrue(excerpt.length <= ConversationContextCompactor.MAX_MESSAGE_CHARS)
    }
}
