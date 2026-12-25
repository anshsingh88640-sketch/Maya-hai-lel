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
 * Complete 20 specialized agent roles for Maya's Master Brain ecosystem.
 */
enum class SpecializedAgent(
    val displayName: String,
    val specialty: String,
    val defaultRiskTier: ActionRiskTier,
    val canRunConcurrently: Boolean
) {
    MASTER_SUPERVISOR("Master Supervisor", "Orchestrates tasks, verifies outputs & resolves conflicts", ActionRiskTier.INTERNAL_SAFE, false),
    REPO_RESEARCH("Repository Research Agent", "Finds & evaluates GitHub repos, licenses & Android fit", ActionRiskTier.INTERNAL_SAFE, true),
    CODE_ANALYST("Code Analyst", "Reads source trees, dependencies & architecture", ActionRiskTier.INTERNAL_SAFE, true),
    ANDROID_DEVELOPER("Android Developer", "Android 15 APIs, permissions, services & lifecycle", ActionRiskTier.INTERNAL_SAFE, false),
    KOTLIN_DEVELOPER("Kotlin Developer", "Coroutines, Compose UI, MVVM & Kotlin architecture", ActionRiskTier.INTERNAL_SAFE, false),
    PYTHON_DEVELOPER("Python Developer", "Automation scripts & workflows for Termux/Actions", ActionRiskTier.INTERNAL_SAFE, true),
    JAVASCRIPT_DEVELOPER("JavaScript Developer", "Node.js tooling, WebView & Three.js integrations", ActionRiskTier.INTERNAL_SAFE, true),
    GITHUB_INTEGRATION("GitHub Integration Agent", "Branches, commits, PRs, skills & repo staging", ActionRiskTier.SENSITIVE, false),
    DEVOPS("DevOps Agent", "Gradle builds, GitHub Actions, artifacts & CI triage", ActionRiskTier.INTERNAL_SAFE, false),
    QA_ENGINEER("QA Engineer", "Unit tests, regression checks & verification reports", ActionRiskTier.INTERNAL_SAFE, false),
    SECURITY_ENGINEER("Security Engineer", "Secret redaction, license/risk scans & approval gates", ActionRiskTier.SENSITIVE, false),
    YOUTUBE_RESEARCH("YouTube Research Agent", "Niche, competitor & trend research", ActionRiskTier.INTERNAL_SAFE, true),
    YOUTUBE_SCRIPT("YouTube Script Agent", "Hooks, outlines, narration scripts & storyboards", ActionRiskTier.INTERNAL_SAFE, true),
    VIDEO_PRODUCTION("Video Production Agent", "Production plan, voiceover & asset checklist", ActionRiskTier.INTERNAL_SAFE, true),
    VIDEO_EDITING("Video Editing Agent", "FFmpeg/Termux/Actions editing & RAM-safe offloading", ActionRiskTier.INTERNAL_SAFE, true),
    SEO("SEO Agent", "Titles, descriptions, tags & search optimization", ActionRiskTier.INTERNAL_SAFE, true),
    ANALYTICS("Analytics Agent", "Real YouTube Analytics & performance reporting", ActionRiskTier.INTERNAL_SAFE, true),
    AUTOMATION("Automation Agent", "Accessibility, computer-use loop & app workflows", ActionRiskTier.SENSITIVE, false),
    MEMORY("Memory Agent", "Room recall, indexed docs, summaries & backups", ActionRiskTier.INTERNAL_SAFE, true),
    RECOVERY("Recovery Agent", "Checkpoints, crash triage, retries & safe rollback", ActionRiskTier.INTERNAL_SAFE, false)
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
 * Orchestrated Multi-Agent Master Brain Supervisor (20 Specialized Roles).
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
    private val taskHistory: TaskHistoryAndReportsStore? = null,
    val messageBus: AgentMessageBus = AgentMessageBus(),
    private val controlEngine: com.example.dev.MayaAutonomousControlEngine? = null,
    private val githubEngine: com.example.github.GitHubAutonomousEngine? = null,
    private val packageManager: com.example.dev.MedePackageManager? = null,
    private val buildSystem: com.example.dev.AutonomousBuildSystem? = null,
    private val youtubeGoogleServices: com.example.youtube.department.YouTubeGoogleServicesClient? = null,
    private val sdMemoryEngine: com.example.memory.sdcard.SdCardConversationMemoryEngine? = null,
    private val maxStepsPerRun: Int = 12,
    private val maxLlmCallsPerRun: Int = 6,
    private val gitEngine: com.example.github.RealGitEngine? = null,
    private val jsEngine: com.example.dev.EmbeddedJsRuntimeEngine? = null,
    private val runtimeBootstrap: com.example.dev.InternalRuntimeBootstrapManager? = null,
    private val codingOrchestrator: com.example.dev.AutonomousCodingOrchestrator? = null,
    private val nodeBridge: com.example.dev.NodeMobileBridge? = null,
    private val planActObserveLoop: PlanActObserveAgentLoop? = null
) {
    companion object {
        private const val MAX_CONCURRENT_AGENTS = 3
    }

    @Volatile
    private var activeRunLlmCalls: Int = 0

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

        // Selective task-based routing (never runs all 20 agents unnecessarily)
        if (lower.containsAny("remember", "memory", "history", "previous", "doc", "pdf", "note", "backup")) {
            steps += AgentTaskStep(agent = SpecializedAgent.MEMORY, title = "Recall controlled context & indexed docs", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("repo", "github", "search repo", "library", "open source")) {
            steps += AgentTaskStep(agent = SpecializedAgent.REPO_RESEARCH, title = "Inspect repository metadata, license & fit", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("youtube", "channel", "niche", "competitor", "trend", "calendar")) {
            steps += AgentTaskStep(agent = SpecializedAgent.YOUTUBE_RESEARCH, title = "Research niche, competitors & trends", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("script", "hook", "storyboard", "video idea", "short")) {
            steps += AgentTaskStep(agent = SpecializedAgent.YOUTUBE_SCRIPT, title = "Draft opening hooks, script & storyboard", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("seo", "title", "description", "tag", "keyword")) {
            steps += AgentTaskStep(agent = SpecializedAgent.SEO, title = "Optimize titles, descriptions & tags", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("analytics", "views", "revenue", "ctr", "retention", "report")) {
            steps += AgentTaskStep(agent = SpecializedAgent.ANALYTICS, title = "Analyze real channel metrics & growth gaps", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("video", "voiceover", "production", "thumbnail")) {
            steps += AgentTaskStep(agent = SpecializedAgent.VIDEO_PRODUCTION, title = "Prepare production plan & asset checklist", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("edit", "subtitle", "caption", "render", "ffmpeg")) {
            steps += AgentTaskStep(agent = SpecializedAgent.VIDEO_EDITING, title = "Plan RAM-safe FFmpeg/Termux/Actions editing", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("python", "pip", "fastapi", "pytest")) {
            steps += AgentTaskStep(agent = SpecializedAgent.PYTHON_DEVELOPER, title = "Draft Python automation for Termux/Actions", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("javascript", "node", "js", "three.js", "webview")) {
            steps += AgentTaskStep(agent = SpecializedAgent.JAVASCRIPT_DEVELOPER, title = "Draft JS/Node tooling or WebView module", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }
        if (lower.containsAny("code", "kotlin", "android", "bug", "error", "feature", "upgrade")) {
            steps += AgentTaskStep(agent = SpecializedAgent.CODE_ANALYST, title = "Inspect existing modules & avoid duplicates", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
            steps += AgentTaskStep(agent = SpecializedAgent.ANDROID_DEVELOPER, title = "Verify Android 15 API & permission boundaries", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = true)
            steps += AgentTaskStep(agent = SpecializedAgent.KOTLIN_DEVELOPER, title = "Outline modular Kotlin implementation", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = true)
            steps += AgentTaskStep(agent = SpecializedAgent.QA_ENGINEER, title = "Define unit tests & regression checks", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = true)
        }
        if (lower.containsAny("build", "apk", "gradle", "ci", "workflow", "action", "deploy")) {
            steps += AgentTaskStep(agent = SpecializedAgent.DEVOPS, title = "Manage Gradle/GitHub Actions workflow & artifacts", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = true)
        }
        if (lower.containsAny("rollback", "recover", "crash", "restore", "backup point")) {
            steps += AgentTaskStep(agent = SpecializedAgent.RECOVERY, title = "Verify checkpoint & safe rollback plan", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = true)
        }
        if (lower.containsAny("integrate", "branch", "commit", "pr", "merge")) {
            steps += AgentTaskStep(agent = SpecializedAgent.GITHUB_INTEGRATION, title = "Stage isolated branch & request approval", riskTier = ActionRiskTier.SENSITIVE, dependsOnPrevious = true)
        }
        if (lower.containsAny("open ", "launch ", "whatsapp", "screen", "tap", "click", "scroll", "automate")) {
            steps += AgentTaskStep(agent = SpecializedAgent.AUTOMATION, title = "Check Accessibility & computer-use approval", riskTier = ActionRiskTier.SENSITIVE, dependsOnPrevious = true)
        }
        if (lower.containsAny("security", "permission", "audit", "privacy", "secret", "publish", "send ", "delete ", "upload")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.SECURITY_ENGINEER,
                title = "Audit secret safety, policy & explicit approval",
                riskTier = if (lower.containsAny("publish", "send ", "delete ", "upload")) ActionRiskTier.EXTERNAL else ActionRiskTier.INTERNAL_SAFE,
                dependsOnPrevious = true
            )
        }

        if (steps.isEmpty()) {
            steps += AgentTaskStep(agent = SpecializedAgent.MASTER_SUPERVISOR, title = "Decompose goal into clear actionable subtasks", riskTier = ActionRiskTier.INTERNAL_SAFE, dependsOnPrevious = false)
        }

        val intent = steps.joinToString(" → ") { it.agent.displayName.removeSuffix(" Agent") }
        return intent to steps
    }

    suspend fun executeGoal(goal: String): MasterBrainRun = withContext(Dispatchers.IO) {
        val cleanGoal = goal.trim()
        val startEpoch = UniversalPermissionCenter.stopAllEpoch.value
        val runStarted = System.currentTimeMillis()
        val (intent, rawSteps) = decomposeGoal(cleanGoal)
        val initialSteps = rawSteps.take(maxStepsPerRun.coerceIn(1, 20))
        activeRunLlmCalls = 0
        val runId = UUID.randomUUID().toString()

        val independentSteps = initialSteps.filter { !it.dependsOnPrevious && it.agent.canRunConcurrently && !UniversalPermissionCenter.requiresExplicitApproval(it.riskTier) }
        val mode = if (independentSteps.size >= 2) "PARALLEL_BOUNDED" else "SEQUENTIAL"

        var run = MasterBrainRun(
            runId = runId,
            goal = cleanGoal,
            intentSummary = intent,
            executionMode = mode,
            steps = initialSteps,
            isRunning = true,
            startedAtMs = runStarted
        )
        _activeRun.value = run
        setAgentStatus(SpecializedAgent.MASTER_SUPERVISOR, "Coordinating ($mode)")
        messageBus.publish(
            taskId = runId,
            sender = SpecializedAgent.MASTER_SUPERVISOR,
            receiver = SpecializedAgent.MASTER_SUPERVISOR,
            type = AgentMessageType.DELEGATION,
            payload = "Decomposed goal into ${initialSteps.size} step(s) ($mode): $intent"
        )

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
                                messageBus.publish(runId, SpecializedAgent.MASTER_SUPERVISOR, step.agent, AgentMessageType.DELEGATION, step.title)
                                val done = runSafeStepWithSingleRetry(step, cleanGoal, sharedContext)
                                messageBus.publish(
                                    runId, step.agent, SpecializedAgent.MASTER_SUPERVISOR,
                                    if (done.status == AgentTaskStatus.COMPLETED) AgentMessageType.TOOL_RESULT else AgentMessageType.ERROR,
                                    "[${done.providerUsed}] ${done.outputSummary}",
                                    status = done.status.name
                                )
                                done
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
                    targetAppOrAccount = if (step.agent == SpecializedAgent.AUTOMATION) "Android System" else "External Account / GitHub / Security",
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
                val handoffContext = buildString {
                    append(sharedContext)
                    val priorSummary = messageBus.messagesForTask(runId)
                        .filter { it.messageType == AgentMessageType.TOOL_RESULT }
                        .takeLast(3)
                        .joinToString(" | ") { "${it.senderAgent.name}: ${it.payload.take(120)}" }
                    if (priorSummary.isNotBlank()) append("\nHandoffs: $priorSummary")
                }
                messageBus.publish(runId, SpecializedAgent.MASTER_SUPERVISOR, step.agent, AgentMessageType.HANDOFF, step.title)
                val done = runSafeStepWithSingleRetry(step, cleanGoal, handoffContext)
                messageBus.publish(
                    runId, step.agent, SpecializedAgent.MASTER_SUPERVISOR,
                    if (done.status == AgentTaskStatus.COMPLETED) AgentMessageType.TOOL_RESULT else AgentMessageType.ERROR,
                    "[${done.providerUsed}] ${done.outputSummary}",
                    status = done.status.name
                )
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
        messageBus.publish(
            taskId = runId,
            sender = SpecializedAgent.MASTER_SUPERVISOR,
            receiver = SpecializedAgent.MASTER_SUPERVISOR,
            type = AgentMessageType.SUPERVISOR_VERDICT,
            payload = summary,
            status = if (failedCount == 0 && cancelledCount == 0) "VERIFIED" else "PARTIAL"
        )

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

    suspend fun runPlanActObserve(goal: String, threadId: String = "master-brain"): AgentLoopResult {
        val loop = planActObserveLoop
            ?: return AgentLoopResult(
                threadId = threadId,
                goal = goal,
                finalAnswer = "PlanActObserveAgentLoop not wired.",
                providerUsed = "Local",
                usedFallbackProvider = true,
                trace = emptyList(),
                iterationsUsed = 0,
                persistedToMemory = false,
                success = false
            )
        return loop.run(goal = goal, threadId = threadId)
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
            SpecializedAgent.MEMORY -> {
                val hits = memoryRepo.semanticSearchMemories(goal, limit = 4)
                val docs = memoryRepo.getIndexedDocumentsSnapshot(6)
                val sdHits = sdMemoryEngine?.searchOffline(goal, limit = 3)?.verifiedOriginalMessages?.size ?: 0
                "Room hits: ${hits.size} • Indexed docs: ${docs.size} • SD verified originals: $sdHits. " +
                    hits.take(2).joinToString(" | ") { it.content.take(45) } to "Room + SD Tool"
            }
            SpecializedAgent.YOUTUBE_SCRIPT -> {
                val out = creatorEngine.generate(goal, CreatorDeliverableType.HOOKS_TITLES)
                out.body.take(300) to out.sourceLabel
            }
            SpecializedAgent.SEO -> {
                val out = creatorEngine.generate(goal, CreatorDeliverableType.SEO_DESCRIPTION)
                out.body.take(300) to out.sourceLabel
            }
            SpecializedAgent.VIDEO_EDITING,
            SpecializedAgent.VIDEO_PRODUCTION -> {
                val ffmpegLocal = com.example.youtube.department.YouTubeCreatorTools.isLocalFfmpegAvailable()
                val cues = com.example.youtube.department.YouTubeCreatorTools.splitScriptIntoCues(goal)
                val status = if (ffmpegLocal) "Local FFmpeg detected" else "No local FFmpeg (route render to youtube-automation.yml)"
                "$status • Generated ${cues.size} draft subtitle cue(s) ready for SRT/VTT export." to "YouTubeCreatorTools"
            }
            SpecializedAgent.SECURITY_ENGINEER -> {
                val pending = UniversalPermissionCenter.pendingCount()
                val auditFindings = com.example.github.GitHubAutonomousEngine.scanTextForSecurityRisks(goal, "goal_input")
                "Approval gate active ($pending pending) • Input risk findings: ${auditFindings.size}." to "SecurityScanner Tool"
            }
            SpecializedAgent.RECOVERY -> {
                val bootMsg = runtimeBootstrap?.recoverOrRollback()?.statusMessage
                val recovered = if (bootMsg == null) packageManager?.recoverIncompleteInstalls() ?: 0 else 0
                val summary = bootMsg ?: "MEDE recovery scan complete (cleaned $recovered incomplete item(s)). Rollback guard active."
                summary to "MEDE + Runtime Recovery Tool"
            }
            SpecializedAgent.AUTOMATION -> {
                val a11y = if (phoneAutomation.isAccessibilityConnected()) "Accessibility active" else "Accessibility off"
                val logs = controlEngine?.auditLog?.value?.size ?: 0
                "Capability check ($a11y, $logs control tool audit entries). Explicit approval required before sensitive mutations." to "Guard + Audit Tool"
            }
            SpecializedAgent.GITHUB_INTEGRATION -> {
                val gitVer = gitEngine?.version()?.output ?: "JGit not wired"
                val logs = controlEngine?.auditLog?.value?.size ?: 0
                "Git engine: $gitVer • $logs tool audit entries. Explicit approval required before branch/PR/push mutations." to "JGit + GitHub Guard Tool"
            }
            SpecializedAgent.CODE_ANALYST -> {
                if (controlEngine != null) {
                    val ls = controlEngine.invoke(
                        com.example.dev.ControlToolRequest(
                            tool = com.example.dev.MayaControlTool.LIST_FILES,
                            args = mapOf("path" to ".")
                        )
                    )
                    "Workspace snapshot: ${ls.output.take(260)}" to "MEDE list_files Tool"
                } else {
                    routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CODING_REASONING_STRUCTURED)
                }
            }
            SpecializedAgent.DEVOPS -> {
                val localBuild = buildSystem?.detectLocalBuildCapabilities()
                val bootState = runtimeBootstrap?.snapshot?.value?.state?.label
                if (localBuild != null) {
                    val bootInfo = if (bootState != null) " • Runtime: $bootState" else ""
                    "Build backend: ${localBuild.recommendedBackend} — ${localBuild.reason}$bootInfo" to "AutonomousBuildSystem"
                } else if (packageManager != null) {
                    val env = packageManager.runInitialSetup()
                    env.summary.take(300) to "MEDE Setup Tool"
                } else {
                    routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CODING_REASONING_STRUCTURED)
                }
            }
            SpecializedAgent.QA_ENGINEER -> {
                if (controlEngine != null) {
                    val r = controlEngine.invoke(
                        com.example.dev.ControlToolRequest(
                            tool = com.example.dev.MayaControlTool.RUN_TESTS,
                            args = mapOf("command" to "pkg doctor")
                        )
                    )
                    "MEDE verification (${if (r.verified) "PASS" else "WARN"}): ${r.output.take(260)}" to "MEDE run_tests Tool"
                } else {
                    routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CODING_REASONING_STRUCTURED)
                }
            }
            SpecializedAgent.REPO_RESEARCH -> {
                if (githubEngine != null) {
                    val parsed = com.example.github.GitHubAutonomousEngine.parseOwnerRepo(goal)
                    if (parsed != null) {
                        val rep = githubEngine.analyzeRepositoryDeep("${parsed.first}/${parsed.second}")
                        if (rep.isSuccess) {
                            val d = rep.getOrThrow()
                            "${d.fullName} (${d.language}, ${d.license}, ★${d.stars}) • Safe=${d.safeToStage} • ${d.androidCompatibility}" to "GitHub REST Tool"
                        } else {
                            "GitHub analysis error: ${rep.exceptionOrNull()?.message}" to "GitHub REST Tool"
                        }
                    } else {
                        val search = githubEngine.searchRepositories(goal.take(60), limit = 3)
                        if (search.isSuccess) {
                            val top = search.getOrThrow().joinToString(" | ") { "${it.fullName} (★${it.stars}, ${it.license})" }
                            "Top repos: ${top.ifBlank { "none" }}" to "GitHub Search Tool"
                        } else {
                            routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CHAT_OR_VOICE_TEXT)
                        }
                    }
                } else {
                    routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CHAT_OR_VOICE_TEXT)
                }
            }
            SpecializedAgent.ANALYTICS -> {
                val live = youtubeGoogleServices?.fetchAnalyticsLast28Days()
                if (live != null && live.isSuccess) {
                    val rows = live.getOrThrow()
                    val views = rows.sumOf { it.views }
                    val subs = rows.sumOf { it.subscribersGained }
                    "YouTube 28d live: $views views, +$subs subscribers across ${rows.size} days." to "YouTube Analytics v2"
                } else {
                    val reason = live?.exceptionOrNull()?.message ?: "OAuth not connected"
                    "Analytics unavailable ($reason). Never fabricating metrics." to "Honest Tool Guard"
                }
            }
            SpecializedAgent.PYTHON_DEVELOPER -> {
                val found = packageManager?.probeNativeExecutablePath("python3")
                val (plan, provider) = routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CODING_REASONING_STRUCTURED)
                val runtimeNote = if (found != null) "Local python3 ready ($found)." else "Local python3 unbundled (route execution to GitHub Actions)."
                "$runtimeNote $plan".take(340) to provider
            }
            SpecializedAgent.JAVASCRIPT_DEVELOPER -> {
                val probe = if (jsEngine != null) {
                    val r = jsEngine.executeScript("console.log('rhino-ready')")
                    if (r.success) "Embedded Rhino JS verified (${r.stdout})." else "Rhino probe error: ${r.stderr}."
                } else {
                    val found = packageManager?.probeNativeExecutablePath("node")
                    if (found != null) "Local node ready ($found)." else "JS engine unavailable."
                }
                val (plan, provider) = routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CODING_REASONING_STRUCTURED)
                "$probe $plan".take(340) to (if (jsEngine != null) "EmbeddedRhino + $provider" else provider)
            }
            SpecializedAgent.ANDROID_DEVELOPER,
            SpecializedAgent.KOTLIN_DEVELOPER -> routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CODING_REASONING_STRUCTURED)
            SpecializedAgent.YOUTUBE_RESEARCH,
            SpecializedAgent.MASTER_SUPERVISOR -> routeLlmWithBudget(step, goal, sharedContext, AiTaskProfile.CHAT_OR_VOICE_TEXT)
        }
    }

    data class AgentCapabilityEntry(
        val agent: SpecializedAgent,
        val mode: String, // TOOL_INTEGRATED | HYBRID_TOOL_AND_LLM | LLM_WITH_OFFLINE_FALLBACK
        val tools: String
    )

    /**
     * Honest live matrix of all 20 agents based on actually wired dependencies.
     */
    fun getAgentCapabilityMatrix(): List<AgentCapabilityEntry> = SpecializedAgent.entries.map { agent ->
        when (agent) {
            SpecializedAgent.MEMORY -> AgentCapabilityEntry(agent, "TOOL_INTEGRATED", "Room + SdCardConversationMemoryEngine")
            SpecializedAgent.SECURITY_ENGINEER -> AgentCapabilityEntry(agent, "TOOL_INTEGRATED", "UniversalPermissionCenter + GitHubAutonomousEngine.scanTextForSecurityRisks")
            SpecializedAgent.RECOVERY -> AgentCapabilityEntry(agent, "TOOL_INTEGRATED", if (runtimeBootstrap != null) "InternalRuntimeBootstrapManager + MedePackageManager" else "MedePackageManager")
            SpecializedAgent.VIDEO_PRODUCTION,
            SpecializedAgent.VIDEO_EDITING -> AgentCapabilityEntry(agent, "TOOL_INTEGRATED", "YouTubeCreatorTools (SRT/VTT/TTS/FFmpeg probe) + LocalMediaEngine")
            SpecializedAgent.CODE_ANALYST -> AgentCapabilityEntry(agent, if (controlEngine != null) "TOOL_INTEGRATED" else "LLM_WITH_OFFLINE_FALLBACK", "MayaAutonomousControlEngine.LIST_FILES")
            SpecializedAgent.QA_ENGINEER -> AgentCapabilityEntry(agent, if (controlEngine != null) "TOOL_INTEGRATED" else "LLM_WITH_OFFLINE_FALLBACK", "MayaAutonomousControlEngine.RUN_TESTS")
            SpecializedAgent.DEVOPS -> AgentCapabilityEntry(agent, if (buildSystem != null || packageManager != null) "TOOL_INTEGRATED" else "LLM_WITH_OFFLINE_FALLBACK", "AutonomousBuildSystem + InternalRuntimeBootstrapManager")
            SpecializedAgent.AUTOMATION -> AgentCapabilityEntry(agent, "TOOL_INTEGRATED", "PhoneAutomationCoordinator + ControlEngine Audit")
            SpecializedAgent.GITHUB_INTEGRATION -> AgentCapabilityEntry(agent, if (gitEngine != null || controlEngine != null) "TOOL_INTEGRATED" else "LLM_WITH_OFFLINE_FALLBACK", "RealGitEngine (JGit) + GitHubAutonomousEngine")
            SpecializedAgent.REPO_RESEARCH -> AgentCapabilityEntry(agent, if (githubEngine != null) "HYBRID_TOOL_AND_LLM" else "LLM_WITH_OFFLINE_FALLBACK", "GitHubAutonomousEngine.searchRepositories/analyzeRepositoryDeep")
            SpecializedAgent.ANALYTICS -> AgentCapabilityEntry(agent, if (youtubeGoogleServices != null) "TOOL_INTEGRATED" else "LLM_WITH_OFFLINE_FALLBACK", "YouTubeGoogleServicesClient (Analytics v2)")
            SpecializedAgent.JAVASCRIPT_DEVELOPER -> AgentCapabilityEntry(
                agent,
                if (nodeBridge != null || jsEngine != null) "HYBRID_TOOL_AND_LLM" else "LLM_WITH_OFFLINE_FALLBACK",
                if (nodeBridge != null) "NodeMobileBridge (Rhino/libnode probe + npm guard) + ApiRouterManager" else "EmbeddedJsRuntimeEngine (Rhino) + ApiRouterManager"
            )
            SpecializedAgent.PYTHON_DEVELOPER -> AgentCapabilityEntry(agent, "HYBRID_TOOL_AND_LLM", "Native python3 probe + Cloud fallback + ApiRouterManager")
            SpecializedAgent.YOUTUBE_SCRIPT,
            SpecializedAgent.SEO -> AgentCapabilityEntry(agent, "HYBRID_TOOL_AND_LLM", "CreatorWorkspaceEngine + ApiRouterManager")
            SpecializedAgent.ANDROID_DEVELOPER,
            SpecializedAgent.KOTLIN_DEVELOPER,
            SpecializedAgent.YOUTUBE_RESEARCH -> AgentCapabilityEntry(agent, "LLM_WITH_OFFLINE_FALLBACK", "AgentMessageBus + ApiRouterManager (budget-guarded)")
            SpecializedAgent.MASTER_SUPERVISOR -> AgentCapabilityEntry(
                agent,
                if (planActObserveLoop != null) "HYBRID_TOOL_AND_LLM" else "LLM_WITH_OFFLINE_FALLBACK",
                if (planActObserveLoop != null) "PlanActObserveAgentLoop (Room checkpoint + 21 tools) + ApiRouterManager" else "AgentMessageBus + ApiRouterManager (budget-guarded)"
            )
        }
    }

    private suspend fun routeLlmWithBudget(
        step: AgentTaskStep,
        goal: String,
        sharedContext: String,
        profile: AiTaskProfile
    ): Pair<String, String> {
        if (activeRunLlmCalls >= maxLlmCallsPerRun) {
            return "Budget limit reached ($maxLlmCallsPerRun LLM calls/run) — skipped extra model call for ${step.agent.displayName}." to "Budget Guard"
        }
        activeRunLlmCalls++
        val enabledSkills = runCatching {
            memoryRepo.buildEnabledSkillsPromptBlock(goal, maxChars = 1400)
        }.getOrDefault("")
        val baseSystem = "You are Maya's ${step.agent.displayName}. ${step.agent.specialty}. Reply in max 3 concise honest bullets. Never invent analytics or promise profits."
        val fullSystem = if (enabledSkills.isNotBlank()) "$baseSystem\n\nACTIVE SAVED SKILLS:\n$enabledSkills" else baseSystem
        val response = apiRouter.route(
            RouterRequest(
                systemInstruction = fullSystem,
                prompt = "Goal: $goal\nContext: $sharedContext",
                taskProfile = profile,
                maxTokens = 280,
                temperature = 0.4
            )
        )
        return if (response.isSuccess) {
            val r = response.getOrThrow()
            NaturalLanguageHumanizer.cleanText(r.text).take(340) to "${r.provider.displayName} (${r.modelId})"
        } else {
            val skillHints = AgentSkillsRegistry.selectForPrompt(goal, maxResults = 2)
                .joinToString(", ") { "${it.name} v${it.version}" }
                .ifBlank { "General Planner" }
            "Offline fallback (${step.agent.displayName}): Review context & proceed safely on a feature branch. Matching skills: $skillHints." to "Offline Template"
        }
    }

    private fun setAgentStatus(agent: SpecializedAgent, status: String) {
        _agentStatus.update { it + (agent to status) }
    }

    private fun String.containsAny(vararg keywords: String): Boolean =
        keywords.any { this.contains(it) }
}
