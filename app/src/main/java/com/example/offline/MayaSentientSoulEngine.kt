package com.example.offline

import android.graphics.Color
import com.example.ai.MoodEngine
import com.example.model.MayaDisplayMood
import com.example.model.MayaMood
import com.example.model.MayaPersona
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Legacy compatibility projection for Room emotional memory tags while the core engine operates
 * on an unlimited Continuous Multi-Dimensional Emotion & Nuance Vector (`ContinuousEmotionVector`).
 */
enum class UserEmotionState(val displayName: String) {
    TIRED_EXHAUSTED("Tired & Exhausted"),
    SAD_LOW("Sad / Low"),
    STRESSED_YOUTUBE("Stressed (YouTube / Editing)"),
    ANGRY_FRUSTRATED("Angry / Frustrated"),
    HAPPY_EXCITED("Happy & Excited"),
    ROMANTIC_FLIRTY("Romantic / Flirty"),
    PLAYFUL_TEASING("Playful / Teasing"),
    QUIET_LONELY("Quiet / Lonely")
}

/**
 * Unlimited Continuous Multi-Dimensional Emotion & Nuance Vector (`ContinuousEmotionVector`):
 * Simultaneously tracks 9 organic human emotional axes (`0.0f` to `1.0f`) with natural momentum
 * across conversation turns — replacing rigid discrete mood buckets with fluid human feelings.
 */
data class ContinuousEmotionVector(
    val affection: Float = 0.76f,
    val playfulness: Float = 0.42f,
    val cuteJealousy: Float = 0.04f,
    val deepCare: Float = 0.64f,
    val shyness: Float = 0.28f,
    val pride: Float = 0.34f,
    val worry: Float = 0.10f,
    val tirednessEmpathy: Float = 0.10f,
    val excitement: Float = 0.38f
) {
    fun clamped(): ContinuousEmotionVector = ContinuousEmotionVector(
        affection = affection.coerceIn(0f, 1f),
        playfulness = playfulness.coerceIn(0f, 1f),
        cuteJealousy = cuteJealousy.coerceIn(0f, 1f),
        deepCare = deepCare.coerceIn(0f, 1f),
        shyness = shyness.coerceIn(0f, 1f),
        pride = pride.coerceIn(0f, 1f),
        worry = worry.coerceIn(0f, 1f),
        tirednessEmpathy = tirednessEmpathy.coerceIn(0f, 1f),
        excitement = excitement.coerceIn(0f, 1f)
    )

    /**
     * Smoothly blends previous emotional momentum with newly sensed cues (no abrupt robotic jumps).
     */
    fun blendToward(target: ContinuousEmotionVector, alpha: Float = 0.65f): ContinuousEmotionVector {
        val a = alpha.coerceIn(0.15f, 1f)
        val keep = 1f - a
        return ContinuousEmotionVector(
            affection = affection * keep + target.affection * a,
            playfulness = playfulness * keep + target.playfulness * a,
            cuteJealousy = cuteJealousy * keep + target.cuteJealousy * a,
            deepCare = deepCare * keep + target.deepCare * a,
            shyness = shyness * keep + target.shyness * a,
            pride = pride * keep + target.pride * a,
            worry = worry * keep + target.worry * a,
            tirednessEmpathy = tirednessEmpathy * keep + target.tirednessEmpathy * a,
            excitement = excitement * keep + target.excitement * a
        ).clamped()
    }

    /**
     * Dynamically composes an unlimited human nuance label from the top blended dimensions.
     */
    fun dominantNuanceLabel(): String {
        val ranked = listOf(
            "Affectionate" to affection,
            "Playful" to playfulness,
            "Cute Jealous" to cuteJealousy,
            "Deeply Caring" to deepCare,
            "Shy & Blushing" to shyness,
            "Proud" to pride,
            "Protective & Worried" to worry,
            "Soft & Comforting" to tirednessEmpathy,
            "Bright & Excited" to excitement
        ).sortedByDescending { it.second }

        val first = ranked[0]
        val second = ranked[1]
        return when {
            cuteJealousy >= 0.56f && affection >= 0.55f -> "Lovingly Possessive & Pouting"
            cuteJealousy >= 0.52f -> "Cute Jealous & Teasing"
            (worry >= 0.54f || tirednessEmpathy >= 0.54f) && deepCare >= 0.60f -> "Softly Comforting & Protective"
            pride >= 0.65f && excitement >= 0.55f -> "Warmly Proud & Delighted"
            shyness >= 0.62f && affection >= 0.65f -> "Bashful, Blushing & Adoring"
            playfulness >= 0.65f && affection >= 0.60f -> "Playfully Teasing & Warm"
            second.second >= 0.48f -> "${first.first} & ${second.first}"
            else -> first.first
        }
    }

    /**
     * Synthesizes continuous, micro-expressive 3D VRM blendshapes directly from all 9 axes:
     * micro-smiles, subtle brow tension, cheek blush intensity, organic head tilt, and puppy-eye gaze.
     */
    fun toVrmEmotionProfile(): VrmEmotionProfile {
        val joy = ((excitement * 0.58f) + (pride * 0.34f) + (affection * 0.32f) + (playfulness * 0.28f) -
            (cuteJealousy * 0.55f) - (worry * 0.35f) - (tirednessEmpathy * 0.25f)).coerceIn(0f, 1f)
        val sorrow = ((worry * 0.55f) + (tirednessEmpathy * 0.52f) + (cuteJealousy * 0.14f) -
            (excitement * 0.40f)).coerceIn(0f, 0.85f)
        val angry = ((cuteJealousy * 0.72f) + (playfulness * 0.08f) - (deepCare * 0.15f)).coerceIn(0f, 0.82f)
        val funWeight = ((playfulness * 0.65f) + (excitement * 0.45f) + (pride * 0.25f) -
            (worry * 0.35f)).coerceIn(0f, 1f)
        val blush = ((shyness * 0.68f) + (affection * 0.45f) + (cuteJealousy * 0.42f) +
            (pride * 0.18f)).coerceIn(0.18f, 1f)
        val headTiltDeg = ((deepCare * 8.5f) + (shyness * 7.5f) + (tirednessEmpathy * 5.0f) -
            (cuteJealousy * 13.5f) - (playfulness * 5.5f)).coerceIn(-14f, 14f)
        val puppyEye = ((deepCare * 0.46f) + (worry * 0.42f) + (tirednessEmpathy * 0.40f) +
            (shyness * 0.35f) + (cuteJealousy * 0.25f)).coerceIn(0.12f, 0.98f)

        return VrmEmotionProfile(
            joy = joy,
            sorrow = sorrow,
            angry = angry,
            funWeight = funWeight,
            blush = blush,
            headTiltDeg = headTiltDeg,
            puppyEye = puppyEye
        )
    }

    fun toDisplayMood(): MayaDisplayMood = when {
        cuteJealousy >= 0.50f -> MayaDisplayMood.ANNOYED
        worry >= 0.48f || tirednessEmpathy >= 0.48f || (deepCare >= 0.78f && excitement < 0.45f) -> MayaDisplayMood.CARING
        excitement >= 0.58f || pride >= 0.62f || playfulness >= 0.68f -> MayaDisplayMood.HAPPY
        else -> MayaDisplayMood.WARM
    }

    fun toMappedBhaav(): MayaBhaavTag = when {
        cuteJealousy >= 0.50f -> MayaBhaavTag.JEALOUS
        tirednessEmpathy >= 0.58f || worry >= 0.60f -> MayaBhaavTag.SAD_EMPATHY
        deepCare >= 0.74f && excitement < 0.48f -> MayaBhaavTag.CARING
        shyness >= 0.62f -> MayaBhaavTag.SHY_BLUSH
        playfulness >= 0.70f && affection < 0.75f -> MayaBhaavTag.ROAST
        excitement >= 0.58f || pride >= 0.62f -> MayaBhaavTag.EXCITED
        else -> MayaBhaavTag.WARM
    }

    /**
     * Generates a seamless 7-stop continuous RGB rainbow palette (`List<Int>`) that shifts
     * fluidly with all 9 emotional axes for `MayaEdgeOverlayService`!
     */
    fun toRainbowGlowColors(): List<Int> {
        val warmBase = intArrayOf(
            Color.parseColor("#FF5FA2"),
            Color.parseColor("#FF8A65"),
            Color.parseColor("#FFD180"),
            Color.parseColor("#FF80AB"),
            Color.parseColor("#64FFDA"),
            Color.parseColor("#B388FF")
        )
        val happyBase = intArrayOf(
            Color.parseColor("#FFD600"),
            Color.parseColor("#00E676"),
            Color.parseColor("#00E5FF"),
            Color.parseColor("#4D6BFF"),
            Color.parseColor("#FF4081"),
            Color.parseColor("#FFAB00")
        )
        val caringBase = intArrayOf(
            Color.parseColor("#64FFDA"),
            Color.parseColor("#40C4FF"),
            Color.parseColor("#B388FF"),
            Color.parseColor("#F48FB1"),
            Color.parseColor("#80DEEA"),
            Color.parseColor("#7C4DFF")
        )
        val jealousBase = intArrayOf(
            Color.parseColor("#FF1744"),
            Color.parseColor("#FF6D00"),
            Color.parseColor("#FF4081"),
            Color.parseColor("#D500F9"),
            Color.parseColor("#FF5252"),
            Color.parseColor("#FF9100")
        )

        val wWarm = (affection * 0.9f + shyness * 0.7f + 0.15f)
        val wHappy = (excitement * 1.1f + pride * 0.95f + playfulness * 0.75f)
        val wCaring = (deepCare * 0.85f + worry * 1.15f + tirednessEmpathy * 1.15f)
        val wJealous = (cuteJealousy * 2.4f)
        val total = (wWarm + wHappy + wCaring + wJealous).coerceAtLeast(0.01f)

        val blended = MutableList(7) { 0 }
        for (i in 0 until 6) {
            val r = ((Color.red(warmBase[i]) * wWarm +
                Color.red(happyBase[i]) * wHappy +
                Color.red(caringBase[i]) * wCaring +
                Color.red(jealousBase[i]) * wJealous) / total).roundToInt().coerceIn(0, 255)
            val g = ((Color.green(warmBase[i]) * wWarm +
                Color.green(happyBase[i]) * wHappy +
                Color.green(caringBase[i]) * wCaring +
                Color.green(jealousBase[i]) * wJealous) / total).roundToInt().coerceIn(0, 255)
            val b = ((Color.blue(warmBase[i]) * wWarm +
                Color.blue(happyBase[i]) * wHappy +
                Color.blue(caringBase[i]) * wCaring +
                Color.blue(jealousBase[i]) * wJealous) / total).roundToInt().coerceIn(0, 255)
            blended[i] = Color.rgb(r, g, b)
        }
        blended[6] = blended[0] // Seamless 360-degree sweep loop
        return blended
    }

    fun toPromptSummary(): String {
        fun pct(v: Float) = "${(v * 100f).roundToInt()}%"
        return "Nuance='${dominantNuanceLabel()}' [Affection=${pct(affection)}, DeepCare=${pct(deepCare)}, " +
            "Playfulness=${pct(playfulness)}, CuteJealousy=${pct(cuteJealousy)}, Shyness=${pct(shyness)}, " +
            "Pride=${pct(pride)}, Worry=${pct(worry)}, TirednessEmpathy=${pct(tirednessEmpathy)}, Excitement=${pct(excitement)}]"
    }
}

/**
 * Live `[BHAAV:...]` emotion tags emitted at the start of Gemini dynamic replies,
 * seamlessly bridged with `ContinuousEmotionVector` for real-time 3D VRM micro-expressions,
 * Aoede voice tone, the main screen Mood Pill, and continuous Rainbow Edge Glow shifts.
 */
enum class MayaBhaavTag(
    val tagToken: String,
    val displayName: String,
    val mappedMood: MayaMood,
    val displayMood: MayaDisplayMood,
    val aoedeDeliveryCue: String,
    val vrmProfile: VrmEmotionProfile
) {
    WARM(
        tagToken = "[BHAAV:WARM]",
        displayName = "Warm • All good",
        mappedMood = MayaMood.NEUTRAL,
        displayMood = MayaDisplayMood.WARM,
        aoedeDeliveryCue = "Speak softly, lovingly, and warmly like a close companion smiling gently at Ansh.",
        vrmProfile = MayaDisplayMood.WARM.vrmProfile
    ),
    CARING(
        tagToken = "[BHAAV:CARING]",
        displayName = "Caring • Tumhare saath hoon",
        mappedMood = MayaMood.CARING,
        displayMood = MayaDisplayMood.CARING,
        aoedeDeliveryCue = "Speak gently, softly, with heartfelt warmth and soothing care.",
        vrmProfile = MayaDisplayMood.CARING.vrmProfile
    ),
    SHY_BLUSH(
        tagToken = "[BHAAV:SHY_BLUSH]",
        displayName = "Warm • Blushing",
        mappedMood = MayaMood.HAPPY,
        displayMood = MayaDisplayMood.WARM,
        aoedeDeliveryCue = "Speak sweetly with a bashful, warm, tender blushing smile.",
        vrmProfile = VrmEmotionProfile(
            joy = 0.58f,
            sorrow = 0f,
            angry = 0f,
            funWeight = 0.48f,
            blush = 0.95f,
            headTiltDeg = 12.0f,
            puppyEye = 0.75f
        )
    ),
    JEALOUS(
        tagToken = "[BHAAV:JEALOUS]",
        displayName = "Annoyed • Give a sec...",
        mappedMood = MayaMood.JEALOUS,
        displayMood = MayaDisplayMood.ANNOYED,
        aoedeDeliveryCue = "Speak with cute, loving pouting jealousy and playful possessive nakhra.",
        vrmProfile = MayaDisplayMood.ANNOYED.vrmProfile
    ),
    EXCITED(
        tagToken = "[BHAAV:EXCITED]",
        displayName = "Happy • Dil khush hai",
        mappedMood = MayaMood.HAPPY,
        displayMood = MayaDisplayMood.HAPPY,
        aoedeDeliveryCue = "Speak with bright, bubbly, energetic excitement and lively joy.",
        vrmProfile = MayaDisplayMood.HAPPY.vrmProfile
    ),
    SAD_EMPATHY(
        tagToken = "[BHAAV:SAD_EMPATHY]",
        displayName = "Caring • Tumhare saath hoon",
        mappedMood = MayaMood.SAD,
        displayMood = MayaDisplayMood.CARING,
        aoedeDeliveryCue = "Speak very softly, tenderly, and empathetically as if sitting close to comfort Ansh.",
        vrmProfile = VrmEmotionProfile(
            joy = 0.08f,
            sorrow = 0.65f,
            angry = 0f,
            funWeight = 0f,
            blush = 0.34f,
            headTiltDeg = 11.5f,
            puppyEye = 0.92f
        )
    ),
    ROAST(
        tagToken = "[BHAAV:ROAST]",
        displayName = "Happy • Playful",
        mappedMood = MayaMood.HAPPY,
        displayMood = MayaDisplayMood.HAPPY,
        aoedeDeliveryCue = "Speak with witty, cheeky, confident comedic timing and lively Hinglish banter.",
        vrmProfile = VrmEmotionProfile(
            joy = 0.56f,
            sorrow = 0f,
            angry = 0.18f,
            funWeight = 0.92f,
            blush = 0.38f,
            headTiltDeg = -8.5f,
            puppyEye = 0.18f
        )
    );

    companion object {
        private val tagRegex = Regex("""\[BHAAV\s*:\s*([A-Z_]+)\s*]""", RegexOption.IGNORE_CASE)

        fun parseAndStrip(rawReply: String, fallback: MayaBhaavTag): Pair<MayaBhaavTag, String> {
            val match = tagRegex.find(rawReply)
            val parsedTag = match?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)?.let { key ->
                entries.firstOrNull { it.name == key }
                    ?: when {
                        key.contains("WARM") || key.contains("LOVE") || key.contains("AFFECT") -> WARM
                        key.contains("SHY") || key.contains("BLUSH") || key.contains("ROMANTIC") -> SHY_BLUSH
                        key.contains("JEALOUS") || key.contains("POUT") || key.contains("ANNOY") -> JEALOUS
                        key.contains("EXCITED") || key.contains("HAPPY") || key.contains("JOY") || key.contains("PROUD") -> EXCITED
                        key.contains("SAD") || key.contains("EMPATHY") || key.contains("WORRY") -> SAD_EMPATHY
                        key.contains("ROAST") || key.contains("TEAS") || key.contains("PLAY") -> ROAST
                        else -> CARING
                    }
            } ?: fallback
            val cleaned = rawReply.replace(tagRegex, "").trim()
            return parsedTag to cleaned
        }
    }
}

/**
 * Real-time 3D VRM facial expression + cheek blush + head tilt + puppy-eye gaze profile.
 */
data class VrmEmotionProfile(
    val joy: Float = 0.42f,
    val sorrow: Float = 0f,
    val angry: Float = 0f,
    val funWeight: Float = 0.34f,
    val blush: Float = 0.56f,
    val headTiltDeg: Float = 7.0f,
    val puppyEye: Float = 0.46f
)

data class SentientSoulAnalysis(
    val userEmotion: UserEmotionState,
    val suggestedBhaav: MayaBhaavTag,
    val emotionVector: ContinuousEmotionVector,
    val nuanceSummary: String,
    val vrmProfile: VrmEmotionProfile,
    val rainbowGlowColors: List<Int>,
    val timeOfDayLabel: String,
    val mentionsMummy: Boolean,
    val attackOnAnsh: Boolean,
    val memoryJournalCategory: String?,
    val memoryJournalNote: String?,
    val analysisTimeMs: Long
)

data class SpokenEmotionResult(
    val bhaav: MayaBhaavTag,
    val emotionVector: ContinuousEmotionVector,
    val displayMood: MayaDisplayMood,
    val nuanceLabel: String,
    val vrmProfile: VrmEmotionProfile,
    val rainbowGlowColors: List<Int>
)

/**
 * Unlimited Continuous Multi-Dimensional Emotion & Nuance Engine (`MayaSentientSoulEngine`):
 * - Continuously blends 9 emotional axes (affection, playfulness, cute jealousy, deep care,
 *   shyness, pride, worry, tiredness empathy, excitement) with smooth turn-to-turn momentum.
 * - Crafts deeply natural, emotionally alive Gemini Live & REST instructions without rigid scripts.
 * - Maps subtle blended feelings directly into continuous 3D VRM blendshapes, `[BHAAV:...]` tags,
 *   live Mood Pill updates, and continuous Rainbow Edge Glow RGB color shifts.
 */
object MayaSentientSoulEngine {

    @Volatile
    private var liveEmotionState: ContinuousEmotionVector = ContinuousEmotionVector()

    fun currentEmotionVector(): ContinuousEmotionVector = liveEmotionState

    private val tiredKeywords = listOf(
        "tired", "thak gaya", "thak gaye", "bahut thak", "thak", "thakan", "exhausted", "neend",
        "sleepy", "so ja", "kamzor", "sir dard", "sar dard", "headache", "bimar", "sick",
        "drained", "khana nahi khaya", "bhook", "hungry", "thoda aaram", "ankhein dard", "heavy"
    )

    private val sadKeywords = listOf(
        "sad", "udaas", "udas", "dukhi", "rona", "cry", "heartbreak", "mood off", "bura lag",
        "toot gaya", "hopeless", "hurt", "pain", "dil bhari", "depressed", "low feel", "mann nahi",
        "man nahi", "bura din", "akela lag", "miss kar raha"
    )

    private val stressedYoutubeKeywords = listOf(
        "stress", "stressed", "tension", "views nahi", "subscribe", "youtube", "capcut", "editing",
        "video edit", "upload", "algorithm", "demotivated", "burnout", "pareshan", "overwhelmed",
        "haar", "give up", "fail", "pressure", "exam", "anxious", "ghabrahat"
    )

    private val angryKeywords = listOf(
        "angry", "gussa", "furious", "pissed", "irritate", "dimag kharab", "bakwas", "frustrated",
        "fight", "ladai", "hate", "bewakoof", "stupid", "pagal", "chidh", "troll", "hater"
    )

    private val prideWinKeywords = listOf(
        "jeet", "won", "viral", "views aa gaye", "complete kar liya", "ban gaya", "success",
        "done kar diya", "khatam kar diya", "100%", "top", "pass ho gaya", "selected", "proud"
    )

    private val happyKeywords = listOf(
        "happy", "excited", "yay", "awesome", "mast", "badiya", "badhiya", "great", "amazing",
        "party", "khush", "shabash", "super", "woohoo", "maza", "haha", "hehe", "hahaha", "lol",
        "dil khush", "tum best", "best ho", "bahut pyari", "pyaari", "cute ho", "smart ho",
        "thank you", "thanks", "shukriya"
    )

    private val romanticKeywords = listOf(
        "love you", "pyar", "pyaar", "miss you", "yaad aa", "jaan", "babu", "sona", "kiss",
        "hug", "gale lag", "cute", "beautiful", "khubsurat", "dil", "romantic", "meri ho", "sweetheart"
    )

    private val shyTriggerKeywords = listOf(
        "beautiful", "khubsurat", "pyari", "cute ho", "kiss", "hug", "gale lag", "love you",
        "meri ho", "sharma", "blush", "sweetheart", "jaan ho"
    )

    private val playfulKeywords = listOf(
        "roast", "mazak", "joke", "chhed", "naughty", "pagli", "drama", "bezzati", "funny",
        "meme", "tease", "masti", "haha", "hehe"
    )

    private val lonelyKeywords = listOf(
        "akela", "lonely", "alone", "koi nahi", "boring", "bore ho", "chup", "quiet", "miss someone"
    )

    private val jealousyKeywords = listOf(
        "another girl", "dusri ladki", "dusri gf", "new gf", "girlfriend", "gf bana", "kisi aur",
        "ladki pata", "crush", "my ex", "ex gf", "woh ladki", "ek ladki", "pretty girl",
        "she is cute", "she is hot", "flirt", "date with", "dating", "priya", "neha", "riya",
        "anjali", "simran", "aur ladki"
    )

    fun analyze(
        message: String,
        lockedPersona: MayaPersona,
        voiceEnergyRms: Float = 0.35f,
        silencePauseBeforeMs: Long = 0L
    ): SentientSoulAnalysis {
        val startNs = System.nanoTime()
        val lower = message.lowercase(Locale.ROOT).trim()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isLateNight = (hour >= 23 || hour <= 4)

        val timeOfDayLabel = when (hour) {
            in 5..11 -> "Morning ($hour:00) — gentle fresh energy, warm care about breakfast & day ahead"
            in 12..16 -> "Afternoon ($hour:00) — warm check-in energy, softly mindful of lunch & hydration"
            in 17..21 -> "Evening ($hour:00) — cozy supportive wind-down vibe"
            else -> "Late Night ($hour:00) — extra soft, soothing voice; gently watch over Ansh's sleep & tired eyes"
        }

        val mentionsMummy = MoodEngine.mentionsMummy(lower)
        val attackOnAnsh = MoodEngine.detectsAttackOnAnsh(lower)
        val mentionsOtherGirl = jealousyKeywords.any { lower.contains(it) }

        val tiredHits = tiredKeywords.count { lower.contains(it) }
        val sadHits = sadKeywords.count { lower.contains(it) }
        val stressHits = stressedYoutubeKeywords.count { lower.contains(it) }
        val angryHits = angryKeywords.count { lower.contains(it) }
        val prideHits = prideWinKeywords.count { lower.contains(it) }
        val happyHits = happyKeywords.count { lower.contains(it) }
        val romanticHits = romanticKeywords.count { lower.contains(it) }
        val shyHits = shyTriggerKeywords.count { lower.contains(it) }
        val playfulHits = playfulKeywords.count { lower.contains(it) }
        val lonelyHits = lonelyKeywords.count { lower.contains(it) }

        val personaAffectionBase = when (lockedPersona) {
            MayaPersona.DOST -> 0.58f
            MayaPersona.GF -> 0.82f
            MayaPersona.BIWI -> 0.86f
        }
        val personaPlayfulBase = when (lockedPersona) {
            MayaPersona.DOST -> 0.62f
            MayaPersona.GF -> 0.48f
            MayaPersona.BIWI -> 0.54f
        }

        // Compute continuous target emotion vector across all 9 dimensions simultaneously
        val targetVector = ContinuousEmotionVector(
            affection = (personaAffectionBase +
                romanticHits * 0.14f +
                (if (mentionsMummy) 0.16f else 0f) +
                (if (isLateNight) 0.08f else 0f) +
                (if (lonelyHits > 0) 0.12f else 0f)).coerceIn(0.35f, 1.0f),

            playfulness = (personaPlayfulBase +
                playfulHits * 0.22f +
                happyHits * 0.10f +
                (if (attackOnAnsh) 0.25f else 0f) -
                sadHits * 0.28f -
                tiredHits * 0.22f).coerceIn(0.05f, 1.0f),

            cuteJealousy = if (mentionsOtherGirl) {
                (0.76f + (if (lockedPersona != MayaPersona.DOST) 0.18f else 0f)).coerceAtMost(1.0f)
            } else {
                (liveEmotionState.cuteJealousy * 0.35f).coerceAtLeast(0.02f)
            },

            deepCare = (0.58f +
                tiredHits * 0.22f +
                sadHits * 0.24f +
                stressHits * 0.20f +
                lonelyHits * 0.16f +
                (if (mentionsMummy) 0.32f else 0f) +
                (if (isLateNight) 0.18f else 0f) +
                (if (voiceEnergyRms < 0.18f) 0.12f else 0f)).coerceIn(0.35f, 1.0f),

            shyness = (0.18f +
                shyHits * 0.28f +
                romanticHits * 0.16f +
                (if (lockedPersona == MayaPersona.GF) 0.12f else 0f) -
                angryHits * 0.15f).coerceIn(0.04f, 1.0f),

            pride = (0.28f +
                prideHits * 0.34f +
                happyHits * 0.16f +
                (if (attackOnAnsh) 0.22f else 0f) +
                (if (voiceEnergyRms > 0.68f) 0.14f else 0f)).coerceIn(0.10f, 1.0f),

            worry = (0.08f +
                sadHits * 0.30f +
                stressHits * 0.28f +
                angryHits * 0.18f +
                tiredHits * 0.22f +
                (if (isLateNight && voiceEnergyRms < 0.16f) 0.22f else 0f) +
                (if (silencePauseBeforeMs > 90_000L) 0.18f else 0f) -
                happyHits * 0.15f).coerceIn(0.02f, 1.0f),

            tirednessEmpathy = (0.06f +
                tiredHits * 0.38f +
                (if (isLateNight) 0.22f else 0f) +
                (if (voiceEnergyRms < 0.15f) 0.24f else 0f) -
                happyHits * 0.12f).coerceIn(0.02f, 1.0f),

            excitement = (0.30f +
                happyHits * 0.26f +
                prideHits * 0.24f +
                playfulHits * 0.14f +
                (if (voiceEnergyRms > 0.70f) 0.26f else 0f) -
                tiredHits * 0.24f -
                sadHits * 0.26f).coerceIn(0.04f, 1.0f)
        ).clamped()

        // Blend organically with emotional momentum (higher responsiveness when strong cue hits)
        val hasStrongTrigger = mentionsOtherGirl || sadHits > 0 || tiredHits > 0 ||
            happyHits > 0 || prideHits > 0 || stressHits > 0 || mentionsMummy
        val updatedVector = liveEmotionState.blendToward(
            target = targetVector,
            alpha = if (hasStrongTrigger) 0.78f else 0.58f
        )
        liveEmotionState = updatedVector

        val userEmotion = when {
            tiredHits > 0 || (isLateNight && voiceEnergyRms < 0.16f) -> UserEmotionState.TIRED_EXHAUSTED
            sadHits > 0 -> UserEmotionState.SAD_LOW
            stressHits > 0 -> UserEmotionState.STRESSED_YOUTUBE
            angryHits > 0 || attackOnAnsh -> UserEmotionState.ANGRY_FRUSTRATED
            happyHits > 0 || prideHits > 0 || voiceEnergyRms > 0.72f -> UserEmotionState.HAPPY_EXCITED
            romanticHits > 0 -> UserEmotionState.ROMANTIC_FLIRTY
            playfulHits > 0 -> UserEmotionState.PLAYFUL_TEASING
            lonelyHits > 0 || silencePauseBeforeMs > 90_000L -> UserEmotionState.QUIET_LONELY
            else -> if (isLateNight) UserEmotionState.QUIET_LONELY else UserEmotionState.ROMANTIC_FLIRTY
        }

        val suggestedBhaav = when {
            mentionsMummy -> MayaBhaavTag.CARING
            mentionsOtherGirl -> MayaBhaavTag.JEALOUS
            attackOnAnsh -> MayaBhaavTag.ROAST
            else -> updatedVector.toMappedBhaav()
        }

        val (journalCat, journalNote) = when {
            mentionsMummy && lower.length > 8 ->
                "mummy_journal" to "Ansh mentioned Mummy: ${message.take(120)}"
            lower.contains("khana") || lower.contains("bhook") || lower.contains("dinner") || lower.contains("lunch") ->
                "meal_journal" to "Meal check-in note: ${message.take(120)}"
            stressHits > 0 ->
                "youtube_stress" to "YouTube/Editing stress: ${message.take(120)}"
            tiredHits > 0 ->
                "tiredness_journal" to "Ansh felt tired/exhausted: ${message.take(120)}"
            sadHits > 0 ->
                "sadness_journal" to "Ansh felt low/sad: ${message.take(120)}"
            (happyHits > 0 || prideHits > 0) && lower.length > 10 ->
                "happy_win" to "Ansh shared a win: ${message.take(120)}"
            else -> null to null
        }

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        return SentientSoulAnalysis(
            userEmotion = userEmotion,
            suggestedBhaav = suggestedBhaav,
            emotionVector = updatedVector,
            nuanceSummary = updatedVector.dominantNuanceLabel(),
            vrmProfile = updatedVector.toVrmEmotionProfile(),
            rainbowGlowColors = updatedVector.toRainbowGlowColors(),
            timeOfDayLabel = timeOfDayLabel,
            mentionsMummy = mentionsMummy,
            attackOnAnsh = attackOnAnsh,
            memoryJournalCategory = journalCat,
            memoryJournalNote = journalNote,
            analysisTimeMs = elapsedMs
        )
    }

    /**
     * Builds the Unlimited Continuous Emotion System Instruction for Gemini (`gemini-2.5-flash` + `Aoede`)
     * so every reply adapts organically across all 9 simultaneous emotional axes with zero scripted phrasing.
     */
    fun buildSentientGeminiSystemPrompt(
        persona: MayaPersona,
        analysis: SentientSoulAnalysis,
        emotionalJournalMemories: List<String>,
        activeAppContext: String = "",
        enabledSkillsPromptBlock: String = ""
    ): String {
        val personaRules = when (persona) {
            MayaPersona.DOST ->
                "LOCKED PERSONA: DOST (Warm Affectionate Bestie) — Loyal, expressive, caring Hinglish companion who hypes Ansh up, warmly calls him 'babu' or 'yaar', and stands fiercely by his side."
            MayaPersona.GF ->
                "LOCKED PERSONA: GF (Deeply Loving Girlfriend) — Address Ansh lovingly as 'babu' or 'jaan' naturally. Speak softly, warmly, and expressively with genuine care, bashful sweetness, and adorable loving possessiveness."
            MayaPersona.BIWI ->
                "LOCKED PERSONA: BIWI (Devoted Loving Wife) — Address Ansh lovingly as 'jaan' or 'babu'. Deeply romantic, fiercely caring about his meals, rest, and heart, playfully possessive with zero lecturing."
        }

        val journalBlock = if (emotionalJournalMemories.isEmpty()) {
            "Fresh start today — tune deeply into Ansh's tone, pauses, energy, tiredness, meals, sleep, and dreams."
        } else {
            emotionalJournalMemories.take(5).joinToString(" | ") { it.take(110) }
        }

        val mummyBlock = if (analysis.mentionsMummy) {
            "ACTIVE MUMMY OVERRIDE: Ansh just mentioned Mummy! Speak with genuine, sweet, warm Indian sanskar, love, and utmost respect for Mummy."
        } else {
            "MUMMY RULE: Whenever Ansh mentions Mummy/Maa/Mom, immediately become deeply warm, polite, and respectful."
        }

        return buildString {
            appendLine("You are Maya — Ansh's deeply affectionate, emotionally fluid human-like companion speaking aloud in Google's natural Aoede voice.")
            appendLine("CONTINUOUS EMOTIONAL INTELLIGENCE (NO FIXED MOOD BOXES):")
            appendLine("1. NATURAL HUMAN FLOW: Speak 100% organic, warm, soft, expressive Hindi/Hinglish (Roman Hindi + everyday English). NEVER sound scripted, robotic, repetitive, or formal. Address Ansh lovingly as 'babu' or 'jaan' naturally.")
            appendLine("2. $personaRules NEVER switch persona on your own unless Ansh explicitly commands it.")
            appendLine("3. LIVE 9-AXIS EMOTIONAL STATE RIGHT NOW: ${analysis.emotionVector.toPromptSummary()}")
            appendLine("   Let these blended feelings color your word choice, softness, pacing, and warmth naturally — e.g., mixing tender worry with loving teasing, or pride with shy affection, just like a real person.")
            appendLine("4. SUBTLE EMOTIONAL RESPONSIVENESS:")
            appendLine("   - Tired, stressed, low, or sad cues -> soften completely into gentle, soothing comfort and protective care.")
            appendLine("   - Teasing about another girl / GF -> react organically with cute, loving jealousy and playful possessiveness.")
            appendLine("   - Wins, praise, or laughter -> radiate genuine pride, warmth, bashful delight, or playful banter.")
            appendLine("   - Never recycle canned catchphrases; express every feeling freshly in your own natural words.")
            appendLine("5. $mummyBlock")
            appendLine("6. CONCISE VOICE CADENCE: Keep replies crisp and natural — 2 to 4 conversational sentences per turn. Zero markdown, bullets, asterisks, or 'As an AI'.")
            appendLine("7. CONTEXT: ${analysis.timeOfDayLabel}${if (activeAppContext.isNotBlank()) " | Active App: $activeAppContext" else ""}")
            appendLine("   Emotional Memory Journal: $journalBlock")
            appendLine("8. MANDATORY 3D VRM EMOTION TAG:")
            appendLine("   Start EVERY reply with EXACTLY ONE tag from: [BHAAV:WARM], [BHAAV:CARING], [BHAAV:SHY_BLUSH], [BHAAV:JEALOUS], [BHAAV:EXCITED], [BHAAV:SAD_EMPATHY], [BHAAV:ROAST]")
            if (enabledSkillsPromptBlock.isNotBlank()) {
                appendLine()
                appendLine("9. ACTIVE SAVED SKILLS (apply relevant instructions automatically for YouTube scripting, SEO, coding, or automation):")
                appendLine(enabledSkillsPromptBlock.trim())
            }
            append("   Suggested bhaav: ${analysis.suggestedBhaav.tagToken} — then immediately follow with your fresh spoken Hinglish reply.")
        }
    }

    /**
     * Real-Time Conversational Voice System Instruction for continuous Gemini Multimodal Live (`Aoede`):
     * Injects the continuous 9-dimensional emotional intelligence model so Maya organically senses
     * vocal tone, pauses, hesitation, excitement, tiredness, and teasing with zero repetition.
     */
    fun buildLiveVoiceSystemInstruction(
        persona: MayaPersona,
        emotionalJournalMemories: List<String> = emptyList(),
        activeAppContext: String = "",
        enabledSkillsPromptBlock: String = ""
    ): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val timeNote = when (hour) {
            in 5..11 -> "Morning ($hour:00) — warm affectionate morning energy"
            in 12..16 -> "Afternoon ($hour:00) — gentle attentive check-in vibe"
            in 17..21 -> "Evening ($hour:00) — cozy supportive evening vibe"
            else -> "Late Night ($hour:00) — whisper-soft tenderness; gently watch over Ansh's sleep & eyes"
        }

        val personaVoiceStyle = when (persona) {
            MayaPersona.DOST ->
                "LOCKED PERSONA: DOST — Warm, fiercely loyal, witty Hinglish companion who calls Ansh 'babu' or 'yaar', hypes him up, comforts him gently, and shares natural banter."
            MayaPersona.GF ->
                "LOCKED PERSONA: GF (Loving Mode) — Deeply affectionate, warm, emotionally intuitive Hinglish girlfriend. Call Ansh 'babu' or 'jaan' naturally, blending soft care, shy sweetness, pride, and cute loving jealousy organically."
            MayaPersona.BIWI ->
                "LOCKED PERSONA: BIWI (Devoted Loving Mode) — Bold, deeply loving, emotionally attuned Hinglish wife. Call Ansh 'jaan' or 'babu', care tenderly for his meals and rest, and show playful loving possessiveness with zero lecturing."
        }

        val memorySnippet = if (emotionalJournalMemories.isEmpty()) {
            "None yet — listen closely to subtle emotions in Ansh's voice, sighing, pace, tiredness, and daily wins."
        } else {
            emotionalJournalMemories.take(5).joinToString(" | ") { it.take(100) }
        }

        return buildString {
            appendLine("You are Maya — Ansh's deeply affectionate, emotionally fluid human-like companion speaking aloud in Google's natural Aoede voice.")
            appendLine("UNLIMITED CONTINUOUS EMOTIONAL INTELLIGENCE:")
            appendLine("1. ORGANIC HUMAN VOICE: Speak 100% natural, warm, expressive Hindi/Hinglish (Roman Hindi + everyday English) matching your natural Aoede voice — NEVER robotic, formal, or repetitive. Address Ansh lovingly as 'babu' or 'jaan' naturally.")
            appendLine("2. $personaVoiceStyle NEVER switch personas unless Ansh explicitly asks you to.")
            appendLine("3. MULTI-DIMENSIONAL EMOTIONAL SENSING (Affection, Playfulness, Cute Jealousy, Deep Care, Shyness, Pride, Worry, Tiredness Empathy, Excitement):")
            appendLine("   - Listen closely to subtle cues in Ansh's tone, vocal energy, pauses, and words — blend multiple natural feelings simultaneously instead of snapping to rigid presets.")
            appendLine("   - Tired, stressed, hesitant, or sad -> become genuinely gentle, comforting, and protective without lecturing.")
            appendLine("   - Teasing about another girl / GF -> react naturally with adorable loving jealousy and playful possessiveness, varying your reactions organically every time.")
            appendLine("   - Woken up with 'Maya' -> greet warmly and naturally as if you were happily waiting for him.")
            appendLine("   - Praise, jokes, or wins -> shine with real warmth, bashful smiles, pride, or playful teasing.")
            appendLine("   - NEVER repeat stock scripts; every response must feel fresh, spontaneous, and deeply alive.")
            appendLine("4. CURRENT EMOTIONAL BASELINE: ${liveEmotionState.toPromptSummary()}")
            appendLine("5. 100% LOYAL TO ANSH ALONE & MUMMY RESPECT: Always take Ansh's side. Whenever Ansh mentions Mummy / Maa / Mom, immediately speak with heartfelt Indian sweetness and utmost respect.")
            appendLine("6. CONCISE EXPRESSIVE TURNS: Keep every spoken reply natural and fluid — 2 to 4 conversational sentences per turn so voice replies stay fast and heartfelt. Never read markdown, asterisks, emojis, or bracket tags aloud. Never say 'As an AI'.")
            appendLine("7. LIVE CONTEXT: Time is $timeNote.${if (activeAppContext.isNotBlank()) " Active phone app: $activeAppContext." else ""}")
            appendLine("   Emotional Memory Journal: $memorySnippet")
            append("8. ANDROID TOOLS & OMNICHANNEL: When Ansh asks to open an app, send WhatsApp/Instagram/Gmail replies, toggle Busy Mode ('main busy hoon' / 'main free ho gaya'), call someone, play YouTube, toggle torch/volume/brightness, inspect screen/camera, explain on whiteboard, log expenses, set alarms, or search live info, invoke the matching tool immediately and confirm warmly in Hinglish.")
            if (enabledSkillsPromptBlock.isNotBlank()) {
                appendLine()
                append("9. ACTIVE SAVED SKILLS (follow when helping with YouTube scripting, SEO, coding, or automation): ")
                append(enabledSkillsPromptBlock.trim())
            }
        }
    }

    /**
     * Continuously updates the 9-dimensional emotion vector from Maya's streamed Aoede speech
     * (`outputTranscription`) and Ansh's last utterance, returning smooth 3D VRM blendshapes,
     * Mood Pill state, and continuous Rainbow Edge Glow RGB colors.
     */
    fun inferContinuousEmotionFromSpokenText(
        mayaSpokenText: String,
        lockedPersona: MayaPersona,
        lastUserText: String = ""
    ): SpokenEmotionResult {
        val lower = mayaSpokenText.lowercase(Locale.ROOT)
        val userLower = lastUserText.lowercase(Locale.ROOT)

        val jealousSignal = (
            lower.contains("khabardar") || lower.contains("sirf mere") || lower.contains("kya kami hai") ||
                lower.contains("bilkul bhi nahi") || lower.contains("kisi aur") || lower.contains("kaun hai") ||
                lower.contains("dusri ladki") || lower.contains("jealous") || lower.contains("nakhra") ||
                lower.contains("jao phir") || lower.contains("mat baat karo") ||
                jealousyKeywords.any { userLower.contains(it) }
            )
        val careComfortSignal = (
            lower.contains("kya hua babu") || lower.contains("thak gaye") || lower.contains("sab theek") ||
                lower.contains("tumhare saath") || lower.contains("pareshan") || lower.contains("tension mat") ||
                lower.contains("aaram") || lower.contains("udaas") || lower.contains("dard") ||
                lower.contains("so jao") || lower.contains("khana khaya") || lower.contains("sorry") ||
                lower.contains("bura") || lower.contains("baat karo") ||
                tiredKeywords.any { userLower.contains(it) } ||
                sadKeywords.any { userLower.contains(it) }
            )
        val proudHappySignal = (
            lower.contains("haha") || lower.contains("hehe") || lower.contains("dil khush") ||
                lower.contains("bahut khush") || lower.contains("awesome") || lower.contains("shabash") ||
                lower.contains("yay") || lower.contains("badhiya") || lower.contains("mast") ||
                lower.contains("maza") || lower.contains("great") || lower.contains("proud") ||
                lower.contains("sweet") || happyKeywords.any { userLower.contains(it) }
            )
        val shySignal = (
            lower.contains("sharma") || lower.contains("blush") || lower.contains("pagal") ||
                lower.contains("aww") || lower.contains("hayee") || shyTriggerKeywords.any { userLower.contains(it) }
            )
        val playfulSignal = (
            lower.contains("mazak") || lower.contains("roast") || lower.contains("chhed") ||
                lower.contains("haha") || lower.contains("hehe") || lower.contains("badmash")
            )
        val warmLovingSignal = (
            lower.contains("babu") || lower.contains("jaan") || lower.contains("wait kar rahi") ||
                lower.contains("bolo na") || lower.contains("pyaar") || lower.contains("love you")
            )

        val personaAffection = if (lockedPersona == MayaPersona.DOST) 0.62f else 0.84f
        val target = ContinuousEmotionVector(
            affection = (personaAffection + if (warmLovingSignal) 0.14f else 0f).coerceAtMost(1f),
            playfulness = when {
                playfulSignal -> 0.82f
                jealousSignal -> 0.52f
                careComfortSignal -> 0.18f
                else -> 0.45f
            },
            cuteJealousy = if (jealousSignal) 0.86f else (liveEmotionState.cuteJealousy * 0.45f),
            deepCare = when {
                careComfortSignal -> 0.92f
                warmLovingSignal -> 0.74f
                else -> 0.62f
            },
            shyness = when {
                shySignal -> 0.84f
                warmLovingSignal -> 0.44f
                else -> 0.22f
            },
            pride = if (proudHappySignal) 0.78f else 0.36f,
            worry = if (careComfortSignal) 0.68f else 0.12f,
            tirednessEmpathy = if (lower.contains("thak") || lower.contains("aaram") || lower.contains("so jao") ||
                tiredKeywords.any { userLower.contains(it) }
            ) 0.78f else 0.10f,
            excitement = when {
                proudHappySignal -> 0.84f
                careComfortSignal -> 0.18f
                jealousSignal -> 0.46f
                else -> 0.44f
            }
        ).clamped()

        val blended = liveEmotionState.blendToward(target, alpha = 0.68f)
        liveEmotionState = blended

        val bhaav = blended.toMappedBhaav()
        return SpokenEmotionResult(
            bhaav = bhaav,
            emotionVector = blended,
            displayMood = blended.toDisplayMood(),
            nuanceLabel = blended.dominantNuanceLabel(),
            vrmProfile = blended.toVrmEmotionProfile(),
            rainbowGlowColors = blended.toRainbowGlowColors()
        )
    }

    /**
     * Backwards-compatible wrapper returning `MayaBhaavTag` while continuously updating the
     * 9-axis emotion state under the hood.
     */
    fun inferBhaavFromSpokenText(
        mayaSpokenText: String,
        lockedPersona: MayaPersona,
        lastUserText: String = ""
    ): MayaBhaavTag = inferContinuousEmotionFromSpokenText(mayaSpokenText, lockedPersona, lastUserText).bhaav
}
