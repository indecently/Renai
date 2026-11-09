package com.birkneo.Renai.ai.engine

import com.birkneo.Renai.ai.HFModelFormatFilter
import com.birkneo.Renai.ai.HFSibling
import com.birkneo.Renai.util.HuggingFaceClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

class GgufEngineAndDiscoveryTest {

    @Test
    fun `EngineType detectFromPath identifies gguf and litertlm extensions`() {
        assertEquals(EngineType.GGUF, EngineType.detectFromPath("/data/user/0/models/Qwen2.5-3B-Instruct-Q4_K_M.gguf"))
        assertEquals(EngineType.LITERT, EngineType.detectFromPath("/data/user/0/models/gemma3-1b-it-int4.litertlm"))
        assertEquals(EngineType.LITERT, EngineType.detectFromPath("/data/user/0/models/model.bin"))
    }

    @Test
    fun `EngineType detectFromPath inspects GGUF magic header bytes`() {
        val tempFile = File.createTempFile("header_test", ".model")
        try {
            tempFile.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 0x03, 0x00))
            assertEquals(EngineType.GGUF, EngineType.detectFromPath(tempFile.absolutePath))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `HuggingFaceClient extracts quantization tags from GGUF filenames`() {
        assertEquals("Q4_K_M", HuggingFaceClient.extractQuantizationTag("Llama-3.2-3B-Instruct-Q4_K_M.gguf"))
        assertEquals("IQ4_XS", HuggingFaceClient.extractQuantizationTag("gemma-2-2b-it.IQ4_XS.gguf"))
        assertEquals("Q8_0", HuggingFaceClient.extractQuantizationTag("Phi-3.5-mini-instruct_q8_0.gguf"))
        assertEquals("F16", HuggingFaceClient.extractQuantizationTag("model-f16.gguf"))
    }

    @Test
    fun `HuggingFaceClient selects preferred Q4_K_M sibling for GGUF`() {
        val siblings = listOf(
            HFSibling(rfilename = "README.md"),
            HFSibling(rfilename = "model-Q2_K.gguf", size = 1_000_000L),
            HFSibling(rfilename = "model-Q4_K_M.gguf", size = 2_000_000L),
            HFSibling(rfilename = "model-F16.gguf", size = 6_000_000L)
        )
        val selected = HuggingFaceClient.selectBestSibling(siblings, HFModelFormatFilter.GGUF)
        assertNotNull(selected)
        assertEquals("model-Q4_K_M.gguf", selected?.rfilename)
    }

    @Test
    fun `HuggingFaceClient prefers portable LiteRT model over accelerator variants`() {
        val siblings = listOf(
            HFSibling(rfilename = "gemma-4-E2B-it-gpu.litertlm"),
            HFSibling(rfilename = "gemma-4-E2B-it-web.litertlm"),
            HFSibling(rfilename = "gemma-4-E2B-it.litertlm")
        )

        assertEquals(
            "gemma-4-E2B-it.litertlm",
            HuggingFaceClient.selectBestSibling(siblings, HFModelFormatFilter.LITERT)?.rfilename
        )
    }

    @Test
    fun `HuggingFaceClient resolves all split GGUF shards in order`() {
        val siblings = listOf(
            HFSibling(rfilename = "model-Q4_K_M-00002-of-00003.gguf"),
            HFSibling(rfilename = "model-Q4_K_M-00001-of-00003.gguf"),
            HFSibling(rfilename = "model-Q4_K_M-00003-of-00003.gguf"),
            HFSibling(rfilename = "other-Q8_0.gguf")
        )
        val shards = HuggingFaceClient.resolveAllShardsForFile(siblings, "model-Q4_K_M-00001-of-00003.gguf")
        assertEquals(
            listOf(
                "model-Q4_K_M-00001-of-00003.gguf",
                "model-Q4_K_M-00002-of-00003.gguf",
                "model-Q4_K_M-00003-of-00003.gguf"
            ),
            shards
        )
    }

    @Test
    fun `SamplingParams and ModelLoadConfig defaults preserve SLM stability invariants`() {
        val config = ModelLoadConfig(modelPath = "/models/test.gguf")
        assertEquals(0.05, config.samplingParams.minP, 1e-6)
        assertEquals(1.1, config.samplingParams.repeatPenalty, 1e-6)
        assertTrue(config.cpuThreads in 2..8)
    }

    @Test
    fun `GgufToLiteRtLmTranspiler inspects binary GGUF v3 header metadata and tensor descriptors`() {
        val tempGguf = createSyntheticGgufV3File("gemma-2-2b-it-Q4_K_M.gguf")
        try {
            val transpiler = GgufToLiteRtLmTranspiler()
            val metadata = transpiler.inspectGgufHeader(tempGguf.absolutePath)
            assertNotNull(metadata)
            val meta = metadata!!
            assertEquals(3, meta.version)
            assertEquals("gemma2", meta.architecture)
            assertEquals("gemma-2-2b-it", meta.modelName)
            assertEquals("Q4_K_M", meta.quantizationLabel)
            assertEquals("int4_k_medium", meta.litertQuantization)
            assertEquals(8192, meta.contextLength)
            assertEquals(2304, meta.embeddingLength)
            assertEquals(26, meta.blockCount)
            assertEquals(8, meta.attentionHeadCount)
            assertEquals(4, meta.attentionHeadCountKv)
            assertTrue(meta.isGqaArchitecture)
            assertEquals("llama", meta.tokenizerModel)
            assertEquals(2, meta.bosTokenId)
            assertEquals(1, meta.eosTokenId)
            assertEquals(4, meta.vocabSize)
            assertEquals(listOf("<pad>", "<eos>", "<bos>", "hello"), meta.sampleVocabTokens)
            assertEquals(2, meta.tensorDescriptors.size)
            assertEquals("token_embd.weight", meta.tensorDescriptors[0].name)
            assertEquals(listOf(2304L, 256000L), meta.tensorDescriptors[0].dimensions)
            assertEquals(GgufToLiteRtLmTranspiler.GgmlTensorType.Q4_K, meta.tensorDescriptors[0].ggmlType)
            assertTrue(meta.stopTokens.contains("<end_of_turn>"))
        } finally {
            tempGguf.delete()
        }
    }

    @Test
    fun `GgufToLiteRtLmTranspiler generates valid litert-lm-builder TOML manifest and CLI command`() {
        val tempGguf = createSyntheticGgufV3File("qwen2.5-3b-instruct-Q4_K_M.gguf")
        try {
            val transpiler = GgufToLiteRtLmTranspiler()
            val metadata = transpiler.inspectGgufHeader(tempGguf.absolutePath)!!
            val toml = transpiler.generateBuilderToml(
                metadata = metadata,
                tfliteModelPath = "/tmp/model.prefill_decode.tflite",
                tokenizerPath = "/tmp/tokenizer.json",
                outputLiteRtLmPath = "/tmp/output.litertlm"
            )
            assertTrue(toml.contains("[system_metadata]"))
            assertTrue(toml.contains("model_name = \"gemma-2-2b-it\""))
            assertTrue(toml.contains("quantization = \"int4_k_medium\""))
            assertTrue(toml.contains("[tflite_model]"))
            assertTrue(toml.contains("model_type = \"prefill_decode\""))
            assertTrue(toml.contains("[tokenizer]"))
            assertTrue(toml.contains("[output]"))

            val cliDirect = transpiler.buildCliCommand(
                metadata = metadata,
                tfliteModelPath = "/tmp/model.prefill_decode.tflite",
                tokenizerPath = "/tmp/tokenizer.json",
                outputLiteRtLmPath = "/tmp/output.litertlm"
            )
            assertEquals("litert-lm-builder", cliDirect.first())
            assertTrue(cliDirect.contains("--system_metadata"))
            assertTrue(cliDirect.contains("--tflite_model"))
            assertTrue(cliDirect.contains("str:model_type=prefill_decode"))
            assertTrue(cliDirect.contains("--sp_tokenizer"))
            assertTrue(cliDirect.contains("--output"))

            val cliToml = transpiler.buildCliCommand(
                metadata = metadata,
                tfliteModelPath = "/tmp/model.prefill_decode.tflite",
                tokenizerPath = "/tmp/tokenizer.json",
                outputLiteRtLmPath = "/tmp/output.litertlm",
                tomlManifestPath = "/tmp/model.toml"
            )
            assertEquals(listOf("litert-lm-builder", "toml", "--path", "/tmp/model.toml"), cliToml)
        } finally {
            tempGguf.delete()
        }
    }

    @Test
    fun `GgufToLiteRtLmTranspiler transpiles GGUF into cached litertlm bundle with metadata and tokenizer`() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "renai_gguf2litertlm_test_${System.currentTimeMillis()}")
        tempDir.mkdirs()
        val tempGguf = createSyntheticGgufV3File("gemma-2-2b-it-Q4_K_M.gguf", parentDir = tempDir)
        try {
            val transpiler = GgufToLiteRtLmTranspiler(cacheRootDir = tempDir)
            val firstRun = transpiler.transpileOrResolveBundle(tempGguf.absolutePath, targetDir = tempDir)
            assertTrue(firstRun.success)
            assertEquals(GgufToLiteRtLmTranspiler.TranspilationStage.STAGED_TRANSPILER_BUNDLE, firstRun.stage)
            assertNotNull(firstRun.outputLiteRtLmPath)
            assertNotNull(firstRun.builderTomlPath)
            assertNotNull(firstRun.extractedTokenizerPath)

            val bundleFile = File(firstRun.outputLiteRtLmPath!!)
            assertTrue(bundleFile.exists())
            assertFalse(firstRun.isNativeLiteRtGraphReady)

            // Verify the .litertlm container archive entries
            ZipFile(bundleFile).use { zip ->
                val entryNames = zip.entries().asSequence().map { it.name }.toSet()
                assertTrue(entryNames.contains("system_metadata.toml"))
                assertTrue(entryNames.contains("tokenizer.json"))
                assertTrue(entryNames.contains("gguf_bridge_descriptor.json"))
            }

            // Second run must hit cache immediately
            val secondRun = transpiler.transpileOrResolveBundle(tempGguf.absolutePath, targetDir = tempDir)
            assertTrue(secondRun.success)
            assertEquals(GgufToLiteRtLmTranspiler.TranspilationStage.CACHE_HIT, secondRun.stage)
            assertEquals(firstRun.outputLiteRtLmPath, secondRun.outputLiteRtLmPath)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun createSyntheticGgufV3File(fileName: String, parentDir: File? = null): File {
        val file = if (parentDir != null) {
            File(parentDir, fileName)
        } else {
            File.createTempFile("synthetic_", "_$fileName")
        }

        val bos = ByteArrayOutputStream()

        fun writeUint32(v: Long) {
            val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()
            bos.write(b)
        }

        fun writeInt32(v: Int) {
            val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
            bos.write(b)
        }

        fun writeUint64(v: Long) {
            val b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()
            bos.write(b)
        }

        fun writeFloat32(v: Float) {
            val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array()
            bos.write(b)
        }

        fun writeString(s: String) {
            val bytes = s.toByteArray(StandardCharsets.UTF_8)
            writeUint64(bytes.size.toLong())
            bos.write(bytes)
        }

        fun writeKvString(key: String, value: String) {
            writeString(key)
            writeUint32(GgufToLiteRtLmTranspiler.GgufValueType.STRING.code.toLong())
            writeString(value)
        }

        fun writeKvUint32(key: String, value: Long) {
            writeString(key)
            writeUint32(GgufToLiteRtLmTranspiler.GgufValueType.UINT32.code.toLong())
            writeUint32(value)
        }

        fun writeKvFloat32(key: String, value: Float) {
            writeString(key)
            writeUint32(GgufToLiteRtLmTranspiler.GgufValueType.FLOAT32.code.toLong())
            writeFloat32(value)
        }

        fun writeKvBool(key: String, value: Boolean) {
            writeString(key)
            writeUint32(GgufToLiteRtLmTranspiler.GgufValueType.BOOL.code.toLong())
            bos.write(if (value) 1 else 0)
        }

        fun writeKvStringArray(key: String, values: List<String>) {
            writeString(key)
            writeUint32(GgufToLiteRtLmTranspiler.GgufValueType.ARRAY.code.toLong())
            writeUint32(GgufToLiteRtLmTranspiler.GgufValueType.STRING.code.toLong())
            writeUint64(values.size.toLong())
            for (item in values) {
                writeString(item)
            }
        }

        // 1. Magic "GGUF"
        bos.write("GGUF".toByteArray(StandardCharsets.US_ASCII))
        // 2. Version 3
        writeUint32(3L)
        // 3. Tensor count = 2
        writeUint64(2L)
        // 4. KV count = 14
        writeUint64(14L)

        writeKvString("general.architecture", "gemma2")
        writeKvString("general.name", "gemma-2-2b-it")
        writeKvUint32("general.file_type", 15L) // Q4_K_M
        writeKvUint32("gemma2.context_length", 8192L)
        writeKvUint32("gemma2.embedding_length", 2304L)
        writeKvUint32("gemma2.block_count", 26L)
        writeKvUint32("gemma2.attention.head_count", 8L)
        writeKvUint32("gemma2.attention.head_count_kv", 4L)
        writeKvFloat32("gemma2.rope.freq_base", 10000.0f)
        writeKvString("tokenizer.ggml.model", "llama")
        writeKvUint32("tokenizer.ggml.bos_token_id", 2L)
        writeKvUint32("tokenizer.ggml.eos_token_id", 1L)
        writeKvBool("tokenizer.ggml.add_bos_token", true)
        writeKvStringArray("tokenizer.ggml.tokens", listOf("<pad>", "<eos>", "<bos>", "hello"))

        // Tensor 0: token_embd.weight [2304, 256000], type Q4_K (12), offset 0
        writeString("token_embd.weight")
        writeUint32(2L)
        writeUint64(2304L)
        writeUint64(256000L)
        writeInt32(12)
        writeUint64(0L)

        // Tensor 1: blk.0.attn_q.weight [2304, 2048], type Q4_K (12), offset 4096
        writeString("blk.0.attn_q.weight")
        writeUint32(2L)
        writeUint64(2304L)
        writeUint64(2048L)
        writeInt32(12)
        writeUint64(4096L)

        file.writeBytes(bos.toByteArray())
        return file
    }
}
