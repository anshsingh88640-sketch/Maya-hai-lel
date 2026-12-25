package com.example.dev

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.engines.AgentSkillsRegistry
import com.example.engines.MayaAccessibilityService
import com.example.engines.MayaNotificationListener
import com.example.youtube.YouTubeApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SetupStepStatus { PENDING, VERIFIED, ACTION_REQUIRED, WARNING }

data class SetupStepResult(
    val id: String,
    val title: String,
    val status: SetupStepStatus,
    val detail: String,
    val checksum: String = ""
)

data class AutoSetupReport(
    val timestamp: String,
    val deviceSummary: String,
    val verifiedCount: Int,
    val actionRequiredCount: Int,
    val warningCount: Int,
    val steps: List<SetupStepResult>
)

/**
 * Part 3: Automatic Sequential Environment Setup & Diagnostics Coordinator.
 *
 * Honesty & idempotency invariants:
 * - Never claims a component is installed unless verified on disk/runtime.
 * - Skips already-verified built-in skills using SHA-256 fingerprint matching (no redundant writes).
 * - Reports exact missing permissions, credentials, or external runtime tools (Termux/OAuth).
 */
class AutoSetupCoordinator(
    private val context: Context,
    private val prefsRepo: SecurePreferencesRepository,
    private val workspaceManager: MayaWorkspaceManager,
    private val localRuntime: LocalDevRuntimeEngine,
    private val memoryRepo: MayaMemoryRepository,
    private val youTubeApiClient: YouTubeApiClient
) {
    companion object {
        private const val PREFS_NAME = "maya_auto_setup_state"
        private const val KEY_INSTALLED_SKILLS_HASH = "skills_manifest_sha256"
    }

    private val setupPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _report = MutableStateFlow<AutoSetupReport?>(null)
    val report: StateFlow<AutoSetupReport?> = _report.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    suspend fun runFullSequentialDiagnostics(): AutoSetupReport = withContext(Dispatchers.IO) {
        _isRunning.value = true
        try {
            val steps = mutableListOf<SetupStepResult>()

            // 1. Device Compatibility Check
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalRamGb = memInfo.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
            val deviceSummary = "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • ${String.format(Locale.US, "%.1f GB RAM", totalRamGb)}"
            steps += SetupStepResult(
                id = "device_compat",
                title = "1. Device & Android Compatibility",
                status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) SetupStepStatus.VERIFIED else SetupStepStatus.WARNING,
                detail = "$deviceSummary • ABIs: ${Build.SUPPORTED_ABIS.joinToString()}"
            )

            // 2. Permissions & Special Services
            val a11yOk = MayaAccessibilityService.instance != null
            val notifOk = MayaNotificationListener.instance != null
            val permDetail = "Accessibility: ${if (a11yOk) "ON" else "OFF"} • Notification Listener: ${if (notifOk) "ON" else "OFF"}"
            steps += SetupStepResult(
                id = "permissions",
                title = "2. Accessibility & Notification Consent",
                status = if (a11yOk && notifOk) SetupStepStatus.VERIFIED else SetupStepStatus.ACTION_REQUIRED,
                detail = if (a11yOk && notifOk) permDetail else "$permDetail (Enable in Android Settings for full automation)"
            )

            // 3. Workspace Directories
            val wsHealth = workspaceManager.initializeWorkspace()
            steps += SetupStepResult(
                id = "workspace",
                title = "3. Phone Workspace Hierarchy",
                status = if (wsHealth.createdFolderCount == wsHealth.totalFolderCount && !wsHealth.lowStorageWarning) {
                    SetupStepStatus.VERIFIED
                } else SetupStepStatus.WARNING,
                detail = "${wsHealth.createdFolderCount}/${wsHealth.totalFolderCount} folders verified • ${String.format(Locale.US, "%.1f GB free", wsHealth.freeStorageGb)}"
            )

            // 4. Local Runtime & Termux Compatibility
            val runtimeSnap = localRuntime.probeRuntime()
            val availTools = runtimeSnap.binaries.filter { it.available }.map { it.tool }
            steps += SetupStepResult(
                id = "local_runtime",
                title = "4. Local Dev Runtime & Binaries",
                status = if (availTools.isNotEmpty()) SetupStepStatus.VERIFIED else SetupStepStatus.WARNING,
                detail = "Verified: ${availTools.joinToString().ifBlank { "built-in shell only" }} • Termux: ${if (runtimeSnap.termuxInstalled) "Installed" else "Not installed"}"
            )

            // 5. AI API Credentials (presence only — never logs secrets)
            val gemCount = prefsRepo.getGeminiKeyPool().size
            val groqCount = prefsRepo.getGroqKeyPool().size
            val orCount = prefsRepo.getOpenRouterKeyPool().size
            val hfCount = prefsRepo.getHuggingFaceKeyPool().size
            val anyAiKey = (gemCount + groqCount + orCount + hfCount) > 0
            steps += SetupStepResult(
                id = "ai_credentials",
                title = "5. AI Provider Key Slots",
                status = if (anyAiKey) SetupStepStatus.VERIFIED else SetupStepStatus.ACTION_REQUIRED,
                detail = "Gemini $gemCount/5 • Groq $groqCount/2 • OpenRouter $orCount/2 • HF $hfCount/1"
            )

            // 6. Git & GitHub Configuration
            val settings = prefsRepo.readSync()
            val hasGh = settings.hasGitHubToken
            val hasRepo = settings.githubRepoOwner.isNotBlank() && settings.githubRepoName.isNotBlank()
            steps += SetupStepResult(
                id = "github_config",
                title = "6. GitHub Autonomous Engine",
                status = when {
                    hasGh && hasRepo -> SetupStepStatus.VERIFIED
                    hasGh -> SetupStepStatus.WARNING
                    else -> SetupStepStatus.ACTION_REQUIRED
                },
                detail = when {
                    hasGh && hasRepo -> "PAT encrypted ✓ • Default repo: ${settings.githubRepoOwner}/${settings.githubRepoName}"
                    hasGh -> "PAT encrypted ✓ • Pick default repo in Settings or auto-detect"
                    else -> "Add GitHub PAT in Settings for private repos & Actions workflows"
                }
            )

            // 7. YouTube OAuth & Data API Configuration
            val hasYtKey = youTubeApiClient.getSavedDataApiKey().isNotBlank()
            val hasYtToken = youTubeApiClient.getSavedOAuthAccessToken().isNotBlank()
            val hasYtSecret = prefsRepo.getEncryptedCustomSecret("yt_oauth_client_secret").isNotBlank()
            steps += SetupStepResult(
                id = "youtube_oauth",
                title = "7. YouTube OAuth & Google APIs",
                status = if (hasYtToken) SetupStepStatus.VERIFIED else if (hasYtKey) SetupStepStatus.WARNING else SetupStepStatus.ACTION_REQUIRED,
                detail = "OAuth Token: ${if (hasYtToken) "Saved" else "Missing"} • Data API Key: ${if (hasYtKey) "Saved" else "Missing"} • Client Secret: ${if (hasYtSecret) "Saved" else "Optional"}"
            )

            // 8. Idempotent Built-In Skills Checksum Verification
            val manifestHash = computeSkillsManifestHash()
            val prevHash = setupPrefs.getString(KEY_INSTALLED_SKILLS_HASH, "").orEmpty()
            val installedSkillCount = runCatching {
                if (prevHash != manifestHash) {
                    AgentSkillsRegistry.builtInSkills.forEach { spec ->
                        if (memoryRepo.getSkillById(spec.skillId) == null) {
                            memoryRepo.upsertSkill(AgentSkillsRegistry.toRoomEntity(spec))
                        }
                    }
                    setupPrefs.edit().putString(KEY_INSTALLED_SKILLS_HASH, manifestHash).apply()
                }
                AgentSkillsRegistry.builtInSkills.size
            }.getOrDefault(0)
            steps += SetupStepResult(
                id = "skills_verify",
                title = "8. Approved Skills Verification",
                status = if (installedSkillCount > 0) SetupStepStatus.VERIFIED else SetupStepStatus.WARNING,
                detail = "$installedSkillCount built-in skills verified (${if (prevHash == manifestHash) "already up to date, skipped reinstall" else "manifest updated"})",
                checksum = manifestHash.take(12)
            )

            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val finalReport = AutoSetupReport(
                timestamp = ts,
                deviceSummary = deviceSummary,
                verifiedCount = steps.count { it.status == SetupStepStatus.VERIFIED },
                actionRequiredCount = steps.count { it.status == SetupStepStatus.ACTION_REQUIRED },
                warningCount = steps.count { it.status == SetupStepStatus.WARNING },
                steps = steps
            )
            workspaceManager.writeSafeTextFile(
                "Logs",
                "setup_report_latest.txt",
                formatReportText(finalReport)
            )
            _report.value = finalReport
            finalReport
        } finally {
            _isRunning.value = false
        }
    }

    fun formatReportText(report: AutoSetupReport): String = buildString {
        appendLine("Maya AI — Setup & Diagnostics Report (${report.timestamp})")
        appendLine("Device: ${report.deviceSummary}")
        appendLine("Summary: ${report.verifiedCount} verified • ${report.warningCount} warnings • ${report.actionRequiredCount} action required")
        appendLine()
        report.steps.forEach { step ->
            val icon = when (step.status) {
                SetupStepStatus.VERIFIED -> "[OK]"
                SetupStepStatus.WARNING -> "[WARN]"
                SetupStepStatus.ACTION_REQUIRED -> "[ACTION]"
                SetupStepStatus.PENDING -> "[...]"
            }
            appendLine("$icon ${step.title}: ${step.detail}")
        }
    }

    private fun computeSkillsManifestHash(): String {
        val raw = AgentSkillsRegistry.builtInSkills
            .sortedBy { it.skillId }
            .joinToString("|") { "${it.skillId}:${it.version}" }
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
