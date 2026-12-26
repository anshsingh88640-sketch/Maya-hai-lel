package com.example.audio

import java.util.Locale

/**
 * One spoken chunk with delivery hints for natural human-like speech.
 */
data class SpeechCue(
    val text: String,
    val rate: Float,
    val pitch: Float,
    val pauseMsAfter: Long
)

/**
 * Natural speech cadence planner for Maya's on-device TTS fallback and cloud TTS preamble.
 *
 * Goal: make Maya sound like a real person instead of a flat robot reader.
 * It splits replies into short breath-sized phrases, adds micro-pauses at commas and
 * sentence ends, and varies rate/pitch slightly with punctuation and emotional tone.
 *
 * Pure Kotlin, zero external dependencies, safe to call from any thread.
 */
object NaturalSpeechCadence {

    private val fillerOnly = Regex("^(uh+|um+|hmm+|matlab|acha|achha|okay|ok)[,.! ]*$", RegexOption.IGNORE_CASE)

    /**
     * Breaks text into phrases at sentence enders, commas, semicolons and line breaks.
     */
    fun splitPhrases(raw: String): List<String> {
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        val parts = ArrayList<String>()
        val buf = StringBuilder()
        for ((idx, ch) in clean.withIndex()) {
            buf.append(ch)
            val next = clean.getOrNull(idx + 1)
            val isBoundary = when (ch) {
                '.', '!', '?', '।' -> next == null || next == ' ' || next == '"' || next == '\''
                ',', ';', '—', '\n' -> true
                else -> false
            }
            if (isBoundary) {
                val piece = buf.toString().trim()
                if (piece.isNotEmpty()) parts.add(piece)
                buf.clear()
            }
        }
        val tail = buf.toString().trim()
        if (tail.isNotEmpty()) parts.add(tail)
        return parts.filterNot { fillerOnly.matches(it) || it.isEmpty() }.take(12)
    }

    /**
     * Builds natural delivery cues for a reply.
     *
     * @param emotionTag optional `[BHAAV:...]` token or word (warm, caring, excited, sad, jealous, roast)
     */
    fun plan(raw: String, emotionTag: String = "WARM"): List<SpeechCue> {
        val phrases = splitPhrases(raw)
        if (phrases.isEmpty()) return emptyList()
        val tag = emotionTag.uppercase(Locale.ROOT)
        val baseRate = when {
            tag.contains("SAD") || tag.contains("CARING") -> 0.90f
            tag.contains("EXCITED") || tag.contains("ROAST") -> 1.06f
            tag.contains("JEALOUS") -> 1.01f
            else -> 0.97f
        }
        val basePitch = when {
            tag.contains("SAD") || tag.contains("CARING") -> 0.98f
            tag.contains("EXCITED") -> 1.10f
            tag.contains("SHY") || tag.contains("WARM") -> 1.05f
            tag.contains("JEALOUS") -> 1.03f
            else -> 1.02f
        }
        val cues = ArrayList<SpeechCue>(phrases.size)
        phrases.forEachIndexed { index, phrase ->
            val endsWithQuestion = phrase.endsWith("?")
            val endsWithExclaim = phrase.endsWith("!")
            val endsWithComma = phrase.endsWith(",") || phrase.endsWith(";") || phrase.endsWith("—")
            val isLast = index == phrases.lastIndex

            var rate = baseRate
            var pitch = basePitch
            var pause = 0L
            when {
                endsWithQuestion -> { pitch += 0.05f; pause = if (isLast) 140L else 260L }
                endsWithExclaim -> { rate += 0.04f; pitch += 0.04f; pause = if (isLast) 180L else 340L }
                endsWithComma -> { rate -= 0.02f; pause = 180L }
                isLast -> { rate -= 0.02f; pause = 120L }
                else -> { pause = 300L }
            }
            // Keep two consecutive cues from sounding mechanical or flat.
            if (index % 2 == 1) {
                rate -= 0.015f
                pitch -= 0.02f
            }
            if (isLast) {
                pitch -= 0.03f
            }
            cues.add(
                SpeechCue(
                    text = phrase.trimEnd(',', ';', '—').trim(),
                    rate = rate.coerceIn(0.80f, 1.18f),
                    pitch = pitch.coerceIn(0.88f, 1.22f),
                    pauseMsAfter = if (isLast) 0L else pause.coerceIn(120L, 420L)
                )
            )
        }
        return cues.filter { it.text.isNotBlank() }
    }
}
