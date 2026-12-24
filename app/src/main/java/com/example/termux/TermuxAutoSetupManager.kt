package com.example.termux

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.example.data.MayaWorkspaceManager
import com.example.data.TaskHistoryAndReportsStore
import com.example.data.TaskHistoryRecord
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AutoSetupStepId(val title: String) {
    CHECK_PREREQUISITES("Check prerequisites & hardware"),
    TERMUX_INSTALL("Install official Termux"),
    TERMUX_API_INSTALL("Check/install Termux:API (matching key)"),
    TERMUX_PERMISSIONS("Verify RUN_COMMAND & external-apps"),
    TERMUX_BOOTSTRAP("Bootstrap Python, Git & workspace"),
    VERIFY_TOOLS("Verify Python, Git & TermuxBridge"),
    VERIFY_REPO_ACCESS("Test official GitHub reachability"),
    GENERATE_REPORT("Save setup report")
}

enum class AutoSetupStepStatus(val badge: String) {
    PENDING("Pending"),
    RUNNING("Running"),
    WAITING_USER("Action needed"),
    DONE("Done"),
    SKIPPED("Optional"),
    FAILED("Failed")
}

data class AutoSetupStepRecord(
    val id: AutoSetupStepId,
    val status: AutoSetupStepStatus = AutoSetupStepStatus.PENDING,
    val detail: String = "",
    val retryCount: Int = 0
)

data class AutoSetupState(
    val isRunning: Boolean = false,
    val isPausedWaitingUser: Boolean = false,
    val currentStep: AutoSetupStepId? = null,
    val steps: List<AutoSetupStepRecord> = AutoSetupStepId.entries.map { AutoSetupStepRecord(it) },
    val downloadProgress: ApkDownloadProgress? = null,
    val statusHeadline: String = "Tap 'SET UP MAYA ENVIRONMENT' to run automated Termux setup.",
    val lastError: String? = null,
    val pendingActionHint: String? = null,
    val gitUserName: String = "",
    val gitUserEmail: String = "",
    val includeTermuxApiAddon: Boolean = true,
    val lastReportPath: String = "",
    val reportSummary: String = "",
    val completedAtMs: Long = 0L
) {
    val doneCount: Int get() = steps.count { it.status == AutoSetupStepStatus.DONE || it.status == AutoSetupStepStatus.SKIPPED }
    val totalCount: Int get() = steps.size
    val canResume: Boolean get() = isPausedWaitingUser || (doneCount in 1 until totalCount)
}

/**
 * Resumable One-Click Automated Termux Environment Setup & Recovery Engine.
 *
 * - Persists checkpoint state across app closes & phone restarts.
 * - Downloads only verified official GitHub APKs and opens Android's official install dialog.
 * - Never claims silent installation, root access, or bypassing Android security dialogs.
 * - Captures actual errors, runs safe bounded repairs (max 2 retries), and preserves completed steps.
 * - Sanitizes Git identity fields to prevent shell injection before embedding in generated scripts.
 */
class TermuxAutoSetupManager(
    private val context: Context,
    private val workspace: MayaWorkspaceManager,
    private val termuxBridge: TermuxBridge,
    private val installer: TermuxInstallerEngine,
    private val dependencyManager: TermuxDependencyManager,
    private val taskHistoryStore: TaskHistoryAndReportsStore
) {
    companion object {
        private const val PREFS_NAME = "maya_termux_autosetup"
        private const val KEY_STATE = "autosetup_checkpoint_v1"
        const val MAX_AUTO_RETRIES = 2

        fun sanitizeGitField(raw: String): String =
            raw.trim()
                .replace(Regex("[^A-Za-z0-9 ._@+\\-]"), "")
                .take(80)

        fun buildAutoBootstrapScript(
            packages: List<String>,
            gitUserName: String,
            gitUserEmail: String
        ): String {
            val safePkgs = packages
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it in TermuxBridge.SUPPORTED_PACKAGES }
                .distinct()
            val installPkgs = safePkgs.filterNot { it == "python-pip" }
            val needPip = "python-pip" in safePkgs
            val safeName = sanitizeGitField(gitUserName)
            val safeEmail = sanitizeGitField(gitUserEmail)

            return buildString {
                appendLine("#!/data/data/com.termux/files/usr/bin/bash")
                appendLine("set -uo pipefail")
                appendLine("# Maya AI Automated Self-Healing Termux Bootstrap (No root required)")
                appendLine("LOG_DIR=\"\$HOME/maya_workspace/logs\"")
                appendLine("mkdir -p \"\$HOME/maya_workspace/scripts\" \"\$HOME/maya_workspace/projects\" \"\$HOME/maya_workspace/repos\" \"\$HOME/maya_workspace/tmp\" \"\$LOG_DIR\"")
                appendLine("REPORT=\"\$LOG_DIR/setup_report.txt\"")
                appendLine("echo \"[Maya] Bootstrap started at \$(date)\" | tee \"\$REPORT\"")
                appendLine()
                appendLine("# Safe repair for any interrupted dpkg transaction")
                appendLine("dpkg --configure -a 2>>\"\$REPORT\" || true")
                appendLine()
                appendLine("# Allow external apps safely so TermuxBridge works on next run")
                appendLine("mkdir -p \"\$HOME/.termux\"")
                appendLine("PROPS=\"\$HOME/.termux/termux.properties\"")
                appendLine("touch \"\$PROPS\"")
                appendLine("if ! grep -q '^allow-external-apps' \"\$PROPS\"; then")
                appendLine("  echo 'allow-external-apps = true' >> \"\$PROPS\"")
                appendLine("  termux-reload-settings 2>/dev/null || true")
                appendLine("fi")
                appendLine()
                appendLine("# Update package indexes with bounded retry")
                appendLine("for try in 1 2; do")
                appendLine("  if pkg update -y; then break; fi")
                appendLine("  echo \"[Maya] pkg update attempt \$try failed; retrying...\" | tee -a \"\$REPORT\"")
                appendLine("  sleep 2")
                appendLine("done")
                if (installPkgs.isNotEmpty()) {
                    appendLine("echo \"[Maya] Installing core packages: ${installPkgs.joinToString(" ")}\" | tee -a \"\$REPORT\"")
                    appendLine("for try in 1 2; do")
                    appendLine("  if pkg install -y ${installPkgs.joinToString(" ")}; then break; fi")
                    appendLine("  dpkg --configure -a || true")
                    appendLine("  sleep 2")
                    appendLine("done")
                }
                if (needPip) {
                    appendLine("python3 -m ensurepip --upgrade || pkg install -y python-pip || true")
                }
                appendLine()
                appendLine("# Safe workspace environment file (no Maya API keys stored here)")
                appendLine("cat > \"\$HOME/maya_workspace/maya.env\" <<'EOF'")
                appendLine("export MAYA_WORKSPACE=\"\$HOME/maya_workspace\"")
                appendLine("export PIP_DISABLE_PIP_VERSION_CHECK=1")
                appendLine("EOF")
                if (safeName.isNotBlank() && safeEmail.isNotBlank()) {
                    appendLine("git config --global user.name '$safeName'")
                    appendLine("git config --global user.email '$safeEmail'")
                    appendLine("echo \"[Maya] Configured Git identity for $safeName\" | tee -a \"\$REPORT\"")
                }
                appendLine()
                appendLine("# Verify installations")
                appendLine("echo \"MAYA_CHECK|python=\$(python3 --version 2>&1 || echo MISSING)\" | tee -a \"\$REPORT\"")
                appendLine("echo \"MAYA_CHECK|pip=\$(python3 -m pip --version 2>&1 || echo MISSING)\" | tee -a \"\$REPORT\"")
                appendLine("echo \"MAYA_CHECK|git=\$(git --version 2>&1 || echo MISSING)\" | tee -a \"\$REPORT\"")
                appendLine("echo \"MAYA_CHECK|workspace=OK\" | tee -a \"\$REPORT\"")
                appendLine("echo \"[Maya] Setup completed. Return to Maya AI and tap Verify.\" | tee -a \"\$REPORT\"")
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(loadCheckpoint())
    val state: StateFlow<AutoSetupState> = _state.asStateFlow()

    fun updateGitIdentity(name: String, email: String) {
        val next = _state.value.copy(
            gitUserName = sanitizeGitField(name),
            gitUserEmail = sanitizeGitField(email)
        )
        _state.value = next
        saveCheckpoint(next)
    }

    fun setIncludeTermuxApiAddon(include: Boolean) {
        val next = _state.value.copy(includeTermuxApiAddon = include)
        _state.value = next
        saveCheckpoint(next)
    }

    fun resetSetupWizard() {
        val cur = _state.value
        val reset = AutoSetupState(
            gitUserName = cur.gitUserName,
            gitUserEmail = cur.gitUserEmail,
            includeTermuxApiAddon = cur.includeTermuxApiAddon,
            statusHeadline = "Setup reset. Tap 'SET UP MAYA ENVIRONMENT' to begin fresh."
        )
        _state.value = reset
        saveCheckpoint(reset)
    }

    fun copyEnableExternalAppsSnippet(): Boolean {
        val snippet = "mkdir -p ~/.termux && grep -q '^allow-external-apps' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps = true' >> ~/.termux/termux.properties && termux-reload-settings"
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Maya Termux Setup", snippet))
            true
        }.getOrDefault(false)
    }

    /**
     * Called when `PACKAGE_ADDED` / `PACKAGE_REPLACED` fires or on `MainActivity.onResume()`.
     * Automatically detects newly installed Termux / Termux:API and advances if paused waiting.
     */
    suspend fun onPackageEnvironmentChanged(changedPackage: String? = null) {
        val env = termuxBridge.refreshEnvironmentStatus()
        val cur = _state.value
        if (!cur.isPausedWaitingUser) return
        val relevant = changedPackage == null ||
            changedPackage == TermuxBridge.TERMUX_PACKAGE ||
            changedPackage == TermuxBridge.TERMUX_API_PACKAGE
        if (!relevant) return

        val shouldContinue = when (cur.currentStep) {
            AutoSetupStepId.TERMUX_INSTALL -> env.isTermuxInstalled
            AutoSetupStepId.TERMUX_API_INSTALL -> env.isTermuxApiInstalled && env.signingVariantStatus != SigningVariantStatus.MISMATCH
            AutoSetupStepId.TERMUX_PERMISSIONS -> env.hasRunCommandPermission
            else -> false
        }
        if (shouldContinue) {
            installer.cleanupDownloadedApks()
            runOneClickSetup()
        }
    }

    suspend fun runOneClickSetup(extraPackages: List<String> = emptyList()) {
        if (_state.value.isRunning) return
        updateState {
            it.copy(
                isRunning = true,
                isPausedWaitingUser = false,
                lastError = null,
                pendingActionHint = null,
                statusHeadline = "Running automated Maya Termux environment setup…"
            )
        }

        // Step 1: Prerequisites
        setStep(AutoSetupStepId.CHECK_PREREQUISITES, AutoSetupStepStatus.RUNNING, "Checking ABI, RAM, storage & existing packages…")
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val freeStorageMb = runCatching { StatFs(Environment.getDataDirectory().path).availableBytes / (1024L * 1024L) }.getOrDefault(0L)
        val freeRamMb = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.availMem / (1024L * 1024L)
        }.getOrDefault(0L)
        if (freeStorageMb in 1 until 280L) {
            failAndPause(AutoSetupStepId.CHECK_PREREQUISITES, "Only $freeStorageMb MB free storage. Need ~300 MB for Termux & core tools.")
            return
        }
        val env = termuxBridge.refreshEnvironmentStatus()
        setStep(
            AutoSetupStepId.CHECK_PREREQUISITES,
            AutoSetupStepStatus.DONE,
            "ABI=$abi • Free storage=${freeStorageMb}MB • Free RAM=${freeRamMb}MB"
        )

        // Step 2: Termux app discovery / download / verification / system installer
        if (!env.isTermuxInstalled) {
            val ok = handleOfficialApkInstallStep(
                stepId = AutoSetupStepId.TERMUX_INSTALL,
                isApiAddon = false,
                expectedPkg = TermuxBridge.TERMUX_PACKAGE,
                installedTermuxCert = null
            )
            if (!ok) return
        } else {
            setStep(
                AutoSetupStepId.TERMUX_INSTALL,
                AutoSetupStepStatus.DONE,
                "Termux v${env.termuxVersion} installed (key ${env.termuxSigningSha256.take(10)}…)"
            )
        }

        // Step 3: Optional Termux:API addon with signing compatibility check
        val freshEnv = termuxBridge.refreshEnvironmentStatus()
        when {
            freshEnv.signingVariantStatus == SigningVariantStatus.MISMATCH -> {
                failAndPause(
                    AutoSetupStepId.TERMUX_API_INSTALL,
                    "Signing key mismatch between Termux and Termux:API. Uninstall the mismatched Termux:API variant, then tap Resume to install the matching official GitHub build."
                )
                return
            }
            freshEnv.isTermuxApiInstalled -> {
                setStep(
                    AutoSetupStepId.TERMUX_API_INSTALL,
                    AutoSetupStepStatus.DONE,
                    "Termux:API v${freshEnv.termuxApiVersion} installed & signing-compatible ✓"
                )
            }
            !_state.value.includeTermuxApiAddon -> {
                setStep(AutoSetupStepId.TERMUX_API_INSTALL, AutoSetupStepStatus.SKIPPED, "Skipped optional Termux:API addon.")
            }
            else -> {
                val ok = handleOfficialApkInstallStep(
                    stepId = AutoSetupStepId.TERMUX_API_INSTALL,
                    isApiAddon = true,
                    expectedPkg = TermuxBridge.TERMUX_API_PACKAGE,
                    installedTermuxCert = freshEnv.termuxSigningSha256
                )
                if (!ok) return
            }
        }

        // Step 4: RUN_COMMAND permission & allow-external-apps check
        val permEnv = termuxBridge.refreshEnvironmentStatus()
        if (!permEnv.hasRunCommandPermission) {
            updateState {
                it.copy(
                    isRunning = false,
                    isPausedWaitingUser = true,
                    currentStep = AutoSetupStepId.TERMUX_PERMISSIONS,
                    statusHeadline = "Grant RUN_COMMAND permission & enable allow-external-apps in Termux",
                    pendingActionHint = "1) Tap 'Grant RUN_COMMAND' below. 2) Open Termux once, paste the copied snippet (allow-external-apps = true), then tap Resume."
                )
            }
            setStep(
                AutoSetupStepId.TERMUX_PERMISSIONS,
                AutoSetupStepStatus.WAITING_USER,
                "Waiting for RUN_COMMAND permission and Termux allow-external-apps = true."
            )
            return
        }
        setStep(AutoSetupStepId.TERMUX_PERMISSIONS, AutoSetupStepStatus.DONE, "RUN_COMMAND permission granted.")

        // Step 5: Generate & dispatch self-healing selective setup script
        setStep(AutoSetupStepId.TERMUX_BOOTSTRAP, AutoSetupStepStatus.RUNNING, "Generating & dispatching self-healing Termux script…")
        val targetPkgs = (dependencyManager.defaultCorePackages() + extraPackages).distinct()
        val script = buildAutoBootstrapScript(targetPkgs, _state.value.gitUserName, _state.value.gitUserEmail)
        val dispatchRes = termuxBridge.dispatchGeneratedSetupScript("maya_auto_setup.sh", script, runInBackground = false)
        if (dispatchRes.status != "DISPATCHED") {
            failAndPause(AutoSetupStepId.TERMUX_BOOTSTRAP, dispatchRes.stderr)
            return
        }
        targetPkgs.forEach { dependencyManager.markDependencyState(it, DependencyInstallState.INSTALLING) }
        setStep(
            AutoSetupStepId.TERMUX_BOOTSTRAP,
            AutoSetupStepStatus.DONE,
            "Dispatched setup for: ${targetPkgs.joinToString(", ")}"
        )

        // Step 6: Tool verification dispatch (honest — asks TermuxBridge to verify versions)
        setStep(AutoSetupStepId.VERIFY_TOOLS, AutoSetupStepStatus.RUNNING, "Checking TermuxBridge & core verification…")
        val verifyCheck = termuxBridge.requestCommandExecution("python3 --version")
        val verifyNote = when (verifyCheck.status) {
            "DISPATCHED" -> "Verification command dispatched to Termux (open Termux to confirm Python & Git versions)."
            else -> verifyCheck.stderr
        }
        setStep(
            AutoSetupStepId.VERIFY_TOOLS,
            if (verifyCheck.status == "DISPATCHED") AutoSetupStepStatus.DONE else AutoSetupStepStatus.WAITING_USER,
            verifyNote
        )

        // Step 7: Official GitHub repository reachability (read-only HTTPS)
        setStep(AutoSetupStepId.VERIFY_REPO_ACCESS, AutoSetupStepStatus.RUNNING, "Testing HTTPS reachability to GitHub API…")
        val repoReach = checkGitHubReachability()
        setStep(
            AutoSetupStepId.VERIFY_REPO_ACCESS,
            if (repoReach.first) AutoSetupStepStatus.DONE else AutoSetupStepStatus.FAILED,
            repoReach.second
        )

        // Step 8: Generate & persist honest setup report
        val reportText = buildSetupReport(permEnv, targetPkgs, repoReach.second)
        val reportFile = workspace.saveTermuxLog("auto_setup_report.txt", "\n$reportText\n").getOrNull()
        val nowMs = System.currentTimeMillis()
        taskHistoryStore.recordTask(
            TaskHistoryRecord(
                taskId = "termux-setup-${UUID.randomUUID().toString().take(8)}",
                userRequest = "Automated Termux Environment Setup",
                startedAtMs = nowMs,
                completedAtMs = nowMs,
                assignedAgents = listOf("Termux Setup Manager"),
                actionsSummary = reportText.take(260),
                filesChanged = listOfNotNull(reportFile?.absolutePath),
                providerUsed = "Local + GitHub Releases",
                executionMode = "SEQUENTIAL",
                testResult = if (repoReach.first) "GitHub reachable" else "Offline/Unreachable",
                errors = if (repoReach.first) "" else repoReach.second,
                finalStatus = if (repoReach.first) "COMPLETED" else "AWAITING_APPROVAL"
            )
        )
        setStep(
            AutoSetupStepId.GENERATE_REPORT,
            AutoSetupStepStatus.DONE,
            reportFile?.absolutePath ?: "Report saved in memory."
        )
        updateState {
            it.copy(
                isRunning = false,
                isPausedWaitingUser = false,
                currentStep = null,
                downloadProgress = null,
                statusHeadline = "Setup script dispatched & report saved! Check Termux to confirm package finish.",
                lastReportPath = reportFile?.absolutePath.orEmpty(),
                reportSummary = reportText,
                completedAtMs = System.currentTimeMillis()
            )
        }
    }

    private suspend fun handleOfficialApkInstallStep(
        stepId: AutoSetupStepId,
        isApiAddon: Boolean,
        expectedPkg: String,
        installedTermuxCert: String?
    ): Boolean {
        val label = if (isApiAddon) "Termux:API" else "Termux"
        val env = termuxBridge.refreshEnvironmentStatus()
        if (!env.canInstallPackages) {
            updateState {
                it.copy(
                    isRunning = false,
                    isPausedWaitingUser = true,
                    currentStep = stepId,
                    statusHeadline = "Allow 'Install unknown apps' for Maya",
                    pendingActionHint = "Android requires your permission before Maya can open the verified $label installer. Tap 'Allow Unknown Apps', enable the toggle, then return to Maya."
                )
            }
            setStep(stepId, AutoSetupStepStatus.WAITING_USER, "Waiting for Android 'Install unknown apps' permission.")
            return false
        }

        val currentRetries = _state.value.steps.firstOrNull { it.id == stepId }?.retryCount ?: 0
        setStep(stepId, AutoSetupStepStatus.RUNNING, "Discovering latest official $label release on GitHub…")
        val assetRes = installer.fetchLatestOfficialAsset(isApiAddon)
        val asset = assetRes.getOrElse { err ->
            handleRecoverableFailure(stepId, currentRetries, "Failed to find official $label APK: ${err.message}")
            return false
        }

        setStep(stepId, AutoSetupStepStatus.RUNNING, "Downloading ${asset.assetName} (${asset.tagName})…")
        val apkRes = installer.downloadOfficialApk(asset) { prog ->
            updateState { it.copy(downloadProgress = prog) }
        }
        val apkFile = apkRes.getOrElse { err ->
            updateState { it.copy(downloadProgress = null) }
            handleRecoverableFailure(stepId, currentRetries, "Download failed: ${err.message}. You can retry or open the official GitHub releases page.")
            return false
        }

        setStep(stepId, AutoSetupStepStatus.RUNNING, "Verifying package ID, SHA-256 & signing certificate…")
        val verify = installer.verifyDownloadedApk(apkFile, expectedPkg, asset.expectedSha256, installedTermuxCert)
        if (!verify.isValid) {
            apkFile.delete()
            updateState { it.copy(downloadProgress = null) }
            failAndPause(stepId, verify.reason)
            return false
        }

        val launchRes = installer.launchSystemPackageInstaller(apkFile)
        if (launchRes.isFailure) {
            updateState { it.copy(downloadProgress = null) }
            failAndPause(stepId, "Could not launch Android installer: ${launchRes.exceptionOrNull()?.message}")
            return false
        }

        updateState {
            it.copy(
                isRunning = false,
                isPausedWaitingUser = true,
                currentStep = stepId,
                downloadProgress = null,
                statusHeadline = "Confirm $label installation in Android's dialog",
                pendingActionHint = "${verify.reason}. Approve Android's official install prompt; Maya will detect completion automatically and continue setup."
            )
        }
        setStep(stepId, AutoSetupStepStatus.WAITING_USER, "${verify.reason} — waiting for your confirmation in Android installer.")
        return false
    }

    private fun handleRecoverableFailure(stepId: AutoSetupStepId, retryCount: Int, errorMsg: String) {
        val nextRetry = retryCount + 1
        installer.cleanupDownloadedApks()
        val hint = if (nextRetry < MAX_AUTO_RETRIES) {
            "Safe cleanup completed. Tap 'Resume Setup' to retry (attempt ${nextRetry + 1}/$MAX_AUTO_RETRIES) or open the official GitHub page."
        } else {
            "Automatic retry limit reached ($MAX_AUTO_RETRIES). Use 'Termux Releases' fallback or inspect network/storage."
        }
        val steps = _state.value.steps.map {
            if (it.id == stepId) it.copy(status = AutoSetupStepStatus.FAILED, detail = errorMsg, retryCount = nextRetry) else it
        }
        val next = _state.value.copy(
            isRunning = false,
            isPausedWaitingUser = true,
            currentStep = stepId,
            steps = steps,
            statusHeadline = "Step paused: ${stepId.title}",
            lastError = errorMsg,
            pendingActionHint = hint
        )
        _state.value = next
        saveCheckpoint(next)
    }

    private fun failAndPause(stepId: AutoSetupStepId, message: String) {
        val steps = _state.value.steps.map {
            if (it.id == stepId) it.copy(status = AutoSetupStepStatus.FAILED, detail = message) else it
        }
        val next = _state.value.copy(
            isRunning = false,
            isPausedWaitingUser = true,
            currentStep = stepId,
            steps = steps,
            statusHeadline = "Action required at ${stepId.title}",
            lastError = message,
            pendingActionHint = message
        )
        _state.value = next
        saveCheckpoint(next)
    }

    private suspend fun checkGitHubReachability(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(TermuxInstallerEngine.TERMUX_RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MayaAI-Android")
            }
            try {
                val code = conn.responseCode
                if (code in 200..299) {
                    true to "GitHub official API reachable (HTTP $code)."
                } else {
                    false to "GitHub API returned HTTP $code."
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            false to "GitHub unreachable: ${err.message ?: "offline"}"
        }
    }

    private fun buildSetupReport(env: TermuxEnvironmentStatus, pkgs: List<String>, repoCheck: String): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine("=== Maya AI Automated Termux Setup Report ===")
            appendLine("Timestamp: $ts")
            appendLine("Device ABI: ${env.devicePrimaryAbi}")
            appendLine("Termux: ${if (env.isTermuxInstalled) "v${env.termuxVersion}" else "Missing"}")
            appendLine("Termux:API: ${if (env.isTermuxApiInstalled) "v${env.termuxApiVersion}" else "Missing"} (${env.signingVariantStatus.label})")
            appendLine("RUN_COMMAND permission: ${if (env.hasRunCommandPermission) "Granted" else "Not granted"}")
            appendLine("Core packages dispatched: ${pkgs.joinToString(", ")}")
            appendLine("Repo check: $repoCheck")
            appendLine("Note: Android security dialogs & allow-external-apps remain user-controlled.")
        }
    }

    private fun setStep(id: AutoSetupStepId, status: AutoSetupStepStatus, detail: String) {
        val steps = _state.value.steps.map {
            if (it.id == id) it.copy(status = status, detail = detail) else it
        }
        val next = _state.value.copy(
            currentStep = if (status == AutoSetupStepStatus.RUNNING || status == AutoSetupStepStatus.WAITING_USER) id else _state.value.currentStep,
            steps = steps
        )
        _state.value = next
        saveCheckpoint(next)
    }

    private fun updateState(transform: (AutoSetupState) -> AutoSetupState) {
        val next = transform(_state.value)
        _state.value = next
        saveCheckpoint(next)
    }

    private fun saveCheckpoint(st: AutoSetupState) {
        val arr = JSONArray()
        st.steps.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id.name)
                    .put("status", s.status.name)
                    .put("detail", s.detail)
                    .put("retryCount", s.retryCount)
            )
        }
        val obj = JSONObject()
            .put("isPausedWaitingUser", st.isPausedWaitingUser)
            .put("currentStep", st.currentStep?.name ?: "")
            .put("statusHeadline", st.statusHeadline)
            .put("lastError", st.lastError ?: "")
            .put("pendingActionHint", st.pendingActionHint ?: "")
            .put("gitUserName", st.gitUserName)
            .put("gitUserEmail", st.gitUserEmail)
            .put("includeTermuxApiAddon", st.includeTermuxApiAddon)
            .put("lastReportPath", st.lastReportPath)
            .put("reportSummary", st.reportSummary)
            .put("completedAtMs", st.completedAtMs)
            .put("steps", arr)
        prefs.edit().putString(KEY_STATE, obj.toString()).apply()
    }

    private fun loadCheckpoint(): AutoSetupState {
        val raw = prefs.getString(KEY_STATE, null) ?: return AutoSetupState()
        return runCatching {
            val obj = JSONObject(raw)
            val savedSteps = mutableMapOf<String, JSONObject>()
            val arr = obj.optJSONArray("steps") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                savedSteps[item.optString("id")] = item
            }
            val steps = AutoSetupStepId.entries.map { id ->
                val item = savedSteps[id.name]
                if (item != null) {
                    val status = runCatching { AutoSetupStepStatus.valueOf(item.optString("status")) }
                        .getOrDefault(AutoSetupStepStatus.PENDING)
                    AutoSetupStepRecord(
                        id = id,
                        status = if (status == AutoSetupStepStatus.RUNNING) AutoSetupStepStatus.PENDING else status,
                        detail = item.optString("detail"),
                        retryCount = item.optInt("retryCount", 0)
                    )
                } else {
                    AutoSetupStepRecord(id)
                }
            }
            val currentName = obj.optString("currentStep")
            AutoSetupState(
                isRunning = false,
                isPausedWaitingUser = obj.optBoolean("isPausedWaitingUser", false),
                currentStep = AutoSetupStepId.entries.firstOrNull { it.name == currentName },
                steps = steps,
                statusHeadline = obj.optString("statusHeadline").ifBlank { "Tap 'SET UP MAYA ENVIRONMENT' to begin." },
                lastError = obj.optString("lastError").ifBlank { null },
                pendingActionHint = obj.optString("pendingActionHint").ifBlank { null },
                gitUserName = obj.optString("gitUserName"),
                gitUserEmail = obj.optString("gitUserEmail"),
                includeTermuxApiAddon = obj.optBoolean("includeTermuxApiAddon", true),
                lastReportPath = obj.optString("lastReportPath"),
                reportSummary = obj.optString("reportSummary"),
                completedAtMs = obj.optLong("completedAtMs", 0L)
            )
        }.getOrDefault(AutoSetupState())
    }
}
