package com.example.dev

import com.example.data.MayaWorkspaceManager
import com.example.github.GitHubAutonomousEngine
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

enum class MayaControlTool(
    val toolName: String,
    val riskTier: ActionRiskTier,
    val description: String
) {
    EXECUTE_COMMAND("execute_command", ActionRiskTier.INTERNAL_SAFE, "Run an allowlisted command inside MEDE terminal"),
    CREATE_FILE("create_file", ActionRiskTier.INTERNAL_SAFE, "Create a file strictly inside isolated workspace"),
    READ_FILE("read_file", ActionRiskTier.INTERNAL_SAFE, "Read a file strictly inside isolated workspace"),
    EDIT_FILE("edit_file", ActionRiskTier.INTERNAL_SAFE, "Replace or update content in an isolated workspace file"),
    DELETE_FILE("delete_file", ActionRiskTier.SENSITIVE, "Delete a workspace file or directory"),
    LIST_FILES("list_files", ActionRiskTier.INTERNAL_SAFE, "List files inside a workspace directory"),
    INSTALL_PACKAGE("install_package", ActionRiskTier.SENSITIVE, "Install a SHA-256 verified MEDE script/template package"),
    INSPECT_ENVIRONMENT("inspect_environment", ActionRiskTier.INTERNAL_SAFE, "Inspect device ABI, RAM, storage, and installed runtimes"),
    CREATE_PROJECT("create_project", ActionRiskTier.INTERNAL_SAFE, "Scaffold a new project workspace folder with manifest"),
    RUN_TESTS("run_tests", ActionRiskTier.INTERNAL_SAFE, "Run local check/test command or detect cloud test requirement"),
    INSPECT_LOGS("inspect_logs", ActionRiskTier.INTERNAL_SAFE, "Inspect recent MEDE terminal and control tool audit logs"),
    START_PROCESS("start_process", ActionRiskTier.INTERNAL_SAFE, "Execute a tracked command inside a named MEDE session"),
    STOP_PROCESS("stop_process", ActionRiskTier.INTERNAL_SAFE, "Cancel a running process inside a MEDE session"),
    CLONE_REPOSITORY("clone_repository", ActionRiskTier.SENSITIVE, "Download GitHub repository ZIP snapshot safely"),
    UPDATE_REPOSITORY("update_repository", ActionRiskTier.SENSITIVE, "Refresh repository snapshot or compare branches"),
    CREATE_BRANCH("create_branch", ActionRiskTier.SENSITIVE, "Create a new GitHub branch via REST API"),
    COMMIT_CHANGES("commit_changes", ActionRiskTier.SENSITIVE, "Commit a file modification to a GitHub branch"),
    PUSH_CHANGES("push_changes", ActionRiskTier.SENSITIVE, "Push/update a file directly onto a GitHub branch"),
    CREATE_PULL_REQUEST("create_pull_request", ActionRiskTier.EXTERNAL, "Open a GitHub Pull Request"),
    TRIGGER_CLOUD_BUILD("trigger_cloud_build", ActionRiskTier.EXTERNAL, "Dispatch GitHub Actions APK build and poll status"),
    DOWNLOAD_BUILD_ARTIFACT("download_build_artifact", ActionRiskTier.SENSITIVE, "Download & verify GitHub Actions artifact ZIP/APK")
}

data class ControlToolRequest(
    val tool: MayaControlTool,
    val args: Map<String, String> = emptyMap(),
    val timeoutMs: Long = 15_000L,
    val approvedByUser: Boolean = false
)

data class ControlToolResult(
    val callId: String = UUID.randomUUID().toString(),
    val tool: MayaControlTool,
    val success: Boolean,
    val verified: Boolean,
    val output: String,
    val error: String = "",
    val backend: String = "MEDE",
    val durationMs: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis()
)

data class ControlToolAuditEntry(
    val callId: String,
    val toolName: String,
    val riskTier: String,
    val success: Boolean,
    val verified: Boolean,
    val summary: String,
    val timestampMs: Long
)

/**
 * Maya Autonomous Control Engine — Unified programmatic tool interface (all 21 tools)
 * connecting MEDE terminal, workspace file operations, GitHub REST Git Data API,
 * and cloud build verification with strict permissions, timeouts, secret redaction,
 * and verified audit logging.
 */
class MayaAutonomousControlEngine(
    private val terminal: MedeTerminalSessionManager,
    private val packageManager: MedePackageManager,
    private val githubEngine: GitHubAutonomousEngine? = null,
    private val buildSystem: AutonomousBuildSystem? = null,
    private val nodeBridge: NodeMobileBridge? = null
) {
    private val _auditLog = MutableStateFlow<List<ControlToolAuditEntry>>(emptyList())
    val auditLog: StateFlow<List<ControlToolAuditEntry>> = _auditLog.asStateFlow()

    fun workspaceRoot(): File = terminal.rootWorkspace

    suspend fun invoke(request: ControlToolRequest): ControlToolResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()

        // Permission check: never execute SENSITIVE/EXTERNAL mutation tools without approval
        if (UniversalPermissionCenter.requiresExplicitApproval(request.tool.riskTier) && !request.approvedByUser) {
            val res = ControlToolResult(
                tool = request.tool,
                success = false,
                verified = false,
                output = "",
                error = "Blocked: '${request.tool.toolName}' (${request.tool.riskTier.label}) requires explicit user approval.",
                durationMs = System.currentTimeMillis() - started
            )
            recordAudit(res)
            return@withContext res
        }

        val timed = withTimeoutOrNull(request.timeoutMs.coerceIn(500L, 120_000L)) {
            executeToolInternal(request, started)
        }
        val finalResult = timed ?: ControlToolResult(
            tool = request.tool,
            success = false,
            verified = false,
            output = "",
            error = "Tool '${request.tool.toolName}' timed out after ${request.timeoutMs}ms.",
            durationMs = System.currentTimeMillis() - started
        )
        recordAudit(finalResult)
        finalResult
    }

    private suspend fun executeToolInternal(req: ControlToolRequest, started: Long): ControlToolResult {
        val a = req.args
        return try {
            when (req.tool) {
                MayaControlTool.EXECUTE_COMMAND,
                MayaControlTool.START_PROCESS -> {
                    val cmd = a["command"].orEmpty()
                    val sessionId = a["sessionId"] ?: terminal.activeSessionId.value
                    val rec = terminal.execute(cmd, sessionId = sessionId, timeoutMs = req.timeoutMs)
                    ControlToolResult(
                        tool = req.tool,
                        success = rec.exitCode == 0,
                        verified = rec.exitCode == 0 && !rec.timedOut && !rec.cancelled,
                        output = rec.combinedOutput,
                        error = if (rec.exitCode != 0) rec.stderr.ifBlank { "Exit code ${rec.exitCode}" } else "",
                        backend = rec.backend.label,
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.STOP_PROCESS -> {
                    val sessionId = a["sessionId"] ?: terminal.activeSessionId.value
                    val stopped = terminal.cancelSessionProcess(sessionId)
                    ControlToolResult(
                        tool = req.tool,
                        success = true,
                        verified = true,
                        output = if (stopped) "Cancelled running process in session '$sessionId'." else "No active process in session '$sessionId'.",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.CREATE_FILE -> {
                    val rel = a["path"].orEmpty()
                    val content = a["content"].orEmpty()
                    val f = terminal.resolveSafeFile(terminal.rootWorkspace, rel)
                        ?: return fail(req.tool, "Path escapes isolated workspace.", started)
                    f.parentFile?.mkdirs()
                    f.writeText(content, Charsets.UTF_8)
                    val verified = f.exists() && f.readText(Charsets.UTF_8) == content
                    ControlToolResult(
                        tool = req.tool,
                        success = verified,
                        verified = verified,
                        output = "Created $rel (${f.length()} B, sha256=${MedePackageManager.sha256Hex(f).take(12)}…)",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.READ_FILE -> {
                    val rel = a["path"].orEmpty()
                    val f = terminal.resolveSafeFile(terminal.rootWorkspace, rel)
                        ?: return fail(req.tool, "Path escapes isolated workspace.", started)
                    if (!f.exists() || f.isDirectory) return fail(req.tool, "File not found: $rel", started)
                    val text = MayaWorkspaceManager.redactSecrets(f.readText(Charsets.UTF_8)).take(16_000)
                    ControlToolResult(
                        tool = req.tool,
                        success = true,
                        verified = true,
                        output = text,
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.EDIT_FILE -> {
                    val rel = a["path"].orEmpty()
                    val target = a["target"].orEmpty()
                    val replacement = a["replacement"].orEmpty()
                    val f = terminal.resolveSafeFile(terminal.rootWorkspace, rel)
                        ?: return fail(req.tool, "Path escapes isolated workspace.", started)
                    if (!f.exists() || f.isDirectory) return fail(req.tool, "File not found: $rel", started)
                    val original = f.readText(Charsets.UTF_8)
                    if (target.isEmpty()) {
                        f.writeText(replacement, Charsets.UTF_8)
                    } else {
                        if (!original.contains(target)) return fail(req.tool, "Target text not found in $rel.", started)
                        f.writeText(original.replaceFirst(target, replacement), Charsets.UTF_8)
                    }
                    val ok = f.exists() && f.readText(Charsets.UTF_8).contains(replacement)
                    ControlToolResult(
                        tool = req.tool,
                        success = ok,
                        verified = ok,
                        output = "Edited $rel successfully.",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.DELETE_FILE -> {
                    val rel = a["path"].orEmpty()
                    val f = terminal.resolveSafeFile(terminal.rootWorkspace, rel)
                        ?: return fail(req.tool, "Path escapes isolated workspace.", started)
                    if (f.canonicalFile == terminal.rootWorkspace.canonicalFile) {
                        return fail(req.tool, "Refusing to delete workspace root.", started)
                    }
                    if (!f.exists()) return fail(req.tool, "Path not found: $rel", started)
                    val deleted = f.deleteRecursively()
                    ControlToolResult(
                        tool = req.tool,
                        success = deleted,
                        verified = deleted && !f.exists(),
                        output = if (deleted) "Deleted $rel." else "Failed to delete $rel.",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.LIST_FILES -> {
                    val rel = a["path"].orEmpty().ifBlank { "." }
                    val d = terminal.resolveSafeFile(terminal.rootWorkspace, rel)
                        ?: return fail(req.tool, "Path escapes isolated workspace.", started)
                    if (!d.exists()) return fail(req.tool, "Directory not found: $rel", started)
                    val items = d.listFiles().orEmpty().sortedBy { it.name.lowercase() }
                    val out = items.joinToString("\n") { if (it.isDirectory) "${it.name}/" else "${it.name} (${it.length()} B)" }
                        .ifBlank { "(empty)" }
                    ControlToolResult(tool = req.tool, success = true, verified = true, output = out, durationMs = System.currentTimeMillis() - started)
                }

                MayaControlTool.INSTALL_PACKAGE -> {
                    val url = a["url"].orEmpty()
                    val sha = a["sha256"].orEmpty()
                    val id = a["packageId"].orEmpty()
                    val version = a["version"].orEmpty().ifBlank { "1.0.0" }
                    val res = packageManager.installPackageFromUrl(
                        packageId = id,
                        name = a["name"].orEmpty().ifBlank { id },
                        version = version,
                        type = MedePackageType.SCRIPT_BUNDLE,
                        downloadUrl = url,
                        expectedSha256 = sha
                    )
                    ControlToolResult(
                        tool = req.tool,
                        success = res.success,
                        verified = res.success && res.verifiedSha256.isNotBlank(),
                        output = res.message,
                        error = if (!res.success) res.message else "",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.INSPECT_ENVIRONMENT -> {
                    val report = packageManager.runInitialSetup()
                    val termuxInfo = TermuxBootstrapCatalog.buildCompatibilityReport().summary
                    val nodeInfo = nodeBridge?.getStatus()?.let { "${it.activeBackend.label} (${it.engineVersion})" }
                        ?: "NodeMobileBridge not attached"
                    ControlToolResult(
                        tool = req.tool,
                        success = report.workspaceVerified && report.readWriteProbePassed,
                        verified = report.readWriteProbePassed && report.sha256ProbePassed,
                        output = "${report.summary}\nTermux: $termuxInfo\nNode: $nodeInfo",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.CREATE_PROJECT -> {
                    val name = a["name"].orEmpty().trim().replace(Regex("[^A-Za-z0-9._\\-]"), "_")
                    if (name.isBlank()) return fail(req.tool, "Project name required.", started)
                    val dir = terminal.resolveSafeFile(terminal.rootWorkspace, name)
                        ?: return fail(req.tool, "Invalid project path.", started)
                    dir.mkdirs()
                    File(dir, "src").mkdirs()
                    File(dir, "tests").mkdirs()
                    val readme = File(dir, "README.md")
                    if (!readme.exists()) readme.writeText("# $name\nCreated by Maya MEDE Autonomous Control Engine.\n")
                    ControlToolResult(
                        tool = req.tool,
                        success = dir.isDirectory && readme.exists(),
                        verified = readme.exists(),
                        output = "Scaffolded project '$name' at ${dir.relativeTo(terminal.rootWorkspace).path}",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.RUN_TESTS -> {
                    val cmd = a["command"].orEmpty().ifBlank { "pkg doctor" }
                    val rec = terminal.execute(cmd, timeoutMs = req.timeoutMs)
                    ControlToolResult(
                        tool = req.tool,
                        success = rec.exitCode == 0,
                        verified = rec.exitCode == 0 && !rec.timedOut,
                        output = rec.combinedOutput,
                        error = if (rec.exitCode != 0) rec.stderr else "",
                        backend = rec.backend.label,
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.INSPECT_LOGS -> {
                    val entries = _auditLog.value.takeLast(15).joinToString("\n") { e ->
                        "[${if (e.success) "OK" else "FAIL"}] ${e.toolName} (${e.riskTier}) — ${e.summary}"
                    }.ifBlank { "(no audit logs yet)" }
                    ControlToolResult(tool = req.tool, success = true, verified = true, output = entries, durationMs = System.currentTimeMillis() - started)
                }

                MayaControlTool.CLONE_REPOSITORY,
                MayaControlTool.UPDATE_REPOSITORY -> {
                    val gh = githubEngine ?: return fail(req.tool, "GitHub engine not wired.", started)
                    val repo = a["repo"].orEmpty()
                    val ref = a["ref"].orEmpty().ifBlank { "HEAD" }
                    val dl = gh.downloadRepositoryZipball(repo, ref)
                    if (dl.isSuccess) {
                        val info = dl.getOrThrow()
                        ControlToolResult(
                            tool = req.tool,
                            success = true,
                            verified = info.sha256.length == 64 && info.extractedFileCount > 0,
                            output = "${info.mode}: ${info.fullName}@${info.ref} (${info.extractedFileCount} files, sha256=${info.sha256.take(12)}…)",
                            backend = "GitHub REST Zipball (snapshot)",
                            durationMs = System.currentTimeMillis() - started
                        )
                    } else fail(req.tool, dl.exceptionOrNull()?.message ?: "Download failed.", started)
                }

                MayaControlTool.CREATE_BRANCH -> {
                    val gh = githubEngine ?: return fail(req.tool, "GitHub engine not wired.", started)
                    val res = gh.createBranch(a["repo"].orEmpty(), a["branch"].orEmpty(), a["base"].orEmpty().ifBlank { "main" })
                    if (res.isSuccess) {
                        val b = res.getOrThrow()
                        ControlToolResult(tool = req.tool, success = true, verified = true, output = "Created branch '${b.branch}' on ${b.fullName} (sha=${b.sha.take(8)}).", backend = "GitHub REST API", durationMs = System.currentTimeMillis() - started)
                    } else fail(req.tool, res.exceptionOrNull()?.message ?: "Branch creation failed.", started)
                }

                MayaControlTool.COMMIT_CHANGES,
                MayaControlTool.PUSH_CHANGES -> {
                    val gh = githubEngine ?: return fail(req.tool, "GitHub engine not wired.", started)
                    val res = gh.commitFileChange(
                        repoInput = a["repo"].orEmpty(),
                        branch = a["branch"].orEmpty().ifBlank { "main" },
                        filePath = a["path"].orEmpty(),
                        newContent = a["content"].orEmpty(),
                        commitMessage = a["message"].orEmpty()
                    )
                    if (res.isSuccess) {
                        val c = res.getOrThrow()
                        ControlToolResult(tool = req.tool, success = true, verified = c.commitSha.isNotBlank(), output = "Committed ${c.path} to ${c.fullName}@${c.branch} (${c.commitSha.take(8)}).", backend = "GitHub REST API", durationMs = System.currentTimeMillis() - started)
                    } else fail(req.tool, res.exceptionOrNull()?.message ?: "Commit/push failed.", started)
                }

                MayaControlTool.CREATE_PULL_REQUEST -> {
                    val gh = githubEngine ?: return fail(req.tool, "GitHub engine not wired.", started)
                    val res = gh.createPullRequest(
                        repoInput = a["repo"].orEmpty(),
                        title = a["title"].orEmpty(),
                        headBranch = a["head"].orEmpty(),
                        baseBranch = a["base"].orEmpty().ifBlank { "main" },
                        bodyText = a["body"].orEmpty()
                    )
                    if (res.isSuccess) {
                        val pr = res.getOrThrow()
                        ControlToolResult(tool = req.tool, success = true, verified = pr.number > 0, output = "Opened PR #${pr.number}: ${pr.title} (${pr.htmlUrl})", backend = "GitHub REST API", durationMs = System.currentTimeMillis() - started)
                    } else fail(req.tool, res.exceptionOrNull()?.message ?: "PR creation failed.", started)
                }

                MayaControlTool.TRIGGER_CLOUD_BUILD -> {
                    val bs = buildSystem ?: return fail(req.tool, "Cloud build system not wired.", started)
                    val res = bs.triggerAndVerifyCloudBuild(
                        repoFullName = a["repo"].orEmpty(),
                        workflowFile = a["workflow"].orEmpty().ifBlank { "build-apk.yml" },
                        branch = a["branch"].orEmpty().ifBlank { "main" },
                        maxPollAttempts = a["polls"]?.toIntOrNull() ?: 3,
                        pollIntervalMs = a["pollMs"]?.toLongOrNull() ?: 2_000L
                    )
                    ControlToolResult(
                        tool = req.tool,
                        success = res.success,
                        verified = res.success && res.apkSha256.isNotBlank(),
                        output = res.message,
                        error = if (!res.success) res.message else "",
                        backend = "GitHub Actions Cloud Worker",
                        durationMs = System.currentTimeMillis() - started
                    )
                }

                MayaControlTool.DOWNLOAD_BUILD_ARTIFACT -> {
                    val gh = githubEngine ?: return fail(req.tool, "GitHub engine not wired.", started)
                    val artifactId = a["artifactId"]?.toLongOrNull()
                        ?: return fail(req.tool, "Valid numeric artifactId required.", started)
                    val res = gh.downloadArtifactZipAndExtract(a["repo"].orEmpty(), artifactId)
                    if (res.isSuccess) {
                        val d = res.getOrThrow()
                        ControlToolResult(
                            tool = req.tool,
                            success = true,
                            verified = d.zipSha256.length == 64,
                            output = "Artifact #${d.artifactId} extracted (${d.extractedFiles.size} files, apk=${d.apkPath != null}, sha256=${d.apkSha256.ifBlank { d.zipSha256 }.take(12)}…)",
                            backend = "GitHub REST Artifacts API",
                            durationMs = System.currentTimeMillis() - started
                        )
                    } else fail(req.tool, res.exceptionOrNull()?.message ?: "Artifact download failed.", started)
                }
            }
        } catch (err: Exception) {
            fail(req.tool, MayaWorkspaceManager.redactSecrets(err.message ?: "Unexpected tool error"), started)
        }
    }

    private fun fail(tool: MayaControlTool, message: String, started: Long) = ControlToolResult(
        tool = tool,
        success = false,
        verified = false,
        output = "",
        error = MayaWorkspaceManager.redactSecrets(message),
        durationMs = System.currentTimeMillis() - started
    )

    private fun recordAudit(res: ControlToolResult) {
        val entry = ControlToolAuditEntry(
            callId = res.callId,
            toolName = res.tool.toolName,
            riskTier = res.tool.riskTier.name,
            success = res.success,
            verified = res.verified,
            summary = MayaWorkspaceManager.redactSecrets(
                if (res.success) res.output else res.error
            ).take(140),
            timestampMs = res.timestampMs
        )
        _auditLog.update { (it + entry).takeLast(200) }
    }
}
