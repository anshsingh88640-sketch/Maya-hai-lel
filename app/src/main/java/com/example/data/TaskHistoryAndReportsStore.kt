package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class TaskHistoryRecord(
    val taskId: String,
    val userRequest: String,
    val startedAtMs: Long,
    val completedAtMs: Long,
    val assignedAgents: List<String>,
    val actionsSummary: String,
    val filesChanged: List<String> = emptyList(),
    val repositoriesAffected: List<String> = emptyList(),
    val providerUsed: String = "Local",
    val executionMode: String = "SEQUENTIAL", // PARALLEL_BOUNDED / SEQUENTIAL
    val testResult: String = "N/A",
    val errors: String = "",
    val finalStatus: String // COMPLETED / AWAITING_APPROVAL / FAILED / CANCELLED
) {
    val durationMs: Long get() = (completedAtMs - startedAtMs).coerceAtLeast(0L)
}

/**
 * Persistent Task History & Daily Report Generator (`TaskHistoryAndReportsStore`).
 * Prevents duplicate task IDs, redacts secrets before storage, saves readable reports
 * into `MayaWorkspaceManager`, and answers natural Hindi/Hinglish history queries.
 */
class TaskHistoryAndReportsStore(
    context: Context,
    private val workspace: MayaWorkspaceManager
) {
    companion object {
        private const val PREFS_NAME = "maya_task_history_store"
        private const val KEY_RECORDS = "records_json"
        private const val MAX_RECORDS = 150

        fun formatDateIso(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

        fun buildDailyReportText(dateIso: String, dayRecords: List<TaskHistoryRecord>): String = buildString {
            appendLine("Maya AI Daily Report — $dateIso")
            if (dayRecords.isEmpty()) {
                appendLine("No recorded tasks for $dateIso.")
                return@buildString
            }
            val ok = dayRecords.count { it.finalStatus == "COMPLETED" }
            val waiting = dayRecords.count { it.finalStatus == "AWAITING_APPROVAL" }
            val failed = dayRecords.count { it.finalStatus == "FAILED" }
            val cancelled = dayRecords.count { it.finalStatus == "CANCELLED" }
            appendLine("Summary: ${dayRecords.size} task(s) • $ok completed • $waiting awaiting approval • $failed failed • $cancelled cancelled")
            appendLine()
            dayRecords.forEachIndexed { idx, rec ->
                val agents = rec.assignedAgents.joinToString(", ").ifBlank { "Master Supervisor" }
                appendLine("${idx + 1}. [${rec.finalStatus}] ${rec.userRequest.take(90)}")
                appendLine("   ID: ${rec.taskId.take(8)} • Mode: ${rec.executionMode} • Time: ${rec.durationMs}ms • Provider: ${rec.providerUsed}")
                appendLine("   Agents: $agents")
                if (rec.actionsSummary.isNotBlank()) appendLine("   Result: ${rec.actionsSummary.take(180)}")
                if (rec.errors.isNotBlank()) appendLine("   Error: ${rec.errors.take(140)}")
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _records = MutableStateFlow<List<TaskHistoryRecord>>(emptyList())
    val records: StateFlow<List<TaskHistoryRecord>> = _records.asStateFlow()

    private val _latestDailyReport = MutableStateFlow("")
    val latestDailyReport: StateFlow<String> = _latestDailyReport.asStateFlow()

    init {
        load()
        refreshTodayReport(saveToDisk = false)
    }

    @Synchronized
    fun recordTask(record: TaskHistoryRecord) {
        val safeRec = record.copy(
            userRequest = MayaWorkspaceManager.redactSecrets(record.userRequest),
            actionsSummary = MayaWorkspaceManager.redactSecrets(record.actionsSummary),
            errors = MayaWorkspaceManager.redactSecrets(record.errors)
        )
        val withoutDup = _records.value.filterNot { it.taskId == safeRec.taskId }
        _records.value = (listOf(safeRec) + withoutDup).take(MAX_RECORDS)
        persist()

        val reportText = buildString {
            appendLine("Task ID: ${safeRec.taskId}")
            appendLine("Status: ${safeRec.finalStatus} (${safeRec.executionMode}, ${safeRec.durationMs}ms)")
            appendLine("Request: ${safeRec.userRequest}")
            appendLine("Agents: ${safeRec.assignedAgents.joinToString()}")
            appendLine("Provider: ${safeRec.providerUsed}")
            appendLine("Tests: ${safeRec.testResult}")
            if (safeRec.filesChanged.isNotEmpty()) appendLine("Files: ${safeRec.filesChanged.joinToString()}")
            if (safeRec.repositoriesAffected.isNotEmpty()) appendLine("Repos: ${safeRec.repositoriesAffected.joinToString()}")
            appendLine("Summary: ${safeRec.actionsSummary}")
            if (safeRec.errors.isNotBlank()) appendLine("Errors: ${safeRec.errors}")
        }
        workspace.saveTaskReport(safeRec.taskId, reportText)
        workspace.appendDailyAgentLog("[${safeRec.finalStatus}] ${safeRec.userRequest.take(70)} (${safeRec.providerUsed})")
        refreshTodayReport(saveToDisk = true)
    }

    fun refreshTodayReport(saveToDisk: Boolean = true): String {
        val todayIso = formatDateIso(System.currentTimeMillis())
        val todayItems = _records.value.filter { formatDateIso(it.startedAtMs) == todayIso }
        val text = buildDailyReportText(todayIso, todayItems)
        _latestDailyReport.value = text
        if (saveToDisk) {
            workspace.saveDailyReport(todayIso, text)
        }
        return text
    }

    fun getReportForOffsetDays(daysAgo: Int): String {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
        val targetIso = formatDateIso(cal.timeInMillis)
        val items = _records.value.filter { formatDateIso(it.startedAtMs) == targetIso }
        val text = buildDailyReportText(targetIso, items)
        workspace.saveDailyReport(targetIso, text)
        return text
    }

    fun answerHistoryQuery(query: String, activeAgentNames: List<String> = emptyList()): String {
        val q = query.trim().lowercase(Locale.ROOT)
        return when {
            q.contains("kal") || q.contains("yesterday") -> getReportForOffsetDays(1)
            q.contains("failed") || q.contains("fail") || q.contains("error") -> {
                val lastFailed = _records.value.firstOrNull { it.finalStatus == "FAILED" }
                if (lastFailed == null) "Abhi tak koi failed task record nahi hai."
                else "Last failed task (${lastFailed.taskId.take(8)}): ${lastFailed.userRequest} — Error: ${lastFailed.errors.ifBlank { lastFailed.actionsSummary }}"
            }
            q.contains("backup") -> {
                val backups = workspace.listRecentFiles("GitHub/Backups", 3) + workspace.listRecentFiles("Recovery", 3)
                if (backups.isEmpty()) "Abhi koi local backup file nahi mili. Memory tab se SAF Backup Export chalao."
                else "Latest backup files: " + backups.joinToString(", ") { it.name }
            }
            q.contains("kaunse agents") || q.contains("active agent") || q.contains("running") -> {
                if (activeAgentNames.isEmpty()) "Abhi koi agent actively run nahi kar raha — sab Ready state mein hain."
                else "Abhi active agents: ${activeAgentNames.joinToString(", ")}"
            }
            else -> refreshTodayReport(saveToDisk = false)
        }
    }

    fun clearHistory() {
        _records.value = emptyList()
        prefs.edit().remove(KEY_RECORDS).apply()
        refreshTodayReport(saveToDisk = false)
    }

    private fun load() {
        val raw = prefs.getString(KEY_RECORDS, "[]").orEmpty()
        _records.value = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        TaskHistoryRecord(
                            taskId = o.optString("taskId"),
                            userRequest = o.optString("userRequest"),
                            startedAtMs = o.optLong("startedAtMs", 0L),
                            completedAtMs = o.optLong("completedAtMs", 0L),
                            assignedAgents = jsonArrayToList(o.optJSONArray("assignedAgents")),
                            actionsSummary = o.optString("actionsSummary"),
                            filesChanged = jsonArrayToList(o.optJSONArray("filesChanged")),
                            repositoriesAffected = jsonArrayToList(o.optJSONArray("repositoriesAffected")),
                            providerUsed = o.optString("providerUsed", "Local"),
                            executionMode = o.optString("executionMode", "SEQUENTIAL"),
                            testResult = o.optString("testResult", "N/A"),
                            errors = o.optString("errors"),
                            finalStatus = o.optString("finalStatus", "COMPLETED")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persist() {
        val arr = JSONArray()
        _records.value.forEach { rec ->
            arr.put(JSONObject().apply {
                put("taskId", rec.taskId)
                put("userRequest", rec.userRequest)
                put("startedAtMs", rec.startedAtMs)
                put("completedAtMs", rec.completedAtMs)
                put("assignedAgents", JSONArray(rec.assignedAgents))
                put("actionsSummary", rec.actionsSummary)
                put("filesChanged", JSONArray(rec.filesChanged))
                put("repositoriesAffected", JSONArray(rec.repositoriesAffected))
                put("providerUsed", rec.providerUsed)
                put("executionMode", rec.executionMode)
                put("testResult", rec.testResult)
                put("errors", rec.errors)
                put("finalStatus", rec.finalStatus)
            })
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            if (s.isNotBlank()) add(s)
        }
    }
}
