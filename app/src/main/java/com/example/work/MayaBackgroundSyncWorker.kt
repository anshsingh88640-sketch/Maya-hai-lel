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
        const val ACTION_SD_MEMORY_SYNC = "sd_memory_sync"
        const val ACTION_MEDE_RECOVERY = "mede_recovery"
        const val KEY_TASK_ID = "maya_task_id"

        fun scheduleReliableReminder(context: Context, delaySeconds: Long, message: String) {
            val store = PersistentAutonomousTaskStore(context.applicationContext)
            val task = store.createTask("Reminder: ${message.take(40)}", ACTION_VOICE_REMINDER)
            val data = Data.Builder()
                .putString(KEY_ACTION, ACTION_VOICE_REMINDER)
                .putString(KEY_PAYLOAD, message)
                .putString(KEY_TASK_ID, task.taskId)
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
            store.updateTask(task.taskId, logLine = "Scheduled via WorkManager (delay=${delaySeconds}s)")
        }

        fun enqueueSdMemorySync(context: Context) {
            val store = PersistentAutonomousTaskStore(context.applicationContext)
            val task = store.createTask("SD Card Memory Sync", ACTION_SD_MEMORY_SYNC)
            val data = Data.Builder()
                .putString(KEY_ACTION, ACTION_SD_MEMORY_SYNC)
                .putString(KEY_TASK_ID, task.taskId)
                .build()
            val request = OneTimeWorkRequestBuilder<MayaBackgroundSyncWorker>()
                .setInputData(data)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "maya_sd_memory_sync",
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }

    override suspend fun doWork(): Result {
        val action = inputData.getString(KEY_ACTION).orEmpty()
        val payload = inputData.getString(KEY_PAYLOAD).orEmpty()
        val taskId = inputData.getString(KEY_TASK_ID).orEmpty()
        val store = PersistentAutonomousTaskStore(applicationContext)
        if (taskId.isNotBlank()) {
            store.updateTask(taskId, status = PersistentTaskStatus.RUNNING, progressPercent = 15, logLine = "Started action=$action")
        }
        return try {
            when (action) {
                ACTION_VOICE_REMINDER -> {
                    if (payload.isNotBlank()) {
                        MayaAssistantService.dispatchAction(
                            applicationContext,
                            MayaAssistantService.ACTION_SPEAK_REMINDER,
                            payload
                        )
                    }
                    if (taskId.isNotBlank()) {
                        store.updateTask(taskId, status = PersistentTaskStatus.COMPLETED, progressPercent = 100, logLine = "Reminder dispatched")
                    }
                }
                ACTION_SD_MEMORY_SYNC -> {
                    val engine = com.example.memory.sdcard.SdCardConversationMemoryEngine.getInstance(applicationContext)
                    val syncedCount = engine.syncPendingQueueToSdCard()
                    if (taskId.isNotBlank()) {
                        store.updateTask(taskId, status = PersistentTaskStatus.COMPLETED, progressPercent = 100, logLine = "Synced $syncedCount queued message(s) to SD card.")
                    }
                }
                ACTION_MEDE_RECOVERY -> {
                    val pm = com.example.dev.MedePackageManager(
                        applicationContext,
                        com.example.data.MayaWorkspaceManager(applicationContext)
                    )
                    val count = pm.recoverIncompleteInstalls()
                    if (taskId.isNotBlank()) {
                        store.updateTask(taskId, status = PersistentTaskStatus.COMPLETED, progressPercent = 100, logLine = "Recovered $count staging item(s)")
                    }
                }
                else -> {
                    if (taskId.isNotBlank()) {
                        store.updateTask(taskId, status = PersistentTaskStatus.COMPLETED, progressPercent = 100, logLine = "No-op completed")
                    }
                }
            }
            Result.success()
        } catch (err: Exception) {
            if (taskId.isNotBlank()) {
                store.updateTask(
                    taskId,
                    status = PersistentTaskStatus.FAILED,
                    errorMessage = err.message ?: "Worker error",
                    incrementRetry = true
                )
            }
            Result.retry()
        }
    }
}
