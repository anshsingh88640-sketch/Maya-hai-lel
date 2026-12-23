package com.example.security

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import com.example.data.SecurePreferencesRepository
import com.example.engines.MayaAccessibilityService

/**
 * Lightweight transparent lock-screen wake activity triggered when the offline wake word "Maya"
 * fires while the screen is off or locked:
 * 1. Immediately wakes the display (`setTurnScreenOn(true)` + `setShowWhenLocked(true)`).
 * 2. Calls `KeyguardManager.requestDismissKeyguard()` to dismiss swipe / Smart-Lock lock screens.
 * 3. If a secure PIN lock is active AND the user explicitly saved an optional Encrypted Auto-Unlock PIN,
 *    delegates swipe-up + PIN entry to `MayaAccessibilityService.autoUnlockWithPin(pin)`.
 */
class MayaWakeLockActivity : ComponentActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var autoFinishRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val requestUnlock = intent.getBooleanExtra(EXTRA_ATTEMPT_UNLOCK, true)
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

        if (requestUnlock && km.isKeyguardLocked) {
            val savedPin = SecurePreferencesRepository(applicationContext).getAutoUnlockPin()
            val isSecureLock = km.isKeyguardSecure

            runCatching {
                km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        Log.i(TAG, "Keyguard dismissed cleanly via KeyguardManager.")
                        finishSafely()
                    }

                    override fun onDismissCancelled() {
                        Log.i(TAG, "Keyguard dismiss cancelled or awaiting PIN.")
                        finishSafely()
                    }

                    override fun onDismissError() {
                        Log.w(TAG, "Keyguard dismiss error.")
                        finishSafely()
                    }
                })
            }

            if (isSecureLock && savedPin.length >= 4) {
                handler.postDelayed({
                    val stillLocked = km.isKeyguardLocked
                    if (stillLocked) {
                        MayaAccessibilityService.instance?.autoUnlockWithPin(savedPin)
                    }
                }, 480L)
            }
        }

        autoFinishRunnable = Runnable { finishSafely() }
        handler.postDelayed(autoFinishRunnable!!, 2200L)
    }

    private fun finishSafely() {
        autoFinishRunnable?.let { handler.removeCallbacks(it) }
        if (!isFinishing && !isDestroyed) {
            finish()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }

    override fun onDestroy() {
        autoFinishRunnable?.let { handler.removeCallbacks(it) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MayaWakeLockActivity"
        private const val EXTRA_ATTEMPT_UNLOCK = "extra_attempt_unlock"

        @Suppress("DEPRECATION")
        fun wakeScreenAndRequestUnlock(context: Context, attemptUnlock: Boolean = true) {
            // 1. Immediately wake screen hardware via FULL_WAKE_LOCK | ACQUIRE_CAUSES_WAKEUP | ON_AFTER_RELEASE
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                val wl = runCatching {
                    pm.newWakeLock(
                        PowerManager.FULL_WAKE_LOCK or
                            PowerManager.ACQUIRE_CAUSES_WAKEUP or
                            PowerManager.ON_AFTER_RELEASE,
                        "MayaAI:FullScreenWakeLock"
                    )
                }.getOrElse {
                    pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                            PowerManager.ACQUIRE_CAUSES_WAKEUP or
                            PowerManager.ON_AFTER_RELEASE,
                        "MayaAI:ScreenBrightWakeLock"
                    )
                }
                wl.setReferenceCounted(false)
                wl.acquire(8_000L)
            }.onFailure { err ->
                Log.w(TAG, "PowerManager screen wake failed: ${err.message}")
            }

            // 2. Launch transparent showWhenLocked + turnScreenOn activity to request keyguard dismiss
            runCatching {
                val intent = Intent(context, MayaWakeLockActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    )
                    putExtra(EXTRA_ATTEMPT_UNLOCK, attemptUnlock)
                }
                context.startActivity(intent)
            }.onFailure { err ->
                Log.w(TAG, "Could not launch MayaWakeLockActivity: ${err.message}")
                // Direct Accessibility PIN unlock fallback if background activity launch is restricted
                if (attemptUnlock) {
                    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                    val pin = SecurePreferencesRepository(context.applicationContext).getAutoUnlockPin()
                    if (km.isKeyguardLocked && pin.length >= 4) {
                        MayaAccessibilityService.instance?.autoUnlockWithPin(pin)
                    }
                }
            }
        }
    }
}
