package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.example.db.MayaMemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BackupRestoreSummary(
    val fileName: String,
    val memoriesCount: Int,
    val skillsCount: Int,
    val logsCount: Int,
    val timestampMs: Long
)

/**
 * Android 15 SD-Card Safe Backup & Restore Manager (`SafBackupManager`):
 * - Uses Android Storage Access Framework (`OpenDocumentTree` + `DocumentsContract`) exclusively.
 * - Zero broad storage permissions (`READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE` never requested).
 * - Never writes or assumes hardcoded SD-card or `Android/data` paths.
 * - STRICTLY EXCLUDES plaintext API secrets (Gemini key, OpenRouter key, GitHub PAT, Vercel hook, PIN, Anti-Theft code).
 */
class SafBackupManager(
    private val context: Context,
    private val memoryRepo: MayaMemoryRepository,
    private val prefsRepo: SecurePreferencesRepository
) {
    companion object {
        const val LATEST_BACKUP_FILENAME = "maya_ai_backup_latest.json"
        private const val BACKUP_SCHEMA_VERSION = 1
        private const val MIME_JSON = "application/json"
    }

    fun persistTreePermission(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        prefsRepo.setBackupFolderUri(treeUri.toString())
    }

    fun persistReadPermission(docUri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                docUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        prefsRepo.setOfflineVrmUri(docUri.toString())
    }

    suspend fun exportBackupToTree(treeUriString: String): Result<BackupRestoreSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val treeUri = Uri.parse(treeUriString.trim())
                require(treeUriString.isNotBlank()) {
                    "Pick an SD card or backup folder first using Storage Access Framework."
                }

                val roomPayload = memoryRepo.exportAllMemoryAndSkillsJson()
                val nonSecretSettings = prefsRepo.exportNonSecretSettingsJson()
                val nowMs = System.currentTimeMillis()
                val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date(nowMs))

                val root = JSONObject()
                    .put("backupSchemaVersion", BACKUP_SCHEMA_VERSION)
                    .put("exportedAtMs", nowMs)
                    .put("exportedAtIso", iso)
                    .put("secretsExcluded", true)
                    .put("nonSecretSettings", nonSecretSettings)
                    .put("roomData", roomPayload)

                val bytes = root.toString(2).toByteArray(Charsets.UTF_8)
                val targetUri = findChildDocumentUri(treeUri, LATEST_BACKUP_FILENAME)
                    ?: createDocumentInTree(treeUri, LATEST_BACKUP_FILENAME)
                    ?: error("Could not create backup file in selected folder. Re-select the folder to refresh permission.")

                context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("Output stream unavailable for selected SAF folder.")

                // Also write a dated snapshot for safety (best effort)
                val dateStamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(nowMs))
                val archiveName = "maya_backup_$dateStamp.json"
                runCatching {
                    val archiveUri = findChildDocumentUri(treeUri, archiveName)
                        ?: createDocumentInTree(treeUri, archiveName)
                    if (archiveUri != null) {
                        context.contentResolver.openOutputStream(archiveUri, "wt")?.use { out ->
                            out.write(bytes)
                            out.flush()
                        }
                    }
                }

                BackupRestoreSummary(
                    fileName = LATEST_BACKUP_FILENAME,
                    memoriesCount = roomPayload.optJSONArray("memories")?.length() ?: 0,
                    skillsCount = roomPayload.optJSONArray("skill_library")?.length() ?: 0,
                    logsCount = roomPayload.optJSONArray("skill_execution_logs")?.length() ?: 0,
                    timestampMs = nowMs
                )
            }
        }

    suspend fun restoreBackupFromTree(treeUriString: String): Result<BackupRestoreSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val treeUri = Uri.parse(treeUriString.trim())
                require(treeUriString.isNotBlank()) {
                    "Pick your backup folder first."
                }

                val targetUri = findChildDocumentUri(treeUri, LATEST_BACKUP_FILENAME)
                    ?: findMostRecentMayaBackup(treeUri)
                    ?: error("No $LATEST_BACKUP_FILENAME or maya_backup_*.json found in selected folder.")

                val rawText = context.contentResolver.openInputStream(targetUri)?.bufferedReader()?.use {
                    it.readText()
                } ?: error("Could not read backup file from selected folder.")

                val root = runCatching { JSONObject(rawText) }.getOrElse {
                    error("Backup JSON is corrupted or unreadable.")
                }

                val version = root.optInt("backupSchemaVersion", -1)
                require(version >= 1) {
                    "Unsupported backup format (missing backupSchemaVersion)."
                }

                val roomData = root.optJSONObject("roomData")
                    ?: error("Backup JSON is missing roomData section.")
                val (memoriesCount, skillsCount, logsCount) = memoryRepo.importMemoryAndSkillsJson(roomData)

                root.optJSONObject("nonSecretSettings")?.let { nonSecret ->
                    prefsRepo.importNonSecretSettingsJson(nonSecret)
                }

                BackupRestoreSummary(
                    fileName = LATEST_BACKUP_FILENAME,
                    memoriesCount = memoriesCount,
                    skillsCount = skillsCount,
                    logsCount = logsCount,
                    timestampMs = root.optLong("exportedAtMs", System.currentTimeMillis())
                )
            }
        }

    private fun createDocumentInTree(treeUri: Uri, displayName: String): Uri? {
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )
        return runCatching {
            DocumentsContract.createDocument(context.contentResolver, parentDocUri, MIME_JSON, displayName)
        }.getOrNull()
    }

    private fun findChildDocumentUri(treeUri: Uri, exactName: String): Uri? {
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        return runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (idCol >= 0 && nameCol >= 0 && cursor.getString(nameCol) == exactName) {
                        val docId = cursor.getString(idCol)
                        return@use DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun findMostRecentMayaBackup(treeUri: Uri): Uri? {
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        return runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                var bestDocId: String? = null
                var bestMod = -1L
                while (cursor.moveToNext()) {
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    if (name.startsWith("maya_backup_") && name.endsWith(".json")) {
                        val mod = if (modCol >= 0) cursor.getLong(modCol) else 0L
                        if (mod > bestMod && idCol >= 0) {
                            bestMod = mod
                            bestDocId = cursor.getString(idCol)
                        }
                    }
                }
                bestDocId?.let { DocumentsContract.buildDocumentUriUsingTree(treeUri, it) }
            }
        }.getOrNull()
    }
}
