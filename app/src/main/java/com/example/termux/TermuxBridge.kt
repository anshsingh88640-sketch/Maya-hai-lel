package com.example.termux

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.data.MayaWorkspaceManager
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class SigningVariantStatus(val label: String) {
    TERMUX_MISSING("Termux not installed"),
    API_NOT_INSTALLED("Termux:API optional / missing"),
    COMPATIBLE("Matching signing keys ✓"),
    MISMATCH("Signing key mismatch!")
}

data class TermuxEnvironmentStatus(
    val isTermuxInstalled: Boolean = false,
    val termuxVersion: String = "Not installed",
    val termuxVersionCode: Long = 0L,
    val termuxSigningSha256: String = "",
    val termuxInstallerPackage: String = "",
    val isTermuxApiInstalled: Boolean = false,
    val termuxApiVersion: String = "Not installed",
    val termuxApiVersionCode: Long = 0L,
    val termuxApiSigningSha256: String = "",
    val signingVariantStatus: SigningVariantStatus = SigningVariantStatus.TERMUX_MISSING,
    val hasRunCommandPermission: Boolean = false,
    val canInstallPackages: Boolean = false,
    val lastSetupScriptPath: String = "",
    val devicePrimaryAbi: String = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
    val guidanceNote: String = "Tap Refresh to inspect real Termux installation state."
)

data class TermuxCommandResult(
    val taskId: String = UUID.randomUUID().toString(),
    val command: String,
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val durationMs: Long,
    val status: String // DISPATCHED / AWAITING_APPROVAL / REJECTED / MISSING_TERMUX / MISSING_PERMISSION
)

enum class TermuxCommandSafety {
    ALLOWLISTED_ROUTINE,
    REQUIRES_APPROVAL,
    BLOCKED_DANGEROUS
}

/**
 * Termux Setup Manager & Controlled `TermuxBridge`.
 *
 * Security & honesty invariants:
 * - Detects real `com.termux` and `com.termux.api` packages via `PackageManager`.
 * - Never claims silent app installation or bypasses Android install dialogs.
 * - Never requires root access.
 * - Validates commands against a strict dangerous-pattern blocklist and routine allowlist.
 * - Routes package installs & non-allowlisted commands through `UniversalPermissionCenter`.
 * - Saves reproducible setup scripts & logs inside `Maya/Termux/`.
 */
class TermuxBridge(
    private val context: Context,
    private val workspace: MayaWorkspaceManager
) {
    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val TERMUX_API_PACKAGE = "com.termux.api"
        const val PERM_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
        const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        const val OFFICIAL_TERMUX_RELEASES_URL = "https://github.com/termux/termux-app/releases"
        const val OFFICIAL_TERMUX_API_RELEASES_URL = "https://github.com/termux/termux-api/releases"

        val SUPPORTED_PACKAGES: List<String> = listOf(
            "git", "python", "python-pip", "nodejs", "openssh", "curl", "wget",
            "clang", "cmake", "make", "pkg-config", "zip", "unzip", "jq", "rsync"
        )

        private val ROUTINE_ALLOWLIST = setOf(
            "python3 --version",
            "python --version",
            "git --version",
            "git status",
            "node --version",
            "pkg list-installed",
            "uname -a",
            "df -h",
            "pwd",
            "ls -la"
        )

        private val DANGEROUS_PATTERNS = listOf(
            Regex("""(?i)\brm\s+-[a-z]*r[a-z]*f[a-z]*\s+(/|\*|~)"""),
            Regex("""(?i)(curl|wget).*?\|\s*(sh|bash|zsh|python)"""),
            Regex("""(?i)\b(su|sudo|doas)\b"""),
            Regex("""(?i)\bchmod\s+777\s+/"""),
            Regex("""(?i)\bmkfs\b|\bdd\s+if="""),
            Regex("""(?i):\s*\(\s*\)\s*\{.*?\}\s*;"""), // fork bomb
            Regex("""[;&|`]\s*(rm|curl|wget|su|dd|mkfs)\b""")
        )

        fun classifyCommandSafety(rawCommand: String): TermuxCommandSafety {
            val cleaned = rawCommand.trim()
            if (cleaned.isEmpty()) return TermuxCommandSafety.BLOCKED_DANGEROUS
            if (DANGEROUS_PATTERNS.any { it.containsMatchIn(cleaned) }) {
                return TermuxCommandSafety.BLOCKED_DANGEROUS
            }
            if (cleaned in ROUTINE_ALLOWLIST) {
                return TermuxCommandSafety.ALLOWLISTED_ROUTINE
            }
            return TermuxCommandSafety.REQUIRES_APPROVAL
        }

        fun buildSelectiveSetupScript(selectedPackages: List<String>): String {
            val safePkgs = selectedPackages
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it in SUPPORTED_PACKAGES }
                .distinct()
            val pkgsToInstall = safePkgs.filterNot { it == "python-pip" }
            val installPip = "python-pip" in safePkgs

            return buildString {
                appendLine("#!/data/data/com.termux/files/usr/bin/bash")
                appendLine("set -euo pipefail")
                appendLine("# Maya AI selective Termux environment bootstrap")
                appendLine("# No root required. Only packages selected by the user are installed.")
                appendLine("echo \"[Maya] Updating Termux package index...\"")
                appendLine("pkg update -y")
                if (pkgsToInstall.isNotEmpty()) {
                    appendLine("echo \"[Maya] Installing selected packages: ${pkgsToInstall.joinToString(" ")}\"")
                    appendLine("pkg install -y ${pkgsToInstall.joinToString(" ")}")
                }
                if (installPip) {
                    appendLine("echo \"[Maya] Ensuring Python pip is available...\"")
                    appendLine("python3 -m ensurepip --upgrade || pkg install -y python-pip")
                }
                appendLine("mkdir -p \"\$HOME/maya_workspace/scripts\" \"\$HOME/maya_workspace/logs\"")
                appendLine("echo \"[Maya] Termux environment ready!\"")
            }
        }
    }

    private val _status = MutableStateFlow(TermuxEnvironmentStatus())
    val status: StateFlow<TermuxEnvironmentStatus> = _status.asStateFlow()

    private val _commandHistory = MutableStateFlow<List<TermuxCommandResult>>(emptyList())
    val commandHistory: StateFlow<List<TermuxCommandResult>> = _commandHistory.asStateFlow()

    init {
        refreshEnvironmentStatus()
    }

    fun refreshEnvironmentStatus(): TermuxEnvironmentStatus {
        val termuxInfo = getPackageInfoOrNull(TERMUX_PACKAGE)
        val apiInfo = getPackageInfoOrNull(TERMUX_API_PACKAGE)
        val termuxCert = termuxInfo?.let { extractSigningSha256(it) }.orEmpty()
        val apiCert = apiInfo?.let { extractSigningSha256(it) }.orEmpty()
        val variantStatus = computeSigningCompatibility(
            hasTermux = termuxInfo != null,
            termuxCertSha256 = termuxCert,
            hasTermuxApi = apiInfo != null,
            apiCertSha256 = apiCert
        )
        val hasPerm = context.checkSelfPermission(PERM_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED
        val canInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
        val installerPkg = if (termuxInfo != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    context.packageManager.getInstallSourceInfo(TERMUX_PACKAGE).installingPackageName.orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getInstallerPackageName(TERMUX_PACKAGE).orEmpty()
                }
            }.getOrDefault("")
        } else {
            ""
        }
        val scriptPath = workspace.resolveFolder("Termux/Setup").resolve("maya_termux_setup.sh").absolutePath
        val guidance = when {
            termuxInfo == null && !canInstall ->
                "Termux is missing. Allow 'Install unknown apps' for Maya so she can download the verified official GitHub APK and open Android's installer."
            termuxInfo == null ->
                "Termux is not installed. Tap 'SET UP MAYA ENVIRONMENT' to download the verified official APK and launch Android's installer."
            variantStatus == SigningVariantStatus.MISMATCH ->
                "Termux and Termux:API come from different signing sources (e.g., F-Droid vs GitHub). Install matching official GitHub releases so both share permissions."
            apiInfo == null ->
                "Termux detected! Termux:API is optional and missing — auto-setup can install the matching official GitHub variant."
            !hasPerm ->
                "Termux ready! Grant RUN_COMMAND permission and ensure 'allow-external-apps = true' is set in ~/.termux/termux.properties."
            else ->
                "Termux, Termux:API, and RUN_COMMAND are ready with matching signing keys."
        }
        val next = TermuxEnvironmentStatus(
            isTermuxInstalled = termuxInfo != null,
            termuxVersion = termuxInfo?.versionName ?: "Not installed",
            termuxVersionCode = termuxInfo?.longVersionCodeCompat() ?: 0L,
            termuxSigningSha256 = termuxCert,
            termuxInstallerPackage = installerPkg,
            isTermuxApiInstalled = apiInfo != null,
            termuxApiVersion = apiInfo?.versionName ?: "Not installed",
            termuxApiVersionCode = apiInfo?.longVersionCodeCompat() ?: 0L,
            termuxApiSigningSha256 = apiCert,
            signingVariantStatus = variantStatus,
            hasRunCommandPermission = hasPerm,
            canInstallPackages = canInstall,
            lastSetupScriptPath = scriptPath,
            devicePrimaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            guidanceNote = guidance
        )
        _status.value = next
        return next
    }

    fun launchTermuxApp(): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE) ?: return false
        return runCatching {
            context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    fun openInstallUnknownAppsSettings(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Dispatches a Maya-generated setup script through Termux's documented `RUN_COMMAND` service.
     * Never bypasses `RUN_COMMAND` permission or Android background restrictions.
     */
    fun dispatchGeneratedSetupScript(scriptName: String, scriptBody: String, runInBackground: Boolean = false): TermuxCommandResult {
        val started = System.currentTimeMillis()
        val env = refreshEnvironmentStatus()
        if (!env.isTermuxInstalled) {
            return TermuxCommandResult(
                command = "bash $scriptName",
                stdout = "",
                stderr = "Termux is not installed yet.",
                exitCode = 127,
                durationMs = System.currentTimeMillis() - started,
                status = "MISSING_TERMUX"
            )
        }
        if (!env.hasRunCommandPermission) {
            return TermuxCommandResult(
                command = "bash $scriptName",
                stdout = "",
                stderr = "Missing $PERM_RUN_COMMAND permission (and allow-external-apps = true in Termux).",
                exitCode = 126,
                durationMs = System.currentTimeMillis() - started,
                status = "MISSING_PERMISSION"
            )
        }
        // Save the generated script inside Maya's Termux/Setup workspace for reproducibility.
        workspace.saveTermuxScript(scriptName, scriptBody)
        val encoded = android.util.Base64.encodeToString(scriptBody.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        val runnerCmd = "mkdir -p \"\$HOME/maya_workspace/scripts\" \"\$HOME/maya_workspace/logs\" && " +
            "echo '$encoded' | base64 -d > \"\$HOME/maya_workspace/scripts/${MayaWorkspaceManager.safeFileName(scriptName)}\" && " +
            "chmod +x \"\$HOME/maya_workspace/scripts/${MayaWorkspaceManager.safeFileName(scriptName)}\" && " +
            "bash \"\$HOME/maya_workspace/scripts/${MayaWorkspaceManager.safeFileName(scriptName)}\" 2>&1 | tee \"\$HOME/maya_workspace/logs/setup_report.txt\""
        return runCatching {
            val intent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PACKAGE, "$TERMUX_PACKAGE.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", runnerCmd))
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", runInBackground)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            }
            context.startService(intent)
            TermuxCommandResult(
                command = "maya_auto_setup ($scriptName)",
                stdout = "Setup script dispatched to Termux session! Watch Termux finish & tap Verify once done.",
                stderr = "",
                exitCode = 0,
                durationMs = System.currentTimeMillis() - started,
                status = "DISPATCHED"
            ).also { record(it) }
        }.getOrElse { err ->
            TermuxCommandResult(
                command = "maya_auto_setup ($scriptName)",
                stdout = "",
                stderr = "Could not start Termux RunCommandService: ${err.message}. Open Termux and enable allow-external-apps = true.",
                exitCode = 1,
                durationMs = System.currentTimeMillis() - started,
                status = "MISSING_PERMISSION"
            ).also { record(it) }
        }
    }

    fun openOfficialInstallPage(installApiAddon: Boolean = false): Boolean {
        val url = if (installApiAddon) OFFICIAL_TERMUX_API_RELEASES_URL else OFFICIAL_TERMUX_RELEASES_URL
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.host != "github.com") return false
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    fun generateAndSaveSetupScript(selectedPackages: List<String>): Result<String> {
        val script = buildSelectiveSetupScript(selectedPackages)
        val saved = workspace.saveTermuxScript("maya_termux_setup.sh", script)
        return saved.map { file ->
            refreshEnvironmentStatus()
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            workspace.saveTermuxLog("setup_log.txt", "[$ts] Generated setup script for: ${selectedPackages.joinToString()}\n")
            file.absolutePath
        }
    }

    fun requestCommandExecution(rawCommand: String): TermuxCommandResult {
        val started = System.currentTimeMillis()
        val trimmed = rawCommand.trim()
        val safety = classifyCommandSafety(trimmed)
        if (safety == TermuxCommandSafety.BLOCKED_DANGEROUS) {
            val res = TermuxCommandResult(
                command = trimmed,
                stdout = "",
                stderr = "Blocked dangerous shell pattern or remote pipe execution.",
                exitCode = -1,
                durationMs = System.currentTimeMillis() - started,
                status = "REJECTED"
            )
            record(res)
            return res
        }

        if (safety == TermuxCommandSafety.REQUIRES_APPROVAL) {
            val req = UniversalPermissionCenter.submitRequest(
                agentName = "Termux Bridge",
                title = "Approve Termux Command",
                actionDescription = "Run command inside Termux sandbox: $trimmed",
                targetAppOrAccount = "Termux ($TERMUX_PACKAGE)",
                dataInvolved = "Shell command text only (no Maya API keys sent).",
                expectedConsequences = "Executes inside Termux user space without root.",
                isReversible = false,
                riskTier = ActionRiskTier.SENSITIVE,
                onApprove = {
                    val outcome = dispatchToTermux(trimmed, started)
                    record(outcome)
                    outcome.stdout.ifBlank { outcome.stderr }
                },
                onDeny = {
                    "Termux command rejected by user."
                }
            )
            val pending = TermuxCommandResult(
                command = trimmed,
                stdout = "",
                stderr = "Queued in Permission Center (${req.riskTier.label}).",
                exitCode = 0,
                durationMs = System.currentTimeMillis() - started,
                status = "AWAITING_APPROVAL"
            )
            record(pending)
            return pending
        }

        val outcome = dispatchToTermux(trimmed, started)
        record(outcome)
        return outcome
    }

    private fun dispatchToTermux(command: String, startedMs: Long): TermuxCommandResult {
        val env = refreshEnvironmentStatus()
        if (!env.isTermuxInstalled) {
            return TermuxCommandResult(
                command = command,
                stdout = "",
                stderr = "Termux is not installed. Use 'Install Termux' first (Android requires your confirmation).",
                exitCode = 127,
                durationMs = System.currentTimeMillis() - startedMs,
                status = "MISSING_TERMUX"
            )
        }
        if (!env.hasRunCommandPermission) {
            return TermuxCommandResult(
                command = command,
                stdout = "",
                stderr = "Missing $PERM_RUN_COMMAND permission. Enable allow-external-apps in Termux and grant permission.",
                exitCode = 126,
                durationMs = System.currentTimeMillis() - startedMs,
                status = "MISSING_PERMISSION"
            )
        }

        return runCatching {
            val intent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PACKAGE, "$TERMUX_PACKAGE.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
            }
            context.startService(intent)
            TermuxCommandResult(
                command = command,
                stdout = "Dispatched command to Termux session via RUN_COMMAND.",
                stderr = "",
                exitCode = 0,
                durationMs = System.currentTimeMillis() - startedMs,
                status = "DISPATCHED"
            )
        }.getOrElse { err ->
            TermuxCommandResult(
                command = command,
                stdout = "",
                stderr = "Termux dispatch failed: ${err.message}",
                exitCode = 1,
                durationMs = System.currentTimeMillis() - startedMs,
                status = "MISSING_PERMISSION"
            )
        }
    }

    private fun getPackageInfoOrNull(pkg: String): PackageInfo? = runCatching {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES.toLong()
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES.toLong()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(pkg, flags.toInt())
        }
    }.getOrNull()

    private fun extractSigningSha256(info: PackageInfo): String = runCatching {
        val sigBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return ""
            val sigs = if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
            sigs?.firstOrNull()?.toByteArray() ?: return ""
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray() ?: return ""
        }
        sha256Hex(sigBytes)
    }.getOrDefault("")

    private fun PackageInfo.longVersionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else {
            @Suppress("DEPRECATION")
            versionCode.toLong()
        }

    private fun record(result: TermuxCommandResult) {
        _commandHistory.value = (listOf(result) + _commandHistory.value).take(30)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        workspace.saveTermuxLog(
            "commands.log",
            "[$ts] [${result.status}] exit=${result.exitCode} (${result.durationMs}ms) cmd=${result.command} | ${result.stdout.ifBlank { result.stderr }}\n"
        )
    }
}

fun computeSigningCompatibility(
    hasTermux: Boolean,
    termuxCertSha256: String,
    hasTermuxApi: Boolean,
    apiCertSha256: String
): SigningVariantStatus = when {
    !hasTermux -> SigningVariantStatus.TERMUX_MISSING
    !hasTermuxApi -> SigningVariantStatus.API_NOT_INSTALLED
    termuxCertSha256.isNotBlank() && apiCertSha256.isNotBlank() &&
        termuxCertSha256.equals(apiCertSha256, ignoreCase = true) -> SigningVariantStatus.COMPATIBLE
    termuxCertSha256.isNotBlank() && apiCertSha256.isNotBlank() -> SigningVariantStatus.MISMATCH
    else -> SigningVariantStatus.API_NOT_INSTALLED
}

fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
}
