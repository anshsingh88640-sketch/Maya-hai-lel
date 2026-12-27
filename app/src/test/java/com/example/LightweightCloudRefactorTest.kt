package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.EmbeddedSkillPromptTemplates
import com.example.ai.SkillPromptSource
import com.example.cloud.RemoteWorkerBridgeClient
import com.example.cloud.RemoteWorkerTask
import com.example.data.SecurePreferencesRepository
import com.example.engines.AgentSkillsRegistry
import com.example.youtube.YouTubeApiClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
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

/**
 * Verifies the lightweight cloud-assisted refactor:
 * 1. Single Google Cloud Console API Key validation (`AIza...`) & encrypted storage.
 * 2. YouTube Data API v3 channel performance fetch (titles, tags, views, likes, top topics).
 * 3. All 5 embedded agent & skill prompt templates registered & routable in AgentSkillsRegistry.
 * 4. RemoteWorkerBridgeClient HTTPS/SSRF guard + real JSON dispatch to Colab/GitHub worker webhook.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LightweightCloudRefactorTest {

    private lateinit var context: Context
    private lateinit var prefsRepo: SecurePreferencesRepository
    private var mockServer: HttpServer? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val mockEncryptedPrefs = context.getSharedPreferences("test_enc_lightweight_vault", Context.MODE_PRIVATE)
        mockEncryptedPrefs.edit().clear().commit()
        context.getSharedPreferences("maya_ai_direct_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefsRepo = SecurePreferencesRepository(context, encryptedPrefsOverride = mockEncryptedPrefs)
    }

    @After
    fun tearDown() {
        mockServer?.stop(0)
        mockServer = null
    }

    @Test
    fun singleGoogleCloudApiKey_validatesPrefixAndPersistsEncrypted() {
        // Reject non-AIza keys
        val bad = prefsRepo.saveGoogleCloudApiKey("sk-invalid-key-123456789012345")
        assertTrue(bad.isFailure)
        assertEquals("", prefsRepo.getGoogleCloudApiKey())

        // Reject too-short AIza string
        val tooShort = prefsRepo.saveGoogleCloudApiKey("AIzaShort")
        assertTrue(tooShort.isFailure)

        // Accept valid AIza Google Cloud Console API key
        val validKey = "AIzaSyDummyTestKeyForUnitTestsOnly012345"
        val good = prefsRepo.saveGoogleCloudApiKey(validKey)
        assertTrue(good.isSuccess)
        assertEquals(validKey, prefsRepo.getGoogleCloudApiKey())

        // Channel ID persists separately
        assertTrue(prefsRepo.saveYouTubeChannelId("@mayacreator"))
        assertEquals("@mayacreator", prefsRepo.getYouTubeChannelId())

        // Clearing removes the key
        val cleared = prefsRepo.saveGoogleCloudApiKey("")
        assertTrue(cleared.isSuccess)
        assertEquals("", prefsRepo.getGoogleCloudApiKey())
    }

    @Test
    fun youTubeSingleKey_fetchesVideoStatsTagsAndTopTopics() = runBlocking {
        val validKey = "AIzaSyDummyTestKeyForUnitTestsOnly012345"
        prefsRepo.saveGoogleCloudApiKey(validKey)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer = server
        val baseUrl = "http://127.0.0.1:${server.address.port}/youtube/v3"

        server.createContext("/youtube/v3/channels") { ex ->
            val body = """
                {
                  "items": [{
                    "snippet": { "title": "Maya Creator Hub" },
                    "statistics": { "subscriberCount": "12500", "viewCount": "450000", "videoCount": "28" },
                    "contentDetails": { "relatedPlaylists": { "uploads": "UU12345" } }
                  }]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/youtube/v3/playlistItems") { ex ->
            val body = """
                {
                  "items": [
                    { "contentDetails": { "videoId": "vid1" } },
                    { "contentDetails": { "videoId": "vid2" } }
                  ]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/youtube/v3/videos") { ex ->
            val body = """
                {
                  "items": [
                    {
                      "id": "vid1",
                      "snippet": { "title": "AI Shorts Automation Trick", "tags": ["ai", "shorts", "automation"], "publishedAt": "2026-12-01T00:00:00Z" },
                      "statistics": { "viewCount": "98000", "likeCount": "6200" }
                    },
                    {
                      "id": "vid2",
                      "snippet": { "title": "Fast AI Video Tips", "tags": ["ai", "youtube", "shorts"], "publishedAt": "2026-12-05T00:00:00Z" },
                      "statistics": { "viewCount": "42000", "likeCount": "2100" }
                    }
                  ]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val yt = YouTubeApiClient(prefsRepo = prefsRepo, baseApiUrl = baseUrl)
        val result = yt.fetchChannelVideoPerformance("@mayacreator")
        assertTrue(result.success)
        assertEquals("Maya Creator Hub", result.channelTitle)
        assertEquals(12500L, result.subscriberCount)
        assertEquals(2, result.videos.size)
        // Sorted descending by views
        assertEquals("AI Shorts Automation Trick", result.videos[0].title)
        assertEquals(98000L, result.videos[0].viewCount)
        assertEquals(6200L, result.videos[0].likeCount)
        assertTrue(result.topPerformingTopics.contains("ai"))
        assertTrue(result.topPerformingTopics.contains("shorts"))
    }

    @Test
    fun embeddedSkillPromptTemplates_allFiveRegisteredAndRoutable() {
        val sources = SkillPromptSource.entries.map { it.repoRef }.toSet()
        assertEquals(
            setOf(
                "ComposioHQ/awesome-claude-skills",
                "affaan-m/ECC",
                "aws-samples/sample-claude-code-agent-team",
                "blader/humanizer",
                "zhuyansen/awesome-claude-video-skills"
            ),
            sources
        )
        assertEquals(5, EmbeddedSkillPromptTemplates.allTemplates.size)

        // Registered inside AgentSkillsRegistry without duplicate IDs
        val allIds = AgentSkillsRegistry.builtInSkills.map { it.skillId }
        assertEquals(allIds.size, allIds.toSet().size)
        SkillPromptSource.entries.forEach { src ->
            assertTrue(allIds.contains("skill_embedded_${src.id}"))
        }

        // Combined pipeline prompt carries channel topics & private default
        val combined = EmbeddedSkillPromptTemplates.buildCombinedVideoPipelinePrompt(
            topic = "Android AI Automation",
            format = "shorts",
            language = "hinglish",
            channelTopTopics = listOf("ai", "shorts")
        )
        assertTrue(combined.contains("VERIFIED CHANNEL TOP TOPICS"))
        assertTrue(combined.contains("RESEARCHER"))
        assertTrue(combined.contains("privacy_status:\"private\""))
    }

    @Test
    fun remoteWorkerBridge_blocksInsecureUrlsAndDispatchesValidJob() = runBlocking {
        // Production guard blocks http:// and loopback/private SSRF targets
        assertTrue(RemoteWorkerBridgeClient.validateWebhookUrl("http://example.ngrok-free.app").isFailure)
        assertTrue(RemoteWorkerBridgeClient.validateWebhookUrl("https://127.0.0.1:8000").isFailure)
        assertTrue(RemoteWorkerBridgeClient.validateWebhookUrl("https://192.168.1.5").isFailure)
        assertTrue(RemoteWorkerBridgeClient.validateWebhookUrl("https://169.254.169.254").isFailure)
        assertTrue(RemoteWorkerBridgeClient.validateWebhookUrl("https://demo-worker.ngrok-free.app").isSuccess)

        var lastPayload: JSONObject? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer = server
        val baseUrl = "http://127.0.0.1:${server.address.port}"

        server.createContext("/health") { ex ->
            val body = """{"status":"READY","gpu":"Tesla T4"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/dispatch") { ex ->
            val raw = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            lastPayload = JSONObject(raw)
            val body = """{"job_id":"colab_job_42","status":"QUEUED"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val bridge = RemoteWorkerBridgeClient(prefsRepo = prefsRepo, allowLocalTestHost = true)
        assertTrue(bridge.saveWebhookUrl(baseUrl).isSuccess)
        assertEquals(baseUrl, bridge.getWebhookUrl())

        val ping = bridge.pingWorker()
        assertTrue(ping.success)
        assertEquals(200, ping.httpCode)
        assertEquals("READY", ping.status)

        val job = bridge.dispatchTask(
            task = RemoteWorkerTask.MONEY_PRINTER_TURBO,
            topic = "Top 3 Android Tips",
            format = "shorts",
            language = "hinglish",
            channelTopTopics = listOf("android", "ai"),
            privacyStatus = "public" // MUST be forced to private by guard
        )
        assertTrue(job.success)
        assertEquals("colab_job_42", job.jobId)
        assertEquals("money_printer_turbo", lastPayload?.optString("task"))
        assertEquals("private", lastPayload?.optString("privacy_status"))
        assertFalse(lastPayload?.optString("system_prompt").isNullOrBlank())
    }
}
