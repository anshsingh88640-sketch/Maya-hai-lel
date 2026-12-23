package com.example.ui.screens

import android.webkit.WebView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.SentimentDissatisfied
import androidx.compose.material.icons.rounded.SentimentVerySatisfied
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.EngineConnectionState
import com.example.model.MayaDisplayMood
import com.example.model.MayaLiveSnapshot
import com.example.model.MayaPersona
import com.example.model.MayaRuntimeBus
import com.example.model.MayaTranscriptEntry
import com.example.ui.MayaUiControlState
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElectricPurpleGlow
import com.example.ui.theme.ElectricPurpleSoft
import com.example.ui.theme.MidnightIndigoCard
import com.example.ui.theme.MidnightIndigoDeep
import com.example.ui.theme.MidnightIndigoElevated
import com.example.ui.theme.MidnightIndigoMid
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanGlow
import com.example.ui.theme.NeonCyanSoft
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import com.example.ui.theme.StatusRose
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.vrm.VrmWebViewFactory
import kotlinx.coroutines.delay

@Composable
fun MayaMainScreen(
    snapshot: MayaLiveSnapshot,
    uiState: MayaUiControlState,
    onToggleWhiteboard: () -> Unit,
    onToggleHub: () -> Unit = {},
    onToggleSettings: () -> Unit,
    onTogglePersonaQuickBar: () -> Unit,
    onSelectLockedPersona: (MayaPersona) -> Unit,
    onToggleKeyboard: () -> Unit,
    onTypedMessageChange: (String) -> Unit,
    onSendTypedMessage: () -> Unit,
    onToggleMic: () -> Unit,
    onWakeMic: () -> Unit,
    onStopSpeaking: () -> Unit,
    onLaunchOverlayAndMinimize: () -> Unit
) {
    var stageWebView by remember { mutableStateOf<WebView?>(null) }
    var isVrmStageMounted by remember { mutableStateOf(false) }

    val isShutdownRequested by MayaRuntimeBus.totalShutdownRequested.collectAsStateWithLifecycle()

    // Staggered Safe Initialization: render dark-glassmorphism Compose UI immediately,
    // then mount Three.js WebView safely after 500ms so launch is 100% crash-free.
    LaunchedEffect(isShutdownRequested) {
        if (isShutdownRequested) {
            isVrmStageMounted = false
            stageWebView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            stageWebView = null
        } else if (!isVrmStageMounted) {
            delay(500L)
            isVrmStageMounted = true
        }
    }

    // Push live state + Sentient Bhaav emotion profile to the in-app 3D VRM WebView seamlessly
    LaunchedEffect(
        stageWebView,
        snapshot.mood,
        snapshot.displayMood,
        snapshot.vrmEmotionProfile,
        snapshot.playbackAmplitude,
        snapshot.isMayaSpeaking,
        snapshot.isAutoSleeping,
        snapshot.isBatteryLow
    ) {
        VrmWebViewFactory.pushStateToWebView(
            webView = stageWebView,
            mood = snapshot.mood,
            lipSync = snapshot.playbackAmplitude,
            isSpeaking = snapshot.isMayaSpeaking,
            isSleeping = snapshot.isAutoSleeping,
            isBatteryLow = snapshot.isBatteryLow,
            emotionProfile = snapshot.vrmEmotionProfile
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            stageWebView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
            stageWebView = null
        }
    }

    val backgroundBrush = remember {
        Brush.verticalGradient(
            colors = listOf(MidnightIndigoDeep, MidnightIndigoMid, MidnightIndigoDeep)
        )
    }

    val moodAuraColor by animateColorAsState(
        targetValue = when (snapshot.displayMood) {
            MayaDisplayMood.WARM -> StatusRose.copy(alpha = 0.22f)
            MayaDisplayMood.HAPPY -> StatusGreen.copy(alpha = 0.20f)
            MayaDisplayMood.CARING -> NeonCyan.copy(alpha = 0.24f)
            MayaDisplayMood.ANNOYED -> StatusAmber.copy(alpha = 0.24f)
        },
        animationSpec = tween(550),
        label = "moodAuraColor"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        // Subtle ambient mood-reactive & neon atmospheric radial aura behind 3D stage
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(moodAuraColor, Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.42f),
                    radius = size.minDimension * 0.65f
                ),
                radius = size.minDimension * 0.65f,
                center = Offset(size.width * 0.5f, size.height * 0.42f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ElectricPurpleGlow, Color.Transparent),
                    center = Offset(size.width * 0.82f, size.height * 0.24f),
                    radius = size.minDimension * 0.48f
                ),
                radius = size.minDimension * 0.48f,
                center = Offset(size.width * 0.82f, size.height * 0.24f)
            )
        }

        // Main adaptive column layout
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ==================== TOP BAR ====================
            MayaTopBar(
                snapshot = snapshot,
                onTapStatusPill = onTogglePersonaQuickBar,
                onTapWhiteboard = onToggleWhiteboard,
                onTapHub = onToggleHub,
                onTapSettings = onToggleSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            )

            Spacer(modifier = Modifier.height(6.dp))

            // ==================== REAL-TIME DYNAMIC MOOD STATUS PILL ====================
            LiveMoodStatusPill(
                displayMood = snapshot.displayMood,
                isSpeaking = snapshot.isMayaSpeaking,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            )

            Spacer(modifier = Modifier.height(6.dp))

            // ==================== LIVE DEBUG TELEMETRY PILL ====================
            LiveDebugTelemetryPill(
                wsStatus = snapshot.wsConnectionStatus,
                micBytesSent = snapshot.micBytesSent,
                audioChunksReceived = snapshot.audioChunksReceived,
                micCaptureStatus = snapshot.micCaptureStatus,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            )

            // Quick Manual Locked Persona Switcher (drops down cleanly only when Ansh taps top-left pill)
            AnimatedVisibility(
                visible = uiState.showPersonaQuickBar,
                enter = fadeIn(tween(180)) + slideInVertically { -it / 2 },
                exit = fadeOut(tween(140)) + slideOutVertically { -it / 2 }
            ) {
                QuickPersonaPillRow(
                    activePersona = snapshot.persona,
                    onSelect = onSelectLockedPersona,
                    onLaunchOverlay = onLaunchOverlayAndMinimize,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                )
            }

            // ==================== CENTER STAGE (75% HEIGHT 3D VRM) ====================
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .pointerInput(snapshot.isMayaSpeaking, snapshot.isAutoSleeping) {
                        detectTapGestures(
                            onTap = {
                                if (snapshot.isAutoSleeping || !snapshot.isListening) {
                                    onWakeMic()
                                }
                            },
                            onDoubleTap = {
                                onStopSpeaking()
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isVrmStageMounted) {
                    AndroidView(
                        factory = { ctx ->
                            runCatching {
                                VrmWebViewFactory.createVrmWebView(
                                    context = ctx,
                                    overlayMode = false,
                                    onModelReady = { hasCustom ->
                                        MayaRuntimeBus.update { it.copy(hasCustomVrm = hasCustom) }
                                    },
                                    onFpsChanged = { fps ->
                                        MayaRuntimeBus.update { it.copy(currentFpsTarget = fps) }
                                    }
                                ).also { stageWebView = it }
                            }.getOrElse {
                                android.view.View(ctx).apply {
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("vrm_center_stage")
                    )
                } else {
                    Text(
                        text = "Initializing Maya 3D Stage…",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan.copy(alpha = 0.7f)
                    )
                }

                // Subtle floating indicator pill if Maya is in 20s Auto-Sleep
                androidx.compose.animation.AnimatedVisibility(
                    visible = snapshot.isAutoSleeping,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MidnightIndigoElevated,
                        modifier = Modifier
                            .border(1.dp, StatusAmber.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                            .clickable(onClick = onWakeMic)
                            .testTag("wake_sleep_pill")
                    ) {
                        Text(
                            text = "20s Auto-Sleep • Tap avatar or mic to wake",
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusAmber,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // ==================== REACTIVE MINI-TRANSCRIPT & LIVE SUBTITLE CARD ====================
            BottomSubtitleCard(
                subtitle = snapshot.liveSubtitle,
                recentTranscript = snapshot.recentTranscript,
                isSpeaking = snapshot.isMayaSpeaking,
                isListening = snapshot.isListening,
                isAutoSleeping = snapshot.isAutoSleeping,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            )

            // ==================== SILENT KEYBOARD INPUT BAR (COLLAPSIBLE) ====================
            AnimatedVisibility(
                visible = uiState.showKeyboardInput,
                enter = fadeIn(tween(180)) + slideInVertically { it / 2 },
                exit = fadeOut(tween(140)) + slideOutVertically { it / 2 }
            ) {
                SilentTextInputRow(
                    value = uiState.typedMessage,
                    onValueChange = onTypedMessageChange,
                    onSend = onSendTypedMessage,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // ==================== BOTTOM CONTROL BAR ====================
            MayaBottomControlBar(
                snapshot = snapshot,
                isKeyboardOpen = uiState.showKeyboardInput,
                onToggleKeyboard = onToggleKeyboard,
                onToggleMic = {
                    if (snapshot.isMayaSpeaking) onStopSpeaking() else onToggleMic()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            )
        }
    }
}

@Composable
private fun MayaTopBar(
    snapshot: MayaLiveSnapshot,
    onTapStatusPill: () -> Unit,
    onTapWhiteboard: () -> Unit,
    onTapHub: () -> Unit,
    onTapSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "statusDotPulse")
    val dotAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotAlpha"
    )

    val statusDotColor by animateColorAsState(
        targetValue = when {
            snapshot.isMayaSpeaking -> ElectricPurple
            snapshot.isAutoSleeping -> StatusAmber
            snapshot.isListening -> StatusGreen
            snapshot.connectionState == EngineConnectionState.CLOUD_THINKING -> NeonCyan
            else -> TextMuted
        },
        label = "dotColor"
    )

    val liveStateText = when {
        snapshot.isMayaSpeaking -> "Speaking..."
        snapshot.isAutoSleeping -> "Auto-Sleep"
        snapshot.isListening -> "Listening..."
        else -> "Mic Muted"
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Glass Pill: Live Status Dot + "MAYA • [ACTIVE_PERSONA]" / "[MOOD] • Listening/Speaking"
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(22.dp))
                .background(MidnightIndigoCard)
                .border(
                    width = 1.dp,
                    brush = Brush.horizontalGradient(listOf(NeonCyanSoft, ElectricPurpleSoft)),
                    shape = RoundedCornerShape(22.dp)
                )
                .clickable(onClick = onTapStatusPill)
                .padding(horizontal = 14.dp, vertical = 9.dp)
                .testTag("top_status_pill"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(statusDotColor.copy(alpha = dotAlpha))
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "MAYA • ${snapshot.persona.displayName}",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${snapshot.displayMood.title} • $liveStateText",
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        snapshot.isMayaSpeaking -> ElectricPurple
                        snapshot.isAutoSleeping -> StatusAmber
                        snapshot.isListening -> NeonCyan
                        else -> TextSecondary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Top-Right Circular Glass Buttons: 1. Purple Graduation Cap (Whiteboard), 2. Cyan Gear (Settings)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1. Purple Graduation Cap Button -> Interactive Whiteboard
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MidnightIndigoCard)
                    .border(1.dp, ElectricPurple.copy(alpha = 0.85f), CircleShape)
                    .clickable(onClick = onTapWhiteboard)
                    .testTag("whiteboard_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.School,
                    contentDescription = stringResource(R.string.cd_open_whiteboard),
                    tint = ElectricPurple,
                    modifier = Modifier.size(23.dp)
                )
            }

            // 2. Maya Hub Button -> Skills, Memory, Creator, Docs, Scheduler, Apps, Health
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MidnightIndigoCard)
                    .border(1.dp, StatusGreen.copy(alpha = 0.75f), CircleShape)
                    .clickable(onClick = onTapHub)
                    .testTag("maya_hub_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Widgets,
                    contentDescription = "Open Maya Hub",
                    tint = StatusGreen,
                    modifier = Modifier.size(22.dp)
                )
            }

            // 3. Cyan Gear/Settings Button -> Minimal Settings Screen
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MidnightIndigoCard)
                    .border(1.dp, NeonCyan.copy(alpha = 0.85f), CircleShape)
                    .clickable(onClick = onTapSettings)
                    .testTag("settings_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = stringResource(R.string.cd_open_settings),
                    tint = NeonCyan,
                    modifier = Modifier.size(23.dp)
                )
            }
        }
    }
}

@Composable
private fun QuickPersonaPillRow(
    activePersona: MayaPersona,
    onSelect: (MayaPersona) -> Unit,
    onLaunchOverlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MidnightIndigoElevated)
            .border(1.dp, ElectricPurpleSoft, RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = "Locked Persona",
            tint = TextMuted,
            modifier = Modifier.size(14.dp)
        )
        MayaPersona.entries.forEach { persona ->
            val selected = persona == activePersona
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) NeonCyan.copy(alpha = 0.18f) else Color.Transparent
                    )
                    .border(
                        width = 1.dp,
                        color = if (selected) NeonCyan else TextMuted.copy(alpha = 0.3f),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelect(persona) }
                    .padding(vertical = 8.dp)
                    .testTag("quick_persona_${persona.name.lowercase()}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = persona.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) NeonCyan else TextSecondary
                )
            }
        }
        IconButton(
            onClick = onLaunchOverlay,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(ElectricPurple.copy(alpha = 0.2f))
                .testTag("quick_overlay_launch_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.PictureInPictureAlt,
                contentDescription = stringResource(R.string.cd_floating_overlay),
                tint = NeonCyan,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun LiveMoodStatusPill(
    displayMood: MayaDisplayMood,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier
) {
    val accentColor by animateColorAsState(
        targetValue = when (displayMood) {
            MayaDisplayMood.WARM -> StatusRose
            MayaDisplayMood.HAPPY -> StatusGreen
            MayaDisplayMood.CARING -> NeonCyan
            MayaDisplayMood.ANNOYED -> StatusAmber
        },
        animationSpec = tween(420),
        label = "liveMoodAccent"
    )
    val secondaryGlow by animateColorAsState(
        targetValue = when (displayMood) {
            MayaDisplayMood.WARM -> ElectricPurple.copy(alpha = 0.72f)
            MayaDisplayMood.HAPPY -> NeonCyan.copy(alpha = 0.78f)
            MayaDisplayMood.CARING -> ElectricPurple.copy(alpha = 0.75f)
            MayaDisplayMood.ANNOYED -> StatusRose.copy(alpha = 0.85f)
        },
        animationSpec = tween(420),
        label = "liveMoodSecondaryGlow"
    )
    val moodIcon = when (displayMood) {
        MayaDisplayMood.WARM -> Icons.Rounded.Favorite
        MayaDisplayMood.HAPPY -> Icons.Rounded.SentimentVerySatisfied
        MayaDisplayMood.CARING -> Icons.Rounded.VolunteerActivism
        MayaDisplayMood.ANNOYED -> Icons.Rounded.SentimentDissatisfied
    }
    val pulseTransition = rememberInfiniteTransition(label = "moodPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = if (isSpeaking) 0.55f else 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isSpeaking) 650 else 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "moodPulseAlpha"
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MidnightIndigoCard.copy(alpha = 0.92f))
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    listOf(accentColor.copy(alpha = 0.85f), secondaryGlow)
                ),
                shape = RoundedCornerShape(18.dp)
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("live_mood_status_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.18f * pulseAlpha))
                    .border(1.dp, accentColor.copy(alpha = 0.65f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = moodIcon,
                    contentDescription = stringResource(R.string.cd_live_mood_status),
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            AnimatedContent(
                targetState = displayMood,
                transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
                label = "moodTextTransition"
            ) { mood ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = mood.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(TextMuted.copy(alpha = 0.7f))
                    )
                    Text(
                        text = mood.subtext,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary.copy(alpha = 0.92f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(accentColor.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = pulseAlpha))
            )
            Text(
                text = "MOOD",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor
            )
        }
    }
}

@Composable
private fun LiveDebugTelemetryPill(
    wsStatus: String,
    micBytesSent: Long,
    audioChunksReceived: Long,
    micCaptureStatus: String = "Idle",
    modifier: Modifier = Modifier
) {
    val wsDotColor by animateColorAsState(
        targetValue = when {
            wsStatus.equals("Connected", ignoreCase = true) -> StatusGreen
            wsStatus.contains("Reconnect", ignoreCase = true) ||
                wsStatus.contains("Connect", ignoreCase = true) ||
                wsStatus.contains("Sleep", ignoreCase = true) ||
                wsStatus.contains("Retry", ignoreCase = true) ||
                wsStatus.contains("Switch", ignoreCase = true) -> StatusAmber
            wsStatus.contains("Fallback", ignoreCase = true) -> NeonCyan
            else -> TextMuted
        },
        label = "wsTelemetryColor"
    )
    val micFormatted = remember(micBytesSent, micCaptureStatus) {
        when {
            micBytesSent >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", micBytesSent / 1_048_576.0)
            micBytesSent >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", micBytesSent / 1024.0)
            micBytesSent == 0L && micCaptureStatus.isNotBlank() && micCaptureStatus !in setOf("Idle", "Stopped", "Capturing") ->
                "0 B ($micCaptureStatus)"
            else -> "$micBytesSent B"
        }
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MidnightIndigoCard.copy(alpha = 0.85f))
            .border(1.dp, wsDotColor.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 5.dp)
            .testTag("live_debug_telemetry_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(wsDotColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "WS: $wsStatus  |  Mic Sent: $micFormatted  |  Audio Rx: $audioChunksReceived",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BottomSubtitleCard(
    subtitle: String,
    recentTranscript: List<MayaTranscriptEntry>,
    isSpeaking: Boolean,
    isListening: Boolean,
    isAutoSleeping: Boolean,
    modifier: Modifier = Modifier
) {
    val stateLabel = when {
        isSpeaking -> "Speaking (Aoede Live)..."
        isAutoSleeping -> "20s Auto-Sleep"
        isListening -> "Listening..."
        else -> "Mic Muted"
    }
    val stateColor by animateColorAsState(
        targetValue = when {
            isSpeaking -> NeonCyan
            isAutoSleeping -> StatusAmber
            isListening -> StatusGreen
            else -> TextMuted
        },
        label = "voiceStateColor"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isSpeaking -> NeonCyan
            isListening && !isAutoSleeping -> StatusGreen.copy(alpha = 0.65f)
            isAutoSleeping -> StatusAmber.copy(alpha = 0.55f)
            else -> NeonCyanSoft
        },
        label = "subtitleBorder"
    )
    val scrollState = rememberScrollState()

    // Auto-scroll smoothly whenever a new voice/text turn or streaming Maya chunk arrives
    LaunchedEffect(recentTranscript.size, recentTranscript.lastOrNull()?.text, subtitle) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MidnightIndigoCard)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .animateContentSize(animationSpec = tween(220))
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("bottom_subtitle_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp, max = 128.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (recentTranscript.isEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                recentTranscript.takeLast(4).forEach { entry ->
                    if (entry.isUser) {
                        Text(
                            text = "Ansh: ${entry.text}",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan.copy(alpha = 0.9f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            text = entry.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextPrimary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                // Show pending indicator if user just spoke/typed and Maya hasn't appended her reply yet
                if (recentTranscript.lastOrNull()?.isUser == true && subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.testTag("single_line_voice_state")
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(stateColor)
            )
            Text(
                text = stateLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = stateColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SilentTextInputRow(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MidnightIndigoElevated)
            .border(1.dp, NeonCyanSoft, RoundedCornerShape(20.dp))
            .padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = {
                Text(
                    text = stringResource(R.string.input_placeholder),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextMuted
                )
            },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                cursorColor = NeonCyan
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            modifier = Modifier
                .weight(1f)
                .testTag("silent_text_input")
        )
        IconButton(
            onClick = onSend,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(NeonCyan.copy(alpha = 0.18f))
                .testTag("send_text_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = stringResource(R.string.cd_send_message),
                tint = NeonCyan
            )
        }
    }
}

@Composable
private fun MayaBottomControlBar(
    snapshot: MayaLiveSnapshot,
    isKeyboardOpen: Boolean,
    onToggleKeyboard: () -> Unit,
    onToggleMic: () -> Unit,
    modifier: Modifier = Modifier
) {
    val micBgColor by animateColorAsState(
        targetValue = when {
            snapshot.isMayaSpeaking -> StatusRose
            snapshot.isListening && !snapshot.isAutoSleeping -> NeonCyan
            snapshot.isAutoSleeping -> StatusAmber
            else -> NeonCyan.copy(alpha = 0.25f)
        },
        label = "micBg"
    )
    val micIconTint = if (snapshot.isListening || snapshot.isMayaSpeaking || snapshot.isAutoSleeping) {
        MidnightIndigoDeep
    } else {
        NeonCyan
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(32.dp))
            .background(MidnightIndigoCard)
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(listOf(ElectricPurpleSoft, NeonCyan)),
                shape = RoundedCornerShape(32.dp)
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("bottom_control_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left: Keyboard Toggle Icon Button
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(
                    if (isKeyboardOpen) ElectricPurple.copy(alpha = 0.28f)
                    else MidnightIndigoElevated
                )
                .border(
                    1.dp,
                    if (isKeyboardOpen) ElectricPurple else ElectricPurpleSoft,
                    CircleShape
                )
                .clickable(onClick = onToggleKeyboard)
                .testTag("keyboard_toggle_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isKeyboardOpen) Icons.Rounded.KeyboardHide else Icons.Rounded.Keyboard,
                contentDescription = stringResource(R.string.cd_toggle_keyboard),
                tint = if (isKeyboardOpen) NeonCyan else TextPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        // Center: Animated Real-Time Cyan Audio Waveform Visualizer Bars
        RealTimeCyanWaveform(
            bars = snapshot.waveformBars,
            isActive = snapshot.isListening || snapshot.isMayaSpeaking,
            isSpeaking = snapshot.isMayaSpeaking,
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .testTag("cyan_audio_waveform")
        )

        Spacer(modifier = Modifier.width(12.dp))

        // Right: Circular Cyan Microphone Toggle Button
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(micBgColor)
                .border(1.dp, NeonCyan, CircleShape)
                .clickable(onClick = onToggleMic)
                .testTag("mic_toggle_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when {
                    snapshot.isMayaSpeaking -> Icons.Rounded.Stop
                    snapshot.isListening && !snapshot.isAutoSleeping -> Icons.Rounded.Mic
                    else -> Icons.Rounded.MicOff
                },
                contentDescription = stringResource(R.string.cd_toggle_microphone),
                tint = micIconTint,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun RealTimeCyanWaveform(
    bars: List<Float>,
    isActive: Boolean,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier
) {
    val idleTransition = rememberInfiniteTransition(label = "waveIdle")
    val idlePhase by idleTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "idlePhase"
    )

    Canvas(modifier = modifier) {
        val count = bars.size.coerceAtLeast(1)
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.dp.toPx())
        val midY = size.height / 2f

        for (i in 0 until count) {
            val rawAmp = bars[i].coerceIn(0.08f, 1.0f)
            val displayAmp = if (isActive) {
                rawAmp
            } else {
                // Gentle futuristic idle breathing wave
                0.14f + 0.08f * kotlin.math.abs(kotlin.math.sin(idlePhase + i * 0.45f))
            }
            val barH = (size.height * displayAmp).coerceIn(4.dp.toPx(), size.height)
            val left = i * (barWidth + gap)
            val color = when {
                isSpeaking -> if (i % 3 == 0) ElectricPurple else NeonCyan
                isActive -> NeonCyan
                else -> NeonCyan.copy(alpha = 0.45f)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(left, midY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
