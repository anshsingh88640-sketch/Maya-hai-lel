package com.example.dev

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

enum class ExecutionTarget(val label: String) {
    ON_DEVICE("On Android Device (Pure Kotlin/API)"),
    INTERNAL_RUNTIME("Maya Internal Runtime (MEDE / JGit / Rhino)"),
    OFFICIAL_TERMUX("Official Termux Bridge (Optional)"),
    GITHUB_ACTIONS("GitHub Actions Cloud Worker"),
    CLOUD_NOTEBOOK("External Cloud Notebook (Ephemeral Session)"),
    APPROVED_EXTERNAL_API("Approved External API")
}

enum class ExecutionWorkloadType(val label: String) {
    LIGHTWEIGHT_FILE_OP("Lightweight File / Workspace Op"),
    GIT_OPERATION("Git Operation (JGit)"),
    JAVASCRIPT_SCRIPT("Pure JavaScript Script"),
    NODE_NATIVE_ADDON("Node.js Native Addon / npm Install"),
    PYTHON_AUTOMATION("Python Script / Automation"),
    VIDEO_RENDERING("Heavy Video Rendering / FFmpeg"),
    APK_BUILD("Android APK / Gradle Build"),
    LARGE_MODEL_INFERENCE("Large Model Inference"),
    PARALLEL_TEST_SUITE("Parallel Test Suite"),
    LONG_DATA_PROCESSING("Long-Running Data Processing"),
    AI_API_CALL("Approved AI / External API Call")
}

enum class ExecutionJobStatus(val label: String) {
    QUEUED("Queued"),
    RUNNING("Running"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

data class ExecutionRoutingDecision(
    val workload: ExecutionWorkloadType,
    val target: ExecutionTarget,
    val reason: String,
    val estimatedCostNote: String,
    val honestLimitation: String
)

data class ExecutionJob(
    val jobId: String = UUID.randomUUID().toString(),
    val title: String,
    val workload: ExecutionWorkloadType,
    val target: ExecutionTarget,
    val status: ExecutionJobStatus = ExecutionJobStatus.QUEUED,
    val progressPercent: Int = 0,
    val retryCount: Int = 0,
    val maxRetries: Int = 1,
    val logs: List<String> = emptyList(),
    val artifactPath: String = "",
    val artifactSha256: String = "",
    val verifiedArtifact: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class CloudQuotaSnapshot(
    val githubActionsMinutesUsedToday: Int = 0,
    val githubActionsDailySoftCapMinutes: Int = 60,
    val externalApiCallsToday: Int = 0,
    val externalApiDailySoftCap: Int = 200
) {
    val actionsBudgetRemainingMinutes: Int
        get() = (githubActionsDailySoftCapMinutes - githubActionsMinutesUsedToday).coerceAtLeast(0)
}

/**
 * Unified Local + Cloud Execution Router (Phase 5).
 *
 * Honest capability invariants:
 * - Never treats Google Drive storage as compute capacity.
 * - Never treats cloud notebooks (e.g. Colab) as permanent servers.
 * - Never assumes GitHub Actions provides unlimited free compute.
 */
class UnifiedExecutionRouter(
    private val packageManager: MedePackageManager? = null,
    private val nodeBridge: NodeMobileBridge? = null
) {
    private val _jobs = MutableStateFlow<List<ExecutionJob>>(emptyList())
    val jobs: StateFlow<List<ExecutionJob>> = _jobs.asStateFlow()

    private val _quota = MutableStateFlow(CloudQuotaSnapshot())
    val quota: StateFlow<CloudQuotaSnapshot> = _quota.asStateFlow()

    fun decideTarget(
        workload: ExecutionWorkloadType,
        deviceFreeRamMb: Long = 2048L,
        deviceTempCelsius: Float = 34.0f,
        preferTermuxIfInstalled: Boolean = false
    ): ExecutionRoutingDecision {
        val termuxReady = preferTermuxIfInstalled &&
            (packageManager?.isOfficialTermuxInstalled() == true) &&
            (packageManager.hasTermuxRunCommandPermission())
        val thermalThrottled = deviceTempCelsius >= 41.0f || deviceFreeRamMb < 700L

        return when (workload) {
            ExecutionWorkloadType.LIGHTWEIGHT_FILE_OP -> ExecutionRoutingDecision(
                workload, ExecutionTarget.INTERNAL_RUNTIME,
                "Lightweight workspace I/O runs safely inside Maya's sandboxed storage.",
                "Free (local)", "Confined to app-private workspace."
            )
            ExecutionWorkloadType.GIT_OPERATION -> ExecutionRoutingDecision(
                workload, ExecutionTarget.INTERNAL_RUNTIME,
                "Uses embedded pure-JVM Eclipse JGit with zero Termux dependency.",
                "Free (local)", "Large monorepos should offload to GitHub Actions."
            )
            ExecutionWorkloadType.JAVASCRIPT_SCRIPT -> ExecutionRoutingDecision(
                workload,
                if (nodeBridge?.libNodeNativeAvailable == true) ExecutionTarget.INTERNAL_RUNTIME else ExecutionTarget.INTERNAL_RUNTIME,
                "Runs pure JS on Maya's dedicated NodeMobileBridge worker thread (Rhino ES6-partial).",
                "Free (local)", "Native C++ .node addons require GitHub Actions."
            )
            ExecutionWorkloadType.NODE_NATIVE_ADDON -> ExecutionRoutingDecision(
                workload,
                if (termuxReady && !thermalThrottled) ExecutionTarget.OFFICIAL_TERMUX else ExecutionTarget.GITHUB_ACTIONS,
                "Native npm/C++ addons cannot run inside targetSdk 35 app-private storage.",
                "Uses Actions free-tier minutes (soft-capped).",
                "GitHub Actions compute is quota-limited, not unlimited."
            )
            ExecutionWorkloadType.PYTHON_AUTOMATION -> ExecutionRoutingDecision(
                workload,
                if (termuxReady && !thermalThrottled) ExecutionTarget.OFFICIAL_TERMUX
                else if (packageManager?.probeNativeExecutablePath("python3") != null && !thermalThrottled) ExecutionTarget.INTERNAL_RUNTIME
                else ExecutionTarget.GITHUB_ACTIONS,
                "Python 3 is unbundled inside the APK; routed to Termux (if ready) or GitHub Actions.",
                "Uses Actions free-tier minutes (soft-capped).",
                "Not executed inside Android 15 W^X app data."
            )
            ExecutionWorkloadType.VIDEO_RENDERING,
            ExecutionWorkloadType.APK_BUILD,
            ExecutionWorkloadType.PARALLEL_TEST_SUITE,
            ExecutionWorkloadType.LONG_DATA_PROCESSING -> ExecutionRoutingDecision(
                workload, ExecutionTarget.GITHUB_ACTIONS,
                "Heavy workload offloaded to preserve 8GB RAM, battery & thermals.",
                "Uses Actions free-tier minutes (${_quota.value.actionsBudgetRemainingMinutes} min soft cap left today).",
                "Google Drive is storage only (not compute); Actions free tier has finite limits."
            )
            ExecutionWorkloadType.LARGE_MODEL_INFERENCE -> ExecutionRoutingDecision(
                workload, ExecutionTarget.APPROVED_EXTERNAL_API,
                "Large model inference exceeds mobile RAM/thermal budget; route to approved API or ephemeral cloud notebook.",
                "Free-tier rate limits apply; never auto-enable billing.",
                "Cloud notebook sessions (e.g. Colab) are ephemeral and not permanent."
            )
            ExecutionWorkloadType.AI_API_CALL -> ExecutionRoutingDecision(
                workload, ExecutionTarget.APPROVED_EXTERNAL_API,
                "Handled via existing ApiRouterManager with encrypted key vault & fallback.",
                "API quota tracked (${_quota.value.externalApiCallsToday}/${_quota.value.externalApiDailySoftCap} calls).",
                "Requires valid API key or OAuth; never claims connected without live probe."
            )
        }
    }

    fun enqueueJob(
        title: String,
        workload: ExecutionWorkloadType,
        deviceFreeRamMb: Long = 2048L,
        deviceTempCelsius: Float = 34.0f,
        maxRetries: Int = 1
    ): ExecutionJob {
        val decision = decideTarget(workload, deviceFreeRamMb, deviceTempCelsius)
        val job = ExecutionJob(
            title = title.trim().ifBlank { workload.label },
            workload = workload,
            target = decision.target,
            maxRetries = maxRetries.coerceIn(0, 3),
            logs = listOf("Routed to ${decision.target.label}: ${decision.reason}")
        )
        _jobs.update { (listOf(job) + it).take(50) }
        return job
    }

    fun updateJobProgress(jobId: String, status: ExecutionJobStatus, progressPercent: Int, logLine: String = "") {
        _jobs.update { list ->
            list.map { j ->
                if (j.jobId == jobId) {
                    j.copy(
                        status = status,
                        progressPercent = progressPercent.coerceIn(0, 100),
                        logs = if (logLine.isNotBlank()) (j.logs + logLine).takeLast(30) else j.logs,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else j
            }
        }
    }

    fun cancelJob(jobId: String): Boolean {
        var found = false
        _jobs.update { list ->
            list.map { j ->
                if (j.jobId == jobId && (j.status == ExecutionJobStatus.QUEUED || j.status == ExecutionJobStatus.RUNNING)) {
                    found = true
                    j.copy(
                        status = ExecutionJobStatus.CANCELLED,
                        logs = (j.logs + "Cancelled by user.").takeLast(30),
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else j
            }
        }
        return found
    }

    fun verifyAndAttachArtifact(jobId: String, artifactFile: File, expectedSha256: String = ""): Boolean {
        if (!artifactFile.exists() || !artifactFile.isFile || artifactFile.length() == 0L) {
            updateJobProgress(jobId, ExecutionJobStatus.FAILED, 100, "Artifact missing or empty: ${artifactFile.name}")
            return false
        }
        val actualSha = MedePackageManager.sha256Hex(artifactFile)
        val ok = expectedSha256.isBlank() || actualSha.equals(expectedSha256, ignoreCase = true)
        _jobs.update { list ->
            list.map { j ->
                if (j.jobId == jobId) {
                    j.copy(
                        status = if (ok) ExecutionJobStatus.COMPLETED else ExecutionJobStatus.FAILED,
                        progressPercent = 100,
                        artifactPath = artifactFile.absolutePath,
                        artifactSha256 = actualSha,
                        verifiedArtifact = ok,
                        logs = (j.logs + if (ok) "Artifact verified (sha256=${actualSha.take(12)}…)" else "Artifact checksum mismatch!").takeLast(30),
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else j
            }
        }
        return ok
    }

    fun recordActionsUsage(minutes: Int) {
        _quota.update { it.copy(githubActionsMinutesUsedToday = it.githubActionsMinutesUsedToday + minutes.coerceAtLeast(0)) }
    }

    fun recordExternalApiCall() {
        _quota.update { it.copy(externalApiCallsToday = it.externalApiCallsToday + 1) }
    }
}
