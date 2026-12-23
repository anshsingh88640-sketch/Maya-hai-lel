package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.RoundedCorner
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.SecurePreferencesRepository
import com.example.model.MayaDisplayMood
import com.example.model.MayaRuntimeBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.sin

/**
 * Permanent Rainbow Edge Glow Overlay Service (`MayaEdgeOverlayService`):
 * - Runs as an Android 15 `specialUse` Foreground Service (`START_STICKY`).
 * - Attaches a full-screen, strictly touch-transparent overlay (`TYPE_APPLICATION_OVERLAY` +
 *   `FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCHABLE or FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS`)
 *   that stays visible across ALL apps, the home screen, and over the lock screen without ever
 *   intercepting user touches.
 * - Renders a smooth 60fps `SweepGradient` animated rainbow glow hugging all 4 rounded screen edges:
 *   - Idle: subtle soft 3.5dp rainbow aura.
 *   - Listening / Speaking: increases glow thickness, brightness, and rotation speed dynamically with voice amplitude.
 * - Includes a sleek top-center floating status mini-pill when Maya wakes or speaks.
 */
class MayaEdgeOverlayService : Service() {

    companion object {
        private const val TAG = "MayaEdgeOverlaySvc"
        private const val CHANNEL_ID = "maya_rainbow_edge_overlay_channel"
        private const val NOTIFICATION_ID = 4208

        const val ACTION_START_GLOW = "com.example.maya.ACTION_START_EDGE_GLOW"
        const val ACTION_STOP_GLOW = "com.example.maya.ACTION_STOP_EDGE_GLOW"

        fun startIfEnabled(context: Context) {
            val prefs = SecurePreferencesRepository(context.applicationContext)
            if (prefs.isManuallyKilledSync()) return
            if (!prefs.readSync().permanentRainbowEdgeGlow) return
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, MayaEdgeOverlayService::class.java).apply {
                action = ACTION_START_GLOW
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                Log.w(TAG, "Unable to start MayaEdgeOverlayService: ${err.message}")
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, MayaEdgeOverlayService::class.java))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateCollectJob: Job? = null
    private var windowManager: WindowManager? = null
    private var rootContainer: FrameLayout? = null
    private var glowView: RainbowEdgeGlowView? = null
    private var statusPillContainer: LinearLayout? = null
    private var statusPillDot: View? = null
    private var statusPillText: TextView? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForegroundSafe()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe()
        when (intent?.action) {
            ACTION_STOP_GLOW -> {
                detachOverlay()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val prefs = SecurePreferencesRepository(applicationContext)
                if (prefs.isManuallyKilledSync() ||
                    !prefs.readSync().permanentRainbowEdgeGlow ||
                    !Settings.canDrawOverlays(this)
                ) {
                    detachOverlay()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                attachOverlayIfNeeded()
                startStateCollector()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stateCollectJob?.cancel()
        detachOverlay()
        serviceScope.cancel()
        MayaRuntimeBus.update { it.copy(isEdgeGlowRunning = false) }
        super.onDestroy()
    }

    private fun startForegroundSafe() {
        val notif = buildNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        }.onFailure { err ->
            Log.w(TAG, "startForegroundSafe fallback: ${err.message}")
            runCatching { startForeground(NOTIFICATION_ID, notif) }
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.edge_overlay_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.edge_overlay_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            210,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Maya Rainbow Edge Aura")
            .setContentText("Active across apps & lock screen • Touch-transparent")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openIntent)
            .build()
    }

    private fun attachOverlayIfNeeded() {
        if (rootContainer != null) return
        if (!Settings.canDrawOverlays(this)) return
        val wm = windowManager ?: return

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = false
            isFocusable = false
        }

        val edgeView = RainbowEdgeGlowView(this)
        glowView = edgeView
        container.addView(
            edgeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Compact floating mini-pill status indicator (top-center, touch-transparent)
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpToPx(14), dpToPx(6), dpToPx(14), dpToPx(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D9080B18"))
                cornerRadius = dpToPx(24).toFloat()
                setStroke(dpToPx(1.5f), Color.parseColor("#CC00E5FF"))
            }
            alpha = 0f
            visibility = View.GONE
        }

        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00E5FF"))
            }
        }
        statusPillDot = dot
        pill.addView(
            dot,
            LinearLayout.LayoutParams(dpToPx(9), dpToPx(9)).apply {
                marginEnd = dpToPx(8)
            }
        )

        val label = TextView(this).apply {
            text = "Maya • Ready"
            setTextColor(Color.parseColor("#F1F9FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
        }
        statusPillText = label
        pill.addView(label)

        statusPillContainer = pill
        container.addView(
            pill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dpToPx(42)
            }
        )

        runCatching {
            wm.addView(container, params)
            rootContainer = container
            edgeView.startAnimationLoop()
            MayaRuntimeBus.update { it.copy(isEdgeGlowRunning = true) }
            Log.i(TAG, "Permanent Rainbow Edge Glow Overlay attached.")
        }.onFailure { err ->
            Log.e(TAG, "Failed to attach rainbow edge overlay: ${err.message}")
            glowView = null
            statusPillContainer = null
        }
    }

    private fun startStateCollector() {
        stateCollectJob?.cancel()
        stateCollectJob = serviceScope.launch {
            MayaRuntimeBus.snapshot.collectLatest { snap ->
                val isActiveVoice = snap.isMayaSpeaking || (snap.isListening && !snap.isAutoSleeping)
                val amplitude = max(snap.micAmplitude, snap.playbackAmplitude).coerceIn(0f, 1f)
                val isStrangerAlert = snap.voiceGuardMatchState == "STRANGER" && snap.voiceGuardStrikeCount > 0

                glowView?.updateReactiveState(
                    isActive = isActiveVoice || snap.isEdgePillVisible,
                    isSpeaking = snap.isMayaSpeaking,
                    amplitude = amplitude,
                    isAlertRed = isStrangerAlert,
                    displayMood = snap.displayMood,
                    customEmotionColors = snap.emotionGlowColors
                )

                val shouldShowPill = snap.isEdgePillVisible || snap.isMayaSpeaking || isStrangerAlert
                val pillText = when {
                    isStrangerAlert -> "Maya Guard • Unauthorized Voice!"
                    snap.isMayaSpeaking -> "Maya • ${snap.displayMood.title} (${snap.displayMood.subtext})"
                    snap.isEdgePillVisible && snap.edgePillStatusText.isNotBlank() -> snap.edgePillStatusText
                    snap.isListening && !snap.isAutoSleeping -> "Maya • Listening…"
                    else -> "Maya • ${snap.displayMood.title}"
                }

                val moodAccentColor = when (snap.displayMood) {
                    MayaDisplayMood.WARM -> Color.parseColor("#FF77A9")
                    MayaDisplayMood.HAPPY -> Color.parseColor("#00E676")
                    MayaDisplayMood.CARING -> Color.parseColor("#64D8FF")
                    MayaDisplayMood.ANNOYED -> Color.parseColor("#FF6E40")
                }

                updateMiniStatusPill(
                    visible = shouldShowPill,
                    text = pillText,
                    accentColor = when {
                        isStrangerAlert -> Color.parseColor("#FF3B5C")
                        snap.isMayaSpeaking -> moodAccentColor
                        else -> moodAccentColor
                    }
                )
            }
        }
    }

    private fun updateMiniStatusPill(visible: Boolean, text: String, accentColor: Int) {
        val pill = statusPillContainer ?: return
        val label = statusPillText ?: return
        val dot = statusPillDot ?: return

        label.text = text
        (dot.background as? GradientDrawable)?.setColor(accentColor)
        (pill.background as? GradientDrawable)?.setStroke(dpToPx(1.5f), accentColor)

        if (visible) {
            if (pill.visibility != View.VISIBLE) {
                pill.visibility = View.VISIBLE
                pill.alpha = 0f
            }
            pill.animate().alpha(1f).setDuration(220L).start()
        } else if (pill.visibility == View.VISIBLE) {
            pill.animate()
                .alpha(0f)
                .setDuration(260L)
                .withEndAction { pill.visibility = View.GONE }
                .start()
        }
    }

    private fun detachOverlay() {
        glowView?.stopAnimationLoop()
        rootContainer?.let { container ->
            runCatching { windowManager?.removeViewImmediate(container) }
        }
        rootContainer = null
        glowView = null
        statusPillContainer = null
        statusPillDot = null
        statusPillText = null
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).toInt()

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

    /**
     * Smooth 60fps Hardware-Accelerated Rainbow Edge Border View (`SweepGradient`).
     * Hugs all 4 rounded screen corners (auto-detecting Android 12+ display rounded corners).
     */
    private class RainbowEdgeGlowView(context: Context) : View(context) {

        // Mood-tinted Rainbow SweepGradient palettes (synced live with MayaDisplayMood)
        private val warmRainbowColors = intArrayOf(
            Color.parseColor("#FF5FA2"), // Warm Rose Pink
            Color.parseColor("#FF8A65"), // Soft Coral Peach
            Color.parseColor("#FFD180"), // Warm Amber Gold
            Color.parseColor("#FF80AB"), // Loving Blush Pink
            Color.parseColor("#64FFDA"), // Subtle Aqua Shimmer
            Color.parseColor("#B388FF"), // Soft Lavender Violet
            Color.parseColor("#FF5FA2")  // Seamless Loop
        )

        private val happyRainbowColors = intArrayOf(
            Color.parseColor("#FFD600"), // Bright Joy Gold
            Color.parseColor("#00E676"), // Cyber Mint Green
            Color.parseColor("#00E5FF"), // Electric Cyan
            Color.parseColor("#4D6BFF"), // Vivid Indigo
            Color.parseColor("#FF4081"), // Cheerful Magenta
            Color.parseColor("#FFAB00"), // Sunny Amber
            Color.parseColor("#FFD600")  // Seamless Loop
        )

        private val caringRainbowColors = intArrayOf(
            Color.parseColor("#64FFDA"), // Soothing Seafoam
            Color.parseColor("#40C4FF"), // Gentle Sky Cyan
            Color.parseColor("#B388FF"), // Soft Periwinkle Lavender
            Color.parseColor("#F48FB1"), // Tender Pastel Rose
            Color.parseColor("#80DEEA"), // Calm Aqua
            Color.parseColor("#7C4DFF"), // Deep Comfort Violet
            Color.parseColor("#64FFDA")  // Seamless Loop
        )

        private val annoyedRainbowColors = intArrayOf(
            Color.parseColor("#FF1744"), // Fiery Rose Crimson
            Color.parseColor("#FF6D00"), // Pouty Tangerine Amber
            Color.parseColor("#FF4081"), // Dramatic Magenta
            Color.parseColor("#D500F9"), // Electric Violet
            Color.parseColor("#FF5252"), // Vivid Coral Red
            Color.parseColor("#FF9100"), // Spicy Gold
            Color.parseColor("#FF1744")  // Seamless Loop
        )

        private val alertColors = intArrayOf(
            Color.parseColor("#FF1744"),
            Color.parseColor("#FF6D00"),
            Color.parseColor("#FF1744"),
            Color.parseColor("#D50000"),
            Color.parseColor("#FF1744")
        )

        private val density = resources.displayMetrics.density
        private var cornerRadiusPx = 34f * density

        private val outerAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val coreEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        private val shaderMatrix = Matrix()
        private val drawRect = RectF()
        private var warmShader: SweepGradient? = null
        private var happyShader: SweepGradient? = null
        private var caringShader: SweepGradient? = null
        private var annoyedShader: SweepGradient? = null
        private var customEmotionShader: SweepGradient? = null
        private var lastCustomEmotionColors: List<Int> = emptyList()
        private var alertShader: SweepGradient? = null

        @Volatile
        private var targetActive = false
        @Volatile
        private var targetSpeaking = false
        @Volatile
        private var targetAmplitude = 0f
        @Volatile
        private var targetAlertRed = false
        @Volatile
        private var targetDisplayMood: MayaDisplayMood = MayaDisplayMood.WARM
        @Volatile
        private var targetCustomEmotionColors: List<Int> = emptyList()

        private var smoothedIntensity = 0f
        private var smoothedAmplitude = 0f
        private var rotationAngleDeg = 0f
        private var lastFrameNanos = 0L
        private var isRunning = false

        private val choreographer = Choreographer.getInstance()
        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isRunning) return
                val dtSec = if (lastFrameNanos == 0L) {
                    1f / 60f
                } else {
                    ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                }
                lastFrameNanos = frameTimeNanos

                val goalIntensity = when {
                    targetAlertRed -> 1.0f
                    targetSpeaking -> 0.95f
                    targetActive -> 0.72f
                    else -> 0.0f
                }
                smoothedIntensity += (goalIntensity - smoothedIntensity) * (dtSec * 6.5f).coerceAtMost(1f)
                smoothedAmplitude += (targetAmplitude - smoothedAmplitude) * (dtSec * 12f).coerceAtMost(1f)

                // Idle: calm 42 deg/s; Active/Speaking: dynamic 130-260 deg/s
                val speedDegPerSec = 42f + (smoothedIntensity * 115f) + (smoothedAmplitude * 110f)
                rotationAngleDeg = (rotationAngleDeg + speedDegPerSec * dtSec) % 360f

                invalidate()
                choreographer.postFrameCallback(this)
            }
        }

        fun updateReactiveState(
            isActive: Boolean,
            isSpeaking: Boolean,
            amplitude: Float,
            isAlertRed: Boolean,
            displayMood: MayaDisplayMood,
            customEmotionColors: List<Int> = emptyList()
        ) {
            targetActive = isActive
            targetSpeaking = isSpeaking
            targetAmplitude = amplitude.coerceIn(0f, 1f)
            targetAlertRed = isAlertRed
            targetDisplayMood = displayMood
            targetCustomEmotionColors = customEmotionColors
        }

        fun startAnimationLoop() {
            if (isRunning) return
            isRunning = true
            lastFrameNanos = 0L
            choreographer.postFrameCallback(frameCallback)
        }

        fun stopAnimationLoop() {
            isRunning = false
            choreographer.removeFrameCallback(frameCallback)
        }

        override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val topLeft = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
                val bottomLeft = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0
                val detected = max(topLeft, bottomLeft)
                if (detected > 0) {
                    cornerRadiusPx = detected.toFloat()
                }
            }
            return super.onApplyWindowInsets(insets)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                val cx = w / 2f
                val cy = h / 2f
                warmShader = SweepGradient(cx, cy, warmRainbowColors, null)
                happyShader = SweepGradient(cx, cy, happyRainbowColors, null)
                caringShader = SweepGradient(cx, cy, caringRainbowColors, null)
                annoyedShader = SweepGradient(cx, cy, annoyedRainbowColors, null)
                alertShader = SweepGradient(cx, cy, alertColors, null)
                if (targetCustomEmotionColors.size >= 4) {
                    lastCustomEmotionColors = targetCustomEmotionColors
                    customEmotionShader = SweepGradient(cx, cy, targetCustomEmotionColors.toIntArray(), null)
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val latestCustom = targetCustomEmotionColors
            if (latestCustom.size >= 4 && latestCustom != lastCustomEmotionColors) {
                lastCustomEmotionColors = latestCustom
                customEmotionShader = SweepGradient(w / 2f, h / 2f, latestCustom.toIntArray(), null)
            }

            val shader = (if (targetAlertRed) {
                alertShader
            } else if (customEmotionShader != null && latestCustom.size >= 4) {
                customEmotionShader
            } else {
                when (targetDisplayMood) {
                    MayaDisplayMood.WARM -> warmShader
                    MayaDisplayMood.HAPPY -> happyShader
                    MayaDisplayMood.CARING -> caringShader
                    MayaDisplayMood.ANNOYED -> annoyedShader
                }
            }) ?: return
            shaderMatrix.setRotate(rotationAngleDeg, w / 2f, h / 2f)
            shader.setLocalMatrix(shaderMatrix)

            // Subtle organic breathing pulse
            val breathe = ((sin(Math.toRadians((rotationAngleDeg * 2.0))) + 1.0) * 0.5).toFloat()
            val dynamicBoost = (smoothedIntensity * 0.65f + smoothedAmplitude * 0.75f).coerceIn(0f, 1.35f)

            // Idle: 3.5dp soft edge aura -> Active/Speaking: swells to 8-12dp + bright bloom
            val coreWidthPx = (3.4f + dynamicBoost * 4.2f) * density
            val midWidthPx = (6.8f + dynamicBoost * 9.5f) * density
            val outerWidthPx = (11.5f + dynamicBoost * 16.0f) * density

            val baseAlpha = (0.50f + breathe * 0.14f + smoothedIntensity * 0.36f).coerceIn(0.35f, 1.0f)

            outerAuraPaint.shader = shader
            outerAuraPaint.strokeWidth = outerWidthPx
            outerAuraPaint.alpha = (baseAlpha * (42f + dynamicBoost * 58f)).toInt().coerceIn(22, 130)

            midGlowPaint.shader = shader
            midGlowPaint.strokeWidth = midWidthPx
            midGlowPaint.alpha = (baseAlpha * (95f + dynamicBoost * 85f)).toInt().coerceIn(55, 200)

            coreEdgePaint.shader = shader
            coreEdgePaint.strokeWidth = coreWidthPx
            coreEdgePaint.alpha = (baseAlpha * (175f + dynamicBoost * 80f)).toInt().coerceIn(120, 255)

            // Inset slightly by half core stroke so the rainbow hugs the physical edges cleanly
            val inset = coreWidthPx * 0.48f
            drawRect.set(inset, inset, w - inset, h - inset)

            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, outerAuraPaint)
            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, midGlowPaint)
            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, coreEdgePaint)
        }
    }
}
