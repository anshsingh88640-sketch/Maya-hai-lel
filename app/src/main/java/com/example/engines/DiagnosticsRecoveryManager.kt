package com.example.engines

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import com.example.ai.ApiRouterManager
import com.example.security.MayaDeviceAdminReceiver
import com.example.service.MayaAssistantService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DeviceHealthSnapshot(
    val batteryPercent: Int,
    val batteryTempC: Float,
    val thermalStatusLabel: String,
    val networkLabel: String,
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    val freeStorageGb: Double,
    val totalStorageGb: Double,
    val accessibilityActive: Boolean,
    val notificationListenerActive: Boolean,
    val deviceAdminActive: Boolean,
    val assistantServiceRunning: Boolean,
    val wsStatus: String = "Disconnected",
    val wsCloseCode: Int = 0,
    val wsCloseReason: String = "None",
    val activeProvider: String = "None",
    val lastFailedProvider: String = "None",
    val lastFailedHttpCode: String = "None",
    val providerSummary: String,
    val lastCrashSummary: String
)

/**
 * Self-Diagnostics, Health Telemetry & Bounded Crash Logger (`DiagnosticsRecoveryManager`).
 * Strictly avoids infinite restart loops — records crash summaries safely to a rotating local file.
 */
object DiagnosticsRecoveryManager {

    private const val CRASH_LOG_FILE = "maya_crash_diagnostics.log"
    private const val MAX_LOG_BYTES = 24_000L

    @Volatile
    private var crashHandlerInstalled = false

    fun installCrashLogger(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { recordCrash(appCtx, thread.name, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun recordCrash(context: Context, threadName: String, error: Throwable) {
        val file = File(context.filesDir, CRASH_LOG_FILE)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val line = "[$ts] Thread=$threadName ${error.javaClass.simpleName}: ${error.message.orEmpty().take(240)}\n"
        appendBoundedLog(file, line)
    }

    fun recordDiagnosticEvent(context: Context, tag: String, detail: String) {
        val file = File(context.filesDir, CRASH_LOG_FILE)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val safeDetail = detail
            .replace(Regex("key=[A-Za-z0-9_\\-.]+"), "key=[REDACTED]")
            .replace(Regex("Bearer\\s+[A-Za-z0-9_\\-.]+"), "Bearer [REDACTED]")
            .replace(Regex("AIza[0-9A-Za-z_\\-]{10,}"), "[REDACTED]")
            .replace(Regex("(sk-|gsk_|hf_|ghp_)[0-9A-Za-z_\\-]{8,}"), "[REDACTED]")
            .take(220)
        appendBoundedLog(file, "[$ts] [$tag] $safeDetail\n")
    }

    private fun appendBoundedLog(file: File, line: String) {
        runCatching {
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val tail = file.readText().takeLast(6_000)
                file.writeText(tail + line)
            } else {
                file.appendText(line)
            }
        }
    }

    fun readCrashLog(context: Context): String {
        val file = File(context.filesDir, CRASH_LOG_FILE)
        if (!file.exists()) return "No crashes recorded."
        return runCatching { file.readText().trim().ifBlank { "No crashes recorded." } }
            .getOrDefault("Unable to read crash log.")
    }

    fun clearCrashLog(context: Context) {
        runCatching { File(context.filesDir, CRASH_LOG_FILE).delete() }
    }

    fun collectSnapshot(context: Context, apiRouter: ApiRouterManager): DeviceHealthSnapshot {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = if (tempTenths > 0) tempTenths / 10f else 0f

        val thermalLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(PowerManager::class.java)
            when (pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate Heat"
                PowerManager.THERMAL_STATUS_SEVERE -> "Hot"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                else -> "Normal"
            }
        } else "Normal"

        val networkLabel = readNetworkLabel(context)

        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramTotalMb = memInfo.totalMem / (1024L * 1024L)
        val ramUsedMb = (memInfo.totalMem - memInfo.availMem) / (1024L * 1024L)

        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val freeGb = (stat?.availableBytes ?: 0L).toDouble() / (1024.0 * 1024.0 * 1024.0)
        val totalGb = (stat?.totalBytes ?: 0L).toDouble() / (1024.0 * 1024.0 * 1024.0)

        val routerDiag = apiRouter.getRouterDiagnostics()
        val wsDiag = MayaAssistantService.getLastWsCloseDiagnostic()
        val chainStatus = apiRouter.getProviderSummary()
            .joinToString(" → ") { status ->
                val state = if (status.configuredKeyCount > 0) "slots(${status.configuredKeyCount})" else "fallback"
                "${status.provider.displayName}:$state"
            }
        val activeProviderLabel = if (wsDiag.status.equals("Connected", ignoreCase = true)) {
            "Google Gemini Live WS (${wsDiag.activeModel}, slot ${wsDiag.activeKeySlot})"
        } else {
            "${routerDiag.activeProvider} (${routerDiag.activeModel})"
        }
        val lastFailedCode = if (routerDiag.lastFailedHttpOrErrorCode != "None") {
            "${routerDiag.lastFailedProvider}:${routerDiag.lastFailedHttpOrErrorCode}"
        } else if (wsDiag.closeCode != 0) {
            "WS_${wsDiag.closeCode}"
        } else {
            "None"
        }
        val safeWsReason = redactSecrets(wsDiag.closeReason)
        val providerText = buildString {
            appendLine("Chain: $chainStatus")
            appendLine("Active Provider: $activeProviderLabel")
            appendLine("WS: ${wsDiag.status} (code=${wsDiag.closeCode}, reason=$safeWsReason)")
            append("Last Failed: $lastFailedCode")
        }

        return DeviceHealthSnapshot(
            batteryPercent = batteryPct,
            batteryTempC = tempC,
            thermalStatusLabel = thermalLabel,
            networkLabel = networkLabel,
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            freeStorageGb = freeGb,
            totalStorageGb = totalGb,
            accessibilityActive = MayaAccessibilityService.instance != null,
            notificationListenerActive = MayaNotificationListener.instance != null,
            deviceAdminActive = MayaDeviceAdminReceiver.isDeviceAdminActive(context),
            assistantServiceRunning = MayaAssistantService.isServiceRunning,
            wsStatus = wsDiag.status,
            wsCloseCode = wsDiag.closeCode,
            wsCloseReason = safeWsReason,
            activeProvider = activeProviderLabel,
            lastFailedProvider = routerDiag.lastFailedProvider,
            lastFailedHttpCode = lastFailedCode,
            providerSummary = providerText,
            lastCrashSummary = readCrashLog(context).lines().lastOrNull().orEmpty().ifBlank { "No crashes recorded." }
        )
    }

    private fun redactSecrets(raw: String, maxLen: Int = 180): String = raw
        .replace(Regex("key=[A-Za-z0-9_%\\-.]+"), "key=[REDACTED]")
        .replace(Regex("Bearer\\s+[A-Za-z0-9_\\-.]+"), "Bearer [REDACTED]")
        .replace(Regex("AIza[0-9A-Za-z_\\-]{10,}"), "[REDACTED]")
        .replace(Regex("(sk-|gsk_|hf_|ghp_|github_pat_)[0-9A-Za-z_\\-]{8,}"), "[REDACTED]")
        .take(maxLen)

    fun formatShareableReport(snapshot: DeviceHealthSnapshot): String = buildString {
        appendLine("Maya AI Diagnostics Report")
        appendLine("Battery: ${snapshot.batteryPercent}% (${String.format(Locale.US, "%.1f°C", snapshot.batteryTempC)} • ${snapshot.thermalStatusLabel})")
        appendLine("Network: ${snapshot.networkLabel}")
        appendLine("RAM: ${snapshot.ramUsedMb} / ${snapshot.ramTotalMb} MB")
        appendLine("Storage: ${String.format(Locale.US, "%.1f / %.1f GB free", snapshot.freeStorageGb, snapshot.totalStorageGb)}")
        appendLine("Services: Accessibility=${snapshot.accessibilityActive}, Notifications=${snapshot.notificationListenerActive}, DeviceAdmin=${snapshot.deviceAdminActive}, CoreService=${snapshot.assistantServiceRunning}")
        appendLine("WS Status: ${snapshot.wsStatus}")
        appendLine("WS Close Code: ${snapshot.wsCloseCode}")
        appendLine("WS Close Reason: ${redactSecrets(snapshot.wsCloseReason)}")
        appendLine("Active Provider: ${redactSecrets(snapshot.activeProvider)}")
        appendLine("Last Failed HTTP/Error Code: ${redactSecrets(snapshot.lastFailedHttpCode)}")
        appendLine("Providers:\n${redactSecrets(snapshot.providerSummary.replace("\n", " | "), maxLen = 400)}")
        appendLine("Crash Log Tail: ${redactSecrets(snapshot.lastCrashSummary, maxLen = 240)}")
    }

    private fun readNetworkLabel(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "Unknown"
        val net = cm.activeNetwork ?: return "Offline"
        val caps = cm.getNetworkCapabilities(net) ?: return "Offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi Connected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }
    }
}
