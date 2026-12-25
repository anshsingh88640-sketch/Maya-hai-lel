package com.example.dev

import com.example.data.MayaWorkspaceManager
import com.example.db.MayaMemoryRepository
import com.example.engines.AgentSkillsRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RecoveryCheckpoint(
    val id: String,
    val createdAt: String,
    val label: String,
    val fileCount: Int,
    val manifestHash: String,
    val manifestPath: String
)

data class SelfDevAuditSnapshot(
    val installedSkillsCount: Int,
    val workspaceFilesCount: Int,
    val sandboxModulesCount: Int,
    val latestCheckpointLabel: String,
    val recentDevLogs: List<String>
)

/**
 * Part 11: Controlled Self-Development & Recovery Engine (`SelfDevelopmentEngine`).
 *
 * Security & honesty invariants:
 * - Android APKs are signed & read-only at runtime; Maya NEVER mutates her own signed APK binaries.
 * - Instead, Maya safely evolves inside an isolated workspace (`Projects/Maya_Source/sandbox/`)
 *   by generating modular Kotlin/Skill blueprints, running checklist verification, tracking SHA-256
 *   recovery checkpoint manifests in `Recovery/`, and allowing rollback to previous snapshots.
 */
class SelfDevelopmentEngine(
    private val workspaceManager: MayaWorkspaceManager,
    private val memoryRepo: MayaMemoryRepository
) {
    private val _checkpoints = MutableStateFlow<List<RecoveryCheckpoint>>(emptyList())
    val checkpoints: StateFlow<List<RecoveryCheckpoint>> = _checkpoints.asStateFlow()

    private val _audit = MutableStateFlow<SelfDevAuditSnapshot?>(null)
    val audit: StateFlow<SelfDevAuditSnapshot?> = _audit.asStateFlow()

    private val _lastActionMessage = MutableStateFlow("")
    val lastActionMessage: StateFlow<String> = _lastActionMessage.asStateFlow()

    private val sandboxDir: File by lazy {
        workspaceManager.resolveFolder("Projects/Maya_Source/sandbox").apply { mkdirs() }
    }
    private val recoveryDir: File by lazy {
        workspaceManager.resolveFolder("Recovery").apply { mkdirs() }
    }

    suspend fun refreshAudit(): SelfDevAuditSnapshot = withContext(Dispatchers.IO) {
        val loadedCheckpoints = loadCheckpointsFromDisk()
        _checkpoints.value = loadedCheckpoints

        val skillsCount = runCatching { memoryRepo.getEnabledSkillsSnapshot().size }
            .getOrDefault(AgentSkillsRegistry.builtInSkills.size)
        val wsFiles = runCatching {
            workspaceManager.workspaceRoot.walkTopDown().maxDepth(4).count { it.isFile }
        }.getOrDefault(0)
        val sandboxFiles = sandboxDir.listFiles().orEmpty().count { it.isDirectory || it.isFile }
        val logLines = workspaceManager.listRecentFiles("Logs", limit = 3)
            .filter { it.name.startsWith("selfdev_") }
            .flatMap { it.readLines().takeLast(6) }
            .takeLast(12)

        SelfDevAuditSnapshot(
            installedSkillsCount = skillsCount,
            workspaceFilesCount = wsFiles,
            sandboxModulesCount = sandboxFiles,
            latestCheckpointLabel = loadedCheckpoints.firstOrNull()?.label ?: "None yet",
            recentDevLogs = logLines
        ).also { _audit.value = it }
    }

    suspend fun createRecoveryCheckpoint(label: String): Result<RecoveryCheckpoint> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanLabel = label.trim().ifBlank { "Manual Checkpoint" }.take(60)
            val id = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val filesSnapshot = JSONArray()
            val backupDir = File(recoveryDir, "snap_$id").apply { mkdirs() }

            val candidateFiles = sandboxDir.walkTopDown().maxDepth(4)
                .filter { it.isFile && it.length() <= 256_000L }
                .take(80)
                .toList()

            candidateFiles.forEach { file ->
                val rel = file.relativeTo(sandboxDir).path
                val hash = LocalDevRuntimeEngine.sha256Hex(file)
                val dest = File(backupDir, rel)
                dest.parentFile?.mkdirs()
                file.copyTo(dest, overwrite = true)
                filesSnapshot.put(
                    JSONObject()
                        .put("rel", rel)
                        .put("sha256", hash)
                        .put("size", file.length())
                )
            }

            val manifestJson = JSONObject()
                .put("id", id)
                .put("label", cleanLabel)
                .put("createdAt", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
                .put("fileCount", candidateFiles.size)
                .put("files", filesSnapshot)

            val manifestFile = File(recoveryDir, "checkpoint_$id.json")
            manifestFile.writeText(manifestJson.toString(2))
            val manifestHash = LocalDevRuntimeEngine.sha256Hex(manifestFile).take(12)

            val cp = RecoveryCheckpoint(
                id = id,
                createdAt = manifestJson.getString("createdAt"),
                label = cleanLabel,
                fileCount = candidateFiles.size,
                manifestHash = manifestHash,
                manifestPath = manifestFile.absolutePath
            )
            appendSelfDevLog("CHECKPOINT created: $cleanLabel ($id, ${candidateFiles.size} sandbox files, sha256:$manifestHash)")
            _lastActionMessage.value = "Checkpoint '$cleanLabel' saved (${candidateFiles.size} sandbox files, sha:$manifestHash)."
            refreshAudit()
            cp
        }
    }

    suspend fun generateSandboxModule(moduleName: String, kind: String = "kotlin"): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safe = MayaWorkspaceManager.safeFileName(moduleName)
                require(safe.isNotBlank()) { "Module name required." }
                val targetDir = File(sandboxDir, safe).apply { mkdirs() }
                val createdFile = when (kind.lowercase(Locale.ROOT)) {
                    "skill" -> File(targetDir, "SKILL.md").apply {
                        writeText(
                            """
                            ---
                            name: $safe
                            version: 0.1.0
                            status: SANDBOX_DRAFT
                            ---
                            # $safe

                            Describe trigger keywords, safe tool calls, verification steps, and rollback notes here.
                            """.trimIndent() + "\n"
                        )
                    }
                    else -> File(targetDir, "${safe.replaceFirstChar { it.uppercaseChar() }}Feature.kt").apply {
                        writeText(
                            """
                            package com.example.sandbox.$safe

                            /**
                             * Sandbox draft generated by Maya SelfDevelopmentEngine.
                             * Review, unit-test, and commit via GitHub Actions before releasing.
                             */
                            class ${safe.replaceFirstChar { it.uppercaseChar() }}Feature {
                                fun verifyReady(): Boolean = true
                            }
                            """.trimIndent() + "\n"
                        )
                    }
                }
                appendSelfDevLog("SANDBOX scaffold generated: ${createdFile.relativeTo(sandboxDir).path}")
                _lastActionMessage.value = "Generated sandbox $kind scaffold: ${createdFile.name}"
                refreshAudit()
                createdFile
            }
        }

    suspend fun rollbackToCheckpoint(checkpointId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val snapDir = File(recoveryDir, "snap_$checkpointId")
            val manifestFile = File(recoveryDir, "checkpoint_$checkpointId.json")
            require(manifestFile.exists() && snapDir.exists()) { "Checkpoint '$checkpointId' not found on disk." }

            val manifest = JSONObject(manifestFile.readText())
            val files = manifest.optJSONArray("files") ?: JSONArray()
            var restoredCount = 0
            for (i in 0 until files.length()) {
                val item = files.getJSONObject(i)
                val rel = item.getString("rel")
                val src = File(snapDir, rel)
                val dst = File(sandboxDir, rel).canonicalFile
                if (src.isFile && dst.path.startsWith(sandboxDir.canonicalPath + File.separator)) {
                    dst.parentFile?.mkdirs()
                    src.copyTo(dst, overwrite = true)
                    restoredCount++
                }
            }
            val msg = "Rolled back sandbox to checkpoint '$checkpointId' ($restoredCount files restored)."
            appendSelfDevLog("ROLLBACK completed: $msg")
            _lastActionMessage.value = msg
            refreshAudit()
            msg
        }
    }

    private fun loadCheckpointsFromDisk(): List<RecoveryCheckpoint> = runCatching {
        recoveryDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith("checkpoint_") && it.name.endsWith(".json") }
            .sortedByDescending { it.lastModified() }
            .take(15)
            .mapNotNull { file ->
                runCatching {
                    val j = JSONObject(file.readText())
                    RecoveryCheckpoint(
                        id = j.getString("id"),
                        createdAt = j.optString("createdAt"),
                        label = j.optString("label", "Checkpoint"),
                        fileCount = j.optInt("fileCount", 0),
                        manifestHash = LocalDevRuntimeEngine.sha256Hex(file).take(12),
                        manifestPath = file.absolutePath
                    )
                }.getOrNull()
            }
    }.getOrDefault(emptyList())

    private fun appendSelfDevLog(line: String) {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        workspaceManager.writeSafeTextFile("Logs", "selfdev_$day.log", "[$ts] $line\n", append = true)
    }
}
