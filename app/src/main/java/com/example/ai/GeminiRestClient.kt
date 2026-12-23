package com.example.ai

import android.util.Base64
import android.util.Log
import com.example.data.MayaSettingsData
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class GeminiKeyTestResult(
    val isSuccess: Boolean,
    val httpCode: Int,
    val activeModel: String,
    val message: String
)

/**
 * Live Auto-Resolving Google Gemini `v1beta` REST Client (`GeminiRestClient`):
 * - Uses `GeminiModelResolver` to query `GET https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey`
 *   and cache the exact active `generateContent` model returned by that API key (preferring `models/gemini-2.5-flash`
 *   or the newest active `flash` model).
 * - Zero hardcoded deprecated fallback model names — if any request ever hits HTTP 404, triggers an immediate
 *   live model re-discovery and retries transparently!
 * - Supports text, Google Search grounding, single-image Vision, and multi-image (up to 15 photos) Study Teacher!
 */
class GeminiRestClient(
    private val prefsRepo: SecurePreferencesRepository? = null,
    private val onModelAutoResolved: ((String) -> Unit)? = null
) {
    companion object {
        private const val TAG = "GeminiRestClient"
        private const val BASE_V1BETA = "https://generativelanguage.googleapis.com/v1beta/models"

        @Volatile
        var lastAutoResolvedModel: String = MayaSettingsData.DEFAULT_GEMINI_REST_MODEL
            private set
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    val modelResolver = GeminiModelResolver(prefsRepo = prefsRepo, client = client)

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    /**
     * Proactively queries `GET /v1beta/models?key=$apiKey` and caches the best active model
     * (called right when the user saves a Gemini key or taps Test).
     */
    suspend fun discoverAndCacheModels(apiKey: String, forceRefresh: Boolean = true): ResolvedGeminiModels {
        val resolved = modelResolver.resolveBestModels(apiKey, forceRefresh = forceRefresh)
        if (resolved.fromLiveDiscovery) {
            rememberResolvedModel(resolved.chatModelId)
        }
        return resolved
    }

    /**
     * Live **"Test Key & Aoede Voice"** probe:
     * 1. Calls `GET /v1beta/models?key=$apiKey` via `GeminiModelResolver` to fetch the exact active model for this key.
     * 2. Verifies `200 OK` on `v1beta/models/<resolved>:generateContent` and returns the exact resolved model name!
     */
    suspend fun testApiKey(
        apiKey: String,
        preferredModel: String = ""
    ): GeminiKeyTestResult = withContext(Dispatchers.IO) {
        val cleaned = SecurePreferencesRepository.cleanKey(apiKey)
        if (cleaned.isEmpty()) {
            return@withContext GeminiKeyTestResult(
                isSuccess = false,
                httpCode = 0,
                activeModel = "",
                message = "No Gemini API key entered — paste your Google AI Studio key (AIza...)"
            )
        }

        // Always perform live model discovery on Test so exact active model for THIS key is verified!
        val discovered = modelResolver.resolveBestModelsBlocking(cleaned, forceRefresh = true)
        if (!discovered.fromLiveDiscovery &&
            (discovered.httpCode == 400 || discovered.httpCode == 401 || discovered.httpCode == 403 || discovered.httpCode == 429)
        ) {
            return@withContext GeminiKeyTestResult(
                isSuccess = false,
                httpCode = discovered.httpCode,
                activeModel = "",
                message = discovered.errorMessage ?: "Invalid or rate-limited Gemini API key."
            )
        }

        val payload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", "Reply with OK") })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("maxOutputTokens", 12)
            })
        }

        val candidates = LinkedHashSet<String>().apply {
            add(discovered.chatModelId)
            discovered.allAvailableFlashIds.take(2).forEach { add(it) }
            val userNorm = SecurePreferencesRepository.normalizeModelId(preferredModel)
            if (preferredModel.isNotBlank() && userNorm.isNotBlank()) add(userNorm)
        }

        var lastCode = discovered.httpCode
        var lastError = discovered.errorMessage ?: "Network error reaching Gemini — please check your internet connection."
        var transientRetriesUsed = 0

        for (model in candidates) {
            try {
                val url = "$BASE_V1BETA/$model:generateContent?key=$cleaned"
                val req = Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    lastCode = resp.code
                    if (resp.isSuccessful) {
                        rememberResolvedModel(model)
                        return@withContext GeminiKeyTestResult(
                            isSuccess = true,
                            httpCode = resp.code,
                            activeModel = model,
                            message = "API Connected (200 OK) • models/$model"
                        )
                    }
                    val apiError = GeminiApiGuardrails.classifyHttp(resp.code, raw)
                    lastError = apiError.userMessage
                    // Guardrail: 0 automatic retries for 401/403 auth or 429 quota errors
                    if (apiError.isFatalAuthOrQuota) {
                        return@withContext GeminiKeyTestResult(
                            isSuccess = false,
                            httpCode = resp.code,
                            activeModel = model,
                            message = apiError.userMessage
                        )
                    }
                    if (apiError.isRetryableTransient) {
                        if (transientRetriesUsed >= GeminiApiGuardrails.MAX_TRANSIENT_RETRIES) {
                            return@withContext GeminiKeyTestResult(
                                isSuccess = false,
                                httpCode = resp.code,
                                activeModel = model,
                                message = apiError.userMessage
                            )
                        }
                        transientRetriesUsed++
                        runCatching { Thread.sleep(GeminiApiGuardrails.TRANSIENT_RETRY_BACKOFF_MS) }
                    }
                }
            } catch (e: Exception) {
                val apiError = GeminiApiGuardrails.classifyThrowable(e)
                lastCode = apiError.httpCode
                lastError = apiError.userMessage
                if (!apiError.isRetryableTransient || transientRetriesUsed >= GeminiApiGuardrails.MAX_TRANSIENT_RETRIES) {
                    return@withContext GeminiKeyTestResult(
                        isSuccess = false,
                        httpCode = lastCode,
                        activeModel = model,
                        message = lastError
                    )
                }
                transientRetriesUsed++
                runCatching { Thread.sleep(GeminiApiGuardrails.TRANSIENT_RETRY_BACKOFF_MS) }
            }
        }

        GeminiKeyTestResult(
            isSuccess = false,
            httpCode = lastCode,
            activeModel = discovered.chatModelId,
            message = lastError
        )
    }

    suspend fun generateText(
        apiKey: String,
        prompt: String,
        systemInstruction: String = "",
        enableGoogleSearchGrounding: Boolean = false,
        expectJson: Boolean = false,
        preferredModel: String = lastAutoResolvedModel
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleaned = SecurePreferencesRepository.cleanKey(apiKey)
        if (cleaned.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key missing in Settings."))
        }
        runCatching {
            val body = JSONObject().apply {
                if (systemInstruction.isNotBlank()) {
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", systemInstruction) })
                        })
                    })
                }
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", prompt) })
                        })
                    })
                })
                if (enableGoogleSearchGrounding) {
                    put("tools", JSONArray().apply {
                        put(JSONObject().apply { put("google_search", JSONObject()) })
                    })
                }
                if (expectJson && !enableGoogleSearchGrounding) {
                    put("generationConfig", JSONObject().apply {
                        put("responseMimeType", "application/json")
                    })
                }
            }
            executeGenerateContentWithAutoResolve(cleaned, body, preferredModel)
        }
    }

    /**
     * Executes an arbitrary `generateContent` JSON payload (used by multi-turn conversation client)
     * with live `GeminiModelResolver` lookup and HTTP 404 self-healing.
     */
    suspend fun executeRawGenerateContent(
        apiKey: String,
        payload: JSONObject,
        preferredModel: String = lastAutoResolvedModel
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleaned = SecurePreferencesRepository.cleanKey(apiKey)
        if (cleaned.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key missing in Settings."))
        }
        runCatching {
            executeGenerateContentWithAutoResolve(cleaned, payload, preferredModel)
        }
    }

    suspend fun analyzeImageMultimodal(
        apiKey: String,
        jpegBytes: ByteArray,
        prompt: String,
        systemInstruction: String = "",
        preferredModel: String = lastAutoResolvedModel
    ): Result<String> = analyzeMultipleImagesMultimodal(
        apiKey = apiKey,
        jpegImages = listOf(jpegBytes),
        prompt = prompt,
        systemInstruction = systemInstruction,
        expectJson = false,
        preferredModel = preferredModel
    )

    /**
     * Multi-Image Multimodal Vision endpoint (powers the 15-Photo Interactive Study Teacher!).
     * Sends 1 to 15 compressed JPEG pages together in one Gemini Vision turn.
     */
    suspend fun analyzeMultipleImagesMultimodal(
        apiKey: String,
        jpegImages: List<ByteArray>,
        prompt: String,
        systemInstruction: String = "",
        expectJson: Boolean = false,
        preferredModel: String = lastAutoResolvedModel
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleaned = SecurePreferencesRepository.cleanKey(apiKey)
        if (cleaned.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key missing in Settings."))
        }
        if (jpegImages.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("At least 1 study photo is required."))
        }
        runCatching {
            val partsArray = JSONArray()
            jpegImages.take(15).forEach { bytes ->
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                partsArray.put(JSONObject().apply {
                    put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", b64)
                    })
                })
            }
            partsArray.put(JSONObject().apply { put("text", prompt) })

            val body = JSONObject().apply {
                if (systemInstruction.isNotBlank()) {
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", systemInstruction) })
                        })
                    })
                }
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", partsArray)
                    })
                })
                if (expectJson) {
                    put("generationConfig", JSONObject().apply {
                        put("responseMimeType", "application/json")
                    })
                }
            }
            executeGenerateContentWithAutoResolve(cleaned, body, preferredModel)
        }
    }

    /**
     * Silent Zero-Beep Audio Turn REST Fallback (`audio/wav` -> `gemini-2.5-flash` / `gemini-2.5-pro`):
     * Used ONLY if Live WebSocket hits 503/high demand so Ansh's silently captured AudioRecord speech
     * still gets an instant reply without ever triggering Android's beeping SpeechRecognizer.
     */
    suspend fun generateReplyFromAudioWav(
        apiKey: String,
        wavBytes: ByteArray,
        systemInstruction: String,
        preferredModel: String = lastAutoResolvedModel
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleaned = SecurePreferencesRepository.cleanKey(apiKey)
        if (cleaned.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key missing."))
        }
        runCatching {
            val b64Audio = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
            val body = JSONObject().apply {
                if (systemInstruction.isNotBlank()) {
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", systemInstruction) })
                        })
                    })
                }
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply {
                                put("inline_data", JSONObject().apply {
                                    put("mime_type", "audio/wav")
                                    put("data", b64Audio)
                                })
                            })
                            put(JSONObject().apply {
                                put("text", "Listen to Ansh's voice message and reply naturally right now.")
                            })
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.9)
                    put("maxOutputTokens", 180)
                })
            }
            executeGenerateContentWithAutoResolve(cleaned, body, preferredModel)
        }
    }

    private fun executeGenerateContentWithAutoResolve(
        apiKey: String,
        payload: JSONObject,
        preferredModel: String
    ): String {
        val initialResolved = modelResolver.resolveBestModelsBlocking(apiKey, forceRefresh = false)
        if (!initialResolved.fromLiveDiscovery &&
            (initialResolved.httpCode == 401 || initialResolved.httpCode == 403 || initialResolved.httpCode == 429)
        ) {
            val type = if (initialResolved.httpCode == 429) GeminiApiErrorType.QUOTA_LIMIT else GeminiApiErrorType.AUTH_INVALID
            throw GeminiApiException(
                errorType = type,
                httpCode = initialResolved.httpCode,
                userMessage = initialResolved.errorMessage
                    ?: if (type == GeminiApiErrorType.QUOTA_LIMIT) {
                        "Gemini quota limit hit — please update the API key when ready."
                    } else {
                        "Invalid or unauthorized Gemini API key — please check Settings."
                    }
            )
        }

        val tried = LinkedHashSet<String>()
        val queue = ArrayDeque<String>().apply {
            add(initialResolved.chatModelId)
            val normPreferred = SecurePreferencesRepository.normalizeModelId(preferredModel)
            if (normPreferred.isNotBlank() && normPreferred != initialResolved.chatModelId) {
                add(normPreferred)
            }
            if (MayaSettingsData.DEFAULT_GEMINI_REST_MODEL !in this) {
                add(MayaSettingsData.DEFAULT_GEMINI_REST_MODEL)
            }
            initialResolved.allAvailableChatIds.take(2).forEach { if (it !in this) add(it) }
            if (MayaSettingsData.FALLBACK_PRO_REST_MODEL !in this) {
                add(MayaSettingsData.FALLBACK_PRO_REST_MODEL)
            }
        }

        var lastException: GeminiApiException? = null
        var didForceRefresh = initialResolved.fromLiveDiscovery
        var transientRetriesUsed = 0

        while (queue.isNotEmpty()) {
            val model = queue.removeFirst()
            if (!tried.add(model)) continue

            val url = "$BASE_V1BETA/$model:generateContent?key=$apiKey"
            val req = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()

            var shouldStopImmediately = false
            try {
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val apiError = GeminiApiGuardrails.classifyHttp(resp.code, raw)
                        lastException = apiError
                        Log.w(TAG, "HTTP ${resp.code} on $model (${apiError.errorType}): ${apiError.rawDetail}")

                        // Strict Stage 1 Guardrail: 0 automatic retries for 429 quota or 401/403 auth errors
                        if (apiError.isFatalAuthOrQuota) {
                            throw apiError
                        }

                        if (resp.code == 404 && !didForceRefresh) {
                            didForceRefresh = true
                            val fresh = modelResolver.resolveBestModelsBlocking(apiKey, forceRefresh = true)
                            Log.i(TAG, "HTTP 404 on $model -> live re-discovered: ${fresh.chatModelName}")
                            if (!fresh.fromLiveDiscovery &&
                                (fresh.httpCode == 401 || fresh.httpCode == 403 || fresh.httpCode == 429)
                            ) {
                                throw GeminiApiException(
                                    errorType = if (fresh.httpCode == 429) GeminiApiErrorType.QUOTA_LIMIT else GeminiApiErrorType.AUTH_INVALID,
                                    httpCode = fresh.httpCode,
                                    userMessage = fresh.errorMessage ?: apiError.userMessage
                                )
                            }
                            if (fresh.chatModelId !in tried) queue.addFirst(fresh.chatModelId)
                            return@use
                        }

                        if (apiError.isRetryableTransient) {
                            // Strict Stage 1 Guardrail: max 1 quick retry with short backoff for transient 5xx
                            if (transientRetriesUsed >= GeminiApiGuardrails.MAX_TRANSIENT_RETRIES) {
                                shouldStopImmediately = true
                                return@use
                            }
                            transientRetriesUsed++
                            Log.w(TAG, "Transient HTTP ${resp.code} on $model -> 1 quick retry in ${GeminiApiGuardrails.TRANSIENT_RETRY_BACKOFF_MS}ms")
                            runCatching { Thread.sleep(GeminiApiGuardrails.TRANSIENT_RETRY_BACKOFF_MS) }
                            return@use
                        }

                        // Non-retryable 4xx (e.g. 400 Bad Request) -> stop immediately
                        throw apiError
                    }

                    val root = JSONObject(raw)
                    val candidates = root.optJSONArray("candidates")
                    val first = candidates?.optJSONObject(0)
                    val parts = first?.optJSONObject("content")?.optJSONArray("parts")
                    val sb = StringBuilder()
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val t = parts.optJSONObject(i)?.optString("text", "").orEmpty()
                            if (t.isNotEmpty()) sb.append(t)
                        }
                    }
                    val out = sb.toString().trim()
                    if (out.isEmpty()) {
                        throw GeminiApiException(
                            errorType = GeminiApiErrorType.UNKNOWN,
                            httpCode = resp.code,
                            userMessage = "Gemini returned an empty reply — please try again."
                        )
                    }
                    rememberResolvedModel(model)
                    return out
                }
            } catch (e: GeminiApiException) {
                throw e
            } catch (e: Exception) {
                val apiError = GeminiApiGuardrails.classifyThrowable(e)
                lastException = apiError
                if (apiError.isFatalAuthOrQuota || !apiError.isRetryableTransient) {
                    throw apiError
                }
                if (transientRetriesUsed >= GeminiApiGuardrails.MAX_TRANSIENT_RETRIES) {
                    throw apiError
                }
                transientRetriesUsed++
                Log.w(TAG, "Transient network error on $model (${apiError.errorType}) -> 1 quick retry in ${GeminiApiGuardrails.TRANSIENT_RETRY_BACKOFF_MS}ms")
                runCatching { Thread.sleep(GeminiApiGuardrails.TRANSIENT_RETRY_BACKOFF_MS) }
            }

            if (shouldStopImmediately) {
                throw lastException ?: GeminiApiException(
                    errorType = GeminiApiErrorType.SERVER_BUSY,
                    httpCode = 503,
                    userMessage = "Gemini servers are temporarily busy — please try again shortly."
                )
            }
        }
        throw lastException ?: GeminiApiException(
            errorType = GeminiApiErrorType.UNKNOWN,
            httpCode = 0,
            userMessage = "Gemini request failed — please check your API key and internet connection."
        )
    }

    private fun rememberResolvedModel(model: String) {
        val clean = model.removePrefix("models/").trim()
        if (clean.isNotBlank()) {
            lastAutoResolvedModel = clean
            runCatching { onModelAutoResolved?.invoke(clean) }
        }
    }
}
