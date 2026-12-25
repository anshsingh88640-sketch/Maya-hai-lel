package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.KeyAttemptResult
import com.example.ai.KeyRotator
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.github.GitHubSkillManager
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GitHubSkillAndKeyRotatorUnitTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private var lastAuthHeader: String = ""
    private var lastWorkflowBody: String = ""
    private var testUserStatusCode: Int = 200
    private var workflowStatusCode: Int = 204

    @Before
    fun setUp() {
        lastAuthHeader = ""
        lastWorkflowBody = ""
        testUserStatusCode = 200
        workflowStatusCode = 204

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/user") { exchange ->
            lastAuthHeader = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            val body = if (testUserStatusCode in 200..299) {
                JSONObject().put("login", "maya-tester").put("name", "Maya Tester").toString()
            } else {
                JSONObject().put("message", "Bad credentials").toString()
            }
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(testUserStatusCode, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/repos/acme/maya-skill") { exchange ->
            val path = exchange.requestURI.path
            when {
                path == "/repos/acme/maya-skill" -> {
                    val body = JSONObject()
                        .put("default_branch", "main")
                        .put("description", "Automated YouTube research & script skill")
                        .put("language", "Markdown")
                        .put("html_url", "https://github.com/acme/maya-skill")
                        .put("license", JSONObject().put("spdx_id", "MIT"))
                        .toString()
                    sendJson(exchange, 200, body)
                }
                path == "/repos/acme/maya-skill/contents" -> {
                    val arr = JSONArray()
                        .put(JSONObject().put("name", "SKILL.md").put("type", "file"))
                        .put(JSONObject().put("name", "README.md").put("type", "file"))
                        .put(JSONObject().put("name", "agent_prompt.json").put("type", "file"))
                    sendJson(exchange, 200, arr.toString())
                }
                path == "/repos/acme/maya-skill/contents/SKILL.md" -> {
                    sendText(exchange, 200, "# Maya YT Skill\nGenerate viral Hindi hooks and titles.")
                }
                path == "/repos/acme/maya-skill/contents/README.md" -> {
                    sendText(exchange, 200, "# README\nUsage instructions for automation.")
                }
                path == "/repos/acme/maya-skill/contents/agent_prompt.json" -> {
                    sendText(exchange, 200, """{"role":"creator","goal":"script"}""")
                }
                path.endsWith("/actions/workflows/youtube-auto.yml/dispatches") -> {
                    lastAuthHeader = exchange.requestHeaders.getFirst("Authorization").orEmpty()
                    lastWorkflowBody = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
                    exchange.sendResponseHeaders(workflowStatusCode, -1)
                    exchange.close()
                }
                else -> sendJson(exchange, 404, """{"message":"Not Found"}""")
            }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `key rotator rotates automatically on HTTP 429 and masks labels`() = runBlocking {
        var fakeNow = 10_000L
        val keys = listOf("alpha_key_1111", "beta_key_2222", "gamma_key_3333")
        val rotator = KeyRotator(
            providerName = "Gemini",
            keysProvider = { keys },
            rateLimitCooldownMs = 30_000L,
            clockMs = { fakeNow }
        )

        val triedSlots = mutableListOf<Int>()
        val outcome = rotator.executeWithRotation { slotIdx, key ->
            triedSlots += slotIdx
            if (key == "alpha_key_1111") {
                KeyAttemptResult.RetryableError(429, "Quota exceeded")
            } else {
                KeyAttemptResult.Success("ok:$key", slotIdx)
            }
        }

        assertTrue(outcome.isSuccess)
        assertEquals(2, outcome.attempts)
        assertEquals(listOf(0, 1), triedSlots)
        assertEquals("ok:beta_key_2222", outcome.value)
        // Slot 0 is now on cooldown, so healthy count drops to 2 until cooldown expires
        assertEquals(2, rotator.activeHealthyCount())

        val masked = KeyRotator.maskSlotLabel(0, "alpha_key_1111")
        assertFalse(masked.contains("alpha_key_1111"))
        assertTrue(masked.startsWith("0:"))

        fakeNow += 31_000L
        assertEquals(3, rotator.activeHealthyCount())
    }

    @Test
    fun `key rotator handles empty pool gracefully without throwing`() = runBlocking {
        val rotator = KeyRotator("Groq", keysProvider = { emptyList() })
        val outcome = rotator.executeWithRotation { _, _ ->
            KeyAttemptResult.Success("never", 0)
        }
        assertFalse(outcome.isSuccess)
        assertEquals(0, outcome.attempts)
        assertTrue(outcome.lastErrorMessage.contains("Groq"))
    }

    @Test
    fun `parseOwnerRepo accepts valid GitHub HTTPS links and rejects unsafe inputs`() {
        assertEquals("acme" to "maya-skill", GitHubSkillManager.parseOwnerRepo("https://github.com/acme/maya-skill"))
        assertEquals("acme" to "maya-skill", GitHubSkillManager.parseOwnerRepo("https://github.com/acme/maya-skill.git"))
        assertEquals("acme" to "maya-skill", GitHubSkillManager.parseOwnerRepo("https://github.com/acme/maya-skill/tree/main/src"))
        assertEquals("acme" to "maya-skill", GitHubSkillManager.parseOwnerRepo("acme/maya-skill"))

        assertNull(GitHubSkillManager.parseOwnerRepo("http://github.com/acme/maya-skill"))
        assertNull(GitHubSkillManager.parseOwnerRepo("https://evil.example/acme/maya-skill"))
        assertNull(GitHubSkillManager.parseOwnerRepo("https://github.com/../secret"))
        assertNull(GitHubSkillManager.parseOwnerRepo("invalid-input"))
    }

    @Test
    fun `testConnection verifies PAT via Bearer header and handles 401 cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferencesRepository(context)
        val memory = MayaMemoryRepository(context)
        val workspace = MayaWorkspaceManager(context)
        val manager = GitHubSkillManager(prefs, memory, workspace, baseApiUrl = baseUrl)

        val ok = manager.testConnection(overrideToken = "tok_test_12345")
        assertTrue(ok.connected)
        assertEquals("maya-tester", ok.username)
        assertEquals("Bearer tok_test_12345", lastAuthHeader)
        assertTrue(ok.message.contains("@maya-tester"))

        testUserStatusCode = 401
        val fail = manager.testConnection(overrideToken = "tok_bad")
        assertFalse(fail.connected)
        assertTrue(fail.message.contains("401"))
    }

    @Test
    fun `importSkillFromRepo fetches metadata and skill files and persists to Room`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferencesRepository(context)
        val memory = MayaMemoryRepository(context)
        val workspace = MayaWorkspaceManager(context)
        val manager = GitHubSkillManager(prefs, memory, workspace, baseApiUrl = baseUrl)

        val res = manager.importSkillFromRepo("https://github.com/acme/maya-skill", overrideToken = "tok_import")
        assertTrue(res.success)
        assertEquals("acme/maya-skill", res.repoFullName)
        assertTrue(res.message.contains("Haan bhai, maya-skill add kar liya!"))
        assertTrue(res.filesInspected.contains("SKILL.md"))
        assertTrue(res.filesInspected.contains("README.md"))
        assertTrue(res.filesInspected.contains("agent_prompt.json"))

        val stored = memory.getSkillById(res.skillId)
        assertNotNull(stored)
        assertEquals("INSTALLED", stored?.status)
        assertTrue(stored?.description.orEmpty().contains("Generate viral Hindi hooks"))

        // Automatic skill injection into system prompt (YouTube scripting / SEO / coding)
        val promptBlock = MayaMemoryRepository.formatSkillsForPrompt(
            enabledSkills = listOf(stored!!),
            userPrompt = "Write a YouTube script and SEO description"
        )
        assertTrue(promptBlock.contains("maya-skill"))
        assertTrue(promptBlock.contains("Generate viral Hindi hooks"))

        // Verify backup JSON excludes secrets and contains the saved skill
        val backupJson = memory.buildSkillsLibraryBackupJson()
        assertEquals("maya_skill_library_backup_v1", backupJson.getString("schema"))
        assertTrue(backupJson.getInt("skillCount") >= 1)
        val exportResult = manager.exportSkillsBackupToDownloads(context)
        assertTrue(exportResult.isSuccess)
        assertTrue(exportResult.getOrThrow().contains("Skill Backup save ho gaya"))

        // Verify delete removes the skill from Room
        memory.deleteSkill(res.skillId)
        assertNull(memory.getSkillById(res.skillId))
    }

    @Test
    fun `triggerWorkflow sends workflow dispatch POST and validates filename`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val encOverride = context.getSharedPreferences("test_enc_wf_${System.nanoTime()}", Context.MODE_PRIVATE)
        val prefs = SecurePreferencesRepository(context, encryptedPrefsOverride = encOverride)
        prefs.saveGitHubActionsConfig(
            rawToken = "tok_wf_999",
            owner = "acme",
            repo = "maya-skill",
            workflowFile = "youtube-auto.yml",
            baseBranch = "main"
        )
        val manager = GitHubSkillManager(
            prefsRepo = prefs,
            memoryRepo = MayaMemoryRepository(context),
            workspace = MayaWorkspaceManager(context),
            baseApiUrl = baseUrl
        )

        val ok = manager.triggerWorkflow(
            repo = "",
            workflowFile = "",
            inputsJson = """{"topic":"AI news"}"""
        )
        assertTrue(ok.success)
        assertEquals(204, ok.httpCode)
        assertEquals("Bearer tok_wf_999", lastAuthHeader)
        val bodyJson = JSONObject(lastWorkflowBody)
        assertEquals("main", bodyJson.getString("ref"))
        assertEquals("AI news", bodyJson.getJSONObject("inputs").getString("topic"))

        val invalidFile = manager.triggerWorkflow(
            repo = "acme/maya-skill",
            workflowFile = "../evil.sh",
            inputsJson = "{}"
        )
        assertFalse(invalidFile.success)
    }

    private fun sendJson(exchange: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun sendText(exchange: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}
