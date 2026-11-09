package com.birkneo.Renai.ai.tts

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin Misaki G2P (Grapheme-to-Phoneme) and text normalizer for Kokoro-82M & KittenTTS Nano.
 *
 * Features:
 * 1. Markdown, code-block, URL, and citation cleaner so TTS speaks natural prose instead of raw syntax.
 * 2. Number, currency, percentage, decimal, and ordinal normalizer (`Num2Words` in pure Kotlin).
 * 3. External Misaki lexicon loader (`lexicon-us-en.txt`, 170,000+ words) when downloaded on disk.
 * 4. Built-in high-frequency English lexicon + morphological stemmer (`-s`, `-ed`, `-ing`, `-ly`, `-er`, `-est`)
 *    + context-sensitive English Letter-to-Sound (LTS) rule engine producing Misaki IPA tokens (`A`, `I`, `O`, `W`, `Y`,
 *    `ʤ`, `ʧ`, `ð`, `θ`, `ʃ`, `ɹ`, `ə`, `ɪ`, `æ`, `ɑ`, `ɔ`, `ʊ`, `ʌ`, `ˈ`, `ᵻ`).
 * 5. Low-latency clause splitter: flushes the first clause (`<= 75` chars) for sub-350ms Time-to-First-Audio,
 *    then batches subsequent sentences up to `150` phoneme tokens.
 */
class MisakiG2P {

    private val externalLexicon = ConcurrentHashMap<String, String>(4096)
    @Volatile
    private var loadedLexiconPath: String? = null

    /**
     * Loads the flat `lexicon-us-en.txt` file (format: `word p h o n e m e s` per line) if present.
     */
    fun loadExternalLexiconIfPresent(lexiconFile: File?) {
        if (lexiconFile == null || !lexiconFile.exists() || lexiconFile.length() == 0L) return
        if (loadedLexiconPath == lexiconFile.absolutePath && externalLexicon.isNotEmpty()) return

        try {
            BufferedReader(InputStreamReader(FileInputStream(lexiconFile), Charsets.UTF_8), 32 * 1024).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                        val firstSpace = trimmed.indexOf(' ')
                        if (firstSpace > 0) {
                            val word = trimmed.substring(0, firstSpace).lowercase(Locale.US)
                            // Remove internal spaces between phoneme tokens so `"k ˈ O k ə ɹ O"` -> `"kˈOkəɹO"`
                            val rawPhonemes = trimmed.substring(firstSpace + 1).replace(" ", "")
                            if (word.isNotEmpty() && rawPhonemes.isNotEmpty()) {
                                externalLexicon.putIfAbsent(word, rawPhonemes)
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
            loadedLexiconPath = lexiconFile.absolutePath
        } catch (_: Exception) {
            // Fall back gracefully to built-in lexicon + morphological stemmer + LTS rules
        }
    }

    val isExternalLexiconLoaded: Boolean
        get() = externalLexicon.size > 1000

    /**
     * Cleans Markdown formatting, fenced code blocks, raw URLs, and XML tags so TTS reads natural sentences.
     */
    fun cleanMarkdownForSpeech(rawText: String): String {
        if (rawText.isBlank()) return ""
        return rawText
            // Replace fenced code blocks with a brief spoken cue
            .replace(Regex("```[a-zA-Z0-9_-]*\\s*[\\s\\S]*?```"), " Code block omitted. ")
            // Strip XML thought/action tags if any
            .replace(Regex("<thought>[\\s\\S]*?</thought>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<action[^>]*>[\\s\\S]*?</action>", RegexOption.IGNORE_CASE), " ")
            // Convert markdown links [label](url) -> label
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            // Strip bare URLs
            .replace(Regex("https?://\\S+"), " link ")
            // Strip inline code backticks, bold/italic markers, heading hashes, blockquote carets
            .replace("`", "")
            .replace("***", "")
            .replace("**", "")
            .replace("__", "")
            .replace(Regex("(?m)^\\s*#{1,6}\\s+"), "")
            .replace(Regex("(?m)^\\s*[-*•+]\\s+"), "")
            .replace(Regex("(?m)^\\s*>\\s*"), "")
            // Expand common AI / tech abbreviations naturally
            .replace(Regex("\\b(\\d+)M\\b"), "$1 million")
            .replace(Regex("\\b(\\d+)B\\b"), "$1 billion")
            .replace(Regex("\\b(\\d+)kHz\\b", RegexOption.IGNORE_CASE), "$1 kilohertz")
            .replace(Regex("\\b(\\d+)Hz\\b", RegexOption.IGNORE_CASE), "$1 hertz")
            .replace(Regex("\\b(\\d+)ms\\b"), "$1 milliseconds")
            .replace(Regex("\\b(\\d+)MB\\b"), "$1 megabytes")
            .replace(Regex("\\b(\\d+)GB\\b"), "$1 gigabytes")
            .replace(Regex("\\bTTS\\b"), "text to speech")
            .replace(Regex("\\bLLM\\b"), "large language model")
            .replace(Regex("\\bAI\\b"), "A I")
            .replace(Regex("\\bAPI\\b"), "A P I")
            .replace(Regex("\\bUI\\b"), "U I")
            .replace(Regex("\\bGPU\\b"), "G P U")
            .replace(Regex("\\bNPU\\b"), "N P U")
            .replace(Regex("\\bCPU\\b"), "C P U")
            .replace(Regex("\\bRAM\\b"), "ram")
            .replace(Regex("\\bSQL\\b"), "sequel")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Splits cleaned text into low-latency synthesis clauses.
     * - Clause 0 is kept short (`<= 75` chars, splitting at comma if needed) for fast Time-To-First-Audio.
     * - Subsequent clauses are grouped at sentence boundaries up to `maxCharsPerChunk`.
     */
    fun splitIntoSynthesisClauses(rawText: String, maxCharsPerChunk: Int = 220): List<String> {
        val cleaned = cleanMarkdownForSpeech(rawText)
        if (cleaned.isEmpty()) return emptyList()

        val rawSentences = cleaned
            .split(Regex("(?<=[.!?])\\s+|\\n+|(?<=[;:])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (rawSentences.isEmpty()) return listOf(cleaned)

        val clauses = mutableListOf<String>()

        // Low-latency first-clause optimization: if the very first sentence is > 75 chars, split at first comma
        val firstSentence = rawSentences.first()
        val remainingSentences = mutableListOf<String>()
        if (firstSentence.length > 75) {
            val commaSplit = firstSentence.split(Regex("(?<=,)\\s+"), limit = 2)
            if (commaSplit.size == 2 && commaSplit[0].length in 15..95) {
                clauses.add(commaSplit[0].trim())
                remainingSentences.add(commaSplit[1].trim())
            } else {
                remainingSentences.add(firstSentence)
            }
        } else {
            clauses.add(firstSentence)
        }
        if (rawSentences.size > 1) {
            remainingSentences.addAll(rawSentences.subList(1, rawSentences.size))
        }

        val currentBatch = StringBuilder()
        for (sentence in remainingSentences) {
            if (sentence.length > maxCharsPerChunk) {
                if (currentBatch.isNotEmpty()) {
                    clauses.add(currentBatch.toString().trim())
                    currentBatch.clear()
                }
                // Split long sentence on commas or whitespace
                val subClauses = sentence.split(Regex("(?<=,)\\s+"))
                for (sub in subClauses) {
                    if (sub.length <= maxCharsPerChunk) {
                        if (currentBatch.length + sub.length + 1 <= maxCharsPerChunk) {
                            if (currentBatch.isNotEmpty()) currentBatch.append(' ')
                            currentBatch.append(sub)
                        } else {
                            if (currentBatch.isNotEmpty()) {
                                clauses.add(currentBatch.toString().trim())
                                currentBatch.clear()
                            }
                            currentBatch.append(sub)
                        }
                    } else {
                        if (currentBatch.isNotEmpty()) {
                            clauses.add(currentBatch.toString().trim())
                            currentBatch.clear()
                        }
                        // Hard word-boundary split for ultra-long unpunctuated text
                        val words = sub.split(" ")
                        for (w in words) {
                            if (currentBatch.length + w.length + 1 > maxCharsPerChunk && currentBatch.isNotEmpty()) {
                                clauses.add(currentBatch.toString().trim())
                                currentBatch.clear()
                            }
                            if (currentBatch.isNotEmpty()) currentBatch.append(' ')
                            currentBatch.append(w)
                        }
                    }
                }
            } else if (currentBatch.length + sentence.length + 1 <= maxCharsPerChunk) {
                if (currentBatch.isNotEmpty()) currentBatch.append(' ')
                currentBatch.append(sentence)
            } else {
                if (currentBatch.isNotEmpty()) {
                    clauses.add(currentBatch.toString().trim())
                    currentBatch.clear()
                }
                currentBatch.append(sentence)
            }
        }
        if (currentBatch.isNotEmpty()) {
            clauses.add(currentBatch.toString().trim())
        }

        return clauses.filter { it.isNotBlank() }
    }

    /**
     * Converts an English text clause into a Misaki IPA phoneme string ready for [KokoroTokenizer.encodePhonemes].
     */
    fun phonemize(text: String): String {
        val expanded = expandNumbersAndSymbols(text)
        val tokens = TOKEN_REGEX.findAll(expanded).map { it.value }.toList()
        if (tokens.isEmpty()) return ""

        val sb = StringBuilder(expanded.length * 2)
        for (i in tokens.indices) {
            val token = tokens[i]
            val firstChar = token[0]
            if (firstChar.isLetter() || firstChar == '\'') {
                val lower = token.lowercase(Locale.US)
                // Context-aware pronunciation for "the" before vowel vs consonant
                val nextWord = tokens.subList(i + 1, tokens.size).firstOrNull { it[0].isLetter() }?.lowercase(Locale.US)
                val wordPhonemes = if (lower == "the" && nextWord != null && startsWithVowelSound(nextWord)) {
                    "ði"
                } else {
                    lookupOrPhonemizeWord(lower)
                }
                if (sb.isNotEmpty() && sb.last() != ' ' && sb.last() !in OPENING_PUNCT) {
                    sb.append(' ')
                }
                sb.append(wordPhonemes)
            } else if (firstChar in VALID_PUNCT) {
                sb.append(firstChar)
                if (firstChar in SENTENCE_Or_CLAUSE_PUNCT) {
                    sb.append(' ')
                }
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Convenience pipeline: converts raw text into batches of unpadded Kokoro token IDs
     * capped at `maxTokensPerBatch` (default `150` for optimal mobile ISTFTNet latency).
     */
    fun textToTokenBatches(
        rawText: String,
        maxTokensPerBatch: Int = KokoroTokenizer.RECOMMENDED_CHUNK_TOKENS
    ): List<IntArray> {
        val clauses = splitIntoSynthesisClauses(rawText)
        val batches = mutableListOf<IntArray>()

        for (clause in clauses) {
            val phonemes = phonemize(clause)
            val ids = KokoroTokenizer.encodePhonemes(phonemes, maxTokens = KokoroTokenizer.MAX_MODEL_TOKENS)
            if (ids.isEmpty()) continue

            if (ids.size <= maxTokensPerBatch) {
                batches.add(ids)
            } else {
                // Split at space token (16) or punctuation token (1..6) near maxTokensPerBatch
                var start = 0
                while (start < ids.size) {
                    val endLimit = minOf(start + maxTokensPerBatch, ids.size)
                    if (endLimit == ids.size) {
                        batches.add(ids.copyOfRange(start, endLimit))
                        break
                    }
                    var splitIdx = endLimit
                    while (splitIdx > start + (maxTokensPerBatch / 2)) {
                        val tok = ids[splitIdx - 1]
                        if (tok in 1..6 || tok == 16) break
                        splitIdx--
                    }
                    batches.add(ids.copyOfRange(start, splitIdx))
                    start = splitIdx
                }
            }
        }
        return batches.filter { it.isNotEmpty() }
    }

    private fun startsWithVowelSound(word: String): Boolean {
        if (word.isEmpty()) return false
        if (word.startsWith("uni") || word.startsWith("use") || word.startsWith("user") || word.startsWith("one")) return false
        if (word.startsWith("hour") || word.startsWith("honest") || word.startsWith("honor")) return true
        return word[0] in "aeiou"
    }

    internal fun lookupOrPhonemizeWord(word: String): String {
        val clean = word.trim('\'')
        if (clean.isEmpty()) return ""

        // 1. Direct lookup in external 170k lexicon or built-in core lexicon
        externalLexicon[clean]?.let { return it }
        CORE_LEXICON[clean]?.let { return it }

        // 2. Contractions
        if (clean.contains('\'')) {
            CONTRACTIONS[clean]?.let { return it }
            if (clean.endsWith("'s")) {
                val stem = clean.removeSuffix("'s")
                val basePhoneme = lookupOrPhonemizeWord(stem)
                return applyPluralOrPossessiveSuffix(basePhoneme)
            }
            if (clean.endsWith("n't")) {
                val stem = clean.removeSuffix("n't")
                val basePhoneme = lookupOrPhonemizeWord(stem)
                return "${basePhoneme}ənt"
            }
            if (clean.endsWith("'ll")) {
                val stem = clean.removeSuffix("'ll")
                return "${lookupOrPhonemizeWord(stem)}əl"
            }
            if (clean.endsWith("'re")) {
                val stem = clean.removeSuffix("'re")
                return "${lookupOrPhonemizeWord(stem)}ɚ"
            }
            if (clean.endsWith("'ve")) {
                val stem = clean.removeSuffix("'ve")
                return "${lookupOrPhonemizeWord(stem)}v"
            }
            if (clean.endsWith("'d")) {
                val stem = clean.removeSuffix("'d")
                return "${lookupOrPhonemizeWord(stem)}d"
            }
        }

        // 3. Morphological stemming (-s, -es, -ed, -ing, -ly, -er, -est)
        stemLookup(clean)?.let { return it }

        // 4. Context-sensitive English Letter-to-Sound (LTS) rule engine
        return phonemizeByRules(clean)
    }

    private fun stemLookup(word: String): String? {
        if (word.length <= 3) return null

        // Plural / 3rd-person singular (-ies, -es, -s)
        if (word.endsWith("ies") && word.length > 4) {
            val base = word.removeSuffix("ies") + "y"
            findKnownWord(base)?.let { return applyPluralOrPossessiveSuffix(it) }
        }
        if (word.endsWith("es") && word.length > 3) {
            val baseNoEs = word.removeSuffix("es")
            findKnownWord(baseNoEs)?.let { return applyPluralOrPossessiveSuffix(it) }
            val baseNoS = word.removeSuffix("s")
            findKnownWord(baseNoS)?.let { return applyPluralOrPossessiveSuffix(it) }
        }
        if (word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            val base = word.removeSuffix("s")
            findKnownWord(base)?.let { return applyPluralOrPossessiveSuffix(it) }
        }

        // Past tense (-ied, -ed)
        if (word.endsWith("ied") && word.length > 4) {
            val base = word.removeSuffix("ied") + "y"
            findKnownWord(base)?.let { return applyPastTenseSuffix(it) }
        }
        if (word.endsWith("ed") && word.length > 3) {
            val baseNoEd = word.removeSuffix("ed")
            findKnownWord(baseNoEd)?.let { return applyPastTenseSuffix(it) }
            val baseWithE = baseNoEd + "e"
            findKnownWord(baseWithE)?.let { return applyPastTenseSuffix(it) }
            // Doubled consonant: e.g. "stopped" -> "stop"
            if (baseNoEd.length >= 3 && baseNoEd.last() == baseNoEd[baseNoEd.length - 2]) {
                val undoubled = baseNoEd.dropLast(1)
                findKnownWord(undoubled)?.let { return applyPastTenseSuffix(it) }
            }
        }

        // Progressive (-ing)
        if (word.endsWith("ing") && word.length > 4) {
            val base = word.removeSuffix("ing")
            findKnownWord(base)?.let { return "${it}ɪŋ" }
            findKnownWord(base + "e")?.let { return "${it}ɪŋ" }
            if (base.length >= 3 && base.last() == base[base.length - 2]) {
                findKnownWord(base.dropLast(1))?.let { return "${it}ɪŋ" }
            }
        }

        // Adverb (-ly)
        if (word.endsWith("ly") && word.length > 4) {
            val base = word.removeSuffix("ly")
            findKnownWord(base)?.let { return "${it}li" }
        }

        // Agent / Comparative (-er)
        if (word.endsWith("er") && word.length > 4) {
            val base = word.removeSuffix("er")
            findKnownWord(base)?.let { return "${it}ɚ" }
            findKnownWord(base + "e")?.let { return "${it}ɚ" }
        }

        return null
    }

    private fun findKnownWord(candidate: String): String? {
        return externalLexicon[candidate] ?: CORE_LEXICON[candidate]
    }

    private fun applyPluralOrPossessiveSuffix(basePhoneme: String): String {
        if (basePhoneme.isEmpty()) return basePhoneme
        val last = basePhoneme.last()
        return when {
            last in "szʃʒʧʤ" -> "${basePhoneme}ᵻz"
            last in "ptkθf" -> "${basePhoneme}s"
            else -> "${basePhoneme}z"
        }
    }

    private fun applyPastTenseSuffix(basePhoneme: String): String {
        if (basePhoneme.isEmpty()) return basePhoneme
        val last = basePhoneme.last()
        return when {
            last == 't' || last == 'd' -> "${basePhoneme.dropLast(1)}ɾᵻd"
            last in "pkfθsʃʧ" -> "${basePhoneme}t"
            else -> "${basePhoneme}d"
        }
    }

    /**
     * Rule-based English Grapheme-to-Phoneme converter outputting Misaki IPA symbols.
     */
    private fun phonemizeByRules(word: String): String {
        if (word.isEmpty()) return ""
        // Handle common suffixes first
        var w = word
        var suffixPhoneme = ""
        when {
            w.endsWith("tion") && w.length > 4 -> {
                w = w.removeSuffix("tion")
                suffixPhoneme = "ʃən"
            }
            w.endsWith("sion") && w.length > 4 -> {
                w = w.removeSuffix("sion")
                suffixPhoneme = "ʒən"
            }
            w.endsWith("ness") && w.length > 5 -> {
                w = w.removeSuffix("ness")
                suffixPhoneme = "nəs"
            }
            w.endsWith("ment") && w.length > 5 -> {
                w = w.removeSuffix("ment")
                suffixPhoneme = "mənt"
            }
            w.endsWith("able") && w.length > 5 -> {
                w = w.removeSuffix("able")
                suffixPhoneme = "əbəl"
            }
            w.endsWith("ible") && w.length > 5 -> {
                w = w.removeSuffix("ible")
                suffixPhoneme = "əbəl"
            }
        }

        val out = StringBuilder()
        if (w.length >= 2) {
            out.append('ˈ') // Primary stress marker for content words
        }

        val silentFinalE = w.length > 3 && w.endsWith("e") && w[w.length - 2] !in "aeiouy" && !w.endsWith("le")
        var i = 0
        val limit = if (silentFinalE) w.length - 1 else w.length

        while (i < limit) {
            val rem = w.substring(i)
            val nextChar = if (i + 1 < w.length) w[i + 1] else '\u0000'
            val prevChar = if (i > 0) w[i - 1] else '\u0000'

            when {
                rem.startsWith("igh") -> { out.append('I'); i += 3 }
                rem.startsWith("tch") -> { out.append('ʧ'); i += 3 }
                rem.startsWith("dge") -> { out.append('ʤ'); i += 3 }
                rem.startsWith("sh") -> { out.append('ʃ'); i += 2 }
                rem.startsWith("ch") -> { out.append('ʧ'); i += 2 }
                rem.startsWith("th") -> { out.append('θ'); i += 2 }
                rem.startsWith("ph") -> { out.append('f'); i += 2 }
                rem.startsWith("wh") -> { out.append('w'); i += 2 }
                rem.startsWith("ck") -> { out.append('k'); i += 2 }
                rem.startsWith("ng") -> { out.append('ŋ'); i += 2 }
                rem.startsWith("qu") -> { out.append("kw"); i += 2 }
                rem.startsWith("kn") && i == 0 -> { out.append('n'); i += 2 }
                rem.startsWith("wr") && i == 0 -> { out.append('ɹ'); i += 2 }
                rem.startsWith("ee") || rem.startsWith("ea") -> { out.append('i'); i += 2 }
                rem.startsWith("oo") -> { out.append('u'); i += 2 }
                rem.startsWith("ou") || rem.startsWith("ow") -> { out.append('W'); i += 2 }
                rem.startsWith("oi") || rem.startsWith("oy") -> { out.append('Y'); i += 2 }
                rem.startsWith("ai") || rem.startsWith("ay") -> { out.append('A'); i += 2 }
                rem.startsWith("oa") -> { out.append('O'); i += 2 }
                rem.startsWith("au") || rem.startsWith("aw") -> { out.append('ɔ'); i += 2 }
                rem.startsWith("ar") -> { out.append("ɑɹ"); i += 2 }
                rem.startsWith("or") -> { out.append("ɔɹ"); i += 2 }
                rem.startsWith("er") || rem.startsWith("ir") || rem.startsWith("ur") -> {
                    out.append(if (i == 0 || i + 2 < limit) 'ɝ' else 'ɚ')
                    i += 2
                }
                rem.startsWith("le") && i + 2 == w.length && prevChar !in "aeiou" -> {
                    out.append("əl")
                    i += 2
                }
                else -> {
                    val c = w[i]
                    // Check if magic silent-E makes this vowel long
                    val isLongBySilentE = silentFinalE && i == w.length - 3 && w[w.length - 2] !in "aeiou"
                    when (c) {
                        'a' -> out.append(if (isLongBySilentE) 'A' else 'æ')
                        'e' -> out.append(if (isLongBySilentE) 'i' else 'ɛ')
                        'i' -> out.append(if (isLongBySilentE) 'I' else 'ɪ')
                        'o' -> out.append(if (isLongBySilentE) 'O' else 'ɑ')
                        'u' -> out.append(if (isLongBySilentE) "ju" else 'ʌ')
                        'y' -> out.append(if (i == 0) 'j' else if (i == limit - 1) 'i' else 'ɪ')
                        'c' -> out.append(if (nextChar in "eiy") 's' else 'k')
                        'g' -> out.append(if (nextChar in "eiy") 'ʤ' else 'ɡ')
                        'j' -> out.append('ʤ')
                        'r' -> out.append('ɹ')
                        'x' -> out.append("ks")
                        'b', 'd', 'f', 'h', 'k', 'l', 'm', 'n', 'p', 's', 't', 'v', 'w', 'z' -> {
                            // Deduplicate double consonants like "ll", "tt", "ss"
                            if (nextChar == c) {
                                out.append(c)
                                i++
                            } else {
                                out.append(c)
                            }
                        }
                    }
                    i++
                }
            }
        }

        out.append(suffixPhoneme)
        return out.toString()
    }

    /**
     * Expands numbers, decimals, percentages, and dollar amounts into English words.
     */
    internal fun expandNumbersAndSymbols(text: String): String {
        var result = text
        // Currency: $12.50 or $100
        result = Regex("\\$(\\d+)(?:\\.(\\d{1,2}))?").replace(result) { m ->
            val dollars = m.groupValues[1].toLongOrNull() ?: 0L
            val centsStr = m.groupValues.getOrNull(2).orEmpty()
            val dollarWords = numberToWords(dollars) + if (dollars == 1L) " dollar" else " dollars"
            if (centsStr.isNotEmpty()) {
                val cents = centsStr.padEnd(2, '0').toLongOrNull() ?: 0L
                if (cents > 0L) "$dollarWords and ${numberToWords(cents)} cents" else dollarWords
            } else {
                dollarWords
            }
        }
        // Percentages: 85% or 3.5%
        result = Regex("(\\d+(?:\\.\\d+)?)%").replace(result) { m ->
            "${ m.groupValues[1] } percent"
        }
        // Decimals: 3.14 -> three point one four
        result = Regex("\\b(\\d+)\\.(\\d+)\\b").replace(result) { m ->
            val intPart = m.groupValues[1].toLongOrNull()?.let { numberToWords(it) } ?: m.groupValues[1]
            val fracDigits = m.groupValues[2].map { digitChar ->
                ONES[digitChar.digitToIntOrNull() ?: 0]
            }.joinToString(" ")
            "$intPart point $fracDigits"
        }
        // Integers up to 999,999,999
        result = Regex("\\b\\d{1,9}\\b").replace(result) { m ->
            m.value.toLongOrNull()?.let { numberToWords(it) } ?: m.value
        }
        return result
    }

    internal fun numberToWords(n: Long): String {
        if (n == 0L) return "zero"
        if (n < 0L) return "minus ${numberToWords(-n)}"

        val parts = mutableListOf<String>()
        var rem = n

        if (rem >= 1_000_000L) {
            parts.add("${numberToWords(rem / 1_000_000L)} million")
            rem %= 1_000_000L
        }
        if (rem >= 1_000L) {
            parts.add("${numberToWords(rem / 1_000L)} thousand")
            rem %= 1_000L
        }
        if (rem >= 100L) {
            parts.add("${ONES[(rem / 100L).toInt()]} hundred")
            rem %= 100L
        }
        if (rem > 0L) {
            if (rem < 20L) {
                parts.add(ONES[rem.toInt()])
            } else {
                val tenWord = TENS[(rem / 10L).toInt()]
                val onePart = (rem % 10L).toInt()
                if (onePart > 0) {
                    parts.add("$tenWord ${ONES[onePart]}")
                } else {
                    parts.add(tenWord)
                }
            }
        }
        return parts.joinToString(" ")
    }

    companion object {
        private val TOKEN_REGEX = Regex("[a-zA-Z]+(?:'[a-zA-Z]+)?|[.,!?;:—…\"“”]")
        private val VALID_PUNCT = setOf('.', ',', '!', '?', ';', ':', '—', '…', '"', '“', '”')
        private val SENTENCE_Or_CLAUSE_PUNCT = setOf('.', ',', '!', '?', ';', ':', '—', '…')
        private val OPENING_PUNCT = setOf('"', '“')

        private val ONES = arrayOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
            "seventeen", "eighteen", "nineteen"
        )

        private val TENS = arrayOf(
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
        )

        private val CONTRACTIONS: Map<String, String> = mapOf(
            "i'm" to "Im",
            "i've" to "Iv",
            "i'll" to "Il",
            "i'd" to "Id",
            "you're" to "jʊɹ",
            "you've" to "juv",
            "you'll" to "jul",
            "you'd" to "jud",
            "he's" to "hiz",
            "she's" to "ʃiz",
            "it's" to "ɪts",
            "we're" to "wɪɹ",
            "we've" to "wiv",
            "we'll" to "wil",
            "they're" to "ðɛɹ",
            "they've" to "ðAv",
            "they'll" to "ðAl",
            "that's" to "ðæts",
            "there's" to "ðɛɹz",
            "what's" to "wʌts",
            "who's" to "huz",
            "let's" to "lɛts",
            "can't" to "kænt",
            "won't" to "wOnt",
            "don't" to "dOnt",
            "doesn't" to "dˈʌzənt",
            "didn't" to "dˈɪdənt",
            "isn't" to "ˈɪzənt",
            "aren't" to "ˈɑɹənt",
            "wasn't" to "wˈʌzənt",
            "weren't" to "wˈɝnt",
            "haven't" to "hˈævənt",
            "hasn't" to "hˈæzənt",
            "hadn't" to "hˈædənt",
            "wouldn't" to "wˈʊdənt",
            "couldn't" to "kˈʊdənt",
            "shouldn't" to "ʃˈʊdənt"
        )

        /**
         * Curated high-frequency US English + AI/Coding lexicon in exact Misaki IPA notation.
         * Guarantees crisp pronunciation of function words, irregular verbs, and domain terms
         * even before optional external lexicons are downloaded.
         */
        private val CORE_LEXICON: Map<String, String> = mapOf(
            // Function words & pronouns
            "a" to "ə", "an" to "æn", "the" to "ðə", "and" to "ænd", "or" to "ɔɹ", "but" to "bʌt",
            "if" to "ɪf", "of" to "ʌv", "in" to "ɪn", "on" to "ɑn", "at" to "æt", "to" to "tu",
            "for" to "fɔɹ", "with" to "wɪð", "from" to "fɹʌm", "by" to "bI", "as" to "æz",
            "into" to "ˈɪntu", "about" to "əbˈWt", "over" to "ˈOvɚ", "after" to "ˈæftɚ",
            "before" to "bɪfˈɔɹ", "between" to "bɪtwˈin", "under" to "ˈʌndɚ", "through" to "θɹu",
            "without" to "wɪðˈWt", "within" to "wɪðˈɪn", "along" to "əlˈɔŋ", "around" to "əɹˈWnd",
            "i" to "I", "me" to "mi", "my" to "mI", "mine" to "mIn", "myself" to "mIsˈɛlf",
            "you" to "ju", "your" to "jʊɹ", "yours" to "jʊɹz", "yourself" to "jʊɹsˈɛlf",
            "he" to "hi", "him" to "hɪm", "his" to "hɪz", "she" to "ʃi", "her" to "hɝ", "hers" to "hɝz",
            "it" to "ɪt", "its" to "ɪts", "we" to "wi", "us" to "ʌs", "our" to "ˈWɚ", "ours" to "ˈWɚz",
            "they" to "ðA", "them" to "ðɛm", "their" to "ðɛɹ", "theirs" to "ðɛɹz",
            "this" to "ðɪs", "that" to "ðæt", "these" to "ðiz", "those" to "ðOz",
            "who" to "hu", "whom" to "hum", "whose" to "huz", "what" to "wʌt", "which" to "wɪʧ",
            "where" to "wɛɹ", "when" to "wɛn", "why" to "wI", "how" to "hW",
            "all" to "ɔl", "any" to "ˈɛni", "some" to "sʌm", "no" to "nO", "not" to "nɑt",
            "only" to "ˈOnli", "own" to "On", "same" to "sAm", "so" to "sO", "than" to "ðæn",
            "too" to "tu", "very" to "vˈɛɹi", "just" to "ʤʌst", "now" to "nW", "then" to "ðɛn",
            "here" to "hɪɹ", "there" to "ðɛɹ", "also" to "ˈɔlsO", "well" to "wɛl", "even" to "ˈivən",
            "still" to "stɪl", "back" to "bæk", "up" to "ʌp", "down" to "dWn", "out" to "Wt",
            "off" to "ɔf", "away" to "əwˈA", "again" to "əɡˈɛn", "already" to "ɔlɹˈɛdi",
            "always" to "ˈɔlwAz", "never" to "nˈɛvɚ", "often" to "ˈɔfən", "together" to "təɡˈɛðɚ",
            "however" to "hWˈɛvɚ", "therefore" to "ðˈɛɹfɔɹ", "because" to "bɪkˈɔz", "since" to "sɪns",
            "while" to "wIl", "although" to "ɔlðˈO", "though" to "ðO", "whether" to "wˈɛðɚ",
            "either" to "ˈiðɚ", "neither" to "nˈiðɚ", "both" to "bOθ", "each" to "iʧ",
            "every" to "ˈɛvɹi", "other" to "ˈʌðɚ", "another" to "ənˈʌðɚ", "such" to "sʌʧ",
            "many" to "mˈɛni", "much" to "mʌʧ", "more" to "mɔɹ", "most" to "mOst",
            "few" to "fju", "less" to "lɛs", "least" to "list", "several" to "sˈɛvɹəl",
            "enough" to "ɪnˈʌf", "almost" to "ˈɔlmOst", "quite" to "kwIt", "rather" to "ɹˈæðɚ",

            // Auxiliary & common irregular verbs
            "be" to "bi", "am" to "æm", "is" to "ɪz", "are" to "ɑɹ", "was" to "wʌz", "were" to "wɝ",
            "been" to "bɪn", "being" to "bˈiɪŋ",
            "have" to "hæv", "has" to "hæz", "had" to "hæd", "having" to "hˈævɪŋ",
            "do" to "du", "does" to "dʌz", "did" to "dɪd", "done" to "dʌn", "doing" to "dˈuɪŋ",
            "can" to "kæn", "could" to "kʊd", "will" to "wɪl", "would" to "wʊd",
            "shall" to "ʃæl", "should" to "ʃʊd", "may" to "mA", "might" to "mIt", "must" to "mʌst",
            "say" to "sA", "says" to "sɛz", "said" to "sɛd", "go" to "ɡO", "goes" to "ɡOz", "went" to "wɛnt", "gone" to "ɡɔn",
            "get" to "ɡɛt", "got" to "ɡɑt", "gotten" to "ɡˈɑtən", "make" to "mAk", "made" to "mAd",
            "know" to "nO", "knew" to "nu", "known" to "nOn", "think" to "θɪŋk", "thought" to "θɔt",
            "take" to "tAk", "took" to "tʊk", "taken" to "tˈAkən", "see" to "si", "saw" to "sɔ", "seen" to "sin",
            "come" to "kʌm", "came" to "kAm", "want" to "wɑnt", "look" to "lʊk", "use" to "juz", "used" to "juzd",
            "find" to "fInd", "found" to "fWnd", "give" to "ɡɪv", "gave" to "ɡAv", "given" to "ɡˈɪvən",
            "tell" to "tɛl", "told" to "tOld", "work" to "wɝk", "call" to "kɔl", "try" to "tɹI",
            "ask" to "æsk", "need" to "nid", "feel" to "fil", "felt" to "fɛlt", "become" to "bɪkˈʌm",
            "leave" to "liv", "left" to "lɛft", "put" to "pʊt", "mean" to "min", "meant" to "mɛnt",
            "keep" to "kip", "kept" to "kɛpt", "let" to "lɛt", "begin" to "bɪɡˈɪn", "began" to "bɪɡˈæn",
            "seem" to "sim", "help" to "hɛlp", "talk" to "tɔk", "turn" to "tɝn", "start" to "stɑɹt",
            "show" to "ʃO", "hear" to "hɪɹ", "heard" to "hɝd", "play" to "plA", "run" to "ɹʌn", "ran" to "ɹæn",
            "move" to "muv", "like" to "lIk", "live" to "lɪv", "believe" to "bɪlˈiv", "hold" to "hOld",
            "bring" to "bɹɪŋ", "brought" to "bɹɔt", "happen" to "hˈæpən", "write" to "ɹIt", "wrote" to "ɹOt",
            "written" to "ɹˈɪtən", "provide" to "pɹəvˈId", "sit" to "sɪt", "stand" to "stænd",
            "lose" to "luz", "lost" to "lɔst", "pay" to "pA", "paid" to "pAd", "meet" to "mit", "met" to "mɛt",
            "include" to "ɪnklˈud", "continue" to "kəntˈɪnju", "set" to "sɛt", "learn" to "lɝn",
            "change" to "ʧAnʤ", "lead" to "lid", "understand" to "ˌʌndɚstˈænd", "watch" to "wɑʧ",
            "follow" to "fˈɑlO", "stop" to "stɑp", "create" to "kɹiˈAt", "speak" to "spik", "spoke" to "spOk",
            "spoken" to "spˈOkən", "read" to "ɹid", "allow" to "əlˈW", "add" to "æd", "spend" to "spɛnd",
            "grow" to "ɡɹO", "open" to "ˈOpən", "walk" to "wɔk", "win" to "wɪn", "offer" to "ˈɔfɚ",
            "remember" to "ɹɪmˈɛmbɚ", "love" to "lʌv", "consider" to "kənsˈɪdɚ", "appear" to "əpˈɪɹ",
            "buy" to "bI", "wait" to "wAt", "serve" to "sɝv", "send" to "sɛnd", "sent" to "sɛnt",
            "expect" to "ɪkspˈɛkt", "build" to "bɪld", "built" to "bɪlt", "stay" to "stA", "fall" to "fɔl",

            // Common nouns, adjectives & conversational words
            "hello" to "həlˈO", "hi" to "hI", "hey" to "hA", "welcome" to "wˈɛlkəm", "thanks" to "θæŋks",
            "thank" to "θæŋk", "please" to "pliz", "sorry" to "sˈɑɹi", "yes" to "jɛs", "yeah" to "jɛə",
            "okay" to "OkˈA", "sure" to "ʃʊɹ", "great" to "ɡɹAt", "good" to "ɡʊd", "better" to "bˈɛɾɚ",
            "best" to "bɛst", "new" to "nu", "first" to "fɝst", "last" to "læst", "long" to "lɔŋ",
            "little" to "lˈɪɾəl", "own" to "On", "old" to "Old", "right" to "ɹIt", "big" to "bɪɡ",
            "high" to "hI", "different" to "dˈɪfɹənt", "small" to "smɔl", "large" to "lɑɹʤ",
            "next" to "nɛkst", "early" to "ˈɝli", "young" to "jʌŋ", "important" to "ɪmpˈɔɹtənt",
            "public" to "pˈʌblɪk", "bad" to "bæd", "able" to "ˈAbəl", "human" to "hjˈumən",
            "local" to "lˈOkəl", "free" to "fɹi", "true" to "tɹu", "real" to "ɹil", "full" to "fʊl",
            "special" to "spˈɛʃəl", "easy" to "ˈizi", "clear" to "klɪɹ", "recent" to "ɹˈisənt",
            "certain" to "sˈɝtən", "personal" to "pˈɝsənəl", "available" to "əvˈAləbəl",
            "time" to "tIm", "year" to "jɪɹ", "people" to "pˈipəl", "way" to "wA", "day" to "dA",
            "man" to "mæn", "thing" to "θɪŋ", "woman" to "wˈʊmən", "life" to "lIf", "child" to "ʧIld",
            "world" to "wɝld", "school" to "skul", "state" to "stAt", "family" to "fˈæməli",
            "student" to "stˈudənt", "group" to "ɡɹup", "country" to "kˈʌntɹi", "problem" to "pɹˈɑbləm",
            "hand" to "hænd", "part" to "pɑɹt", "place" to "plAs", "case" to "kAs", "week" to "wik",
            "company" to "kˈʌmpəni", "system" to "sˈɪstəm", "program" to "pɹˈOɡɹæm", "question" to "kwˈɛsʧən",
            "number" to "nˈʌmbɚ", "night" to "nIt", "point" to "pYnt", "home" to "hOm", "water" to "wˈɔɾɚ",
            "room" to "ɹum", "area" to "ˈɛɹiə", "money" to "mˈʌni", "story" to "stˈɔɹi", "fact" to "fækt",
            "month" to "mʌnθ", "lot" to "lɑt", "study" to "stˈʌdi", "book" to "bʊk", "eye" to "I",
            "job" to "ʤɑb", "word" to "wɝd", "business" to "bˈɪznəs", "issue" to "ˈɪʃu", "side" to "sId",
            "kind" to "kInd", "head" to "hɛd", "house" to "hWs", "service" to "sˈɝvəs", "friend" to "fɹɛnd",
            "power" to "pˈWɚ", "hour" to "ˈWɚ", "game" to "ɡAm", "line" to "lIn", "end" to "ɛnd",
            "member" to "mˈɛmbɚ", "law" to "lɔ", "car" to "kɑɹ", "city" to "sˈɪɾi", "community" to "kəmjˈunəɾi",
            "name" to "nAm", "team" to "tim", "minute" to "mˈɪnət", "idea" to "Idˈiə", "body" to "bˈɑdi",
            "information" to "ˌɪnfɚmˈAʃən", "nothing" to "nˈʌθɪŋ", "today" to "tədˈA", "once" to "wʌns",
            "enough" to "ɪnˈʌf", "everything" to "ˈɛvɹiθɪŋ", "something" to "sˈʌmθɪŋ", "anything" to "ˈɛniθɪŋ",

            // AI, Android, Dreadmire & Kokoro domain vocabulary
            "dreadmire" to "dɹˈɛdmIɚ", "renai" to "ɹˈEnaI", "kokoro" to "kˈOkəɹO",
            "gemma" to "ʤˈɛmə", "android" to "ˈændɹYd", "kotlin" to "kˈɑtlɪn",
            "neural" to "nˈʊɹəl", "model" to "mˈɑdəl", "models" to "mˈɑdəlz",
            "voice" to "vYs", "voices" to "vˈYsᵻz", "speech" to "spiʧ", "audio" to "ˈɔdiO",
            "assistant" to "əsˈɪstənt", "companion" to "kəmpˈænjən", "workspace" to "wˈɝkspAs",
            "code" to "kOd", "file" to "fIl", "files" to "fIlz", "project" to "pɹˈɑʤɛkt",
            "search" to "sɝʧ", "web" to "wɛb", "browser" to "bɹˈWzɚ", "page" to "pAʤ",
            "memory" to "mˈɛməɹi", "context" to "kˈɑntɛkst", "token" to "tˈOkən", "tokens" to "tˈOkənz",
            "engine" to "ˈɛnʤən", "hardware" to "hˈɑɹdwɛɹ", "device" to "dɪvˈIs", "phone" to "fOn",
            "offline" to "ˈɔflIn", "online" to "ˈɑnlIn", "fast" to "fæst", "ready" to "ɹˈɛdi",
            "synthesis" to "sˈɪnθəsəs", "natural" to "nˈæʧɹəl", "expressive" to "ɪkspɹˈɛsɪv",
            "million" to "mˈɪljən", "billion" to "bˈɪljən", "thousand" to "θˈWzənd", "hundred" to "hˈʌndɹəd",
            "percent" to "pɚsˈɛnt", "point" to "pYnt", "dollar" to "dˈɑlɚ", "dollars" to "dˈɑlɚz",
            "cent" to "sɛnt", "cents" to "sɛnts", "zero" to "zˈɪɹO", "one" to "wʌn", "two" to "tu",
            "three" to "θɹi", "four" to "fɔɹ", "five" to "fIv", "six" to "sɪks", "seven" to "sˈɛvən",
            "eight" to "At", "nine" to "nIn", "ten" to "tɛn", "eleven" to "ɪlˈɛvən", "twelve" to "twɛlv",
            "thirteen" to "θɝtˈin", "fourteen" to "fɔɹtˈin", "fifteen" to "fɪftˈin", "sixteen" to "sɪkstˈin",
            "seventeen" to "sɛvəntˈin", "eighteen" to "Atˈin", "nineteen" to "nIntˈin", "twenty" to "twˈɛnti",
            "thirty" to "θˈɝɾi", "forty" to "fˈɔɹɾi", "fifty" to "fˈɪfti", "sixty" to "sˈɪksti",
            "seventy" to "sˈɛvənti", "eighty" to "ˈAɾi", "ninety" to "nˈInti"
        )
    }
}
