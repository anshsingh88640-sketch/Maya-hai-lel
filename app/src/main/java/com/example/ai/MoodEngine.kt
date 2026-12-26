package com.example.ai

import com.example.model.MayaMood
import com.example.model.MayaPersona
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

enum class EmotionalState(val label: String) {
    NEUTRAL("Calm"),
    FRUSTRATION("Frustrated"),
    EXCITEMENT("Excited"),
    SADNESS("Low / Tired"),
    CONFUSION("Confused"),
    AFFECTION("Warm"),
    PROTECTIVE("Protective")
}

data class EmpathyReading(
    val probableState: EmotionalState,
    val legacyMood: MayaMood,
    val confidence: Float,
    val matchedCues: List<String>,
    val suggestedToneGuidance: String,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Upgraded local emotion & empathy state machine (`MoodEngine`).
 *
 * Design principles:
 * - Infers *probable* emotional tone from words + vocal energy — never claims certainty about emotions.
 * - Strictly avoids manipulative or guilt-inducing phrasing.
 * - Preserves all existing public signatures for backward compatibility.
 */
object MoodEngine {

    private val mummyKeywords = listOf(
        "mummy", "mummi", "maa", "mom", "mother", "aunty", "ammi", "mataji", "mamma"
    )

    private val attackOnAnshKeywords = listOf(
        "ansh is", "ansh idiot", "ansh stupid", "ansh dumb", "hate ansh", "ansh loser",
        "ansh bekar", "ansh pagal", "insult", "roast him", "bol raha tha", "bura bola",
        "criticize", "gali di", "troll"
    )

    private val jealousyKeywords = listOf(
        "another girl", "dusri ladki", "crush", "ex ", "my ex", "she is cute",
        "she is hot", "woh ladki", "ek ladki", "girlfriend", "pretty girl",
        "priya", "neha", "riya", "anjali", "simran", "date with"
    )

    private val confusionKeywords = listOf(
        "confused", "samajh nahi", "samjh nahi", "kya karu", "what should i do",
        "how does", "explain again", "error aa raha", "stuck", "blank", "samjhao", "doubt"
    )

    private val frustrationKeywords = listOf(
        "frustrated", "irritate", "dimag kharab", "pak gaya", "argh", "ugh",
        "not working", "baar baar", "fail ho raha", "bakwas", "annoying", "pissed", "gussa"
    )

    private val sadKeywords = listOf(
        "sad", "udaas", "lonely", "akela", "tired", "thak gaya", "stressed", "depressed",
        "hurt", "rona", "crying", "tension", "bura lag", "fail", "heartbreak", "anxious", "exhausted"
    )

    private val angryKeywords = listOf(
        "angry", "gussa", "furious", "annoying", "pissed", "hate", "stupid",
        "bakwas", "dimag kharab", "irritate", "fight"
    )

    private val happyKeywords = listOf(
        "happy", "awesome", "yay", "mast", "badiya", "great", "amazing", "love",
        "haha", "lol", "party", "won", "jeet", "excited", "shabash", "nice", "cool", "pass ho gaya"
    )

    private const val MAX_HISTORY = 24
    private val history = CopyOnWriteArrayList<EmpathyReading>()

    fun recentReadings(): List<EmpathyReading> = history.toList()

    fun mentionsMummy(textLower: String): Boolean =
        mummyKeywords.any { keyword ->
            Regex("\\b${Regex.escape(keyword)}\\b").containsMatchIn(textLower) ||
                textLower.contains(keyword)
        }

    fun detectsAttackOnAnsh(textLower: String): Boolean =
        attackOnAnshKeywords.any { textLower.contains(it) }

    fun analyzeEmpathy(
        transcript: String,
        activePersona: MayaPersona,
        voiceEnergyRms: Float = 0f,
        previousMood: MayaMood = MayaMood.NEUTRAL
    ): EmpathyReading {
        val lower = transcript.lowercase(Locale.ROOT).trim()
        val baseReading = when {
            lower.isEmpty() -> {
                if (voiceEnergyRms > 0.72f) {
                    EmpathyReading(
                        probableState = EmotionalState.EXCITEMENT,
                        legacyMood = MayaMood.HAPPY,
                        confidence = 0.45f,
                        matchedCues = listOf("high_voice_energy"),
                        suggestedToneGuidance = "Energy feels upbeat; keep response warm and natural without assuming."
                    )
                } else {
                    EmpathyReading(
                        probableState = EmotionalState.NEUTRAL,
                        legacyMood = previousMood,
                        confidence = 0.30f,
                        matchedCues = emptyList(),
                        suggestedToneGuidance = "Stay calm, warm, and conversational."
                    )
                }
            }
            mentionsMummy(lower) -> EmpathyReading(
                probableState = EmotionalState.AFFECTION,
                legacyMood = MayaMood.CARING,
                confidence = 0.85f,
                matchedCues = matchedTerms(lower, mummyKeywords),
                suggestedToneGuidance = "Show warm respect and genuine care."
            )
            detectsAttackOnAnsh(lower) -> EmpathyReading(
                probableState = EmotionalState.PROTECTIVE,
                legacyMood = MayaMood.ANGRY,
                confidence = 0.78f,
                matchedCues = matchedTerms(lower, attackOnAnshKeywords),
                suggestedToneGuidance = "Be supportive and reassuring, grounding the user calmly without escalating anger."
            )
            activePersona != MayaPersona.DOST && jealousyKeywords.any { lower.contains(it) } -> EmpathyReading(
                probableState = EmotionalState.AFFECTION,
                legacyMood = MayaMood.JEALOUS,
                confidence = 0.62f,
                matchedCues = matchedTerms(lower, jealousyKeywords),
                suggestedToneGuidance = "Keep it light, playful, and affectionate — never guilt-trip or manipulate."
            )
            sadKeywords.any { lower.contains(it) } -> EmpathyReading(
                probableState = EmotionalState.SADNESS,
                legacyMood = if (activePersona == MayaPersona.DOST) MayaMood.SAD else MayaMood.CARING,
                confidence = 0.72f,
                matchedCues = matchedTerms(lower, sadKeywords),
                suggestedToneGuidance = "Sound gently supportive; acknowledge it sounds tiring/tough without claiming certainty."
            )
            frustrationKeywords.any { lower.contains(it) } -> EmpathyReading(
                probableState = EmotionalState.FRUSTRATION,
                legacyMood = MayaMood.ANGRY,
                confidence = 0.68f,
                matchedCues = matchedTerms(lower, frustrationKeywords),
                suggestedToneGuidance = "Keep calm, practical, and solution-first; validate the hassle briefly."
            )
            confusionKeywords.any { lower.contains(it) } -> EmpathyReading(
                probableState = EmotionalState.CONFUSION,
                legacyMood = MayaMood.NEUTRAL,
                confidence = 0.65f,
                matchedCues = matchedTerms(lower, confusionKeywords),
                suggestedToneGuidance = "Break down the answer into simple, clear steps in natural Hinglish."
            )
            happyKeywords.any { lower.contains(it) } -> EmpathyReading(
                probableState = EmotionalState.EXCITEMENT,
                legacyMood = MayaMood.HAPPY,
                confidence = 0.74f,
                matchedCues = matchedTerms(lower, happyKeywords),
                suggestedToneGuidance = "Match the upbeat vibe with genuine warmth."
            )
            voiceEnergyRms > 0.65f && previousMood == MayaMood.NEUTRAL -> EmpathyReading(
                probableState = EmotionalState.EXCITEMENT,
                legacyMood = MayaMood.HAPPY,
                confidence = 0.48f,
                matchedCues = listOf("elevated_rms"),
                suggestedToneGuidance = "Energy seems lively; respond warmly."
            )
            else -> EmpathyReading(
                probableState = EmotionalState.NEUTRAL,
                legacyMood = MayaMood.NEUTRAL,
                confidence = 0.40f,
                matchedCues = emptyList(),
                suggestedToneGuidance = "Respond clearly, naturally, and concisely."
            )
        }

        // Optional VADER sentiment fusion when the bundled lexicon is loaded (never overrides
        // explicit Hinglish/Mummy/loyalty cues, only refines NEUTRAL readings and cue notes).
        val vader = if (VaderSentimentEngine.isLoaded()) VaderSentimentEngine.analyze(transcript) else null
        val reading = augmentWithVader(baseReading, vader, activePersona)

        history.add(reading)
        while (history.size > MAX_HISTORY) {
            history.removeAt(0)
        }
        return reading
    }

    fun detectMood(
        transcript: String,
        activePersona: MayaPersona,
        voiceEnergyRms: Float = 0f,
        previousMood: MayaMood = MayaMood.NEUTRAL
    ): MayaMood = analyzeEmpathy(transcript, activePersona, voiceEnergyRms, previousMood).legacyMood

    fun buildMoodTurnPrefix(mood: MayaMood, mentionsMummy: Boolean): String {
        if (mentionsMummy) {
            return "[SYSTEM EMOTION CUE: Mummy is mentioned — respond with utmost respect, sweetness, politeness, and care. Mood: CARING] "
        }
        val recent = history.lastOrNull()
        val stateNote = recent?.let { "Probable tone: ${it.probableState.label} (${it.suggestedToneGuidance}) " }.orEmpty()
        return when (mood) {
            MayaMood.NEUTRAL -> if (recent?.probableState == EmotionalState.CONFUSION) "[EMOTION CUE: $stateNote] " else ""
            MayaMood.HAPPY -> "[EMOTION CUE: ${stateNote.ifBlank { "Ansh sounds upbeat — match with cheerful, lively Aoede tone. " }}Mood: HAPPY] "
            MayaMood.SAD -> "[EMOTION CUE: ${stateNote.ifBlank { "Ansh may be tired/down — keep voice gentle and supportive. " }}Mood: SAD/CARING] "
            MayaMood.ANGRY -> "[EMOTION CUE: ${stateNote.ifBlank { "Keep calm, supportive, and grounded. " }}Mood: ANGRY] "
            MayaMood.JEALOUS -> "[EMOTION CUE: Light playful tone in Aoede voice — stay kind, never manipulative. Mood: JEALOUS] "
            MayaMood.CARING -> "[EMOTION CUE: ${stateNote.ifBlank { "Gentle, warm, soothing Aoede tone. " }}Mood: CARING] "
        }
    }

    private fun augmentWithVader(
        base: EmpathyReading,
        vader: SentimentReading?,
        persona: MayaPersona
    ): EmpathyReading {
        if (vader == null) return base
        val compound = vader.compound
        val cues = base.matchedCues.toMutableList()
        if (kotlin.math.abs(compound) >= 0.25f) {
            cues.add("vader:${String.format(Locale.US, "%+.2f", compound)}")
            vader.matchedPositive.firstOrNull()?.let { cues.add("pos:$it") }
            vader.matchedNegative.firstOrNull()?.let { cues.add("neg:$it") }
        }
        return when {
            base.probableState == EmotionalState.NEUTRAL && compound >= 0.45f -> base.copy(
                probableState = EmotionalState.EXCITEMENT,
                legacyMood = MayaMood.HAPPY,
                confidence = 0.55f,
                matchedCues = cues,
                suggestedToneGuidance = "Sentiment looks positive; match the upbeat vibe with genuine warmth."
            )
            base.probableState == EmotionalState.NEUTRAL && compound <= -0.45f -> base.copy(
                probableState = EmotionalState.SADNESS,
                legacyMood = if (persona == MayaPersona.DOST) MayaMood.SAD else MayaMood.CARING,
                confidence = 0.58f,
                matchedCues = cues,
                suggestedToneGuidance = "Sentiment looks low; sound gently supportive without claiming certainty."
            )
            else -> base.copy(matchedCues = cues)
        }
    }

    private fun matchedTerms(textLower: String, keywords: List<String>): List<String> =
        keywords.filter { textLower.contains(it) }.take(3)
}
