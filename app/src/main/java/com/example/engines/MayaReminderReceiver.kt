package com.example.engines

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.service.MayaAssistantService

/**
 * ENGINE 9: BroadcastReceiver woken at the exact scheduled second via
 * AlarmManager.setExactAndAllowWhileIdle so Maya speaks Ansh's reminder aloud.
 */
class MayaReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val message = intent.getStringExtra(MayaAssistantService.EXTRA_TEXT)
            ?.takeIf { it.isNotBlank() }
            ?: "Reminder time ho gaya hai Ansh!"

        val svcIntent = Intent(context, MayaAssistantService::class.java).apply {
            action = MayaAssistantService.ACTION_SPEAK_REMINDER
            putExtra(MayaAssistantService.EXTRA_TEXT, message)
        }
        runCatching { ContextCompat.startForegroundService(context, svcIntent) }
    }
}
