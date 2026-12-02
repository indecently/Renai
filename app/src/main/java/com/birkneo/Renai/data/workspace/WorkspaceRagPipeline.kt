package com.birkneo.Renai.data.workspace

import com.birkneo.Renai.ai.EmbeddingInference
import com.birkneo.Renai.data.dao.WorkspaceRagDao
import com.birkneo.Renai.data.entity.WorkspaceChunkEntity
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.EmbeddingType
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.TextRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Collections
import kotlin.math.ln
import kotlin.math.min

/**
 * Represents a semantically and lexically indexed chunk of workspace code.
 */
data class CodeChunk(
    val filePath: String,
    val startLine: Int,
    val endLine: Int,
    val content: String,
    val headerHint: String? = null,
    val matchStartLine: Int? = null,
    val matchEndLine: Int? = null
) {
    fun toPromptSection(maxChars: Int = Int.MAX_VALUE): String {
        if (maxChars <= 0) return ""

        fun render(sectionStartLine: Int, displayedEndLine: Int, content: String): String = buildString {
            append("--- [File: ").append(filePath).append(" | Lines: ").append(sectionStartLine).append("-").append(displayedEndLine)
            if (!headerHint.isNullOrBlank()) {
                append(" | ").append(headerHint)
            }
            append("] ---\n")
            append(content.trimEnd())
            append("\n")
        }

        val fullSection = render(startLine, endLine, content)
        if (fullSection.length <= maxChars) return fullSection

        val lines = content.trimEnd().lines()
        val matchStart = matchStartLine?.let { (it - startLine).coerceIn(0, lines.lastIndex) }
        val matchEnd = matchEndLine?.let { (it - startLine).coerceIn(matchStart ?: 0, lines.lastIndex) }

        for (lineCount in lines.size downTo 1) {
            val excerptStartIdx = when {
                matchStart == null || matchEnd == null -> 0
                matchEnd - matchStart + 1 <= lineCount -> {
                    val extraBefore = (lineCount - (matchEnd - matchStart + 1)) / 2
                    val minimumStart = (matchEnd - lineCount + 1).coerceAtLeast(0)
                    val maximumStart = matchStart.coerceAtMost(lines.size - lineCount)
                    (matchStart - extraBefore).coerceIn(minimumStart, maximumStart)
                }
                else -> (matchStart + (matchEnd - matchStart + 1 - lineCount) / 2)
                    .coerceIn(0, lines.size - lineCount)
            }
            val excerptEndIdx = (excerptStartIdx + lineCount - 1).coerceAtMost(lines.lastIndex)
            val excerptContent = buildString {
                if (excerptStartIdx > 0) {
                    append("// ... [").append(excerptStartIdx).append(" earlier source lines omitted]\n")
                }
                append(lines.subList(excerptStartIdx, excerptEndIdx + 1).joinToString("\n"))
                val omittedAfter = lines.size - excerptEndIdx - 1
                if (omittedAfter > 0) {
                    append("\n// ... [").append(omittedAfter).append(" more source lines omitted]")
                }
            }
            val excerptStartLine = startLine + excerptStartIdx
            val excerptEndLine = startLine + excerptEndIdx
            val excerpt = render(excerptStartLine, excerptEndLine, excerptContent)
            if (excerpt.length <= maxChars) return excerpt
        }
        return ""
    }
}

internal data class WorkspaceChunkIndex(
    val chunksByKey: LinkedHashMap<String, CodeChunk>,
    val contentHashByKey: HashMap<String, String>,
    val legacyKeyByChunkKey: HashMap<String, String>
)

/**
 * Dedicated Workspace Hybrid RAG Pipeline (SQLite FTS5 + Dense Vector Embeddings + RRF).
 *
 * Separates workspace code indexing from conversational LTM RAG, combining:
 * 1. Persistent Room/SQLite vector caching (`workspace_chunks` BLOBs keyed by SHA-256 content hash)
 * 2. SQLite FTS5 (`workspace_files_fts5` with `bm25()`) & Room `@Fts4` lexical keyword matching
 * 3. MediaPipe `TextEmbedder` dense semantic retrieval (`CODE_RETRIEVAL`)
 * 4. Reciprocal Rank Fusion (RRF) with relevance thresholding
 */
class WorkspaceRagPipeline(
    private val embeddingInference: EmbeddingInference? = null,
    private val workspaceRagDao: WorkspaceRagDao? = null
) {

    companion object {
        const val EXTENDED_CONTEXT_HEADING =
            "EXTENDED WORKSPACE CONTEXT (Hybrid FTS5 + Small-to-Big Semantic RAG):\n"
        private const val RRF_K = 60.0
        private const val SPARSE_WEIGHT = 1.15
        private const val DENSE_WEIGHT = 1.0
        private const val MIN_SEMANTIC_SIMILARITY = 0.22f
        private const val STALE_KEY_DELETE_BATCH_SIZE = 400
    }

    // In-memory L1 cache backed by persistent Room L2 vector cache
    private val workspaceEmbeddingCache = Collections.synchronizedMap(
        LinkedHashMap<String, FloatArray>(512, 0.75f, true)
    )

    /**
     * Chunks workspace files into overlapping windows with line tracking and signature detection.
     */
    fun chunkFile(file: WorkspaceFile, windowSize: Int = 25, overlap: Int = 5): List<CodeChunk> {
        val lines = file.content.lines()
        if (lines.isEmpty()) return emptyList()

        if (lines.size <= windowSize) {
            val hint = findHeaderHint(lines)
            return listOf(
                CodeChunk(
                    filePath = file.path,
                    startLine = 1,
                    endLine = lines.size,
                    content = file.content,
                    headerHint = hint
                )
            )
        }

        val chunks = mutableListOf<CodeChunk>()
        var startIdx = 0
        val step = (windowSize - overlap).coerceAtLeast(1)
        var lastKnownSymbol: String? = null

        while (startIdx < lines.size) {
            val endIdx = min(startIdx + windowSize, lines.size)
            val chunkLines = lines.subList(startIdx, endIdx)
            val chunkContent = chunkLines.joinToString("\n")
            val detectedHint = findHeaderHint(chunkLines)
            if (detectedHint != null) {
                lastKnownSymbol = detectedHint
            }

            chunks.add(
                CodeChunk(
                    filePath = file.path,
                    startLine = startIdx + 1,
                    endLine = endIdx,
                    content = chunkContent,
                    headerHint = detectedHint ?: lastKnownSymbol
                )
            )

            if (endIdx >= lines.size) break
            startIdx += step
        }

        return chunks
    }

    private fun findHeaderHint(lines: List<String>): String? {
        val declarationRegex = Regex(
            "^(?:(?:public|private|protected|internal|suspend|data|open|abstract|sealed|inline|override)\\s+)*(?:class|interface|object|fun|def|struct|enum)\\s+([a-zA-Z0-9_]+)"
        )
        for (line in lines) {
            val trimmed = line.trim()
            val match = declarationRegex.find(trimmed)
            if (match != null) {
                return match.value.take(40)
            }
        }
        return null
    }

    /**
     * Executes Hybrid Search (SQLite FTS5 BM25 + Dense Vector Similarity + Reciprocal Rank Fusion +
     * Maximal Marginal Relevance + Small-to-Big Parent Context Expansion & Adjacent Merging)
     * across workspace files, returning the top-k most relevant, non-overlapping code chunks.
     */
    suspend fun retrieveExtendedContext(
        query: String,
        files: List<WorkspaceFile>,
        topK: Int = 3,
        excludedFilePaths: Set<String> = emptySet(),
        minSemanticScore: Float = MIN_SEMANTIC_SIMILARITY,
        enableParentExpansion: Boolean = true,
        parentMarginLines: Int = 8,
        maxParentSpanLines: Int = 55
    ): List<CodeChunk> = withContext(Dispatchers.Default) {
        if (query.isBlank() || files.isEmpty() || topK <= 0) return@withContext emptyList()

        val candidateFiles = files.filter { it.path !in excludedFilePaths }
        if (candidateFiles.isEmpty()) return@withContext emptyList()

        val projectId = candidateFiles.firstOrNull()?.projectId?.ifBlank { "default" } ?: "default"
        val fileByPath = candidateFiles.associateBy { it.path }

        // 1. Chunk candidate files into granular child windows and build deterministic keys
        val allChunks = candidateFiles.flatMap { chunkFile(it) }.map { markQueryMatchLine(it, query) }
        if (allChunks.isEmpty()) return@withContext emptyList()

        val index = buildChunkIndex(projectId, allChunks)
        val chunkByKey = index.chunksByKey
        val hashByKey = index.contentHashByKey

        // 2. Sync chunks & persistent vectors with Room / SQLite FTS5
        val persistedVectors = syncAndLoadPersistentChunks(
            projectId = projectId,
            chunkByKey = chunkByKey,
            hashByKey = hashByKey,
            legacyKeyByChunkKey = index.legacyKeyByChunkKey
        )

        // 3. Branch A: Sparse Lexical Search (SQLite FTS5 BM25 + In-Memory BM25 Enrichment)
        val sparseRankedKeys = performSparseLexicalSearch(
            projectId = projectId,
            query = query,
            chunkByKey = chunkByKey,
            limit = (topK * 4).coerceAtLeast(12)
        )

        // 4. Branch B: Dense Semantic Vector Search
        val denseRankedKeys = performDenseVectorSearch(
            query = query,
            chunkByKey = chunkByKey,
            persistedVectors = persistedVectors,
            minSemanticScore = minSemanticScore,
            limit = (topK * 4).coerceAtLeast(12)
        )

        // 5. Reciprocal Rank Fusion (RRF) + MMR Diversity Selection
        val fusedChunks = fuseRankingsRrf(
            sparseKeys = sparseRankedKeys,
            denseKeys = denseRankedKeys,
            chunkByKey = chunkByKey,
            topK = (topK * 2).coerceAtLeast(topK)
        )

        val baseSelected = if (fusedChunks.isNotEmpty()) {
            selectDiverseChunksMmr(fusedChunks, topK = topK)
        } else {
            val fallback = sparseRankedKeys.mapNotNull { chunkByKey[it] }
            selectDiverseChunksMmr(fallback, topK = topK)
        }

        // 6. Small-to-Big (Parent-Child) Context Expansion & Adjacent Chunk Merging
        val result = if (enableParentExpansion) {
            expandAndMergeParentContexts(
                chunks = baseSelected,
                fileByPath = fileByPath,
                marginLines = parentMarginLines,
                maxSpanLines = maxParentSpanLines,
                topK = topK
            )
        } else {
            mergeOverlappingChunks(baseSelected).take(topK)
        }
        result
    }

    /**
     * Explains workspace hybrid retrieval (FTS5/FTS4 sparse + dense + RRF + MMR) for debuggers.
     */
    suspend fun explainRetrieve(
        query: String,
        files: List<WorkspaceFile>,
        topK: Int = 3
    ): com.birkneo.Renai.debug.DebugRagBreakdown = withContext(Dispatchers.Default) {
        val started = System.currentTimeMillis()
        if (query.isBlank() || files.isEmpty()) {
            return@withContext com.birkneo.Renai.debug.DebugRagBreakdown(
                source = "workspace_rag",
                query = query,
                timestampMs = System.currentTimeMillis(),
                retrievalMode = embeddingInference?.getRetrievalModeDescription() ?: "Lexical Only",
                semanticVerified = embeddingInference?.isSemanticVerified == true,
                fts5Available = com.birkneo.Renai.data.database.ChatDatabase.isFts5Available &&
                    !com.birkneo.Renai.debug.DebugFaultHooks.shouldForceFts5Unavailable(),
                durationMs = 0L
            )
        }
        val projectId = files.firstOrNull()?.projectId?.ifBlank { "default" } ?: "default"
        val allChunks = files.flatMap { chunkFile(it) }.map { markQueryMatchLine(it, query) }
        val index = buildChunkIndex(projectId, allChunks)
        val chunkByKey = index.chunksByKey
        val persistedVectors = syncAndLoadPersistentChunks(
            projectId = projectId,
            chunkByKey = chunkByKey,
            hashByKey = index.contentHashByKey,
            legacyKeyByChunkKey = index.legacyKeyByChunkKey
        )
        val limit = (topK * 4).coerceAtLeast(12)
        val sparseKeys = performSparseLexicalSearch(projectId, query, chunkByKey, limit)
        val denseKeys = performDenseVectorSearch(query, chunkByKey, persistedVectors, MIN_SEMANTIC_SIMILARITY, limit)
        val selectedChunks = retrieveExtendedContext(query, files, topK = topK)
        val selectedKeys = selectedChunks.map { "${it.filePath}:${it.startLine}" }.toSet()

        val rrfMap = HashMap<String, Double>()
        sparseKeys.forEachIndexed { idx, key ->
            rrfMap[key] = (rrfMap[key] ?: 0.0) + (SPARSE_WEIGHT / (RRF_K + idx + 1))
        }
        denseKeys.forEachIndexed { idx, key ->
            rrfMap[key] = (rrfMap[key] ?: 0.0) + (DENSE_WEIGHT / (RRF_K + idx + 1))
        }
        val bm25Ranked = computeInMemoryBm25Ranking(query, chunkByKey, limit)
        val bm25RankIndex = bm25Ranked.withIndex().associate { it.value to (1f - (it.index.toFloat() / bm25Ranked.size.coerceAtLeast(1))) }

        val candidates = chunkByKey.entries.mapNotNull { (key, chunk) ->
            val rrf = rrfMap[key] ?: 0.0
            val bm25 = bm25RankIndex[key] ?: 0f
            if (rrf == 0.0 && bm25 == 0f) return@mapNotNull null
            val selected = selectedChunks.any { sel ->
                sel.filePath == chunk.filePath &&
                    chunk.startLine >= sel.startLine && chunk.endLine <= sel.endLine
            }
            com.birkneo.Renai.debug.DebugRagCandidateScore(
                id = key,
                label = "${chunk.filePath}:${chunk.startLine}-${chunk.endLine} (${chunk.headerHint ?: "block"})",
                lexicalBm25 = bm25,
                ftsScore = sparseKeys.indexOf(key).takeIf { it >= 0 }?.let { 1f / (it + 1) },
                rrfScore = rrf.toFloat(),
                mmrScore = rrf.toFloat(),
                selected = selected,
                rejectionReason = if (selected || selectedKeys.isEmpty()) null else "Outranked or deduplicated by MMR"
            )
        }.sortedByDescending { if (it.selected) 1f + it.rrfScore else it.rrfScore }

        com.birkneo.Renai.debug.DebugRagBreakdown(
            source = "workspace_rag",
            query = query,
            timestampMs = System.currentTimeMillis(),
            retrievalMode = embeddingInference?.getRetrievalModeDescription() ?: "Lexical BM25",
            semanticVerified = embeddingInference?.isSemanticVerified == true &&
                !com.birkneo.Renai.debug.DebugFaultHooks.shouldForceSemanticUnverified(),
            fts5Available = com.birkneo.Renai.data.database.ChatDatabase.isFts5Available &&
                !com.birkneo.Renai.debug.DebugFaultHooks.shouldForceFts5Unavailable(),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(0L),
            candidates = candidates.take(25)
        )
    }

    /**
     * Small-to-Big (Parent-Child) Context Expansion:
     * Expands each matched child chunk to include its enclosing declaration header or surrounding
     * `±marginLines` context, then merges any overlapping or adjacent chunks from the same file
     * so the LLM never receives duplicated lines.
     */
    internal fun expandAndMergeParentContexts(
        chunks: List<CodeChunk>,
        fileByPath: Map<String, WorkspaceFile>,
        marginLines: Int = 8,
        maxSpanLines: Int = 55,
        topK: Int = 3
    ): List<CodeChunk> {
        if (chunks.isEmpty()) return emptyList()

        val expanded = chunks.map { chunk ->
            val file = fileByPath[chunk.filePath] ?: return@map chunk
            val lines = file.content.lines()
            if (lines.isEmpty()) return@map chunk

            val rawStartIdx = (chunk.startLine - 1).coerceIn(0, lines.lastIndex)
            val rawEndIdx = chunk.endLine.coerceIn(rawStartIdx + 1, lines.size)
            val childSpan = rawEndIdx - rawStartIdx
            val spanLimit = maxOf(maxSpanLines.coerceAtLeast(1), childSpan)
            val margin = marginLines.coerceAtLeast(0)
            var expandedStartIdx = (rawStartIdx - margin).coerceAtLeast(0)
            // A declaration can be farther away than the old fixed 15-line lookback, especially
            // when a retrieved child window lands in the middle of a long function. Search only
            // as far as the context span could reasonably include.
            val minStartForSpan = (rawEndIdx - spanLimit).coerceAtLeast(0)
            for (i in rawStartIdx downTo minStartForSpan) {
                if (findHeaderHint(listOf(lines[i])) != null) {
                    expandedStartIdx = min(expandedStartIdx, i)
                    break
                }
            }

            // Keep the full matched child in the expanded range, even when the declaration
            // lookback or requested margin would otherwise push the end past the span cap.
            expandedStartIdx = expandedStartIdx.coerceAtLeast(minStartForSpan)
            val desiredEndIdx = (rawEndIdx + margin).coerceAtMost(lines.size)
            val cappedEndIdx = min(desiredEndIdx, expandedStartIdx + spanLimit)

            val slice = lines.subList(expandedStartIdx, cappedEndIdx)
            val header = findHeaderHint(slice) ?: chunk.headerHint

            CodeChunk(
                filePath = chunk.filePath,
                startLine = expandedStartIdx + 1,
                endLine = cappedEndIdx,
                content = slice.joinToString("\n"),
                headerHint = header,
                matchStartLine = chunk.matchStartLine ?: chunk.startLine,
                matchEndLine = chunk.matchEndLine ?: chunk.endLine
            )
        }

        return mergeOverlappingChunks(expanded, fileByPath, maxSpanLines.coerceAtLeast(1)).take(topK)
    }

    /**
     * Merges chunks from the same file whose line ranges overlap or are separated by <= 2 lines,
     * preserving the rank order of the highest-ranked constituent chunk.
     */
    internal fun mergeOverlappingChunks(
        chunks: List<CodeChunk>,
        fileByPath: Map<String, WorkspaceFile> = emptyMap(),
        maxMergedLines: Int = 65
    ): List<CodeChunk> {
        if (chunks.size <= 1) return chunks

        val result = mutableListOf<CodeChunk>()
        val consumed = BooleanArray(chunks.size)

        for (i in chunks.indices) {
            if (consumed[i]) continue
            var current = chunks[i]
            consumed[i] = true

            var mergedAny = true
            while (mergedAny) {
                mergedAny = false
                for (j in (i + 1) until chunks.size) {
                    if (consumed[j]) continue
                    val other = chunks[j]
                    if (other.filePath != current.filePath) continue

                    val overlapsOrAdjacent = other.startLine <= (current.endLine + 2) &&
                        current.startLine <= (other.endLine + 2)
                    val newStart = min(current.startLine, other.startLine)
                    val newEnd = kotlin.math.max(current.endLine, other.endLine)

                    if (overlapsOrAdjacent && (newEnd - newStart + 1) <= maxMergedLines) {
                        val fileLines = fileByPath[current.filePath]?.content?.lines()
                        val mergedContent = if (fileLines != null && newEnd <= fileLines.size) {
                            fileLines.subList(newStart - 1, newEnd).joinToString("\n")
                        } else {
                            mergeChunkStringsByLineNumbers(current, other)
                        }
                        current = CodeChunk(
                            filePath = current.filePath,
                            startLine = newStart,
                            endLine = newEnd,
                            content = mergedContent,
                            headerHint = current.headerHint ?: other.headerHint,
                            matchStartLine = listOfNotNull(current.matchStartLine, other.matchStartLine).minOrNull(),
                            matchEndLine = listOfNotNull(current.matchEndLine, other.matchEndLine).maxOrNull()
                        )
                        consumed[j] = true
                        mergedAny = true
                    }
                }
            }
            result.add(current)
        }

        return result
    }

    private fun mergeChunkStringsByLineNumbers(a: CodeChunk, b: CodeChunk): String {
        val first = if (a.startLine <= b.startLine) a else b
        val second = if (first === a) b else a
        val firstLines = first.content.lines()
        val secondLines = second.content.lines()
        val overlapCount = (first.endLine - second.startLine + 1).coerceAtLeast(0)
        val combined = if (overlapCount >= secondLines.size) {
            firstLines
        } else {
            firstLines + secondLines.drop(overlapCount)
        }
        return combined.joinToString("\n")
    }

    /**
     * Applies Maximal Marginal Relevance (MMR) across code chunks so retrieved chunks cover diverse
     * symbols/files rather than repeating near-identical windows.
     */
    internal fun selectDiverseChunksMmr(
        candidates: List<CodeChunk>,
        topK: Int,
        lambda: Double = 0.78
    ): List<CodeChunk> {
        if (candidates.size <= 1 || topK <= 0) return candidates.take(topK.coerceAtLeast(0))

        val n = candidates.size
        val remaining = candidates.mapIndexed { idx, chunk ->
            val rankScore = 1.0 / (idx + 1.0)
            val tokens = extractQueryTokens("${chunk.filePath} ${chunk.headerHint ?: ""} ${chunk.content}").toSet()
            Triple(chunk, rankScore, tokens)
        }.toMutableList()

        val selected = mutableListOf<Pair<CodeChunk, Set<String>>>()
        while (selected.size < topK && remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestMmr = Double.NEGATIVE_INFINITY
            for (i in remaining.indices) {
                val (cand, relScore, candTokens) = remaining[i]
                val maxSim = if (selected.isEmpty()) {
                    0.0
                } else {
                    selected.maxOf { (selChunk, selTokens) ->
                        val tokenJaccard = if (candTokens.isNotEmpty() && selTokens.isNotEmpty()) {
                            candTokens.intersect(selTokens).size.toDouble() /
                                (candTokens.size + selTokens.size - candTokens.intersect(selTokens).size).coerceAtLeast(1)
                        } else 0.0
                        // Extra penalty if two chunks overlap in the exact same file
                        val lineOverlapPenalty = if (cand.filePath == selChunk.filePath &&
                            cand.startLine <= selChunk.endLine && selChunk.startLine <= cand.endLine
                        ) 0.45 else 0.0
                        (tokenJaccard + lineOverlapPenalty).coerceAtMost(1.0)
                    }
                }
                val mmr = (lambda * relScore) - ((1.0 - lambda) * maxSim)
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = i
                }
            }
            val chosen = remaining.removeAt(bestIdx)
            selected.add(chosen.first to chosen.third)
        }
        return selected.map { it.first }
    }

    fun isDenseRetrievalVerified(): Boolean = embeddingInference?.isSemanticVerified == true

    /**
     * Synchronizes current workspace chunks with the Room `workspace_chunks` table
     * (which automatically triggers SQLite FTS5 `workspace_files_fts5` and Room `workspace_chunks_fts` sync).
     * Only computes dense embeddings when `embeddingInference.isSemanticVerified` is `true`.
     */
    private suspend fun syncAndLoadPersistentChunks(
        projectId: String,
        chunkByKey: Map<String, CodeChunk>,
        hashByKey: Map<String, String>,
        legacyKeyByChunkKey: Map<String, String>
    ): Map<String, FloatArray> {
        val resultVectors = HashMap<String, FloatArray>(chunkByKey.size)
        val dao = workspaceRagDao
        val embedder = embeddingInference

        embedder?.ensureLoaded()
        val denseVerified = embedder?.isSemanticVerified == true

        val existingVectorsByKey = if (dao != null) {
            try {
                dao.getChunkVectorsForProject(projectId).associateBy { it.chunkKey }
            } catch (_: Throwable) {
                emptyMap()
            }
        } else {
            emptyMap()
        }

        val entitiesToUpsert = mutableListOf<WorkspaceChunkEntity>()

        for ((chunkKey, chunk) in chunkByKey) {
            // Check L1 memory cache first (only when dense retrieval is verified)
            val memVector = if (denseVerified) workspaceEmbeddingCache[chunkKey] else null
            val existingVector = existingVectorsByKey[chunkKey]
                ?: legacyKeyByChunkKey[chunkKey]?.let(existingVectorsByKey::get)

            if (denseVerified && memVector != null && memVector.isNotEmpty()) {
                resultVectors[chunkKey] = memVector
                if (dao != null && existingVector == null) {
                    entitiesToUpsert.add(
                        buildChunkEntity(chunkKey, projectId, chunk, hashByKey[chunkKey] ?: "", memVector)
                    )
                } else if (dao != null &&
                    (existingVector?.chunkKey != chunkKey ||
                        existingVector.startLine != chunk.startLine || existingVector.endLine != chunk.endLine)
                ) {
                    entitiesToUpsert.add(
                        buildChunkEntity(chunkKey, projectId, chunk, hashByKey[chunkKey] ?: "", memVector)
                    )
                }
                continue
            }

            // Check L2 Room persistent BLOB cache
            if (existingVector != null) {
                if (denseVerified) {
                    val dbVector = existingVector.toFloatArray()
                    if (dbVector.isNotEmpty()) {
                        putInMemoryCache(chunkKey, dbVector)
                        resultVectors[chunkKey] = dbVector
                        if (dao != null &&
                            (existingVector.chunkKey != chunkKey ||
                                existingVector.startLine != chunk.startLine || existingVector.endLine != chunk.endLine)
                        ) {
                            entitiesToUpsert.add(
                                buildChunkEntity(chunkKey, projectId, chunk, hashByKey[chunkKey] ?: "", dbVector)
                            )
                        }
                        continue
                    }
                } else {
                    // Dense retrieval is unverified; chunk is already indexed in Room/FTS5 for lexical search
                    if (dao != null &&
                        (existingVector.chunkKey != chunkKey ||
                            existingVector.startLine != chunk.startLine || existingVector.endLine != chunk.endLine)
                    ) {
                        entitiesToUpsert.add(
                            buildChunkEntity(
                                chunkKey,
                                projectId,
                                chunk,
                                hashByKey[chunkKey] ?: "",
                                existingVector.toFloatArray()
                            )
                        )
                    }
                    continue
                }
            }

            // Compute new embedding ONLY if dense retrieval is verified; otherwise store empty vector for FTS5 lexical indexing
            val computedVector = if (denseVerified) {
                val semanticText = "${chunk.filePath}\n${chunk.headerHint ?: ""}\n${chunk.content}"
                embedder.embedText(
                    text = semanticText,
                    role = TextRole.DOCUMENT,
                    taskType = EmbeddingType.CODE_RETRIEVAL,
                    title = chunk.filePath
                )
            } else {
                FloatArray(0)
            }

            if (computedVector.isNotEmpty()) {
                putInMemoryCache(chunkKey, computedVector)
                resultVectors[chunkKey] = computedVector
            }

            if (dao != null) {
                entitiesToUpsert.add(
                    buildChunkEntity(chunkKey, projectId, chunk, hashByKey[chunkKey] ?: "", computedVector)
                )
            }
        }

        if (dao != null) {
            try {
                if (entitiesToUpsert.isNotEmpty()) {
                    dao.insertChunks(entitiesToUpsert)
                }
                val staleKeyBatches = staleChunkKeyBatches(
                    existingChunkKeys = existingVectorsByKey.keys,
                    activeChunkKeys = chunkByKey.keys
                )
                for (batch in staleKeyBatches) {
                    dao.deleteChunksByKeys(projectId, batch)
                }
            } catch (_: Throwable) {}
        }

        return resultVectors
    }

    internal fun staleChunkKeyBatches(
        existingChunkKeys: Collection<String>,
        activeChunkKeys: Set<String>,
        batchSize: Int = STALE_KEY_DELETE_BATCH_SIZE
    ): List<List<String>> = existingChunkKeys.asSequence()
        .filterNot(activeChunkKeys::contains)
        .toList()
        .chunked(batchSize.coerceAtLeast(1))

    internal fun buildChunkIndex(projectId: String, chunks: List<CodeChunk>): WorkspaceChunkIndex {
        val chunksByKey = LinkedHashMap<String, CodeChunk>(chunks.size)
        val contentHashByKey = HashMap<String, String>(chunks.size)
        val legacyKeyByChunkKey = HashMap<String, String>(chunks.size)
        val occurrencesByFingerprint = HashMap<String, Int>()

        for (chunk in chunks) {
            // Line numbers are retrieval metadata, not embedded text. Excluding them lets unchanged
            // code reuse its cached vector after an insertion above it; occurrence keeps duplicate
            // identical chunks within one file independently addressable.
            val fingerprint = sha256("${chunk.filePath}\u0000${chunk.headerHint.orEmpty()}\u0000${chunk.content}")
            val occurrence = occurrencesByFingerprint[fingerprint] ?: 0
            occurrencesByFingerprint[fingerprint] = occurrence + 1
            val chunkKey = "$projectId:$fingerprint:$occurrence"
            val legacyHash = sha256("${chunk.filePath}:${chunk.startLine}:${chunk.endLine}:${chunk.content}")
            chunksByKey[chunkKey] = chunk
            contentHashByKey[chunkKey] = fingerprint
            legacyKeyByChunkKey[chunkKey] = "$projectId:$legacyHash"
        }
        return WorkspaceChunkIndex(chunksByKey, contentHashByKey, legacyKeyByChunkKey)
    }

    private fun buildChunkEntity(
        chunkKey: String,
        projectId: String,
        chunk: CodeChunk,
        contentHash: String,
        vector: FloatArray
    ): WorkspaceChunkEntity = WorkspaceChunkEntity(
        chunkKey = chunkKey,
        projectId = projectId,
        filePath = chunk.filePath,
        startLine = chunk.startLine,
        endLine = chunk.endLine,
        headerHint = chunk.headerHint,
        content = chunk.content,
        contentHash = contentHash,
        embeddingBlob = WorkspaceChunkEntity.fromFloatArray(vector)
    )

    /**
     * Executes SQLite FTS5 `bm25()` search via Room DAO and supplements with
     * in-memory BM25 lexical scoring over code identifiers.
     */
    private suspend fun performSparseLexicalSearch(
        projectId: String,
        query: String,
        chunkByKey: Map<String, CodeChunk>,
        limit: Int
    ): List<String> {
        val rankedKeys = LinkedHashSet<String>()
        val ftsQuery = buildFtsMatchQuery(query)

        // 1. Primary Sparse Path: SQLite FTS5 `bm25()` + Room `@Fts4` virtual table
        if (workspaceRagDao != null && ftsQuery.isNotBlank()) {
            try {
                val ftsMatches = workspaceRagDao.searchChunksFts5Bm25(
                    projectId = projectId,
                    ftsQuery = ftsQuery,
                    limit = limit
                )
                for (entity in ftsMatches) {
                    if (chunkByKey.containsKey(entity.chunkKey)) {
                        rankedKeys.add(entity.chunkKey)
                    }
                }
            } catch (_: Throwable) {}
        }

        // 2. Supplemental / Standalone BM25 Lexical Scoring (ensures camelCase sub-tokens & unit tests rank accurately)
        val inMemoryBm25 = computeInMemoryBm25Ranking(query, chunkByKey, limit)
        for (key in inMemoryBm25) {
            rankedKeys.add(key)
            if (rankedKeys.size >= limit) break
        }

        return rankedKeys.toList()
    }

    private fun performDenseVectorSearch(
        query: String,
        chunkByKey: Map<String, CodeChunk>,
        persistedVectors: Map<String, FloatArray>,
        minSemanticScore: Float,
        limit: Int
    ): List<String> {
        val embedder = embeddingInference ?: return emptyList()
        if (!embedder.isSemanticVerified || com.birkneo.Renai.debug.DebugFaultHooks.shouldForceSemanticUnverified()) {
            return emptyList()
        }
        val queryVector = embedder.embedText(
            text = query,
            role = TextRole.QUERY,
            taskType = EmbeddingType.CODE_RETRIEVAL
        )
        if (queryVector.isEmpty()) return emptyList()

        val scored = mutableListOf<Pair<String, Float>>()
        for ((chunkKey, _) in chunkByKey) {
            val chunkVector = persistedVectors[chunkKey] ?: continue
            if (chunkVector.isEmpty()) continue
            val similarity = embedder.cosineSimilarity(queryVector, chunkVector)
            if (similarity >= minSemanticScore) {
                scored.add(chunkKey to similarity)
            }
        }

        return scored.sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    /**
     * Combines Sparse (SQLite FTS5 / BM25) and Dense (Vector Cosine Similarity) rankings
     * using Reciprocal Rank Fusion (RRF):
     * RRF_Score(d) = sum_{m in {sparse, dense}} weight_m / (k + rank_m(d))
     */
    internal fun fuseRankingsRrf(
        sparseKeys: List<String>,
        denseKeys: List<String>,
        chunkByKey: Map<String, CodeChunk>,
        topK: Int
    ): List<CodeChunk> {
        val rrfScores = HashMap<String, Double>()

        sparseKeys.forEachIndexed { idx, key ->
            val rank = idx + 1
            rrfScores[key] = (rrfScores[key] ?: 0.0) + (SPARSE_WEIGHT / (RRF_K + rank))
        }

        denseKeys.forEachIndexed { idx, key ->
            val rank = idx + 1
            rrfScores[key] = (rrfScores[key] ?: 0.0) + (DENSE_WEIGHT / (RRF_K + rank))
        }

        return rrfScores.entries
            .sortedByDescending { it.value }
            .mapNotNull { chunkByKey[it.key] }
            .take(topK)
    }

    /**
     * Builds a sanitized SQLite FTS5 / FTS4 `MATCH` expression from a natural-language or code query.
     */
    internal fun buildFtsMatchQuery(rawQuery: String): String {
        val tokens = extractQueryTokens(rawQuery)
        if (tokens.isEmpty()) return ""
        return tokens.take(12).joinToString(" OR ") { token -> "\"$token\"*" }
    }

    internal fun extractQueryTokens(text: String): List<String> {
        val stopWords = setOf(
            "the", "and", "for", "with", "that", "this", "from", "what", "where",
            "when", "how", "why", "who", "are", "was", "were", "can", "could",
            "would", "should", "into", "about", "there", "their", "have", "has"
        )
        val rawTokens = text.split(Regex("[^a-zA-Z0-9_]+"))
            .filter { it.length >= 2 }

        val expanded = LinkedHashSet<String>()
        for (token in rawTokens) {
            val lower = token.lowercase()
            if (lower !in stopWords) {
                expanded.add(lower)
            }
            // Also split camelCase / snake_case identifiers into sub-tokens
            val subTokens = token.split(Regex("(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|_"))
            for (sub in subTokens) {
                val subLower = sub.lowercase()
                if (subLower.length >= 2 && subLower !in stopWords) {
                    expanded.add(subLower)
                }
            }
        }
        return expanded.toList()
    }

    /** Marks the strongest lexical hit inside a chunk so later excerpt clipping keeps that line. */
    internal fun markQueryMatchLine(chunk: CodeChunk, query: String): CodeChunk {
        if (chunk.matchStartLine != null || chunk.matchEndLine != null) return chunk
        val queryTerms = extractQueryTokens(query).toSet()
        if (queryTerms.isEmpty()) return chunk

        var bestLineIndex = -1
        var bestOverlap = 0
        for ((lineIndex, line) in chunk.content.lines().withIndex()) {
            val lineTerms = extractQueryTokens(line).toSet()
            val overlap = queryTerms.intersect(lineTerms).size
            if (overlap > bestOverlap) {
                bestOverlap = overlap
                bestLineIndex = lineIndex
            }
        }
        if (bestLineIndex < 0) return chunk

        val matchedLine = chunk.startLine + bestLineIndex
        return chunk.copy(matchStartLine = matchedLine, matchEndLine = matchedLine)
    }

    /**
     * Computes BM25 scores over code chunks in memory (k1 = 1.5, b = 0.75).
     */
    internal fun computeInMemoryBm25Ranking(
        query: String,
        chunkByKey: Map<String, CodeChunk>,
        limit: Int
    ): List<String> {
        val baseQueryTerms = extractQueryTokens(query)
        val queryTerms = baseQueryTerms.flatMap { token ->
            listOf(token, stemCodeToken(token))
        }.distinct()
        if (queryTerms.isEmpty() || chunkByKey.isEmpty() || limit <= 0) return emptyList()

        val k1 = 1.5
        val b = 0.75
        val nDocs = chunkByKey.size

        val docTermFreqs = HashMap<String, Map<String, Int>>(nDocs)
        val docLengths = HashMap<String, Int>(nDocs)
        val docFreq = HashMap<String, Int>()
        var totalLength = 0

        for ((key, chunk) in chunkByKey) {
            val docText = "${chunk.filePath} ${chunk.headerHint ?: ""} ${chunk.content}"
            val terms = extractQueryTokens(docText).flatMap { token ->
                listOf(token, stemCodeToken(token))
            }
            docLengths[key] = terms.size
            totalLength += terms.size

            val tfMap = HashMap<String, Int>()
            for (t in terms) {
                tfMap[t] = (tfMap[t] ?: 0) + 1
            }
            docTermFreqs[key] = tfMap

            for (uniqueTerm in tfMap.keys) {
                docFreq[uniqueTerm] = (docFreq[uniqueTerm] ?: 0) + 1
            }
        }

        val avgDl = (totalLength.toDouble() / nDocs.coerceAtLeast(1)).coerceAtLeast(1.0)
        val scores = mutableListOf<Pair<String, Double>>()

        for ((key, tfMap) in docTermFreqs) {
            val dl = docLengths[key] ?: 1
            var score = 0.0
            for (qTerm in queryTerms) {
                val tf = tfMap[qTerm] ?: 0
                if (tf <= 0) continue
                val df = docFreq[qTerm] ?: 0
                val idf = ln(1.0 + (nDocs - df + 0.5) / (df + 0.5))
                val denom = tf + k1 * (1.0 - b + b * (dl / avgDl))
                score += idf * ((tf * (k1 + 1.0)) / denom)
            }

            // Keep typo tolerance conservative: fuzzy matches apply only to query terms of at
            // least five characters, only when neither the token nor its stem matched exactly.
            val vocabulary = tfMap.keys
            for (queryTerm in baseQueryTerms) {
                val stem = stemCodeToken(queryTerm)
                if ((tfMap[queryTerm] ?: 0) > 0 || (tfMap[stem] ?: 0) > 0) continue
                val queryTrigrams = codeTokenTrigrams(queryTerm)
                if (queryTrigrams.isEmpty()) continue
                val bestSimilarity = vocabulary.asSequence()
                    .filter { it.length >= 5 }
                    .map { candidate -> jaccard(queryTrigrams, codeTokenTrigrams(candidate)) }
                    .maxOrNull() ?: 0.0
                if (bestSimilarity >= 0.34) {
                    val df = docFreq[queryTerm] ?: 0
                    val idf = ln(1.0 + (nDocs - df + 0.5) / (df + 0.5))
                    score += idf * bestSimilarity * 0.35
                }
            }
            if (score > 0.0) {
                scores.add(key to score)
            }
        }

        return scores.sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    private fun stemCodeToken(token: String): String = when {
        token.length > 6 && token.endsWith("ings") -> token.dropLast(4)
        token.length > 5 && token.endsWith("ing") -> token.dropLast(3)
        token.length > 5 && token.endsWith("ies") -> token.dropLast(3) + "y"
        token.length > 4 && token.endsWith("ed") -> token.dropLast(2)
        token.length > 4 && token.endsWith("es") -> token.dropLast(2)
        token.length > 5 && token.endsWith("s") && !token.endsWith("ss") -> token.dropLast(1)
        else -> token
    }

    private fun codeTokenTrigrams(token: String): Set<String> = token.windowed(3).toSet()

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val intersectionSize = a.intersect(b).size
        return intersectionSize.toDouble() / (a.size + b.size - intersectionSize)
    }

    private fun putInMemoryCache(key: String, vector: FloatArray) {
        synchronized(workspaceEmbeddingCache) {
            if (workspaceEmbeddingCache.size >= 512) {
                val it = workspaceEmbeddingCache.keys.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            workspaceEmbeddingCache[key] = vector
        }
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(32)
        for (i in 0 until minOf(16, digest.size)) {
            hex.append(String.format("%02x", digest[i]))
        }
        return hex.toString()
    }

    fun formatExtendedContext(chunks: List<CodeChunk>, maxChars: Int = 2200): String {
        if (chunks.isEmpty() || maxChars <= 0) return ""
        val heading = EXTENDED_CONTEXT_HEADING
        if (heading.length > maxChars) return ""
        val sb = StringBuilder(heading)
        for (chunk in chunks) {
            val section = chunk.toPromptSection()
            val remaining = maxChars - sb.length
            if (section.length + 1 > remaining) {
                chunk.toPromptSection(remaining).takeIf(String::isNotEmpty)?.let(sb::append)
                break
            }
            sb.append(section).append("\n")
        }
        return sb.toString().trimEnd()
    }

    fun clearCache() {
        workspaceEmbeddingCache.clear()
    }
}
