package com.example.brain

import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.NaturalLanguageHumanizer
import com.example.ai.RouterRequest
import com.example.data.TaskHistoryAndReportsStore
import com.example.data.TaskHistoryRecord
import com.example.db.MayaMemoryRepository
import com.example.engines.AgentSkillsRegistry
import com.example.engines.CreatorDeliverableType
import com.example.engines.CreatorWorkspaceEngine
import com.example.engines.PhoneAutomationCoordinator
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * Exact 15 specialized roles for Maya's Multi-Agent Master Brain ecosystem.
 */
enum class SpecializedAgent(
    val displayName: String,
    val specialty: String,
    val defaultRiskTier: ActionRiskTier,
    val canRunConcurrently: Boolean
) {
    MASTER_SUPERVISOR("Master Supervisor Agent", "Coordinates tasks, validation & honest reporting", ActionRiskTier.INTERNAL_SAFE, false),
    TASK_PLANNER("Task Planner Agent", "Converts goals into structured dependency plans", ActionRiskTier.INTERNAL_SAFE, false),
    RESEARCH("Research Agent", "Market research, facts, comparisons & verification", ActionRiskTier.INTERNAL_SAFE, true),
    CODING_ARCHITECT("Coding Architect Agent", "System architecture & modular Android/Python design", ActionRiskTier.INTERNAL_SAFE, true),
    CODING_DEVELOPER("Coding Developer Agent", "Scoped Kotlin/Python implementation on branches", ActionRiskTier.INTERNAL_SAFE, false),
    CODE_REVIEW("Code Review Agent", "Diff review, bug detection & duplication checks", ActionRiskTier.INTERNAL_SAFE, false),
    TESTING_DEBUGGING("Testing & Debugging Agent", "Unit test planning, error triage & bounded repair", ActionRiskTier.INTERNAL_SAFE, false),
    SECURITY("Security Agent", "Permission tiers, secret redaction & approval audits", ActionRiskTier.SENSITIVE, false),
    ANDROID_AUTOMATION("Android Automation Agent", "Intents, apps, accessibility & system shortcuts", ActionRiskTier.SENSITIVE, false),
    YOUTUBE_STRATEGY("YouTube Strategy Agent", "Niches, competitors, trends & content calendar", ActionRiskTier.INTERNAL_SAFE, true),
    SCRIPT_CONTENT("Script & Content Agent", "Hooks, scripts, titles, SEO & descriptions", ActionRiskTier.INTERNAL_SAFE, true),
    VIDEO_WORKFLOW("Video Workflow Agent", "Media pipeline, RAM/thermal check & offload advice", ActionRiskTier.INTERNAL_SAFE, true),
    API_DISCOVERY("API Discovery Agent", "Free/no-key public API discovery & vetting", ActionRiskTier.INTERNAL_SAFE, true),
    API_INTEGRATION("API Integration Agent", "Authorized setup, health checks & fallback routing", ActionRiskTier.SENSITIVE, false),
    MEMORY_DOCUMENTATION("Memory & Documentation Agent", "Structured recall, PDFs, reports & backups", ActionRiskTier.INTERNAL_SAFE, true)
}

enum class AgentTaskStatus(val label: String) {
    QUEUED("Queued"),
    RUNNING("Running"),
    AWAITING_APPROVAL("Awaiting Approval"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

data class AgentTaskStep(
    val stepId: String = UUID.randomUUID().toString(),
    val agent: SpecializedAgent,
    val title: String,
    val riskTier: ActionRiskTier,
    val dependsOnPrevious: Boolean = false,
    val status: AgentTaskStatus = AgentTaskStatus.QUEUED,
    val outputSummary: String = "",
    val providerUsed: String = "Local",
    val durationMs: Long = 0L,
    val retryCount: Int = 0
)

data class MasterBrainRun(
    val runId: String = UUID.randomUUID().toString(),
    val goal: String,
    val intentSummary: String,
    val executionMode: String = "SEQUENTIAL", // PARALLEL_BOUNDED / SEQUENTIAL
    val steps: List<AgentTaskStep>,
    val completedReport: String = "",
    val isRunning: Boolean = true,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null
)

/**
 * Orchestrated Multi-Agent Master Brain Supervisor (15 Specialized Roles).
 *
 * Concurrency & safety invariants:
 * - Uses REAL bounded concurrency (`Semaphore(3)` + `async`/`awaitAll`) for independent research/planning steps.
 * - Executes dependent steps (code -> review -> test -> security -> approval) strictly sequentially.
 * - Reports honestly whether execution was `PARALLEL_BOUNDED` or `SEQUENTIAL` with per-step timing & provider.
 * - Never auto-retries SENSITIVE or EXTERNAL actions; retries INTERNAL_SAFE failures at most once.
 * - Persists every completed run into `TaskHistoryAndReportsStore` when attached.
 */
class MasterBrainSupervisor(
    private val apiRouter: ApiRouterManager,
    private val memoryRepo: MayaMemoryRepository,
    private val creatorEngine: CreatorWorkspaceEngine,
    private val phoneAutomation: PhoneAutomationCoordinator,
    private val taskHistory: TaskHistoryAndReportsStore? = null
) {
    companion object {
        private const val MAX_CONCURRENT_AGENTS = 3
    }

    private val _activeRun = MutableStateFlow<MasterBrainRun?>(null)
    val activeRun: StateFlow<MasterBrainRun?> = _activeRun.asStateFlow()

    private val _runHistory = MutableStateFlow<List<MasterBrainRun>>(emptyList())
    val runHistory: StateFlow<List<MasterBrainRun>> = _runHistory.asStateFlow()

    private val _agentStatus = MutableStateFlow<Map<SpecializedAgent, String>>(
        SpecializedAgent.entries.associateWith { "Ready" }
    )
    val agentStatus: StateFlow<Map<SpecializedAgent, String>> = _agentStatus.asStateFlow()

    fun decomposeGoal(goal: String): Pair<String, List<AgentTaskStep>> {
        val clean = goal.trim()
        val lower = clean.lowercase(Locale.ROOT)
        val steps = mutableListOf<AgentTaskStep>()

        // Independent parallel-safe agents
        if (lower.containsAny("remember", "memory", "history", "previous", "doc", "pdf", "report", "note", "backup")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.MEMORY_DOCUMENTATION,
                title = "Recall controlled context & indexed docs",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
        }
        if (lower.containsAny("youtube", "channel", "niche", "competitor", "trend", "calendar")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.YOUTUBE_STRATEGY,
                title = "Analyze niche, trends & content plan",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
        }
        if (lower.containsAny("script", "hook", "title", "seo", "description", "video idea", "short")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.SCRIPT_CONTENT,
                title = "Draft opening hooks, titles & script cues",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
        }
        if (lower.containsAny("edit", "video", "subtitle", "thumbnail", "render", "ffmpeg", "voiceover")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.VIDEO_WORKFLOW,
                title = "Plan media workflow & offload guidance",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
        }
        if (lower.containsAny("api", "discover", "free api", "weather", "open-meteo")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.API_DISCOVERY,
                title = "Discover vetted free/no-key public APIs",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
        }
        if (lower.containsAny("research", "business", "market", "client", "roi", "affiliate", "product", "explain")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.RESEARCH,
                title = "Research facts, trade-offs & next steps",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
        }

        // Dependent sequential coding pipeline
        if (lower.containsAny("code", "kotlin", "android", "bug", "error", "gradle", "feature", "agent", "python", "upgrade")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.CODING_ARCHITECT,
                title = "Design minimal architecture & module boundaries",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
            steps += AgentTaskStep(
                agent = SpecializedAgent.CODING_DEVELOPER,
                title = "Outline feature-branch implementation plan",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = true
            )
            steps += AgentTaskStep(
                agent = SpecializedAgent.CODE_REVIEW,
                title = "Review for duplicates, leaks & edge cases",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = true
            )
            steps += AgentTaskStep(
                agent = SpecializedAgent.TESTING_DEBUGGING,
                title = "List required unit tests & verification steps",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = true
            )
        }

        // Approval-gated sensitive/external steps
        if (lower.containsAny("connect youtube", "oauth", "authorize", "setup api", "connect api")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.API_INTEGRATION,
                title = "Request approval before API / account setup",
                riskTier = ActionRiskTier.SENSITIVE,
                dependsOnPrevious = true
            )
        }
        if (lower.containsAny("open ", "launch ", "whatsapp", "settings", "alarm", "install")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.ANDROID_AUTOMATION,
                title = "Check Android automation & approval requirement",
                riskTier = ActionRiskTier.SENSITIVE,
                dependsOnPrevious = true
            )
        }
        if (lower.containsAny("security", "permission", "audit", "privacy", "secret", "publish", "send ", "delete ", "upload")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.SECURITY,
                title = "Verify approval policy & secret safety",
                riskTier = if (lower.containsAny("publish", "send ", "delete ", "upload")) ActionRiskTier.EXTERNAL else ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = true
            )
        }

        if (steps.isEmpty()) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.TASK_PLANNER,
                title = "Break down goal into clear actionable steps",
                riskTier = ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = false
            )
        }

        val intent = steps.joinToString(" → ") { it.agent.displayName.removeSuffix(" Agent") }
        return intent to steps
    }

    suspend fun executeGoal(goal: String): MasterBrainRun = withContext(Dispatchers.IO) {
        val cleanGoal = goal.trim()
        val startEpoch = UniversalPermissionCenter.stopAllEpoch.value
        val runStarted = System.currentTimeMillis()
        val (intent, initialSteps) = decomposeGoal(cleanGoal)

        val independentSteps = initialSteps.filter { !it.dependsOnPrevious && it.agent.canRunConcurrently && !UniversalPermissionCenter.requiresExplicitApproval(it.riskTier) }
        val mode = if (independentSteps.size >= 2) "PARALLEL_BOUNDED" else "SEQUENTIAL"

        var run = MasterBrainRun(
            goal = cleanGoal,
            intentSummary = intent,
            executionMode = mode,
            steps = initialSteps,
            isRunning = true,
            startedAtMs = runStarted
        )
        _activeRun.value = run
        setAgentStatus(SpecializedAgent.MASTER_SUPERVISOR, "Coordinating ($mode)")

        val sharedContext = buildSharedContext(cleanGoal)
        val resultMap = LinkedHashMap<String, AgentTaskStep>()
        initialSteps.forEach { resultMap[it.stepId] = it }

        // Wave 1: Real bounded concurrent execution for independent safe steps
        if (independentSteps.isNotEmpty() && UniversalPermissionCenter.stopAllEpoch.value == startEpoch) {
            val semaphore = Semaphore(MAX_CONCURRENT_AGENTS)
            val completedWave = coroutineScope {
                independentSteps.map { step ->
                    async {
                        semaphore.withPermit {
                            if (UniversalPermissionCenter.stopAllEpoch.value != startEpoch) {
                                step.copy(status = AgentTaskStatus.CANCELLED, outputSummary = "Cancelled by Stop-All switch.")
                            } else {
                                setAgentStatus(step.agent, "Working…")
                                runSafeStepWithSingleRetry(step, cleanGoal, sharedContext)
                            }
                        }
                    }
                }.awaitAll()
            }
            completedWave.forEach { done ->
                resultMap[done.stepId] = done
                setAgentStatus(done.agent, done.status.label)
            }
            run = run.copy(steps = initialSteps.map { resultMap[it.stepId] ?: it })
            _activeRun.value = run
        }

        // Wave 2: Sequential execution for dependent or approval-gated steps
        val sequentialSteps = initialSteps.filter { s -> independentSteps.none { it.stepId == s.stepId } }
        for (step in sequentialSteps) {
            if (UniversalPermissionCenter.stopAllEpoch.value != startEpoch) {
                val cancelled = step.copy(status = AgentTaskStatus.CANCELLED, outputSummary = "Cancelled by Stop-All switch.")
                resultMap[step.stepId] = cancelled
                setAgentStatus(step.agent, "Cancelled")
                continue
            }

            if (UniversalPermissionCenter.requiresExplicitApproval(step.riskTier)) {
                val req = UniversalPermissionCenter.submitRequest(
                    agentName = step.agent.displayName,
                    title = step.title,
                    actionDescription = "Requested while handling goal: \"$cleanGoal\"",
                    targetAppOrAccount = if (step.agent == SpecializedAgent.ANDROID_AUTOMATION) "Android System" else "External Account / Security",
                    dataInvolved = "Task plan only (zero API keys or raw audio).",
                    expectedConsequences = "Executes only after explicit user approval.",
                    isReversible = step.riskTier != ActionRiskTier.EXTERNAL,
                    riskTier = step.riskTier,
                    onApprove = { "Approved for ${step.agent.displayName}." },
                    onDeny = { "Declined by user — skipped." }
                )
                resultMap[step.stepId] = step.copy(
                    status = AgentTaskStatus.AWAITING_APPROVAL,
                    outputSummary = "Paused in Permission Center (${req.riskTier.label}). Silence never approves."
                )
                setAgentStatus(step.agent, "Awaiting Approval")
            } else {
                setAgentStatus(step.agent, "Working…")
                val done = runSafeStepWithSingleRetry(step, cleanGoal, sharedContext)
                resultMap[step.stepId] = done
                setAgentStatus(done.agent, done.status.label)
            }
            run = run.copy(steps = initialSteps.map { resultMap[it.stepId] ?: it })
            _activeRun.value = run
        }

        val finalSteps = initialSteps.map { resultMap[it.stepId] ?: it }
        val completedCount = finalSteps.count { it.status == AgentTaskStatus.COMPLETED }
        val awaitingCount = finalSteps.count { it.status == AgentTaskStatus.AWAITING_APPROVAL }
        val failedCount = finalSteps.count { it.status == AgentTaskStatus.FAILED }
        val cancelledCount = finalSteps.count { it.status == AgentTaskStatus.CANCELLED }
        val finishedAt = System.currentTimeMillis()
        val primaryProvider = finalSteps.map { it.providerUsed }.firstOrNull { it != "Local" } ?: "Local"

        val summary = buildString {
            append("$mode • ${finishedAt - runStarted}ms • Completed $completedCount/${finalSteps.size}")
            if (awaitingCount > 0) append(" • $awaitingCount awaiting approval")
            if (failedCount > 0) append(" • $failedCount failed")
            if (cancelledCount > 0) append(" • $cancelledCount cancelled")
        }

        val finalRun = run.copy(
            steps = finalSteps,
            completedReport = summary,
            isRunning = false,
            finishedAtMs = finishedAt
        )
        _activeRun.value = finalRun
        _runHistory.update { (listOf(finalRun) + it).take(20) }
        setAgentStatus(SpecializedAgent.MASTER_SUPERVISOR, "Ready")

        taskHistory?.recordTask(
            TaskHistoryRecord(
                taskId = finalRun.runId,
                userRequest = cleanGoal,
                startedAtMs = runStarted,
                completedAtMs = finishedAt,
                assignedAgents = finalSteps.map { it.agent.displayName },
                actionsSummary = summary,
                providerUsed = primaryProvider,
                executionMode = mode,
                finalStatus = when {
                    cancelledCount > 0 && completedCount == 0 -> "CANCELLED"
                    failedCount > 0 -> "FAILED"
                    awaitingCount > 0 -> "AWAITING_APPROVAL"
                    else -> "COMPLETED"
                }
            )
        )
        finalRun
    }

    fun cancelActiveRun() {
        UniversalPermissionCenter.stopAllTasksAndCancelPending()
        _activeRun.update { current ->
            if (current == null || !current.isRunning) current
            else current.copy(
                isRunning = false,
                completedReport = "Stopped immediately by user.",
                finishedAtMs = System.currentTimeMillis(),
                steps = current.steps.map { step ->
                    if (step.status == AgentTaskStatus.RUNNING || step.status == AgentTaskStatus.QUEUED) {
                        step.copy(status = AgentTaskStatus.CANCELLED, outputSummary = "Cancelled by user.")
                    } else step
                }
            )
        }
        _agentStatus.value = SpecializedAgent.entries.associateWith { "Ready" }
    }

    fun currentlyActiveAgentNames(): List<String> =
        _agentStatus.value.filterValues { it.contains("Working", true) || it.contains("Coordinating", true) }.keys.map { it.displayName }

    private suspend fun runSafeStepWithSingleRetry(
        step: AgentTaskStep,
        goal: String,
        sharedContext: String
    ): AgentTaskStep {
        val started = System.currentTimeMillis()
        var attempt = 0
        while (attempt <= 1) {
            try {
                val (text, provider) = executeInternalSafeStep(step, goal, sharedContext)
                return step.copy(
                    status = AgentTaskStatus.COMPLETED,
                    outputSummary = text,
                    providerUsed = provider,
                    durationMs = System.currentTimeMillis() - started,
                    retryCount = attempt
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                if (attempt >= 1) {
                    return step.copy(
                        status = AgentTaskStatus.FAILED,
                        outputSummary = "Incomplete: ${err.message ?: "Unexpected error"}",
                        durationMs = System.currentTimeMillis() - started,
                        retryCount = attempt
                    )
                }
                attempt++
            }
        }
        return step.copy(status = AgentTaskStatus.FAILED, durationMs = System.currentTimeMillis() - started)
    }

    private suspend fun buildSharedContext(goal: String): String {
        val compressed = memoryRepo.compressRecentMemories(maxChars = 320)
        val matches = memoryRepo.semanticSearchMemories(goal, limit = 3)
            .joinToString("; ") { "${it.category}: ${it.content.take(55)}" }
        return buildString {
            append("Memory: $compressed")
            if (matches.isNotBlank()) append(" | Relevant: $matches")
        }.take(600)
    }

    private suspend fun executeInternalSafeStep(
        step: AgentTaskStep,
        goal: String,
        sharedContext: String
    ): Pair<String, String> {
        return when (step.agent) {
            SpecializedAgent.MEMORY_DOCUMENTATION -> {
                val hits = memoryRepo.semanticSearchMemories(goal, limit = 4)
                val docs = memoryRepo.getIndexedDocumentsSnapshot(6)
                "Memories matched: ${hits.size} • Indexed docs: ${docs.size}. " +
                    hits.take(2).joinToString(" | ") { it.content.take(45) } to "Room Local"
            }
            SpecializedAgent.SCRIPT_CONTENT -> {
                val out = creatorEngine.generate(goal, CreatorDeliverableType.HOOKS_TITLES)
                out.body.take(300) to out.sourceLabel
            }
            SpecializedAgent.VIDEO_WORKFLOW -> {
                "Heavy rendering is kept out of the Android main thread. Check RAM/thermal state in Health and offload FFmpeg/editing tasks to GitHub Actions Cloud Workflow or backend worker." to "Local Policy"
            }
            SpecializedAgent.API_DISCOVERY -> {
                "Vetted free/no-key APIs ready: Open-Meteo (weather), Wikimedia (facts), DuckDuckGo (lookup). Open APIs tab to run live checks." to "Discovery Catalog"
            }
            SpecializedAgent.SECURITY -> {
                val pending = UniversalPermissionCenter.pendingCount()
                "Shared approval gate active ($pending pending). Plaintext secrets blocked from storage/logs." to "Local Guard"
            }
            SpecializedAgent.YOUTUBE_STRATEGY,
            SpecializedAgent.RESEARCH,
            SpecializedAgent.CODING_ARCHITECT,
            SpecializedAgent.CODING_DEVELOPER,
            SpecializedAgent.CODE_REVIEW,
            SpecializedAgent.TESTING_DEBUGGING,
            SpecializedAgent.TASK_PLANNER,
            SpecializedAgent.MASTER_SUPERVISOR -> {
                val profile = if (step.agent in setOf(
                        SpecializedAgent.CODING_ARCHITECT,
                        SpecializedAgent.CODING_DEVELOPER,
                        SpecializedAgent.CODE_REVIEW,
                        SpecializedAgent.TESTING_DEBUGGING
                    )
                ) AiTaskProfile.CODING_REASONING_STRUCTURED else AiTaskProfile.CHAT_OR_VOICE_TEXT

                val enabledSkills = runCatching {
                    memoryRepo.buildEnabledSkillsPromptBlock(goal, maxChars = 1400)
                }.getOrDefault("")
                val baseSystem = "You are Maya's ${step.agent.displayName}. ${step.agent.specialty}. Reply in max 3 concise honest bullets. Never invent analytics or promise profits."
                val fullSystem = if (enabledSkills.isNotBlank()) {
                    "$baseSystem\n\nACTIVE SAVED SKILLS:\n$enabledSkills"
                } else {
                    baseSystem
                }
                val response = apiRouter.route(
                    RouterRequest(
                        systemInstruction = fullSystem,
                        prompt = "Goal: $goal\nContext: $sharedContext",
                        taskProfile = profile,
                        maxTokens = 280,
                        temperature = 0.4
                    )
                )
                if (response.isSuccess) {
                    val r = response.getOrThrow()
                    NaturalLanguageHumanizer.cleanText(r.text).take(340) to "${r.provider.displayName} (${r.modelId})"
                } else {
                    val skillHints = AgentSkillsRegistry.selectForPrompt(goal, maxResults = 2)
                        .joinToString(", ") { "${it.name} v${it.version}" }
                        .ifBlank { "General Planner" }
                    "Offline fallback (${step.agent.displayName}): Review context & proceed safely on a feature branch. Matching skills: $skillHints." to "Offline Template"
                }
            }
            SpecializedAgent.ANDROID_AUTOMATION,
            SpecializedAgent.API_INTEGRATION -> {
                val a11y = if (phoneAutomation.isAccessibilityConnected()) "Accessibility active" else "Accessibility off"
                "Capability check ($a11y). Explicit approval required." to "Local Guard"
            }
        }
    }

    private fun setAgentStatus(agent: SpecializedAgent, status: String) {
        _agentStatus.update { it + (agent to status) }
    }

    private fun String.containsAny(vararg keywords: String): Boolean =
        keywords.any { this.contains(it) }
}
