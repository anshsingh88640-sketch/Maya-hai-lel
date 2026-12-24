package com.example.integrations

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

enum class IntegrationAuthType(val label: String) {
    NO_KEY("Free • No Key"),
    API_KEY("API Key"),
    OAUTH_2("OAuth 2.0"),
    NATIVE_LOCAL("Native / On-Device")
}

enum class IntegrationHealthStatus(val label: String) {
    CONNECTED("Connected"),
    READY_LOCAL("Ready (Local)"),
    NOT_CONFIGURED("Not Configured"),
    AUTH_FAILED("Auth Failed"),
    RATE_LIMITED("Rate Limited"),
    OFFLINE_ERROR("Error / Offline"),
    DISABLED("Disabled")
}

data class ManagedIntegration(
    val id: String,
    val provider: String,
    val name: String,
    val category: String,
    val authType: IntegrationAuthType,
    val docsUrl: String,
    val rateLimitNote: String,
    val licenseNote: String,
    val isOptional: Boolean = true,
    val enabled: Boolean = true,
    val status: IntegrationHealthStatus = IntegrationHealthStatus.NOT_CONFIGURED,
    val lastTestedAtMs: Long = 0L,
    val quotaStatus: String = "Standard",
    val lastError: String = ""
)

data class DiscoveredApiEntry(
    val name: String,
    val provider: String,
    val category: String,
    val authType: IntegrationAuthType,
    val docsUrl: String,
    val freeTierSummary: String,
    val licenseNote: String,
    val vettedSafe: Boolean,
    val warningNote: String = ""
)

data class YouTubeSetupWizardState(
    val hasOAuthClientId: Boolean = false,
    val hasAccessToken: Boolean = false,
    val hasYouTubeApiKey: Boolean = false,
    val dataApiStatus: IntegrationHealthStatus = IntegrationHealthStatus.NOT_CONFIGURED,
    val analyticsApiStatus: IntegrationHealthStatus = IntegrationHealthStatus.NOT_CONFIGURED,
    val lastWizardNote: String = "Optional — Maya works fully even if YouTube is never connected.",
    val channelTitle: String = ""
)

/**
 * Self-Connecting API Discovery, Integration & Optional YouTube Setup Manager.
 *
 * Security & honesty invariants:
 * - Zero hardcoded API keys or secrets.
 * - Uses strict HTTPS allowlisted endpoints for live health tests (prevents SSRF).
 * - Never claims an API or YouTube account is connected when auth fails or credentials are missing.
 * - Stores YouTube OAuth client ID / token strictly inside encrypted preferences.
 */
class ApiIntegrationManager(
    private val context: Context,
    private val prefsRepo: SecurePreferencesRepository,
    private val httpClient: OkHttpClient = defaultClient()
) {
    companion object {
        private const val META_PREFS = "maya_api_integration_meta"
        private const val KEY_META_JSON = "meta_json"

        // Official trusted setup URLs for optional YouTube OAuth 2.0 wizard
        const val GOOGLE_CLOUD_CONSOLE_URL = "https://console.cloud.google.com/apis/library/youtube.googleapis.com"
        const val GOOGLE_YT_ANALYTICS_API_URL = "https://console.cloud.google.com/apis/library/youtubeanalytics.googleapis.com"
        const val GOOGLE_OAUTH_CONSENT_URL = "https://console.cloud.google.com/apis/credentials/consent"

        private val ALLOWED_TEST_HOSTS = setOf(
            "api.open-meteo.com",
            "en.wikipedia.org",
            "api.duckduckgo.com",
            "generativelanguage.googleapis.com",
            "api.groq.com",
            "openrouter.ai",
            "router.huggingface.co",
            "api.github.com",
            "www.googleapis.com"
        )

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        val trustedDiscoveryCatalog: List<DiscoveredApiEntry> = listOf(
            DiscoveredApiEntry(
                name = "Open-Meteo Weather",
                provider = "Open-Meteo",
                category = "Weather & Briefing",
                authType = IntegrationAuthType.NO_KEY,
                docsUrl = "https://open-meteo.com/en/docs",
                freeTierSummary = "Free non-commercial access • No API key needed",
                licenseNote = "CC BY 4.0",
                vettedSafe = true
            ),
            DiscoveredApiEntry(
                name = "Wikimedia REST Summary",
                provider = "Wikipedia",
                category = "Public Research",
                authType = IntegrationAuthType.NO_KEY,
                docsUrl = "https://en.wikipedia.org/api/rest_v1/",
                freeTierSummary = "Free public summaries • Polite User-Agent",
                licenseNote = "CC BY-SA 4.0",
                vettedSafe = true
            ),
            DiscoveredApiEntry(
                name = "DuckDuckGo Instant Answer",
                provider = "DuckDuckGo",
                category = "Web Lookup",
                authType = IntegrationAuthType.NO_KEY,
                docsUrl = "https://duckduckgo.com/api",
                freeTierSummary = "Free instant topic answers • No tracking",
                licenseNote = "Public API",
                vettedSafe = true
            ),
            DiscoveredApiEntry(
                name = "YouTube Data API v3",
                provider = "Google",
                category = "Creator Studio",
                authType = IntegrationAuthType.OAUTH_2,
                docsUrl = "https://developers.google.com/youtube/v3",
                freeTierSummary = "10,000 quota units/day free • Requires Google Cloud OAuth",
                licenseNote = "Google APIs ToS",
                vettedSafe = true
            ),
            DiscoveredApiEntry(
                name = "YouTube Analytics API",
                provider = "Google",
                category = "Creator Analytics",
                authType = IntegrationAuthType.OAUTH_2,
                docsUrl = "https://developers.google.com/youtube/analytics",
                freeTierSummary = "Requires OAuth 2.0 channel owner approval",
                licenseNote = "Google APIs ToS",
                vettedSafe = true
            ),
            DiscoveredApiEntry(
                name = "Google Gemini API",
                provider = "Google",
                category = "Core AI & Live Voice",
                authType = IntegrationAuthType.API_KEY,
                docsUrl = "https://ai.google.dev/gemini-api/docs",
                freeTierSummary = "Free tier + paid upgrade • Supports Live Aoede voice",
                licenseNote = "Google Gemini ToS",
                vettedSafe = true
            ),
            DiscoveredApiEntry(
                name = "Legacy Unverified Scraper Endpoint",
                provider = "Unknown Third-Party",
                category = "Rejected",
                authType = IntegrationAuthType.NO_KEY,
                docsUrl = "",
                freeTierSummary = "Rejected automatically",
                licenseNote = "Unverified / Missing License",
                vettedSafe = false,
                warningNote = "Blocked: suspicious or unverified third-party source."
            )
        )
    }

    private val metaPrefs = context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)

    private val _integrations = MutableStateFlow<List<ManagedIntegration>>(emptyList())
    val integrations: StateFlow<List<ManagedIntegration>> = _integrations.asStateFlow()

    private val _youtubeWizard = MutableStateFlow(YouTubeSetupWizardState())
    val youtubeWizard: StateFlow<YouTubeSetupWizardState> = _youtubeWizard.asStateFlow()

    init {
        refreshFromStoredState()
    }

    fun refreshFromStoredState() {
        val meta = readMetaJson()
        val settings = prefsRepo.readSync()
        val removedIds = meta.optJSONObject("removed")?.let { obj ->
            obj.keys().asSequence().filter { obj.optBoolean(it, false) }.toSet()
        }.orEmpty()

        val defaults = listOf(
            baseEntry("gemini", "Google", "Google Gemini (Live + Chat)", "Core AI", IntegrationAuthType.API_KEY,
                "https://ai.google.dev/gemini-api/docs", "Multi-slot (${prefsRepo.getGeminiKeyPool().size}/5)", "Google APIs ToS", optional = false,
                defaultStatus = if (prefsRepo.getGeminiKeyPool().isNotEmpty()) IntegrationHealthStatus.CONNECTED else IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("groq", "Groq", "Groq Fast LLM Fallback", "AI Fallback", IntegrationAuthType.API_KEY,
                "https://console.groq.com/docs", "Multi-slot (${prefsRepo.getGroqKeyPool().size}/2)", "Groq Terms",
                defaultStatus = if (prefsRepo.getGroqKeyPool().isNotEmpty()) IntegrationHealthStatus.CONNECTED else IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("openrouter", "OpenRouter", "OpenRouter Coding & Reasoning", "AI Fallback", IntegrationAuthType.API_KEY,
                "https://openrouter.ai/docs", "Multi-slot (${prefsRepo.getOpenRouterKeyPool().size}/2)", "OpenRouter ToS",
                defaultStatus = if (prefsRepo.getOpenRouterKeyPool().isNotEmpty()) IntegrationHealthStatus.CONNECTED else IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("huggingface", "Hugging Face", "Hugging Face Inference Router", "AI Fallback", IntegrationAuthType.API_KEY,
                "https://huggingface.co/docs", "Slot (${prefsRepo.getHuggingFaceKeyPool().size}/1)", "HF ToS",
                defaultStatus = if (prefsRepo.getHuggingFaceKeyPool().isNotEmpty()) IntegrationHealthStatus.CONNECTED else IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("github", "GitHub", "GitHub REST API (Optional)", "Developer", IntegrationAuthType.API_KEY,
                "https://docs.github.com/rest", "60 req/hr unauth • 5k/hr auth", "GitHub ToS",
                defaultStatus = if (settings.hasGitHubToken) IntegrationHealthStatus.CONNECTED else IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("open_meteo", "Open-Meteo", "Open-Meteo Weather API", "Weather", IntegrationAuthType.NO_KEY,
                "https://open-meteo.com/en/docs", "Free • No key", "CC BY 4.0",
                defaultStatus = IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("wikimedia", "Wikipedia", "Wikimedia Research API", "Research", IntegrationAuthType.NO_KEY,
                "https://en.wikipedia.org/api/rest_v1/", "Free • No key", "CC BY-SA 4.0",
                defaultStatus = IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("duckduckgo", "DuckDuckGo", "DuckDuckGo Instant Answer", "Web Lookup", IntegrationAuthType.NO_KEY,
                "https://duckduckgo.com/api", "Free • No key", "Public API",
                defaultStatus = IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("android_native", "Android OS", "Android Native APIs", "Device", IntegrationAuthType.NATIVE_LOCAL,
                "https://developer.android.com", "On-device permissions", "Apache 2.0", optional = false,
                defaultStatus = IntegrationHealthStatus.READY_LOCAL),
            baseEntry("local_docs", "Maya Local", "Local PDF & Doc Processing", "Documents", IntegrationAuthType.NATIVE_LOCAL,
                "https://pdfbox.apache.org", "100% offline", "Apache 2.0", optional = false,
                defaultStatus = IntegrationHealthStatus.READY_LOCAL),
            baseEntry("youtube_data", "Google", "YouTube Data API v3", "Creator (Optional)", IntegrationAuthType.OAUTH_2,
                "https://developers.google.com/youtube/v3", "10,000 units/day free", "Google APIs ToS",
                defaultStatus = IntegrationHealthStatus.NOT_CONFIGURED),
            baseEntry("youtube_analytics", "Google", "YouTube Analytics API", "Creator (Optional)", IntegrationAuthType.OAUTH_2,
                "https://developers.google.com/youtube/analytics", "OAuth 2.0 channel owner", "Google APIs ToS",
                defaultStatus = IntegrationHealthStatus.NOT_CONFIGURED)
        )

        val entries = defaults
            .filterNot { it.id in removedIds }
            .map { base ->
                val obj = meta.optJSONObject(base.id)
                if (obj == null) base
                else {
                    val savedStatus = runCatching {
                        IntegrationHealthStatus.valueOf(obj.optString("status", base.status.name))
                    }.getOrDefault(base.status)
                    val enabled = obj.optBoolean("enabled", true)
                    base.copy(
                        enabled = enabled,
                        status = if (!enabled) IntegrationHealthStatus.DISABLED else savedStatus,
                        lastTestedAtMs = obj.optLong("lastTestedAtMs", 0L),
                        quotaStatus = obj.optString("quotaStatus", base.quotaStatus),
                        lastError = obj.optString("lastError", "")
                    )
                }
            }

        _integrations.value = entries
        val ytClientId = prefsRepo.getEncryptedCustomSecret("yt_oauth_client_id")
        val ytToken = prefsRepo.getEncryptedCustomSecret("yt_oauth_access_token")
        val ytKey = prefsRepo.getEncryptedCustomSecret("yt_data_api_key")
        val dataEntry = entries.firstOrNull { it.id == "youtube_data" }
        val analyticsEntry = entries.firstOrNull { it.id == "youtube_analytics" }
        _youtubeWizard.value = _youtubeWizard.value.copy(
            hasOAuthClientId = ytClientId.isNotBlank(),
            hasAccessToken = ytToken.isNotBlank(),
            hasYouTubeApiKey = ytKey.isNotBlank(),
            dataApiStatus = dataEntry?.status ?: IntegrationHealthStatus.NOT_CONFIGURED,
            analyticsApiStatus = analyticsEntry?.status ?: IntegrationHealthStatus.NOT_CONFIGURED
        )
    }

    fun setIntegrationEnabled(id: String, enabled: Boolean) {
        val meta = readMetaJson()
        val obj = meta.optJSONObject(id) ?: JSONObject()
        obj.put("enabled", enabled)
        if (!enabled) obj.put("status", IntegrationHealthStatus.DISABLED.name)
        meta.put(id, obj)
        saveMetaJson(meta)
        refreshFromStoredState()
    }

    fun disconnectIntegration(id: String) {
        if (id == "youtube_data" || id == "youtube_analytics") {
            prefsRepo.saveEncryptedCustomSecret("yt_oauth_access_token", "")
        }
        val meta = readMetaJson()
        val obj = meta.optJSONObject(id) ?: JSONObject()
        obj.put("status", IntegrationHealthStatus.NOT_CONFIGURED.name)
        obj.put("lastError", "Disconnected by user.")
        meta.put(id, obj)
        saveMetaJson(meta)
        refreshFromStoredState()
    }

    fun removeOptionalIntegration(id: String) {
        val target = _integrations.value.firstOrNull { it.id == id } ?: return
        if (!target.isOptional) return
        val meta = readMetaJson()
        val removed = meta.optJSONObject("removed") ?: JSONObject()
        removed.put(id, true)
        meta.put("removed", removed)
        saveMetaJson(meta)
        refreshFromStoredState()
    }

    fun restoreRemovedIntegrations() {
        val meta = readMetaJson()
        meta.remove("removed")
        saveMetaJson(meta)
        refreshFromStoredState()
    }

    fun saveYouTubeCredentials(oauthClientId: String, oauthAccessToken: String, optionalApiKey: String) {
        prefsRepo.saveEncryptedCustomSecret("yt_oauth_client_id", oauthClientId.trim())
        if (oauthAccessToken.isNotBlank()) {
            prefsRepo.saveEncryptedCustomSecret("yt_oauth_access_token", oauthAccessToken.trim())
        }
        prefsRepo.saveEncryptedCustomSecret("yt_data_api_key", optionalApiKey.trim())
        _youtubeWizard.value = _youtubeWizard.value.copy(
            lastWizardNote = "Saved encrypted locally. Tap 'Test YouTube Connection' to verify live auth."
        )
        refreshFromStoredState()
    }

    fun openOfficialGooglePage(url: String): Boolean {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!parsed.scheme.equals("https", true) || parsed.host != "console.cloud.google.com") return false
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    suspend fun testIntegration(id: String): ManagedIntegration = withContext(Dispatchers.IO) {
        val result: Triple<IntegrationHealthStatus, String, String> = when (id) {
            "open_meteo" -> pingJsonUrl(
                "https://api.open-meteo.com/v1/forecast?latitude=28.61&longitude=77.21&current_weather=true",
                successQuota = "Free • Live OK"
            )
            "wikimedia" -> pingJsonUrl(
                "https://en.wikipedia.org/api/rest_v1/page/summary/Android_(operating_system)",
                successQuota = "Free • Live OK"
            )
            "duckduckgo" -> pingJsonUrl(
                "https://api.duckduckgo.com/?q=kotlin&format=json&no_html=1",
                successQuota = "Free • Live OK"
            )
            "gemini" -> {
                val key = prefsRepo.getGeminiKeyPool().firstOrNull().orEmpty()
                if (key.isBlank()) Triple(IntegrationHealthStatus.NOT_CONFIGURED, "0/5 slots", "No Gemini key configured.")
                else pingJsonUrl(
                    "https://generativelanguage.googleapis.com/v1beta/models?key=${encode(key)}",
                    successQuota = "${prefsRepo.getGeminiKeyPool().size}/5 slots active"
                )
            }
            "groq" -> {
                val key = prefsRepo.getGroqKeyPool().firstOrNull().orEmpty()
                if (key.isBlank()) Triple(IntegrationHealthStatus.NOT_CONFIGURED, "0/2 slots", "No Groq key configured.")
                else pingBearerUrl("https://api.groq.com/openai/v1/models", key, "${prefsRepo.getGroqKeyPool().size}/2 slots")
            }
            "openrouter" -> {
                val key = prefsRepo.getOpenRouterKeyPool().firstOrNull().orEmpty()
                if (key.isBlank()) Triple(IntegrationHealthStatus.NOT_CONFIGURED, "0/2 slots", "No OpenRouter key configured.")
                else pingBearerUrl("https://openrouter.ai/api/v1/models", key, "${prefsRepo.getOpenRouterKeyPool().size}/2 slots")
            }
            "huggingface" -> {
                val key = prefsRepo.getHuggingFaceKeyPool().firstOrNull().orEmpty()
                if (key.isBlank()) Triple(IntegrationHealthStatus.NOT_CONFIGURED, "0/1 slot", "No Hugging Face key configured.")
                else pingBearerUrl("https://router.huggingface.co/v1/models", key, "1/1 slot")
            }
            "github" -> {
                val token = prefsRepo.getEncryptedGitHubPat()
                if (token.isBlank()) Triple(IntegrationHealthStatus.NOT_CONFIGURED, "Optional token empty", "Add token only if needed.")
                else pingBearerUrl("https://api.github.com/user", token, "Authenticated")
            }
            "android_native", "local_docs" -> {
                Triple(IntegrationHealthStatus.READY_LOCAL, "On-device", "")
            }
            "youtube_data" -> testYouTubeDataApi()
            "youtube_analytics" -> testYouTubeAnalyticsApi()
            else -> Triple(IntegrationHealthStatus.NOT_CONFIGURED, "Unknown", "Integration not found.")
        }

        val meta = readMetaJson()
        val obj = meta.optJSONObject(id) ?: JSONObject()
        obj.put("enabled", true)
        obj.put("status", result.first.name)
        obj.put("quotaStatus", result.second)
        obj.put("lastError", redactSecrets(result.third))
        obj.put("lastTestedAtMs", System.currentTimeMillis())
        meta.put(id, obj)
        saveMetaJson(meta)
        refreshFromStoredState()
        _integrations.value.first { it.id == id }
    }

    private fun testYouTubeDataApi(): Triple<IntegrationHealthStatus, String, String> {
        val token = prefsRepo.getEncryptedCustomSecret("yt_oauth_access_token")
        val apiKey = prefsRepo.getEncryptedCustomSecret("yt_data_api_key")
        if (token.isNotBlank()) {
            val res = pingBearerUrl(
                "https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true",
                token,
                "OAuth Connected"
            )
            _youtubeWizard.value = _youtubeWizard.value.copy(
                lastWizardNote = if (res.first == IntegrationHealthStatus.CONNECTED)
                    "YouTube Data API v3 verified via OAuth 2.0."
                else "Auth failed (${res.third}). Re-authorize in Google Cloud OAuth."
            )
            return res
        }
        if (apiKey.isNotBlank()) {
            val res = pingJsonUrl(
                "https://www.googleapis.com/youtube/v3/search?part=snippet&maxResults=1&q=android&type=video&key=${encode(apiKey)}",
                "API Key (Public Research)"
            )
            _youtubeWizard.value = _youtubeWizard.value.copy(
                lastWizardNote = if (res.first == IntegrationHealthStatus.CONNECTED)
                    "Public YouTube research connected (API key). OAuth 2.0 still needed for private analytics & upload."
                else "YouTube API key test failed: ${res.third}"
            )
            return res
        }
        _youtubeWizard.value = _youtubeWizard.value.copy(
            lastWizardNote = "Not connected yet — Google requires your OAuth 2.0 project & consent approval."
        )
        return Triple(IntegrationHealthStatus.NOT_CONFIGURED, "Optional", "Missing OAuth token or API key.")
    }

    private fun testYouTubeAnalyticsApi(): Triple<IntegrationHealthStatus, String, String> {
        val token = prefsRepo.getEncryptedCustomSecret("yt_oauth_access_token")
        if (token.isBlank()) {
            return Triple(
                IntegrationHealthStatus.NOT_CONFIGURED,
                "OAuth Required",
                "Private YouTube Analytics require authorized Google OAuth 2.0 token."
            )
        }
        return pingBearerUrl(
            "https://www.googleapis.com/youtube/v3/channels?part=statistics&mine=true",
            token,
            "OAuth Scope Required"
        )
    }

    private fun pingJsonUrl(url: String, successQuota: String): Triple<IntegrationHealthStatus, String, String> {
        val uri = runCatching { Uri.parse(url) }.getOrNull()
            ?: return Triple(IntegrationHealthStatus.OFFLINE_ERROR, "Invalid URL", "Malformed URL.")
        if (!uri.scheme.equals("https", true) || uri.host !in ALLOWED_TEST_HOSTS) {
            return Triple(IntegrationHealthStatus.OFFLINE_ERROR, "Blocked", "Host not allowlisted.")
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MayaAI-Android/1.0")
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                when (resp.code) {
                    in 200..299 -> Triple(IntegrationHealthStatus.CONNECTED, successQuota, "")
                    401, 403 -> Triple(IntegrationHealthStatus.AUTH_FAILED, "Auth rejected", "HTTP ${resp.code}")
                    429 -> Triple(IntegrationHealthStatus.RATE_LIMITED, "Quota hit", "HTTP 429")
                    else -> Triple(IntegrationHealthStatus.OFFLINE_ERROR, "HTTP ${resp.code}", "HTTP ${resp.code}")
                }
            }
        }.getOrElse {
            Triple(IntegrationHealthStatus.OFFLINE_ERROR, "Offline", redactSecrets(it.message ?: "Network error"))
        }
    }

    private fun pingBearerUrl(url: String, bearer: String, successQuota: String): Triple<IntegrationHealthStatus, String, String> {
        val uri = runCatching { Uri.parse(url) }.getOrNull()
            ?: return Triple(IntegrationHealthStatus.OFFLINE_ERROR, "Invalid URL", "Malformed URL.")
        if (!uri.scheme.equals("https", true) || uri.host !in ALLOWED_TEST_HOSTS) {
            return Triple(IntegrationHealthStatus.OFFLINE_ERROR, "Blocked", "Host not allowlisted.")
        }
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $bearer")
            .header("User-Agent", "MayaAI-Android/1.0")
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                when (resp.code) {
                    in 200..299 -> Triple(IntegrationHealthStatus.CONNECTED, successQuota, "")
                    401, 403 -> Triple(IntegrationHealthStatus.AUTH_FAILED, "Auth rejected", "HTTP ${resp.code}")
                    429 -> Triple(IntegrationHealthStatus.RATE_LIMITED, "Quota hit", "HTTP 429")
                    else -> Triple(IntegrationHealthStatus.OFFLINE_ERROR, "HTTP ${resp.code}", "HTTP ${resp.code}")
                }
            }
        }.getOrElse {
            Triple(IntegrationHealthStatus.OFFLINE_ERROR, "Offline", redactSecrets(it.message ?: "Network error"))
        }
    }

    private fun encode(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())

    private fun redactSecrets(raw: String): String = raw
        .replace(Regex("key=[A-Za-z0-9_%\\-.]+"), "key=[REDACTED]")
        .replace(Regex("Bearer\\s+[A-Za-z0-9_\\-.]+"), "Bearer [REDACTED]")
        .replace(Regex("(AIza|sk-|gsk_|hf_|ghp_|github_pat_)[A-Za-z0-9_\\-]{8,}"), "[REDACTED]")
        .take(140)

    private fun baseEntry(
        id: String,
        provider: String,
        name: String,
        category: String,
        authType: IntegrationAuthType,
        docsUrl: String,
        rateLimitNote: String,
        licenseNote: String,
        optional: Boolean = true,
        defaultStatus: IntegrationHealthStatus
    ) = ManagedIntegration(
        id = id,
        provider = provider,
        name = name,
        category = category,
        authType = authType,
        docsUrl = docsUrl,
        rateLimitNote = rateLimitNote,
        licenseNote = licenseNote,
        isOptional = optional,
        status = defaultStatus
    )

    private fun readMetaJson(): JSONObject =
        runCatching { JSONObject(metaPrefs.getString(KEY_META_JSON, "{}").orEmpty()) }.getOrDefault(JSONObject())

    private fun saveMetaJson(obj: JSONObject) {
        metaPrefs.edit().putString(KEY_META_JSON, obj.toString()).apply()
    }
}
