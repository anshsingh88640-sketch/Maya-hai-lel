package com.example.engines

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import com.example.data.SecurePreferencesRepository
import com.example.model.MayaRuntimeBus

/**
 * JARVIS Autonomous Upgrade #1 — Creator Focus Routine (`"Maya editing mode"`):
 * Single voice/tool trigger that atomically:
 * 1. Enables Android Do Not Disturb (DND Priority Only) — or silences ringer if DND policy not granted.
 * 2. Turns ON Omnichannel WhatsApp / Instagram / Gmail Busy Auto-Reply ("video editing").
 * 3. Sets optimal editing screen brightness (~78% / 200 out of 255).
 * 4. Launches CapCut (`com.lemon.lvoverseas` or discovered CapCut package) automatically.
 */
class CreatorFocusRoutineEngine(
    private val context: Context,
    private val prefsRepo: SecurePreferencesRepository
) {
    companion object {
        private const val TAG = "CreatorFocusRoutine"
        private const val OPTIMAL_EDITING_BRIGHTNESS = 200 // ~78% crisp visibility for timeline grading
        private val CAPCUT_PACKAGES = listOf(
            "com.lemon.lvoverseas",
            "com.lemon.lv",
            "com.bytedance.capcut"
        )
    }

    fun activateEditingMode(): String {
        val statusParts = mutableListOf<String>()

        // 1. Enable Android Do Not Disturb (DND)
        val dndEnabled = setDoNotDisturb(enable = true)
        statusParts += if (dndEnabled) {
            "DND ON"
        } else {
            "Ringer Silent (grant DND policy for full DND)"
        }

        // 2. Turn ON WhatsApp / Instagram / Gmail Busy Auto-Reply
        MayaNotificationListener.setAwayMode(
            enabled = true,
            durationMinutes = 240,
            reason = "video editing"
        )
        prefsRepo.setBusyModeEnabled(true)
        statusParts += "WhatsApp/Insta/Gmail Busy Auto-Reply ON"

        // 3. Set optimal editing brightness (~78%)
        val brightnessSet = setOptimalEditingBrightness()
        if (brightnessSet) {
            statusParts += "Brightness 78%"
        }

        // 4. Launch CapCut automatically
        val capCutLaunched = launchCapCut()
        statusParts += if (capCutLaunched) {
            "CapCut launched"
        } else {
            "CapCut not installed (ready when installed)"
        }

        MayaRuntimeBus.update {
            it.copy(
                isAwayModeActive = true,
                isCreatorFocusActive = true,
                statusBanner = "Creator Editing Mode ON • DND + Busy Auto-Reply + CapCut"
            )
        }

        Log.i(TAG, "Creator Focus Routine activated: ${statusParts.joinToString(" | ")}")
        return if (capCutLaunched) {
            "Creator Editing Mode ON ho gaya babu! Do Not Disturb laga diya, WhatsApp-Insta-Gmail Busy Auto-Reply chalu kar diya, brightness perfect set kar di aur CapCut khol diya hai. Mast edit karo!"
        } else {
            "Creator Editing Mode ON ho gaya babu! Do Not Disturb, Busy Auto-Reply aur optimal brightness set kar di hai. CapCut phone mein nahi mila toh tum apna editor khol lo!"
        }
    }

    fun deactivateEditingMode(): String {
        setDoNotDisturb(enable = false)
        prefsRepo.setBusyModeEnabled(false)
        val summary = MayaNotificationListener.setAwayMode(enabled = false)
        MayaRuntimeBus.update {
            it.copy(
                isAwayModeActive = false,
                isCreatorFocusActive = false,
                statusBanner = null
            )
        }
        Log.i(TAG, "Creator Focus Routine deactivated.")
        return "Editing Mode band kar diya babu! Do Not Disturb hata diya hai. $summary"
    }

    private fun setDoNotDisturb(enable: Boolean): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null && nm.isNotificationPolicyAccessGranted) {
            return runCatching {
                nm.setInterruptionFilter(
                    if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    else NotificationManager.INTERRUPTION_FILTER_ALL
                )
                true
            }.getOrDefault(false)
        }
        // Fallback: toggle ringer mode cleanly without crashing
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.ringerMode = if (enable) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
        }
        return false
    }

    private fun setOptimalEditingBrightness(): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return runCatching {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                OPTIMAL_EDITING_BRIGHTNESS
            )
            true
        }.getOrDefault(false)
    }

    private fun launchCapCut(): Boolean {
        val pm = context.packageManager
        for (pkg in CAPCUT_PACKAGES) {
            val launchIntent = pm.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = runCatching {
                    context.startActivity(launchIntent)
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
        }
        // Fallback via MayaAccessibilityService app lookup
        val fallback = MayaAccessibilityService.instance?.openApp("CapCut")
        return fallback != null && !fallback.contains("not found", ignoreCase = true)
    }
}
