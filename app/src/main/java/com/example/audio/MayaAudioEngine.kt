package com.example.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sqrt

enum class MayaAudioState {
    IDLE,
    LISTENING,
    SPEAKING
}

private data class StampedPcmChunk(
    val generation: Long,
    val bytes: ByteArray
)

/**
 * Unified Zero-Lag, Zero-Beep Continuous Streaming Audio Engine (`MayaAudioEngine`):
 * - Captures raw 16kHz, 16-bit, mono PCM audio via `AudioRecord` (`VOICE_COMMUNICATION`)
 *   with hardware `AcousticEchoCanceler` + `NoiseSuppressor`.
 * - **Continuous Live Streaming + Low-Threshold VAD (`0.008f`):** While the Gemini Live WebSocket
 *   is open (`continuousLiveStreamEnabled = true`), streams EVERY 16kHz PCM frame directly to
 *   Gemini Live so Google's built-in server-side VAD handles turn-taking and barge-in without
 *   ever dropping quiet indoor speech as zero bytes!
 * - **Wake-on-Voice during 20s Auto-Sleep:** When the WebSocket sleeps (`continuousLiveStreamEnabled = false`),
 *   keeps low-threshold (`0.008f`) RMS detection + 300ms pre-roll ready so speaking immediately wakes
 *   the session.
 * - **Single `MODE_STREAM` 24kHz `AudioTrack` + Instant Flush:** Plays incoming 24kHz PCM chunks
 *   immediately in `<500ms` with zero sentence-buffering delay, and fires [onPlaybackFinished] once
 *   Maya finishes speaking so mic listening automatically stays active.
 */
class MayaAudioEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onMicPcmChunk: (ByteArray) -> Unit,
    private val onVoiceActivityDetected: (Float) -> Unit,
    private val onVisualizerUpdate: (waveform: List<Float>, lipSync: Float, isSpeaking: Boolean) -> Unit,
    private val onAudioStateChanged: (MayaAudioState) -> Unit = {},
    private val onSpeechBurstStarted: () -> Unit = {},
    private val onPlaybackFinished: () -> Unit = {},
    private val onFallbackUtteranceCaptured: (wav16kBytes: ByteArray, avgRms: Float) -> Unit = { _, _ -> },
    private val onMicCaptureStatusChanged: (status: String, bytesCaptured: Long) -> Unit = { _, _ -> }
) {
    companion object {
        private const val TAG = "MayaAudioEngine"
        private const val CAPTURE_SAMPLE_RATE = 16000
        private const val PLAYBACK_SAMPLE_RATE = 24000
        private const val ANTI_SELF_TRIGGER_TAIL_MS = 260L
        private const val VAD_RMS_THRESHOLD = 0.008f // Low indoor speech threshold — never drops normal speech!
        private const val SPEECH_HANGOVER_MS = 900L
        private const val PRE_ROLL_FRAMES = 6 // 300ms pre-roll
        private const val FALLBACK_SILENCE_FINISH_MS = 850L
        private const val FALLBACK_MIN_SPEECH_BYTES = 9600 // >= 0.3s of 16kHz PCM16
        private const val FALLBACK_MAX_SPEECH_BYTES = 32000 * 10 // max 10s buffer
        private const val MAX_BIOMETRIC_SAMPLE_BYTES = 32000 * 3 // latest 3s of user speech
        private const val BAR_COUNT = 22
    }

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var recordJob: Job? = null
    private var micZeroByteWatchdogJob: Job? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val totalBytesCaptured = AtomicLong(0L)

    private var audioTrack: AudioTrack? = null
    private var audioTrackSampleRate: Int = PLAYBACK_SAMPLE_RATE
    private val playbackLock = Any()

    private val audioStateRef = AtomicReference(MayaAudioState.IDLE)
    private val isRecording = AtomicBoolean(false)
    private val hasAudioFocus = AtomicBoolean(false)
    private val isSpeakingAudioTrack = AtomicBoolean(false)
    private val isExternalTtsSpeaking = AtomicBoolean(false)
    private val lastSpeakerEndTimeMs = AtomicLong(0L)
    private val fallbackCaptureEnabled = AtomicBoolean(false)
    private val continuousLiveStreamEnabled = AtomicBoolean(true)

    // Atomic playback generation: incremented on every barge-in/flush so older chunks drop instantly
    private val playbackGeneration = AtomicLong(0L)

    // Rolling capture of the most recent speech burst (for optional Strict Voice Lock verification)
    private val recentSpeechLock = Any()
    private val recentSpeechBuf = ByteArrayOutputStream()

    // Single ordered stream channel for live 24kHz PCM chunks
    private var liveChunkChannel = Channel<StampedPcmChunk>(Channel.UNLIMITED)
    private var playbackWorkerJob: Job? = null
    private var finishSpeakingJob: Job? = null

    val audioState: MayaAudioState
        get() = audioStateRef.get()

    val isListeningActive: Boolean
        get() = isRecording.get()

    val isMayaActivelySpeaking: Boolean
        get() = isSpeakingAudioTrack.get() || isExternalTtsSpeaking.get()

    /**
     * Echo / Anti-Self-Trigger Gate:
     * True while AudioTrack or fallback TTS is actively speaking OR during the short 260ms cooldown tail.
     */
    val isMicGatedByAntiSelfTrigger: Boolean
        get() = isSpeakingAudioTrack.get() || isExternalTtsSpeaking.get() ||
            (System.currentTimeMillis() - lastSpeakerEndTimeMs.get()) < ANTI_SELF_TRIGGER_TAIL_MS

    fun setExternalSpeakingState(isSpeaking: Boolean) {
        isExternalTtsSpeaking.set(isSpeaking)
        if (isSpeaking) {
            lastSpeakerEndTimeMs.set(System.currentTimeMillis())
            updateState(MayaAudioState.SPEAKING)
        } else {
            lastSpeakerEndTimeMs.set(System.currentTimeMillis())
            if (!isSpeakingAudioTrack.get()) {
                updateState(if (isRecording.get()) MayaAudioState.LISTENING else MayaAudioState.IDLE)
            }
        }
    }

    init {
        startPlaybackWorker()
    }

    fun setRestFallbackCaptureMode(enabled: Boolean) {
        fallbackCaptureEnabled.set(enabled)
    }

    /**
     * When true (Live WebSocket connected), streams raw 16kHz PCM continuously to Gemini Live
     * so server-side VAD handles turn-taking and barge-in seamlessly.
     * When false (20s Auto-Sleep), stays silent locally until RMS crosses [VAD_RMS_THRESHOLD].
     */
    fun setContinuousLiveStreaming(enabled: Boolean) {
        continuousLiveStreamEnabled.set(enabled)
    }

    fun getLatestSpeechBurstPcm(): ByteArray = synchronized(recentSpeechLock) {
        recentSpeechBuf.toByteArray()
    }

    /**
     * Cleanly restarts `AudioRecord` (useful when waking from 20s Auto-Sleep or recovering
     * after another app/keyboard held audio focus).
     */
    @SuppressLint("MissingPermission")
    fun restartMicrophoneCapture(): Boolean {
        stopMicrophoneCapture()
        return startMicrophoneCapture()
    }

    @SuppressLint("MissingPermission")
    fun startMicrophoneCapture(): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO permission missing — microphone capture blocked.")
            onMicCaptureStatusChanged("Mic Permission Missing", 0L)
            return false
        }

        if (isRecording.get() && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            return true
        }
        if (isRecording.get()) {
            stopMicrophoneCapture()
        }

        if (!requestMicAudioFocus()) {
            Log.w(TAG, "AudioFocus denied — another app/call holds microphone focus.")
            onMicCaptureStatusChanged("Audio Focus Denied", 0L)
            return false
        }

        val minBuf = AudioRecord.getMinBufferSize(
            CAPTURE_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        return try {
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                CAPTURE_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                abandonMicAudioFocus()
                onMicCaptureStatusChanged("Mic Init Failed", 0L)
                return false
            }

            // Attach hardware AcousticEchoCanceler & NoiseSuppressor on the exact capture session
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = runCatching {
                    AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = runCatching {
                    NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            }

            audioRecord = recorder
            totalBytesCaptured.set(0L)
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.w(TAG, "AudioRecord failed to enter RECORDSTATE_RECORDING (mic may be held by another app).")
                stopMicrophoneCapture()
                onMicCaptureStatusChanged("Mic Busy / 0 B Captured", 0L)
                return false
            }

            isRecording.set(true)
            onMicCaptureStatusChanged("Listening (starting)", 0L)
            updateState(if (isSpeakingAudioTrack.get()) MayaAudioState.SPEAKING else MayaAudioState.LISTENING)

            // 0-byte capture watchdog: surface clear telemetry if hardware yields 0 bytes after 2.5s
            micZeroByteWatchdogJob?.cancel()
            micZeroByteWatchdogJob = scope.launch(Dispatchers.IO) {
                delay(2_500L)
                if (isRecording.get() && totalBytesCaptured.get() == 0L) {
                    Log.w(TAG, "0 bytes captured from AudioRecord after 2.5s.")
                    onMicCaptureStatusChanged("0 B Captured — Check Mic Focus/Permission", 0L)
                }
            }

            recordJob = scope.launch(Dispatchers.IO) {
                val frameBytes = ByteArray(1600) // 50ms chunks at 16kHz PCM16 Mono (ultra-low latency)
                val preRollQueue = ArrayDeque<ByteArray>(PRE_ROLL_FRAMES + 1)
                var isStreamingSpeechBurst = false
                var lastSpeechEnergyMs = 0L
                var emittedFirstBytes = false

                val fallbackBuf = ByteArrayOutputStream()
                var inFallbackSpeech = false
                var fallbackLastVoiceMs = 0L
                var fallbackRmsSum = 0f
                var fallbackRmsCount = 0

                while (isActive && isRecording.get()) {
                    val read = recorder.read(frameBytes, 0, frameBytes.size)
                    if (read <= 0) {
                        if (read < 0) {
                            Log.w(TAG, "AudioRecord read error code=$read")
                            onMicCaptureStatusChanged("Mic Read Error ($read)", totalBytesCaptured.get())
                            delay(80L)
                        }
                        continue
                    }

                    if (!hasAudioFocus.get()) {
                        preRollQueue.clear()
                        isStreamingSpeechBurst = false
                        delay(60L)
                        continue
                    }

                    val capturedNow = totalBytesCaptured.addAndGet(read.toLong())
                    if (!emittedFirstBytes) {
                        emittedFirstBytes = true
                        onMicCaptureStatusChanged("Capturing", capturedNow)
                    }

                    // Echo guard while Maya's AudioTrack is playing + short 260ms tail
                    if (isMicGatedByAntiSelfTrigger) {
                        preRollQueue.clear()
                        isStreamingSpeechBurst = false
                        if (inFallbackSpeech) {
                            fallbackBuf.reset()
                            inFallbackSpeech = false
                            fallbackRmsSum = 0f
                            fallbackRmsCount = 0
                        }
                        continue
                    }

                    if (audioStateRef.get() != MayaAudioState.LISTENING) {
                        updateState(MayaAudioState.LISTENING)
                    }

                    val chunk = frameBytes.copyOf(read)
                    val rms = computePcm16Rms(chunk)
                    val now = System.currentTimeMillis()
                    val isSpeechFrame = rms >= VAD_RMS_THRESHOLD

                    val bars = computeWaveformBars(chunk, rms)
                    onVisualizerUpdate(bars, 0f, false)

                    if (isSpeechFrame) {
                        lastSpeechEnergyMs = now
                        onVoiceActivityDetected(rms)
                        if (!isStreamingSpeechBurst) {
                            isStreamingSpeechBurst = true
                            synchronized(recentSpeechLock) {
                                recentSpeechBuf.reset()
                                for (pre in preRollQueue) {
                                    recentSpeechBuf.write(pre)
                                }
                            }
                            onSpeechBurstStarted()
                            if (!continuousLiveStreamEnabled.get()) {
                                while (preRollQueue.isNotEmpty()) {
                                    onMicPcmChunk(preRollQueue.removeFirst())
                                }
                            }
                        }
                        synchronized(recentSpeechLock) {
                            if (recentSpeechBuf.size() < MAX_BIOMETRIC_SAMPLE_BYTES) {
                                recentSpeechBuf.write(chunk)
                            }
                        }
                    } else if (isStreamingSpeechBurst && now - lastSpeechEnergyMs >= SPEECH_HANGOVER_MS) {
                        isStreamingSpeechBurst = false
                        preRollQueue.clear()
                    }

                    // CONTINUOUS LIVE STREAMING: while WebSocket is active, stream EVERY PCM chunk so
                    // Gemini Live's server-side VAD handles turn-taking & never drops soft indoor speech!
                    if (continuousLiveStreamEnabled.get()) {
                        onMicPcmChunk(chunk)
                    } else if (isSpeechFrame || isStreamingSpeechBurst) {
                        onMicPcmChunk(chunk)
                    } else {
                        if (preRollQueue.size >= PRE_ROLL_FRAMES) {
                            preRollQueue.removeFirst()
                        }
                        preRollQueue.addLast(chunk)
                    }

                    // Silent VAD utterance capture for REST backup only when Live WebSocket is unavailable
                    if (fallbackCaptureEnabled.get()) {
                        if (isSpeechFrame) {
                            if (!inFallbackSpeech) {
                                fallbackBuf.reset()
                                for (pre in preRollQueue) {
                                    fallbackBuf.write(pre)
                                }
                                inFallbackSpeech = true
                                fallbackRmsSum = 0f
                                fallbackRmsCount = 0
                            }
                            if (fallbackBuf.size() < FALLBACK_MAX_SPEECH_BYTES) {
                                fallbackBuf.write(chunk)
                                fallbackRmsSum += rms
                                fallbackRmsCount++
                            }
                            fallbackLastVoiceMs = now
                        } else if (inFallbackSpeech) {
                            if (fallbackBuf.size() < FALLBACK_MAX_SPEECH_BYTES) {
                                fallbackBuf.write(chunk)
                            }
                            if (now - fallbackLastVoiceMs >= FALLBACK_SILENCE_FINISH_MS) {
                                val pcmCaptured = fallbackBuf.toByteArray()
                                val avgRms = if (fallbackRmsCount > 0) (fallbackRmsSum / fallbackRmsCount) else 0.3f
                                fallbackBuf.reset()
                                inFallbackSpeech = false
                                fallbackRmsSum = 0f
                                fallbackRmsCount = 0
                                if (pcmCaptured.size >= FALLBACK_MIN_SPEECH_BYTES) {
                                    val wav = wrapPcm16AsWav(pcmCaptured, CAPTURE_SAMPLE_RATE)
                                    onFallbackUtteranceCaptured(wav, avgRms)
                                }
                            }
                        }
                    } else if (inFallbackSpeech) {
                        fallbackBuf.reset()
                        inFallbackSpeech = false
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start silent AudioRecord: ${e.message}")
            stopMicrophoneCapture()
            false
        }
    }

    fun stopMicrophoneCapture() {
        isRecording.set(false)
        micZeroByteWatchdogJob?.cancel()
        micZeroByteWatchdogJob = null
        recordJob?.cancel()
        recordJob = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        abandonMicAudioFocus()
        onMicCaptureStatusChanged("Stopped", totalBytesCaptured.get())
        if (!isSpeakingAudioTrack.get()) {
            updateState(MayaAudioState.IDLE)
            onVisualizerUpdate(List(BAR_COUNT) { 0.12f }, 0f, false)
        }
    }

    private fun requestMicAudioFocus(): Boolean {
        val am = audioManager ?: run {
            hasAudioFocus.set(true)
            return true
        }
        return runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change ->
                    when (change) {
                        AudioManager.AUDIOFOCUS_GAIN -> {
                            hasAudioFocus.set(true)
                            onMicCaptureStatusChanged("Capturing", totalBytesCaptured.get())
                        }
                        AudioManager.AUDIOFOCUS_LOSS,
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                            hasAudioFocus.set(false)
                            Log.w(TAG, "Audio focus lost (code=$change) — pausing mic stream.")
                            onMicCaptureStatusChanged("Audio Focus Lost", totalBytesCaptured.get())
                        }
                    }
                }
                .build()
            audioFocusRequest = req
            val granted = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            hasAudioFocus.set(granted)
            granted
        }.getOrElse {
            hasAudioFocus.set(false)
            false
        }
    }

    private fun abandonMicAudioFocus() {
        hasAudioFocus.set(false)
        val am = audioManager ?: return
        val req = audioFocusRequest ?: return
        runCatching { am.abandonAudioFocusRequest(req) }
        audioFocusRequest = null
    }

    /**
     * Enqueues a live 24kHz PCM16 Mono chunk from Gemini Live (`Aoede` voice) directly into
     * Maya's single `MODE_STREAM` `AudioTrack` worker. Immediately switches state to `SPEAKING`.
     */
    fun enqueueLivePcm24kChunk(pcmBytes: ByteArray) {
        if (pcmBytes.isEmpty()) return
        finishSpeakingJob?.cancel()
        val gen = playbackGeneration.get()
        if (!isSpeakingAudioTrack.getAndSet(true)) {
            updateState(MayaAudioState.SPEAKING)
        }
        lastSpeakerEndTimeMs.set(System.currentTimeMillis())
        liveChunkChannel.trySend(StampedPcmChunk(gen, pcmBytes))
    }

    /**
     * Signals that the current Gemini Live model turn finished streaming audio.
     * Waits briefly for the remaining buffered audio to drain, then releases the playback
     * gate cleanly so mic listening resumes automatically.
     */
    fun markLiveTurnAudioComplete() {
        val genAtComplete = playbackGeneration.get()
        finishSpeakingJob?.cancel()
        finishSpeakingJob = scope.launch(Dispatchers.IO) {
            while (!liveChunkChannel.isEmpty && isActive && playbackGeneration.get() == genAtComplete) {
                delay(30L)
            }
            delay(140L)
            if (liveChunkChannel.isEmpty && playbackGeneration.get() == genAtComplete) {
                isSpeakingAudioTrack.set(false)
                lastSpeakerEndTimeMs.set(System.currentTimeMillis())
                onVisualizerUpdate(List(BAR_COUNT) { 0.12f }, 0f, false)
                delay(ANTI_SELF_TRIGGER_TAIL_MS)
                if (!isSpeakingAudioTrack.get() && playbackGeneration.get() == genAtComplete) {
                    updateState(if (isRecording.get()) MayaAudioState.LISTENING else MayaAudioState.IDLE)
                    onPlaybackFinished()
                }
            }
        }
    }

    /**
     * Plays a complete 24kHz PCM16 buffer through the SAME single `AudioTrack` (backup path only).
     * Immediately flushes any prior audio first and aborts instantly if a newer generation starts.
     */
    fun playPcm16Blocking(pcmBytes: ByteArray, sampleRateHz: Int = PLAYBACK_SAMPLE_RATE) {
        if (pcmBytes.isEmpty()) return
        stopPlaybackImmediately()
        val myGen = playbackGeneration.get()
        isSpeakingAudioTrack.set(true)
        updateState(MayaAudioState.SPEAKING)
        lastSpeakerEndTimeMs.set(System.currentTimeMillis())

        val bytesPerFrame = ((sampleRateHz * 2) / 20).coerceAtLeast(1200) and 0xFFFFFFFE.toInt() // 50ms slices
        try {
            val track = ensureAudioTrack(sampleRateHz)
            synchronized(playbackLock) {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    track.play()
                }
            }
            var offset = 0
            while (offset < pcmBytes.size && isSpeakingAudioTrack.get() && playbackGeneration.get() == myGen) {
                val len = minOf(bytesPerFrame, pcmBytes.size - offset)
                val slice = pcmBytes.copyOfRange(offset, offset + len)
                writeSliceWithVisualizer(track, slice, myGen)
                offset += len
            }
        } finally {
            if (playbackGeneration.get() == myGen) {
                isSpeakingAudioTrack.set(false)
                lastSpeakerEndTimeMs.set(System.currentTimeMillis())
                onVisualizerUpdate(List(BAR_COUNT) { 0.12f }, 0f, false)
                scope.launch(Dispatchers.IO) {
                    delay(ANTI_SELF_TRIGGER_TAIL_MS)
                    if (!isSpeakingAudioTrack.get() && playbackGeneration.get() == myGen) {
                        updateState(if (isRecording.get()) MayaAudioState.LISTENING else MayaAudioState.IDLE)
                        onPlaybackFinished()
                    }
                }
            }
        }
    }

    /**
     * ZERO STALE AUDIO QUEUE / INSTANT BARGE-IN FLUSH:
     * Immediately increments [playbackGeneration], calls `audioTrack.pause()` and `audioTrack.flush()`,
     * and drains every pending PCM chunk so old audio NEVER plays later.
     */
    fun stopPlaybackImmediately() {
        playbackGeneration.incrementAndGet()
        finishSpeakingJob?.cancel()
        isSpeakingAudioTrack.set(false)
        lastSpeakerEndTimeMs.set(System.currentTimeMillis())

        while (liveChunkChannel.tryReceive().isSuccess) {
            // Drain stale buffered audio chunks immediately
        }

        synchronized(playbackLock) {
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
            }
        }
        onVisualizerUpdate(List(BAR_COUNT) { 0.12f }, 0f, false)
        updateState(if (isRecording.get()) MayaAudioState.LISTENING else MayaAudioState.IDLE)
    }

    private fun startPlaybackWorker() {
        playbackWorkerJob?.cancel()
        playbackWorkerJob = scope.launch(Dispatchers.IO) {
            for (stamped in liveChunkChannel) {
                if (!isActive) break
                if (stamped.generation != playbackGeneration.get()) continue
                if (!isSpeakingAudioTrack.get()) continue

                val track = ensureAudioTrack(PLAYBACK_SAMPLE_RATE)
                synchronized(playbackLock) {
                    if (stamped.generation != playbackGeneration.get()) continue
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        runCatching { track.play() }
                    }
                }
                val chunk = stamped.bytes
                val sliceSize = 2400 // 50ms @ 24kHz PCM16 Mono for smooth VRM lip-sync + fast flush abort
                var offset = 0
                while (offset < chunk.size &&
                    isSpeakingAudioTrack.get() &&
                    stamped.generation == playbackGeneration.get()
                ) {
                    val len = minOf(sliceSize, chunk.size - offset)
                    val slice = if (offset == 0 && len == chunk.size) chunk else chunk.copyOfRange(offset, offset + len)
                    writeSliceWithVisualizer(track, slice, stamped.generation)
                    offset += len
                }
            }
        }
    }

    private fun writeSliceWithVisualizer(track: AudioTrack, slice: ByteArray, gen: Long) {
        if (gen != playbackGeneration.get()) return
        val rms = computePcm16Rms(slice)
        val lipSync = (rms * 3.5f).coerceIn(0.06f, 1.0f)
        val bars = computeWaveformBars(slice, rms)
        onVisualizerUpdate(bars, lipSync, true)
        synchronized(playbackLock) {
            if (gen != playbackGeneration.get()) return
            runCatching {
                track.write(slice, 0, slice.size, AudioTrack.WRITE_BLOCKING)
            }.onFailure {
                Log.w(TAG, "AudioTrack write error: ${it.message}")
            }
        }
        lastSpeakerEndTimeMs.set(System.currentTimeMillis())
    }

    private fun ensureAudioTrack(sampleRateHz: Int = PLAYBACK_SAMPLE_RATE): AudioTrack {
        synchronized(playbackLock) {
            val safeRate = sampleRateHz.coerceIn(8000, 48000)
            audioTrack?.let { existing ->
                if (existing.state == AudioTrack.STATE_INITIALIZED && audioTrackSampleRate == safeRate) {
                    return existing
                }
                runCatching {
                    existing.pause()
                    existing.flush()
                    existing.release()
                }
                audioTrack = null
            }
            val minBuf = AudioTrack.getMinBufferSize(
                safeRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4800)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(safeRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBuf * 2)
                .build()
            audioTrack = track
            audioTrackSampleRate = safeRate
            return track
        }
    }

    private fun updateState(next: MayaAudioState) {
        val prev = audioStateRef.getAndSet(next)
        if (prev != next) {
            onAudioStateChanged(next)
        }
    }

    fun release() {
        stopMicrophoneCapture()
        stopPlaybackImmediately()
        playbackWorkerJob?.cancel()
        liveChunkChannel.close()
        synchronized(playbackLock) {
            runCatching { audioTrack?.release() }
            audioTrack = null
        }
    }

    private fun wrapPcm16AsWav(pcmBytes: ByteArray, sampleRate: Int): ByteArray {
        val out = ByteArrayOutputStream(44 + pcmBytes.size)
        DataOutputStream(out).use { dos ->
            dos.writeBytes("RIFF")
            dos.writeInt(Integer.reverseBytes(36 + pcmBytes.size))
            dos.writeBytes("WAVE")
            dos.writeBytes("fmt ")
            dos.writeInt(Integer.reverseBytes(16))
            dos.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt())
            dos.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt())
            dos.writeInt(Integer.reverseBytes(sampleRate))
            dos.writeInt(Integer.reverseBytes(sampleRate * 2))
            dos.writeShort(java.lang.Short.reverseBytes(2.toShort()).toInt())
            dos.writeShort(java.lang.Short.reverseBytes(16.toShort()).toInt())
            dos.writeBytes("data")
            dos.writeInt(Integer.reverseBytes(pcmBytes.size))
            dos.write(pcmBytes)
        }
        return out.toByteArray()
    }

    private fun computePcm16Rms(pcmBytes: ByteArray): Float {
        if (pcmBytes.size < 2) return 0f
        val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        var sumSq = 0.0
        val sampleCount = pcmBytes.size / 2
        for (i in 0 until sampleCount) {
            val sample = buf.short.toDouble() / 32768.0
            sumSq += sample * sample
        }
        return sqrt(sumSq / sampleCount.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
    }

    private fun computeWaveformBars(pcmBytes: ByteArray, overallRms: Float): List<Float> {
        val sampleCount = pcmBytes.size / 2
        if (sampleCount < BAR_COUNT) return List(BAR_COUNT) { (overallRms * 2.5f).coerceIn(0.1f, 1f) }
        val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        val stride = (sampleCount / BAR_COUNT).coerceAtLeast(1)
        return List(BAR_COUNT) { barIdx ->
            var peak = 0f
            val start = barIdx * stride
            val end = (start + stride).coerceAtMost(sampleCount)
            for (s in start until end) {
                val v = abs(buf.getShort(s * 2).toFloat() / 32768f)
                if (v > peak) peak = v
            }
            (0.10f + (peak * 2.8f + overallRms * 1.4f) * 0.55f).coerceIn(0.10f, 1.0f)
        }
    }
}
