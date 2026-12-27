package com.example.cloud

import com.example.ai.EmbeddedSkillPromptTemplates
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.youtube.DailyVideoPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

enum class RemoteWorkerTask(val id: String, val label: String) {
    PING("ping", "Worker Health Ping"),
    MONEY_PRINTER_TURBO("money_printer_turbo", "MoneyPrinterTurbo (Video Gen)"),
    SHORT_GPT("short_gpt", "ShortGPT (Shorts Automation)"),
    CLIPS_STUDIO("clips_studio", "clips-studio (Auto Clips & Edit)"),
    COQUI_TTS("coqui_tts", "Coqui TTS (Neural Voiceover)"),
    GITHUB_ACTIONS_DISPATCH("github_actions_dispatch", "GitHub Actions Workflow")
}

data class RemoteWorkerResponse(
    val success: Boolean,
    val httpCode: Int = 0,
    val jobId: String = "",
    val status: String = "",
    val artifactUrl: String = "",
    val message: String
)

data class RemoteJobStatusResponse(
    val success: Boolean,
    val jobId: String,
    val state: String, // QUEUED | RENDERING | COMPLETED | FAILED
    val progressPercent: Int,
    val stageMessage: String,
    val downloadUrl: String = "",
    val errorMessage: String = ""
) {
    val isTerminal: Boolean get() = state in setOf("COMPLETED", "SUCCEEDED", "DONE", "FAILED", "ERROR", "CANCELLED")
    val isCompleted: Boolean get() = state in setOf("COMPLETED", "SUCCEEDED", "DONE")
}

/**
 * Lightweight Remote Worker Bridge (`Colab Tesla T4 / ngrok / Gradio / FastAPI / GitHub Actions`).
 *
 * Strictly delegates all heavy media workloads (MoneyPrinterTurbo, ShortGPT, clips-studio,
 * Coqui TTS, FFmpeg rendering) off the Android device.
 *
 * Security invariants:
 * - Webhook URL stored encrypted in `SecurePreferencesRepository`.
 * - Enforces HTTPS-only URLs and rejects loopback/private/link-local SSRF targets
 *   (unit-test override flag allows local mock server only in tests).
 * - Redacts secrets from errors & responses. Never fakes success on failure.
 */
class RemoteWorkerBridgeClient(
    private val prefsRepo: SecurePreferencesRepository,
    private val client: OkHttpClient = defaultClient(),
    private val allowLocalTestHost: Boolean = false
) {
    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        fun validateWebhookUrl(rawUrl: String, allowLocalTestHost: Boolean = false): Result<String> {
            val clean = rawUrl.trim().trimEnd('/')
            if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Webhook URL is empty."))
            val uri = runCatching { URI(clean) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid webhook URL syntax."))
            val scheme = uri.scheme?.lowercase().orEmpty()
            if (scheme != "https" && !(allowLocalTestHost && scheme == "http")) {
                return Result.failure(IllegalArgumentException("Only HTTPS webhook URLs are allowed (e.g., https://xxxx.ngrok-free.app)."))
            }
            val host = uri.host?.lowercase().orEmpty()
            if (host.isBlank()) {
                return Result.failure(IllegalArgumentException("Webhook URL is missing a host."))
            }
            if (!allowLocalTestHost) {
                val isPrivateLiteral = host == "localhost" || host == "127.0.0.1" || host == "0.0.0.0" ||
                    host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")
                if (isPrivateLiteral) {
                    return Result.failure(IllegalArgumentException("Private/loopback webhook hosts are blocked."))
                }
                val resolved = runCatching { InetAddress.getByName(host) }.getOrNull()
                if (resolved != null && (resolved.isLoopbackAddress || resolved.isSiteLocalAddress || resolved.isLinkLocalAddress || resolved.isAnyLocalAddress)) {
                    return Result.failure(IllegalArgumentException("Resolved webhook IP is private/loopback (blocked)."))
                }
            }
            return Result.success(clean)
        }
    }

    fun getWebhookUrl(): String = prefsRepo.getRemoteWorkerWebhookUrl()

    fun saveWebhookUrl(rawUrl: String): Result<String> {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) {
            prefsRepo.saveRemoteWorkerWebhookUrl("")
            return Result.success("")
        }
        val validated = validateWebhookUrl(clean, allowLocalTestHost)
        if (validated.isFailure) return validated
        val ok = prefsRepo.saveRemoteWorkerWebhookUrl(validated.getOrThrow())
        return if (ok) validated else Result.failure(SecurityException("Encrypted vault unavailable — URL not saved."))
    }

    suspend fun pingWorker(overrideUrl: String? = null): RemoteWorkerResponse =
        dispatchTask(
            task = RemoteWorkerTask.PING,
            topic = "health_check",
            overrideUrl = overrideUrl
        )

    suspend fun dispatchTask(
        task: RemoteWorkerTask,
        topic: String,
        script: String = "",
        format: String = "shorts",
        language: String = "hinglish",
        channelTopTopics: List<String> = emptyList(),
        privacyStatus: String = "private",
        overrideUrl: String? = null
    ): RemoteWorkerResponse = withContext(Dispatchers.IO) {
        val rawUrl = (overrideUrl ?: getWebhookUrl()).trim()
        val validUrl = validateWebhookUrl(rawUrl, allowLocalTestHost).getOrElse { err ->
            return@withContext RemoteWorkerResponse(
                success = false,
                message = err.message ?: "Configure your Colab / GitHub Worker Webhook URL in Settings first."
            )
        }

        val endpoint = if (validUrl.endsWith("/health") || validUrl.endsWith("/dispatch") || validUrl.endsWith("/api/predict")) {
            validUrl
        } else if (task == RemoteWorkerTask.PING) {
            "$validUrl/health"
        } else {
            "$validUrl/dispatch"
        }

        val payload = JSONObject()
            .put("task", task.id)
            .put("topic", topic.trim())
            .put("format", format)
            .put("language", language)
            .put("privacy_status", if (privacyStatus == "public") "private" else privacyStatus)
            .put("channel_top_topics", JSONArray(channelTopTopics.take(5)))
            .put("script", script.take(8_000))
            .put(
                "system_prompt",
                if (task == RemoteWorkerTask.PING) "" else EmbeddedSkillPromptTemplates.buildCombinedVideoPipelinePrompt(
                    topic = topic,
                    format = format,
                    language = language,
                    channelTopTopics = channelTopTopics
                )
            )
            .put("source", "maya_android_lightweight")

        val req = if (task == RemoteWorkerTask.PING && endpoint.endsWith("/health")) {
            Request.Builder()
                .url(endpoint)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", "MayaAI-RemoteBridge/1.0")
                .build()
        } else {
            Request.Builder()
                .url(endpoint)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("User-Agent", "MayaAI-RemoteBridge/1.0")
                .build()
        }

        runCatching {
            client.newCall(req).execute().use { resp ->
                val rawBody = MayaWorkspaceManager.redactSecrets(resp.body?.string().orEmpty()).take(2_000)
                if (!resp.isSuccessful) {
                    return@withContext RemoteWorkerResponse(
                        success = false,
                        httpCode = resp.code,
                        message = "Remote worker returned HTTP ${resp.code}: ${rawBody.take(160).ifBlank { "check Colab/Actions status" }}"
                    )
                }
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                val jobId = json?.optString("job_id").orEmpty()
                val status = json?.optString("status").orEmpty().ifBlank { "ACCEPTED" }
                val artifact = json?.optString("artifact_url").orEmpty()
                RemoteWorkerResponse(
                    success = true,
                    httpCode = resp.code,
                    jobId = jobId,
                    status = status,
                    artifactUrl = artifact,
                    message = if (task == RemoteWorkerTask.PING) {
                        "Remote worker online ✓ (HTTP ${resp.code}, status=$status)"
                    } else {
                        "Dispatched ${task.label} to remote worker ✓ (job=${jobId.ifBlank { "queued" }}, status=$status)"
                    }
                )
            }
        }.getOrElse { err ->
            RemoteWorkerResponse(
                success = false,
                message = "Remote worker unreachable: ${MayaWorkspaceManager.redactSecrets(err.message ?: err.javaClass.simpleName)}"
            )
        }
    }

    /**
     * Submits a full Daily YouTube Content Pipeline render payload to the Colab T4 / GitHub worker.
     * STRICT RULE: `auto_upload` is ALWAYS `false` — user reviews & uploads manually from Gallery.
     */
    suspend fun submitDailyRenderJob(
        plan: DailyVideoPlan,
        overrideUrl: String? = null
    ): RemoteWorkerResponse = withContext(Dispatchers.IO) {
        val rawUrl = (overrideUrl ?: getWebhookUrl()).trim()
        val validUrl = validateWebhookUrl(rawUrl, allowLocalTestHost).getOrElse { err ->
            return@withContext RemoteWorkerResponse(
                success = false,
                message = err.message ?: "Configure your Colab / GitHub Worker Webhook URL in Settings first."
            )
        }
        val endpoint = if (validUrl.endsWith("/dispatch") || validUrl.endsWith("/api/predict")) validUrl else "$validUrl/dispatch"

        val payload = JSONObject()
            .put("task", plan.styleConfig.workerEngine)
            .put("plan_id", plan.id)
            .put("date", plan.dateIso)
            .put("topic", plan.topic)
            .put("format", plan.format)
            .put("language", plan.language)
            .put("humanized_script", plan.humanizedScript)
            .put("hook_3s", plan.hook3s)
            .put("voice_config", plan.voiceConfig.toJson())
            .put("video_style_config", plan.styleConfig.toJson())
            .put("aspect_ratio", plan.styleConfig.aspectRatio)
            .put("duration_target_seconds", plan.styleConfig.durationTargetSeconds)
            .put("title_options", JSONArray(plan.titleOptions))
            .put("output_filename", "${plan.dateIso}_video.mp4")
            .put("auto_upload", false)
            .put("source", "maya_daily_youtube_pipeline")

        val req = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("User-Agent", "MayaAI-DailyPipeline/1.0")
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                val rawBody = MayaWorkspaceManager.redactSecrets(resp.body?.string().orEmpty()).take(4_000)
                if (!resp.isSuccessful) {
                    return@withContext RemoteWorkerResponse(
                        success = false,
                        httpCode = resp.code,
                        message = "Worker render dispatch failed (HTTP ${resp.code}): ${rawBody.take(160)}"
                    )
                }
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                val jobId = json?.optString("job_id").orEmpty()
                val status = json?.optString("status").orEmpty().ifBlank { "QUEUED" }
                val artifactUrl = json?.optString("download_url").orEmpty()
                    .ifBlank { json?.optString("artifact_url").orEmpty() }
                RemoteWorkerResponse(
                    success = true,
                    httpCode = resp.code,
                    jobId = jobId,
                    status = status,
                    artifactUrl = artifactUrl,
                    message = "Render job submitted to remote worker (job=${jobId.ifBlank { "sync" }})"
                )
            }
        }.getOrElse { err ->
            RemoteWorkerResponse(
                success = false,
                message = "Could not reach remote worker: ${MayaWorkspaceManager.redactSecrets(err.message ?: err.javaClass.simpleName)}"
            )
        }
    }

    /**
     * Polls `GET /jobs/{jobId}` on the Colab T4 / GitHub worker for live progress & MP4 download URL.
     */
    suspend fun pollJobStatus(
        jobId: String,
        overrideUrl: String? = null
    ): RemoteJobStatusResponse = withContext(Dispatchers.IO) {
        val cleanId = jobId.trim()
        if (cleanId.isEmpty()) {
            return@withContext RemoteJobStatusResponse(
                success = false,
                jobId = "",
                state = "FAILED",
                progressPercent = 0,
                stageMessage = "Missing remote job ID.",
                errorMessage = "Missing remote job ID."
            )
        }
        val rawUrl = (overrideUrl ?: getWebhookUrl()).trim()
        val validUrl = validateWebhookUrl(rawUrl, allowLocalTestHost).getOrElse { err ->
            return@withContext RemoteJobStatusResponse(
                success = false,
                jobId = cleanId,
                state = "FAILED",
                progressPercent = 0,
                stageMessage = err.message ?: "Invalid worker URL.",
                errorMessage = err.message ?: "Invalid worker URL."
            )
        }
        val base = validUrl
            .removeSuffix("/dispatch")
            .removeSuffix("/health")
            .removeSuffix("/api/predict")
        val encodedId = URLEncoder.encode(cleanId, StandardCharsets.UTF_8.name())
        val req = Request.Builder()
            .url("$base/jobs/$encodedId")
            .get()
            .header("Accept", "application/json")
            .header("User-Agent", "MayaAI-DailyPipeline/1.0")
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                val rawBody = MayaWorkspaceManager.redactSecrets(resp.body?.string().orEmpty()).take(4_000)
                if (!resp.isSuccessful) {
                    return@withContext RemoteJobStatusResponse(
                        success = false,
                        jobId = cleanId,
                        state = "FAILED",
                        progressPercent = 0,
                        stageMessage = "Worker status error (HTTP ${resp.code})",
                        errorMessage = "HTTP ${resp.code}: ${rawBody.take(140)}"
                    )
                }
                val json = JSONObject(rawBody)
                val state = json.optString("status").ifBlank { "RENDERING" }.uppercase()
                val progress = json.optInt("progress", json.optInt("progress_percent", if (state == "COMPLETED") 100 else 10))
                    .coerceIn(0, 100)
                val stage = json.optString("stage").ifBlank { json.optString("message", "Rendering on remote GPU…") }
                val dlUrl = json.optString("download_url").ifBlank { json.optString("artifact_url") }
                val err = json.optString("error")
                RemoteJobStatusResponse(
                    success = state != "FAILED" && state != "ERROR",
                    jobId = cleanId,
                    state = state,
                    progressPercent = progress,
                    stageMessage = stage,
                    downloadUrl = dlUrl,
                    errorMessage = err
                )
            }
        }.getOrElse { err ->
            RemoteJobStatusResponse(
                success = false,
                jobId = cleanId,
                state = "FAILED",
                progressPercent = 0,
                stageMessage = "Polling error",
                errorMessage = MayaWorkspaceManager.redactSecrets(err.message ?: err.javaClass.simpleName)
            )
        }
    }

    suspend fun pollUntilComplete(
        jobId: String,
        overrideUrl: String? = null,
        pollIntervalMs: Long = 3_000L,
        maxPolls: Int = 120,
        onProgress: (RemoteJobStatusResponse) -> Unit = {}
    ): RemoteJobStatusResponse {
        var last = RemoteJobStatusResponse(
            success = false,
            jobId = jobId,
            state = "QUEUED",
            progressPercent = 0,
            stageMessage = "Waiting for remote worker…"
        )
        repeat(maxPolls.coerceAtLeast(1)) {
            val status = pollJobStatus(jobId = jobId, overrideUrl = overrideUrl)
            last = status
            onProgress(status)
            if (status.isTerminal) return status
            delay(pollIntervalMs.coerceAtLeast(50L))
        }
        return last.copy(
            success = false,
            state = "FAILED",
            errorMessage = "Timed out waiting for remote render job $jobId."
        )
    }
}
