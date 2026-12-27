package com.example.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.example.data.MayaWorkspaceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class ColabBridgeStatus {
    UNKNOWN,
    CHECKING,
    READY,
    UNAVAILABLE
}

enum class ColabFallbackDecision {
    NONE,
    SKIPPED,
    GITHUB_ACTIONS_CPU
}

data class ColabBridgeState(
    val status: ColabBridgeStatus = ColabBridgeStatus.UNKNOWN,
    val colabUrl: String = "",
    val gpuInfo: String = "",
    val lastError: String = "",
    val lastCheckedAtMs: Long = 0L,
    val awaitingFallbackDecision: Boolean = false,
    val lastFallbackDecision: ColabFallbackDecision = ColabFallbackDecision.NONE,
    val userPromptMessage: String? = null
) {
    val isReady: Boolean get() = status == ColabBridgeStatus.READY && colabUrl.isNotBlank()
}

data class ColabTaskResult(
    val success: Boolean,
    val httpCode: Int = 0,
    val responseBody: String = "",
    val fallbackPromptShown: Boolean = false,
    val message: String
)

/**
 * Live Google Colab GPU Bridge Client for Maya AI.
 *
 * Guarantees:
 * 1. Stores ONLY the permanent GitHub raw config URL (`server.json`) — never hardcodes
 *    a temporary Cloudflare tunnel URL.
 * 2. Fetches `server.json` on app startup AND whenever internet reconnects, reads `colab_url`,
 *    and silently calls `GET {colab_url}/health`.
 * 3. Never starts any video generation automatically on connect — only verifies health and
 *    marks Colab as READY in memory.
 * 4. Sends video generation / voice cloning / editing POST requests to `{colab_url}/generate-video`.
 * 5. On empty `server.json` or `/health` failure/timeout, never crashes or silently fails:
 *    invokes `onNotifyUser` with the exact Hinglish fallback prompt and awaits verbal choice.
 */
class ColabGpuBridgeClient(
    private val configUrl: String = SERVER_CONFIG_URL,
    private val client: OkHttpClient = defaultClient(),
    private val allowLocalTestHost: Boolean = false,
    private val onNotifyUser: (String) -> Unit = {}
) {
    companion object {
        private const val TAG = "ColabGpuBridgeClient"

        /** ONLY permanent config endpoint stored in the app — never hardcode temporary tunnel URLs. */
        const val SERVER_CONFIG_URL =
            "https://raw.githubusercontent.com/anshsingh88640-sketch/Maya-hai-lel/main/server.json"

        /** Exact spoken & displayed fallback prompt when Colab is unavailable. */
        const val COLAB_UNAVAILABLE_PROMPT =
            "Google Colab abhi kaam nahi kar raha hai. Chhod doon, ya GitHub Actions (CPU mode) par try karoon?"

        private const val ALERT_COOLDOWN_MS = 60_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        @Volatile
        private var instance: ColabGpuBridgeClient? = null

        fun getInstance(onNotifyUser: (String) -> Unit = {}): ColabGpuBridgeClient {
            return instance ?: synchronized(this) {
                instance ?: ColabGpuBridgeClient(onNotifyUser = onNotifyUser).also { instance = it }
            }
        }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()

        internal fun validateHttpsUrl(rawUrl: String, allowLocalTestHost: Boolean): Result<String> {
            val clean = rawUrl.trim().trimEnd('/')
            if (clean.isEmpty()) {
                return Result.failure(IllegalArgumentException("colab_url is empty."))
            }
            val uri = runCatching { URI(clean) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid colab_url syntax."))
            val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
            if (scheme != "https" && !(allowLocalTestHost && scheme == "http")) {
                return Result.failure(IllegalArgumentException("Only HTTPS URLs are permitted for Colab bridge."))
            }
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (host.isBlank()) {
                return Result.failure(IllegalArgumentException("colab_url is missing host."))
            }
            if (!allowLocalTestHost) {
                val isPrivateLiteral = host == "localhost" || host == "127.0.0.1" || host == "0.0.0.0" ||
                    host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")
                if (isPrivateLiteral) {
                    return Result.failure(IllegalArgumentException("Private/loopback host blocked."))
                }
                val resolved = runCatching { InetAddress.getByName(host) }.getOrNull()
                if (resolved != null && (resolved.isLoopbackAddress || resolved.isSiteLocalAddress || resolved.isLinkLocalAddress || resolved.isAnyLocalAddress)) {
                    return Result.failure(IllegalArgumentException("Private/loopback IP blocked."))
                }
            }
            return Result.success(clean)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ColabBridgeState())
    val state: StateFlow<ColabBridgeState> = _state.asStateFlow()

    private val initialized = AtomicBoolean(false)
    private val checkInFlight = AtomicBoolean(false)
    @Volatile
    private var lastAlertShownAtMs: Long = 0L
    @Volatile
    private var activeNetworkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var activeConnectivityManager: ConnectivityManager? = null

    /**
     * Call once from `MayaApplication.onCreate()` (or `MainActivity.onCreate()`).
     * Registers a network reconnect listener and performs a non-blocking startup health check.
     * Does NOT start any video generation automatically.
     */
    fun initialize(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        registerReconnectCallback(appContext)
        scope.launch {
            refreshHealth(notifyOnFailure = true, forceNotify = false)
        }
    }

    private fun registerReconnectCallback(appContext: Context) {
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    // Silently re-read server.json and verify /health when internet reconnects.
                    // Never starts any video generation automatically.
                    scope.launch {
                        refreshHealth(notifyOnFailure = false, forceNotify = false)
                    }
                }
            }
            cm.registerNetworkCallback(request, callback)
            activeConnectivityManager = cm
            activeNetworkCallback = callback
        }.onFailure { err ->
            Log.w(TAG, "NetworkCallback unavailable: ${err.message}")
        }
    }

    fun release() {
        runCatching {
            val cb = activeNetworkCallback
            if (cb != null) {
                activeConnectivityManager?.unregisterNetworkCallback(cb)
            }
        }
        activeNetworkCallback = null
        activeConnectivityManager = null
    }

    /**
     * Fetches `server.json` from the permanent GitHub raw endpoint, extracts `colab_url`,
     * and calls `GET {colab_url}/health`. Marks Colab as READY in memory only.
     */
    suspend fun refreshHealth(
        notifyOnFailure: Boolean = true,
        forceNotify: Boolean = false
    ): ColabBridgeState = withContext(Dispatchers.IO) {
        if (!checkInFlight.compareAndSet(false, true)) {
            return@withContext _state.value
        }
        try {
            val previousStatus = _state.value.status
            _state.update { it.copy(status = ColabBridgeStatus.CHECKING) }

            val colabUrl = fetchColabUrlFromConfig().getOrElse { err ->
                return@withContext markUnavailable(
                    error = err.message ?: "server.json missing colab_url.",
                    notify = notifyOnFailure && (forceNotify || previousStatus != ColabBridgeStatus.UNAVAILABLE)
                )
            }

            val healthReq = Request.Builder()
                .url("$colabUrl/health")
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", "MayaAI-ColabBridge/1.0")
                .build()

            val healthOutcome = runCatching {
                client.newCall(healthReq).execute().use { resp ->
                    val body = MayaWorkspaceManager.redactSecrets(resp.body?.string().orEmpty()).take(1_000)
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Colab /health returned HTTP ${resp.code}.")
                    }
                    val gpuLabel = runCatching {
                        val json = JSONObject(body)
                        val gpu = json.opt("gpu")
                        when (gpu) {
                            is JSONObject -> gpu.optString("name", "GPU")
                            is String -> gpu
                            else -> ""
                        }
                    }.getOrDefault("")
                    gpuLabel
                }
            }

            healthOutcome.fold(
                onSuccess = { gpuLabel ->
                    val readyState = ColabBridgeState(
                        status = ColabBridgeStatus.READY,
                        colabUrl = colabUrl,
                        gpuInfo = gpuLabel,
                        lastError = "",
                        lastCheckedAtMs = System.currentTimeMillis(),
                        awaitingFallbackDecision = false,
                        userPromptMessage = null
                    )
                    _state.value = readyState
                    readyState
                },
                onFailure = { err ->
                    markUnavailable(
                        error = MayaWorkspaceManager.redactSecrets(err.message ?: err.javaClass.simpleName),
                        notify = notifyOnFailure && (forceNotify || previousStatus != ColabBridgeStatus.UNAVAILABLE)
                    )
                }
            )
        } finally {
            checkInFlight.set(false)
        }
    }

    /**
     * Dispatches a video generation, voice cloning, or editing task to `POST {colab_url}/generate-video`.
     * Never crashes or silently fails if Colab is offline — speaks & shows the exact Hinglish
     * fallback prompt and waits for the user's verbal choice.
     */
    suspend fun generateVideo(
        taskType: String,
        promptOrScript: String,
        options: JSONObject = JSONObject()
    ): ColabTaskResult = withContext(Dispatchers.IO) {
        var current = _state.value
        if (!current.isReady) {
            current = refreshHealth(notifyOnFailure = true, forceNotify = true)
        }
        if (!current.isReady) {
            return@withContext ColabTaskResult(
                success = false,
                fallbackPromptShown = true,
                message = COLAB_UNAVAILABLE_PROMPT
            )
        }

        val payload = JSONObject()
            .put("task_type", taskType.trim().ifBlank { "video_generation" })
            .put("script", promptOrScript.trim())
            .put("options", options)
            .put("auto_upload", false)
            .put("source", "maya_android")

        val req = Request.Builder()
            .url("${current.colabUrl}/generate-video")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("User-Agent", "MayaAI-ColabBridge/1.0")
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                val body = MayaWorkspaceManager.redactSecrets(resp.body?.string().orEmpty()).take(4_000)
                if (!resp.isSuccessful) {
                    markUnavailable(error = "POST /generate-video HTTP ${resp.code}", notify = true)
                    return@withContext ColabTaskResult(
                        success = false,
                        httpCode = resp.code,
                        responseBody = body,
                        fallbackPromptShown = true,
                        message = COLAB_UNAVAILABLE_PROMPT
                    )
                }
                ColabTaskResult(
                    success = true,
                    httpCode = resp.code,
                    responseBody = body,
                    fallbackPromptShown = false,
                    message = "Colab GPU par task start ho gaya hai ✓"
                )
            }
        }.getOrElse { err ->
            markUnavailable(
                error = MayaWorkspaceManager.redactSecrets(err.message ?: err.javaClass.simpleName),
                notify = true
            )
            ColabTaskResult(
                success = false,
                fallbackPromptShown = true,
                message = COLAB_UNAVAILABLE_PROMPT
            )
        }
    }

    /**
     * Parses the user's verbal choice after the unavailable prompt:
     * - "Chhod doon / Skip / Cancel" -> SKIPPED
     * - "GitHub Actions / CPU mode / Try karo" -> GITHUB_ACTIONS_CPU
     */
    fun handleVerbalFallbackChoice(utterance: String): ColabFallbackDecision {
        val text = utterance.lowercase(Locale.ROOT).trim()
        val decision = when {
            text.contains("github") || text.contains("cpu") || text.contains("action") ||
                text.contains("try") || text.contains("haan") || text.contains("yes") ->
                ColabFallbackDecision.GITHUB_ACTIONS_CPU
            text.contains("chhod") || text.contains("skip") || text.contains("cancel") ||
                text.contains("nahi") || text.contains("no") || text.contains("leave") ->
                ColabFallbackDecision.SKIPPED
            else -> ColabFallbackDecision.NONE
        }
        if (decision != ColabFallbackDecision.NONE) {
            _state.update {
                it.copy(
                    awaitingFallbackDecision = false,
                    lastFallbackDecision = decision
                )
            }
        }
        return decision
    }

    private fun fetchColabUrlFromConfig(): Result<String> {
        val validConfig = validateHttpsUrl(configUrl, allowLocalTestHost)
            .getOrElse { return Result.failure(it) }
        val req = Request.Builder()
            .url(validConfig)
            .get()
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "MayaAI-ColabBridge/1.0")
            .build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("server.json returned HTTP ${resp.code}.")
                }
                val raw = resp.body?.string().orEmpty().trim()
                if (raw.isEmpty()) {
                    throw IllegalStateException("server.json is empty.")
                }
                val json = JSONObject(raw)
                val colabUrl = json.optString("colab_url", "").trim()
                if (colabUrl.isEmpty()) {
                    throw IllegalStateException("server.json has empty colab_url.")
                }
                validateHttpsUrl(colabUrl, allowLocalTestHost).getOrThrow()
            }
        }
    }

    private fun markUnavailable(error: String, notify: Boolean): ColabBridgeState {
        val now = System.currentTimeMillis()
        val shouldEmit = notify && (now - lastAlertShownAtMs >= ALERT_COOLDOWN_MS || lastAlertShownAtMs == 0L)
        if (shouldEmit) {
            lastAlertShownAtMs = now
        }
        val next = ColabBridgeState(
            status = ColabBridgeStatus.UNAVAILABLE,
            colabUrl = "",
            gpuInfo = "",
            lastError = error,
            lastCheckedAtMs = now,
            awaitingFallbackDecision = shouldEmit || _state.value.awaitingFallbackDecision,
            userPromptMessage = if (shouldEmit) COLAB_UNAVAILABLE_PROMPT else _state.value.userPromptMessage
        )
        _state.value = next
        if (shouldEmit) {
            runCatching { onNotifyUser(COLAB_UNAVAILABLE_PROMPT) }
        }
        return next
    }
}
