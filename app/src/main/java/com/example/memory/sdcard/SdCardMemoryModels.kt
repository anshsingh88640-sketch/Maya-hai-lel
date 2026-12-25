package com.example.memory.sdcard

enum class MessageRole(val key: String) {
    USER("USER"),
    MAYA("MAYA")
}

enum class MessageSyncStatus(val key: String) {
    SYNCED_SD("SYNCED_SD"),
    QUEUED_INTERNAL("QUEUED_INTERNAL")
}

data class SdCardStatus(
    val physicalSdDetected: Boolean = false,
    val physicalSdLabel: String = "Not detected",
    val authorizedTreeUri: String = "",
    val folderStructureVerified: Boolean = false,
    val isWritable: Boolean = false,
    val sdFreeBytes: Long = 0L,
    val sdTotalBytes: Long = 0L,
    val lowSpaceWarning: Boolean = false,
    val statusMessage: String = "Select a dedicated Maya Memory folder on your SD card via SAF."
)

data class ConversationRecord(
    val conversationId: String,
    val title: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val projectRef: String = "",
    val taskRef: String = "",
    val messageCount: Int = 0,
    val summary: String = "",
    val isCompressed: Boolean = false
)

data class StoredMessageRecord(
    val messageId: String,
    val conversationId: String,
    val seqOrder: Int,
    val role: String,
    val exactText: String,
    val contentSha256: String,
    val timestampMs: Long,
    val dateIso: String,
    val projectRef: String = "",
    val taskRef: String = "",
    val toolSummary: String = "",
    val attachmentRefs: String = "",
    val syncStatus: String = MessageSyncStatus.QUEUED_INTERNAL.key,
    val sourceFlag: String = "ORIGINAL"
)

data class MemorySearchHit(
    val message: StoredMessageRecord,
    val conversationTitle: String
)

data class MemorySearchResult(
    val query: String,
    val searchMode: String,
    val verifiedOriginalMessages: List<MemorySearchHit>,
    val generatedSummaries: List<ConversationRecord>,
    val dateRangeApplied: String = "",
    val formattedPromptBlock: String = ""
)

data class SdMemoryStats(
    val totalConversations: Int = 0,
    val totalMessages: Int = 0,
    val queuedOfflineCount: Int = 0,
    val duplicatesBlocked: Int = 0,
    val archiveBytesUsed: Long = 0L,
    val compressedArchivesCount: Int = 0,
    val integrityOk: Boolean = true,
    val integrityDetail: String = "Not checked yet",
    val lastSyncTimestamp: String = "Never"
)

data class SdBackupMetadata(
    val fileName: String,
    val createdAtMs: Long,
    val messageCount: Int,
    val sha256Checksum: String,
    val sizeBytes: Long
)

data class SaveMessageOutcome(
    val saved: Boolean,
    val duplicateSkipped: Boolean,
    val syncedToSdCard: Boolean,
    val queuedInternally: Boolean,
    val messageRecord: StoredMessageRecord?,
    val note: String
)

/**
 * Pure Kotlin helper (unit-testable on JVM without Android framework) for:
 * - Natural temporal/project query parsing ("last month", "youtube", "github", etc.)
 * - Duplicate fingerprint computation
 * - Grounded prompt formatting separating VERIFIED ORIGINAL MESSAGES from GENERATED SUMMARIES
 */
object MemoryQueryParser {

    data class ParsedMemoryQuery(
        val searchTerms: List<String>,
        val projectHint: String?,
        val startDateIso: String?,
        val endDateIso: String?,
        val isMemoryRecallIntent: Boolean,
        val description: String
    )

    private val recallTriggers = listOf(
        "what did i tell", "what did we discuss", "previous decision", "last month",
        "last week", "yesterday", "old project", "continue my", "find the conversation",
        "yaad hai", "pichle mahine", "pehle kya", "kal kya", "purana project",
        "purani baat", "humne kya baat", "memory search", "search conversation"
    )

    private val stopWords = setOf(
        "what", "did", "i", "tell", "you", "we", "discuss", "about", "the", "a", "an",
        "my", "our", "last", "month", "week", "yesterday", "previous", "old", "find",
        "conversation", "continue", "was", "is", "are", "kya", "maine", "humne", "baat",
        "pichle", "mahine", "pehle", "yaad", "hai", "batao", "show", "me", "please", "in",
        "on", "for", "of", "to", "from", "and", "or", "with"
    )

    fun parse(
        rawQuery: String,
        todayIso: String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    ): ParsedMemoryQuery {
        val clean = rawQuery.trim()
        val lower = clean.lowercase(java.util.Locale.ROOT)
        val isRecall = recallTriggers.any { lower.contains(it) }

        val projectHint = when {
            lower.contains("youtube") || lower.contains("yt ") -> "YouTube"
            lower.contains("github") || lower.contains("repo") -> "GitHub"
            lower.contains("business") || lower.contains("client") -> "Business"
            lower.contains("study") || lower.contains("exam") -> "Study"
            lower.contains("coding") || lower.contains("kotlin") || lower.contains("android") -> "Coding"
            else -> null
        }

        val (startIso, endIso, rangeDesc) = computeDateRange(lower, todayIso)
        val terms = lower
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()
            .take(6)

        val desc = buildString {
            append(if (isRecall) "Recall intent" else "Search")
            if (!rangeDesc.isNullOrBlank()) append(" • Date: $rangeDesc")
            if (projectHint != null) append(" • Project: $projectHint")
            if (terms.isNotEmpty()) append(" • Terms: ${terms.joinToString(", ")}")
        }

        return ParsedMemoryQuery(
            searchTerms = terms,
            projectHint = projectHint,
            startDateIso = startIso,
            endDateIso = endIso,
            isMemoryRecallIntent = isRecall,
            description = desc
        )
    }

    private fun computeDateRange(lower: String, todayIso: String): Triple<String?, String?, String?> {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val baseDate = runCatching { fmt.parse(todayIso) }.getOrNull() ?: java.util.Date()
        val cal = java.util.Calendar.getInstance().apply { time = baseDate }

        return when {
            lower.contains("yesterday") || lower.contains("kal ") -> {
                cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
                val d = fmt.format(cal.time)
                Triple(d, d, "yesterday ($d)")
            }
            lower.contains("last week") || lower.contains("pichle hafte") -> {
                val end = fmt.format(cal.time)
                cal.add(java.util.Calendar.DAY_OF_YEAR, -7)
                Triple(fmt.format(cal.time), end, "last 7 days")
            }
            lower.contains("last month") || lower.contains("pichle mahine") -> {
                cal.add(java.util.Calendar.MONTH, -1)
                cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
                val start = fmt.format(cal.time)
                cal.set(java.util.Calendar.DAY_OF_MONTH, cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH))
                val end = fmt.format(cal.time)
                Triple(start, end, "last month ($start..$end)")
            }
            else -> Triple(null, null, null)
        }
    }

    fun formatGroundedPromptBlock(result: MemorySearchResult): String {
        if (result.verifiedOriginalMessages.isEmpty() && result.generatedSummaries.isEmpty()) {
            return ""
        }
        return buildString {
            appendLine("[SD CARD PERMANENT CONVERSATION MEMORY — NEVER FABRICATE BEYOND THESE RECORDS]")
            if (result.verifiedOriginalMessages.isNotEmpty()) {
                appendLine("VERIFIED ORIGINAL MESSAGES:")
                result.verifiedOriginalMessages.take(8).forEach { hit ->
                    val m = hit.message
                    appendLine("- [${m.dateIso} | ${m.role} | Conv: ${hit.conversationTitle} | #${m.seqOrder}]: ${m.exactText.take(280)}")
                }
            }
            if (result.generatedSummaries.isNotEmpty()) {
                appendLine("GENERATED SUMMARIES (clearly separate from exact originals):")
                result.generatedSummaries.take(3).forEach { c ->
                    if (c.summary.isNotBlank()) {
                        appendLine("- [Summary | ${c.title}]: ${c.summary.take(220)}")
                    }
                }
            }
            appendLine("Rule: Explicitly quote or cite verified original messages when answering history questions; never claim unrecorded facts.")
        }.trim()
    }
}

data class StoredAttachmentRecord(
    val attachmentId: String,
    val messageId: String,
    val conversationId: String,
    val originalName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val encryptedRelPath: String,
    val syncStatus: String = "LOCAL_ENCRYPTED",
    val createdAtMs: Long = System.currentTimeMillis()
)
