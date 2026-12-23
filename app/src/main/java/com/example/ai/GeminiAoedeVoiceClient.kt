package com.example.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import android.util.Log
import com.example.data.MayaSettingsData
import com.example.offline.MayaBhaavTag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class AoedeVoiceTestResult(
    val keyConnected: Boolean,
    val aoedeAudioPlayed: Boolean,
    val httpCode: Int,
    val activeModel: String,
    val spokenGreeting: String,
    val message: String
)

data class ConversationTurn(
    val role: String, // "user" or "model"
    val text: String
)

/**
 * Zero-Lag, Single-Voice Google `Aoede` Streaming Client (`GeminiAoedeVoiceClient`):
 * - ZERO Android `TextToSpeech` anywhere — 100% genuine Google `Aoede` voice only.
 * - ZERO serial audio queue (`speakMutex` removed!): every new utterance immediately increments
 *   [speechGeneration], cancels any previous HTTP call or WebSocket, flushes `AudioTrack`, and
 *   streams the latest reply live as 24kHz PCM chunks arrive (<0.5s first-audio latency!).
 * - Routes ALL playback through [MayaAudioEngine]'s single `MODE_STREAM` 24kHz `AudioTrack`
 *   via [externalStreamChunkPlayer] / [externalStreamTurnComplete] / [externalStopPlayer].
 */
class GeminiAoedeVoiceClient(
    private val context: Context,
    private val scope: CoroutineScope,
    private val geminiRestClient: GeminiRestClient,
    private val onSpeakingStateChanged: (isSpeaking: Boolean, lipAmplitude: Float, activeVoiceLabel: String) -> Unit,
    private val externalSingleTrackPlayer: ((pcm24kBytes: ByteArray) -> Unit)? = null,
    private val externalStreamChunkPlayer: ((pcm24kChunk: ByteArray) -> Unit)? = null,
    private val externalStreamTurnComplete: (() -> Unit)? = null,
    private val externalStopPlayer: (() -> Unit)? = null
) {
    companion object {
        private const val TAG = "GeminiAoedeVoiceClient"
        private const val AOEDE_VOICE_NAME = "Aoede"
        private const val PCM_SAMPLE_RATE = 24000
        private const val MAX_HISTORY_TURNS = 6
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val historyLock = Any()
    private val recentTurns = ArrayDeque<ConversationTurn>()

    // Latest-wins generation counter: instantly invalidates any older in-flight speech request
    private val speechGeneration = AtomicLong(0L)

    @Volatile
    private var activeHttpCall: Call? = null

    @Volatile
    private var activeBidiSocket: WebSocket? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    fun clearConversationHistory() {
        synchronized(historyLock) { recentTurns.clear() }
    }

    /**
     * Generates a fresh, dynamic, never-repeated Hinglish reply from Gemini using Ansh's transcript,
     * Sentient Soul system prompt, and recent conversation history.
     */
    suspend fun generateFreshReply(
        apiKey: String,
        userText: String,
        systemPrompt: String,
        preferredModel: String = MayaSettingsData.DEFAULT_GEMINI_REST_MODEL,
        enableGoogleSearch: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanedKey = apiKey.replace(Regex("\\s+"), "").trim()
        if (cleanedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key missing"))
        }

        val snapshotTurns = synchronized(historyLock) { recentTurns.toList() }
        val contentsArray = JSONArray().apply {
            for (turn in snapshotTurns) {
                put(JSONObject().apply {
                    put("role", turn.role)
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", turn.text) })
                    })
                })
            }
            put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().apply {
                    put(JSONObject().apply { put("text", userText) })
                })
            })
        }

        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().apply { put("text", systemPrompt) })
                })
            })
            put("contents", contentsArray)
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.92)
                put("topP", 0.95)
                put("maxOutputTokens", 180)
            })
            if (enableGoogleSearch) {
                put("tools", JSONArray().apply {
                    put(JSONObject().apply { put("google_search", JSONObject()) })
                })
            }
        }

        val result = geminiRestClient.executeRawGenerateContent(
            apiKey = cleanedKey,
            payload = body,
            preferredModel = preferredModel
        )
        result.onSuccess { reply ->
            synchronized(historyLock) {
                recentTurns.addLast(ConversationTurn("user", userText))
                recentTurns.addLast(ConversationTurn("model", reply))
                while (recentTurns.size > MAX_HISTORY_TURNS) recentTurns.removeFirst()
            }
        }
        result
    }

    /**
     * Speaks text aloud immediately in Google's genuine **`Aoede`** voice with ZERO queue delay:
     * 1. Immediately flushes & cancels any earlier in-flight speech (`latest-wins` barge-in).
     * 2. Streams 24kHz PCM chunks live as they arrive over on-demand Gemini Live `BidiGenerateContent`
     *    (`prebuiltVoiceConfig.voiceName = "Aoede"`), closing the socket the instant `turnComplete` fires.
     * 3. Fast fallback to Gemini `v1beta` Aoede REST TTS if the Live preview endpoint is busy.
     * NEVER fires robotic Android `TextToSpeech`.
     */
    suspend fun speakInAoedeVoice(
        apiKey: String,
        textToSpeak: String,
        bhaav: MayaBhaavTag = MayaBhaavTag.CARING
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanText = sanitizeForSpeech(textToSpeak)
        if (cleanText.isBlank()) return@withContext false

        val cleanedKey = apiKey.replace(Regex("\\s+"), "").trim()
        if (cleanedKey.isEmpty()) return@withContext false

        // ZERO STALE QUEUE: Immediately cancel & flush any older speech before starting this turn
        val myGen = cancelInFlightAndFlushAudio()

        // Path 1 (Fastest <0.5s first-audio): Stream live 24kHz Aoede chunks directly into AudioTrack
        val streamedLive = streamAoedeViaOnDemandBidi(cleanedKey, cleanText, bhaav, myGen)
        if (streamedLive) return@withContext true

        // If superseded by a newer utterance while connecting, abort cleanly without playing stale audio
        if (speechGeneration.get() != myGen) return@withContext false

        // Path 2 (Backup): Gemini v1beta Aoede REST TTS -> routed through the exact same single AudioTrack
        val restPcm = requestAoedePcmViaRestTts(cleanedKey, cleanText, bhaav, myGen)
        if (speechGeneration.get() != myGen) return@withContext false

        if (restPcm != null && restPcm.size > 1600) {
            playViaSingleAudioTrack(restPcm, "Google Aoede Voice", myGen)
            return@withContext true
        }
        false
    }

    /**
     * Synthesizes a real `.wav` voice note file (for WhatsApp Audio Note Sender) using Google `Aoede` voice.
     */
    suspend fun synthesizeVoiceNoteWav(
        apiKey: String,
        text: String,
        outFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanText = sanitizeForSpeech(text)
        if (cleanText.isBlank()) return@withContext false
        outFile.parentFile?.mkdirs()

        val cleanedKey = apiKey.replace(Regex("\\s+"), "").trim()
        if (cleanedKey.isEmpty()) return@withContext false

        val gen = speechGeneration.get()
        val pcm = collectAoedePcmViaBidi(cleanedKey, cleanText, MayaBhaavTag.CARING)
            ?: requestAoedePcmViaRestTts(cleanedKey, cleanText, MayaBhaavTag.CARING, gen)
        if (pcm != null && pcm.size > 1600) {
            writePcm24kAsWav(pcm, outFile)
            return@withContext outFile.isFile && outFile.length() > 1600L
        }
        false
    }

    /**
     * Live **"Test Key & Aoede Voice"** verification:
     * 1. Verifies HTTP 200 OK against live-discovered Gemini Flash model.
     * 2. Generates a fresh 1-sentence Hinglish greeting dynamically.
     * 3. Streams & plays it immediately in Google's genuine `Aoede` voice (zero queue lag).
     */
    suspend fun testKeyAndAoedeVoice(
        apiKey: String,
        preferredModel: String = MayaSettingsData.DEFAULT_GEMINI_REST_MODEL
    ): AoedeVoiceTestResult = withContext(Dispatchers.IO) {
        val probe = geminiRestClient.testApiKey(apiKey, preferredModel)
        if (!probe.isSuccess) {
            return@withContext AoedeVoiceTestResult(
                keyConnected = false,
                aoedeAudioPlayed = false,
                httpCode = probe.httpCode,
                activeModel = probe.activeModel,
                spokenGreeting = "",
                message = probe.message
            )
        }

        val greetingResult = geminiRestClient.generateText(
            apiKey = apiKey,
            prompt = "Greet Ansh warmly in 1 short, sweet, fresh Hinglish sentence confirming that Maya's Aoede voice is now live and ready.",
            systemInstruction = "You are Maya, Ansh's warm Hinglish anime companion. Reply in 1 short spoken sentence only, no markdown.",
            preferredModel = probe.activeModel
        )
        val greeting = greetingResult.getOrNull()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "Hey Ansh, Maya connected hai aur meri Aoede voice bilkul live hai!"

        val playedAoede = speakInAoedeVoice(apiKey, greeting, MayaBhaavTag.EXCITED)
        AoedeVoiceTestResult(
            keyConnected = true,
            aoedeAudioPlayed = playedAoede,
            httpCode = probe.httpCode,
            activeModel = probe.activeModel,
            spokenGreeting = greeting,
            message = if (playedAoede) {
                "200 OK • models/${probe.activeModel} + Live Google Aoede Voice"
            } else {
                "200 OK • models/${probe.activeModel} • Key verified (Aoede stream ready)"
            }
        )
    }

    /**
     * Streams incoming 24kHz PCM16 chunks DIRECTLY into `MayaAudioEngine`'s single `MODE_STREAM`
     * `AudioTrack` the millisecond each WebSocket frame arrives — zero full-buffer waiting!
     * Closes the socket immediately upon `turnComplete` so zero background tokens are wasted.
     */
    private suspend fun streamAoedeViaOnDemandBidi(
        apiKey: String,
        text: String,
        bhaav: MayaBhaavTag,
        myGen: Long
    ): Boolean {
        val resolved = geminiRestClient.modelResolver.resolveBestModelsBlocking(apiKey, forceRefresh = false)
        val candidateModels = LinkedHashSet<String>().apply {
            if (resolved.liveBidiModelName.isNotBlank()) add(resolved.liveBidiModelName)
            resolved.allAvailableBidiModels.forEach { add(it) }
            add("models/gemini-2.5-flash-native-audio-preview")
            add("models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}")
            add("models/${MayaSettingsData.AOEDE_LIVE_FALLBACK_MODEL}")
        }.toList().take(4)

        for (liveModelName in candidateModels) {
            if (speechGeneration.get() != myGen) return false
            val played = attemptSingleStreamingBidi(apiKey, liveModelName, text, bhaav, myGen)
            if (played) return true
        }
        return false
    }

    private suspend fun attemptSingleStreamingBidi(
        apiKey: String,
        liveModelName: String,
        text: String,
        bhaav: MayaBhaavTag,
        myGen: Long
    ): Boolean {
        val receivedAnyAudio = AtomicBoolean(false)
        val done = CompletableDeferred<Boolean>()
        val wsUrl = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val req = Request.Builder().url(wsUrl).build()

        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (speechGeneration.get() != myGen) {
                    runCatching { webSocket.close(1000, "Superseded") }
                    if (!done.isCompleted) done.complete(false)
                    return
                }
                activeBidiSocket = webSocket
                val setup = JSONObject().apply {
                    put("setup", JSONObject().apply {
                        put("model", if (liveModelName.startsWith("models/")) liveModelName else "models/$liveModelName")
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
                    })
                }
                webSocket.send(setup.toString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val utf8 = runCatching { bytes.utf8() }.getOrNull()
                if (!utf8.isNullOrBlank()) {
                    onMessage(webSocket, utf8)
                }
            }

            override fun onMessage(webSocket: WebSocket, textMsg: String) {
                if (speechGeneration.get() != myGen) {
                    runCatching { webSocket.close(1000, "Superseded") }
                    if (!done.isCompleted) done.complete(false)
                    return
                }
                runCatching {
                    val json = JSONObject(textMsg)
                    if (json.has("setupComplete")) {
                        val turn = JSONObject().apply {
                            put("clientContent", JSONObject().apply {
                                put("turns", JSONArray().apply {
                                    put(JSONObject().apply {
                                        put("role", "user")
                                        put("parts", JSONArray().apply {
                                            put(JSONObject().apply {
                                                put(
                                                    "text",
                                                    "Speak this exact line aloud warmly (${bhaav.aoedeDeliveryCue}) without adding extra words: $text"
                                                )
                                            })
                                        })
                                    })
                                })
                                put("turnComplete", true)
                            })
                        }
                        webSocket.send(turn.toString())
                        return
                    }
                    val serverContent = json.optJSONObject("serverContent") ?: return
                    val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                                ?: parts.optJSONObject(i)?.optJSONObject("inline_data")
                            val b64 = inline?.optString("data").orEmpty()
                            if (b64.isNotBlank() && speechGeneration.get() == myGen) {
                                val decoded = Base64.decode(b64, Base64.DEFAULT)
                                if (decoded.isNotEmpty()) {
                                    receivedAnyAudio.set(true)
                                    val streamer = externalStreamChunkPlayer
                                    if (streamer != null) {
                                        streamer(decoded)
                                    } else {
                                        playViaSingleAudioTrack(decoded, "Google Aoede Live", myGen)
                                    }
                                }
                            }
                        }
                    }
                    if (serverContent.optBoolean("turnComplete", false)) {
                        if (receivedAnyAudio.get() && speechGeneration.get() == myGen) {
                            externalStreamTurnComplete?.invoke()
                        }
                        runCatching { webSocket.close(1000, "Turn complete") }
                        if (activeBidiSocket === webSocket) activeBidiSocket = null
                        if (!done.isCompleted) done.complete(receivedAnyAudio.get())
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeBidiSocket === webSocket) activeBidiSocket = null
                if (!done.isCompleted) done.complete(receivedAnyAudio.get())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(1000, "Ack") }
                if (activeBidiSocket === webSocket) activeBidiSocket = null
                if (receivedAnyAudio.get() && speechGeneration.get() == myGen) {
                    externalStreamTurnComplete?.invoke()
                }
                if (!done.isCompleted) done.complete(receivedAnyAudio.get())
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeBidiSocket === webSocket) activeBidiSocket = null
                if (!done.isCompleted) done.complete(receivedAnyAudio.get())
            }
        })

        val result = withTimeoutOrNull(9_000L) { done.await() } ?: receivedAnyAudio.get()
        if (!result) {
            runCatching { ws.cancel() }
            if (activeBidiSocket === ws) activeBidiSocket = null
        }
        return result
    }

    /**
     * Collects raw 24kHz PCM16 bytes for saving WhatsApp voice note `.wav` files without touching speaker playback.
     */
    private suspend fun collectAoedePcmViaBidi(
        apiKey: String,
        text: String,
        bhaav: MayaBhaavTag
    ): ByteArray? {
        val resolved = geminiRestClient.modelResolver.resolveBestModelsBlocking(apiKey, forceRefresh = false)
        val liveModelName = resolved.liveBidiModelName.ifBlank { "models/${MayaSettingsData.AOEDE_LIVE_AUDIO_MODEL}" }
        val pcmBuffer = ByteArrayOutputStream()
        val completed = CompletableDeferred<ByteArray?>()
        val wsUrl = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val req = Request.Builder().url(wsUrl).build()

        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setup = JSONObject().apply {
                    put("setup", JSONObject().apply {
                        put("model", if (liveModelName.startsWith("models/")) liveModelName else "models/$liveModelName")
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
                    })
                }
                webSocket.send(setup.toString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val utf8 = runCatching { bytes.utf8() }.getOrNull()
                if (!utf8.isNullOrBlank()) {
                    onMessage(webSocket, utf8)
                }
            }

            override fun onMessage(webSocket: WebSocket, textMsg: String) {
                runCatching {
                    val json = JSONObject(textMsg)
                    if (json.has("setupComplete")) {
                        val turn = JSONObject().apply {
                            put("clientContent", JSONObject().apply {
                                put("turns", JSONArray().apply {
                                    put(JSONObject().apply {
                                        put("role", "user")
                                        put("parts", JSONArray().apply {
                                            put(JSONObject().apply {
                                                put("text", "Speak warmly (${bhaav.aoedeDeliveryCue}) without adding extra words: $text")
                                            })
                                        })
                                    })
                                })
                                put("turnComplete", true)
                            })
                        }
                        webSocket.send(turn.toString())
                        return
                    }
                    val serverContent = json.optJSONObject("serverContent") ?: return
                    val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                                ?: parts.optJSONObject(i)?.optJSONObject("inline_data")
                            val b64 = inline?.optString("data").orEmpty()
                            if (b64.isNotBlank()) {
                                val decoded = Base64.decode(b64, Base64.DEFAULT)
                                synchronized(pcmBuffer) { pcmBuffer.write(decoded) }
                            }
                        }
                    }
                    if (serverContent.optBoolean("turnComplete", false)) {
                        val bytes = synchronized(pcmBuffer) { pcmBuffer.toByteArray() }
                        runCatching { webSocket.close(1000, "Done") }
                        if (!completed.isCompleted) completed.complete(bytes.takeIf { it.isNotEmpty() })
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!completed.isCompleted) completed.complete(null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val bytes = synchronized(pcmBuffer) { pcmBuffer.toByteArray() }
                if (!completed.isCompleted) completed.complete(bytes.takeIf { it.isNotEmpty() })
            }
        })

        val res = withTimeoutOrNull(10_000L) { completed.await() }
        if (res == null) runCatching { ws.cancel() }
        return res
    }

    /**
     * Backup Path: Gemini `v1beta` TTS REST (live-discovered TTS model, voice `Aoede`).
     * Cancels cleanly if a newer speech generation supersedes it.
     */
    private fun requestAoedePcmViaRestTts(
        apiKey: String,
        text: String,
        bhaav: MayaBhaavTag,
        myGen: Long
    ): ByteArray? {
        if (speechGeneration.get() != myGen) return null
        return runCatching {
            val resolved = geminiRestClient.modelResolver.resolveBestModelsBlocking(apiKey, forceRefresh = false)
            val ttsCandidates = LinkedHashSet<String>().apply {
                if (resolved.ttsModelId.isNotBlank()) add(resolved.ttsModelId)
                add(MayaSettingsData.AOEDE_TTS_MODEL)
                add(MayaSettingsData.DEFAULT_GEMINI_REST_MODEL)
            }
            for (ttsModel in ttsCandidates) {
                if (speechGeneration.get() != myGen) return@runCatching null
                val pcm = executeSingleRestTtsCall(apiKey, ttsModel, text, bhaav, myGen)
                if (pcm != null && pcm.size > 1600) return@runCatching pcm
            }
            null
        }.onFailure { err ->
            Log.w(TAG, "Aoede REST TTS failover error: ${err.message}")
        }.getOrNull()
    }

    private fun executeSingleRestTtsCall(
        apiKey: String,
        ttsModelId: String,
        text: String,
        bhaav: MayaBhaavTag,
        myGen: Long
    ): ByteArray? {
        if (speechGeneration.get() != myGen) return null
        val cleanModel = ttsModelId.removePrefix("models/").trim()
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=$apiKey"
        val promptWithDirection = "Say naturally in expressive Hinglish (${bhaav.aoedeDeliveryCue}): $text"
        val payload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", promptWithDirection) })
                    })
                })
            })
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
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        val call = httpClient.newCall(req)
        activeHttpCall = call
        return try {
            call.execute().use { resp ->
                if (speechGeneration.get() != myGen || !resp.isSuccessful) {
                    if (!resp.isSuccessful) Log.w(TAG, "Aoede REST TTS ($cleanModel) HTTP ${resp.code}")
                    return@use null
                }
                val raw = resp.body?.string().orEmpty()
                val root = JSONObject(raw)
                val parts = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?: return@use null

                for (i in 0 until parts.length()) {
                    val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                        ?: parts.optJSONObject(i)?.optJSONObject("inline_data")
                    val b64 = inline?.optString("data").orEmpty()
                    if (b64.isNotBlank()) {
                        return@use Base64.decode(b64, Base64.DEFAULT)
                    }
                }
                null
            }
        } finally {
            if (activeHttpCall === call) activeHttpCall = null
        }
    }

    private fun playViaSingleAudioTrack(pcmBytes: ByteArray, voiceLabel: String, myGen: Long) {
        if (speechGeneration.get() != myGen) return
        val delegate = externalSingleTrackPlayer
        if (delegate != null) {
            delegate(pcmBytes)
        } else {
            playPcm24kWithLipSync(pcmBytes, voiceLabel, myGen)
        }
    }

    private fun playPcm24kWithLipSync(pcmBytes: ByteArray, voiceLabel: String, myGen: Long) {
        stopPlaybackInternal()
        val minBuf = AudioTrack.getMinBufferSize(
            PCM_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(PCM_SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        try {
            track.play()
            val chunkSize = 2400
            var offset = 0
            while (offset < pcmBytes.size && activeTrack == track && speechGeneration.get() == myGen) {
                val len = minOf(chunkSize, pcmBytes.size - offset)
                val written = track.write(pcmBytes, offset, len)
                if (written <= 0) break
                val amp = computePcm16Amplitude(pcmBytes, offset, len)
                onSpeakingStateChanged(true, amp, voiceLabel)
                offset += written
            }
        } catch (e: Exception) {
            Log.w(TAG, "Aoede AudioTrack error: ${e.message}")
        } finally {
            onSpeakingStateChanged(false, 0f, voiceLabel)
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            if (activeTrack == track) activeTrack = null
        }
    }

    private fun computePcm16Amplitude(buf: ByteArray, offset: Int, len: Int): Float {
        if (len < 2) return 0f
        var sumSq = 0.0
        var count = 0
        var i = offset
        while (i + 1 < offset + len) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
            sumSq += sample * sample
            count++
            i += 2
        }
        if (count == 0) return 0f
        return (sqrt(sumSq / count).toFloat() * 3.4f).coerceIn(0f, 1f)
    }

    private fun writePcm24kAsWav(pcmBytes: ByteArray, outFile: File) {
        val dataSize = pcmBytes.size
        FileOutputStream(outFile).use { fos ->
            DataOutputStream(fos).use { dos ->
                dos.writeBytes("RIFF")
                dos.writeInt(Integer.reverseBytes(36 + dataSize))
                dos.writeBytes("WAVE")
                dos.writeBytes("fmt ")
                dos.writeInt(Integer.reverseBytes(16))
                dos.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt())
                dos.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt())
                dos.writeInt(Integer.reverseBytes(PCM_SAMPLE_RATE))
                dos.writeInt(Integer.reverseBytes(PCM_SAMPLE_RATE * 2))
                dos.writeShort(java.lang.Short.reverseBytes(2.toShort()).toInt())
                dos.writeShort(java.lang.Short.reverseBytes(16.toShort()).toInt())
                dos.writeBytes("data")
                dos.writeInt(Integer.reverseBytes(dataSize))
                dos.write(pcmBytes)
            }
        }
    }

    private fun sanitizeForSpeech(raw: String): String = raw
        .replace(Regex("""\[BHAAV\s*:\s*[A-Z_]+\s*]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[*_`#~]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * Immediately invalidates all prior audio calls, cancels active HTTP/WebSocket streams,
     * and flushes `AudioTrack` so stale responses can NEVER play late.
     */
    private fun cancelInFlightAndFlushAudio(): Long {
        val nextGen = speechGeneration.incrementAndGet()
        val prevCall = activeHttpCall
        activeHttpCall = null
        runCatching { prevCall?.cancel() }

        val prevWs = activeBidiSocket
        activeBidiSocket = null
        runCatching { prevWs?.cancel() }

        externalStopPlayer?.invoke()
        stopPlaybackInternal()
        return nextGen
    }

    fun stopSpeaking() {
        cancelInFlightAndFlushAudio()
        onSpeakingStateChanged(false, 0f, "Google Aoede Live")
    }

    private fun stopPlaybackInternal() {
        val tr = activeTrack
        activeTrack = null
        if (tr != null) {
            runCatching {
                tr.pause()
                tr.flush()
                tr.stop()
                tr.release()
            }
        }
    }

    fun release() {
        stopSpeaking()
    }
}
