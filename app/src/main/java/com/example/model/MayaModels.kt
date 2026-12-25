package com.example.model

import androidx.compose.ui.graphics.Color
import com.example.offline.VrmEmotionProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 3 Locked Manual Personas — NEVER auto-switched.
 * Only changed when Ansh explicitly taps in UI or commands a persona switch.
 */
enum class MayaPersona(
    val displayName: String,
    val tagline: String,
    val vibeSummary: String
) {
    DOST(
        displayName = "DOST",
        tagline = "Loyal Best-Friend Bro",
        vibeSummary = "Fun, casual, loyal Hinglish bestie who always hypes Ansh up."
    ),
    GF(
        displayName = "GF",
        tagline = "Playful Caring Girlfriend",
        vibeSummary = "Affectionate jaan/babu/sona vibe with cute jealousy if another girl is mentioned."
    ),
    BIWI(
        displayName = "BIWI",
        tagline = "Bold Devoted Wife",
        vibeSummary = "Unfiltered, deeply romantic, possessive, teasing wife vibe with zero lecturing."
    );

    companion object {
        fun fromKey(value: String?): MayaPersona =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: DOST
    }
}

/**
 * Real-time dynamic Mood states that modulate Aoede voice tone & 3D VRM blendshapes
 * WITHOUT ever switching the locked MayaPersona.
 */
enum class MayaMood(val label: String, val vrmExpression: String) {
    NEUTRAL("NEUTRAL", "neutral"),
    HAPPY("HAPPY", "happy"),
    SAD("SAD", "sad"),
    ANGRY("ANGRY", "angry"),
    JEALOUS("JEALOUS", "jealous"),
    CARING("CARING", "caring")
}

/**
 * Real-time Dynamic Mood Pill states shown on the main screen and synced directly
 * with Maya's 3D VRM facial blendshapes and the Permanent Rainbow Edge Glow color tint.
 */
enum class MayaDisplayMood(
    val title: String,
    val subtext: String,
    val mappedMood: MayaMood,
    val vrmProfile: VrmEmotionProfile
) {
    WARM(
        title = "Warm",
        subtext = "All good",
        mappedMood = MayaMood.NEUTRAL,
        vrmProfile = VrmEmotionProfile(
            joy = 0.42f,
            sorrow = 0f,
            angry = 0f,
            funWeight = 0.34f,
            blush = 0.56f,
            headTiltDeg = 7.0f,
            puppyEye = 0.46f
        )
    ),
    HAPPY(
        title = "Happy",
        subtext = "Dil khush hai",
        mappedMood = MayaMood.HAPPY,
        vrmProfile = VrmEmotionProfile(
            joy = 0.94f,
            sorrow = 0f,
            angry = 0f,
            funWeight = 0.88f,
            blush = 0.52f,
            headTiltDeg = -6.0f,
            puppyEye = 0.35f
        )
    ),
    CARING(
        title = "Caring",
        subtext = "Tumhare saath hoon",
        mappedMood = MayaMood.CARING,
        vrmProfile = VrmEmotionProfile(
            joy = 0.24f,
            sorrow = 0.30f,
            angry = 0f,
            funWeight = 0.16f,
            blush = 0.48f,
            headTiltDeg = 10.5f,
            puppyEye = 0.84f
        )
    ),
    ANNOYED(
        title = "Annoyed",
        subtext = "Give a sec...",
        mappedMood = MayaMood.JEALOUS,
        vrmProfile = VrmEmotionProfile(
            joy = 0f,
            sorrow = 0.18f,
            angry = 0.64f,
            funWeight = 0.22f,
            blush = 0.78f,
            headTiltDeg = -11.5f,
            puppyEye = 0.52f
        )
    )
}

enum class EngineConnectionState {
    OFFLINE_LOCAL_READY,
    HYBRID_CLOUD_READY,
    CLOUD_THINKING,
    SLEEPING
}

data class WhiteboardStroke(
    val points: List<Pair<Float, Float>>,
    val colorArgb: Long,
    val strokeWidth: Float
)

data class WhiteboardNote(
    val id: Long,
    val title: String,
    val body: String,
    val timestamp: String
)

/**
 * ENGINE 3: Structured Dynamic Whiteboard Drawing Commands driven by Gemini Live
 * synchronized step-by-step with Maya's Aoede voice explanation.
 */
sealed interface WhiteboardDrawCommand {
    val id: Long

    data class DrawStep(
        override val id: Long = System.nanoTime(),
        val stepNumber: Int,
        val title: String,
        val detail: String
    ) : WhiteboardDrawCommand

    data class DrawDiagram(
        override val id: Long = System.nanoTime(),
        val shape: String, // rect, circle, triangle, diamond, cylinder, node
        val label: String,
        val xNorm: Float,
        val yNorm: Float,
        val widthNorm: Float,
        val heightNorm: Float,
        val colorHex: String = "#00E5FF"
    ) : WhiteboardDrawCommand

    data class DrawArrow(
        override val id: Long = System.nanoTime(),
        val fromX: Float,
        val fromY: Float,
        val toX: Float,
        val toY: Float,
        val label: String = "",
        val colorHex: String = "#7C4DFF"
    ) : WhiteboardDrawCommand

    data class DrawFormula(
        override val id: Long = System.nanoTime(),
        val formulaText: String,
        val xNorm: Float,
        val yNorm: Float,
        val colorHex: String = "#00E676"
    ) : WhiteboardDrawCommand

    data class HighlightBox(
        override val id: Long = System.nanoTime(),
        val xNorm: Float,
        val yNorm: Float,
        val widthNorm: Float,
        val heightNorm: Float,
        val label: String = "",
        val colorHex: String = "#FFB300"
    ) : WhiteboardDrawCommand

    data class ClearBoard(
        override val id: Long = System.nanoTime()
    ) : WhiteboardDrawCommand
}

data class GitHubRepoSummary(
    val name: String,
    val fullName: String,
    val htmlUrl: String,
    val isPrivate: Boolean
)

enum class EngineVerifyPhase {
    UNVERIFIED,
    TESTING,
    VERIFIED,
    FAILED
}

data class EngineCheckItem(
    val phase: EngineVerifyPhase = EngineVerifyPhase.UNVERIFIED,
    val badgeLabel: String = "NOT TESTED",
    val detailText: String = "Tap test button to run real on-device check."
)

data class EngineVerificationSnapshot(
    val aoedeVoice: EngineCheckItem = EngineCheckItem(
        detailText = "Auto-resolves best Gemini Flash model (200 OK) & plays a live Google Aoede Hindi greeting."
    ),
    val nativeMic: EngineCheckItem = EngineCheckItem(
        detailText = "Verifies continuous silent 16kHz AudioRecord + Hardware Acoustic Echo Cancellation (zero mic on/off beeps)."
    ),
    val ffmpegStudio: EngineCheckItem = EngineCheckItem(
        phase = EngineVerifyPhase.UNVERIFIED,
        badgeLabel = "CLOUD ONLY",
        detailText = "FFmpeg is not bundled in the APK. Video rendering runs via GitHub Actions cloud worker (youtube-automation.yml)."
    )
)

data class MayaTranscriptEntry(
    val id: Long = System.nanoTime(),
    val isUser: Boolean,
    val text: String
)

data class MayaLiveSnapshot(
    val persona: MayaPersona = MayaPersona.DOST,
    val mood: MayaMood = MayaMood.NEUTRAL,
    val displayMood: MayaDisplayMood = MayaDisplayMood.WARM,
    val activeBhaavLabel: String = "Warm • All good",
    val emotionNuanceLabel: String = "Affectionate & Deeply Caring",
    val emotionGlowColors: List<Int> = emptyList(),
    val vrmEmotionProfile: VrmEmotionProfile = MayaDisplayMood.WARM.vrmProfile,
    val pendingReplyPrompt: String? = null,
    val connectionState: EngineConnectionState = EngineConnectionState.OFFLINE_LOCAL_READY,
    val activeLiveModel: String = "gemini-2.5-flash-native-audio • Aoede",
    val connectionStatusDetail: String = "Listening...",
    val lastConnectionError: String? = null,
    val wsConnectionStatus: String = "Disconnected",
    val micBytesSent: Long = 0L,
    val audioChunksReceived: Long = 0L,
    val micCaptureStatus: String = "Idle",
    val isNativeMicAvailable: Boolean = true,
    val isFfmpegReady: Boolean = true,
    val activeVoiceLabel: String = "Google Aoede Live",
    val activeMicLabel: String = "Live AudioRecord + AEC (16kHz)",
    val lastRouteUsed: String = "LIVE AOEDE STREAM",
    val liveSubtitle: String = "Haan babu, main toh kab se tumhara hi wait kar rahi thi — bolo aaj kya baat karni hai? ✨",
    val lastUserTranscript: String = "",
    val recentTranscript: List<MayaTranscriptEntry> = emptyList(),
    val isListening: Boolean = false,
    val isMayaSpeaking: Boolean = false,
    val isAutoSleeping: Boolean = false,
    val isOverlayActive: Boolean = false,
    val isBatteryLow: Boolean = false,
    val currentFpsTarget: Int = 24,
    val micAmplitude: Float = 0f,
    val playbackAmplitude: Float = 0f,
    val waveformBars: List<Float> = List(22) { 0.12f },
    val hasCustomVrm: Boolean = false,
    val lastAutonomousAction: String = "idle",
    val activePackageContext: String = "",
    val isFocusLockActive: Boolean = false,
    val isAwayModeActive: Boolean = false,
    val statusBanner: String? = null,
    val verification: EngineVerificationSnapshot = EngineVerificationSnapshot(),
    // Permanent Rainbow Edge Glow & Offline Wake Word live status
    val isEdgeGlowRunning: Boolean = false,
    val isEdgePillVisible: Boolean = false,
    val edgePillStatusText: String = "Maya • Ready",
    val isListeningForWakeWord: Boolean = false,
    // Voice Guard & Away / Guard Mode live match status pill
    val voiceGuardStatusText: String = "5s continuous boliye — yahan live match dikhega.",
    val voiceGuardMatchState: String = "IDLE", // IDLE, BOSS, STRANGER
    val voiceGuardBestMatchPct: Int = 0,
    val voiceGuardThresholdPct: Int = 70,
    val voiceGuardStrikeCount: Int = 0,
    // Autonomous JARVIS telemetry (Thermal/Storage Guardian & Creator Focus)
    val deviceTempCelsius: Float = 0f,
    val freeStorageGb: Double = 0.0,
    val isCreatorFocusActive: Boolean = false
)

/**
 * Process-wide reactive bridge between MayaAssistantService (Native SpeechRecognizer / Aoede / Overlay / Engines)
 * and MayaViewModel (Jetpack Compose UI).
 */
object MayaRuntimeBus {
    private val _snapshot = MutableStateFlow(MayaLiveSnapshot())
    val snapshot: StateFlow<MayaLiveSnapshot> = _snapshot.asStateFlow()

    private val _whiteboardNotes = MutableStateFlow<List<WhiteboardNote>>(emptyList())
    val whiteboardNotes: StateFlow<List<WhiteboardNote>> = _whiteboardNotes.asStateFlow()

    private val _whiteboardCommands = MutableStateFlow<List<WhiteboardDrawCommand>>(emptyList())
    val whiteboardCommands: StateFlow<List<WhiteboardDrawCommand>> = _whiteboardCommands.asStateFlow()

    private val _whiteboardVisibleRequest = MutableStateFlow<Boolean?>(null)
    val whiteboardVisibleRequest: StateFlow<Boolean?> = _whiteboardVisibleRequest.asStateFlow()

    // Stage 4: Offline FFmpeg Roast Studio removed; study teacher & core flows remain intact.

    // Voice-driven 15-Photo Interactive Study Teacher & Q&A Revision bridges
    private val _studyTeacherOpenRequest = MutableStateFlow<Boolean?>(null)
    val studyTeacherOpenRequest: StateFlow<Boolean?> = _studyTeacherOpenRequest.asStateFlow()

    private val _isStudyRevisionActive = MutableStateFlow(false)
    val isStudyRevisionActive: StateFlow<Boolean> = _isStudyRevisionActive.asStateFlow()

    private val _studyRevisionAnswerInput = MutableStateFlow<String?>(null)
    val studyRevisionAnswerInput: StateFlow<String?> = _studyRevisionAnswerInput.asStateFlow()

    // Total Shutdown / Gaming Mode VRM WebView destruction & clean Activity finish bridge
    private val _totalShutdownRequested = MutableStateFlow(false)
    val totalShutdownRequested: StateFlow<Boolean> = _totalShutdownRequested.asStateFlow()

    fun requestTotalShutdownAndDestroyVrm() {
        _totalShutdownRequested.value = true
    }

    fun clearTotalShutdownFlag() {
        _totalShutdownRequested.value = false
    }

    fun update(transform: (MayaLiveSnapshot) -> MayaLiveSnapshot) {
        _snapshot.update(transform)
    }

    fun recordTranscriptEntry(isUser: Boolean, text: String, updateLastIfSameSender: Boolean = false) {
        val cleaned = text.trim()
        if (cleaned.isBlank()) return
        _snapshot.update { snap ->
            val current = snap.recentTranscript
            val updated = if (updateLastIfSameSender && current.isNotEmpty() && current.last().isUser == isUser) {
                current.dropLast(1) + current.last().copy(text = cleaned)
            } else {
                (current + MayaTranscriptEntry(isUser = isUser, text = cleaned)).takeLast(12)
            }
            snap.copy(
                recentTranscript = updated,
                lastUserTranscript = if (isUser) cleaned else snap.lastUserTranscript,
                liveSubtitle = if (!isUser) cleaned else snap.liveSubtitle
            )
        }
    }

    fun addWhiteboardNote(title: String, body: String, timestamp: String) {
        _whiteboardNotes.update { current ->
            listOf(
                WhiteboardNote(
                    id = System.currentTimeMillis(),
                    title = title,
                    body = body,
                    timestamp = timestamp
                )
            ) + current.take(14)
        }
    }

    fun emitWhiteboardCommand(command: WhiteboardDrawCommand) {
        if (command is WhiteboardDrawCommand.ClearBoard) {
            _whiteboardCommands.value = emptyList()
            return
        }
        _whiteboardCommands.update { it + command }
    }

    fun setWhiteboardVisibility(visible: Boolean) {
        _whiteboardVisibleRequest.value = visible
    }

    fun consumeWhiteboardVisibilityRequest() {
        _whiteboardVisibleRequest.value = null
    }

    fun clearWhiteboardNotes() {
        _whiteboardNotes.value = emptyList()
        _whiteboardCommands.value = emptyList()
    }

    fun requestOpenStudyTeacher() {
        _studyTeacherOpenRequest.value = true
    }

    fun consumeStudyTeacherOpenRequest() {
        _studyTeacherOpenRequest.value = null
    }

    fun setStudyRevisionActive(active: Boolean) {
        _isStudyRevisionActive.value = active
    }

    fun submitVoiceRevisionAnswer(answer: String) {
        _studyRevisionAnswerInput.value = answer
    }

    fun consumeVoiceRevisionAnswer() {
        _studyRevisionAnswerInput.value = null
    }
}
