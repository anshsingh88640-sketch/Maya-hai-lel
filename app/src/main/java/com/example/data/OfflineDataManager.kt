package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import com.example.ai.ApiHealthTracker
import com.example.ai.NetworkUsageSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

data class StorageFolderUsage(
    val folderName: String,
    val bytes: Long,
    val fileCount: Int
)

data class DeviceResourceSnapshot(
    val isNetworkConnected: Boolean,
    val isMeteredConnection: Boolean,
    val networkTransportLabel: String,
    val availableRamMb: Long,
    val totalRamMb: Long,
    val batteryPercent: Int,
    val batteryTempCelsius: Float,
    val isCharging: Boolean,
    val freeStorageGb: Double,
    val totalStorageGb: Double,
    val folderBreakdown: List<StorageFolderUsage>
)

/**
 * Part 12: Offline/Online Mode Toggle, Data Consumption, Storage & Device Resource Manager.
 */
class OfflineDataManager(
    private val context: Context,
    private val workspaceManager: MayaWorkspaceManager,
    val healthTracker: ApiHealthTracker
) {
    companion object {
        private const val PREFS_NAME = "maya_offline_data_prefs"
        private const val KEY_OFFLINE_MODE = "offline_mode_enabled"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _isOfflineMode = MutableStateFlow(prefs.getBoolean(KEY_OFFLINE_MODE, false))
    val isOfflineMode: StateFlow<Boolean> = _isOfflineMode.asStateFlow()

    val networkUsage: StateFlow<NetworkUsageSnapshot> = healthTracker.snapshot

    private val _deviceResources = MutableStateFlow<DeviceResourceSnapshot?>(null)
    val deviceResources: StateFlow<DeviceResourceSnapshot?> = _deviceResources.asStateFlow()

    fun setOfflineMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OFFLINE_MODE, enabled).apply()
        _isOfflineMode.value = enabled
    }

    fun isNetworkCurrentlyOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun refreshResourceSnapshot(): DeviceResourceSnapshot = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(activeNet)
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val metered = cm?.isActiveNetworkMetered ?: false
        val transport = when {
            !connected -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val battIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val tempTenths = battIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val status = battIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val battPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val freeGb = (stat?.availableBytes ?: 0L).toDouble() / (1024.0 * 1024.0 * 1024.0)
        val totalGb = (stat?.totalBytes ?: 0L).toDouble() / (1024.0 * 1024.0 * 1024.0)

        val breakdown = workspaceManager.workspaceRoot.listFiles().orEmpty()
            .filter { it.isDirectory }
            .sortedBy { it.name }
            .map { dir ->
                val files = dir.walkTopDown().maxDepth(4).filter { it.isFile }.toList()
                StorageFolderUsage(
                    folderName = dir.name,
                    bytes = files.sumOf(File::length),
                    fileCount = files.size
                )
            }
            .sortedByDescending { it.bytes }

        DeviceResourceSnapshot(
            isNetworkConnected = connected,
            isMeteredConnection = metered,
            networkTransportLabel = transport,
            availableRamMb = memInfo.availMem / (1024L * 1024L),
            totalRamMb = memInfo.totalMem / (1024L * 1024L),
            batteryPercent = battPct,
            batteryTempCelsius = tempTenths / 10f,
            isCharging = charging,
            freeStorageGb = freeGb,
            totalStorageGb = totalGb,
            folderBreakdown = breakdown
        ).also { _deviceResources.value = it }
    }

    fun resetDataUsageCounters() {
        healthTracker.resetUsage()
    }
}
