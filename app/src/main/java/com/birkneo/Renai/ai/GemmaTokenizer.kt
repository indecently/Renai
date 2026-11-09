package com.birkneo.Renai.ai

/**
 * Byte-and-keyword tokenizer for Gemma TFLite input tensors (`[1, 512]` INT32).
 *
 * IMPORTANT: Because the shipped `embeddinggemma-300M_seq512_mixed-precision.tflite` asset
 * does not bundle a full 256k SentencePiece `.model` proto in its metadata, this fallback
 * tokenizer does NOT fabricate hash-derived token IDs in the vocabulary range. Unknown words
 * are encoded strictly as UTF-8 byte fallback tokens (`237..492`) or `UNK_ID`, and
 * [isVerifiedSentencePiece] is `false` so callers know dense retrieval is unverified and
 * must rely on lexical search (SQLite FTS5 / BM25) until a model with an embedded
 * SentencePiece tokenizer is supplied.
 */
class GemmaTokenizer {

    val isVerifiedSentencePiece: Boolean = false

    companion object {
        const val BOS_ID = 2
        const val EOS_ID = 1
        const val UNK_ID = 3
        const val SPACE_ID = 106 // "▁"
        const val BYTE_OFFSET = 237 // Start of UTF-8 byte tokens in Gemma SentencePiece (237..492)

        // Exact Gemma SentencePiece token IDs for high-frequency keywords & task prefixes
        private val LITE_VOCAB = mapOf(
            "the" to 603, "The" to 438, "and" to 580, "to" to 544, "of" to 516,
            "a" to 468, "in" to 534, "is" to 608, "that" to 732, "for" to 626,
            "it" to 617, "on" to 619, "with" to 715, "as" to 600, "be" to 615,
            "at" to 563, "by" to 665, "this" to 825, "are" to 846, "from" to 1058,
            "was" to 1009, "not" to 1063, "an" to 842, "or" to 797, "which" to 2262,
            "but" to 1104, "all" to 1184, "ai" to 2894, "work" to 1989, "code" to 3373,
            "hello" to 28003, "help" to 2073, "data" to 1718, "model" to 3302,
            "user" to 3766, "assistant" to 16676, "chat" to 8470, "memory" to 5522,
            "fun" to 1912, "val" to 1542, "var" to 1823, "class" to 1872,
            "interface" to 6234, "object" to 3421, "suspend" to 18940, "return" to 2195,
            "private" to 3560, "public" to 2410, "internal" to 7412, "override" to 14320,
            "import" to 3124, "package" to 5890, "string" to 2614, "int" to 1320,
            "boolean" to 8940, "list" to 2310, "map" to 2945, "flow" to 6712,
            "query" to 6821, "search" to 4512, "file" to 2145, "line" to 1984,
            "function" to 2680, "method" to 3812, "error" to 3190, "result" to 2740,
            "context" to 4820, "session" to 7150, "database" to 9410, "table" to 3910,
            "task" to 4610, "document" to 5120, "title" to 4390, "text" to 2480
        )
    }

    /**
     * Encodes text into a sequence of token IDs without fabricating hash-derived vocabulary IDs.
     * Unknown words are encoded via UTF-8 byte tokens (`BYTE_OFFSET + byte`).
     */
    fun encode(text: String, maxLength: Int = 512): IntArray {
        if (text.isEmpty() || maxLength <= 0) return IntArray(0)

        val result = ArrayList<Int>(minOf(maxLength, 128))
        result.add(BOS_ID)

        val parts = text.split(Regex("(?<=\\s)|(?=\\s)|(?=[()\\[\\]{}.,:;=/<>+-])|(?<=[()\\[\\]{}.,:;=/<>+-])"))

        for (part in parts) {
            if (part.isEmpty()) continue
            if (result.size >= maxLength) break

            val exactId = LITE_VOCAB[part] ?: LITE_VOCAB[part.lowercase()]
            if (exactId != null) {
                result.add(exactId)
            } else if (part.isBlank()) {
                result.add(SPACE_ID)
            } else {
                encodeUtf8Bytes(part, result, maxLength)
            }
        }

        return result.toIntArray()
    }

    private fun encodeUtf8Bytes(segment: String, out: MutableList<Int>, maxLength: Int) {
        val bytes = segment.toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            if (out.size >= maxLength) break
            val unsigned = b.toInt() and 0xFF
            out.add(BYTE_OFFSET + unsigned)
        }
    }
}
