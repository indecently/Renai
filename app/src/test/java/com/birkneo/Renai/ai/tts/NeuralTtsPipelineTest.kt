package com.birkneo.Renai.ai.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NeuralTtsPipelineTest {

    private val g2p = MisakiG2P()

    @Test
    fun `KokoroTokenizer maps Misaki IPA symbols and pads with 0L`() {
        val phonemes = "həlˈO, dɹˈɛdmIɚ!"
        val unpadded = KokoroTokenizer.encodePhonemes(phonemes)
        assertTrue("Expected non-empty token array", unpadded.isNotEmpty())
        assertEquals(KokoroTokenizer.VOCAB['h'], unpadded.first())
        assertEquals(KokoroTokenizer.VOCAB['!'], unpadded.last())

        val padded = KokoroTokenizer.padTokenIds(unpadded)
        assertEquals(unpadded.size + 2, padded.size)
        assertEquals(0L, padded.first())
        assertEquals(0L, padded.last())
    }

    @Test
    fun `KokoroTokenizer normalizes multi-char diphthongs to single-char Misaki tokens`() {
        val rawIpa = "dʒeɪ aɪ oʊ aʊ ɔɪ tʃ"
        val normalized = KokoroTokenizer.normalizeIpaToMisaki(rawIpa)
        assertEquals("ʤA I O W Y ʧ", normalized)
    }

    @Test
    fun `MisakiG2P cleans Markdown code blocks URLs and expands AI acronyms`() {
        val markdown = """
            # Kokoro 82M Overview
            Here is **bold** text with a [link](https://example.com) and `inline_code`.
            ```kotlin
            val x = 42
            ```
            Sampling at 24kHz with 92MB footprint.
        """.trimIndent()

        val cleaned = g2p.cleanMarkdownForSpeech(markdown)
        assertTrue(!cleaned.contains("```"))
        assertTrue(!cleaned.contains("https://"))
        assertTrue(cleaned.contains("82 million"))
        assertTrue(cleaned.contains("24 kilohertz"))
        assertTrue(cleaned.contains("92 megabytes"))
    }

    @Test
    fun `MisakiG2P splits first clause short for low latency TTFA`() {
        val longIntro = "Although local neural text to speech used to require gigabytes of memory, Kokoro 82M runs smoothly on mobile."
        val clauses = g2p.splitIntoSynthesisClauses(longIntro)
        assertTrue("Should split long first sentence at comma for low TTFA", clauses.size >= 2)
        assertTrue("First clause should be concise", clauses.first().length <= 95)
    }

    @Test
    fun `MisakiG2P expands numbers currencies and decimals and converts to token batches`() {
        val input = "Dreadmire synthesized 3.5 seconds of audio for $12.50 at 98% accuracy."
        val batches = g2p.textToTokenBatches(input, maxTokensPerBatch = 150)
        assertTrue("Expected at least one token batch", batches.isNotEmpty())
        for (batch in batches) {
            assertTrue("Each batch must respect maxTokensPerBatch", batch.size in 1..150)
        }
    }

    @Test
    fun `findStreamingClauseBoundary splits first clause eagerly on comma and subsequent on sentence end`() {
        val firstClauseText = "Well hello there, I remembered your preference for Kotlin coroutines and clean architecture."
        val firstCut = com.birkneo.Renai.ui.chat.findStreamingClauseBoundary(firstClauseText, isFirstClause = true)
        assertTrue("First clause should eagerly split at comma after >= 16 chars", firstCut > 0)
        val extractedFirst = firstClauseText.substring(0, firstCut).trim()
        assertEquals("Well hello there,", extractedFirst)

        val remainder = firstClauseText.substring(firstCut).trimStart()
        val secondCut = com.birkneo.Renai.ui.chat.findStreamingClauseBoundary("$remainder Next sentence starts.", isFirstClause = false)
        assertTrue("Subsequent clause should split at period followed by space", secondCut > 0)
    }

    @Test
    fun `PromptArchitect constructUserTurnPrompt injects voiceCallMode spoken directive and preserves LTM RAG facts`() {
        val prompt = com.birkneo.Renai.ai.PromptArchitect.constructUserTurnPrompt(
            userInput = "What did we decide about the database migration?",
            relevantLtmFragments = listOf("[PROJECT] Migrated Room database to v4 with SQLite FTS5."),
            episodicRecallFragments = listOf("User: Should we use FTS5?\nAssistant: Yes, FTS5 gives bm25 ranking."),
            voiceCallMode = true
        )
        assertTrue(prompt.contains("[RELEVANT HISTORICAL CONTEXT & FACTS]"))
        assertTrue(prompt.contains("Migrated Room database to v4"))
        assertTrue(prompt.contains("[EPISODIC PAST CHAT RECALL]"))
        assertTrue(prompt.contains("[VOICE CALL MODE — SPOKEN CADENCE]"))
        assertTrue(prompt.contains("1 to 3 concise sentences"))
    }
}

