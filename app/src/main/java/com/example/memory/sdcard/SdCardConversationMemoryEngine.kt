package com.example.memory.sdcard

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPOutputStream

/**
 * MAYA — SD CARD PERMANENT CONVERSATION MEMORY ENGINE.
 *
 * Strictly phone-local & zero-cloud:
 * - Permanent conversation archives live ONLY on the user's SAF-authorized external SD card folder
 *   under `MayaMemory/{Conversations,Database,SearchIndex,Summaries,ProjectHistory,Attachments,Backups,MemoryLogs}`.
 * - Local SQLite + FTS4 provides instant offline full-text, date, topic & project search while
 *   mirroring encrypted AES-256-GCM archives & DB snapshots to the SD card.
 * - If the SD card is removed or unavailable, Maya keeps running normally, encrypts pending writes
 *   into `sync_queue`, alerts the user, and automatically syncs + SHA-256-verifies when reinserted.
 * - Never uploads conversation data externally and never silently deletes historical records.
 */
class SdCardConversationMemoryEngine private constructor(
    context: Context
) {
    companion object {
        const val SECRET_SLOT_TREE_URI = "sd_memory_tree_uri"
        const val ROOT_FOLDER_NAME = "MayaMemory"
        const val DB_SNAPSHOT_FILENAME = "maya_permanent_memory.db"
        const val DB_MANIFEST_FILENAME = "maya_permanent_memory.sha256.json"
        const val SEARCH_INDEX_FILENAME = "search_index_latest.json.enc"
        const val LOW_SPACE_WARN_BYTES = 500L * 1024L * 1024L // 500 MB

        val REQUIRED_SUBFOLDERS = listOf(
            "Conversations",
            "Database",
            "SearchIndex",
            "Summaries",
            "ProjectHistory",
            "Attachments",
            "Backups",
            "MemoryLogs"
        )

        private const val MIME_DIR = DocumentsContract.Document.MIME_TYPE_DIR
        private const val MIME_BIN = "application/octet-stream"
        private const val MIME_TEXT = "text/plain"
        private const val SESSION_GAP_MS = 4 * 60 * 60 * 1000L // 4 hours per conversation thread

        @Volatile
        private var INSTANCE: SdCardConversationMemoryEngine? = null

        fun getInstance(context: Context): SdCardConversationMemoryEngine =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: SdCardConversationMemoryEngine(context.applicationContext).also {
                    INSTANCE = it
                }
            }
    }

    private val appCtx = context.applicationContext
    private val prefsRepo = SecurePreferencesRepository(appCtx)
    val database = SdCardMemoryDatabase(appCtx)

    private val _sdStatus = MutableStateFlow(SdCardStatus())
    val sdStatus: StateFlow<SdCardStatus> = _sdStatus.asStateFlow()

    private val _stats = MutableStateFlow(SdMemoryStats())
    val stats: StateFlow<SdMemoryStats> = _stats.asStateFlow()

    private val _conversations = MutableStateFlow<List<ConversationRecord>>(emptyList())
    val conversations: StateFlow<List<ConversationRecord>> = _conversations.asStateFlow()

    private val _lastSearchResult = MutableStateFlow<MemorySearchResult?>(null)
    val lastSearchResult: StateFlow<MemorySearchResult?> = _lastSearchResult.asStateFlow()

    private val _backups = MutableStateFlow<List<SdBackupMetadata>>(emptyList())
    val backups: StateFlow<List<SdBackupMetadata>> = _backups.asStateFlow()

    private val _alertBanner = MutableStateFlow<String?>(null)
    val alertBanner: StateFlow<String?> = _alertBanner.asStateFlow()

    @Volatile
    private var activeConversationId: String = ""
    @Volatile
    private var activeConversationLastMs: Long = 0L

    /**
     * Authorizes & persists a user-picked SAF folder URI (typically on the external SD card),
     * creates the full `MayaMemory/` folder structure, and verifies real read/write access.
     */
    suspend fun authorizeAndSetupFolder(treeUri: Uri): Result<SdCardStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                appCtx.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            prefsRepo.saveEncryptedCustomSecret(SECRET_SLOT_TREE_URI, treeUri.toString())

            val status = verifyAndPrepareStructureInternal(treeUri)
            _sdStatus.value = status
            if (status.isWritable) {
                syncPendingQueueToSdCard()
                mirrorDatabaseAndIndexToSd(treeUri)
                refreshBackupsList(treeUri)
                _alertBanner.value = "SD Card Permanent Memory verified & active ✓"
            } else {
                _alertBanner.value = status.statusMessage
            }
            refreshSnapshotState()
            status
        }
    }

    suspend fun refreshStatusAndAutoSync(): SdCardStatus = withContext(Dispatchers.IO) {
        val savedUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
        val (physDetected, physLabel, physFree, physTotal) = detectPhysicalSdCard()

        if (savedUriStr.isBlank()) {
            val status = SdCardStatus(
                physicalSdDetected = physDetected,
                physicalSdLabel = physLabel,
                sdFreeBytes = physFree,
                sdTotalBytes = physTotal,
                lowSpaceWarning = physTotal > 0L && (physFree < LOW_SPACE_WARN_BYTES || (physFree.toDouble() / physTotal) < 0.10),
                statusMessage = if (physDetected) {
                    "SD card detected ($physLabel). Select a Maya Memory folder via SAF to enable permanent archive."
                } else {
                    "No removable SD card detected. Conversations stay queued securely in encrypted internal storage until SD card is selected."
                }
            )
            _sdStatus.value = status
            refreshSnapshotState()
            return@withContext status
        }

        val status = verifyAndPrepareStructureInternal(Uri.parse(savedUriStr))
        _sdStatus.value = status
        if (status.isWritable) {
            val synced = syncPendingQueueToSdCard()
            if (synced > 0) {
                _alertBanner.value = "SD card back online — synced & verified $synced queued message(s) ✓"
            }
            refreshBackupsList(Uri.parse(savedUriStr))
        }
        refreshSnapshotState()
        status
    }

    /**
     * Automatically saves a single USER or MAYA message (exact original text, offline-safe).
     * Never throws to disrupt Maya's conversation loop; queues encrypted internally if SD card is missing.
     */
    suspend fun saveMessageAuto(
        role: MessageRole,
        exactText: String,
        projectRef: String = "",
        taskRef: String = "",
        toolSummary: String = "",
        attachmentRefs: String = "",
        explicitConversationId: String? = null,
        explicitTimestampMs: Long? = null
    ): SaveMessageOutcome = withContext(Dispatchers.IO) {
        val nowMs = explicitTimestampMs ?: System.currentTimeMillis()
        if (exactText.isBlank()) {
            return@withContext SaveMessageOutcome(false, false, false, false, null, "Empty message skipped.")
        }

        val convId = explicitConversationId?.takeIf { it.isNotBlank() } ?: resolveActiveConversationId(nowMs)
        val detectedProject = projectRef.ifBlank { MemoryQueryParser.parse(exactText).projectHint.orEmpty() }
        val autoTitle = exactText.trim().replace(Regex("\\s+"), " ").take(48).ifBlank { "Conversation" }

        val (record, isDuplicate) = database.insertOriginalMessage(
            conversationId = convId,
            conversationTitle = autoTitle,
            role = role,
            exactText = exactText,
            timestampMs = nowMs,
            projectRef = detectedProject,
            taskRef = taskRef,
            toolSummary = toolSummary,
            attachmentRefs = attachmentRefs,
            syncStatus = MessageSyncStatus.QUEUED_INTERNAL
        )
        if (isDuplicate) {
            return@withContext SaveMessageOutcome(false, true, false, false, null, "Duplicate message ignored.")
        }
        if (record == null) {
            return@withContext SaveMessageOutcome(false, false, false, false, null, "Failed to record message.")
        }

        // Build canonical JSON payload for encrypted SD card archive
        val jsonPayload = recordToJson(record).toString()
        val payloadHash = ConversationArchiveCrypto.sha256Hex(jsonPayload)
        val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()

        var synced = false
        var note = "Saved offline to SQLite."

        if (treeUriStr.isNotBlank()) {
            val treeUri = Uri.parse(treeUriStr)
            val writeOk = runCatching {
                writeEncryptedRecordToSd(treeUri, record, jsonPayload, payloadHash)
            }.getOrDefault(false)

            if (writeOk) {
                database.markMessageSynced(record.messageId)
                database.setLastSyncTimestamp(nowIso())
                synced = true
                note = "Saved & verified on SD card ✓"
                // Best-effort mirror of SQLite snapshot + search index after each Maya reply
                if (role == MessageRole.MAYA) {
                    runCatching { mirrorDatabaseAndIndexToSd(treeUri) }
                }
            }
        }

        if (!synced) {
            val encB64 = runCatching { ConversationArchiveCrypto.encryptTextToBase64(jsonPayload) }
                .getOrElse { "" }
            if (encB64.isNotBlank()) {
                database.enqueueEncryptedPendingRecord(record.messageId, record.conversationId, encB64, payloadHash)
            }
            note = if (treeUriStr.isBlank()) {
                "Saved locally (encrypted queue) — pick an SD card folder to sync permanently."
            } else {
                "SD card unavailable — queued securely in encrypted internal storage. Will auto-sync when reinserted."
            }
            _alertBanner.value = note
        }

        refreshSnapshotState()
        SaveMessageOutcome(
            saved = true,
            duplicateSkipped = false,
            syncedToSdCard = synced,
            queuedInternally = !synced,
            messageRecord = record.copy(syncStatus = if (synced) MessageSyncStatus.SYNCED_SD.key else MessageSyncStatus.QUEUED_INTERNAL.key),
            note = note
        )
    }

    /**
     * Drains all encrypted pending records from `sync_queue` onto the SD card and verifies SHA-256 readback.
     */
    suspend fun syncPendingQueueToSdCard(): Int = withContext(Dispatchers.IO) {
        val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
        if (treeUriStr.isBlank()) return@withContext 0
        val treeUri = Uri.parse(treeUriStr)
        if (!verifyReadWriteProbe(treeUri)) return@withContext 0

        val pending = database.listPendingQueue(limit = 100)
        var syncedCount = 0
        for (item in pending) {
            val ok = runCatching {
                val plainJson = ConversationArchiveCrypto.decryptTextFromBase64(item.encryptedPayloadB64)
                val obj = JSONObject(plainJson)
                val record = jsonToRecord(obj)
                val recomputed = ConversationArchiveCrypto.sha256Hex(plainJson)
                if (recomputed != item.payloadSha256) {
                    false
                } else {
                    writeEncryptedRecordToSd(treeUri, record, plainJson, recomputed)
                }
            }.getOrDefault(false)

            if (ok) {
                database.removeQueueEntryAndMarkSynced(item.queueId, item.messageId)
                syncedCount++
            } else {
                database.bumpQueueRetry(item.queueId)
            }
        }
        if (syncedCount > 0) {
            database.setLastSyncTimestamp(nowIso())
            mirrorDatabaseAndIndexToSd(treeUri)
            appendSdLog(treeUri, "AUTO_SYNC verified $syncedCount queued record(s).")
        }
        refreshSnapshotState()
        syncedCount
    }

    /**
     * Offline search across full-text SQLite FTS4, date range, topic & project.
     * Always returns clearly separated VERIFIED ORIGINAL MESSAGES vs GENERATED SUMMARIES.
     */
    suspend fun searchOffline(
        query: String,
        projectFilter: String? = null,
        startDateIso: String? = null,
        endDateIso: String? = null,
        limit: Int = 20
    ): MemorySearchResult = withContext(Dispatchers.IO) {
        val result = database.searchMessages(query, projectFilter, startDateIso, endDateIso, limit)
        _lastSearchResult.value = result
        result
    }

    /**
     * Automatic grounded retrieval used before Maya generates replies.
     * Returns empty string when no matching historical records exist (never fabricates memories!).
     */
    suspend fun retrievePromptContextIfRelevant(userPrompt: String): String = withContext(Dispatchers.IO) {
        val parsed = MemoryQueryParser.parse(userPrompt)
        if (!parsed.isMemoryRecallIntent) return@withContext ""
        val result = database.searchMessages(query = userPrompt, limit = 10)
        _lastSearchResult.value = result
        if (result.verifiedOriginalMessages.isEmpty() && result.generatedSummaries.isEmpty()) {
            "[SD CARD PERMANENT CONVERSATION MEMORY]: No verified historical messages matched '$userPrompt'. Say honestly that no matching past record was found."
        } else {
            result.formattedPromptBlock
        }
    }

    suspend fun getConversationHistory(conversationId: String): List<StoredMessageRecord> =
        withContext(Dispatchers.IO) { database.getConversationMessages(conversationId) }

    suspend fun saveGeneratedSummary(conversationId: String, summary: String) = withContext(Dispatchers.IO) {
        database.updateConversationSummary(conversationId, summary)
        val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
        if (treeUriStr.isNotBlank()) {
            runCatching {
                val treeUri = Uri.parse(treeUriStr)
                val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return@runCatching
                val sumDir = ensureSubdirDoc(treeUri, mayaRoot, "Summaries") ?: return@runCatching
                val obj = JSONObject()
                    .put("conversation_id", conversationId)
                    .put("source_flag", "GENERATED_SUMMARY")
                    .put("summary", summary)
                    .put("updated_at_ms", System.currentTimeMillis())
                val enc = ConversationArchiveCrypto.encryptBytes(obj.toString(2).toByteArray(Charsets.UTF_8))
                writeBytesToChild(treeUri, sumDir, "summary_${safeId(conversationId)}.json.enc", MIME_BIN, enc)
            }
        }
        refreshSnapshotState()
    }

    /**
     * Compresses conversations older than [olderThanDays] into GZIP+AES-256-GCM archives
     * inside `MayaMemory/Conversations/` while preserving exact original records inside SQLite.
     */
    suspend fun compressOlderArchives(olderThanDays: Int = 30): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
            require(treeUriStr.isNotBlank()) { "Select an SD card folder first." }
            val treeUri = Uri.parse(treeUriStr)
            val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: error("SD card root unreachable.")
            val convDir = ensureSubdirDoc(treeUri, mayaRoot, "Conversations") ?: error("Conversations folder unreachable.")

            val cutoffMs = System.currentTimeMillis() - (olderThanDays.toLong() * 86_400_000L)
            val targets = database.listOlderUncompressedConversations(cutoffMs, limit = 25)
            var count = 0
            targets.forEach { conv ->
                val msgs = database.getConversationMessages(conv.conversationId, limit = 2000)
                val arr = JSONArray()
                msgs.forEach { arr.put(recordToJson(it)) }
                val payload = JSONObject()
                    .put("conversation_id", conv.conversationId)
                    .put("title", conv.title)
                    .put("messages", arr)
                    .toString()
                val gzBytes = gzipBytes(payload.toByteArray(Charsets.UTF_8))
                val encBytes = ConversationArchiveCrypto.encryptBytes(gzBytes)
                writeBytesToChild(treeUri, convDir, "conv_${safeId(conv.conversationId)}.json.gz.enc", MIME_BIN, encBytes)
                database.markConversationCompressed(conv.conversationId)
                count++
            }
            if (count > 0) appendSdLog(treeUri, "COMPRESSED $count older conversation archive(s) (> ${olderThanDays}d).")
            refreshSnapshotState()
            count
        }
    }

    /**
     * Manual encrypted full backup written to `MayaMemory/Backups/` with SHA-256 verification.
     */
    suspend fun createManualBackup(): Result<SdBackupMetadata> = withContext(Dispatchers.IO) {
        runCatching {
            val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
            require(treeUriStr.isNotBlank()) { "Select an SD card folder first." }
            val treeUri = Uri.parse(treeUriStr)
            val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: error("SD card unavailable.")
            val backupDir = ensureSubdirDoc(treeUri, mayaRoot, "Backups") ?: error("Backups folder unavailable.")

            val exportJson = database.exportAllToJson()
            val plainBytes = exportJson.toString().toByteArray(Charsets.UTF_8)
            val sha = ConversationArchiveCrypto.sha256Hex(plainBytes)
            val encBytes = ConversationArchiveCrypto.encryptBytes(plainBytes)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "maya_memory_backup_$stamp.json.enc"

            val written = writeBytesToChild(treeUri, backupDir, fileName, MIME_BIN, encBytes)
            check(written) { "Failed writing backup to SD card." }
            // Write companion SHA-256 metadata file
            val metaObj = JSONObject()
                .put("file_name", fileName)
                .put("created_at_ms", System.currentTimeMillis())
                .put("message_count", exportJson.optJSONArray("messages")?.length() ?: 0)
                .put("sha256", sha)
                .put("size_bytes", encBytes.size)
            writeBytesToChild(treeUri, backupDir, "$fileName.meta.json", "application/json", metaObj.toString(2).toByteArray(Charsets.UTF_8))
            appendSdLog(treeUri, "BACKUP created: $fileName (sha256:${sha.take(12)})")
            refreshBackupsList(treeUri)
            refreshSnapshotState()

            SdBackupMetadata(
                fileName = fileName,
                createdAtMs = metaObj.getLong("created_at_ms"),
                messageCount = metaObj.getInt("message_count"),
                sha256Checksum = sha,
                sizeBytes = encBytes.size.toLong()
            )
        }
    }

    /**
     * Restores and deduplicates/merges the latest encrypted backup from `MayaMemory/Backups/`.
     */
    suspend fun restoreLatestBackup(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
            require(treeUriStr.isNotBlank()) { "Select an SD card folder first." }
            val treeUri = Uri.parse(treeUriStr)
            val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: error("SD card unavailable.")
            val backupDir = ensureSubdirDoc(treeUri, mayaRoot, "Backups") ?: error("Backups folder unavailable.")

            val children = listChildren(treeUri, backupDir)
                .filter { it.name.startsWith("maya_memory_backup_") && it.name.endsWith(".json.enc") }
                .sortedByDescending { it.name }
            val latest = children.firstOrNull() ?: error("No encrypted backups found on SD card.")

            val encBytes = appCtx.contentResolver.openInputStream(latest.uri)?.use { it.readBytes() }
                ?: error("Could not read backup file.")
            val plainBytes = ConversationArchiveCrypto.decryptBytes(encBytes)
            val root = JSONObject(String(plainBytes, Charsets.UTF_8))

            val (convs, msgs) = database.importAndMergeFromJson(root)
            appendSdLog(treeUri, "RESTORE merged ${latest.name}: $convs convs, $msgs new msgs.")
            refreshSnapshotState()
            "Restored ${latest.name}: merged $convs conversation(s), $msgs new original message(s)."
        }
    }

    /**
     * Copies and AES-256-GCM encrypts a binary attachment, computes SHA-256 of the plaintext,
     * persists metadata in SQLite `attachments`, and mirrors the encrypted blob into
     * `MayaMemory/Attachments/` when the SD card is authorized and writable.
     */
    suspend fun saveEncryptedAttachment(
        conversationId: String,
        messageId: String,
        rawBytes: ByteArray,
        originalName: String,
        mimeType: String = "application/octet-stream"
    ): Result<StoredAttachmentRecord> = withContext(Dispatchers.IO) {
        if (rawBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Attachment data is empty."))
        }
        runCatching {
            val attachmentId = "att_${java.util.UUID.randomUUID().toString().take(12)}"
            val safeName = File(originalName).name.replace(Regex("[^A-Za-z0-9._\\-]"), "_").ifBlank { "attachment.bin" }
            val plainHash = ConversationArchiveCrypto.sha256Hex(rawBytes)
            val encBytes = ConversationArchiveCrypto.encryptBytes(rawBytes)
            val encFileName = "${attachmentId}_${safeName}.att.enc"

            val localDir = File(appCtx.filesDir, "MayaMemoryLocal/Attachments").apply { mkdirs() }
            val localFile = File(localDir, encFileName)
            localFile.writeBytes(encBytes)

            var syncStatus = "LOCAL_ENCRYPTED"
            val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
            if (treeUriStr.isNotBlank()) {
                runCatching {
                    val treeUri = Uri.parse(treeUriStr)
                    val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME)
                    val attDir = mayaRoot?.let { ensureSubdirDoc(treeUri, it, "Attachments") }
                    if (attDir != null && writeBytesToChild(treeUri, attDir, encFileName, MIME_BIN, encBytes)) {
                        syncStatus = "SYNCED_SD"
                        appendSdLog(treeUri, "ATTACHMENT saved=$encFileName sha256=${plainHash.take(10)}")
                    }
                }
            }

            val record = StoredAttachmentRecord(
                attachmentId = attachmentId,
                messageId = messageId,
                conversationId = conversationId,
                originalName = safeName,
                mimeType = mimeType.ifBlank { "application/octet-stream" },
                sizeBytes = rawBytes.size.toLong(),
                sha256 = plainHash,
                encryptedRelPath = encFileName,
                syncStatus = syncStatus
            )
            database.insertAttachmentRecord(record)
            record
        }
    }

    /**
     * Decrypts an encrypted attachment from SD card (preferred) or local staging fallback,
     * and verifies SHA-256 against the recorded plaintext hash before writing `destFile`.
     */
    suspend fun restoreEncryptedAttachment(
        attachmentId: String,
        destFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        val record = database.getAttachmentRecord(attachmentId)
            ?: return@withContext Result.failure(IllegalArgumentException("Attachment '$attachmentId' not found."))
        runCatching {
            val encName = File(record.encryptedRelPath).name
            var encBytes: ByteArray? = null

            val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
            if (treeUriStr.isNotBlank()) {
                encBytes = runCatching {
                    val treeUri = Uri.parse(treeUriStr)
                    val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return@runCatching null
                    val attDir = ensureSubdirDoc(treeUri, mayaRoot, "Attachments") ?: return@runCatching null
                    val doc = findChild(treeUri, attDir, encName) ?: return@runCatching null
                    appCtx.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            if (encBytes == null) {
                val localFile = File(File(appCtx.filesDir, "MayaMemoryLocal/Attachments"), encName)
                if (localFile.exists()) encBytes = localFile.readBytes()
            }
            val encrypted = encBytes ?: error("Encrypted attachment blob missing for '${record.originalName}'.")
            val plainBytes = ConversationArchiveCrypto.decryptBytes(encrypted)
            val actualHash = ConversationArchiveCrypto.sha256Hex(plainBytes)
            if (actualHash != record.sha256) {
                throw SecurityException("Attachment integrity verification failed (SHA-256 mismatch)!")
            }
            destFile.parentFile?.mkdirs()
            destFile.writeBytes(plainBytes)
            destFile
        }
    }

    suspend fun deleteConversationByUser(conversationId: String) = withContext(Dispatchers.IO) {
        val (messageIds, attachmentRelPaths) = database.deleteConversationExplicit(conversationId)
        val safeConv = safeId(conversationId)
        val msgPrefixes = messageIds.map { it.take(8) }.toSet()
        val msgShortPrefixes = messageIds.map { it.take(6) }.toSet()

        // Delete local encrypted attachment copies
        val localAttDir = File(appCtx.filesDir, "MayaMemoryLocal/Attachments")
        attachmentRelPaths.forEach { rel ->
            runCatching { File(localAttDir, File(rel).name).delete() }
        }

        // Delete mirrored encrypted conversation & attachment files from SD card (prevents orphans)
        val treeUriStr = prefsRepo.getEncryptedCustomSecret(SECRET_SLOT_TREE_URI).trim()
        if (treeUriStr.isNotBlank()) {
            runCatching {
                val treeUri = Uri.parse(treeUriStr)
                val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return@runCatching
                val convDir = ensureSubdirDoc(treeUri, mayaRoot, "Conversations")
                if (convDir != null) {
                    listChildren(treeUri, convDir).forEach { doc ->
                        val matchesConv = doc.name.contains("_${safeConv}_")
                        val matchesMsg = msgPrefixes.any { doc.name.contains("_$it.msg.enc") }
                        if (matchesConv || matchesMsg) {
                            runCatching { DocumentsContract.deleteDocument(appCtx.contentResolver, doc.uri) }
                        }
                    }
                }
                val projDir = ensureSubdirDoc(treeUri, mayaRoot, "ProjectHistory")
                if (projDir != null && msgShortPrefixes.isNotEmpty()) {
                    listChildren(treeUri, projDir).forEach { doc ->
                        if (msgShortPrefixes.any { doc.name.endsWith("_$it.msg.enc") }) {
                            runCatching { DocumentsContract.deleteDocument(appCtx.contentResolver, doc.uri) }
                        }
                    }
                }
                val attDir = ensureSubdirDoc(treeUri, mayaRoot, "Attachments")
                if (attDir != null && attachmentRelPaths.isNotEmpty()) {
                    val attNames = attachmentRelPaths.map { File(it).name }.toSet()
                    listChildren(treeUri, attDir).forEach { doc ->
                        if (doc.name in attNames) {
                            runCatching { DocumentsContract.deleteDocument(appCtx.contentResolver, doc.uri) }
                        }
                    }
                }
                appendSdLog(treeUri, "DELETE_CONV cleaned conv=$safeConv (${messageIds.size} msgs, ${attachmentRelPaths.size} attachments)")
            }
        }
        refreshSnapshotState()
    }

    suspend fun verifyIntegrityNow(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val res = database.runIntegrityCheck()
        refreshSnapshotState()
        res
    }

    suspend fun exportUnencryptedReportJson(): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val outDir = File(appCtx.getExternalFilesDir(null) ?: appCtx.filesDir, "Maya/Exports").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            val outFile = File(outDir, "maya_conversation_export_$stamp.json")
            outFile.writeText(database.exportAllToJson().toString(2))
            outFile
        }
    }

    // ==================== INTERNAL HELPERS ====================

    private fun resolveActiveConversationId(nowMs: Long): String {
        if (activeConversationId.isBlank() || (nowMs - activeConversationLastMs) > SESSION_GAP_MS) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(nowMs))
            activeConversationId = "conv_$stamp"
        }
        activeConversationLastMs = nowMs
        return activeConversationId
    }

    private fun verifyAndPrepareStructureInternal(treeUri: Uri): SdCardStatus {
        val (physDetected, physLabel, physFree, physTotal) = detectPhysicalSdCard()
        val hasPerm = appCtx.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission && it.isWritePermission
        }
        if (!hasPerm) {
            return SdCardStatus(
                physicalSdDetected = physDetected,
                physicalSdLabel = physLabel,
                authorizedTreeUri = treeUri.toString(),
                folderStructureVerified = false,
                isWritable = false,
                sdFreeBytes = physFree,
                sdTotalBytes = physTotal,
                statusMessage = "Folder permission expired or SD card changed — please re-select MayaMemory folder."
            )
        }

        val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME)
        val createdCount = if (mayaRoot != null) {
            REQUIRED_SUBFOLDERS.count { ensureSubdirDoc(treeUri, mayaRoot, it) != null }
        } else 0
        val probeOk = verifyReadWriteProbe(treeUri)
        val lowSpace = physTotal > 0L && (physFree < LOW_SPACE_WARN_BYTES || (physFree.toDouble() / physTotal) < 0.10)

        return SdCardStatus(
            physicalSdDetected = physDetected,
            physicalSdLabel = physLabel,
            authorizedTreeUri = treeUri.toString(),
            folderStructureVerified = createdCount == REQUIRED_SUBFOLDERS.size,
            isWritable = probeOk && createdCount == REQUIRED_SUBFOLDERS.size,
            sdFreeBytes = physFree,
            sdTotalBytes = physTotal,
            lowSpaceWarning = lowSpace,
            statusMessage = when {
                probeOk && createdCount == REQUIRED_SUBFOLDERS.size && lowSpace ->
                    "SD card connected (⚠ LOW SPACE warning) • $createdCount/8 folders verified."
                probeOk && createdCount == REQUIRED_SUBFOLDERS.size ->
                    "SD card permanent memory verified ✓ ($createdCount/8 folders active)."
                else ->
                    "SD card unavailable or read-only — queueing conversations in encrypted internal storage."
            }
        )
    }

    private fun verifyReadWriteProbe(treeUri: Uri): Boolean = runCatching {
        val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return false
        val logsDir = ensureSubdirDoc(treeUri, mayaRoot, "MemoryLogs") ?: return false
        val probeName = ".maya_rw_probe"
        val probeBytes = "ok_${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
        val ok = writeBytesToChild(treeUri, logsDir, probeName, MIME_TEXT, probeBytes)
        if (!ok) return false
        val child = findChild(treeUri, logsDir, probeName) ?: return false
        val readBack = appCtx.contentResolver.openInputStream(child.uri)?.use { it.readBytes() }
        runCatching { DocumentsContract.deleteDocument(appCtx.contentResolver, child.uri) }
        readBack != null && readBack.contentEquals(probeBytes)
    }.getOrDefault(false)

    private fun writeEncryptedRecordToSd(
        treeUri: Uri,
        record: StoredMessageRecord,
        plainJson: String,
        payloadHash: String
    ): Boolean {
        val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return false
        val convDir = ensureSubdirDoc(treeUri, mayaRoot, "Conversations") ?: return false
        val encBytes = ConversationArchiveCrypto.encryptBytes(plainJson.toByteArray(Charsets.UTF_8))
        val msgFileName = "${record.dateIso}_${safeId(record.conversationId)}_${record.seqOrder}_${record.messageId.take(8)}.msg.enc"
        val ok = writeBytesToChild(treeUri, convDir, msgFileName, MIME_BIN, encBytes)
        if (!ok) return false

        // ProjectHistory mirror (best effort)
        if (record.projectRef.isNotBlank()) {
            runCatching {
                val projDir = ensureSubdirDoc(treeUri, mayaRoot, "ProjectHistory") ?: return@runCatching
                val projFile = "${safeId(record.projectRef)}_${record.dateIso}_${record.messageId.take(6)}.msg.enc"
                writeBytesToChild(treeUri, projDir, projFile, MIME_BIN, encBytes)
            }
        }
        appendSdLog(treeUri, "SAVED msg=${record.messageId.take(8)} conv=${record.conversationId} role=${record.role} sha256=${payloadHash.take(10)}")
        return true
    }

    private fun mirrorDatabaseAndIndexToSd(treeUri: Uri) {
        val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return
        val dbDir = ensureSubdirDoc(treeUri, mayaRoot, "Database") ?: return
        val dbFile = database.databaseFile()
        if (dbFile.isFile) {
            val dbBytes = dbFile.readBytes()
            val sha = ConversationArchiveCrypto.sha256Hex(dbBytes)
            writeBytesToChild(treeUri, dbDir, DB_SNAPSHOT_FILENAME, MIME_BIN, dbBytes)
            val manifest = JSONObject()
                .put("file", DB_SNAPSHOT_FILENAME)
                .put("size_bytes", dbBytes.size)
                .put("sha256", sha)
                .put("synced_at", nowIso())
            writeBytesToChild(treeUri, dbDir, DB_MANIFEST_FILENAME, "application/json", manifest.toString(2).toByteArray(Charsets.UTF_8))
        }

        // Write encrypted SearchIndex metadata snapshot
        val idxDir = ensureSubdirDoc(treeUri, mayaRoot, "SearchIndex") ?: return
        val convs = database.listConversations(limit = 500)
        val idxArr = JSONArray()
        convs.forEach { c ->
            idxArr.put(
                JSONObject()
                    .put("id", c.conversationId)
                    .put("title", c.title)
                    .put("project", c.projectRef)
                    .put("count", c.messageCount)
                    .put("updated_ms", c.updatedAtMs)
            )
        }
        val encIdx = ConversationArchiveCrypto.encryptBytes(idxArr.toString().toByteArray(Charsets.UTF_8))
        writeBytesToChild(treeUri, idxDir, SEARCH_INDEX_FILENAME, MIME_BIN, encIdx)
    }

    private fun appendSdLog(treeUri: Uri, line: String) {
        runCatching {
            val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return
            val logsDir = ensureSubdirDoc(treeUri, mayaRoot, "MemoryLogs") ?: return
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val fileName = "memory_$day.log"
            val existingDoc = findChild(treeUri, logsDir, fileName)
            val prevText = if (existingDoc != null) {
                appCtx.contentResolver.openInputStream(existingDoc.uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            } else ""
            val updated = (prevText + "[${nowTime()}] $line\n").takeLast(64_000)
            writeBytesToChild(treeUri, logsDir, fileName, MIME_TEXT, updated.toByteArray(Charsets.UTF_8))
        }
    }

    private fun refreshBackupsList(treeUri: Uri) {
        val mayaRoot = ensureSubdir(treeUri, ROOT_FOLDER_NAME) ?: return
        val backupDir = ensureSubdirDoc(treeUri, mayaRoot, "Backups") ?: return
        _backups.value = listChildren(treeUri, backupDir)
            .filter { it.name.endsWith(".meta.json") }
            .sortedByDescending { it.name }
            .take(15)
            .mapNotNull { doc ->
                runCatching {
                    val txt = appCtx.contentResolver.openInputStream(doc.uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val j = JSONObject(txt)
                    SdBackupMetadata(
                        fileName = j.optString("file_name"),
                        createdAtMs = j.optLong("created_at_ms"),
                        messageCount = j.optInt("message_count"),
                        sha256Checksum = j.optString("sha256"),
                        sizeBytes = j.optLong("size_bytes")
                    )
                }.getOrNull()
            }
    }

    private fun refreshSnapshotState() {
        _stats.value = database.getStats()
        _conversations.value = database.listConversations(limit = 50)
    }

    private data class PhysicalSdInfo(
        val detected: Boolean,
        val label: String,
        val freeBytes: Long,
        val totalBytes: Long
    )

    private fun detectPhysicalSdCard(): PhysicalSdInfo {
        val removableDir = appCtx.getExternalFilesDirs(null)
            .filterNotNull()
            .firstOrNull { dir ->
                runCatching { Environment.isExternalStorageRemovable(dir) && Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED }
                    .getOrDefault(false)
            }
        if (removableDir != null) {
            val stat = runCatching { StatFs(removableDir.path) }.getOrNull()
            val sm = appCtx.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            val label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                sm?.storageVolumes?.firstOrNull { it.isRemovable }?.getDescription(appCtx) ?: "External SD Card"
            } else "External SD Card"
            return PhysicalSdInfo(true, label, stat?.availableBytes ?: 0L, stat?.totalBytes ?: 0L)
        }
        // Fallback to primary internal volume free space so UI shows honest telemetry
        val internalStat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        return PhysicalSdInfo(false, "Internal Only (No SD)", internalStat?.availableBytes ?: 0L, internalStat?.totalBytes ?: 0L)
    }

    // ==================== DOCUMENTSCONTRACT HELPERS ====================

    private data class DocEntry(val docId: String, val name: String, val uri: Uri, val mime: String)

    private fun ensureSubdir(treeUri: Uri, name: String): DocEntry? {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val rootEntry = DocEntry(rootDocId, "", rootUri, MIME_DIR)
        return ensureSubdirDoc(treeUri, rootEntry, name)
    }

    private fun ensureSubdirDoc(treeUri: Uri, parent: DocEntry, name: String): DocEntry? {
        findChild(treeUri, parent, name)?.takeIf { it.mime == MIME_DIR }?.let { return it }
        return runCatching {
            val createdUri = DocumentsContract.createDocument(appCtx.contentResolver, parent.uri, MIME_DIR, name)
                ?: return null
            DocEntry(DocumentsContract.getDocumentId(createdUri), name, createdUri, MIME_DIR)
        }.getOrNull()
    }

    private fun findChild(treeUri: Uri, parent: DocEntry, name: String): DocEntry? =
        listChildren(treeUri, parent).firstOrNull { it.name == name }

    private fun listChildren(treeUri: Uri, parent: DocEntry): List<DocEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent.docId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        return runCatching {
            appCtx.contentResolver.query(childrenUri, proj, null, null, null)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        val name = c.getString(1) ?: ""
                        val mime = c.getString(2) ?: ""
                        add(DocEntry(id, name, DocumentsContract.buildDocumentUriUsingTree(treeUri, id), mime))
                    }
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun writeBytesToChild(
        treeUri: Uri,
        parent: DocEntry,
        fileName: String,
        mime: String,
        bytes: ByteArray
    ): Boolean = runCatching {
        val targetUri = findChild(treeUri, parent, fileName)?.uri
            ?: DocumentsContract.createDocument(appCtx.contentResolver, parent.uri, mime, fileName)
            ?: return false
        appCtx.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
            out.write(bytes)
            out.flush()
        } ?: return false
        true
    }.getOrDefault(false)

    private fun recordToJson(r: StoredMessageRecord): JSONObject = JSONObject()
        .put("message_id", r.messageId)
        .put("conversation_id", r.conversationId)
        .put("seq_order", r.seqOrder)
        .put("role", r.role)
        .put("exact_text", r.exactText)
        .put("content_sha256", r.contentSha256)
        .put("timestamp_ms", r.timestampMs)
        .put("date_iso", r.dateIso)
        .put("project_ref", r.projectRef)
        .put("task_ref", r.taskRef)
        .put("tool_summary", r.toolSummary)
        .put("attachment_refs", r.attachmentRefs)
        .put("sync_status", r.syncStatus)
        .put("source_flag", r.sourceFlag)

    private fun jsonToRecord(j: JSONObject): StoredMessageRecord = StoredMessageRecord(
        messageId = j.getString("message_id"),
        conversationId = j.getString("conversation_id"),
        seqOrder = j.optInt("seq_order", 1),
        role = j.optString("role", "USER"),
        exactText = j.getString("exact_text"),
        contentSha256 = j.optString("content_sha256"),
        timestampMs = j.optLong("timestamp_ms"),
        dateIso = j.optString("date_iso"),
        projectRef = j.optString("project_ref"),
        taskRef = j.optString("task_ref"),
        toolSummary = j.optString("tool_summary"),
        attachmentRefs = j.optString("attachment_refs"),
        syncStatus = j.optString("sync_status", MessageSyncStatus.QUEUED_INTERNAL.key),
        sourceFlag = j.optString("source_flag", "ORIGINAL")
    )

    private fun gzipBytes(input: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(input) }
        return bos.toByteArray()
    }

    private fun safeId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._\\-]"), "_").take(48).ifBlank { "item" }

    private fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun nowTime(): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
}
