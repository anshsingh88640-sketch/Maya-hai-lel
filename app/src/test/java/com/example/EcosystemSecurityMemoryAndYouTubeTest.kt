package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.brain.AgentMessageBus
import com.example.brain.AgentMessageType
import com.example.brain.SpecializedAgent
import com.example.data.SecurePreferencesRepository
import com.example.memory.sdcard.ConversationArchiveCrypto
import com.example.memory.sdcard.MessageRole
import com.example.memory.sdcard.SdCardMemoryDatabase
import com.example.memory.sdcard.StoredAttachmentRecord
import com.example.work.PersistentAutonomousTaskStore
import com.example.work.PersistentTaskStatus
import com.example.youtube.department.YouTubeCreatorTools
import com.example.youtube.department.YouTubeGoogleServicesClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EcosystemSecurityMemoryAndYouTubeTest {

    private lateinit var context: Context
    private lateinit var server: HttpServer
    private var baseUrl = ""

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/jobs") { ex ->
            val path = ex.requestURI.path
            val body = if (ex.requestMethod == "POST") {
                """{"id":"job_123"}"""
            } else if (path.endsWith("/reports")) {
                """{"reports":[{"downloadUrl":"$baseUrl/csv/report.csv"}]}"""
            } else {
                """{}"""
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/csv/report.csv") { ex ->
            val bytes = "date,views\n2026-12-24,420\n".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/csv")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/upload/drive/v3/files") { ex ->
            val bytes = """{"id":"drive_file_999"}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `security repair migrates gemini key out of plaintext prefs and removes fallback`() {
        val plainPrefs = context.getSharedPreferences("maya_ai_direct_prefs", Context.MODE_PRIVATE)
        plainPrefs.edit().putString(SecurePreferencesRepository.KEY_GEMINI_API_KEY, "AIzaLegacyPlaintextKey123456").commit()

        val vault: SharedPreferences = context.getSharedPreferences("test_sec_vault", Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val repo = SecurePreferencesRepository(context, encryptedPrefsOverride = vault)

        // Triggers migration into vault and removal from plaintext prefs
        val loaded = repo.readSync()
        assertEquals("AIzaLegacyPlaintextKey123456", loaded.geminiApiKey)
        assertFalse(plainPrefs.contains(SecurePreferencesRepository.KEY_GEMINI_API_KEY))

        // Saving a new key must NEVER write to plaintext prefs
        repo.saveGeminiApiKey("AIzaNewSecureKey999999")
        assertFalse(plainPrefs.contains(SecurePreferencesRepository.KEY_GEMINI_API_KEY))
        assertEquals("AIzaNewSecureKey999999", repo.readSync().geminiApiKey)

        // Confirm legacy fallback file never recreated
        val failRepo = SecurePreferencesRepository(context, encryptedPrefsOverride = null)
        // Robolectric has no hardware Keystore -> must fail closed rather than creating plaintext fallback
        if (!failRepo.isEncryptedVaultAvailable()) {
            assertEquals("", failRepo.saveGeminiApiKey("AIzaShouldFailClosed"))
            assertNotNull(failRepo.getEncryptedVaultError())
            assertFalse(plainPrefs.contains(SecurePreferencesRepository.KEY_GEMINI_API_KEY))
        }
    }

    @Test
    fun `sd card sqlite supports exact inserts dedup fts4 attachments integrity and cascade delete`() {
        val db = SdCardMemoryDatabase(context, dbName = "test_sd_audit_${System.nanoTime()}.db")
        val (m1, dup1) = db.insertOriginalMessage(
            conversationId = "conv_1",
            conversationTitle = "YouTube Plan",
            role = MessageRole.USER,
            exactText = "Plan my autonomous Android build workflow using GitHub Actions",
            projectRef = "YouTube"
        )
        assertNotNull(m1)
        assertFalse(dup1)

        // Duplicate block (exercises parameterized incrementMetaInt)
        val (mDup, wasDup) = db.insertOriginalMessage(
            conversationId = "conv_1",
            conversationTitle = "YouTube Plan",
            role = MessageRole.USER,
            exactText = "Plan my autonomous Android build workflow using GitHub Actions",
            projectRef = "YouTube"
        )
        assertNull(mDup)
        assertTrue(wasDup)

        // FTS4 search finds exact original message
        val search = db.searchMessages("GitHub Actions")
        assertEquals(1, search.verifiedOriginalMessages.size)
        assertTrue(search.verifiedOriginalMessages[0].message.exactText.contains("autonomous Android build"))

        // Attachment record CRUD
        val att = StoredAttachmentRecord(
            attachmentId = "att_1",
            messageId = m1!!.messageId,
            conversationId = "conv_1",
            originalName = "script.pdf",
            mimeType = "application/pdf",
            sizeBytes = 2048L,
            sha256 = ConversationArchiveCrypto.sha256Hex("pdfbytes".toByteArray()),
            encryptedRelPath = "att_1_script.pdf.att.enc"
        )
        db.insertAttachmentRecord(att)
        assertEquals("script.pdf", db.getAttachmentRecord("att_1")?.originalName)
        assertEquals(1, db.listAttachmentsForConversation("conv_1").size)

        // Database integrity check passes
        val (ok, detail) = db.runIntegrityCheck()
        assertTrue(detail, ok)

        // Explicit deletion returns message IDs and attachment paths to prevent orphaned SD files
        val (deletedMsgs, deletedAtts) = db.deleteConversationExplicit("conv_1")
        assertEquals(1, deletedMsgs.size)
        assertEquals(listOf("att_1_script.pdf.att.enc"), deletedAtts)
        assertNull(db.getAttachmentRecord("att_1"))
        db.close()
    }

    @Test
    fun `persistent autonomous task store tracks lifecycle retries and crash recovery`() {
        val store = PersistentAutonomousTaskStore(context, dbName = "test_tasks_${System.nanoTime()}.db")
        val task = store.createTask("Cloud APK Build", "build_apk")
        store.updateTask(task.taskId, status = PersistentTaskStatus.RUNNING, progressPercent = 40, logLine = "Polling run #1")
        assertEquals(PersistentTaskStatus.RUNNING, store.getTask(task.taskId)?.status)
        assertEquals(40, store.getTask(task.taskId)?.progressPercent)

        val recovered = store.markStuckRunningTasksInterrupted()
        assertEquals(1, recovered)
        assertEquals(PersistentTaskStatus.INTERRUPTED, store.getTask(task.taskId)?.status)

        store.updateTask(task.taskId, status = PersistentTaskStatus.FAILED, errorMessage = "timeout", incrementRetry = true)
        assertEquals(1, store.getTask(task.taskId)?.retryCount)
        store.close()
    }

    @Test
    fun `youtube creator tools generate srt vtt validate publishAt and hit reporting drive mocks`() = runBlocking {
        val cues = YouTubeCreatorTools.splitScriptIntoCues("Hello creator! This is Maya AI testing subtitles cleanly.")
        assertTrue(cues.isNotEmpty())
        val srt = YouTubeCreatorTools.generateSrt(cues)
        assertTrue(srt.contains("-->"))
        assertTrue(srt.contains(","))
        val vtt = YouTubeCreatorTools.generateVtt(cues)
        assertTrue(vtt.startsWith("WEBVTT"))

        assertTrue(YouTubeCreatorTools.isValidIsoPublishAt("2026-12-30T14:30:00Z"))
        assertFalse(YouTubeCreatorTools.isValidIsoPublishAt("tomorrow at 2pm"))

        val vault = context.getSharedPreferences("test_yt_vault", Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val prefs = SecurePreferencesRepository(context, encryptedPrefsOverride = vault)
        prefs.saveEncryptedCustomSecret(YouTubeGoogleServicesClient.SLOT_OAUTH_ACCESS_TOKEN, "ya29.mock_token")
        val ytServices = YouTubeGoogleServicesClient(prefs)

        val jobId = ytServices.createReportingJob("channel_basic_a2", baseUrl = baseUrl).getOrThrow()
        assertEquals("job_123", jobId)

        val csvFile = File(context.cacheDir, "yt_report_test.csv")
        val downloaded = ytServices.downloadLatestReportingCsv(jobId, csvFile, baseUrl = baseUrl).getOrThrow()
        assertTrue(downloaded.readText().contains("420"))

        val uploadId = ytServices.uploadFileToGoogleDrive(csvFile, "text/csv", uploadBaseUrl = baseUrl).getOrThrow()
        assertEquals("drive_file_999", uploadId)
    }

    @Test
    fun `agent message bus delivers and filters task messages across 20 roles`() {
        assertEquals(20, SpecializedAgent.entries.size)
        val bus = AgentMessageBus()
        bus.publish("t1", SpecializedAgent.MASTER_SUPERVISOR, SpecializedAgent.REPO_RESEARCH, AgentMessageType.DELEGATION, "Inspect repo")
        bus.publish("t1", SpecializedAgent.REPO_RESEARCH, SpecializedAgent.SECURITY_ENGINEER, AgentMessageType.HANDOFF, "Audit license")
        bus.publish("t2", SpecializedAgent.MASTER_SUPERVISOR, SpecializedAgent.QA_ENGINEER, AgentMessageType.VALIDATION, "Check tests")

        assertEquals(2, bus.messagesForTask("t1").size)
        assertEquals(2, bus.messagesForAgent("t1", SpecializedAgent.REPO_RESEARCH).size)
        assertEquals(1, bus.messagesForTask("t2").size)
    }
}
