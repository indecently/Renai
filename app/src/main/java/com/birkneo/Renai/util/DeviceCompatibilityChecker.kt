package com.birkneo.Renai.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.birkneo.Renai.ai.ModelStatus
import java.io.File

/**
 * Evaluates device hardware, ABI, API level, available internal storage, and model acquisition
 * readiness as a single cohesive pre-flight flow.
 *
 * Product Target Decision:
 * - Requires Android 15+ (`minSdk = 35`) and 64-bit ARM (`arm64-v8a`) to guarantee modern
 *   LiteRT GPU/NPU hardware delegation and 64-bit memory addressing for 1.5GB–4GB `.litertlm` models.
 * - Requires a user-supplied or downloaded `.litertlm` / `.bin` model before running inference,
 *   while allowing users to complete onboarding and acquire a model via Settings / Hugging Face Hub.
 */
object DeviceCompatibilityChecker {

    const val MIN_REQUIRED_SDK = 35
    const val REQUIRED_ABI = "arm64-v8a"
    const val MIN_RECOMMENDED_FREE_STORAGE_BYTES = 2L * 1024 * 1024 * 1024 // 2.0 GB
    const val MIN_MODEL_IMPORT_STORAGE_BYTES = 512L * 1024 * 1024 // 512 MB minimum for small quantized models
    const val MIN_RECOMMENDED_RAM_BYTES = 6L * 1024 * 1024 * 1024 // 6.0 GB RAM

    data class CompatibilityReport(
        val sdkInt: Int,
        val supportedAbis: List<String>,
        val freeStorageBytes: Long,
        val totalRamBytes: Long,
        val modelStatus: ModelStatus,
        val hasPersistedModelFile: Boolean
    ) {
        val isSdkSupported: Boolean
            get() = sdkInt >= MIN_REQUIRED_SDK

        val isAbiSupported: Boolean
            get() = supportedAbis.any { it.equals(REQUIRED_ABI, ignoreCase = true) }

        val hasRecommendedStorage: Boolean
            get() = freeStorageBytes >= MIN_RECOMMENDED_FREE_STORAGE_BYTES

        val hasMinimumImportStorage: Boolean
            get() = freeStorageBytes >= MIN_MODEL_IMPORT_STORAGE_BYTES

        val hasRecommendedRam: Boolean
            get() = totalRamBytes >= MIN_RECOMMENDED_RAM_BYTES

        val isHardwareCompatible: Boolean
            get() = isSdkSupported && isAbiSupported && hasMinimumImportStorage

        val isModelReady: Boolean
            get() = modelStatus is ModelStatus.Ready || hasPersistedModelFile

        val formattedFreeStorageGb: String
            get() = String.format(java.util.Locale.US, "%.1f GB", freeStorageBytes.toDouble() / (1024.0 * 1024.0 * 1024.0))

        val formattedTotalRamGb: String
            get() = String.format(java.util.Locale.US, "%.1f GB", totalRamBytes.toDouble() / (1024.0 * 1024.0 * 1024.0))

        fun hasSufficientStorageForModel(modelFileBytes: Long): Boolean {
            if (modelFileBytes <= 0L) return hasMinimumImportStorage
            // Require at least 1.15x model size to account for internal storage copy + runtime cache
            val requiredBytes = (modelFileBytes * 1.15).toLong()
            return freeStorageBytes >= requiredBytes
        }

        val warnings: List<String>
            get() = buildList {
                if (!isSdkSupported) {
                    add("Android 15 (API $MIN_REQUIRED_SDK)+ is required; detected API $sdkInt.")
                }
                if (!isAbiSupported) {
                    add("64-bit ARM ($REQUIRED_ABI) CPU/NPU architecture is required.")
                }
                if (!hasMinimumImportStorage) {
                    add("Critically low storage ($formattedFreeStorageGb free). At least 512 MB is required to import a model.")
                } else if (!hasRecommendedStorage) {
                    add("Low free storage ($formattedFreeStorageGb). At least 2.0 GB is recommended for Gemma 2B/4B models.")
                }
                if (totalRamBytes > 0L && !hasRecommendedRam) {
                    add("Device has $formattedTotalRamGb RAM; INT4 quantized models (<= 2B) are recommended.")
                }
            }
    }

    fun evaluateContext(
        context: Context,
        modelStatus: ModelStatus,
        persistedModelPath: String? = null
    ): CompatibilityReport {
        val freeBytes = try {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes
        } catch (_: Throwable) {
            0L
        }

        val totalRam = try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            memInfo.totalMem
        } catch (_: Throwable) {
            0L
        }

        val hasModelFile = !persistedModelPath.isNullOrBlank() && File(persistedModelPath).exists() ||
            File(context.filesDir, "model.litertlm").exists()

        return evaluate(
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            freeStorageBytes = freeBytes,
            totalRamBytes = totalRam,
            modelStatus = modelStatus,
            hasPersistedModelFile = hasModelFile
        )
    }

    fun evaluate(
        sdkInt: Int,
        supportedAbis: List<String>,
        freeStorageBytes: Long,
        totalRamBytes: Long,
        modelStatus: ModelStatus,
        hasPersistedModelFile: Boolean
    ): CompatibilityReport {
        return CompatibilityReport(
            sdkInt = sdkInt,
            supportedAbis = supportedAbis,
            freeStorageBytes = freeStorageBytes,
            totalRamBytes = totalRamBytes,
            modelStatus = modelStatus,
            hasPersistedModelFile = hasPersistedModelFile
        )
    }
}
