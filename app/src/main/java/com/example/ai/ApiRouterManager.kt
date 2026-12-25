package com.example.ai

import android.util.Log
import com.example.data.MayaSettingsData
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

enum class AiProviderKind(
    val displayName: String,
    val supportsLiveNativeAudio: Boolean
) {
    GOOGLE_GEMINI("Google Gemini", supportsLiveNativeAudio = true),
    GROQ("Groq", supportsLiveNativeAudio = false),
    OPENROUTER("OpenRouter", supportsLiveNativeAudio = false),
    HUGGING_FACE("Hugging Face", supportsLiveNativeAudio = false)
}

enum class AiTaskProfile {
    CHAT_OR_VOICE_TEXT,
    CODING_REASONING_STRUCTURED
}

data class RouterRequest(
    val prompt: String,
    val systemInstruction: String = "",
    val taskProfile: AiTaskProfile = AiTaskProfile.CHAT_OR_VOICE_TEXT,
    val expectJson: Boolean = false,
    val requiredJsonKeys: List<String> = emptyList(),
    val maxTokens: Int = 1024,
    val temperature: Double = 0.65
)

data class RouterResponse(
    val text: String,
    val provider: AiProviderKind,
    val keySlotIndex: Int,
    val modelId: String,
    val usedFallbackProvider: Boolean,
    val fallbackNote: String? = null,
    val parsedJson: JSONObject? = null
)

data class ProviderSlotStatus(
    val provider: AiProviderKind,
    val configuredKeyCount: Int,
    val supportsLiveNativeAudio: Boolean
)

data class ApiRouterDiagnostics(
    val activeProvider: String,
    val activeModel: String,
    val lastFailedProvider: String,
    val lastFailedHttpOrErrorCode: String,
    val lastDiagnosticLine: String
)

/**
 * Internal Smart Multi-Provider API Router (`ApiRouterManager`).
 *
 * Security invariants:
 * - Loads keys strictly from internal `BuildConfig` reflection + `EncryptedSharedPreferences`.
 * - NEVER hardcodes literal keys, NEVER logs key material, NEVER exposes keys in UI.
 *
 * Routing priority:
 * - Normal chat / text fallback for voice: Google Gemini (1..5) -> Groq (1..2).
 *   (Native Live bidirectional audio remains exclusively on compatible Google Gemini Live services.)
 * - Coding, reasoning & structured tasks: OpenRouter (1..2) -> Google Gemini (1..5) -> Groq (1..2) -> Hugging Face (1).
 */
class ApiRouterManager(
    private val prefsRepo: SecurePreferencesRepository,
    private val client: OkHttpClient = defaultClient(),
    var healthTracker: ApiHealthTracker? = null,
    var isOfflineModeEnabled: () -> Boolean = { false }
) {
    companion object {
        private const val TAG = "ApiRouterManager"
        private const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val GROQ_CHAT_URL = "https://api.groq.com/openai/v1/chat/completions"
        private const val OPENROUTER_CHAT_URL = "https://openrouter.ai/api/v1/chat/completions"
        private const val HF_CHAT_URL = "https://router.huggingface.co/v1/chat/completions"

        private const val DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile"
        private const val DEFAULT_HF_MODEL = "meta-llama/Llama-3.1-8B-Instruct"

        private const val RATE_LIMIT_COOLDOWN_MS = 45_000L
        private const val TRANSIENT_COOLDOWN_MS = 10_000L
        private const val MAX_BACKOFF_RETRIES_PER_SLOT = 2

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(28, TimeUnit.SECONDS)
            .writeTimeout(18, TimeUnit.SECONDS)
            .build()

        /**
         * Attempts to repair common malformed JSON outputs (code fences, trailing commas, leading prose).
         */
        fun repairJsonText(raw: String): String {
            var cleaned = raw.trim()
            if (cleaned.startsWith("```")) {
                cleaned = cleaned
                    .removePrefix("```json")
                    .removePrefix("```JSON")
                    .removePrefix("```")
                    .trim()
                if (cleaned.endsWith("```")) {
                    cleaned = cleaned.removeSuffix("```").trim()
                }
            }
            val firstBrace = cleaned.indexOf('{')
            val lastBrace = cleaned.lastIndexOf('}')
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                cleaned = cleaned.substring(firstBrace, lastBrace + 1)
            }
            // Strip trailing commas before closing object/array braces
            cleaned = cleaned.replace(Regex(",\\s*([}\\]])"), "$1")
            return cleaned.trim()
        }

        fun repairAndParseJson(raw: String): JSONObject? {
            runCatching { return JSONObject(raw.trim()) }
            val repaired = repairJsonText(raw)
            return runCatching { JSONObject(repaired) }.getOrNull()
        }

        /**
         * Validates that a tool-call JSON object contains a non-blank name in the allowlist and an object args payload.
         */
        fun validateToolCall(
            toolJson: JSONObject,
            allowedTools: Set<String>
        ): Result<Pair<String, JSONObject>> {
            val name = toolJson.optString("name", "").trim()
            if (name.isEmpty()) {
                return Result.failure(IllegalArgumentException("Tool call missing 'name'."))
            }
            if (allowedTools.isNotEmpty() && name !in allowedTools) {
                return Result.failure(IllegalArgumentException("Tool '$name' is not in the permitted allowlist."))
            }
            val args = toolJson.optJSONObject("args") ?: toolJson.optJSONObject("arguments") ?: JSONObject()
            return Result.success(name to args)
        }
    }

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val slotCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val recentDiagnostics = CopyOnWriteArrayList<String>()

    @Volatile
    private var lastActiveProviderName: String = "None"

    @Volatile
    private var lastActiveModelId: String = "None"

    @Volatile
    private var lastFailedProviderLabel: String = "None"

    @Volatile
    private var lastFailedErrorCode: String = "None"

    fun getPrimaryGeminiKey(): String =
        prefsRepo.getGeminiKeyPool().firstOrNull().orEmpty()

    fun getGeminiKeyPool(): List<String> = prefsRepo.getGeminiKeyPool()

    fun recordExternalActiveProvider(providerLabel: String, modelId: String) {
        lastActiveProviderName = providerLabel
        lastActiveModelId = modelId
    }

    fun recordExternalFailure(providerLabel: String, codeOrReason: String) {
        lastFailedProviderLabel = redactPotentialSecrets(providerLabel)
        lastFailedErrorCode = redactPotentialSecrets(codeOrReason)
        recordDiagnostic("External $lastFailedProviderLabel failure: $lastFailedErrorCode")
    }

    fun getRouterDiagnostics(): ApiRouterDiagnostics = ApiRouterDiagnostics(
        activeProvider = lastActiveProviderName,
        activeModel = lastActiveModelId,
        lastFailedProvider = lastFailedProviderLabel,
        lastFailedHttpOrErrorCode = lastFailedErrorCode,
        lastDiagnosticLine = getLastDiagnosticSummary()
    )

    fun getProviderSummary(): List<ProviderSlotStatus> = listOf(
        ProviderSlotStatus(
            provider = AiProviderKind.GOOGLE_GEMINI,
            configuredKeyCount = prefsRepo.getGeminiKeyPool().size,
            supportsLiveNativeAudio = true
        ),
        ProviderSlotStatus(
            provider = AiProviderKind.GROQ,
            configuredKeyCount = prefsRepo.getGroqKeyPool().size,
            supportsLiveNativeAudio = false
        ),
        ProviderSlotStatus(
            provider = AiProviderKind.OPENROUTER,
            configuredKeyCount = prefsRepo.getOpenRouterKeyPool().size,
            supportsLiveNativeAudio = false
        ),
        ProviderSlotStatus(
            provider = AiProviderKind.HUGGING_FACE,
            configuredKeyCount = prefsRepo.getHuggingFaceKeyPool().size,
            supportsLiveNativeAudio = false
        )
    )

    fun hasAnyConfiguredProvider(): Boolean =
        getProviderSummary().any { it.configuredKeyCount > 0 }

    fun getDiagnosticHistory(): List<String> = recentDiagnostics.toList()

    fun getLastDiagnosticSummary(): String =
        recentDiagnostics.lastOrNull() ?: "No recent provider errors."

    private fun recordDiagnostic(entry: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$ts] ${redactPotentialSecrets(entry)}"
        recentDiagnostics.add(line)
        while (recentDiagnostics.size > 12) {
            recentDiagnostics.removeAt(0)
        }
        Log.w(TAG, line)
    }

    private fun redactPotentialSecrets(raw: String): String = raw
        .replace(Regex("key=[A-Za-z0-9_\\-.]+"), "key=[REDACTED]")
        .replace(Regex("Bearer\\s+[A-Za-z0-9_\\-.]+"), "Bearer [REDACTED]")
        .replace(Regex("AIza[0-9A-Za-z_\\-]{10,}"), "[REDACTED]")
        .replace(Regex("(sk-|gsk_|hf_|ghp_)[0-9A-Za-z_\\-]{8,}"), "[REDACTED]")
        .take(240)

    suspend fun route(request: RouterRequest): Result<RouterResponse> = withContext(Dispatchers.IO) {
        if (isOfflineModeEnabled()) {
            return@withContext Result.failure(
                IllegalStateException("Maya is in OFFLINE mode — switch to ONLINE mode to call cloud AI providers.")
            )
        }
        val providerOrder = when (request.taskProfile) {
            AiTaskProfile.CHAT_OR_VOICE_TEXT -> listOf(
                AiProviderKind.GOOGLE_GEMINI,
                AiProviderKind.GROQ,
                AiProviderKind.OPENROUTER,
                AiProviderKind.HUGGING_FACE
            )
            AiTaskProfile.CODING_REASONING_STRUCTURED -> listOf(
                AiProviderKind.OPENROUTER,
                AiProviderKind.GOOGLE_GEMINI,
                AiProviderKind.GROQ,
                AiProviderKind.HUGGING_FACE
            )
        }

        val primaryProvider = providerOrder.first()
        var lastError: Throwable? = null
        val now = System.currentTimeMillis()
        var attemptedAnySlot = false
        val failureNotes = mutableListOf<String>()
        val cooldownCandidates = mutableListOf<Triple<AiProviderKind, Int, String>>()

        for (provider in providerOrder) {
            val keys = keyPoolFor(provider)
            if (keys.isEmpty()) {
                failureNotes.add("${provider.displayName}:no-key")
                continue
            }

            for ((index, apiKey) in keys.withIndex()) {
                val slotId = "${provider.name}_$index"
                val cooldownUntil = slotCooldownUntilMs[slotId] ?: 0L
                if (cooldownUntil > now) {
                    cooldownCandidates.add(Triple(provider, index, apiKey))
                    continue
                }
                attemptedAnySlot = true

                val startedMs = System.currentTimeMillis()
                val attempt = executeWithRetry(provider, apiKey, index, request)
                val latencyMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                if (attempt.isSuccess) {
                    val response = attempt.getOrThrow()
                    val estBytes = (request.prompt.length + request.systemInstruction.length + response.text.length).toLong()
                    healthTracker?.recordRequest(provider, response.modelId, success = true, latencyMs = latencyMs, estimatedBytes = estBytes)
                    val isFallback = provider != primaryProvider
                    val fallbackNote = if (isFallback && !provider.supportsLiveNativeAudio) {
                        "Switched to ${provider.displayName} text fallback (Live voice stays on Google Gemini)."
                    } else if (isFallback) {
                        "Routed via ${provider.displayName} fallback."
                    } else null

                    lastActiveProviderName = "${provider.displayName} (slot ${index + 1})"
                    lastActiveModelId = response.modelId

                    return@withContext Result.success(
                        response.copy(
                            usedFallbackProvider = isFallback,
                            fallbackNote = fallbackNote
                        )
                    )
                }

                val err = attempt.exceptionOrNull()
                lastError = err
                val errCodeLabel = if (err is RouterHttpException) "HTTP_${err.httpCode}" else (err?.javaClass?.simpleName ?: "UnknownError")
                healthTracker?.recordRequest(
                    provider = provider,
                    modelId = "",
                    success = false,
                    latencyMs = latencyMs,
                    estimatedBytes = (request.prompt.length + request.systemInstruction.length).toLong(),
                    errorCode = errCodeLabel,
                    wasRateLimited = (err is RouterHttpException && err.httpCode == 429)
                )
                if (err is RouterHttpException) {
                    when (err.httpCode) {
                        429 -> slotCooldownUntilMs[slotId] = System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS
                        500, 502, 503, 504 -> slotCooldownUntilMs[slotId] = System.currentTimeMillis() + TRANSIENT_COOLDOWN_MS
                        401, 403 -> slotCooldownUntilMs[slotId] = System.currentTimeMillis() + (10 * 60_000L)
                    }
                    lastFailedProviderLabel = "${provider.displayName}#${index + 1}"
                    lastFailedErrorCode = "HTTP_${err.httpCode}"
                    val note = "$lastFailedProviderLabel:$lastFailedErrorCode"
                    failureNotes.add(note)
                    recordDiagnostic("Slot $note failed; trying next fallback.")
                } else {
                    val reason = err?.javaClass?.simpleName ?: "UnknownError"
                    lastFailedProviderLabel = "${provider.displayName}#${index + 1}"
                    lastFailedErrorCode = reason
                    val note = "$lastFailedProviderLabel:$reason"
                    failureNotes.add(note)
                    recordDiagnostic("Slot $note failed (${err?.message.orEmpty().take(80)}); trying next fallback.")
                }
            }
        }

        // If every configured slot was cooling down, still try the slot with the earliest expiry once
        if (!attemptedAnySlot && cooldownCandidates.isNotEmpty()) {
            val (provider, index, apiKey) = cooldownCandidates.minBy { (p, i, _) ->
                slotCooldownUntilMs["${p.name}_$i"] ?: 0L
            }
            attemptedAnySlot = true
            val attempt = executeWithRetry(provider, apiKey, index, request)
            if (attempt.isSuccess) {
                val response = attempt.getOrThrow()
                lastActiveProviderName = "${provider.displayName} (slot ${index + 1})"
                lastActiveModelId = response.modelId
                return@withContext Result.success(
                    response.copy(usedFallbackProvider = provider != primaryProvider)
                )
            }
            val err = attempt.exceptionOrNull()
            lastError = err
            val codeTag = if (err is RouterHttpException) "HTTP_${err.httpCode}" else (err?.javaClass?.simpleName ?: "ERR")
            lastFailedProviderLabel = "${provider.displayName}#${index + 1}"
            lastFailedErrorCode = codeTag
            failureNotes.add("$lastFailedProviderLabel:$codeTag")
            recordDiagnostic("Cooldown-override $lastFailedProviderLabel failed ($codeTag).")
        }

        val summary = failureNotes.joinToString(", ").ifBlank { "no provider keys loaded" }
        if (!attemptedAnySlot) {
            recordDiagnostic("All provider pools empty ($summary).")
            return@withContext Result.failure(
                IllegalStateException("All provider pools unavailable ($summary).")
            )
        }
        recordDiagnostic("All attempted AI slots failed ($summary).")
        Result.failure(
            lastError ?: IllegalStateException("All AI provider attempts failed ($summary).")
        )
    }

    private suspend fun executeWithRetry(
        provider: AiProviderKind,
        apiKey: String,
        slotIndex: Int,
        request: RouterRequest
    ): Result<RouterResponse> {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt <= MAX_BACKOFF_RETRIES_PER_SLOT) {
            val result = runCatching {
                val (text, modelId) = when (provider) {
                    AiProviderKind.GOOGLE_GEMINI -> callGemini(apiKey, request)
                    AiProviderKind.GROQ -> callOpenAiCompatible(
                        url = GROQ_CHAT_URL,
                        apiKey = apiKey,
                        modelId = healthTracker?.getModelOverride(AiProviderKind.GROQ) ?: DEFAULT_GROQ_MODEL,
                        request = request,
                        extraHeaders = emptyMap()
                    )
                    AiProviderKind.OPENROUTER -> callOpenAiCompatible(
                        url = OPENROUTER_CHAT_URL,
                        apiKey = apiKey,
                        modelId = healthTracker?.getModelOverride(AiProviderKind.OPENROUTER)
                            ?: prefsRepo.readSync().openRouterModelId.ifBlank { MayaSettingsData.DEFAULT_OPENROUTER_MODEL },
                        request = request,
                        extraHeaders = mapOf("X-Title" to "Maya AI Android")
                    )
                    AiProviderKind.HUGGING_FACE -> callOpenAiCompatible(
                        url = HF_CHAT_URL,
                        apiKey = apiKey,
                        modelId = healthTracker?.getModelOverride(AiProviderKind.HUGGING_FACE) ?: DEFAULT_HF_MODEL,
                        request = request,
                        extraHeaders = emptyMap()
                    )
                }

                val parsedJson = if (request.expectJson) {
                    val obj = repairAndParseJson(text)
                        ?: throw IllegalStateException("Malformed JSON from ${provider.displayName}")
                    val missing = request.requiredJsonKeys.filter { !obj.has(it) }
                    if (missing.isNotEmpty()) {
                        throw IllegalStateException("JSON missing required keys: ${missing.joinToString()}")
                    }
                    obj
                } else null

                RouterResponse(
                    text = NaturalLanguageHumanizer.cleanText(text),
                    provider = provider,
                    keySlotIndex = slotIndex,
                    modelId = modelId,
                    usedFallbackProvider = false,
                    parsedJson = parsedJson
                )
            }

            if (result.isSuccess) return result

            val err = result.exceptionOrNull()
            lastError = err
            val shouldBackoffRetry = when (err) {
                is RouterHttpException -> err.httpCode in setOf(429, 500, 502, 503, 504)
                is SocketTimeoutException, is IOException -> true
                else -> false
            }

            if (!shouldBackoffRetry || attempt >= MAX_BACKOFF_RETRIES_PER_SLOT) {
                return result
            }
            val backoffMs = (450L * (1 shl attempt)).coerceAtMost(2_000L)
            delay(backoffMs)
            attempt++
        }
        return Result.failure(lastError ?: IllegalStateException("Provider retry exhausted."))
    }

    private fun keyPoolFor(provider: AiProviderKind): List<String> = when (provider) {
        AiProviderKind.GOOGLE_GEMINI -> prefsRepo.getGeminiKeyPool()
        AiProviderKind.GROQ -> prefsRepo.getGroqKeyPool()
        AiProviderKind.OPENROUTER -> prefsRepo.getOpenRouterKeyPool()
        AiProviderKind.HUGGING_FACE -> prefsRepo.getHuggingFaceKeyPool()
    }

    private fun callGemini(apiKey: String, request: RouterRequest): Pair<String, String> {
        val modelId = healthTracker?.getModelOverride(AiProviderKind.GOOGLE_GEMINI)
            ?: prefsRepo.readSync().geminiModelId.ifBlank { MayaSettingsData.DEFAULT_GEMINI_REST_MODEL }
        val payload = JSONObject().apply {
            if (request.systemInstruction.isNotBlank()) {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", request.systemInstruction)))
                })
            }
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", request.prompt)))
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", request.temperature)
                put("maxOutputTokens", request.maxTokens)
                if (request.expectJson) {
                    put("responseMimeType", "application/json")
                }
            })
        }
        val req = Request.Builder()
            .url("$GEMINI_BASE/$modelId:generateContent?key=$apiKey")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RouterHttpException(resp.code, "Gemini HTTP ${resp.code}")
            }
            val parts = JSONObject(raw)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            val text = buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
                    }
                }
            }.trim()
            if (text.isEmpty()) throw IllegalStateException("Gemini returned an empty response.")
            return text to modelId
        }
    }

    private fun callOpenAiCompatible(
        url: String,
        apiKey: String,
        modelId: String,
        request: RouterRequest,
        extraHeaders: Map<String, String>
    ): Pair<String, String> {
        val messages = JSONArray().apply {
            if (request.systemInstruction.isNotBlank()) {
                put(JSONObject().put("role", "system").put("content", request.systemInstruction))
            }
            put(JSONObject().put("role", "user").put("content", request.prompt))
        }
        val payload = JSONObject().apply {
            put("model", modelId)
            put("messages", messages)
            put("temperature", request.temperature)
            put("max_tokens", request.maxTokens)
            if (request.expectJson) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }

        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RouterHttpException(resp.code, "HTTP ${resp.code}")
            }
            val text = JSONObject(raw)
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                .orEmpty()
                .trim()
            if (text.isEmpty()) throw IllegalStateException("Provider returned an empty response.")
            return text to modelId
        }
    }
}

class RouterHttpException(val httpCode: Int, message: String) : IllegalStateException(message)
