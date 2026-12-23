package com.example.ai

import android.util.Log
import com.example.data.MayaSettingsData
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ResolvedGeminiModels(
    val chatModelName: String,       // e.g. "models/gemini-2.5-flash"
    val chatModelId: String,         // e.g. "gemini-2.5-flash"
    val ttsModelId: String,          // e.g. "gemini-2.5-flash-preview-tts"
    val liveBidiModelName: String,   // e.g. "models/gemini-2.5-flash-native-audio-preview-09-2025"
    val allAvailableFlashIds: List<String>,
    val allAvailableChatIds: List<String> = listOf(
        MayaSettingsData.DEFAULT_GEMINI_REST_MODEL,
        MayaSettingsData.FALLBACK_PRO_REST_MODEL
    ),
    val allAvailableBidiModels: List<String> = listOf("models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}"),
    val httpCode: Int,
    val fromLiveDiscovery: Boolean,
    val errorMessage: String? = null
)

/**
 * Automatic Live Gemini Model Discovery & Resolver (`GeminiModelResolver`):
 * - Permanently eliminates HTTP 404/503 stalls by discovering all active models for the exact API key.
 * - Fetches `GET https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey` and ranks:
 *     1. Live Bidi Audio (`bidiGenerateContent`): prefers `models/gemini-2.5-flash-native-audio-preview-09-2025`
 *        then any other active `native-audio` / `flash` model supporting `bidiGenerateContent`.
 *     2. Fast Chat/REST (`generateContent`): prefers `models/gemini-2.5-flash`, newest active `flash`,
 *        and `models/gemini-2.5-pro` as automatic high-demand (503) fallback.
 *     3. Active TTS (`tts`) models for Google `Aoede` voice fallback.
 * - Caches exact resolved model names in `SharedPreferences` via `SecurePreferencesRepository`.
 */
class GeminiModelResolver(
    private val prefsRepo: SecurePreferencesRepository? = null,
    private val client: OkHttpClient = defaultHttpClient()
) {
    companion object {
        private const val TAG = "GeminiModelResolver"
        private const val MODELS_LIST_URL = "https://generativelanguage.googleapis.com/v1beta/models"

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        @Volatile
        private var cachedKeyFingerprint: String = ""

        @Volatile
        private var cachedResolution: ResolvedGeminiModels? = null

        fun fingerprintKey(apiKey: String): String {
            val clean = SecurePreferencesRepository.cleanKey(apiKey)
            return if (clean.length <= 10) clean else "${clean.take(6)}_${clean.takeLast(4)}_${clean.length}"
        }
    }

    suspend fun resolveBestModels(
        apiKey: String,
        forceRefresh: Boolean = false
    ): ResolvedGeminiModels = withContext(Dispatchers.IO) {
        resolveBestModelsBlocking(apiKey, forceRefresh)
    }

    fun resolveBestModelsBlocking(
        apiKey: String,
        forceRefresh: Boolean = false
    ): ResolvedGeminiModels {
        val cleanedKey = SecurePreferencesRepository.cleanKey(apiKey)
        if (cleanedKey.isEmpty()) {
            return fallbackSnapshot(httpCode = 0, error = "Gemini API key is empty.")
        }

        val fp = fingerprintKey(cleanedKey)
        if (!forceRefresh) {
            val mem = cachedResolution
            if (mem != null && mem.fromLiveDiscovery && cachedKeyFingerprint == fp) {
                return mem
            }
            val stored = prefsRepo?.readResolvedModelCache(fp)
            if (stored != null) {
                val chatId = stored.chatModelName.removePrefix("models/")
                val hydrated = ResolvedGeminiModels(
                    chatModelName = stored.chatModelName,
                    chatModelId = chatId,
                    ttsModelId = stored.ttsModelId,
                    liveBidiModelName = stored.liveBidiModelName,
                    allAvailableFlashIds = listOf(chatId),
                    allAvailableChatIds = listOf(chatId, MayaSettingsData.DEFAULT_GEMINI_REST_MODEL, MayaSettingsData.FALLBACK_PRO_REST_MODEL).distinct(),
                    allAvailableBidiModels = listOf(stored.liveBidiModelName, "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}").distinct(),
                    httpCode = 200,
                    fromLiveDiscovery = true
                )
                cachedKeyFingerprint = fp
                cachedResolution = hydrated
                return hydrated
            }
        }

        return runCatching {
            val req = Request.Builder()
                .url("$MODELS_LIST_URL?key=$cleanedKey")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val classified = GeminiApiGuardrails.classifyHttp(resp.code, raw)
                    Log.w(TAG, "Model discovery HTTP ${resp.code}: ${classified.rawDetail.ifBlank { classified.userMessage }}")
                    return@runCatching fallbackSnapshot(httpCode = resp.code, error = classified.userMessage)
                }

                val modelsArray = JSONObject(raw).optJSONArray("models")
                    ?: return@runCatching fallbackSnapshot(httpCode = resp.code, error = "Empty models list returned.")

                val generateContentModels = mutableListOf<String>()
                val ttsModels = mutableListOf<String>()
                val bidiAudioModels = mutableListOf<String>()

                for (i in 0 until modelsArray.length()) {
                    val item = modelsArray.optJSONObject(i) ?: continue
                    val exactName = item.optString("name").trim()
                    if (exactName.isEmpty()) continue
                    val id = exactName.removePrefix("models/")
                    val lower = id.lowercase(Locale.ROOT)
                    val methods = item.optJSONArray("supportedGenerationMethods")
                    var supportsGenerate = false
                    var supportsBidi = false
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            when (methods.optString(j)) {
                                "generateContent" -> supportsGenerate = true
                                "bidiGenerateContent" -> supportsBidi = true
                            }
                        }
                    }

                    if (supportsGenerate) {
                        if (lower.contains("tts")) {
                            ttsModels.add(id)
                        } else if (!lower.contains("embedding") &&
                            !lower.contains("imagen") &&
                            !lower.contains("veo") &&
                            !lower.contains("aqa") &&
                            !lower.contains("image-generation") &&
                            !lower.contains("native-audio") &&
                            !lower.contains("computer-use")
                        ) {
                            generateContentModels.add(id)
                        }
                    }

                    if (supportsBidi && lower.contains("gemini")) {
                        bidiAudioModels.add(exactName)
                    }
                }

                val flashModels = generateContentModels.filter { it.lowercase(Locale.ROOT).contains("flash") }
                val rankedChatIds = rankChatModels(flashModels, generateContentModels)
                val bestChatId = rankedChatIds.firstOrNull() ?: MayaSettingsData.DEFAULT_GEMINI_REST_MODEL
                val bestChatName = "models/$bestChatId"
                val bestTtsId = selectBestTtsModel(ttsModels)
                val rankedBidiModels = rankBidiModels(bidiAudioModels)
                val bestLiveBidiName = rankedBidiModels.firstOrNull() ?: "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}"

                val resolved = ResolvedGeminiModels(
                    chatModelName = bestChatName,
                    chatModelId = bestChatId,
                    ttsModelId = bestTtsId,
                    liveBidiModelName = bestLiveBidiName,
                    allAvailableFlashIds = flashModels,
                    allAvailableChatIds = rankedChatIds,
                    allAvailableBidiModels = rankedBidiModels,
                    httpCode = resp.code,
                    fromLiveDiscovery = true
                )

                cachedKeyFingerprint = fp
                cachedResolution = resolved
                prefsRepo?.saveResolvedModelCache(
                    keyFingerprint = fp,
                    chatModelName = bestChatName,
                    ttsModelId = bestTtsId,
                    liveBidiModelName = bestLiveBidiName
                )
                Log.i(TAG, "Live resolved models -> chat=$bestChatName, tts=$bestTtsId, bidi=$rankedBidiModels")
                resolved
            }
        }.getOrElse { err ->
            val classified = GeminiApiGuardrails.classifyThrowable(err)
            Log.w(TAG, "Live model discovery exception: ${classified.rawDetail.ifBlank { classified.userMessage }}")
            fallbackSnapshot(httpCode = classified.httpCode, error = classified.userMessage)
        }
    }

    private fun rankChatModels(
        flashModels: List<String>,
        allGenerateModels: List<String>
    ): List<String> {
        val ranked = LinkedHashSet<String>()
        // 1. Prefer exact gemini-2.5-flash first
        flashModels.firstOrNull { it.equals(MayaSettingsData.DEFAULT_GEMINI_REST_MODEL, ignoreCase = true) }
            ?.let { ranked.add(it) }

        // 2. Other active flash models ranked newest & most stable first
        flashModels.sortedWith(
            compareByDescending<String> { extractMajorMinorScore(it) }
                .thenByDescending { !it.contains("lite", ignoreCase = true) }
                .thenByDescending { !it.contains("exp", ignoreCase = true) && !it.contains("preview", ignoreCase = true) }
                .thenBy { it.length }
        ).forEach { ranked.add(it) }

        // 3. Add gemini-2.5-pro & other active pro models for automatic 503 high-demand fallback
        allGenerateModels.firstOrNull { it.equals(MayaSettingsData.FALLBACK_PRO_REST_MODEL, ignoreCase = true) }
            ?.let { ranked.add(it) }
        allGenerateModels.filter { it.lowercase(Locale.ROOT).startsWith("gemini") }
            .sortedByDescending { extractMajorMinorScore(it) }
            .forEach { ranked.add(it) }

        if (ranked.isEmpty()) {
            ranked.add(MayaSettingsData.DEFAULT_GEMINI_REST_MODEL)
            ranked.add(MayaSettingsData.FALLBACK_PRO_REST_MODEL)
        }
        return ranked.toList()
    }

    private fun selectBestTtsModel(ttsModels: List<String>): String {
        if (ttsModels.isEmpty()) return MayaSettingsData.AOEDE_TTS_MODEL
        return ttsModels.firstOrNull { it.equals(MayaSettingsData.AOEDE_TTS_MODEL, ignoreCase = true) }
            ?: ttsModels.firstOrNull { it.contains("flash", ignoreCase = true) && it.contains("tts", ignoreCase = true) }
            ?: ttsModels.first()
    }

    private fun rankBidiModels(bidiModels: List<String>): List<String> {
        val preferredPrimary = "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}"
        val preferredFallback = "models/${MayaSettingsData.AOEDE_LIVE_FALLBACK_MODEL}"
        val ranked = LinkedHashSet<String>()
        // 1. Exact preferred native audio preview model first
        bidiModels.firstOrNull { it.equals(preferredPrimary, ignoreCase = true) }?.let { ranked.add(it) }
        // 2. Any other active native-audio bidi model (newest first)
        bidiModels.filter { it.contains("native-audio", ignoreCase = true) }
            .sortedByDescending { extractMajorMinorScore(it) }
            .forEach { ranked.add(it) }
        // 3. Explicit fallback models/gemini-2.0-flash-exp
        bidiModels.firstOrNull { it.equals(preferredFallback, ignoreCase = true) }?.let { ranked.add(it) }
        // 4. Any other active flash bidi model
        bidiModels.filter { it.contains("flash", ignoreCase = true) }
            .sortedByDescending { extractMajorMinorScore(it) }
            .forEach { ranked.add(it) }
        // 5. Remaining bidi models
        bidiModels.forEach { ranked.add(it) }
        // Always include primary & fallback explicitly so Live WS never runs out of candidates
        ranked.add(preferredPrimary)
        ranked.add(preferredFallback)
        return ranked.toList()
    }

    private fun extractMajorMinorScore(modelId: String): Int {
        val m = Regex("""gemini-(\d+)(?:\.(\d+))?""", RegexOption.IGNORE_CASE).find(modelId)
            ?: return 0
        val major = m.groupValues[1].toIntOrNull() ?: 0
        val minor = m.groupValues[2].toIntOrNull() ?: 0
        return major * 100 + minor
    }

    private fun fallbackSnapshot(httpCode: Int, error: String?): ResolvedGeminiModels =
        ResolvedGeminiModels(
            chatModelName = "models/${MayaSettingsData.DEFAULT_GEMINI_REST_MODEL}",
            chatModelId = MayaSettingsData.DEFAULT_GEMINI_REST_MODEL,
            ttsModelId = MayaSettingsData.AOEDE_TTS_MODEL,
            liveBidiModelName = "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}",
            allAvailableFlashIds = listOf(MayaSettingsData.DEFAULT_GEMINI_REST_MODEL),
            allAvailableChatIds = listOf(
                MayaSettingsData.DEFAULT_GEMINI_REST_MODEL,
                MayaSettingsData.FALLBACK_PRO_REST_MODEL
            ),
            allAvailableBidiModels = listOf("models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}"),
            httpCode = httpCode,
            fromLiveDiscovery = false,
            errorMessage = error
        )
}
