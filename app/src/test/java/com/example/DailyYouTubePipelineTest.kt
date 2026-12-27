package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.RemoteWorkerBridgeClient
import com.example.data.SecurePreferencesRepository
import com.example.youtube.DailyVideoMetadataGenerator
import com.example.youtube.GalleryVideoDownloader
import com.example.youtube.ReadyToUploadItem
import com.example.youtube.ReadyToUploadStore
import com.example.youtube.VideoPerformanceItem
import com.example.youtube.YouTubeAnalyticsSelfImprovementEngine
import com.example.youtube.YouTubeApiClient
import com.example.youtube.YouTubeChannelAnalytics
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
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DailyYouTubePipelineTest {

    private lateinit var context: Context
    private lateinit var prefsRepo: SecurePreferencesRepository
    private var mockServer: HttpServer? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val enc = context.getSharedPreferences("test_enc_daily_yt", Context.MODE_PRIVATE)
        enc.edit().clear().commit()
        context.getSharedPreferences("maya_ai_direct_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefsRepo = SecurePreferencesRepository(context, encryptedPrefsOverride = enc)
    }

    @After
    fun tearDown() {
        mockServer?.stop(0)
        mockServer = null
    }

    @Test
    fun analyticsAnalyzer_extractsHookTitleLengthEngagementAndCommentSignals() {
        val analytics = YouTubeChannelAnalytics(
            success = true,
            channelTitle = "Tech Maya",
            subscriberCount = 24000,
            viewCount = 900000,
            videoCount = 40,
            videos = listOf(
                VideoPerformanceItem(
                    videoId = "v1",
                    title = "Why 90% Fail With AI Shorts?",
                    viewCount = 120000,
                    likeCount = 8400,
                    commentCount = 600,
                    tags = listOf("ai shorts", "automation", "retention"),
                    publishedAt = "2026-12-20T00:00:00Z"
                ),
                VideoPerformanceItem(
                    videoId = "v2",
                    title = "Why Hooks Double Watch Time?",
                    viewCount = 85000,
                    likeCount = 6100,
                    commentCount = 420,
                    tags = listOf("hooks", "retention", "youtube"),
                    publishedAt = "2026-12-18T00:00:00Z"
                ),
                VideoPerformanceItem(
                    videoId = "v3",
                    title = "Basic Setup Overview",
                    viewCount = 12000,
                    likeCount = 300,
                    commentCount = 20,
                    tags = listOf("setup"),
                    publishedAt = "2026-12-10T00:00:00Z"
                )
            ),
            summaryMessage = "ok"
        )
        val comments = mapOf(
            "v1" to listOf("Great video! Can you make part 2 on editing pacing?", "Nice audio")
        )
        val insights = YouTubeAnalyticsSelfImprovementEngine.analyze(analytics, comments)
        assertEquals(3, insights.analyzedVideoCount)
        assertEquals("Curiosity Question Hook", insights.bestHookStyle)
        assertEquals("Why 90% Fail With AI Shorts?", insights.bestPerformingTitle)
        assertTrue(insights.topTopics.contains("retention"))
        assertTrue(insights.averageEngagementRatePercent > 5.0)
        assertTrue(insights.audienceSignals.any { it.contains("part 2") })

        val promptBlock = insights.toPromptFeedbackBlock()
        assertTrue(promptBlock.contains("Curiosity Question Hook"))
        assertTrue(promptBlock.contains("retention"))
        assertTrue(promptBlock.contains("part 2"))
    }

    @Test
    fun metadataGenerator_humanizesScriptAndProducesThreeTitlesSeoAndTags() = runBlocking {
        val cleaned = DailyVideoMetadataGenerator.humanizeText(
            "In today's fast-paced world, let us delve into this game-changer tip that will revolutionize your workflow."
        )
        assertFalse(cleaned.lowercase().contains("delve"))
        assertFalse(cleaned.lowercase().contains("game-changer"))
        assertFalse(cleaned.lowercase().contains("revolutionize"))

        val insights = YouTubeAnalyticsSelfImprovementEngine.analyze(
            YouTubeChannelAnalytics(
                success = true,
                channelTitle = "Tech Maya",
                topPerformingTopics = listOf("shorts", "hooks"),
                summaryMessage = "ok"
            )
        )
        val gen = DailyVideoMetadataGenerator(apiRouter = null)
        val plan = gen.generateDailyPlan(
            insights = insights,
            recentTitlesToAvoid = listOf("Old Video Title"),
            format = "shorts",
            language = "hinglish",
            workerEngine = "short_gpt",
            dateIso = "2026-12-26"
        )
        assertEquals("2026-12-26", plan.dateIso)
        assertEquals("9:16", plan.styleConfig.aspectRatio)
        assertEquals("short_gpt", plan.styleConfig.workerEngine)
        assertEquals("coqui_tts", plan.voiceConfig.engine)
        assertEquals(3, plan.titleOptions.size)
        assertTrue(plan.description.isNotBlank())
        assertTrue(plan.tags.isNotEmpty())
        assertTrue(plan.hashtags.all { it.startsWith("#") })
    }

    @Test
    fun youTubeClient_fetchesCommentsAndRemoteBridgePollsWithAutoUploadFalse() = runBlocking {
        val validKey = "AIzaSyDummyDailyPipelineKey0123456789"
        prefsRepo.saveGoogleCloudApiKey(validKey)

        val pollCount = AtomicInteger(0)
        var capturedDispatch: JSONObject? = null

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer = server
        val baseUrl = "http://127.0.0.1:${server.address.port}"

        server.createContext("/youtube/v3/commentThreads") { ex ->
            val body = """
                {
                  "items": [
                    { "snippet": { "topLevelComment": { "snippet": { "textDisplay": "Next video AI voice pe banao?" } } } }
                  ]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/dispatch") { ex ->
            capturedDispatch = JSONObject(ex.requestBody.readBytes().toString(StandardCharsets.UTF_8))
            val body = """{"job_id":"render_99","status":"QUEUED"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/jobs/render_99") { ex ->
            val n = pollCount.incrementAndGet()
            val body = if (n == 1) {
                """{"status":"RENDERING","progress":55,"stage":"Synthesizing Coqui TTS"}"""
            } else {
                """{"status":"COMPLETED","progress":100,"stage":"Done","download_url":"$baseUrl/files/out.mp4"}"""
            }.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        // 1. Fetch comments via single AIza key
        val yt = YouTubeApiClient(prefsRepo = prefsRepo, baseApiUrl = "$baseUrl/youtube/v3")
        val comments = yt.fetchVideoComments("vid1")
        assertEquals(1, comments.size)
        assertTrue(comments[0].contains("AI voice"))

        // 2. Submit daily render payload (auto_upload must be false!) & poll progress
        val insights = YouTubeAnalyticsSelfImprovementEngine.analyze(
            YouTubeChannelAnalytics(false, summaryMessage = "baseline")
        )
        val plan = DailyVideoMetadataGenerator(null).generateDailyPlan(
            insights = insights,
            dateIso = "2026-12-26"
        )
        val bridge = RemoteWorkerBridgeClient(prefsRepo = prefsRepo, allowLocalTestHost = true)
        assertTrue(bridge.saveWebhookUrl(baseUrl).isSuccess)

        val submit = bridge.submitDailyRenderJob(plan)
        assertTrue(submit.success)
        assertEquals("render_99", submit.jobId)
        assertEquals(false, capturedDispatch?.optBoolean("auto_upload", true))
        assertEquals("2026-12-26_video.mp4", capturedDispatch?.optString("output_filename"))
        assertTrue(capturedDispatch?.optJSONObject("voice_config")?.optString("engine") == "coqui_tts")

        val seenProgress = mutableListOf<Int>()
        val done = bridge.pollUntilComplete(
            jobId = "render_99",
            pollIntervalMs = 60L,
            maxPolls = 5
        ) { seenProgress.add(it.progressPercent) }
        assertTrue(done.isCompleted)
        assertEquals("$baseUrl/files/out.mp4", done.downloadUrl)
        assertEquals(listOf(55, 100), seenProgress)
    }

    @Test
    fun galleryDownloaderGuard_andReadyToUploadStoreRoundTrip() = runBlocking {
        // Filenames follow Movies/Maya/YYYY-MM-DD_video.mp4 convention
        assertEquals("2026-12-26_video.mp4", GalleryVideoDownloader.buildDailyFilename("2026-12-26"))

        // Production downloader rejects insecure http:// URL
        val downloader = GalleryVideoDownloader(context = context, allowLocalTestHost = false)
        val blocked = downloader.downloadAndSaveToGallery("http://insecure.example/video.mp4", "2026-12-26")
        assertFalse(blocked.success)

        // ReadyToUploadStore persists item, supports selecting title & deleting
        val store = ReadyToUploadStore(context)
        val item = ReadyToUploadItem(
            id = "test_item_1",
            dateIso = "2026-12-26",
            videoFileName = "2026-12-26_video.mp4",
            galleryUri = "content://media/external/video/media/42",
            relativePath = "Movies/Maya/2026-12-26_video.mp4",
            titleOptions = listOf("Title A", "Title B", "Title C"),
            selectedTitle = "Title A",
            description = "SEO description with CTA",
            tags = listOf("ai", "shorts"),
            hashtags = listOf("#ai", "#shorts"),
            humanizedScript = "Natural spoken script",
            engineUsed = "money_printer_turbo",
            insightsSummary = "Top hook: Question",
            monetizationNote = "Original commentary"
        )
        store.upsert(item)
        store.selectTitle("test_item_1", "Title B")

        val reloaded = ReadyToUploadStore(context)
        val saved = reloaded.items.value.firstOrNull { it.id == "test_item_1" }
        assertTrue(saved != null)
        assertEquals("Title B", saved?.selectedTitle)
        assertEquals("ai, shorts, #ai, #shorts", saved?.formattedTagsForCopy())

        reloaded.delete("test_item_1")
        assertTrue(reloaded.items.value.none { it.id == "test_item_1" })
    }
}
