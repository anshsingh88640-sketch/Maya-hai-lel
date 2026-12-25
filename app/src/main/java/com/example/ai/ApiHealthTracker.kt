package com.example.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ProviderUsageStats(
    val providerKey: String,
    val displayName: String,
    val totalRequests: Int = 0,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val rateLimitHits: Int = 0,
    val bytesTransferred: Long = 0L,
    val avgLatencyMs: Long = 0L,
    val lastModel: String = "",
    val lastErrorCode: String = ""
)

data class NetworkUsageSnapshot(
    val todayDate: String,
    val todayRequests: Int,
    val todayBytes: Long,
    val monthKey: String,
    val monthRequests: Int,
    val monthBytes: Long,
    val providers: List<ProviderUsageStats>
)

/**
 * Part 4 & Part 12: Persistent Per-Provider API Health, Usage & Data Consumption Tracker.
 * Also stores per-provider manual model overrides (without hardcoding or logging API keys).
 */
class ApiHealthTracker(context: Context) {

    companion object {
        private const val PREFS_NAME = "maya_api_health_tracker"
        private const val KEY_USAGE_JSON = "usage_json"
        private const val KEY_MODEL_OVERRIDES = "model_overrides_json"

        val RECOMMENDED_MODELS: Map<String, List<String>> = mapOf(
            AiProviderKind.GOOGLE_GEMINI.name to listOf(
                "gemini-2.5-flash",
                "gemini-2.5-pro",
                "gemini-2.0-flash"
            ),
            AiProviderKind.GROQ.name to listOf(
                "llama-3.3-70b-versatile",
                "llama-3.1-8b-instant",
                "mixtral-8x7b-32768"
            ),
            AiProviderKind.OPENROUTER.name to listOf(
                "qwen/qwen-2.5-coder-32b-instruct:free",
                "deepseek/deepseek-r1:free",
                "meta-llama/llama-3.3-70b-instruct:free"
            ),
            AiProviderKind.HUGGING_FACE.name to listOf(
                "meta-llama/Llama-3.1-8B-Instruct",
                "Qwen/Qwen2.5-Coder-32B-Instruct"
            )
        )
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private val _snapshot = MutableStateFlow(readSnapshotLocked())
    val snapshot: StateFlow<NetworkUsageSnapshot> = _snapshot.asStateFlow()

    fun getModelOverride(provider: AiProviderKind): String? = synchronized(lock) {
        val obj = runCatching { JSONObject(prefs.getString(KEY_MODEL_OVERRIDES, "{}").orEmpty()) }.getOrDefault(JSONObject())
        obj.optString(provider.name, "").trim().takeIf { it.isNotBlank() }
    }

    fun setModelOverride(provider: AiProviderKind, modelId: String) {
        synchronized(lock) {
            val obj = runCatching { JSONObject(prefs.getString(KEY_MODEL_OVERRIDES, "{}").orEmpty()) }.getOrDefault(JSONObject())
            val cleaned = modelId.trim()
            if (cleaned.isEmpty()) obj.remove(provider.name) else obj.put(provider.name, cleaned)
            prefs.edit().putString(KEY_MODEL_OVERRIDES, obj.toString()).apply()
        }
    }

    fun recordRequest(
        provider: AiProviderKind,
        modelId: String,
        success: Boolean,
        latencyMs: Long,
        estimatedBytes: Long,
        errorCode: String = "",
        wasRateLimited: Boolean = false
    ) {
        synchronized(lock) {
            val today = todayIso()
            val month = monthIso()
            val root = runCatching { JSONObject(prefs.getString(KEY_USAGE_JSON, "{}").orEmpty()) }.getOrDefault(JSONObject())

            val dayObj = root.optJSONObject("daily")?.takeIf { it.optString("date") == today }
                ?: JSONObject().put("date", today).put("requests", 0).put("bytes", 0L)
            dayObj.put("requests", dayObj.optInt("requests") + 1)
            dayObj.put("bytes", dayObj.optLong("bytes") + estimatedBytes.coerceAtLeast(0L))
            root.put("daily", dayObj)

            val monthObj = root.optJSONObject("monthly")?.takeIf { it.optString("month") == month }
                ?: JSONObject().put("month", month).put("requests", 0).put("bytes", 0L)
            monthObj.put("requests", monthObj.optInt("requests") + 1)
            monthObj.put("bytes", monthObj.optLong("bytes") + estimatedBytes.coerceAtLeast(0L))
            root.put("monthly", monthObj)

            val providersObj = root.optJSONObject("providers") ?: JSONObject()
            val pObj = providersObj.optJSONObject(provider.name) ?: JSONObject()
            val prevTotal = pObj.optInt("total", 0)
            val prevAvg = pObj.optLong("avgLatencyMs", 0L)
            val newTotal = prevTotal + 1
            val newAvg = ((prevAvg * prevTotal) + latencyMs.coerceAtLeast(0L)) / newTotal

            pObj.put("total", newTotal)
            pObj.put("success", pObj.optInt("success", 0) + if (success) 1 else 0)
            pObj.put("fail", pObj.optInt("fail", 0) + if (!success) 1 else 0)
            pObj.put("rateLimits", pObj.optInt("rateLimits", 0) + if (wasRateLimited) 1 else 0)
            pObj.put("bytes", pObj.optLong("bytes", 0L) + estimatedBytes.coerceAtLeast(0L))
            pObj.put("avgLatencyMs", newAvg)
            if (modelId.isNotBlank()) pObj.put("lastModel", modelId)
            if (!success && errorCode.isNotBlank()) pObj.put("lastErrorCode", errorCode)
            else if (success) pObj.put("lastErrorCode", "")

            providersObj.put(provider.name, pObj)
            root.put("providers", providersObj)

            prefs.edit().putString(KEY_USAGE_JSON, root.toString()).apply()
            _snapshot.value = readSnapshotLocked()
        }
    }

    fun recordExternalBytes(bytes: Long) {
        synchronized(lock) {
            val today = todayIso()
            val month = monthIso()
            val root = runCatching { JSONObject(prefs.getString(KEY_USAGE_JSON, "{}").orEmpty()) }.getOrDefault(JSONObject())
            val dayObj = root.optJSONObject("daily")?.takeIf { it.optString("date") == today }
                ?: JSONObject().put("date", today).put("requests", 0).put("bytes", 0L)
            dayObj.put("bytes", dayObj.optLong("bytes") + bytes.coerceAtLeast(0L))
            root.put("daily", dayObj)

            val monthObj = root.optJSONObject("monthly")?.takeIf { it.optString("month") == month }
                ?: JSONObject().put("month", month).put("requests", 0).put("bytes", 0L)
            monthObj.put("bytes", monthObj.optLong("bytes") + bytes.coerceAtLeast(0L))
            root.put("monthly", monthObj)

            prefs.edit().putString(KEY_USAGE_JSON, root.toString()).apply()
            _snapshot.value = readSnapshotLocked()
        }
    }

    fun resetUsage() {
        synchronized(lock) {
            prefs.edit().remove(KEY_USAGE_JSON).apply()
            _snapshot.value = readSnapshotLocked()
        }
    }

    private fun readSnapshotLocked(): NetworkUsageSnapshot {
        val today = todayIso()
        val month = monthIso()
        val root = runCatching { JSONObject(prefs.getString(KEY_USAGE_JSON, "{}").orEmpty()) }.getOrDefault(JSONObject())
        val dayObj = root.optJSONObject("daily")?.takeIf { it.optString("date") == today }
        val monthObj = root.optJSONObject("monthly")?.takeIf { it.optString("month") == month }
        val providersObj = root.optJSONObject("providers") ?: JSONObject()

        val list = AiProviderKind.entries.map { kind ->
            val pObj = providersObj.optJSONObject(kind.name) ?: JSONObject()
            ProviderUsageStats(
                providerKey = kind.name,
                displayName = kind.displayName,
                totalRequests = pObj.optInt("total", 0),
                successCount = pObj.optInt("success", 0),
                failureCount = pObj.optInt("fail", 0),
                rateLimitHits = pObj.optInt("rateLimits", 0),
                bytesTransferred = pObj.optLong("bytes", 0L),
                avgLatencyMs = pObj.optLong("avgLatencyMs", 0L),
                lastModel = pObj.optString("lastModel", ""),
                lastErrorCode = pObj.optString("lastErrorCode", "")
            )
        }
        return NetworkUsageSnapshot(
            todayDate = today,
            todayRequests = dayObj?.optInt("requests", 0) ?: 0,
            todayBytes = dayObj?.optLong("bytes", 0L) ?: 0L,
            monthKey = month,
            monthRequests = monthObj?.optInt("requests", 0) ?: 0,
            monthBytes = monthObj?.optLong("bytes", 0L) ?: 0L,
            providers = list
        )
    }

    private fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun monthIso(): String = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
}
