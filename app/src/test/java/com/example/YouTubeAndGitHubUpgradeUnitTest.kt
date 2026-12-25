package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.engines.AgentSkillsRegistry
import com.example.github.GitHubSkillManager
import com.example.youtube.YouTubeApiClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class YouTubeAndGitHubUpgradeUnitTest {

    private lateinit var context: Context
    private lateinit var prefsRepo: SecurePreferencesRepository
    private lateinit var memoryRepo: MayaMemoryRepository
    private lateinit var workspace: MayaWorkspaceManager
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    private var capturedDispatchBody: String = ""
    private var capturedYouTubeAuth: String = ""
    private var return401ForYouTube: Boolean = false

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val encOverride = context.getSharedPreferences("test_enc_yt_gh_${System.nanoTime()}", Context.MODE_PRIVATE)
        prefsRepo = SecurePreferencesRepository(context, encryptedPrefsOverride = encOverride)
        memoryRepo = MayaMemoryRepository(context)
        workspace = MayaWorkspaceManager(context)
        capturedDispatchBody = ""
        capturedYouTubeAuth = ""
        return401ForYouTube = false

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        // Mock YouTube Data API v3 endpoints
        server.createContext("/yt/channels") { ex ->
            capturedYouTubeAuth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            if (return401ForYouTube) {
                sendJson(ex, 401, JSONObject().put("error", JSONObject().put("message", "Invalid credentials")).toString())
                return@createContext
            }
            val body = JSONObject().put(
                "items",
                JSONArray().put(
                    JSONObject()
                        .put("snippet", JSONObject().put("title", "Ansh Tech Studio"))
                        .put(
                            "statistics",
                            JSONObject()
                                .put("subscriberCount", "12450")
                                .put("viewCount", "540320")
                                .put("videoCount", "87")
                        )
                        .put(
                            "contentDetails",
                            JSONObject().put("relatedPlaylists", JSONObject().put("uploads", "UU_UPLOADS_123"))
                        )
                )
            ).toString()
            sendJson(ex, 200, body)
        }
        server.createContext("/yt/playlistItems") { ex ->
            val body = JSONObject().put(
                "items",
                JSONArray()
                    .put(JSONObject().put("snippet", JSONObject().put("title", "AI Agents in 60 Seconds")))
                    .put(JSONObject().put("snippet", JSONObject().put("title", "Realme 11 5G Tips")))
            ).toString()
            sendJson(ex, 200, body)
        }

        // Mock GitHub Actions + Repos endpoints
        server.createContext("/gh/repos/ansh/maya-auto/actions/workflows/youtube-automation.yml/dispatches") { ex ->
            capturedDispatchBody = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(204, -1)
            ex.close()
        }
        server.createContext("/gh/repos/ansh/maya-auto/actions/workflows/youtube-automation.yml/runs") { ex ->
            val body = JSONObject().put(
                "workflow_runs",
                JSONArray().put(
                    JSONObject()
                        .put("status", "completed")
                        .put("conclusion", "success")
                        .put("run_number", 42)
                        .put("html_url", "https://github.com/ansh/maya-auto/actions/runs/42")
                )
            ).toString()
            sendJson(ex, 200, body)
        }
        server.createContext("/gh/user/repos") { ex ->
            val body = JSONArray()
                .put(
                    JSONObject()
                        .put("full_name", "ansh/maya-auto")
                        .put("description", "YouTube automation runner")
                        .put("private", true)
                        .put("default_branch", "main")
                )
                .put(
                    JSONObject()
                        .put("full_name", "ansh/maya-skills")
                        .put("description", "Custom agent skills")
                        .put("private", false)
                        .put("default_branch", "main")
                )
                .toString()
            sendJson(ex, 200, body)
        }

        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `YouTubeApiClient fetches private analytics caches summary and handles 401`() = runBlocking {
        val ytClient = YouTubeApiClient(
            prefsRepo = prefsRepo,
            baseApiUrl = "$baseUrl/yt",
            uploadBaseUrl = "$baseUrl/upload"
        )
        ytClient.saveCredentials("fake-api-key", "fake-client-id", "fake-oauth-token")

        val ok = ytClient.fetchChannelAnalytics()
        assertTrue(ok.success)
        assertEquals("Bearer fake-oauth-token", capturedYouTubeAuth)
        assertEquals("Ansh Tech Studio", ok.channelTitle)
        assertEquals(12450L, ok.subscriberCount)
        assertEquals(540320L, ok.viewCount)
        assertEquals(87L, ok.videoCount)
        assertTrue(ok.topRecentTitles.contains("AI Agents in 60 Seconds"))
        assertTrue(ytClient.getCachedAnalyticsSummary().contains("Ansh Tech Studio"))

        return401ForYouTube = true
        val unauthorized = ytClient.fetchChannelAnalytics()
        assertFalse(unauthorized.success)
        assertTrue(unauthorized.summaryMessage.contains("401"))
    }

    @Test
    fun `GitHubSkillManager triggers YouTube automation polls run status and lists repos`() = runBlocking {
        prefsRepo.saveGitHubActionsConfig(
            rawToken = "ghp_test_token_12345",
            owner = "ansh",
            repo = "maya-auto",
            workflowFile = "youtube-automation.yml"
        )
        val ghManager = GitHubSkillManager(
            prefsRepo = prefsRepo,
            memoryRepo = memoryRepo,
            workspace = workspace,
            baseApiUrl = "$baseUrl/gh"
        )

        val triggerRes = ghManager.triggerYouTubeAutomation(
            topic = "AI Tools 2026",
            format = "shorts",
            mode = "generate",
            privacyStatus = "private"
        )
        assertTrue(triggerRes.success)
        val payload = JSONObject(capturedDispatchBody)
        val inputs = payload.getJSONObject("inputs")
        assertEquals("AI Tools 2026", inputs.getString("topic"))
        assertEquals("shorts", inputs.getString("format"))
        assertEquals("generate", inputs.getString("mode"))
        assertEquals("private", inputs.getString("privacy_status"))

        val statusRes = ghManager.checkLatestWorkflowRunStatus()
        assertTrue(statusRes.success)
        assertEquals("completed", statusRes.status)
        assertEquals("success", statusRes.conclusion)
        assertTrue(statusRes.message.contains("complete ho gaya"))

        val reposRes = ghManager.listUserRepos(5)
        assertTrue(reposRes.isSuccess)
        val repos = reposRes.getOrThrow()
        assertEquals(2, repos.size)
        assertEquals("ansh/maya-auto", repos[0].fullName)
        assertTrue(repos[0].isPrivate)
    }

    @Test
    fun `GitHubSkillManager auto detects repo when default owner and repo are blank`() = runBlocking {
        prefsRepo.saveGitHubActionsConfig(
            rawToken = "ghp_auto_detect_token",
            owner = "",
            repo = "",
            workflowFile = "youtube-automation.yml"
        )
        val ghManager = GitHubSkillManager(
            prefsRepo = prefsRepo,
            memoryRepo = memoryRepo,
            workspace = workspace,
            baseApiUrl = "$baseUrl/gh"
        )

        val overrideList = ghManager.listUserRepos(limit = 5, overrideToken = "ghp_override_token")
        assertTrue(overrideList.isSuccess)
        assertEquals(2, overrideList.getOrThrow().size)

        val triggerRes = ghManager.triggerYouTubeAutomation(topic = "Auto Repo Test")
        assertTrue("Expected auto-detected repo trigger success, got: ${triggerRes.message}", triggerRes.success)
        assertEquals("ansh/maya-auto", triggerRes.repoFullName)

        val statusRes = ghManager.checkLatestWorkflowRunStatus()
        assertTrue(statusRes.success)
        assertEquals("completed", statusRes.status)
    }

    @Test
    fun `all newly added repo and smart reply skills validate and match prompts`() {
        val expectedIds = listOf(
            "skill_youtube_automation_agent",
            "skill_humanizer",
            "skill_temporal_workflows",
            "skill_superpowers_coding",
            "skill_whatsapp_insta_convo",
            "skill_prompt_engineering",
            "skill_security_owasp_guard",
            "skill_youtube_growth_analytics",
            "skill_voice_hinglish_companion"
        )
        val available = AgentSkillsRegistry.defaultAvailableComponents()
        expectedIds.forEach { id ->
            val spec = AgentSkillsRegistry.builtInSkills.firstOrNull { it.skillId == id }
            assertTrue("Missing skill: $id", spec != null)
            val report = AgentSkillsRegistry.validateSkill(spec!!, available)
            assertTrue("Skill $id invalid: ${report.notes}", report.isValid)
        }

        assertTrue(AgentSkillsRegistry.selectForPrompt("video bana lo ai trends").any { it.skillId == "skill_youtube_automation_agent" })
        assertTrue(AgentSkillsRegistry.selectForPrompt("humanize this caption").any { it.skillId == "skill_humanizer" })
        assertTrue(AgentSkillsRegistry.selectForPrompt("superpowers feature add test").any { it.skillId == "skill_superpowers_coding" })
        assertTrue(AgentSkillsRegistry.selectForPrompt("whatsapp instagram smart reply").any { it.skillId == "skill_whatsapp_insta_convo" })
    }

    private fun sendJson(ex: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
