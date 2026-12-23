package com.example.security

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.engines.MayaAccessibilityService

/**
 * Maya AI Device Administrator Receiver for instant lock screen protection
 * during Voice Guard Away / Guard Mode (Strike 2 stranger defense).
 * Automatically falls back to MayaAccessibilityService.lockDeviceScreen()
 * if Device Admin has not been enabled yet.
 */
class MayaDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "Maya Device Admin enabled for Away/Guard instant lock.")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.i(TAG, "Maya Device Admin disabled.")
    }

    companion object {
        private const val TAG = "MayaDeviceAdmin"

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, MayaDeviceAdminReceiver::class.java)

        fun isDeviceAdminActive(context: Context): Boolean {
            return runCatching {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                dpm.isAdminActive(componentName(context))
            }.getOrDefault(false)
        }

        fun createEnableDeviceAdminIntent(context: Context): Intent {
            return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName(context))
                putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Allows Maya AI Voice Guard (Away / Guard Mode) to immediately lock your screen if an unauthorized stranger tries to use your phone."
                )
            }
        }

        /**
         * Locks the phone immediately via DevicePolicyManager.lockNow() when Device Admin
         * is active, with automatic fallback to Accessibility GLOBAL_ACTION_LOCK_SCREEN.
         */
        fun lockScreenNow(context: Context): Boolean {
            val dpmLocked = runCatching {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                if (dpm.isAdminActive(componentName(context))) {
                    dpm.lockNow()
                    Log.w(TAG, "Screen locked via DevicePolicyManager.lockNow().")
                    true
                } else {
                    false
                }
            }.getOrDefault(false)

            if (dpmLocked) return true

            val accessibilityLocked = runCatching {
                MayaAccessibilityService.instance?.lockDeviceScreen() == true
            }.getOrDefault(false)

            if (accessibilityLocked) {
                Log.w(TAG, "Screen locked via Accessibility GLOBAL_ACTION_LOCK_SCREEN fallback.")
            } else {
                Log.w(TAG, "Unable to lock screen — enable Device Admin or Maya Accessibility Service.")
            }
            return accessibilityLocked
        }
    }
}
