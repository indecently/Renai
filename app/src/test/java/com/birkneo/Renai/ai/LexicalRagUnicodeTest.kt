package com.birkneo.Renai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LexicalRagUnicodeTest {
    @Test
    fun tokenizationRetainsNonLatinLettersAndNumbers() {
        val tokens = EmbeddingInference.tokenizeAndStem("東京 2026 العربية")

        assertTrue(tokens.contains("東京"))
        assertTrue(tokens.contains("2026"))
        assertTrue(tokens.contains("العربية"))
        assertFalse(tokens.isEmpty())
    }

    @Test
    fun lexicalRetrievalFindsJapaneseTextByCharacterTrigrams() {
        val relevant = "ユーザーは電池の持ちが悪いと報告しました。"
        val scored = EmbeddingInference.scoreFragmentsLexicalBm25(
            query = "電池の持ちが悪い",
            fragments = listOf("青空の下で散歩するのが好きです。", relevant)
        )

        assertEquals(relevant, scored.firstOrNull()?.first)
    }

    @Test
    fun lexicalRetrievalMatchesArabicTerms() {
        val relevant = "المستخدم يريد تحسين الذاكرة طويلة الأمد."
        val scored = EmbeddingInference.scoreFragmentsLexicalBm25(
            query = "الذاكرة طويلة الأمد",
            fragments = listOf("يحب المستخدم لون السماء الأزرق.", relevant)
        )

        assertEquals(relevant, scored.firstOrNull()?.first)
    }
}
