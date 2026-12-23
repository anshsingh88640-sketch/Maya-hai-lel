package com.example.ai

import com.example.db.MayaMemoryRepository
import java.util.Locale

/**
 * Low-API Context Hygiene helper (`LowApiContextBuilder`):
 * Keeps full conversation history & memories locally in Room, while sending only a
 * compact rolling summary + top 2–3 locally keyword-matched memory snippets per cloud request.
 * Zero extra API calls, zero impact on Google Aoede voice streaming.
 */
object LowApiContextBuilder {

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "have", "what", "when", "where",
        "your", "about", "into", "just", "like", "know", "want", "need", "help", "please",
        "maya", "ansh", "babu", "jaan", "mera", "meri", "mere", "tum", "tumhare", "mujhe",
        "kaise", "kaisa", "kya", "hai", "hain", "tha", "thi", "the", "karo", "batao", "dikhao",
        "nahi", "haan", "abhi", "aaj", "kal", "mein", "par", "se", "ko", "ki", "ka", "ke"
    )

    suspend fun buildRelevantMemorySnippets(
        memoryRepo: MayaMemoryRepository,
        userText: String,
        maxSnippets: Int = 3
    ): List<String> {
        val keywords = extractKeywords(userText)
        val pool = runCatching { memoryRepo.getRecentMemoriesSnapshot(40) }.getOrDefault(emptyList())
        if (pool.isEmpty()) return emptyList()

        val scoredMatches = pool
            .map { entity ->
                val haystack = "${entity.category} ${entity.tags} ${entity.content}".lowercase(Locale.ROOT)
                var score = 0
                if (entity.category.equals("emotional_memory", ignoreCase = true)) score += 1
                for (kw in keywords) {
                    if (haystack.contains(kw)) score += 4
                }
                entity to score
            }
            .filter { (_, score) -> keywords.isEmpty() || score >= 4 }
            .sortedWith(
                compareByDescending<Pair<com.example.db.MemoryEntity, Int>> { it.second }
                    .thenByDescending { it.first.createdAt }
            )
            .take(maxSnippets)
            .map { (entity, _) ->
                val tag = entity.tags.ifBlank { entity.category }
                "[$tag] ${entity.content.take(140)}"
            }

        if (scoredMatches.isNotEmpty()) return scoredMatches

        // Short rolling summary fallback from the newest 2 local memories
        return pool.take(2).map { entity ->
            val tag = entity.tags.ifBlank { entity.category }
            "[recent:$tag] ${entity.content.take(110)}"
        }
    }

    fun buildRollingSummaryLine(snippets: List<String>, maxChars: Int = 260): String {
        if (snippets.isEmpty()) return ""
        val joined = snippets.joinToString(" | ")
        return if (joined.length > maxChars) joined.take(maxChars - 1) + "…" else joined
    }

    private fun extractKeywords(text: String): Set<String> {
        return text.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()
    }
}
