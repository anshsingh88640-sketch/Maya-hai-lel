package com.example.youtube

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.cloud.RemoteWorkerBridgeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class GallerySaveResult(
    val success: Boolean,
    val savedUriString: String = "",
    val displayName: String = "",
    val relativePath: String = "",
    val byteCount: Long = 0L,
    val message: String
)

/**
 * Gallery Video Downloader (`Movies/Maya/YYYY-MM-DD_video.mp4`).
 *
 * STRICT RULE:
 * - Zero YouTube OAuth auto-upload.
 * - Uses Android MediaStore API on API 29+ (zero broad storage permissions required)
 *   and falls back cleanly to public Movies/Maya on API 26–28.
 */
class GalleryVideoDownloader(
    private val context: Context,
    private val client: OkHttpClient = defaultClient(),
    private val allowLocalTestHost: Boolean = false
) {
    companion object {
        const val GALLERY_RELATIVE_PATH = "Movies/Maya"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        fun buildDailyFilename(dateIso: String, suffix: String = ""): String {
            val safeDate = dateIso.replace(Regex("[^0-9-]"), "").ifBlank { DailyVideoMetadataGenerator.todayIso() }
            val safeSuffix = suffix.replace(Regex("[^a-zA-Z0-9_-]"), "").take(20)
            return if (safeSuffix.isBlank()) "${safeDate}_video.mp4" else "${safeDate}_${safeSuffix}_video.mp4"
        }
    }

    suspend fun downloadAndSaveToGallery(
        downloadUrl: String,
        dateIso: String = DailyVideoMetadataGenerator.todayIso(),
        uniqueSuffix: String = "",
        onProgress: (percent: Int) -> Unit = {}
    ): GallerySaveResult = withContext(Dispatchers.IO) {
        val validUrl = RemoteWorkerBridgeClient.validateWebhookUrl(downloadUrl, allowLocalTestHost)
            .getOrElse { err ->
                return@withContext GallerySaveResult(
                    success = false,
                    message = "Blocked insecure/invalid video URL: ${err.message}"
                )
            }

        val fileName = buildDailyFilename(dateIso, uniqueSuffix)
        val req = Request.Builder()
            .url(validUrl)
            .get()
            .header("User-Agent", "MayaAI-GalleryDownloader/1.0")
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext GallerySaveResult(
                        success = false,
                        message = "Failed to download MP4 (HTTP ${resp.code})."
                    )
                }
                val body = resp.body ?: return@withContext GallerySaveResult(
                    success = false,
                    message = "Worker returned an empty MP4 stream."
                )
                val totalBytes = body.contentLength()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveViaMediaStore(
                        fileName = fileName,
                        totalBytes = totalBytes,
                        inputStream = body.byteStream(),
                        onProgress = onProgress
                    )
                } else {
                    saveViaLegacyMoviesDir(
                        fileName = fileName,
                        totalBytes = totalBytes,
                        inputStream = body.byteStream(),
                        onProgress = onProgress
                    )
                }
            }
        }.getOrElse { err ->
            GallerySaveResult(
                success = false,
                message = "MP4 download error: ${err.message ?: err.javaClass.simpleName}"
            )
        }
    }

    private fun saveViaMediaStore(
        fileName: String,
        totalBytes: Long,
        inputStream: java.io.InputStream,
        onProgress: (Int) -> Unit
    ): GallerySaveResult {
        val resolver = context.applicationContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Maya")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: return GallerySaveResult(
                success = false,
                message = "Could not create MediaStore entry in $GALLERY_RELATIVE_PATH."
            )

        var copied = 0L
        return try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("Could not open MediaStore output stream.")
            out.use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = inputStream.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    copied += read
                    if (totalBytes > 0L) {
                        onProgress(((copied * 100L) / totalBytes).toInt().coerceIn(0, 100))
                    }
                }
                output.flush()
            }
            if (copied <= 0L) {
                resolver.delete(uri, null, null)
                return GallerySaveResult(
                    success = false,
                    message = "Downloaded video file was empty (0 bytes)."
                )
            }
            val doneValues = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
            onProgress(100)
            GallerySaveResult(
                success = true,
                savedUriString = uri.toString(),
                displayName = fileName,
                relativePath = "$GALLERY_RELATIVE_PATH/$fileName",
                byteCount = copied,
                message = "Saved to Gallery ✓ $GALLERY_RELATIVE_PATH/$fileName (${copied / 1024} KB)"
            )
        } catch (err: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            GallerySaveResult(
                success = false,
                message = "MediaStore save failed: ${err.message ?: err.javaClass.simpleName}"
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun saveViaLegacyMoviesDir(
        fileName: String,
        totalBytes: Long,
        inputStream: java.io.InputStream,
        onProgress: (Int) -> Unit
    ): GallerySaveResult {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Maya")
        if (!dir.exists()) dir.mkdirs()
        val dest = File(dir, fileName)
        var copied = 0L
        return try {
            FileOutputStream(dest).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = inputStream.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    copied += read
                    if (totalBytes > 0L) {
                        onProgress(((copied * 100L) / totalBytes).toInt().coerceIn(0, 100))
                    }
                }
                output.flush()
            }
            if (copied <= 0L) {
                dest.delete()
                return GallerySaveResult(false, message = "Downloaded video file was empty (0 bytes).")
            }
            MediaScannerConnection.scanFile(
                context.applicationContext,
                arrayOf(dest.absolutePath),
                arrayOf("video/mp4"),
                null
            )
            onProgress(100)
            GallerySaveResult(
                success = true,
                savedUriString = dest.toURI().toString(),
                displayName = fileName,
                relativePath = "$GALLERY_RELATIVE_PATH/$fileName",
                byteCount = copied,
                message = "Saved to Gallery ✓ $GALLERY_RELATIVE_PATH/$fileName (${copied / 1024} KB)"
            )
        } catch (err: Exception) {
            runCatching { if (dest.exists()) dest.delete() }
            GallerySaveResult(false, message = "Gallery save failed: ${err.message ?: err.javaClass.simpleName}")
        }
    }
}
