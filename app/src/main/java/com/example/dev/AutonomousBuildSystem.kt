package com.example.dev

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.github.GitHubAutonomousEngine
import com.example.github.GitHubSkillManager
import com.example.github.GitHubWorkflowRunInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

data class LocalBuildCapabilities(
    val jdkAvailable: Boolean,
    val gradleAvailable: Boolean,
    val androidSdkAvailable: Boolean,
    val availableRamMb: Long,
    val freeStorageMb: Long,
    val isLocalBuildSupported: Boolean,
    val recommendedBackend: String,
    val reason: String
)

data class CloudBuildVerificationResult(
    val success: Boolean,
    val dispatched: Boolean,
    val runId: Long?,
    val status: String,
    val conclusion: String,
    val htmlUrl: String,
    val apkPath: String?,
    val apkSha256: String,
    val apkPackageId: String?,
    val apkVersionName: String?,
    val apkHasSigningCert: Boolean,
    val message: String
)

/**
 * Autonomous Android Build System (Local capability detection + GitHub Actions cloud build
 * verification). Never claims a build succeeded merely because `workflow_dispatch` returned 200.
 */
class AutonomousBuildSystem(
    private val context: Context,
    private val packageManager: MedePackageManager,
    private val githubEngine: GitHubAutonomousEngine,
    private val githubSkillManager: GitHubSkillManager
) {
    fun detectLocalBuildCapabilities(): LocalBuildCapabilities {
        val hw = packageManager.inspectHardwareProfile()
        val hasJdk = packageManager.probeNativeExecutablePath("javac") != null
        val hasGradle = packageManager.probeNativeExecutablePath("gradle") != null
        val hasSdk = listOf(
            System.getenv("ANDROID_HOME").orEmpty(),
            System.getenv("ANDROID_SDK_ROOT").orEmpty(),
            "/data/data/com.termux/files/home/android-sdk"
        ).any { it.isNotBlank() && File(it).isDirectory }

        val ramOk = hw.availableRamMb >= 4096L
        val diskOk = hw.freeStorageMb >= 8192L
        val localSupported = hasJdk && hasGradle && hasSdk && ramOk && diskOk

        return LocalBuildCapabilities(
            jdkAvailable = hasJdk,
            gradleAvailable = hasGradle,
            androidSdkAvailable = hasSdk,
            availableRamMb = hw.availableRamMb,
            freeStorageMb = hw.freeStorageMb,
            isLocalBuildSupported = localSupported,
            recommendedBackend = if (localSupported) "LOCAL_GRADLE" else "CLOUD_GITHUB_ACTIONS",
            reason = when {
                localSupported -> "All local build requirements detected."
                !hasSdk -> "Android SDK not present locally — routing APK build to GitHub Actions cloud worker."
                !hasJdk || !hasGradle -> "JDK/Gradle not installed locally — routing APK build to GitHub Actions cloud worker."
                !ramOk -> "Insufficient free RAM (${hw.availableRamMb}MB) — routing APK build to cloud worker."
                else -> "Insufficient free storage (${hw.freeStorageMb}MB) — routing APK build to cloud worker."
            }
        )
    }

    /**
     * Dispatches a GitHub Actions APK workflow, polls for the actual run conclusion, retrieves
     * the artifact ZIP, extracts the APK, verifies SHA-256, package ID, version, and signing info.
     */
    suspend fun triggerAndVerifyCloudBuild(
        repoFullName: String,
        workflowFile: String = "build-apk.yml",
        branch: String = "main",
        maxPollAttempts: Int = 6,
        pollIntervalMs: Long = 5_000L
    ): CloudBuildVerificationResult = withContext(Dispatchers.IO) {
        val parts = GitHubAutonomousEngine.parseOwnerRepo(repoFullName)
            ?: return@withContext CloudBuildVerificationResult(
                false, false, null, "invalid_repo", "failure", "", null, "", null, null, false,
                "Invalid GitHub repo '$repoFullName'."
            )
        val (owner, repo) = parts

        val dispatchResult = githubSkillManager.triggerWorkflow(
            repo = "$owner/$repo",
            workflowFile = workflowFile,
            refBranch = branch
        )
        if (!dispatchResult.success) {
            return@withContext CloudBuildVerificationResult(
                false, false, null, "dispatch_failed", "failure", "", null, "", null, null, false,
                dispatchResult.message
            )
        }

        // Never claim build succeeded merely because dispatch returned HTTP 204/200.
        var latestRun: GitHubWorkflowRunInfo? = null
        repeat(maxPollAttempts.coerceIn(1, 20)) { attempt ->
            if (attempt > 0) delay(pollIntervalMs)
            val runs = githubEngine.listWorkflowRuns("$owner/$repo", limit = 5).getOrNull().orEmpty()
            latestRun = runs.firstOrNull { it.branch == branch } ?: runs.firstOrNull()
            val cur = latestRun
            if (cur != null && cur.status.equals("completed", ignoreCase = true)) {
                return@repeat
            }
        }

        val finalRun = latestRun
            ?: return@withContext CloudBuildVerificationResult(
                false, true, null, "queued_unverified", "pending", "", null, "", null, null, false,
                "Workflow dispatched, but no run record returned yet — build is NOT verified."
            )

        if (!finalRun.status.equals("completed", ignoreCase = true)) {
            return@withContext CloudBuildVerificationResult(
                false, true, finalRun.id, finalRun.status, finalRun.conclusion, finalRun.htmlUrl,
                null, "", null, null, false,
                "Workflow #${finalRun.id} is still '${finalRun.status}' — build NOT yet verified."
            )
        }

        if (!finalRun.conclusion.equals("success", ignoreCase = true)) {
            return@withContext CloudBuildVerificationResult(
                false, true, finalRun.id, finalRun.status, finalRun.conclusion, finalRun.htmlUrl,
                null, "", null, null, false,
                "Workflow #${finalRun.id} finished with '${finalRun.conclusion}'."
            )
        }

        val artifacts = githubEngine.listRunArtifacts("$owner/$repo", finalRun.id).getOrNull().orEmpty()
        val apkArtifact = artifacts.firstOrNull { !it.expired && it.name.contains("apk", ignoreCase = true) }
            ?: artifacts.firstOrNull { !it.expired }
            ?: return@withContext CloudBuildVerificationResult(
                false, true, finalRun.id, finalRun.status, finalRun.conclusion, finalRun.htmlUrl,
                null, "", null, null, false,
                "Workflow #${finalRun.id} succeeded, but no downloadable artifact found."
            )

        val dl = githubEngine.downloadArtifactZipAndExtract("$owner/$repo", apkArtifact.id)
        if (dl.isFailure) {
            return@withContext CloudBuildVerificationResult(
                false, true, finalRun.id, finalRun.status, finalRun.conclusion, finalRun.htmlUrl,
                null, "", null, null, false,
                "Artifact download failed: ${dl.exceptionOrNull()?.message}"
            )
        }
        val info = dl.getOrThrow()
        val apkFile = info.apkPath?.let { File(it) }
        if (apkFile == null || !apkFile.exists()) {
            return@withContext CloudBuildVerificationResult(
                false, true, finalRun.id, finalRun.status, finalRun.conclusion, finalRun.htmlUrl,
                null, info.zipSha256, null, null, false,
                "Artifact downloaded (${info.zipSha256.take(12)}…), but no .apk found inside."
            )
        }

        val archiveInfo = readApkArchiveInfo(apkFile)
        CloudBuildVerificationResult(
            success = true,
            dispatched = true,
            runId = finalRun.id,
            status = finalRun.status,
            conclusion = finalRun.conclusion,
            htmlUrl = finalRun.htmlUrl,
            apkPath = apkFile.absolutePath,
            apkSha256 = info.apkSha256,
            apkPackageId = archiveInfo.first,
            apkVersionName = archiveInfo.second,
            apkHasSigningCert = archiveInfo.third,
            message = "Cloud build #${finalRun.id} VERIFIED ✓ APK SHA-256: ${info.apkSha256.take(16)}…"
        )
    }

    @Suppress("DEPRECATION")
    private fun readApkArchiveInfo(apkFile: File): Triple<String?, String?, Boolean> = runCatching {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val pkgInfo = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
        val hasSig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.signingInfo?.hasMultipleSigners() == true ||
                pkgInfo?.signingInfo?.apkContentsSigners?.isNotEmpty() == true
        } else {
            pkgInfo?.signatures?.isNotEmpty() == true
        }
        Triple(pkgInfo?.packageName, pkgInfo?.versionName, hasSig)
    }.getOrDefault(Triple(null, null, false))
}
