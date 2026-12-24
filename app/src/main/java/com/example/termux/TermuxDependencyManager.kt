package com.example.termux

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class DependencyInstallState(val label: String) {
    NOT_INSTALLED("Not installed"),
    PENDING_APPROVAL("Awaiting approval"),
    INSTALLING("Installing / dispatched"),
    INSTALLED("Installed"),
    FAILED("Failed")
}

data class ManagedTermuxDependency(
    val pkgName: String,
    val displayName: String,
    val purpose: String,
    val requiredByDefault: Boolean,
    val approxDownloadMb: Int,
    val minRamMb: Int,
    val minStorageMb: Int,
    val supportedAbis: List<String> = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86"),
    val state: DependencyInstallState = DependencyInstallState.NOT_INSTALLED,
    val installedVersion: String = "",
    val retryCount: Int = 0,
    val lastError: String = "",
    val lastUpdatedAtMs: Long = 0L
)

data class DependencyPreflightResult(
    val canProceed: Boolean,
    val abiSupported: Boolean,
    val storageOk: Boolean,
    val ramOk: Boolean,
    val availableStorageMb: Long,
    val availableRamMb: Long,
    val reason: String
)

/**
 * Selective Termux Dependency Manager.
 *
 * - Never installs every package by default — only core `git`, `python`, `python-pip`, `curl`.
 * - Checks real Android ABI, available RAM, and free storage before dispatching installs.
 * - Persists dependency versions, status, and retry counters (max 2 automatic retries).
 * - Routes package installs through `UniversalPermissionCenter` when user approval is required.
 */
class TermuxDependencyManager(
    private val context: Context,
    private val termuxBridge: TermuxBridge
) {
    companion object {
        private const val PREFS_NAME = "maya_termux_deps"
        private const val KEY_STATE = "deps_json_v1"
        const val MAX_RETRIES = 2

        val DEFAULT_CATALOG: List<ManagedTermuxDependency> = listOf(
            ManagedTermuxDependency("python", "Python 3", "Core runtime for Maya scripts & tools", true, 32, 512, 250),
            ManagedTermuxDependency("python-pip", "pip", "Python package installer", true, 12, 512, 180),
            ManagedTermuxDependency("git", "Git", "Repository sync, cloning & branch workflows", true, 14, 256, 150),
            ManagedTermuxDependency("curl", "cURL", "Verified HTTPS health checks & downloads", true, 4, 256, 80),
            ManagedTermuxDependency("nodejs", "Node.js", "Optional web/tooling runtime", false, 28, 768, 280),
            ManagedTermuxDependency("openssh", "OpenSSH", "Optional secure Git/SSH key auth", false, 6, 256, 100),
            ManagedTermuxDependency("wget", "Wget", "Optional resilient HTTP fetcher", false, 3, 256, 80),
            ManagedTermuxDependency("clang", "Clang C/C++", "Optional native build compiler (heavy)", false, 95, 1536, 700),
            ManagedTermuxDependency("cmake", "CMake", "Optional native build generator", false, 22, 1024, 250),
            ManagedTermuxDependency("make", "GNU Make", "Optional build runner", false, 3, 512, 120),
            ManagedTermuxDependency("pkg-config", "pkg-config", "Optional native library resolver", false, 2, 256, 80),
            ManagedTermuxDependency("jq", "jq", "JSON inspection helper", false, 2, 256, 80),
            ManagedTermuxDependency("zip", "Zip", "Archive creation helper", false, 2, 256, 80),
            ManagedTermuxDependency("unzip", "Unzip", "Archive extraction helper", false, 2, 256, 80),
            ManagedTermuxDependency("rsync", "rsync", "Optional incremental workspace sync", false, 3, 256, 100)
        )

        fun evaluatePreflight(
            dep: ManagedTermuxDependency,
            deviceAbis: List<String>,
            availableStorageMb: Long,
            availableRamMb: Long
        ): DependencyPreflightResult {
            val abiOk = deviceAbis.any { it in dep.supportedAbis }
            val storageOk = availableStorageMb <= 0L || availableStorageMb >= dep.minStorageMb
            val ramOk = availableRamMb <= 0L || availableRamMb >= dep.minRamMb
            val reason = when {
                !abiOk -> "Unsupported CPU ABI (${deviceAbis.firstOrNull() ?: "unknown"}) for ${dep.displayName}."
                !storageOk -> "Low storage: need ${dep.minStorageMb} MB free, found $availableStorageMb MB."
                !ramOk -> "Low available RAM: need ${dep.minRamMb} MB free, found $availableRamMb MB."
                else -> "Ready (~${dep.approxDownloadMb} MB download)."
            }
            return DependencyPreflightResult(
                canProceed = abiOk && storageOk && ramOk,
                abiSupported = abiOk,
                storageOk = storageOk,
                ramOk = ramOk,
                availableStorageMb = availableStorageMb,
                availableRamMb = availableRamMb,
                reason = reason
            )
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _dependencies = MutableStateFlow(loadPersisted())
    val dependencies: StateFlow<List<ManagedTermuxDependency>> = _dependencies.asStateFlow()

    fun defaultCorePackages(): List<String> = DEFAULT_CATALOG.filter { it.requiredByDefault }.map { it.pkgName }

    fun checkPreflightFor(pkgName: String): DependencyPreflightResult {
        val dep = _dependencies.value.firstOrNull { it.pkgName == pkgName }
            ?: return DependencyPreflightResult(false, false, false, false, 0, 0, "Unknown package '$pkgName'.")
        return evaluatePreflight(
            dep = dep,
            deviceAbis = Build.SUPPORTED_ABIS.toList(),
            availableStorageMb = readAvailableStorageMb(),
            availableRamMb = readAvailableRamMb()
        )
    }

    fun requestInstallDependency(pkgName: String): String {
        val dep = _dependencies.value.firstOrNull { it.pkgName == pkgName }
            ?: return "Unknown Termux dependency: $pkgName"
        if (dep.state == DependencyInstallState.INSTALLED) {
            return "${dep.displayName} is already marked installed (${dep.installedVersion.ifBlank { "verified" }})."
        }
        val preflight = checkPreflightFor(pkgName)
        if (!preflight.canProceed) {
            updateDep(pkgName) { it.copy(state = DependencyInstallState.FAILED, lastError = preflight.reason, lastUpdatedAtMs = System.currentTimeMillis()) }
            return preflight.reason
        }
        if (dep.retryCount >= MAX_RETRIES && dep.state == DependencyInstallState.FAILED) {
            return "${dep.displayName} reached retry limit ($MAX_RETRIES). Check Termux logs before retrying."
        }

        val cmd = if (pkgName == "python-pip") {
            "python3 -m ensurepip --upgrade || pkg install -y python-pip"
        } else {
            "pkg install -y $pkgName"
        }

        updateDep(pkgName) { it.copy(state = DependencyInstallState.PENDING_APPROVAL, lastError = "", lastUpdatedAtMs = System.currentTimeMillis()) }
        UniversalPermissionCenter.submitRequest(
            agentName = "Termux Dependency Manager",
            title = "Install ${dep.displayName}",
            actionDescription = "Install $pkgName (~${dep.approxDownloadMb} MB) inside Termux sandbox.",
            targetAppOrAccount = "Termux (${TermuxBridge.TERMUX_PACKAGE})",
            dataInvolved = "Official Termux apt package metadata only (no Maya secrets).",
            expectedConsequences = preflight.reason,
            isReversible = true,
            riskTier = ActionRiskTier.SENSITIVE,
            onApprove = {
                val res = termuxBridge.dispatchGeneratedSetupScript(
                    scriptName = "install_${pkgName}.sh",
                    scriptBody = buildSinglePackageScript(pkgName)
                )
                if (res.status == "DISPATCHED") {
                    updateDep(pkgName) {
                        it.copy(
                            state = DependencyInstallState.INSTALLING,
                            lastError = "",
                            lastUpdatedAtMs = System.currentTimeMillis()
                        )
                    }
                    "Dispatched install script for ${dep.displayName}. Tap Verify in Termux tab after Termux finishes."
                } else {
                    updateDep(pkgName) {
                        it.copy(
                            state = DependencyInstallState.FAILED,
                            retryCount = it.retryCount + 1,
                            lastError = res.stderr,
                            lastUpdatedAtMs = System.currentTimeMillis()
                        )
                    }
                    res.stderr
                }
            },
            onDeny = {
                updateDep(pkgName) {
                    it.copy(state = DependencyInstallState.NOT_INSTALLED, lastError = "Cancelled by user.", lastUpdatedAtMs = System.currentTimeMillis())
                }
                "Skipped ${dep.displayName}."
            }
        )
        return "Approval requested in Perms tab to install ${dep.displayName} (~${dep.approxDownloadMb} MB, $cmd)."
    }

    fun markDependencyState(pkgName: String, state: DependencyInstallState, version: String = "", error: String = "") {
        updateDep(pkgName) {
            it.copy(
                state = state,
                installedVersion = version.ifBlank { it.installedVersion },
                lastError = error,
                retryCount = if (state == DependencyInstallState.FAILED) it.retryCount + 1 else if (state == DependencyInstallState.INSTALLED) 0 else it.retryCount,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun resetRetryCounters() {
        val next = _dependencies.value.map { it.copy(retryCount = 0, lastError = "") }
        _dependencies.value = next
        persist(next)
    }

    private fun buildSinglePackageScript(pkgName: String): String = buildString {
        appendLine("#!/data/data/com.termux/files/usr/bin/bash")
        appendLine("set -euo pipefail")
        appendLine("dpkg --configure -a || true")
        appendLine("pkg update -y")
        if (pkgName == "python-pip") {
            appendLine("python3 -m ensurepip --upgrade || pkg install -y python-pip")
            appendLine("python3 -m pip --version")
        } else {
            appendLine("pkg install -y $pkgName")
        }
        appendLine("echo \"[Maya] Completed package: $pkgName\"")
    }

    private fun updateDep(pkgName: String, transform: (ManagedTermuxDependency) -> ManagedTermuxDependency) {
        val next = _dependencies.value.map { if (it.pkgName == pkgName) transform(it) else it }
        _dependencies.value = next
        persist(next)
    }

    private fun readAvailableStorageMb(): Long = runCatching {
        StatFs(Environment.getDataDirectory().path).availableBytes / (1024L * 1024L)
    }.getOrDefault(0L)

    private fun readAvailableRamMb(): Long = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.availMem / (1024L * 1024L)
    }.getOrDefault(0L)

    private fun persist(items: List<ManagedTermuxDependency>) {
        val arr = JSONArray()
        items.forEach { d ->
            arr.put(
                JSONObject()
                    .put("pkgName", d.pkgName)
                    .put("state", d.state.name)
                    .put("version", d.installedVersion)
                    .put("retryCount", d.retryCount)
                    .put("lastError", d.lastError)
                    .put("updatedAt", d.lastUpdatedAtMs)
            )
        }
        prefs.edit().putString(KEY_STATE, arr.toString()).apply()
    }

    private fun loadPersisted(): List<ManagedTermuxDependency> {
        val raw = prefs.getString(KEY_STATE, null) ?: return DEFAULT_CATALOG
        val savedByPkg = runCatching {
            val arr = JSONArray(raw)
            buildMap<String, JSONObject> {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    put(o.optString("pkgName"), o)
                }
            }
        }.getOrDefault(emptyMap())
        return DEFAULT_CATALOG.map { base ->
            val saved = savedByPkg[base.pkgName] ?: return@map base
            val st = runCatching { DependencyInstallState.valueOf(saved.optString("state")) }
                .getOrDefault(DependencyInstallState.NOT_INSTALLED)
            base.copy(
                state = st,
                installedVersion = saved.optString("version"),
                retryCount = saved.optInt("retryCount", 0),
                lastError = saved.optString("lastError"),
                lastUpdatedAtMs = saved.optLong("updatedAt", 0L)
            )
        }
    }
}
