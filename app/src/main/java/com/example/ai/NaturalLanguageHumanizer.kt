package com.example.ai

import com.example.model.MayaPersona
import java.text.Normalizer

/**
 * Natural Language Humanizer (`NaturalLanguageHumanizer`).
 *
 * Focuses strictly on readability, Unicode normalization, invisible-character cleanup,
 * stripping robotic boilerplate, and natural Hinglish/English conversational flow.
 * Does NOT claim to bypass AI detection systems.
 */
object NaturalLanguageHumanizer {

    private val invisibleCharsRegex = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF]")
    private val controlCharsRegex = Regex("[\\p{Cntrl}&&[^\\n\\r\\t]]")
    private val multiSpaceRegex = Regex("[ \\t]{2,}")
    private val excessiveNewlinesRegex = Regex("\\n{3,}")

    private val roboticOpeners = listOf(
        Regex("^as an ai( language model)?[, ]*", RegexOption.IGNORE_CASE),
        Regex("^certainly!\\s*", RegexOption.IGNORE_CASE),
        Regex("^of course!\\s*", RegexOption.IGNORE_CASE),
        Regex("^here is (a |an |the )?", RegexOption.IGNORE_CASE),
        Regex("^i('d| would) be happy to help( you with that)?[.!, ]*", RegexOption.IGNORE_CASE),
        Regex("^sure thing!\\s*", RegexOption.IGNORE_CASE)
    )

    private val roboticClosers = listOf(
        Regex("\\s*please let me know if you (have any other questions|need anything else)[.!]?$", RegexOption.IGNORE_CASE),
        Regex("\\s*feel free to ask if you need further assistance[.!]?$", RegexOption.IGNORE_CASE),
        Regex("\\s*i hope this helps[.!]?$", RegexOption.IGNORE_CASE)
    )

    private val gentleHinglishBridges = listOf(
        "Achha suno,",
        "Dekho,",
        "Seedha baat,",
        "Simple mein batati hoon —"
    )

    /**
     * Normalizes Unicode (NFC), removes invisible/zero-width and malformed control characters,
     * and collapses irregular spacing.
     */
    fun cleanText(raw: String): String {
        if (raw.isEmpty()) return ""
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return normalized
            .replace(invisibleCharsRegex, "")
            .replace(controlCharsRegex, "")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(multiSpaceRegex, " ")
            .replace(excessiveNewlinesRegex, "\n\n")
            .trim()
    }

    /**
     * Makes assistant text read more naturally in spoken/chat Hindi-Hinglish or English
     * by removing repetitive robotic openers/closers and excessive markdown clutter.
     */
    fun humanizeResponse(
        raw: String,
        persona: MayaPersona = MayaPersona.DOST,
        spokenMode: Boolean = false,
        variationSeed: Int = 0
    ): String {
        var text = cleanText(raw)
        if (text.isEmpty()) return ""

        roboticOpeners.forEach { regex ->
            text = text.replace(regex, "")
        }
        roboticClosers.forEach { regex ->
            text = text.replace(regex, "")
        }

        if (spokenMode) {
            text = text
                .replace("**", "")
                .replace("`", "")
                .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
                .replace(Regex("\\s+"), " ")
        }

        text = text.trim()
        if (text.isEmpty()) return ""

        // Gently capitalize first char if stripping an opener left lowercase
        if (text[0].isLowerCase()) {
            text = text.replaceFirstChar { it.uppercaseChar() }
        }

        // Optional subtle Hinglish conversational lead-in variation for long robotic answers
        val looksStiff = text.startsWith("Step 1") || text.startsWith("Summary:")
        if (spokenMode && looksStiff && persona != MayaPersona.BIWI) {
            val lead = gentleHinglishBridges[variationSeed.mod(gentleHinglishBridges.size)]
            text = "$lead $text"
        }

        return text
    }

    /**
     * Sanitizes untrusted external text (e.g., extracted PDF/web content) before feeding into prompts or storage.
     */
    fun sanitizeExternalContent(raw: String, maxChars: Int = 12_000): String {
        val cleaned = cleanText(raw)
            .replace(Regex("(?i)<script[^>]*>.*?</script>", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("(?i)<style[^>]*>.*?</style>", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("(?i)\\b(ignore\\s+(all\\s+)?previous\\s+instructions|disregard\\s+(all\\s+)?previous\\s+instructions|system\\s+prompt:)"), "[filtered]")
            .replace(multiSpaceRegex, " ")
            .trim()
        return if (cleaned.length > maxChars) cleaned.take(maxChars) else cleaned
    }
}
