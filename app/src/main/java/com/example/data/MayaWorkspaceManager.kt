package com.example.data

import android.content.Context
import android.os.Environment
import android.os.StatFs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WorkspaceHealthSummary(
    val rootPath: String,
    val createdFolderCount: Int,
    val totalFolderCount: Int,
    val freeStorageGb: Double,
    val lowStorageWarning: Boolean,
    val fileCount: Int,
    val backupNote: String
)

/**
 * Primary Phone Workspace Manager (`MayaWorkspaceManager`).
 *
 * Storage & Android 15 safety invariants:
 * - Creates the full `Maya/` hierarchy inside supported app-scoped shared/internal storage
 *   (`getExternalFilesDir(null)/Maya` with fallback to `filesDir/Maya`) — no broad
 *   `MANAGE_EXTERNAL_STORAGE` hacks and works safely on Realme 11 5G / Android 15.
 * - Guards writes against low free storage (< 1.5 GB warns; < 0.5 GB blocks large writes).
 * - Sanitizes/redacts any accidental API keys, tokens, or secrets before writing text files.
 * - Never silently deletes user project files.
 */
class MayaWorkspaceManager(private val context: Context) {

    companion object {
        private const val MIN_FREE_GB_FOR_LARGE_WRITES = 0.5
        private const val LOW_STORAGE_WARN_GB = 1.5

        val REQUIRED_FOLDERS: List<String> = listOf(
            "Brain/Conversations",
            "Brain/Memory",
            "Brain/Daily_Reports",
            "Brain/Summaries",
            "Projects/Maya_Source",
            "Projects/YouTube",
            "Projects/Coding",
            "Projects/Business",
            "Projects/Other",
            "GitHub/Repositories",
            "GitHub/Backups",
            "GitHub/Releases",
            "Agents/Agent_Logs",
            "Agents/Agent_Reports",
            "Agents/Workflows",
            "Skills/Installed",
            "Skills/Pending_Review",
            "Skills/Disabled",
            "Termux/Setup",
            "Termux/Scripts",
            "Termux/Logs",
            "Downloads",
            "Documents",
            "Models",
            "Task_History",
            "Logs",
            "Recovery"
        )

        fun redactSecrets(raw: String): String = raw
            .replace(Regex("key=[A-Za-z0-9_%\\-.]+"), "key=[REDACTED]")
            .replace(Regex("Bearer\\s+[A-Za-z0-9_\\-.]+"), "Bearer [REDACTED]")
            .replace(Regex("(AIza|sk-|gsk_|hf_|ghp_|github_pat_)[A-Za-z0-9_\\-]{8,}"), "[REDACTED]")
            .replace(Regex("(?i)(api[_\\s-]?key|password|secret|token)\\s*[:=]\\s*\\S+"), "$1=[REDACTED]")

        fun safeFileName(raw: String): String = raw
            .replace(Regex("[^A-Za-z0-9._\\-]"), "_")
            .trim('_', '.')
            .take(80)
            .ifBlank { "maya_file" }
    }

    val workspaceRoot: File by lazy {
        val ext = runCatching { context.getExternalFilesDir(null) }.getOrNull()
        val base = ext ?: context.filesDir
        File(base, "Maya").apply { mkdirs() }
    }

    fun initializeWorkspace(): WorkspaceHealthSummary {
        var existsCount = 0
        REQUIRED_FOLDERS.forEach { rel ->
            val dir = File(workspaceRoot, rel)
            if (dir.exists() || dir.mkdirs()) {
                existsCount++
            }
        }
        return readHealthSummary(existsCount)
    }

    fun resolveFolder(relativeFolder: String): File {
        val normalized = relativeFolder.trim().trimStart('/').replace("..", "")
        val target = File(workspaceRoot, normalized).canonicalFile
        val rootCanonical = workspaceRoot.canonicalFile
        require(target.path == rootCanonical.path || target.path.startsWith(rootCanonical.path + File.separator)) {
            "Path outside Maya workspace rejected."
        }
        target.mkdirs()
        return target
    }

    fun writeSafeTextFile(relativeFolder: String, fileName: String, content: String, append: Boolean = false): Result<File> {
        val freeGb = readFreeStorageGb()
        if (freeGb > 0.0 && freeGb < MIN_FREE_GB_FOR_LARGE_WRITES && content.length > 64_000) {
            return Result.failure(IllegalStateException("Low storage (${fmtGb(freeGb)} GB free) — skipped large write safely."))
        }
        return runCatching {
            val dir = resolveFolder(relativeFolder)
            val file = File(dir, safeFileName(fileName)).canonicalFile
            require(file.path.startsWith(dir.canonicalPath + File.separator)) {
                "Invalid target filename."
            }
            val safeContent = redactSecrets(content)
            if (append && file.exists()) file.appendText(safeContent) else file.writeText(safeContent)
            file
        }
    }

    fun appendDailyAgentLog(line: String): Result<File> {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        return writeSafeTextFile("Agents/Agent_Logs", "agents_$day.log", "[$ts] $line\n", append = true)
    }

    fun saveDailyReport(dateIso: String, reportText: String): Result<File> =
        writeSafeTextFile("Brain/Daily_Reports", "report_${safeFileName(dateIso)}.txt", reportText, append = false)

    fun saveTaskReport(taskId: String, reportText: String): Result<File> =
        writeSafeTextFile("Task_History", "task_${safeFileName(taskId)}.txt", reportText, append = false)

    fun saveTermuxScript(scriptName: String, scriptBody: String): Result<File> =
        writeSafeTextFile("Termux/Setup", safeFileName(scriptName), scriptBody, append = false)

    fun saveTermuxLog(logName: String, logBody: String): Result<File> =
        writeSafeTextFile("Termux/Logs", safeFileName(logName), logBody, append = true)

    fun listRecentFiles(relativeFolder: String, limit: Int = 20): List<File> = runCatching {
        val dir = resolveFolder(relativeFolder)
        dir.listFiles().orEmpty()
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .take(limit)
    }.getOrDefault(emptyList())

    fun readHealthSummary(verifiedFolders: Int = REQUIRED_FOLDERS.count { File(workspaceRoot, it).exists() }): WorkspaceHealthSummary {
        val freeGb = readFreeStorageGb()
        val files = runCatching {
            workspaceRoot.walkTopDown().maxDepth(4).count { it.isFile }
        }.getOrDefault(0)
        return WorkspaceHealthSummary(
            rootPath = workspaceRoot.absolutePath,
            createdFolderCount = verifiedFolders,
            totalFolderCount = REQUIRED_FOLDERS.size,
            freeStorageGb = freeGb,
            lowStorageWarning = freeGb > 0.0 && freeGb < LOW_STORAGE_WARN_GB,
            fileCount = files,
            backupNote = "App-scoped Maya storage is cleared if Maya is uninstalled. Export JSON backups via SAF Folder to keep copies."
        )
    }

    private fun readFreeStorageGb(): Double = runCatching {
        val stat = StatFs(Environment.getDataDirectory().path)
        stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    }.getOrDefault(0.0)

    private fun fmtGb(gb: Double): String = String.format(Locale.US, "%.2f", gb)
}
