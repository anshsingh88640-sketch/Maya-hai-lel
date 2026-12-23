package com.example.engines

import android.content.ClipboardManager
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import com.example.db.MayaMemoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

/**
 * JARVIS Autonomous Upgrade #3 — Clipboard & Screenshot Second Brain (`SecondBrainMonitor`):
 * - Passively indexes copied text/links (`ClipboardManager.OnPrimaryClipChangedListener`) and newly
 *   captured screenshots (`MediaStore.Images.Media` ContentObserver) with timestamps and auto-generated
 *   semantic tags into `MayaMemoryDb`'s `second_brain_entries` table.
 * - Strictly stopped whenever Maya is killed / Gaming Mode is active.
 */
class SecondBrainMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val memoryRepo: MayaMemoryRepository
) {
    companion object {
        private const val TAG = "SecondBrainMonitor"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var clipboardManager: ClipboardManager? = null
    private var isStarted = false

    @Volatile
    private var lastSavedClip: String = ""

    @Volatile
    private var lastSavedScreenshotId: Long = -1L

    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureLatestClipboardSafe()
    }

    private val screenshotObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            scope.launch(Dispatchers.IO) {
                captureLatestScreenshotMetadata()
            }
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true

        // 1. Register Clipboard listener
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboardManager = cm
            cm?.addPrimaryClipChangedListener(clipboardListener)
        }.onFailure { err ->
            Log.w(TAG, "Clipboard listener failed: ${err.message}")
        }

        // 2. Register MediaStore Screenshot ContentObserver
        runCatching {
            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                screenshotObserver
            )
        }.onFailure { err ->
            Log.w(TAG, "Screenshot observer failed: ${err.message}")
        }
        Log.i(TAG, "SecondBrainMonitor active (Clipboard + Screenshot auto-indexing).")
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        runCatching { clipboardManager?.removePrimaryClipChangedListener(clipboardListener) }
        runCatching { context.contentResolver.unregisterContentObserver(screenshotObserver) }
        clipboardManager = null
    }

    private fun captureLatestClipboardSafe() {
        runCatching {
            val cm = clipboardManager ?: return
            val clip = cm.primaryClip ?: return
            if (clip.itemCount <= 0) return

            // Respect Android 13+ EXTRA_IS_SENSITIVE flag so passwords/PINs are never logged
            val isSensitive = clip.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
            if (isSensitive) return

            val text = clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
            if (text.length < 4 || text.length > 2000) return
            if (text == lastSavedClip) return
            lastSavedClip = text

            val now = System.currentTimeMillis()
            val tags = buildAutoTags(text = text, isScreenshot = false, timestampMs = now)
            scope.launch(Dispatchers.IO) {
                runCatching {
                    memoryRepo.saveSecondBrainEntry(
                        entryType = "CLIPBOARD",
                        content = text,
                        uriString = extractFirstUrl(text),
                        tags = tags,
                        timestampMs = now
                    )
                    Log.d(TAG, "Second Brain saved clipboard (${tags}): ${text.take(60)}")
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Clipboard read skipped: ${err.message}")
        }
    }

    private suspend fun captureLatestScreenshotMetadata() {
        runCatching {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_ADDED
            )
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return
                val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val pathCol = cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                val dateCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)

                val id = if (idCol >= 0) cursor.getLong(idCol) else return
                if (id == lastSavedScreenshotId) return

                val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                val relPath = if (pathCol >= 0) cursor.getString(pathCol).orEmpty() else ""
                val combined = "$relPath $displayName".lowercase(Locale.ROOT)
                if (!combined.contains("screenshot") && !combined.contains("screen_shot")) return

                val dateAddedSec = if (dateCol >= 0) cursor.getLong(dateCol) else (System.currentTimeMillis() / 1000L)
                val timestampMs = if (dateAddedSec > 0L) dateAddedSec * 1000L else System.currentTimeMillis()
                // Only index fresh screenshots (within last 60 seconds)
                if (kotlin.math.abs(System.currentTimeMillis() - timestampMs) > 60_000L) return

                lastSavedScreenshotId = id
                val contentUri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                val tags = buildAutoTags(text = "$displayName $relPath", isScreenshot = true, timestampMs = timestampMs)
                memoryRepo.saveSecondBrainEntry(
                    entryType = "SCREENSHOT",
                    content = "Screenshot: ${displayName.ifBlank { "Captured image" }} (${relPath.ifBlank { "Pictures/Screenshots" }})",
                    uriString = contentUri.toString(),
                    tags = tags,
                    timestampMs = timestampMs
                )
                Log.d(TAG, "Second Brain indexed screenshot: $displayName [$tags]")
            }
        }
    }

    private fun buildAutoTags(text: String, isScreenshot: Boolean, timestampMs: Long): String {
        val lower = text.lowercase(Locale.ROOT)
        val tags = LinkedHashSet<String>()
        tags += if (isScreenshot) "screenshot" else "clipboard"

        val hour = Calendar.getInstance().apply { timeInMillis = timestampMs }.get(Calendar.HOUR_OF_DAY)
        tags += when (hour) {
            in 5..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..20 -> "evening"
            else -> "night"
        }

        if (lower.contains("http://") || lower.contains("https://") || lower.contains("www.")) tags += "link"
        if (lower.contains("youtu.be") || lower.contains("youtube.com")) tags += "youtube"
        if (lower.contains("instagram.com") || lower.contains("insta")) tags += "instagram"
        if (lower.contains("github.com")) tags += "github"
        if (lower.contains("whatsapp") || lower.contains("wa.me")) tags += "whatsapp"
        if (lower.contains("amazon") || lower.contains("flipkart") || lower.contains("myntra")) tags += "shopping"
        if (lower.contains("upi") || lower.contains("@ok") || lower.contains("paytm") || lower.contains("₹")) tags += "payment"
        if (lower.contains("function ") || lower.contains("class ") || lower.contains("import ") || lower.contains("{")) tags += "code"
        if (Regex("\\b\\d{4,6}\\b").containsMatchIn(lower) && lower.contains("otp")) tags += "otp"
        if (lower.contains("gmail") || lower.contains("@gmail.com")) tags += "email"

        return tags.joinToString(",")
    }

    private fun extractFirstUrl(text: String): String {
        val match = Regex("""https?://\S+""").find(text)
        return match?.value?.trimEnd('.', ',', ')', ']') ?: ""
    }
}
