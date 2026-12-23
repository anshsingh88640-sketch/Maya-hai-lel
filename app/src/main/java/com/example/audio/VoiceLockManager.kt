package com.example.audio

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class VoicePrintSample(
    val sampleIndex: Int,
    val promptText: String,
    val bandEnergies: List<Float>,
    val pitchHz: Float,
    val zcr: Float,
    val rmsEnergy: Float
) {
    fun toJsonObj(): JSONObject = JSONObject().apply {
        put("index", sampleIndex)
        put("prompt", promptText)
        put("bands", JSONArray().apply { bandEnergies.forEach { put(it) } })
        put("pitch", pitchHz)
        put("zcr", zcr)
        put("rms", rmsEnergy)
    }

    companion object {
        fun fromJsonObj(obj: JSONObject): VoicePrintSample? = runCatching {
            val arr = obj.optJSONArray("bands") ?: obj.optJSONArray("mfcc") ?: JSONArray()
            val bands = buildList {
                for (i in 0 until arr.length()) add(arr.getDouble(i).toFloat())
            }
            VoicePrintSample(
                sampleIndex = obj.optInt("index", 0),
                promptText = obj.optString("prompt", ""),
                bandEnergies = bands,
                pitchHz = obj.optDouble("pitch", 140.0).toFloat(),
                zcr = obj.optDouble("zcr", obj.optDouble("centroid", 0.08)).toFloat(),
                rmsEnergy = obj.optDouble("rms", obj.optDouble("energy", 0.05)).toFloat()
            )
        }.getOrNull()
    }
}

data class EnrolledVoiceProfile(
    val id: String,
    val name: String,
    val isBoss: Boolean,
    val samples: List<VoicePrintSample>
) {
    val sampleCount: Int get() = samples.size

    fun toJsonObj(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("isBoss", isBoss)
        put("samples", JSONArray().apply { samples.forEach { put(it.toJsonObj()) } })
    }

    companion object {
        fun fromJsonObj(obj: JSONObject): EnrolledVoiceProfile? = runCatching {
            val arr = obj.optJSONArray("samples") ?: JSONArray()
            val samples = buildList {
                for (i in 0 until arr.length()) {
                    VoicePrintSample.fromJsonObj(arr.getJSONObject(i))?.let { add(it) }
                }
            }
            EnrolledVoiceProfile(
                id = obj.optString("id", "boss"),
                name = obj.optString("name", "Boss"),
                isBoss = obj.optBoolean("isBoss", true),
                samples = samples
            )
        }.getOrNull()
    }
}

data class VoiceGuardMatchResult(
    val hasEnrolledVoices: Boolean,
    val isMatch: Boolean,
    val isBoss: Boolean,
    val bestProfileName: String,
    val similarity: Float,
    val matchPercent: Int,
    val thresholdPercent: Int
) {
    fun formatStatusPillText(): String {
        if (!hasEnrolledVoices) return "No local voice profile enrolled yet."
        return if (isMatch) {
            "Verified ($bestProfileName) • $matchPercent%"
        } else {
            "Not matched • best $matchPercent% (need $thresholdPercent%+) — use PIN fallback anytime"
        }
    }
}

enum class BiometricVerificationResult {
    VERIFIED_ANSH,
    STRANGER_SAYS_MAYA,
    STRANGER_IGNORED
}

/**
 * Clean Local-First Voice Lock / Speaker Verification Manager (`VoiceLockManager`):
 * - Replaces the old unreliable `AnshVoiceBiometricEngine`.
 * - Stores compact normalized local speaker profiles (no cloud calls, 0 quota burn).
 * - Uses energy-gated frame extraction (skips silence) + pitch/ZCR/6-band spectral cosine scoring.
 * - Supports guaranteed **fallback PIN verification** via `SecurePreferencesRepository` so the user
 *   never gets locked out.
 * - Leaves Google Gemini Live (`Aoede` female voice output) completely untouched.
 */
class VoiceLockManager(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    companion object {
        private const val PREFS_NAME = "maya_local_voice_lock_v4"
        private const val KEY_PROFILES_JSON = "voice_lock_profiles_v4"
        const val REQUIRED_SAMPLES_COUNT = 3
        const val VERIFICATION_THRESHOLD = 0.68f
        private const val SAMPLE_RATE = 16000

        val GUIDED_PROMPTS = listOf(
            "Hey Maya, main Ansh bol raha hoon",
            "Maya, sirf meri aawaz pehchano",
            "Chalo Maya, aaj ka kaam shuru karte hain"
        )
    }

    fun getEnrolledProfiles(): List<EnrolledVoiceProfile> {
        val raw = prefs.getString(KEY_PROFILES_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    EnrolledVoiceProfile.fromJsonObj(arr.getJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveProfiles(profiles: List<EnrolledVoiceProfile>) {
        val arr = JSONArray().apply { profiles.forEach { put(it.toJsonObj()) } }
        prefs.edit().putString(KEY_PROFILES_JSON, arr.toString()).commit()
    }

    fun hasAnyEnrolledVoice(): Boolean = getEnrolledProfiles().any { it.samples.isNotEmpty() }

    fun isFullyEnrolled(): Boolean =
        getEnrolledProfiles().any { it.isBoss && it.samples.size >= REQUIRED_SAMPLES_COUNT }

    fun getEnrolledSamplesCount(): Int =
        getEnrolledProfiles().firstOrNull { it.isBoss }?.samples?.size ?: 0

    fun getEnrolledSamples(): List<VoicePrintSample> =
        getEnrolledProfiles().firstOrNull { it.isBoss }?.samples ?: emptyList()

    fun enrollNextSample(pcmData: ByteArray): Int {
        val feat = extractNormalizedFeatures(pcmData, sampleIndex = getEnrolledSamplesCount()) ?: return getEnrolledSamplesCount()
        val profiles = getEnrolledProfiles().toMutableList()
        val bossIdx = profiles.indexOfFirst { it.isBoss }
        if (bossIdx >= 0) {
            val prev = profiles[bossIdx]
            val prompt = GUIDED_PROMPTS.getOrElse(prev.samples.size) { "Sample #${prev.samples.size + 1}" }
            val updated = (prev.samples + feat.copy(sampleIndex = prev.samples.size, promptText = prompt)).takeLast(6)
            profiles[bossIdx] = prev.copy(samples = updated)
        } else {
            profiles.add(
                EnrolledVoiceProfile(
                    id = "boss",
                    name = "Boss",
                    isBoss = true,
                    samples = listOf(feat.copy(sampleIndex = 0, promptText = GUIDED_PROMPTS[0]))
                )
            )
        }
        saveProfiles(profiles)
        return getEnrolledSamplesCount()
    }

    fun enrollVoiceProfileFrom5sPcm(
        profileName: String,
        pcmData: ByteArray,
        isBoss: Boolean = profileName.equals("Boss", ignoreCase = true) || getEnrolledProfiles().isEmpty()
    ): EnrolledVoiceProfile? {
        val cleanName = profileName.trim().ifBlank { if (getEnrolledProfiles().isEmpty()) "Boss" else "Profile" }
        val extracted = mutableListOf<VoicePrintSample>()
        val windowBytes = SAMPLE_RATE * 2 * 3 / 2 // 1.5s mono 16-bit
        val stepBytes = SAMPLE_RATE * 2 // 1.0s step
        var offset = 0
        var idx = 0
        while (offset + windowBytes <= pcmData.size && idx < 4) {
            extractNormalizedFeatures(pcmData.copyOfRange(offset, offset + windowBytes), idx)?.let {
                extracted.add(it.copy(promptText = "Local Sample #${idx + 1}"))
                idx++
            }
            offset += stepBytes
        }
        if (extracted.isEmpty()) {
            extractNormalizedFeatures(pcmData, 0)?.let { extracted.add(it.copy(promptText = "Local Full Sample")) }
        }
        if (extracted.isEmpty()) return null

        val profiles = getEnrolledProfiles().toMutableList()
        val existingIdx = profiles.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
        val profile = if (existingIdx >= 0) {
            val prev = profiles[existingIdx]
            prev.copy(
                samples = (prev.samples + extracted).takeLast(6),
                isBoss = prev.isBoss || isBoss
            ).also { profiles[existingIdx] = it }
        } else {
            EnrolledVoiceProfile(
                id = cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "_") + "_" + System.currentTimeMillis() % 10000,
                name = cleanName,
                isBoss = isBoss,
                samples = extracted
            ).also { profiles.add(it) }
        }
        saveProfiles(profiles)
        return profile
    }

    fun removeVoiceProfile(profileId: String): List<EnrolledVoiceProfile> {
        val updated = getEnrolledProfiles().filterNot { it.id == profileId }
        saveProfiles(updated)
        return updated
    }

    fun clearEnrollment() {
        prefs.edit().remove(KEY_PROFILES_JSON).commit()
    }

    /**
     * Guaranteed fallback PIN check so the user never gets locked out if Voice Lock rejects noisy audio.
     */
    fun verifyFallbackPin(enteredPin: String, savedEncryptedPin: String): Boolean {
        val cleanEntered = enteredPin.filter { it.isDigit() }
        val cleanSaved = savedEncryptedPin.filter { it.isDigit() }
        return cleanSaved.length >= 4 && cleanEntered == cleanSaved
    }

    fun evaluateLiveVoiceMatch(
        pcmData: ByteArray,
        threshold: Float = VERIFICATION_THRESHOLD
    ): VoiceGuardMatchResult {
        val profiles = getEnrolledProfiles().filter { it.samples.isNotEmpty() }
        val thresholdPct = (threshold.coerceIn(0.15f, 0.95f) * 100f).roundToInt()
        if (profiles.isEmpty()) {
            return VoiceGuardMatchResult(
                hasEnrolledVoices = false,
                isMatch = false,
                isBoss = false,
                bestProfileName = "",
                similarity = 0f,
                matchPercent = 0,
                thresholdPercent = thresholdPct
            )
        }
        val probe = extractNormalizedFeatures(pcmData, 0)
            ?: return VoiceGuardMatchResult(
                hasEnrolledVoices = true,
                isMatch = false,
                isBoss = false,
                bestProfileName = "",
                similarity = 0f,
                matchPercent = 0,
                thresholdPercent = thresholdPct
            )

        var bestSim = 0f
        var bestProfile: EnrolledVoiceProfile? = null
        for (profile in profiles) {
            for (sample in profile.samples) {
                val sim = computeSimilarity(probe, sample)
                if (sim > bestSim) {
                    bestSim = sim
                    bestProfile = profile
                }
            }
        }
        val pct = (bestSim * 100f).roundToInt().coerceIn(0, 100)
        val matched = bestSim >= threshold.coerceIn(0.15f, 0.95f)
        return VoiceGuardMatchResult(
            hasEnrolledVoices = true,
            isMatch = matched,
            isBoss = matched && (bestProfile?.isBoss == true),
            bestProfileName = bestProfile?.name.orEmpty(),
            similarity = bestSim,
            matchPercent = pct,
            thresholdPercent = thresholdPct
        )
    }

    fun verifyVoice(pcmData: ByteArray, @Suppress("UNUSED_PARAMETER") transcript: String): BiometricVerificationResult {
        val match = evaluateLiveVoiceMatch(pcmData, VERIFICATION_THRESHOLD)
        return if (!match.hasEnrolledVoices || match.isMatch) {
            BiometricVerificationResult.VERIFIED_ANSH
        } else {
            BiometricVerificationResult.STRANGER_SAYS_MAYA
        }
    }

    private fun extractNormalizedFeatures(pcmData: ByteArray, sampleIndex: Int): VoicePrintSample? {
        val sampleCount = pcmData.size / 2
        if (sampleCount < 800) return null
        val samples = FloatArray(sampleCount)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val low = pcmData[2 * i].toInt() and 0xFF
            val high = pcmData[2 * i + 1].toInt() shl 8
            val s = (high or low).toShort().toFloat() / 32768f
            samples[i] = s
            sumSq += (s * s).toDouble()
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()
        if (rms < 0.012f) return null // reject silence/empty mic capture

        // Zero-crossing rate
        var crossings = 0
        for (i in 1 until sampleCount) {
            if ((samples[i - 1] >= 0f && samples[i] < 0f) || (samples[i - 1] < 0f && samples[i] >= 0f)) {
                crossings++
            }
        }
        val zcr = crossings.toFloat() / sampleCount.toFloat()

        // Simple autocorrelation pitch estimate (80Hz - 340Hz human voice range)
        val minLag = SAMPLE_RATE / 340
        val maxLag = minOf(SAMPLE_RATE / 80, sampleCount / 2)
        var bestLag = minLag
        var bestCorr = -1f
        for (lag in minLag..maxLag step 2) {
            var corr = 0f
            val limit = minOf(sampleCount - lag, 1600)
            for (i in 0 until limit) {
                corr += samples[i] * samples[i + lag]
            }
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
        }
        val pitchHz = (SAMPLE_RATE.toFloat() / bestLag.coerceAtLeast(1)).coerceIn(80f, 340f)

        // 6-band normalized temporal energy summary (robust against volume changes)
        val bands = 6
        val chunkSize = (sampleCount / bands).coerceAtLeast(1)
        val rawBands = MutableList(bands) { b ->
            val start = b * chunkSize
            val end = minOf(start + chunkSize, sampleCount)
            var e = 0f
            for (i in start until end) e += abs(samples[i])
            e / (end - start).coerceAtLeast(1)
        }
        val norm = sqrt(rawBands.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-4f)
        val normalizedBands = rawBands.map { it / norm }

        return VoicePrintSample(
            sampleIndex = sampleIndex,
            promptText = "",
            bandEnergies = normalizedBands,
            pitchHz = pitchHz,
            zcr = zcr,
            rmsEnergy = rms
        )
    }

    private fun computeSimilarity(a: VoicePrintSample, b: VoicePrintSample): Float {
        // 1. Pitch closeness (45% weight)
        val pitchDiffRatio = abs(a.pitchHz - b.pitchHz) / maxOf(a.pitchHz, b.pitchHz, 80f)
        val pitchScore = (1f - pitchDiffRatio * 1.9f).coerceIn(0f, 1f)

        // 2. ZCR closeness (25% weight)
        val zcrDiff = abs(a.zcr - b.zcr) / maxOf(a.zcr, b.zcr, 0.05f)
        val zcrScore = (1f - zcrDiff * 1.4f).coerceIn(0f, 1f)

        // 3. Band energy cosine similarity (30% weight)
        val n = minOf(a.bandEnergies.size, b.bandEnergies.size)
        var dot = 0f
        var magA = 0f
        var magB = 0f
        for (i in 0 until n) {
            dot += a.bandEnergies[i] * b.bandEnergies[i]
            magA += a.bandEnergies[i] * a.bandEnergies[i]
            magB += b.bandEnergies[i] * b.bandEnergies[i]
        }
        val bandScore = if (magA > 0f && magB > 0f) {
            (dot / (sqrt(magA) * sqrt(magB))).coerceIn(0f, 1f)
        } else 0.5f

        return (pitchScore * 0.45f + zcrScore * 0.25f + bandScore * 0.30f).coerceIn(0f, 1f)
    }
}
