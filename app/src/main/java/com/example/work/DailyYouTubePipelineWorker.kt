package com.example.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ai.ApiRouterManager
import com.example.cloud.RemoteWorkerBridgeClient
import com.example.data.SecurePreferencesRepository
import com.example.youtube.DailyVideoMetadataGenerator
import com.example.youtube.GalleryVideoDownloader
import com.example.youtube.ReadyToUploadItem
import com.example.youtube.ReadyToUploadStore
import com.example.youtube.YouTubeAnalyticsSelfImprovementEngine
import com.example.youtube.YouTubeApiClient
import java.util.concurrent.TimeUnit

/**
 * Scheduled Daily YouTube Content Pipeline background trigger (WorkManager).
 *
 * Strictly NO YouTube OAuth auto-upload:
 * 1. Fetches channel videos, stats & comments via single Google Cloud Console API Key (`AIza...`).
 * 2. Runs self-improvement analyzer + generates unique humanized daily plan & metadata.
 * 3. Sends JSON render payload (`auto_upload = false`) to Colab T4 / GitHub worker & polls status.
 * 4. Downloads finished MP4 into `Movies/Maya/YYYY-MM-DD_video.mp4` and saves metadata to Ready to Upload library.
 */
class DailyYouTubePipelineWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "maya_daily_youtube_pipeline"
        private const val PREFS_NAME = "maya_daily_yt_pipeline_prefs"
        private const val KEY_ENABLED = "daily_pipeline_enabled"
        private const val KEY_FORMAT = "daily_pipeline_format"
        private const val KEY_ENGINE = "daily_pipeline_engine"
        private const val KEY_LANG = "daily_pipeline_lang"

        fun isScheduled(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)

        fun setSchedule(
            context: Context,
            enabled: Boolean,
            format: String = "shorts",
            workerEngine: String = "money_printer_turbo",
            language: String = "hinglish"
        ) {
            val appCtx = context.applicationContext
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putString(KEY_FORMAT, format)
                .putString(KEY_ENGINE, workerEngine)
                .putString(KEY_LANG, language)
                .apply()

            val wm = WorkManager.getInstance(appCtx)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<DailyYouTubePipelineWorker>(24L, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setInitialDelay(15L, TimeUnit.MINUTES)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }
    }

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val format = prefs.getString(KEY_FORMAT, "shorts").orEmpty().ifBlank { "shorts" }
        val engine = prefs.getString(KEY_ENGINE, "money_printer_turbo").orEmpty().ifBlank { "money_printer_turbo" }
        val lang = prefs.getString(KEY_LANG, "hinglish").orEmpty().ifBlank { "hinglish" }

        val prefsRepo = SecurePreferencesRepository(applicationContext)
        val ytClient = YouTubeApiClient(prefsRepo)
        val apiRouter = ApiRouterManager(prefsRepo)
        val generator = DailyVideoMetadataGenerator(apiRouter)
        val workerBridge = RemoteWorkerBridgeClient(prefsRepo)
        val downloader = GalleryVideoDownloader(applicationContext)
        val store = ReadyToUploadStore(applicationContext)

        if (workerBridge.getWebhookUrl().isBlank()) return Result.success()

        // 1. Analytics + comments
        val channelId = prefsRepo.getYouTubeChannelId()
        val analytics = if (prefsRepo.getGoogleCloudApiKey().isNotBlank() && channelId.isNotBlank()) {
            ytClient.fetchChannelVideoPerformance(channelId, maxVideos = 10)
        } else {
            com.example.youtube.YouTubeChannelAnalytics(false, summaryMessage = "No channel key configured.")
        }
        val commentsMap = mutableMapOf<String, List<String>>()
        analytics.videos.take(3).forEach { v ->
            commentsMap[v.videoId] = ytClient.fetchVideoComments(v.videoId, maxResults = 8)
        }
        val insights = YouTubeAnalyticsSelfImprovementEngine.analyze(analytics, commentsMap)

        // 2. Daily unique humanized plan
        val plan = generator.generateDailyPlan(
            insights = insights,
            recentTitlesToAvoid = store.listRecentTitles(),
            format = format,
            language = lang,
            workerEngine = engine
        )

        // 3. Submit remote render job (auto_upload = false) & poll
        val dispatch = workerBridge.submitDailyRenderJob(plan)
        if (!dispatch.success) return Result.retry()

        var downloadUrl = dispatch.artifactUrl
        if (downloadUrl.isBlank() && dispatch.jobId.isNotBlank()) {
            val polled = workerBridge.pollUntilComplete(
                jobId = dispatch.jobId,
                pollIntervalMs = 5_000L,
                maxPolls = 90
            )
            if (!polled.isCompleted || polled.downloadUrl.isBlank()) return Result.retry()
            downloadUrl = polled.downloadUrl
        }
        if (downloadUrl.isBlank()) return Result.success()

        // 4. Download MP4 directly into Gallery (Movies/Maya/YYYY-MM-DD_video.mp4)
        val saved = downloader.downloadAndSaveToGallery(downloadUrl = downloadUrl, dateIso = plan.dateIso)
        store.upsert(
            ReadyToUploadItem(
                id = plan.id,
                dateIso = plan.dateIso,
                videoFileName = saved.displayName.ifBlank { "${plan.dateIso}_video.mp4" },
                galleryUri = saved.savedUriString,
                relativePath = saved.relativePath.ifBlank { "Movies/Maya/${plan.dateIso}_video.mp4" },
                titleOptions = plan.titleOptions,
                selectedTitle = plan.titleOptions.firstOrNull().orEmpty(),
                description = plan.description,
                tags = plan.tags,
                hashtags = plan.hashtags,
                humanizedScript = plan.humanizedScript,
                engineUsed = engine,
                insightsSummary = insights.summaryLine,
                monetizationNote = plan.monetizationSafetyNote,
                status = if (saved.success) "READY_TO_UPLOAD" else "PLAN_ONLY"
            )
        )
        return Result.success()
    }
}
