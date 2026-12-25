package com.example.dev

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Execution backend honesty tag — never falsely claims a local Kotlin builtin
 * is an embedded Linux binary.
 */
enum class MedeExecutionBackend(val label: String) {
    LOCAL_PROCESS("Local Native Process"),
    BUILTIN_SAFE("Maya Built-In Tool"),
    EXTERNAL_TERMUX("External Termux Bridge"),
    CLOUD_WORKER("GitHub Actions Cloud Worker"),
    UNAVAILABLE("Not Installed Locally")
}

data class MedeHardwareProfile(
    val deviceModel: String,
    val manufacturer: String,
    val androidRelease: String,
    val androidSdk: Int,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val totalStorageMb: Long,
    val freeStorageMb: Long,
    val nativeLibDir: String,
    val wxeEnforced: Boolean,
    val hasSuRoot: Boolean
) {
    fun toSummaryMarkdown(): String = buildString {
        appendLine("## MEDE Hardware & Android Profile")
        appendLine("- Device: $manufacturer $deviceModel")
        appendLine("- OS: Android $androidRelease (API $androidSdk)")
        appendLine("- Primary ABI: $primaryAbi (${supportedAbis.joinToString(", ")})")
        appendLine("- RAM: ${availableRamMb} MB free / ${totalRamMb} MB total")
        appendLine("- Storage: ${freeStorageMb} MB free / ${totalStorageMb} MB total")
        appendLine("- Native Lib Dir: $nativeLibDir")
        appendLine("- W^X / SELinux app-data exec restriction: ${if (wxeEnforced) "ENFORCED (Android 10+ targetSdk 35)" else "Legacy"}")
        appendLine("- Root Required: NO (non-root isolated mode)")
    }
}

enum class MedePackageType(val label: String) {
    SCRIPT_BUNDLE("Pure Script / Template Bundle"),
    SKILL_PACK("Maya Skill Pack"),
    WORKFLOW_TEMPLATE("GitHub Actions CI Template"),
    NATIVE_RUNTIME("Native Executable Runtime (Read-Only Probe)")
}

enum class MedePackageStatus(val label: String) {
    INSTALLED("Installed"),
    UPDATABLE("Update Available"),
    PARTIAL_RECOVERY_NEEDED("Incomplete — Recovery Needed"),
    NOT_INSTALLED("Not Installed"),
    CLOUD_ONLY("Cloud Worker Only"),
    FAILED("Install Failed")
}

data class MedePackage(
    val packageId: String,
    val name: String,
    val version: String,
    val type: MedePackageType,
    val description: String,
    val status: MedePackageStatus,
    val installPath: String = "",
    val sha256: String = "",
    val sourceUrl: String = "",
    val dependencies: List<String> = emptyList(),
    val installedAtMs: Long = 0L,
    val lastError: String = ""
)

data class MedeInstallResult(
    val success: Boolean,
    val packageId: String,
    val version: String,
    val status: MedePackageStatus,
    val verifiedSha256: String = "",
    val message: String
)

data class MedeCommandRecord(
    val id: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val command: String,
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val workingDirRelative: String,
    val durationMs: Long,
    val backend: MedeExecutionBackend,
    val timedOut: Boolean = false,
    val cancelled: Boolean = false,
    val timestampIso: String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
) {
    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotBlank()) append(stdout.trimEnd())
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append("[stderr] ")
                append(stderr.trimEnd())
            }
            if (timedOut) append("\n[timed out]")
            if (cancelled) append("\n[cancelled]")
        }.ifBlank { "(exit $exitCode)" }
}

data class MedeTerminalSession(
    val sessionId: String,
    val name: String,
    val workingDirRelative: String = ".",
    val envVars: Map<String, String> = mapOf("MAYA_ENV" to "MEDE_ISOLATED", "TERM" to "xterm-256color"),
    val commandHistory: List<String> = emptyList(),
    val outputs: List<MedeCommandRecord> = emptyList(),
    val activeProcessLabel: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class MedeSetupReport(
    val hardware: MedeHardwareProfile,
    val workspaceVerified: Boolean,
    val readWriteProbePassed: Boolean,
    val sha256ProbePassed: Boolean,
    val shellProbePassed: Boolean,
    val installedNativeBinaries: List<String>,
    val missingCloudRuntimes: List<String>,
    val recoveredIncompletePackages: Int,
    val reportPath: String,
    val generatedAtMs: Long = System.currentTimeMillis()
) {
    val summary: String
        get() = buildString {
            append("MEDE Ready (${hardware.primaryAbi}, Android ${hardware.androidRelease}, ${hardware.availableRamMb}MB free RAM). ")
            append("Workspace R/W: ${if (readWriteProbePassed) "PASS" else "FAIL"}, ")
            append("SHA-256: ${if (sha256ProbePassed) "PASS" else "FAIL"}, ")
            append("Shell: ${if (shellProbePassed) "PASS" else "UNAVAILABLE"}. ")
            append("Local binaries: ${installedNativeBinaries.ifEmpty { listOf("none") }.joinToString(", ")}. ")
            if (missingCloudRuntimes.isNotEmpty()) {
                append("Cloud-worker fallback for: ${missingCloudRuntimes.joinToString(", ")}.")
            }
        }
}
