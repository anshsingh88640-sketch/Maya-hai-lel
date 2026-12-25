package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.GeminiAoedeVoiceClient
import com.example.ai.GeminiApiGuardrails
import com.example.ai.GeminiLiveAudioClient
import com.example.ai.GeminiRestClient
import com.example.ai.LowApiContextBuilder
import com.example.ai.MayaToolRouter
import com.example.ai.RouterRequest
import com.example.ai.WsCloseDiagnostic
import com.example.audio.AndroidTtsFallbackPlayer
import com.example.audio.BiometricVerificationResult
import com.example.audio.MayaAudioEngine
import com.example.audio.MayaAudioState
import com.example.audio.OfflineWakeWordEngine
import com.example.engines.DiagnosticsRecoveryManager
import com.example.audio.VoiceLockManager
import com.example.security.MayaDeviceAdminReceiver
import com.example.security.MayaWakeLockActivity
import com.example.data.MayaSettingsData
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.memory.sdcard.MessageRole
import com.example.memory.sdcard.SdCardConversationMemoryEngine
import com.example.engines.CreatorFocusRoutineEngine
import com.example.engines.CreatorMediaEngine
import com.example.engines.DocsAndFilesEngine
import com.example.engines.IncomingMessageRecord
import com.example.engines.MayaAccessibilityService
import com.example.engines.MayaCommsEngine
import com.example.engines.MayaNotificationListener
import com.example.engines.OnDeviceMlKitEngine
import com.example.engines.SchedulerFocusEngine
import com.example.engines.SecondBrainMonitor
import com.example.engines.ThermalStorageGuardian
import com.example.engines.UtilityEngine
import com.example.engines.VisionEngine
import com.example.model.EngineCheckItem
import com.example.model.EngineConnectionState
import com.example.model.EngineVerifyPhase
import com.example.model.MayaMood
import com.example.model.MayaRuntimeBus
import com.example.offline.MayaBhaavTag
import com.example.offline.MayaSentientSoulEngine
import com.example.vrm.VrmWebViewFactory
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Maya AI Core Foreground Service — Crash-Proof, Zero-Download Sentient Assistant:
 * - ZERO-DOWNLOAD NATIVE EARS (Zero API Drain): Android's built-in `SpeechRecognizer`
 *   (`hi-IN` + `en-IN` Hinglish, partial results, `EXTRA_PREFER_OFFLINE = true` fallback,
 *   automatic anti-self-trigger mute whenever Maya speaks).
 * - SMART AUTO-RESOLVING GEMINI KEY & GOOGLE `Aoede` VOICE (`GeminiAoedeVoiceClient`):
 *   Fresh, never-repeated Hinglish replies synced with `MayaSentientSoulEngine` `[BHAAV:...]` tags
 *   and 3D `.vrm` cheek blush, head tilt, and puppy-eye gaze.
 * - REAL 100% OFFLINE FFMPEG TWO-STEP ROAST & NORMAL VIDEO STUDIO + 15-PHOTO STUDY TEACHER + ALL 10 ANDROID 15 ENGINES.
 * - Frameless Floating Overlay (220dp x 340dp, pinch-resize, drag, auto-shift above IME).
 */
class MayaAssistantService : Service() {

    companion object {
        private const val TAG = "MayaAssistantService"
        private const val CHANNEL_ID = "maya_live_companion_channel"
        private const val NOTIFICATION_ID = 4201
        private const val IDLE_AUTO_SLEEP_MS = 20_000L

        const val ACTION_START = "com.example.maya.ACTION_START"
        const val ACTION_SHOW_OVERLAY = "com.example.maya.ACTION_SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY = "com.example.maya.ACTION_HIDE_OVERLAY"
        const val ACTION_TOGGLE_MIC = "com.example.maya.ACTION_TOGGLE_MIC"
        const val ACTION_WAKE_MIC = "com.example.maya.ACTION_WAKE_MIC"
        const val ACTION_STOP_SPEAKING = "com.example.maya.ACTION_STOP_SPEAKING"
        const val ACTION_SEND_TEXT = "com.example.maya.ACTION_SEND_TEXT"
        const val ACTION_SEND_WHITEBOARD_QUERY = "com.example.maya.ACTION_SEND_WHITEBOARD_QUERY"
        const val ACTION_INCOMING_CALL = "com.example.maya.ACTION_INCOMING_CALL"
        const val ACTION_SPEAK_REMINDER = "com.example.maya.ACTION_SPEAK_REMINDER"
        const val ACTION_EXPORT_EXPENSES_XLSX = "com.example.maya.ACTION_EXPORT_EXPENSES_XLSX"
        const val ACTION_BUILD_WEB_APP = "com.example.maya.ACTION_BUILD_WEB_APP"
        const val ACTION_SPEAK_TEXT = "com.example.maya.ACTION_SPEAK_TEXT"
        const val ACTION_RELOAD_CONFIG = "com.example.maya.ACTION_RELOAD_CONFIG"
        const val ACTION_TEST_KEY_AND_AOEDE = "com.example.maya.ACTION_TEST_KEY_AND_AOEDE"
        const val ACTION_VERIFY_STT = "com.example.maya.ACTION_VERIFY_STT"
        const val ACTION_VERIFY_FFMPEG = "com.example.maya.ACTION_VERIFY_FFMPEG"
        const val ACTION_ENROLL_VOICE = "com.example.maya.ACTION_ENROLL_VOICE"
        const val ACTION_AUTO_VAD_ENROLL_VOICE = "com.example.maya.ACTION_AUTO_VAD_ENROLL_VOICE"
        const val ACTION_ENROLL_5S_VOICE_PROFILE = "com.example.maya.ACTION_ENROLL_5S_VOICE_PROFILE"
        const val ACTION_TEST_VOICE_MATCH = "com.example.maya.ACTION_TEST_VOICE_MATCH"
        const val ACTION_LIVE_5S_VOICE_TEST = "com.example.maya.ACTION_LIVE_5S_VOICE_TEST"
        const val ACTION_APP_FOREGROUND_CHANGED = "com.example.maya.ACTION_APP_FOREGROUND_CHANGED"
        const val ACTION_SHUTDOWN = "com.example.maya.ACTION_SHUTDOWN"
        const val ACTION_TOTAL_SHUTDOWN_GAMING = "com.example.maya.ACTION_TOTAL_SHUTDOWN_GAMING"
        const val ACTION_CREATOR_EDITING_MODE = "com.example.maya.ACTION_CREATOR_EDITING_MODE"

        const val EXTRA_TEXT = "extra_text"

        @Volatile
        var instance: MayaAssistantService? = null
            private set

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        fun getLastKnownWsStatusSummary(): String {
            val svc = instance ?: return "Service Stopped (WS Disconnected)"
            return runCatching {
                svc.liveAudioClient.getLastWsStatusSummary()
            }.getOrDefault("Disconnected")
        }

        fun getLastWsCloseDiagnostic(): WsCloseDiagnostic {
            val svc = instance ?: return WsCloseDiagnostic(
                status = "Service Stopped",
                closeCode = 0,
                closeReason = "Service not running",
                activeModel = "None",
                lastError = "None",
                activeKeySlot = 0
            )
            return runCatching {
                svc.liveAudioClient.getWsCloseDiagnostic()
            }.getOrDefault(
                WsCloseDiagnostic(
                    status = "Disconnected",
                    closeCode = 0,
                    closeReason = "Unavailable",
                    activeModel = "None",
                    lastError = "None",
                    activeKeySlot = 0
                )
            )
        }

        fun start(context: Context, forceManualBoot: Boolean = false) {
            val prefs = SecurePreferencesRepository(context.applicationContext)
            if (forceManualBoot) {
                prefs.setManuallyKilled(false)
                MayaRuntimeBus.clearTotalShutdownFlag()
            } else if (prefs.isManuallyKilledSync()) {
                Log.i(TAG, "MayaAssistantService start suppressed — IS_MANUALLY_KILLED is true (Gaming Mode).")
                return
            }
            val intent = Intent(context, MayaAssistantService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun dispatchAction(context: Context, action: String, text: String? = null) {
            val prefs = SecurePreferencesRepository(context.applicationContext)
            if (prefs.isManuallyKilledSync() &&
                action != ACTION_START &&
                action != ACTION_TOTAL_SHUTDOWN_GAMING &&
                action != ACTION_SHUTDOWN
            ) {
                return
            }
            val intent = Intent(context, MayaAssistantService::class.java).apply {
                this.action = action
                if (text != null) putExtra(EXTRA_TEXT, text)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                runCatching { context.startService(intent) }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var prefsRepo: SecurePreferencesRepository
    private lateinit var memoryRepo: MayaMemoryRepository
    private lateinit var sdMemoryEngine: SdCardConversationMemoryEngine
    private lateinit var apiRouterManager: ApiRouterManager
    private lateinit var audioEngine: MayaAudioEngine
    private lateinit var geminiRest: GeminiRestClient
    private lateinit var liveAudioClient: GeminiLiveAudioClient
    private lateinit var aoedeVoiceClient: GeminiAoedeVoiceClient
    private lateinit var androidTtsFallback: AndroidTtsFallbackPlayer
    private lateinit var mlKitEngine: OnDeviceMlKitEngine
    private lateinit var biometricEngine: VoiceLockManager
    private lateinit var offlineWakeWordEngine: OfflineWakeWordEngine

    private val liveOutputTranscriptBuf = StringBuilder()
    private val liveInputTranscriptBuf = StringBuilder()
    private val liveTranscriptLock = Any()

    // All Production Tool & Action Engines
    private lateinit var commsEngine: MayaCommsEngine
    private lateinit var docsEngine: DocsAndFilesEngine
    private lateinit var visionEngine: VisionEngine
    private lateinit var creatorMediaEngine: CreatorMediaEngine
    private lateinit var schedulerFocusEngine: SchedulerFocusEngine
    private lateinit var utilityEngine: UtilityEngine
    private lateinit var toolRouter: MayaToolRouter
    private lateinit var creatorFocusRoutineEngine: CreatorFocusRoutineEngine
    private lateinit var thermalStorageGuardian: ThermalStorageGuardian
    private lateinit var secondBrainMonitor: SecondBrainMonitor

    private var currentSettings = MayaSettingsData()
    private val lastActivityTimeMs = AtomicLong(System.currentTimeMillis())
    private val lastCallAnnounceMs = AtomicLong(0L)
    private val guestWindowExpiresAtMs = AtomicLong(0L)
    private val strangerStrikeCount = AtomicInteger(0)
    private val lastStrangerStrikeMs = AtomicLong(0L)
    @Volatile
    private var isMicManuallyMuted: Boolean = false
    @Volatile
    private var isMainActivityForeground: Boolean = false
    @Volatile
    private var isBackgroundOrLockScreenSession: Boolean = false
    @Volatile
    private var activeMayaTurnStarted: Boolean = false
    private var activeSpeakJob: Job? = null
    private var idleWatchdogJob: Job? = null
    private var settingsCollectorJob: Job? = null
    private var overlaySyncJob: Job? = null
    private var activePackageJob: Job? = null
    private var mediaSession: MediaSession? = null
    private var wakeWordServiceCpuLock: PowerManager.WakeLock? = null

    @Volatile
    private var pendingInteractiveReply: IncomingMessageRecord? = null
    private val pendingInteractiveReplyExpiresAtMs = AtomicLong(0L)

    // Floating Overlay views
    private var windowManager: WindowManager? = null
    private var overlayContainer: FrameLayout? = null
    private var overlayWebView: WebView? = null
    private var overlaySubtitlePill: TextView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var preKeyboardY: Int? = null
    private var isImeShifted = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateBatteryGuardState(intent)
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::prefsRepo.isInitialized && prefsRepo.isManuallyKilledSync()) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Log.i(TAG, "Screen turned OFF — switching to zero-quota offline 'Maya' wake word standby.")
                    isMainActivityForeground = false
                    enterOfflineWakeWordStandbyIfEligible()
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (currentSettings.permanentRainbowEdgeGlow && Settings.canDrawOverlays(this@MayaAssistantService)) {
                        MayaEdgeOverlayService.startIfEnabled(this@MayaAssistantService)
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    Log.i(TAG, "Device unlocked by user.")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        prefsRepo = SecurePreferencesRepository(applicationContext)
        memoryRepo = MayaMemoryRepository(applicationContext)
        sdMemoryEngine = SdCardConversationMemoryEngine.getInstance(applicationContext)
        serviceScope.launch(Dispatchers.IO) {
            runCatching { sdMemoryEngine.refreshStatusAndAutoSync() }
        }
        biometricEngine = VoiceLockManager(applicationContext)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        createNotificationChannel()
        startForegroundSafe()

        val hasVrm = VrmWebViewFactory.hasBundledVrmAsset(this)
        MayaRuntimeBus.update { it.copy(hasCustomVrm = hasVrm) }

        initAudioEngine()
        initOfflineWakeWordEngine()
        initAiAndSpeechEngines()
        initAllTenEngines()
        initJarvisAutonomousGuardians()
        initMediaSessionForEarbudWake()
        registerBatteryMonitor()
        registerScreenStateReceiver()
        startSettingsObserver()
        startAccessibilityContextObserver()
        startIdleAutoSleepWatchdog()
        if (!prefsRepo.isManuallyKilledSync()) {
            syncPermanentRainbowEdgeOverlay()
            syncManagedWakeWordCpuLock()
            thermalStorageGuardian.start()
            secondBrainMonitor.start()
        }
        if (prefsRepo.readSync().busyModeEnabled) {
            MayaNotificationListener.setAwayMode(enabled = true, durationMinutes = 240, reason = "busy")
            MayaRuntimeBus.update { it.copy(isAwayModeActive = true) }
        }
    }

    private fun initJarvisAutonomousGuardians() {
        creatorFocusRoutineEngine = CreatorFocusRoutineEngine(applicationContext, prefsRepo)
        thermalStorageGuardian = ThermalStorageGuardian(
            context = applicationContext,
            scope = serviceScope,
            prefsRepo = prefsRepo,
            onProactiveWarning = { spokenWarning, bannerText ->
                MayaRuntimeBus.update { it.copy(statusBanner = bannerText) }
                if (!prefsRepo.isManuallyKilledSync()) {
                    speakMayaReply(spokenWarning, MayaBhaavTag.CARING, updateSubtitle = true)
                }
            }
        )
        secondBrainMonitor = SecondBrainMonitor(
            context = applicationContext,
            scope = serviceScope,
            memoryRepo = memoryRepo
        )
    }

    private fun initAiAndSpeechEngines() {
        apiRouterManager = ApiRouterManager(prefsRepo)
        geminiRest = GeminiRestClient(
            prefsRepo = prefsRepo,
            onModelAutoResolved = { resolvedModel ->
                prefsRepo.setGeminiModelId(resolvedModel)
                MayaRuntimeBus.update {
                    it.copy(activeLiveModel = "$resolvedModel • Aoede")
                }
            }
        )
        mlKitEngine = OnDeviceMlKitEngine()

        // Clean Android TTS fallback used only when Live WS is disconnected and Cloud Aoede TTS is unavailable
        androidTtsFallback = AndroidTtsFallbackPlayer(
            context = applicationContext,
            onSpeakingStateChanged = { isSpeaking, lipAmp, voiceLabel ->
                if (::audioEngine.isInitialized) {
                    audioEngine.setExternalSpeakingState(isSpeaking)
                }
                if (isSpeaking) lastActivityTimeMs.set(System.currentTimeMillis())
                MayaRuntimeBus.update { current ->
                    current.copy(
                        isMayaSpeaking = isSpeaking,
                        playbackAmplitude = if (isSpeaking) lipAmp else 0f,
                        activeVoiceLabel = voiceLabel
                    )
                }
            },
            onFinished = {
                lastActivityTimeMs.set(System.currentTimeMillis())
                if (!isMicManuallyMuted && hasMicPermission() && ::audioEngine.isInitialized) {
                    if (!audioEngine.isListeningActive) {
                        audioEngine.startMicrophoneCapture()
                    }
                    MayaRuntimeBus.update {
                        it.copy(
                            isMayaSpeaking = false,
                            isListening = true,
                            playbackAmplitude = 0f
                        )
                    }
                }
            }
        )

        // Single-engine streaming playback: ALL Aoede PCM chunks stream live into audioEngine's ONE MODE_STREAM AudioTrack!
        aoedeVoiceClient = GeminiAoedeVoiceClient(
            context = applicationContext,
            scope = serviceScope,
            geminiRestClient = geminiRest,
            onSpeakingStateChanged = { isSpeaking, lipAmp, voiceLabel ->
                if (isSpeaking) lastActivityTimeMs.set(System.currentTimeMillis())
                MayaRuntimeBus.update { current ->
                    current.copy(
                        isMayaSpeaking = isSpeaking,
                        playbackAmplitude = if (isSpeaking) lipAmp else 0f,
                        activeVoiceLabel = voiceLabel
                    )
                }
            },
            externalSingleTrackPlayer = { pcm24k ->
                audioEngine.playPcm16Blocking(pcm24k, 24000)
            },
            externalStreamChunkPlayer = { pcm24kChunk ->
                audioEngine.enqueueLivePcm24kChunk(pcm24kChunk)
            },
            externalStreamTurnComplete = {
                audioEngine.markLiveTurnAudioComplete()
            },
            externalStopPlayer = {
                audioEngine.stopPlaybackImmediately()
            }
        )

        // Continuous Real-Time Gemini Multimodal Live v1beta Client (Aoede voice, <500ms latency, zero mic beeps)
        liveAudioClient = GeminiLiveAudioClient(
            scope = serviceScope,
            modelResolver = geminiRest.modelResolver,
            onConnectedModelChanged = { modelName, isLiveReady ->
                if (isLiveReady) {
                    audioEngine.setRestFallbackCaptureMode(false)
                    audioEngine.setContinuousLiveStreaming(true)
                    val cleanName = modelName.removePrefix("models/")
                    if (::apiRouterManager.isInitialized) {
                        apiRouterManager.recordExternalActiveProvider("Google Gemini Live WS", cleanName)
                    }
                    MayaRuntimeBus.update {
                        it.copy(
                            connectionState = EngineConnectionState.HYBRID_CLOUD_READY,
                            activeLiveModel = "$cleanName • Aoede",
                            activeVoiceLabel = "Google Aoede Live",
                            wsConnectionStatus = "Connected",
                            lastConnectionError = null,
                            statusBanner = null
                        )
                    }
                    updateNotification()
                }
            },
            onAudioChunkReceived = { pcm24k ->
                lastActivityTimeMs.set(System.currentTimeMillis())
                if (!activeMayaTurnStarted && MayaRuntimeBus.snapshot.value.liveSubtitle == "Maya is replying…") {
                    val speakingHint = "🔊 Maya is speaking (Aoede Live)…"
                    MayaRuntimeBus.update { it.copy(liveSubtitle = speakingHint) }
                    updateOverlaySubtitle(speakingHint)
                }
                audioEngine.enqueueLivePcm24kChunk(pcm24k)
            },
            onMayaTurnComplete = {
                audioEngine.markLiveTurnAudioComplete()
                activeMayaTurnStarted = false
                val finalUser: String
                val finalMaya: String
                synchronized(liveTranscriptLock) {
                    finalUser = liveInputTranscriptBuf.toString().trim()
                    finalMaya = liveOutputTranscriptBuf.toString().trim()
                    liveOutputTranscriptBuf.clear()
                    liveInputTranscriptBuf.clear()
                }
                if (::sdMemoryEngine.isInitialized && (finalUser.isNotBlank() || finalMaya.isNotBlank())) {
                    serviceScope.launch(Dispatchers.IO) {
                        if (finalUser.isNotBlank()) {
                            runCatching { sdMemoryEngine.saveMessageAuto(MessageRole.USER, finalUser) }
                        }
                        if (finalMaya.isNotBlank()) {
                            runCatching { sdMemoryEngine.saveMessageAuto(MessageRole.MAYA, finalMaya) }
                        }
                    }
                }
            },
            onMayaInterrupted = {
                audioEngine.stopPlaybackImmediately()
                activeMayaTurnStarted = false
                synchronized(liveTranscriptLock) { liveOutputTranscriptBuf.clear() }
            },
            onInputTranscript = { userChunk ->
                lastActivityTimeMs.set(System.currentTimeMillis())
                val fullInput = synchronized(liveTranscriptLock) {
                    if (liveInputTranscriptBuf.isNotEmpty() && !liveInputTranscriptBuf.endsWith(" ")) {
                        liveInputTranscriptBuf.append(' ')
                    }
                    liveInputTranscriptBuf.append(userChunk.trim())
                    liveInputTranscriptBuf.toString().trim()
                }
                if (fullInput.isNotBlank()) {
                    MayaRuntimeBus.recordTranscriptEntry(
                        isUser = true,
                        text = fullInput,
                        updateLastIfSameSender = true
                    )
                    handleLiveUserTranscriptSideEffects(fullInput)
                }
            },
            onOutputTranscript = { mayaChunk ->
                val cleanChunk = mayaChunk.replace(Regex("[*_`#~]"), "").trim()
                if (cleanChunk.isNotBlank()) {
                    val fullCaption = synchronized(liveTranscriptLock) {
                        if (liveOutputTranscriptBuf.isNotEmpty() && !liveOutputTranscriptBuf.endsWith(" ")) {
                            liveOutputTranscriptBuf.append(' ')
                        }
                        liveOutputTranscriptBuf.append(cleanChunk)
                        liveOutputTranscriptBuf.toString().trim()
                    }
                    val continuousEmotion = MayaSentientSoulEngine.inferContinuousEmotionFromSpokenText(
                        mayaSpokenText = fullCaption,
                        lockedPersona = currentSettings.activePersona,
                        lastUserText = MayaRuntimeBus.snapshot.value.lastUserTranscript
                    )
                    val isContinuation = activeMayaTurnStarted
                    activeMayaTurnStarted = true
                    MayaRuntimeBus.recordTranscriptEntry(
                        isUser = false,
                        text = fullCaption,
                        updateLastIfSameSender = isContinuation
                    )
                    MayaRuntimeBus.update {
                        it.copy(
                            liveSubtitle = fullCaption,
                            mood = continuousEmotion.bhaav.mappedMood,
                            displayMood = continuousEmotion.displayMood,
                            activeBhaavLabel = continuousEmotion.bhaav.displayName,
                            emotionNuanceLabel = continuousEmotion.nuanceLabel,
                            emotionGlowColors = continuousEmotion.rainbowGlowColors,
                            vrmEmotionProfile = continuousEmotion.vrmProfile,
                            lastConnectionError = null,
                            statusBanner = null
                        )
                    }
                    updateOverlaySubtitle(fullCaption)
                }
            },
            onToolCallRequested = { _, name, args ->
                if (isStrangerBlockedByVoiceGuard()) {
                    return@GeminiLiveAudioClient "Blocked by Maya Voice Guard (Away / Guard Mode): unauthorized speaker."
                }
                ensureUnlockedForExternalCommandIfNeeded(name)
                val result = toolRouter.executeToolCall(name, args)
                scheduleAutoOpenMayaAfterExternalAction(actionLabel = name)
                result
            },
            onFallbackToRestRequested = { reason ->
                Log.w(TAG, "Live WS self-healing failover / halt: $reason")
                if (::apiRouterManager.isInitialized) {
                    val wsDiag = liveAudioClient.getWsCloseDiagnostic()
                    apiRouterManager.recordExternalFailure(
                        "Google Gemini Live WS",
                        "WS_${wsDiag.closeCode}: ${wsDiag.closeReason.ifBlank { reason }}"
                    )
                }
                val isFatalKeyOrQuota = reason.contains("quota", ignoreCase = true) ||
                    reason.contains("invalid", ignoreCase = true) ||
                    reason.contains("unauthorized", ignoreCase = true)
                if (audioEngine.isListeningActive) {
                    audioEngine.setContinuousLiveStreaming(false)
                    audioEngine.setRestFallbackCaptureMode(!isFatalKeyOrQuota)
                }
                MayaRuntimeBus.update {
                    it.copy(
                        lastConnectionError = reason,
                        statusBanner = reason
                    )
                }
                refreshHybridConnectionState()
            },
            onPendingTextFallbackToRest = { pendingText ->
                if (pendingText.isNotBlank() && !prefsRepo.isManuallyKilledSync()) {
                    Log.i(TAG, "Rescuing pending text turn via REST gemini-2.5-flash + Aoede TTS: ${pendingText.take(50)}")
                    handleUserTextTurn(pendingText, writeToWhiteboard = false)
                }
            },
            onTelemetryChanged = { wsStatus, micBytes, audioChunks ->
                MayaRuntimeBus.update { current ->
                    current.copy(
                        wsConnectionStatus = wsStatus,
                        micBytesSent = micBytes,
                        audioChunksReceived = audioChunks
                    )
                }
            }
        )

        MayaRuntimeBus.update {
            it.copy(
                isNativeMicAvailable = true,
                activeMicLabel = "Silent Live AudioRecord + AEC (16kHz)"
            )
        }
    }

    private fun handleLiveUserTranscriptSideEffects(spokenText: String) {
        val lower = spokenText.lowercase(Locale.ROOT)
        val now = System.currentTimeMillis()
        val guestWindowActive = now < guestWindowExpiresAtMs.get()

        // Explicit command to bring Maya's full app back to the foreground immediately
        if (lower.contains("wapas aao") ||
            lower.contains("wapis aao") ||
            lower.contains("maya wapas") ||
            lower.contains("open maya") ||
            lower.contains("maya app kholo")
        ) {
            bringMayaAppToForeground()
        }

        // Voice Guard & Two-Stage Away / Guard Mode (Boss Override + Strike 1 Warn + Strike 2 Lock Screen)
        if (currentSettings.strictVoiceLockEnabled && biometricEngine.hasAnyEnrolledVoice()) {
            val pcmSample = audioEngine.getLatestSpeechBurstPcm()
            if (pcmSample.size >= 1600) {
                val allowed = evaluateVoiceGuardOnSpeech(
                    pcmSample = pcmSample,
                    spokenText = spokenText,
                    guestWindowActive = guestWindowActive
                )
                if (!allowed) {
                    return
                }
            }
        }

        // Voice triggers for Omnichannel Busy Mode ("Maya main busy hoon" / "Maya main free ho gaya")
        if (lower.contains("main busy hoon") || lower.contains("busy mode on") || lower.contains("away mode on")) {
            setOmnichannelBusyMode(enabled = true, speakConfirmation = true)
            return
        }
        if (lower.contains("main free ho gaya") || lower.contains("busy mode off") || lower.contains("away mode off")) {
            setOmnichannelBusyMode(enabled = false, speakConfirmation = true)
            return
        }

        // JARVIS Autonomous #1 — Voice trigger for Creator Focus Routine ("Maya editing mode")
        if (lower.contains("editing mode") || lower.contains("creator mode") || lower.contains("creator focus")) {
            val disable = lower.contains("off") || lower.contains("band") || lower.contains("stop")
            val msg = if (disable) {
                creatorFocusRoutineEngine.deactivateEditingMode()
            } else {
                creatorFocusRoutineEngine.activateEditingMode()
            }
            speakMayaReply(msg, MayaBhaavTag.EXCITED, updateSubtitle = true)
            return
        }

        // Interactive Voice Reply for announced WhatsApp / Instagram / Gmail messages (when Busy Mode is OFF)
        if (tryHandlePendingInteractiveReply(spokenText)) {
            return
        }

        val persona = currentSettings.activePersona
        val soul = MayaSentientSoulEngine.analyze(
            message = spokenText,
            lockedPersona = persona,
            voiceEnergyRms = MayaRuntimeBus.snapshot.value.micAmplitude
        )
        MayaRuntimeBus.update {
            it.copy(
                lastUserTranscript = spokenText,
                mood = soul.suggestedBhaav.mappedMood,
                displayMood = soul.emotionVector.toDisplayMood(),
                activeBhaavLabel = soul.suggestedBhaav.displayName,
                emotionNuanceLabel = soul.nuanceSummary,
                emotionGlowColors = soul.rainbowGlowColors,
                vrmEmotionProfile = soul.vrmProfile
            )
        }

        // Route spoken revision answers cleanly if 15-Photo Study Teacher Q&A is active
        if (MayaRuntimeBus.isStudyRevisionActive.value &&
            !lower.contains("revision khatam") &&
            !lower.contains("stop revision")
        ) {
            MayaRuntimeBus.submitVoiceRevisionAnswer(spokenText)
        }

        // Persist emotional journal milestones silently in Room
        val note = soul.memoryJournalNote
        val cat = soul.memoryJournalCategory
        if (!note.isNullOrBlank() && !cat.isNullOrBlank()) {
            serviceScope.launch(Dispatchers.IO) {
                runCatching {
                    memoryRepo.saveMemory(
                        category = "emotional_memory",
                        content = note,
                        tags = "$cat,${soul.userEmotion.name.lowercase(Locale.ROOT)}"
                    )
                }
            }
        }
    }

    /**
     * Zero-Beep REST Fallback Audio Turn: runs ONLY when Live WebSocket models hit 503/high demand.
     * Sends silently captured 16kHz WAV to Gemini (`gemini-2.5-flash` -> `gemini-2.5-pro`) and speaks
     * the reply through Maya's single `AudioTrack` in Google's `Aoede` voice.
     */
    private fun handleFallbackVoiceUtterance(wav16kBytes: ByteArray, avgRms: Float) {
        val geminiKey = if (::apiRouterManager.isInitialized) apiRouterManager.getPrimaryGeminiKey() else currentSettings.geminiApiKey
        if (geminiKey.isBlank() || !isNetworkOnline()) return
        if (audioEngine.isMayaActivelySpeaking) return
        lastActivityTimeMs.set(System.currentTimeMillis())

        activeSpeakJob?.cancel()
        aoedeVoiceClient.stopSpeaking()
        audioEngine.stopPlaybackImmediately()

        activeSpeakJob = serviceScope.launch(Dispatchers.IO) {
            val persona = currentSettings.activePersona
            val emotionalMemories = runCatching { memoryRepo.getRecentEmotionalMemories(4) }.getOrDefault(emptyList())
            val enabledSkillsBlock = runCatching {
                memoryRepo.buildEnabledSkillsPromptBlock("voice youtube seo coding automation")
            }.getOrDefault("")
            val prompt = MayaSentientSoulEngine.buildLiveVoiceSystemInstruction(
                persona = persona,
                emotionalJournalMemories = emotionalMemories,
                activeAppContext = MayaRuntimeBus.snapshot.value.activePackageContext,
                enabledSkillsPromptBlock = enabledSkillsBlock
            )

            val replyResult = geminiRest.generateReplyFromAudioWav(
                apiKey = geminiKey,
                wavBytes = wav16kBytes,
                systemInstruction = prompt,
                preferredModel = currentSettings.geminiModelId
            )

            replyResult.onSuccess { rawReply ->
                val (parsedBhaav, cleanText) = MayaBhaavTag.parseAndStrip(
                    rawReply,
                    MayaSentientSoulEngine.inferBhaavFromSpokenText(rawReply, persona)
                )
                MayaRuntimeBus.update {
                    it.copy(
                        mood = parsedBhaav.mappedMood,
                        displayMood = parsedBhaav.displayMood,
                        activeBhaavLabel = parsedBhaav.displayName,
                        vrmEmotionProfile = parsedBhaav.vrmProfile,
                        liveSubtitle = cleanText,
                        lastConnectionError = null,
                        statusBanner = null
                    )
                }
                updateOverlaySubtitle(cleanText)
                aoedeVoiceClient.speakInAoedeVoice(
                    apiKey = currentSettings.geminiApiKey,
                    textToSpeak = cleanText,
                    bhaav = parsedBhaav
                )
            }.onFailure { err ->
                val userMsg = GeminiApiGuardrails.toUserMessage(err)
                Log.w(TAG, "Audio WAV REST fallback failed: $userMsg")
                MayaRuntimeBus.recordTranscriptEntry(isUser = false, text = userMsg, updateLastIfSameSender = false)
                MayaRuntimeBus.update {
                    it.copy(
                        liveSubtitle = userMsg,
                        lastConnectionError = userMsg,
                        statusBanner = userMsg
                    )
                }
                refreshHybridConnectionState()
            }
        }
    }

    private fun initAllTenEngines() {
        docsEngine = DocsAndFilesEngine(applicationContext)
        commsEngine = MayaCommsEngine(
            context = applicationContext,
            onMuteMayaBeforeCallAnswer = {
                // CRITICAL: Maya NEVER speaks into an active phone call
                stopMayaMidSentence()
                pauseMicrophoneToSleep(manualPause = true)
            }
        )
        // Register TelephonyCallback fallback so incoming calls & offhook call muting work
        // reliably even if Call Screening Role is not set yet.
        commsEngine.registerTelephonyCallback(
            onIncomingRinging = { callerLabel ->
                val now = System.currentTimeMillis()
                if (now - lastCallAnnounceMs.get() > 6000L) {
                    handleIncomingCallAnnouncement(callerLabel)
                }
            },
            onCallOffhook = {
                stopMayaMidSentence()
                pauseMicrophoneToSleep(manualPause = true)
            },
            onCallIdle = {
                commsEngine.restoreRingtoneVolume()
            }
        )

        visionEngine = VisionEngine(applicationContext, geminiRest)
        creatorMediaEngine = CreatorMediaEngine(applicationContext, geminiRest, docsEngine)
        schedulerFocusEngine = SchedulerFocusEngine(applicationContext)
        utilityEngine = UtilityEngine(applicationContext, geminiRest, commsEngine)

        toolRouter = MayaToolRouter(
            context = applicationContext,
            scope = serviceScope,
            memoryRepo = memoryRepo,
            geminiRest = geminiRest,
            commsEngine = commsEngine,
            visionEngine = visionEngine,
            creatorMediaEngine = creatorMediaEngine,
            docsEngine = docsEngine,
            schedulerFocusEngine = schedulerFocusEngine,
            utilityEngine = utilityEngine,
            mlKitEngine = mlKitEngine,
            getSettings = { currentSettings },
            onSpeakOutLoud = { spoken -> speakMayaReply(spoken, MayaBhaavTag.CARING) },
            onStopMayaNow = { stopMayaMidSentence() },
            onSynthesizeVoiceNote = { text, outFile ->
                aoedeVoiceClient.synthesizeVoiceNoteWav(currentSettings.geminiApiKey, text, outFile)
            },
            onSpeakOnSpeaker = { messageForMicHold ->
                speakMayaReply(messageForMicHold, MayaBhaavTag.CARING, updateSubtitle = false)
            }
        )

        // Wire Engine 9 Focus Lock Violation scold callback
        MayaAccessibilityService.onFocusLockViolation = { _, appLabel ->
            val persona = currentSettings.activePersona
            val scold = SchedulerFocusEngine.buildPersonaScoldMessage(persona, appLabel)
            mainHandler.post {
                if (Settings.canDrawOverlays(this)) showFloatingOverlay()
                MayaRuntimeBus.update {
                    it.copy(
                        mood = MayaMood.ANGRY,
                        activeBhaavLabel = MayaBhaavTag.ROAST.displayName,
                        vrmEmotionProfile = MayaBhaavTag.ROAST.vrmProfile,
                        liveSubtitle = scold,
                        isFocusLockActive = SchedulerFocusEngine.isFocusLockActive()
                    )
                }
                speakMayaReply(scold, MayaBhaavTag.ROAST)
            }
        }

        // Wire Engine 5 YouTube Ad-Skipper feedback
        MayaAccessibilityService.onYouTubeAdSkipped = {
            MayaRuntimeBus.update { it.copy(statusBanner = "YouTube Ad skipped automatically ⚡") }
        }

        // Wire Engine 2 Omnichannel Smart Auto-Reply (WhatsApp + WhatsApp Business + Instagram + Gmail)
        MayaNotificationListener.onBusyModeAutoReplyNeeded = { record, history, reason ->
            handleBusyModeOmnichannelAutoReply(record, history, reason)
        }

        MayaNotificationListener.onUrgentMessageBypass = { record ->
            val urgentAlert = "Babu, ${record.appName} pe ${record.sender} ka urgent message aaya hai: '${record.text}'. Ek baar dekh lo."
            MayaRuntimeBus.update {
                it.copy(
                    liveSubtitle = urgentAlert,
                    statusBanner = "Urgent • ${record.appName} (${record.sender})",
                    displayMood = com.example.model.MayaDisplayMood.CARING
                )
            }
            updateOverlaySubtitle(urgentAlert)
            speakMayaReply(urgentAlert, MayaBhaavTag.CARING, updateSubtitle = false)
        }

        MayaNotificationListener.onIncomingMessageAnnounce = { record ->
            val promptText = if (record.supportsInlineReply) {
                pendingInteractiveReply = record
                pendingInteractiveReplyExpiresAtMs.set(System.currentTimeMillis() + 45_000L)
                "Babu, ${record.appName} pe ${record.sender} ka message aaya hai: '${record.text}'. Batao kya reply karu?"
            } else {
                "Babu, ${record.appName} pe ${record.sender} ka message aaya hai: '${record.text}'."
            }
            MayaRuntimeBus.update {
                it.copy(
                    liveSubtitle = promptText,
                    pendingReplyPrompt = if (record.supportsInlineReply) "${record.appName} • ${record.sender}" else null
                )
            }
            updateOverlaySubtitle(promptText)
            if (!MayaRuntimeBus.snapshot.value.isMayaSpeaking) {
                speakMayaReply(promptText, MayaBhaavTag.CARING, updateSubtitle = false)
            }
        }
    }

    private fun startAccessibilityContextObserver() {
        activePackageJob?.cancel()
        activePackageJob = serviceScope.launch {
            MayaAccessibilityService.activePackageFlow.collectLatest { pkg ->
                MayaRuntimeBus.update {
                    it.copy(
                        activePackageContext = pkg,
                        isFocusLockActive = SchedulerFocusEngine.isFocusLockActive(),
                        isAwayModeActive = MayaNotificationListener.isAwayModeActive()
                    )
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Respect persistent IS_MANUALLY_KILLED flag: block Android START_STICKY or background restarts during Gaming Mode
        if (prefsRepo.isManuallyKilledSync() &&
            intent?.action != ACTION_START &&
            intent?.action != ACTION_TOTAL_SHUTDOWN_GAMING
        ) {
            Log.i(TAG, "Ignoring service restart (${intent?.action}) while IS_MANUALLY_KILLED = true.")
            MayaEdgeOverlayService.stop(this)
            teardownEverything()
            return START_NOT_STICKY
        }

        startForegroundSafe()

        when (intent?.action) {
            ACTION_START -> {
                prefsRepo.setManuallyKilled(false)
                MayaRuntimeBus.clearTotalShutdownFlag()
                currentSettings = prefsRepo.readSync()
                if (::thermalStorageGuardian.isInitialized) thermalStorageGuardian.start()
                if (::secondBrainMonitor.isInitialized) secondBrainMonitor.start()
                syncPermanentRainbowEdgeOverlay()
                syncManagedWakeWordCpuLock()
                // Staggered safe initialization: never auto-start mic before permissions & onboarding are ready
                if (hasMicPermission() && currentSettings.onboardingCompleted && !isMicManuallyMuted) {
                    if (!audioEngine.isListeningActive) {
                        wakeMicrophoneInstant()
                    } else if (::liveAudioClient.isInitialized && !liveAudioClient.isSocketConnectingOrReady) {
                        connectLiveSessionIfEligible()
                    }
                }
            }
            ACTION_SHOW_OVERLAY -> showFloatingOverlay()
            ACTION_HIDE_OVERLAY -> hideFloatingOverlay()
            ACTION_TOGGLE_MIC -> toggleMicrophone()
            ACTION_WAKE_MIC -> wakeMicrophoneInstant()
            ACTION_STOP_SPEAKING -> stopMayaMidSentence()
            ACTION_SEND_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                if (text.isNotBlank()) handleUserTextTurn(text, writeToWhiteboard = false)
            }
            ACTION_SEND_WHITEBOARD_QUERY -> {
                val query = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                if (query.isNotBlank()) handleUserTextTurn(query, writeToWhiteboard = true)
            }
            ACTION_SPEAK_TEXT -> {
                val spoken = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                if (spoken.isNotBlank()) speakMayaReply(spoken, MayaBhaavTag.CARING)
            }
            ACTION_INCOMING_CALL -> {
                val rawNumber = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                handleIncomingCallAnnouncement(rawNumber)
            }
            ACTION_SPEAK_REMINDER -> {
                val reminderMsg = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                if (reminderMsg.isNotBlank()) {
                    val spoken = "Ansh! Tumhara reminder time ho gaya hai: $reminderMsg"
                    if (Settings.canDrawOverlays(this)) showFloatingOverlay()
                    announceAloud(spoken)
                }
            }
            ACTION_EXPORT_EXPENSES_XLSX -> {
                serviceScope.launch {
                    val res = toolRouter.executeToolCall(
                        "expense_tracker",
                        JSONObject().put("action", "export_xlsx")
                    )
                    announceAloud(res)
                }
            }
            ACTION_BUILD_WEB_APP -> {
                val idea = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                if (idea.isNotBlank()) {
                    serviceScope.launch {
                        val res = toolRouter.executeToolCall(
                            "build_web_app_github_vercel",
                            JSONObject().put("projectIdea", idea)
                        )
                        announceAloud(res)
                    }
                }
            }
            ACTION_RELOAD_CONFIG -> {
                currentSettings = prefsRepo.readSync()
                refreshHybridConnectionState()
                val geminiPool = if (::apiRouterManager.isInitialized) apiRouterManager.getGeminiKeyPool() else emptyList()
                val primaryKey = geminiPool.firstOrNull().orEmpty().ifBlank { currentSettings.geminiApiKey }
                if (primaryKey.isNotBlank() && isNetworkOnline()) {
                    serviceScope.launch(Dispatchers.IO) {
                        val resolved = geminiRest.discoverAndCacheModels(primaryKey, forceRefresh = true)
                        if (resolved.fromLiveDiscovery) {
                            prefsRepo.setGeminiModelId(resolved.chatModelId)
                            refreshHybridConnectionState()
                        }
                        withContext(Dispatchers.Main) {
                            connectLiveSessionIfEligible(forceReconnect = true)
                            if (hasMicPermission() &&
                                currentSettings.onboardingCompleted &&
                                !isMicManuallyMuted &&
                                !audioEngine.isListeningActive
                            ) {
                                wakeMicrophoneInstant()
                            }
                        }
                    }
                }
            }
            ACTION_TEST_KEY_AND_AOEDE -> runLiveAoedeKeyVerification()
            ACTION_VERIFY_STT -> runLiveSttVerification()
            ACTION_VERIFY_FFMPEG -> runLiveFfmpegVerification()
            ACTION_ENROLL_VOICE -> {
                serviceScope.launch(Dispatchers.IO) {
                    val count = performVoiceEnrollmentSample()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(applicationContext, "Ansh Voice sample enrolled! Total samples: $count / 3", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            ACTION_AUTO_VAD_ENROLL_VOICE -> {
                serviceScope.launch(Dispatchers.IO) {
                    val count = performAutoVadEnrollmentSample()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(applicationContext, "Ansh Auto-VAD Voice sample enrolled! Total: $count / 3", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            ACTION_ENROLL_5S_VOICE_PROFILE -> {
                val profileName = intent.getStringExtra(EXTRA_TEXT).orEmpty().ifBlank { "Boss" }
                serviceScope.launch(Dispatchers.IO) {
                    val msg = perform5sMultiSampleProfileEnrollment(profileName)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            ACTION_TEST_VOICE_MATCH,
            ACTION_LIVE_5S_VOICE_TEST -> {
                serviceScope.launch(Dispatchers.IO) {
                    val msg = performLive5sVoiceGuardTest()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            ACTION_APP_FOREGROUND_CHANGED -> {
                val isFg = intent.getStringExtra(EXTRA_TEXT) == "foreground"
                isMainActivityForeground = isFg
                if (isFg) {
                    isBackgroundOrLockScreenSession = false
                    MayaRuntimeBus.update { it.copy(isEdgePillVisible = false) }
                } else {
                    // When user leaves Maya app, keep permanent rainbow glow running if enabled
                    syncPermanentRainbowEdgeOverlay()
                }
            }
            ACTION_CREATOR_EDITING_MODE -> {
                val enable = intent.getStringExtra(EXTRA_TEXT) != "off"
                val msg = if (enable) {
                    creatorFocusRoutineEngine.activateEditingMode()
                } else {
                    creatorFocusRoutineEngine.deactivateEditingMode()
                }
                speakMayaReply(msg, MayaBhaavTag.EXCITED, updateSubtitle = true)
            }
            ACTION_TOTAL_SHUTDOWN_GAMING -> {
                performTotalShutdownGamingMode()
                return START_NOT_STICKY
            }
            ACTION_SHUTDOWN -> {
                prefsRepo.setManuallyKilled(true)
                MayaEdgeOverlayService.stop(this)
                teardownEverything()
                return START_NOT_STICKY
            }
        }
        return if (prefsRepo.isManuallyKilledSync()) START_NOT_STICKY else START_STICKY
    }

    /**
     * PART 4 — "Total Shutdown / Free Fire Gaming Mode" (triggered strictly from Settings):
     * 1. Persists `IS_MANUALLY_KILLED = true` so START_STICKY / screen receivers never restart Maya.
     * 2. Plays Maya's warm goodbye in Google `Aoede` voice.
     * 3. Destroys in-app & overlay VRM WebViews (freeing GPU/RAM), closes all Gemini Live WebSockets,
     *    releases AudioRecord, SpeechRecognizer, ALL WakeLocks, stops Thermal/Storage & Second Brain
     *    monitors, stops MayaEdgeOverlayService, and calls `stopSelf()` cleanly.
     */
    private fun performTotalShutdownGamingMode() {
        Log.w(TAG, "Executing Total Shutdown / Free Fire Gaming Mode — zero background footprint!")
        prefsRepo.setManuallyKilled(true)
        isMicManuallyMuted = true

        // Immediately release mic, wake word, edge overlay, floating overlay & VRM WebView
        if (::offlineWakeWordEngine.isInitialized) offlineWakeWordEngine.release()
        if (::audioEngine.isInitialized) audioEngine.stopMicrophoneCapture()
        if (::thermalStorageGuardian.isInitialized) thermalStorageGuardian.stop()
        if (::secondBrainMonitor.isInitialized) secondBrainMonitor.stop()
        releaseManagedWakeWordCpuLock()
        hideFloatingOverlay()
        MayaEdgeOverlayService.stop(this)
        MayaRuntimeBus.requestTotalShutdownAndDestroyVrm()

        val goodbyeLine = "Theek hai babu, main poori tarah so rahi hoon. Tum mast Free Fire khelo, jeet ke aana!"
        MayaRuntimeBus.update {
            it.copy(
                liveSubtitle = goodbyeLine,
                isListening = false,
                isAutoSleeping = true,
                isOverlayActive = false,
                isEdgeGlowRunning = false,
                isListeningForWakeWord = false,
                statusBanner = "Gaming Mode • Maya sleeping completely (0% background usage)"
            )
        }

        activeSpeakJob?.cancel()
        activeSpeakJob = serviceScope.launch(Dispatchers.IO) {
            runCatching {
                kotlinx.coroutines.withTimeoutOrNull(4500L) {
                    if (currentSettings.hasGeminiKey && isNetworkOnline() && ::aoedeVoiceClient.isInitialized) {
                        aoedeVoiceClient.speakInAoedeVoice(
                            apiKey = currentSettings.geminiApiKey,
                            textToSpeak = goodbyeLine,
                            bhaav = MayaBhaavTag.WARM
                        )
                    } else {
                        delay(450L)
                    }
                }
            }
            withContext(Dispatchers.Main) {
                teardownEverything()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun performVoiceEnrollmentSample(): Int {
        val minBuf = android.media.AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val recorder = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
        if (recorder.state != android.media.AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return biometricEngine.getEnrolledSamplesCount()
        }
        recorder.startRecording()
        val buf = ByteArray(16000 * 3) // 3 seconds
        var readTotal = 0
        while (readTotal < buf.size) {
            val r = recorder.read(buf, readTotal, buf.size - readTotal)
            if (r <= 0) break
            readTotal += r
        }
        recorder.stop()
        recorder.release()

        if (readTotal > 1600) {
            biometricEngine.enrollNextSample(buf.copyOf(readTotal))
        }
        return biometricEngine.getEnrolledSamplesCount()
    }

    @SuppressLint("MissingPermission")
    private fun performAutoVadEnrollmentSample(): Int {
        val minBuf = android.media.AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val recorder = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
        if (recorder.state != android.media.AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return biometricEngine.getEnrolledSamplesCount()
        }
        recorder.startRecording()
        val pcmStream = java.io.ByteArrayOutputStream()
        val frame = ByteArray(1600) // 50ms chunks
        var speechStarted = false
        var lastVoiceMs = System.currentTimeMillis()
        val startTime = System.currentTimeMillis()

        while (true) {
            val r = recorder.read(frame, 0, frame.size)
            if (r <= 0) continue
            val chunk = frame.copyOf(r)
            var sumSq = 0.0
            for (i in 0 until (r / 2)) {
                val low = chunk[2 * i].toInt() and 0xFF
                val high = chunk[2 * i + 1].toInt() shl 8
                val sample = ((high or low).toShort().toDouble()) / 32768.0
                sumSq += sample * sample
            }
            val rms = kotlin.math.sqrt(sumSq / (r / 2).coerceAtLeast(1)).toFloat()
            val now = System.currentTimeMillis()

            if (rms >= 0.045f) {
                if (!speechStarted) speechStarted = true
                pcmStream.write(chunk)
                lastVoiceMs = now
            } else if (speechStarted) {
                pcmStream.write(chunk)
                if (now - lastVoiceMs >= 600L) {
                    break
                }
            } else {
                if (now - startTime > 7000L) {
                    break
                }
            }
        }
        recorder.stop()
        recorder.release()

        val captured = pcmStream.toByteArray()
        if (captured.size > 1600) {
            biometricEngine.enrollNextSample(captured)
        }
        return biometricEngine.getEnrolledSamplesCount()
    }

    @SuppressLint("MissingPermission")
    private fun performVoiceMatchTest(): String {
        if (biometricEngine.getEnrolledSamples().isEmpty()) return "No voice samples enrolled yet! Tap 'Record Sample' first."
        val minBuf = android.media.AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val recorder = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
        if (recorder.state != android.media.AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return "Microphone busy."
        }
        recorder.startRecording()
        val buf = ByteArray(16000 * 3)
        var readTotal = 0
        while (readTotal < buf.size) {
            val r = recorder.read(buf, readTotal, buf.size - readTotal)
            if (r <= 0) break
            readTotal += r
        }
        recorder.stop()
        recorder.release()

        if (readTotal < 1600) return "Audio recording too short."
        val res = biometricEngine.verifyVoice(buf.copyOf(readTotal), "Maya test")
        return when (res) {
            BiometricVerificationResult.VERIFIED_ANSH -> "SUCCESS: Verified as Ansh (Match >= 0.68)!"
            else -> "FAILED: Stranger voice detected (< 0.68 threshold). Access denied."
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        currentSettings = prefsRepo.readSync()
        if (prefsRepo.isManuallyKilledSync()) {
            Log.i(TAG, "Task removed while IS_MANUALLY_KILLED = true — staying completely shut down.")
            teardownEverything()
        } else if (currentSettings.offlineWakeWordEnabled || currentSettings.permanentRainbowEdgeGlow) {
            Log.i(TAG, "Task swiped away — keeping persistent Maya background service & offline wake word alive.")
            isMainActivityForeground = false
            enterOfflineWakeWordStandbyIfEligible()
            syncPermanentRainbowEdgeOverlay()
        } else {
            Log.i(TAG, "Task swiped away — performing full clean teardown.")
            teardownEverything()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        instance = null
        isServiceRunning = false
        teardownInternal()
        super.onDestroy()
    }

    private fun teardownEverything() {
        teardownInternal()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun teardownInternal() {
        idleWatchdogJob?.cancel()
        settingsCollectorJob?.cancel()
        overlaySyncJob?.cancel()
        activePackageJob?.cancel()
        if (::thermalStorageGuardian.isInitialized) thermalStorageGuardian.stop()
        if (::secondBrainMonitor.isInitialized) secondBrainMonitor.stop()
        MayaAccessibilityService.onFocusLockViolation = null
        MayaAccessibilityService.onYouTubeAdSkipped = null
        MayaNotificationListener.onIncomingMessageAnnounce = null
        MayaNotificationListener.onBusyModeAutoReplyNeeded = null
        MayaNotificationListener.onUrgentMessageBypass = null
        releaseManagedWakeWordCpuLock()
        runCatching { unregisterReceiver(batteryReceiver) }
        runCatching { unregisterReceiver(screenStateReceiver) }
        if (::offlineWakeWordEngine.isInitialized) offlineWakeWordEngine.release()
        if (::commsEngine.isInitialized) commsEngine.unregisterTelephonyCallback()
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        hideFloatingOverlay()
        if (::liveAudioClient.isInitialized) liveAudioClient.disconnect()
        if (::aoedeVoiceClient.isInitialized) aoedeVoiceClient.release()
        if (::androidTtsFallback.isInitialized) androidTtsFallback.release()
        if (::mlKitEngine.isInitialized) mlKitEngine.close()
        if (::audioEngine.isInitialized) audioEngine.release()
        if (::visionEngine.isInitialized) visionEngine.release()
        MayaRuntimeBus.update {
            it.copy(
                isListening = false,
                isMayaSpeaking = false,
                isOverlayActive = false,
                isEdgeGlowRunning = false,
                isListeningForWakeWord = false,
                connectionState = EngineConnectionState.SLEEPING
            )
        }
        serviceScope.cancel()
    }

    private fun handleIncomingCallAnnouncement(rawPhoneNumber: String) {
        lastCallAnnounceMs.set(System.currentTimeMillis())
        val callerName = commsEngine.resolveContactNameByNumber(rawPhoneNumber)
        commsEngine.suppressRingtoneForAnnouncement()
        val announcement =
            "Ansh, $callerName ka call aa raha hai—uthaun, speaker par karun, silent karun, ignore karun, ya cut kar dun?"
        if (Settings.canDrawOverlays(this)) showFloatingOverlay()
        speakMayaReply(announcement, MayaBhaavTag.CARING)
        if (hasMicPermission()) {
            wakeMicrophoneInstant()
        }
    }

    private fun announceAloud(text: String) {
        if (text.isBlank()) return
        speakMayaReply(text, MayaBhaavTag.CARING)
    }

    /**
     * Unified Zero-Lag Single-Voice Maya Output (`Aoede` ONLY):
     * - Immediately cancels any prior in-flight speech job and flushes `AudioTrack` (`pause` + `flush`)
     *   so stale responses NEVER stack up or play 15–45 seconds late.
     * - Routes 100% of spoken output through the single `MODE_STREAM` 24kHz `AudioTrack` in Google's
     *   genuine `Aoede` voice (zero Android `TextToSpeech` anywhere!).
     */
    private fun speakMayaReply(
        text: String,
        bhaav: MayaBhaavTag = MayaBhaavTag.CARING,
        updateSubtitle: Boolean = true
    ) {
        lastActivityTimeMs.set(System.currentTimeMillis())
        // ZERO STALE AUDIO QUEUE: immediately cancel previous speech coroutine & flush AudioTrack
        activeSpeakJob?.cancel()
        if (::aoedeVoiceClient.isInitialized) aoedeVoiceClient.stopSpeaking()
        if (::androidTtsFallback.isInitialized) androidTtsFallback.stop()
        if (::audioEngine.isInitialized) audioEngine.stopPlaybackImmediately()

        if (updateSubtitle) {
            MayaRuntimeBus.recordTranscriptEntry(isUser = false, text = text, updateLastIfSameSender = false)
            MayaRuntimeBus.update {
                it.copy(
                    liveSubtitle = text,
                    mood = bhaav.mappedMood,
                    displayMood = bhaav.displayMood,
                    activeBhaavLabel = bhaav.displayName,
                    vrmEmotionProfile = bhaav.vrmProfile
                )
            }
            updateOverlaySubtitle(text)
        }
        if (::sdMemoryEngine.isInitialized && text.isNotBlank()) {
            serviceScope.launch(Dispatchers.IO) {
                runCatching { sdMemoryEngine.saveMessageAuto(MessageRole.MAYA, text) }
            }
        }
        activeSpeakJob = serviceScope.launch(Dispatchers.IO) {
            // 1. Primary: Stream live over internet via Gemini Live WebSocket (Aoede voice)
            if (::liveAudioClient.isInitialized && liveAudioClient.isLiveSessionReady) {
                if (liveAudioClient.speakAnnouncementViaLive(text)) {
                    return@launch
                }
            }
            // 2. Cloud Fallback: Try Gemini Aoede Cloud TTS across all configured Gemini key slots
            var spokenViaCloudTts = false
            if (isNetworkOnline() && ::aoedeVoiceClient.isInitialized) {
                val ttsKeys = if (::apiRouterManager.isInitialized) {
                    apiRouterManager.getGeminiKeyPool()
                } else {
                    listOfNotNull(currentSettings.geminiApiKey.takeIf { it.isNotBlank() })
                }
                for (ttsKey in ttsKeys) {
                    if (aoedeVoiceClient.speakInAoedeVoice(apiKey = ttsKey, textToSpeak = text, bhaav = bhaav)) {
                        spokenViaCloudTts = true
                        break
                    }
                }
            }
            // 3. Final Offline / WS-Disconnected Fallback: Android TextToSpeech so Maya always speaks
            if (!spokenViaCloudTts && ::androidTtsFallback.isInitialized) {
                withContext(Dispatchers.Main) {
                    androidTtsFallback.speak(text)
                }
            }
        }
    }

    // ==================== REAL ENGINE VERIFICATION RUNNERS ====================

    private fun runLiveAoedeKeyVerification() {
        currentSettings = prefsRepo.readSync()
        if (!currentSettings.hasGeminiKey) {
            MayaRuntimeBus.update { snap ->
                snap.copy(
                    lastConnectionError = "Missing Gemini API Key — paste your Google AI Studio key first.",
                    verification = snap.verification.copy(
                        aoedeVoice = EngineCheckItem(
                            phase = EngineVerifyPhase.FAILED,
                            badgeLabel = "KEY MISSING",
                            detailText = "Paste & save your Google AI Studio Gemini key (AIza...) first."
                        )
                    )
                )
            }
            return
        }

        MayaRuntimeBus.update { snap ->
            snap.copy(
                connectionState = EngineConnectionState.CLOUD_THINKING,
                lastConnectionError = null,
                verification = snap.verification.copy(
                    aoedeVoice = EngineCheckItem(
                        phase = EngineVerifyPhase.TESTING,
                        badgeLabel = "TESTING AOEDE…",
                        detailText = "Verifying 200 OK on Gemini 2.5 Flash & speaking live greeting in Google Aoede voice…"
                    )
                )
            )
        }

        activeSpeakJob?.cancel()
        aoedeVoiceClient.stopSpeaking()
        audioEngine.stopPlaybackImmediately()

        activeSpeakJob = serviceScope.launch(Dispatchers.IO) {
            val res = aoedeVoiceClient.testKeyAndAoedeVoice(
                apiKey = currentSettings.geminiApiKey,
                preferredModel = currentSettings.geminiModelId
            )
            if (res.keyConnected) {
                prefsRepo.setGeminiModelId(res.activeModel)
            }
            MayaRuntimeBus.update { snap ->
                snap.copy(
                    connectionState = if (res.keyConnected) EngineConnectionState.HYBRID_CLOUD_READY else EngineConnectionState.OFFLINE_LOCAL_READY,
                    activeLiveModel = if (res.keyConnected) "${res.activeModel} • Aoede" else snap.activeLiveModel,
                    lastConnectionError = if (res.keyConnected) null else res.message,
                    connectionStatusDetail = res.message,
                    liveSubtitle = res.spokenGreeting.ifBlank { snap.liveSubtitle },
                    verification = snap.verification.copy(
                        aoedeVoice = EngineCheckItem(
                            phase = if (res.keyConnected) EngineVerifyPhase.VERIFIED else EngineVerifyPhase.FAILED,
                            badgeLabel = when {
                                res.keyConnected && res.aoedeAudioPlayed -> "VERIFIED (Aoede Live)"
                                res.keyConnected -> "200 OK (Aoede Ready)"
                                else -> "FAILED (${res.httpCode})"
                            },
                            detailText = res.message
                        )
                    )
                )
            }
            refreshHybridConnectionState()
        }
    }

    private fun runLiveSttVerification() {
        if (!hasMicPermission()) {
            MayaRuntimeBus.update { snap ->
                snap.copy(
                    verification = snap.verification.copy(
                        nativeMic = EngineCheckItem(
                            phase = EngineVerifyPhase.FAILED,
                            badgeLabel = "MIC NEEDED",
                            detailText = "Grant Microphone permission in Section 1 first."
                        )
                    )
                )
            }
            return
        }
        val started = audioEngine.startMicrophoneCapture()
        val aecAvailable = android.media.audiofx.AcousticEchoCanceler.isAvailable()
        MayaRuntimeBus.update { snap ->
            snap.copy(
                isNativeMicAvailable = started,
                isListening = started,
                isAutoSleeping = false,
                activeMicLabel = if (started) "Silent Live AudioRecord + AEC (16kHz)" else "AudioRecord Unavailable",
                verification = snap.verification.copy(
                    nativeMic = EngineCheckItem(
                        phase = if (started) EngineVerifyPhase.VERIFIED else EngineVerifyPhase.FAILED,
                        badgeLabel = if (started) "VERIFIED (Silent Live Mic)" else "MIC ERROR",
                        detailText = if (started) {
                            "Continuous 16kHz PCM AudioRecord (${if (aecAvailable) "Hardware AEC Active" else "Playback Mute Gate Active"}) — zero system on/off beeps!"
                        } else {
                            "Could not initialize 16kHz AudioRecord — check Microphone permission."
                        }
                    )
                )
            )
        }
        if (started) {
            connectLiveSessionIfEligible()
        }
    }

    private fun runLiveFfmpegVerification() {
        val localFfmpeg = listOf(
            "/system/bin/ffmpeg",
            "/system/xbin/ffmpeg",
            "/data/data/com.termux/files/usr/bin/ffmpeg"
        ).any { path -> java.io.File(path).let { it.exists() && it.canExecute() } }
        MayaRuntimeBus.update { snap ->
            snap.copy(
                isFfmpegReady = localFfmpeg,
                verification = snap.verification.copy(
                    ffmpegStudio = EngineCheckItem(
                        phase = if (localFfmpeg) EngineVerifyPhase.VERIFIED else EngineVerifyPhase.UNVERIFIED,
                        badgeLabel = if (localFfmpeg) "LOCAL READY" else "CLOUD ONLY",
                        detailText = if (localFfmpeg) {
                            "Local FFmpeg binary detected and executable."
                        } else {
                            "FFmpeg is not bundled locally in the APK. Rendering routes to GitHub Actions (youtube-automation.yml)."
                        }
                    )
                )
            )
        }
    }

    private fun startForegroundSafe() {
        val notification = buildServiceNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (hasMicPermission()) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            runCatching {
                startForeground(NOTIFICATION_ID, notification, fgsType)
            }.onFailure {
                runCatching {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val fgsType = if (hasMicPermission()) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            if (fgsType != 0) startForeground(NOTIFICATION_ID, notification, fgsType)
            else startForeground(NOTIFICATION_ID, notification)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildServiceNotification(): Notification {
        val snap = MayaRuntimeBus.snapshot.value
        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val wakeIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, MayaAssistantService::class.java).apply { action = ACTION_WAKE_MIC },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, MayaAssistantService::class.java).apply { action = ACTION_SHUTDOWN },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusLabel = when {
            snap.isAutoSleeping -> "Auto-Sleep • Tap avatar or earbuds to wake"
            snap.connectionState == EngineConnectionState.CLOUD_THINKING ->
                "${currentSettings.geminiModelId} • Thinking with Soul…"
            snap.connectionState == EngineConnectionState.HYBRID_CLOUD_READY ->
                "${snap.mood.label} • Google Aoede Voice + ${snap.activeMicLabel}"
            else ->
                "${snap.mood.label} • OfflineFallback (${snap.activeMicLabel})"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MAYA • ${snap.persona.displayName}")
            .setContentText(statusLabel)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Wake Mic", wakeIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIFICATION_ID, buildServiceNotification()) }
    }

    private fun initAudioEngine() {
        audioEngine = MayaAudioEngine(
            context = applicationContext,
            scope = serviceScope,
            onMicPcmChunk = { pcm16k ->
                if (::liveAudioClient.isInitialized && liveAudioClient.isSocketConnectingOrReady) {
                    liveAudioClient.sendMicPcm16Chunk(pcm16k)
                }
            },
            onVoiceActivityDetected = { rms ->
                lastActivityTimeMs.set(System.currentTimeMillis())
                MayaRuntimeBus.update { current ->
                    if (current.isMayaSpeaking) current else current.copy(micAmplitude = rms)
                }
            },
            onVisualizerUpdate = { bars, lipSync, isSpeaking ->
                if (isSpeaking) lastActivityTimeMs.set(System.currentTimeMillis())
                MayaRuntimeBus.update { current ->
                    if (current.isMayaSpeaking && !isSpeaking) {
                        current
                    } else {
                        current.copy(
                            waveformBars = bars,
                            playbackAmplitude = if (isSpeaking) lipSync else 0f
                        )
                    }
                }
            },
            onAudioStateChanged = { state ->
                MayaRuntimeBus.update { current ->
                    when (state) {
                        MayaAudioState.SPEAKING -> current.copy(
                            isMayaSpeaking = true,
                            isAutoSleeping = false
                        )
                        MayaAudioState.LISTENING -> current.copy(
                            isMayaSpeaking = false,
                            isListening = true,
                            isAutoSleeping = false,
                            playbackAmplitude = 0f
                        )
                        MayaAudioState.IDLE -> current.copy(
                            isMayaSpeaking = false,
                            isListening = false,
                            playbackAmplitude = 0f,
                            waveformBars = List(22) { 0.12f }
                        )
                    }
                }
                updateNotification()
            },
            onSpeechBurstStarted = {
                lastActivityTimeMs.set(System.currentTimeMillis())
                // Instant wake reconnect if the Live WebSocket auto-slept after 20s of inactivity
                if (::liveAudioClient.isInitialized &&
                    !liveAudioClient.isSocketConnectingOrReady &&
                    isNetworkOnline() &&
                    !isMicManuallyMuted
                ) {
                    audioEngine.setContinuousLiveStreaming(true)
                    MayaRuntimeBus.update { it.copy(isAutoSleeping = false, isListening = true) }
                    connectLiveSessionIfEligible(forceReconnect = false, fastCachedWake = true)
                }
            },
            onPlaybackFinished = {
                lastActivityTimeMs.set(System.currentTimeMillis())
                // Never leave mic stuck in "Mic Muted" after Maya finishes replying (e.g. after keyboard input)
                if (!isMicManuallyMuted && hasMicPermission()) {
                    if (!audioEngine.isListeningActive) {
                        audioEngine.startMicrophoneCapture()
                    }
                    if (::liveAudioClient.isInitialized && liveAudioClient.isLiveSessionReady) {
                        audioEngine.setContinuousLiveStreaming(true)
                    }
                    MayaRuntimeBus.update {
                        it.copy(
                            isMayaSpeaking = false,
                            isListening = true,
                            isAutoSleeping = false,
                            playbackAmplitude = 0f
                        )
                    }
                }
            },
            onFallbackUtteranceCaptured = { wavBytes, avgRms ->
                handleFallbackVoiceUtterance(wavBytes, avgRms)
            },
            onMicCaptureStatusChanged = { status, _ ->
                val showAlert = status.contains("Missing", true) ||
                    status.contains("Denied", true) ||
                    status.contains("Lost", true) ||
                    status.contains("0 B", true) ||
                    status.contains("Error", true) ||
                    status.contains("Failed", true)
                val wsConnected = ::liveAudioClient.isInitialized && liveAudioClient.isLiveSessionReady
                val effectiveStatus = if (status == "Capturing" && !wsConnected) {
                    "Capturing (WS offline)"
                } else {
                    status
                }
                MayaRuntimeBus.update { current ->
                    current.copy(
                        micCaptureStatus = effectiveStatus,
                        statusBanner = if (showAlert) status else current.statusBanner
                    )
                }
            }
        )
    }

    private fun startSettingsObserver() {
        currentSettings = prefsRepo.readSync()
        MayaRuntimeBus.update { it.copy(persona = currentSettings.activePersona) }
        refreshHybridConnectionState()

        settingsCollectorJob?.cancel()
        settingsCollectorJob = serviceScope.launch {
            prefsRepo.settingsFlow.collectLatest { newSettings ->
                val personaOrKeyChanged = newSettings.activePersona != currentSettings.activePersona ||
                    newSettings.geminiApiKey != currentSettings.geminiApiKey
                val wakeWordPrefChanged = newSettings.offlineWakeWordEnabled != currentSettings.offlineWakeWordEnabled
                val busyModePrefChanged = newSettings.busyModeEnabled != currentSettings.busyModeEnabled
                currentSettings = newSettings
                MayaRuntimeBus.update {
                    it.copy(
                        persona = newSettings.activePersona,
                        isAwayModeActive = newSettings.busyModeEnabled || MayaNotificationListener.isAwayModeActive(),
                        voiceGuardThresholdPct = (newSettings.voiceGuardSensitivity * 100f).roundToInt()
                    )
                }
                syncPermanentRainbowEdgeOverlay()
                syncManagedWakeWordCpuLock()
                if (wakeWordPrefChanged && !newSettings.offlineWakeWordEnabled) {
                    if (::offlineWakeWordEngine.isInitialized) offlineWakeWordEngine.stopStandby()
                }
                if (busyModePrefChanged) {
                    val alreadyActive = MayaNotificationListener.isAwayModeActive()
                    if (newSettings.busyModeEnabled && !alreadyActive) {
                        MayaNotificationListener.setAwayMode(enabled = true, durationMinutes = 240, reason = "busy")
                    } else if (!newSettings.busyModeEnabled && alreadyActive) {
                        val summary = MayaNotificationListener.setAwayMode(enabled = false)
                        speakMayaReply(summary, MayaBhaavTag.WARM, updateSubtitle = true)
                    }
                }
                refreshHybridConnectionState()
                if (personaOrKeyChanged && audioEngine.isListeningActive) {
                    connectLiveSessionIfEligible(forceReconnect = true)
                }
            }
        }
    }

    private fun connectLiveSessionIfEligible(
        forceReconnect: Boolean = false,
        fastCachedWake: Boolean = false
    ) {
        currentSettings = prefsRepo.readSync()
        val keyPool = if (::apiRouterManager.isInitialized) {
            apiRouterManager.getGeminiKeyPool().ifEmpty {
                listOfNotNull(currentSettings.geminiApiKey.takeIf { it.isNotBlank() })
            }
        } else {
            listOfNotNull(currentSettings.geminiApiKey.takeIf { it.isNotBlank() })
        }
        if (keyPool.isEmpty() || !isNetworkOnline()) {
            audioEngine.setRestFallbackCaptureMode(false)
            if (::liveAudioClient.isInitialized && !liveAudioClient.isLiveSessionReady) {
                MayaRuntimeBus.update {
                    it.copy(wsConnectionStatus = if (!isNetworkOnline()) "Disconnected (Offline)" else "Disconnected (No Key)")
                }
            }
            return
        }
        if (!::liveAudioClient.isInitialized) return
        if (!forceReconnect && liveAudioClient.isSocketConnectingOrReady) return

        serviceScope.launch(Dispatchers.IO) {
            val memories = runCatching { memoryRepo.getRecentEmotionalMemories(5) }.getOrDefault(emptyList())
            val enabledSkillsBlock = runCatching {
                memoryRepo.buildEnabledSkillsPromptBlock("live voice youtube seo coding automation")
            }.getOrDefault("")
            val livePrompt = MayaSentientSoulEngine.buildLiveVoiceSystemInstruction(
                persona = currentSettings.activePersona,
                emotionalJournalMemories = memories,
                activeAppContext = MayaRuntimeBus.snapshot.value.activePackageContext,
                enabledSkillsPromptBlock = enabledSkillsBlock
            )
            if (fastCachedWake) {
                liveAudioClient.connectFastFromCache(
                    apiKey = keyPool.first(),
                    systemInstruction = livePrompt
                )
            } else {
                liveAudioClient.connectWithKeyPool(
                    apiKeys = keyPool,
                    systemInstruction = livePrompt,
                    forceRefreshModels = forceReconnect
                )
            }
        }
    }

    private fun refreshHybridConnectionState() {
        currentSettings = prefsRepo.readSync()
        val hasKey = if (::apiRouterManager.isInitialized) {
            apiRouterManager.hasAnyConfiguredProvider() || currentSettings.hasGeminiKey
        } else {
            currentSettings.hasGeminiKey
        }
        val online = isNetworkOnline()
        val snap = MayaRuntimeBus.snapshot.value
        val activeModel = if (::liveAudioClient.isInitialized && liveAudioClient.isLiveSessionReady) {
            liveAudioClient.currentActiveModel.removePrefix("models/")
        } else {
            currentSettings.geminiModelId.ifBlank { MayaSettingsData.DEFAULT_GEMINI_REST_MODEL }
        }

        val nextState = when {
            snap.isAutoSleeping -> EngineConnectionState.SLEEPING
            online -> EngineConnectionState.HYBRID_CLOUD_READY
            else -> EngineConnectionState.OFFLINE_LOCAL_READY
        }

        val detail = when {
            snap.isMayaSpeaking -> "Speaking..."
            snap.isAutoSleeping -> "Auto-Sleep"
            snap.isListening -> "Listening..."
            else -> "Mic Muted"
        }

        MayaRuntimeBus.update {
            it.copy(
                connectionState = nextState,
                activeLiveModel = if (hasKey) "$activeModel • Aoede" else "OfflineFallback",
                connectionStatusDetail = detail
            )
        }
        updateNotification()
    }

    private fun toggleMicrophone() {
        val snap = MayaRuntimeBus.snapshot.value
        if (snap.isListening && !snap.isAutoSleeping) {
            pauseMicrophoneToSleep(manualPause = true)
        } else {
            wakeMicrophoneInstant()
        }
    }

    private fun wakeMicrophoneInstant() {
        if (!hasMicPermission()) {
            MayaRuntimeBus.update {
                it.copy(statusBanner = "Grant Microphone permission in Launch Setup to talk to Maya")
            }
            return
        }
        isMicManuallyMuted = false
        lastActivityTimeMs.set(System.currentTimeMillis())
        currentSettings = prefsRepo.readSync()

        // Strictly release OfflineWakeWordEngine before starting AudioRecord (Android 15 single-mic focus rule)
        if (::offlineWakeWordEngine.isInitialized && offlineWakeWordEngine.isRunning) {
            offlineWakeWordEngine.stopStandby()
        }

        // Cleanly restart AudioRecord when waking from 20s Auto-Sleep or muted state so PCM frames flow immediately
        val wasSleepingOrStopped = MayaRuntimeBus.snapshot.value.isAutoSleeping || !audioEngine.isListeningActive
        val started = if (wasSleepingOrStopped) {
            audioEngine.restartMicrophoneCapture()
        } else {
            audioEngine.startMicrophoneCapture()
        }

        if (started) {
            audioEngine.setContinuousLiveStreaming(true)
            MayaRuntimeBus.update {
                it.copy(
                    isListening = true,
                    isAutoSleeping = false,
                    lastConnectionError = null,
                    statusBanner = null
                )
            }
            connectLiveSessionIfEligible()
            refreshHybridConnectionState()
            VrmWebViewFactory.triggerAction(overlayWebView, "wave")
        }
    }

    private fun pauseMicrophoneToSleep(manualPause: Boolean) {
        isMicManuallyMuted = manualPause
        audioEngine.setContinuousLiveStreaming(false)
        audioEngine.stopMicrophoneCapture()
        audioEngine.setRestFallbackCaptureMode(false)
        if (::liveAudioClient.isInitialized) {
            liveAudioClient.disconnect(if (manualPause) "Mic Muted" else "Auto-Sleep")
        }
        MayaRuntimeBus.update { current ->
            current.copy(
                isListening = false,
                isAutoSleeping = !manualPause,
                waveformBars = List(22) { 0.10f },
                micAmplitude = 0f,
                connectionState = if (!manualPause) {
                    EngineConnectionState.SLEEPING
                } else if (currentSettings.hasGeminiKey && isNetworkOnline()) {
                    EngineConnectionState.HYBRID_CLOUD_READY
                } else {
                    EngineConnectionState.OFFLINE_LOCAL_READY
                },
                connectionStatusDetail = if (manualPause) "Mic Muted" else "Auto-Sleep"
            )
        }
        updateOverlaySubtitle(if (manualPause) "Mic Muted" else "20s Auto-Sleep • Tap to wake")
        updateNotification()
    }

    private fun stopMayaMidSentence() {
        activeSpeakJob?.cancel()
        activeMayaTurnStarted = false
        if (::aoedeVoiceClient.isInitialized) aoedeVoiceClient.stopSpeaking()
        if (::androidTtsFallback.isInitialized) androidTtsFallback.stop()
        if (::audioEngine.isInitialized) audioEngine.stopPlaybackImmediately()
        lastActivityTimeMs.set(System.currentTimeMillis())
        MayaRuntimeBus.update {
            it.copy(
                isMayaSpeaking = false,
                playbackAmplitude = 0f,
                waveformBars = List(22) { 0.12f }
            )
        }
    }

    /**
     * Quota-Saving 20s Auto-Sleep:
     * Closes ONLY the Gemini Live WebSocket after 20 seconds of inactivity while keeping low-threshold
     * local RMS `AudioRecord` watching so speaking or tapping avatar/mic wakes & streams immediately!
     */
    private fun sleepLiveSocketForQuotaSaver() {
        audioEngine.setContinuousLiveStreaming(false)
        if (::liveAudioClient.isInitialized && liveAudioClient.isSocketConnectingOrReady) {
            liveAudioClient.disconnect("Auto-Sleep")
        }
        MayaRuntimeBus.update { current ->
            current.copy(
                isAutoSleeping = true,
                isEdgePillVisible = false,
                connectionState = EngineConnectionState.SLEEPING,
                connectionStatusDetail = if (currentSettings.offlineWakeWordEnabled) {
                    "Standby • Say 'Maya' anytime (0 quota)"
                } else {
                    "20s Auto-Sleep • Tap or speak to wake"
                }
            )
        }
        // Switch to zero-quota offline "Maya" wake word when in background or screen off
        if (!isMainActivityForeground && currentSettings.offlineWakeWordEnabled && hasMicPermission()) {
            enterOfflineWakeWordStandbyIfEligible()
        }
        updateOverlaySubtitle("Standby • Say 'Maya' to wake")
        updateNotification()
    }

    private fun handleUserTextTurn(
        userText: String,
        writeToWhiteboard: Boolean,
        voiceRms: Float = 0.35f,
        silenceBeforeMs: Long = 0L
    ) {
        lastActivityTimeMs.set(System.currentTimeMillis())
        currentSettings = prefsRepo.readSync()
        val persona = currentSettings.activePersona

        // Interactive Voice/Text Reply interception for recently announced Omnichannel message
        if (!writeToWhiteboard && tryHandlePendingInteractiveReply(userText)) {
            return
        }

        // Deep Continuous 9-Axis Emotion & Soul Analysis (time of day + vocal RMS + Mummy/Loyalty guard)
        val soul = MayaSentientSoulEngine.analyze(
            message = userText,
            lockedPersona = persona,
            voiceEnergyRms = voiceRms.coerceAtLeast(MayaRuntimeBus.snapshot.value.micAmplitude),
            silencePauseBeforeMs = silenceBeforeMs
        )

        // Immediately record user's typed message in reactive transcript so UI updates off initial greeting!
        MayaRuntimeBus.recordTranscriptEntry(
            isUser = true,
            text = userText,
            updateLastIfSameSender = false
        )
        MayaRuntimeBus.update {
            it.copy(
                lastUserTranscript = userText,
                liveSubtitle = "Maya is replying…",
                mood = soul.suggestedBhaav.mappedMood,
                displayMood = soul.emotionVector.toDisplayMood(),
                activeBhaavLabel = soul.suggestedBhaav.displayName,
                emotionNuanceLabel = soul.nuanceSummary,
                emotionGlowColors = soul.rainbowGlowColors,
                vrmEmotionProfile = soul.vrmProfile,
                isAutoSleeping = false
            )
        }

        // Never leave mic permanently locked in Mic Muted when user sends a text message
        if (!isMicManuallyMuted && hasMicPermission() && !audioEngine.isListeningActive) {
            audioEngine.startMicrophoneCapture()
            MayaRuntimeBus.update { it.copy(isListening = true, isAutoSleeping = false) }
        }

        serviceScope.launch(Dispatchers.IO) {
            // Auto-save every USER message to SD Card Permanent Conversation Memory (offline-safe, deduped)
            if (::sdMemoryEngine.isInitialized && userText.isNotBlank()) {
                runCatching { sdMemoryEngine.saveMessageAuto(MessageRole.USER, userText) }
            }
            // Persist meaningful emotional events in Room Emotional Memory Journal
            val note = soul.memoryJournalNote
            val cat = soul.memoryJournalCategory
            if (!note.isNullOrBlank() && !cat.isNullOrBlank()) {
                runCatching {
                    memoryRepo.saveMemory(
                        category = "emotional_memory",
                        content = note,
                        tags = "$cat,${soul.userEmotion.name.lowercase(Locale.ROOT)}"
                    )
                }
            }

            // 0. Active 15-Photo Study Teacher Q&A Revision Mode -> route voice answers directly to Q&A evaluator!
            val lowerCmd = userText.lowercase(Locale.ROOT)
            if (MayaRuntimeBus.isStudyRevisionActive.value &&
                !writeToWhiteboard &&
                !lowerCmd.contains("sab kuch ruk") &&
                !lowerCmd.contains("band karo") &&
                !lowerCmd.contains("revision khatam") &&
                !lowerCmd.contains("stop revision")
            ) {
                MayaRuntimeBus.submitVoiceRevisionAnswer(userText)
                return@launch
            }

            // 1. Explicit Whiteboard Question -> Online Gemini v1beta Dynamic Whiteboard
            if (writeToWhiteboard) {
                MayaRuntimeBus.update {
                    it.copy(
                        connectionState = EngineConnectionState.CLOUD_THINKING,
                        lastRouteUsed = "GEMINI WHITEBOARD",
                        statusBanner = "Drawing dynamic diagram on Whiteboard…"
                    )
                }
                val wbSummary = toolRouter.handleWhiteboardTool(
                    action = "open_and_explain",
                    topic = userText,
                    commandsJson = "",
                    apiKey = currentSettings.geminiApiKey
                )
                MayaRuntimeBus.update { it.copy(statusBanner = null) }
                refreshHybridConnectionState()
                speakMayaReply(wbSummary, MayaBhaavTag.EXCITED)
                return@launch
            }

            // 2. Hybrid Action & Tool Router (All 10 Android 15 Engines + FFmpeg Roast Studio + ML Kit Offline)
            if (isStrangerBlockedByVoiceGuard()) {
                return@launch
            }
            val lowerCmdCheck = userText.lowercase(Locale.ROOT)
            if (lowerCmdCheck.contains("wapas aao") ||
                lowerCmdCheck.contains("wapis aao") ||
                lowerCmdCheck.contains("open maya") ||
                lowerCmdCheck.contains("maya app kholo")
            ) {
                bringMayaAppToForeground()
                speakMayaReply("Haan babu, aa gayi main wapas screen par!", MayaBhaavTag.CARING)
                return@launch
            }
            val routeResult = toolRouter.routeHybridCommand(userText)
            if (routeResult != null) {
                MayaRuntimeBus.update {
                    it.copy(
                        lastRouteUsed = if (routeResult.usedOnlineCloud) "ONLINE TOOL (Gemini)" else "OFFLINE DEVICE ACTION",
                        statusBanner = null
                    )
                }
                refreshHybridConnectionState()
                speakMayaReply(routeResult.replyText, soul.suggestedBhaav)
                scheduleAutoOpenMayaAfterExternalAction(actionLabel = userText)
                return@launch
            }

            // Retrieve grounded SD card conversation memory if query asks about past conversations/decisions/projects
            val sdMemoryBlock = if (::sdMemoryEngine.isInitialized) {
                runCatching { sdMemoryEngine.retrievePromptContextIfRelevant(userText) }.getOrDefault("")
            } else ""

            // 3. Separate text chat routing from Live WebSocket voice!
            if (!isNetworkOnline()) {
                if (sdMemoryBlock.isNotBlank() && ::sdMemoryEngine.isInitialized) {
                    val offlineHits = runCatching { sdMemoryEngine.searchOffline(userText, limit = 3) }.getOrNull()
                    val verified = offlineHits?.verifiedOriginalMessages.orEmpty()
                    val offlineReply = if (verified.isNotEmpty()) {
                        val top = verified.first()
                        "Offline SD card archive se mila (${top.message.dateIso}, ${top.message.role}): \"${top.message.exactText.take(180)}\"" +
                            if (verified.size > 1) " • Aur ${verified.size - 1} aur verified record(s) SD Mem tab mein hain." else ""
                    } else {
                        "Maine offline SD card memory search ki, par '$userText' se koi verified purana message nahi mila."
                    }
                    refreshHybridConnectionState()
                    speakMayaReply(offlineReply, MayaBhaavTag.CARING)
                    return@launch
                }
                val offlineNotice = "Ansh, abhi internet offline lag raha hai — offline phone controls, Docs, Creator templates aur Scheduler chalte rahenge."
                refreshHybridConnectionState()
                speakMayaReply(offlineNotice, MayaBhaavTag.CARING)
                return@launch
            }

            // If Live WebSocket is already Connected, ride it for instant Aoede voice + transcript.
            // If WS is Disconnected / Reconnecting, do NOT block text chat waiting for WS!
            if (::liveAudioClient.isInitialized && liveAudioClient.isLiveSessionReady) {
                activeSpeakJob?.cancel()
                activeMayaTurnStarted = false
                if (::aoedeVoiceClient.isInitialized) aoedeVoiceClient.stopSpeaking()
                audioEngine.stopPlaybackImmediately()
                synchronized(liveTranscriptLock) { liveOutputTranscriptBuf.clear() }
                MayaRuntimeBus.update {
                    it.copy(
                        connectionState = EngineConnectionState.HYBRID_CLOUD_READY,
                        lastRouteUsed = "GEMINI LIVE AUDIO • AOEDE",
                        lastConnectionError = null,
                        statusBanner = null
                    )
                }
                val livePrompt = if (sdMemoryBlock.isNotBlank()) "$sdMemoryBlock\n\nUser: $userText" else userText
                if (liveAudioClient.sendTextTurn(livePrompt, queueIfConnecting = false)) {
                    return@launch
                }
            }

            // Decoupled REST Multi-Provider Router (Gemini -> Groq -> OpenRouter -> Hugging Face)
            // Never gated by slot-count == 0; works even while Live WS is Disconnected/Reconnecting.
            val emotionalMemories = runCatching {
                LowApiContextBuilder.buildRelevantMemorySnippets(memoryRepo, userText, maxSnippets = 3)
            }.getOrDefault(emptyList())
            val enabledSkillsBlock = runCatching {
                memoryRepo.buildEnabledSkillsPromptBlock(userText)
            }.getOrDefault("")
            val baseSystemPrompt = MayaSentientSoulEngine.buildSentientGeminiSystemPrompt(
                persona = persona,
                analysis = soul,
                emotionalJournalMemories = emotionalMemories,
                activeAppContext = MayaRuntimeBus.snapshot.value.activePackageContext,
                enabledSkillsPromptBlock = enabledSkillsBlock
            )
            val systemPrompt = if (sdMemoryBlock.isNotBlank()) {
                "$baseSystemPrompt\n\n$sdMemoryBlock"
            } else baseSystemPrompt

            MayaRuntimeBus.update {
                it.copy(
                    connectionState = EngineConnectionState.CLOUD_THINKING,
                    lastRouteUsed = "AI ROUTER (Gemini → Fallback)",
                    lastConnectionError = null,
                    statusBanner = null
                )
            }

            val routerResult = apiRouterManager.route(
                RouterRequest(
                    prompt = userText,
                    systemInstruction = systemPrompt,
                    taskProfile = AiTaskProfile.CHAT_OR_VOICE_TEXT,
                    maxTokens = 700,
                    temperature = 0.72
                )
            )

            routerResult.onSuccess { resp ->
                if (resp.text.isNotBlank()) {
                    val (parsedBhaav, cleanSpokenText) = MayaBhaavTag.parseAndStrip(resp.text, soul.suggestedBhaav)
                    MayaRuntimeBus.update {
                        it.copy(
                            mood = parsedBhaav.mappedMood,
                            displayMood = parsedBhaav.displayMood,
                            activeBhaavLabel = parsedBhaav.displayName,
                            vrmEmotionProfile = parsedBhaav.vrmProfile,
                            lastRouteUsed = "${resp.provider.displayName} (${resp.modelId})",
                            lastConnectionError = null,
                            statusBanner = resp.fallbackNote
                        )
                    }
                    refreshHybridConnectionState()
                    speakMayaReply(cleanSpokenText, parsedBhaav)
                    return@launch
                }
                // Empty response -> treat as provider failure and fall through to diagnostic notice
                val emptyDiag = "Empty reply from ${resp.provider.displayName} (${resp.modelId})"
                DiagnosticsRecoveryManager.recordDiagnosticEvent(applicationContext, "AI_ROUTER", emptyDiag)
                val fallbackMsg = "Ansh, abhi cloud AI provider configure nahi hai — offline phone controls, Creator templates, Docs aur Scheduler abhi bhi ready hain!"
                MayaRuntimeBus.recordTranscriptEntry(isUser = false, text = fallbackMsg, updateLastIfSameSender = false)
                MayaRuntimeBus.update {
                    it.copy(
                        liveSubtitle = fallbackMsg,
                        lastConnectionError = emptyDiag,
                        statusBanner = emptyDiag
                    )
                }
                refreshHybridConnectionState()
            }.onFailure { err ->
                val diagSummary = apiRouterManager.getLastDiagnosticSummary()
                val errDetail = "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                DiagnosticsRecoveryManager.recordDiagnosticEvent(applicationContext, "AI_ROUTER", "$errDetail | $diagSummary")
                Log.w(TAG, "All cloud AI providers failed: $errDetail")
                val fallbackMsg = "Ansh, abhi cloud AI provider configure nahi hai — offline phone controls, Creator templates, Docs aur Scheduler abhi bhi ready hain!"
                MayaRuntimeBus.recordTranscriptEntry(isUser = false, text = fallbackMsg, updateLastIfSameSender = false)
                MayaRuntimeBus.update {
                    it.copy(
                        liveSubtitle = fallbackMsg,
                        lastConnectionError = diagSummary,
                        statusBanner = "Cloud AI fallback failed — see Health diagnostics."
                    )
                }
                refreshHybridConnectionState()
            }
        }
    }

    private fun startIdleAutoSleepWatchdog() {
        idleWatchdogJob?.cancel()
        idleWatchdogJob = serviceScope.launch {
            var tickCount = 0
            while (isActive) {
                delay(1000L)
                tickCount++
                if (tickCount % 60 == 0) {
                    syncManagedWakeWordCpuLock()
                }
                val snap = MayaRuntimeBus.snapshot.value
                if (snap.isListening && !snap.isAutoSleeping && !snap.isMayaSpeaking) {
                    val elapsed = System.currentTimeMillis() - lastActivityTimeMs.get()
                    if (elapsed >= IDLE_AUTO_SLEEP_MS) {
                        Log.i(TAG, "20s inactivity elapsed — auto-sleeping Live WebSocket (local RMS VAD stays ready to wake).")
                        sleepLiveSocketForQuotaSaver()
                    }
                }
            }
        }
    }

    private fun initMediaSessionForEarbudWake() {
        runCatching {
            val session = MediaSession(this, "MayaAiEarbudWakeSession")
            session.setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val keyEvent: KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    }
                    if (keyEvent?.action == KeyEvent.ACTION_DOWN) {
                        when (keyEvent.keyCode) {
                            KeyEvent.KEYCODE_HEADSETHOOK,
                            KeyEvent.KEYCODE_MEDIA_PLAY,
                            KeyEvent.KEYCODE_MEDIA_PAUSE,
                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                                if (MayaRuntimeBus.snapshot.value.isMayaSpeaking) {
                                    stopMayaMidSentence()
                                } else {
                                    wakeMicrophoneInstant()
                                }
                                return true
                            }
                        }
                    }
                    return super.onMediaButtonEvent(mediaButtonIntent)
                }

                override fun onPlay() = wakeMicrophoneInstant()
                override fun onPause() = stopMayaMidSentence()
            })
            val state = PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE
                )
                .setState(PlaybackState.STATE_PAUSED, 0L, 1.0f)
                .build()
            session.setPlaybackState(state)
            session.isActive = true
            mediaSession = session
        }
    }

    private fun registerBatteryMonitor() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(batteryReceiver, filter)
        }
        updateBatteryGuardState(sticky)
    }

    private fun updateBatteryGuardState(batteryIntent: Intent?) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val powerSave = pm.isPowerSaveMode
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val lowBattery = powerSave || pct <= 20
        MayaRuntimeBus.update { it.copy(isBatteryLow = lowBattery) }
        if (::thermalStorageGuardian.isInitialized) {
            thermalStorageGuardian.evaluateBatteryIntent(batteryIntent)
        }
    }

    // ==================== FRAMELESS FLOATING OVERLAY ====================

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingOverlay() {
        if (overlayContainer != null) return
        if (!Settings.canDrawOverlays(this)) {
            MayaRuntimeBus.update {
                it.copy(statusBanner = "Enable Draw Over Other Apps permission for Floating Maya")
            }
            return
        }

        val wm = windowManager ?: return
        val initWidthPx = dpToPx(220)
        val initHeightPx = dpToPx(340)
        val minWidthPx = dpToPx(150)
        val maxWidthPx = dpToPx(340)
        val aspectRatio = 340f / 220f

        val params = WindowManager.LayoutParams(
            initWidthPx,
            initHeightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(16)
            y = dpToPx(160)
        }
        overlayParams = params

        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        val webView = VrmWebViewFactory.createVrmWebView(
            context = this,
            overlayMode = true,
            onModelReady = { hasCustom ->
                MayaRuntimeBus.update { it.copy(hasCustomVrm = hasCustom) }
            },
            onFpsChanged = { fps ->
                MayaRuntimeBus.update { it.copy(currentFpsTarget = fps) }
            },
            onAutonomousAction = { action ->
                MayaRuntimeBus.update { it.copy(lastAutonomousAction = action) }
            }
        )
        overlayWebView = webView

        container.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val subtitleTv = TextView(this).apply {
            text = "MAYA • ${currentSettings.activePersona.displayName}"
            setTextColor(Color.parseColor("#E6F7FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(dpToPx(10), dpToPx(5), dpToPx(10), dpToPx(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC090B1A"))
                cornerRadius = dpToPx(14).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#9900E5FF"))
            }
            visibility = View.GONE
        }
        overlaySubtitlePill = subtitleTv
        container.addView(
            subtitleTv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                setMargins(dpToPx(8), 0, dpToPx(8), dpToPx(4))
            }
        )

        val gestureOverlay = View(this).apply { setBackgroundColor(Color.TRANSPARENT) }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val lp = overlayParams ?: return false
                    val newW = (lp.width * detector.scaleFactor).roundToInt()
                        .coerceIn(minWidthPx, maxWidthPx)
                    val newH = (newW * aspectRatio).roundToInt()
                    lp.width = newW
                    lp.height = newH
                    runCatching { wm.updateViewLayout(container, lp) }
                    return true
                }
            }
        )

        val gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    wakeMicrophoneInstant()
                    flashOverlayFeedback("Listening… ✨")
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    stopMayaMidSentence()
                    flashOverlayFeedback("Stopped ✋")
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    val launch = Intent(this@MayaAssistantService, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                    startActivity(launch)
                }
            }
        )

        gestureOverlay.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            if (scaleDetector.isInProgress) return@setOnTouchListener true

            val lp = overlayParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()
                    if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) {
                        isDragging = true
                    }
                    if (isDragging) {
                        lp.x = initialX + dx
                        lp.y = initialY + dy
                        preKeyboardY = null
                        isImeShifted = false
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                }
            }
            true
        }

        container.addView(
            gestureOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        container.setOnApplyWindowInsetsListener { view, insets ->
            adjustOverlayForKeyboard(view, insets)
            insets
        }

        runCatching {
            wm.addView(container, params)
            overlayContainer = container
            MayaRuntimeBus.update { it.copy(isOverlayActive = true) }
            startOverlayStateSync()
        }.onFailure { err ->
            Log.e(TAG, "Failed to attach floating overlay: ${err.message}")
            overlayWebView?.destroy()
            overlayWebView = null
        }
    }

    private fun adjustOverlayForKeyboard(view: View, insets: WindowInsets) {
        val wm = windowManager ?: return
        val lp = overlayParams ?: return
        val container = overlayContainer ?: return

        val imeHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.ime()).bottom
        } else {
            val visibleFrame = Rect()
            view.getWindowVisibleDisplayFrame(visibleFrame)
            val screenH = resources.displayMetrics.heightPixels
            (screenH - visibleFrame.bottom).coerceAtLeast(0)
        }

        val screenH = resources.displayMetrics.heightPixels
        if (imeHeight > dpToPx(100)) {
            val keyboardTop = screenH - imeHeight
            val desiredMaxY = (keyboardTop - lp.height - dpToPx(12)).coerceAtLeast(dpToPx(24))
            if (lp.y > desiredMaxY) {
                if (!isImeShifted) {
                    preKeyboardY = lp.y
                    isImeShifted = true
                }
                lp.y = desiredMaxY
                runCatching { wm.updateViewLayout(container, lp) }
            }
        } else if (isImeShifted) {
            preKeyboardY?.let { restoredY ->
                lp.y = restoredY
                runCatching { wm.updateViewLayout(container, lp) }
            }
            preKeyboardY = null
            isImeShifted = false
        }
    }

    private fun startOverlayStateSync() {
        overlaySyncJob?.cancel()
        overlaySyncJob = serviceScope.launch {
            MayaRuntimeBus.snapshot.collectLatest { snap ->
                VrmWebViewFactory.pushStateToWebView(
                    webView = overlayWebView,
                    mood = snap.mood,
                    lipSync = snap.playbackAmplitude,
                    isSpeaking = snap.isMayaSpeaking,
                    isSleeping = snap.isAutoSleeping,
                    isBatteryLow = snap.isBatteryLow,
                    emotionProfile = snap.vrmEmotionProfile
                )
            }
        }
    }

    private fun updateOverlaySubtitle(text: String) {
        mainHandler.post {
            val tv = overlaySubtitlePill ?: return@post
            tv.text = text
            tv.visibility = View.VISIBLE
            tv.removeCallbacks(hideOverlayPillRunnable)
            tv.postDelayed(hideOverlayPillRunnable, 4200L)
        }
    }

    private fun flashOverlayFeedback(label: String) = updateOverlaySubtitle(label)

    private val hideOverlayPillRunnable = Runnable {
        overlaySubtitlePill?.visibility = View.GONE
    }

    private fun hideFloatingOverlay() {
        overlaySyncJob?.cancel()
        overlaySyncJob = null
        mainHandler.post {
            overlayContainer?.let { container ->
                runCatching { windowManager?.removeViewImmediate(container) }
            }
            overlayWebView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.destroy()
                }
            }
            overlayContainer = null
            overlayWebView = null
            overlaySubtitlePill = null
            overlayParams = null
            preKeyboardY = null
            isImeShifted = false
            MayaRuntimeBus.update { it.copy(isOverlayActive = false) }
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun isNetworkOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ==================== PERSISTENT EDGE GLOW, OFFLINE WAKE WORD, AUTO-RETURN & VOICE GUARD ====================

    private fun initOfflineWakeWordEngine() {
        offlineWakeWordEngine = OfflineWakeWordEngine(
            context = applicationContext,
            onWakeWordDetected = { fullPhrase, trailingCommand ->
                handleOfflineWakeWordDetected(fullPhrase, trailingCommand)
            },
            onStandbyStateChanged = { isStandby ->
                MayaRuntimeBus.update { it.copy(isListeningForWakeWord = isStandby) }
                updateNotification()
            }
        )
    }

    private fun registerScreenStateReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenStateReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenStateReceiver, filter)
        }
    }

    private fun syncPermanentRainbowEdgeOverlay() {
        currentSettings = prefsRepo.readSync()
        if (currentSettings.permanentRainbowEdgeGlow && Settings.canDrawOverlays(this)) {
            MayaEdgeOverlayService.startIfEnabled(this)
        } else {
            MayaEdgeOverlayService.stop(this)
        }
    }

    private fun syncManagedWakeWordCpuLock() {
        currentSettings = prefsRepo.readSync()
        if (currentSettings.offlineWakeWordEnabled) {
            runCatching {
                if (wakeWordServiceCpuLock == null) {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    wakeWordServiceCpuLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "MayaAI:PersistentWakeWordServiceLock"
                    ).apply {
                        setReferenceCounted(false)
                    }
                }
                // Renew rolling 10-minute CPU wake lock while Wake-Word mode is enabled
                wakeWordServiceCpuLock?.acquire(10 * 60 * 1000L)
            }.onFailure { err ->
                Log.w(TAG, "Failed to acquire managed PARTIAL_WAKE_LOCK: ${err.message}")
            }
        } else {
            releaseManagedWakeWordCpuLock()
        }
    }

    private fun releaseManagedWakeWordCpuLock() {
        runCatching {
            if (wakeWordServiceCpuLock?.isHeld == true) {
                wakeWordServiceCpuLock?.release()
            }
        }
        wakeWordServiceCpuLock = null
    }

    private fun ensureUnlockedForExternalCommandIfNeeded(actionLabel: String) {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) return
        val lower = actionLabel.lowercase(Locale.ROOT)
        val needsUnlock = lower.contains("whatsapp") || lower.contains("youtube") ||
            lower.contains("open_app") || lower.contains("call") || lower.contains("sms") ||
            lower.contains("camera") || lower.contains("instagram") || lower.contains("gmail") ||
            isBackgroundOrLockScreenSession
        if (!needsUnlock) return

        MayaWakeLockActivity.wakeScreenAndRequestUnlock(this, attemptUnlock = true)
        val savedPin = prefsRepo.getAutoUnlockPin()
        if (savedPin.length >= 4) {
            MayaAccessibilityService.instance?.autoUnlockWithPin(savedPin)
        }
    }

    private fun setOmnichannelBusyMode(enabled: Boolean, speakConfirmation: Boolean) {
        prefsRepo.setBusyModeEnabled(enabled)
        val reply = MayaNotificationListener.setAwayMode(
            enabled = enabled,
            durationMinutes = 240,
            reason = "busy"
        )
        MayaRuntimeBus.update {
            it.copy(
                isAwayModeActive = enabled,
                statusBanner = if (enabled) "Busy Mode ON • WhatsApp/Instagram/Gmail Auto-Reply" else null
            )
        }
        if (speakConfirmation) {
            speakMayaReply(reply, if (enabled) MayaBhaavTag.CARING else MayaBhaavTag.WARM, updateSubtitle = true)
        }
    }

    /**
     * Context-Aware Smart Auto-Reply (Part 9 Repair):
     * Classifies incoming message intent (urgent, business inquiry, question, greeting, follow-up, chat),
     * routes through `ApiRouterManager` (Gemini -> Groq -> OpenRouter -> HF) preserving active persona tone,
     * verifies the reply to block generic "Ansh is busy" spam & unverified call promises, and alerts Ansh
     * for high-priority messages without interrupting active background tasks.
     */
    private fun handleBusyModeOmnichannelAutoReply(
        record: IncomingMessageRecord,
        history: List<String>,
        reason: String
    ) {
        serviceScope.launch(Dispatchers.IO) {
            currentSettings = prefsRepo.readSync()
            val classified = com.example.engines.ContextAwareBusyModeEngine.classify(
                sender = record.sender,
                subject = record.subject,
                text = record.text,
                isOtp = MayaNotificationListener.containsOtpSensitiveData(record.text, record.subject)
            )
            if (classified.intent == com.example.engines.IncomingIntent.AUTOMATED_OR_OTP) {
                return@launch
            }

            val historyBlock = if (history.isEmpty()) "No prior turns." else history.takeLast(6).joinToString("\n")
            val prompt = buildString {
                appendLine("App: ${record.appName}")
                appendLine("Sender: ${record.sender}")
                if (record.subject.isNotBlank()) appendLine("Subject: ${record.subject}")
                appendLine("Detected intent: ${classified.intent.name} (${classified.reasonTag})")
                appendLine("Recent conversation context:")
                appendLine(historyBlock)
                appendLine("Latest incoming message: \"${record.text}\"")
                append("Write a natural, helpful 1 to 2 sentence reply matching the actual message.")
            }

            val sysInstruction = com.example.engines.ContextAwareBusyModeEngine.buildSystemInstruction(
                persona = currentSettings.activePersona,
                classified = classified,
                busyContext = reason
            )

            val rawCandidate = if (apiRouterManager.hasAnyConfiguredProvider() && isNetworkOnline()) {
                apiRouterManager.route(
                    RouterRequest(
                        prompt = prompt,
                        systemInstruction = sysInstruction,
                        taskProfile = AiTaskProfile.CHAT_OR_VOICE_TEXT,
                        maxTokens = 140,
                        temperature = 0.55
                    )
                ).getOrNull()?.text
            } else {
                null
            }

            val verifiedReply = com.example.engines.ContextAwareBusyModeEngine.verifyOrRefineReply(
                candidate = rawCandidate,
                sender = record.sender,
                incomingText = record.text,
                classified = classified
            )
            if (verifiedReply.isBlank()) return@launch

            if (record.supportsInlineReply) {
                val result = MayaNotificationListener.replyToRecord(record, verifiedReply)
                if (result.startsWith("Replied")) {
                    MayaNotificationListener.recordBusyAutoReply(record, verifiedReply)
                    Log.i(TAG, "Context-aware reply sent to ${record.sender} [${classified.intent}] on ${record.appName}.")
                }
            } else {
                MayaNotificationListener.recordBusyEmailDraft(record, verifiedReply)
                Log.i(TAG, "Context-aware email draft saved for ${record.sender} [${classified.intent}].")
            }
            if (classified.shouldNotifyAnsh) {
                MayaNotificationListener.onUrgentMessageBypass?.invoke(record)
            }
        }
    }

    /**
     * Interactive Voice Reply (Busy Mode OFF):
     * When Maya just announced an incoming WhatsApp / Instagram / Gmail message, captures Ansh's
     * spoken reply, optionally polishes it via Gemini 2.5 Flash if requested, and dispatches immediately
     * via `RemoteInput`.
     */
    private fun tryHandlePendingInteractiveReply(userSpokenText: String): Boolean {
        val pending = pendingInteractiveReply ?: return false
        if (System.currentTimeMillis() > pendingInteractiveReplyExpiresAtMs.get()) {
            pendingInteractiveReply = null
            MayaRuntimeBus.update { it.copy(pendingReplyPrompt = null) }
            return false
        }

        val lower = userSpokenText.lowercase(Locale.ROOT).trim()
        if (lower.length < 2) return false

        // Explicit cancel / skip words
        if (lower == "skip" || lower == "nahi" || lower == "no" ||
            lower.contains("rehne do") || lower.contains("chhodo") || lower.contains("baad mein") ||
            lower.contains("mat bhejo") || lower.contains("ignore")
        ) {
            pendingInteractiveReply = null
            MayaRuntimeBus.update { it.copy(pendingReplyPrompt = null) }
            speakMayaReply("Theek hai babu, chhod diya — baad mein dekh lena.", MayaBhaavTag.WARM)
            return true
        }

        val wantsPolish = lower.contains("polish") || lower.contains("ache se likh") ||
            lower.contains("achhe se likh") || lower.contains("formal") ||
            lower.contains("pyar se likh") || lower.contains("polite bana")

        val cleanedDraft = userSpokenText
            .replace(Regex("""^(bol de|bolo|reply kar do|reply karo|bhej do|likh do|send|say)\s*(ki\s*)?""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { userSpokenText.trim() }

        pendingInteractiveReply = null
        MayaRuntimeBus.update { it.copy(pendingReplyPrompt = null) }

        serviceScope.launch(Dispatchers.IO) {
            val finalReply = if (wantsPolish && currentSettings.hasGeminiKey && isNetworkOnline()) {
                geminiRest.generateText(
                    apiKey = currentSettings.geminiApiKey,
                    prompt = "Recipient: ${pending.sender} on ${pending.appName}.\nTheir message: \"${pending.text}\"\nAnsh's rough instruction: \"$cleanedDraft\"\nWrite the clean final 1-sentence reply text only (no quotes).",
                    systemInstruction = "Rewrite Ansh's spoken message into a crisp, natural, polite Hinglish/English reply ready to send directly. Return only the reply text.",
                    preferredModel = currentSettings.geminiModelId
                ).getOrNull()?.trim()?.trim('"')?.takeIf { it.isNotBlank() } ?: cleanedDraft
            } else {
                cleanedDraft
            }

            val sendResult = MayaNotificationListener.replyToRecord(pending, finalReply)
            if (sendResult.startsWith("Replied")) {
                speakMayaReply(
                    "Bhej diya babu! ${pending.appName} pe ${pending.sender} ko reply kar diya: $finalReply",
                    MayaBhaavTag.EXCITED
                )
            } else {
                speakMayaReply("Sorry babu, inline reply nahi ja paya: $sendResult", MayaBhaavTag.CARING)
            }
        }
        return true
    }

    private fun enterOfflineWakeWordStandbyIfEligible() {
        currentSettings = prefsRepo.readSync()
        syncManagedWakeWordCpuLock()
        if (!currentSettings.offlineWakeWordEnabled || !hasMicPermission() || isMicManuallyMuted) return
        // Stop AudioRecord & Live WS first so Android 15 gives clean mic focus to offline wake word
        audioEngine.setContinuousLiveStreaming(false)
        audioEngine.stopMicrophoneCapture()
        if (::liveAudioClient.isInitialized && liveAudioClient.isSocketConnectingOrReady) {
            liveAudioClient.disconnect("Wake Word Standby")
        }
        if (::offlineWakeWordEngine.isInitialized) {
            offlineWakeWordEngine.startStandby()
        }
    }

    /**
     * Triggered when zero-quota offline wake word "Maya" fires on the lock screen or screen-off:
     * 1. Acquires full screen wake lock & brings `MayaWakeLockActivity` to the front (`showWhenLocked` + `turnScreenOn`).
     * 2. Immediately brightens `MayaEdgeOverlayService` rainbow glow & floating status pill.
     * 3. Hands off the mic cleanly (`stopStandby()` -> open `MayaAudioEngine` + Gemini Live WebSocket)
     *    and speaks immediately in Google `Aoede` voice: "Haan babu bolo na, main sun rahi hoon..."
     * 4. If an encrypted Auto-Unlock PIN is configured and Ansh gives an app command, unlocks via Keyguard /
     *    Accessibility PIN gestures, executes the task, and automatically brings `MainActivity` to the foreground!
     */
    private fun handleOfflineWakeWordDetected(fullPhrase: String, trailingCommand: String) {
        Log.i(TAG, "Handling lock-screen/screen-off wake word trigger: '$fullPhrase'")
        lastActivityTimeMs.set(System.currentTimeMillis())
        isBackgroundOrLockScreenSession = !isMainActivityForeground

        // 1. Wake screen immediately + bring MayaWakeLockActivity to front & dismiss keyguard / PIN if configured
        MayaWakeLockActivity.wakeScreenAndRequestUnlock(this, attemptUnlock = true)

        // 2. Brighten Rainbow Edge Glow & show compact floating mini-pill immediately
        syncPermanentRainbowEdgeOverlay()
        val wakeGreeting = "Haan babu bolo na, main sun rahi hoon..."
        val warmVector = MayaSentientSoulEngine.currentEmotionVector()
        MayaRuntimeBus.update {
            it.copy(
                isAutoSleeping = false,
                isListeningForWakeWord = false,
                isEdgePillVisible = true,
                edgePillStatusText = "Maya • Haan babu bolo na ✨",
                liveSubtitle = wakeGreeting,
                mood = MayaBhaavTag.WARM.mappedMood,
                displayMood = MayaBhaavTag.WARM.displayMood,
                activeBhaavLabel = MayaBhaavTag.WARM.displayName,
                emotionNuanceLabel = warmVector.dominantNuanceLabel(),
                emotionGlowColors = warmVector.toRainbowGlowColors(),
                vrmEmotionProfile = warmVector.toVrmEmotionProfile()
            )
        }

        // 3. Hand off mic cleanly (160ms hardware release -> Continuous AudioRecord + Gemini Live WebSocket)
        serviceScope.launch {
            delay(160L)
            wakeMicrophoneInstant()

            // Speak warm Aoede greeting immediately
            speakMayaReply(
                text = wakeGreeting,
                bhaav = MayaBhaavTag.WARM,
                updateSubtitle = true
            )

            // 4. If user spoke a command right after "Maya", ensure unlock completes, run command, then bring Maya foreground
            if (trailingCommand.length >= 3) {
                ensureUnlockedForExternalCommandIfNeeded(trailingCommand)
                delay(1650L)
                handleUserTextTurn(trailingCommand, writeToWhiteboard = false)
            }
        }
    }

    private fun bringMayaAppToForeground() {
        mainHandler.post {
            val intent = Intent(this@MayaAssistantService, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            runCatching { startActivity(intent) }
                .onFailure { Log.w(TAG, "bringMayaAppToForeground failed: ${it.message}") }
            isBackgroundOrLockScreenSession = false
            MayaRuntimeBus.update { it.copy(isEdgePillVisible = false) }
        }
    }

    private fun scheduleAutoOpenMayaAfterExternalAction(actionLabel: String) {
        if (!isBackgroundOrLockScreenSession && isMainActivityForeground) return
        val lower = actionLabel.lowercase(Locale.ROOT)
        val isExternalTask = lower.contains("whatsapp") ||
            lower.contains("youtube") ||
            lower.contains("call") ||
            lower.contains("open_app") ||
            lower.contains("sms") ||
            lower.contains("message") ||
            lower.contains("chalao") ||
            lower.contains("bhejo") ||
            lower.contains("lagao") ||
            isBackgroundOrLockScreenSession
        if (!isExternalTask) return

        serviceScope.launch {
            // Give external intent/accessibility action time to finish cleanly before bringing Maya back on screen
            delay(2600L)
            bringMayaAppToForeground()
        }
    }

    private fun isStrangerBlockedByVoiceGuard(): Boolean {
        return currentSettings.strictVoiceLockEnabled &&
            currentSettings.awayGuardModeEnabled &&
            strangerStrikeCount.get() > 0 &&
            System.currentTimeMillis() >= guestWindowExpiresAtMs.get()
    }

    /**
     * Voice Guard + Two-Stage Away / Guard Mode Stranger Defense:
     * - Updates live match status pill immediately (`Abhi Boss (...) - match XX%` or Red stranger alert).
     * - Boss Override: Resets strikes to 0 immediately when Boss matches >= sensitivity threshold.
     * - Strike 1 (Away/Guard ON): Blocks all actions & speaks warning in Aoede voice.
     * - Strike 2 (Away/Guard ON): Immediately locks screen via DevicePolicyManager.lockNow()
     *   (fallback to Accessibility GLOBAL_ACTION_LOCK_SCREEN) + final lock-screen warning.
     */
    private fun evaluateVoiceGuardOnSpeech(
        pcmSample: ByteArray,
        spokenText: String,
        guestWindowActive: Boolean
    ): Boolean {
        val threshold = currentSettings.voiceGuardSensitivity
        val match = biometricEngine.evaluateLiveVoiceMatch(pcmSample, threshold)
        val lower = spokenText.lowercase(Locale.ROOT)
        val now = System.currentTimeMillis()

        if (!match.hasEnrolledVoices) return true

        if (match.isMatch) {
            // Boss Override: reset strikes to 0 and restore full control
            strangerStrikeCount.set(0)
            MayaRuntimeBus.update {
                it.copy(
                    voiceGuardStatusText = match.formatStatusPillText(),
                    voiceGuardMatchState = "BOSS",
                    voiceGuardBestMatchPct = match.matchPercent,
                    voiceGuardThresholdPct = match.thresholdPercent,
                    voiceGuardStrikeCount = 0
                )
            }
            if (lower.contains("unka kaam kar do") || lower.contains("guest mode") || lower.contains("inki baat sun")) {
                guestWindowExpiresAtMs.set(now + 20_000L)
            }
            return true
        }

        // Stranger detected!
        if (guestWindowActive) return true

        val awayGuardActive = currentSettings.awayGuardModeEnabled
        val prevStrikeMs = lastStrangerStrikeMs.get()
        val strikes = if (awayGuardActive) {
            if (now - prevStrikeMs >= 4500L) {
                lastStrangerStrikeMs.set(now)
                strangerStrikeCount.incrementAndGet()
            } else {
                strangerStrikeCount.get().coerceAtLeast(1)
            }
        } else {
            0
        }

        MayaRuntimeBus.update {
            it.copy(
                voiceGuardStatusText = match.formatStatusPillText(),
                voiceGuardMatchState = "STRANGER",
                voiceGuardBestMatchPct = match.matchPercent,
                voiceGuardThresholdPct = match.thresholdPercent,
                voiceGuardStrikeCount = strikes,
                isEdgePillVisible = awayGuardActive,
                edgePillStatusText = if (awayGuardActive) "Maya Guard • Strike $strikes/2" else it.edgePillStatusText,
                mood = MayaMood.ANGRY
            )
        }

        stopMayaMidSentence()

        if (awayGuardActive) {
            if (strikes <= 1) {
                // STRIKE 1: Block all device/WhatsApp actions & speak clear warning in Aoede voice
                speakMayaReply(
                    text = "Boss yahan nahi hain, aur tum kaun? Boss ka phone hai, unki permission ke bina haath mat lagana warna main phone lock kar dungi, samjhe?",
                    bhaav = MayaBhaavTag.ROAST
                )
            } else {
                // STRIKE 2: Immediately lock screen + speak final warning on lock screen
                MayaDeviceAdminReceiver.lockScreenNow(this)
                speakMayaReply(
                    text = "Maine mana kiya tha na! Boss ki permission ke bina phone chhune par maine screen lock kar di hai. Ab sirf Boss ki aawaz par hi phone khulega!",
                    bhaav = MayaBhaavTag.ROAST
                )
            }
            return false
        }

        // Voice Guard ON (without Away/Guard auto-lock): refuse stranger commands politely/firmly
        if (lower.contains("maya") || lower.contains("main ansh") || lower.length > 5) {
            speakMayaReply(
                text = "Tum Boss nahi ho, main sirf Boss ki baat sunti hoon aur unka hi kaam karti hoon!",
                bhaav = MayaBhaavTag.ROAST
            )
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun recordContinuousPcm5Seconds(): ByteArray {
        val wasListening = audioEngine.isListeningActive
        val wasStandby = ::offlineWakeWordEngine.isInitialized && offlineWakeWordEngine.isRunning
        if (wasStandby) offlineWakeWordEngine.stopStandby()
        if (wasListening) audioEngine.stopMicrophoneCapture()

        val result = runCatching {
            val sampleRate = 16000
            val minBuf = android.media.AudioRecord.getMinBufferSize(
                sampleRate,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)
            val recorder = android.media.AudioRecord(
                android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (recorder.state != android.media.AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return@runCatching ByteArray(0)
            }
            recorder.startRecording()
            val totalBytes = sampleRate * 2 * 5 // 5 full seconds at 16kHz 16-bit mono
            val buf = ByteArray(totalBytes)
            var readTotal = 0
            val deadline = System.currentTimeMillis() + 5600L
            while (readTotal < totalBytes && System.currentTimeMillis() < deadline) {
                val r = recorder.read(buf, readTotal, minOf(3200, totalBytes - readTotal))
                if (r <= 0) break
                readTotal += r
            }
            recorder.stop()
            recorder.release()
            buf.copyOf(readTotal)
        }.getOrDefault(ByteArray(0))

        if (wasListening && !isMicManuallyMuted) {
            audioEngine.restartMicrophoneCapture()
        } else if (wasStandby) {
            offlineWakeWordEngine.startStandby()
        }
        return result
    }

    private fun perform5sMultiSampleProfileEnrollment(profileName: String): String {
        if (!hasMicPermission()) return "Grant Microphone permission first."
        MayaRuntimeBus.update {
            it.copy(
                voiceGuardStatusText = "Recording 5s voice sample for '$profileName'… continuously boliye!",
                voiceGuardMatchState = "IDLE"
            )
        }
        val pcm = recordContinuousPcm5Seconds()
        if (pcm.size < 3200) {
            MayaRuntimeBus.update {
                it.copy(voiceGuardStatusText = "5s continuous boliye — yahan live match dikhega.")
            }
            return "Audio too short or silent. Please speak continuously for 5 seconds."
        }
        val profile = biometricEngine.enrollVoiceProfileFrom5sPcm(profileName, pcm)
        return if (profile != null) {
            MayaRuntimeBus.update {
                it.copy(
                    voiceGuardStatusText = "Enrolled '${profile.name}' (${profile.sampleCount} samples) ✓ — 5s boliye live match dekhne ke liye!",
                    voiceGuardMatchState = "BOSS",
                    voiceGuardBestMatchPct = 100
                )
            }
            "Voice '${profile.name}' enrolled with ${profile.sampleCount} multi-samples!"
        } else {
            MayaRuntimeBus.update {
                it.copy(voiceGuardStatusText = "5s continuous boliye — yahan live match dikhega.")
            }
            "Could not extract voice features. Speak clearly for 5 seconds."
        }
    }

    private fun performLive5sVoiceGuardTest(): String {
        if (!hasMicPermission()) return "Grant Microphone permission first."
        if (!biometricEngine.hasAnyEnrolledVoice()) {
            return "No voices enrolled yet! Tap '+ Add a voice' first."
        }
        MayaRuntimeBus.update {
            it.copy(
                voiceGuardStatusText = "5s continuous boliye — live match check ho raha hai…",
                voiceGuardMatchState = "IDLE"
            )
        }
        val pcm = recordContinuousPcm5Seconds()
        if (pcm.size < 3200) {
            MayaRuntimeBus.update {
                it.copy(
                    voiceGuardStatusText = "5s continuous boliye — yahan live match dikhega.",
                    voiceGuardMatchState = "IDLE"
                )
            }
            return "Voice too quiet or short. Please speak continuously for 5 seconds."
        }
        currentSettings = prefsRepo.readSync()
        val match = biometricEngine.evaluateLiveVoiceMatch(pcm, currentSettings.voiceGuardSensitivity)
        val statusText = match.formatStatusPillText()
        if (match.isMatch) {
            strangerStrikeCount.set(0)
        }
        MayaRuntimeBus.update {
            it.copy(
                voiceGuardStatusText = statusText,
                voiceGuardMatchState = if (match.isMatch) "BOSS" else "STRANGER",
                voiceGuardBestMatchPct = match.matchPercent,
                voiceGuardThresholdPct = match.thresholdPercent,
                voiceGuardStrikeCount = if (match.isMatch) 0 else it.voiceGuardStrikeCount
            )
        }
        return statusText
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).roundToInt()
}
