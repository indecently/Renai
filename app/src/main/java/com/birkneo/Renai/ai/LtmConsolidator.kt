package com.birkneo.Renai.ai

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.entity.LtmFactEntity
import java.util.UUID
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Cognitive Long-Term Memory (LTM) Consolidation, Semantic Reconciliation & Episodic Recall Engine.
 *
 * Implements SOTA 2025/2026 on-device memory patterns:
 * 1. Structured Atomic Memory Entries (`[PREF]`, `[FACT]`, `[PROJECT]`, `[GOAL]`) stored as discrete
 *    `LtmFactEntity` records in Room (`session_ltm_facts`) with bi-temporal `validAt`/`invalidAt` tracking
 *    and persistent `embeddingBlob` vector caches.
 * 2. Lightweight `ADD` / `UPDATE` / `DELETE` / `NOOP` Reconciliation State Machine (Mem0 / Graphiti pattern)
 *    combining dense embedding cosine similarity, subject-predicate conflict detection, and lexical
 *    Jaccard/containment similarity.
 * 3. Episodic Turn-Pair Recall (Small-to-Big Chat History Expansion): builds self-contained
 *    User + Assistant exchange windows from older session turns outside the active KV seed window.
 */
object LtmConsolidator {

    const val TAG_PREF = "[PREF]"
    const val TAG_FACT = "[FACT]"
    const val TAG_PROJECT = "[PROJECT]"
    const val TAG_GOAL = "[GOAL]"

    private val VALID_TAGS = listOf(TAG_PREF, TAG_FACT, TAG_PROJECT, TAG_GOAL)

    /**
     * Bounded searchable fact pool per session. Larger context windows can retrieve more than the
     * previous 28 anchors while old facts remain available to episodic recall after invalidation.
     */
    const val MAX_ATOMIC_MEMORIES = 64

    /**
     * Maximum character length per atomic memory line.
     */
    const val MAX_MEMORY_LINE_CHARS = 200

    /**
     * Cosine similarity threshold above which two facts in the same category are treated as describing
     * the same semantic attribute/preference and thus trigger an `UPDATE` supersession.
     */
    const val SEMANTIC_UPDATE_COSINE_THRESHOLD = 0.78f

    /**
     * Cosine similarity threshold for matching a `DELETE` target against existing facts.
     */
    const val SEMANTIC_DELETE_COSINE_THRESHOLD = 0.74f

    /**
     * Cosine similarity threshold above which an `ADD` candidate with no conflicting tokens is treated as `NOOP`.
     */
    const val SEMANTIC_NOOP_COSINE_THRESHOLD = 0.95f

    enum class OperationType {
        ADD,
        UPDATE,
        DELETE,
        NOOP
    }

    data class MemoryOperation(
        val type: OperationType,
        val tag: String,
        val content: String,
        val targetHint: String? = null
    ) {
        fun toTaggedLine(): String = "$tag $content".trim()
    }

    data class ReconciliationResult(
        val activeFacts: List<LtmFactEntity>,
        val invalidatedFacts: List<LtmFactEntity>,
        val operations: List<MemoryOperation>
    ) {
        fun toFormattedMemoryString(): String = activeFacts.joinToString("\n") { it.toTaggedLine() }
    }

    private val META_PREFIX_REGEX = Regex(
        "^(?:here\\s+(?:is|are)|sure[,!]?|certainly[,!]?|based\\s+on|summary\\s*:|core\\s+memory\\s*:|condensed\\s+memory\\s*:|updated\\s+memory\\s*:|key\\s+facts\\s*:|reconciled\\s+memory\\s*:|operations\\s*:).*",
        RegexOption.IGNORE_CASE
    )

    private val BULLET_PREFIX_REGEX = Regex("^(?:[-*•]+|\\d+[.)])\\s*")

    private val EXPLICIT_OP_REGEX = Regex(
        "^\\[?(ADD|UPDATE|DELETE|REMOVE|NOOP|NONE)]?\\s*(?:\\||:|->|-)?\\s*(.+)$",
        RegexOption.IGNORE_CASE
    )

    /**
     * Splits a stored LTM string into clean atomic memory fragments.
     *
     * Unlike naive sentence-boundary splitting (`(?<=[.!?])\s+`), this preserves filenames (`MainActivity.kt`),
     * version numbers (`v1.2.0`), and inline code while also resolving any inline `ADD`/`UPDATE`/`DELETE` operations.
     */
    fun splitIntoAtomicFragments(
        fullLtm: String,
        embedder: ((String) -> FloatArray)? = null
    ): List<String> {
        if (fullLtm.isBlank()) return emptyList()

        val rawLines = fullLtm.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val hasExplicitOps = rawLines.any { line ->
            val cleaned = line.replace(BULLET_PREFIX_REGEX, "").trim()
            EXPLICIT_OP_REGEX.matches(cleaned)
        }

        if (hasExplicitOps) {
            val reconciled = reconcileFactEntities(
                sessionId = "inline",
                existingActiveFacts = emptyList(),
                rawModelOutput = fullLtm,
                embedder = embedder
            )
            return reconciled.activeFacts.map { it.toTaggedLine() }
        }

        val expanded = mutableListOf<String>()
        for (line in rawLines) {
            val cleanedLine = cleanSingleMemoryLine(line)
            if (cleanedLine.isBlank() || isMetaNoise(cleanedLine)) continue

            // If a legacy paragraph line has no category tag and contains multiple prose sentences,
            // split carefully ONLY on period/exclamation/question followed by whitespace + Capital letter or '['
            val hasTag = VALID_TAGS.any { cleanedLine.startsWith(it, ignoreCase = true) }
            if (!hasTag && cleanedLine.length > 140) {
                val sentences = cleanedLine.split(Regex("(?<=\\b[a-z]{2,15}[.!?])\\s+(?=[A-Z\\[])"))
                for (s in sentences) {
                    val c = cleanSingleMemoryLine(s)
                    if (c.length >= 8 && !isMetaNoise(c)) expanded.add(ensureCategoryTag(c))
                }
            } else if (cleanedLine.length >= 8) {
                expanded.add(ensureCategoryTag(cleanedLine))
            }
        }

        return deduplicateAndCapFragments(expanded, embedder)
    }

    /**
     * Parses raw LLM output into structured `MemoryOperation` items (`ADD`, `UPDATE`, `DELETE`, `NOOP`).
     * Supports both explicit operation prefixes (`ADD | [PREF] ...`, `UPDATE | old -> [PREF] new`, `DELETE | [FACT] ...`)
     * and standard atomic tagged lines (`[PREF] ...`).
     */
    fun parseMemoryOperations(rawModelOutput: String): List<MemoryOperation> {
        if (rawModelOutput.isBlank()) return emptyList()

        val candidateLines = rawModelOutput
            .replace(Regex("(?i)<think>[\\s\\S]*?</think>|<thought>[\\s\\S]*?</thought>|<\\|channel>thought[\\s\\S]*?<channel\\|>"), "")
            .replace("```", "")
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val operations = mutableListOf<MemoryOperation>()
        for (raw in candidateLines) {
            val withoutBullet = raw.replace(BULLET_PREFIX_REGEX, "").trim()
            if (withoutBullet.isBlank() || isMetaNoise(withoutBullet)) continue

            val opMatch = EXPLICIT_OP_REGEX.find(withoutBullet)
            if (opMatch != null) {
                val opToken = opMatch.groupValues[1].uppercase()
                val remainder = opMatch.groupValues[2].trim()
                val opType = when (opToken) {
                    "ADD" -> OperationType.ADD
                    "UPDATE" -> OperationType.UPDATE
                    "DELETE", "REMOVE" -> OperationType.DELETE
                    "NOOP", "NONE" -> OperationType.NOOP
                    else -> OperationType.ADD
                }

                if (opType == OperationType.NOOP) {
                    operations.add(MemoryOperation(OperationType.NOOP, TAG_FACT, remainder))
                    continue
                }

                // Support `UPDATE | old fact -> [TAG] new fact`
                var targetHint: String? = null
                var payload = remainder
                if (opType == OperationType.UPDATE && remainder.contains("->")) {
                    val parts = remainder.split("->", limit = 2)
                    targetHint = cleanSingleMemoryLine(parts[0]).replace(Regex("^\\[[A-Z]+]\\s*"), "").trim()
                    payload = parts[1].trim()
                }

                val cleanedPayload = cleanSingleMemoryLine(payload)
                if (cleanedPayload.length < 4 || isMetaNoise(cleanedPayload)) continue

                val tagged = ensureCategoryTag(cleanedPayload)
                val (tag, body) = splitTagAndBody(tagged)
                if (body.length < 4) continue

                operations.add(
                    MemoryOperation(
                        type = opType,
                        tag = tag,
                        content = body,
                        targetHint = targetHint
                    )
                )
            } else {
                val cleaned = cleanSingleMemoryLine(withoutBullet)
                if (cleaned.length < 8 || isMetaNoise(cleaned)) continue
                val tagged = ensureCategoryTag(cleaned)
                val (tag, body) = splitTagAndBody(tagged)
                if (body.length < 4) continue
                operations.add(
                    MemoryOperation(
                        type = OperationType.ADD,
                        tag = tag,
                        content = body
                    )
                )
            }
        }
        return operations
    }

    /**
     * Executes the SOTA `ADD` / `UPDATE` / `DELETE` / `NOOP` memory reconciliation state machine
     * over discrete `LtmFactEntity` records using dense embedding cosine similarity + subject/lexical overlap.
     *
     * Preserves bi-temporal provenance by marking superseded or deleted entities with `invalidAt = now`
     * and `supersededById`.
     */
    fun reconcileFactEntities(
        sessionId: String,
        existingActiveFacts: List<LtmFactEntity>,
        rawModelOutput: String,
        now: Long = System.currentTimeMillis(),
        embedder: ((String) -> FloatArray)? = null
    ): ReconciliationResult {
        val parsedOps = parseMemoryOperations(rawModelOutput)
        if (parsedOps.isEmpty()) {
            return ReconciliationResult(
                activeFacts = enforceMemoryCap(existingActiveFacts, now).first,
                invalidatedFacts = emptyList(),
                operations = emptyList()
            )
        }

        val workingActive = existingActiveFacts
            .filter { it.isActive() }
            .map { ensureFactEmbedding(it, embedder) }
            .toMutableList()
        val newlyInvalidated = mutableListOf<LtmFactEntity>()
        val appliedOps = mutableListOf<MemoryOperation>()

        for ((opIdx, op) in parsedOps.withIndex()) {
            val stepTime = now + opIdx
            when (op.type) {
                OperationType.NOOP -> {
                    appliedOps.add(op)
                }

                OperationType.DELETE -> {
                    val deleteLine = op.toTaggedLine()
                    val deleteVec = embedder?.invoke(deleteLine) ?: FloatArray(0)
                    val deleteTokens = extractContentTokens(deleteLine)

                    val matchedIndices = workingActive.indices.filter { idx ->
                        val existing = workingActive[idx]
                        isDeleteMatch(existing, op, deleteTokens, deleteVec)
                    }

                    if (matchedIndices.isNotEmpty()) {
                        for (idx in matchedIndices.reversed()) {
                            val removed = workingActive.removeAt(idx)
                            newlyInvalidated.add(removed.copy(invalidAt = stepTime))
                        }
                        appliedOps.add(op)
                    }
                }

                OperationType.UPDATE -> {
                    val candidateLine = op.toTaggedLine()
                    val candidateVec = embedder?.invoke(candidateLine) ?: FloatArray(0)
                    val candidateTokens = extractContentTokens(candidateLine)

                    val matchIdx = findBestSupersessionTargetIndex(
                        workingActive = workingActive,
                        candidateTag = op.tag,
                        candidateContent = op.content,
                        targetHint = op.targetHint,
                        candidateTokens = candidateTokens,
                        candidateVec = candidateVec,
                        isExplicitUpdate = true
                    )

                    val newFactId = UUID.randomUUID().toString()
                    if (matchIdx >= 0) {
                        val oldFact = workingActive.removeAt(matchIdx)
                        newlyInvalidated.add(
                            oldFact.copy(
                                invalidAt = stepTime,
                                supersededById = newFactId
                            )
                        )
                    }

                    val newEntity = LtmFactEntity(
                        id = newFactId,
                        sessionId = sessionId,
                        tag = op.tag,
                        content = op.content,
                        createdAt = stepTime,
                        validAt = stepTime,
                        invalidAt = null,
                        supersededById = null,
                        accessCount = 0,
                        lastAccessedAt = stepTime,
                        embeddingBlob = LtmFactEntity.fromFloatArray(candidateVec)
                    )
                    workingActive.add(newEntity)
                    appliedOps.add(op)
                }

                OperationType.ADD -> {
                    val candidateLine = op.toTaggedLine()
                    val candidateVec = embedder?.invoke(candidateLine) ?: FloatArray(0)
                    val candidateTokens = extractContentTokens(candidateLine)

                    // 1. Check if already stored identically or near-identically (NOOP)
                    val duplicateIdx = workingActive.indexOfFirst { existing ->
                        isNearExactDuplicate(existing, op.tag, op.content, candidateTokens, candidateVec)
                    }
                    if (duplicateIdx >= 0) {
                        appliedOps.add(op.copy(type = OperationType.NOOP))
                        continue
                    }

                    // 2. Check if this candidate semantically updates or contradicts an older fact (implicit UPDATE)
                    val supersedeIdx = findBestSupersessionTargetIndex(
                        workingActive = workingActive,
                        candidateTag = op.tag,
                        candidateContent = op.content,
                        targetHint = null,
                        candidateTokens = candidateTokens,
                        candidateVec = candidateVec,
                        isExplicitUpdate = false
                    )

                    val newFactId = UUID.randomUUID().toString()
                    if (supersedeIdx >= 0) {
                        val oldFact = workingActive.removeAt(supersedeIdx)
                        newlyInvalidated.add(
                            oldFact.copy(
                                invalidAt = stepTime,
                                supersededById = newFactId
                            )
                        )
                        appliedOps.add(op.copy(type = OperationType.UPDATE, targetHint = oldFact.content))
                    } else {
                        appliedOps.add(op)
                    }

                    val newEntity = LtmFactEntity(
                        id = newFactId,
                        sessionId = sessionId,
                        tag = op.tag,
                        content = op.content,
                        createdAt = stepTime,
                        validAt = stepTime,
                        invalidAt = null,
                        supersededById = null,
                        accessCount = 0,
                        lastAccessedAt = stepTime,
                        embeddingBlob = LtmFactEntity.fromFloatArray(candidateVec)
                    )
                    workingActive.add(newEntity)
                }
            }
        }

        val (cappedActive, evictedByCap) = enforceMemoryCap(workingActive, now + parsedOps.size + 1)
        newlyInvalidated.addAll(evictedByCap)

        return ReconciliationResult(
            activeFacts = cappedActive,
            invalidatedFacts = newlyInvalidated,
            operations = appliedOps
        )
    }

    /**
     * Post-processes raw LLM summarization/distillation output into normalized, deduplicated,
     * one-fact-per-line atomic LTM storage.
     *
     * Executes the `ADD` / `UPDATE` / `DELETE` / `NOOP` reconciliation state machine over `existingLtmFallback`.
     */
    fun normalizeAndDeduplicateLtm(
        rawModelOutput: String,
        existingLtmFallback: String = "",
        embedder: ((String) -> FloatArray)? = null
    ): String {
        val now = System.currentTimeMillis()
        val existingFacts = if (existingLtmFallback.isNotBlank()) {
            splitIntoAtomicFragments(existingLtmFallback, embedder).mapIndexed { idx, line ->
                val vec = embedder?.invoke(line) ?: FloatArray(0)
                LtmFactEntity.fromTaggedLine(
                    sessionId = "fallback",
                    taggedLine = line,
                    now = now - (1000L - idx),
                    embedding = vec
                )
            }
        } else {
            emptyList()
        }

        val parsedOps = parseMemoryOperations(rawModelOutput)
        if (parsedOps.isEmpty()) {
            return existingFacts.joinToString("\n") { it.toTaggedLine() }
        }

        val hasExplicitDeltaOps = parsedOps.any {
            it.type == OperationType.UPDATE || it.type == OperationType.DELETE || it.type == OperationType.NOOP
        }

        // If the model output is a full replacement snapshot (>2 plain lines) and has no explicit delta ops,
        // still preserve existing high-value facts that were not superseded or contradicted.
        val baseFacts = if (existingFacts.isNotEmpty() && (hasExplicitDeltaOps || parsedOps.size <= 6)) {
            existingFacts
        } else if (existingFacts.isNotEmpty()) {
            existingFacts
        } else {
            emptyList()
        }

        val result = reconcileFactEntities(
            sessionId = "fallback",
            existingActiveFacts = baseFacts,
            rawModelOutput = rawModelOutput,
            now = now,
            embedder = embedder
        )
        return result.toFormattedMemoryString()
    }

    private fun ensureFactEmbedding(
        fact: LtmFactEntity,
        embedder: ((String) -> FloatArray)?
    ): LtmFactEntity {
        if (embedder == null || fact.embeddingBlob.isNotEmpty()) return fact
        val vec = embedder.invoke(fact.toTaggedLine())
        return if (vec.isNotEmpty()) {
            fact.copy(embeddingBlob = LtmFactEntity.fromFloatArray(vec))
        } else {
            fact
        }
    }

    private fun isNearExactDuplicate(
        existing: LtmFactEntity,
        candidateTag: String,
        candidateContent: String,
        candidateTokens: Set<String>,
        candidateVec: FloatArray
    ): Boolean {
        if (existing.content.equals(candidateContent, ignoreCase = true)) return true
        val existingTokens = extractContentTokens(existing.content)
        val hasPolarityConflict = hasOppositePolarity(existing.content, candidateContent)
        if (hasPolarityConflict) return false

        if (existingTokens.isNotEmpty() && existingTokens == candidateTokens && existing.tag == candidateTag) {
            return true
        }

        val existingVec = existing.toFloatArray()
        if (candidateVec.isNotEmpty() && existingVec.isNotEmpty()) {
            val cos = cosineSimilarity(candidateVec, existingVec)
            val lexicalJaccard = jaccardSimilarity(candidateTokens, existingTokens)
            if (cos >= SEMANTIC_NOOP_COSINE_THRESHOLD &&
                lexicalJaccard >= 0.80 &&
                !hasNumericOrIdentifierConflict(existing.content, candidateContent)
            ) {
                return true
            }
        }
        return false
    }

    private fun isDeleteMatch(
        existing: LtmFactEntity,
        deleteOp: MemoryOperation,
        deleteTokens: Set<String>,
        deleteVec: FloatArray
    ): Boolean {
        val existingLower = existing.content.lowercase()
        val targetLower = deleteOp.content.lowercase()
        if (existingLower == targetLower || existingLower.contains(targetLower) || targetLower.contains(existingLower)) {
            return true
        }

        val existingTokens = extractContentTokens(existing.content)
        val jaccard = jaccardSimilarity(deleteTokens, existingTokens)
        val containment = containmentSimilarity(deleteTokens, existingTokens)
        if (jaccard >= 0.50 || containment >= 0.72) {
            return true
        }

        val existingVec = existing.toFloatArray()
        if (deleteVec.isNotEmpty() && existingVec.isNotEmpty()) {
            val cos = cosineSimilarity(deleteVec, existingVec)
            if (cos >= SEMANTIC_DELETE_COSINE_THRESHOLD) {
                return true
            }
        }
        return false
    }

    private fun findBestSupersessionTargetIndex(
        workingActive: List<LtmFactEntity>,
        candidateTag: String,
        candidateContent: String,
        targetHint: String?,
        candidateTokens: Set<String>,
        candidateVec: FloatArray,
        isExplicitUpdate: Boolean
    ): Int {
        var bestIdx = -1
        var bestScore = 0.0

        val hintTokens = targetHint?.let { extractContentTokens(it) }.orEmpty()
        val hintLower = targetHint?.lowercase()?.trim()

        for ((idx, existing) in workingActive.withIndex()) {
            val existingTokens = extractContentTokens(existing.content)
            val existingLower = existing.content.lowercase()

            // 1. If explicit targetHint was provided (e.g. `UPDATE | old -> new`), check hint match first
            if (!hintLower.isNullOrBlank()) {
                if (existingLower.contains(hintLower) || hintLower.contains(existingLower)) {
                    return idx
                }
                val hintJaccard = jaccardSimilarity(hintTokens, existingTokens)
                val hintContainment = containmentSimilarity(hintTokens, existingTokens)
                if (hintJaccard >= 0.45 || hintContainment >= 0.70) {
                    return idx
                }
            }

            // 2. Dense Embedding Cosine Similarity check
            val existingVec = existing.toFloatArray()
            val cosine = if (candidateVec.isNotEmpty() && existingVec.isNotEmpty()) {
                cosineSimilarity(candidateVec, existingVec).toDouble()
            } else {
                0.0
            }

            // 3. Lexical Jaccard & Containment check
            val jaccard = jaccardSimilarity(candidateTokens, existingTokens)
            val containment = containmentSimilarity(candidateTokens, existingTokens)

            // 4. Subject-Attribute / Polarity Conflict check (e.g., same preference slot or antonym shift)
            val subjectConflictScore = computeSubjectAttributeConflictScore(
                existingTag = existing.tag,
                existingContent = existing.content,
                candidateTag = candidateTag,
                candidateContent = candidateContent
            )

            val cosineThreshold = if (isExplicitUpdate) {
                if (existing.tag == candidateTag) 0.68 else 0.75
            } else {
                if (existing.tag == candidateTag) SEMANTIC_UPDATE_COSINE_THRESHOLD.toDouble() else 0.84
            }

            val jaccardThreshold = if (isExplicitUpdate) 0.48 else 0.62
            val containmentThreshold = if (isExplicitUpdate) 0.70 else 0.80

            val qualifiesByCosine = cosine >= cosineThreshold
            val qualifiesByLexical = jaccard >= jaccardThreshold || containment >= containmentThreshold
            val qualifiesBySubjectConflict = subjectConflictScore >= 0.75

            if (qualifiesByCosine || qualifiesByLexical || qualifiesBySubjectConflict) {
                val combinedScore = maxOf(cosine, jaccard, containment * 0.9, subjectConflictScore)
                if (combinedScore > bestScore) {
                    bestScore = combinedScore
                    bestIdx = idx
                }
            }
        }

        return bestIdx
    }

    /**
     * Detects when two facts share the same subject/attribute slot (e.g., theme preference, residence,
     * active device, programming language) or flip polarity (`prefers` vs `dislikes`/`stopped`),
     * even when their target nouns differ.
     */
    internal fun computeSubjectAttributeConflictScore(
        existingTag: String,
        existingContent: String,
        candidateTag: String,
        candidateContent: String
    ): Double {
        val normA = existingContent.lowercase().trim()
        val normB = candidateContent.lowercase().trim()

        // Check shared semantic slot groups (theme/mode, location/city, device/phone, editor/ide, drink/diet)
        for (slotGroup in SEMANTIC_SLOT_GROUPS) {
            val aMatchesSlot = slotGroup.any { kw -> normA.contains(kw) }
            val bMatchesSlot = slotGroup.any { kw -> normB.contains(kw) }
            if (aMatchesSlot && bMatchesSlot && existingTag == candidateTag) {
                return 0.82
            }
        }

        // Check shared prefix frame (first 3 content words match, e.g. "user is testing on ...")
        val wordsA = normA.split(Regex("[^a-z0-9_.]+")).filter { it.length >= 2 }
        val wordsB = normB.split(Regex("[^a-z0-9_.]+")).filter { it.length >= 2 }
        if (wordsA.size >= 4 && wordsB.size >= 4) {
            if (wordsA.take(3) == wordsB.take(3)) {
                return 0.85
            }
        }

        // Check polarity reversal on shared core nouns (e.g. "User likes dairy milk" vs "User stopped drinking dairy milk")
        val tokensA = extractContentTokens(normA)
        val tokensB = extractContentTokens(normB)
        if (hasOppositePolarity(normA, normB) && jaccardSimilarity(tokensA, tokensB) >= 0.35) {
            return 0.88
        }

        return 0.0
    }

    private fun hasOppositePolarity(a: String, b: String): Boolean {
        val negRegex = Regex("\\b(?:not|never|no\\s+longer|stopped|dislikes?|hates?|avoid|dropped|switched\\s+from)\\b", RegexOption.IGNORE_CASE)
        return negRegex.containsMatchIn(a) != negRegex.containsMatchIn(b)
    }

    private fun hasNumericOrIdentifierConflict(a: String, b: String): Boolean {
        val numRegex = Regex("\\b(?:v?\\d+(?:\\.\\d+)*[a-z]?|[a-z]+\\d+[a-z]*)\\b", RegexOption.IGNORE_CASE)
        val numsA = numRegex.findAll(a.lowercase()).map { it.value }.toSet()
        val numsB = numRegex.findAll(b.lowercase()).map { it.value }.toSet()
        return numsA.isNotEmpty() && numsB.isNotEmpty() && numsA != numsB
    }

    internal fun cosineSimilarity(v1: FloatArray, v2: FloatArray): Float {
        if (v1.isEmpty() || v2.isEmpty() || v1.size != v2.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in v1.indices) {
            dot += v1[i] * v2[i]
            normA += v1[i] * v1[i]
            normB += v2[i] * v2[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-6f) dot / denom else 0f
    }

    private fun enforceMemoryCap(
        activeFacts: List<LtmFactEntity>,
        now: Long
    ): Pair<List<LtmFactEntity>, List<LtmFactEntity>> {
        if (activeFacts.size <= MAX_ATOMIC_MEMORIES) {
            return activeFacts to emptyList()
        }

        val prefs = activeFacts.filter { it.tag == TAG_PREF }.takeLast(10)
        val remainingSlots = (MAX_ATOMIC_MEMORIES - prefs.size).coerceAtLeast(1)
        val others = activeFacts.filterNot { it.tag == TAG_PREF }.takeLast(remainingSlots)
        val keptIds = (prefs + others).takeLast(MAX_ATOMIC_MEMORIES).map { it.id }.toSet()

        val kept = activeFacts.filter { it.id in keptIds }
        val evicted = activeFacts.filterNot { it.id in keptIds }.map { it.copy(invalidAt = now) }
        return kept to evicted
    }

    private fun splitTagAndBody(taggedLine: String): Pair<String, String> {
        for (tag in VALID_TAGS) {
            if (taggedLine.startsWith(tag, ignoreCase = true)) {
                val body = taggedLine.substring(tag.length).trimStart(':', '-', ' ')
                return tag to body
            }
        }
        return TAG_FACT to taggedLine
    }

    private fun cleanSingleMemoryLine(raw: String): String {
        var text = raw.trim()
        text = text.replace(BULLET_PREFIX_REGEX, "").trim()
        // Strip markdown bold around tags like **[FACT]** -> [FACT]
        text = text.replace(Regex("^\\*\\*(\\[[A-Z]+])\\*\\*\\s*"), "$1 ")
        text = text.replace(Regex("^\\*\\*([A-Za-z ]+):\\*\\*\\s*"), "$1: ")
        if (text.length > MAX_MEMORY_LINE_CHARS) {
            text = text.take(MAX_MEMORY_LINE_CHARS - 1).trimEnd() + "…"
        }
        return text
    }

    private fun isMetaNoise(line: String): Boolean {
        val lower = line.lowercase()
        if (META_PREFIX_REGEX.matches(lower)) return true
        if (lower.startsWith("existing memory") || lower.startsWith("new conversation")) return true
        if (lower == "none" || lower == "n/a" || lower == "noop" || lower.contains("no new facts")) return true
        return false
    }

    /**
     * Infers a semantic tag (`[PREF]`, `[PROJECT]`, `[GOAL]`, `[FACT]`) if the line doesn't already start with one.
     */
    internal fun ensureCategoryTag(line: String): String {
        for (tag in VALID_TAGS) {
            if (line.startsWith(tag, ignoreCase = true)) {
                val body = line.substring(tag.length).trimStart(':', '-', ' ')
                return "$tag $body"
            }
        }
        val lower = line.lowercase()
        val inferredTag = when {
            lower.contains("prefer") || lower.contains("likes ") || lower.contains("wants ") ||
                lower.contains("style") || lower.contains("theme") || lower.contains("mode") ||
                lower.contains("always ") || lower.contains("never ") -> TAG_PREF
            lower.contains("project") || lower.contains("repo") || lower.contains("app ") ||
                lower.contains("file") || lower.contains("kotlin") || lower.contains("android") ||
                lower.contains("architecture") || lower.contains("workspace") -> TAG_PROJECT
            lower.contains("goal") || lower.contains("working on") || lower.contains("building") ||
                lower.contains("todo") || lower.contains("next step") || lower.contains("plan") -> TAG_GOAL
            else -> TAG_FACT
        }
        return "$inferredTag $line"
    }

    /**
     * Deduplicates and resolves superseding facts.
     * Newer entries (later in the list) supersede older entries via embedding cosine similarity (>= 0.78),
     * subject-attribute conflict detection, or lexical overlap (>= 0.62 Jaccard / >= 0.80 Containment).
     */
    internal fun deduplicateAndCapFragments(
        fragments: List<String>,
        embedder: ((String) -> FloatArray)? = null
    ): List<String> {
        if (fragments.isEmpty()) return emptyList()

        val result = mutableListOf<String>()
        val resultTokenSets = mutableListOf<Set<String>>()
        val resultVectors = mutableListOf<FloatArray>()

        // Iterate from newest to oldest so newer facts supersede older conflicting/duplicate facts
        for (i in fragments.indices.reversed()) {
            val candidate = fragments[i].trim()
            if (candidate.isBlank()) continue
            val tokens = extractContentTokens(candidate)
            if (tokens.isEmpty()) continue
            val vec = embedder?.invoke(candidate) ?: FloatArray(0)
            val (candTag, candBody) = splitTagAndBody(ensureCategoryTag(candidate))

            val isDuplicateOrSuperseded = result.indices.any { keptIdx ->
                val keptLine = result[keptIdx]
                val keptTokens = resultTokenSets[keptIdx]
                val keptVec = resultVectors[keptIdx]
                val (keptTag, keptBody) = splitTagAndBody(keptLine)

                val lexicalMatch = jaccardSimilarity(tokens, keptTokens) >= 0.62 ||
                    containmentSimilarity(tokens, keptTokens) >= 0.80
                val semanticMatch = vec.isNotEmpty() && keptVec.isNotEmpty() &&
                    cosineSimilarity(vec, keptVec) >= SEMANTIC_UPDATE_COSINE_THRESHOLD
                val slotConflict = computeSubjectAttributeConflictScore(keptTag, keptBody, candTag, candBody) >= 0.75

                lexicalMatch || semanticMatch || slotConflict
            }

            if (!isDuplicateOrSuperseded) {
                result.add(0, ensureCategoryTag(candidate))
                resultTokenSets.add(0, tokens)
                resultVectors.add(0, vec)
            }
        }

        return if (result.size > MAX_ATOMIC_MEMORIES) {
            val prefs = result.filter { it.startsWith(TAG_PREF) }.takeLast(10)
            val others = result.filterNot { it.startsWith(TAG_PREF) }
                .takeLast((MAX_ATOMIC_MEMORIES - prefs.size).coerceAtLeast(1))
            (prefs + others).takeLast(MAX_ATOMIC_MEMORIES)
        } else {
            result
        }
    }

    internal fun extractContentTokens(text: String): Set<String> {
        val withoutTag = text.replace(Regex("^\\[[A-Z]+]\\s*"), "")
        return withoutTag.lowercase()
            .split(Regex("[^a-z0-9_.]+"))
            .map { it.trim('.') }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toSet()
    }

    internal fun jaccardSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var intersection = 0
        for (token in a) {
            if (token in b) intersection++
        }
        val union = a.size + b.size - intersection
        return if (union > 0) intersection.toDouble() / union else 0.0
    }

    internal fun containmentSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var intersection = 0
        for (token in a) {
            if (token in b) intersection++
        }
        val minSize = min(a.size, b.size)
        return if (minSize > 0) intersection.toDouble() / minSize else 0.0
    }

    /**
     * Builds the prompt for initial Episodic-to-Semantic Memory Extraction (`summarizeInternal`).
     */
    fun buildInitialExtractionPrompt(conversationSegment: String): String = """
        [REASONING MODE DISABLED: Output only the atomic facts directly without any thinking preamble or reasoning tokens.]

        Extract durable Long-Term Memory facts from the conversation below.
        Output ONLY atomic facts, ONE per line, prefixed with one of these operation + category tags:
        ADD | [PREF] User preferences, coding style, formatting rules, or constraints.
        ADD | [PROJECT] Technical stack, file names, architecture, or codebase details.
        ADD | [GOAL] Ongoing tasks, objectives, or decisions made.
        ADD | [FACT] Key personal, domain, or reference facts stated by the user.

        RULES:
        - Output 1 fact per line. Do NOT write introductory or concluding text.
        - Ignore greetings, transient errors, or generic assistant explanations.
        - Keep each line under 25 words and preserve exact identifiers/filenames.

        CONVERSATION:
        $conversationSegment

        ATOMIC LONG-TERM MEMORY OPERATIONS:
    """.trimIndent()

    fun buildBudgetedInitialExtractionPrompt(
        conversationSegment: String,
        maxTokens: Int,
        estimateTokens: (String) -> Int
    ): String {
        val fittedSegment = fitRecentTextToPromptBudget(
            text = conversationSegment,
            promptTokenBudget = maxTokens,
            estimateTokens = estimateTokens,
            promptBuilder = ::buildInitialExtractionPrompt
        )
        return buildInitialExtractionPrompt(fittedSegment)
    }

    /**
     * Builds the prompt for Recursive Memory Consolidation & Supersession (`distillMemoryInternal`)
     * using lightweight `ADD` / `UPDATE` / `DELETE` operations.
     */
    fun buildConsolidationPrompt(existingMemory: String, newSegment: String): String = """
        [REASONING MODE DISABLED: Output only the memory operations directly without any thinking preamble or reasoning tokens.]

        Reconcile the EXISTING MEMORY with the NEW CONVERSATION using lightweight memory operations.
        Every line must use one of these formats with a category tag ([PREF], [PROJECT], [GOAL], or [FACT]):
        - ADD | [TAG] <new durable fact not in existing memory>
        - UPDATE | <old fact snippet> -> [TAG] <updated/refined fact that replaces it>
        - DELETE | [TAG] <existing fact that was directly contradicted or invalidated>

        RULES:
        1. Output ONLY the reconciliation lines (one per line, max 15 lines, no preamble).
        2. Do not repeat unchanged existing facts. They remain active automatically.
        3. Preserve exact filenames, versions, and technical identifiers.

        EXISTING MEMORY:
        $existingMemory

        NEW CONVERSATION:
        $newSegment

        MEMORY RECONCILIATION OPERATIONS:
    """.trimIndent()

    /**
     * Fits the memory reconciliation prompt to the active model's available input tokens.
     * Recent conversation text gets first claim on context; ranked memory facts are then packed
     * whole, in relevance order, without splitting identifiers or individual facts.
     */
    fun buildBudgetedConsolidationPrompt(
        rankedExistingFacts: List<String>,
        newSegment: String,
        maxTokens: Int,
        estimateTokens: (String) -> Int
    ): String {
        if (maxTokens <= 0) return buildConsolidationPrompt("", "")

        val segmentBudget = (maxTokens * 0.70).toInt().coerceAtLeast(1)
        val fittedSegment = fitRecentTextToPromptBudget(
            text = newSegment,
            promptTokenBudget = segmentBudget,
            estimateTokens = estimateTokens,
            promptBuilder = { segment -> buildConsolidationPrompt("", segment) }
        )
        val selectedFacts = mutableListOf<String>()

        for (fact in rankedExistingFacts) {
            val normalizedFact = fact.trim()
            if (normalizedFact.isBlank()) continue
            val candidateFacts = (selectedFacts + normalizedFact).joinToString("\n")
            val candidatePrompt = buildConsolidationPrompt(candidateFacts, fittedSegment)
            if (estimateTokens(candidatePrompt).coerceAtLeast(0) <= maxTokens) {
                selectedFacts.add(normalizedFact)
            }
        }

        val prompt = buildConsolidationPrompt(selectedFacts.joinToString("\n"), fittedSegment)
        if (estimateTokens(prompt).coerceAtLeast(0) <= maxTokens) return prompt

        // Defensive fallback for a non-monotonic tokenizer: omit optional memory facts and
        // reclaim the space for the newest conversation text.
        val recentOnlySegment = fitRecentTextToPromptBudget(
            text = newSegment,
            promptTokenBudget = maxTokens,
            estimateTokens = estimateTokens,
            promptBuilder = { segment -> buildConsolidationPrompt("", segment) }
        )
        return buildConsolidationPrompt("", recentOnlySegment)
    }

    private fun fitRecentTextToPromptBudget(
        text: String,
        promptTokenBudget: Int,
        estimateTokens: (String) -> Int,
        promptBuilder: (String) -> String
    ): String {
        if (text.isBlank()) return text
        if (estimateTokens(promptBuilder(text)).coerceAtLeast(0) <= promptTokenBudget) {
            return text
        }

        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            val candidate = "[Earlier conversation omitted]\n" + text.takeLast(mid)
            if (estimateTokens(promptBuilder(candidate)).coerceAtLeast(0) <= promptTokenBudget) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        return if (low == 0) "" else "[Earlier conversation omitted]\n" + text.takeLast(low)
    }

    /**
     * Small-to-Big Episodic Chat Recall:
     * Groups older session messages (outside the active sliding window) into self-contained
     * `[User -> Assistant]` episodic exchange windows so RAG can retrieve specific past discussions,
     * code snippets, or decisions that were not distilled into semantic LTM.
     */
    fun buildEpisodicExchangeChunks(
        allMessagesChronological: List<ChatMessage>,
        seededMessageCount: Int,
        excludeMsgId: String? = null,
        maxSnippetChars: Int = 360
    ): List<String> {
        if (allMessagesChronological.size <= seededMessageCount) return emptyList()
        val olderMessages = allMessagesChronological
            .dropLast(seededMessageCount.coerceAtLeast(0))
            .filter { it.id != excludeMsgId && it.text.isNotBlank() }

        if (olderMessages.isEmpty()) return emptyList()

        val episodes = mutableListOf<String>()
        var i = 0
        while (i < olderMessages.size) {
            val current = olderMessages[i]
            if (current.role == MessageRole.USER) {
                val userSnippet = current.text.trim().replace(Regex("\\s+"), " ").take(maxSnippetChars / 2)
                val next = olderMessages.getOrNull(i + 1)
                if (next != null && next.role == MessageRole.ASSISTANT) {
                    val assistantSnippet = next.text.trim().replace(Regex("\\s+"), " ").take(maxSnippetChars / 2)
                    episodes.add("User asked: \"$userSnippet\" -> Assistant answered: \"$assistantSnippet\"")
                    i += 2
                    continue
                } else {
                    episodes.add("User noted: \"$userSnippet\"")
                }
            } else {
                val assistantSnippet = current.text.trim().replace(Regex("\\s+"), " ").take(maxSnippetChars)
                episodes.add("Earlier assistant response: \"$assistantSnippet\"")
            }
            i++
        }
        return episodes
    }

    private val SEMANTIC_SLOT_GROUPS = listOf(
        setOf("dark mode", "light mode", "obsidian", "theme", "color scheme", "amoled", "day mode", "night mode"),
        setOf("lives in", "moved to", "based in", "relocated to", "resides in"),
        setOf("testing on", "primary device", "phone is", "handset is"),
        setOf("favorite drink", "drinks ", "coffee", "oat milk", "dairy milk", "espresso")
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "what", "where",
        "when", "how", "why", "who", "are", "was", "were", "can", "could",
        "would", "should", "into", "about", "there", "their", "have", "has",
        "user", "assistant", "prefers", "using"
    )
}
