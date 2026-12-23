package com.example.engines

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.util.Locale

data class InstalledAppEntry(
    val label: String,
    val packageName: String
)

data class PendingSensitiveAction(
    val id: String = System.currentTimeMillis().toString(),
    val title: String,
    val detail: String,
    val category: String, // MESSAGE / DELETE / PAYMENT / SHARE / SECURITY
    val onConfirm: () -> String
)

/**
 * Unified Native Phone Automation Coordinator & Security Confirmation Gate.
 * Wraps `MayaAccessibilityService` + fuzzy `PackageManager` app discovery + safe deep links.
 * Strictly requires explicit user confirmation for sensitive actions (sending messages, deleting files,
 * payments, sharing private data, or changing security settings).
 */
class PhoneAutomationCoordinator(private val context: Context) {

    fun listInstalledApps(query: String = ""): List<InstalledAppEntry> {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }

        val q = query.trim().lowercase(Locale.ROOT)
        return activities
            .map {
                InstalledAppEntry(
                    label = it.loadLabel(pm)?.toString().orEmpty().ifBlank { it.activityInfo.packageName },
                    packageName = it.activityInfo.packageName
                )
            }
            .distinctBy { it.packageName }
            .filter {
                q.isEmpty() ||
                    it.label.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q)
            }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    fun launchAppByPackage(packageName: String): String {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return "Unable to launch $packageName (no launch intent found)."
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            "Opened $packageName."
        }.getOrElse { "Launch failed: ${it.message}" }
    }

    fun openSystemSettings(action: String): String {
        val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        return runCatching {
            context.startActivity(intent)
            "Opened system settings."
        }.getOrElse { "Could not open settings: ${it.message}" }
    }

    fun openDeepLink(uriString: String): String {
        val cleaned = uriString.trim()
        val parsed = runCatching { Uri.parse(cleaned) }.getOrNull()
            ?: return "Invalid link."
        val scheme = parsed.scheme?.lowercase(Locale.ROOT).orEmpty()
        if (scheme !in setOf("https", "http", "tel", "mailto", "geo")) {
            return "Blocked unsupported link scheme '$scheme'."
        }
        val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Opened link."
        }.getOrElse { "Could not open link: ${it.message}" }
    }

    fun isAccessibilityConnected(): Boolean = MayaAccessibilityService.instance != null

    fun performGlobalNavigation(action: String): String {
        val svc = MayaAccessibilityService.instance
            ?: return "Accessibility Service is off. Enable it in Settings for UI automation."
        val code = when (action.lowercase(Locale.ROOT)) {
            "home" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
            "back" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
            "recents" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> return "Unsupported navigation action: $action"
        }
        val ok = svc.performGlobalAction(code)
        return if (ok) "Performed $action." else "System declined $action."
    }

    fun readScreenSummary(): String {
        val svc = MayaAccessibilityService.instance
            ?: return "Accessibility Service is off."
        return svc.inspectCurrentScreenText()
    }

    fun quickSystemShortcuts(): List<Pair<String, String>> = listOf(
        "Wi-Fi Settings" to Settings.ACTION_WIFI_SETTINGS,
        "Bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "Display" to Settings.ACTION_DISPLAY_SETTINGS,
        "Battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
        "Storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        "Sound" to Settings.ACTION_SOUND_SETTINGS
    )

    companion object {
        fun requiresConfirmation(category: String): Boolean =
            category.uppercase(Locale.ROOT) in setOf("MESSAGE", "CALL", "DELETE", "PAYMENT", "SHARE", "SECURITY")
    }
}
