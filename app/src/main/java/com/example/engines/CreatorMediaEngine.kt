package com.example.engines

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.view.KeyEvent
import com.example.ai.GeminiRestClient
import com.example.model.MayaMood
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.util.Locale

/**
 * ENGINE 5: YouTube Creator, Roasting Studio & Mood Music (`CreatorMediaEngine`)
 * - Viral India Trends & YouTube Roast Script Studio (with Google Search Grounding + .docx/.txt export)
 * - YouTube Ad-Skipper & Downloads Cleaner
 * - Mood-Based Spotify/YouTube Music Launcher & Media Playback Controller
 */
class CreatorMediaEngine(
    private val context: Context,
    private val geminiRest: GeminiRestClient,
    private val docsEngine: DocsAndFilesEngine
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /**
     * Fetches live trending Indian controversies, viral reels, & cringe topics via Google Search Grounding,
     * writes 3-4 punchy YouTube roast intro hooks, savage one-liners, viral titles, tags,
     * and exports directly to .docx or .txt in Downloads/MayaAI/.
     */
    suspend fun generateRoastScriptAndExport(
        apiKey: String,
        topicOrAutoTrending: String = "",
        exportFormat: String = "docx"
    ): String {
        if (apiKey.isBlank()) {
            return "Add your Gemini API Key in Settings to fetch live Indian viral trends and generate Ansh's roast script!"
        }

        val focusPrompt = if (topicOrAutoTrending.isBlank() || topicOrAutoTrending.equals("trending", ignoreCase = true)) {
            "Find the hottest trending controversies, viral Instagram reels, and cringe internet topics in India today using Google Search."
        } else {
            "Research the latest viral buzz and context in India about: \"$topicOrAutoTrending\" using Google Search."
        }

        val fullPrompt = """
            You are Ansh's personal YouTube Comedy & Roasting Studio writer (CarryMinati / Triggered Insaan / Samay Raina sharp witty style — punchy Hinglish, hilarious, zero boring lectures, YouTube-safe).
            $focusPrompt

            Output a complete Creator Pack structured cleanly with:
            # TRENDING TOPICS SUMMARY
            - Top 3 viral/cringe hooks right now in India
            # 4 PUNCHY YOUTUBE INTRO HOOKS
            1. ...
            2. ...
            3. ...
            4. ...
            # SAVAGE ONE-LINERS & ROAST SCRIPT
            (Structured beat-by-beat Hinglish script ready for Ansh to record)
            # VIRAL TITLES (5 Options)
            # YOUTUBE TAGS & HASHTAGS
        """.trimIndent()

        val scriptText = geminiRest.generateText(
            apiKey = apiKey,
            prompt = fullPrompt,
            enableGoogleSearchGrounding = true
        ).getOrElse { return "Failed to generate roast studio script: ${it.message}" }

        val slug = (topicOrAutoTrending.ifBlank { "India_Trending_Roast" })
            .replace(Regex("[^a-zA-Z0-9_]"), "_")
            .take(28)
        val fileName = "Ansh_Roast_${slug}_${System.currentTimeMillis() % 10000}"

        val savedFile = if (exportFormat.equals("txt", ignoreCase = true)) {
            docsEngine.createTextFile(fileName, scriptText, isMarkdown = false)
        } else {
            docsEngine.createDocxFile(
                fileName = fileName,
                title = "Ansh YouTube Roast Studio — ${topicOrAutoTrending.ifBlank { "Trending India" }}",
                content = scriptText
            )
        }

        val preview = scriptText.lines().filter { it.isNotBlank() }.take(6).joinToString("\n")
        return "Roast script ready & exported to ${savedFile.absolutePath}!\n\n$preview"
    }

    /**
     * YouTube Ad-Skipper toggle / instant trigger + Downloads Cleaner via Accessibility.
     */
    fun skipYouTubeAdNow(): String {
        val acc = MayaAccessibilityService.instance
            ?: return "Enable Maya Accessibility Agent in Settings to skip YouTube ads."
        val skipped = acc.clickYouTubeSkipAdSafely(allowAdBodyClick = false)
        return if (skipped) "YouTube ad skipped!" else "No explicit Skip Ad button visible right now."
    }

    fun cleanYouTubeDownloads(deleteCount: Int = 1): String {
        val acc = MayaAccessibilityService.instance
            ?: return "Enable Maya Accessibility Agent to clean YouTube downloads."

        val opened = acc.openApp("youtube")
        if (opened.contains("not found", ignoreCase = true)) return opened

        CoroutineScope(Dispatchers.Main).launch {
            delay(1300)
            // Navigate to You / Library tab -> Downloads
            val tabYou = acc.clickUiElement("You")
            if (tabYou.startsWith("Element")) acc.clickUiElement("Library")
            delay(850)
            acc.clickUiElement("Downloads")
            delay(1100)
            repeat(deleteCount.coerceIn(1, 5)) {
                acc.clickUiElement("Action menu")
                delay(550)
                val del = acc.clickUiElement("Delete from downloads")
                if (del.startsWith("Element")) acc.clickUiElement("Delete")
                delay(650)
            }
        }
        return "Opening YouTube Downloads and cleaning $deleteCount downloaded video(s)."
    }

    /**
     * Mood-Based Music Launcher (Spotify / YouTube) tailored to Ansh's real-time mood.
     */
    fun playMoodMusic(
        mood: MayaMood,
        customQuery: String = "",
        platform: String = "spotify"
    ): String {
        val query = customQuery.ifBlank {
            when (mood) {
                MayaMood.SAD -> "Arijit Singh emotional lofi Hindi songs"
                MayaMood.HAPPY -> "Punjabi party upbeat Bollywood hits"
                MayaMood.ANGRY -> "Sidhu Moose Wala Seedhe Maut gym hype rap"
                MayaMood.JEALOUS, MayaMood.CARING -> "romantic Hindi acoustic chill songs"
                MayaMood.NEUTRAL -> "chill Hindi lofi indie coding beats"
            }
        }

        val encoded = URLEncoder.encode(query, "UTF-8")
        val useYouTube = platform.equals("youtube", ignoreCase = true)

        if (!useYouTube && isInstalled("com.spotify.music")) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$encoded")).apply {
                `package` = "com.spotify.music"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
            CoroutineScope(Dispatchers.Main).launch {
                delay(1600)
                MayaAccessibilityService.instance?.clickUiElement("play")
            }
            return "Playing '$query' on Spotify for your ${mood.label} vibe!"
        }

        return playYouTubeVideoAdFree(query)
    }

    /**
     * YouTube Ad-Free Auto-Play First Song/Video:
     * Opens YouTube search explicitly in `com.google.android.youtube`, then polls the live
     * Accessibility UI tree (with short timeout) via `waitAndAutoPlayFirstOrganicYouTubeVideo`
     * to trigger `ACTION_CLICK` on the first playable organic video while safely skipping ads.
     */
    fun playYouTubeVideoAdFree(query: String): String {
        val cleanQuery = query.trim().ifEmpty { "trending Hindi lofi songs" }
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val ytUrl = "https://www.youtube.com/results?search_query=$encoded"
        val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse(ytUrl)).apply {
            if (isInstalled("com.google.android.youtube")) {
                `package` = "com.google.android.youtube"
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(ytIntent) }.isSuccess
        if (!launched) {
            return "Could not launch YouTube search for '$cleanQuery'."
        }

        MayaAccessibilityService.youtubeAutoSkipAdsEnabled = true
        val acc = MayaAccessibilityService.instance
        if (acc == null) {
            return "YouTube search opened for '$cleanQuery'. Enable Maya Accessibility Service in Settings for automatic video play & ad skip."
        }
        acc.waitAndAutoPlayFirstOrganicYouTubeVideo(
            timeoutMs = 7000L,
            pollIntervalMs = 350L,
            allowAdBodyClick = false
        )
        return "YouTube par '$cleanQuery' chala rahi hoon — Sponsored ads skip karke first song auto-play ho raha hai!"
    }

    /**
     * Global Media Playback Transport Controls (Play, Pause, Next, Previous, Seek Forward/Back).
     */
    fun controlPlayback(command: String): String {
        val keyCode = when (command.trim().lowercase(Locale.ROOT)) {
            "play", "resume" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "stop" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip", "agla" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "pichla" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "forward", "seek_forward" -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            "rewind", "seek_back" -> KeyEvent.KEYCODE_MEDIA_REWIND
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return "Media transport command executed: ${command.uppercase(Locale.ROOT)}."
    }

    private fun isInstalled(pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
}
