package com.birkneo.Renai.ai

/**
 * MODIFICATION NOTICE:
 * This file has been modified to implement custom semantic retrieval (RAG) using 
 * MediaPipe's official TextEmbedder with the Gemma embedding model.
 * Gemma is provided under and subject to the Gemma Terms of Use.
 */

import android.content.Context
import android.content.res.AssetFileDescriptor
import com.google.mediapipe.tasks.components.containers.Embedding
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.EmbeddingType
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.TextEmbedderOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.TextFormatContext
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.TextRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.Collections
import java.util.Optional
import kotlin.math.sqrt

class EmbeddingInference(private val context: Context) {
    private var textEmbedder: TextEmbedder? = null
    private var interpreter: Interpreter? = null
    private var gpuDelegate: GpuDelegate? = null
    private val modelPath = "embeddinggemma-300M_seq512_mixed-precision.tflite"
    private val embeddingModelAssetAvailable: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching { context.assets.open(modelPath).use { true } }.getOrDefault(false)
    }

    private val loadMutex = Mutex()
    private var isLoaded = false

    /**
     * `true` ONLY when MediaPipe's native `TextEmbedder` initializes with a verified
     * embedded SentencePiece tokenizer model. When `false`, dense retrieval is explicitly
     * treated as unverified and callers rely on lexical BM25 / SQLite FTS5 search.
     */
    @Volatile
    var isSemanticVerified: Boolean = false
        private set

    /**
     * `true` when the raw TFLite model's input (`text_batch` `[1, 512]` INT32) and
     * output (`encodings` `[1, 768]` FLOAT32) tensor signatures have been inspected and confirmed.
     */
    @Volatile
    var isTensorSignatureVerified: Boolean = false
        private set

    private val fallbackTokenizer = GemmaTokenizer()

    // PERF: Cache embeddings for frequently retrieved fragments to avoid repeated inference overhead
    private val embeddingCache = Collections.synchronizedMap(LinkedHashMap<String, FloatArray>(256, 0.75f, true))

    fun getRetrievalModeDescription(): String {
        return if (isSemanticVerified) {
            "Hybrid RRF + MMR (MediaPipe Dense + Sub-token/Stem BM25)"
        } else if (!embeddingModelAssetAvailable) {
            "Enhanced Lexical BM25 + 3-Gram + MMR Active (Embedding model not packaged)"
        } else {
            "Enhanced Lexical BM25 + 3-Gram + MMR Active (Dense Retrieval Unverified — shipped .tflite lacks embedded SentencePiece tokenizer)"
        }
    }

    /**
     * Ensures the MediaPipe TextEmbedder (with native SentencePiece + NPU/GPU/CPU delegation)
     * is loaded into memory. If the shipped `.tflite` asset lacks embedded SentencePiece metadata,
     * marks [isSemanticVerified] as `false` so retrieval relies on lexical search.
     */
    suspend fun ensureLoaded() = loadMutex.withLock {
        if (isLoaded) return@withLock

        if (!embeddingModelAssetAvailable) {
            isSemanticVerified = false
            isTensorSignatureVerified = false
            isLoaded = true
            android.util.Log.i(
                "EmbeddingInference",
                "Embedding model is not packaged; using lexical BM25 retrieval without loading native delegates."
            )
            return@withLock
        }

        withContext(Dispatchers.IO) {
            // 1. Primary Path: MediaPipe Official TextEmbedder (Native SentencePiece + Hardware Delegation)
            val delegates = listOf(Delegate.NPU, Delegate.GPU, Delegate.CPU)
            for (delegate in delegates) {
                try {
                    val baseOptionsBuilder = BaseOptions.builder()
                        .setModelAssetPath(modelPath)
                        .setDelegate(delegate)

                    if (delegate == Delegate.NPU) {
                        val nativeDir = context.applicationInfo.nativeLibraryDir
                        baseOptionsBuilder.setDelegateOptions(
                            BaseOptions.DelegateOptions.NpuOptions.builder()
                                .setDispatchLibraryDirectory(nativeDir)
                                .setCompilerPluginLibraryDirectory(nativeDir)
                                .build()
                        )
                    } else if (delegate == Delegate.GPU) {
                        baseOptionsBuilder.setDelegateOptions(
                            BaseOptions.DelegateOptions.GpuOptions.builder()
                                .setSerializedModelDir(context.cacheDir.absolutePath)
                                .setModelToken("embeddinggemma_300m")
                                .build()
                        )
                    }

                    val options = TextEmbedderOptions.builder()
                        .setBaseOptions(baseOptionsBuilder.build())
                        .setL2Normalize(true)
                        .build()

                    textEmbedder = TextEmbedder.createFromOptions(context, options)
                    isSemanticVerified = true
                    isTensorSignatureVerified = true
                    isLoaded = true
                    android.util.Log.d("EmbeddingInference", "Verified MediaPipe TextEmbedder initialized with delegate=$delegate")
                    return@withContext
                } catch (e: Throwable) {
                    android.util.Log.w("EmbeddingInference", "MediaPipe TextEmbedder init failed for delegate=$delegate: ${e.message}")
                }
            }

            // 2. Fallback Inspection Path: Verify raw TFLite tensor signature (`[1, 512]` INT32 -> `[1, 768]` FLOAT32),
            //    but mark `isSemanticVerified = false` unless `fallbackTokenizer.isVerifiedSentencePiece` is true.
            try {
                val options = Interpreter.Options().apply {
                    numThreads = 4
                }
                try {
                    gpuDelegate = GpuDelegate()
                    options.addDelegate(gpuDelegate)
                    android.util.Log.d("EmbeddingInference", "GPU acceleration enabled for TFLite interpreter")
                } catch (e: Throwable) {
                    android.util.Log.w("EmbeddingInference", "Failed to initialize GPU delegate, falling back to CPU", e)
                }

                val interp = Interpreter(loadModelFile(), options)
                val inputCount = interp.inputTensorCount
                val outputCount = interp.outputTensorCount
                if (inputCount == 1 && outputCount >= 1) {
                    val inTensor = interp.getInputTensor(0)
                    val outTensor = interp.getOutputTensor(0)
                    val inShape = inTensor.shape()
                    val outShape = outTensor.shape()
                    isTensorSignatureVerified = inShape.size == 2 &&
                        inShape[0] == 1 &&
                        inShape[1] == 512 &&
                        inTensor.dataType() == org.tensorflow.lite.DataType.INT32 &&
                        outShape.size == 2 &&
                        outShape[0] == 1 &&
                        outTensor.dataType() == org.tensorflow.lite.DataType.FLOAT32
                }
                interpreter = interp
                isSemanticVerified = isTensorSignatureVerified && fallbackTokenizer.isVerifiedSentencePiece
                isLoaded = true
                android.util.Log.w(
                    "EmbeddingInference",
                    "TFLite model loaded (tensorSignatureVerified=$isTensorSignatureVerified, isSemanticVerified=$isSemanticVerified). " +
                        "Dense retrieval is marked UNVERIFIED until a real SentencePiece tokenizer is bundled; relying on lexical search."
                )
            } catch (e: Exception) {
                isSemanticVerified = false
                isTensorSignatureVerified = false
                isLoaded = true
                android.util.Log.e("EmbeddingInference", "Critical error loading embedding model", e)
            }
        }
    }

    private fun loadModelFile(): MappedByteBuffer {
        val fileDescriptor: AssetFileDescriptor = context.assets.openFd(modelPath)
        val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
        val fileChannel: FileChannel = inputStream.channel
        val startOffset = fileDescriptor.startOffset
        val declaredLength = fileDescriptor.declaredLength
        return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
    }

    /**
     * Computes an L2-normalized embedding for the given text ONLY when semantic retrieval
     * is verified ([isSemanticVerified] == `true`), or when explicitly requested for diagnostics.
     */
    fun embedText(
        text: String,
        role: TextRole = TextRole.QUERY,
        taskType: EmbeddingType = EmbeddingType.RETRIEVAL_QUERY,
        title: String? = null,
        allowUnverifiedFallback: Boolean = false
    ): FloatArray {
        if (text.isBlank()) return FloatArray(0)
        if (!isSemanticVerified && !allowUnverifiedFallback) {
            return FloatArray(0)
        }

        val cacheKey = "${role.name}:${taskType.name}:${title ?: ""}:$text"
        embeddingCache[cacheKey]?.let { return it }

        val startTime = System.currentTimeMillis()

        // 1. Primary Execution: Verified MediaPipe Official TextEmbedder
        textEmbedder?.let { mpEmbedder ->
            return try {
                val formatContextBuilder = TextFormatContext.builder()
                    .setRole(role)
                    .setTaskType(taskType)
                if (!title.isNullOrBlank() && role == TextRole.DOCUMENT) {
                    formatContextBuilder.setTitle(title)
                }

                val embedResult = mpEmbedder.embed(text, formatContextBuilder.build())
                val rawFloats = embedResult.embeddingResult().embeddings().firstOrNull()?.floatEmbedding()
                    ?: FloatArray(0)
                val normalized = l2Normalize(rawFloats)

                if (normalized.isNotEmpty()) {
                    putInCache(cacheKey, normalized)
                }
                val duration = System.currentTimeMillis() - startTime
                android.util.Log.d("EmbeddingInference", "MediaPipe embed completed for ${text.length} characters in ${duration}ms")
                normalized
            } catch (e: Exception) {
                android.util.Log.e("EmbeddingInference", "MediaPipe TextEmbedder inference error", e)
                FloatArray(0)
            }
        }

        // 2. Diagnostic-only Fallback Execution: TFLite Interpreter with verified `[1, 512]` INT32 signature
        val interp = interpreter ?: return FloatArray(0)
        if (!isTensorSignatureVerified) return FloatArray(0)
        val formattedPrompt = formatTaskPrompt(text, role, taskType, title)
        val encodedIds = fallbackTokenizer.encode(formattedPrompt, maxLength = 512)
        val inputIds = IntArray(512)
        System.arraycopy(encodedIds, 0, inputIds, 0, minOf(encodedIds.size, 512))

        val input = arrayOf(inputIds)
        val outputShape = interp.getOutputTensor(0).shape()
        val dim = outputShape.last()
        val output = Array(1) { FloatArray(dim) }

        return try {
            interp.run(input, output)
            val normalized = l2Normalize(output[0])
            if (normalized.isNotEmpty()) {
                putInCache(cacheKey, normalized)
            }
            normalized
        } catch (e: Exception) {
            android.util.Log.e("EmbeddingInference", "TFLite Inference error", e)
            FloatArray(0)
        }
    }

    private fun formatTaskPrompt(
        text: String,
        role: TextRole,
        taskType: EmbeddingType,
        title: String?
    ): String {
        return if (role == TextRole.DOCUMENT) {
            val docTitle = if (title.isNullOrBlank()) "none" else title
            "title: $docTitle | text: $text"
        } else {
            val taskDesc = when (taskType) {
                EmbeddingType.CODE_RETRIEVAL -> "code retrieval"
                EmbeddingType.QUESTION_ANSWERING -> "question answering"
                EmbeddingType.FACT_CHECKING -> "fact checking"
                EmbeddingType.SEMANTIC_SIMILARITY -> "sentence similarity"
                EmbeddingType.CLASSIFICATION -> "classification"
                EmbeddingType.CLUSTERING -> "clustering"
                else -> "search result"
            }
            "task: $taskDesc | query: $text"
        }
    }

    private fun l2Normalize(vector: FloatArray): FloatArray {
        if (vector.isEmpty()) return vector
        var normSq = 0f
        for (v in vector) {
            normSq += v * v
        }
        if (normSq <= 0f) return vector
        val invNorm = 1.0f / sqrt(normSq)
        return FloatArray(vector.size) { i -> vector[i] * invNorm }
    }

    private fun putInCache(key: String, vector: FloatArray) {
        synchronized(embeddingCache) {
            if (embeddingCache.size >= 256) {
                val it = embeddingCache.keys.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            embeddingCache[key] = vector
        }
    }

    private fun effectiveSemanticVerified(): Boolean =
        isSemanticVerified && !com.birkneo.Renai.debug.DebugFaultHooks.shouldForceSemanticUnverified()

    fun cosineSimilarity(v1: FloatArray, v2: FloatArray): Float {
        if (v1.isEmpty() || v2.isEmpty() || v1.size != v2.size) return 0f
        return try {
            val emb1 = Embedding.create(v1, ByteArray(0), 0, Optional.empty())
            val emb2 = Embedding.create(v2, ByteArray(0), 0, Optional.empty())
            TextEmbedder.cosineSimilarity(emb1, emb2).toFloat()
        } catch (_: Throwable) {
            var dotProduct = 0f
            var normA = 0f
            var normB = 0f
            for (i in v1.indices) {
                dotProduct += v1[i] * v2[i]
                normA += v1[i] * v1[i]
                normB += v2[i] * v2[i]
            }
            if (normA > 0f && normB > 0f) dotProduct / (sqrt(normA) * sqrt(normB)) else 0f
        }
    }

    /**
     * Ranks LTM or Episodic fragments by relevance to the query using Hybrid RRF + Maximal Marginal Relevance (MMR).
     * - When [isSemanticVerified] is `true`, fuses MediaPipe SentencePiece embeddings with Enhanced Lexical BM25 via RRF.
     * - When [isSemanticVerified] is `false`, uses Enhanced Lexical BM25 (camelCase/snake_case sub-tokens + suffix stemming +
     *   character 3-gram fuzzy matching + temporal recency boost) followed by MMR diversity deduplication.
     */
    suspend fun rankFragments(
        query: String,
        fragments: List<String>,
        topK: Int = 3,
        minSimilarity: Float = 0.20f,
        mmrLambda: Double = 0.75
    ): List<String> = withContext(Dispatchers.Default) {
        if (fragments.isEmpty() || query.isBlank() || topK <= 0) return@withContext emptyList()

        ensureLoaded()

        val candidateLimit = (topK * 3).coerceAtLeast(8)
        val lexicalScored = scoreFragmentsLexicalBm25(query, fragments)

        if (!effectiveSemanticVerified()) {
            return@withContext applyMmrSelection(
                scoredCandidates = lexicalScored.take(candidateLimit),
                topK = topK,
                lambda = mmrLambda
            )
        }

        val queryVector = embedText(
            text = query,
            role = TextRole.QUERY,
            taskType = EmbeddingType.RETRIEVAL_QUERY
        )
        if (queryVector.isEmpty()) {
            return@withContext applyMmrSelection(
                scoredCandidates = lexicalScored.take(candidateLimit),
                topK = topK,
                lambda = mmrLambda
            )
        }

        val denseScored = fragments.mapIndexedNotNull { idx, fragment ->
            val fragmentVector = embedText(
                text = fragment,
                role = TextRole.DOCUMENT,
                taskType = EmbeddingType.RETRIEVAL_DOCUMENT
            )
            if (fragmentVector.isEmpty()) return@mapIndexedNotNull null
            val sim = cosineSimilarity(queryVector, fragmentVector)
            // Small recency tie-breaker for newer memories (higher index)
            val recencyBonus = (idx.toFloat() / fragments.size.coerceAtLeast(1)) * 0.03f
            if (sim >= minSimilarity) fragment to (sim + recencyBonus).toDouble() else null
        }.sortedByDescending { it.second }

        if (denseScored.isEmpty()) {
            return@withContext applyMmrSelection(
                scoredCandidates = lexicalScored.take(candidateLimit),
                topK = topK,
                lambda = mmrLambda
            )
        }

        // Reciprocal Rank Fusion (RRF) between Dense Semantic and Enhanced Lexical BM25
        val rrfK = 60.0
        val rrfScores = LinkedHashMap<String, Double>()
        denseScored.take(candidateLimit).forEachIndexed { rank, (frag, _) ->
            rrfScores[frag] = (rrfScores[frag] ?: 0.0) + (1.15 / (rrfK + rank + 1))
        }
        lexicalScored.take(candidateLimit).forEachIndexed { rank, (frag, _) ->
            rrfScores[frag] = (rrfScores[frag] ?: 0.0) + (1.0 / (rrfK + rank + 1))
        }

        val fusedCandidates = rrfScores.entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }

        applyMmrSelection(
            scoredCandidates = fusedCandidates,
            topK = topK,
            lambda = mmrLambda
        )
    }

    /**
     * Computes a document embedding for an LTM fact line when [isSemanticVerified] is `true`.
     */
    fun embedDocumentForLtm(factLine: String): FloatArray {
        return embedText(
            text = factLine,
            role = TextRole.DOCUMENT,
            taskType = EmbeddingType.RETRIEVAL_DOCUMENT
        )
    }

    /**
     * Ranks discrete `LtmFactEntity` records using persisted `embeddingBlob` vectors (zero re-embedding overhead
     * when cached in Room) fused with Enhanced Lexical BM25 via RRF + MMR diversity + Ebbinghaus access boost.
     */
    suspend fun rankLtmFacts(
        query: String,
        facts: List<com.birkneo.Renai.data.entity.LtmFactEntity>,
        topK: Int = 5,
        minSimilarity: Float = 0.20f,
        mmrLambda: Double = 0.75
    ): List<com.birkneo.Renai.data.entity.LtmFactEntity> = withContext(Dispatchers.Default) {
        val activeFacts = facts.filter { it.isActive() }
        if (activeFacts.isEmpty() || query.isBlank() || topK <= 0) return@withContext emptyList()

        ensureLoaded()

        val taggedLines = activeFacts.map { it.toTaggedLine() }
        val factByLine = LinkedHashMap<String, com.birkneo.Renai.data.entity.LtmFactEntity>(activeFacts.size)
        for (f in activeFacts) {
            factByLine[f.toTaggedLine()] = f
        }

        val candidateLimit = (topK * 3).coerceAtLeast(8)
        val lexicalScored = scoreFragmentsLexicalBm25(query, taggedLines).map { (line, score) ->
            val entity = factByLine[line]
            val stabilityBoost = if (entity != null && entity.accessCount > 0) {
                1.0 + (kotlin.math.ln(1.0 + entity.accessCount.toDouble()) * 0.03).coerceAtMost(0.12)
            } else 1.0
            line to (score * stabilityBoost)
        }.sortedByDescending { it.second }

        if (!effectiveSemanticVerified()) {
            val selectedLines = applyMmrSelection(
                scoredCandidates = lexicalScored.take(candidateLimit),
                topK = topK,
                lambda = mmrLambda
            )
            return@withContext selectedLines.mapNotNull { factByLine[it] }
        }

        val queryVector = embedText(
            text = query,
            role = TextRole.QUERY,
            taskType = EmbeddingType.RETRIEVAL_QUERY
        )
        if (queryVector.isEmpty()) {
            val selectedLines = applyMmrSelection(
                scoredCandidates = lexicalScored.take(candidateLimit),
                topK = topK,
                lambda = mmrLambda
            )
            return@withContext selectedLines.mapNotNull { factByLine[it] }
        }

        val denseScored = activeFacts.mapIndexedNotNull { idx, fact ->
            val line = fact.toTaggedLine()
            val persistedVec = fact.toFloatArray()
            val factVector = if (persistedVec.isNotEmpty()) {
                persistedVec
            } else {
                embedDocumentForLtm(line)
            }
            if (factVector.isEmpty()) return@mapIndexedNotNull null
            val sim = cosineSimilarity(queryVector, factVector)
            val recencyBonus = (idx.toFloat() / activeFacts.size.coerceAtLeast(1)) * 0.03f
            val accessBonus = (kotlin.math.ln(1.0 + fact.accessCount.toDouble()).toFloat() * 0.015f).coerceAtMost(0.05f)
            if (sim >= minSimilarity) line to (sim + recencyBonus + accessBonus).toDouble() else null
        }.sortedByDescending { it.second }

        if (denseScored.isEmpty()) {
            val selectedLines = applyMmrSelection(
                scoredCandidates = lexicalScored.take(candidateLimit),
                topK = topK,
                lambda = mmrLambda
            )
            return@withContext selectedLines.mapNotNull { factByLine[it] }
        }

        val rrfK = 60.0
        val rrfScores = LinkedHashMap<String, Double>()
        denseScored.take(candidateLimit).forEachIndexed { rank, (line, _) ->
            rrfScores[line] = (rrfScores[line] ?: 0.0) + (1.15 / (rrfK + rank + 1))
        }
        lexicalScored.take(candidateLimit).forEachIndexed { rank, (line, _) ->
            rrfScores[line] = (rrfScores[line] ?: 0.0) + (1.0 / (rrfK + rank + 1))
        }

        val fusedCandidates = rrfScores.entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }

        val selectedLines = applyMmrSelection(
            scoredCandidates = fusedCandidates,
            topK = topK,
            lambda = mmrLambda
        )
        selectedLines.mapNotNull { factByLine[it] }
    }

    /**
     * Produces a detailed per-candidate breakdown of Dense Cosine, Enhanced Lexical BM25,
     * RRF fusion, and MMR selection for the in-app and ADB DevTools debuggers.
     */
    suspend fun explainRankLtmFacts(
        query: String,
        facts: List<com.birkneo.Renai.data.entity.LtmFactEntity>,
        topK: Int = 5,
        minSimilarity: Float = 0.20f,
        mmrLambda: Double = 0.75
    ): com.birkneo.Renai.debug.DebugRagBreakdown = withContext(Dispatchers.Default) {
        val started = System.currentTimeMillis()
        ensureLoaded()
        val activeFacts = facts.filter { it.isActive() }
        val taggedLines = activeFacts.map { it.toTaggedLine() }
        val lexicalMap = scoreFragmentsLexicalBm25(query, taggedLines).toMap()
        val semanticActive = effectiveSemanticVerified()
        val queryVector = if (semanticActive && query.isNotBlank()) {
            embedText(query, TextRole.QUERY, EmbeddingType.RETRIEVAL_QUERY)
        } else FloatArray(0)

        val denseScores = LinkedHashMap<String, Float>()
        if (semanticActive && queryVector.isNotEmpty()) {
            activeFacts.forEach { fact ->
                val line = fact.toTaggedLine()
                val vec = fact.toFloatArray().takeIf { it.isNotEmpty() } ?: embedDocumentForLtm(line)
                if (vec.isNotEmpty()) {
                    denseScores[line] = cosineSimilarity(queryVector, vec)
                }
            }
        }

        val selectedSet = rankLtmFacts(query, activeFacts, topK, minSimilarity, mmrLambda)
            .map { it.toTaggedLine() }
            .toSet()
        val rrfK = 60.0
        val denseRanked = denseScores.entries.filter { it.value >= minSimilarity }.sortedByDescending { it.value }
        val lexicalRanked = lexicalMap.entries.sortedByDescending { it.value }
        val rrfMap = LinkedHashMap<String, Double>()
        denseRanked.forEachIndexed { idx, entry ->
            rrfMap[entry.key] = (rrfMap[entry.key] ?: 0.0) + (1.15 / (rrfK + idx + 1))
        }
        lexicalRanked.forEachIndexed { idx, entry ->
            rrfMap[entry.key] = (rrfMap[entry.key] ?: 0.0) + (1.0 / (rrfK + idx + 1))
        }

        val candidates = activeFacts.map { fact ->
            val line = fact.toTaggedLine()
            val selected = line in selectedSet
            com.birkneo.Renai.debug.DebugRagCandidateScore(
                id = fact.id,
                label = line.take(140),
                denseCosine = denseScores[line],
                lexicalBm25 = (lexicalMap[line] ?: 0.0).toFloat(),
                rrfScore = (rrfMap[line] ?: 0.0).toFloat(),
                mmrScore = (rrfMap[line] ?: lexicalMap[line] ?: 0.0).toFloat(),
                selected = selected,
                rejectionReason = if (selected) null else "Not in top-$topK MMR selection"
            )
        }.sortedByDescending { if (it.selected) 1f + it.mmrScore else it.mmrScore }

        com.birkneo.Renai.debug.DebugRagBreakdown(
            source = "ltm_facts",
            query = query,
            timestampMs = System.currentTimeMillis(),
            retrievalMode = getRetrievalModeDescription(),
            semanticVerified = semanticActive,
            fts5Available = false,
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(0L),
            candidates = candidates
        )
    }

    internal fun rankFragmentsLexicalBm25(
        query: String,
        fragments: List<String>,
        topK: Int,
        mmrLambda: Double = 0.75
    ): List<String> {
        if (fragments.isEmpty() || query.isBlank() || topK <= 0) return emptyList()
        val scored = scoreFragmentsLexicalBm25(query, fragments)
        return applyMmrSelection(scored, topK, mmrLambda)
    }

    companion object {
        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "what", "where",
            "when", "how", "why", "who", "are", "was", "were", "can", "could",
            "would", "should", "into", "about", "there", "their", "have", "has"
        )

    /**
     * Scores fragments using BM25 enriched with:
     * 1. camelCase & snake_case identifier sub-tokenization
     * 2. Lightweight morphological suffix stemming (`-ing`, `-tion`, `-ed`, `-es`, `-s`)
     * 3. Character 3-gram Jaccard fuzzy bonus for partial/typo resilience
     * 4. Temporal Recency & Priority Tag (`[PREF]` / `[GOAL]`) salience boost
     */
    internal fun scoreFragmentsLexicalBm25(
        query: String,
        fragments: List<String>
    ): List<Pair<String, Double>> {
        if (fragments.isEmpty() || query.isBlank()) return emptyList()

        val queryTerms = tokenizeAndStem(query)
        val queryTrigrams = buildCharTrigrams(query)
        if (queryTerms.isEmpty() && queryTrigrams.isEmpty()) return emptyList()

        val k1 = 1.5
        val b = 0.75
        val nDocs = fragments.size
        val docTermFreqs = ArrayList<Map<String, Int>>(nDocs)
        val docLengths = IntArray(nDocs)
        val docFreq = HashMap<String, Int>()
        var totalLength = 0

        for ((idx, fragment) in fragments.withIndex()) {
            val terms = tokenizeAndStem(fragment, removeStopWords = false)
            docLengths[idx] = terms.size
            totalLength += terms.size
            val tf = HashMap<String, Int>()
            for (t in terms) {
                tf[t] = (tf[t] ?: 0) + 1
            }
            docTermFreqs.add(tf)
            for (unique in tf.keys) {
                docFreq[unique] = (docFreq[unique] ?: 0) + 1
            }
        }

        val avgDl = (totalLength.toDouble() / nDocs.coerceAtLeast(1)).coerceAtLeast(1.0)
        val scored = mutableListOf<Pair<String, Double>>()

        for ((idx, fragment) in fragments.withIndex()) {
            val tfMap = docTermFreqs[idx]
            val dl = docLengths[idx].coerceAtLeast(1)
            var bm25Score = 0.0
            for (qTerm in queryTerms) {
                val tf = tfMap[qTerm] ?: 0
                if (tf <= 0) continue
                val df = docFreq[qTerm] ?: 0
                val idf = kotlin.math.ln(1.0 + (nDocs - df + 0.5) / (df + 0.5))
                val denom = tf + k1 * (1.0 - b + b * (dl / avgDl))
                bm25Score += idf * ((tf * (k1 + 1.0)) / denom)
            }

            // Character 3-gram Jaccard bonus (catches partial stems / identifiers when exact token misses)
            val trigramSim = if (queryTrigrams.isNotEmpty()) {
                val docTrigrams = buildCharTrigrams(fragment)
                LtmConsolidator.jaccardSimilarity(queryTrigrams, docTrigrams)
            } else 0.0

            if (bm25Score > 0.0 || trigramSim >= 0.16) {
                // Temporal recency bias: newer consolidated facts (higher index) get up to +8% boost
                val recencyMultiplier = 1.0 + (idx.toDouble() / nDocs.coerceAtLeast(1)) * 0.08
                // Salience boost for explicit user preferences
                val tagMultiplier = if (fragment.startsWith(LtmConsolidator.TAG_PREF)) 1.08 else 1.0
                val combinedScore = (bm25Score + (trigramSim * 1.25)) * recencyMultiplier * tagMultiplier
                scored.add(fragment to combinedScore)
            }
        }

        return scored.sortedByDescending { it.second }
    }

    /**
     * Maximal Marginal Relevance (MMR) selection:
     * Iteratively picks fragments that maximize `lambda * NormRelevance(d) - (1 - lambda) * maxSim(d, selected)`
     * so top-K results never waste mobile context budget on near-duplicate memories.
     */
    internal fun applyMmrSelection(
        scoredCandidates: List<Pair<String, Double>>,
        topK: Int,
        lambda: Double = 0.75
    ): List<String> {
        if (scoredCandidates.isEmpty() || topK <= 0) return emptyList()
        if (scoredCandidates.size <= 1) return listOf(scoredCandidates.first().first)

        val maxScore = scoredCandidates.maxOf { it.second }.coerceAtLeast(1e-6)
        val remaining = scoredCandidates.map { (frag, rawScore) ->
            Triple(frag, rawScore / maxScore, tokenizeAndStem(frag).toSet())
        }.toMutableList()

        val selected = mutableListOf<Pair<String, Set<String>>>()

        while (selected.size < topK && remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestMmrScore = Double.NEGATIVE_INFINITY

            for (i in remaining.indices) {
                val (_, normRel, candTokens) = remaining[i]
                val maxRedundancy = if (selected.isEmpty()) {
                    0.0
                } else {
                    selected.maxOf { (_, selTokens) ->
                        LtmConsolidator.jaccardSimilarity(candTokens, selTokens)
                    }
                }
                val mmr = (lambda * normRel) - ((1.0 - lambda) * maxRedundancy)
                if (mmr > bestMmrScore) {
                    bestMmrScore = mmr
                    bestIdx = i
                }
            }

            val chosen = remaining.removeAt(bestIdx)
            selected.add(chosen.first to chosen.third)
        }

        return selected.map { it.first }
    }

    internal fun tokenizeAndStem(text: String, removeStopWords: Boolean = true): List<String> {
        val rawTokens = text.split(Regex("[^\\p{L}\\p{N}_]+"))
            .filter { it.length >= 2 }

        val result = ArrayList<String>(rawTokens.size * 2)
        for (raw in rawTokens) {
            val lower = raw.lowercase()
            if (!removeStopWords || lower !in STOP_WORDS) {
                result.add( lower)
                val stem = stemToken(lower)
                if (stem != lower && stem.length >= 3) {
                    result.add(stem)
                }
            }
            // Split camelCase / snake_case into sub-tokens
            val subs = raw.split(Regex("(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|_"))
            if (subs.size > 1) {
                for (sub in subs) {
                    val subLower = sub.lowercase()
                    if (subLower.length >= 2 && (!removeStopWords || subLower !in STOP_WORDS)) {
                        result.add(subLower)
                        val subStem = stemToken(subLower)
                        if (subStem != subLower && subStem.length >= 3) {
                            result.add(subStem)
                        }
                    }
                }
            }
        }
        return if (removeStopWords) result.distinct() else result
    }

    internal fun stemToken(token: String): String {
        if (token.length <= 4) return token
        return when {
            token.endsWith("ication") && token.length > 9 -> token.dropLast(7) + "y"
            token.endsWith("ation") && token.length > 7 -> token.dropLast(5)
            token.endsWith("ments") && token.length > 7 -> token.dropLast(5)
            token.endsWith("ment") && token.length > 6 -> token.dropLast(4)
            token.endsWith("ings") && token.length > 6 -> token.dropLast(4)
            token.endsWith("ing") && token.length > 5 -> token.dropLast(3)
            token.endsWith("ies") && token.length > 5 -> token.dropLast(3) + "y"
            token.endsWith("ed") && token.length > 4 -> token.dropLast(2)
            token.endsWith("es") && token.length > 4 -> token.dropLast(2)
            token.endsWith("s") && !token.endsWith("ss") && token.length > 4 -> token.dropLast(1)
            else -> token
        }
    }

    private fun buildCharTrigrams(text: String): Set<String> {
        val normalized = text.lowercase(java.util.Locale.ROOT)
            .replace(Regex("^\\[[\\p{L}]+]\\s*"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
        val codePoints = normalized.codePoints().toArray()
        if (codePoints.size < 3) return emptySet()
        val trigrams = HashSet<String>(codePoints.size)
        for (i in 0..codePoints.size - 3) {
            val tri = String(codePoints, i, 3)
            if (tri.none(Char::isWhitespace)) {
                trigrams.add(tri)
            }
        }
        return trigrams
    }
    }

    fun close() {
        try {
            textEmbedder?.close()
        } catch (_: Throwable) {}
        textEmbedder = null
        interpreter?.close()
        interpreter = null
        gpuDelegate?.close()
        gpuDelegate = null
        embeddingCache.clear()
        isSemanticVerified = false
        isTensorSignatureVerified = false
        isLoaded = false
    }
}
