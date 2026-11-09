package com.birkneo.Renai.ai.tts

/**
 * Complete 178-symbol IPA phoneme vocabulary (`0..177`) for Kokoro-82M and KittenTTS Nano.
 *
 * Matches `onnx-community/Kokoro-82M-v1.0-ONNX/raw/main/tokenizer.json`.
 * Note Misaki's single-character conventions:
 * - `A` (24) = `eɪ` (day)
 * - `I` (25) = `aɪ` (my)
 * - `O` (31) = `oʊ` (US go)
 * - `Q` (33) = `əʊ` (UK go)
 * - `W` (39) = `aʊ` (now)
 * - `Y` (41) = `ɔɪ` (boy)
 * - `T` (36) = alveolar flap `ɾ`
 * - `ʤ` (82) = `dʒ` (jump)
 * - `ʧ` (133) = `tʃ` (chair)
 */
object KokoroTokenizer {

    const val PAD_TOKEN_ID: Long = 0L
    const val MAX_MODEL_TOKENS: Int = 510
    const val RECOMMENDED_CHUNK_TOKENS: Int = 150

    val VOCAB: Map<Char, Int> = mapOf(
        '$' to 0, ';' to 1, ':' to 2, ',' to 3, '.' to 4, '!' to 5, '?' to 6, '¡' to 7, '¿' to 8, '—' to 9,
        '…' to 10, '"' to 11, '«' to 12, '»' to 13, '“' to 14, '”' to 15, ' ' to 16, '\u0303' to 17,
        'ʣ' to 18, 'ʥ' to 19, 'ʦ' to 20, 'ʨ' to 21, 'ᵝ' to 22, 'ꭧ' to 23,
        'A' to 24, 'I' to 25, 'O' to 31, 'Q' to 33, 'S' to 35, 'T' to 36, 'W' to 39, 'Y' to 41, 'ᵊ' to 42,
        'a' to 43, 'b' to 44, 'c' to 45, 'd' to 46, 'e' to 47, 'f' to 48, 'g' to 49, 'h' to 50, 'i' to 51,
        'j' to 52, 'k' to 53, 'l' to 54, 'm' to 55, 'n' to 56, 'o' to 57, 'p' to 58, 'q' to 59, 'r' to 60,
        's' to 61, 't' to 62, 'u' to 63, 'v' to 64, 'w' to 65, 'x' to 66, 'y' to 67, 'z' to 68,
        'ɑ' to 69, 'ɐ' to 70, 'ɒ' to 71, 'æ' to 72, 'ɓ' to 73, 'ʙ' to 74, 'β' to 75, 'ɔ' to 76, 'ɕ' to 77,
        'ç' to 78, 'ɗ' to 79, 'ɖ' to 80, 'ð' to 81, 'ʤ' to 82, 'ə' to 83, 'ɘ' to 84, 'ɚ' to 85, 'ɛ' to 86,
        'ɜ' to 87, 'ɝ' to 88, 'ɞ' to 89, 'ɟ' to 90, 'ʄ' to 91, 'ɡ' to 92, 'ɠ' to 93, 'ɢ' to 94, 'ʛ' to 95,
        'ɦ' to 96, 'ɧ' to 97, 'ħ' to 98, 'ɥ' to 99, 'ʜ' to 100, 'ɨ' to 101, 'ɪ' to 102, 'ʝ' to 103, 'ɭ' to 104,
        'ɬ' to 105, 'ɫ' to 106, 'ɮ' to 107, 'ʟ' to 108, 'ɱ' to 109, 'ɯ' to 110, 'ɰ' to 111, 'ŋ' to 112, 'ɳ' to 113,
        'ɲ' to 114, 'ɴ' to 115, 'ø' to 116, 'ɵ' to 117, 'ɸ' to 118, 'θ' to 119, 'œ' to 120, 'ɶ' to 121, 'ʘ' to 122,
        'ɹ' to 123, 'ɺ' to 124, 'ɾ' to 125, 'ɻ' to 126, 'ʀ' to 127, 'ʁ' to 128, 'ɽ' to 129, 'ʂ' to 130, 'ʃ' to 131,
        'ʈ' to 132, 'ʧ' to 133, 'ʉ' to 134, 'ʊ' to 135, 'ʋ' to 136, 'ⱱ' to 137, 'ʌ' to 138, 'ɣ' to 139, 'ɤ' to 140,
        'ʍ' to 141, 'χ' to 142, 'ʎ' to 143, 'ʏ' to 144, 'ʑ' to 145, 'ʐ' to 146, 'ʒ' to 147, 'ʔ' to 148, 'ʡ' to 149,
        'ʕ' to 150, 'ʢ' to 151, 'ǀ' to 152, 'ǁ' to 153, 'ǂ' to 154, 'ǃ' to 155, 'ˈ' to 156, 'ˌ' to 157, 'ː' to 158,
        'ˑ' to 159, 'ʼ' to 160, 'ʴ' to 161, 'ʰ' to 162, 'ʱ' to 163, 'ʲ' to 164, 'ʷ' to 165, 'ˠ' to 166, 'ˤ' to 167,
        '˞' to 168, '↓' to 169, '↑' to 170, '→' to 171, '↗' to 172, '↘' to 173, '\u0329' to 175, '\'' to 176, 'ᵻ' to 177
    )

    /**
     * Converts a Misaki IPA phoneme string into unpadded Kokoro token IDs.
     * Characters not in [VOCAB] are safely ignored.
     */
    fun encodePhonemes(phonemes: String, maxTokens: Int = MAX_MODEL_TOKENS): IntArray {
        if (phonemes.isBlank()) return IntArray(0)
        val normalized = normalizeIpaToMisaki(phonemes.trim())
        val ids = IntArray(minOf(normalized.length, maxTokens))
        var count = 0
        for (i in normalized.indices) {
            if (count >= maxTokens) break
            val id = VOCAB[normalized[i]]
            if (id != null && id != 0) {
                // Collapse consecutive spaces
                if (id == 16 && count > 0 && ids[count - 1] == 16) continue
                ids[count++] = id
            }
        }
        return if (count == ids.size) ids else ids.copyOf(count)
    }

    /**
     * Wraps unpadded token IDs with leading and trailing `0L` pad tokens (`[1, N + 2]`).
     */
    fun padTokenIds(tokens: IntArray): LongArray {
        val clippedSize = tokens.size.coerceAtMost(MAX_MODEL_TOKENS)
        val padded = LongArray(clippedSize + 2)
        padded[0] = PAD_TOKEN_ID
        for (i in 0 until clippedSize) {
            padded[i + 1] = tokens[i].toLong()
        }
        padded[clippedSize + 1] = PAD_TOKEN_ID
        return padded
    }

    /**
     * Converts standard multi-character IPA sequences (if any) into Misaki's single-char tokens.
     */
    fun normalizeIpaToMisaki(ipa: String): String {
        return ipa
            .replace("dʒ", "ʤ")
            .replace("tʃ", "ʧ")
            .replace("eɪ", "A")
            .replace("aɪ", "I")
            .replace("oʊ", "O")
            .replace("əʊ", "Q")
            .replace("aʊ", "W")
            .replace("ɔɪ", "Y")
            .replace("g", "ɡ") // Standardize Latin 'g' (49) to IPA 'ɡ' (92) where appropriate
    }
}
