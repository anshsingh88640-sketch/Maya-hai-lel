package com.example.youtube.department

import java.util.UUID

/**
 * Part 8: Exact 17 Specialist Agents inside Maya's modular YouTube Department.
 */
enum class YouTubeSpecialistAgent(
    val displayName: String,
    val responsibility: String,
    val requiresOAuth: Boolean = false
) {
    CHANNEL_MANAGER("Channel Manager", "Coordinates channel goals, cadence & approvals", requiresOAuth = true),
    NICHE_RESEARCH("Niche Research Agent", "Evaluates audience demand & topic positioning"),
    COMPETITOR_RESEARCH("Competitor Research Agent", "Compares hooks, pacing & packaging gaps"),
    TREND_RESEARCH("Trend Research Agent", "Spots timely formats without spammy chasing"),
    CONTENT_IDEA("Content Idea Agent", "Generates original, value-first episode ideas"),
    SCRIPT_WRITER("Script Writer", "Writes natural Hindi/Hinglish/English scripts"),
    STORYBOARD("Storyboard Agent", "Scene-by-scene B-roll, framing & visual cues"),
    THUMBNAIL("Thumbnail Agent", "High-contrast concept, 3-word text & composition"),
    VOICE_GENERATION("Voice Generation Agent", "Narration pacing & Aoede/TTS handoff prep"),
    VIDEO_PRODUCTION("Video Production Agent", "Asset checklist & production coordination"),
    VIDEO_EDITOR("Video Editor", "RAM-safe FFmpeg/Termux/Actions editing instructions"),
    CAPTION_SUBTITLE("Caption & Subtitle Agent", "SRT/VTT timing & bilingual subtitle prep"),
    SEO("SEO Agent", "Searchable titles, descriptions, chapters & tags"),
    UPLOAD_MANAGER("Upload Manager", "Approval-gated OAuth upload & scheduling", requiresOAuth = true),
    ANALYTICS("Analytics Agent", "Real YouTube Analytics & retention reporting", requiresOAuth = true),
    GROWTH_ANALYSIS("Growth Analysis Agent", "Actionable insights from real performance data", requiresOAuth = true),
    COPYRIGHT_POLICY_CHECKER("Copyright & Policy Checker", "Audits spam, clickbait, reuse & disclosure risk")
}

data class YouTubeCalendarItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val targetDateIso: String,
    val format: String = "Long-Form",
    val status: String = "PLANNED",
    val ownerAgent: YouTubeSpecialistAgent = YouTubeSpecialistAgent.CONTENT_IDEA
)

data class YouTubeCommentItem(
    val commentId: String,
    val authorName: String,
    val text: String,
    val likeCount: Int,
    val publishedAt: String
)

data class YouTubeAnalyticsReportRow(
    val date: String,
    val views: Long,
    val estimatedMinutesWatched: Long,
    val averageViewDurationSec: Long,
    val subscribersGained: Long
)

data class PolicyAuditResult(
    val passed: Boolean,
    val score: Int,
    val warnings: List<String>,
    val suggestions: List<String>
)

data class GoogleServiceProbeResult(
    val serviceName: String,
    val connected: Boolean,
    val detail: String
)
