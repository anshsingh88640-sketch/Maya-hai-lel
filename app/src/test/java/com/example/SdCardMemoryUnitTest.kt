package com.example

import com.example.memory.sdcard.ConversationArchiveCrypto
import com.example.memory.sdcard.ConversationRecord
import com.example.memory.sdcard.MemoryQueryParser
import com.example.memory.sdcard.MemorySearchHit
import com.example.memory.sdcard.MemorySearchResult
import com.example.memory.sdcard.StoredMessageRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SdCardMemoryUnitTest {

    @Test
    fun parseLastMonthYouTubeQuery_extractsDateRangeAndProjectHint() {
        val parsed = MemoryQueryParser.parse(
            rawQuery = "What did we discuss about YouTube last month?",
            todayIso = "2026-12-25"
        )
        assertTrue(parsed.isMemoryRecallIntent)
        assertEquals("YouTube", parsed.projectHint)
        assertEquals("2026-11-01", parsed.startDateIso)
        assertEquals("2026-11-30", parsed.endDateIso)
        assertTrue(parsed.searchTerms.contains("youtube"))
    }

    @Test
    fun parseYesterdayAndLastWeekQueries_computeExactIsoBounds() {
        val yesterday = MemoryQueryParser.parse("What did I tell you yesterday?", todayIso = "2026-12-25")
        assertTrue(yesterday.isMemoryRecallIntent)
        assertEquals("2026-12-24", yesterday.startDateIso)
        assertEquals("2026-12-24", yesterday.endDateIso)

        val lastWeek = MemoryQueryParser.parse("Find the conversation about GitHub last week", todayIso = "2026-12-25")
        assertTrue(lastWeek.isMemoryRecallIntent)
        assertEquals("GitHub", lastWeek.projectHint)
        assertEquals("2026-12-18", lastWeek.startDateIso)
        assertEquals("2026-12-25", lastWeek.endDateIso)
    }

    @Test
    fun parseHinglishRecallTrigger_detectsIntent() {
        val parsed = MemoryQueryParser.parse("Maya yaad hai pichle mahine humne kya baat ki thi?", todayIso = "2026-12-25")
        assertTrue(parsed.isMemoryRecallIntent)
        assertEquals("2026-11-01", parsed.startDateIso)
        assertEquals("2026-11-30", parsed.endDateIso)
    }

    @Test
    fun parseNonRecallMessage_doesNotTriggerAutoRecall() {
        val parsed = MemoryQueryParser.parse("Play some relaxing music", todayIso = "2026-12-25")
        assertFalse(parsed.isMemoryRecallIntent)
        assertNull(parsed.startDateIso)
        assertNull(parsed.projectHint)
    }

    @Test
    fun formatGroundedPromptBlock_separatesVerifiedOriginalsAndGeneratedSummaries() {
        val msg = StoredMessageRecord(
            messageId = "msg_001",
            conversationId = "conv_1",
            seqOrder = 1,
            role = "USER",
            exactText = "We decided to upload Shorts every Tuesday at 6 PM.",
            contentSha256 = ConversationArchiveCrypto.sha256Hex("We decided to upload Shorts every Tuesday at 6 PM."),
            timestampMs = 1764000000000L,
            dateIso = "2026-11-24",
            projectRef = "YouTube"
        )
        val conv = ConversationRecord(
            conversationId = "conv_1",
            title = "YouTube Schedule",
            createdAtMs = 1764000000000L,
            updatedAtMs = 1764000000000L,
            projectRef = "YouTube",
            messageCount = 2,
            summary = "Short-form schedule set to Tuesday evenings."
        )
        val result = MemorySearchResult(
            query = "previous decision youtube",
            searchMode = "FTS4",
            verifiedOriginalMessages = listOf(MemorySearchHit(msg, conv.title)),
            generatedSummaries = listOf(conv),
            dateRangeApplied = "2026-11-01..2026-11-30"
        )
        val block = MemoryQueryParser.formatGroundedPromptBlock(result)
        assertTrue(block.contains("VERIFIED ORIGINAL MESSAGES:"))
        assertTrue(block.contains("We decided to upload Shorts every Tuesday at 6 PM."))
        assertTrue(block.contains("GENERATED SUMMARIES (clearly separate from exact originals):"))
        assertTrue(block.contains("Short-form schedule set to Tuesday evenings."))
        assertTrue(block.contains("NEVER FABRICATE"))
    }

    @Test
    fun formatGroundedPromptBlock_emptyResultReturnsEmptyString() {
        val empty = MemorySearchResult(
            query = "nonexistent",
            searchMode = "FTS4",
            verifiedOriginalMessages = emptyList(),
            generatedSummaries = emptyList()
        )
        assertEquals("", MemoryQueryParser.formatGroundedPromptBlock(empty))
    }

    @Test
    fun sha256Hex_isDeterministicAndCollisionSensitive() {
        val h1 = ConversationArchiveCrypto.sha256Hex("exact original message")
        val h2 = ConversationArchiveCrypto.sha256Hex("exact original message")
        val h3 = ConversationArchiveCrypto.sha256Hex("exact original message!")
        assertEquals(64, h1.length)
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
    }
}
