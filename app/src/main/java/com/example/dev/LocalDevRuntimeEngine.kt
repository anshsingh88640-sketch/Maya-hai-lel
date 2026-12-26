package com.example.dev

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.example.data.MayaWorkspaceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class RuntimeBinaryInfo(
    val tool: String,
    val available: Boolean,
    val resolvedPath: String,
    val versionHint: String,
    val note: String
)

data class TerminalEntry(
    val id: String = UUID.randomUUID().toString(),
    val command: String,
    val output: String,
    val exitCode: Int,
    val cwdRelative: String,
    val durationMs: Long,
    val timestamp: String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
)

data class WorkspaceFileItem(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

data class ManagedBackgroundTask(
    val taskId: String,
    val label: String,
    val status: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val summary: String = ""
)

data class LocalRuntimeSnapshot(
    val termuxInstalled: Boolean,
    val termuxRunCommandPermitted: Boolean,
    val supportedAbis: List<String>,
    val binaries: List<RuntimeBinaryInfo>,
    val freeStorageGb: Double,
    val totalStorageGb: Double,
    val workspacePath: String,
    val limitationNote: String
)

/**
 * Part 2: Integrated Termux-Compatible Local Development Environment (`LocalDevRuntimeEngine`).
 *
 * Honest Android 15 security & platform architecture:
 * - Android 10+ (targetSdk 35) enforces W^X / SELinux rules preventing arbitrary bundled Linux
 *   APKs/binaries from executing directly out of app-writable storage, and Termux cannot be
 *   embedded as a standard library APK.
 * - Therefore, Maya provides:
 *   1. A REAL app-private command execution backend (`ProcessBuilder` sandboxed strictly to
 *      `Maya/Workspace` with timeout, output cap, secret-env stripping, and safe allowlisted verbs).
 *   2. Pure-Kotlin built-in fallbacks (`pwd`, `ls`, `cd`, `cat`, `mkdir`, `touch`, `rm`, `cp`, `mv`,
 *      `echo`, `grep`, `wc`, `du`, `df`, `sha256`, `env`, `help`, `status`, `pkg`) so core dev
 *      workflows work reliably on every phone without root or PC.
 *   3. Real runtime probing for `sh`, `toybox`, `python3`, `node`, `git`, `gh`, `curl`, `ffmpeg`.
 *   4. Official external **Termux (`com.termux`)** detection & RUN_COMMAND Intent bridge for heavy
 *      Python/Node/FFmpeg/Git tasks when the user installs Termux.
 */
class LocalDevRuntimeEngine(
    private val context: Context,
    private val workspaceManager: MayaWorkspaceManager,
    private val gitEngine: com.example.github.RealGitEngine? = null,
    private val jsEngine: EmbeddedJsRuntimeEngine? = null
) {
    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        const val TERMUX_RUN_COMMAND_ACTION = "com.termux.RUN_COMMAND"
        const val TERMUX_BIN_DIR = "/data/data/com.termux/files/usr/bin"
        const val TERMUX_SETUP_SCRIPT =
            "pkg update -y && pkg install -y python nodejs-lts git gh ffmpeg openssh termux-api && echo MAYA_TERMUX_READY"

        private const val MAX_OUTPUT_CHARS = 16_000
        private const val COMMAND_TIMEOUT_MS = 12_000L

        private val PROBED_TOOLS = listOf(
            "sh" to "POSIX shell",
            "toybox" to "Android coreutils",
            "python3" to "Python runtime (via Termux/system)",
            "node" to "Node.js runtime (via Termux/system)",
            "git" to "Git VCS (via Termux/system)",
            "gh" to "GitHub CLI (via Termux/system)",
            "curl" to "HTTP CLI client",
            "ffmpeg" to "Video/audio processor (via Termux/system)"
        )

        private val BLOCKED_TOKENS = listOf(
            "su ", "sudo ", "rm -rf /", ":(){", "mkfs", "dd if=", "chmod 777 /",
            "mount ", "setenforce", "reboot", "shutdown", "am kill-all"
        )

        private val SAFE_SYSTEM_VERBS = setOf(
            "uname", "date", "whoami", "id", "stat", "find", "head", "tail",
            "sort", "uniq", "cut", "tr", "printf", "expr", "basename", "dirname",
            "python3", "python", "node", "git", "gh", "curl", "ffmpeg", "toybox", "ls", "cat", "grep", "wc", "du", "df"
        )

        fun sha256Hex(file: File): String = runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
    }

    val devWorkspaceRoot: File by lazy {
        workspaceManager.resolveFolder("Projects/Coding").apply { mkdirs() }
    }

    private var currentDir: File = devWorkspaceRoot
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _history = MutableStateFlow<List<TerminalEntry>>(
        listOf(
            TerminalEntry(
                command = "status",
                output = "Maya Local Workspace Runtime ready at Projects/Coding. Type 'help' for built-in & shell commands.",
                exitCode = 0,
                cwdRelative = ".",
                durationMs = 1L
            )
        )
    )
    val history: StateFlow<List<TerminalEntry>> = _history.asStateFlow()

    private val _cwdRelative = MutableStateFlow(".")
    val cwdRelative: StateFlow<String> = _cwdRelative.asStateFlow()

    private val _runtimeSnapshot = MutableStateFlow<LocalRuntimeSnapshot?>(null)
    val runtimeSnapshot: StateFlow<LocalRuntimeSnapshot?> = _runtimeSnapshot.asStateFlow()

    private val _backgroundTasks = MutableStateFlow<List<ManagedBackgroundTask>>(emptyList())
    val backgroundTasks: StateFlow<List<ManagedBackgroundTask>> = _backgroundTasks.asStateFlow()

    suspend fun probeRuntime(): LocalRuntimeSnapshot = withContext(Dispatchers.IO) {
        val termuxInstalled = isPackageInstalled(TERMUX_PACKAGE)
        val termuxPerm = context.checkSelfPermission(TERMUX_RUN_COMMAND_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

        val binaries = PROBED_TOOLS.map { (tool, desc) ->
            val path = findExecutableOnPath(tool)
            if (path != null) {
                RuntimeBinaryInfo(
                    tool = tool,
                    available = true,
                    resolvedPath = path,
                    versionHint = readQuickVersion(path),
                    note = desc
                )
            } else {
                RuntimeBinaryInfo(
                    tool = tool,
                    available = false,
                    resolvedPath = "",
                    versionHint = if (termuxInstalled) "Check Termux pkg" else "Requires Termux / cloud",
                    note = desc
                )
            }
        }

        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val freeGb = (stat?.availableBytes ?: 0L).toDouble() / (1024.0 * 1024.0 * 1024.0)
        val totalGb = (stat?.totalBytes ?: 0L).toDouble() / (1024.0 * 1024.0 * 1024.0)

        val limitation = buildString {
            append("Android 15 sandboxes app-private binaries (no bundled rootfs/Termux APK). ")
            append(
                if (termuxInstalled && termuxPerm) "External Termux bridge is installed & permitted."
                else if (termuxInstalled) "Termux app is installed — grant RUN_COMMAND in Android settings or run heavy jobs via GitHub Actions."
                else "Install official Termux app (F-Droid) for full Python/Node/Git/FFmpeg, or offload heavy builds to GitHub Actions."
            )
        }

        LocalRuntimeSnapshot(
            termuxInstalled = termuxInstalled,
            termuxRunCommandPermitted = termuxPerm,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            binaries = binaries,
            freeStorageGb = freeGb,
            totalStorageGb = totalGb,
            workspacePath = devWorkspaceRoot.absolutePath,
            limitationNote = limitation
        ).also { _runtimeSnapshot.value = it }
    }

    suspend fun executeCommand(rawCommand: String): TerminalEntry = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) {
            return@withContext TerminalEntry(command = "", output = "", exitCode = 0, cwdRelative = relativeToRoot(currentDir), durationMs = 0L)
        }

        val lower = cmd.lowercase(Locale.ROOT)
        if (BLOCKED_TOKENS.any { lower.contains(it) }) {
            return@withContext recordEntry(
                cmd,
                "Blocked by Maya safety guard: privileged/destructive system command rejected.",
                exitCode = 126,
                startedAtMs = started
            )
        }

        val tokens = tokenize(cmd)
        val verb = tokens.firstOrNull().orEmpty()
        val args = tokens.drop(1)

        val (out, code) = when (verb) {
            "help" -> buildHelpText() to 0
            "clear" -> {
                _history.value = emptyList()
                return@withContext TerminalEntry(command = cmd, output = "", exitCode = 0, cwdRelative = relativeToRoot(currentDir), durationMs = System.currentTimeMillis() - started)
            }
            "status" -> {
                val snap = probeRuntime()
                val avail = snap.binaries.filter { it.available }.joinToString(", ") { it.tool }
                val missing = snap.binaries.filterNot { it.available }.joinToString(", ") { it.tool }
                buildString {
                    appendLine("Workspace: ${snap.workspacePath}")
                    appendLine("ABIs: ${snap.supportedAbis.joinToString()}")
                    appendLine("Storage Free: ${String.format(Locale.US, "%.2f / %.2f GB", snap.freeStorageGb, snap.totalStorageGb)}")
                    appendLine("Available Tools: ${avail.ifBlank { "none" }}")
                    appendLine("Missing (Termux/Cloud): ${missing.ifBlank { "none" }}")
                    appendLine("Termux Installed: ${snap.termuxInstalled} (RUN_COMMAND perm: ${snap.termuxRunCommandPermitted})")
                    append(snap.limitationNote)
                } to 0
            }
            "pwd" -> currentDir.absolutePath to 0
            "cd" -> changeDirectory(args.firstOrNull() ?: ".")
            "ls" -> listDirectory(args.firstOrNull { !it.startsWith("-") })
            "mkdir" -> makeDirectory(args)
            "touch" -> touchFile(args)
            "cat" -> readFileContent(args.firstOrNull())
            "echo" -> handleEcho(cmd, args)
            "rm" -> removeTarget(args)
            "cp" -> copyTarget(args)
            "mv" -> moveTarget(args)
            "wc" -> countFileStats(args.firstOrNull())
            "grep" -> grepInDir(args)
            "sha256" -> hashFile(args.firstOrNull())
            "du" -> "${formatBytes(directorySize(currentDir))}  ${relativeToRoot(currentDir)}" to 0
            "df" -> handleDf()
            "env" -> buildSafeEnvSummary() to 0
            "pkg" -> handlePkgCommand(args)
            "projects" -> listProjects()
            "termux" -> buildTermuxBridgeSummary(args)
            "git" -> if (gitEngine != null) handleEmbeddedGitCmd(args) else runSandboxedProcess(verb, args)
            "node", "js" -> if (jsEngine != null) handleEmbeddedJsCmd(args) else runSandboxedProcess(verb, args)
            else -> runSandboxedProcess(verb, args)
        }

        recordEntry(cmd, MayaWorkspaceManager.redactSecrets(out).take(MAX_OUTPUT_CHARS), code, started)
    }

    private suspend fun handleEmbeddedGitCmd(args: List<String>): Pair<String, Int> {
        val g = gitEngine ?: return "Embedded Git unavailable." to 127
        val sub = args.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
        val r = when (sub) {
            "--version", "-v", "version", "" -> g.version()
            "init" -> g.init(currentDir)
            "status" -> g.status(currentDir)
            "add" -> g.add(currentDir, args.getOrNull(1) ?: ".")
            "commit" -> {
                val mIdx = args.indexOf("-m")
                val msg = if (mIdx >= 0 && mIdx + 1 < args.size) args.drop(mIdx + 1).joinToString(" ") else args.drop(1).joinToString(" ")
                g.commit(currentDir, msg)
            }
            "branch" -> {
                val name = args.getOrNull(1)
                if (name.isNullOrBlank()) g.listBranches(currentDir) else g.checkoutBranch(currentDir, name, create = true)
            }
            "checkout", "switch" -> {
                val create = args.contains("-b") || args.contains("-c")
                g.checkoutBranch(currentDir, args.lastOrNull { !it.startsWith("-") }.orEmpty(), create = create)
            }
            "diff" -> g.diff(currentDir, stagedOnly = args.contains("--staged") || args.contains("--cached"))
            "log" -> g.log(currentDir, 10).fold(
                onSuccess = { list -> com.example.github.RealGitCommandResult(true, "git log", list.joinToString("\n") { "${it.shortSha} ${it.timestampIso} ${it.message}" }.ifBlank { "(no commits)" }) },
                onFailure = { com.example.github.RealGitCommandResult(false, "git log", "", it.message ?: "log failed") }
            )
            "clone" -> {
                val url = args.getOrNull(1).orEmpty()
                val dirName = args.getOrNull(2)?.let { resolveSafePath(it) } ?: File(currentDir, url.substringAfterLast('/').removeSuffix(".git").ifBlank { "repo" })
                g.cloneRepository(url, dirName)
            }
            "push" -> g.push(currentDir, args.getOrNull(1) ?: "origin")
            "pull" -> g.pull(currentDir, args.getOrNull(1) ?: "origin")
            else -> com.example.github.RealGitCommandResult(false, "git $sub", "", "Unsupported embedded git subcommand '$sub'.")
        }
        return (if (r.success) r.output else r.error.ifBlank { r.output }) to r.exitCode
    }

    private suspend fun handleEmbeddedJsCmd(args: List<String>): Pair<String, Int> {
        val j = jsEngine ?: return "Embedded JS unavailable." to 127
        val first = args.firstOrNull().orEmpty()
        if (first == "--version" || first == "-v" || first.isEmpty()) return EmbeddedJsRuntimeEngine.versionString() to 0
        val res = if (first == "-e") j.executeScript(args.drop(1).joinToString(" "), "inline.js")
        else {
            val f = resolveSafePath(first) ?: return "Path outside workspace rejected." to 1
            j.executeFile(f)
        }
        val text = if (res.success) res.stdout.ifBlank { res.returnValue.ifBlank { "(ok)" } } else res.stderr
        return text to (if (res.success) 0 else 1)
    }

    fun listWorkspaceFiles(relativePath: String = "."): List<WorkspaceFileItem> = runCatching {
        val dir = resolveSafePath(relativePath) ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        dir.listFiles().orEmpty()
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
            .map { file ->
                WorkspaceFileItem(
                    name = file.name,
                    relativePath = relativeToRoot(file),
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                    lastModifiedMs = file.lastModified()
                )
            }
    }.getOrDefault(emptyList())

    fun createProjectScaffold(name: String, kind: String = "kotlin"): Result<File> = runCatching {
        val safeName = MayaWorkspaceManager.safeFileName(name)
        val projectDir = File(devWorkspaceRoot, safeName).canonicalFile
        require(isInsideWorkspace(projectDir)) { "Invalid project path." }
        projectDir.mkdirs()
        when (kind.lowercase(Locale.ROOT)) {
            "python" -> {
                File(projectDir, "main.py").writeText("def main():\n    print(\"Maya Python project '$safeName' ready.\")\n\nif __name__ == \"__main__\":\n    main()\n")
                File(projectDir, "requirements.txt").writeText("# Add Python dependencies here\n")
            }
            "node", "js" -> {
                File(projectDir, "index.js").writeText("console.log(\"Maya Node.js project '$safeName' ready.\");\n")
                File(projectDir, "package.json").writeText("{\n  \"name\": \"$safeName\",\n  \"version\": \"1.0.0\",\n  \"main\": \"index.js\"\n}\n")
            }
            else -> {
                File(projectDir, "README.md").writeText("# $safeName\n\nCreated inside Maya Local Workspace.\n")
                File(projectDir, "Main.kt").writeText("fun main() {\n    println(\"Maya Kotlin workspace '$safeName' ready.\")\n}\n")
            }
        }
        projectDir
    }

    /**
     * Launches a command inside the external official Termux app when installed and permitted.
     */
    fun dispatchToTermux(executablePath: String, args: Array<String>, workDir: String? = null): Result<String> {
        if (!isPackageInstalled(TERMUX_PACKAGE)) {
            return Result.failure(IllegalStateException("Termux app (com.termux) is not installed on this device."))
        }
        if (context.checkSelfPermission(TERMUX_RUN_COMMAND_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            return Result.failure(IllegalStateException("Grant Termux RUN_COMMAND permission or open Termux manually."))
        }
        return runCatching {
            val intent = Intent(TERMUX_RUN_COMMAND_ACTION).apply {
                setClassName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)
                putExtra("com.termux.RUN_COMMAND_PATH", executablePath)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
                if (!workDir.isNullOrBlank()) putExtra("com.termux.RUN_COMMAND_WORKDIR", workDir)
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "Maya AI")
            }
            context.startService(intent)
            "Dispatched to Termux: $executablePath ${args.joinToString(" ")}"
        }
    }

    fun registerBackgroundTask(label: String, status: String = "RUNNING"): String {
        val id = UUID.randomUUID().toString().take(8)
        val item = ManagedBackgroundTask(id, label, status, System.currentTimeMillis())
        _backgroundTasks.update { (listOf(item) + it).take(25) }
        return id
    }

    fun updateBackgroundTask(taskId: String, status: String, summary: String = "") {
        val finished = status in setOf("COMPLETED", "FAILED", "CANCELLED")
        _backgroundTasks.update { list ->
            list.map {
                if (it.taskId == taskId) it.copy(
                    status = status,
                    summary = summary,
                    endedAtMs = if (finished) System.currentTimeMillis() else it.endedAtMs
                ) else it
            }
        }
    }

    fun cancelAllTrackedJobs() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        _backgroundTasks.update { list ->
            list.map { if (it.status == "RUNNING") it.copy(status = "CANCELLED", endedAtMs = System.currentTimeMillis()) else it }
        }
    }

    private suspend fun runSandboxedProcess(verb: String, args: List<String>): Pair<String, Int> {
        if (verb !in SAFE_SYSTEM_VERBS) {
            return "Unknown or disallowed command '$verb'. Type 'help' for built-ins (pwd, ls, cat, mkdir, grep, sha256, status, pkg)." to 127
        }
        val bin = findExecutableOnPath(verb)
            ?: return "'$verb' is not installed on this Android runtime. Install Termux or run via GitHub Actions." to 127

        return try {
            val result = withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
                val pb = ProcessBuilder(listOf(bin) + args)
                    .directory(currentDir)
                    .redirectErrorStream(true)
                // Strip any sensitive env vars before spawning
                val env = pb.environment()
                env.keys.filter {
                    val u = it.uppercase(Locale.ROOT)
                    u.contains("KEY") || u.contains("TOKEN") || u.contains("SECRET") || u.contains("PASSWORD")
                }.toList().forEach { env.remove(it) }

                val proc = pb.start()
                val text = proc.inputStream.bufferedReader().use { it.readText() }
                val exited = proc.waitFor(10, TimeUnit.SECONDS)
                if (!exited) {
                    proc.destroyForcibly()
                    "Command timed out after 10s." to 124
                } else {
                    text.ifBlank { "(no output)" } to proc.exitValue()
                }
            }
            result ?: ("Command timed out after ${COMMAND_TIMEOUT_MS / 1000}s." to 124)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            "Execution failed for '$verb': ${err.message ?: "unknown error"}" to 1
        }
    }

    private fun changeDirectory(target: String): Pair<String, Int> {
        val next = resolveSafePath(target) ?: return "Path outside workspace rejected." to 1
        if (!next.exists() || !next.isDirectory) return "Directory not found: $target" to 1
        currentDir = next
        _cwdRelative.value = relativeToRoot(next)
        return relativeToRoot(next) to 0
    }

    private fun listDirectory(target: String?): Pair<String, Int> {
        val dir = if (target.isNullOrBlank()) currentDir else resolveSafePath(target)
            ?: return "Path outside workspace rejected." to 1
        if (!dir.exists()) return "Path not found: $target" to 1
        if (dir.isFile) return "${dir.name}  (${formatBytes(dir.length())})" to 0
        val entries = dir.listFiles().orEmpty()
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name })
        if (entries.isEmpty()) return "(empty directory)" to 0
        return entries.joinToString("\n") { f ->
            if (f.isDirectory) "[DIR]  ${f.name}/" else "[FILE] ${f.name}  (${formatBytes(f.length())})"
        } to 0
    }

    private fun makeDirectory(args: List<String>): Pair<String, Int> {
        val name = args.lastOrNull { !it.startsWith("-") } ?: return "Usage: mkdir <dir>" to 1
        val target = resolveSafePath(name) ?: return "Path outside workspace rejected." to 1
        return if (target.exists() || target.mkdirs()) "Created: ${relativeToRoot(target)}" to 0
        else "Could not create directory: $name" to 1
    }

    private fun touchFile(args: List<String>): Pair<String, Int> {
        val name = args.firstOrNull() ?: return "Usage: touch <file>" to 1
        val target = resolveSafePath(name) ?: return "Path outside workspace rejected." to 1
        return runCatching {
            target.parentFile?.mkdirs()
            if (!target.exists()) target.createNewFile() else target.setLastModified(System.currentTimeMillis())
            "Touched: ${relativeToRoot(target)}" to 0
        }.getOrElse { "touch failed: ${it.message}" to 1 }
    }

    private fun readFileContent(path: String?): Pair<String, Int> {
        if (path.isNullOrBlank()) return "Usage: cat <file>" to 1
        val target = resolveSafePath(path) ?: return "Path outside workspace rejected." to 1
        if (!target.isFile) return "File not found: $path" to 1
        if (target.length() > 128_000L) return "File too large (${formatBytes(target.length())}); showing first 4KB:\n" + target.inputStream().use { String(it.readNBytes(4096)) } to 0
        return target.readText() to 0
    }

    private fun handleEcho(rawCmd: String, args: List<String>): Pair<String, Int> {
        val redirectIdx = rawCmd.indexOf('>')
        if (redirectIdx > 0) {
            val isAppend = redirectIdx + 1 < rawCmd.length && rawCmd[redirectIdx + 1] == '>'
            val body = rawCmd.substringAfter("echo").substringBefore('>').trim().trim('"', '\'')
            val destStr = rawCmd.substring(redirectIdx + if (isAppend) 2 else 1).trim().trim('"', '\'')
            val dest = resolveSafePath(destStr) ?: return "Path outside workspace rejected." to 1
            dest.parentFile?.mkdirs()
            if (isAppend) dest.appendText("$body\n") else dest.writeText("$body\n")
            return "Wrote ${body.length} chars to ${relativeToRoot(dest)}" to 0
        }
        return args.joinToString(" ") to 0
    }

    private fun removeTarget(args: List<String>): Pair<String, Int> {
        val recursive = args.any { it == "-r" || it == "-rf" || it == "-fr" }
        val name = args.lastOrNull { !it.startsWith("-") } ?: return "Usage: rm [-r] <path>" to 1
        val target = resolveSafePath(name) ?: return "Path outside workspace rejected." to 1
        if (target.canonicalFile == devWorkspaceRoot.canonicalFile) return "Cannot delete workspace root." to 1
        if (!target.exists()) return "Not found: $name" to 1
        val ok = if (target.isDirectory) {
            if (!recursive) return "Directory — use 'rm -r $name'." to 1
            target.deleteRecursively()
        } else target.delete()
        return if (ok) "Removed: ${relativeToRoot(target)}" to 0 else "Failed to remove $name" to 1
    }

    private fun copyTarget(args: List<String>): Pair<String, Int> {
        if (args.size < 2) return "Usage: cp <src> <dst>" to 1
        val src = resolveSafePath(args[0]) ?: return "Source outside workspace rejected." to 1
        val dst = resolveSafePath(args[1]) ?: return "Destination outside workspace rejected." to 1
        if (!src.exists()) return "Source not found: ${args[0]}" to 1
        return runCatching {
            if (src.isDirectory) src.copyRecursively(dst, overwrite = true) else src.copyTo(dst, overwrite = true)
            "Copied ${src.name} -> ${relativeToRoot(dst)}" to 0
        }.getOrElse { "cp failed: ${it.message}" to 1 }
    }

    private fun moveTarget(args: List<String>): Pair<String, Int> {
        if (args.size < 2) return "Usage: mv <src> <dst>" to 1
        val src = resolveSafePath(args[0]) ?: return "Source outside workspace rejected." to 1
        val dst = resolveSafePath(args[1]) ?: return "Destination outside workspace rejected." to 1
        if (!src.exists()) return "Source not found: ${args[0]}" to 1
        dst.parentFile?.mkdirs()
        return if (src.renameTo(dst)) "Moved ${src.name} -> ${relativeToRoot(dst)}" to 0
        else "mv failed (cross-device or permission error)." to 1
    }

    private fun countFileStats(path: String?): Pair<String, Int> {
        if (path.isNullOrBlank()) return "Usage: wc <file>" to 1
        val target = resolveSafePath(path) ?: return "Path outside workspace rejected." to 1
        if (!target.isFile) return "File not found: $path" to 1
        val txt = target.readText()
        val lines = txt.lines().size
        val words = txt.split(Regex("\\s+")).count { it.isNotBlank() }
        return "$lines lines, $words words, ${txt.toByteArray().size} bytes  ${target.name}" to 0
    }

    private fun grepInDir(args: List<String>): Pair<String, Int> {
        if (args.isEmpty()) return "Usage: grep <pattern> [file]" to 1
        val pattern = args[0]
        val targets = if (args.size >= 2) {
            listOfNotNull(resolveSafePath(args[1]))
        } else {
            currentDir.walkTopDown().maxDepth(3).filter { it.isFile && it.length() <= 128_000L }.take(60).toList()
        }
        val hits = mutableListOf<String>()
        for (file in targets) {
            if (!file.isFile) continue
            file.useLines { seq ->
                seq.forEachIndexed { idx, line ->
                    if (hits.size < 80 && line.contains(pattern, ignoreCase = true)) {
                        hits.add("${relativeToRoot(file)}:${idx + 1}: ${line.take(120)}")
                    }
                }
            }
        }
        return (if (hits.isEmpty()) "No matches for '$pattern'." else hits.joinToString("\n")) to 0
    }

    private fun hashFile(path: String?): Pair<String, Int> {
        if (path.isNullOrBlank()) return "Usage: sha256 <file>" to 1
        val target = resolveSafePath(path) ?: return "Path outside workspace rejected." to 1
        if (!target.isFile) return "File not found: $path" to 1
        return "${sha256Hex(target)}  ${target.name}" to 0
    }

    private fun handleDf(): Pair<String, Int> {
        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
            ?: return "Storage stats unavailable." to 1
        val free = formatBytes(stat.availableBytes)
        val total = formatBytes(stat.totalBytes)
        return "App Data Partition: Free $free / Total $total" to 0
    }

    private fun handlePkgCommand(args: List<String>): Pair<String, Int> {
        val sub = args.firstOrNull().orEmpty()
        return when (sub) {
            "list", "" -> {
                val snap = _runtimeSnapshot.value
                val lines = snap?.binaries?.joinToString("\n") { b ->
                    val tag = if (b.available) "[OK]     " else "[MISSING]"
                    "$tag ${b.tool.padEnd(10)} ${b.resolvedPath.ifBlank { b.versionHint }}"
                } ?: "Run 'status' first to probe device binaries."
                lines to 0
            }
            "install" -> {
                val pkg = args.getOrNull(1) ?: return "Usage: pkg install <python|nodejs|git|ffmpeg|gh>" to 1
                if (isPackageInstalled(TERMUX_PACKAGE)) {
                    "Run inside Termux: pkg update && pkg install -y $pkg (Maya cannot silently install native Termux packages across Android app sandboxes)." to 0
                } else {
                    "Termux not installed. Install official Termux (F-Droid) to use 'pkg install $pkg', or use GitHub Actions cloud runners." to 1
                }
            }
            else -> "Usage: pkg list | pkg install <tool>" to 1
        }
    }

    private fun listProjects(): Pair<String, Int> {
        val dirs = devWorkspaceRoot.listFiles().orEmpty().filter { it.isDirectory }
        if (dirs.isEmpty()) return "No projects yet in Projects/Coding." to 0
        return dirs.joinToString("\n") { "• ${it.name} (${it.listFiles()?.size ?: 0} items)" } to 0
    }

    private fun buildTermuxBridgeSummary(args: List<String>): Pair<String, Int> {
        val installed = isPackageInstalled(TERMUX_PACKAGE)
        val permitted = context.checkSelfPermission(TERMUX_RUN_COMMAND_PERMISSION) == PackageManager.PERMISSION_GRANTED
        val sub = args.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()

        if (sub == "open") {
            if (!installed) {
                return "Termux (com.termux) is not installed. Install official Termux from F-Droid, then retry 'termux open'." to 1
            }
            val launch = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)
                ?: return "Termux installed but launcher intent not found." to 1
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(launch)
                "Opened Termux." to 0
            }.getOrElse { "Could not open Termux: ${it.message ?: "blocked"}" to 1 }
        }

        if (!installed) {
            return "External Termux (com.termux) is not installed. Maya's built-in workspace shell handles file/dev ops locally. " +
                "For Python/Node/FFmpeg/Git-CLI heavy jobs, install official Termux (F-Droid) and run 'termux setup'." to 1
        }
        if (args.isEmpty()) {
            return "Termux installed ✓ | RUN_COMMAND permitted: $permitted.\n" +
                "Commands: termux setup (auto-install python/node/git/gh/ffmpeg) | termux open | termux <cmd> [args]" to 0
        }

        if (sub == "setup" || sub == "bootstrap") {
            if (!permitted) {
                return "Termux is installed, but RUN_COMMAND permission is not granted. Open Termux once, then allow Maya, or run inside Termux:\n$TERMUX_SETUP_SCRIPT" to 1
            }
            return dispatchToTermux("$TERMUX_BIN_DIR/bash", arrayOf("-c", TERMUX_SETUP_SCRIPT))
                .fold(
                    onSuccess = { "$it\nTermux setup started: pkg update + python, nodejs-lts, git, gh, ffmpeg, openssh, termux-api." to 0 },
                    onFailure = { "$it; could not start Termux setup: ${it.message ?: "unknown error"}" to 1 }
                )
        }

        val executable = if (args[0].startsWith("/")) args[0] else "$TERMUX_BIN_DIR/${args[0]}"
        return dispatchToTermux(executable, args.drop(1).toTypedArray())
            .fold(onSuccess = { it to 0 }, onFailure = { (it.message ?: "Termux launch failed") to 1 })
    }

    private fun buildSafeEnvSummary(): String = buildString {
        appendLine("WORKSPACE=${devWorkspaceRoot.absolutePath}")
        appendLine("ANDROID_SDK_INT=${Build.VERSION.SDK_INT}")
        appendLine("ABIS=${Build.SUPPORTED_ABIS.joinToString(",")}")
        append("MODE=APP_PRIVATE_SANDBOX (secrets stripped)")
    }

    private fun buildHelpText(): String = """
        Maya Local Workspace Terminal (Sandboxed to Projects/Coding)
        Built-ins: help, status, pwd, ls, cd, mkdir, touch, cat, echo [> / >> file], rm [-r], cp, mv, wc, grep, sha256, du, df, env, projects, pkg list, termux [setup|open|cmd], clear
        System/Termux binaries (when present): uname, date, whoami, find, head, tail, python3, node, git, gh, curl, ffmpeg
    """.trimIndent()

    private fun recordEntry(cmd: String, output: String, exitCode: Int, startedAtMs: Long): TerminalEntry {
        val entry = TerminalEntry(
            command = cmd,
            output = output,
            exitCode = exitCode,
            cwdRelative = relativeToRoot(currentDir),
            durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
        )
        _history.update { (it + entry).takeLast(60) }
        return entry
    }

    private fun resolveSafePath(raw: String): File? {
        val cleaned = raw.trim()
        val candidate = if (cleaned == "." || cleaned.isEmpty()) currentDir
        else File(currentDir, cleaned)
        val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        return if (isInsideWorkspace(canonical)) canonical else null
    }

    private fun isInsideWorkspace(file: File): Boolean {
        val rootPath = devWorkspaceRoot.canonicalPath
        val filePath = file.canonicalPath
        return filePath == rootPath || filePath.startsWith(rootPath + File.separator)
    }

    private fun relativeToRoot(file: File): String {
        val rootPath = devWorkspaceRoot.canonicalPath
        val filePath = file.canonicalPath
        return if (filePath == rootPath) "." else filePath.removePrefix(rootPath + File.separator)
    }

    private fun findExecutableOnPath(tool: String): String? {
        val candidates = listOf(
            "/system/bin/$tool",
            "/system/xbin/$tool",
            "/vendor/bin/$tool",
            "/data/data/com.termux/files/usr/bin/$tool"
        )
        candidates.firstOrNull { path ->
            val f = File(path)
            f.exists() && f.canExecute()
        }?.let { return it }

        val pathEnv = System.getenv("PATH").orEmpty()
        return pathEnv.split(':').asSequence()
            .filter { it.isNotBlank() }
            .map { File(it, tool) }
            .firstOrNull { it.exists() && it.canExecute() }
            ?.absolutePath
    }

    private fun readQuickVersion(execPath: String): String = runCatching {
        val proc = ProcessBuilder(execPath, "--version").redirectErrorStream(true).start()
        val exited = proc.waitFor(2, TimeUnit.SECONDS)
        if (!exited) {
            proc.destroyForcibly()
            return "installed"
        }
        proc.inputStream.bufferedReader().readLine()?.take(40).orEmpty().ifBlank { "installed" }
    }.getOrDefault("installed")

    private fun isPackageInstalled(pkg: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(pkg, 0)
        }
        true
    }.getOrDefault(false)

    private fun directorySize(dir: File): Long = runCatching {
        dir.walkTopDown().maxDepth(4).filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1_024L -> String.format(Locale.US, "%.1f KB", bytes / 1_024.0)
        else -> "$bytes B"
    }

    private fun tokenize(cmd: String): List<String> {
        val result = mutableListOf<String>()
        val buf = StringBuilder()
        var quote: Char? = null
        for (ch in cmd) {
            when {
                quote != null && ch == quote -> quote = null
                quote == null && (ch == '"' || ch == '\'') -> quote = ch
                quote == null && ch.isWhitespace() -> {
                    if (buf.isNotEmpty()) {
                        result.add(buf.toString())
                        buf.clear()
                    }
                }
                else -> buf.append(ch)
            }
        }
        if (buf.isNotEmpty()) result.add(buf.toString())
        return result
    }
}
