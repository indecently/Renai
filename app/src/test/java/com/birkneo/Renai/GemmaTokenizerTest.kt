package com.birkneo.Renai

import com.birkneo.Renai.ai.GemmaTokenizer
import org.junit.Assert.*
import org.junit.Test

class GemmaTokenizerTest {

    @Test
    fun testCommonWordsEncoding() {
        val tokenizer = GemmaTokenizer()
        val text = "the AI model"
        val ids = tokenizer.encode(text)
        
        // Expected: [BOS, "the", "ai", "model"]
        // BOS = 2, "the" = 603 (or 438), "ai" = 2894, "model" = 3302
        assertTrue(ids.contains(2))
        assertTrue(ids.contains(603) || ids.contains(438))
        assertTrue(ids.contains(2894))
        assertTrue(ids.contains(3302))
    }

    @Test
    fun testByteFallback() {
        val tokenizer = GemmaTokenizer()
        val text = "xyz" // Not in lite vocab
        val ids = tokenizer.encode(text)
        
        // Expected: BOS + byte tokens for 'x', 'y', 'z'
        // 'x' = 120, tokenID = 237 + 120 = 357
        assertTrue(ids.contains(2))
        assertTrue(ids.contains(237 + 'x'.code))
        assertTrue(ids.contains(237 + 'y'.code))
        assertTrue(ids.contains(237 + 'z'.code))
    }

    @Test
    fun testEmptyString() {
        val tokenizer = GemmaTokenizer()
        val ids = tokenizer.encode("")
        assertEquals(0, ids.size)
    }

    @Test
    fun testPaddingAndTruncation() {
        val tokenizer = GemmaTokenizer()
        val longText = "the ".repeat(600)
        val ids = tokenizer.encode(longText, maxLength = 512)
        assertEquals(512, ids.size)
    }
}
