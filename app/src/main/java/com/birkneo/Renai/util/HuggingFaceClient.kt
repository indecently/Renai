package com.birkneo.Renai.util

import com.birkneo.Renai.ai.HFModel
import com.birkneo.Renai.ai.HFModelFormatFilter
import com.birkneo.Renai.ai.HFModelTreeEntry
import com.birkneo.Renai.ai.HFSibling
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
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

        internal data class DownloadTransferPlan(
            val append: Boolean,
            val expectedStart: Long,
            val totalBytes: Long?
        )

        internal fun resolveDownloadTransferPlan(
            responseCode: Int,
            existingBytes: Long,
            contentRange: String?,
            contentLength: Long
        ): DownloadTransferPlan? {
            if (responseCode == 200) {
                return DownloadTransferPlan(append = false, expectedStart = 0L, totalBytes = contentLength.takeIf { it >= 0 })
            }
            if (responseCode != 206) return null

            val match = Regex("(?i)^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$").matchEntire(contentRange.orEmpty().trim())
                ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            if (start != existingBytes || end < start) return null
            val total = match.groupValues[3].takeUnless { it == "*" }?.toLongOrNull()
            if (total != null && end >= total) return null
            return DownloadTransferPlan(append = true, expectedStart = start, totalBytes = total)
        }

        internal suspend fun fileMatchesSha256(file: File, expectedSha256: String): Boolean {
            val normalizedHash = expectedSha256.trim().lowercase()
            if (!Regex("^[0-9a-f]{64}$").matches(normalizedHash) || !file.isFile) return false
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actualHash = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
            return MessageDigest.isEqual(
                actualHash.toByteArray(Charsets.US_ASCII),
                normalizedHash.toByteArray(Charsets.US_ASCII)
            )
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
                json.decodeFromString<List<HFModelTreeEntry>>(body).map { entry ->
                    HFSibling(rfilename = entry.path, size = entry.size, lfs = entry.lfs)
                }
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

    @OptIn(InternalCoroutinesApi::class)
    suspend fun downloadModel(
        modelId: String,
        fileName: String,
        destFile: File,
        expectedSha256: String? = null,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val normalizedExpectedSha256 = expectedSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (normalizedExpectedSha256 != null && !Regex("^[0-9a-f]{64}$").matches(normalizedExpectedSha256)) {
            return@withContext false
        }
        val url = "https://huggingface.co/$modelId/resolve/main/$fileName"
        val tempFile = File(destFile.parentFile ?: File("."), "${destFile.name}.download")
        val etagFile = File(tempFile.parentFile ?: File("."), "${tempFile.name}.etag")

        try {
            destFile.parentFile?.mkdirs()
            var existingBytes = tempFile.takeIf { it.isFile }?.length() ?: 0L
            val savedEtag = etagFile.takeIf { it.isFile }
                ?.readText()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            // A partial file without a validator cannot safely be joined to a newer revision.
            if (existingBytes > 0L && savedEtag == null) {
                tempFile.delete()
                existingBytes = 0L
            }

            val requestBuilder = Request.Builder()
                .url(url)
                .header("Accept-Encoding", "identity")
            if (existingBytes > 0L && savedEtag != null) {
                requestBuilder.header("Range", "bytes=$existingBytes-")
                requestBuilder.header("If-Range", savedEtag)
            }

            val call = client.newCall(requestBuilder.build())
            val cancellationHandle = currentCoroutineContext()[Job]?.invokeOnCompletion(
                onCancelling = true,
                invokeImmediately = true
            ) { cause ->
                if (cause != null) call.cancel()
            }
            try {
                call.execute().use { response ->
                    val body = response.body
                    if (response.code == 416) {
                        val total = Regex("(?i)^bytes\\s+\\*/(\\d+)$")
                            .matchEntire(response.header("Content-Range").orEmpty().trim())
                            ?.groupValues?.getOrNull(1)?.toLongOrNull()
                        if (total != null && tempFile.length() == total &&
                            (normalizedExpectedSha256 == null || fileMatchesSha256(tempFile, normalizedExpectedSha256))
                        ) {
                            return@withContext promoteDownloadedFile(tempFile, etagFile, destFile)
                        }
                        if (normalizedExpectedSha256 != null) {
                            tempFile.delete()
                            etagFile.delete()
                        }
                        return@withContext false
                    }
                    if (!response.isSuccessful || body == null) return@withContext false

                    val transfer = resolveDownloadTransferPlan(
                        responseCode = response.code,
                        existingBytes = existingBytes,
                        contentRange = response.header("Content-Range"),
                        contentLength = body.contentLength()
                    ) ?: return@withContext false

                    val responseEtag = response.header("ETag")?.trim()?.takeIf { it.isNotEmpty() }
                    if (transfer.append && savedEtag != null && responseEtag != null && responseEtag != savedEtag) {
                        return@withContext false
                    }

                    val totalBytes = transfer.totalBytes
                        ?: response.header("Content-Range")
                            ?.let { Regex("(?i)^bytes\\s+\\d+-\\d+/(\\d+)$").matchEntire(it.trim()) }
                            ?.groupValues?.getOrNull(1)?.toLongOrNull()

                    if (!transfer.append && tempFile.exists() && !tempFile.delete()) return@withContext false
                    if (transfer.append && tempFile.length() != transfer.expectedStart) return@withContext false
                    if (responseEtag != null) {
                        etagFile.writeText(responseEtag)
                    } else if (!transfer.append) {
                        etagFile.delete()
                    }

                    FileOutputStream(tempFile, transfer.append).use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var totalBytesRead = transfer.expectedStart
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val bytesRead = input.read(buffer)
                                if (bytesRead == -1) break
                                output.write(buffer, 0, bytesRead)
                                totalBytesRead += bytesRead
                                if (totalBytes != null && totalBytes > 0L) {
                                    onProgress((totalBytesRead.toFloat() / totalBytes).coerceIn(0f, 1f))
                                }
                            }
                            output.fd.sync()
                        }
                    }

                    val actualBytes = tempFile.length()
                    if (totalBytes != null && actualBytes != totalBytes) {
                        android.util.Log.e(
                            "HFClient",
                            "Download incomplete: expected $totalBytes bytes, received $actualBytes. Partial file kept for resume."
                        )
                        return@withContext false
                    }
                    if (actualBytes <= 0L) return@withContext false
                    if (normalizedExpectedSha256 != null && !fileMatchesSha256(tempFile, normalizedExpectedSha256)) {
                        android.util.Log.e("HFClient", "Downloaded file failed SHA-256 verification; discarding it.")
                        tempFile.delete()
                        etagFile.delete()
                        return@withContext false
                    }
                    if (promoteDownloadedFile(tempFile, etagFile, destFile)) {
                        onProgress(1f)
                        true
                    } else {
                        false
                    }
                }
            } finally {
                cancellationHandle?.dispose()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            e.printStackTrace()
            false
        }
    }

    private fun promoteDownloadedFile(tempFile: File, etagFile: File, destFile: File): Boolean {
        destFile.parentFile?.mkdirs()
        return try {
            try {
                Files.move(
                    tempFile.toPath(),
                    destFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tempFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            etagFile.delete()
            true
        } catch (_: Exception) {
            false
        }
    }
}
