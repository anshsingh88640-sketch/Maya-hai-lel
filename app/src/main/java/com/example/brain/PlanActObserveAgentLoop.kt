package com.example.brain

import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.RouterRequest
import com.example.db.MayaMemoryRepository
import com.example.dev.ControlToolRequest
import com.example.dev.MayaAutonomousControlEngine
import com.example.dev.MayaControlTool
import com.example.dev.NodeMobileBridge
import com.example.dev.TermuxBootstrapCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class AgentLoopTurnRecord(
    val iteration: Int,
    val phase: String, // PLAN | ACT | OBSERVE | FINAL | ERROR
    val toolName: String = "",
    val inputSummary: String = "",
    val observation: String = "",
    val providerUsed: String = "Local"
)

data class AgentLoopResult(
    val threadId: String,
    val goal: String,
    val finalAnswer: String,
    val providerUsed: String,
    val usedFallbackProvider: Boolean,
    val trace: List<AgentLoopTurnRecord>,
    val iterationsUsed: Int,
    val persistedToMemory: Boolean,
    val success: Boolean
)

/**
 * Clean Kotlin Plan -> Act -> Observe agent loop adapted from MIT-licensed
 * `Moh4696/build-ai-agents-free` (`src/agent.py`, `02_agent_with_tools.py`,
 * `03_agent_with_memory.py`, `04_agent_with_fallback.py`,
 * commit `1a4f3009a8f7bed11317c5c097b0f5da9e263dbb`).
 *
 * Maya upgrades over the reference Python script:
 * - No Python/LangChain dependency or paid providers added.
 * - Routes LLM calls through Maya's EXISTING `ApiRouterManager` (preserving Gemini
 *   and configured free providers with automatic fallback).
 * - Upgrades RAM-only `InMemorySaver` checkpointer to thread-scoped RAM + durable
 *   Room DB persistence (`MayaMemoryRepository`).
 * - Executes REAL Maya tools (`MayaAutonomousControlEngine`, `word_count`,
 *   `termux_catalog`, `node_status`) with permission enforcement & retry limits.
 */
class PlanActObserveAgentLoop(
    private val apiRouter: ApiRouterManager,
    private val memoryRepo: MayaMemoryRepository,
    private val controlEngine: MayaAutonomousControlEngine,
    private val nodeBridge: NodeMobileBridge? = null,
    private val maxIterations: Int = 4,
    private val maxRetriesPerTool: Int = 1
) {
    private val threadCheckpoints = ConcurrentHashMap<String, MutableList<Pair<String, String>>>()

    data class ToolDescriptor(
        val name: String,
        val description: String,
        val argsHint: String
    )

    val availableTools: List<ToolDescriptor> = listOf(
        ToolDescriptor("word_count", "Count words in text (adapted from build-ai-agents-free)", "{\"text\":\"...\"}"),
        ToolDescriptor("list_files", "List files inside Maya workspace", "{\"path\":\".\"}"),
        ToolDescriptor("read_file", "Read a workspace file", "{\"path\":\"...\"}"),
        ToolDescriptor("create_file", "Create a file inside Maya workspace", "{\"path\":\"...\",\"content\":\"...\"}"),
        ToolDescriptor("execute_command", "Run an allowlisted command in MEDE terminal", "{\"command\":\"...\"}"),
        ToolDescriptor("inspect_environment", "Inspect device ABI, RAM, storage & runtimes", "{}"),
        ToolDescriptor("termux_catalog", "Inspect official Termux bootstrap metadata & Android 15 W^X status", "{}"),
        ToolDescriptor("node_status", "Inspect NodeMobileBridge backend & package.json compatibility", "{}")
    )

    suspend fun run(
        goal: String,
        threadId: String = "default-thread",
        persistMemory: Boolean = true
    ): AgentLoopResult = withContext(Dispatchers.IO) {
        val cleanGoal = goal.trim()
        val trace = mutableListOf<AgentLoopTurnRecord>()
        val history = threadCheckpoints.getOrPut(threadId) { mutableListOf() }
        val recalledRoom = runCatching {
            memoryRepo.semanticSearchMemories(cleanGoal, limit = 3)
                .joinToString(" | ") { it.content.take(80) }
        }.getOrDefault("")
        val recentThreadContext = history.takeLast(6)
            .joinToString("\n") { "${it.first}: ${it.second.take(140)}" }

        var providerUsed = "DeterministicLocalFallback"
        var usedFallback = false
        var finalAnswer = ""
        val observations = mutableListOf<String>()
        var iterations = 0

        val toolsBlock = availableTools.joinToString("\n") { "- ${it.name}: ${it.description} args=${it.argsHint}" }
        val systemPrompt = """
            You are Maya's Plan-Act-Observe agent. You can call ONE real tool at a time or finish.
            Reply ONLY with strict JSON in one of these two shapes:
            1) {"action":"tool","tool":"<tool_name>","args":{...},"thought":"brief reason"}
            2) {"action":"final","answer":"concise grounded reply"}
            Available tools:
            $toolsBlock
            Never invent tool outputs. Base your final answer ONLY on observed tool results and memory.
        """.trimIndent()

        while (iterations < maxIterations.coerceIn(1, 8)) {
            iterations++
            val turnPrompt = buildString {
                appendLine("Thread: $threadId")
                if (recentThreadContext.isNotBlank()) appendLine("Thread memory:\n$recentThreadContext")
                if (recalledRoom.isNotBlank()) appendLine("Persistent Room memory: $recalledRoom")
                appendLine("Goal: $cleanGoal")
                if (observations.isNotEmpty()) {
                    appendLine("Observations so far:")
                    observations.forEachIndexed { idx, obs -> appendLine("${idx + 1}. $obs") }
                }
            }

            val llmRes = apiRouter.route(
                RouterRequest(
                    systemInstruction = systemPrompt,
                    prompt = turnPrompt,
                    taskProfile = AiTaskProfile.CODING_REASONING_STRUCTURED,
                    maxTokens = 320,
                    temperature = 0.2
                )
            )

            val parsedDecision = if (llmRes.isSuccess) {
                val r = llmRes.getOrThrow()
                providerUsed = "${r.provider.displayName} (${r.modelId})"
                parseJsonDecision(r.text)
            } else {
                usedFallback = true
                providerUsed = "DeterministicLocalFallback"
                planDeterministicLocalStep(cleanGoal, observations)
            }

            when (parsedDecision.action) {
                "tool" -> {
                    trace += AgentLoopTurnRecord(
                        iteration = iterations,
                        phase = "PLAN",
                        toolName = parsedDecision.tool,
                        inputSummary = parsedDecision.args.toString().take(160),
                        observation = parsedDecision.thought,
                        providerUsed = providerUsed
                    )
                    val obs = executeToolWithRetry(parsedDecision.tool, parsedDecision.args)
                    observations += "${parsedDecision.tool} => $obs"
                    trace += AgentLoopTurnRecord(
                        iteration = iterations,
                        phase = "OBSERVE",
                        toolName = parsedDecision.tool,
                        inputSummary = parsedDecision.args.toString().take(160),
                        observation = obs.take(400),
                        providerUsed = "RealTool"
                    )
                }
                else -> {
                    finalAnswer = parsedDecision.answer.ifBlank {
                        observations.lastOrNull() ?: "Completed with no external tool output."
                    }
                    trace += AgentLoopTurnRecord(
                        iteration = iterations,
                        phase = "FINAL",
                        observation = finalAnswer.take(400),
                        providerUsed = providerUsed
                    )
                    break
                }
            }
        }

        if (finalAnswer.isBlank()) {
            finalAnswer = if (observations.isNotEmpty()) {
                "Reached max iterations ($maxIterations). Latest tool observation: ${observations.last()}"
            } else {
                "Reached max iterations ($maxIterations) with no final output."
            }
        }

        // Update thread-scoped checkpoint memory (RAM + durable Room DB)
        history += "user" to cleanGoal
        history += "assistant" to finalAnswer
        var persisted = false
        if (persistMemory) {
            runCatching {
                memoryRepo.saveConversationTurn(role = "user", content = cleanGoal, provider = threadId)
                memoryRepo.saveConversationTurn(role = "assistant", content = finalAnswer, provider = providerUsed)
                memoryRepo.saveMemory(
                    category = "agent_thread:$threadId",
                    content = "Goal: ${cleanGoal.take(120)} | Answer: ${finalAnswer.take(180)}",
                    tags = "plan_act_observe,$threadId"
                )
                persisted = true
            }
        }

        AgentLoopResult(
            threadId = threadId,
            goal = cleanGoal,
            finalAnswer = finalAnswer,
            providerUsed = providerUsed,
            usedFallbackProvider = usedFallback,
            trace = trace,
            iterationsUsed = iterations,
            persistedToMemory = persisted,
            success = true
        )
    }

    fun getThreadCheckpoint(threadId: String): List<Pair<String, String>> =
        threadCheckpoints[threadId]?.toList().orEmpty()

    private suspend fun executeToolWithRetry(toolName: String, args: Map<String, String>): String {
        var attempt = 0
        var lastError = ""
        while (attempt <= maxRetriesPerTool) {
            val (ok, result) = invokeRealTool(toolName, args)
            if (ok) return result
            lastError = result
            attempt++
        }
        return "ERROR after $attempt attempt(s): $lastError"
    }

    private suspend fun invokeRealTool(toolName: String, args: Map<String, String>): Pair<Boolean, String> {
        return when (toolName.lowercase()) {
            "word_count" -> {
                val text = args["text"].orEmpty()
                val count = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
                true to "$count words"
            }
            "termux_catalog" -> {
                true to TermuxBootstrapCatalog.buildCompatibilityReport().summary
            }
            "node_status" -> {
                val bridge = nodeBridge ?: return false to "NodeMobileBridge not wired."
                val st = bridge.getStatus()
                val npm = bridge.inspectPackageJson()
                true to "${st.activeBackend.label}: ${st.engineVersion} • ${npm.summary}"
            }
            else -> {
                val mapped = MayaControlTool.entries.firstOrNull { it.toolName == toolName.lowercase() }
                    ?: return false to "Unknown tool '$toolName'."
                val res = controlEngine.invoke(ControlToolRequest(tool = mapped, args = args))
                if (res.success) true to res.output else false to res.error.ifBlank { res.output }
            }
        }
    }

    private data class LoopDecision(
        val action: String,
        val tool: String = "",
        val args: Map<String, String> = emptyMap(),
        val thought: String = "",
        val answer: String = ""
    )

    private fun parseJsonDecision(raw: String): LoopDecision {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) {
            val slice = raw.substring(start, end + 1)
            val obj = runCatching { JSONObject(slice) }.getOrNull()
            if (obj != null) {
                val action = obj.optString("action", "final").lowercase()
                if (action == "tool") {
                    val argsObj = obj.optJSONObject("args")
                    val argsMap = mutableMapOf<String, String>()
                    argsObj?.keys()?.forEach { k -> argsMap[k] = argsObj.optString(k, "") }
                    return LoopDecision(
                        action = "tool",
                        tool = obj.optString("tool", ""),
                        args = argsMap,
                        thought = obj.optString("thought", "")
                    )
                }
                return LoopDecision(action = "final", answer = obj.optString("answer", raw.trim()))
            }
        }
        return LoopDecision(action = "final", answer = raw.trim())
    }

    /**
     * Deterministic local tool router when no cloud LLM key is configured or provider fails.
     * Executes real tools honestly and synthesizes grounded answers from real observations.
     */
    private fun planDeterministicLocalStep(goal: String, observations: List<String>): LoopDecision {
        if (observations.isNotEmpty()) {
            return LoopDecision(
                action = "final",
                answer = observations.last()
            )
        }
        val lower = goal.lowercase()
        return when {
            lower.contains("word count") || lower.contains("count words") -> {
                val text = goal.substringAfter(":", goal).trim()
                LoopDecision("tool", "word_count", mapOf("text" to text), "Counting words with local tool")
            }
            lower.contains("termux") || lower.contains("bootstrap") -> {
                LoopDecision("tool", "termux_catalog", emptyMap(), "Checking Termux bootstrap compatibility")
            }
            lower.contains("node") || lower.contains("npm") -> {
                LoopDecision("tool", "node_status", emptyMap(), "Inspecting NodeMobileBridge status")
            }
            lower.contains("list file") || lower.contains("workspace") || lower.contains("ls") -> {
                LoopDecision("tool", "list_files", mapOf("path" to "."), "Listing workspace files")
            }
            lower.contains("inspect") || lower.contains("environment") || lower.contains("doctor") -> {
                LoopDecision("tool", "inspect_environment", emptyMap(), "Inspecting MEDE environment")
            }
            lower.contains("run ") -> {
                val cmd = goal.substringAfter("run ", "").trim().ifBlank { "pwd" }
                LoopDecision("tool", "execute_command", mapOf("command" to cmd), "Running allowlisted terminal command")
            }
            else -> LoopDecision("final", answer = "No cloud LLM provider active; use explicit tool verbs like 'list files', 'run pwd', 'count words: ...', 'termux status', or 'node status'.")
        }
    }
}
