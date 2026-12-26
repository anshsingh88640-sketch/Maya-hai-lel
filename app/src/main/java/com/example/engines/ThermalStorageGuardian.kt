package com.example.engines

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.util.Log
import com.example.data.SecurePreferencesRepository
import com.example.model.MayaRuntimeBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * JARVIS Autonomous Upgrade #2 — Proactive Thermal & Storage Guardian:
 * - Periodically monitors `BatteryManager.EXTRA_TEMPERATURE` and free internal storage (`StatFs`)
 *   ONLY while Maya is active (strictly stopped when killed or in Gaming Mode).
 * - If device temperature crosses `41.0°C` OR free storage drops below `3.0 GB`, Maya proactively
 *   alerts Ansh gently in Google `Aoede` voice (rate-limited with a 15-minute cooldown per alert).
 */
class ThermalStorageGuardian(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefsRepo: SecurePreferencesRepository,
    private val onProactiveWarning: (spokenWarning: String, bannerText: String) -> Unit
) {
    companion object {
        private const val TAG = "ThermalStorageGuardian"
        private const val CHECK_INTERVAL_MS = 90_000L
        private const val THERMAL_THRESHOLD_C = 41.0f
        private const val STORAGE_THRESHOLD_GB = 3.0
        private const val ALERT_COOLDOWN_MS = 15 * 60 * 1000L
    }

    private var monitorJob: Job? = null
    private val lastThermalAlertMs = AtomicLong(0L)
    private val lastStorageAlertMs = AtomicLong(0L)

    fun start() {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch(Dispatchers.IO) {
            // Initial grace delay so boot greeting never collides with thermal/storage alert
            delay(25_000L)
            while (isActive) {
                if (!prefsRepo.isManuallyKilledSync()) {
                    runSingleCheck(triggerVoiceAlert = true)
                }
                delay(CHECK_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }

    fun evaluateBatteryIntent(batteryIntent: Intent?) {
        if (prefsRepo.isManuallyKilledSync()) return
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        if (tempTenths <= 0) return
        val tempC = tempTenths / 10f
        val freeGb = readFreeInternalStorageGb()
        MayaRuntimeBus.update {
            it.copy(
                deviceTempCelsius = tempC,
                freeStorageGb = freeGb
            )
        }
        maybeWarnThermal(tempC)
    }

    fun runSingleCheck(triggerVoiceAlert: Boolean): String {
        val tempC = readCurrentBatteryTempC()
        val freeGb = readFreeInternalStorageGb()
        MayaRuntimeBus.update {
            it.copy(
                deviceTempCelsius = tempC,
                freeStorageGb = freeGb
            )
        }
        if (triggerVoiceAlert) {
            if (!maybeWarnThermal(tempC)) {
                maybeWarnStorage(freeGb)
            }
        }
        return String.format(
            Locale.US,
            "Phone temp %.1f°C • Free storage %.2f GB",
            tempC,
            freeGb
        )
    }

    private fun maybeWarnThermal(tempC: Float): Boolean {
        if (tempC < THERMAL_THRESHOLD_C) return false
        val now = System.currentTimeMillis()
        val prev = lastThermalAlertMs.get()
        if (now - prev < ALERT_COOLDOWN_MS) return false
        lastThermalAlertMs.set(now)

        val formatted = String.format(Locale.US, "%.1f", tempC)
        val spoken = "Babu, phone thoda garam ho raha hai — temperature $formatted degree pahunch gaya hai. 5 minute ka chhota cooling break le lo na, phir aaram se continue karna!"
        val banner = "Thermal Guard: ${formatted}°C — Take a short cooling break!"
        Log.w(TAG, "Thermal threshold crossed: ${formatted}°C")
        onProactiveWarning(spoken, banner)
        return true
    }

    private fun maybeWarnStorage(freeGb: Double): Boolean {
        if (freeGb <= 0.0 || freeGb >= STORAGE_THRESHOLD_GB) return false
        val now = System.currentTimeMillis()
        val prev = lastStorageAlertMs.get()
        if (now - prev < ALERT_COOLDOWN_MS) return false
        lastStorageAlertMs.set(now)

        val formatted = String.format(Locale.US, "%.1f", freeGb)
        val spoken = "Babu, phone ki storage kaafi kam ho gayi hai — sirf $formatted GB bachi hai. Purane screenshots ya bade videos thode clean kar lein warna phone slow ho jayega!"
        val banner = "Storage Guard: Only $formatted GB free!"
        Log.w(TAG, "Low storage threshold crossed: $formatted GB free")
        onProactiveWarning(spoken, banner)
        return true
    }

    private fun readCurrentBatteryTempC(): Float {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (tenths > 0) tenths / 10f else 0f
        }.getOrDefault(0f)
    }

    private fun readFreeInternalStorageGb(): Double {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val freeBytes = stat.availableBytes
            freeBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        }.getOrDefault(0.0)
    }

    data class DeviceResourceBudget(
        val tempCelsius: Float,
        val freeStorageGb: Double,
        val freeRamMb: Long,
        val batteryPercent: Int,
        val isCharging: Boolean,
        val allowHeavyLocalTask: Boolean,
        val maxConcurrentAgents: Int,
        val shouldOffloadToCloud: Boolean,
        val reason: String
    )

    fun evaluateDeviceBudget(): DeviceResourceBudget {
        val intent = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0).let { if (it > 0) it / 10f else 0f }
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val freeGb = readFreeInternalStorageGb()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val memInfo = android.app.ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(memInfo) }
        val freeRamMb = memInfo.availMem / (1024L * 1024L)

        val hot = tempC >= THERMAL_THRESHOLD_C
        val lowStorage = freeGb in 0.01..STORAGE_THRESHOLD_GB
        val lowBattery = batteryPct < 20 && !charging
        val lowRam = freeRamMb in 1L..900L
        val offload = hot || lowBattery || lowRam
        val maxAgents = when {
            hot || lowBattery || lowRam -> 1
            batteryPct < 40 && !charging -> 2
            else -> 3
        }
        val reason = buildString {
            if (hot) append("Thermal ${tempC}°C >= ${THERMAL_THRESHOLD_C}°C; ")
            if (lowStorage) append("Low storage ${String.format(Locale.US, "%.1f", freeGb)}GB; ")
            if (lowBattery) append("Battery $batteryPct% (not charging); ")
            if (lowRam) append("Free RAM ${freeRamMb}MB; ")
            if (isEmpty()) append("Healthy (8GB-class mobile budget OK).")
        }.trim()

        return DeviceResourceBudget(
            tempCelsius = tempC,
            freeStorageGb = freeGb,
            freeRamMb = freeRamMb,
            batteryPercent = batteryPct,
            isCharging = charging,
            allowHeavyLocalTask = !offload && !lowStorage,
            maxConcurrentAgents = maxAgents,
            shouldOffloadToCloud = offload,
            reason = reason
        )
    }

    /**
     * Safely removes ONLY stale temporary files inside app cacheDir (never touches user memories or backups).
     */
    fun cleanupStaleTempFiles(olderThanHours: Long = 24L): Int {
        val cutoff = System.currentTimeMillis() - olderThanHours.coerceAtLeast(1L) * 3_600_000L
        var removed = 0
        runCatching {
            context.cacheDir.walkBottomUp()
                .filter { it != context.cacheDir && it.isFile && it.lastModified() < cutoff && it.name.endsWith(".tmp") }
                .forEach { f ->
                    if (f.delete()) removed++
                }
        }
        return removed
    }
}
