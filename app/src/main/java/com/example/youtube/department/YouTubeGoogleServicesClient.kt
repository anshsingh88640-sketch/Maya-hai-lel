package com.example.youtube.department

import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Part 8: Modular Google Services Client for Maya's YouTube Department.
 * Integrates (strictly over HTTPS with encrypted OAuth token):
 * - YouTube Analytics API v2
 * - YouTube Reporting API v1
 * - YouTube Data API v3 CommentThreads
 * - Google Sheets API v4 (create & append report rows)
 * - Google Drive API v3 (list recent creator project files)
 *
 * Never fabricates analytics, revenue, or fake connected states.
 */
class YouTubeGoogleServicesClient(
    private val prefsRepo: SecurePreferencesRepository,
    private val client: OkHttpClient = defaultClient()
) {
    companion object {
        const val SLOT_OAUTH_ACCESS_TOKEN = "yt_oauth_access_token"
        const val SLOT_OAUTH_CLIENT_ID = "yt_oauth_client_id"
        const val SLOT_OAUTH_CLIENT_SECRET = "yt_oauth_client_secret"
        const val SLOT_DATA_API_KEY = "yt_data_api_key"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()

        private fun enc(v: String): String = URLEncoder.encode(v.trim(), StandardCharsets.UTF_8.name())
    }

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun token(): String = prefsRepo.getEncryptedCustomSecret(SLOT_OAUTH_ACCESS_TOKEN).trim()
    private fun apiKey(): String = prefsRepo.getEncryptedCustomSecret(SLOT_DATA_API_KEY).trim()

    suspend fun fetchAnalyticsLast28Days(): Result<List<YouTubeAnalyticsReportRow>> =
        withContext(Dispatchers.IO) {
            val tok = token()
            if (tok.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("OAuth 2.0 token required for YouTube Analytics API."))
            }
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val cal = Calendar.getInstance()
            val endDate = fmt.format(cal.time)
            cal.add(Calendar.DAY_OF_YEAR, -28)
            val startDate = fmt.format(cal.time)
            val url = "https://youtubeanalytics.googleapis.com/v2/reports" +
                "?ids=channel==MINE&startDate=$startDate&endDate=$endDate" +
                "&metrics=views,estimatedMinutesWatched,averageViewDuration,subscribersGained" +
                "&dimensions=day&sort=day"

            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $tok")
                    .header("Accept", "application/json")
                    .get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("YouTube Analytics HTTP ${resp.code} (check yt-analytics.readonly scope)")
                    val rows = JSONObject(resp.body?.string().orEmpty()).optJSONArray("rows") ?: JSONArray()
                    buildList {
                        for (i in 0 until rows.length()) {
                            val r = rows.getJSONArray(i)
                            add(
                                YouTubeAnalyticsReportRow(
                                    date = r.optString(0),
                                    views = r.optLong(1),
                                    estimatedMinutesWatched = r.optLong(2),
                                    averageViewDurationSec = r.optLong(3),
                                    subscribersGained = r.optLong(4)
                                )
                            )
                        }
                    }
                }
            }
        }

    suspend fun probeReportingApi(): GoogleServiceProbeResult = withContext(Dispatchers.IO) {
        val tok = token()
        if (tok.isEmpty()) {
            return@withContext GoogleServiceProbeResult("YouTube Reporting API", false, "OAuth token missing.")
        }
        runCatching {
            val req = Request.Builder()
                .url("https://youtubereporting.googleapis.com/v1/reportTypes?pageSize=5")
                .header("Authorization", "Bearer $tok")
                .get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    GoogleServiceProbeResult("YouTube Reporting API", false, "HTTP ${resp.code} — verify Reporting API & OAuth scope.")
                } else {
                    val count = JSONObject(resp.body?.string().orEmpty()).optJSONArray("reportTypes")?.length() ?: 0
                    GoogleServiceProbeResult("YouTube Reporting API", true, "Connected ✓ ($count report types available)")
                }
            }
        }.getOrElse {
            GoogleServiceProbeResult("YouTube Reporting API", false, it.message ?: "Network error")
        }
    }

    suspend fun fetchRecentVideoComments(videoId: String, maxResults: Int = 10): Result<List<YouTubeCommentItem>> =
        withContext(Dispatchers.IO) {
            val key = apiKey()
            val tok = token()
            if (key.isEmpty() && tok.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Save YouTube Data API Key or OAuth token first."))
            }
            val cleanId = videoId.trim()
            if (!cleanId.matches(Regex("^[A-Za-z0-9_\\-]{6,20}$"))) {
                return@withContext Result.failure(IllegalArgumentException("Enter a valid YouTube video ID."))
            }
            val url = buildString {
                append("https://www.googleapis.com/youtube/v3/commentThreads?part=snippet&maxResults=")
                append(maxResults.coerceIn(1, 25))
                append("&videoId=").append(enc(cleanId))
                if (tok.isEmpty()) append("&key=").append(enc(key))
            }
            runCatching {
                val req = Request.Builder().url(url).get()
                    .apply { if (tok.isNotEmpty()) header("Authorization", "Bearer $tok") }
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("CommentThreads HTTP ${resp.code}")
                    val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                    buildList {
                        for (i in 0 until items.length()) {
                            val top = items.getJSONObject(i)
                                .optJSONObject("snippet")
                                ?.optJSONObject("topLevelComment")
                                ?: continue
                            val sn = top.optJSONObject("snippet") ?: JSONObject()
                            add(
                                YouTubeCommentItem(
                                    commentId = top.optString("id"),
                                    authorName = sn.optString("authorDisplayName", "Viewer"),
                                    text = sn.optString("textOriginal", sn.optString("textDisplay", "")),
                                    likeCount = sn.optInt("likeCount", 0),
                                    publishedAt = sn.optString("publishedAt")
                                )
                            )
                        }
                    }
                }
            }
        }

    suspend fun createGoogleSheetReport(title: String, rows: List<List<String>>): Result<String> =
        withContext(Dispatchers.IO) {
            val tok = token()
            if (tok.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("OAuth token with spreadsheets scope required."))
            }
            runCatching {
                val body = JSONObject().put("properties", JSONObject().put("title", title.take(80)))
                val createReq = Request.Builder()
                    .url("https://sheets.googleapis.com/v4/spreadsheets")
                    .header("Authorization", "Bearer $tok")
                    .post(body.toString().toRequestBody(jsonMedia))
                    .build()
                val sheetId = client.newCall(createReq).execute().use { resp ->
                    if (!resp.isSuccessful) error("Sheets API HTTP ${resp.code} (enable Sheets API + scope)")
                    JSONObject(resp.body?.string().orEmpty()).optString("spreadsheetId")
                }
                if (sheetId.isBlank()) error("Missing spreadsheetId in Sheets response.")

                if (rows.isNotEmpty()) {
                    val valuesArr = JSONArray()
                    rows.forEach { r -> valuesArr.put(JSONArray(r)) }
                    val updateBody = JSONObject().put("values", valuesArr)
                    val updateReq = Request.Builder()
                        .url("https://sheets.googleapis.com/v4/spreadsheets/$sheetId/values/A1?valueInputOption=USER_ENTERED")
                        .header("Authorization", "Bearer $tok")
                        .put(updateBody.toString().toRequestBody(jsonMedia))
                        .build()
                    client.newCall(updateReq).execute().close()
                }
                "Created Google Sheet report: https://docs.google.com/spreadsheets/d/$sheetId"
            }
        }

    suspend fun probeGoogleDriveFiles(limit: Int = 5): GoogleServiceProbeResult = withContext(Dispatchers.IO) {
        val tok = token()
        if (tok.isEmpty()) {
            return@withContext GoogleServiceProbeResult("Google Drive API", false, "OAuth token missing.")
        }
        runCatching {
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files?pageSize=${limit.coerceIn(1, 10)}&fields=files(id,name,mimeType)")
                .header("Authorization", "Bearer $tok")
                .get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    GoogleServiceProbeResult("Google Drive API", false, "HTTP ${resp.code} — verify Drive API & OAuth scope.")
                } else {
                    val count = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")?.length() ?: 0
                    GoogleServiceProbeResult("Google Drive API", true, "Connected ✓ ($count files visible)")
                }
            }
        }.getOrElse {
            GoogleServiceProbeResult("Google Drive API", false, it.message ?: "Network error")
        }
    }

    /**
     * Creates a YouTube Reporting API v1 bulk report job (`POST /v1/jobs`).
     */
    suspend fun createReportingJob(
        reportTypeId: String,
        jobName: String = "Maya Analytics Job",
        baseUrl: String = "https://youtubereporting.googleapis.com"
    ): Result<String> = withContext(Dispatchers.IO) {
        val tok = token()
        if (tok.isEmpty()) return@withContext Result.failure(IllegalStateException("OAuth token required for Reporting API."))
        val body = JSONObject().put("reportTypeId", reportTypeId.trim()).put("name", jobName.take(80))
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/jobs")
                .header("Authorization", "Bearer $tok")
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Reporting job HTTP ${resp.code}")
                JSONObject(resp.body?.string().orEmpty()).optString("id").ifBlank { error("Missing job id") }
            }
        }
    }

    /**
     * Lists generated CSV report download URLs for a Reporting API job and downloads the latest CSV.
     */
    suspend fun downloadLatestReportingCsv(
        jobId: String,
        outputFile: java.io.File,
        baseUrl: String = "https://youtubereporting.googleapis.com"
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        val tok = token()
        if (tok.isEmpty()) return@withContext Result.failure(IllegalStateException("OAuth token required for Reporting CSV download."))
        runCatching {
            val listReq = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/jobs/${enc(jobId)}/reports")
                .header("Authorization", "Bearer $tok")
                .get().build()
            val downloadUrl = client.newCall(listReq).execute().use { resp ->
                if (!resp.isSuccessful) error("List reports HTTP ${resp.code}")
                val reports = JSONObject(resp.body?.string().orEmpty()).optJSONArray("reports") ?: JSONArray()
                if (reports.length() == 0) error("No generated reports available for job $jobId yet.")
                reports.getJSONObject(0).optString("downloadUrl").ifBlank { error("Missing downloadUrl in report metadata.") }
            }
            val dlReq = Request.Builder()
                .url(downloadUrl)
                .header("Authorization", "Bearer $tok")
                .get().build()
            client.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) error("Report CSV download HTTP ${resp.code}")
                outputFile.parentFile?.mkdirs()
                outputFile.writeBytes(resp.body?.bytes() ?: error("Empty CSV body."))
            }
            outputFile
        }
    }

    /**
     * Uploads a creator asset/report file to Google Drive v3 (`upload/drive/v3/files?uploadType=multipart`).
     * Requires `https://www.googleapis.com/auth/drive.file` OAuth scope.
     */
    suspend fun uploadFileToGoogleDrive(
        file: java.io.File,
        mimeType: String = "application/octet-stream",
        displayName: String = file.name,
        uploadBaseUrl: String = "https://www.googleapis.com"
    ): Result<String> = withContext(Dispatchers.IO) {
        val tok = token()
        if (tok.isEmpty()) return@withContext Result.failure(IllegalStateException("OAuth token with drive.file scope required."))
        if (!file.exists() || !file.canRead()) return@withContext Result.failure(IllegalArgumentException("Source file unreadable."))
        runCatching {
            val metadata = JSONObject().put("name", displayName.take(120)).toString()
            val body = okhttp3.MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metadata.toRequestBody(jsonMedia))
                .addPart(okhttp3.RequestBody.create(mimeType.toMediaType(), file))
                .build()
            val req = Request.Builder()
                .url("${uploadBaseUrl.trimEnd('/')}/upload/drive/v3/files?uploadType=multipart")
                .header("Authorization", "Bearer $tok")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Google Drive upload HTTP ${resp.code} (check drive.file scope)")
                val id = JSONObject(resp.body?.string().orEmpty()).optString("id")
                if (id.isBlank()) error("Drive upload missing file id.")
                id
            }
        }
    }
}
