package com.example.dev

import com.example.data.MayaWorkspaceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Maya Embedded Development Environment (MEDE) — Multi-Session Interactive Terminal Engine.
 *
 * Capabilities:
 * - Multiple independent terminal sessions with separate working directories, env vars,
 *   command histories, stdout/stderr logs, exit codes, durations, and active process tracking.
 * - Real allowlisted native process execution (`ProcessBuilder`) with:
 *   - Strict argv parsing (no shell injection via `sh -c`).
 *   - Workspace-confined working directory.
 *   - Secret environment variable stripping & output secret redaction.
 *   - Configurable timeout & immediate process cancellation (`destroyForcibly()`).
 * - Real pure-Kotlin built-ins (`pwd`, `ls`, `cd`, `cat`, `mkdir`, `touch`, `rm`, `cp`, `mv`,
 *   `echo`, `grep`, `wc`, `sha256`, `zip`, `unzip`, `json`, `curl`, `env`, `pkg`, `uname`,
 *   `free`, `df`, `sessions`, `history`, `help`).
 * - Honest reporting: if a requested native binary (`python3`, `git`, `node`, `ffmpeg`, `gradle`)
 *   is not installed locally, returns exit code 127 with clear cloud-worker guidance — never fakes success.
 */
class MedeTerminalSessionManager(
    private val workspaceManager: MayaWorkspaceManager,
    private val packageManager: MedePackageManager,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val gitEngine: com.example.github.RealGitEngine? = null,
    private val jsEngine: EmbeddedJsRuntimeEngine? = null,
    private val nodeBridge: NodeMobileBridge? = null
) {
    companion object {
        private const val MAX_OUTPUT_CHARS = 16_000
        private const val MAX_HISTORY_PER_SESSION = 100
        private const val MAX_OUTPUTS_PER_SESSION = 100
        private const val DEFAULT_TIMEOUT_MS = 12_000L

        private val BLOCKED_COMMAND_SUBSTRINGS = listOf(
            "su ", "sudo ", "rm -rf /", ":(){", "mkfs", "dd if=", "chmod 777 /",
            "mount ", "setenforce", "reboot", "shutdown", "am kill-all"
        )

        private val SHELL_METACHAR_TOKENS = listOf("&&", "||", ";", "`", "$(")

        private val ALLOWLISTED_NATIVE_VERBS = setOf(
            "uname", "date", "whoami", "id", "stat", "find", "head", "tail",
            "sort", "uniq", "cut", "tr", "printf", "basename", "dirname",
            "python3", "python", "node", "npm", "git", "gh", "ffmpeg", "toybox",
            "java", "javac", "gradle", "jq", "wget"
        )

        private val SECRET_ENV_KEY_TOKENS = listOf(
            "KEY", "TOKEN", "SECRET", "PASSWORD", "AUTH", "PAT", "CREDENTIAL", "PRIVATE"
        )

        fun tokenizeArgv(raw: String): List<String> {
            val args = mutableListOf<String>()
            val cur = StringBuilder()
            var inSingle = false
            var inDouble = false
            var escaped = false
            for (ch in raw.trim()) {
                when {
                    escaped -> { cur.append(ch); escaped = false }
                    ch == '\\' && !inSingle -> escaped = true
                    ch == '\'' && !inDouble -> inSingle = !inSingle
                    ch == '"' && !inSingle -> inDouble = !inDouble
                    ch.isWhitespace() && !inSingle && !inDouble -> {
                        if (cur.isNotEmpty()) { args.add(cur.toString()); cur.setLength(0) }
                    }
                    else -> cur.append(ch)
                }
            }
            if (cur.isNotEmpty()) args.add(cur.toString())
            return args
        }

        fun isSecretEnvKey(key: String): Boolean {
            val up = key.uppercase()
            return SECRET_ENV_KEY_TOKENS.any { up.contains(it) }
        }
    }

    val rootWorkspace: File by lazy {
        workspaceManager.resolveFolder("Projects/Coding").apply { mkdirs() }
    }

    private val activeProcesses = ConcurrentHashMap<String, Process>()
    private val terminalBuffers = ConcurrentHashMap<String, AnsiTerminalBuffer>()

    fun getTerminalBuffer(sessionId: String = _activeSessionId.value): AnsiTerminalBuffer =
        terminalBuffers.getOrPut(sessionId) { AnsiTerminalBuffer() }

    private val defaultSession = MedeTerminalSession(sessionId = "main", name = "Main")
    private val _sessions = MutableStateFlow<List<MedeTerminalSession>>(listOf(defaultSession))
    val sessions: StateFlow<List<MedeTerminalSession>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow(defaultSession.sessionId)
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    fun createSession(name: String): MedeTerminalSession {
        val cleanName = name.trim().ifBlank { "Session ${_sessions.value.size + 1}" }.take(32)
        val id = "sess_${System.currentTimeMillis()}_${_sessions.value.size + 1}"
        val session = MedeTerminalSession(sessionId = id, name = cleanName)
        _sessions.update { it + session }
        _activeSessionId.value = id
        return session
    }

    fun switchSession(sessionId: String): Boolean {
        if (_sessions.value.none { it.sessionId == sessionId }) return false
        _activeSessionId.value = sessionId
        return true
    }

    fun closeSession(sessionId: String): Boolean {
        if (_sessions.value.size <= 1) return false
        cancelSessionProcess(sessionId)
        _sessions.update { list -> list.filterNot { it.sessionId == sessionId } }
        if (_activeSessionId.value == sessionId) {
            _activeSessionId.value = _sessions.value.first().sessionId
        }
        return true
    }

    fun cancelSessionProcess(sessionId: String): Boolean {
        val proc = activeProcesses.remove(sessionId) ?: return false
        runCatching { proc.destroyForcibly() }
        updateSession(sessionId) { it.copy(activeProcessLabel = null) }
        return true
    }

    fun setEnvVar(sessionId: String, key: String, value: String): Boolean {
        val cleanKey = key.trim().uppercase()
        if (!cleanKey.matches(Regex("^[A-Z_][A-Z0-9_]{0,31}$"))) return false
        if (isSecretEnvKey(cleanKey)) return false // Refuse storing secrets in terminal env
        updateSession(sessionId) { s ->
            s.copy(envVars = s.envVars + (cleanKey to value.take(256)))
        }
        return true
    }

    fun getSession(sessionId: String): MedeTerminalSession? =
        _sessions.value.firstOrNull { it.sessionId == sessionId }

    suspend fun execute(
        rawCommand: String,
        sessionId: String = _activeSessionId.value,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): MedeCommandRecord = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val session = getSession(sessionId) ?: _sessions.value.first()
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) {
            return@withContext recordOutput(
                session, "", "", "Empty command.", 1, MedeExecutionBackend.BUILTIN_SAFE, started
            )
        }

        // Security screen: reject dangerous host tokens & shell-chaining metacharacters
        val lower = cmd.lowercase()
        if (BLOCKED_COMMAND_SUBSTRINGS.any { lower.contains(it) }) {
            return@withContext recordOutput(
                session, cmd, "", "Blocked by MEDE security policy (destructive/privileged token detected).",
                126, MedeExecutionBackend.BUILTIN_SAFE, started
            )
        }
        if (SHELL_METACHAR_TOKENS.any { cmd.contains(it) }) {
            return@withContext recordOutput(
                session, cmd, "", "Blocked shell command chaining operator (run one explicit command per call).",
                126, MedeExecutionBackend.BUILTIN_SAFE, started
            )
        }

        val argv = tokenizeArgv(cmd)
        if (argv.isEmpty()) {
            return@withContext recordOutput(session, cmd, "", "Unable to parse command.", 1, MedeExecutionBackend.BUILTIN_SAFE, started)
        }

        val verb = argv[0].lowercase()
        val args = argv.drop(1)
        val cwdFile = resolveSafeDir(session.workingDirRelative)

        updateSession(session.sessionId) {
            it.copy(
                commandHistory = (it.commandHistory + cmd).takeLast(MAX_HISTORY_PER_SESSION),
                activeProcessLabel = verb
            )
        }

        try {
            val result = withTimeoutOrNull(timeoutMs.coerceIn(500L, 60_000L)) {
                dispatchBuiltinOrNative(session, cmd, verb, args, cwdFile, timeoutMs, started)
            }
            if (result != null) {
                recordAndStore(session.sessionId, result)
            } else {
                cancelSessionProcess(session.sessionId)
                recordOutput(
                    session, cmd, "", "Command exceeded timeout (${timeoutMs}ms).",
                    124, MedeExecutionBackend.LOCAL_PROCESS, started, timedOut = true
                )
            }
        } catch (ce: CancellationException) {
            cancelSessionProcess(session.sessionId)
            recordOutput(
                session, cmd, "", "Command cancelled.",
                130, MedeExecutionBackend.LOCAL_PROCESS, started, cancelled = true
            )
        } catch (err: Exception) {
            recordOutput(
                session, cmd, "", MayaWorkspaceManager.redactSecrets(err.message ?: "Execution error"),
                1, MedeExecutionBackend.BUILTIN_SAFE, started
            )
        } finally {
            updateSession(session.sessionId) { it.copy(activeProcessLabel = null) }
        }
    }

    private suspend fun dispatchBuiltinOrNative(
        session: MedeTerminalSession,
        rawCmd: String,
        verb: String,
        args: List<String>,
        cwd: File,
        timeoutMs: Long,
        started: Long
    ): MedeCommandRecord {
        return when (verb) {
            "help" -> ok(session, rawCmd, HELP_TEXT, started)
            "pwd" -> ok(session, rawCmd, relativeFromRoot(cwd), started)
            "echo" -> ok(session, rawCmd, MayaWorkspaceManager.redactSecrets(args.joinToString(" ")), started)
            "ls" -> handleLs(session, rawCmd, args, cwd, started)
            "cd" -> handleCd(session, rawCmd, args, cwd, started)
            "cat" -> handleCat(session, rawCmd, args, cwd, started)
            "mkdir" -> handleMkdir(session, rawCmd, args, cwd, started)
            "touch" -> handleTouch(session, rawCmd, args, cwd, started)
            "rm" -> handleRm(session, rawCmd, args, cwd, started)
            "cp" -> handleCopy(session, rawCmd, args, cwd, move = false, started = started)
            "mv" -> handleCopy(session, rawCmd, args, cwd, move = true, started = started)
            "grep" -> handleGrep(session, rawCmd, args, cwd, started)
            "wc" -> handleWc(session, rawCmd, args, cwd, started)
            "sha256" -> handleSha256(session, rawCmd, args, cwd, started)
            "zip" -> handleZip(session, rawCmd, args, cwd, started)
            "unzip" -> handleUnzip(session, rawCmd, args, cwd, started)
            "json" -> handleJson(session, rawCmd, args, cwd, started)
            "curl" -> handleCurlSafe(session, rawCmd, args, started)
            "env" -> ok(
                session, rawCmd,
                session.envVars.entries.joinToString("\n") { "${it.key}=${it.value}" },
                started
            )
            "history" -> ok(
                session, rawCmd,
                session.commandHistory.mapIndexed { i, c -> "${i + 1}  $c" }.joinToString("\n").ifBlank { "(empty)" },
                started
            )
            "sessions" -> ok(
                session, rawCmd,
                _sessions.value.joinToString("\n") { s ->
                    val mark = if (s.sessionId == _activeSessionId.value) "*" else " "
                    "$mark ${s.sessionId}  ${s.name}  cwd=${s.workingDirRelative}"
                },
                started
            )
            "uname" -> {
                val hw = packageManager.inspectHardwareProfile()
                ok(session, rawCmd, "Android ${hw.androidRelease} (API ${hw.androidSdk}) ${hw.primaryAbi} ${hw.manufacturer} ${hw.deviceModel}", started)
            }
            "free" -> {
                val hw = packageManager.inspectHardwareProfile()
                ok(session, rawCmd, "RAM: ${hw.availableRamMb}MB available / ${hw.totalRamMb}MB total", started)
            }
            "df" -> {
                val hw = packageManager.inspectHardwareProfile()
                ok(session, rawCmd, "Storage: ${hw.freeStorageMb}MB free / ${hw.totalStorageMb}MB total", started)
            }
            "pkg" -> handlePkg(session, rawCmd, args, started)
            "tools" -> {
                val matrix = packageManager.buildToolAvailabilityMatrix()
                val text = matrix.joinToString("\n") { t ->
                    "${t.tool.padEnd(10)} [${t.availability.label.padEnd(11)}] ${t.version.take(28)} — ${t.sourcePathOrBackend}"
                }
                ok(session, rawCmd, text, started)
            }
            "termux" -> handleTermux(session, rawCmd, args, cwd, started)
            "npm" -> handleNpm(session, rawCmd, args, cwd, started)
            "git" -> if (gitEngine != null) handleEmbeddedGit(session, rawCmd, args, cwd, started) else runNativeIfAvailable(session, rawCmd, verb, args, cwd, timeoutMs, started)
            "node", "js" -> if (nodeBridge != null || jsEngine != null) handleEmbeddedJs(session, rawCmd, args, cwd, started) else runNativeIfAvailable(session, rawCmd, verb, args, cwd, timeoutMs, started)
            else -> runNativeIfAvailable(session, rawCmd, verb, args, cwd, timeoutMs, started)
        }
    }

    private suspend fun handleEmbeddedGit(
        session: MedeTerminalSession,
        rawCmd: String,
        args: List<String>,
        cwd: File,
        started: Long
    ): MedeCommandRecord {
        val engine = gitEngine!!
        val sub = args.firstOrNull()?.lowercase().orEmpty()
        val res = when (sub) {
            "--version", "-v", "version", "" -> engine.version()
            "init" -> engine.init(cwd)
            "status" -> engine.status(cwd)
            "add" -> engine.add(cwd, args.getOrNull(1) ?: ".")
            "commit" -> {
                val mIdx = args.indexOf("-m")
                val msg = if (mIdx >= 0 && mIdx + 1 < args.size) args.drop(mIdx + 1).joinToString(" ") else args.drop(1).joinToString(" ")
                engine.commit(cwd, msg)
            }
            "branch" -> {
                val name = args.getOrNull(1)
                if (name.isNullOrBlank()) engine.listBranches(cwd)
                else engine.checkoutBranch(cwd, name, create = true)
            }
            "checkout", "switch" -> {
                val create = args.contains("-b") || args.contains("-c")
                val name = args.lastOrNull { !it.startsWith("-") }.orEmpty()
                engine.checkoutBranch(cwd, name, create = create)
            }
            "diff" -> engine.diff(cwd, stagedOnly = args.contains("--staged") || args.contains("--cached"))
            "log" -> engine.log(cwd, 10).fold(
                onSuccess = { list ->
                    com.example.github.RealGitCommandResult(
                        true, rawCmd,
                        list.joinToString("\n") { "${it.shortSha} ${it.timestampIso} (${it.author}) ${it.message}" }.ifBlank { "(no commits)" }
                    )
                },
                onFailure = { com.example.github.RealGitCommandResult(false, rawCmd, "", it.message ?: "log failed") }
            )
            "clone" -> {
                val url = args.getOrNull(1).orEmpty()
                val dirName = args.getOrNull(2)?.let { resolveSafeDirFrom(cwd, it) }
                    ?: File(cwd, url.substringAfterLast('/').removeSuffix(".git").ifBlank { "repo" })
                engine.cloneRepository(url, dirName)
            }
            "push" -> engine.push(cwd, args.getOrNull(1) ?: "origin")
            "pull" -> engine.pull(cwd, args.getOrNull(1) ?: "origin")
            else -> com.example.github.RealGitCommandResult(false, rawCmd, "", "Unsupported embedded git subcommand '$sub'. Supported: --version, init, clone, status, add, commit -m, branch, checkout [-b], log, diff, push, pull.")
        }
        return recordOutput(
            session, rawCmd, res.output, res.error, res.exitCode,
            MedeExecutionBackend.BUILTIN_SAFE, started
        )
    }

    private fun resolveSafeDirFrom(cwd: File, rel: String): File {
        val f = File(cwd, rel).canonicalFile
        val rootPath = rootWorkspace.canonicalPath
        return if (f.path == rootPath || f.path.startsWith(rootPath + File.separator)) f else File(cwd, "repo")
    }

    private suspend fun handleEmbeddedJs(
        session: MedeTerminalSession,
        rawCmd: String,
        args: List<String>,
        cwd: File,
        started: Long
    ): MedeCommandRecord {
        val first = args.firstOrNull().orEmpty()
        if (first == "--version" || first == "-v" || first.isEmpty()) {
            val ver = nodeBridge?.getStatus()?.engineVersion ?: EmbeddedJsRuntimeEngine.versionString()
            return recordOutput(session, rawCmd, ver, "", 0, MedeExecutionBackend.BUILTIN_SAFE, started)
        }
        val res = if (first == "-e") {
            val code = args.drop(1).joinToString(" ")
            nodeBridge?.runScript(code, "inline.js", cwd)
                ?: jsEngine!!.executeScript(code, "inline.js")
        } else {
            val f = resolveSafeFile(cwd, first)
                ?: return recordOutput(session, rawCmd, "", "Path escapes workspace.", 1, MedeExecutionBackend.BUILTIN_SAFE, started)
            nodeBridge?.runFile(f) ?: jsEngine!!.executeFile(f)
        }
        val out = buildString {
            if (res.stdout.isNotBlank()) append(res.stdout)
            if (res.returnValue.isNotBlank() && res.stdout.isBlank()) append(res.returnValue)
        }
        return recordOutput(
            session, rawCmd, out, res.stderr, if (res.success) 0 else 1,
            MedeExecutionBackend.BUILTIN_SAFE, started
        )
    }

    private fun handleTermux(
        session: MedeTerminalSession,
        rawCmd: String,
        args: List<String>,
        cwd: File,
        started: Long
    ): MedeCommandRecord {
        val sub = args.firstOrNull()?.lowercase() ?: "status"
        return when (sub) {
            "status", "info", "compat" -> {
                val report = TermuxBootstrapCatalog.buildCompatibilityReport()
                recordOutput(session, rawCmd, report.summary, "", 0, MedeExecutionBackend.BUILTIN_SAFE, started)
            }
            "verify" -> {
                val path = args.getOrNull(1)
                    ?: return err(session, rawCmd, "Usage: termux verify <bootstrap.zip>", 2, started)
                val f = resolveSafeFile(cwd, path)
                    ?: return err(session, rawCmd, "Path escapes workspace.", 1, started)
                val vr = TermuxBootstrapCatalog.verifyBootstrapArchive(f)
                recordOutput(
                    session, rawCmd, if (vr.valid) vr.message else "", if (vr.valid) "" else vr.message,
                    if (vr.valid) 0 else 1, MedeExecutionBackend.BUILTIN_SAFE, started
                )
            }
            else -> err(session, rawCmd, "Usage: termux status | termux verify <bootstrap.zip>", 2, started)
        }
    }

    private fun handleNpm(
        session: MedeTerminalSession,
        rawCmd: String,
        args: List<String>,
        cwd: File,
        started: Long
    ): MedeCommandRecord {
        val bridge = nodeBridge
            ?: return err(session, rawCmd, "NodeMobileBridge not wired; route npm tasks to GitHub Actions cloud worker.", 127, started, MedeExecutionBackend.CLOUD_WORKER)
        val sub = args.firstOrNull()?.lowercase() ?: "status"
        return when (sub) {
            "status", "inspect", "check" -> {
                val targetDir = if (File(cwd, "package.json").exists()) cwd else bridge.ensureProjectDir()
                val report = bridge.inspectPackageJson(targetDir)
                recordOutput(session, rawCmd, report.summary, "", 0, MedeExecutionBackend.BUILTIN_SAFE, started)
            }
            "install", "i", "add" -> {
                val pkg = args.getOrNull(1).orEmpty()
                val note = "Local full npm registry install for '${pkg.ifBlank { "dependencies" }}' requires native Node 18+/libnode.so (not bundled). Pure-JS local './file.js' modules work offline in NodeMobileBridge; route npm install to GitHub Actions cloud worker."
                recordOutput(session, rawCmd, "", note, 126, MedeExecutionBackend.CLOUD_WORKER, started)
            }
            else -> err(session, rawCmd, "Usage: npm status | npm inspect | npm install <pkg> (cloud-worker guided)", 2, started)
        }
    }

    private suspend fun handlePkg(
        session: MedeTerminalSession,
        rawCmd: String,
        args: List<String>,
        started: Long
    ): MedeCommandRecord {
        val sub = args.firstOrNull()?.lowercase() ?: "list"
        return when (sub) {
            "list", "ls" -> {
                packageManager.refreshRegistry()
                val text = packageManager.packages.value.joinToString("\n") { p ->
                    "${p.packageId.padEnd(22)} ${p.version.padEnd(12)} [${p.status.label}]"
                }
                ok(session, rawCmd, text.ifBlank { "(no packages)" }, started)
            }
            "doctor", "setup" -> {
                val report = packageManager.runInitialSetup()
                ok(session, rawCmd, report.summary, started)
            }
            "recover" -> {
                val n = packageManager.recoverIncompleteInstalls()
                ok(session, rawCmd, "Recovered/cleaned $n incomplete staging item(s).", started)
            }
            "verify", "check" -> {
                val id = args.getOrNull(1) ?: return err(session, rawCmd, "Usage: pkg verify <packageId>", 2, started)
                val (good, msg) = packageManager.checkPackageIntegrity(id)
                if (good) ok(session, rawCmd, msg, started) else err(session, rawCmd, msg, 1, started)
            }
            "remove", "rm", "uninstall" -> {
                val id = args.getOrNull(1) ?: return err(session, rawCmd, "Usage: pkg remove <packageId>", 2, started)
                val okDel = packageManager.removePackage(id)
                if (okDel) ok(session, rawCmd, "Removed package '$id'.", started)
                else err(session, rawCmd, "Cannot remove '$id' (missing or read-only native probe).", 1, started)
            }
            "install" -> {
                val id = args.getOrNull(1) ?: return err(session, rawCmd, "Usage: pkg install <packageId>", 2, started)
                val found = packageManager.packages.value.firstOrNull { it.packageId == "runtime.$id" || it.packageId == id }
                if (found?.type == MedePackageType.NATIVE_RUNTIME) {
                    err(
                        session, rawCmd,
                        "Native runtime '$id' cannot be dynamically downloaded into app storage on Android 15 (W^X & Play DCL policy). Route '$id' tasks to GitHub Actions cloud worker.",
                        126, started, MedeExecutionBackend.CLOUD_WORKER
                    )
                } else {
                    err(
                        session, rawCmd,
                        "Use MedePackageManager.installPackageFromUrl with explicit HTTPS URL and 64-char SHA-256 checksum for verified script/template packages.",
                        2, started
                    )
                }
            }
            else -> err(session, rawCmd, "Unknown pkg subcommand '$sub'. Try: pkg list | doctor | recover | verify <id> | remove <id>", 2, started)
        }
    }

    private fun runNativeIfAvailable(
        session: MedeTerminalSession,
        rawCmd: String,
        verb: String,
        args: List<String>,
        cwd: File,
        timeoutMs: Long,
        started: Long
    ): MedeCommandRecord {
        if (verb !in ALLOWLISTED_NATIVE_VERBS) {
            return err(
                session, rawCmd,
                "Command '$verb' is not allowed or not installed. Type 'help' for built-in tools or 'pkg list' for runtimes.",
                127, started, MedeExecutionBackend.UNAVAILABLE
            )
        }
        val executable = packageManager.probeNativeExecutablePath(verb)
            ?: return err(
                session, rawCmd,
                "Runtime '$verb' is not installed locally on this device. Route this workload to Maya's GitHub Actions cloud worker.",
                127, started, MedeExecutionBackend.UNAVAILABLE
            )

        val pb = ProcessBuilder(listOf(executable) + args)
            .directory(cwd)
        val env = pb.environment()
        // Strip any potentially sensitive host env vars
        env.keys.filter { isSecretEnvKey(it) }.toList().forEach { env.remove(it) }
        session.envVars.forEach { (k, v) ->
            if (!isSecretEnvKey(k)) env[k] = v
        }

        val proc = pb.start()
        activeProcesses[session.sessionId] = proc
        return try {
            val finished = proc.waitFor(timeoutMs.coerceIn(500L, 60_000L), TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return MedeCommandRecord(
                    sessionId = session.sessionId,
                    command = rawCmd,
                    stdout = "",
                    stderr = "Process timed out after ${timeoutMs}ms.",
                    exitCode = 124,
                    workingDirRelative = session.workingDirRelative,
                    durationMs = System.currentTimeMillis() - started,
                    backend = MedeExecutionBackend.LOCAL_PROCESS,
                    timedOut = true
                )
            }
            val out = MayaWorkspaceManager.redactSecrets(proc.inputStream.bufferedReader().readText()).take(MAX_OUTPUT_CHARS)
            val errOut = MayaWorkspaceManager.redactSecrets(proc.errorStream.bufferedReader().readText()).take(MAX_OUTPUT_CHARS)
            MedeCommandRecord(
                sessionId = session.sessionId,
                command = rawCmd,
                stdout = out,
                stderr = errOut,
                exitCode = proc.exitValue(),
                workingDirRelative = session.workingDirRelative,
                durationMs = System.currentTimeMillis() - started,
                backend = MedeExecutionBackend.LOCAL_PROCESS
            )
        } finally {
            activeProcesses.remove(session.sessionId)
        }
    }

    private fun handleLs(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val target = args.firstOrNull()?.let { resolveSafeFile(cwd, it) } ?: cwd
            ?: return err(session, rawCmd, "Path escapes isolated workspace.", 1, started)
        if (!target.exists()) return err(session, rawCmd, "No such directory: ${args.firstOrNull().orEmpty()}", 1, started)
        val entries = if (target.isDirectory) target.listFiles().orEmpty().sortedBy { it.name.lowercase() } else listOf(target)
        val text = entries.joinToString("\n") { f ->
            if (f.isDirectory) "${f.name}/" else "${f.name} (${f.length()} B)"
        }.ifBlank { "(empty directory)" }
        return ok(session, rawCmd, text, started)
    }

    private fun handleCd(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val destArg = args.firstOrNull() ?: "."
        val dest = resolveSafeFile(cwd, destArg)
            ?: return err(session, rawCmd, "Access denied: cannot leave MEDE workspace root.", 1, started)
        if (!dest.exists() || !dest.isDirectory) {
            return err(session, rawCmd, "Directory not found: $destArg", 1, started)
        }
        val rel = relativeFromRoot(dest)
        updateSession(session.sessionId) { it.copy(workingDirRelative = rel) }
        return ok(session, rawCmd, rel, started)
    }

    private fun handleCat(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val path = args.firstOrNull() ?: return err(session, rawCmd, "Usage: cat <file>", 2, started)
        val file = resolveSafeFile(cwd, path) ?: return err(session, rawCmd, "Access denied: path outside workspace.", 1, started)
        if (!file.exists() || file.isDirectory) return err(session, rawCmd, "File not found: $path", 1, started)
        val text = MayaWorkspaceManager.redactSecrets(file.readText(Charsets.UTF_8)).take(MAX_OUTPUT_CHARS)
        return ok(session, rawCmd, text, started)
    }

    private fun handleMkdir(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val path = args.firstOrNull() ?: return err(session, rawCmd, "Usage: mkdir <dir>", 2, started)
        val dir = resolveSafeFile(cwd, path) ?: return err(session, rawCmd, "Access denied: path outside workspace.", 1, started)
        val created = dir.mkdirs() || dir.isDirectory
        return if (created) ok(session, rawCmd, "Created ${relativeFromRoot(dir)}", started)
        else err(session, rawCmd, "Failed to create directory: $path", 1, started)
    }

    private fun handleTouch(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val path = args.firstOrNull() ?: return err(session, rawCmd, "Usage: touch <file>", 2, started)
        val f = resolveSafeFile(cwd, path) ?: return err(session, rawCmd, "Access denied: path outside workspace.", 1, started)
        f.parentFile?.mkdirs()
        if (!f.exists()) f.createNewFile() else f.setLastModified(System.currentTimeMillis())
        return ok(session, rawCmd, relativeFromRoot(f), started)
    }

    private fun handleRm(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val path = args.lastOrNull() ?: return err(session, rawCmd, "Usage: rm <path>", 2, started)
        val target = resolveSafeFile(cwd, path) ?: return err(session, rawCmd, "Access denied: path outside workspace.", 1, started)
        if (target.canonicalFile == rootWorkspace.canonicalFile) {
            return err(session, rawCmd, "Refusing to delete workspace root.", 1, started)
        }
        if (!target.exists()) return err(session, rawCmd, "Not found: $path", 1, started)
        val deleted = target.deleteRecursively()
        return if (deleted) ok(session, rawCmd, "Deleted $path", started)
        else err(session, rawCmd, "Failed to delete $path", 1, started)
    }

    private fun handleCopy(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, move: Boolean, started: Long): MedeCommandRecord {
        if (args.size < 2) return err(session, rawCmd, "Usage: ${if (move) "mv" else "cp"} <src> <dst>", 2, started)
        val src = resolveSafeFile(cwd, args[0]) ?: return err(session, rawCmd, "Source outside workspace.", 1, started)
        val dst = resolveSafeFile(cwd, args[1]) ?: return err(session, rawCmd, "Destination outside workspace.", 1, started)
        if (!src.exists()) return err(session, rawCmd, "Source not found: ${args[0]}", 1, started)
        dst.parentFile?.mkdirs()
        src.copyRecursively(dst, overwrite = true)
        if (move) src.deleteRecursively()
        return ok(session, rawCmd, "${if (move) "Moved" else "Copied"} ${args[0]} -> ${args[1]}", started)
    }

    private fun handleGrep(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        if (args.size < 2) return err(session, rawCmd, "Usage: grep <pattern> <file>", 2, started)
        val pattern = args[0]
        val file = resolveSafeFile(cwd, args[1]) ?: return err(session, rawCmd, "Access denied.", 1, started)
        if (!file.exists() || file.isDirectory) return err(session, rawCmd, "File not found: ${args[1]}", 1, started)
        val rx = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
        val lines = file.readLines(Charsets.UTF_8).mapIndexedNotNull { idx, line ->
            val hit = rx?.containsMatchIn(line) ?: line.contains(pattern, ignoreCase = true)
            if (hit) "${idx + 1}: ${MayaWorkspaceManager.redactSecrets(line)}" else null
        }
        return ok(session, rawCmd, lines.take(100).joinToString("\n").ifBlank { "(no matches)" }, started)
    }

    private fun handleWc(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val path = args.firstOrNull() ?: return err(session, rawCmd, "Usage: wc <file>", 2, started)
        val f = resolveSafeFile(cwd, path) ?: return err(session, rawCmd, "Access denied.", 1, started)
        if (!f.exists() || f.isDirectory) return err(session, rawCmd, "File not found: $path", 1, started)
        val text = f.readText(Charsets.UTF_8)
        val lines = text.lines().size
        val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        return ok(session, rawCmd, "$lines lines, $words words, ${text.toByteArray().size} bytes", started)
    }

    private fun handleSha256(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val path = args.firstOrNull() ?: return err(session, rawCmd, "Usage: sha256 <file>", 2, started)
        val f = resolveSafeFile(cwd, path) ?: return err(session, rawCmd, "Access denied.", 1, started)
        if (!f.exists() || f.isDirectory) return err(session, rawCmd, "File not found: $path", 1, started)
        return ok(session, rawCmd, "${MedePackageManager.sha256Hex(f)}  $path", started)
    }

    private fun handleZip(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        if (args.size < 2) return err(session, rawCmd, "Usage: zip <archive.zip> <src>", 2, started)
        val outZip = resolveSafeFile(cwd, args[0]) ?: return err(session, rawCmd, "Archive path escapes workspace.", 1, started)
        val src = resolveSafeFile(cwd, args[1]) ?: return err(session, rawCmd, "Source path escapes workspace.", 1, started)
        if (!src.exists()) return err(session, rawCmd, "Source not found: ${args[1]}", 1, started)
        outZip.parentFile?.mkdirs()
        var count = 0
        ZipOutputStream(FileOutputStream(outZip)).use { zos ->
            src.walkTopDown().filter { it.isFile }.forEach { file ->
                val rel = if (src.isDirectory) file.relativeTo(src).path else file.name
                zos.putNextEntry(ZipEntry(rel.replace('\\', '/')))
                FileInputStream(file).use { it.copyTo(zos) }
                zos.closeEntry()
                count++
            }
        }
        return ok(session, rawCmd, "Created ${args[0]} ($count file(s), ${outZip.length()} bytes).", started)
    }

    private fun handleUnzip(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        if (args.isEmpty()) return err(session, rawCmd, "Usage: unzip <archive.zip> [destDir]", 2, started)
        val zipFile = resolveSafeFile(cwd, args[0]) ?: return err(session, rawCmd, "Archive path escapes workspace.", 1, started)
        val destDir = resolveSafeFile(cwd, args.getOrElse(1) { "." }) ?: return err(session, rawCmd, "Destination escapes workspace.", 1, started)
        if (!zipFile.exists()) return err(session, rawCmd, "Archive not found: ${args[0]}", 1, started)
        val destCanon = destDir.canonicalPath + File.separator
        var extracted = 0
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val outFile = File(destDir, entry.name)
                if (!outFile.canonicalPath.startsWith(destCanon)) {
                    throw SecurityException("Zip-Slip traversal blocked: ${entry.name}")
                }
                if (entry.isDirectory) outFile.mkdirs() else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { zis.copyTo(it) }
                    extracted++
                }
                zis.closeEntry()
            }
        }
        return ok(session, rawCmd, "Extracted $extracted file(s) into ${relativeFromRoot(destDir)}.", started)
    }

    private fun handleJson(session: MedeTerminalSession, rawCmd: String, args: List<String>, cwd: File, started: Long): MedeCommandRecord {
        val path = args.firstOrNull() ?: return err(session, rawCmd, "Usage: json <file.json>", 2, started)
        val f = resolveSafeFile(cwd, path) ?: return err(session, rawCmd, "Access denied.", 1, started)
        if (!f.exists() || f.isDirectory) return err(session, rawCmd, "File not found: $path", 1, started)
        val raw = f.readText(Charsets.UTF_8).trim()
        val pretty = if (raw.startsWith("[")) JSONArray(raw).toString(2) else JSONObject(raw).toString(2)
        return ok(session, rawCmd, MayaWorkspaceManager.redactSecrets(pretty).take(MAX_OUTPUT_CHARS), started)
    }

    private fun handleCurlSafe(session: MedeTerminalSession, rawCmd: String, args: List<String>, started: Long): MedeCommandRecord {
        val urlStr = args.firstOrNull { it.startsWith("https://") }
            ?: return err(session, rawCmd, "Usage: curl https://<host>/<path> (HTTPS only; private/loopback IPs blocked)", 2, started)
        val uri = runCatching { URI(urlStr) }.getOrNull()
            ?: return err(session, rawCmd, "Invalid URL.", 2, started)
        val host = uri.host ?: return err(session, rawCmd, "Missing host.", 2, started)
        val addr = runCatching { InetAddress.getByName(host) }.getOrNull()
        if (addr != null && (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress)) {
            return err(session, rawCmd, "Blocked private/loopback network address by SSRF guard.", 126, started)
        }
        val req = Request.Builder().url(urlStr).header("User-Agent", "MayaAI-MEDE/2.0").get().build()
        return httpClient.newCall(req).execute().use { resp ->
            val body = MayaWorkspaceManager.redactSecrets(resp.body?.string().orEmpty()).take(MAX_OUTPUT_CHARS)
            if (resp.isSuccessful) ok(session, rawCmd, "HTTP ${resp.code}\n$body", started)
            else err(session, rawCmd, "HTTP ${resp.code}\n$body", 22, started)
        }
    }

    fun resolveSafeDir(rel: String): File {
        val rootCanon = rootWorkspace.canonicalFile
        val candidate = File(rootCanon, rel.trimStart('/', '\\')).canonicalFile
        return if (candidate == rootCanon || candidate.path.startsWith(rootCanon.path + File.separator)) candidate else rootCanon
    }

    fun resolveSafeFile(cwd: File, rawPath: String): File? {
        val rootCanon = rootWorkspace.canonicalFile
        val candidate = if (rawPath.startsWith("/")) {
            File(rootCanon, rawPath.trimStart('/')).canonicalFile
        } else {
            File(cwd, rawPath).canonicalFile
        }
        return if (candidate == rootCanon || candidate.path.startsWith(rootCanon.path + File.separator)) candidate else null
    }

    private fun relativeFromRoot(dir: File): String {
        val rootCanon = rootWorkspace.canonicalPath
        val curCanon = dir.canonicalPath
        return if (curCanon == rootCanon) "." else curCanon.removePrefix(rootCanon + File.separator)
    }

    private fun ok(session: MedeTerminalSession, cmd: String, out: String, started: Long) = MedeCommandRecord(
        sessionId = session.sessionId,
        command = cmd,
        stdout = out.take(MAX_OUTPUT_CHARS),
        stderr = "",
        exitCode = 0,
        workingDirRelative = getSession(session.sessionId)?.workingDirRelative ?: session.workingDirRelative,
        durationMs = System.currentTimeMillis() - started,
        backend = MedeExecutionBackend.BUILTIN_SAFE
    )

    private fun err(
        session: MedeTerminalSession,
        cmd: String,
        errText: String,
        code: Int,
        started: Long,
        backend: MedeExecutionBackend = MedeExecutionBackend.BUILTIN_SAFE
    ) = MedeCommandRecord(
        sessionId = session.sessionId,
        command = cmd,
        stdout = "",
        stderr = errText.take(MAX_OUTPUT_CHARS),
        exitCode = code,
        workingDirRelative = getSession(session.sessionId)?.workingDirRelative ?: session.workingDirRelative,
        durationMs = System.currentTimeMillis() - started,
        backend = backend
    )

    private fun recordOutput(
        session: MedeTerminalSession,
        cmd: String,
        out: String,
        errOut: String,
        code: Int,
        backend: MedeExecutionBackend,
        started: Long,
        timedOut: Boolean = false,
        cancelled: Boolean = false
    ): MedeCommandRecord {
        val rec = MedeCommandRecord(
            sessionId = session.sessionId,
            command = cmd,
            stdout = out.take(MAX_OUTPUT_CHARS),
            stderr = errOut.take(MAX_OUTPUT_CHARS),
            exitCode = code,
            workingDirRelative = session.workingDirRelative,
            durationMs = System.currentTimeMillis() - started,
            backend = backend,
            timedOut = timedOut,
            cancelled = cancelled
        )
        return recordAndStore(session.sessionId, rec)
    }

    private fun recordAndStore(sessionId: String, rec: MedeCommandRecord): MedeCommandRecord {
        val buf = getTerminalBuffer(sessionId)
        buf.writeLine("$ ${rec.command}")
        if (rec.stdout.isNotBlank()) buf.writeLine(rec.stdout)
        if (rec.stderr.isNotBlank()) buf.writeLine("[stderr] ${rec.stderr}")
        updateSession(sessionId) { s ->
            s.copy(outputs = (s.outputs + rec).takeLast(MAX_OUTPUTS_PER_SESSION))
        }
        return rec
    }

    private fun updateSession(sessionId: String, transform: (MedeTerminalSession) -> MedeTerminalSession) {
        _sessions.update { list -> list.map { if (it.sessionId == sessionId) transform(it) else it } }
    }

    private val HELP_TEXT = """
        MEDE Isolated Terminal — Built-In & Native Probe Commands:
          Files:    pwd, ls [dir], cd <dir>, cat <file>, mkdir <dir>, touch <file>, rm <path>, cp <src> <dst>, mv <src> <dst>
          Utils:    grep <pat> <file>, wc <file>, sha256 <file>, zip <out.zip> <src>, unzip <in.zip> [dest], json <file>, curl <https://...>
          Runtimes: git <cmd> (JGit), node/js [-e code|file.js] (NodeMobileBridge/Rhino), npm status|inspect, termux status|verify <zip>
          System:   uname, free, df, env, history, sessions, echo <text>
          Packages: pkg list | pkg doctor | pkg recover | pkg verify <id> | pkg remove <id>
          Native:   Only allowlisted executables actually installed locally run via ProcessBuilder. Unbundled runtimes return exit 127 (cloud fallback).
    """.trimIndent()
}
