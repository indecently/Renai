package com.birkneo.Renai.util

import com.birkneo.Renai.ai.HFModel
import com.birkneo.Renai.ai.HFModelFormatFilter
import com.birkneo.Renai.ai.HFSibling
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class HuggingFaceClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        /**
         * Regex for extracting GGUF quantization tiers from filenames or repository IDs.
         */
        val QUANT_REGEX = Regex("""(?i)[._-](IQ[1-4]_[A-Z0-9]+|Q[2-8]_[KMS0-9_]+|F16|F32|BF16)(?:\.gguf|\b)""")

        /**
         * Regex for detecting split GGUF shards (`model-Q4_K_M-00001-of-00003.gguf`).
         */
        val SPLIT_SHARD_REGEX = Regex("""(?i)^(.+)-(\d{5})-of-(\d{5})\.gguf$""")

        fun extractQuantizationTag(fileNameOrId: String): String? {
            return QUANT_REGEX.find(fileNameOrId)?.groupValues?.getOrNull(1)?.uppercase()
        }

        fun selectBestSibling(siblings: List<HFSibling>?, filter: HFModelFormatFilter = HFModelFormatFilter.ALL): HFSibling? {
            if (siblings.isNullOrEmpty()) return null
            val ggufSiblings = siblings.filter { it.rfilename.endsWith(".gguf", ignoreCase = true) }
            val litertSiblings = siblings.filter {
                it.rfilename.endsWith(".litertlm", ignoreCase = true) ||
                    it.rfilename.endsWith(".bin", ignoreCase = true) ||
                    it.rfilename.endsWith(".tflite", ignoreCase = true)
            }

            if (filter == HFModelFormatFilter.GGUF && ggufSiblings.isNotEmpty()) {
                return pickPreferredGgufSibling(ggufSiblings)
            }

            return if (litertSiblings.isNotEmpty()) {
                // Prefer the portable base bundle over accelerator-specific variants such as
                // `-gpu` and `-web`; those often omit modalities that exist in the base model.
                litertSiblings.firstOrNull { sibling ->
                    !Regex("(?i)[-_](gpu|web|npu|qualcomm|google_tensor|intel_[a-z0-9]+)(?:[-_.]|$)")
                        .containsMatchIn(sibling.rfilename.substringAfterLast('/'))
                } ?: litertSiblings.first()
            } else if (ggufSiblings.isNotEmpty()) {
                pickPreferredGgufSibling(ggufSiblings)
            } else {
                null
            }
        }

        private fun pickPreferredGgufSibling(ggufSiblings: List<HFSibling>): HFSibling {
            // Prefer Q4_K_M first, then Q4_K_S / Q4_0 / IQ4_XS, then Q8_0, else first .gguf
            val priorityOrder = listOf("Q4_K_M", "Q4_K_S", "IQ4_XS", "Q4_0", "Q5_K_M", "Q8_0")
            for (quant in priorityOrder) {
                val match = ggufSiblings.firstOrNull {
                    it.rfilename.contains(quant, ignoreCase = true) &&
                        (!SPLIT_SHARD_REGEX.matches(it.rfilename) || it.rfilename.contains("-00001-of-"))
                }
                if (match != null) return match
            }
            return ggufSiblings.firstOrNull {
                !SPLIT_SHARD_REGEX.matches(it.rfilename) || it.rfilename.contains("-00001-of-")
            } ?: ggufSiblings.first()
        }

        /**
         * Returns all shard filenames belonging to the same split GGUF set if [selectedFileName] is a split shard,
         * or a single-element list with [selectedFileName] otherwise.
         */
        fun resolveAllShardsForFile(siblings: List<HFSibling>?, selectedFileName: String): List<String> {
            val match = SPLIT_SHARD_REGEX.matchEntire(selectedFileName) ?: return listOf(selectedFileName)
            val prefix = match.groupValues[1]
            val totalCount = match.groupValues[3]
            val allMatching = siblings
                ?.map { it.rfilename }
                ?.filter { it.startsWith("$prefix-", ignoreCase = true) && it.endsWith("-of-$totalCount.gguf", ignoreCase = true) }
                ?.sorted()
                .orEmpty()
            return if (allMatching.isNotEmpty()) allMatching else listOf(selectedFileName)
        }

        /**
         * Extracts all selectable model siblings (.gguf or .litertlm/.bin/.tflite), collapsing non-primary split shards
         * (e.g., only keeping `-00001-of-00003.gguf` as the selectable entry).
         */
        fun extractCompatibleSiblings(
            siblings: List<HFSibling>?,
            filter: HFModelFormatFilter = HFModelFormatFilter.ALL
        ): List<HFSibling> {
            if (siblings.isNullOrEmpty()) return emptyList()
            return siblings.filter { sibling ->
                val name = sibling.rfilename
                val isGguf = name.endsWith(".gguf", ignoreCase = true) &&
                    !name.contains("mmproj", ignoreCase = true) &&
                    !name.contains("imatrix", ignoreCase = true)
                val isLiteRt = name.endsWith(".litertlm", ignoreCase = true) ||
                    name.endsWith(".bin", ignoreCase = true) ||
                    name.endsWith(".tflite", ignoreCase = true)

                val matchesFilter = when (filter) {
                    HFModelFormatFilter.GGUF -> isGguf
                    HFModelFormatFilter.LITERT -> isLiteRt
                    HFModelFormatFilter.ALL -> isGguf || isLiteRt
                }
                if (!matchesFilter) return@filter false

                if (isGguf && SPLIT_SHARD_REGEX.matches(name)) {
                    name.contains("-00001-of-", ignoreCase = true)
                } else {
                    true
                }
            }
        }

        fun formatMetricCount(count: Int?): String {
            val value = count ?: 0
            return when {
                value >= 1_000_000 -> String.format("%.1fM", value / 1_000_000.0)
                value >= 1_000 -> String.format("%.1fK", value / 1_000.0)
                else -> value.toString()
            }
        }
    }

    suspend fun fetchModels(
        query: String = "litert",
        formatFilter: HFModelFormatFilter = HFModelFormatFilter.ALL
    ): List<HFModel> = withContext(Dispatchers.IO) {
        val encodedQuery = URLEncoder.encode(query.ifBlank { "gguf" }, "UTF-8")
        val filterParam = when (formatFilter) {
            HFModelFormatFilter.GGUF -> "&filter=gguf"
            else -> ""
        }
        val url = "https://huggingface.co/api/models?search=$encodedQuery$filterParam&full=true&expand[]=siblings&limit=30"
        val request = Request.Builder().url(url).build()
        
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                val decoded = json.decodeFromString<List<HFModel>>(body)
                when (formatFilter) {
                    HFModelFormatFilter.LITERT -> decoded.filter { model ->
                        model.siblings?.any {
                            it.rfilename.endsWith(".litertlm", true) ||
                                it.rfilename.endsWith(".bin", true) ||
                                it.rfilename.endsWith(".tflite", true)
                        } == true || model.id.contains("litert", true)
                    }
                    HFModelFormatFilter.GGUF -> decoded.filter { model ->
                        model.siblings?.any { it.rfilename.endsWith(".gguf", true) } == true ||
                            model.tags?.any { it.equals("gguf", true) } == true ||
                            model.id.contains("gguf", true)
                    }
                    HFModelFormatFilter.ALL -> decoded
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    suspend fun fetchModelTree(modelId: String): List<HFSibling> = withContext(Dispatchers.IO) {
        val url = "https://huggingface.co/api/models/$modelId/tree/main"
        val request = Request.Builder().url(url).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList<HFSibling>()
                val body = response.body?.string() ?: return@withContext emptyList<HFSibling>()
                json.decodeFromString<List<HFSibling>>(body)
            }
        } catch (e: Exception) {
            emptyList<HFSibling>()
        }
    }

    suspend fun fetchModelInfo(modelId: String): HFModel? = withContext(Dispatchers.IO) {
        val url = "https://huggingface.co/api/models/$modelId"
        val request = Request.Builder().url(url).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                json.decodeFromString<HFModel>(body)
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun downloadModel(
        modelId: String,
        fileName: String,
        destFile: File,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val url = "https://huggingface.co/$modelId/resolve/main/$fileName"
        val request = Request.Builder().url(url).build()
        val tempFile = File(destFile.parentFile ?: File("."), "${destFile.name}.download")

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext false
                val body = response.body ?: return@withContext false
                val totalBytes = body.contentLength()
                
                destFile.parentFile?.mkdirs()
                if (tempFile.exists()) tempFile.delete()

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        var totalBytesRead = 0L
                        
                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            totalBytesRead += bytesRead
                            if (totalBytes > 0) {
                                onProgress(totalBytesRead.toFloat() / totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                
                // VALIDATION: Ensure the file on disk matches the server's reported size
                if (totalBytes > 0 && tempFile.length() < totalBytes) {
                    android.util.Log.e("HFClient", "Download validation failed: Expected $totalBytes, got ${tempFile.length()}. Deleting corrupted file.")
                    tempFile.delete()
                    return@withContext false
                }

                if (destFile.exists()) destFile.delete()
                val renamed = tempFile.renameTo(destFile)
                if (!renamed) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            if (tempFile.exists()) tempFile.delete()
            false
        }
    }
}
