package com.example.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * ENGINE 8: Persistent Room SQLite Database (`MayaMemoryDb`) with 4 persistent tables:
 * 1. memories — long-term facts, preferences, food habits, plans, conversations
 * 2. important_vault — anything Ansh marks with "Ye important hai"
 * 3. expenses — daily hisab-kitab with category, date, amount, and monthly .xlsx export
 * 4. macros — saved multi-step routines + ad-hoc command chains
 * 5. second_brain_entries — clipboard & screenshot second brain
 * 6. skill_library — permanent approved skill metadata, versions, rollback snapshots
 * 7. skill_execution_logs — honest audit log of scans, approvals, tests, backups, and errors
 */
@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val content: String,
    val tags: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "important_vault")
data class ImportantVaultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "expenses")
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Double,
    val category: String,
    val note: String,
    val dateIso: String, // YYYY-MM-DD
    val yearMonth: String, // YYYY-MM
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "macros")
data class MacroEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val stepsJson: String, // JSON array of sequential commands/tool steps
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "second_brain_entries")
data class SecondBrainEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryType: String, // "CLIPBOARD" or "SCREENSHOT"
    val content: String,
    val uriString: String = "",
    val tags: String = "",
    val dateLabel: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "skill_library")
data class SkillLibraryEntity(
    @PrimaryKey val skillId: String,
    val name: String,
    val description: String,
    val sourceRepoUrl: String,
    val license: String,
    val version: String,
    val dependencies: String, // JSON array string
    val permissions: String,  // JSON/summary string
    val apiRequirement: String, // OFFLINE / GEMINI / OPENROUTER / EXTERNAL_KEY
    val status: String,         // PENDING / INSTALLED / DISABLED / FAILED
    val testResult: String,
    val previousVersion: String = "",
    val previousSnapshotJson: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "skill_execution_logs")
data class SkillExecutionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val skillId: String,
    val repoFullName: String,
    val stage: String,
    val message: String,
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "notification_history")
data class NotificationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val appName: String,
    val packageName: String,
    val sender: String,
    val safePreview: String,
    val classification: String, // IMPORTANT / PROMOTIONAL / OTP_MASKED / GENERAL
    val suggestedRepliesCsv: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "conversation_history")
data class ConversationTurnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // USER / MAYA
    val content: String,
    val mood: String = "NEUTRAL",
    val provider: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "documents_index")
data class IndexedDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val sourceUri: String,
    val docType: String, // PDF / ARTICLE / NOTE
    val summary: String,
    val contentText: String,
    val keywords: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "scheduled_routines")
data class ScheduledRoutineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val timeLabel: String, // e.g., "07:30"
    val kind: String, // REMINDER / ROUTINE / BRIEFING
    val notes: String = "",
    val enabled: Boolean = true,
    val lastRunAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface MayaMemoryDao {
    // 1. Memories
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryEntity): Long

    @Query("SELECT * FROM memories ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecentMemories(limit: Int = 30): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE content LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%' ORDER BY createdAt DESC LIMIT 20")
    suspend fun searchMemories(query: String): List<MemoryEntity>

    @Query("SELECT * FROM memories ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentMemoriesSnapshot(limit: Int = 20): List<MemoryEntity>

    // 2. Important Vault
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertImportant(item: ImportantVaultEntity): Long

    @Query("SELECT * FROM important_vault ORDER BY createdAt DESC")
    fun observeImportantVault(): Flow<List<ImportantVaultEntity>>

    @Query("SELECT * FROM important_vault ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getAllImportantSnapshot(limit: Int = 30): List<ImportantVaultEntity>

    @Query("DELETE FROM important_vault WHERE id = :id")
    suspend fun deleteImportant(id: Long)

    // 3. Expenses
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExpense(expense: ExpenseEntity): Long

    @Query("SELECT * FROM expenses ORDER BY createdAt DESC LIMIT 50")
    fun observeRecentExpenses(): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE yearMonth = :yearMonth ORDER BY dateIso ASC, createdAt ASC")
    suspend fun getExpensesForMonth(yearMonth: String): List<ExpenseEntity>

    @Query("SELECT COALESCE(SUM(amount), 0.0) FROM expenses WHERE yearMonth = :yearMonth")
    suspend fun getMonthlyTotal(yearMonth: String): Double

    @Query("SELECT * FROM expenses ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentExpensesSnapshot(limit: Int = 25): List<ExpenseEntity>

    // 4. Macros
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMacro(macro: MacroEntity): Long

    @Query("SELECT * FROM macros ORDER BY createdAt DESC")
    fun observeMacros(): Flow<List<MacroEntity>>

    @Query("SELECT * FROM macros WHERE LOWER(name) LIKE '%' || LOWER(:name) || '%' ORDER BY createdAt DESC LIMIT 1")
    suspend fun findMacroByName(name: String): MacroEntity?

    @Query("SELECT * FROM macros ORDER BY createdAt DESC")
    suspend fun getAllMacrosSnapshot(): List<MacroEntity>

    // 5. Clipboard & Screenshot Second Brain
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSecondBrain(entry: SecondBrainEntity): Long

    @Query("SELECT * FROM second_brain_entries ORDER BY createdAt DESC LIMIT :limit")
    fun observeSecondBrain(limit: Int = 50): Flow<List<SecondBrainEntity>>

    @Query("SELECT * FROM second_brain_entries ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentSecondBrain(limit: Int = 60): List<SecondBrainEntity>

    @Query("SELECT * FROM second_brain_entries WHERE entryType = :entryType ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentSecondBrainByType(entryType: String, limit: Int = 40): List<SecondBrainEntity>

    @Query("SELECT * FROM second_brain_entries WHERE createdAt BETWEEN :fromMs AND :toMs ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getSecondBrainInRange(fromMs: Long, toMs: Long, limit: Int = 40): List<SecondBrainEntity>

    @Query(
        "SELECT * FROM second_brain_entries WHERE content LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%' OR dateLabel LIKE '%' || :query || '%' ORDER BY createdAt DESC LIMIT 25"
    )
    suspend fun searchSecondBrain(query: String): List<SecondBrainEntity>

    // 6. Permanent Skill Library (Stage 3)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSkill(skill: SkillLibraryEntity)

    @Query("SELECT * FROM skill_library ORDER BY updatedAt DESC")
    fun observeSkillLibrary(): Flow<List<SkillLibraryEntity>>

    @Query("SELECT * FROM skill_library ORDER BY updatedAt DESC")
    suspend fun getAllSkillsSnapshot(): List<SkillLibraryEntity>

    @Query("SELECT * FROM skill_library WHERE skillId = :skillId LIMIT 1")
    suspend fun getSkillById(skillId: String): SkillLibraryEntity?

    @Query("UPDATE skill_library SET status = :status, testResult = :testResult, updatedAt = :updatedAt WHERE skillId = :skillId")
    suspend fun updateSkillStatusAndTest(skillId: String, status: String, testResult: String, updatedAt: Long)

    @Query("DELETE FROM skill_library WHERE skillId = :skillId")
    suspend fun deleteSkillById(skillId: String)

    // 7. Skill Execution Logs (Stage 3)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSkillExecutionLog(log: SkillExecutionLogEntity): Long

    @Query("SELECT * FROM skill_execution_logs ORDER BY createdAt DESC LIMIT :limit")
    fun observeSkillExecutionLogs(limit: Int = 100): Flow<List<SkillExecutionLogEntity>>

    @Query("SELECT * FROM skill_execution_logs ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getSkillExecutionLogsSnapshot(limit: Int = 100): List<SkillExecutionLogEntity>

    @Query("DELETE FROM skill_execution_logs")
    suspend fun clearSkillExecutionLogs()

    // Full snapshot helpers for SD-Card SAF Backup/Restore
    @Query("SELECT * FROM memories ORDER BY createdAt ASC")
    suspend fun getAllMemoriesForBackup(): List<MemoryEntity>

    @Query("SELECT * FROM important_vault ORDER BY createdAt ASC")
    suspend fun getAllImportantForBackup(): List<ImportantVaultEntity>

    @Query("SELECT * FROM expenses ORDER BY createdAt ASC")
    suspend fun getAllExpensesForBackup(): List<ExpenseEntity>

    @Query("SELECT * FROM second_brain_entries ORDER BY createdAt ASC")
    suspend fun getAllSecondBrainForBackup(): List<SecondBrainEntity>

    // Delete single memory (user-controlled privacy)
    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    // Update/correct single memory (user-controlled accuracy)
    @Query("UPDATE memories SET content = :content, tags = :tags WHERE id = :id")
    suspend fun updateMemoryById(id: Long, content: String, tags: String)

    // 8. Smart Notification History
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotificationHistory(entry: NotificationHistoryEntity): Long

    @Query("SELECT * FROM notification_history ORDER BY createdAt DESC LIMIT :limit")
    fun observeNotificationHistory(limit: Int = 80): Flow<List<NotificationHistoryEntity>>

    @Query("DELETE FROM notification_history")
    suspend fun clearNotificationHistory()

    // 9. Searchable Conversation History
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversationTurn(turn: ConversationTurnEntity): Long

    @Query("SELECT * FROM conversation_history ORDER BY createdAt DESC LIMIT :limit")
    fun observeConversationHistory(limit: Int = 100): Flow<List<ConversationTurnEntity>>

    @Query("SELECT * FROM conversation_history WHERE content LIKE '%' || :query || '%' ORDER BY createdAt DESC LIMIT 40")
    suspend fun searchConversationHistory(query: String): List<ConversationTurnEntity>

    @Query("DELETE FROM conversation_history")
    suspend fun clearConversationHistory()

    // 10. Knowledge & Document Index
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIndexedDocument(doc: IndexedDocumentEntity): Long

    @Query("SELECT * FROM documents_index ORDER BY createdAt DESC LIMIT :limit")
    fun observeIndexedDocuments(limit: Int = 60): Flow<List<IndexedDocumentEntity>>

    @Query("SELECT * FROM documents_index ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getIndexedDocumentsSnapshot(limit: Int = 60): List<IndexedDocumentEntity>

    @Query("DELETE FROM documents_index WHERE id = :id")
    suspend fun deleteIndexedDocument(id: Long)

    // 11. Scheduled Routines & Morning Briefing
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScheduledRoutine(routine: ScheduledRoutineEntity): Long

    @Query("SELECT * FROM scheduled_routines ORDER BY timeLabel ASC, createdAt DESC")
    fun observeScheduledRoutines(): Flow<List<ScheduledRoutineEntity>>

    @Query("SELECT * FROM scheduled_routines WHERE enabled = 1 ORDER BY timeLabel ASC")
    suspend fun getEnabledRoutinesSnapshot(): List<ScheduledRoutineEntity>

    @Query("UPDATE scheduled_routines SET enabled = :enabled WHERE id = :id")
    suspend fun setRoutineEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM scheduled_routines WHERE id = :id")
    suspend fun deleteScheduledRoutine(id: Long)
}

@Database(
    entities = [
        MemoryEntity::class,
        ImportantVaultEntity::class,
        ExpenseEntity::class,
        MacroEntity::class,
        SecondBrainEntity::class,
        SkillLibraryEntity::class,
        SkillExecutionLogEntity::class,
        NotificationHistoryEntity::class,
        ConversationTurnEntity::class,
        IndexedDocumentEntity::class,
        ScheduledRoutineEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class MayaMemoryDb : RoomDatabase() {
    abstract fun dao(): MayaMemoryDao

    companion object {
        @Volatile
        private var INSTANCE: MayaMemoryDb? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `second_brain_entries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `entryType` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `tags` TEXT NOT NULL,
                        `dateLabel` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `skill_library` (
                        `skillId` TEXT PRIMARY KEY NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `sourceRepoUrl` TEXT NOT NULL,
                        `license` TEXT NOT NULL,
                        `version` TEXT NOT NULL,
                        `dependencies` TEXT NOT NULL,
                        `permissions` TEXT NOT NULL,
                        `apiRequirement` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `testResult` TEXT NOT NULL,
                        `previousVersion` TEXT NOT NULL,
                        `previousSnapshotJson` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `skill_execution_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `skillId` TEXT NOT NULL,
                        `repoFullName` TEXT NOT NULL,
                        `stage` TEXT NOT NULL,
                        `message` TEXT NOT NULL,
                        `isError` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notification_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `packageName` TEXT NOT NULL,
                        `sender` TEXT NOT NULL,
                        `safePreview` TEXT NOT NULL,
                        `classification` TEXT NOT NULL,
                        `suggestedRepliesCsv` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `conversation_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `role` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `mood` TEXT NOT NULL,
                        `provider` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `documents_index` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `sourceUri` TEXT NOT NULL,
                        `docType` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `contentText` TEXT NOT NULL,
                        `keywords` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `scheduled_routines` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `timeLabel` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastRunAt` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): MayaMemoryDb {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MayaMemoryDb::class.java,
                    "maya_memory_vault.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
