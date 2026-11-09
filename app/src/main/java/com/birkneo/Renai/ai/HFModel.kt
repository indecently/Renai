package com.birkneo.Renai.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

@Serializable
data class HFModel(
    @SerialName("id") val id: String,
    @SerialName("author") val author: String? = null,
    @SerialName("lastModified") val lastModified: String? = null,
    @SerialName("siblings") val siblings: List<HFSibling>? = emptyList(),
    @SerialName("downloads") val downloads: Int? = 0,
    @SerialName("likes") val likes: Int? = 0,
    @SerialName("tags") val tags: List<String>? = emptyList()
)

@Serializable
data class HFSibling(
    @SerialName("rfilename") val rfilename: String,
    @SerialName("size") val size: Long? = null,
    @SerialName("lfs") val lfs: HFLfs? = null
)

@Serializable
data class HFModelTreeEntry(
    @SerialName("path") val path: String,
    @SerialName("size") val size: Long? = null,
    @SerialName("lfs") val lfs: HFLfs? = null
)

@Serializable
data class HFLfs(
    @SerialName("size") val size: Long? = null,
    @SerialName("sha256") val sha256: String? = null,
    @SerialName("oid") val oid: String? = null
) {
    val checksumSha256: String?
        get() = (sha256 ?: oid?.removePrefix("sha256:"))
            ?.takeIf { Regex("^[0-9a-fA-F]{64}$").matches(it) }
}

enum class HFModelFormatFilter(val label: String) {
    ALL("All"),
    GGUF("GGUF"),
    LITERT("LiteRT")
}

data class HFModelVariant(
    val rfilename: String,
    val displayName: String,
    val quantTag: String?,
    val sizeBytes: Long = 0L,
    val formattedSize: String? = null,
    val isGguf: Boolean = false,
    val isRecommended: Boolean = false,
    val isLightweight: Boolean = false,
    val isSplitPrimary: Boolean = false,
    val shardCount: Int = 1,
    val isDownloaded: Boolean = false,
    val localPath: String? = null
)

data class HFModelUIState(
    val model: HFModel,
    val isDownloaded: Boolean = false,
    val localPath: String? = null,
    val downloadProgress: Float? = null,
    val isDownloading: Boolean = false,
    val downloadError: String? = null,
    val formattedSize: String? = null,
    val hasRamWarning: Boolean = false,
    val quantizationTags: List<String> = emptyList(),
    val isGguf: Boolean = false,
    val primaryQuantization: String? = null,
    val isRecommendedQuant: Boolean = false,
    val isLightweightQuant: Boolean = false,
    val selectedVariant: HFModelVariant? = null,
    val availableVariants: List<HFModelVariant> = emptyList(),
    val formattedDownloads: String = "0",
    val formattedLikes: String = "0"
)

