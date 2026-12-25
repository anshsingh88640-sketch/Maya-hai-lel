package com.example.youtube.department

import java.util.Locale

/**
 * Copyright, Originality, Anti-Spam & Monetization Policy Checker
 * for Maya's YouTube Department.
 */
object YouTubePolicyChecker {

    private val spamClickbaitTerms = listOf(
        "free money hack", "get rich overnight", "100% guaranteed profit", "sub4sub",
        "unlimited views trick", "bypass copyright", "cracked apk", "free paid course"
    )

    private val copyrightRiskTerms = listOf(
        "full movie upload", "reupload song", "no credit needed", "rip spotify",
        "download netflix", "leaked episode", "raw movie clip"
    )

    fun auditDraft(
        title: String,
        description: String,
        scriptExcerpt: String = ""
    ): PolicyAuditResult {
        val warnings = mutableListOf<String>()
        val suggestions = mutableListOf<String>()
        val combined = "$title $description $scriptExcerpt".lowercase(Locale.ROOT)
        var score = 100

        if (title.trim().length < 8) {
            warnings += "Title is too short (< 8 chars)."
            score -= 10
        }
        if (title.length > 100) {
            warnings += "Title exceeds YouTube 100-character limit."
            score -= 15
        }
        val uppercaseRatio = if (title.isNotBlank()) {
            title.count { it.isUpperCase() }.toFloat() / title.count { it.isLetter() }.coerceAtLeast(1)
        } else 0f
        if (uppercaseRatio > 0.7f && title.count { it.isLetter() } > 8) {
            warnings += "Excessive ALL-CAPS in title may look spammy."
            score -= 10
        }

        spamClickbaitTerms.filter { combined.contains(it) }.forEach { term ->
            warnings += "Policy risk / misleading claim detected: '$term'."
            score -= 25
        }
        copyrightRiskTerms.filter { combined.contains(it) }.forEach { term ->
            warnings += "High copyright strike risk detected: '$term'."
            score -= 35
        }

        // Duplicate/repetitive phrase check
        val words = scriptExcerpt.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.length > 3 }
        if (words.size >= 24) {
            val uniqueRatio = words.toSet().size.toFloat() / words.size
            if (uniqueRatio < 0.35f) {
                warnings += "Script appears heavily repetitive (low originality / reuse risk)."
                score -= 20
            }
        }

        if (description.trim().length < 40) {
            suggestions += "Add a clear summary, timestamps/chapters, and relevant context in the description."
        }
        if (combined.contains("ai generated") || combined.contains("synthetic")) {
            suggestions += "Remember to mark YouTube's altered/synthetic content disclosure if applicable."
        }
        if (warnings.isEmpty()) {
            suggestions += "Verify audio/B-roll licenses before uploading."
        }

        val finalScore = score.coerceIn(0, 100)
        return PolicyAuditResult(
            passed = finalScore >= 70 && warnings.none { it.contains("copyright strike", true) },
            score = finalScore,
            warnings = warnings,
            suggestions = suggestions
        )
    }
}
