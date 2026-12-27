package com.example.youtube

import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

data class VideoPerformanceItem(
    val videoId: String,
    val title: String,
    val viewCount: Long,
    val likeCount: Long,
    val tags: List<String>,
    val publishedAt: String,
    val commentCount: Long = 0L
)

data class YouTubeChannelAnalytics(
    val success: Boolean,
    val channelTitle: String = "",
    val subscriberCount: Long = 0L,
    val viewCount: Long = 0L,
    val videoCount: Long = 0L,
    val topRecentTitles: List<String> = emptyList(),
    val videos: List<VideoPerformanceItem> = emptyList(),
    val topPerformingTopics: List<String> = emptyList(),
    val summaryMessage: String
)

data class YouTubeUploadResult(
    val success: Boolean,
    val videoId: String = "",
    val videoUrl: String = "",
    val message: String
)

/**
 * Real YouTube Data API v3 Client (`YouTubeApiClient`).
 *
 * Security invariants:
 * - Reads `yt_data_api_key`, `yt_oauth_client_id`, and `yt_oauth_access_token` strictly from `EncryptedSharedPreferences`.
 * - Communicates strictly over HTTPS with `www.googleapis.com`.
 * - Never hardcodes or logs API keys / OAuth tokens.
 * - Zero mock analytics or fake upload successes — surfaces real HTTP status errors in Hinglish/English.
 */
class YouTubeApiClient(
    private val prefsRepo: SecurePreferencesRepository,
    private val baseApiUrl: String = DEFAULT_API_BASE_URL,
    private val uploadBaseUrl: String = DEFAULT_UPLOAD_BASE_URL,
    private val client: OkHttpClient = defaultClient()
) {
    companion object {
        const val DEFAULT_API_BASE_URL = "https://www.googleapis.com/youtube/v3"
        const val DEFAULT_UPLOAD_BASE_URL = "https://www.googleapis.com/upload/youtube/v3"

        const val SLOT_DATA_API_KEY = "yt_data_api_key"
        const val SLOT_OAUTH_CLIENT_ID = "yt_oauth_client_id"
        const val SLOT_OAUTH_ACCESS_TOKEN = "yt_oauth_access_token"
        const val SLOT_CACHED_ANALYTICS = "yt_last_analytics_summary"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        private fun encode(v: String): String =
            URLEncoder.encode(v.trim(), StandardCharsets.UTF_8.name())
    }

    private val apiRoot = baseApiUrl.trimEnd('/')
    private val uploadRoot = uploadBaseUrl.trimEnd('/')

    fun saveCredentials(dataApiKey: String, oauthClientId: String, oauthAccessToken: String) {
        prefsRepo.saveEncryptedCustomSecret(SLOT_DATA_API_KEY, dataApiKey.trim())
        prefsRepo.saveEncryptedCustomSecret(SLOT_OAUTH_CLIENT_ID, oauthClientId.trim())
        prefsRepo.saveEncryptedCustomSecret(SLOT_OAUTH_ACCESS_TOKEN, oauthAccessToken.trim())
    }

    fun getSavedDataApiKey(): String =
        prefsRepo.getGoogleCloudApiKey().ifBlank { prefsRepo.getEncryptedCustomSecret(SLOT_DATA_API_KEY) }
    fun getSavedOAuthClientId(): String = prefsRepo.getEncryptedCustomSecret(SLOT_OAUTH_CLIENT_ID)
    fun getSavedOAuthAccessToken(): String = prefsRepo.getEncryptedCustomSecret(SLOT_OAUTH_ACCESS_TOKEN)
    fun getCachedAnalyticsSummary(): String = prefsRepo.getEncryptedCustomSecret(SLOT_CACHED_ANALYTICS)

    /**
     * Single-key YouTube Data API v3 analytics fetcher:
     * Fetches channel stats + previous video titles, tags, view counts, and top-performing topics.
     * Uses the single Google Cloud Console API Key (starts with "AIza...") — supports channel ID ("UC...")
     * or handle ("@mychannel").
     */
    suspend fun fetchChannelVideoPerformance(
        channelIdOrHandle: String,
        overrideApiKey: String? = null,
        maxVideos: Int = 10
    ): YouTubeChannelAnalytics = withContext(Dispatchers.IO) {
        val apiKey = (overrideApiKey ?: getSavedDataApiKey()).trim()
        if (apiKey.isEmpty()) {
            return@withContext YouTubeChannelAnalytics(
                success = false,
                summaryMessage = "Settings mein apna Google Cloud Console API Key (AIza...) save karein."
            )
        }
        val target = channelIdOrHandle.trim().ifBlank { prefsRepo.getYouTubeChannelId().trim() }
        if (target.isEmpty()) {
            return@withContext fetchChannelAnalytics(overrideApiKey = apiKey)
        }
        val queryParam = if (target.startsWith("@")) "forHandle=${encode(target)}" else "id=${encode(target)}"
        val channelUrl = "$apiRoot/channels?part=snippet,statistics,contentDetails&$queryParam&key=${encode(apiKey)}"

        runCatching {
            val chReq = Request.Builder().url(channelUrl).get().header("Accept", "application/json").build()
            client.newCall(chReq).execute().use { chRes ->
                if (!chRes.isSuccessful) {
                    return@withContext YouTubeChannelAnalytics(false, summaryMessage = "YouTube Data API error (HTTP ${chRes.code}).")
                }
                val item = JSONObject(chRes.body?.string().orEmpty()).optJSONArray("items")?.optJSONObject(0)
                    ?: return@withContext YouTubeChannelAnalytics(false, summaryMessage = "Channel '$target' nahi mila.")
                val chTitle = item.optJSONObject("snippet")?.optString("title").orEmpty().ifBlank { target }
                val chStats = item.optJSONObject("statistics") ?: JSONObject()
                val subs = chStats.optString("subscriberCount").toLongOrNull() ?: 0L
                val totalViews = chStats.optString("viewCount").toLongOrNull() ?: 0L
                val totalVideos = chStats.optString("videoCount").toLongOrNull() ?: 0L
                val uploadsPlaylistId = item.optJSONObject("contentDetails")
                    ?.optJSONObject("relatedPlaylists")?.optString("uploads").orEmpty()

                val videoIds = if (uploadsPlaylistId.isNotBlank()) {
                    val plUrl = "$apiRoot/playlistItems?part=snippet,contentDetails&maxResults=${maxVideos.coerceIn(1, 25)}&playlistId=${encode(uploadsPlaylistId)}&key=${encode(apiKey)}"
                    client.newCall(Request.Builder().url(plUrl).get().build()).execute().use { plRes ->
                        if (plRes.isSuccessful) {
                            val arr = JSONObject(plRes.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                            (0 until arr.length()).mapNotNull { i ->
                                arr.optJSONObject(i)?.optJSONObject("contentDetails")?.optString("videoId")?.takeIf { it.isNotBlank() }
                            }
                        } else emptyList()
                    }
                } else emptyList()

                val videoItems = if (videoIds.isNotEmpty()) {
                    val vUrl = "$apiRoot/videos?part=snippet,statistics&id=${encode(videoIds.joinToString(","))}&key=${encode(apiKey)}"
                    client.newCall(Request.Builder().url(vUrl).get().build()).execute().use { vRes ->
                        if (vRes.isSuccessful) {
                            val arr = JSONObject(vRes.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                            (0 until arr.length()).mapNotNull { i ->
                                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                                val sn = o.optJSONObject("snippet") ?: JSONObject()
                                val st = o.optJSONObject("statistics") ?: JSONObject()
                                val tagsArr = sn.optJSONArray("tags") ?: JSONArray()
                                VideoPerformanceItem(
                                    videoId = o.optString("id"),
                                    title = sn.optString("title"),
                                    viewCount = st.optString("viewCount").toLongOrNull() ?: 0L,
                                    likeCount = st.optString("likeCount").toLongOrNull() ?: 0L,
                                    tags = (0 until tagsArr.length()).mapNotNull { t -> tagsArr.optString(t).takeIf { it.isNotBlank() } },
                                    publishedAt = sn.optString("publishedAt"),
                                    commentCount = st.optString("commentCount").toLongOrNull() ?: 0L
                                )
                            }.sortedByDescending { it.viewCount }
                        } else emptyList()
                    }
                } else emptyList()

                val topTopics = videoItems
                    .flatMap { v -> if (v.tags.isNotEmpty()) v.tags else listOf(v.title.take(40)) }
                    .groupingBy { it.lowercase(Locale.ROOT) }
                    .eachCount()
                    .entries.sortedByDescending { it.value }
                    .take(5)
                    .map { it.key }

                val summary = "$chTitle: ${String.format(Locale.US, "%,d", subs)} subs • ${String.format(Locale.US, "%,d", totalViews)} views • ${videoItems.size} videos analyzed."
                prefsRepo.saveEncryptedCustomSecret(SLOT_CACHED_ANALYTICS, summary.take(500))
                YouTubeChannelAnalytics(
                    success = true,
                    channelTitle = chTitle,
                    subscriberCount = subs,
                    viewCount = totalViews,
                    videoCount = totalVideos,
                    topRecentTitles = videoItems.take(5).map { it.title },
                    videos = videoItems,
                    topPerformingTopics = topTopics,
                    summaryMessage = "YouTube Data API v3 ✓ $summary"
                )
            }
        }.getOrElse { err ->
            YouTubeChannelAnalytics(false, summaryMessage = "YouTube Data API error: ${err.message ?: err.javaClass.simpleName}")
        }
    }

    /**
     * Fetches top audience comments for a video via YouTube Data API v3 (`commentThreads`)
     * using the single Google Cloud Console API Key (`AIza...`).
     * Gracefully returns emptyList() when comments are disabled (403) or unreachable.
     */
    suspend fun fetchVideoComments(
        videoId: String,
        overrideApiKey: String? = null,
        maxResults: Int = 10
    ): List<String> = withContext(Dispatchers.IO) {
        val cleanVideoId = videoId.trim()
        val apiKey = (overrideApiKey ?: getSavedDataApiKey()).trim()
        if (cleanVideoId.isEmpty() || apiKey.isEmpty()) return@withContext emptyList()

        val url = "$apiRoot/commentThreads?part=snippet&videoId=${encode(cleanVideoId)}" +
            "&order=relevance&maxResults=${maxResults.coerceIn(1, 20)}&textFormat=plainText&key=${encode(apiKey)}"

        runCatching {
            val req = Request.Builder().url(url).get().header("Accept", "application/json").build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("items") ?: return@withContext emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)
                        ?.optJSONObject("snippet")
                        ?.optJSONObject("topLevelComment")
                        ?.optJSONObject("snippet")
                        ?.optString("textDisplay")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?.take(220)
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches real YouTube channel statistics & recent uploads.
     * Uses OAuth Access Token for private `mine=true` analytics, or falls back to Data API Key if a channel ID is supplied.
     */
    suspend fun fetchChannelAnalytics(
        channelId: String = "",
        overrideAccessToken: String? = null,
        overrideApiKey: String? = null
    ): YouTubeChannelAnalytics = withContext(Dispatchers.IO) {
        val token = (overrideAccessToken ?: getSavedOAuthAccessToken()).trim()
        val apiKey = (overrideApiKey ?: getSavedDataApiKey()).trim()

        if (token.isEmpty() && apiKey.isEmpty()) {
            return@withContext YouTubeChannelAnalytics(
                success = false,
                summaryMessage = "Settings mein YouTube Data API Key ya OAuth Access Token save karein."
            )
        }

        val url = when {
            token.isNotEmpty() -> "$apiRoot/channels?part=snippet,statistics,contentDetails&mine=true"
            channelId.isNotBlank() -> "$apiRoot/channels?part=snippet,statistics,contentDetails&id=${encode(channelId)}&key=${encode(apiKey)}"
            else -> "$apiRoot/search?part=snippet&maxResults=3&q=youtube+automation&type=video&key=${encode(apiKey)}"
        }

        val req = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .header("User-Agent", "MayaAI-Android")
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .build()

        try {
            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val hint = when (res.code) {
                        401 -> "YouTube OAuth token expire/invalid hai (HTTP 401)."
                        403 -> "YouTube API quota khatam ya permission denied (HTTP 403)."
                        404 -> "Channel nahi mila (HTTP 404)."
                        else -> "YouTube API error (HTTP ${res.code})."
                    }
                    return@withContext YouTubeChannelAnalytics(success = false, summaryMessage = hint)
                }

                val json = runCatching { JSONObject(raw) }.getOrNull()
                    ?: return@withContext YouTubeChannelAnalytics(false, summaryMessage = "Invalid YouTube API response.")

                // Public API-key-only check path when no channelId / OAuth token is given
                if (token.isEmpty() && channelId.isBlank()) {
                    val items = json.optJSONArray("items") ?: JSONArray()
                    val titles = (0 until minOf(3, items.length())).mapNotNull { idx ->
                        items.optJSONObject(idx)?.optJSONObject("snippet")?.optString("title")?.takeIf { it.isNotBlank() }
                    }
                    val msg = "YouTube Data API Key connected ✓ Public research ready (${titles.size} sample results). Private channel stats & upload ke liye OAuth Access Token add karein."
                    return@withContext YouTubeChannelAnalytics(
                        success = true,
                        topRecentTitles = titles,
                        summaryMessage = msg
                    )
                }

                val item = json.optJSONArray("items")?.optJSONObject(0)
                    ?: return@withContext YouTubeChannelAnalytics(false, summaryMessage = "Is token/ID par koi YouTube channel nahi mila.")

                val title = item.optJSONObject("snippet")?.optString("title").orEmpty().ifBlank { "My Channel" }
                val stats = item.optJSONObject("statistics") ?: JSONObject()
                val subs = stats.optString("subscriberCount").toLongOrNull() ?: 0L
                val views = stats.optString("viewCount").toLongOrNull() ?: 0L
                val videos = stats.optString("videoCount").toLongOrNull() ?: 0L

                val uploadsPlaylistId = item.optJSONObject("contentDetails")
                    ?.optJSONObject("relatedPlaylists")
                    ?.optString("uploads")
                    .orEmpty()

                val recentTitles = if (uploadsPlaylistId.isNotBlank() && (token.isNotEmpty() || apiKey.isNotEmpty())) {
                    fetchRecentUploadTitles(uploadsPlaylistId, token, apiKey)
                } else emptyList()

                val summary = buildString {
                    append("$title: ")
                    append("${String.format(Locale.US, "%,d", subs)} subscribers, ")
                    append("${String.format(Locale.US, "%,d", views)} total views, ")
                    append("${String.format(Locale.US, "%,d", videos)} videos.")
                    if (recentTitles.isNotEmpty()) {
                        append(" Recent: ${recentTitles.take(3).joinToString(" | ")}.")
                    }
                }
                prefsRepo.saveEncryptedCustomSecret(SLOT_CACHED_ANALYTICS, summary.take(500))

                YouTubeChannelAnalytics(
                    success = true,
                    channelTitle = title,
                    subscriberCount = subs,
                    viewCount = views,
                    videoCount = videos,
                    topRecentTitles = recentTitles,
                    summaryMessage = "YouTube Connected ✓ $summary"
                )
            }
        } catch (_: SocketTimeoutException) {
            YouTubeChannelAnalytics(false, summaryMessage = "YouTube API timeout ho gaya — internet check karein.")
        } catch (_: IOException) {
            YouTubeChannelAnalytics(false, summaryMessage = "Offline ya YouTube API unreachable hai.")
        } catch (err: Exception) {
            YouTubeChannelAnalytics(false, summaryMessage = "YouTube API error: ${err.message ?: "unknown"}")
        }
    }

    /**
     * Real multipart upload to YouTube Data API v3 (`upload/youtube/v3/videos`).
     * Requires an authorized OAuth Access Token with `youtube.upload` scope.
     */
    suspend fun uploadVideoMultipart(
        videoFile: File,
        title: String,
        description: String,
        tags: List<String> = emptyList(),
        privacyStatus: String = "private",
        publishAtIso: String? = null,
        onProgress: ((percent: Int) -> Unit)? = null
    ): YouTubeUploadResult = withContext(Dispatchers.IO) {
        val token = getSavedOAuthAccessToken()
        if (token.isEmpty()) {
            return@withContext YouTubeUploadResult(
                success = false,
                message = "Video upload ke liye Settings mein YouTube OAuth Access Token (youtube.upload scope) save karein."
            )
        }
        if (!videoFile.exists() || !videoFile.canRead() || videoFile.length() == 0L) {
            return@withContext YouTubeUploadResult(false, message = "Video file missing ya unreadable hai.")
        }

        val cleanPublishAt = publishAtIso?.trim().orEmpty()
        if (cleanPublishAt.isNotEmpty() && !com.example.youtube.department.YouTubeCreatorTools.isValidIsoPublishAt(cleanPublishAt)) {
            return@withContext YouTubeUploadResult(false, message = "Invalid publishAt ISO-8601 timestamp (use e.g. 2026-12-30T12:00:00Z).")
        }

        // YouTube Data API v3 requires privacyStatus = "private" when scheduling via publishAt
        val allowedPrivacy = if (cleanPublishAt.isNotEmpty()) {
            "private"
        } else if (privacyStatus in setOf("private", "unlisted", "public")) {
            privacyStatus
        } else {
            "private"
        }
        val statusObj = JSONObject().put("privacyStatus", allowedPrivacy)
        if (cleanPublishAt.isNotEmpty()) statusObj.put("publishAt", cleanPublishAt)

        val metadata = JSONObject()
            .put(
                "snippet",
                JSONObject()
                    .put("title", title.trim().take(100).ifBlank { "Maya AI Video" })
                    .put("description", description.trim().take(4800))
                    .put("tags", JSONArray(tags.take(15)))
                    .put("categoryId", "28")
            )
            .put("status", statusObj)
            .toString()

        onProgress?.invoke(5)
        val totalLen = videoFile.length().coerceAtLeast(1L)
        val progressVideoBody = object : okhttp3.RequestBody() {
            override fun contentType() = "video/*".toMediaType()
            override fun contentLength() = totalLen
            override fun writeTo(sink: okio.BufferedSink) {
                var uploaded = 0L
                val buf = ByteArray(8192)
                var lastPct = 5
                videoFile.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        sink.write(buf, 0, read)
                        uploaded += read
                        val pct = (5 + ((uploaded * 90) / totalLen).toInt()).coerceIn(5, 95)
                        if (pct >= lastPct + 5 || pct == 95) {
                            lastPct = pct
                            onProgress?.invoke(pct)
                        }
                    }
                }
            }
        }

        val multipartBody = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadata.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .addPart(progressVideoBody)
            .build()

        val req = Request.Builder()
            .url("$uploadRoot/videos?uploadType=multipart&part=snippet,status")
            .post(multipartBody)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .header("User-Agent", "MayaAI-Android")
            .build()

        try {
            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext YouTubeUploadResult(
                        success = false,
                        message = "YouTube upload fail hua (HTTP ${res.code}). OAuth token scope check karein."
                    )
                }
                val id = runCatching { JSONObject(raw).optString("id") }.getOrDefault("")
                if (id.isBlank()) {
                    return@withContext YouTubeUploadResult(false, message = "Upload response mein video ID nahi mili.")
                }
                onProgress?.invoke(100)
                val url = "https://youtu.be/$id"
                YouTubeUploadResult(
                    success = true,
                    videoId = id,
                    videoUrl = url,
                    message = "Haan bhai, video YouTube ($allowedPrivacy) pe upload ho gaya! $url"
                )
            }
        } catch (_: SocketTimeoutException) {
            YouTubeUploadResult(false, message = "YouTube upload timeout ho gaya — connection check karein.")
        } catch (_: IOException) {
            YouTubeUploadResult(false, message = "Offline ya network issue — video upload nahi hua.")
        } catch (err: Exception) {
            YouTubeUploadResult(false, message = "YouTube upload error: ${err.message ?: "unknown"}")
        }
    }

    /**
     * Uploads a custom thumbnail image (JPEG/PNG, max 2 MB) to an existing YouTube video.
     */
    suspend fun uploadThumbnail(
        videoId: String,
        imageFile: File
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getSavedOAuthAccessToken()
            require(token.isNotEmpty()) { "YouTube OAuth Access Token required for thumbnail upload." }
            require(videoId.isNotBlank()) { "Video ID required." }
            require(imageFile.exists() && imageFile.isFile && imageFile.length() > 0L) { "Thumbnail image missing." }
            require(imageFile.length() <= 2L * 1024L * 1024L) { "Thumbnail exceeds YouTube 2 MB limit." }
            val mime = if (imageFile.extension.equals("png", ignoreCase = true)) "image/png" else "image/jpeg"
            val req = Request.Builder()
                .url("$uploadRoot/thumbnails/set?videoId=${encode(videoId)}&uploadType=media")
                .post(imageFile.asRequestBody(mime.toMediaType()))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("Thumbnail upload failed (HTTP ${res.code}).")
                "Thumbnail updated for video $videoId"
            }
        }
    }

    private fun fetchRecentUploadTitles(playlistId: String, token: String, apiKey: String): List<String> {
        val url = if (token.isNotEmpty()) {
            "$apiRoot/playlistItems?part=snippet&maxResults=5&playlistId=${encode(playlistId)}"
        } else {
            "$apiRoot/playlistItems?part=snippet&maxResults=5&playlistId=${encode(playlistId)}&key=${encode(apiKey)}"
        }
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .header("User-Agent", "MayaAI-Android")
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .build()
        return runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return emptyList()
                val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("items") ?: return emptyList()
                (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.optJSONObject("snippet")?.optString("title")?.takeIf { it.isNotBlank() }
                }
            }
        }.getOrDefault(emptyList())
    }
}
