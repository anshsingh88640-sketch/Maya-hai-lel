package com.example.youtube.department

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

/**
 * Real YouTube creator production utilities:
 * - SRT & WebVTT subtitle generation and file export.
 * - Real on-device TextToSpeech WAV voiceover synthesis (via Android TTS `synthesizeToFile`).
 * - ISO-8601 `publishAt` validation for scheduled YouTube uploads.
 * - Honest local FFmpeg availability check (routes heavy rendering to GitHub Actions when absent).
 */
object YouTubeCreatorTools {

    fun splitScriptIntoCues(scriptText: String, wordsPerSec: Double = 2.6, minCueMs: Long = 1600L): List<SubtitleCue> {
        val cleaned = scriptText.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isBlank()) return emptyList()
        val sentences = cleaned
            .split(Regex("(?<=[.!?।\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val cues = mutableListOf<SubtitleCue>()
        var cursorMs = 0L
        for (sentence in sentences) {
            val chunks = sentence.chunked(72)
            for (chunk in chunks) {
                val words = chunk.split(" ").count { it.isNotBlank() }.coerceAtLeast(1)
                val durMs = ((words / wordsPerSec) * 1000.0).toLong().coerceAtLeast(minCueMs)
                cues.add(SubtitleCue(startMs = cursorMs, endMs = cursorMs + durMs, text = chunk.trim()))
                cursorMs += durMs + 120L
            }
        }
        return cues
    }

    fun generateSrt(cues: List<SubtitleCue>): String = buildString {
        cues.forEachIndexed { idx, cue ->
            appendLine(idx + 1)
            appendLine("${formatSrtTime(cue.startMs)} --> ${formatSrtTime(cue.endMs)}")
            appendLine(cue.text.trim())
            appendLine()
        }
    }.trimEnd() + if (cues.isNotEmpty()) "\n" else ""

    fun generateVtt(cues: List<SubtitleCue>): String = buildString {
        appendLine("WEBVTT")
        appendLine()
        cues.forEachIndexed { idx, cue ->
            appendLine(idx + 1)
            appendLine("${formatVttTime(cue.startMs)} --> ${formatVttTime(cue.endMs)}")
            appendLine(cue.text.trim())
            appendLine()
        }
    }.trimEnd() + "\n"

    fun saveSubtitleFile(outputDir: File, baseName: String, scriptText: String, format: String = "srt"): Result<File> =
        runCatching {
            val cues = splitScriptIntoCues(scriptText)
            if (cues.isEmpty()) error("Script text is empty — cannot generate subtitles.")
            val safeName = baseName.replace(Regex("[^A-Za-z0-9._\\-]"), "_").ifBlank { "captions" }
            val ext = if (format.equals("vtt", ignoreCase = true)) "vtt" else "srt"
            outputDir.mkdirs()
            val file = File(outputDir, "$safeName.$ext")
            val body = if (ext == "vtt") generateVtt(cues) else generateSrt(cues)
            file.writeText(body, Charsets.UTF_8)
            file
        }

    fun isValidIsoPublishAt(raw: String): Boolean {
        val cleaned = raw.trim()
        return cleaned.matches(Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?(?:Z|[+-]\d{2}:\d{2})$"""))
    }

    fun isLocalFfmpegAvailable(): Boolean = listOf(
        "/system/bin/ffmpeg",
        "/system/xbin/ffmpeg",
        "/data/data/com.termux/files/usr/bin/ffmpeg"
    ).any { runCatching { File(it).let { f -> f.exists() && f.canExecute() } }.getOrDefault(false) }

    /**
     * Synthesizes real on-device voiceover audio to a WAV file using Android `TextToSpeech`.
     * Returns failure honestly if TTS engine is unavailable (e.g., headless JVM without voice data).
     */
    suspend fun exportVoiceoverWav(
        context: Context,
        text: String,
        outputFile: File,
        locale: Locale = Locale("hi", "IN"),
        speechRate: Float = 1.0f,
        timeoutMs: Long = 20_000L
    ): Result<File> = withContext(Dispatchers.Main) {
        val cleanText = text.trim().take(3500)
        if (cleanText.isBlank()) return@withContext Result.failure(IllegalArgumentException("Voiceover script cannot be empty."))
        outputFile.parentFile?.mkdirs()

        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Result<File>> { cont ->
                var tts: TextToSpeech? = null
                val uttId = "maya_vo_${UUID.randomUUID()}"
                tts = TextToSpeech(context.applicationContext) { status ->
                    if (status != TextToSpeech.SUCCESS) {
                        runCatching { tts?.shutdown() }
                        if (cont.isActive) cont.resume(Result.failure(IllegalStateException("Android TTS engine unavailable (status=$status).")))
                        return@TextToSpeech
                    }
                    val engine = tts ?: return@TextToSpeech
                    val langRes = engine.setLanguage(locale)
                    if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                        engine.setLanguage(Locale.US)
                    }
                    engine.setSpeechRate(speechRate.coerceIn(0.6f, 1.6f))
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            runCatching { engine.shutdown() }
                            if (cont.isActive) {
                                if (outputFile.exists() && outputFile.length() > 0L) {
                                    cont.resume(Result.success(outputFile))
                                } else {
                                    cont.resume(Result.failure(IllegalStateException("TTS completed without writing audio bytes.")))
                                }
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            runCatching { engine.shutdown() }
                            if (cont.isActive) cont.resume(Result.failure(IllegalStateException("TTS synthesis failed.")))
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            runCatching { engine.shutdown() }
                            if (cont.isActive) cont.resume(Result.failure(IllegalStateException("TTS synthesis failed (code=$errorCode).")))
                        }
                    })
                    val queued = engine.synthesizeToFile(cleanText, Bundle(), outputFile, uttId)
                    if (queued != TextToSpeech.SUCCESS) {
                        runCatching { engine.shutdown() }
                        if (cont.isActive) cont.resume(Result.failure(IllegalStateException("TTS synthesizeToFile rejected request.")))
                    }
                }
                cont.invokeOnCancellation { runCatching { tts?.shutdown() } }
            }
        }
        result ?: Result.failure(IllegalStateException("Voiceover synthesis timed out after ${timeoutMs}ms."))
    }

    private fun formatSrtTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val millis = (ms % 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, millis)
    }

    private fun formatVttTime(ms: Long): String = formatSrtTime(ms).replace(',', '.')
}
