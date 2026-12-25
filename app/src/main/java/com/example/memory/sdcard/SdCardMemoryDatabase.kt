package com.example.memory.sdcard

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Real persistent SQLite + FTS4 database backing Maya's SD Card Permanent Conversation Memory.
 *
 * Architecture & integrity guarantees:
 * - Parameterized SQL queries everywhere (zero SQL injection).
 * - Preserves exact original messages in `messages` (`source_flag = 'ORIGINAL'`).
 * - Summaries live strictly in `conversations.summary` — NEVER overwrite original messages.
 * - Full-text offline search via SQLite `FTS4` (`messages_fts`) + date/project/conversation filters.
 * - Duplicate prevention via `content_sha256` within the active conversation/role/minute bucket.
 * - Offline encrypted `sync_queue` table preserves pending writes whenever SD card is absent.
 * - `PRAGMA integrity_check` verifies database health.
 */
class SdCardMemoryDatabase(
    context: Context,
    dbName: String = DB_FILENAME
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    companion object {
        const val DB_FILENAME = "maya_permanent_memory.db"
        private const val DB_VERSION = 2

        private const val T_CONVERSATIONS = "conversations"
        private const val T_MESSAGES = "messages"
        private const val T_MESSAGES_FTS = "messages_fts"
        private const val T_SYNC_QUEUE = "sync_queue"
        private const val T_META = "memory_meta"
        private const val T_ATTACHMENTS = "attachments"
    }

    private val appCtx = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $T_CONVERSATIONS (
                conversation_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                project_ref TEXT NOT NULL DEFAULT '',
                task_ref TEXT NOT NULL DEFAULT '',
                message_count INTEGER NOT NULL DEFAULT 0,
                summary TEXT NOT NULL DEFAULT '',
                is_compressed INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $T_MESSAGES (
                message_id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                seq_order INTEGER NOT NULL,
                role TEXT NOT NULL,
                exact_text TEXT NOT NULL,
                content_sha256 TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                date_iso TEXT NOT NULL,
                project_ref TEXT NOT NULL DEFAULT '',
                task_ref TEXT NOT NULL DEFAULT '',
                tool_summary TEXT NOT NULL DEFAULT '',
                attachment_refs TEXT NOT NULL DEFAULT '',
                sync_status TEXT NOT NULL DEFAULT 'QUEUED_INTERNAL',
                source_flag TEXT NOT NULL DEFAULT 'ORIGINAL',
                FOREIGN KEY(conversation_id) REFERENCES $T_CONVERSATIONS(conversation_id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_conv ON $T_MESSAGES(conversation_id, seq_order)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_date ON $T_MESSAGES(date_iso)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_project ON $T_MESSAGES(project_ref)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_hash ON $T_MESSAGES(content_sha256)")

        // Universal Android SQLite FTS4 index for offline full-text retrieval
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS $T_MESSAGES_FTS USING fts4(
                message_id,
                conversation_id,
                exact_text,
                project_ref,
                tool_summary
            )
            """.trimIndent()
        )

        // Encrypted offline sync queue (retains messages when SD card is removed)
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $T_SYNC_QUEUE (
                queue_id TEXT PRIMARY KEY,
                message_id TEXT NOT NULL,
                conversation_id TEXT NOT NULL,
                encrypted_payload_b64 TEXT NOT NULL,
                payload_sha256 TEXT NOT NULL,
                queued_at_ms INTEGER NOT NULL,
                retry_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $T_META (
                meta_key TEXT PRIMARY KEY,
                meta_value TEXT NOT NULL
            )
            """.trimIndent()
        )
        createAttachmentsTable(db)
    }

    private fun createAttachmentsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $T_ATTACHMENTS (
                attachment_id TEXT PRIMARY KEY,
                message_id TEXT NOT NULL,
                conversation_id TEXT NOT NULL,
                original_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                sha256 TEXT NOT NULL,
                encrypted_rel_path TEXT NOT NULL,
                sync_status TEXT NOT NULL DEFAULT 'LOCAL_ENCRYPTED',
                created_at_ms INTEGER NOT NULL,
                FOREIGN KEY(conversation_id) REFERENCES $T_CONVERSATIONS(conversation_id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_attachments_conv ON $T_ATTACHMENTS(conversation_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Non-destructive forward migration — never drop user conversation tables!
        onCreate(db)
        if (oldVersion < 2) {
            createAttachmentsTable(db)
        }
    }

    fun databaseFile(): File = appCtx.getDatabasePath(databaseName)

    @Synchronized
    fun ensureConversation(
        conversationId: String,
        title: String,
        projectRef: String = "",
        taskRef: String = "",
        nowMs: Long = System.currentTimeMillis()
    ) {
        val db = writableDatabase
        val cursor = db.rawQuery(
            "SELECT conversation_id FROM $T_CONVERSATIONS WHERE conversation_id = ?",
            arrayOf(conversationId)
        )
        val exists = cursor.use { it.moveToFirst() }
        if (!exists) {
            val cv = ContentValues().apply {
                put("conversation_id", conversationId)
                put("title", title.trim().ifBlank { "Conversation ${formatDateIso(nowMs)}" }.take(120))
                put("created_at_ms", nowMs)
                put("updated_at_ms", nowMs)
                put("project_ref", projectRef.trim().take(60))
                put("task_ref", taskRef.trim().take(80))
                put("message_count", 0)
                put("summary", "")
                put("is_compressed", 0)
            }
            db.insert(T_CONVERSATIONS, null, cv)
        }
    }

    /**
     * Inserts an exact original message with duplicate detection within the same conversation/role
     * (prevents duplicate rapid double-writes while keeping original text 100% untouched).
     */
    @Synchronized
    fun insertOriginalMessage(
        conversationId: String,
        conversationTitle: String,
        role: MessageRole,
        exactText: String,
        timestampMs: Long = System.currentTimeMillis(),
        projectRef: String = "",
        taskRef: String = "",
        toolSummary: String = "",
        attachmentRefs: String = "",
        syncStatus: MessageSyncStatus = MessageSyncStatus.QUEUED_INTERNAL,
        explicitMessageId: String? = null
    ): Pair<StoredMessageRecord?, Boolean> {
        val raw = exactText // Preserve exact original message text unmodified!
        if (raw.isBlank()) return null to false

        val db = writableDatabase
        ensureConversation(conversationId, conversationTitle, projectRef, taskRef, timestampMs)

        val contentHash = ConversationArchiveCrypto.sha256Hex("${role.key}|$raw")

        // Check duplicate within same conversation (last 5 minutes) to prevent double-logging streaming callbacks
        val dupCursor = db.rawQuery(
            """
            SELECT message_id FROM $T_MESSAGES
            WHERE conversation_id = ? AND role = ? AND content_sha256 = ? AND ABS(timestamp_ms - ?) < 300000
            LIMIT 1
            """.trimIndent(),
            arrayOf(conversationId, role.key, contentHash, timestampMs.toString())
        )
        val isDuplicate = dupCursor.use { it.moveToFirst() }
        if (isDuplicate) {
            incrementMetaInt(db, "duplicates_blocked")
            return null to true
        }

        val seqOrder = db.rawQuery(
            "SELECT COALESCE(MAX(seq_order), 0) + 1 FROM $T_MESSAGES WHERE conversation_id = ?",
            arrayOf(conversationId)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 1 }

        val dateIso = formatDateIso(timestampMs)
        val msgId = explicitMessageId ?: UUID.randomUUID().toString()
        val record = StoredMessageRecord(
            messageId = msgId,
            conversationId = conversationId,
            seqOrder = seqOrder,
            role = role.key,
            exactText = raw,
            contentSha256 = contentHash,
            timestampMs = timestampMs,
            dateIso = dateIso,
            projectRef = projectRef.trim().take(60),
            taskRef = taskRef.trim().take(80),
            toolSummary = toolSummary.trim().take(400),
            attachmentRefs = attachmentRefs.trim().take(500),
            syncStatus = syncStatus.key,
            sourceFlag = "ORIGINAL"
        )

        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("message_id", record.messageId)
                put("conversation_id", record.conversationId)
                put("seq_order", record.seqOrder)
                put("role", record.role)
                put("exact_text", record.exactText)
                put("content_sha256", record.contentSha256)
                put("timestamp_ms", record.timestampMs)
                put("date_iso", record.dateIso)
                put("project_ref", record.projectRef)
                put("task_ref", record.taskRef)
                put("tool_summary", record.toolSummary)
                put("attachment_refs", record.attachmentRefs)
                put("sync_status", record.syncStatus)
                put("source_flag", record.sourceFlag)
            }
            db.insertOrThrow(T_MESSAGES, null, cv)

            val ftsCv = ContentValues().apply {
                put("message_id", record.messageId)
                put("conversation_id", record.conversationId)
                put("exact_text", record.exactText)
                put("project_ref", record.projectRef)
                put("tool_summary", record.toolSummary)
            }
            db.insert(T_MESSAGES_FTS, null, ftsCv)

            db.execSQL(
                "UPDATE $T_CONVERSATIONS SET updated_at_ms = ?, message_count = message_count + 1" +
                    (if (record.projectRef.isNotBlank()) ", project_ref = ?" else "") +
                    " WHERE conversation_id = ?",
                if (record.projectRef.isNotBlank()) {
                    arrayOf<Any>(timestampMs, record.projectRef, conversationId)
                } else {
                    arrayOf<Any>(timestampMs, conversationId)
                }
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return record to false
    }

    @Synchronized
    fun markMessageSynced(messageId: String) {
        val cv = ContentValues().apply { put("sync_status", MessageSyncStatus.SYNCED_SD.key) }
        writableDatabase.update(T_MESSAGES, cv, "message_id = ?", arrayOf(messageId))
    }

    @Synchronized
    fun enqueueEncryptedPendingRecord(
        messageId: String,
        conversationId: String,
        encryptedPayloadB64: String,
        payloadSha256: String
    ) {
        val cv = ContentValues().apply {
            put("queue_id", UUID.randomUUID().toString())
            put("message_id", messageId)
            put("conversation_id", conversationId)
            put("encrypted_payload_b64", encryptedPayloadB64)
            put("payload_sha256", payloadSha256)
            put("queued_at_ms", System.currentTimeMillis())
            put("retry_count", 0)
        }
        writableDatabase.insert(T_SYNC_QUEUE, null, cv)
    }

    data class PendingQueueRow(
        val queueId: String,
        val messageId: String,
        val conversationId: String,
        val encryptedPayloadB64: String,
        val payloadSha256: String,
        val retryCount: Int
    )

    @Synchronized
    fun listPendingQueue(limit: Int = 50): List<PendingQueueRow> = readableDatabase.rawQuery(
        "SELECT queue_id, message_id, conversation_id, encrypted_payload_b64, payload_sha256, retry_count " +
            "FROM $T_SYNC_QUEUE ORDER BY queued_at_ms ASC LIMIT ?",
        arrayOf(limit.coerceIn(1, 200).toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    PendingQueueRow(
                        queueId = c.getString(0),
                        messageId = c.getString(1),
                        conversationId = c.getString(2),
                        encryptedPayloadB64 = c.getString(3),
                        payloadSha256 = c.getString(4),
                        retryCount = c.getInt(5)
                    )
                )
            }
        }
    }

    @Synchronized
    fun removeQueueEntryAndMarkSynced(queueId: String, messageId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(T_SYNC_QUEUE, "queue_id = ?", arrayOf(queueId))
            val cv = ContentValues().apply { put("sync_status", MessageSyncStatus.SYNCED_SD.key) }
            db.update(T_MESSAGES, cv, "message_id = ?", arrayOf(messageId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun bumpQueueRetry(queueId: String) {
        writableDatabase.execSQL(
            "UPDATE $T_SYNC_QUEUE SET retry_count = retry_count + 1 WHERE queue_id = ?",
            arrayOf(queueId)
        )
    }

    /**
     * Updates ONLY the separate `summary` column — never modifies or replaces original messages.
     */
    @Synchronized
    fun updateConversationSummary(conversationId: String, summary: String) {
        val cv = ContentValues().apply { put("summary", summary.trim().take(1200)) }
        writableDatabase.update(T_CONVERSATIONS, cv, "conversation_id = ?", arrayOf(conversationId))
    }

    @Synchronized
    fun markConversationCompressed(conversationId: String) {
        val cv = ContentValues().apply { put("is_compressed", 1) }
        writableDatabase.update(T_CONVERSATIONS, cv, "conversation_id = ?", arrayOf(conversationId))
    }

    fun listConversations(limit: Int = 60): List<ConversationRecord> = readableDatabase.rawQuery(
        "SELECT conversation_id, title, created_at_ms, updated_at_ms, project_ref, task_ref, message_count, summary, is_compressed " +
            "FROM $T_CONVERSATIONS ORDER BY updated_at_ms DESC LIMIT ?",
        arrayOf(limit.coerceIn(1, 200).toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(readConversationCursor(c))
            }
        }
    }

    fun listOlderUncompressedConversations(cutoffMs: Long, limit: Int = 25): List<ConversationRecord> =
        readableDatabase.rawQuery(
            "SELECT conversation_id, title, created_at_ms, updated_at_ms, project_ref, task_ref, message_count, summary, is_compressed " +
                "FROM $T_CONVERSATIONS WHERE updated_at_ms < ? AND is_compressed = 0 ORDER BY updated_at_ms ASC LIMIT ?",
            arrayOf(cutoffMs.toString(), limit.toString())
        ).use { c ->
            buildList { while (c.moveToNext()) add(readConversationCursor(c)) }
        }

    fun getConversationMessages(conversationId: String, limit: Int = 500): List<StoredMessageRecord> =
        readableDatabase.rawQuery(
            """
            SELECT message_id, conversation_id, seq_order, role, exact_text, content_sha256,
                   timestamp_ms, date_iso, project_ref, task_ref, tool_summary, attachment_refs,
                   sync_status, source_flag
            FROM $T_MESSAGES
            WHERE conversation_id = ?
            ORDER BY seq_order ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(conversationId, limit.coerceIn(1, 2000).toString())
        ).use { c ->
            buildList { while (c.moveToNext()) add(readMessageCursor(c)) }
        }

    /**
     * Full offline search combining FTS4, safe LIKE fallback, date range, and project filter.
     */
    fun searchMessages(
        query: String,
        projectFilter: String? = null,
        startDateIso: String? = null,
        endDateIso: String? = null,
        limit: Int = 20
    ): MemorySearchResult {
        val parsed = MemoryQueryParser.parse(query)
        val effectiveProject = projectFilter?.trim()?.takeIf { it.isNotBlank() } ?: parsed.projectHint
        val effectiveStart = startDateIso?.trim()?.takeIf { it.isNotBlank() } ?: parsed.startDateIso
        val effectiveEnd = endDateIso?.trim()?.takeIf { it.isNotBlank() } ?: parsed.endDateIso

        val db = readableDatabase
        val hits = mutableListOf<MemorySearchHit>()
        val seenIds = mutableSetOf<String>()

        fun appendQuery(sql: String, args: Array<String>) {
            runCatching {
                db.rawQuery(sql, args).use { c ->
                    while (c.moveToNext() && hits.size < limit) {
                        val msg = readMessageCursor(c)
                        if (seenIds.add(msg.messageId)) {
                            hits.add(MemorySearchHit(msg, c.getString(14)))
                        }
                    }
                }
            }
        }

        val baseSelect = """
            SELECT m.message_id, m.conversation_id, m.seq_order, m.role, m.exact_text, m.content_sha256,
                   m.timestamp_ms, m.date_iso, m.project_ref, m.task_ref, m.tool_summary, m.attachment_refs,
                   m.sync_status, m.source_flag, c.title
            FROM $T_MESSAGES m
            JOIN $T_CONVERSATIONS c ON c.conversation_id = m.conversation_id
        """.trimIndent()

        // 1. Try FTS4 when search terms exist
        var mode = "RECENT"
        if (parsed.searchTerms.isNotEmpty()) {
            val ftsMatch = parsed.searchTerms.joinToString(" OR ") { term -> "$term*" }
            val whereParts = mutableListOf("f.message_id = m.message_id", "$T_MESSAGES_FTS MATCH ?")
            val args = mutableListOf(ftsMatch)
            if (!effectiveProject.isNullOrBlank()) {
                whereParts += "LOWER(m.project_ref) LIKE ?"
                args += "%${effectiveProject.lowercase(Locale.ROOT)}%"
            }
            if (!effectiveStart.isNullOrBlank()) {
                whereParts += "m.date_iso >= ?"
                args += effectiveStart
            }
            if (!effectiveEnd.isNullOrBlank()) {
                whereParts += "m.date_iso <= ?"
                args += effectiveEnd
            }
            appendQuery(
                """
                SELECT m.message_id, m.conversation_id, m.seq_order, m.role, m.exact_text, m.content_sha256,
                       m.timestamp_ms, m.date_iso, m.project_ref, m.task_ref, m.tool_summary, m.attachment_refs,
                       m.sync_status, m.source_flag, c.title
                FROM $T_MESSAGES_FTS f
                JOIN $T_MESSAGES m ON f.message_id = m.message_id
                JOIN $T_CONVERSATIONS c ON c.conversation_id = m.conversation_id
                WHERE ${whereParts.joinToString(" AND ")}
                ORDER BY m.timestamp_ms DESC
                LIMIT ?
                """.trimIndent(),
                (args + limit.toString()).toTypedArray()
            )
            mode = "FTS4"
        }

        // 2. Fallback / supplement with parameterized LIKE + date/project filters
        if (hits.size < limit) {
            val whereParts = mutableListOf("1=1")
            val args = mutableListOf<String>()
            if (query.isNotBlank() && parsed.searchTerms.isNotEmpty()) {
                val orClauses = parsed.searchTerms.map { "(LOWER(m.exact_text) LIKE ? OR LOWER(c.title) LIKE ? OR LOWER(m.tool_summary) LIKE ?)" }
                whereParts += "(${orClauses.joinToString(" OR ")})"
                parsed.searchTerms.forEach { t ->
                    val pat = "%$t%"
                    args += pat; args += pat; args += pat
                }
            } else if (query.isNotBlank() && parsed.searchTerms.isEmpty() && effectiveStart == null && effectiveProject == null) {
                whereParts += "LOWER(m.exact_text) LIKE ?"
                args += "%${query.trim().lowercase(Locale.ROOT)}%"
            }
            if (!effectiveProject.isNullOrBlank()) {
                whereParts += "LOWER(m.project_ref) LIKE ?"
                args += "%${effectiveProject.lowercase(Locale.ROOT)}%"
            }
            if (!effectiveStart.isNullOrBlank()) {
                whereParts += "m.date_iso >= ?"
                args += effectiveStart
            }
            if (!effectiveEnd.isNullOrBlank()) {
                whereParts += "m.date_iso <= ?"
                args += effectiveEnd
            }
            appendQuery(
                "$baseSelect WHERE ${whereParts.joinToString(" AND ")} ORDER BY m.timestamp_ms DESC LIMIT ?",
                (args + limit.toString()).toTypedArray()
            )
            if (hits.isNotEmpty() && mode == "RECENT") mode = "DATE_PROJECT_FILTER"
        }

        // 3. If project was only auto-inferred from query terms (not explicitly passed) and returned 0 hits,
        // retry across all projects so matching messages filed under another project are never hidden.
        val inferredOnly = projectFilter.isNullOrBlank() && !parsed.projectHint.isNullOrBlank()
        if (hits.isEmpty() && inferredOnly && parsed.searchTerms.isNotEmpty()) {
            val ftsMatch = parsed.searchTerms.joinToString(" OR ") { term -> "$term*" }
            val ftsWhere = mutableListOf("f.message_id = m.message_id", "$T_MESSAGES_FTS MATCH ?")
            val ftsArgs = mutableListOf(ftsMatch)
            if (!effectiveStart.isNullOrBlank()) { ftsWhere += "m.date_iso >= ?"; ftsArgs += effectiveStart }
            if (!effectiveEnd.isNullOrBlank()) { ftsWhere += "m.date_iso <= ?"; ftsArgs += effectiveEnd }
            appendQuery(
                """
                SELECT m.message_id, m.conversation_id, m.seq_order, m.role, m.exact_text, m.content_sha256,
                       m.timestamp_ms, m.date_iso, m.project_ref, m.task_ref, m.tool_summary, m.attachment_refs,
                       m.sync_status, m.source_flag, c.title
                FROM $T_MESSAGES_FTS f
                JOIN $T_MESSAGES m ON f.message_id = m.message_id
                JOIN $T_CONVERSATIONS c ON c.conversation_id = m.conversation_id
                WHERE ${ftsWhere.joinToString(" AND ")}
                ORDER BY m.timestamp_ms DESC
                LIMIT ?
                """.trimIndent(),
                (ftsArgs + limit.toString()).toTypedArray()
            )
            if (hits.isNotEmpty()) {
                mode = "FTS4"
            } else {
                val likeWhere = mutableListOf("1=1")
                val likeArgs = mutableListOf<String>()
                val orClauses = parsed.searchTerms.map { "(LOWER(m.exact_text) LIKE ? OR LOWER(c.title) LIKE ? OR LOWER(m.tool_summary) LIKE ?)" }
                likeWhere += "(${orClauses.joinToString(" OR ")})"
                parsed.searchTerms.forEach { t -> val pat = "%$t%"; likeArgs += pat; likeArgs += pat; likeArgs += pat }
                if (!effectiveStart.isNullOrBlank()) { likeWhere += "m.date_iso >= ?"; likeArgs += effectiveStart }
                if (!effectiveEnd.isNullOrBlank()) { likeWhere += "m.date_iso <= ?"; likeArgs += effectiveEnd }
                appendQuery(
                    "$baseSelect WHERE ${likeWhere.joinToString(" AND ")} ORDER BY m.timestamp_ms DESC LIMIT ?",
                    (likeArgs + limit.toString()).toTypedArray()
                )
                if (hits.isNotEmpty()) mode = "LIKE_FALLBACK"
            }
        }

        // Separate generated summaries lookup (never mixed into verified originals)
        val matchedConvIds = hits.map { it.message.conversationId }.distinct()
        val summaries = if (matchedConvIds.isNotEmpty()) {
            val placeholders = matchedConvIds.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT conversation_id, title, created_at_ms, updated_at_ms, project_ref, task_ref, message_count, summary, is_compressed " +
                    "FROM $T_CONVERSATIONS WHERE conversation_id IN ($placeholders) AND summary != ''",
                matchedConvIds.toTypedArray()
            ).use { c -> buildList { while (c.moveToNext()) add(readConversationCursor(c)) } }
        } else {
            emptyList()
        }

        val rangeLabel = listOfNotNull(
            effectiveStart?.let { "from $it" },
            effectiveEnd?.let { "to $it" }
        ).joinToString(" ")

        return MemorySearchResult(
            query = query,
            searchMode = mode,
            verifiedOriginalMessages = hits,
            generatedSummaries = summaries,
            dateRangeApplied = rangeLabel
        ).let { it.copy(formattedPromptBlock = MemoryQueryParser.formatGroundedPromptBlock(it)) }
    }

    fun runIntegrityCheck(): Pair<Boolean, String> = runCatching {
        readableDatabase.rawQuery("PRAGMA integrity_check", null).use { c ->
            val result = if (c.moveToFirst()) c.getString(0) else "unknown"
            (result.equals("ok", ignoreCase = true)) to "SQLite integrity: $result"
        }
    }.getOrElse { false to "Integrity check error: ${it.message}" }

    fun getStats(): SdMemoryStats {
        val db = readableDatabase
        val convs = scalarInt(db, "SELECT COUNT(*) FROM $T_CONVERSATIONS")
        val msgs = scalarInt(db, "SELECT COUNT(*) FROM $T_MESSAGES")
        val queued = scalarInt(db, "SELECT COUNT(*) FROM $T_SYNC_QUEUE")
        val compressed = scalarInt(db, "SELECT COUNT(*) FROM $T_CONVERSATIONS WHERE is_compressed = 1")
        val dups = scalarInt(db, "SELECT CAST(meta_value AS INTEGER) FROM $T_META WHERE meta_key = 'duplicates_blocked'")
        val (ok, detail) = runIntegrityCheck()
        val lastSync = db.rawQuery("SELECT meta_value FROM $T_META WHERE meta_key = 'last_sd_sync_iso'", null)
            .use { if (it.moveToFirst()) it.getString(0) else "Never" }
        return SdMemoryStats(
            totalConversations = convs,
            totalMessages = msgs,
            queuedOfflineCount = queued,
            duplicatesBlocked = dups,
            archiveBytesUsed = databaseFile().length(),
            compressedArchivesCount = compressed,
            integrityOk = ok,
            integrityDetail = detail,
            lastSyncTimestamp = lastSync
        )
    }

    @Synchronized
    fun setLastSyncTimestamp(iso: String) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO $T_META(meta_key, meta_value) VALUES('last_sd_sync_iso', ?)",
            arrayOf(iso)
        )
    }

    /**
     * Explicit user-controlled deletion of a single conversation, its FTS entries,
     * and returns any message IDs + encrypted attachment paths so mirrored SD files
     * can also be deleted without leaving orphans.
     */
    @Synchronized
    fun deleteConversationExplicit(conversationId: String): Pair<List<String>, List<String>> {
        val db = writableDatabase
        val messageIds = mutableListOf<String>()
        val attachmentPaths = mutableListOf<String>()
        db.rawQuery("SELECT message_id FROM $T_MESSAGES WHERE conversation_id = ?", arrayOf(conversationId)).use { c ->
            while (c.moveToNext()) messageIds.add(c.getString(0))
        }
        runCatching {
            db.rawQuery("SELECT encrypted_rel_path FROM $T_ATTACHMENTS WHERE conversation_id = ?", arrayOf(conversationId)).use { c ->
                while (c.moveToNext()) attachmentPaths.add(c.getString(0))
            }
        }
        db.beginTransaction()
        try {
            db.delete(T_ATTACHMENTS, "conversation_id = ?", arrayOf(conversationId))
            db.delete(T_MESSAGES_FTS, "conversation_id = ?", arrayOf(conversationId))
            db.delete(T_MESSAGES, "conversation_id = ?", arrayOf(conversationId))
            db.delete(T_SYNC_QUEUE, "conversation_id = ?", arrayOf(conversationId))
            db.delete(T_CONVERSATIONS, "conversation_id = ?", arrayOf(conversationId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return messageIds to attachmentPaths
    }

    @Synchronized
    fun insertAttachmentRecord(record: StoredAttachmentRecord) {
        val cv = ContentValues().apply {
            put("attachment_id", record.attachmentId)
            put("message_id", record.messageId)
            put("conversation_id", record.conversationId)
            put("original_name", record.originalName)
            put("mime_type", record.mimeType)
            put("size_bytes", record.sizeBytes)
            put("sha256", record.sha256)
            put("encrypted_rel_path", record.encryptedRelPath)
            put("sync_status", record.syncStatus)
            put("created_at_ms", record.createdAtMs)
        }
        writableDatabase.insertWithOnConflict(T_ATTACHMENTS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getAttachmentRecord(attachmentId: String): StoredAttachmentRecord? {
        return readableDatabase.rawQuery(
            "SELECT attachment_id, message_id, conversation_id, original_name, mime_type, size_bytes, sha256, encrypted_rel_path, sync_status, created_at_ms FROM $T_ATTACHMENTS WHERE attachment_id = ?",
            arrayOf(attachmentId)
        ).use { c ->
            if (!c.moveToFirst()) null else StoredAttachmentRecord(
                attachmentId = c.getString(0),
                messageId = c.getString(1),
                conversationId = c.getString(2),
                originalName = c.getString(3),
                mimeType = c.getString(4),
                sizeBytes = c.getLong(5),
                sha256 = c.getString(6),
                encryptedRelPath = c.getString(7),
                syncStatus = c.getString(8),
                createdAtMs = c.getLong(9)
            )
        }
    }

    fun listAttachmentsForConversation(conversationId: String): List<StoredAttachmentRecord> =
        readableDatabase.rawQuery(
            "SELECT attachment_id, message_id, conversation_id, original_name, mime_type, size_bytes, sha256, encrypted_rel_path, sync_status, created_at_ms FROM $T_ATTACHMENTS WHERE conversation_id = ? ORDER BY created_at_ms ASC",
            arrayOf(conversationId)
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        StoredAttachmentRecord(
                            attachmentId = c.getString(0),
                            messageId = c.getString(1),
                            conversationId = c.getString(2),
                            originalName = c.getString(3),
                            mimeType = c.getString(4),
                            sizeBytes = c.getLong(5),
                            sha256 = c.getString(6),
                            encryptedRelPath = c.getString(7),
                            syncStatus = c.getString(8),
                            createdAtMs = c.getLong(9)
                        )
                    )
                }
            }
        }

    fun exportAllToJson(): JSONObject {
        val convsArr = JSONArray()
        listConversations(limit = 5000).forEach { c ->
            convsArr.put(
                JSONObject()
                    .put("conversation_id", c.conversationId)
                    .put("title", c.title)
                    .put("created_at_ms", c.createdAtMs)
                    .put("updated_at_ms", c.updatedAtMs)
                    .put("project_ref", c.projectRef)
                    .put("task_ref", c.taskRef)
                    .put("summary", c.summary)
                    .put("is_compressed", c.isCompressed)
            )
        }
        val msgsArr = JSONArray()
        readableDatabase.rawQuery(
            "SELECT message_id, conversation_id, seq_order, role, exact_text, content_sha256, " +
                "timestamp_ms, date_iso, project_ref, task_ref, tool_summary, attachment_refs, sync_status, source_flag " +
                "FROM $T_MESSAGES ORDER BY timestamp_ms ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val m = readMessageCursor(c)
                msgsArr.put(
                    JSONObject()
                        .put("message_id", m.messageId)
                        .put("conversation_id", m.conversationId)
                        .put("seq_order", m.seqOrder)
                        .put("role", m.role)
                        .put("exact_text", m.exactText)
                        .put("content_sha256", m.contentSha256)
                        .put("timestamp_ms", m.timestampMs)
                        .put("date_iso", m.dateIso)
                        .put("project_ref", m.projectRef)
                        .put("task_ref", m.taskRef)
                        .put("tool_summary", m.toolSummary)
                        .put("attachment_refs", m.attachmentRefs)
                        .put("sync_status", m.syncStatus)
                        .put("source_flag", m.sourceFlag)
                )
            }
        }
        return JSONObject()
            .put("schema", "maya_sd_memory_v1")
            .put("exported_at_ms", System.currentTimeMillis())
            .put("conversations", convsArr)
            .put("messages", msgsArr)
    }

    /**
     * Merges a decrypted backup JSON into SQLite without wiping existing newer conversations.
     */
    @Synchronized
    fun importAndMergeFromJson(root: JSONObject): Pair<Int, Int> {
        val convs = root.optJSONArray("conversations") ?: JSONArray()
        val msgs = root.optJSONArray("messages") ?: JSONArray()
        var convImported = 0
        var msgImported = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (i in 0 until convs.length()) {
                val o = convs.getJSONObject(i)
                val cid = o.getString("conversation_id")
                ensureConversation(
                    conversationId = cid,
                    title = o.optString("title", "Restored Conversation"),
                    projectRef = o.optString("project_ref"),
                    taskRef = o.optString("task_ref"),
                    nowMs = o.optLong("created_at_ms", System.currentTimeMillis())
                )
                val sum = o.optString("summary")
                if (sum.isNotBlank()) updateConversationSummary(cid, sum)
                convImported++
            }
            for (i in 0 until msgs.length()) {
                val o = msgs.getJSONObject(i)
                val mid = o.getString("message_id")
                val exists = db.rawQuery(
                    "SELECT message_id FROM $T_MESSAGES WHERE message_id = ? LIMIT 1",
                    arrayOf(mid)
                ).use { it.moveToFirst() }
                if (!exists) {
                    val role = if (o.optString("role") == "MAYA") MessageRole.MAYA else MessageRole.USER
                    val (inserted, _) = insertOriginalMessage(
                        conversationId = o.getString("conversation_id"),
                        conversationTitle = "Restored Conversation",
                        role = role,
                        exactText = o.getString("exact_text"),
                        timestampMs = o.optLong("timestamp_ms", System.currentTimeMillis()),
                        projectRef = o.optString("project_ref"),
                        taskRef = o.optString("task_ref"),
                        toolSummary = o.optString("tool_summary"),
                        attachmentRefs = o.optString("attachment_refs"),
                        syncStatus = MessageSyncStatus.SYNCED_SD,
                        explicitMessageId = mid
                    )
                    if (inserted != null) msgImported++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return convImported to msgImported
    }

    private fun incrementMetaInt(db: SQLiteDatabase, key: String) {
        val current = runCatching {
            db.rawQuery("SELECT CAST(meta_value AS INTEGER) FROM $T_META WHERE meta_key = ?", arrayOf(key))
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        db.execSQL(
            "INSERT OR REPLACE INTO $T_META(meta_key, meta_value) VALUES(?, ?)",
            arrayOf(key, (current + 1).toString())
        )
    }

    private fun scalarInt(db: SQLiteDatabase, sql: String): Int =
        runCatching { db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 } }.getOrDefault(0)

    private fun readConversationCursor(c: android.database.Cursor) = ConversationRecord(
        conversationId = c.getString(0),
        title = c.getString(1),
        createdAtMs = c.getLong(2),
        updatedAtMs = c.getLong(3),
        projectRef = c.getString(4),
        taskRef = c.getString(5),
        messageCount = c.getInt(6),
        summary = c.getString(7),
        isCompressed = c.getInt(8) == 1
    )

    private fun readMessageCursor(c: android.database.Cursor) = StoredMessageRecord(
        messageId = c.getString(0),
        conversationId = c.getString(1),
        seqOrder = c.getInt(2),
        role = c.getString(3),
        exactText = c.getString(4),
        contentSha256 = c.getString(5),
        timestampMs = c.getLong(6),
        dateIso = c.getString(7),
        projectRef = c.getString(8),
        taskRef = c.getString(9),
        toolSummary = c.getString(10),
        attachmentRefs = c.getString(11),
        syncStatus = c.getString(12),
        sourceFlag = c.getString(13)
    )

    private fun formatDateIso(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))
}
