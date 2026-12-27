package com.example.youtube

import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.EmbeddedSkillPromptTemplates
import com.example.ai.RouterRequest
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class VoiceRenderConfig(
    val engine: String = "coqui_tts",
    val speaker: String = "maya_natural_hinglish",
    val language: String = "hinglish",
    val speed: Double = 1.03,
    val emotion: String = "warm_engaging"
) {
    fun toJson(): JSONObject = JSONObject()
        .put("engine", engine)
        .put("speaker", speaker)
        .put("language", language)
        .put("speed", speed)
        .put("emotion", emotion)
}

data class VideoStyleConfig(
    val workerEngine: String = "money_printer_turbo", // money_printer_turbo | short_gpt | clips_studio
    val aspectRatio: String = "9:16",                 // 9:16 | 16:9
    val durationTargetSeconds: Int = 45,
    val captionStyle: String = "bold_dynamic_clean",
    val visualTheme: String = "original_broll_motion",
    val zeroReusedTemplates: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject()
        .put("worker_engine", workerEngine)
        .put("aspect_ratio", aspectRatio)
        .put("duration_target_seconds", durationTargetSeconds)
        .put("caption_style", captionStyle)
        .put("visual_theme", visualTheme)
        .put("zero_reused_templates", zeroReusedTemplates)
}

data class DailyVideoPlan(
    val id: String,
    val dateIso: String,
    val topic: String,
    val format: String,                 // shorts | long
    val language: String,               // hinglish | hindi | english
    val hook3s: String,
    val humanizedScript: String,
    val pacingNotes: String,
    val titleOptions: List<String>,     // Exactly 3 clickable, non-spammy options
    val description: String,            // SEO-friendly hook + summary + CTA
    val tags: List<String>,
    val hashtags: List<String>,
    val voiceConfig: VoiceRenderConfig,
    val styleConfig: VideoStyleConfig,
    val monetizationSafetyNote: String,
    val insightsUsedSummary: String,
    val generationSource: String        // "AI_ROUTER:<provider>" or "LOCAL_FALLBACK"
)

/**
 * Automated Daily Unique & Monetization-Safe Video Spec + Metadata Generator.
 *
 * Applies:
 * - Self-improvement insights from YouTubeAnalyticsSelfImprovementEngine
 * - `blader/humanizer` anti-AI-cliché rules & sanitizer
 * - `aws-samples/sample-claude-code-agent-team` (Researcher -> Scriptwriter -> Reviewer)
 * - `zhuyansen/awesome-claude-video-skills` (3s hook, pacing, monetization safety)
 * - Avoids repeating recently generated titles/topics stored in ReadyToUploadStore.
 */
class DailyVideoMetadataGenerator(
    private val apiRouter: ApiRouterManager? = null
) {
    companion object {
        private val BANNED_AI_CLICHES = listOf(
            "delve into", "delve", "game-changer", "game changer",
            "in today's fast-paced world", "unlock the power", "unleash",
            "revolutionize", "dive deep into", "dive deep", "embark on",
            "testament to", "elevate your", "seamless", "leverage"
        )

        fun todayIso(date: Date = Date()): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)

        /**
         * Strips robotic AI clichés so voiceover scripts and titles sound like a real creator.
         */
        fun humanizeText(raw: String): String {
            var cleaned = raw.trim()
            BANNED_AI_CLICHES.forEach { phrase ->
                val regex = Regex("\\b${Regex.escape(phrase)}\\b", RegexOption.IGNORE_CASE)
                cleaned = cleaned.replace(regex, "")
            }
            return cleaned
                .replace(Regex(" {2,}"), " ")
                .replace(Regex("\\s+([,.!?])"), "$1")
                .trim()
        }
    }

    suspend fun generateDailyPlan(
        insights: ChannelGrowthInsights,
        recentTitlesToAvoid: List<String> = emptyList(),
        format: String = "shorts",
        language: String = "hinglish",
        workerEngine: String = "money_printer_turbo",
        requestedTopic: String = "",
        dateIso: String = todayIso()
    ): DailyVideoPlan {
        val normalizedFormat = if (format.lowercase(Locale.ROOT) == "long") "long" else "shorts"
        val aspectRatio = if (normalizedFormat == "long") "16:9" else "9:16"
        val durationSec = if (normalizedFormat == "long") 360 else 48
        val safeLanguage = language.lowercase(Locale.ROOT).ifBlank { "hinglish" }
        val voiceConfig = VoiceRenderConfig(
            engine = "coqui_tts",
            speaker = when (safeLanguage) {
                "hindi" -> "maya_natural_hindi"
                "english" -> "maya_natural_english"
                else -> "maya_natural_hinglish"
            },
            language = safeLanguage
        )
        val styleConfig = VideoStyleConfig(
            workerEngine = workerEngine,
            aspectRatio = aspectRatio,
            durationTargetSeconds = durationSec
        )

        val focusTopic = requestedTopic.trim().ifBlank {
            pickFreshTopic(insights.topTopics, recentTitlesToAvoid, dateIso)
        }

        val prompt = buildDailyPrompt(
            topic = focusTopic,
            insights = insights,
            recentTitlesToAvoid = recentTitlesToAvoid,
            format = normalizedFormat,
            language = safeLanguage,
            durationSec = durationSec
        )

        // Try live AI routing through Maya's existing ApiRouterManager when configured
        val routed = if (apiRouter != null && apiRouter.hasAnyConfiguredProvider()) {
            apiRouter.route(
                RouterRequest(
                    prompt = prompt,
                    systemInstruction = EmbeddedSkillPromptTemplates.MULTI_ROLE_AGENT_TEAM.systemPrompt +
                        "\n\n" + EmbeddedSkillPromptTemplates.HUMANIZER_EDITOR.systemPrompt +
                        "\n\n" + EmbeddedSkillPromptTemplates.VIDEO_RETENTION_MONETIZATION.systemPrompt,
                    taskProfile = AiTaskProfile.CODING_REASONING_STRUCTURED,
                    expectJson = true,
                    requiredJsonKeys = listOf("hook_3s", "script", "title_options", "description", "tags"),
                    maxTokens = 1400,
                    temperature = 0.78
                )
            ).getOrNull()
        } else null

        val json = routed?.parsedJson ?: routed?.text?.let { ApiRouterManager.repairAndParseJson(it) }
        if (json != null) {
            return parseAiPlan(
                json = json,
                dateIso = dateIso,
                fallbackTopic = focusTopic,
                format = normalizedFormat,
                language = safeLanguage,
                voiceConfig = voiceConfig,
                styleConfig = styleConfig,
                insights = insights,
                sourceLabel = "AI_ROUTER:${routed?.provider?.displayName ?: "Router"}"
            )
        }

        // Honest deterministic structured fallback when offline or no LLM provider key is configured
        return buildStructuredFallbackPlan(
            dateIso = dateIso,
            topic = focusTopic,
            format = normalizedFormat,
            language = safeLanguage,
            voiceConfig = voiceConfig,
            styleConfig = styleConfig,
            insights = insights
        )
    }

    private fun buildDailyPrompt(
        topic: String,
        insights: ChannelGrowthInsights,
        recentTitlesToAvoid: List<String>,
        format: String,
        language: String,
        durationSec: Int
    ): String = buildString {
        appendLine("DATE: ${todayIso()}")
        appendLine("FORMAT: $format (${durationSec}s target)")
        appendLine("LANGUAGE: $language")
        appendLine("SUGGESTED FRESH TOPIC: $topic")
        appendLine()
        appendLine(insights.toPromptFeedbackBlock())
        if (recentTitlesToAvoid.isNotEmpty()) {
            appendLine()
            appendLine("DO NOT REPEAT THESE RECENT TITLES OR ANGLES:")
            recentTitlesToAvoid.take(8).forEach { appendLine("- $it") }
        }
        appendLine()
        appendLine("MONETIZATION-SAFE REQUIREMENTS:")
        appendLine("- 100% original narrative commentary (zero reused-content templates).")
        appendLine("- Natural spoken creator voice (apply humanizer rules — no robotic AI phrasing).")
        appendLine("- Strong 3-second hook matching winning hook style (${insights.bestHookStyle}).")
        appendLine("- Clickable yet honest titles (~${insights.idealTitleLengthChars} chars), zero spam/clickbait.")
        appendLine()
        appendLine("Return strict JSON ONLY with keys:")
        appendLine("""{""")
        appendLine("""  "topic": "string",""")
        appendLine("""  "hook_3s": "string",""")
        appendLine("""  "script": "complete humanized voiceover script ready for Coqui TTS",""")
        appendLine("""  "pacing_notes": "string",""")
        appendLine("""  "title_options": ["Title 1", "Title 2", "Title 3"],""")
        appendLine("""  "description": "SEO description with hook, summary, and CTA",""")
        appendLine("""  "tags": ["tag1", "tag2", "..."],""")
        appendLine("""  "hashtags": ["#tag1", "#tag2", "#tag3"],""")
        appendLine("""  "monetization_safety_note": "short compliance note"""")
        appendLine("""}""")
    }

    private fun parseAiPlan(
        json: JSONObject,
        dateIso: String,
        fallbackTopic: String,
        format: String,
        language: String,
        voiceConfig: VoiceRenderConfig,
        styleConfig: VideoStyleConfig,
        insights: ChannelGrowthInsights,
        sourceLabel: String
    ): DailyVideoPlan {
        val topic = humanizeText(json.optString("topic").ifBlank { fallbackTopic })
        val hook = humanizeText(json.optString("hook_3s"))
        val script = humanizeText(json.optString("script"))
        val pacing = json.optString("pacing_notes").ifBlank { insights.recommendedPacing }

        val rawTitles = json.optJSONArray("title_options")?.toStringList().orEmpty()
            .map { humanizeText(it) }
            .filter { it.isNotBlank() }
        val titles = ensureThreeTitles(rawTitles, topic)

        val description = humanizeText(json.optString("description")).ifBlank {
            buildSeoDescription(topic, hook, insights.bestHookStyle, language)
        }
        val tags = json.optJSONArray("tags")?.toStringList().orEmpty()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(12)
            .ifEmpty { buildDefaultTags(topic, insights.topTopics) }

        val hashtags = json.optJSONArray("hashtags")?.toStringList().orEmpty()
            .map { if (it.startsWith("#")) it.trim() else "#${it.trim().replace(" ", "")}" }
            .filter { it.length > 1 }
            .distinct()
            .take(6)
            .ifEmpty { tags.take(4).map { "#${it.replace(Regex("[^a-zA-Z0-9]"), "")}" }.filter { it.length > 1 } }

        val safety = json.optString("monetization_safety_note")
            .ifBlank { "Original creator commentary, humanized voiceover, clean pacing, manual upload review." }

        return DailyVideoPlan(
            id = "daily_${dateIso}_${UUID.randomUUID().toString().take(6)}",
            dateIso = dateIso,
            topic = topic,
            format = format,
            language = language,
            hook3s = hook.ifBlank { script.take(110) },
            humanizedScript = script,
            pacingNotes = pacing,
            titleOptions = titles,
            description = description,
            tags = tags,
            hashtags = hashtags,
            voiceConfig = voiceConfig,
            styleConfig = styleConfig,
            monetizationSafetyNote = safety,
            insightsUsedSummary = insights.summaryLine,
            generationSource = sourceLabel
        )
    }

    private fun buildStructuredFallbackPlan(
        dateIso: String,
        topic: String,
        format: String,
        language: String,
        voiceConfig: VoiceRenderConfig,
        styleConfig: VideoStyleConfig,
        insights: ChannelGrowthInsights
    ): DailyVideoPlan {
        val hook = if (language == "english") {
            "Wait—most people miss this one detail about $topic, and it changes everything."
        } else {
            "Ruko — $topic ke baare mein 90% log ek chhoti si cheez miss kar dete hain, jo sab badal deti hai."
        }

        val script = humanizeText(
            if (language == "english") {
                """
                $hook
                Here is what actually works right now. First, drop the complicated setup and focus on one clear moment viewers care about.
                Notice how ${insights.bestHookStyle.lowercase(Locale.ROOT)} keeps attention locked past the three-second mark? That is where real watch-time starts.
                Now test this single habit on your next project and watch what changes in the comments.
                Tell me below which step surprised you most—I read every single reply.
                """.trimIndent()
            } else {
                """
                $hook
                Seedhi baat karte hain. Pehle extra complexity hatao aur sirf ek clear idea pe focus karo jo viewer ko turant samajh aaye.
                Dekha kaise pehle 3 second mein curiosity banti hai? Yahi se actual watch-time aur retention start hota hai.
                Aaj is ek angle ko apni next video mein try karke dekho — result khud comments mein dikhega.
                Ab comment mein batao ki agla topic kaunsa cover karun — main har reply padhti hoon!
                """.trimIndent()
            }
        )

        val titles = ensureThreeTitles(emptyList(), topic)
        val tags = buildDefaultTags(topic, insights.topTopics)
        val hashtags = tags.take(4).map { "#${it.replace(Regex("[^a-zA-Z0-9]"), "")}" }.filter { it.length > 1 }

        return DailyVideoPlan(
            id = "daily_${dateIso}_${UUID.randomUUID().toString().take(6)}",
            dateIso = dateIso,
            topic = topic,
            format = format,
            language = language,
            hook3s = hook,
            humanizedScript = script,
            pacingNotes = insights.recommendedPacing,
            titleOptions = titles,
            description = buildSeoDescription(topic, hook, insights.bestHookStyle, language),
            tags = tags,
            hashtags = hashtags,
            voiceConfig = voiceConfig,
            styleConfig = styleConfig,
            monetizationSafetyNote = "Original narrative draft (no LLM key configured — review script before rendering). Safe for manual YouTube upload.",
            insightsUsedSummary = insights.summaryLine,
            generationSource = "LOCAL_FALLBACK"
        )
    }

    private fun pickFreshTopic(
        topTopics: List<String>,
        recentTitles: List<String>,
        dateIso: String
    ): String {
        val recentLower = recentTitles.joinToString(" ").lowercase(Locale.ROOT)
        val seedTopic = topTopics.firstOrNull { t -> !recentLower.contains(t.lowercase(Locale.ROOT)) }
            ?: topTopics.firstOrNull()
            ?: "smart daily creator habits"

        val angles = listOf(
            "One mistake everyone makes with $seedTopic",
            "How to actually stand out in $seedTopic ($dateIso)",
            "The quiet shift happening in $seedTopic right now",
            "3 practical tweaks for better $seedTopic results",
            "What nobody tells beginners about $seedTopic"
        )
        return angles.firstOrNull { angle ->
            recentTitles.none { it.equals(angle, ignoreCase = true) }
        } ?: angles.first()
    }

    private fun ensureThreeTitles(candidates: List<String>, topic: String): List<String> {
        val cleanTopic = topic.trim().replaceFirstChar { it.uppercaseChar() }.take(38)
        val defaults = listOf(
            "Why $cleanTopic Works Better Than You Think",
            "Stop Doing $cleanTopic Wrong (Simple Fix)",
            "The Real Secret Behind $cleanTopic"
        )
        val merged = (candidates + defaults).distinctBy { it.lowercase(Locale.ROOT) }.take(3)
        return merged.map { it.take(70) }
    }

    private fun buildSeoDescription(topic: String, hook: String, winningHook: String, language: String): String =
        if (language == "english") {
            """
            $hook

            Today we break down $topic in a simple, practical way — no fluff, just what actually works based on real audience feedback ($winningHook).

            What topic should we cover next? Drop it in the comments below!
            """.trimIndent()
        } else {
            """
            $hook

            Aaj hum $topic ko bilkul simple aur practical tareeke se samajhte hain — bina kisi boring filler ke, real channel insights ($winningHook) ke saath.

            Agla video kis topic par chahiye? Comment mein zaroor batana!
            """.trimIndent()
        }

    private fun buildDefaultTags(topic: String, topTopics: List<String>): List<String> {
        val topicWords = topic.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
        return (topTopics + topicWords + listOf("youtube shorts", "creator tips", "hindi tech", "original content"))
            .distinct()
            .take(10)
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
}
