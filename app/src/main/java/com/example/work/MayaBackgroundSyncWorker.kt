package com.example.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.service.MayaAssistantService
import java.util.concurrent.TimeUnit

/**
 * WorkManager-backed reliable background worker for Maya AI delayed voice reminders,
 * offline maintenance checks, and durable follow-up execution across Android 15 Doze states.
 */
class MayaBackgroundSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_ACTION = "maya_work_action"
        const val KEY_PAYLOAD = "maya_work_payload"
        const val ACTION_VOICE_REMINDER = "voice_reminder"

        fun scheduleReliableReminder(context: Context, delaySeconds: Long, message: String) {
            val data = Data.Builder()
                .putString(KEY_ACTION, ACTION_VOICE_REMINDER)
                .putString(KEY_PAYLOAD, message)
                .build()

            val request = OneTimeWorkRequestBuilder<MayaBackgroundSyncWorker>()
                .setInitialDelay(delaySeconds.coerceAtLeast(5L), TimeUnit.SECONDS)
                .setInputData(data)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "maya_reminder_${message.hashCode()}",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    override suspend fun doWork(): Result {
        val action = inputData.getString(KEY_ACTION).orEmpty()
        val payload = inputData.getString(KEY_PAYLOAD).orEmpty()
        if (action == ACTION_VOICE_REMINDER && payload.isNotBlank()) {
            MayaAssistantService.dispatchAction(
                applicationContext,
                MayaAssistantService.ACTION_SPEAK_REMINDER,
                payload
            )
        }
        return Result.success()
    }
}
