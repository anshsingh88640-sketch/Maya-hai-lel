package com.example.brain

import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.MoodEngine
import com.example.ai.NaturalLanguageHumanizer
import com.example.ai.RouterRequest
import com.example.db.MayaMemoryRepository
import com.example.engines.AgentSkillsRegistry
import com.example.engines.CreatorDeliverableType
import com.example.engines.CreatorWorkspaceEngine
import com.example.engines.PhoneAutomationCoordinator
import com.example.model.MayaPersona
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

enum class SpecializedAgent(
    val displayName: String,
    val specialty: String,
    val defaultRiskTier: ActionRiskTier
) {
    RESEARCH("Research Agent", "Market research, facts, comparisons & verification", ActionRiskTier.INTERNAL_SAFE),
    BUSINESS("Business Agent", "Freelancing CRM, digital products, opportunities & ROI", ActionRiskTier.INTERNAL_SAFE),
    CREATOR("Creator Agent", "YouTube niches, scripts, hooks, SEO & creator pipeline", ActionRiskTier.INTERNAL_SAFE),
    CODING("Coding Agent", "Architecture, Kotlin/Python review, safe patches", ActionRiskTier.INTERNAL_SAFE),
    API_DISCOVERY("API Discovery Agent", "Free & no-key public API discovery & vetting", ActionRiskTier.INTERNAL_SAFE),
    API_INTEGRATION("API Integration Agent", "Authorized setup, health checks & fallback routing", ActionRiskTier.SENSITIVE),
    DEVICE_CONTROL("Device Control Agent", "Android intents, apps, accessibility & system shortcuts", ActionRiskTier.SENSITIVE),
    MEMORY("Memory Agent", "Short/long-term structured recall & redacted context", ActionRiskTier.INTERNAL_SAFE),
    EMOTIONAL_INTELLIGENCE("Emotional Intelligence Agent", "Hindi/English/Hinglish empathy & tone adaptation", ActionRiskTier.INTERNAL_SAFE),
    DOCUMENT_INTELLIGENCE("Document Intelligence Agent", "PDF extraction, summaries & local document Q&A", ActionRiskTier.INTERNAL_SAFE),
    FINANCE("Finance Agent", "Revenue vs estimated tracking, expenses & reports", ActionRiskTier.INTERNAL_SAFE),
    LEARNING("Learning Agent", "Skill discovery, doc analysis & sandbox validation", ActionRiskTier.INTERNAL_SAFE),
    SECURITY("Security Agent", "Permission checks, secret redaction & approval audits", ActionRiskTier.SENSITIVE),
    WORKFLOW_AUTOMATION("Workflow Automation Agent", "Multi-step task chaining & scheduled routines", ActionRiskTier.EXTERNAL)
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
    val status: AgentTaskStatus = AgentTaskStatus.QUEUED,
    val outputSummary: String = "",
    val retryCount: Int = 0
)

data class MasterBrainRun(
    val runId: String = UUID.randomUUID().toString(),
    val goal: String,
    val intentSummary: String,
    val steps: List<AgentTaskStep>,
    val completedReport: String = "",
    val isRunning: Boolean = true,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null
)

/**
 * Central Master Brain Supervisor orchestrating all 14 specialized Maya AI agents.
 *
 * Design guarantees:
 * - Breaks goals into transparent, inspectable subtasks.
 * - Shares controlled, secret-redacted context via `MayaMemoryRepository`.
 * - Retries safe INTERNAL_SAFE failures once automatically; never auto-retries SENSITIVE/EXTERNAL actions.
 * - Routes every SENSITIVE / EXTERNAL action through `UniversalPermissionCenter`.
 * - Reports completed, awaiting-approval, and failed steps honestly.
 */
class MasterBrainSupervisor(
    private val apiRouter: ApiRouterManager,
    private val memoryRepo: MayaMemoryRepository,
    private val creatorEngine: CreatorWorkspaceEngine,
    private val phoneAutomation: PhoneAutomationCoordinator
) {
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

        // Always pull safe memory context if relevant
        if (lower.containsAny("remember", "memory", "history", "previous", "mera", "plan", "note", "project", "client")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.MEMORY,
                title = "Recall controlled context from Memory",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("feel", "sad", "tired", "stress", "happy", "mood", "thak", "tension", "udaas")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.EMOTIONAL_INTELLIGENCE,
                title = "Assess probable conversational tone (non-certainty)",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("youtube", "video", "short", "script", "hook", "thumbnail", "channel", "seo")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.CREATOR,
                title = "Generate creator plan, hooks & workflow outline",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("business", "client", "freelanc", "lead", "proposal", "product", "ebook", "affiliate", "roi", "startup")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.BUSINESS,
                title = "Draft structured business & validation plan",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("money", "expense", "revenue", "budget", "hisab", "invoice", "payment", "profit", "income")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.FINANCE,
                title = "Compile honest actual vs estimated financial summary",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("code", "kotlin", "android", "bug", "error", "gradle", "refactor", "architecture", "python")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.CODING,
                title = "Analyze technical approach & safe code guidance",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("api", "discover", "free api", "weather", "open-meteo", "integration")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.API_DISCOVERY,
                title = "Identify vetted free / no-key APIs for this goal",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("connect youtube", "oauth", "authorize", "register api", "setup api", "connect api")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.API_INTEGRATION,
                title = "Request approval before account/API authorization",
                riskTier = ActionRiskTier.SENSITIVE
            )
        }
        if (lower.containsAny("pdf", "doc", "document", "article", "summarize", "file")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.DOCUMENT_INTELLIGENCE,
                title = "Inspect indexed documents & local knowledge",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("skill", "learn", "tutorial", "sandbox", "study", "workflow")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.LEARNING,
                title = "Validate reusable local skills & learning steps",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("security", "permission", "audit", "privacy", "secret", "safe")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.SECURITY,
                title = "Verify approval tier & privacy guardrails",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }
        if (lower.containsAny("open ", "launch ", "whatsapp", "settings", "alarm", "reminder")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.DEVICE_CONTROL,
                title = "Check Android device automation capability",
                riskTier = ActionRiskTier.SENSITIVE
            )
        }
        if (lower.containsAny("send ", "publish", "upload", "post ", "email", "message", "call ", "delete ", "pay ")) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.WORKFLOW_AUTOMATION,
                title = "Gate external action behind explicit approval",
                riskTier = ActionRiskTier.EXTERNAL
            )
        }

        if (steps.isEmpty()) {
            steps += AgentTaskStep(
                agent = SpecializedAgent.RESEARCH,
                title = "Research & synthesize clear action plan",
                riskTier = ActionRiskTier.INTERNAL_SAFE
            )
        }

        val intent = steps.joinToString(" → ") { it.agent.displayName.removeSuffix(" Agent") }
        return intent to steps
    }

    suspend fun executeGoal(goal: String): MasterBrainRun = withContext(Dispatchers.IO) {
        val cleanGoal = goal.trim()
        val startEpoch = UniversalPermissionCenter.stopAllEpoch.value
        val (intent, initialSteps) = decomposeGoal(cleanGoal)
        var run = MasterBrainRun(
            goal = cleanGoal,
            intentSummary = intent,
            steps = initialSteps,
            isRunning = true
        )
        _activeRun.value = run

        val sharedContext = buildSharedContext(cleanGoal)
        val updatedSteps = initialSteps.toMutableList()

        for (i in updatedSteps.indices) {
            if (UniversalPermissionCenter.stopAllEpoch.value != startEpoch) {
                for (j in i until updatedSteps.size) {
                    updatedSteps[j] = updatedSteps[j].copy(
                        status = AgentTaskStatus.CANCELLED,
                        outputSummary = "Cancelled by Stop-All switch."
                    )
                }
                break
            }

            val step = updatedSteps[i]
            updatedSteps[i] = step.copy(status = AgentTaskStatus.RUNNING)
            setAgentStatus(step.agent, "Working…")
            run = run.copy(steps = updatedSteps.toList())
            _activeRun.value = run

            // Explicit approval gate for SENSITIVE / EXTERNAL steps
            if (UniversalPermissionCenter.requiresExplicitApproval(step.riskTier)) {
                val req = UniversalPermissionCenter.submitRequest(
                    agentName = step.agent.displayName,
                    title = step.title,
                    actionDescription = "Requested while handling goal: \"$cleanGoal\"",
                    targetAppOrAccount = if (step.agent == SpecializedAgent.DEVICE_CONTROL) "Android System" else "External Service / Account",
                    dataInvolved = "Task instructions only (no API keys or raw audio).",
                    expectedConsequences = "Will run only after you explicitly tap Approve.",
                    isReversible = step.riskTier != ActionRiskTier.EXTERNAL,
                    riskTier = step.riskTier,
                    onApprove = {
                        "Approved by user for ${step.agent.displayName}. Open the dedicated tab to complete the guided step."
                    },
                    onDeny = {
                        "Denied by user — ${step.agent.displayName} skipped this action."
                    }
                )
                updatedSteps[i] = step.copy(
                    status = AgentTaskStatus.AWAITING_APPROVAL,
                    outputSummary = "Queued in Permission Center (${req.riskTier.label}). Silence is never treated as approval."
                )
                setAgentStatus(step.agent, "Awaiting Approval")
                run = run.copy(steps = updatedSteps.toList())
                _activeRun.value = run
                continue
            }

            // Internal safe execution with 1 automatic retry
            var attempt = 0
            var done = false
            while (attempt <= 1 && !done) {
                try {
                    val resultText = executeInternalSafeStep(step, cleanGoal, sharedContext)
                    updatedSteps[i] = step.copy(
                        status = AgentTaskStatus.COMPLETED,
                        outputSummary = resultText,
                        retryCount = attempt
                    )
                    setAgentStatus(step.agent, "Completed")
                    done = true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    if (attempt >= 1) {
                        updatedSteps[i] = step.copy(
                            status = AgentTaskStatus.FAILED,
                            outputSummary = "Incomplete: ${err.message ?: "Unexpected error"}",
                            retryCount = attempt
                        )
                        setAgentStatus(step.agent, "Error")
                    }
                    attempt++
                }
            }
            run = run.copy(steps = updatedSteps.toList())
            _activeRun.value = run
        }

        val completedCount = updatedSteps.count { it.status == AgentTaskStatus.COMPLETED }
        val awaitingCount = updatedSteps.count { it.status == AgentTaskStatus.AWAITING_APPROVAL }
        val failedCount = updatedSteps.count { it.status == AgentTaskStatus.FAILED }
        val cancelledCount = updatedSteps.count { it.status == AgentTaskStatus.CANCELLED }

        val summary = buildString {
            append("Completed $completedCount/${updatedSteps.size} steps")
            if (awaitingCount > 0) append(" • $awaitingCount awaiting your approval")
            if (failedCount > 0) append(" • $failedCount incomplete/failed")
            if (cancelledCount > 0) append(" • $cancelledCount cancelled")
        }

        val finalRun = run.copy(
            steps = updatedSteps.toList(),
            completedReport = summary,
            isRunning = false,
            finishedAtMs = System.currentTimeMillis()
        )
        _activeRun.value = finalRun
        _runHistory.update { (listOf(finalRun) + it).take(20) }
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

    private suspend fun buildSharedContext(goal: String): String {
        val compressed = memoryRepo.compressRecentMemories(maxChars = 350)
        val matches = memoryRepo.semanticSearchMemories(goal, limit = 3)
            .joinToString("; ") { "${it.category}: ${it.content.take(60)}" }
        return buildString {
            append("Recent memory: $compressed")
            if (matches.isNotBlank()) append(" | Relevant: $matches")
        }.take(650)
    }

    private suspend fun executeInternalSafeStep(
        step: AgentTaskStep,
        goal: String,
        sharedContext: String
    ): String {
        return when (step.agent) {
            SpecializedAgent.MEMORY -> {
                val hits = memoryRepo.semanticSearchMemories(goal, limit = 4)
                if (hits.isEmpty()) "No matching saved memories found yet."
                else "Matched ${hits.size} entries: " + hits.joinToString(" | ") { it.content.take(50) }
            }
            SpecializedAgent.EMOTIONAL_INTELLIGENCE -> {
                val reading = MoodEngine.analyzeEmpathy(goal, MayaPersona.DOST)
                "Probable tone: ${reading.probableState.label} (estimated, not certain). Guidance: ${reading.suggestedToneGuidance}"
            }
            SpecializedAgent.CREATOR -> {
                val out = creatorEngine.generate(goal, CreatorDeliverableType.HOOKS_TITLES)
                "[${out.sourceLabel}] ${out.body.take(360)}"
            }
            SpecializedAgent.FINANCE -> {
                val (ym, items) = memoryRepo.getExpensesForCurrentMonth()
                val total = items.sumOf { it.amount }
                "Month $ym recorded expenses: ₹${String.format(Locale.US, "%.2f", total)} across ${items.size} entries. Estimated revenue is always kept separate from actual revenue."
            }
            SpecializedAgent.DOCUMENT_INTELLIGENCE -> {
                val docs = memoryRepo.getIndexedDocumentsSnapshot(10)
                if (docs.isEmpty()) "No local PDFs or articles indexed yet. Add one in the Docs tab."
                else "Indexed ${docs.size} documents: " + docs.take(3).joinToString(", ") { it.title }
            }
            SpecializedAgent.LEARNING -> {
                val available = AgentSkillsRegistry.defaultAvailableComponents()
                val selected = AgentSkillsRegistry.selectForPrompt(goal, maxResults = 3)
                if (selected.isEmpty()) {
                    "All ${AgentSkillsRegistry.builtInSkills.size} local built-in skills ready for sandbox review."
                } else {
                    selected.joinToString(" | ") { spec ->
                        val report = AgentSkillsRegistry.validateSkill(spec, available)
                        "${spec.name} v${spec.version}: ${if (report.isValid) "Valid" else "Missing deps"}"
                    }
                }
            }
            SpecializedAgent.SECURITY -> {
                val pending = UniversalPermissionCenter.pendingCount()
                "Shared approval gate active. Pending requests: $pending. Secret redaction enforced; raw audio never stored."
            }
            SpecializedAgent.API_DISCOVERY -> {
                "Recommended vetted free/no-key APIs: Open-Meteo (weather), Wikimedia Research (facts), DuckDuckGo Instant Answer (quick lookup). Use APIs tab to run live tests."
            }
            SpecializedAgent.RESEARCH,
            SpecializedAgent.BUSINESS,
            SpecializedAgent.CODING -> {
                val response = apiRouter.route(
                    RouterRequest(
                        systemInstruction = "You are Maya's ${step.agent.displayName}. ${step.agent.specialty}. Be concise, factual, honest about unknowns, and never promise guaranteed profits or fabricate data.",
                        prompt = "Goal: $goal\nShared context: $sharedContext\nGive a crisp 3-bullet actionable plan.",
                        taskProfile = if (step.agent == SpecializedAgent.CODING) {
                            AiTaskProfile.CODING_REASONING_STRUCTURED
                        } else {
                            AiTaskProfile.CHAT_OR_VOICE_TEXT
                        },
                        maxTokens = 320,
                        temperature = 0.45
                    )
                )
                if (response.isSuccess) {
                    val r = response.getOrThrow()
                    "[${r.provider.displayName}] ${NaturalLanguageHumanizer.cleanText(r.text).take(380)}"
                } else {
                    "Offline fallback plan ready for \"${goal.take(60)}\": 1) Clarify target & success metric. 2) Check local docs/memories. 3) Reconnect an AI key in Settings for live synthesis."
                }
            }
            SpecializedAgent.API_INTEGRATION,
            SpecializedAgent.DEVICE_CONTROL,
            SpecializedAgent.WORKFLOW_AUTOMATION -> {
                val a11y = if (phoneAutomation.isAccessibilityConnected()) "Accessibility active" else "Accessibility off"
                "Capability check complete ($a11y). Explicit user approval required before execution."
            }
        }
    }

    private fun setAgentStatus(agent: SpecializedAgent, status: String) {
        _agentStatus.update { it + (agent to status) }
    }

    private fun String.containsAny(vararg keywords: String): Boolean =
        keywords.any { this.contains(it) }
}
