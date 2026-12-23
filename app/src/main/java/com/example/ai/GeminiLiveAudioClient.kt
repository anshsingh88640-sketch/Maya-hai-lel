package com.example.ai

import android.util.Base64
import android.util.Log
import com.example.data.MayaSettingsData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class WsCloseDiagnostic(
    val status: String,
    val closeCode: Int,
    val closeReason: String,
    val activeModel: String,
    val lastError: String,
    val activeKeySlot: Int
)

/**
 * True Google Multimodal Live Bidirectional Audio Streaming Client (`GeminiLiveAudioClient`):
 * - Connects directly to:
 *   `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey`
 * - Always runs live `GET /v1beta/models` discovery once per API key to discover the exact active
 *   `bidiGenerateContent` models for that key, with explicit fallbacks for
 *   `models/gemini-2.5-flash-native-audio-preview-12-2025`,
 *   `models/gemini-2.5-flash-native-audio-preview-09-2025`, and `models/gemini-2.0-flash-exp`.
 * - Uses an atomic session ID ([activeSocketSessionId]) to prevent OkHttp `onOpen` race conditions.
 * - Decodes BOTH text (`onMessage(ws, String)`) AND binary UTF-8 JSON frames (`onMessage(ws, ByteString)`)
 *   sent by Google's `BidiGenerateContent` WebSocket.
 * - Streams raw 16kHz, 16-bit, mono PCM audio chunks continuously as base64 `realtimeInput.mediaChunks`
 *   (`audio/pcm;rate=16000`) and typed turns as `clientContent` (`turns` with `turnComplete: true`).
 * - Surfaces exact live status / error details to the HUD telemetry pill (`WS`, `Mic Sent`, `Audio Rx`).
 */
class GeminiLiveAudioClient(
    private val scope: CoroutineScope,
    private val modelResolver: GeminiModelResolver,
    private val onConnectedModelChanged: (modelName: String, isLiveReady: Boolean) -> Unit,
    private val onAudioChunkReceived: (pcm24kBytes: ByteArray) -> Unit,
    private val onMayaTurnComplete: () -> Unit,
    private val onMayaInterrupted: () -> Unit,
    private val onInputTranscript: (userText: String) -> Unit,
    private val onOutputTranscript: (mayaTextChunk: String) -> Unit,
    private val onToolCallRequested: suspend (callId: String, name: String, args: JSONObject) -> String,
    private val onFallbackToRestRequested: (reason: String) -> Unit,
    private val onPendingTextFallbackToRest: (pendingText: String) -> Unit = {},
    private val onTelemetryChanged: (wsStatus: String, micBytesSent: Long, audioChunksReceived: Long) -> Unit = { _, _, _ -> }
) {
    companion object {
        private const val TAG = "GeminiLiveAudioClient"
        private const val LIVE_WS_V1BETA =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val AOEDE_VOICE_NAME = "Aoede"
        private const val FAST_RETRY_DELAY_MS = 260L
        private const val MAX_PENDING_AUDIO_CHUNKS = 30
        private const val TELEMETRY_EMIT_MIN_INTERVAL_MS = 220L
        private const val EXTRA_NATIVE_AUDIO_PREVIEW = "models/gemini-2.5-flash-native-audio-preview"
        private const val EXTRA_NATIVE_AUDIO_LATEST = "models/gemini-2.5-flash-native-audio-preview-12-2025"
        private const val MAX_TRANSIENT_WS_RETRIES = 5L
        private const val INITIAL_RECONNECT_BACKOFF_MS = 1_000L
        private const val MAX_RECONNECT_BACKOFF_MS = 30_000L

        fun computeReconnectBackoffMs(attempt: Long): Long {
            val shift = (attempt - 1L).coerceIn(0L, 5L).toInt()
            return (INITIAL_RECONNECT_BACKOFF_MS shl shift).coerceAtMost(MAX_RECONNECT_BACKOFF_MS)
        }

        fun redactSecrets(raw: String): String = raw
            .replace(Regex("key=[A-Za-z0-9_%\\-.]+"), "key=[REDACTED]")
            .replace(Regex("Bearer\\s+[A-Za-z0-9_\\-.]+"), "Bearer [REDACTED]")
            .replace(Regex("AIza[0-9A-Za-z_\\-]{10,}"), "[REDACTED]")
            .replace(Regex("(sk-|gsk_|hf_|ghp_|github_pat_)[0-9A-Za-z_\\-]{8,}"), "[REDACTED]")
            .take(160)

        /**
         * Validates Gemini Live WebSocket scheme, host, path, and URL-encoded auth query parameter.
         * Never logs or exposes the raw key in returned error messages.
         */
        fun buildValidatedWebSocketUrl(rawApiKey: String): Result<String> {
            val cleaned = rawApiKey.replace(Regex("[\\s\\u0000-\\u001F]+"), "").trim()
            if (cleaned.isEmpty()) {
                return Result.failure(IllegalArgumentException("Missing Gemini API key"))
            }
            val upper = cleaned.uppercase()
            if (upper.startsWith("MY_") || upper.startsWith("YOUR_") || upper.startsWith("REPLACE_")) {
                return Result.failure(IllegalArgumentException("Placeholder Gemini API key detected"))
            }
            if (cleaned.length < 16) {
                return Result.failure(IllegalArgumentException("Gemini API key length looks invalid"))
            }
            val encodedKey = runCatching {
                URLEncoder.encode(cleaned, StandardCharsets.UTF_8.name())
            }.getOrElse {
                return Result.failure(IllegalArgumentException("Unable to URL-encode API key"))
            }
            val candidateUrl = "$LIVE_WS_V1BETA?key=$encodedKey"
            val parsed = runCatching { URI(candidateUrl) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("Malformed WebSocket URI"))
            if (!parsed.scheme.equals("wss", ignoreCase = true) ||
                !parsed.host.equals("generativelanguage.googleapis.com", ignoreCase = true) ||
                parsed.rawPath.isNullOrBlank() ||
                parsed.rawQuery.isNullOrBlank() ||
                !parsed.rawQuery.startsWith("key=")
            ) {
                return Result.failure(IllegalArgumentException("WebSocket URL validation failed"))
            }
            return Result.success(candidateUrl)
        }
    }

    private enum class SetupSchemaProfile {
        FULL_WITH_TOOLS_AND_TRANSCRIPTION,
        TRANSCRIPTION_NO_TOOLS,
        MINIMAL_AUDIO_ONLY
    }

    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Long-lived streaming socket
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var apiKeyPool: List<String> = emptyList()

    @Volatile
    private var activeKeyPoolIndex: Int = 0

    @Volatile
    private var currentApiKey: String = ""

    @Volatile
    private var currentSystemInstruction: String = ""

    @Volatile
    private var activeModelName: String = "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}"

    @Volatile
    private var candidateModels: List<String> = emptyList()

    @Volatile
    private var discoveredForKeyFingerprint: String = ""

    @Volatile
    private var candidateIndex: Int = 0

    @Volatile
    private var setupProfile: SetupSchemaProfile = SetupSchemaProfile.FULL_WITH_TOOLS_AND_TRANSCRIPTION

    @Volatile
    private var lastWsStatus: String = "Disconnected"

    @Volatile
    private var lastFailureDetail: String = ""

    @Volatile
    private var lastWsCloseCode: Int = 0

    @Volatile
    private var lastWsCloseReason: String = ""

    fun getLastWsStatusSummary(): String = if (lastWsCloseCode != 0) {
        "Disconnected (WS Code $lastWsCloseCode: ${redactSecrets(lastWsCloseReason).take(48)})"
    } else {
        lastWsStatus
    }

    fun getWsCloseDiagnostic(): WsCloseDiagnostic = WsCloseDiagnostic(
        status = lastWsStatus,
        closeCode = lastWsCloseCode,
        closeReason = redactSecrets(lastWsCloseReason).ifBlank { if (lastWsStatus == "Connected") "OK" else "None" },
        activeModel = activeModelName.removePrefix("models/"),
        lastError = redactSecrets(lastFailureDetail).ifBlank { "None" },
        activeKeySlot = if (currentApiKey.isNotBlank()) activeKeyPoolIndex + 1 else 0
    )

    private val activeSocketSessionId = AtomicLong(0L)
    private val isSetupComplete = AtomicBoolean(false)
    private val isConnecting = AtomicBoolean(false)
    private val isManuallyClosed = AtomicBoolean(false)

    private val totalMicBytesSent = AtomicLong(0L)
    private val totalAudioChunksReceived = AtomicLong(0L)
    private val lastTelemetryEmitMs = AtomicLong(0L)
    private val transientReconnectCount = AtomicLong(0L)

    private val pendingLock = Any()
    private val pendingAudioChunks = ArrayDeque<ByteArray>(MAX_PENDING_AUDIO_CHUNKS + 2)
    private val pendingTextTurns = ArrayDeque<String>(4)

    private var connectDiscoveryJob: Job? = null
    private var reconnectJob: Job? = null
    private var setupWatchdogJob: Job? = null

    val isLiveSessionReady: Boolean
        get() = isSetupComplete.get() && webSocket != null

    val isSocketConnectingOrReady: Boolean
        get() = isSetupComplete.get() || isConnecting.get()

    val currentActiveModel: String
        get() = activeModelName

    val lastErrorSummary: String
        get() = lastFailureDetail

    /**
     * Opens (or refreshes) the real-time Multimodal Live WebSocket session.
     * On first connect for a given API key (or when [forceRefreshModels] is true), queries
     * `GET /v1beta/models` so we ALWAYS try the exact live `bidiGenerateContent` models active
     * on the user's API key first, then fall back cleanly.
     */
    fun connectWithKeyPool(
        apiKeys: List<String>,
        systemInstruction: String,
        forceRefreshModels: Boolean = false
    ) {
        val cleanedList = apiKeys
            .map { it.replace(Regex("[\\s\\u0000-\\u001F]+"), "").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleanedList.isEmpty()) {
            lastWsCloseCode = -1
            lastWsCloseReason = "No Gemini API key configured"
            lastFailureDetail = "No Gemini API key configured"
            disconnect("Disconnected (No Key)")
            return
        }
        apiKeyPool = cleanedList
        activeKeyPoolIndex = 0
        connect(cleanedList[0], systemInstruction, forceRefreshModels)
    }

    fun connect(apiKey: String, systemInstruction: String, forceRefreshModels: Boolean = false) {
        val cleanedKey = apiKey.replace(Regex("[\\s\\u0000-\\u001F]+"), "").trim()
        val urlCheck = buildValidatedWebSocketUrl(cleanedKey)
        if (urlCheck.isFailure) {
            val msg = urlCheck.exceptionOrNull()?.message ?: "Invalid API Key / WS URL"
            lastWsCloseCode = -1
            lastWsCloseReason = msg
            lastFailureDetail = msg
            disconnect("Disconnected ($msg)")
            return
        }
        if (apiKeyPool.isEmpty() || !apiKeyPool.contains(cleanedKey)) {
            apiKeyPool = listOf(cleanedKey)
            activeKeyPoolIndex = 0
        }

        currentApiKey = cleanedKey
        currentSystemInstruction = systemInstruction
        isManuallyClosed.set(false)
        transientReconnectCount.set(0L)
        setupProfile = SetupSchemaProfile.FULL_WITH_TOOLS_AND_TRANSCRIPTION
        reconnectJob?.cancel()
        connectDiscoveryJob?.cancel()

        val keyFp = GeminiModelResolver.fingerprintKey(cleanedKey)
        val alreadyDiscoveredForThisKey =
            !forceRefreshModels && candidateModels.isNotEmpty() && discoveredForKeyFingerprint == keyFp

        if (alreadyDiscoveredForThisKey) {
            candidateIndex = 0
            openNextCandidateSocket()
            return
        }

        isConnecting.set(true)
        emitTelemetry("Connecting", force = true)
        connectDiscoveryJob = scope.launch(Dispatchers.IO) {
            val resolved = modelResolver.resolveBestModelsBlocking(cleanedKey, forceRefresh = forceRefreshModels)
            if (isManuallyClosed.get()) return@launch

            // Guardrail: on invalid key (401/403) or quota limit (429), rotate to next Gemini key slot if available
            if (!resolved.fromLiveDiscovery &&
                (resolved.httpCode == 401 || resolved.httpCode == 403 || resolved.httpCode == 429)
            ) {
                val errMsg = resolved.errorMessage
                    ?: if (resolved.httpCode == 429) {
                        "Gemini quota limit hit (HTTP 429)."
                    } else {
                        "Invalid or unauthorized Gemini API key (HTTP ${resolved.httpCode})."
                    }
                lastWsCloseCode = resolved.httpCode
                lastWsCloseReason = redactSecrets(errMsg)
                lastFailureDetail = redactSecrets(errMsg)
                if (tryRotateToNextGeminiKey("Discovery HTTP ${resolved.httpCode}")) {
                    return@launch
                }
                isConnecting.set(false)
                isSetupComplete.set(false)
                synchronized(pendingLock) {
                    pendingAudioChunks.clear()
                    pendingTextTurns.clear()
                }
                val label = if (resolved.httpCode == 429) "Quota Limit" else "Invalid Key"
                emitTelemetry(label, force = true)
                onConnectedModelChanged(activeModelName, false)
                onFallbackToRestRequested(errMsg)
                return@launch
            }

            val models = LinkedHashSet<String>().apply {
                // 1. Live-discovered bidiGenerateContent models returned by Google for THIS exact API key FIRST!
                if (resolved.fromLiveDiscovery && resolved.allAvailableBidiModels.isNotEmpty()) {
                    resolved.allAvailableBidiModels.forEach { add(it) }
                }
                if (resolved.liveBidiModelName.isNotBlank()) add(resolved.liveBidiModelName)
                // 2. Self-Healing Failover Chain: native-audio-preview -> gemini-2.0-flash-exp (-> REST gemini-2.5-flash + Aoede TTS)
                add(EXTRA_NATIVE_AUDIO_PREVIEW)
                add(EXTRA_NATIVE_AUDIO_LATEST)
                add("models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}")
                add("models/${MayaSettingsData.AOEDE_LIVE_FALLBACK_MODEL}")
            }.toList()

            Log.i(TAG, "Resolved Live WebSocket candidate models: $models")
            candidateModels = models
            discoveredForKeyFingerprint = keyFp
            candidateIndex = 0
            openNextCandidateSocket()
        }
    }

    /**
     * Ultra-fast wake from 20s Auto-Sleep using already-discovered cached live model candidates.
     */
    fun connectFastFromCache(apiKey: String, systemInstruction: String) {
        if (isLiveSessionReady || isConnecting.get()) return
        connect(apiKey = apiKey, systemInstruction = systemInstruction, forceRefreshModels = false)
    }

    /**
     * Streams a 16kHz PCM16 Mono audio chunk directly to Gemini Live as `realtimeInput.mediaChunks`.
     * While waking/connecting, buffers recent frames so opening speech flushes on `setupComplete`.
     */
    fun sendMicPcm16Chunk(pcm16kBytes: ByteArray): Boolean {
        if (pcm16kBytes.isEmpty()) return false
        if (!isSetupComplete.get()) {
            if (isConnecting.get()) {
                synchronized(pendingLock) {
                    if (pendingAudioChunks.size >= MAX_PENDING_AUDIO_CHUNKS) {
                        pendingAudioChunks.removeFirst()
                    }
                    pendingAudioChunks.addLast(pcm16kBytes)
                }
            }
            return false
        }
        val ws = webSocket ?: return false
        return sendRawPcmFrame(ws, pcm16kBytes)
    }

    private fun sendRawPcmFrame(ws: WebSocket, pcm16kBytes: ByteArray): Boolean {
        val b64 = Base64.encodeToString(pcm16kBytes, Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("mediaChunks", JSONArray().apply {
                    put(JSONObject().apply {
                        put("mimeType", "audio/pcm;rate=16000")
                        put("data", b64)
                    })
                })
            })
        }
        val sent = runCatching { ws.send(payload.toString()) }.getOrDefault(false)
        if (sent) {
            val prev = totalMicBytesSent.getAndAdd(pcm16kBytes.size.toLong())
            emitTelemetry(lastWsStatus, force = (prev == 0L))
        }
        return sent
    }

    /**
     * Sends a typed text turn as `clientContent` (`turns` with `turnComplete: true`) over the active
     * Live session so Maya replies out loud in `Aoede` voice AND streams her transcript on screen.
     */
    fun sendTextTurn(text: String, queueIfConnecting: Boolean = false): Boolean {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return false
        if (!isSetupComplete.get()) {
            if (queueIfConnecting && isConnecting.get()) {
                synchronized(pendingLock) {
                    while (pendingTextTurns.size >= 3) pendingTextTurns.removeFirst()
                    pendingTextTurns.addLast(trimmed)
                }
                return true
            }
            return false
        }
        val ws = webSocket ?: return false
        return sendRawTextTurn(ws, trimmed)
    }

    private fun sendRawTextTurn(ws: WebSocket, text: String): Boolean {
        val payload = JSONObject().apply {
            put("clientContent", JSONObject().apply {
                put("turns", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", text) })
                        })
                    })
                })
                put("turnComplete", true)
            })
        }
        Log.i(TAG, "Sending Live clientContent text turn (${text.take(60)})")
        return runCatching { ws.send(payload.toString()) }.getOrDefault(false)
    }

    /**
     * Speaks a concise announcement or refusal naturally in Maya's single streamed `Aoede` voice.
     */
    fun speakAnnouncementViaLive(line: String): Boolean {
        if (!isSetupComplete.get() || line.isBlank()) return false
        return sendTextTurn(
            "Say this exact line naturally to Ansh in your Aoede voice without adding extra filler: $line",
            queueIfConnecting = false
        )
    }

    fun disconnect(statusLabel: String = "Disconnected") {
        isManuallyClosed.set(true)
        activeSocketSessionId.incrementAndGet()
        isSetupComplete.set(false)
        isConnecting.set(false)
        connectDiscoveryJob?.cancel()
        reconnectJob?.cancel()
        setupWatchdogJob?.cancel()
        synchronized(pendingLock) {
            pendingAudioChunks.clear()
            pendingTextTurns.clear()
        }
        val old = webSocket
        webSocket = null
        runCatching { old?.close(1000, "Client disconnect") }
        emitTelemetry(statusLabel, force = true)
        onConnectedModelChanged(activeModelName, false)
    }

    private fun openNextCandidateSocket() {
        if (isManuallyClosed.get() || currentApiKey.isEmpty()) return

        val list = candidateModels
        if (candidateIndex >= list.size) {
            isConnecting.set(false)
            isSetupComplete.set(false)
            val rescuedTexts = synchronized(pendingLock) {
                val copy = pendingTextTurns.toList()
                pendingAudioChunks.clear()
                pendingTextTurns.clear()
                copy
            }
            val reasonLabel = lastFailureDetail.ifBlank { "Live WS unavailable" }.take(34)
            emitTelemetry("REST Failover ($reasonLabel)", force = true)
            onConnectedModelChanged(activeModelName, false)
            onFallbackToRestRequested(lastFailureDetail.ifBlank { "Live audio models unavailable — switched seamlessly to gemini-2.5-flash + Aoede TTS." })
            rescuedTexts.forEach { pendingText ->
                runCatching { onPendingTextFallbackToRest(pendingText) }
            }
            return
        }

        val modelToTry = list[candidateIndex]
        activeModelName = modelToTry
        isConnecting.set(true)
        isSetupComplete.set(false)

        val mySessionId = activeSocketSessionId.incrementAndGet()
        val prev = webSocket
        webSocket = null
        runCatching { prev?.close(1000, "Switching live model") }

        val shortModel = modelToTry.removePrefix("models/").take(22)
        val stateLabel = if (transientReconnectCount.get() > 0L) {
            "Reconnecting (${transientReconnectCount.get()}/$MAX_TRANSIENT_WS_RETRIES)…"
        } else {
            "Connecting"
        }
        emitTelemetry(stateLabel, force = true)

        val urlResult = buildValidatedWebSocketUrl(currentApiKey)
        val url = urlResult.getOrElse { err ->
            val safeMsg = redactSecrets(err.message ?: "Invalid WS URL")
            lastWsCloseCode = -1
            lastWsCloseReason = safeMsg
            lastFailureDetail = safeMsg
            isConnecting.set(false)
            emitTelemetry("Disconnected (URL Error)", force = true)
            onFallbackToRestRequested(safeMsg)
            return
        }
        val req = Request.Builder().url(url).build()

        Log.i(TAG, "Connecting Gemini Live v1beta [session=$mySessionId] -> $modelToTry (profile=$setupProfile)")

        setupWatchdogJob?.cancel()
        val createdWs = wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (activeSocketSessionId.get() != mySessionId || isManuallyClosed.get()) {
                    runCatching { ws.close(1000, "Stale session") }
                    return
                }
                webSocket = ws
                val setupJson = buildSetupPayload(modelToTry, currentSystemInstruction, setupProfile)
                val sent = ws.send(setupJson.toString())
                Log.i(TAG, "WS opened [session=$mySessionId] $modelToTry — setup sent=$sent (profile=$setupProfile)")

                setupWatchdogJob?.cancel()
                setupWatchdogJob = scope.launch(Dispatchers.IO) {
                    delay(5500L)
                    if (!isSetupComplete.get() && activeSocketSessionId.get() == mySessionId && !isManuallyClosed.get()) {
                        lastFailureDetail = "Setup timeout on $shortModel"
                        Log.w(TAG, "$lastFailureDetail ($setupProfile) — advancing failover")
                        runCatching { ws.close(1000, "Setup timeout") }
                        failoverToNextModel(lastFailureDetail)
                    }
                }
            }

            // Text frame handler
            override fun onMessage(ws: WebSocket, text: String) {
                if (activeSocketSessionId.get() != mySessionId || isManuallyClosed.get()) return
                handleServerJson(ws, mySessionId, text)
            }

            // CRITICAL: Gemini Live BidiGenerateContent sends UTF-8 JSON as BINARY WebSocket frames!
            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (activeSocketSessionId.get() != mySessionId || isManuallyClosed.get()) return
                val utf8 = runCatching { bytes.utf8() }.getOrNull()
                if (!utf8.isNullOrBlank()) {
                    handleServerJson(ws, mySessionId, utf8)
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                runCatching { ws.close(1000, "Ack closing") }
                if (activeSocketSessionId.get() == mySessionId && !isManuallyClosed.get()) {
                    Log.w(TAG, "Live WS closing ($code) on $modelToTry: $reason")
                    handleSocketDisconnect(mySessionId, code, reason)
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (activeSocketSessionId.get() == mySessionId && !isManuallyClosed.get()) {
                    Log.w(TAG, "Live WS closed ($code) on $modelToTry: $reason")
                    handleSocketDisconnect(mySessionId, code, reason)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (activeSocketSessionId.get() != mySessionId || isManuallyClosed.get()) return
                val code = response?.code ?: 0
                val reason = "${response?.message.orEmpty()} ${t.message.orEmpty()}".trim()
                Log.w(TAG, "Live WS failure (HTTP $code) on $modelToTry: $reason")
                handleSocketDisconnect(mySessionId, code, reason)
            }
        })
        if (activeSocketSessionId.get() == mySessionId && !isManuallyClosed.get()) {
            webSocket = createdWs
        } else {
            runCatching { createdWs.close(1000, "Superseded") }
        }
    }

    private fun handleSocketDisconnect(sessionId: Long, code: Int, reason: String) {
        if (activeSocketSessionId.get() != sessionId) return
        setupWatchdogJob?.cancel()
        val wasReady = isSetupComplete.getAndSet(false)
        isConnecting.set(false)
        webSocket = null
        lastWsCloseCode = code
        lastWsCloseReason = redactSecrets(reason)
        val safeReason = redactSecrets(reason)
        lastFailureDetail = "Code $code: ${safeReason.ifBlank { "closed" }}".take(96)
        onConnectedModelChanged(activeModelName, false)

        if (isManuallyClosed.get()) return

        // On 429 quota or 401/403 auth failures, rotate to next Gemini key slot if configured
        val classified = GeminiApiGuardrails.classifyLiveSocketFailure(code, reason)
        if (classified?.isFatalAuthOrQuota == true) {
            lastFailureDetail = redactSecrets(classified.userMessage)
            if (tryRotateToNextGeminiKey("WS $code")) {
                return
            }
            synchronized(pendingLock) {
                pendingAudioChunks.clear()
                pendingTextTurns.clear()
            }
            val label = if (classified.errorType == GeminiApiErrorType.QUOTA_LIMIT) "Quota Limit" else "Invalid Key"
            Log.w(TAG, "Live WS halted (all key slots exhausted): ${classified.userMessage}")
            emitTelemetry(label, force = true)
            onFallbackToRestRequested(classified.userMessage)
            return
        }

        val lowerReason = reason.lowercase()
        val isSchemaRejectionBeforeSetup = !wasReady &&
            (code == 1007 || lowerReason.contains("invalid") || lowerReason.contains("tool") ||
                lowerReason.contains("transcription") || lowerReason.contains("unknown name") ||
                lowerReason.contains("modality"))

        val isModelNotFound = code == 404 || code == 1008 ||
            lowerReason.contains("404") || lowerReason.contains("not found") ||
            lowerReason.contains("not supported")

        val isTransientBusyOrDrop = classified?.isRetryableTransient == true || wasReady

        when {
            isSchemaRejectionBeforeSetup && setupProfile == SetupSchemaProfile.FULL_WITH_TOOLS_AND_TRANSCRIPTION -> {
                setupProfile = SetupSchemaProfile.TRANSCRIPTION_NO_TOOLS
                emitTelemetry("Retry (no tools)…", force = true)
                scheduleFastReconnect(FAST_RETRY_DELAY_MS)
            }
            isSchemaRejectionBeforeSetup && setupProfile == SetupSchemaProfile.TRANSCRIPTION_NO_TOOLS -> {
                setupProfile = SetupSchemaProfile.MINIMAL_AUDIO_ONLY
                emitTelemetry("Retry (minimal)…", force = true)
                scheduleFastReconnect(FAST_RETRY_DELAY_MS)
            }
            isModelNotFound -> {
                failoverToNextModel("Model unavailable ($code): ${reason.ifBlank { "not found" }}")
            }
            isTransientBusyOrDrop -> {
                val attempt = transientReconnectCount.incrementAndGet()
                if (attempt <= MAX_TRANSIENT_WS_RETRIES) {
                    val backoffMs = computeReconnectBackoffMs(attempt)
                    emitTelemetry("Reconnecting ($attempt/$MAX_TRANSIENT_WS_RETRIES) in ${backoffMs / 1000}s…", force = true)
                    scheduleFastReconnect(backoffMs)
                } else {
                    val honestMsg = classified?.userMessage
                        ?: "Gemini Live connection dropped after $MAX_TRANSIENT_WS_RETRIES retries — text chat remains available."
                    lastFailureDetail = honestMsg
                    emitTelemetry("Disconnected", force = true)
                    val rescuedTexts = synchronized(pendingLock) {
                        val copy = pendingTextTurns.toList()
                        pendingAudioChunks.clear()
                        pendingTextTurns.clear()
                        copy
                    }
                    onFallbackToRestRequested(honestMsg)
                    rescuedTexts.forEach { pendingText ->
                        runCatching { onPendingTextFallbackToRest(pendingText) }
                    }
                }
            }
            !wasReady -> {
                val attempt = transientReconnectCount.incrementAndGet()
                if (attempt <= MAX_TRANSIENT_WS_RETRIES) {
                    val backoffMs = computeReconnectBackoffMs(attempt)
                    emitTelemetry("Reconnecting ($attempt/$MAX_TRANSIENT_WS_RETRIES)…", force = true)
                    failoverToNextModel("WS $code: ${safeReason.ifBlank { "handshake failed" }}", retryDelayMs = backoffMs)
                } else {
                    val honestMsg = classified?.userMessage
                        ?: "Could not reach Gemini Live (WS $code) — text chat uses fallback router."
                    lastFailureDetail = honestMsg
                    emitTelemetry("Disconnected", force = true)
                    onFallbackToRestRequested(honestMsg)
                }
            }
        }
    }

    private fun tryRotateToNextGeminiKey(trigger: String): Boolean {
        val nextIdx = activeKeyPoolIndex + 1
        if (nextIdx >= apiKeyPool.size) return false
        activeKeyPoolIndex = nextIdx
        val nextKey = apiKeyPool[nextIdx]
        val urlCheck = buildValidatedWebSocketUrl(nextKey)
        if (urlCheck.isFailure) return tryRotateToNextGeminiKey(trigger)
        currentApiKey = nextKey
        candidateIndex = 0
        setupProfile = SetupSchemaProfile.FULL_WITH_TOOLS_AND_TRANSCRIPTION
        discoveredForKeyFingerprint = ""
        Log.i(TAG, "Rotating Gemini Live WS to key slot #${nextIdx + 1} after $trigger")
        emitTelemetry("Switching key slot #${nextIdx + 1}…", force = true)
        scheduleFastReconnect(FAST_RETRY_DELAY_MS)
        return true
    }

    private fun failoverToNextModel(reason: String, retryDelayMs: Long = FAST_RETRY_DELAY_MS) {
        lastFailureDetail = redactSecrets(reason).take(96)
        candidateIndex++
        setupProfile = SetupSchemaProfile.FULL_WITH_TOOLS_AND_TRANSCRIPTION
        if (candidateIndex >= candidateModels.size) {
            emitTelemetry("Disconnected", force = true)
            onFallbackToRestRequested(lastFailureDetail)
        } else {
            emitTelemetry("Reconnecting…", force = true)
            scheduleFastReconnect(retryDelayMs)
        }
    }

    private fun scheduleFastReconnect(delayMs: Long) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (!isManuallyClosed.get()) {
                openNextCandidateSocket()
            }
        }
    }

    private fun handleServerJson(ws: WebSocket, sessionId: Long, raw: String) {
        if (activeSocketSessionId.get() != sessionId) return
        runCatching {
            val root = JSONObject(raw)

            if (root.has("setupComplete")) {
                setupWatchdogJob?.cancel()
                transientReconnectCount.set(0L)
                isConnecting.set(false)
                isSetupComplete.set(true)
                lastWsCloseCode = 0
                lastWsCloseReason = ""
                lastFailureDetail = ""
                Log.i(TAG, "Gemini Live READY [session=$sessionId] on $activeModelName with Aoede voice!")
                emitTelemetry("Connected", force = true)
                onConnectedModelChanged(activeModelName, true)

                // Flush any speech chunks or typed turns buffered during wake handshake
                val (queuedPcm, queuedTexts) = synchronized(pendingLock) {
                    val pcmCopy = pendingAudioChunks.toList()
                    val textCopy = pendingTextTurns.toList()
                    pendingAudioChunks.clear()
                    pendingTextTurns.clear()
                    pcmCopy to textCopy
                }
                for (pcm in queuedPcm) {
                    sendRawPcmFrame(ws, pcm)
                }
                for (txt in queuedTexts) {
                    sendRawTextTurn(ws, txt)
                }
                return
            }

            // Real-time Tool Call from Gemini Live -> execute real Android engine & reply immediately
            val toolCall = root.optJSONObject("toolCall")
            if (toolCall != null) {
                val calls = toolCall.optJSONArray("functionCalls")
                if (calls != null && calls.length() > 0) {
                    scope.launch(Dispatchers.IO) {
                        val responses = JSONArray()
                        for (i in 0 until calls.length()) {
                            val call = calls.optJSONObject(i) ?: continue
                            val id = call.optString("id")
                            val name = call.optString("name")
                            val args = call.optJSONObject("args") ?: JSONObject()
                            val resultText = runCatching {
                                onToolCallRequested(id, name, args)
                            }.getOrElse { "Action completed with note: ${it.message}" }

                            responses.put(JSONObject().apply {
                                if (id.isNotBlank()) put("id", id)
                                put("name", name)
                                put("response", JSONObject().put("result", resultText))
                            })
                        }
                        val toolResp = JSONObject().put(
                            "toolResponse",
                            JSONObject().put("functionResponses", responses)
                        )
                        runCatching { ws.send(toolResp.toString()) }
                    }
                }
            }

            val serverContent = root.optJSONObject("serverContent") ?: return

            if (serverContent.optBoolean("interrupted", false)) {
                onMayaInterrupted()
            }

            serverContent.optJSONObject("inputTranscription")
                ?.optString("text")
                ?.takeIf { it.isNotBlank() }
                ?.let { onInputTranscript(it) }

            serverContent.optJSONObject("outputTranscription")
                ?.optString("text")
                ?.takeIf { it.isNotBlank() }
                ?.let { onOutputTranscript(it) }

            // Streamed 24kHz PCM16 Aoede Audio Chunks -> feed directly into single MODE_STREAM AudioTrack!
            val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                    val b64 = inline?.optString("data").orEmpty()
                    if (b64.isNotBlank()) {
                        val pcmBytes = Base64.decode(b64, Base64.DEFAULT)
                        if (pcmBytes.isNotEmpty()) {
                            totalAudioChunksReceived.incrementAndGet()
                            emitTelemetry(lastWsStatus, force = false)
                            onAudioChunkReceived(pcmBytes)
                        }
                    }
                    val partText = part.optString("text").trim()
                    if (partText.isNotBlank() && !part.optBoolean("thought", false)) {
                        onOutputTranscript(partText)
                    }
                }
            }

            if (serverContent.optBoolean("turnComplete", false)) {
                emitTelemetry(lastWsStatus, force = true)
                onMayaTurnComplete()
            }
        }.onFailure { err ->
            Log.w(TAG, "Error parsing Live server JSON: ${err.message}")
        }
    }

    private fun emitTelemetry(status: String, force: Boolean) {
        lastWsStatus = status
        val now = System.currentTimeMillis()
        if (force || now - lastTelemetryEmitMs.get() >= TELEMETRY_EMIT_MIN_INTERVAL_MS) {
            lastTelemetryEmitMs.set(now)
            onTelemetryChanged(status, totalMicBytesSent.get(), totalAudioChunksReceived.get())
        }
    }

    private fun buildSetupPayload(
        modelName: String,
        systemInstruction: String,
        profile: SetupSchemaProfile
    ): JSONObject = JSONObject().apply {
        put("setup", JSONObject().apply {
            put("model", if (modelName.startsWith("models/")) modelName else "models/$modelName")
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().apply { put("AUDIO") })
                put("speechConfig", JSONObject().apply {
                    put("voiceConfig", JSONObject().apply {
                        put("prebuiltVoiceConfig", JSONObject().apply {
                            put("voiceName", AOEDE_VOICE_NAME)
                        })
                    })
                })
            })
            if (systemInstruction.isNotBlank()) {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", systemInstruction) })
                    })
                })
            }
            if (profile != SetupSchemaProfile.MINIMAL_AUDIO_ONLY) {
                put("inputAudioTranscription", JSONObject())
                put("outputAudioTranscription", JSONObject())
            }
            if (profile == SetupSchemaProfile.FULL_WITH_TOOLS_AND_TRANSCRIPTION) {
                put("tools", JSONArray().apply {
                    put(JSONObject().put("functionDeclarations", buildToolDeclarations()))
                })
            }
        })
    }

    private fun buildToolDeclarations(): JSONArray = JSONArray().apply {
        fun decl(name: String, desc: String, props: Map<String, Pair<String, String>>, required: List<String> = emptyList()) {
            put(JSONObject().apply {
                put("name", name)
                put("description", desc)
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        props.forEach { (k, pair) ->
                            put(k, JSONObject().put("type", pair.first).put("description", pair.second))
                        }
                    })
                    if (required.isNotEmpty()) {
                        put("required", JSONArray(required))
                    }
                })
            })
        }

        decl(
            "open_app",
            "Open any installed Android app by name (e.g., WhatsApp, YouTube, Instagram, CapCut, Settings).",
            mapOf("appName" to ("STRING" to "App name to open")),
            listOf("appName")
        )
        decl(
            "control_device",
            "Control Android device settings: torch_on, torch_off, volume_up, volume_down, volume_max, volume_mute, brightness_up, brightness_down, brightness_max, screenshot, battery_check.",
            mapOf(
                "action" to ("STRING" to "Device control action name"),
                "value" to ("INTEGER" to "Optional numeric value 0-100")
            ),
            listOf("action")
        )
        decl(
            "send_whatsapp",
            "Send a WhatsApp text message, audio voice note, voice call, or video call to a contact.",
            mapOf(
                "contactName" to ("STRING" to "Contact name"),
                "actionType" to ("STRING" to "message, voice_note, voice_call, or video_call"),
                "payload" to ("STRING" to "Message text or spoken voice note content")
            ),
            listOf("contactName", "actionType")
        )
        decl(
            "make_call",
            "Place a direct phone call to a contact by name.",
            mapOf("contactName" to ("STRING" to "Contact name")),
            listOf("contactName")
        )
        decl(
            "play_youtube",
            "Search and auto-play a non-sponsored song or video on YouTube with ad skipping.",
            mapOf("query" to ("STRING" to "Song or video query")),
            listOf("query")
        )
        decl(
            "launch_roast_studio",
            "Open Maya's Two-Step FFmpeg Roast & Normal Video Editor Studio.",
            mapOf("mode" to ("STRING" to "roast_step1, roast_step2, or normal_video")),
            emptyList()
        )
        decl(
            "open_study_mode",
            "Open the 15-Photo Study Teacher & Interactive Whiteboard to explain study topics or diagrams.",
            mapOf(
                "action" to ("STRING" to "open_and_explain or open_study_photos or close"),
                "topic" to ("STRING" to "Optional study topic to explain on whiteboard")
            ),
            emptyList()
        )
        decl(
            "scroll_screen",
            "Scroll the current screen UP, DOWN, BACK, HOME, or start hands-free auto-scrolling reels.",
            mapOf(
                "direction" to ("STRING" to "DOWN, UP, BACK, or HOME"),
                "autoLoop" to ("BOOLEAN" to "True for continuous reels auto-scroll")
            ),
            listOf("direction")
        )
        decl(
            "analyze_screen",
            "Inspect the current Android screen on demand to explain, summarize, or tap an element.",
            mapOf(
                "request" to ("STRING" to "What Ansh wants to know or do on screen"),
                "executeAction" to ("BOOLEAN" to "True if clicking or typing on screen")
            ),
            listOf("request")
        )
        decl(
            "capture_camera_vision",
            "Snap one instant photo from the camera to inspect an object, book, bill, or code.",
            mapOf(
                "question" to ("STRING" to "Question about what is in front of the camera"),
                "useFrontCamera" to ("BOOLEAN" to "True for selfie/front camera")
            ),
            listOf("question")
        )
        decl(
            "live_info_search",
            "Search live internet info via Google Search (weather, cricket score, latest news, prices).",
            mapOf("query" to ("STRING" to "Live search query")),
            listOf("query")
        )
        decl(
            "scheduler_and_calendar",
            "Set an alarm, countdown timer, or voice reminder.",
            mapOf(
                "action" to ("STRING" to "set_alarm, set_timer, or voice_reminder"),
                "hour" to ("INTEGER" to "Hour 0-23 for alarm"),
                "minute" to ("INTEGER" to "Minute 0-59 for alarm"),
                "delaySeconds" to ("INTEGER" to "Delay in seconds for timer/reminder"),
                "label" to ("STRING" to "Label or reminder message")
            ),
            listOf("action")
        )
        decl(
            "expense_tracker",
            "Log an expense in INR or export monthly expenses to Excel.",
            mapOf(
                "action" to ("STRING" to "log, summary, or export_xlsx"),
                "amount" to ("NUMBER" to "Amount in INR"),
                "category" to ("STRING" to "Expense category"),
                "note" to ("STRING" to "Short note")
            ),
            listOf("action")
        )
        decl(
            "memory_and_vault",
            "Save or recall permanent memories and Important Vault notes for Ansh.",
            mapOf(
                "action" to ("STRING" to "save_memory, recall_memory, save_important, or list_important"),
                "categoryOrTitle" to ("STRING" to "Title or category"),
                "contentOrQuery" to ("STRING" to "Content to save or query to search")
            ),
            listOf("action")
        )
        decl(
            "maps_and_location",
            "Start Google Maps navigation or find nearby places.",
            mapOf(
                "action" to ("STRING" to "navigate or nearby"),
                "queryOrDestination" to ("STRING" to "Destination or place type")
            ),
            listOf("action", "queryOrDestination")
        )
        decl(
            "activate_creator_focus_mode",
            "Activate or deactivate Ansh's Creator Editing Mode (DND + Busy Auto-Reply + optimal brightness + launch CapCut).",
            mapOf("enable" to ("BOOLEAN" to "True to enable editing mode, false to disable")),
            emptyList()
        )
        decl(
            "second_brain_recall",
            "Search Ansh's saved Clipboard links/text and Screenshot metadata by natural time or topic query (e.g., 'parso raat jo link copy kiya tha').",
            mapOf("query" to ("STRING" to "Natural language query describing the copied link, text, or screenshot")),
            listOf("query")
        )
        decl(
            "trigger_sos",
            "Trigger Ansh's emergency Code Red SOS alert protocol.",
            emptyMap()
        )
    }
}
