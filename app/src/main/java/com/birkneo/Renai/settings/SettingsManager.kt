package com.birkneo.Renai.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.birkneo.Renai.util.AppLockThrottlePolicy
import java.security.MessageDigest
import com.birkneo.Renai.ui.personalization.model.*
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsManager(private val context: Context) {

    companion object {
        val MODEL_PATH = stringPreferencesKey("model_path")
        val TEMPERATURE = doublePreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val CUSTOM_INSTRUCTIONS = stringPreferencesKey("custom_instructions")
        val ONBOARDING_COMPLETED = androidx.datastore.preferences.core.booleanPreferencesKey("onboarding_completed")
        val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        val APP_LOCK_PASSWORD = stringPreferencesKey("app_lock_password")
        private val APP_LOCK_FAILED_ATTEMPTS = intPreferencesKey("app_lock_failed_attempts")
        private val APP_LOCK_LOCKED_UNTIL = longPreferencesKey("app_lock_locked_until")
        val TOP_K = intPreferencesKey("top_k")
        val TOP_P = doublePreferencesKey("top_p")
        val COMPUTE_ACCELERATOR = stringPreferencesKey("compute_accelerator")
        val HOME_WALLPAPER_PATH = stringPreferencesKey("home_wallpaper_path")
        val WALLPAPER_ENGINE_TYPE = stringPreferencesKey("wallpaper_engine_type")
        val PERSONALIZATION_PALETTE = stringPreferencesKey("personalization_palette")
        val PERSONALIZATION_RIPPLES = booleanPreferencesKey("personalization_ripples")
        val PERSONALIZATION_SCRIM = doublePreferencesKey("personalization_scrim")
        val BOTTOM_SEARCH_BAR = booleanPreferencesKey("bottom_search_bar")
        val VERBOSE_LOGGING = booleanPreferencesKey("verbose_logging")
        val LIVE_PROMPT_LOGGING = booleanPreferencesKey("live_prompt_logging")
        val HF_ACCESS_ENABLED = booleanPreferencesKey("hf_access_enabled")
        val WORKSPACE_ENABLED = booleanPreferencesKey("workspace_enabled")
        val WEB_BROWSING_ENABLED = booleanPreferencesKey("web_browsing_enabled")
        val MAX_WEB_TOKENS = intPreferencesKey("max_web_tokens")
        val TTS_ENGINE_TIER = stringPreferencesKey("tts_engine_tier")
        val TTS_PRIMARY_VOICE = stringPreferencesKey("tts_primary_voice")
        val TTS_SECONDARY_VOICE = stringPreferencesKey("tts_secondary_voice")
        val TTS_VOICE_BLEND = doublePreferencesKey("tts_voice_blend")
        val TTS_SPEED = doublePreferencesKey("tts_speed")
        val TTS_AUTO_SPEAK = booleanPreferencesKey("tts_auto_speak")
        val INFERENCE_ENGINE_TYPE = stringPreferencesKey("inference_engine_type")
        val GGUF_ACCELERATOR = stringPreferencesKey("gguf_accelerator")
        val CPU_THREAD_COUNT = intPreferencesKey("cpu_thread_count")
        val MIN_P = doublePreferencesKey("min_p")
        val REPEAT_PENALTY = doublePreferencesKey("repeat_penalty")
        val GGUF_CONTEXT_LENGTH = intPreferencesKey("gguf_context_length")

        private const val PBKDF2_PREFIX = "pbkdf2_sha256"
        private const val PBKDF2_ITERATIONS = 120_000
        private const val PBKDF2_KEY_BITS = 256
        private const val SALT_BYTES = 16

        fun isHashedPassword(storedValue: String?): Boolean {
            return storedValue != null && storedValue.startsWith("$PBKDF2_PREFIX$")
        }

        fun hashPassword(rawPassword: String): String {
            if (rawPassword.isEmpty()) return ""
            if (isHashedPassword(rawPassword)) return rawPassword
            val salt = ByteArray(SALT_BYTES)
            SecureRandom().nextBytes(salt)
            val hash = pbkdf2(rawPassword.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
            val encoder = Base64.getUrlEncoder().withoutPadding()
            return "$PBKDF2_PREFIX$$PBKDF2_ITERATIONS$${encoder.encodeToString(salt)}$${encoder.encodeToString(hash)}"
        }

        fun verifyPasswordHash(candidatePassword: String, storedValue: String?): Boolean {
            if (storedValue.isNullOrEmpty() || candidatePassword.isEmpty()) return false
            if (!isHashedPassword(storedValue)) {
                // Constant-time fallback check for legacy unhashed value before automatic migration
                return MessageDigest.isEqual(
                    candidatePassword.toByteArray(Charsets.UTF_8),
                    storedValue.toByteArray(Charsets.UTF_8)
                )
            }
            val parts = storedValue.split('$')
            if (parts.size != 4 || parts[0] != PBKDF2_PREFIX) return false
            val iterations = parts[1].toIntOrNull() ?: return false
            return try {
                val decoder = Base64.getUrlDecoder()
                val salt = decoder.decode(parts[2])
                val expectedHash = decoder.decode(parts[3])
                val candidateHash = pbkdf2(candidatePassword.toCharArray(), salt, iterations, expectedHash.size * 8)
                MessageDigest.isEqual(candidateHash, expectedHash)
            } catch (_: IllegalArgumentException) {
                false
            }
        }

        private fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyBits: Int): ByteArray {
            val spec = PBEKeySpec(password, salt, iterations, keyBits)
            return try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }
    }

    val modelPath: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[MODEL_PATH]
    }

    val homeWallpaperPath: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[HOME_WALLPAPER_PATH]
    }

    val personalizationConfig: Flow<PersonalizationConfig> = context.dataStore.data.map { p ->
        val legacyImage = p[HOME_WALLPAPER_PATH]
        val storedEngine = p[WALLPAPER_ENGINE_TYPE]
        val selectedEngine = when {
            storedEngine == "COLLAGE" -> WallpaperEngineType.DEFAULT
            storedEngine != null -> runCatching { WallpaperEngineType.valueOf(storedEngine) }.getOrNull()
                ?: if (legacyImage != null) WallpaperEngineType.STATIC_IMAGE else WallpaperEngineType.DEFAULT
            legacyImage != null -> WallpaperEngineType.STATIC_IMAGE
            else -> WallpaperEngineType.DEFAULT
        }
        PersonalizationConfig(
            engineType = selectedEngine,
            homeWallpaperUri = legacyImage,
            polkaPalette = p[PERSONALIZATION_PALETTE]?.let { runCatching { ColorPalettePreset.valueOf(it) }.getOrNull() } ?: ColorPalettePreset.SYSTEM,
            polkaRipplesEnabled = p[PERSONALIZATION_RIPPLES] ?: true,
            backgroundScrimAlpha = (p[PERSONALIZATION_SCRIM] ?: 0.40).toFloat().coerceIn(0.2f, 0.8f)
        )
    }

    suspend fun updatePersonalization(config: PersonalizationConfig) {
        context.dataStore.edit { p ->
            p[WALLPAPER_ENGINE_TYPE] = config.engineType.name
            p[PERSONALIZATION_PALETTE] = config.polkaPalette.name
            p[PERSONALIZATION_RIPPLES] = config.polkaRipplesEnabled
            p[PERSONALIZATION_SCRIM] = config.backgroundScrimAlpha.coerceIn(0.2f, 0.8f).toDouble()
            p.remove(stringPreferencesKey("personalization_config_json"))
            p.remove(stringPreferencesKey("personalization_collage_uris"))
            p.remove(stringPreferencesKey("personalization_collage_layout"))
            p.remove(booleanPreferencesKey("personalization_auto_cycle"))
            p.remove(intPreferencesKey("personalization_interval"))
            p.remove(booleanPreferencesKey("personalization_shape_morph"))
        }
    }

    val bottomSearchBar: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[BOTTOM_SEARCH_BAR] ?: false
    }

    val verboseLogging: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[VERBOSE_LOGGING] ?: false
    }

    val livePromptLogging: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[LIVE_PROMPT_LOGGING] ?: false
    }

    val hfAccessEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[HF_ACCESS_ENABLED] ?: false
    }

    val workspaceEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[WORKSPACE_ENABLED] ?: false
    }

    val webBrowsingEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[WEB_BROWSING_ENABLED] ?: false
    }

    val maxWebTokens: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[MAX_WEB_TOKENS] ?: 800
    }

    val ttsEngineTier: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[TTS_ENGINE_TIER] ?: "KOKORO_82M_INT8"
    }

    val ttsPrimaryVoice: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[TTS_PRIMARY_VOICE] ?: "af_heart"
    }

    val ttsSecondaryVoice: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[TTS_SECONDARY_VOICE]
    }

    val ttsVoiceBlend: Flow<Float> = context.dataStore.data.map { preferences ->
        (preferences[TTS_VOICE_BLEND] ?: 0.0).toFloat()
    }

    val ttsSpeed: Flow<Float> = context.dataStore.data.map { preferences ->
        (preferences[TTS_SPEED] ?: 1.0).toFloat()
    }

    val ttsAutoSpeak: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[TTS_AUTO_SPEAK] ?: false
    }

    val temperature: Flow<Double> = context.dataStore.data.map { preferences ->
        preferences[TEMPERATURE] ?: 0.8
    }

    val maxTokens: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[MAX_TOKENS] ?: 4096
    }

    val topK: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[TOP_K] ?: 40
    }

    val topP: Flow<Double> = context.dataStore.data.map { preferences ->
        preferences[TOP_P] ?: 0.95
    }

    val computeAccelerator: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[COMPUTE_ACCELERATOR] ?: "GPU"
    }

    val inferenceEngineType: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[INFERENCE_ENGINE_TYPE] ?: "LITERT"
    }

    val ggufAccelerator: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[GGUF_ACCELERATOR] ?: "GPU"
    }

    val cpuThreadCount: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[CPU_THREAD_COUNT] ?: 4).coerceIn(2, 8)
    }

    val minP: Flow<Double> = context.dataStore.data.map { preferences ->
        (preferences[MIN_P] ?: 0.05).coerceIn(0.0, 0.50)
    }

    val repeatPenalty: Flow<Double> = context.dataStore.data.map { preferences ->
        (preferences[REPEAT_PENALTY] ?: 1.10).coerceIn(1.0, 1.50)
    }

    val ggufContextLength: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[GGUF_CONTEXT_LENGTH] ?: 4096).coerceIn(512, 8192)
    }

    val customInstructions: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[CUSTOM_INSTRUCTIONS] ?: ""
    }

    val onboardingCompleted: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[ONBOARDING_COMPLETED] ?: false
    }

    val appLockEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[APP_LOCK_ENABLED] ?: false
    }

    val appLockPassword: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[APP_LOCK_PASSWORD]
    }

    val hasAppLockPassword: Flow<Boolean> = context.dataStore.data.map { preferences ->
        !preferences[APP_LOCK_PASSWORD].isNullOrEmpty()
    }

    suspend fun setModelPath(path: String) {
        context.dataStore.edit { preferences ->
            preferences[MODEL_PATH] = path
        }
    }

    suspend fun setTemperature(temperature: Double) {
        context.dataStore.edit { preferences ->
            preferences[TEMPERATURE] = temperature
        }
    }

    suspend fun setMaxTokens(maxTokens: Int) {
        context.dataStore.edit { preferences ->
            preferences[MAX_TOKENS] = maxTokens
        }
    }

    suspend fun setTopK(topK: Int) {
        context.dataStore.edit { preferences ->
            preferences[TOP_K] = topK
        }
    }

    suspend fun setTopP(topP: Double) {
        context.dataStore.edit { preferences ->
            preferences[TOP_P] = topP
        }
    }

    suspend fun setComputeAccelerator(accelerator: String) {
        context.dataStore.edit { preferences ->
            preferences[COMPUTE_ACCELERATOR] = accelerator
        }
    }

    suspend fun setHomeWallpaperPath(path: String?) {
        context.dataStore.edit { preferences ->
            if (path == null) {
                preferences.remove(HOME_WALLPAPER_PATH)
            } else {
                preferences[HOME_WALLPAPER_PATH] = path
            }
        }
    }

    suspend fun setBottomSearchBar(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[BOTTOM_SEARCH_BAR] = enabled
        }
    }

    suspend fun setVerboseLogging(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[VERBOSE_LOGGING] = enabled
        }
    }

    suspend fun setLivePromptLogging(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[LIVE_PROMPT_LOGGING] = enabled
        }
    }

    suspend fun setCustomInstructions(instructions: String) {
        context.dataStore.edit { preferences ->
            preferences[CUSTOM_INSTRUCTIONS] = instructions
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[APP_LOCK_ENABLED] = enabled
            if (!enabled) clearAppLockThrottle(preferences)
        }
    }

    suspend fun setAppLockPassword(password: String) {
        val hashed = if (password.isEmpty()) "" else withContext(Dispatchers.Default) {
            hashPassword(password)
        }
        context.dataStore.edit { preferences ->
            if (hashed.isEmpty()) {
                preferences.remove(APP_LOCK_PASSWORD)
            } else {
                preferences[APP_LOCK_PASSWORD] = hashed
            }
            clearAppLockThrottle(preferences)
        }
    }

    internal suspend fun getAppLockThrottleState(): AppLockThrottlePolicy.State =
        context.dataStore.data.first().let { preferences ->
            AppLockThrottlePolicy.State(
                consecutiveFailures = preferences[APP_LOCK_FAILED_ATTEMPTS] ?: 0,
                lockedUntilEpochMillis = preferences[APP_LOCK_LOCKED_UNTIL] ?: 0L
            )
        }

    internal suspend fun recordAppLockFailure(nowEpochMillis: Long): AppLockThrottlePolicy.State {
        var result = AppLockThrottlePolicy.State()
        context.dataStore.edit { preferences ->
            val current = AppLockThrottlePolicy.State(
                consecutiveFailures = preferences[APP_LOCK_FAILED_ATTEMPTS] ?: 0,
                lockedUntilEpochMillis = preferences[APP_LOCK_LOCKED_UNTIL] ?: 0L
            )
            result = AppLockThrottlePolicy.registerFailure(current, nowEpochMillis)
            preferences[APP_LOCK_FAILED_ATTEMPTS] = result.consecutiveFailures
            if (result.lockedUntilEpochMillis > 0L) {
                preferences[APP_LOCK_LOCKED_UNTIL] = result.lockedUntilEpochMillis
            } else {
                preferences.remove(APP_LOCK_LOCKED_UNTIL)
            }
        }
        return result
    }

    internal suspend fun resetAppLockThrottle() {
        context.dataStore.edit(::clearAppLockThrottle)
    }

    suspend fun verifyAppLockPassword(candidatePassword: String): Boolean {
        val stored = appLockPassword.first() ?: return false
        val matches = withContext(Dispatchers.Default) {
            verifyPasswordHash(candidatePassword, stored)
        }
        if (matches && !isHashedPassword(stored)) {
            // Transparently upgrade legacy plaintext password to salted PBKDF2 hash
            setAppLockPassword(candidatePassword)
        }
        return matches
    }

    suspend fun setHfAccessEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[HF_ACCESS_ENABLED] = enabled
        }
    }

    suspend fun setWorkspaceEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[WORKSPACE_ENABLED] = enabled
        }
    }

    suspend fun setWebBrowsingEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[WEB_BROWSING_ENABLED] = enabled
        }
    }

    suspend fun setMaxWebTokens(tokens: Int) {
        context.dataStore.edit { preferences ->
            preferences[MAX_WEB_TOKENS] = tokens
        }
    }

    suspend fun setTtsEngineTier(tierId: String) {
        context.dataStore.edit { preferences ->
            preferences[TTS_ENGINE_TIER] = tierId
        }
    }

    suspend fun setTtsPrimaryVoice(voiceId: String) {
        context.dataStore.edit { preferences ->
            preferences[TTS_PRIMARY_VOICE] = voiceId
        }
    }

    suspend fun setTtsSecondaryVoice(voiceId: String?) {
        context.dataStore.edit { preferences ->
            if (voiceId.isNullOrBlank()) {
                preferences.remove(TTS_SECONDARY_VOICE)
            } else {
                preferences[TTS_SECONDARY_VOICE] = voiceId
            }
        }
    }

    suspend fun setTtsVoiceBlend(blend: Float) {
        context.dataStore.edit { preferences ->
            preferences[TTS_VOICE_BLEND] = blend.coerceIn(0f, 1f).toDouble()
        }
    }

    suspend fun setTtsSpeed(speed: Float) {
        context.dataStore.edit { preferences ->
            preferences[TTS_SPEED] = speed.coerceIn(0.5f, 2.0f).toDouble()
        }
    }

    suspend fun setTtsAutoSpeak(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[TTS_AUTO_SPEAK] = enabled
        }
    }

    suspend fun setInferenceEngineType(engineType: String) {
        context.dataStore.edit { preferences ->
            preferences[INFERENCE_ENGINE_TYPE] = engineType
        }
    }

    suspend fun setGgufAccelerator(accelerator: String) {
        context.dataStore.edit { preferences ->
            preferences[GGUF_ACCELERATOR] = accelerator
        }
    }

    suspend fun setCpuThreadCount(threads: Int) {
        context.dataStore.edit { preferences ->
            preferences[CPU_THREAD_COUNT] = threads.coerceIn(2, 8)
        }
    }

    suspend fun setMinP(minP: Double) {
        context.dataStore.edit { preferences ->
            preferences[MIN_P] = minP.coerceIn(0.0, 0.50)
        }
    }

    suspend fun setRepeatPenalty(repeatPenalty: Double) {
        context.dataStore.edit { preferences ->
            preferences[REPEAT_PENALTY] = repeatPenalty.coerceIn(1.0, 1.50)
        }
    }

    suspend fun setGgufContextLength(contextLength: Int) {
        context.dataStore.edit { preferences ->
            preferences[GGUF_CONTEXT_LENGTH] = contextLength.coerceIn(512, 8192)
        }
    }

    private fun clearAppLockThrottle(preferences: MutablePreferences) {
        preferences.remove(APP_LOCK_FAILED_ATTEMPTS)
        preferences.remove(APP_LOCK_LOCKED_UNTIL)
    }
}
