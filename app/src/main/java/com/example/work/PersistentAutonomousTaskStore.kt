package com.example.work

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class PersistentTaskStatus(val label: String) {
    QUEUED("Queued"),
    RUNNING("Running"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
    INTERRUPTED("Interrupted")
}

data class PersistentAutonomousTask(
    val taskId: String,
    val title: String,
    val taskType: String,
    val status: PersistentTaskStatus,
    val progressPercent: Int,
    val logExcerpt: String,
    val errorMessage: String,
    val retryCount: Int,
    val workRequestId: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

/**
 * SQLite-backed persistent autonomous background task store replacing in-memory-only
 * `ConcurrentHashMap` tracking across process death and Android 15 Doze restarts.
 */
class PersistentAutonomousTaskStore(
    context: Context,
    dbName: String = "maya_autonomous_tasks.db"
) : SQLiteOpenHelper(context.applicationContext, dbName, null, 1) {

    companion object {
        private const val T_TASKS = "autonomous_tasks"
    }

    private val _tasks = MutableStateFlow<List<PersistentAutonomousTask>>(emptyList())
    val tasks: StateFlow<List<PersistentAutonomousTask>> = _tasks.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $T_TASKS (
                task_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                task_type TEXT NOT NULL,
                status TEXT NOT NULL,
                progress_pct INTEGER NOT NULL DEFAULT 0,
                log_excerpt TEXT NOT NULL DEFAULT '',
                error_message TEXT NOT NULL DEFAULT '',
                retry_count INTEGER NOT NULL DEFAULT 0,
                work_request_id TEXT NOT NULL DEFAULT '',
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun createTask(title: String, taskType: String, workRequestId: String = ""): PersistentAutonomousTask {
        val now = System.currentTimeMillis()
        val task = PersistentAutonomousTask(
            taskId = "task_${UUID.randomUUID().toString().take(8)}",
            title = title.trim().take(120),
            taskType = taskType.trim().take(40),
            status = PersistentTaskStatus.QUEUED,
            progressPercent = 0,
            logExcerpt = "Created",
            errorMessage = "",
            retryCount = 0,
            workRequestId = workRequestId,
            createdAtMs = now,
            updatedAtMs = now
        )
        writableDatabase.insertOrThrow(
            T_TASKS,
            null,
            ContentValues().apply {
                put("task_id", task.taskId)
                put("title", task.title)
                put("task_type", task.taskType)
                put("status", task.status.name)
                put("progress_pct", task.progressPercent)
                put("log_excerpt", task.logExcerpt)
                put("error_message", task.errorMessage)
                put("retry_count", task.retryCount)
                put("work_request_id", task.workRequestId)
                put("created_at_ms", task.createdAtMs)
                put("updated_at_ms", task.updatedAtMs)
            }
        )
        refreshFlow()
        return task
    }

    @Synchronized
    fun updateTask(
        taskId: String,
        status: PersistentTaskStatus? = null,
        progressPercent: Int? = null,
        logLine: String? = null,
        errorMessage: String? = null,
        incrementRetry: Boolean = false
    ) {
        val existing = getTask(taskId) ?: return
        val newLog = if (!logLine.isNullOrBlank()) {
            (existing.logExcerpt + "\n" + logLine.take(300)).takeLast(1800)
        } else existing.logExcerpt
        val cv = ContentValues().apply {
            if (status != null) put("status", status.name)
            if (progressPercent != null) put("progress_pct", progressPercent.coerceIn(0, 100))
            put("log_excerpt", newLog)
            if (errorMessage != null) put("error_message", errorMessage.take(500))
            if (incrementRetry) put("retry_count", existing.retryCount + 1)
            put("updated_at_ms", System.currentTimeMillis())
        }
        writableDatabase.update(T_TASKS, cv, "task_id = ?", arrayOf(taskId))
        refreshFlow()
    }

    fun getTask(taskId: String): PersistentAutonomousTask? =
        readableDatabase.rawQuery(
            "SELECT task_id, title, task_type, status, progress_pct, log_excerpt, error_message, retry_count, work_request_id, created_at_ms, updated_at_ms FROM $T_TASKS WHERE task_id = ?",
            arrayOf(taskId)
        ).use { c -> if (c.moveToFirst()) readCursor(c) else null }

    fun listRecentTasks(limit: Int = 50): List<PersistentAutonomousTask> =
        readableDatabase.rawQuery(
            "SELECT task_id, title, task_type, status, progress_pct, log_excerpt, error_message, retry_count, work_request_id, created_at_ms, updated_at_ms FROM $T_TASKS ORDER BY updated_at_ms DESC LIMIT ?",
            arrayOf(limit.coerceIn(1, 200).toString())
        ).use { c -> buildList { while (c.moveToNext()) add(readCursor(c)) } }

    @Synchronized
    fun markStuckRunningTasksInterrupted(): Int {
        val cv = ContentValues().apply {
            put("status", PersistentTaskStatus.INTERRUPTED.name)
            put("error_message", "Process restarted before completion; eligible for retry.")
            put("updated_at_ms", System.currentTimeMillis())
        }
        val affected = writableDatabase.update(T_TASKS, cv, "status = ?", arrayOf(PersistentTaskStatus.RUNNING.name))
        refreshFlow()
        return affected
    }

    fun refreshFlow() {
        _tasks.value = listRecentTasks()
    }

    private fun readCursor(c: android.database.Cursor) = PersistentAutonomousTask(
        taskId = c.getString(0),
        title = c.getString(1),
        taskType = c.getString(2),
        status = runCatching { PersistentTaskStatus.valueOf(c.getString(3)) }.getOrDefault(PersistentTaskStatus.QUEUED),
        progressPercent = c.getInt(4),
        logExcerpt = c.getString(5),
        errorMessage = c.getString(6),
        retryCount = c.getInt(7),
        workRequestId = c.getString(8),
        createdAtMs = c.getLong(9),
        updatedAtMs = c.getLong(10)
    )
}
