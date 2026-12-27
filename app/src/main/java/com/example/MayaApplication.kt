package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Crash-proof Application entrypoint for Maya AI:
 * Installs a global `Thread.setDefaultUncaughtExceptionHandler` that records any uncaught
 * crash safely to private preferences and restarts `MainActivity` cleanly (with a 4-second
 * crash-loop guard) so Maya never silently dies on launch.
 */
class MayaApplication : Application() {

    companion object {
        private const val TAG = "MayaApplication"
        private const val CRASH_PREFS = "maya_crash_guard_prefs"
        private const val KEY_LAST_CRASH_TIME = "last_crash_time_ms"
        private const val KEY_LAST_CRASH_TRACE = "last_crash_trace"
        private const val CRASH_LOOP_WINDOW_MS = 4_000L

        fun getLastCrashSummary(context: Context): String? {
            return runCatching {
                context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LAST_CRASH_TRACE, null)
            }.getOrNull()
        }

        fun clearLastCrashSummary(context: Context) {
            runCatching {
                context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_LAST_CRASH_TRACE)
                    .apply()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        sanitizeWebViewSeedFiles()
        installCrashGuard()
        initColabGpuBridge()
    }

    private fun initColabGpuBridge() {
        runCatching {
            val bridge = com.example.cloud.ColabGpuBridgeClient.getInstance { message ->
                com.example.model.MayaRuntimeBus.recordTranscriptEntry(
                    isUser = false,
                    text = message
                )
                runCatching {
                    com.example.service.MayaAssistantService.dispatchAction(
                        context = applicationContext,
                        action = com.example.service.MayaAssistantService.ACTION_SPEAK_TEXT,
                        text = message
                    )
                }
            }
            bridge.initialize(applicationContext)
        }.onFailure { err ->
            Log.w(TAG, "ColabGpuBridgeClient init skipped: ${err.message}")
        }
    }

    /**
     * Prevents Chromium WebView from logging `variations_seed_loader.cc: Seed missing signature`
     * when stale or unsigned variations seed files exist inside the private app_webview directory.
     */
    private fun sanitizeWebViewSeedFiles() {
        runCatching {
            val webViewDir = File(dataDir, "app_webview")
            if (webViewDir.exists() && webViewDir.isDirectory) {
                listOf("variations_seed", "variations_seed_new", "variations_stamp").forEach { name ->
                    val seedFile = File(webViewDir, name)
                    if (seedFile.exists()) {
                        seedFile.delete()
                    }
                }
            }
        }
    }

    private fun installCrashGuard() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val stackSummary = "${throwable.javaClass.simpleName}: ${throwable.message}\n${sw.toString().take(800)}"
                Log.e(TAG, "Uncaught exception on thread ${thread.name}: $stackSummary", throwable)

                val prefs = getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val lastCrashMs = prefs.getLong(KEY_LAST_CRASH_TIME, 0L)
                runCatching {
                    com.example.engines.DiagnosticsRecoveryManager.recordCrash(applicationContext, thread.name, throwable)
                }
                prefs.edit()
                    .putLong(KEY_LAST_CRASH_TIME, now)
                    .putString(KEY_LAST_CRASH_TRACE, stackSummary)
                    .commit()

                // Prevent infinite restart loop if crashing immediately back-to-back
                if (now - lastCrashMs > CRASH_LOOP_WINDOW_MS) {
                    val recoverIntent = Intent(applicationContext, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                                Intent.FLAG_ACTIVITY_NO_ANIMATION
                        )
                        putExtra("recovered_from_crash", true)
                    }
                    applicationContext.startActivity(recoverIntent)
                    Process.killProcess(Process.myPid())
                    kotlin.system.exitProcess(0)
                } else {
                    previousHandler?.uncaughtException(thread, throwable)
                }
            } catch (_: Throwable) {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
