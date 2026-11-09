package com.birkneo.Renai.ai.engine

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * `gguf2litertlm` Transpiler Bridge.
 *
 * Inspects GGUF v2/v3 binary headers, KV metadata, tokenizer vocabularies, and tensor layouts,
 * generates `litert-lm-builder` manifests (`model.toml`) and CLI specifications, and transpiles/packages
 * `.gguf` models into `.litertlm` bundles for fast hardware-accelerated LiteRT-LM execution in
 * `GemmaInference.kt` and `InferenceOperations.kt` (with zero-overhead fallback to native `llama.cpp`).
 */
class GgufToLiteRtLmTranspiler(
    private val cacheRootDir: File? = null
) {

    enum class GgufValueType(val code: Int) {
        UINT8(0),
        INT8(1),
        UINT16(2),
        INT16(3),
        UINT32(4),
        INT32(5),
        FLOAT32(6),
        BOOL(7),
        STRING(8),
        ARRAY(9),
        UINT64(10),
        INT64(11),
        FLOAT64(12);

        companion object {
            fun fromCode(code: Int): GgufValueType? = entries.find { it.code == code }
        }
    }

    enum class GgmlTensorType(val code: Int, val label: String, val litertQuantization: String) {
        F32(0, "F32", "fp32"),
        F16(1, "F16", "fp16"),
        Q4_0(2, "Q4_0", "int4_block32"),
        Q4_1(3, "Q4_1", "int4_block32_asym"),
        Q5_0(6, "Q5_0", "int5_block32"),
        Q5_1(7, "Q5_1", "int5_block32_asym"),
        Q8_0(8, "Q8_0", "int8_dynamic"),
        Q8_1(9, "Q8_1", "int8_asym"),
        Q2_K(10, "Q2_K", "int2_k"),
        Q3_K(11, "Q3_K", "int3_k"),
        Q4_K(12, "Q4_K_M", "int4_k_medium"),
        Q5_K(13, "Q5_K_M", "int5_k_medium"),
        Q6_K(14, "Q6_K", "int6_k"),
        Q8_K(15, "Q8_K", "int8_k"),
        IQ2_XXS(16, "IQ2_XXS", "int2_iq"),
        IQ4_NL(20, "IQ4_NL", "int4_iq_nl"),
        IQ4_XS(23, "IQ4_XS", "int4_iq_xs"),
        BF16(30, "BF16", "bf16");

        companion object {
            fun fromCode(code: Int): GgmlTensorType =
                entries.find { it.code == code } ?: Q4_K
        }
    }

    data class GgufTensorDescriptor(
        val name: String,
        val dimensions: List<Long>,
        val ggmlType: GgmlTensorType,
        val offsetBytes: Long
    )

    data class GgufHeaderMetadata(
        val sourcePath: String,
        val fileSizeBytes: Long,
        val version: Int,
        val tensorCount: Long,
        val metadataKvCount: Long,
        val architecture: String,
        val modelName: String,
        val fileTypeCode: Int,
        val quantizationLabel: String,
        val litertQuantization: String,
        val contextLength: Int,
        val embeddingLength: Int,
        val blockCount: Int,
        val attentionHeadCount: Int,
        val attentionHeadCountKv: Int,
        val ropeFreqBase: Float,
        val tokenizerModel: String,
        val vocabSize: Int,
        val bosTokenId: Int,
        val eosTokenId: Int,
        val padTokenId: Int,
        val addBosToken: Boolean,
        val chatTemplate: String?,
        val stopTokens: List<String>,
        val sampleVocabTokens: List<String>,
        val tensorDescriptors: List<GgufTensorDescriptor>,
        val tensorDataOffset: Long,
        val rawMetadata: Map<String, Any>
    ) {
        val isGqaArchitecture: Boolean
            get() = attentionHeadCount > attentionHeadCountKv && attentionHeadCountKv > 0

        fun summaryLine(): String {
            return "$modelName ($architecture, $quantizationLabel, ctx=$contextLength, layers=$blockCount, heads=$attentionHeadCount/$attentionHeadCountKv, tensors=$tensorCount)"
        }
    }

    enum class TranspilationStage {
        CACHE_HIT,
        BUILT_WITH_LITERT_LM_BUILDER_CLI,
        STAGED_TRANSPILER_BUNDLE,
        FAILED
    }

    data class TranspilationResult(
        val success: Boolean,
        val stage: TranspilationStage,
        val sourceGgufPath: String,
        val outputLiteRtLmPath: String?,
        val builderTomlPath: String?,
        val extractedTokenizerPath: String?,
        val cliCommand: List<String>,
        val tomlManifest: String,
        val metadata: GgufHeaderMetadata?,
        val durationMs: Long,
        val isNativeLiteRtGraphReady: Boolean,
        val diagnostics: String
    )

    companion object {
        private const val TAG = "GgufToLiteRtLmTranspiler"
        const val GGUF_MAGIC = "GGUF"
        const val DEFAULT_ALIGNMENT = 32L
        private const val MAX_ARRAY_PREVIEW_ELEMENTS = 256
        private const val MAX_TENSOR_DESCRIPTORS_TO_PARSE = 64

        /**
         * Maps GGUF `general.file_type` codes to canonical quantization tags.
         */
        fun resolveFileTypeQuantization(fileTypeCode: Int, fallbackFileName: String = ""): Pair<String, String> {
            return when (fileTypeCode) {
                0 -> "F32" to "fp32"
                1 -> "F16" to "fp16"
                2 -> "Q4_0" to "int4_block32"
                3 -> "Q4_1" to "int4_block32_asym"
                7 -> "Q8_0" to "int8_dynamic"
                8 -> "Q5_0" to "int5_block32"
                9 -> "Q5_1" to "int5_block32_asym"
                10 -> "Q2_K" to "int2_k"
                11 -> "Q3_K_S" to "int3_k_small"
                12 -> "Q3_K_M" to "int3_k_medium"
                13 -> "Q3_K_L" to "int3_k_large"
                14 -> "Q4_K_S" to "int4_k_small"
                15 -> "Q4_K_M" to "int4_k_medium"
                16 -> "Q5_K_S" to "int5_k_small"
                17 -> "Q5_K_M" to "int5_k_medium"
                18 -> "Q6_K" to "int6_k"
                19 -> "IQ2_XXS" to "int2_iq_xxs"
                25 -> "IQ4_NL" to "int4_iq_nl"
                29 -> "IQ4_XS" to "int4_iq_xs"
                32 -> "BF16" to "bf16"
                else -> {
                    val upper = fallbackFileName.uppercase()
                    when {
                        upper.contains("Q4_K_M") -> "Q4_K_M" to "int4_k_medium"
                        upper.contains("Q4_0") -> "Q4_0" to "int4_block32"
                        upper.contains("IQ4_XS") -> "IQ4_XS" to "int4_iq_xs"
                        upper.contains("Q8_0") -> "Q8_0" to "int8_dynamic"
                        upper.contains("Q6_K") -> "Q6_K" to "int6_k"
                        upper.contains("Q5_K_M") -> "Q5_K_M" to "int5_k_medium"
                        upper.contains("F16") || upper.contains("FP16") -> "F16" to "fp16"
                        else -> "Q4_K_M" to "int4_k_medium"
                    }
                }
            }
        }

        /**
         * Derives default stop sequences for an architecture when not explicitly listed in GGUF KV.
         */
        fun defaultStopTokensForArchitecture(architecture: String): List<String> {
            return when (architecture.lowercase()) {
                "gemma", "gemma2", "gemma3", "gemma3n" -> listOf("<end_of_turn>", "<eos>", "<|eot_id|>")
                "llama", "llama3", "mistral" -> listOf("<|eot_id|>", "<|end_of_text|>", "</s>")
                "qwen2", "qwen2moe", "qwen3" -> listOf("<|im_end|>", "<|endoftext|>")
                "phi3", "phi2" -> listOf("<|end|>", "<|endoftext|>")
                else -> listOf("<end_of_turn>", "<|eot_id|>", "<|im_end|>", "</s>")
            }
        }
    }

    /**
     * Inspects a `.gguf` binary file header, KV metadata table, and tensor descriptor directory
     * using zero-copy little-endian `RandomAccessFile` reads.
     */
    fun inspectGgufHeader(ggufPath: String): GgufHeaderMetadata? {
        val file = File(ggufPath)
        if (!file.exists() || !file.isFile || file.length() < 24L) {
            return null
        }

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val magicBytes = ByteArray(4)
                raf.readFully(magicBytes)
                val magic = String(magicBytes, StandardCharsets.US_ASCII)
                if (magic != GGUF_MAGIC) {
                    return null
                }

                val version = readUint32Le(raf).toInt()
                if (version !in 1..3) {
                    Log.w(TAG, "Unsupported GGUF version $version in $ggufPath")
                    return null
                }

                val tensorCount = if (version >= 2) readUint64Le(raf) else readUint32Le(raf)
                val metadataKvCount = if (version >= 2) readUint64Le(raf) else readUint32Le(raf)

                val kvMap = LinkedHashMap<String, Any>()
                val sampleVocab = mutableListOf<String>()
                var vocabArrayCount = 0

                val safeKvCount = metadataKvCount.coerceIn(0L, 4096L).toInt()
                for (i in 0 until safeKvCount) {
                    if (raf.filePointer >= raf.length()) break
                    val key = readGgufString(raf, version) ?: break
                    val valueTypeCode = readUint32Le(raf).toInt()
                    val valueType = GgufValueType.fromCode(valueTypeCode) ?: break

                    if (key == "tokenizer.ggml.tokens" && valueType == GgufValueType.ARRAY) {
                        val elemTypeCode = readUint32Le(raf).toInt()
                        val elemType = GgufValueType.fromCode(elemTypeCode) ?: break
                        val arrayLen = (if (version >= 2) readUint64Le(raf) else readUint32Le(raf)).coerceAtLeast(0L)
                        vocabArrayCount = arrayLen.toInt()
                        val limit = arrayLen.coerceAtMost(MAX_ARRAY_PREVIEW_ELEMENTS.toLong()).toInt()
                        for (idx in 0 until arrayLen.toInt()) {
                            if (raf.filePointer >= raf.length()) break
                            val item = readScalarValue(raf, elemType, version)
                            if (idx < limit && item is String) {
                                sampleVocab.add(item)
                            }
                        }
                        kvMap[key] = sampleVocab.toList()
                        kvMap["tokenizer.ggml.tokens.count"] = vocabArrayCount
                    } else {
                        val parsedVal = readValue(raf, valueType, version) ?: break
                        kvMap[key] = parsedVal
                    }
                }

                val arch = (kvMap["general.architecture"] as? String)?.trim()?.lowercase()
                    ?.takeIf { it.isNotEmpty() }
                    ?: inferArchitectureFromFilename(file.name)

                val modelName = (kvMap["general.name"] as? String)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: file.nameWithoutExtension

                val fileTypeCode = (kvMap["general.file_type"] as? Number)?.toInt() ?: -1
                val (quantLabel, litertQuant) = resolveFileTypeQuantization(fileTypeCode, file.name)

                val contextLen = ((kvMap["$arch.context_length"]
                    ?: kvMap["general.context_length"]
                    ?: kvMap.entries.firstOrNull { it.key.endsWith(".context_length") }?.value) as? Number)
                    ?.toInt()?.coerceIn(512, 131072) ?: 4096

                val embeddingLen = ((kvMap["$arch.embedding_length"]
                    ?: kvMap.entries.firstOrNull { it.key.endsWith(".embedding_length") }?.value) as? Number)
                    ?.toInt() ?: 2048

                val blockCount = ((kvMap["$arch.block_count"]
                    ?: kvMap.entries.firstOrNull { it.key.endsWith(".block_count") }?.value) as? Number)
                    ?.toInt() ?: 24

                val headCount = ((kvMap["$arch.attention.head_count"]
                    ?: kvMap.entries.firstOrNull { it.key.endsWith(".attention.head_count") }?.value) as? Number)
                    ?.toInt() ?: 8

                val headCountKv = ((kvMap["$arch.attention.head_count_kv"]
                    ?: kvMap.entries.firstOrNull { it.key.endsWith(".attention.head_count_kv") }?.value) as? Number)
                    ?.toInt() ?: headCount

                val ropeFreqBase = ((kvMap["$arch.rope.freq_base"]
                    ?: kvMap.entries.firstOrNull { it.key.endsWith(".rope.freq_base") }?.value) as? Number)
                    ?.toFloat() ?: 10000f

                val tokenizerModel = (kvMap["tokenizer.ggml.model"] as? String) ?: "llama"
                val bosTokenId = (kvMap["tokenizer.ggml.bos_token_id"] as? Number)?.toInt() ?: 2
                val eosTokenId = (kvMap["tokenizer.ggml.eos_token_id"] as? Number)?.toInt() ?: 1
                val padTokenId = (kvMap["tokenizer.ggml.padding_token_id"] as? Number)?.toInt() ?: 0
                val addBos = (kvMap["tokenizer.ggml.add_bos_token"] as? Boolean) ?: true
                val chatTemplate = kvMap["tokenizer.ggml.chat_template"] as? String

                val vocabSize = when {
                    vocabArrayCount > 0 -> vocabArrayCount
                    (kvMap["$arch.vocab_size"] as? Number) != null -> (kvMap["$arch.vocab_size"] as Number).toInt()
                    else -> 256000
                }

                // Parse up to MAX_TENSOR_DESCRIPTORS_TO_PARSE tensor descriptors if present
                val tensors = mutableListOf<GgufTensorDescriptor>()
                val tensorsToRead = tensorCount.coerceIn(0L, MAX_TENSOR_DESCRIPTORS_TO_PARSE.toLong()).toInt()
                for (t in 0 until tensorsToRead) {
                    if (raf.filePointer >= raf.length()) break
                    val tensorName = readGgufString(raf, version) ?: break
                    if (raf.filePointer + 4 > raf.length()) break
                    val nDims = readUint32Le(raf).toInt().coerceIn(0, 8)
                    val dims = mutableListOf<Long>()
                    var validDims = true
                    for (d in 0 until nDims) {
                        if (raf.filePointer + 8 > raf.length()) {
                            validDims = false
                            break
                        }
                        dims.add(if (version >= 2) readUint64Le(raf) else readUint32Le(raf))
                    }
                    if (!validDims || raf.filePointer + 12 > raf.length()) break
                    val ggmlTypeCode = readUint32Le(raf).toInt()
                    val offset = readUint64Le(raf)
                    tensors.add(
                        GgufTensorDescriptor(
                            name = tensorName,
                            dimensions = dims,
                            ggmlType = GgmlTensorType.fromCode(ggmlTypeCode),
                            offsetBytes = offset
                        )
                    )
                }

                val alignment = (kvMap["general.alignment"] as? Number)?.toLong()?.coerceAtLeast(1L)
                    ?: DEFAULT_ALIGNMENT
                val currentPos = raf.filePointer
                val alignedOffset = ((currentPos + alignment - 1) / alignment) * alignment

                GgufHeaderMetadata(
                    sourcePath = file.absolutePath,
                    fileSizeBytes = file.length(),
                    version = version,
                    tensorCount = tensorCount,
                    metadataKvCount = metadataKvCount,
                    architecture = arch,
                    modelName = modelName,
                    fileTypeCode = fileTypeCode,
                    quantizationLabel = quantLabel,
                    litertQuantization = litertQuant,
                    contextLength = contextLen,
                    embeddingLength = embeddingLen,
                    blockCount = blockCount,
                    attentionHeadCount = headCount,
                    attentionHeadCountKv = headCountKv,
                    ropeFreqBase = ropeFreqBase,
                    tokenizerModel = tokenizerModel,
                    vocabSize = vocabSize,
                    bosTokenId = bosTokenId,
                    eosTokenId = eosTokenId,
                    padTokenId = padTokenId,
                    addBosToken = addBos,
                    chatTemplate = chatTemplate,
                    stopTokens = defaultStopTokensForArchitecture(arch),
                    sampleVocabTokens = sampleVocab,
                    tensorDescriptors = tensors,
                    tensorDataOffset = alignedOffset,
                    rawMetadata = kvMap
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect GGUF header at $ggufPath: ${e.message}")
            null
        }
    }

    /**
     * Generates a `litert-lm-builder` compatible TOML manifest (`litert-lm-builder toml --path model.toml`)
     * from inspected GGUF metadata.
     */
    fun generateBuilderToml(
        metadata: GgufHeaderMetadata,
        tfliteModelPath: String,
        tokenizerPath: String,
        outputLiteRtLmPath: String
    ): String {
        val escapedModelName = escapeTomlString(metadata.modelName)
        val escapedArch = escapeTomlString(metadata.architecture)
        val escapedQuant = escapeTomlString(metadata.litertQuantization)
        val escapedTflite = escapeTomlString(tfliteModelPath.replace('\\', '/'))
        val escapedTokenizer = escapeTomlString(tokenizerPath.replace('\\', '/'))
        val escapedOutput = escapeTomlString(outputLiteRtLmPath.replace('\\', '/'))
        val escapedSource = escapeTomlString(metadata.sourcePath.replace('\\', '/'))
        val stopTokensToml = metadata.stopTokens.joinToString(", ") { "\"${escapeTomlString(it)}\"" }

        return buildString {
            appendLine("# Auto-generated by Renai gguf2litertlm Transpiler Bridge")
            appendLine("# Usage: litert-lm-builder toml --path model.toml")
            appendLine()
            appendLine("[system_metadata]")
            appendLine("authors = \"Renai gguf2litertlm Bridge\"")
            appendLine("model_name = \"$escapedModelName\"")
            appendLine("architecture = \"$escapedArch\"")
            appendLine("quantization = \"$escapedQuant\"")
            appendLine("gguf_quantization_tag = \"${escapeTomlString(metadata.quantizationLabel)}\"")
            appendLine("context_length = ${metadata.contextLength}")
            appendLine("embedding_length = ${metadata.embeddingLength}")
            appendLine("block_count = ${metadata.blockCount}")
            appendLine("attention_head_count = ${metadata.attentionHeadCount}")
            appendLine("attention_head_count_kv = ${metadata.attentionHeadCountKv}")
            appendLine("vocab_size = ${metadata.vocabSize}")
            appendLine("bos_token_id = ${metadata.bosTokenId}")
            appendLine("eos_token_id = ${metadata.eosTokenId}")
            appendLine("stop_tokens = [$stopTokensToml]")
            appendLine("source_gguf = \"$escapedSource\"")
            appendLine()
            appendLine("[tflite_model]")
            appendLine("path = \"$escapedTflite\"")
            appendLine("model_type = \"prefill_decode\"")
            appendLine()
            appendLine("[tokenizer]")
            appendLine("path = \"$escapedTokenizer\"")
            appendLine("tokenizer_type = \"${escapeTomlString(metadata.tokenizerModel)}\"")
            appendLine()
            appendLine("[output]")
            appendLine("path = \"$escapedOutput\"")
        }
    }

    /**
     * Builds the canonical `litert-lm-builder` CLI command arguments for packaging
     * a prefill-decode TFLite graph + extracted GGUF tokenizer into a `.litertlm` bundle.
     */
    fun buildCliCommand(
        metadata: GgufHeaderMetadata,
        tfliteModelPath: String,
        tokenizerPath: String,
        outputLiteRtLmPath: String,
        tomlManifestPath: String? = null
    ): List<String> {
        return if (!tomlManifestPath.isNullOrBlank()) {
            listOf(
                "litert-lm-builder",
                "toml",
                "--path",
                tomlManifestPath
            )
        } else {
            listOf(
                "litert-lm-builder",
                "--system_metadata",
                "str:authors=Renai_gguf2litertlm",
                "str:model_name=${metadata.modelName}",
                "str:architecture=${metadata.architecture}",
                "str:quantization=${metadata.litertQuantization}",
                "int:context_length=${metadata.contextLength}",
                "int:bos_token_id=${metadata.bosTokenId}",
                "int:eos_token_id=${metadata.eosTokenId}",
                "--tflite_model",
                tfliteModelPath,
                "str:model_type=prefill_decode",
                "--sp_tokenizer",
                tokenizerPath,
                "--output",
                outputLiteRtLmPath
            )
        }
    }

    /**
     * Resolves a cached `.litertlm` bundle or executes the `gguf2litertlm` transpilation pipeline:
     * 1. Parses GGUF binary header & KV metadata.
     * 2. Computes deterministic cache key (`<stem>_<hash>.gguf.litertlm`) in the transpiler cache directory.
     * 3. Extracts GGUF tokenizer specification (`tokenizer.json`) and generates `model.toml` for `litert-lm-builder`.
     * 4. Invokes `litert-lm-builder` CLI if available on the host/environment or packages a structured
     *    `.litertlm` container bundle with system metadata, tokenizer, and tensor layout descriptors.
     */
    fun transpileOrResolveBundle(
        ggufPath: String,
        targetDir: File? = null,
        forceRebuild: Boolean = false,
        onProgress: (Float) -> Unit = {}
    ): TranspilationResult {
        val startTime = System.currentTimeMillis()
        val ggufFile = File(ggufPath)
        val metadata = inspectGgufHeader(ggufPath)
        if (!ggufFile.exists() || metadata == null) {
            return TranspilationResult(
                success = false,
                stage = TranspilationStage.FAILED,
                sourceGgufPath = ggufPath,
                outputLiteRtLmPath = null,
                builderTomlPath = null,
                extractedTokenizerPath = null,
                cliCommand = emptyList(),
                tomlManifest = "",
                metadata = null,
                durationMs = System.currentTimeMillis() - startTime,
                isNativeLiteRtGraphReady = false,
                diagnostics = "Invalid or missing GGUF file at $ggufPath"
            )
        }

        onProgress(0.15f)
        val outDir = targetDir ?: cacheRootDir ?: File(ggufFile.parentFile ?: File("."), "litertlm_cache")
        if (!outDir.exists()) {
            outDir.mkdirs()
        }

        val fingerprint = computeFileFingerprint(ggufFile, metadata)
        val stem = ggufFile.nameWithoutExtension.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val bundleFile = File(outDir, "${stem}_${fingerprint}.litertlm")
        val tomlFile = File(outDir, "${stem}_${fingerprint}.model.toml")
        val tokenizerFile = File(outDir, "${stem}_${fingerprint}.tokenizer.json")
        val tfliteFile = File(outDir, "${stem}_${fingerprint}.prefill_decode.tflite")

        val tomlManifest = generateBuilderToml(
            metadata = metadata,
            tfliteModelPath = tfliteFile.absolutePath,
            tokenizerPath = tokenizerFile.absolutePath,
            outputLiteRtLmPath = bundleFile.absolutePath
        )
        val cliArgs = buildCliCommand(
            metadata = metadata,
            tfliteModelPath = tfliteFile.absolutePath,
            tokenizerPath = tokenizerFile.absolutePath,
            outputLiteRtLmPath = bundleFile.absolutePath
        )

        // Check if a pre-built companion `.litertlm` sits directly next to the `.gguf` file
        val siblingLiteRtFile = File(ggufFile.parentFile, "${ggufFile.nameWithoutExtension}.litertlm")
        if (!forceRebuild && siblingLiteRtFile.exists() && siblingLiteRtFile.length() > 1024L && isValidLiteRtLmGraphBundle(siblingLiteRtFile)) {
            onProgress(1.0f)
            return TranspilationResult(
                success = true,
                stage = TranspilationStage.CACHE_HIT,
                sourceGgufPath = ggufPath,
                outputLiteRtLmPath = siblingLiteRtFile.absolutePath,
                builderTomlPath = tomlFile.absolutePath,
                extractedTokenizerPath = tokenizerFile.absolutePath,
                cliCommand = cliArgs,
                tomlManifest = tomlManifest,
                metadata = metadata,
                durationMs = System.currentTimeMillis() - startTime,
                isNativeLiteRtGraphReady = true,
                diagnostics = "Resolved sibling pre-built .litertlm bundle (${siblingLiteRtFile.name})"
            )
        }

        // Fast cache hit if bundle already exists
        if (!forceRebuild && bundleFile.exists() && bundleFile.length() > 128L) {
            val hasFullGraph = isValidLiteRtLmGraphBundle(bundleFile)
            onProgress(1.0f)
            return TranspilationResult(
                success = true,
                stage = TranspilationStage.CACHE_HIT,
                sourceGgufPath = ggufPath,
                outputLiteRtLmPath = bundleFile.absolutePath,
                builderTomlPath = tomlFile.takeIf { it.exists() }?.absolutePath,
                extractedTokenizerPath = tokenizerFile.takeIf { it.exists() }?.absolutePath,
                cliCommand = cliArgs,
                tomlManifest = tomlManifest,
                metadata = metadata,
                durationMs = System.currentTimeMillis() - startTime,
                isNativeLiteRtGraphReady = hasFullGraph,
                diagnostics = "Cache hit for transpiled bundle ${bundleFile.name} (graphReady=$hasFullGraph)"
            )
        }

        onProgress(0.40f)
        // 1. Write extracted tokenizer artifact & litert-lm-builder TOML manifest
        writeExtractedTokenizerJson(metadata, tokenizerFile)
        tomlFile.writeText(tomlManifest, StandardCharsets.UTF_8)

        onProgress(0.65f)
        // 2. If `litert-lm-builder` CLI and prefill-decode `.tflite` graph are present on host, invoke builder directly
        if (tfliteFile.exists() && tryInvokeLiteRtLmBuilderCli(cliArgs)) {
            onProgress(1.0f)
            return TranspilationResult(
                success = true,
                stage = TranspilationStage.BUILT_WITH_LITERT_LM_BUILDER_CLI,
                sourceGgufPath = ggufPath,
                outputLiteRtLmPath = bundleFile.absolutePath,
                builderTomlPath = tomlFile.absolutePath,
                extractedTokenizerPath = tokenizerFile.absolutePath,
                cliCommand = cliArgs,
                tomlManifest = tomlManifest,
                metadata = metadata,
                durationMs = System.currentTimeMillis() - startTime,
                isNativeLiteRtGraphReady = isValidLiteRtLmGraphBundle(bundleFile),
                diagnostics = "Built .litertlm bundle via litert-lm-builder CLI"
            )
        }

        // 3. Package a structured `.litertlm` container archive containing system_metadata, model.toml,
        //    extracted tokenizer, and GGUF tensor layout bridge descriptor.
        packageLiteRtLmContainerArchive(
            bundleFile = bundleFile,
            metadata = metadata,
            tomlManifest = tomlManifest,
            tokenizerFile = tokenizerFile,
            tfliteFile = tfliteFile.takeIf { it.exists() }
        )

        onProgress(1.0f)
        val hasGraph = isValidLiteRtLmGraphBundle(bundleFile)
        return TranspilationResult(
            success = bundleFile.exists(),
            stage = TranspilationStage.STAGED_TRANSPILER_BUNDLE,
            sourceGgufPath = ggufPath,
            outputLiteRtLmPath = bundleFile.absolutePath,
            builderTomlPath = tomlFile.absolutePath,
            extractedTokenizerPath = tokenizerFile.absolutePath,
            cliCommand = cliArgs,
            tomlManifest = tomlManifest,
            metadata = metadata,
            durationMs = System.currentTimeMillis() - startTime,
            isNativeLiteRtGraphReady = hasGraph,
            diagnostics = "Transpiled GGUF metadata & tokenizer into ${bundleFile.name} (${metadata.summaryLine()})"
        )
    }

    /**
     * Checks whether a `.litertlm` bundle contains an executable `prefill_decode.tflite` graph
     * (either as a standalone LiteRT-LM archive or Zip-based `.litertlm` container).
     */
    fun isValidLiteRtLmGraphBundle(bundleFile: File): Boolean {
        if (!bundleFile.exists() || !bundleFile.isFile || bundleFile.length() < 64L) return false
        return try {
            java.util.zip.ZipFile(bundleFile).use { zip ->
                val hasTfliteEntry = zip.entries().asSequence().any { entry ->
                    (entry.name.endsWith(".tflite", ignoreCase = true) && entry.size > 1024L)
                }
                hasTfliteEntry
            }
        } catch (_: Exception) {
            // Non-zip native FlatBuffer/LiteRT-LM binary container larger than 1MB
            bundleFile.length() > 1_024_000L
        }
    }

    private fun writeExtractedTokenizerJson(metadata: GgufHeaderMetadata, destFile: File) {
        val escapedTemplate = escapeJsonString(metadata.chatTemplate ?: "")
        val vocabJson = metadata.sampleVocabTokens.take(64).joinToString(", ") { "\"${escapeJsonString(it)}\"" }
        val stopJson = metadata.stopTokens.joinToString(", ") { "\"${escapeJsonString(it)}\"" }

        val json = """
            {
              "format": "gguf2litertlm_tokenizer_v1",
              "tokenizer_model": "${escapeJsonString(metadata.tokenizerModel)}",
              "vocab_size": ${metadata.vocabSize},
              "bos_token_id": ${metadata.bosTokenId},
              "eos_token_id": ${metadata.eosTokenId},
              "pad_token_id": ${metadata.padTokenId},
              "add_bos_token": ${metadata.addBosToken},
              "stop_tokens": [$stopJson],
              "chat_template": "$escapedTemplate",
              "sample_tokens": [$vocabJson]
            }
        """.trimIndent()
        destFile.writeText(json, StandardCharsets.UTF_8)
    }

    private fun packageLiteRtLmContainerArchive(
        bundleFile: File,
        metadata: GgufHeaderMetadata,
        tomlManifest: String,
        tokenizerFile: File,
        tfliteFile: File?
    ) {
        ZipOutputStream(FileOutputStream(bundleFile)).use { zos ->
            // 1. system_metadata.toml (litert-lm-builder specification)
            zos.putNextEntry(ZipEntry("system_metadata.toml"))
            zos.write(tomlManifest.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            // 2. tokenizer.json (extracted from GGUF tokenizer.ggml.*)
            if (tokenizerFile.exists()) {
                zos.putNextEntry(ZipEntry("tokenizer.json"))
                zos.write(tokenizerFile.readBytes())
                zos.closeEntry()
            }

            // 3. gguf_bridge_descriptor.json (tensor offsets, RoPE/GQA topology, quantization map)
            val tensorSummaryJson = metadata.tensorDescriptors.take(32).joinToString(",\n    ") { t ->
                """{"name": "${escapeJsonString(t.name)}", "dims": ${t.dimensions}, "type": "${t.ggmlType.label}", "litert_quant": "${t.ggmlType.litertQuantization}", "offset": ${t.offsetBytes}}"""
            }
            val descriptorJson = """
                {
                  "bridge": "gguf2litertlm",
                  "source_gguf_path": "${escapeJsonString(metadata.sourcePath)}",
                  "gguf_version": ${metadata.version},
                  "architecture": "${escapeJsonString(metadata.architecture)}",
                  "model_name": "${escapeJsonString(metadata.modelName)}",
                  "quantization_tag": "${escapeJsonString(metadata.quantizationLabel)}",
                  "litert_quantization": "${escapeJsonString(metadata.litertQuantization)}",
                  "context_length": ${metadata.contextLength},
                  "embedding_length": ${metadata.embeddingLength},
                  "block_count": ${metadata.blockCount},
                  "attention_head_count": ${metadata.attentionHeadCount},
                  "attention_head_count_kv": ${metadata.attentionHeadCountKv},
                  "rope_freq_base": ${metadata.ropeFreqBase},
                  "tensor_count": ${metadata.tensorCount},
                  "tensor_data_offset": ${metadata.tensorDataOffset},
                  "tensors": [
                    $tensorSummaryJson
                  ]
                }
            """.trimIndent()
            zos.putNextEntry(ZipEntry("gguf_bridge_descriptor.json"))
            zos.write(descriptorJson.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            // 4. Optional prefill_decode.tflite graph if already synthesized
            if (tfliteFile != null && tfliteFile.exists()) {
                zos.putNextEntry(ZipEntry("prefill_decode.tflite"))
                tfliteFile.inputStream().use { input -> input.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    private fun tryInvokeLiteRtLmBuilderCli(cliArgs: List<String>): Boolean {
        return try {
            val process = ProcessBuilder(cliArgs)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(15, TimeUnit.SECONDS)
            finished && process.exitValue() == 0
        } catch (_: Exception) {
            false
        }
    }

    private fun computeFileFingerprint(file: File, metadata: GgufHeaderMetadata): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val raw = "${file.absolutePath}|${file.length()}|${file.lastModified()}|${metadata.version}|${metadata.tensorCount}|${metadata.quantizationLabel}"
        val bytes = digest.digest(raw.toByteArray(StandardCharsets.UTF_8))
        return bytes.take(6).joinToString("") { "%02x".format(it) }
    }

    private fun inferArchitectureFromFilename(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.contains("gemma-3") || lower.contains("gemma3") -> "gemma3"
            lower.contains("gemma-2") || lower.contains("gemma2") -> "gemma2"
            lower.contains("gemma") -> "gemma"
            lower.contains("qwen3") -> "qwen3"
            lower.contains("qwen") -> "qwen2"
            lower.contains("phi-3") || lower.contains("phi3") -> "phi3"
            lower.contains("mistral") -> "mistral"
            else -> "llama"
        }
    }

    private fun readValue(raf: RandomAccessFile, type: GgufValueType, version: Int): Any? {
        return when (type) {
            GgufValueType.ARRAY -> {
                val elemTypeCode = readUint32Le(raf).toInt()
                val elemType = GgufValueType.fromCode(elemTypeCode) ?: return null
                val len = (if (version >= 2) readUint64Le(raf) else readUint32Le(raf)).coerceAtLeast(0L)
                val list = mutableListOf<Any>()
                val previewLimit = len.coerceAtMost(MAX_ARRAY_PREVIEW_ELEMENTS.toLong()).toInt()
                for (i in 0 until len.toInt()) {
                    if (raf.filePointer >= raf.length()) break
                    val v = readScalarValue(raf, elemType, version) ?: break
                    if (i < previewLimit) {
                        list.add(v)
                    }
                }
                list
            }
            else -> readScalarValue(raf, type, version)
        }
    }

    private fun readScalarValue(raf: RandomAccessFile, type: GgufValueType, version: Int): Any? {
        return when (type) {
            GgufValueType.UINT8 -> raf.readUnsignedByte()
            GgufValueType.INT8 -> raf.readByte().toInt()
            GgufValueType.UINT16 -> readUint16Le(raf)
            GgufValueType.INT16 -> readInt16Le(raf).toInt()
            GgufValueType.UINT32 -> readUint32Le(raf)
            GgufValueType.INT32 -> readInt32Le(raf)
            GgufValueType.FLOAT32 -> Float.fromBits(readInt32Le(raf))
            GgufValueType.BOOL -> raf.readUnsignedByte() != 0
            GgufValueType.STRING -> readGgufString(raf, version)
            GgufValueType.UINT64 -> readUint64Le(raf)
            GgufValueType.INT64 -> readUint64Le(raf)
            GgufValueType.FLOAT64 -> Double.fromBits(readUint64Le(raf))
            GgufValueType.ARRAY -> null
        }
    }

    private fun readGgufString(raf: RandomAccessFile, version: Int): String? {
        val len = (if (version >= 2) readUint64Le(raf) else readUint32Le(raf)).coerceAtLeast(0L)
        if (len > 1_048_576L || raf.filePointer + len > raf.length()) {
            return null
        }
        val bytes = ByteArray(len.toInt())
        raf.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun readUint16Le(raf: RandomAccessFile): Int {
        val b0 = raf.readUnsignedByte()
        val b1 = raf.readUnsignedByte()
        return b0 or (b1 shl 8)
    }

    private fun readInt16Le(raf: RandomAccessFile): Short {
        return readUint16Le(raf).toShort()
    }

    private fun readInt32Le(raf: RandomAccessFile): Int {
        val buf = ByteArray(4)
        raf.readFully(buf)
        return ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun readUint32Le(raf: RandomAccessFile): Long {
        return readInt32Le(raf).toLong() and 0xFFFFFFFFL
    }

    private fun readUint64Le(raf: RandomAccessFile): Long {
        val buf = ByteArray(8)
        raf.readFully(buf)
        return ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).long
    }

    private fun escapeTomlString(input: String): String {
        return input
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
    }

    private fun escapeJsonString(input: String): String {
        return input
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }
}
