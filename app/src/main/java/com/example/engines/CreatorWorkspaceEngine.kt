package com.example.engines

import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.NaturalLanguageHumanizer
import com.example.ai.RouterRequest

enum class CreatorDeliverableType(val label: String) {
    FULL_SCRIPT("YouTube Script"),
    HOOKS_TITLES("Hooks & Titles"),
    SEO_DESCRIPTION("SEO & Hashtags"),
    CONTENT_CALENDAR("7-Day Calendar"),
    STORYBOARD("Shot List")
}

data class CreatorOutput(
    val title: String,
    val body: String,
    val sourceLabel: String
)

/**
 * Creator Assistant Workspace Engine (`CreatorWorkspaceEngine`).
 * Produces YouTube scripts, hooks, titles, SEO descriptions, hashtags, content calendars,
 * video ideas, and storyboards via `ApiRouterManager` with structured offline templates when offline.
 * Note: Private YouTube Analytics require authorized Google OAuth API access and are not simulated here.
 */
class CreatorWorkspaceEngine(
    private val apiRouter: ApiRouterManager
) {
    suspend fun generate(
        topic: String,
        deliverable: CreatorDeliverableType,
        languageStyle: String = "Natural Hinglish",
        extraSkillsContext: String = ""
    ): CreatorOutput {
        val cleanTopic = topic.trim().ifBlank { "AI Tools for Students" }
        val prompt = buildPrompt(cleanTopic, deliverable, languageStyle)
        val baseSystem = "You are Maya's Creator Studio assistant. Deliver crisp, retention-focused, practical creator assets in $languageStyle. Do not fabricate private analytics or view guarantees."
        val systemInstruction = if (extraSkillsContext.isNotBlank()) {
            "$baseSystem\n\nACTIVE SAVED SKILLS:\n${extraSkillsContext.trim()}"
        } else {
            baseSystem
        }
        val result = apiRouter.route(
            RouterRequest(
                systemInstruction = systemInstruction,
                prompt = prompt,
                taskProfile = AiTaskProfile.CODING_REASONING_STRUCTURED,
                maxTokens = 900,
                temperature = 0.72
            )
        )
        if (result.isSuccess) {
            val resp = result.getOrThrow()
            if (resp.text.isNotBlank()) {
                return CreatorOutput(
                    title = "${deliverable.label} • $cleanTopic",
                    body = NaturalLanguageHumanizer.humanizeResponse(resp.text),
                    sourceLabel = "${resp.provider.displayName} (${resp.modelId})"
                )
            }
        }

        return CreatorOutput(
            title = "${deliverable.label} • $cleanTopic",
            body = buildOfflineTemplate(cleanTopic, deliverable),
            sourceLabel = "Offline Creator Template"
        )
    }

    private fun buildPrompt(topic: String, type: CreatorDeliverableType, style: String): String =
        when (type) {
            CreatorDeliverableType.FULL_SCRIPT ->
                "Write a 60–90 second YouTube video script on '$topic' in $style with: [0-3s Hook], [Problem], [3 Crisp Value Points], [B-roll Cues], and [Natural CTA]."
            CreatorDeliverableType.HOOKS_TITLES ->
                "Give 5 scroll-stopping 3-second opening hooks and 6 high-clarity YouTube title ideas for '$topic' in $style."
            CreatorDeliverableType.SEO_DESCRIPTION ->
                "Write a YouTube description, 10 search-intent SEO keywords, chapter placeholders, and 8 relevant hashtags for '$topic'."
            CreatorDeliverableType.CONTENT_CALENDAR ->
                "Build a practical 7-day YouTube Shorts + Long-form content calendar centered around '$topic' with goal, hook angle, and CTA for each day."
            CreatorDeliverableType.STORYBOARD ->
                "Create a numbered storyboard / shot list for '$topic' covering framing, on-screen text, audio/SFX cues, and pacing."
        }

    private fun buildOfflineTemplate(topic: String, type: CreatorDeliverableType): String =
        when (type) {
            CreatorDeliverableType.FULL_SCRIPT -> """
                [0–3s HOOK]
                "Ruko! $topic ke baare mein ye 1 baat 90% log miss kar dete hain..."

                [INTRO / PROBLEM]
                "Main bhi pehle yahi galti kar raha tha — par ek simple shift ne pura game badal diya."

                [POINT 1 — QUICK WIN]
                • Seedha practical step explain karo + screen recording dikhao.

                [POINT 2 — REAL EXAMPLE]
                • Before vs After comparison dikhao (no fake hype).

                [POINT 3 — ACTION RULE]
                • Viewer ko aaj hi try karne layak ek clear checklist do.

                [CTA]
                "Agar iska part-2 chahiye toh comment mein '$topic' likh do!"
            """.trimIndent()
            CreatorDeliverableType.HOOKS_TITLES -> """
                Hooks:
                1. "$topic sirf 30 seconds mein samjho..."
                2. "Sab log $topic galat tarike se kar rahe hain — dekho kyun."
                3. "Maine 7 din $topic test kiya, ye raha honest result."
                4. "Stop doing this mistake with $topic!"
                5. "Beginners ke liye $topic ka sabse simple blueprint."

                Title Ideas:
                • $topic Explained Simply (Zero Fluff)
                • 3 Mistakes Ruining Your $topic Results
                • Honest Guide to $topic for Beginners
                • $topic: What Actually Works Right Now
                • Start $topic With This Simple Setup
                • Complete $topic Roadmap (Step-by-Step)
            """.trimIndent()
            CreatorDeliverableType.SEO_DESCRIPTION -> """
                Description:
                In this video we break down $topic step-by-step with practical tips you can try today.

                Chapters:
                0:00 Hook
                0:12 Why this matters
                0:35 Step-by-step breakdown
                1:10 Common mistakes & recap

                Keywords:
                $topic, $topic guide, $topic hindi, $topic tutorial, $topic tips, beginner $topic

                Hashtags:
                #${topic.replace(Regex("[^A-Za-z0-9]"), "")} #YouTubeTips #Hinglish #CreatorGuide #LearnDaily #TechIndia #Shorts #Productivity
            """.trimIndent()
            CreatorDeliverableType.CONTENT_CALENDAR -> """
                Day 1 (Short): Myth vs Fact about $topic
                Day 2 (Short): Top 3 tools/tips for $topic
                Day 3 (Community Poll): Biggest struggle with $topic?
                Day 4 (Long Video): Complete step-by-step guide to $topic
                Day 5 (Short): Quick mistake fix clip from Day 4
                Day 6 (Short): Behind-the-scenes workflow for $topic
                Day 7 (Short): Viewer Q&A + recap
            """.trimIndent()
            CreatorDeliverableType.STORYBOARD -> """
                Shot 1 (0–3s): Tight close-up, high energy hook text overlay on "$topic".
                Shot 2 (3–10s): B-roll / phone screen capture showing the problem clearly.
                Shot 3 (10–25s): Split-screen or whiteboard diagram explaining Step 1.
                Shot 4 (25–45s): Over-the-shoulder demo of Step 2 with subtle zoom-in.
                Shot 5 (45–55s): Clean summary card with 3 bullet takeaways.
                Shot 6 (55–65s): Smiling sign-off + end-screen call to action.
            """.trimIndent()
        }
}
