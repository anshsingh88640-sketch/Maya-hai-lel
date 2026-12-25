package com.example.ai

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Result wrapper for a single key-scoped provider attempt inside [KeyRotator].
 */
sealed class KeyAttemptResult<out T> {
    data class Success<T>(val value: T, val keySlotIndex: Int) : KeyAttemptResult<T>()
    data class RetryableError(val httpCode: Int, val reason: String) : KeyAttemptResult<Nothing>()
    data class FatalError(val httpCode: Int, val reason: String) : KeyAttemptResult<Nothing>()
}

data class KeyRotationOutcome<out T>(
    val value: T?,
    val providerName: String,
    val usedKeySlotIndex: Int,
    val attempts: Int,
    val lastErrorCode: Int,
    val lastErrorMessage: String
) {
    val isSuccess: Boolean get() = value != null
}

/**
 * Thread-safe, provider-agnostic multi-key rotator (`KeyRotator`).
 *
 * Designed for Gemini, Groq, OpenRouter, Hugging Face, and other API key pools:
 * - Automatically rotates to the next healthy key on HTTP 429 (rate limit) or transient 5xx/network errors.
 * - Tracks per-slot cooldown timestamps without crashing or logging secret key values.
 * - Exposes safe masked fingerprints only (`slot#0`, never raw keys).
 */
class KeyRotator(
    val providerName: String,
    private val keysProvider: () -> List<String>,
    private val rateLimitCooldownMs: Long = DEFAULT_RATE_LIMIT_COOLDOWN_MS,
    private val transientCooldownMs: Long = DEFAULT_TRANSIENT_COOLDOWN_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 45_000L
        const val DEFAULT_TRANSIENT_COOLDOWN_MS = 10_000L

        fun maskSlotLabel(slotIndex: Int, key: String): String =
            if (key.length >= 6) "$slotIndex:${key.take(2)}…${key.takeLast(2)}" else "$slotIndex:***"
    }

    private val roundRobin = AtomicInteger(0)
    private val cooldownUntilMs = ConcurrentHashMap<Int, Long>()

    fun configuredKeyCount(): Int = sanitizedKeys().size

    fun activeHealthyCount(): Int {
        val now = clockMs()
        val keys = sanitizedKeys()
        return keys.indices.count { idx -> (cooldownUntilMs[idx] ?: 0L) <= now }
    }

    fun markRateLimited(slotIndex: Int, cooldownMs: Long = rateLimitCooldownMs) {
        cooldownUntilMs[slotIndex] = clockMs() + cooldownMs.coerceAtLeast(1_000L)
    }

    fun markTransientFailure(slotIndex: Int, cooldownMs: Long = transientCooldownMs) {
        cooldownUntilMs[slotIndex] = clockMs() + cooldownMs.coerceAtLeast(1_000L)
    }

    fun clearCooldowns() {
        cooldownUntilMs.clear()
    }

    /**
     * Returns candidate `(slotIndex, apiKey)` pairs prioritizing non-cooled-down slots in round-robin order.
     */
    fun nextOrderedCandidates(): List<Pair<Int, String>> {
        val keys = sanitizedKeys()
        if (keys.isEmpty()) return emptyList()
        val now = clockMs()
        val start = Math.floorMod(roundRobin.getAndIncrement(), keys.size)
        val healthy = mutableListOf<Pair<Int, String>>()
        val cooled = mutableListOf<Pair<Int, String>>()
        for (offset in keys.indices) {
            val idx = (start + offset) % keys.size
            val pair = idx to keys[idx]
            if ((cooldownUntilMs[idx] ?: 0L) <= now) {
                healthy += pair
            } else {
                cooled += pair
            }
        }
        return healthy + cooled
    }

    /**
     * Executes [block] across available keys, automatically rotating on HTTP 429 or transient errors.
     * Never throws for exhausted keys — returns a clean [KeyRotationOutcome].
     */
    suspend fun <T> executeWithRotation(
        block: suspend (slotIndex: Int, apiKey: String) -> KeyAttemptResult<T>
    ): KeyRotationOutcome<T> {
        val candidates = nextOrderedCandidates()
        if (candidates.isEmpty()) {
            return KeyRotationOutcome(
                value = null,
                providerName = providerName,
                usedKeySlotIndex = -1,
                attempts = 0,
                lastErrorCode = 0,
                lastErrorMessage = "$providerName ke liye koi API key configure nahi hai."
            )
        }

        var attempts = 0
        var lastCode = 0
        var lastMsg = "All $providerName keys failed."

        for ((slotIdx, key) in candidates) {
            attempts++
            val result = runCatching { block(slotIdx, key) }
                .getOrElse { err ->
                    KeyAttemptResult.RetryableError(0, err.message ?: "Network error")
                }

            when (result) {
                is KeyAttemptResult.Success -> {
                    cooldownUntilMs.remove(slotIdx)
                    return KeyRotationOutcome(
                        value = result.value,
                        providerName = providerName,
                        usedKeySlotIndex = slotIdx,
                        attempts = attempts,
                        lastErrorCode = 200,
                        lastErrorMessage = ""
                    )
                }
                is KeyAttemptResult.RetryableError -> {
                    lastCode = result.httpCode
                    lastMsg = result.reason
                    if (result.httpCode == 429) {
                        markRateLimited(slotIdx)
                    } else {
                        markTransientFailure(slotIdx)
                    }
                }
                is KeyAttemptResult.FatalError -> {
                    return KeyRotationOutcome(
                        value = null,
                        providerName = providerName,
                        usedKeySlotIndex = slotIdx,
                        attempts = attempts,
                        lastErrorCode = result.httpCode,
                        lastErrorMessage = result.reason
                    )
                }
            }
        }

        return KeyRotationOutcome(
            value = null,
            providerName = providerName,
            usedKeySlotIndex = -1,
            attempts = attempts,
            lastErrorCode = lastCode,
            lastErrorMessage = "$providerName: $lastMsg (sabhi $attempts key slots try kar liye gaye)"
        )
    }

    private fun sanitizedKeys(): List<String> =
        runCatching { keysProvider() }.getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}
