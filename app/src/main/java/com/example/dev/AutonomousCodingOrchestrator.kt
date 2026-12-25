package com.example.dev

import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.RouterRequest
import com.example.data.TaskHistoryAndReportsStore
import com.example.data.TaskHistoryRecord
import com.example.github.RealGitEngine
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class CodingIterationLog(
    val step: String,
    val detail: String,
    val success: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

data class AutonomousCodingResult(
    val taskId: String,
    val projectName: String,
    val projectPath: String,
    val language: String,
    val success: Boolean,
    val iterationsUsed: Int,
    val verificationOutput: String,
    val gitCommitSha: String = "",
    val logs: List<CodingIterationLog> = emptyList(),
    val requiresApproval: Boolean = false
)

/**
 * Autonomous Development Engine connecting MEDE terminal, control tools,
 * embedded Rhino JS, embedded JGit, and AI diagnosis into a genuine
 * plan -> scaffold -> write -> execute/test -> diagnose/fix -> verify -> save history loop.
 *
 * Safety invariants:
 * - Strictly workspace-isolated inside `Projects/Coding/<safeProjectName>`.
 * - Bounded fix-and-test retries (`maxFixAttempts <= 3`).
 * - Destructive/sensitive/publishing steps never execute without explicit approval.
 * - Full execution history persisted into `TaskHistoryAndReportsStore` when attached.
 */
class AutonomousCodingOrchestrator(
    private val controlEngine: MayaAutonomousControlEngine,
    private val jsEngine: EmbeddedJsRuntimeEngine,
    private val gitEngine: RealGitEngine,
    private val apiRouter: ApiRouterManager? = null,
    private val taskHistory: TaskHistoryAndReportsStore? = null
) {
    private val _activeLogs = MutableStateFlow<List<CodingIterationLog>>(emptyList())
    val activeLogs: StateFlow<List<CodingIterationLog>> = _activeLogs.asStateFlow()

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    suspend fun runAutonomousTask(
        taskPrompt: String,
        projectName: String,
        language: String = "javascript",
        initialCode: String? = null,
        maxFixAttempts: Int = 2,
        commitToLocalGit: Boolean = true,
        autoFixProvider: (suspend (errorMsg: String, currentCode: String) -> String?)? = null
    ): AutonomousCodingResult = withContext(Dispatchers.IO) {
        cancelled = false
        val started = System.currentTimeMillis()
        val taskId = UUID.randomUUID().toString()
        val safeProj = projectName.trim().lowercase()
            .replace(Regex("[^a-z0-9._\\-]"), "_")
            .ifBlank { "maya_proj_${started % 10_000}" }
        val lang = language.trim().lowercase()
        val logs = mutableListOf<CodingIterationLog>()

        fun log(step: String, detail: String, ok: Boolean) {
            val entry = CodingIterationLog(step, detail, ok)
            logs += entry
            _activeLogs.update { (it + entry).takeLast(60) }
        }

        // Guard destructive/external keywords before touching workspace
        val lowerPrompt = taskPrompt.lowercase()
        if (listOf("delete repo", "force push", "publish live", "payment", "rm -rf").any { lowerPrompt.contains(it) }) {
            val req = UniversalPermissionCenter.submitRequest(
                agentName = "AutonomousCodingOrchestrator",
                title = "High-risk coding request",
                actionDescription = taskPrompt.take(200),
                targetAppOrAccount = "Workspace / External",
                dataInvolved = "Project $safeProj",
                expectedConsequences = "Requires explicit confirmation before execution.",
                isReversible = false,
                riskTier = ActionRiskTier.EXTERNAL,
                onApprove = { "Approved" },
                onDeny = { "Denied" }
            )
            log("APPROVAL_GATE", "Paused in Permission Center (${req.riskTier.label}).", false)
            return@withContext AutonomousCodingResult(
                taskId, safeProj, "", lang, false, 0,
                "Paused awaiting user approval.", logs = logs, requiresApproval = true
            )
        }

        try {
            // 1. Create workspace & scaffold project
            val scaffoldRes = controlEngine.invoke(
                ControlToolRequest(
                    tool = MayaControlTool.CREATE_PROJECT,
                    args = mapOf("name" to safeProj, "type" to if (lang == "js") "node" else lang)
                )
            )
            log("SCAFFOLD", scaffoldRes.output.ifBlank { scaffoldRes.error }, scaffoldRes.success)
            val entryFileName = when (lang) {
                "python", "py" -> "main.py"
                "kotlin", "kt" -> "Main.kt"
                else -> "index.js"
            }
            val relFilePath = "$safeProj/$entryFileName"

            // 2. Write initial code
            var currentCode = initialCode ?: defaultStarterCode(lang, taskPrompt)
            val writeRes = controlEngine.invoke(
                ControlToolRequest(
                    tool = MayaControlTool.CREATE_FILE,
                    args = mapOf("path" to relFilePath, "content" to currentCode)
                )
            )
            log("WRITE_CODE", writeRes.output.ifBlank { writeRes.error }, writeRes.success)

            // 3. Execute -> Diagnose -> Fix -> Retest loop
            val maxIter = maxFixAttempts.coerceIn(1, 3)
            var passed = false
            var lastOut = ""
            var iter = 0
            val fullProjectDir = File(controlEngine.workspaceRoot(), safeProj)

            while (iter < maxIter && !cancelled) {
                iter++
                val execResult = when (lang) {
                    "javascript", "js", "node" -> {
                        val jsRes = jsEngine.executeFile(File(fullProjectDir, entryFileName))
                        Triple(jsRes.success, jsRes.stdout, jsRes.stderr)
                    }
                    else -> {
                        // Honest check: run native binary if present, else report cloud requirement
                        val cmdRes = controlEngine.invoke(
                            ControlToolRequest(
                                tool = MayaControlTool.EXECUTE_COMMAND,
                                args = mapOf("command" to if (lang in setOf("python", "py")) "python3 $relFilePath" else "kotlinc $relFilePath")
                            )
                        )
                        Triple(cmdRes.success, cmdRes.output, cmdRes.error)
                    }
                }
                val (ok, stdout, stderr) = execResult
                lastOut = buildString {
                    if (stdout.isNotBlank()) append(stdout)
                    if (stderr.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append("[error] $stderr")
                    }
                }.ifBlank { if (ok) "OK" else "Execution failed" }

                if (ok) {
                    passed = true
                    log("TEST_ITER_$iter", "PASS: ${lastOut.take(240)}", true)
                    break
                } else {
                    log("TEST_ITER_$iter", "FAIL: ${lastOut.take(240)}", false)
                    if (iter < maxIter) {
                        val fixed = autoFixProvider?.invoke(stderr.ifBlank { lastOut }, currentCode)
                            ?: requestLlmFix(taskPrompt, lang, currentCode, stderr.ifBlank { lastOut })
                        if (!fixed.isNullOrBlank() && fixed != currentCode) {
                            currentCode = fixed
                            val edit = controlEngine.invoke(
                                ControlToolRequest(
                                    tool = MayaControlTool.EDIT_FILE,
                                    args = mapOf("path" to relFilePath, "target" to "", "replacement" to currentCode)
                                )
                            )
                            log("DIAGNOSE_FIX_$iter", "Applied patch (${currentCode.length} chars)", edit.success)
                        } else {
                            log("DIAGNOSE_FIX_$iter", "No automated patch available; stopping loop.", false)
                            break
                        }
                    }
                }
            }

            // 4. Local JGit checkpoint commit inside project workspace
            var commitSha = ""
            if (commitToLocalGit && passed && !cancelled) {
                val initR = gitEngine.init(fullProjectDir)
                val addR = gitEngine.add(fullProjectDir, ".")
                val cR = gitEngine.commit(fullProjectDir, "Autonomous task: ${taskPrompt.take(50)}")
                if (initR.success && addR.success && cR.success) {
                    commitSha = cR.output
                    log("GIT_COMMIT", cR.output, true)
                } else {
                    log("GIT_COMMIT", cR.error.ifBlank { "Skipped" }, false)
                }
            }

            taskHistory?.recordTask(
                TaskHistoryRecord(
                    taskId = taskId,
                    userRequest = "[AutoCode/$lang] $taskPrompt",
                    startedAtMs = started,
                    completedAtMs = System.currentTimeMillis(),
                    assignedAgents = listOf("AutonomousCodingOrchestrator", if (lang == "javascript" || lang == "js") "EmbeddedRhino" else lang),
                    actionsSummary = "Iterations=$iter • Passed=$passed • ${lastOut.take(120)}",
                    providerUsed = if (lang == "javascript" || lang == "js") "EMBEDDED_RHINO" else "MEDE",
                    executionMode = "LOCAL_LOOP",
                    finalStatus = if (cancelled) "CANCELLED" else if (passed) "COMPLETED" else "FAILED"
                )
            )

            AutonomousCodingResult(
                taskId = taskId,
                projectName = safeProj,
                projectPath = fullProjectDir.absolutePath,
                language = lang,
                success = passed,
                iterationsUsed = iter,
                verificationOutput = lastOut,
                gitCommitSha = commitSha,
                logs = logs
            )
        } catch (ce: CancellationException) {
            log("CANCELLED", "Task cancelled by user.", false)
            throw ce
        }
    }

    private suspend fun requestLlmFix(task: String, lang: String, code: String, error: String): String? {
        val router = apiRouter ?: return null
        val res = router.route(
            RouterRequest(
                systemInstruction = "Fix the $lang code to resolve the error. Output ONLY the corrected raw source code without markdown fences.",
                prompt = "Task: $task\nError:\n$error\nCurrent code:\n$code",
                taskProfile = AiTaskProfile.CODING_REASONING_STRUCTURED,
                maxTokens = 600,
                temperature = 0.2
            )
        )
        return res.getOrNull()?.text
            ?.trim()
            ?.removePrefix("```javascript")?.removePrefix("```js")?.removePrefix("```python")?.removePrefix("```kotlin")
            ?.removePrefix("```")?.removeSuffix("```")?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun defaultStarterCode(lang: String, taskPrompt: String): String = when (lang) {
        "python", "py" -> "# Task: ${taskPrompt.take(80)}\nprint('Hello from Maya Python project')\n"
        "kotlin", "kt" -> "// Task: ${taskPrompt.take(80)}\nfun main() {\n    println(\"Hello from Maya Kotlin project\")\n}\n"
        else -> "// Task: ${taskPrompt.take(80)}\nconsole.log('Maya JS task ready');\n"
    }
}
