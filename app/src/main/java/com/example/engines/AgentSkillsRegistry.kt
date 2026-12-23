package com.example.engines

import com.example.db.SkillLibraryEntity
import org.json.JSONArray
import java.util.Locale

enum class SkillDomain(val label: String) {
    CODING("Coding"),
    RESEARCH("Research"),
    BUSINESS("Business"),
    YOUTUBE("YouTube"),
    SEO("SEO"),
    WRITING("Scripts"),
    DOCUMENTS("Docs"),
    PROBLEM_SOLVING("Problem Solving"),
    PRODUCTIVITY("Productivity"),
    AUTOMATION("Automation"),
    DATA_ANALYSIS("Data Analysis"),
    EDUCATION("Learning")
}

data class AgentSkillSpec(
    val skillId: String,
    val name: String,
    val domain: SkillDomain,
    val version: String,
    val description: String,
    val triggerKeywords: List<String>,
    val requiredPermissions: List<String>,
    val dependencies: List<String>,
    val apiRequirement: String, // OFFLINE / GEMINI / OPENROUTER
    val promptTemplate: String,
    val defaultEnabled: Boolean = true
)

data class SkillValidationReport(
    val skillId: String,
    val isValid: Boolean,
    val missingDependencies: List<String>,
    val notes: String
)

/**
 * Local built-in Agent Skills Library & SKILL.md-style registry (`AgentSkillsRegistry`).
 *
 * Strictly safe & offline-discoverable:
 * - Zero automatic downloading or executing of untrusted remote scripts.
 * - Supports dynamic keyword selection, metadata inspection, dependency validation,
 *   version tracking, and Room persistence for enable/disable states.
 */
object AgentSkillsRegistry {

    val builtInSkills: List<AgentSkillSpec> = listOf(
        AgentSkillSpec(
            skillId = "skill_coding_architect",
            name = "Kotlin & Code Architect",
            domain = SkillDomain.CODING,
            version = "2.0.0",
            description = "Reviews code snippets, proposes safe minimal diffs, explains bugs, and designs modular architectures.",
            triggerKeywords = listOf("code", "kotlin", "bug", "error", "refactor", "gradle", "api", "debug", "python"),
            requiredPermissions = emptyList(),
            dependencies = listOf("ApiRouterManager"),
            apiRequirement = "OPENROUTER",
            promptTemplate = "Respond with minimal, production-safe code and clearly note edge cases and risks."
        ),
        AgentSkillSpec(
            skillId = "skill_web_research",
            name = "Deep Research Analyst",
            domain = SkillDomain.RESEARCH,
            version = "1.4.0",
            description = "Breaks down research questions into verified facts, trade-offs, open unknowns, and concise briefings.",
            triggerKeywords = listOf("research", "compare", "facts", "pros", "cons", "market", "analysis", "explain"),
            requiredPermissions = listOf("INTERNET"),
            dependencies = listOf("ApiRouterManager"),
            apiRequirement = "GEMINI",
            promptTemplate = "Structure findings into Key Facts, Trade-Offs, Confidence/Unknowns, and Next Actions."
        ),
        AgentSkillSpec(
            skillId = "skill_business_planner",
            name = "Business & Strategy Planner",
            domain = SkillDomain.BUSINESS,
            version = "1.2.0",
            description = "Drafts lean business plans, pricing models, competitor comparisons, and 30-60-90 day roadmaps.",
            triggerKeywords = listOf("business", "startup", "plan", "revenue", "pricing", "strategy", "client", "pitch"),
            requiredPermissions = emptyList(),
            dependencies = listOf("ApiRouterManager"),
            apiRequirement = "GEMINI",
            promptTemplate = "Focus on practical unit economics, target customer, low-cost validation, and concrete milestones."
        ),
        AgentSkillSpec(
            skillId = "skill_youtube_creator",
            name = "YouTube Content Strategist",
            domain = SkillDomain.YOUTUBE,
            version = "2.1.0",
            description = "Generates video ideas, 3-second viral hooks, retention outlines, and upload schedules tailored to Shorts & long-form.",
            triggerKeywords = listOf("youtube", "shorts", "video", "hook", "title", "thumbnail", "channel", "content"),
            requiredPermissions = emptyList(),
            dependencies = listOf("CreatorWorkspaceEngine"),
            apiRequirement = "GEMINI",
            promptTemplate = "Optimize for first 3-second retention, natural Hinglish voice delivery, and honest expectations."
        ),
        AgentSkillSpec(
            skillId = "skill_seo_optimizer",
            name = "SEO & Keyword Studio",
            domain = SkillDomain.SEO,
            version = "1.3.0",
            description = "Creates search-intent keywords, titles, meta descriptions, hashtag clusters, and FAQ blocks.",
            triggerKeywords = listOf("seo", "keywords", "hashtags", "description", "rank", "search", "tags", "meta"),
            requiredPermissions = emptyList(),
            dependencies = listOf("CreatorWorkspaceEngine"),
            apiRequirement = "GEMINI",
            promptTemplate = "Group keywords by intent (high-intent, long-tail, question) without keyword stuffing."
        ),
        AgentSkillSpec(
            skillId = "skill_script_writer",
            name = "Story & Script Writer",
            domain = SkillDomain.WRITING,
            version = "1.5.0",
            description = "Writes punchy Hinglish/English scripts, dialogue beats, voiceover cues, and shot lists.",
            triggerKeywords = listOf("script", "dialogue", "storyboard", "shot list", "reel", "story", "voiceover", "write"),
            requiredPermissions = emptyList(),
            dependencies = listOf("NaturalLanguageHumanizer"),
            apiRequirement = "GEMINI",
            promptTemplate = "Write conversational spoken-word lines with visual B-roll cues and pacing markers."
        ),
        AgentSkillSpec(
            skillId = "skill_document_analyst",
            name = "Document & PDF Intelligence",
            domain = SkillDomain.DOCUMENTS,
            version = "1.6.0",
            description = "Extracts text from local PDFs and public articles, builds searchable chunks, summaries, and cited Q&A.",
            triggerKeywords = listOf("pdf", "document", "summarize", "article", "notes", "file", "read", "docx"),
            requiredPermissions = listOf("SAF_DOCUMENT"),
            dependencies = listOf("KnowledgeDocumentEngine"),
            apiRequirement = "OFFLINE",
            promptTemplate = "Answer strictly from indexed document chunks and quote relevant lines when uncertain."
        ),
        AgentSkillSpec(
            skillId = "skill_problem_solver",
            name = "First-Principles Solver",
            domain = SkillDomain.PROBLEM_SOLVING,
            version = "1.1.0",
            description = "Deconstructs complex decisions into root causes, constraints, ranked options, and verifiable steps.",
            triggerKeywords = listOf("solve", "problem", "stuck", "decision", "help", "fix", "issue", "why"),
            requiredPermissions = emptyList(),
            dependencies = listOf("ApiRouterManager"),
            apiRequirement = "OPENROUTER",
            promptTemplate = "Identify root cause first, list 2-3 options with risk/effort, and recommend the safest first step."
        ),
        AgentSkillSpec(
            skillId = "skill_productivity_coach",
            name = "Productivity & Focus Planner",
            domain = SkillDomain.PRODUCTIVITY,
            version = "1.4.0",
            description = "Builds time-blocked schedules, morning briefings, exact reminders, and Focus Lock targets.",
            triggerKeywords = listOf("schedule", "routine", "reminder", "alarm", "focus", "calendar", "todo", "morning"),
            requiredPermissions = listOf("READ_CALENDAR", "WRITE_CALENDAR"),
            dependencies = listOf("SchedulerFocusEngine"),
            apiRequirement = "OFFLINE",
            promptTemplate = "Keep daily plans realistic with short buffers and clear next physical actions."
        ),
        AgentSkillSpec(
            skillId = "skill_android_automation",
            name = "Android Automation Coordinator",
            domain = SkillDomain.AUTOMATION,
            version = "2.0.0",
            description = "Safely inspects UI, taps/scrolls/swipes, opens apps, and runs multi-step workflows with confirmation gates.",
            triggerKeywords = listOf("open", "tap", "scroll", "swipe", "click", "app", "whatsapp", "screen", "automate"),
            requiredPermissions = listOf("ACCESSIBILITY_SERVICE"),
            dependencies = listOf("PhoneAutomationCoordinator"),
            apiRequirement = "OFFLINE",
            promptTemplate = "Ask explicit confirmation before sending messages, deleting files, payments, or security edits."
        ),
        AgentSkillSpec(
            skillId = "skill_data_analysis",
            name = "Data & Expense Analyst",
            domain = SkillDomain.DATA_ANALYSIS,
            version = "1.2.0",
            description = "Categorizes expenses, summarizes monthly trends, finds outliers, and exports spreadsheet reports.",
            triggerKeywords = listOf("expense", "budget", "data", "csv", "excel", "chart", "total", "analytics"),
            requiredPermissions = emptyList(),
            dependencies = listOf("MayaMemoryRepository"),
            apiRequirement = "OFFLINE",
            promptTemplate = "Report exact numbers cleanly, highlight top categories, and note missing data clearly."
        ),
        AgentSkillSpec(
            skillId = "skill_learning_tutor",
            name = "Interactive Learning Tutor",
            domain = SkillDomain.EDUCATION,
            version = "1.5.0",
            description = "Teaches concepts step-by-step using analogies, quick recall quizzes, and whiteboard notes.",
            triggerKeywords = listOf("study", "teach", "exam", "quiz", "learn", "chapter", "formula", "concept"),
            requiredPermissions = emptyList(),
            dependencies = listOf("StudyTeacherEngine"),
            apiRequirement = "GEMINI",
            promptTemplate = "Explain simply in Hinglish first, give one relatable example, then ask a short recall question."
        )
    )

    fun search(query: String, domain: SkillDomain? = null): List<AgentSkillSpec> {
        val q = query.trim().lowercase(Locale.ROOT)
        return builtInSkills.filter { spec ->
            val domainMatch = domain == null || spec.domain == domain
            val queryMatch = q.isEmpty() ||
                spec.name.lowercase(Locale.ROOT).contains(q) ||
                spec.description.lowercase(Locale.ROOT).contains(q) ||
                spec.domain.label.lowercase(Locale.ROOT).contains(q) ||
                spec.triggerKeywords.any { it.contains(q) }
            domainMatch && queryMatch
        }
    }

    /**
     * Selects the best matching enabled skills for a user prompt/command dynamically.
     */
    fun selectForPrompt(
        prompt: String,
        enabledSkillIds: Set<String> = builtInSkills.filter { it.defaultEnabled }.map { it.skillId }.toSet(),
        maxResults: Int = 2
    ): List<AgentSkillSpec> {
        val lower = prompt.lowercase(Locale.ROOT)
        return builtInSkills
            .filter { it.skillId in enabledSkillIds }
            .map { spec ->
                val hits = spec.triggerKeywords.count { lower.contains(it) }
                spec to hits
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(maxResults)
            .map { it.first }
    }

    fun validateSkill(spec: AgentSkillSpec, availableComponents: Set<String>): SkillValidationReport {
        val missing = spec.dependencies.filter { it !in availableComponents }
        return SkillValidationReport(
            skillId = spec.skillId,
            isValid = missing.isEmpty(),
            missingDependencies = missing,
            notes = if (missing.isEmpty()) "All local dependencies verified." else "Missing: ${missing.joinToString()}"
        )
    }

    fun toRoomEntity(spec: AgentSkillSpec, enabled: Boolean = spec.defaultEnabled): SkillLibraryEntity =
        SkillLibraryEntity(
            skillId = spec.skillId,
            name = spec.name,
            description = spec.description,
            sourceRepoUrl = "local://maya-builtin/${spec.domain.name.lowercase(Locale.ROOT)}",
            license = "Built-in (Local Safe)",
            version = spec.version,
            dependencies = JSONArray(spec.dependencies).toString(),
            permissions = spec.requiredPermissions.joinToString(", ").ifBlank { "None" },
            apiRequirement = spec.apiRequirement,
            status = if (enabled) "INSTALLED" else "DISABLED",
            testResult = "Verified local SKILL spec v${spec.version}"
        )

    fun defaultAvailableComponents(): Set<String> = setOf(
        "ApiRouterManager",
        "CreatorWorkspaceEngine",
        "NaturalLanguageHumanizer",
        "KnowledgeDocumentEngine",
        "SchedulerFocusEngine",
        "PhoneAutomationCoordinator",
        "MayaMemoryRepository",
        "StudyTeacherEngine"
    )
}
