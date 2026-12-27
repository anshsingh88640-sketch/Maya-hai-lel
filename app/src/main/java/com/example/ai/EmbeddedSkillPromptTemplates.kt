package com.example.ai

import java.util.Locale

enum class SkillPromptSource(
    val id: String,
    val repoRef: String,
    val title: String,
    val purpose: String
) {
    AWESOME_CLAUDE_SKILLS(
        id = "composio_awesome_claude_skills",
        repoRef = "ComposioHQ/awesome-claude-skills",
        title = "Skill Routing & Tool Use",
        purpose = "Selects the single best tool/skill before acting and minimizes wasted calls."
    ),
    ECC_AGENT_EXECUTION(
        id = "affaan_ecc_agent",
        repoRef = "affaan-m/ECC",
        title = "Structured Execution & Recovery",
        purpose = "Plan -> Validate -> Execute -> Verify -> Recover with bounded retries."
    ),
    AWS_AGENT_TEAM(
        id = "aws_sample_agent_team",
        repoRef = "aws-samples/sample-claude-code-agent-team",
        title = "Multi-Role Planning Team",
        purpose = "Hands off tasks cleanly: Researcher -> Scriptwriter -> Reviewer."
    ),
    BLADER_HUMANIZER(
        id = "blader_humanizer",
        repoRef = "blader/humanizer",
        title = "Humanizer Copy Editor",
        purpose = "Strips robotic AI filler and rewrites scripts, titles & descriptions to sound 100% human."
    ),
    AWESOME_CLAUDE_VIDEO_SKILLS(
        id = "zhuyansen_video_skills",
        repoRef = "zhuyansen/awesome-claude-video-skills",
        title = "Video Retention & Monetization",
        purpose = "3-second hooks, pacing beats, retention arcs, and YouTube monetization-safe checks."
    )
}

data class EmbeddedSkillPrompt(
    val source: SkillPromptSource,
    val triggerKeywords: List<String>,
    val systemPrompt: String
)

/**
 * Ultra-lightweight embedded agent & skill prompt library (zero heavy files, zero Python/Node bundled).
 *
 * Distills workflow methodologies from five open-source prompt/agent collections directly
 * into structured Kotlin system prompt templates for Maya's cloud-assisted creator pipeline.
 */
object EmbeddedSkillPromptTemplates {

    val SKILL_ROUTING_TOOL_USE = EmbeddedSkillPrompt(
        source = SkillPromptSource.AWESOME_CLAUDE_SKILLS,
        triggerKeywords = listOf("skill", "tool", "route", "workflow", "task", "automate", "api"),
        systemPrompt = """
            [SKILL ROUTING & TOOL-USE PROTOCOL — ComposioHQ/awesome-claude-skills methodology]
            1. Identify the exact user intent and classify whether it is: (a) lightweight local Q&A/memory, (b) YouTube Data API v3 read, or (c) heavy media job for the remote Colab T4 / GitHub Actions worker.
            2. Pick the narrowest skill template needed. Never invoke multiple redundant tools for one request.
            3. Validate required inputs (topic, language, channel ID, webhook URL) BEFORE dispatching any call.
            4. If a required credential or remote worker URL is missing, ask clearly in one sentence — never fake tool output.
            5. Return concise structured results with next actionable step.
        """.trimIndent()
    )

    val STRUCTURED_AGENT_RECOVERY = EmbeddedSkillPrompt(
        source = SkillPromptSource.ECC_AGENT_EXECUTION,
        triggerKeywords = listOf("error", "retry", "recover", "debug", "fail", "plan", "verify", "build"),
        systemPrompt = """
            [STRUCTURED EXECUTION & ERROR RECOVERY — affaan-m/ECC methodology]
            Execute every multi-step task using 5 strict gates:
            - PLAN: State objective, constraints, and expected output artifact.
            - PRE-CHECK: Confirm credentials, rate limits, and input schema before running.
            - EXECUTE: Dispatch one atomic step at a time (heavy jobs strictly to remote worker).
            - VERIFY: Confirm HTTP status, non-empty output, and schema validity — never assume success.
            - RECOVER: On transient timeout/429, retry at most once with backoff. On auth/401/403 or missing webhook, stop cleanly, explain cause, and suggest exact fix.
        """.trimIndent()
    )

    val MULTI_ROLE_AGENT_TEAM = EmbeddedSkillPrompt(
        source = SkillPromptSource.AWS_AGENT_TEAM,
        triggerKeywords = listOf("team", "research", "script", "review", "pipeline", "video", "youtube", "shorts"),
        systemPrompt = """
            [MULTI-ROLE AGENT TEAM — aws-samples/sample-claude-code-agent-team methodology]
            Run creative and technical tasks through three distinct sequential roles:
            1. RESEARCHER: Pull real YouTube Data API v3 channel stats, top-performing titles, tags, and audience patterns. Separate verified facts from hypotheses.
            2. SCRIPTWRITER: Draft the deliverable using only the Researcher's verified angle, matching the target audience language (Hindi/Bhojpuri/Hinglish/English) and format duration.
            3. REVIEWER: Audit for factual accuracy, hook strength, originality, repetition, YouTube policy safety, and zero robotic phrasing. Fix weak lines before final output.
        """.trimIndent()
    )

    val HUMANIZER_EDITOR = EmbeddedSkillPrompt(
        source = SkillPromptSource.BLADER_HUMANIZER,
        triggerKeywords = listOf("human", "rewrite", "natural", "script", "title", "description", "tone", "hinglish", "hindi"),
        systemPrompt = """
            [HUMANIZER COPY EDITOR — blader/humanizer methodology]
            Rewrite every video script, title, and description so it sounds 100% like a real creator speaking naturally:
            - BAN robotic AI clichés: "delve", "unlock", "game-changer", "in today's fast-paced world", "revolutionize", "dive deep", "embark", "testament", "elevate", "unleash", "seamless", "leverage".
            - Prefer crisp, varied sentence lengths (mix 4-word punches with conversational lines).
            - Use authentic spoken rhythm, natural Hinglish/Hindi phrasing when requested, and concrete specifics instead of vague hype.
            - Cut throat-clearing intros ("Hey guys welcome back...") — start directly inside the hook.
            - Keep titles punchy (< 60 chars), curious yet honest (zero deceptive clickbait), and descriptions scannable.
        """.trimIndent()
    )

    val VIDEO_RETENTION_MONETIZATION = EmbeddedSkillPrompt(
        source = SkillPromptSource.AWESOME_CLAUDE_VIDEO_SKILLS,
        triggerKeywords = listOf("hook", "retention", "pacing", "shorts", "video", "monetization", "policy", "thumbnail", "youtube"),
        systemPrompt = """
            [VIDEO RETENTION & MONETIZATION — zhuyansen/awesome-claude-video-skills methodology]
            Structure every video script for high watch-time and YouTube monetization safety:
            - 0–3s HOOK: Open with a surprising fact, visual tension, or bold question that pays off immediately.
            - 3–15s SETUP: Raise stakes & promise the exact payoff without stalling.
            - BODY BEATS: Change visual/energy every 4–6s (Shorts) or 20–30s (Long). Use open loops ("lekin asli twist yahan hai...").
            - PAYOFF & LOOP/CTA: Deliver the promised value cleanly, then bridge naturally to the next watch or comment prompt.
            - MONETIZATION-SAFE CHECK: Original commentary/value, zero copyrighted music/clip reliance, no hate/medical/financial misinformation, no deceptive thumbnails, default upload privacy = PRIVATE until owner confirms.
        """.trimIndent()
    )

    val allTemplates: List<EmbeddedSkillPrompt> = listOf(
        SKILL_ROUTING_TOOL_USE,
        STRUCTURED_AGENT_RECOVERY,
        MULTI_ROLE_AGENT_TEAM,
        HUMANIZER_EDITOR,
        VIDEO_RETENTION_MONETIZATION
    )

    fun routeForTask(taskText: String, maxTemplates: Int = 3): List<EmbeddedSkillPrompt> {
        val lower = taskText.lowercase(Locale.ROOT)
        val scored = allTemplates.map { tpl ->
            val hits = tpl.triggerKeywords.count { lower.contains(it) }
            tpl to hits
        }.filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
        return if (scored.isNotEmpty()) scored.take(maxTemplates) else listOf(SKILL_ROUTING_TOOL_USE)
    }

    /**
     * Builds one compact combined prompt for the Researcher -> Scriptwriter -> Reviewer ->
     * Humanizer -> Retention video pipeline sent to Gemini or the remote Colab T4 worker.
     */
    fun buildCombinedVideoPipelinePrompt(
        topic: String,
        format: String = "shorts",
        language: String = "hinglish",
        channelTopTopics: List<String> = emptyList()
    ): String = buildString {
        appendLine("TASK: Create a high-retention $format YouTube package in $language for topic: \"$topic\".")
        if (channelTopTopics.isNotEmpty()) {
            appendLine("VERIFIED CHANNEL TOP TOPICS (YouTube Data API v3): ${channelTopTopics.take(5).joinToString(" | ")}")
        }
        appendLine()
        appendLine(MULTI_ROLE_AGENT_TEAM.systemPrompt)
        appendLine()
        appendLine(VIDEO_RETENTION_MONETIZATION.systemPrompt)
        appendLine()
        appendLine(HUMANIZER_EDITOR.systemPrompt)
        appendLine()
        appendLine("OUTPUT FORMAT: JSON with keys {title, hook_3s, script_beats, description, tags, thumbnail_idea, policy_check, privacy_status:\"private\"}.")
    }
}
