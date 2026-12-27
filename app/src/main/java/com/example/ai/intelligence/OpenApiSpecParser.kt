package com.example.ai.intelligence

import org.json.JSONObject
import java.util.Locale

/**
 * Lightweight pure-Kotlin OpenAPI 3.x / Swagger 2.x JSON specification parser.
 * Zero heavy YAML/Jackson dependencies and zero code execution.
 */
object OpenApiSpecParser {

    fun parseJson(rawJson: String): Result<OpenApiParseResult> = runCatching {
        val root = JSONObject(rawJson.trim())
        val info = root.optJSONObject("info") ?: JSONObject()
        val title = info.optString("title", "Untitled API").trim().ifBlank { "Untitled API" }
        val version = info.optString("version", "1.0.0").trim().ifBlank { "1.0.0" }

        // Resolve base URL across OpenAPI 3.x (`servers`) and Swagger 2.x (`schemes` + `host` + `basePath`)
        val serverUrl = resolveServerUrl(root)
        val isHttps = serverUrl.lowercase(Locale.ROOT).startsWith("https://")

        // Classify authentication from OpenAPI 3 (`components.securitySchemes`) or Swagger 2 (`securityDefinitions`)
        val authClass = detectAuthClass(root)
        val hasGlobalSecurity = (root.optJSONArray("security")?.length() ?: 0) > 0

        val pathsObj = root.optJSONObject("paths") ?: JSONObject()
        val endpoints = mutableListOf<OpenApiEndpointSpec>()
        val safeMethods = listOf("get", "post", "put", "delete", "patch")

        val pathKeys = pathsObj.keys()
        while (pathKeys.hasNext()) {
            val path = pathKeys.next()
            val item = pathsObj.optJSONObject(path) ?: continue
            for (method in safeMethods) {
                val op = item.optJSONObject(method) ?: continue
                val opSec = op.optJSONArray("security")
                val requiresAuth = when {
                    opSec != null -> opSec.length() > 0
                    else -> hasGlobalSecurity && authClass != ApiAuthClass.NONE_KEYLESS
                }
                endpoints.add(
                    OpenApiEndpointSpec(
                        path = path,
                        method = method.uppercase(Locale.ROOT),
                        summary = op.optString("summary", op.optString("description", "")).trim().take(120),
                        operationId = op.optString("operationId", "").trim(),
                        requiresAuth = requiresAuth
                    )
                )
            }
        }

        OpenApiParseResult(
            title = title,
            version = version,
            serverUrl = serverUrl,
            authClass = authClass,
            isHttpsOnly = isHttps,
            endpoints = endpoints
        )
    }

    private fun resolveServerUrl(root: JSONObject): String {
        val servers = root.optJSONArray("servers")
        if (servers != null && servers.length() > 0) {
            for (i in 0 until servers.length()) {
                val url = servers.optJSONObject(i)?.optString("url", "").orEmpty().trim()
                if (url.startsWith("https://", ignoreCase = true)) return url.trimEnd('/')
            }
            val first = servers.optJSONObject(0)?.optString("url", "").orEmpty().trim()
            if (first.isNotBlank()) return first.trimEnd('/')
        }
        val host = root.optString("host", "").trim()
        if (host.isNotBlank()) {
            val schemes = root.optJSONArray("schemes")
            val scheme = when {
                schemes == null -> "https"
                (0 until schemes.length()).any { schemes.optString(it).equals("https", true) } -> "https"
                schemes.length() > 0 -> schemes.optString(0, "http").lowercase(Locale.ROOT)
                else -> "https"
            }
            val basePath = root.optString("basePath", "").trim().trimEnd('/')
            return "$scheme://$host$basePath"
        }
        return ""
    }

    private fun detectAuthClass(root: JSONObject): ApiAuthClass {
        val schemes = root.optJSONObject("components")?.optJSONObject("securitySchemes")
            ?: root.optJSONObject("securityDefinitions")
            ?: return ApiAuthClass.NONE_KEYLESS

        if (schemes.length() == 0) return ApiAuthClass.NONE_KEYLESS
        var hasApiKey = false
        var hasOAuth = false
        val keys = schemes.keys()
        while (keys.hasNext()) {
            val obj = schemes.optJSONObject(keys.next()) ?: continue
            val type = obj.optString("type", "").lowercase(Locale.ROOT)
            when {
                type.contains("oauth") || type.contains("openid") -> hasOAuth = true
                type.contains("apikey") || type == "http" || type == "basic" -> hasApiKey = true
            }
        }
        return when {
            hasOAuth -> ApiAuthClass.OAUTH_REQUIRED
            hasApiKey -> ApiAuthClass.API_KEY_REQUIRED
            else -> ApiAuthClass.UNKNOWN
        }
    }
}
