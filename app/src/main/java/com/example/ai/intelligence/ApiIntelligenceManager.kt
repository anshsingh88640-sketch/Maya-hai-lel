package com.example.ai.intelligence

import android.content.Context
import com.example.data.MayaWorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Permanent Centralized API Intelligence Manager for Maya AI.
 *
 * Features:
 * - Loads verified keyless HTTPS API catalog from compact `assets/api_intelligence_catalog.json` (~406 KB).
 * - Parses OpenAPI 3.x / Swagger 2.x JSON specs dynamically (zero code execution).
 * - Tracks explicit lifecycle statuses: DISCOVERED, ELIGIBLE, TESTED, REGISTERED, INTEGRATED, FAILED, DEPRECATED.
 * - Strict auth separation (never classifies key/OAuth APIs as keyless).
 * - Strict HTTPS-only + SSRF protection.
 * - Duplicate detection, source attribution, license tracking, version tracking, usage notes.
 * - TTL response caching, per-host HTTP 429 rate-limit cooldown, bounded retries & backoff.
 */
class ApiIntelligenceManager(
    private val context: Context,
    private val client: OkHttpClient = defaultClient(),
    private val allowLocalTestHost: Boolean = false
) {
    private data class CacheEntry(
        val result: ApiExecutionResult,
        val expiresAtMs: Long
    )

    companion object {
        const val ASSET_CATALOG_FILE = "api_intelligence_catalog.json"
        private const val CACHE_TTL_MS = 5 * 60_000L
        private const val MAX_CACHE_ENTRIES = 64
        private const val DEFAULT_RETRY_AFTER_MS = 30_000L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        fun normalizeUrl(raw: String): String =
            raw.trim().lowercase(Locale.ROOT).trimEnd('/')

        internal fun validateSafeHttpsUrl(rawUrl: String, allowLocalTestHost: Boolean): Result<String> {
            val clean = rawUrl.trim()
            if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Empty URL."))
            val uri = runCatching { URI(clean) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid URL syntax."))
            val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
            if (scheme != "https" && !(allowLocalTestHost && scheme == "http")) {
                return Result.failure(IllegalArgumentException("Only HTTPS endpoints are permitted."))
            }
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (host.isBlank()) return Result.failure(IllegalArgumentException("URL missing host."))
            if (!allowLocalTestHost) {
                val blockedLiteral = host == "localhost" || host == "127.0.0.1" || host == "0.0.0.0" ||
                    host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")
                if (blockedLiteral) return Result.failure(IllegalArgumentException("Private/loopback host blocked."))
                val resolved = runCatching { InetAddress.getByName(host) }.getOrNull()
                if (resolved != null && (resolved.isLoopbackAddress || resolved.isSiteLocalAddress || resolved.isLinkLocalAddress || resolved.isAnyLocalAddress)) {
                    return Result.failure(IllegalArgumentException("Private/loopback IP blocked."))
                }
            }
            return Result.success(clean)
        }
    }

    private val recordsById = ConcurrentHashMap<String, ApiCatalogRecord>()
    private val normalizedUrlsSeen = ConcurrentHashMap.newKeySet<String>()
    private val responseCache = ConcurrentHashMap<String, CacheEntry>()
    private val hostCooldownUntilMs = ConcurrentHashMap<String, Long>()
    @Volatile
    private var loaded = false
    @Volatile
    private var baseStats = ApiCatalogStats()
    @Volatile
    private var dynamicRegisteredCount = 0

    suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        synchronized(this@ApiIntelligenceManager) {
            if (loaded) return@withContext
            loadFromAssets()
            loaded = true
        }
    }

    private fun loadFromAssets() {
        runCatching {
            val raw = context.assets.open(ASSET_CATALOG_FILE).bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val statsObj = root.optJSONObject("stats") ?: JSONObject()
            val arr = root.optJSONArray("apis") ?: JSONArray()

            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url", "").trim()
                val https = o.optBoolean("https", url.startsWith("https://", true))
                if (!https || url.isBlank()) continue
                val norm = normalizeUrl(url)
                if (!normalizedUrlsSeen.add(norm)) continue

                val rec = ApiCatalogRecord(
                    id = o.optString("id", "api_$i"),
                    name = o.optString("name", "API $i"),
                    category = o.optString("category", "General"),
                    description = o.optString("description", ""),
                    url = url,
                    host = o.optString("host", runCatching { URI(url).host.orEmpty() }.getOrDefault("")),
                    authClass = ApiAuthClass.fromName(o.optString("auth", "NONE_KEYLESS")),
                    https = true,
                    status = ApiLifecycleStatus.fromName(o.optString("status", "TESTED")),
                    httpCode = o.optInt("httpCode", 0),
                    isJson = o.optBoolean("isJson", false),
                    latencyMs = o.optInt("latencyMs", 0),
                    sourceRepo = o.optString("source", "public-apis/public-apis"),
                    license = o.optString("license", "MIT"),
                    apiVersion = root.optString("version", "1.0.0")
                )
                recordsById[rec.id] = rec
            }

            baseStats = ApiCatalogStats(
                discoveredRaw = statsObj.optInt("discoveredRaw", arr.length()),
                uniqueTotal = statsObj.optInt("uniqueTotal", recordsById.size),
                duplicatesRemoved = statsObj.optInt("duplicatesRemoved", 0),
                keylessHttpsEligible = statsObj.optInt("keylessHttpsEligible", recordsById.size),
                apiKeyRequired = statsObj.optInt("apiKeyRequired", 0),
                oauthRequired = statsObj.optInt("oauthRequired", 0),
                rejectedNonHttps = statsObj.optInt("rejectedNonHttps", 0),
                liveProbePassed = statsObj.optInt("liveProbePassed", recordsById.size),
                liveProbeJsonIntegrated = statsObj.optInt("liveProbeJsonIntegrated", 0),
                liveProbeHtmlOrOtherTested = statsObj.optInt("liveProbeHtmlOrOtherTested", 0),
                liveProbeFailed = statsObj.optInt("liveProbeFailed", 0)
            )
        }
    }

    suspend fun getStats(): ApiCatalogStats {
        ensureLoaded()
        val categories = recordsById.values.map { it.category }.toSet().size
        return baseStats.copy(
            loadedActiveCount = recordsById.size,
            categoryCount = categories,
            dynamicallyRegisteredCount = dynamicRegisteredCount
        )
    }

    suspend fun listCategories(): List<Pair<String, Int>> {
        ensureLoaded()
        return recordsById.values
            .groupingBy { it.category }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }
    }

    /**
     * Selects the best verified keyless HTTPS APIs for a Gemini tool-routing intent.
     * Prioritizes INTEGRATED (JSON-verified) entries, then lowest latency.
     */
    suspend fun findBestApisForIntent(
        query: String,
        categoryHint: String = "",
        keylessOnly: Boolean = true,
        limit: Int = 5
    ): List<ApiCatalogRecord> {
        ensureLoaded()
        val tokens = query.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 }
        val catHint = categoryHint.trim().lowercase(Locale.ROOT)

        return recordsById.values
            .asSequence()
            .filter { rec ->
                rec.status != ApiLifecycleStatus.DEPRECATED &&
                    rec.status != ApiLifecycleStatus.FAILED &&
                    (!keylessOnly || rec.authClass == ApiAuthClass.NONE_KEYLESS)
            }
            .map { rec ->
                var score = 0
                val nameL = rec.name.lowercase(Locale.ROOT)
                val descL = rec.description.lowercase(Locale.ROOT)
                val catL = rec.category.lowercase(Locale.ROOT)
                if (catHint.isNotBlank() && catL.contains(catHint)) score += 6
                tokens.forEach { tok ->
                    if (nameL.contains(tok)) score += 5
                    if (catL.contains(tok)) score += 4
                    if (descL.contains(tok)) score += 2
                }
                if (rec.status == ApiLifecycleStatus.INTEGRATED) score += 2
                if (rec.isJson) score += 1
                rec to score
            }
            .filter { (_, score) -> tokens.isEmpty() && catHint.isEmpty() || score > 2 }
            .sortedWith(
                compareByDescending<Pair<ApiCatalogRecord, Int>> { it.second }
                    .thenBy { it.first.latencyMs.takeIf { l -> l > 0 } ?: 9_999 }
            )
            .take(limit.coerceIn(1, 20))
            .map { it.first }
            .toList()
    }

    /**
     * Parses and registers an OpenAPI 3.x / Swagger 2.x JSON spec safely (zero code execution).
     * Rejects non-HTTPS specs and duplicates. Marks status strictly as REGISTERED until probed.
     */
    suspend fun registerOpenApiSpec(
        rawJson: String,
        category: String = "OpenAPI",
        sourceRepo: String = "user-openapi-import",
        license: String = "Verify upstream terms"
    ): Result<ApiCatalogRecord> {
        ensureLoaded()
        val parsed = OpenApiSpecParser.parseJson(rawJson).getOrElse { return Result.failure(it) }
        if (!parsed.isHttpsOnly || parsed.serverUrl.isBlank()) {
            return Result.failure(IllegalArgumentException("OpenAPI spec rejected: HTTPS server URL required."))
        }
        val norm = normalizeUrl(parsed.serverUrl)
        if (!normalizedUrlsSeen.add(norm)) {
            return Result.failure(IllegalStateException("Duplicate API already registered: ${parsed.serverUrl}"))
        }
        val host = runCatching { URI(parsed.serverUrl).host.orEmpty() }.getOrDefault("")
        val id = ("openapi_${parsed.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_")}").trim('_').take(56)
        val record = ApiCatalogRecord(
            id = id,
            name = parsed.title,
            category = category,
            description = "${parsed.endpoints.size} endpoint(s) parsed from OpenAPI spec.",
            url = parsed.serverUrl,
            host = host,
            authClass = parsed.authClass,
            https = true,
            status = ApiLifecycleStatus.REGISTERED,
            sourceRepo = sourceRepo,
            license = license,
            apiVersion = parsed.version,
            usageRestrictionNote = if (parsed.authClass == ApiAuthClass.NONE_KEYLESS) {
                "Keyless public OpenAPI spec."
            } else {
                "Authentication required (${parsed.authClass.label})."
            }
        )
        recordsById[id] = record
        dynamicRegisteredCount++
        return Result.success(record)
    }

    /**
     * Live health probe against a registered API ID. Updates status honestly to
     * INTEGRATED (2xx JSON), TESTED (2xx/3xx non-JSON), or FAILED (error/timeout).
     */
    suspend fun probeApiHealth(apiId: String): ApiExecutionResult {
        ensureLoaded()
        val rec = recordsById[apiId]
            ?: return ApiExecutionResult(false, apiId, "", "", error = "API '$apiId' not found in catalog.")
        val exec = executeSafeGet(apiIdOrUrl = rec.url, bypassCache = true)
        val updated = if (exec.success) {
            rec.copy(
                status = if (exec.isJson) ApiLifecycleStatus.INTEGRATED else ApiLifecycleStatus.TESTED,
                httpCode = exec.httpCode,
                isJson = exec.isJson,
                latencyMs = exec.latencyMs,
                lastCheckedAtMs = System.currentTimeMillis(),
                lastError = ""
            )
        } else {
            rec.copy(
                status = ApiLifecycleStatus.FAILED,
                httpCode = exec.httpCode,
                lastCheckedAtMs = System.currentTimeMillis(),
                lastError = exec.error
            )
        }
        recordsById[apiId] = updated
        return exec.copy(apiId = rec.id, apiName = rec.name)
    }

    /**
     * Executes a safe, rate-limit-aware, cached HTTPS GET call with 1 retry on transient error.
     */
    suspend fun executeSafeGet(
        apiIdOrUrl: String,
        queryParams: Map<String, String> = emptyMap(),
        bypassCache: Boolean = false
    ): ApiExecutionResult = withContext(Dispatchers.IO) {
        ensureLoaded()
        val record = recordsById[apiIdOrUrl]
        val rawBaseUrl = record?.url ?: apiIdOrUrl
        val validBase = validateSafeHttpsUrl(rawBaseUrl, allowLocalTestHost).getOrElse { err ->
            return@withContext ApiExecutionResult(
                success = false,
                apiId = record?.id.orEmpty(),
                apiName = record?.name.orEmpty(),
                url = rawBaseUrl,
                error = err.message ?: "Blocked URL."
            )
        }
        val finalUrl = if (queryParams.isEmpty()) {
            validBase
        } else {
            val qs = queryParams.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
            }
            if (validBase.contains("?")) "$validBase&$qs" else "$validBase?$qs"
        }

        val now = System.currentTimeMillis()
        if (!bypassCache) {
            responseCache[finalUrl]?.takeIf { it.expiresAtMs > now }?.let { cached ->
                return@withContext cached.result.copy(fromCache = true)
            }
        }

        val host = runCatching { URI(finalUrl).host.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        val cooldownEnd = hostCooldownUntilMs[host] ?: 0L
        if (now < cooldownEnd) {
            val waitSec = ((cooldownEnd - now) / 1000L).coerceAtLeast(1L)
            return@withContext ApiExecutionResult(
                success = false,
                apiId = record?.id.orEmpty(),
                apiName = record?.name.orEmpty(),
                url = finalUrl,
                httpCode = 429,
                error = "Rate limit cooldown active for $host (${waitSec}s remaining)."
            )
        }

        var lastResult = ApiExecutionResult(false, record?.id.orEmpty(), record?.name.orEmpty(), finalUrl, error = "Request failed.")
        repeat(2) { attempt ->
            val t0 = System.currentTimeMillis()
            val req = Request.Builder()
                .url(finalUrl)
                .get()
                .header("Accept", "application/json,text/plain,*/*")
                .header("User-Agent", "MayaAI-ApiIntelligence/1.0")
                .build()

            val attemptOutcome = runCatching {
                client.newCall(req).execute().use { resp ->
                    val latency = (System.currentTimeMillis() - t0).toInt()
                    val ctype = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                    val isJson = ctype.contains("json")
                    val body = MayaWorkspaceManager.redactSecrets(resp.body?.string().orEmpty()).take(1_600)

                    if (resp.code == 429) {
                        val retrySec = resp.header("Retry-After")?.toLongOrNull()
                        hostCooldownUntilMs[host] = System.currentTimeMillis() + (retrySec?.times(1000L) ?: DEFAULT_RETRY_AFTER_MS)
                        return@use ApiExecutionResult(
                            success = false,
                            apiId = record?.id.orEmpty(),
                            apiName = record?.name.orEmpty(),
                            url = finalUrl,
                            httpCode = 429,
                            latencyMs = latency,
                            error = "HTTP 429 rate limited by $host."
                        )
                    }
                    if (!resp.isSuccessful) {
                        return@use ApiExecutionResult(
                            success = false,
                            apiId = record?.id.orEmpty(),
                            apiName = record?.name.orEmpty(),
                            url = finalUrl,
                            httpCode = resp.code,
                            latencyMs = latency,
                            error = "HTTP ${resp.code}"
                        )
                    }
                    ApiExecutionResult(
                        success = true,
                        apiId = record?.id.orEmpty(),
                        apiName = record?.name.orEmpty(),
                        url = finalUrl,
                        httpCode = resp.code,
                        latencyMs = latency,
                        isJson = isJson,
                        bodySnippet = body
                    )
                }
            }.getOrElse { err ->
                ApiExecutionResult(
                    success = false,
                    apiId = record?.id.orEmpty(),
                    apiName = record?.name.orEmpty(),
                    url = finalUrl,
                    error = MayaWorkspaceManager.redactSecrets(err.message ?: err.javaClass.simpleName)
                )
            }

            lastResult = attemptOutcome
            if (attemptOutcome.success || attemptOutcome.httpCode == 429 || attemptOutcome.httpCode in 400..499) {
                if (attemptOutcome.success) cacheResult(finalUrl, attemptOutcome)
                return@withContext attemptOutcome
            }
            if (attempt == 0) delay(350L)
        }
        lastResult
    }

    private fun cacheResult(url: String, result: ApiExecutionResult) {
        if (responseCache.size >= MAX_CACHE_ENTRIES) {
            val oldest = responseCache.entries.minByOrNull { it.value.expiresAtMs }?.key
            if (oldest != null) responseCache.remove(oldest)
        }
        responseCache[url] = CacheEntry(result = result, expiresAtMs = System.currentTimeMillis() + CACHE_TTL_MS)
    }

    suspend fun formatStatsSummary(): String {
        val s = getStats()
        return buildString {
            appendLine("API Intelligence Manager (Live Catalog):")
            appendLine("- Discovered (raw): ${s.discoveredRaw} (${s.uniqueTotal} unique, ${s.duplicatesRemoved} duplicates removed)")
            appendLine("- Keyless HTTPS eligible: ${s.keylessHttpsEligible} | API-key: ${s.apiKeyRequired} | OAuth: ${s.oauthRequired} | Rejected non-HTTPS: ${s.rejectedNonHttps}")
            appendLine("- Live probed OK: ${s.liveProbePassed} (${s.liveProbeJsonIntegrated} JSON-root INTEGRATED, ${s.liveProbeHtmlOrOtherTested} HTTPS TESTED) | Failed: ${s.liveProbeFailed}")
            appendLine("- Loaded active in app: ${s.loadedActiveCount} APIs across ${s.categoryCount} categories (+${s.dynamicallyRegisteredCount} OpenAPI imported)")
        }.trim()
    }
}
