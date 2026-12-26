package com.example.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Clean Android TextToSpeech fallback used strictly when Gemini Live WebSocket is disconnected
 * AND cloud Aoede TTS is unavailable or offline, so Maya always remains audible.
 */
class AndroidTtsFallbackPlayer(
    context: Context,
    private val onSpeakingStateChanged: (isSpeaking: Boolean, lipAmplitude: Float, voiceLabel: String) -> Unit,
    private val onFinished: () -> Unit = {}
) : TextToSpeech.OnInitListener {

    companion object {
        private const val TAG = "AndroidTtsFallback"
        private const val VOICE_LABEL = "Android TTS Fallback"
    }

    private val appContext = context.applicationContext
    private val isReady = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)
    private val isSpeakingRef = AtomicBoolean(false)

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var pendingText: String? = null

    @Volatile
    private var lastUtteranceId: String? = null

    @Volatile
    private var currentEmotionTag: String = "WARM"

    fun setEmotionTag(tag: String) {
        currentEmotionTag = tag.uppercase(Locale.ROOT)
    }

    init {
        runCatching {
            tts = TextToSpeech(appContext, this)
        }.onFailure { err ->
            Log.w(TAG, "Failed to initialize Android TTS fallback: ${err.message}")
        }
    }

    override fun onInit(status: Int) {
        if (isReleased.get()) return
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "Android TTS init returned error status=$status")
            isReady.set(false)
            return
        }

        // Prefer natural Hindi/Indian English female voice when installed on device
        runCatching {
            val targetLocales = listOf(
                Locale.forLanguageTag("hi-IN"),
                Locale.forLanguageTag("en-IN"),
                Locale.US
            )
            var chosenLocale = Locale.forLanguageTag("en-IN")
            for (loc in targetLocales) {
                val avail = engine.isLanguageAvailable(loc)
                if (avail >= TextToSpeech.LANG_AVAILABLE) {
                    chosenLocale = loc
                    break
                }
            }
            engine.language = chosenLocale
            val preferredVoice = engine.voices
                ?.filter { v ->
                    v.locale.language.equals(chosenLocale.language, ignoreCase = true) &&
                        !v.isNetworkConnectionRequired
                }
                ?.firstOrNull { v ->
                    val name = v.name.lowercase(Locale.ROOT)
                    name.contains("female") || name.contains("hia") || name.contains("hin") ||
                        name.contains("en-in-x-enc") || name.contains("en-in-x-ene") || name.contains("sfg")
                }
            if (preferredVoice != null) {
                engine.voice = preferredVoice
            }
            engine.setPitch(1.06f)
            engine.setSpeechRate(0.98f)
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                isSpeakingRef.set(true)
                onSpeakingStateChanged(true, 0.48f, VOICE_LABEL)
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId != null && lastUtteranceId != null && utteranceId != lastUtteranceId) {
                    return // mid-reply sentence finished; wait for the final cue
                }
                lastUtteranceId = null
                isSpeakingRef.set(false)
                onSpeakingStateChanged(false, 0f, VOICE_LABEL)
                onFinished()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                isSpeakingRef.set(false)
                onSpeakingStateChanged(false, 0f, VOICE_LABEL)
                onFinished()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                isSpeakingRef.set(false)
                onSpeakingStateChanged(false, 0f, VOICE_LABEL)
                onFinished()
            }
        })

        isReady.set(true)
        val queued = pendingText
        pendingText = null
        if (!queued.isNullOrBlank()) {
            speakInternal(engine, queued)
        }
    }

    fun speak(rawText: String): Boolean {
        if (isReleased.get()) return false
        val clean = sanitize(rawText)
        if (clean.isBlank()) return false
        val engine = tts ?: return false
        if (!isReady.get()) {
            pendingText = clean
            return true
        }
        return speakInternal(engine, clean)
    }

    private fun speakInternal(engine: TextToSpeech, text: String): Boolean {
        return runCatching {
            // Natural cadence: split into short phrases with pauses and slight rate/pitch changes
            // so the fallback voice sounds like a person talking, not a flat robot reader.
            val cues = NaturalSpeechCadence.plan(text, currentEmotionTag)
            if (cues.isEmpty()) {
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "maya_tts_${UUID.randomUUID()}")
                return true
            }
            engine.setPitch(1.06f)
            engine.setSpeechRate(0.98f)
            var lastId = ""
            cues.forEachIndexed { index, cue ->
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                    putFloat(TextToSpeech.Engine.KEY_PARAM_PAN, 0f)
                }
                val utteranceId = "maya_tts_${UUID.randomUUID()}"
                val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                // Vary pitch/rate per cue without re-initializing the engine.
                engine.setPitch(cue.pitch)
                engine.setSpeechRate(cue.rate)
                val rc = engine.speak(cue.text, queueMode, params, utteranceId)
                if (rc != TextToSpeech.SUCCESS) {
                    if (index == 0) return@runCatching false
                    return@forEachIndexed
                }
                lastId = utteranceId
                if (cue.pauseMsAfter > 0L) {
                    val pauseId = "maya_tts_pause_${UUID.randomUUID()}"
                    val pauseRc = engine.playSilentUtterance(cue.pauseMsAfter, TextToSpeech.QUEUE_ADD, pauseId)
                    if (pauseRc == TextToSpeech.SUCCESS) {
                        // Pause utterance does not count as speech completion.
                    }
                }
            }
            lastUtteranceId = lastId.ifBlank { null }
            true
        }.getOrElse { err ->
            Log.w(TAG, "Android TTS speak error: ${err.message}")
            isSpeakingRef.set(false)
            false
        }
    }

    fun stop() {
        pendingText = null
        if (isSpeakingRef.getAndSet(false)) {
            onSpeakingStateChanged(false, 0f, VOICE_LABEL)
        }
        runCatching { tts?.stop() }
    }

    fun release() {
        isReleased.set(true)
        pendingText = null
        isReady.set(false)
        isSpeakingRef.set(false)
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    private fun sanitize(raw: String): String = raw
        .replace(Regex("""\[BHAAV\s*:\s*[A-Z_]+\s*]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[*_`#~]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
}
