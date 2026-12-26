package com.example.ai

import android.content.Context
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Sentiment reading produced by [VaderSentimentEngine].
 * `compound` is normalized to [-1.0, +1.0].
 */
data class SentimentReading(
    val compound: Float,
    val positive: Float,
    val negative: Float,
    val neutral: Float,
    val matchedPositive: List<String>,
    val matchedNegative: List<String>
)

/**
 * Kotlin port of VADER (Valence Aware Dictionary and sEntiment Reasoner).
 *
 * Source repository: https://github.com/cjhutto/vaderSentiment (MIT License).
 * Citation: Hutto, C.J. & Gilbert, E.E. (2014). VADER: A Parsimonious Rule-based Model for
 * Sentiment Analysis of Social Media Text. ICWSM-14.
 *
 * Integration notes for Maya AI:
 * - The official `vader_lexicon.txt` (7,520 entries) is bundled read-only at
 *   `assets/emotion/vader_lexicon.txt` and loaded lazily on first use.
 * - A small Hinglish (Roman Hindi) add-on lexicon extends VADER for everyday Maya conversations.
 * - This engine measures *probable* sentiment tone only. It never claims certainty about feelings.
 */
object VaderSentimentEngine {

    private const val B_INCR = 0.293f
    private const val B_DECR = -0.293f
    private const val C_INCR = 0.733f
    private const val N_SCALAR = -0.74f

    private val NEGATE_SET = setOf(
        "aint", "arent", "cannot", "cant", "couldnt", "darent", "didnt", "doesnt",
        "ain't", "aren't", "can't", "couldn't", "daren't", "didn't", "doesn't",
        "dont", "hadnt", "hasnt", "havent", "isnt", "mightnt", "mustnt", "neither",
        "don't", "hadn't", "hasn't", "haven't", "isn't", "mightn't", "mustn't",
        "neednt", "needn't", "never", "none", "nope", "nor", "not", "nothing", "nowhere",
        "oughtnt", "shant", "shouldnt", "uhuh", "wasnt", "werent",
        "oughtn't", "shan't", "shouldn't", "uh-uh", "wasn't", "weren't",
        "without", "wont", "wouldnt", "won't", "wouldn't", "rarely", "seldom", "despite"
    )

    private val BOOSTER_DICT: Map<String, Float> = buildMap {
        val incr = listOf(
            "absolutely", "amazingly", "awfully", "completely", "considerable", "considerably",
            "decidedly", "deeply", "effing", "enormous", "enormously", "entirely", "especially",
            "exceptional", "exceptionally", "extreme", "extremely", "fabulously", "flipping",
            "flippin", "frackin", "fracking", "fricking", "frickin", "frigging", "friggin",
            "fully", "fuckin", "fucking", "fuggin", "fugging", "greatly", "hella", "highly",
            "hugely", "incredible", "incredibly", "intensely", "major", "majorly", "more", "most",
            "particularly", "purely", "quite", "really", "remarkably", "so", "substantially",
            "thoroughly", "total", "totally", "tremendous", "tremendously", "uber", "unbelievably",
            "unusually", "utter", "utterly", "very"
        )
        val decr = listOf(
            "almost", "barely", "hardly", "just enough", "kind of", "kinda", "kindof", "kind-of",
            "less", "little", "marginal", "marginally", "occasional", "occasionally", "partly",
            "scarce", "scarcely", "slight", "slightly", "somewhat", "sort of", "sorta", "sortof",
            "sort-of"
        )
        incr.forEach { put(it, B_INCR) }
        decr.forEach { put(it, B_DECR) }
    }

    private val SPECIAL_CASES = mapOf(
        "the shit" to 3.0f,
        "the bomb" to 3.0f,
        "bad ass" to 1.5f,
        "badass" to 1.5f,
        "bus stop" to 0.0f,
        "yeah right" to -2.0f,
        "kiss of death" to -1.5f,
        "to die for" to 3.0f,
        "beating heart" to 3.1f,
        "broken heart" to -2.9f
    )

    /**
     * Hinglish add-on values (Maya AI extension, not part of upstream VADER).
     */
    private val HINGLISH_LEXICON = mapOf(
        "khush" to 2.4f, "khushi" to 2.2f, "mast" to 2.1f, "badiya" to 2.3f, "badhiya" to 2.3f,
        "shandar" to 2.6f, "zabardast" to 2.7f, "pyaar" to 2.6f, "pyar" to 2.6f, "mohabbat" to 2.5f,
        "maza" to 1.9f, "mazaa" to 1.9f, "shabash" to 2.4f, "dhanyavad" to 1.8f, "shukriya" to 1.8f,
        "bharosa" to 1.6f, "himmat" to 1.4f, "acha" to 1.2f, "achha" to 1.2f, "accha" to 1.2f,
        "sahi" to 1.1f, "bilkul" to 0.6f, "mubarak" to 2.3f, "jeet" to 2.1f, "pass" to 1.4f,
        "udaas" to -2.4f, "dukhi" to -2.5f, "dukh" to -2.2f, "bura" to -1.9f, "kharab" to -2.1f,
        "gussa" to -2.4f, "gusse" to -2.2f, "bakwas" to -2.3f, "faltu" to -1.6f, "bekar" to -1.8f,
        "thak" to -1.6f, "thaka" to -1.6f, "thakan" to -1.8f, "pareshan" to -2.2f,
        "tension" to -2.0f, "darr" to -2.0f, "dar" to -1.7f, "rona" to -2.1f, "ro" to -1.4f,
        "akela" to -1.9f, "tanha" to -2.1f, "bewakoof" to -1.9f, "pagli" to -0.6f, "zhatka" to -1.2f,
        "hatred" to -2.6f, "dhokha" to -2.5f, "dhoka" to -2.5f, "barbad" to -2.5f, "tabah" to -2.5f,
        "pyaari" to 2.2f, "pyara" to 2.1f, "khoobsurat" to 2.1f, "khubsurat" to 2.1f,
        "jaan" to 1.6f, "sweetu" to 1.8f, "moti" to 0.4f, "chamak" to 1.2f, "chill" to 0.9f,
        "jhakaas" to 2.2f, "dhamaka" to 2.1f, "dil" to 0.6f, "dard" to -2.0f, "chinta" to -1.7f
    )

    @Volatile
    private var lexicon: Map<String, Float> = emptyMap()

    @Volatile
    private var lexiconSource: String = "not_loaded"

    fun isLoaded(): Boolean = lexicon.isNotEmpty()
    fun lexiconSourceLabel(): String = lexiconSource
    fun lexiconSize(): Int = lexicon.size

    /**
     * Loads the bundled VADER lexicon from APK assets and merges the Hinglish add-on.
     * Safe to call repeatedly; the first successful load is cached.
     */
    fun ensureLoaded(context: Context): Int {
        if (lexicon.isNotEmpty()) return lexicon.size
        val loaded = runCatching {
            context.applicationContext.assets.open("emotion/vader_lexicon.txt").bufferedReader().useLines { lines ->
                loadFromLines(lines)
            }
        }.getOrDefault(0)
        if (loaded > 0) {
            lexiconSource = "assets/emotion/vader_lexicon.txt + hinglish_addon"
        }
        return lexicon.size
    }

    /**
     * Parses official VADER lexicon lines (`word<TAB>mean<TAB>std<TAB>ratings`) and merges Hinglish values.
     */
    fun loadFromLines(lines: Sequence<String>): Int {
        val map = HashMap<String, Float>(9000)
        lines.forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val parts = line.split('\t')
            if (parts.size >= 2) {
                val word = parts[0].trim().lowercase(Locale.ROOT)
                val score = parts[1].trim().toFloatOrNull()
                if (word.isNotEmpty() && score != null) map[word] = score
            }
        }
        HINGLISH_LEXICON.forEach { (k, v) -> if (!map.containsKey(k)) map[k] = v }
        if (map.isNotEmpty()) {
            lexicon = map
            lexiconSource = "loaded_from_lines + hinglish_addon"
        }
        return map.size
    }

    /**
     * Reset cached lexicon (used by tests).
     */
    fun resetForTest() {
        lexicon = emptyMap()
        lexiconSource = "not_loaded"
    }

    fun analyze(context: Context, text: String): SentimentReading {
        ensureLoaded(context)
        return analyze(text)
    }

    fun analyze(text: String): SentimentReading {
        val lex = lexicon
        if (text.isBlank()) {
            return SentimentReading(0f, 0f, 0f, 1f, emptyList(), emptyList())
        }
        val words = wordsAndEmoticons(text)
        val lower = words.map { it.lowercase(Locale.ROOT) }
        val isCapDiff = allCapDifferential(words)
        val sentiments = ArrayList<Float>(words.size)
        val posMatches = ArrayList<String>()
        val negMatches = ArrayList<String>()

        for (i in words.indices) {
            var valence = 0f
            val item = words[i]
            val itemLower = lower[i]
            if (BOOSTER_DICT.containsKey(itemLower)) {
                sentiments.add(0f)
                continue
            }
            if (i < words.size - 1 && itemLower == "kind" && lower[i + 1] == "of") {
                sentiments.add(0f)
                continue
            }
            if (lex.containsKey(itemLower)) {
                valence = lex[itemLower] ?: 0f

                if (itemLower == "no" && i != words.size - 1 && lex.containsKey(lower[i + 1])) {
                    valence = 0f
                }
                if ((i > 0 && lower[i - 1] == "no") ||
                    (i > 1 && lower[i - 2] == "no") ||
                    (i > 2 && lower[i - 3] == "no" && lower[i - 1] in listOf("or", "nor"))
                ) {
                    valence = (lex[itemLower] ?: 0f) * N_SCALAR
                }

                if (item == item.uppercase(Locale.ROOT) && item.any { it.isLetter() } && isCapDiff) {
                    if (valence > 0) valence += C_INCR else valence -= C_INCR
                }

                for (startI in 0..2) {
                    if (i > startI && !lex.containsKey(lower[i - (startI + 1)])) {
                        var s = scalarIncDec(words[i - (startI + 1)], valence, isCapDiff)
                        if (startI == 1 && s != 0f) s *= 0.95f
                        if (startI == 2 && s != 0f) s *= 0.9f
                        valence += s
                        valence = negationCheck(valence, lower, startI, i)
                        if (startI == 2) {
                            valence = specialIdiomsCheck(valence, lower, i)
                        }
                    }
                }
                valence = leastCheck(valence, lower, i)

                if (valence > 0f) posMatches.add(itemLower) else if (valence < 0f) negMatches.add(itemLower)
            }
            sentiments.add(valence)
        }

        applyButCheck(lower, sentiments)
        return scoreValence(sentiments, text, posMatches, negMatches)
    }

    private fun wordsAndEmoticons(text: String): List<String> =
        text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { stripPuncIfWord(it) }

    private fun stripPuncIfWord(token: String): String {
        val stripped = token.trim { ch ->
            ch in "!\"#\$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
        }
        return if (stripped.length <= 2) token else stripped
    }

    private fun allCapDifferential(words: List<String>): Boolean {
        if (words.isEmpty()) return false
        val allCap = words.count { w -> w.any { it.isLetter() } && w == w.uppercase(Locale.ROOT) }
        val diff = words.size - allCap
        return diff > 0 && diff < words.size
    }

    private fun negated(words: List<String>): Boolean =
        words.any { w -> NEGATE_SET.contains(w) || w.contains("n't") }

    private fun scalarIncDec(word: String, valence: Float, isCapDiff: Boolean): Float {
        val wordLower = word.lowercase(Locale.ROOT)
        var scalar = BOOSTER_DICT[wordLower] ?: return 0f
        if (valence < 0) scalar *= -1f
        if (word == word.uppercase(Locale.ROOT) && word.any { it.isLetter() } && isCapDiff) {
            if (valence > 0) scalar += C_INCR else scalar -= C_INCR
        }
        return scalar
    }

    private fun negationCheck(valence: Float, lower: List<String>, startI: Int, i: Int): Float {
        var v = valence
        if (startI == 0) {
            if (negated(listOf(lower[i - 1]))) v *= N_SCALAR
        }
        if (startI == 1) {
            if (lower[i - 2] == "never" && (lower[i - 1] == "so" || lower[i - 1] == "this")) {
                v *= 1.25f
            } else if (lower[i - 2] == "without" && lower[i - 1] == "doubt") {
                // keep valence
            } else if (negated(listOf(lower[i - 2]))) {
                v *= N_SCALAR
            }
        }
        if (startI == 2) {
            val neverSo = lower[i - 3] == "never" && (lower[i - 2] == "so" || lower[i - 2] == "this") ||
                (lower[i - 1] == "so" || lower[i - 1] == "this")
            if (neverSo) {
                v *= 1.25f
            } else if (lower[i - 3] == "without" && (lower[i - 2] == "doubt" || lower[i - 1] == "doubt")) {
                // keep valence
            } else if (negated(listOf(lower[i - 3]))) {
                v *= N_SCALAR
            }
        }
        return v
    }

    private fun leastCheck(valence: Float, lower: List<String>, i: Int): Float {
        var v = valence
        if (i > 1 && lower[i - 1] == "least" && lower[i - 2] != "at" && lower[i - 2] != "very") {
            v *= N_SCALAR
        } else if (i > 0 && lower[i - 1] == "least") {
            v *= N_SCALAR
        }
        return v
    }

    private fun specialIdiomsCheck(valence: Float, lower: List<String>, i: Int): Float {
        var v = valence
        fun seq(a: Int, b: Int): String = lower.subList(a, b + 1).joinToString(" ")
        val sequences = mutableListOf<String>()
        if (i >= 1) sequences.add(seq(i - 1, i))
        if (i >= 2) {
            sequences.add(seq(i - 2, i))
            sequences.add(seq(i - 2, i - 1))
        }
        if (i >= 3) {
            sequences.add(seq(i - 3, i - 1))
            sequences.add(seq(i - 3, i - 2))
        }
        for (s in sequences) {
            SPECIAL_CASES[s]?.let { v = it; break }
        }
        if (lower.size - 1 > i) {
            SPECIAL_CASES[seq(i, i + 1)]?.let { v = it }
        }
        if (lower.size - 1 > i + 1) {
            SPECIAL_CASES[seq(i, i + 2)]?.let { v = it }
        }
        if (i >= 3) {
            BOOSTER_DICT[seq(i - 3, i - 1)]?.let { v += it }
            BOOSTER_DICT[seq(i - 3, i - 2)]?.let { v += it }
        }
        if (i >= 2) {
            BOOSTER_DICT[seq(i - 2, i - 1)]?.let { v += it }
        }
        return v
    }

    private fun applyButCheck(lower: List<String>, sentiments: MutableList<Float>) {
        val bi = lower.indexOf("but")
        if (bi < 0) return
        for (si in sentiments.indices) {
            if (si < bi) sentiments[si] = sentiments[si] * 0.5f
            else if (si > bi) sentiments[si] = sentiments[si] * 1.5f
        }
    }

    private fun scoreValence(
        sentiments: List<Float>,
        text: String,
        posMatches: List<String>,
        negMatches: List<String>
    ): SentimentReading {
        if (sentiments.isEmpty()) return SentimentReading(0f, 0f, 0f, 1f, emptyList(), emptyList())
        var sumS = sentiments.sum()
        val punctEmph = punctuationEmphasis(text)
        if (sumS > 0) sumS += punctEmph else if (sumS < 0) sumS -= punctEmph
        val compound = normalize(sumS)

        var posSum = 0f
        var negSum = 0f
        var neuCount = 0f
        for (s in sentiments) {
            when {
                s > 0f -> posSum += (s + 1f)
                s < 0f -> negSum += (s - 1f)
                else -> neuCount += 1f
            }
        }
        if (posSum > abs(negSum)) posSum += punctEmph else if (posSum < abs(negSum)) negSum -= punctEmph
        val total = posSum + abs(negSum) + neuCount
        val pos = abs(posSum / total)
        val neg = abs(negSum / total)
        val neu = abs(neuCount / total)
        return SentimentReading(
            compound = round4(compound),
            positive = round3(pos),
            negative = round3(neg),
            neutral = round3(neu),
            matchedPositive = posMatches.take(6),
            matchedNegative = negMatches.take(6)
        )
    }

    private fun punctuationEmphasis(text: String): Float {
        val ep = text.count { it == '!' }.coerceAtMost(4) * 0.292f
        val qmCount = text.count { it == '?' }
        val qm = when {
            qmCount > 3 -> 0.96f
            qmCount > 1 -> qmCount * 0.18f
            else -> 0f
        }
        return ep + qm
    }

    private fun normalize(score: Float): Float {
        val norm = score / sqrt(score * score + 15f)
        return norm.coerceIn(-1f, 1f)
    }

    private fun round3(v: Float): Float = (v * 1000f).roundToInt() / 1000f
    private fun round4(v: Float): Float = (v * 10000f).roundToInt() / 10000f
}
