package com.example.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.model.MayaPersona
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

data class ResolvedModelCacheEntry(
    val chatModelName: String,
    val ttsModelId: String,
    val liveBidiModelName: String
)

data class MayaSettingsData(
    val geminiApiKey: String = "",
    val githubPat: String = "",
    val vercelDeployHookUrl: String = "",
    val emergencyContact: String = "Mummy",
    val activePersona: MayaPersona = MayaPersona.DOST,
    val onboardingCompleted: Boolean = false,
    val autoOverlayOnBackground: Boolean = true,
    val strictVoiceLockEnabled: Boolean = false,
    val awayGuardModeEnabled: Boolean = false,
    val voiceGuardSensitivity: Float = 0.70f,
    val permanentRainbowEdgeGlow: Boolean = true,
    val offlineWakeWordEnabled: Boolean = true,
    val busyModeEnabled: Boolean = false,
    val hasAutoUnlockPin: Boolean = false,
    val isManuallyKilled: Boolean = false,
    val hasAntiTheftSecretCode: Boolean = false,
    val geminiModelId: String = DEFAULT_GEMINI_REST_MODEL,
    val openRouterApiKey: String = "",
    val openRouterModelId: String = DEFAULT_OPENROUTER_MODEL,
    val developerModeEnabled: Boolean = false,
    val backupFolderUri: String = "",
    val offlineVrmUri: String = "",
    val githubRepoOwner: String = "",
    val githubRepoName: String = "",
    val githubWorkflowFile: String = "build-apk.yml",
    val githubBaseBranch: String = "main",
    val darkThemeEnabled: Boolean = true,
    val geminiKeySlots: List<String> = List(GEMINI_SLOT_COUNT) { "" },
    val groqKeySlots: List<String> = List(GROQ_SLOT_COUNT) { "" },
    val openRouterKeySlots: List<String> = List(OPENROUTER_SLOT_COUNT) { "" },
    val huggingFaceKey: String = ""
) {
    val hasGeminiKey: Boolean get() = geminiApiKey.isNotBlank() || geminiKeySlots.any { it.isNotBlank() }
    val hasOpenRouterKey: Boolean get() = openRouterApiKey.isNotBlank() || openRouterKeySlots.any { it.isNotBlank() }
    val hasGroqKey: Boolean get() = groqKeySlots.any { it.isNotBlank() }
    val hasHuggingFaceKey: Boolean get() = huggingFaceKey.isNotBlank()
    val hasGitHubToken: Boolean get() = githubPat.isNotBlank()

    companion object {
        const val GEMINI_SLOT_COUNT = 5
        const val GROQ_SLOT_COUNT = 2
        const val OPENROUTER_SLOT_COUNT = 2
        const val HF_SLOT_COUNT = 1
        const val DEFAULT_GEMINI_REST_MODEL = "gemini-2.5-flash"
        const val FALLBACK_PRO_REST_MODEL = "gemini-2.5-pro"
        const val AOEDE_TTS_MODEL = "gemini-2.5-flash-preview-tts"
        const val AOEDE_LIVE_AUDIO_MODEL = "gemini-2.5-flash-native-audio-preview-09-2025"
        const val AOEDE_LIVE_FALLBACK_MODEL = "gemini-2.0-flash-exp"
        const val DEFAULT_OPENROUTER_MODEL = "qwen/qwen-2.5-coder-32b-instruct:free"
        const val FALLBACK_OPENROUTER_MODEL = "deepseek/deepseek-r1:free"
    }
}

/**
 * Direct, synchronous SharedPreferences (MODE_PRIVATE + .commit()) storage for Maya AI.
 * Persists GEMINI_API_KEY, live-discovered resolved Gemini model names, and Locked Persona atomically.
 * Zero hardcoded deprecated model fallbacks — auto-migrates stale/deprecated model IDs cleanly.
 */
class SecurePreferencesRepository(
    context: Context,
    private val encryptedPrefsOverride: SharedPreferences? = null
) {

    private val appContext: Context = context.applicationContext

    private val prefs: SharedPreferences = appContext.getSharedPreferences(
        PREFS_FILE_NAME,
        Context.MODE_PRIVATE
    )

    @Volatile
    private var vaultInitError: String? = null

    private val encryptedPrefsOrNull: SharedPreferences? by lazy {
        if (encryptedPrefsOverride != null) {
            vaultInitError = null
            return@lazy encryptedPrefsOverride
        }
        // Scrub any legacy plaintext fallback file created by older versions
        runCatching {
            appContext.deleteSharedPreferences(LEGACY_ENCRYPTED_FALLBACK_NAME)
        }
        runCatching {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                ENCRYPTED_PREFS_FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.onSuccess {
            vaultInitError = null
        }.onFailure { err ->
            vaultInitError = "Secure Keystore unavailable (${err.javaClass.simpleName}): refusing plaintext secret storage."
            Log.e("SecurePrefsRepo", vaultInitError.orEmpty())
        }.getOrNull()
    }

    private val encryptedPrefs: SharedPreferences
        get() = encryptedPrefsOrNull
            ?: throw SecurityException(vaultInitError ?: "Android Keystore encrypted vault unavailable.")

    fun isEncryptedVaultAvailable(): Boolean = encryptedPrefsOrNull != null

    fun getEncryptedVaultError(): String? = vaultInitError

    private fun readEncryptedString(key: String): String {
        val vault = encryptedPrefsOrNull ?: return ""
        return runCatching { vault.getString(key, "").orEmpty() }.getOrDefault("")
    }

    private fun writeEncryptedString(key: String, value: String): Boolean {
        val vault = encryptedPrefsOrNull ?: return false
        return runCatching {
            val editor = vault.edit()
            if (value.isBlank()) editor.remove(key) else editor.putString(key, value)
            editor.commit()
        }.getOrDefault(false)
    }

    private fun migrateLegacyPlaintextGeminiKey(): String {
        val vault = encryptedPrefsOrNull
        val existingEncrypted = cleanKey(readEncryptedString(KEY_GEMINI_API_KEY_ENCRYPTED))
        val legacyPlain = cleanKey(prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty())
        if (legacyPlain.isNotEmpty() && vault != null) {
            val target = existingEncrypted.ifBlank { legacyPlain }
            val saved = writeEncryptedString(KEY_GEMINI_API_KEY_ENCRYPTED, target)
            if (saved) {
                prefs.edit().remove(KEY_GEMINI_API_KEY).commit()
                return target
            }
        } else if (legacyPlain.isNotEmpty() && vault == null) {
            // Never silently keep exposing secrets without Keystore; caller should check isEncryptedVaultAvailable()
            return ""
        }
        return existingEncrypted
    }

    companion object {
        private const val PREFS_FILE_NAME = "maya_ai_direct_prefs"
        private const val ENCRYPTED_PREFS_FILE_NAME = "maya_ai_encrypted_vault_prefs"
        private const val LEGACY_ENCRYPTED_FALLBACK_NAME = "maya_ai_encrypted_vault_fallback"
        const val KEY_GEMINI_API_KEY = "GEMINI_API_KEY"
        private const val KEY_GEMINI_API_KEY_ENCRYPTED = "GEMINI_API_KEY_ENCRYPTED"
        const val KEY_LIVE_MODEL_ID = "LIVE_MODEL_ID"
        private const val KEY_RESOLVED_KEY_FP = "RESOLVED_KEY_FINGERPRINT"
        private const val KEY_RESOLVED_CHAT_MODEL = "RESOLVED_CHAT_MODEL_NAME"
        private const val KEY_RESOLVED_TTS_MODEL = "RESOLVED_TTS_MODEL_ID"
        private const val KEY_RESOLVED_BIDI_MODEL = "RESOLVED_BIDI_MODEL_NAME"
        private const val KEY_GITHUB_PAT = "GITHUB_PAT"
        private const val KEY_VERCEL_HOOK = "VERCEL_HOOK"
        private const val KEY_EMERGENCY_CONTACT = "EMERGENCY_CONTACT"
        private const val KEY_ACTIVE_PERSONA = "ACTIVE_PERSONA"
        private const val KEY_ONBOARDING_COMPLETED = "ONBOARDING_COMPLETED"
        private const val KEY_AUTO_OVERLAY_BG = "AUTO_OVERLAY_BG"
        private const val KEY_STRICT_VOICE_LOCK = "STRICT_VOICE_LOCK_ENABLED"
        private const val KEY_AWAY_GUARD_MODE = "AWAY_GUARD_MODE_ENABLED"
        private const val KEY_VOICE_GUARD_SENSITIVITY = "VOICE_GUARD_SENSITIVITY"
        private const val KEY_PERMANENT_RAINBOW_EDGE = "PERMANENT_RAINBOW_EDGE_GLOW"
        private const val KEY_OFFLINE_WAKE_WORD = "OFFLINE_WAKE_WORD_ENABLED"
        private const val KEY_BUSY_MODE_ENABLED = "BUSY_MODE_AUTO_REPLY_ENABLED"
        private const val KEY_IS_MANUALLY_KILLED = "IS_MANUALLY_KILLED"
        private const val KEY_AUTO_UNLOCK_PIN_ENCRYPTED = "AUTO_UNLOCK_PIN_ENCRYPTED"
        private const val KEY_ANTI_THEFT_SECRET_CODE_ENCRYPTED = "ANTI_THEFT_SECRET_CODE_ENCRYPTED"
        private const val KEY_OPENROUTER_API_KEY_ENCRYPTED = "OPENROUTER_API_KEY_ENCRYPTED"
        private const val KEY_OPENROUTER_MODEL_ID = "OPENROUTER_MODEL_ID"
        private const val KEY_SKILL_APPROVAL_LOG_JSON = "SKILL_APPROVAL_LOG_JSON"
        private const val KEY_DEVELOPER_MODE_ENABLED = "DEVELOPER_MODE_ENABLED"
        private const val KEY_BACKUP_FOLDER_URI = "SAF_BACKUP_FOLDER_URI"
        private const val KEY_OFFLINE_VRM_URI = "SAF_OFFLINE_VRM_URI"
        private const val KEY_GITHUB_PAT_ENCRYPTED = "GITHUB_PAT_ENCRYPTED"
        private const val KEY_GITHUB_REPO_OWNER = "GITHUB_REPO_OWNER"
        private const val KEY_GITHUB_REPO_NAME = "GITHUB_REPO_NAME"
        private const val KEY_GITHUB_WORKFLOW_FILE = "GITHUB_WORKFLOW_FILE"
        private const val KEY_GITHUB_BASE_BRANCH = "GITHUB_BASE_BRANCH"
        private const val KEY_DARK_THEME_ENABLED = "DARK_THEME_ENABLED"
        private const val KEY_GROQ_KEYS_ENC_CSV = "INTERNAL_GROQ_KEYS_ENC"
        private const val KEY_OPENROUTER_KEYS_ENC_CSV = "INTERNAL_OR_KEYS_ENC"
        private const val KEY_GEMINI_KEYS_ENC_CSV = "INTERNAL_GEMINI_KEYS_ENC"
        private const val KEY_HF_KEY_ENC = "INTERNAL_HF_KEY_ENC"
        private const val KEY_GEMINI_SLOT_PREFIX = "INTERNAL_GEMINI_SLOT_"
        private const val KEY_GROQ_SLOT_PREFIX = "INTERNAL_GROQ_SLOT_"
        private const val KEY_OPENROUTER_SLOT_PREFIX = "INTERNAL_OPENROUTER_SLOT_"
        private const val KEY_GOOGLE_CLOUD_API_KEY_ENCRYPTED = "GOOGLE_CLOUD_API_KEY_ENCRYPTED"
        private const val KEY_YOUTUBE_CHANNEL_ID = "YOUTUBE_CHANNEL_ID"
        private const val KEY_REMOTE_WORKER_WEBHOOK_URL_ENCRYPTED = "REMOTE_WORKER_WEBHOOK_URL_ENCRYPTED"

        private val sharedState = MutableStateFlow<MayaSettingsData?>(null)

        fun cleanKey(raw: String): String = raw.replace(Regex("\\s+"), "").trim()

        fun normalizeOpenRouterModelId(raw: String?): String {
            val cleaned = raw?.trim().orEmpty()
            return cleaned.ifBlank { MayaSettingsData.DEFAULT_OPENROUTER_MODEL }
        }

        fun normalizeModelId(raw: String?): String {
            val cleaned = raw?.trim()?.removePrefix("models/").orEmpty()
            return when {
                cleaned.isEmpty() -> MayaSettingsData.DEFAULT_GEMINI_REST_MODEL
                // Auto-migrate stale or unavailable model IDs to clean default before live discovery
                cleaned.startsWith("gemini-1.", ignoreCase = true) ||
                    cleaned.contains("flash-lite", ignoreCase = true) ||
                    cleaned.contains("native-audio", ignoreCase = true) ||
                    cleaned.contains("live-001", ignoreCase = true) ||
                    Regex("""^gemini-2\.0""", RegexOption.IGNORE_CASE).containsMatchIn(cleaned) ||
                    Regex("""^gemini-3\.8""", RegexOption.IGNORE_CASE).containsMatchIn(cleaned) ->
                    MayaSettingsData.DEFAULT_GEMINI_REST_MODEL
                else -> cleaned
            }
        }
    }

    init {
        if (sharedState.value == null) {
            sharedState.value = readSync()
        }
    }

    private val localFlow = MutableStateFlow(readSync())

    val settingsFlow: StateFlow<MayaSettingsData>
        get() {
            val existing = sharedState.value ?: readSync().also { sharedState.value = it }
            if (localFlow.value != existing) localFlow.value = existing
            return sharedStateFlow
        }

    private val sharedStateFlow: StateFlow<MayaSettingsData> by lazy {
        if (sharedState.value == null) {
            sharedState.value = readSync()
        }
        object : StateFlow<MayaSettingsData> {
            override val replayCache: List<MayaSettingsData>
                get() = listOf(value)
            override val value: MayaSettingsData
                get() = sharedState.value ?: readSync()

            override suspend fun collect(collector: kotlinx.coroutines.flow.FlowCollector<MayaSettingsData>): Nothing {
                sharedState.collect { snap ->
                    collector.emit(snap ?: readSync())
                }
            }
        }
    }

    fun readSync(): MayaSettingsData {
        val rawKey = migrateLegacyPlaintextGeminiKey()
        val rawModel = prefs.getString(KEY_LIVE_MODEL_ID, null)
        return MayaSettingsData(
            geminiApiKey = cleanKey(rawKey),
            githubPat = getEncryptedGitHubPat(),
            vercelDeployHookUrl = prefs.getString(KEY_VERCEL_HOOK, "").orEmpty().trim(),
            emergencyContact = prefs.getString(KEY_EMERGENCY_CONTACT, "Mummy")
                ?.takeIf { it.isNotBlank() } ?: "Mummy",
            activePersona = MayaPersona.fromKey(prefs.getString(KEY_ACTIVE_PERSONA, null)),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
            autoOverlayOnBackground = prefs.getBoolean(KEY_AUTO_OVERLAY_BG, true),
            strictVoiceLockEnabled = prefs.getBoolean(KEY_STRICT_VOICE_LOCK, false),
            awayGuardModeEnabled = prefs.getBoolean(KEY_AWAY_GUARD_MODE, false),
            voiceGuardSensitivity = prefs.getFloat(KEY_VOICE_GUARD_SENSITIVITY, 0.70f).coerceIn(0.15f, 0.95f),
            permanentRainbowEdgeGlow = prefs.getBoolean(KEY_PERMANENT_RAINBOW_EDGE, true),
            offlineWakeWordEnabled = prefs.getBoolean(KEY_OFFLINE_WAKE_WORD, true),
            busyModeEnabled = prefs.getBoolean(KEY_BUSY_MODE_ENABLED, false),
            hasAutoUnlockPin = getAutoUnlockPin().isNotEmpty(),
            isManuallyKilled = prefs.getBoolean(KEY_IS_MANUALLY_KILLED, false),
            hasAntiTheftSecretCode = getAntiTheftSecretCode().isNotEmpty(),
            geminiModelId = normalizeModelId(rawModel),
            openRouterApiKey = getOpenRouterApiKey(),
            openRouterModelId = normalizeOpenRouterModelId(prefs.getString(KEY_OPENROUTER_MODEL_ID, null)),
            developerModeEnabled = prefs.getBoolean(KEY_DEVELOPER_MODE_ENABLED, false),
            backupFolderUri = prefs.getString(KEY_BACKUP_FOLDER_URI, "").orEmpty(),
            offlineVrmUri = prefs.getString(KEY_OFFLINE_VRM_URI, "").orEmpty(),
            githubRepoOwner = prefs.getString(KEY_GITHUB_REPO_OWNER, "").orEmpty(),
            githubRepoName = prefs.getString(KEY_GITHUB_REPO_NAME, "").orEmpty(),
            githubWorkflowFile = prefs.getString(KEY_GITHUB_WORKFLOW_FILE, "build-apk.yml")?.ifBlank { "build-apk.yml" } ?: "build-apk.yml",
            githubBaseBranch = prefs.getString(KEY_GITHUB_BASE_BRANCH, "main")?.ifBlank { "main" } ?: "main",
            darkThemeEnabled = prefs.getBoolean(KEY_DARK_THEME_ENABLED, true),
            geminiKeySlots = readGeminiSlotsRaw(),
            groqKeySlots = readGroqSlotsRaw(),
            openRouterKeySlots = readOpenRouterSlotsRaw(),
            huggingFaceKey = readHuggingFaceSlotRaw()
        )
    }

    fun isManuallyKilledSync(): Boolean = prefs.getBoolean(KEY_IS_MANUALLY_KILLED, false)

    fun setManuallyKilled(killed: Boolean) {
        prefs.edit()
            .putBoolean(KEY_IS_MANUALLY_KILLED, killed)
            .commit()
        refreshSharedState()
    }

    fun getCurrentSettings(): MayaSettingsData = readSync().also { sharedState.value = it }

    fun saveGeminiConfigSync(rawKey: String, rawModelId: String): String {
        val cleanedKey = cleanKey(rawKey)
        val previousKey = migrateLegacyPlaintextGeminiKey()
        val cleanedModel = normalizeModelId(rawModelId)
        val stored = writeEncryptedString(KEY_GEMINI_API_KEY_ENCRYPTED, cleanedKey)
        val editor = prefs.edit()
            .remove(KEY_GEMINI_API_KEY)
            .putString(KEY_LIVE_MODEL_ID, cleanedModel)
        // If API key changed, clear cached live model resolution so fresh discovery runs for the new key
        if (cleanedKey != previousKey) {
            editor.remove(KEY_RESOLVED_KEY_FP)
                .remove(KEY_RESOLVED_CHAT_MODEL)
                .remove(KEY_RESOLVED_TTS_MODEL)
                .remove(KEY_RESOLVED_BIDI_MODEL)
        }
        editor.commit()
        refreshSharedState()
        return if (stored) cleanedKey else ""
    }

    fun saveGeminiApiKey(rawKey: String): String {
        val cleanedKey = cleanKey(rawKey)
        val previousKey = migrateLegacyPlaintextGeminiKey()
        val stored = writeEncryptedString(KEY_GEMINI_API_KEY_ENCRYPTED, cleanedKey)
        val editor = prefs.edit().remove(KEY_GEMINI_API_KEY)
        if (cleanedKey != previousKey) {
            editor.remove(KEY_RESOLVED_KEY_FP)
                .remove(KEY_RESOLVED_CHAT_MODEL)
                .remove(KEY_RESOLVED_TTS_MODEL)
                .remove(KEY_RESOLVED_BIDI_MODEL)
        }
        editor.commit()
        refreshSharedState()
        return if (stored) cleanedKey else ""
    }

    fun setGeminiModelId(modelId: String) {
        val cleaned = normalizeModelId(modelId)
        prefs.edit()
            .putString(KEY_LIVE_MODEL_ID, cleaned)
            .commit()
        refreshSharedState()
    }

    fun saveResolvedModelCache(
        keyFingerprint: String,
        chatModelName: String,
        ttsModelId: String,
        liveBidiModelName: String
    ) {
        val cleanId = chatModelName.removePrefix("models/").trim().ifBlank { MayaSettingsData.DEFAULT_GEMINI_REST_MODEL }
        prefs.edit()
            .putString(KEY_RESOLVED_KEY_FP, keyFingerprint)
            .putString(KEY_RESOLVED_CHAT_MODEL, "models/$cleanId")
            .putString(KEY_RESOLVED_TTS_MODEL, ttsModelId.removePrefix("models/").trim())
            .putString(KEY_RESOLVED_BIDI_MODEL, liveBidiModelName.trim())
            .putString(KEY_LIVE_MODEL_ID, cleanId)
            .commit()
        refreshSharedState()
    }

    fun readResolvedModelCache(keyFingerprint: String): ResolvedModelCacheEntry? {
        val savedFp = prefs.getString(KEY_RESOLVED_KEY_FP, "").orEmpty()
        if (savedFp != keyFingerprint || savedFp.isBlank()) return null
        val chatName = prefs.getString(KEY_RESOLVED_CHAT_MODEL, "").orEmpty()
        if (chatName.isBlank()) return null
        val ttsId = prefs.getString(KEY_RESOLVED_TTS_MODEL, MayaSettingsData.AOEDE_TTS_MODEL)
            ?.ifBlank { MayaSettingsData.AOEDE_TTS_MODEL } ?: MayaSettingsData.AOEDE_TTS_MODEL
        val bidiName = prefs.getString(KEY_RESOLVED_BIDI_MODEL, "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}")
            ?.ifBlank { "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}" }
            ?: "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}"
        return ResolvedModelCacheEntry(
            chatModelName = chatName,
            ttsModelId = ttsId,
            liveBidiModelName = bidiName
        )
    }

    fun getEncryptedGitHubPat(): String {
        val enc = runCatching {
            encryptedPrefs.getString(KEY_GITHUB_PAT_ENCRYPTED, "").orEmpty()
        }.getOrDefault("")
        if (enc.isNotBlank()) return cleanKey(enc)
        // One-time migration from legacy plain prefs into EncryptedSharedPreferences
        val legacy = cleanKey(prefs.getString(KEY_GITHUB_PAT, "").orEmpty())
        if (legacy.isNotBlank()) {
            val saved = writeEncryptedString(KEY_GITHUB_PAT_ENCRYPTED, legacy)
            if (saved) {
                prefs.edit().remove(KEY_GITHUB_PAT).commit()
                return legacy
            }
            return ""
        }
        return ""
    }

    fun saveGitHubPat(rawToken: String) {
        val cleaned = cleanKey(rawToken)
        runCatching {
            if (cleaned.isEmpty()) {
                encryptedPrefs.edit().remove(KEY_GITHUB_PAT_ENCRYPTED).commit()
            } else {
                encryptedPrefs.edit().putString(KEY_GITHUB_PAT_ENCRYPTED, cleaned).commit()
            }
        }
        prefs.edit().remove(KEY_GITHUB_PAT).commit()
        refreshSharedState()
    }

    fun getEncryptedCustomSecret(slotName: String): String {
        if (!Regex("^[a-z0-9_]{2,40}$").matches(slotName)) return ""
        return runCatching {
            encryptedPrefs.getString("custom_secret_$slotName", "").orEmpty().trim()
        }.getOrDefault("")
    }

    fun saveEncryptedCustomSecret(slotName: String, rawValue: String) {
        if (!Regex("^[a-z0-9_]{2,40}$").matches(slotName)) return
        val cleaned = rawValue.trim()
        runCatching {
            val editor = encryptedPrefs.edit()
            if (cleaned.isEmpty()) editor.remove("custom_secret_$slotName")
            else editor.putString("custom_secret_$slotName", cleaned)
            editor.commit()
        }
    }

    /**
     * Single Google Cloud Console API Key (starts with "AIza...", strictly separate from Gemini/AI Studio keys).
     * Stored encrypted via AES256-GCM EncryptedSharedPreferences; fails closed if Keystore is unavailable.
     */
    fun getGoogleCloudApiKey(): String = cleanKey(readEncryptedString(KEY_GOOGLE_CLOUD_API_KEY_ENCRYPTED))

    fun saveGoogleCloudApiKey(rawKey: String): Result<String> {
        val cleaned = cleanKey(rawKey)
        if (cleaned.isEmpty()) {
            val cleared = writeEncryptedString(KEY_GOOGLE_CLOUD_API_KEY_ENCRYPTED, "")
            return if (cleared || encryptedPrefsOrNull == null) Result.success("")
            else Result.failure(IllegalStateException("Could not clear Google Cloud API key."))
        }
        if (!cleaned.startsWith("AIza") || cleaned.length < 20) {
            return Result.failure(
                IllegalArgumentException("Google Cloud Console API Key must start with 'AIza' (separate from Gemini/AI Studio).")
            )
        }
        val saved = writeEncryptedString(KEY_GOOGLE_CLOUD_API_KEY_ENCRYPTED, cleaned)
        return if (saved) {
            Result.success(cleaned)
        } else {
            Result.failure(SecurityException("Encrypted vault unavailable — Google Cloud API Key not saved."))
        }
    }

    fun getYouTubeChannelId(): String =
        prefs.getString(KEY_YOUTUBE_CHANNEL_ID, "").orEmpty().trim()

    fun saveYouTubeChannelId(rawId: String): Boolean =
        prefs.edit().putString(KEY_YOUTUBE_CHANNEL_ID, rawId.trim()).commit()

    fun getRemoteWorkerWebhookUrl(): String =
        readEncryptedString(KEY_REMOTE_WORKER_WEBHOOK_URL_ENCRYPTED).trim()

    fun saveRemoteWorkerWebhookUrl(rawUrl: String): Boolean =
        writeEncryptedString(KEY_REMOTE_WORKER_WEBHOOK_URL_ENCRYPTED, rawUrl.trim().trimEnd('/'))

    fun getPreferredReplyLanguage(): String =
        prefs.getString("preferred_reply_language", "Hinglish")?.ifBlank { "Hinglish" } ?: "Hinglish"

    fun setPreferredReplyLanguage(language: String) {
        val allowed = if (language in setOf("Hindi", "English", "Hinglish")) language else "Hinglish"
        prefs.edit().putString("preferred_reply_language", allowed).commit()
    }

    fun isAdaptiveEmpathyEnabled(): Boolean =
        prefs.getBoolean("adaptive_empathy_enabled", true)

    fun setAdaptiveEmpathyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("adaptive_empathy_enabled", enabled).commit()
    }

    fun saveGitHubActionsConfig(
        rawToken: String,
        owner: String,
        repo: String,
        workflowFile: String = "build-apk.yml",
        baseBranch: String = "main"
    ) {
        val cleanedToken = cleanKey(rawToken)
        runCatching {
            if (cleanedToken.isEmpty()) {
                encryptedPrefs.edit().remove(KEY_GITHUB_PAT_ENCRYPTED).commit()
            } else {
                encryptedPrefs.edit().putString(KEY_GITHUB_PAT_ENCRYPTED, cleanedToken).commit()
            }
        }
        prefs.edit()
            .remove(KEY_GITHUB_PAT)
            .putString(KEY_GITHUB_REPO_OWNER, owner.trim())
            .putString(KEY_GITHUB_REPO_NAME, repo.trim())
            .putString(KEY_GITHUB_WORKFLOW_FILE, workflowFile.trim().ifBlank { "build-apk.yml" })
            .putString(KEY_GITHUB_BASE_BRANCH, baseBranch.trim().ifBlank { "main" })
            .commit()
        refreshSharedState()
    }

    fun saveVercelDeployHook(url: String) {
        prefs.edit()
            .putString(KEY_VERCEL_HOOK, url.trim())
            .commit()
        refreshSharedState()
    }

    fun setEmergencyContact(contact: String) {
        val cleaned = contact.trim().ifEmpty { "Mummy" }
        prefs.edit()
            .putString(KEY_EMERGENCY_CONTACT, cleaned)
            .commit()
        refreshSharedState()
    }

    fun setLockedPersona(persona: MayaPersona) {
        prefs.edit()
            .putString(KEY_ACTIVE_PERSONA, persona.name)
            .commit()
        refreshSharedState()
    }

    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit()
            .putBoolean(KEY_ONBOARDING_COMPLETED, completed)
            .commit()
        refreshSharedState()
    }

    fun setAutoOverlayOnBackground(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_AUTO_OVERLAY_BG, enabled)
            .commit()
        refreshSharedState()
    }

    fun setStrictVoiceLockEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_STRICT_VOICE_LOCK, enabled)
            .commit()
        refreshSharedState()
    }

    fun setAwayGuardModeEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_AWAY_GUARD_MODE, enabled)
            .commit()
        refreshSharedState()
    }

    fun setVoiceGuardSensitivity(value: Float) {
        prefs.edit()
            .putFloat(KEY_VOICE_GUARD_SENSITIVITY, value.coerceIn(0.15f, 0.95f))
            .commit()
        refreshSharedState()
    }

    fun setPermanentRainbowEdgeGlow(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_PERMANENT_RAINBOW_EDGE, enabled)
            .commit()
        refreshSharedState()
    }

    fun setOfflineWakeWordEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_OFFLINE_WAKE_WORD, enabled)
            .commit()
        refreshSharedState()
    }

    fun setBusyModeEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_BUSY_MODE_ENABLED, enabled)
            .commit()
        refreshSharedState()
    }

    fun saveAutoUnlockPin(rawPin: String): Boolean {
        val digitsOnly = rawPin.filter { it.isDigit() }
        if (digitsOnly.length < 4) return false
        encryptedPrefs.edit()
            .putString(KEY_AUTO_UNLOCK_PIN_ENCRYPTED, digitsOnly)
            .commit()
        refreshSharedState()
        return true
    }

    fun getAutoUnlockPin(): String {
        return runCatching {
            encryptedPrefs.getString(KEY_AUTO_UNLOCK_PIN_ENCRYPTED, "").orEmpty()
        }.getOrDefault("")
    }

    fun clearAutoUnlockPin() {
        runCatching {
            encryptedPrefs.edit()
                .remove(KEY_AUTO_UNLOCK_PIN_ENCRYPTED)
                .commit()
        }
        refreshSharedState()
    }

    fun saveAntiTheftSecretCode(rawCode: String): Boolean {
        val cleaned = rawCode.trim()
        if (cleaned.length < 4) return false
        encryptedPrefs.edit()
            .putString(KEY_ANTI_THEFT_SECRET_CODE_ENCRYPTED, cleaned)
            .commit()
        refreshSharedState()
        return true
    }

    fun getAntiTheftSecretCode(): String {
        return runCatching {
            encryptedPrefs.getString(KEY_ANTI_THEFT_SECRET_CODE_ENCRYPTED, "").orEmpty().trim()
        }.getOrDefault("")
    }

    fun clearAntiTheftSecretCode() {
        runCatching {
            encryptedPrefs.edit()
                .remove(KEY_ANTI_THEFT_SECRET_CODE_ENCRYPTED)
                .commit()
        }
        refreshSharedState()
    }

    fun saveOpenRouterConfig(rawKey: String, rawModelId: String): String {
        val cleanedKey = cleanKey(rawKey)
        val cleanedModel = normalizeOpenRouterModelId(rawModelId)
        runCatching {
            encryptedPrefs.edit()
                .putString(KEY_OPENROUTER_API_KEY_ENCRYPTED, cleanedKey)
                .commit()
        }
        prefs.edit()
            .putString(KEY_OPENROUTER_MODEL_ID, cleanedModel)
            .commit()
        refreshSharedState()
        return cleanedKey
    }

    fun getOpenRouterApiKey(): String {
        return runCatching {
            encryptedPrefs.getString(KEY_OPENROUTER_API_KEY_ENCRYPTED, "").orEmpty()
        }.getOrDefault("").let { cleanKey(it) }
    }

    fun clearOpenRouterApiKey() {
        runCatching {
            encryptedPrefs.edit()
                .remove(KEY_OPENROUTER_API_KEY_ENCRYPTED)
                .commit()
        }
        refreshSharedState()
    }

    fun saveSkillApprovalLogJson(json: String) {
        prefs.edit()
            .putString(KEY_SKILL_APPROVAL_LOG_JSON, json)
            .commit()
    }

    fun readSkillApprovalLogJson(): String =
        prefs.getString(KEY_SKILL_APPROVAL_LOG_JSON, "[]").orEmpty().ifBlank { "[]" }

    fun setDeveloperModeEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_DEVELOPER_MODE_ENABLED, enabled)
            .commit()
        refreshSharedState()
    }

    fun setBackupFolderUri(uriString: String) {
        prefs.edit()
            .putString(KEY_BACKUP_FOLDER_URI, uriString.trim())
            .commit()
        refreshSharedState()
    }

    fun setOfflineVrmUri(uriString: String) {
        prefs.edit()
            .putString(KEY_OFFLINE_VRM_URI, uriString.trim())
            .commit()
        refreshSharedState()
    }

    fun setDarkThemeEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_DARK_THEME_ENABLED, enabled)
            .commit()
        refreshSharedState()
    }

    // Per-slot encrypted API key readers/writers (5 Gemini, 2 Groq, 2 OpenRouter, 1 HF, optional internal token)
    private fun readSlotList(prefix: String, count: Int, fallbackCsvKey: String, legacyFirst: String): List<String> {
        val slots = MutableList(count) { idx ->
            runCatching {
                cleanKey(encryptedPrefs.getString("$prefix${idx + 1}", "").orEmpty())
            }.getOrDefault("")
        }
        if (slots.all { it.isBlank() }) {
            val csv = runCatching { encryptedPrefs.getString(fallbackCsvKey, "").orEmpty() }.getOrDefault("")
            val parsed = csv.split(',', '\n', ';').map { cleanKey(it) }.filter { it.isNotBlank() }
            for (i in 0 until minOf(count, parsed.size)) {
                slots[i] = parsed[i]
            }
        }
        if (slots.isNotEmpty() && slots[0].isBlank() && legacyFirst.isNotBlank()) {
            slots[0] = cleanKey(legacyFirst)
        }
        return slots
    }

    private fun readGeminiSlotsRaw(): List<String> = readSlotList(
        prefix = KEY_GEMINI_SLOT_PREFIX,
        count = MayaSettingsData.GEMINI_SLOT_COUNT,
        fallbackCsvKey = KEY_GEMINI_KEYS_ENC_CSV,
        legacyFirst = migrateLegacyPlaintextGeminiKey()
    )

    private fun readGroqSlotsRaw(): List<String> = readSlotList(
        prefix = KEY_GROQ_SLOT_PREFIX,
        count = MayaSettingsData.GROQ_SLOT_COUNT,
        fallbackCsvKey = KEY_GROQ_KEYS_ENC_CSV,
        legacyFirst = ""
    )

    private fun readOpenRouterSlotsRaw(): List<String> = readSlotList(
        prefix = KEY_OPENROUTER_SLOT_PREFIX,
        count = MayaSettingsData.OPENROUTER_SLOT_COUNT,
        fallbackCsvKey = KEY_OPENROUTER_KEYS_ENC_CSV,
        legacyFirst = getOpenRouterApiKey()
    )

    private fun readHuggingFaceSlotRaw(): String =
        runCatching { cleanKey(encryptedPrefs.getString(KEY_HF_KEY_ENC, "").orEmpty()) }.getOrDefault("")

    fun saveApiKeySlots(
        geminiSlots: List<String>,
        groqSlots: List<String>,
        openRouterSlots: List<String>,
        huggingFaceKey: String,
        optionalInternalToken: String? = null
    ) {
        val normGemini = List(MayaSettingsData.GEMINI_SLOT_COUNT) { idx ->
            cleanKey(geminiSlots.getOrNull(idx).orEmpty())
        }
        val normGroq = List(MayaSettingsData.GROQ_SLOT_COUNT) { idx ->
            cleanKey(groqSlots.getOrNull(idx).orEmpty())
        }
        val normOpenRouter = List(MayaSettingsData.OPENROUTER_SLOT_COUNT) { idx ->
            cleanKey(openRouterSlots.getOrNull(idx).orEmpty())
        }
        val normHf = cleanKey(huggingFaceKey)

        val previousPrimaryGemini = migrateLegacyPlaintextGeminiKey()
        val newPrimaryGemini = normGemini.firstOrNull { it.isNotBlank() }.orEmpty()
        val newPrimaryOpenRouter = normOpenRouter.firstOrNull { it.isNotBlank() }.orEmpty()

        val vault = encryptedPrefsOrNull
        if (vault != null) {
            runCatching {
                val encEditor = vault.edit()
                if (newPrimaryGemini.isBlank()) {
                    encEditor.remove(KEY_GEMINI_API_KEY_ENCRYPTED)
                } else {
                    encEditor.putString(KEY_GEMINI_API_KEY_ENCRYPTED, newPrimaryGemini)
                }
                normGemini.forEachIndexed { idx, value ->
                    val k = "$KEY_GEMINI_SLOT_PREFIX${idx + 1}"
                    if (value.isBlank()) encEditor.remove(k) else encEditor.putString(k, value)
                }
                normGroq.forEachIndexed { idx, value ->
                    val k = "$KEY_GROQ_SLOT_PREFIX${idx + 1}"
                    if (value.isBlank()) encEditor.remove(k) else encEditor.putString(k, value)
                }
                normOpenRouter.forEachIndexed { idx, value ->
                    val k = "$KEY_OPENROUTER_SLOT_PREFIX${idx + 1}"
                    if (value.isBlank()) encEditor.remove(k) else encEditor.putString(k, value)
                }

                val gemCsv = normGemini.filter { it.isNotBlank() }.joinToString(",")
                val groqCsv = normGroq.filter { it.isNotBlank() }.joinToString(",")
                val orCsv = normOpenRouter.filter { it.isNotBlank() }.joinToString(",")
                if (gemCsv.isBlank()) encEditor.remove(KEY_GEMINI_KEYS_ENC_CSV) else encEditor.putString(KEY_GEMINI_KEYS_ENC_CSV, gemCsv)
                if (groqCsv.isBlank()) encEditor.remove(KEY_GROQ_KEYS_ENC_CSV) else encEditor.putString(KEY_GROQ_KEYS_ENC_CSV, groqCsv)
                if (orCsv.isBlank()) encEditor.remove(KEY_OPENROUTER_KEYS_ENC_CSV) else encEditor.putString(KEY_OPENROUTER_KEYS_ENC_CSV, orCsv)
                if (normHf.isBlank()) encEditor.remove(KEY_HF_KEY_ENC) else encEditor.putString(KEY_HF_KEY_ENC, normHf)
                if (newPrimaryOpenRouter.isBlank()) {
                    encEditor.remove(KEY_OPENROUTER_API_KEY_ENCRYPTED)
                } else {
                    encEditor.putString(KEY_OPENROUTER_API_KEY_ENCRYPTED, newPrimaryOpenRouter)
                }

                if (optionalInternalToken != null) {
                    val cleanedTok = cleanKey(optionalInternalToken)
                    if (cleanedTok.isBlank()) {
                        encEditor.remove(KEY_GITHUB_PAT_ENCRYPTED)
                    } else {
                        encEditor.putString(KEY_GITHUB_PAT_ENCRYPTED, cleanedTok)
                    }
                }
                encEditor.commit()
            }
        }

        val plainEditor = prefs.edit().remove(KEY_GEMINI_API_KEY)
        if (optionalInternalToken != null) {
            plainEditor.remove(KEY_GITHUB_PAT)
        }
        if (newPrimaryGemini != previousPrimaryGemini) {
            plainEditor.remove(KEY_RESOLVED_KEY_FP)
                .remove(KEY_RESOLVED_CHAT_MODEL)
                .remove(KEY_RESOLVED_TTS_MODEL)
                .remove(KEY_RESOLVED_BIDI_MODEL)
        }
        plainEditor.commit()
        refreshSharedState()
    }

    // Internal encrypted + BuildConfig multi-key pool readers for ApiRouterManager (never exposed in logs)
    fun getGeminiKeyPool(): List<String> = buildKeyPool(
        explicitSlots = readGeminiSlotsRaw(),
        buildConfigFields = listOf(
            "GEMINI_API_KEY_1", "GEMINI_API_KEY_2", "GEMINI_API_KEY_3",
            "GEMINI_API_KEY_4", "GEMINI_API_KEY_5", "GEMINI_API_KEY"
        ),
        encryptedCsvKey = KEY_GEMINI_KEYS_ENC_CSV,
        legacySingle = migrateLegacyPlaintextGeminiKey()
    ).take(MayaSettingsData.GEMINI_SLOT_COUNT)

    fun getGroqKeyPool(): List<String> = buildKeyPool(
        explicitSlots = readGroqSlotsRaw(),
        buildConfigFields = listOf("GROQ_API_KEY_1", "GROQ_API_KEY_2", "GROQ_API_KEY"),
        encryptedCsvKey = KEY_GROQ_KEYS_ENC_CSV,
        legacySingle = ""
    ).take(MayaSettingsData.GROQ_SLOT_COUNT)

    fun getOpenRouterKeyPool(): List<String> = buildKeyPool(
        explicitSlots = readOpenRouterSlotsRaw(),
        buildConfigFields = listOf("OPENROUTER_API_KEY_1", "OPENROUTER_API_KEY_2", "OPENROUTER_API_KEY"),
        encryptedCsvKey = KEY_OPENROUTER_KEYS_ENC_CSV,
        legacySingle = getOpenRouterApiKey()
    ).take(MayaSettingsData.OPENROUTER_SLOT_COUNT)

    fun getHuggingFaceKeyPool(): List<String> = buildKeyPool(
        explicitSlots = listOf(readHuggingFaceSlotRaw()),
        buildConfigFields = listOf("HF_API_KEY_1", "HF_API_KEY", "HUGGINGFACE_API_KEY"),
        encryptedCsvKey = KEY_HF_KEY_ENC,
        legacySingle = ""
    ).take(MayaSettingsData.HF_SLOT_COUNT)

    private fun buildKeyPool(
        explicitSlots: List<String>,
        buildConfigFields: List<String>,
        encryptedCsvKey: String,
        legacySingle: String
    ): List<String> {
        val result = LinkedHashSet<String>()
        // 1. User-configured encrypted Settings slots (highest priority)
        explicitSlots.forEach { slot ->
            val cleaned = cleanKey(slot)
            if (cleaned.isNotBlank() && !isPlaceholderKey(cleaned)) {
                result.add(cleaned)
            }
        }
        // 2. EncryptedSharedPreferences CSV fallback pool
        val encCsv = runCatching { encryptedPrefs.getString(encryptedCsvKey, "").orEmpty() }.getOrDefault("")
        encCsv.split(',', '\n', ';')
            .map { cleanKey(it) }
            .filter { it.isNotBlank() && !isPlaceholderKey(it) }
            .forEach { result.add(it) }
        // 3. Legacy single stored key fallback
        if (legacySingle.isNotBlank() && !isPlaceholderKey(legacySingle)) {
            result.add(legacySingle)
        }
        // 4. Optional BuildConfig code fallbacks injected from CI/Secrets (read via reflection)
        buildConfigFields.forEach { fieldName ->
            readBuildConfigString(fieldName)?.let { cleaned ->
                if (cleaned.isNotBlank() && !isPlaceholderKey(cleaned)) {
                    result.add(cleaned)
                }
            }
        }
        return result.toList()
    }

    private fun isPlaceholderKey(key: String): Boolean {
        val upper = key.uppercase()
        return upper.startsWith("MY_") ||
            upper.startsWith("YOUR_") ||
            upper.startsWith("REPLACE_") ||
            upper == "CHANGEME" ||
            upper == "TODO"
    }

    private fun readBuildConfigString(fieldName: String): String? = runCatching {
        val cls = Class.forName("com.example.BuildConfig")
        val field = cls.getDeclaredField(fieldName)
        val raw = field.get(null) as? String ?: return null
        cleanKey(raw)
    }.getOrNull()

    /**
     * Exports ONLY non-secret preferences for SD-card SAF backup.
     * STRICTLY excludes Gemini API key, OpenRouter API key, GitHub PAT, Vercel hook, Auto-Unlock PIN, and Anti-Theft code.
     */
    fun exportNonSecretSettingsJson(): JSONObject {
        val current = readSync()
        return JSONObject()
            .put("emergencyContact", current.emergencyContact)
            .put("activePersona", current.activePersona.name)
            .put("autoOverlayOnBackground", current.autoOverlayOnBackground)
            .put("strictVoiceLockEnabled", current.strictVoiceLockEnabled)
            .put("awayGuardModeEnabled", current.awayGuardModeEnabled)
            .put("voiceGuardSensitivity", current.voiceGuardSensitivity.toDouble())
            .put("permanentRainbowEdgeGlow", current.permanentRainbowEdgeGlow)
            .put("offlineWakeWordEnabled", current.offlineWakeWordEnabled)
            .put("busyModeEnabled", current.busyModeEnabled)
            .put("geminiModelId", current.geminiModelId)
            .put("openRouterModelId", current.openRouterModelId)
            .put("developerModeEnabled", current.developerModeEnabled)
            .put("offlineVrmUri", current.offlineVrmUri)
            .put("darkThemeEnabled", current.darkThemeEnabled)
    }

    fun importNonSecretSettingsJson(obj: JSONObject) {
        val editor = prefs.edit()
        if (obj.has("emergencyContact")) {
            editor.putString(KEY_EMERGENCY_CONTACT, obj.optString("emergencyContact", "Mummy").ifBlank { "Mummy" })
        }
        if (obj.has("activePersona")) {
            editor.putString(KEY_ACTIVE_PERSONA, MayaPersona.fromKey(obj.optString("activePersona")).name)
        }
        if (obj.has("autoOverlayOnBackground")) editor.putBoolean(KEY_AUTO_OVERLAY_BG, obj.optBoolean("autoOverlayOnBackground", true))
        if (obj.has("strictVoiceLockEnabled")) editor.putBoolean(KEY_STRICT_VOICE_LOCK, obj.optBoolean("strictVoiceLockEnabled", false))
        if (obj.has("awayGuardModeEnabled")) editor.putBoolean(KEY_AWAY_GUARD_MODE, obj.optBoolean("awayGuardModeEnabled", false))
        if (obj.has("voiceGuardSensitivity")) {
            editor.putFloat(KEY_VOICE_GUARD_SENSITIVITY, obj.optDouble("voiceGuardSensitivity", 0.70).toFloat().coerceIn(0.15f, 0.95f))
        }
        if (obj.has("permanentRainbowEdgeGlow")) editor.putBoolean(KEY_PERMANENT_RAINBOW_EDGE, obj.optBoolean("permanentRainbowEdgeGlow", true))
        if (obj.has("offlineWakeWordEnabled")) editor.putBoolean(KEY_OFFLINE_WAKE_WORD, obj.optBoolean("offlineWakeWordEnabled", true))
        if (obj.has("busyModeEnabled")) editor.putBoolean(KEY_BUSY_MODE_ENABLED, obj.optBoolean("busyModeEnabled", false))
        if (obj.has("geminiModelId")) editor.putString(KEY_LIVE_MODEL_ID, normalizeModelId(obj.optString("geminiModelId")))
        if (obj.has("openRouterModelId")) editor.putString(KEY_OPENROUTER_MODEL_ID, normalizeOpenRouterModelId(obj.optString("openRouterModelId")))
        if (obj.has("developerModeEnabled")) editor.putBoolean(KEY_DEVELOPER_MODE_ENABLED, obj.optBoolean("developerModeEnabled", false))
        if (obj.has("offlineVrmUri")) editor.putString(KEY_OFFLINE_VRM_URI, obj.optString("offlineVrmUri"))
        if (obj.has("darkThemeEnabled")) editor.putBoolean(KEY_DARK_THEME_ENABLED, obj.optBoolean("darkThemeEnabled", true))
        editor.commit()
        refreshSharedState()
    }

    private fun refreshSharedState() {
        val latest = readSync()
        localFlow.value = latest
        sharedState.value = latest
    }
}
