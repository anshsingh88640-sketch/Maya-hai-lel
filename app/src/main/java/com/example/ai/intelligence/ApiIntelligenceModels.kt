package com.example.ai.intelligence

/**
 * Distinct lifecycle status for every API tracked by Maya's API Intelligence Manager.
 * Never marks an API INTEGRATED solely because its URL exists in a catalog.
 */
enum class ApiLifecycleStatus {
    DISCOVERED,
    ELIGIBLE,
    TESTED,
    REGISTERED,
    INTEGRATED,
    FAILED,
    DEPRECATED;

    companion object {
        fun fromName(raw: String): ApiLifecycleStatus =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: DISCOVERED
    }
}

enum class ApiAuthClass(val label: String) {
    NONE_KEYLESS("No Auth / Keyless"),
    API_KEY_REQUIRED("API Key Required"),
    OAUTH_REQUIRED("OAuth Required"),
    UNKNOWN("Unknown");

    companion object {
        fun fromName(raw: String): ApiAuthClass =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

data class ApiCatalogRecord(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val url: String,
    val host: String,
    val authClass: ApiAuthClass,
    val https: Boolean,
    val status: ApiLifecycleStatus,
    val httpCode: Int = 0,
    val isJson: Boolean = false,
    val latencyMs: Int = 0,
    val sourceRepo: String = "public-apis/public-apis",
    val license: String = "MIT",
    val apiVersion: String = "v1",
    val usageRestrictionNote: String = "Public endpoint; respect host rate limits & terms.",
    val lastCheckedAtMs: Long = 0L,
    val lastError: String = ""
)

data class ApiCatalogStats(
    val discoveredRaw: Int = 0,
    val uniqueTotal: Int = 0,
    val duplicatesRemoved: Int = 0,
    val keylessHttpsEligible: Int = 0,
    val apiKeyRequired: Int = 0,
    val oauthRequired: Int = 0,
    val rejectedNonHttps: Int = 0,
    val liveProbePassed: Int = 0,
    val liveProbeJsonIntegrated: Int = 0,
    val liveProbeHtmlOrOtherTested: Int = 0,
    val liveProbeFailed: Int = 0,
    val loadedActiveCount: Int = 0,
    val categoryCount: Int = 0,
    val dynamicallyRegisteredCount: Int = 0
)

data class OpenApiEndpointSpec(
    val path: String,
    val method: String,
    val summary: String,
    val operationId: String,
    val requiresAuth: Boolean
)

data class OpenApiParseResult(
    val title: String,
    val version: String,
    val serverUrl: String,
    val authClass: ApiAuthClass,
    val isHttpsOnly: Boolean,
    val endpoints: List<OpenApiEndpointSpec>
)

data class ApiExecutionResult(
    val success: Boolean,
    val apiId: String,
    val apiName: String,
    val url: String,
    val httpCode: Int = 0,
    val latencyMs: Int = 0,
    val fromCache: Boolean = false,
    val isJson: Boolean = false,
    val bodySnippet: String = "",
    val error: String = ""
)
