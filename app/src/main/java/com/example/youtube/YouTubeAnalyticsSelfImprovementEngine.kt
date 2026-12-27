package com.example.youtube

import java.util.Locale
import kotlin.math.roundToInt

data class ChannelGrowthInsights(
    val channelTitle: String,
    val analyzedVideoCount: Int,
    val bestPerformingTitle: String,
    val bestHookStyle: String,
    val topTopics: List<String>,
    val idealTitleLengthChars: Int,
    val recommendedPacing: String,
    val averageEngagementRatePercent: Double,
    val audienceSignals: List<String>,
    val summaryLine: String
) {
    /**
     * Compact verified feedback block injected straight into the next daily script generation prompt
     * so every new video improves directly from real channel performance.
     */
    fun toPromptFeedbackBlock(): String = buildString {
        appendLine("VERIFIED CHANNEL SELF-IMPROVEMENT INSIGHTS (from last $analyzedVideoCount videos):")
        if (bestPerformingTitle.isNotBlank()) {
            appendLine("- Top video: \"$bestPerformingTitle\"")
        }
        appendLine("- Winning hook style: $bestHookStyle")
        appendLine("- Ideal title length: ~$idealTitleLengthChars characters")
        appendLine("- Recommended pacing: $recommendedPacing")
        appendLine("- Avg engagement rate (likes+comments/views): ${String.format(Locale.US, "%.2f", averageEngagementRatePercent)}%")
        if (topTopics.isNotEmpty()) {
            appendLine("- Top topics/tags: ${topTopics.joinToString(", ")}")
        }
        if (audienceSignals.isNotEmpty()) {
            appendLine("- Audience comment signals / requests:")
            audienceSignals.take(4).forEach { appendLine("  * $it") }
        }
    }.trim()
}

/**
 * Self-Improvement Loop Analyzer for Maya's Daily YouTube Pipeline.
 *
 * Analyzes real fetched YouTube Data API v3 video stats (views, likes, comments, tags, titles)
 * and viewer comments to infer what hook style, title length, topics, and pacing performed best.
 */
object YouTubeAnalyticsSelfImprovementEngine {

    fun analyze(
        analytics: YouTubeChannelAnalytics,
        commentsByVideoId: Map<String, List<String>> = emptyMap()
    ): ChannelGrowthInsights {
        val videos = analytics.videos
        if (videos.isEmpty()) {
            return ChannelGrowthInsights(
                channelTitle = analytics.channelTitle.ifBlank { "Your Channel" },
                analyzedVideoCount = 0,
                bestPerformingTitle = "",
                bestHookStyle = "Bold curiosity question (0–3s visual tension)",
                topTopics = analytics.topPerformingTopics.ifEmpty { listOf("storytelling", "how-to", "behind-the-scenes") },
                idealTitleLengthChars = 48,
                recommendedPacing = "Fast 3–4s visual/beat changes with crisp open loops",
                averageEngagementRatePercent = 0.0,
                audienceSignals = emptyList(),
                summaryLine = "No previous videos analyzed yet — using baseline high-retention creator insights."
            )
        }

        // Rank by combined performance score: views + weighted likes & comments
        val ranked = videos.sortedByDescending { v ->
            v.viewCount + (v.likeCount * 12L) + (v.commentCount * 25L)
        }
        val topHalf = ranked.take(((ranked.size + 1) / 2).coerceAtLeast(1))
        val best = ranked.first()

        // 1. Infer winning hook style from top-half titles
        val hookCounts = linkedMapOf(
            "Curiosity Question Hook" to 0,
            "Number / Listicle Hook" to 0,
            "Contrarian / Secret Hook" to 0,
            "How-To / Result Hook" to 0,
            "Direct Story Hook" to 0
        )
        topHalf.forEach { v ->
            val t = v.title.lowercase(Locale.ROOT)
            when {
                t.contains("?") || t.startsWith("why ") || t.startsWith("kyu ") || t.startsWith("kya ") ->
                    hookCounts["Curiosity Question Hook"] = hookCounts.getValue("Curiosity Question Hook") + 1
                Regex("\\b\\d+\\b").containsMatchIn(t) ->
                    hookCounts["Number / Listicle Hook"] = hookCounts.getValue("Number / Listicle Hook") + 1
                t.contains("secret") || t.contains("mistake") || t.contains("stop") || t.contains("truth") || t.contains("mat ") ->
                    hookCounts["Contrarian / Secret Hook"] = hookCounts.getValue("Contrarian / Secret Hook") + 1
                t.contains("how to") || t.contains("kaise") || t.contains("trick") || t.contains("hack") ->
                    hookCounts["How-To / Result Hook"] = hookCounts.getValue("How-To / Result Hook") + 1
                else ->
                    hookCounts["Direct Story Hook"] = hookCounts.getValue("Direct Story Hook") + 1
            }
        }
        val winningHook = hookCounts.entries.maxByOrNull { it.value }?.key ?: "Curiosity Question Hook"

        // 2. Ideal title length from top performers
        val avgTitleLen = topHalf.map { it.title.trim().length }.average().roundToInt().coerceIn(28, 65)

        // 3. Weighted topic / tag extraction
        val topicScores = mutableMapOf<String, Double>()
        videos.forEach { v ->
            val weight = 1.0 + (v.viewCount.toDouble() / (best.viewCount.coerceAtLeast(1L).toDouble()))
            val candidates = if (v.tags.isNotEmpty()) {
                v.tags
            } else {
                v.title.split(Regex("[^A-Za-z0-9]+")).filter { it.length >= 4 }
            }
            candidates.forEach { raw ->
                val key = raw.trim().lowercase(Locale.ROOT)
                if (key.length in 2..28 && key !in STOP_WORDS) {
                    topicScores[key] = (topicScores[key] ?: 0.0) + weight
                }
            }
        }
        val topTopics = topicScores.entries
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key }
            .ifEmpty { analytics.topPerformingTopics }

        // 4. Engagement rate calculation
        val avgEngagement = videos.mapNotNull { v ->
            if (v.viewCount <= 0L) null
            else ((v.likeCount + (v.commentCount * 2L)).toDouble() / v.viewCount.toDouble()) * 100.0
        }.let { rates -> if (rates.isEmpty()) 0.0 else rates.average() }

        // 5. Recommended pacing derived from engagement & title compactness
        val pacing = when {
            avgEngagement >= 6.0 -> "Tight 3–4s cuts with punchy micro-payoffs (audience engages strongly with brisk pacing)"
            avgTitleLen <= 45 -> "Fast visual hook in 2s, crisp 4–5s beat shifts, zero filler intros"
            else -> "Story-driven 5–6s beats with an open loop at 12s and clear payoff before closing CTA"
        }

        // 6. Real audience comment signals (questions & requests prioritized)
        val allComments = commentsByVideoId.values.flatten()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 10..200 }
        val audienceSignals = allComments
            .sortedByDescending { c ->
                val lower = c.lowercase(Locale.ROOT)
                var score = 0
                if (c.contains("?")) score += 4
                if (lower.contains("part 2") || lower.contains("next") || lower.contains("banao") || lower.contains("make")) score += 3
                if (lower.contains("love") || lower.contains("best") || lower.contains("helpful")) score += 1
                score
            }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(5)

        val summary = "Top hook: $winningHook • ~${avgTitleLen}ch titles • ${String.format(Locale.US, "%.1f", avgEngagement)}% eng (${videos.size} videos)"

        return ChannelGrowthInsights(
            channelTitle = analytics.channelTitle.ifBlank { "Your Channel" },
            analyzedVideoCount = videos.size,
            bestPerformingTitle = best.title,
            bestHookStyle = winningHook,
            topTopics = topTopics,
            idealTitleLengthChars = avgTitleLen,
            recommendedPacing = pacing,
            averageEngagementRatePercent = avgEngagement,
            audienceSignals = audienceSignals,
            summaryLine = summary
        )
    }

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "your", "have",
        "video", "shorts", "short", "part", "kaise", "karo", "kare", "hain", "mein"
    )
}
