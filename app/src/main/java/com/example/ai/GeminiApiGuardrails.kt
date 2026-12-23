package com.example.ai

import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Typed classification of Gemini API errors used to enforce Stage 1 guardrails:
 * - Zero automatic retries on quota/auth errors (429 / 401 / 403).
 * - At most 1 quick retry with short backoff on transient 5xx / network timeout errors.
 * - Honest, concise user-facing status messages (never fake success responses).
 */
enum class GeminiApiErrorType {
    QUOTA_LIMIT,
    AUTH_INVALID,
    SERVER_BUSY,
    NETWORK_TIMEOUT,
    NETWORK_ERROR,
    NOT_FOUND,
    BAD_REQUEST,
    UNKNOWN
}

class GeminiApiException(
    val errorType: GeminiApiErrorType,
    val httpCode: Int,
    val userMessage: String,
    val rawDetail: String = "",
    cause: Throwable? = null
) : IllegalStateException(userMessage, cause) {

    /** Strict Stage 1 guardrail: never retry quota or authentication errors automatically. */
    val isRetryableTransient: Boolean
        get() = errorType == GeminiApiErrorType.SERVER_BUSY ||
            errorType == GeminiApiErrorType.NETWORK_TIMEOUT ||
            errorType == GeminiApiErrorType.NETWORK_ERROR

    val isFatalAuthOrQuota: Boolean
        get() = errorType == GeminiApiErrorType.QUOTA_LIMIT ||
            errorType == GeminiApiErrorType.AUTH_INVALID
}

object GeminiApiGuardrails {
    const val MAX_TRANSIENT_RETRIES: Int = 1
    const val TRANSIENT_RETRY_BACKOFF_MS: Long = 350L

    fun classifyHttp(httpCode: Int, rawBody: String): GeminiApiException {
        val googleDetail = extractGoogleErrorDetail(rawBody)
        val combinedLower = "$googleDetail $rawBody".lowercase()

        val isInvalidKey = httpCode == 401 ||
            httpCode == 403 ||
            combinedLower.contains("api_key_invalid") ||
            combinedLower.contains("api key not valid") ||
            combinedLower.contains("invalid api key") ||
            combinedLower.contains("permission_denied") ||
            combinedLower.contains("unauthenticated")

        val isQuotaOrRateLimit = httpCode == 429 ||
            combinedLower.contains("resource_exhausted") ||
            combinedLower.contains("quota") ||
            combinedLower.contains("rate limit") ||
            combinedLower.contains("too many requests")

        return when {
            isInvalidKey -> GeminiApiException(
                errorType = GeminiApiErrorType.AUTH_INVALID,
                httpCode = httpCode,
                userMessage = "Invalid or unauthorized Gemini API key — please check Settings.",
                rawDetail = googleDetail
            )
            isQuotaOrRateLimit -> GeminiApiException(
                errorType = GeminiApiErrorType.QUOTA_LIMIT,
                httpCode = httpCode,
                userMessage = "Gemini quota limit hit — please update the API key when ready.",
                rawDetail = googleDetail
            )
            httpCode == 500 || httpCode == 502 || httpCode == 503 || httpCode == 504 -> GeminiApiException(
                errorType = GeminiApiErrorType.SERVER_BUSY,
                httpCode = httpCode,
                userMessage = "Gemini servers are temporarily busy (HTTP $httpCode) — please try again shortly.",
                rawDetail = googleDetail
            )
            httpCode == 404 -> GeminiApiException(
                errorType = GeminiApiErrorType.NOT_FOUND,
                httpCode = httpCode,
                userMessage = "Selected Gemini model was not found (HTTP 404) — please re-verify the key in Settings.",
                rawDetail = googleDetail
            )
            httpCode == 400 -> GeminiApiException(
                errorType = GeminiApiErrorType.BAD_REQUEST,
                httpCode = httpCode,
                userMessage = "Gemini rejected the request (HTTP 400)${shortSuffix(googleDetail)}.",
                rawDetail = googleDetail
            )
            else -> GeminiApiException(
                errorType = GeminiApiErrorType.UNKNOWN,
                httpCode = httpCode,
                userMessage = "Gemini request failed (HTTP $httpCode)${shortSuffix(googleDetail)}.",
                rawDetail = googleDetail
            )
        }
    }

    fun classifyThrowable(t: Throwable): GeminiApiException {
        if (t is GeminiApiException) return t
        val msg = t.message.orEmpty()
        return when (t) {
            is SocketTimeoutException, is InterruptedIOException -> GeminiApiException(
                errorType = GeminiApiErrorType.NETWORK_TIMEOUT,
                httpCode = 0,
                userMessage = "Network timeout reaching Gemini — please check your internet connection.",
                rawDetail = msg,
                cause = t
            )
            is UnknownHostException, is ConnectException, is SSLException, is IOException -> GeminiApiException(
                errorType = GeminiApiErrorType.NETWORK_ERROR,
                httpCode = 0,
                userMessage = "Network error reaching Gemini — please check your internet connection.",
                rawDetail = msg,
                cause = t
            )
            else -> {
                val lower = msg.lowercase()
                when {
                    lower.contains("api_key_invalid") || lower.contains("http 401") || lower.contains("http 403") ->
                        GeminiApiException(
                            errorType = GeminiApiErrorType.AUTH_INVALID,
                            httpCode = 401,
                            userMessage = "Invalid or unauthorized Gemini API key — please check Settings.",
                            rawDetail = msg,
                            cause = t
                        )
                    lower.contains("429") || lower.contains("quota") || lower.contains("resource_exhausted") ->
                        GeminiApiException(
                            errorType = GeminiApiErrorType.QUOTA_LIMIT,
                            httpCode = 429,
                            userMessage = "Gemini quota limit hit — please update the API key when ready.",
                            rawDetail = msg,
                            cause = t
                        )
                    lower.contains("timeout") ->
                        GeminiApiException(
                            errorType = GeminiApiErrorType.NETWORK_TIMEOUT,
                            httpCode = 0,
                            userMessage = "Network timeout reaching Gemini — please check your internet connection.",
                            rawDetail = msg,
                            cause = t
                        )
                    else -> GeminiApiException(
                        errorType = GeminiApiErrorType.UNKNOWN,
                        httpCode = 0,
                        userMessage = msg.ifBlank { "Gemini request failed — please try again." }.take(140),
                        rawDetail = msg,
                        cause = t
                    )
                }
            }
        }
    }

    /**
     * Classifies WebSocket close/failure codes and reason strings from Gemini Live (`BidiGenerateContent`).
     * Returns null when the disconnect is a normal/model-switch close with no auth or quota error.
     */
    fun classifyLiveSocketFailure(code: Int, reason: String): GeminiApiException? {
        val lower = reason.lowercase()
        return when {
            code == 401 || code == 403 ||
                lower.contains("api_key_invalid") ||
                lower.contains("api key not valid") ||
                lower.contains("permission_denied") ||
                lower.contains("unauthenticated") ||
                lower.contains("invalid api key") -> GeminiApiException(
                errorType = GeminiApiErrorType.AUTH_INVALID,
                httpCode = if (code == 401 || code == 403) code else 401,
                userMessage = "Invalid or unauthorized Gemini API key — please check Settings.",
                rawDetail = reason
            )
            code == 429 ||
                lower.contains("429") ||
                lower.contains("quota") ||
                lower.contains("resource_exhausted") ||
                lower.contains("rate limit") ||
                lower.contains("too many requests") -> GeminiApiException(
                errorType = GeminiApiErrorType.QUOTA_LIMIT,
                httpCode = 429,
                userMessage = "Gemini quota limit hit — please update the API key when ready.",
                rawDetail = reason
            )
            code == 500 || code == 502 || code == 503 || code == 504 ||
                code == 1011 || code == 1013 ||
                lower.contains("503") || lower.contains("unavailable") ||
                lower.contains("high demand") || lower.contains("overloaded") -> GeminiApiException(
                errorType = GeminiApiErrorType.SERVER_BUSY,
                httpCode = if (code in 500..504) code else 503,
                userMessage = "Gemini Live servers are temporarily busy — please try again shortly.",
                rawDetail = reason
            )
            lower.contains("timeout") -> GeminiApiException(
                errorType = GeminiApiErrorType.NETWORK_TIMEOUT,
                httpCode = 0,
                userMessage = "Network timeout connecting to Gemini Live — please check your internet connection.",
                rawDetail = reason
            )
            else -> null
        }
    }

    fun toUserMessage(t: Throwable): String = classifyThrowable(t).userMessage

    private fun extractGoogleErrorDetail(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return runCatching {
            val errObj = JSONObject(rawBody).optJSONObject("error")
            val status = errObj?.optString("status").orEmpty().trim()
            val msg = errObj?.optString("message").orEmpty().trim()
            when {
                status.isNotBlank() && msg.isNotBlank() -> "$status — $msg"
                msg.isNotBlank() -> msg
                else -> rawBody.take(140)
            }
        }.getOrElse { rawBody.take(140) }.trim()
    }

    private fun shortSuffix(detail: String): String {
        val clean = detail.replace(Regex("\\s+"), " ").trim().take(72)
        return if (clean.isBlank()) "" else ": $clean"
    }
}
