package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.MayaSettingsData
import com.example.engines.MayaAccessibilityService
import com.example.engines.MayaNotificationListener
import com.example.model.MayaLiveSnapshot
import com.example.model.MayaPersona
import com.example.ui.MayaUiControlState
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import java.util.Locale

/**
 * Clean, minimal, professional Settings screen.
 * Contains encrypted API Key Slots (collapsed & masked by default) and the secure
 * GitHub PAT + default automation repo configuration with live connection test.
 */
@Composable
fun SettingsModalScreen(
    settings: MayaSettingsData,
    snapshot: MayaLiveSnapshot,
    uiState: MayaUiControlState,
    isDeviceAdminActive: Boolean,
    onSetDarkTheme: (Boolean) -> Unit,
    onSelectLockedPersona: (MayaPersona) -> Unit,
    onSetAutoOverlay: (Boolean) -> Unit,
    onLaunchFloatingOverlay: () -> Unit,
    onSetPermanentRainbowEdgeGlow: (Boolean) -> Unit,
    onSetOfflineWakeWord: (Boolean) -> Unit,
    onSetBusyMode: (Boolean) -> Unit,
    onSetStrictVoiceLock: (Boolean) -> Unit,
    onSetAwayGuardMode: (Boolean) -> Unit,
    onSetVoiceGuardSensitivity: (Float) -> Unit,
    onVerifyVoiceLockPinFallback: (String) -> Unit,
    onSaveAutoUnlockPin: (String) -> Unit,
    onClearAutoUnlockPin: () -> Unit,
    onSaveEmergencyContact: (String) -> Unit,
    onSaveApiKeySlots: (
        geminiSlots: List<String>,
        groqSlots: List<String>,
        openRouterSlots: List<String>,
        huggingFaceKey: String,
        optionalInternalToken: String?
    ) -> Unit = { _, _, _, _, _ -> },
    githubTestStatus: String? = null,
    isTestingGitHub: Boolean = false,
    githubRepos: List<com.example.github.GitHubRepoSummary> = emptyList(),
    isFetchingGitHubRepos: Boolean = false,
    onSaveGitHubConfig: (pat: String, repoSlug: String, workflowFile: String) -> Unit = { _, _, _ -> },
    onTestGitHubConnection: (patDraft: String) -> Unit = {},
    onFetchGitHubRepos: (patDraft: String) -> Unit = {},
    onSelectGitHubRepo: (fullName: String) -> Unit = {},
    youtubeApiKey: String = "",
    youtubeClientId: String = "",
    youtubeAccessToken: String = "",
    youtubeStatus: String? = null,
    isTestingYouTube: Boolean = false,
    onConnectYouTubeGoogle: () -> Unit = {},
    onSaveYouTubeApi: (apiKey: String, clientId: String, accessToken: String) -> Unit = { _, _, _ -> },
    onTestYouTubeConnection: (apiKey: String, accessToken: String) -> Unit = { _, _ -> },
    onSaveGoogleCloudKey: (apiKey: String, channelId: String) -> Unit = { _, _ -> },
    onFetchGoogleCloudStats: (apiKey: String, channelId: String) -> Unit = { _, _ -> },
    onSaveRemoteWorkerWebhook: (url: String) -> Unit = {},
    onPingRemoteWorker: (url: String) -> Unit = {},
    onDispatchRemoteWorkerTask: (task: com.example.cloud.RemoteWorkerTask, topic: String) -> Unit = { _, _ -> },
    readyToUploadItems: List<com.example.youtube.ReadyToUploadItem> = emptyList(),
    onGenerateDailyVideo: (format: String, engine: String, language: String, customTopic: String) -> Unit = { _, _, _, _ -> },
    onToggleDailySchedule: (enabled: Boolean, format: String, engine: String, language: String) -> Unit = { _, _, _, _ -> },
    onSelectReadyTitle: (itemId: String, title: String) -> Unit = { _, _ -> },
    onDeleteReadyItem: (itemId: String) -> Unit = {},
    onGrantAllPermissions: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onOpenLaunchSetup: () -> Unit,
    onOpenHub: () -> Unit,
    onTotalShutdownGamingMode: () -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val colors = MaterialTheme.colorScheme
    var emergencyContactDraft by remember(settings.emergencyContact) { mutableStateOf(settings.emergencyContact) }
    var autoUnlockPinDraft by remember { mutableStateOf("") }
    var pinFallbackDraft by remember { mutableStateOf("") }

    val accessibilityEnabled = MayaAccessibilityService.instance != null
    val notifListenerEnabled = MayaNotificationListener.instance != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onBackground
                )
                Text(
                    text = "Voice • Privacy • Persona • System",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceVariant)
                    .testTag("settings_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_close_modal),
                    tint = colors.onSurface
                )
            }
        }

        if (!uiState.settingsFeedback.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StatusGreen.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .border(1.dp, StatusGreen.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            ) {
                Text(
                    text = uiState.settingsFeedback,
                    style = MaterialTheme.typography.labelMedium,
                    color = StatusGreen,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Quick Hub & Appearance
            SettingsCard(title = "Appearance & Workspace", icon = if (settings.darkThemeEnabled) Icons.Rounded.DarkMode else Icons.Rounded.LightMode) {
                SettingsToggleRow(
                    title = "Dark Theme",
                    subtitle = if (settings.darkThemeEnabled) "Midnight Indigo dark mode" else "Clean Cloud light mode",
                    checked = settings.darkThemeEnabled,
                    onCheckedChange = onSetDarkTheme,
                    testTag = "dark_theme_switch"
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        onClose()
                        onOpenHub()
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("open_maya_hub_button")
                ) {
                    Icon(Icons.Rounded.Widgets, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Maya Hub (Skills, Memory, Creator, Health)")
                }
            }

            // 2. Persona Lock
            SettingsCard(title = "Persona Lock", icon = Icons.Rounded.Lock) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MayaPersona.entries.forEach { persona ->
                        val selected = settings.activePersona == persona
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) colors.primary.copy(alpha = 0.16f) else colors.surfaceVariant)
                                .border(
                                    width = 1.dp,
                                    color = if (selected) colors.primary else colors.outline.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { onSelectLockedPersona(persona) }
                                .testTag("persona_option_${persona.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = persona.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.primary else colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 3. Voice, Overlay & Notifications
            SettingsCard(title = "Voice & Assistant", icon = Icons.Rounded.Mic) {
                SettingsToggleRow(
                    title = "Offline \"Maya\" Wake Word",
                    subtitle = if (snapshot.isListeningForWakeWord) "Listening locally (0 cloud quota)" else "Standby wake trigger when permitted",
                    checked = settings.offlineWakeWordEnabled,
                    onCheckedChange = onSetOfflineWakeWord,
                    testTag = "offline_wake_word_switch"
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsToggleRow(
                    title = "Permanent Rainbow Aura",
                    subtitle = "Non-touchable animated edge border across apps",
                    checked = settings.permanentRainbowEdgeGlow,
                    onCheckedChange = onSetPermanentRainbowEdgeGlow,
                    testTag = "permanent_rainbow_edge_switch"
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsToggleRow(
                    title = "Auto Floating Overlay",
                    subtitle = "Show floating 3D companion when minimized",
                    checked = settings.autoOverlayOnBackground,
                    onCheckedChange = onSetAutoOverlay,
                    testTag = "auto_overlay_switch"
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsToggleRow(
                    title = "Busy Mode Auto-Reply",
                    subtitle = "Silently handles non-urgent messages; urgent bypasses",
                    checked = settings.busyModeEnabled || snapshot.isAwayModeActive,
                    onCheckedChange = onSetBusyMode,
                    testTag = "omnichannel_busy_mode_switch"
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onLaunchFloatingOverlay,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("launch_overlay_button")
                ) {
                    Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Launch Floating Overlay")
                }
            }

            // 4. Privacy, Voice Guard & Security
            SettingsCard(title = "Privacy & Security", icon = Icons.Rounded.Shield) {
                SettingsToggleRow(
                    title = "Voice Guard",
                    subtitle = "Require enrolled speaker match for sensitive actions",
                    checked = settings.strictVoiceLockEnabled,
                    onCheckedChange = onSetStrictVoiceLock,
                    testTag = "voice_guard_on_switch"
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsToggleRow(
                    title = "Away / Guard Mode",
                    subtitle = "Locks device on repeated unrecognized voice attempts",
                    checked = settings.awayGuardModeEnabled,
                    onCheckedChange = onSetAwayGuardMode,
                    testTag = "away_guard_mode_switch"
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Sensitivity", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    Text(
                        text = String.format(Locale.US, "%.0f%%", settings.voiceGuardSensitivity * 100f),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary
                    )
                }
                Slider(
                    value = settings.voiceGuardSensitivity,
                    onValueChange = onSetVoiceGuardSensitivity,
                    valueRange = 0.15f..0.95f,
                    modifier = Modifier.fillMaxWidth().testTag("voice_guard_sensitivity_slider")
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = emergencyContactDraft,
                    onValueChange = { emergencyContactDraft = it },
                    label = { Text("Emergency Contact Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("emergency_contact_input")
                )
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = { onSaveEmergencyContact(emergencyContactDraft) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_emergency_contact_button")
                ) {
                    Text("Save Emergency Contact")
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (settings.hasAutoUnlockPin) "Optional Lock-Screen PIN: Saved" else "Optional Lock-Screen PIN: Not Set",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (settings.hasAutoUnlockPin) StatusGreen else colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = autoUnlockPinDraft,
                        onValueChange = { autoUnlockPinDraft = it.filter(Char::isDigit).take(8) },
                        label = { Text("Set PIN (4–8 digits)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.weight(1f).testTag("auto_unlock_pin_input")
                    )
                    Button(
                        onClick = {
                            onSaveAutoUnlockPin(autoUnlockPinDraft)
                            autoUnlockPinDraft = ""
                        },
                        enabled = autoUnlockPinDraft.length >= 4,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp).testTag("save_auto_unlock_pin_button")
                    ) {
                        Text("Save")
                    }
                }
                if (settings.hasAutoUnlockPin) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = pinFallbackDraft,
                            onValueChange = { pinFallbackDraft = it.filter(Char::isDigit).take(8) },
                            label = { Text("Verify fallback PIN") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.weight(1f).testTag("voice_lock_pin_fallback_input")
                        )
                        OutlinedButton(
                            onClick = { onVerifyVoiceLockPinFallback(pinFallbackDraft) },
                            enabled = pinFallbackDraft.length >= 4,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(48.dp).testTag("verify_fallback_pin_button")
                        ) {
                            Text("Verify")
                        }
                    }
                    OutlinedButton(
                        onClick = onClearAutoUnlockPin,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(48.dp).testTag("clear_auto_unlock_pin_button")
                    ) {
                        Text("Clear Saved PIN", color = StatusError)
                    }
                }
                if (!uiState.voiceLockPinFeedback.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = uiState.voiceLockPinFeedback,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (uiState.voiceLockPinFeedback.contains("verified", true)) StatusGreen else StatusAmber
                    )
                }
            }

            // 5. System Permissions
            SettingsCard(title = "Android Permissions", icon = Icons.Rounded.Security) {
                PermissionStatusButton(
                    icon = Icons.Rounded.AccessibilityNew,
                    label = if (accessibilityEnabled) "Accessibility Service Active" else "Enable Accessibility Service",
                    active = accessibilityEnabled,
                    onClick = onOpenAccessibilitySettings,
                    testTag = "settings_accessibility_button"
                )
                Spacer(modifier = Modifier.height(6.dp))
                PermissionStatusButton(
                    icon = Icons.Rounded.NotificationsActive,
                    label = if (notifListenerEnabled) "Notification Listener Active" else "Enable Notification Access",
                    active = notifListenerEnabled,
                    onClick = onOpenNotificationListenerSettings,
                    testTag = "settings_notif_listener_button"
                )
                Spacer(modifier = Modifier.height(6.dp))
                PermissionStatusButton(
                    icon = Icons.Rounded.AdminPanelSettings,
                    label = if (isDeviceAdminActive) "Device Admin Lock Active" else "Enable Device Admin Lock",
                    active = isDeviceAdminActive,
                    onClick = onRequestDeviceAdmin,
                    testTag = "enable_device_admin_button"
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onGrantAllPermissions,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("settings_grant_all_permissions_button")
                ) {
                    Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Grant All Permissions (A to Z)", fontWeight = FontWeight.SemiBold)
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onOpenLaunchSetup,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_launch_setup_from_settings")
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Permissions Setup Checklist")
                }
            }

            // 5b. SINGLE Google Cloud Console API Key Slot (AIza..., separate from Gemini/AI Studio)
            GoogleCloudSingleKeyCard(
                savedApiKey = uiState.googleCloudApiKey,
                savedChannelId = uiState.youtubeChannelId,
                statusText = uiState.googleCloudStatus,
                isBusy = uiState.isFetchingGoogleStats,
                topTopics = uiState.youtubeTopTopics,
                videoStats = uiState.youtubeVideoStats,
                onSave = onSaveGoogleCloudKey,
                onFetchChannelStats = onFetchGoogleCloudStats
            )

            // 5c. Hidden/Collapsible Colab T4 / GitHub Actions Worker Bridge
            RemoteWorkerBridgeCard(
                savedWebhookUrl = uiState.remoteWorkerWebhookUrl,
                statusText = uiState.remoteWorkerStatus,
                isBusy = uiState.isPingingWorker,
                onSaveUrl = onSaveRemoteWorkerWebhook,
                onPingWorker = onPingRemoteWorker,
                onDispatchTask = onDispatchRemoteWorkerTask
            )

            // 5d. Automated Daily YouTube Content Pipeline & Ready to Upload Library (NO Auto-Upload)
            DailyYouTubePipelineCard(
                insights = uiState.channelGrowthInsights,
                isRunning = uiState.isDailyPipelineRunning,
                progressPercent = uiState.dailyPipelineProgress,
                stageMessage = uiState.dailyPipelineStage,
                dailyScheduleEnabled = uiState.dailyPipelineScheduleEnabled,
                readyItems = readyToUploadItems,
                onGenerateToday = onGenerateDailyVideo,
                onToggleDailySchedule = onToggleDailySchedule,
                onSelectTitle = onSelectReadyTitle,
                onDeleteItem = onDeleteReadyItem
            )

            // 6. Gaming Mode / Total Shutdown (Settings Only)
            SettingsCard(
                title = "Total Shutdown / Gaming Mode",
                icon = Icons.Rounded.SportsEsports,
                accentColor = StatusError
            ) {
                Text(
                    text = "Stops voice listeners, wake locks, floating overlay, and 3D avatar to free RAM/GPU while gaming. Re-opening Maya restarts everything.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onTotalShutdownGamingMode,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("total_shutdown_gaming_button")
                ) {
                    Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Shut Down Maya for Gaming", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accentColor.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(text = title, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun PermissionStatusButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val tint = if (active) StatusGreen else MaterialTheme.colorScheme.primary
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag(testTag)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = label, color = if (active) StatusGreen else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ApiKeySlotsSettingsCard(
    settings: MayaSettingsData,
    onSaveApiKeySlots: (
        geminiSlots: List<String>,
        groqSlots: List<String>,
        openRouterSlots: List<String>,
        huggingFaceKey: String,
        optionalInternalToken: String?
    ) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    var showOptionalInternalToken by remember { mutableStateOf(false) }

    var geminiDrafts by remember(settings.geminiKeySlots) {
        mutableStateOf(List(MayaSettingsData.GEMINI_SLOT_COUNT) { idx -> settings.geminiKeySlots.getOrNull(idx).orEmpty() })
    }
    var groqDrafts by remember(settings.groqKeySlots) {
        mutableStateOf(List(MayaSettingsData.GROQ_SLOT_COUNT) { idx -> settings.groqKeySlots.getOrNull(idx).orEmpty() })
    }
    var openRouterDrafts by remember(settings.openRouterKeySlots) {
        mutableStateOf(List(MayaSettingsData.OPENROUTER_SLOT_COUNT) { idx -> settings.openRouterKeySlots.getOrNull(idx).orEmpty() })
    }
    var hfDraft by remember(settings.huggingFaceKey) { mutableStateOf(settings.huggingFaceKey) }
    var internalTokenDraft by remember(settings.githubPat) { mutableStateOf(settings.githubPat) }

    val gemConfigured = settings.geminiKeySlots.count { it.isNotBlank() }
    val groqConfigured = settings.groqKeySlots.count { it.isNotBlank() }
    val orConfigured = settings.openRouterKeySlots.count { it.isNotBlank() }
    val hfConfigured = if (settings.huggingFaceKey.isNotBlank()) 1 else 0

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.primary.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
            .testTag("api_key_slots_card")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp)
                    .testTag("api_key_slots_expand_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Key, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "API Key Slots (Config Only)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface
                        )
                        Text(
                            text = "Gemini $gemConfigured/5 • Groq $groqConfigured/2 • OpenRouter $orConfigured/2 • HF $hfConfigured/1",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse API key slots" else "Expand API key slots",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Stored encrypted on-device. Routing order: Gemini → Groq → OpenRouter → Hugging Face with automatic retry on 429/timeout. Full keys never appear in logs or diagnostics.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )

                    Text(
                        text = "Google Gemini (5 Slots • Primary Live + Chat)",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    geminiDrafts.forEachIndexed { idx, value ->
                        MaskedKeySlotField(
                            label = if (idx == 0) "Gemini Key 1 (Primary)" else "Gemini Key ${idx + 1}",
                            value = value,
                            onValueChange = { next ->
                                geminiDrafts = geminiDrafts.toMutableList().also { it[idx] = next }
                            },
                            testTag = "gemini_key_slot_${idx + 1}"
                        )
                    }

                    Text(
                        text = "Groq Fallback (2 Slots)",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    groqDrafts.forEachIndexed { idx, value ->
                        MaskedKeySlotField(
                            label = "Groq Key ${idx + 1}",
                            value = value,
                            onValueChange = { next ->
                                groqDrafts = groqDrafts.toMutableList().also { it[idx] = next }
                            },
                            testTag = "groq_key_slot_${idx + 1}"
                        )
                    }

                    Text(
                        text = "OpenRouter Fallback (2 Slots)",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    openRouterDrafts.forEachIndexed { idx, value ->
                        MaskedKeySlotField(
                            label = "OpenRouter Key ${idx + 1}",
                            value = value,
                            onValueChange = { next ->
                                openRouterDrafts = openRouterDrafts.toMutableList().also { it[idx] = next }
                            },
                            testTag = "openrouter_key_slot_${idx + 1}"
                        )
                    }

                    Text(
                        text = "Hugging Face Fallback (1 Slot)",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    MaskedKeySlotField(
                        label = "Hugging Face Key",
                        value = hfDraft,
                        onValueChange = { hfDraft = it },
                        testTag = "hf_key_slot_1"
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = {
                            onSaveApiKeySlots(
                                geminiDrafts,
                                groqDrafts,
                                openRouterDrafts,
                                hfDraft,
                                null
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("save_api_key_slots_button")
                    ) {
                        Text("Save API Key Slots", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun GitHubAutomationSettingsCard(
    settings: MayaSettingsData,
    testStatus: String?,
    isTesting: Boolean,
    repos: List<com.example.github.GitHubRepoSummary>,
    isFetchingRepos: Boolean,
    onSaveGitHubConfig: (pat: String, repoSlug: String, workflowFile: String) -> Unit,
    onTestConnection: (patDraft: String) -> Unit,
    onFetchRepos: (patDraft: String) -> Unit,
    onSelectRepo: (fullName: String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val initialRepoSlug = remember(settings.githubRepoOwner, settings.githubRepoName) {
        if (settings.githubRepoOwner.isNotBlank() && settings.githubRepoName.isNotBlank()) {
            "${settings.githubRepoOwner}/${settings.githubRepoName}"
        } else {
            ""
        }
    }
    var patDraft by remember(settings.githubPat) { mutableStateOf(settings.githubPat) }
    var repoSlugDraft by remember(initialRepoSlug) { mutableStateOf(initialRepoSlug) }
    var workflowDraft by remember(settings.githubWorkflowFile) { mutableStateOf(settings.githubWorkflowFile) }

    SettingsCard(title = "GitHub API Token & Cloud Repo", icon = Icons.Rounded.Key) {
        Text(
            text = "PAT encrypted locally via EncryptedSharedPreferences. Repo name zaroori nahi hai — PAT se Maya khud tumhare repos auto-detect kar legi!",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        MaskedKeySlotField(
            label = "GitHub Personal Access Token (PAT)",
            value = patDraft,
            onValueChange = { patDraft = it },
            testTag = "github_pat_input"
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = repoSlugDraft,
            onValueChange = { repoSlugDraft = it },
            label = { Text("Default Repo (Optional — Auto-detect with PAT)") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("github_repo_slug_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = workflowDraft,
            onValueChange = { workflowDraft = it },
            label = { Text("Default Workflow File (e.g., youtube-automation.yml)") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("github_workflow_file_input")
        )
        if (!testStatus.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = testStatus,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (testStatus.contains("connected", ignoreCase = true) || testStatus.contains("✓")) {
                    StatusGreen
                } else {
                    StatusAmber
                }
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onSaveGitHubConfig(patDraft, repoSlugDraft, workflowDraft) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("save_github_config_button")
            ) {
                Text("Save", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { onTestConnection(patDraft) },
                enabled = !isTesting,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1.3f)
                    .height(48.dp)
                    .testTag("test_github_connection_button")
            ) {
                Text(if (isTesting) "Testing…" else "Test Connection")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = { onFetchRepos(patDraft) },
            enabled = !isFetchingRepos,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("auto_detect_github_repos_button")
        ) {
            Text(if (isFetchingRepos) "Finding your repos…" else "Auto-Detect & Pick Repo from GitHub")
        }
        if (repos.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Tap any repo to set as default:",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                repos.take(8).forEach { repo ->
                    val selected = repo.fullName.equals(repoSlugDraft, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) colors.primary.copy(alpha = 0.14f) else colors.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                color = if (selected) colors.primary else colors.outline.copy(alpha = 0.3f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                repoSlugDraft = repo.fullName
                                onSelectRepo(repo.fullName)
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = repo.fullName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.primary else colors.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (repo.isPrivate) "Private" else "Public",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeApiSettingsCard(
    initialApiKey: String,
    initialClientId: String,
    initialAccessToken: String,
    statusText: String?,
    isTesting: Boolean,
    onConnectWithGoogle: () -> Unit,
    onSave: (apiKey: String, clientId: String, accessToken: String) -> Unit,
    onTestAndLearn: (apiKey: String, accessToken: String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var apiKeyDraft by remember(initialApiKey) { mutableStateOf(initialApiKey) }
    var clientIdDraft by remember(initialClientId) { mutableStateOf(initialClientId) }
    var accessTokenDraft by remember(initialAccessToken) { mutableStateOf(initialAccessToken) }
    var showManualFields by remember { mutableStateOf(false) }

    SettingsCard(title = "YouTube OAuth & Channel Upload", icon = Icons.Rounded.AutoAwesome) {
        Text(
            text = "Ab manually token paste karne ki zaroorat nahi! Niche button dabao, Google account choose karo — Maya khud YouTube OAuth token lekar encrypted save kar legi aur channel stats learn karegi.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = onConnectWithGoogle,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("connect_youtube_google_button")
        ) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Connect YouTube with Google (Auto Token)", fontWeight = FontWeight.SemiBold)
        }
        if (initialAccessToken.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "OAuth token saved securely on device ✓",
                style = MaterialTheme.typography.labelSmall,
                color = StatusGreen,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (!statusText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (statusText.contains("connected", ignoreCase = true) || statusText.contains("✓")) {
                    StatusGreen
                } else {
                    StatusAmber
                }
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { showManualFields = !showManualFields }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Manual Keys / Token (Optional)",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                fontWeight = FontWeight.Medium
            )
            Icon(
                imageVector = if (showManualFields) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (showManualFields) "Hide manual YouTube keys" else "Show manual YouTube keys",
                tint = colors.onSurfaceVariant
            )
        }
        AnimatedVisibility(visible = showManualFields) {
            Column {
                Spacer(modifier = Modifier.height(6.dp))
                MaskedKeySlotField(
                    label = "YouTube Data API v3 Key",
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it },
                    testTag = "youtube_data_api_key_input"
                )
                Spacer(modifier = Modifier.height(8.dp))
                MaskedKeySlotField(
                    label = "YouTube OAuth Client ID",
                    value = clientIdDraft,
                    onValueChange = { clientIdDraft = it },
                    testTag = "youtube_oauth_client_id_input"
                )
                Spacer(modifier = Modifier.height(8.dp))
                MaskedKeySlotField(
                    label = "YouTube OAuth Access Token",
                    value = accessTokenDraft,
                    onValueChange = { accessTokenDraft = it },
                    testTag = "youtube_oauth_access_token_input"
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onSave(apiKeyDraft, clientIdDraft, accessTokenDraft) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_youtube_api_button")
                    ) {
                        Text("Save", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { onTestAndLearn(apiKeyDraft, accessTokenDraft) },
                        enabled = !isTesting,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .height(48.dp)
                            .testTag("test_youtube_api_button")
                    ) {
                        Text(if (isTesting) "Checking…" else "Test & Learn Stats")
                    }
                }
            }
        }
    }
}

@Composable
private fun MaskedKeySlotField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    testTag: String
) {
    var revealed by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(
                onClick = { revealed = !revealed },
                modifier = Modifier.testTag("${testTag}_visibility_toggle")
            ) {
                Icon(
                    imageVector = if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (revealed) "Hide $label" else "Show $label",
                    modifier = Modifier.size(20.dp)
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    )
}

/**
 * SINGLE Google Cloud Console API Key card (`AIza...`, strictly separate from Gemini/AI Studio keys).
 * Powers YouTube Data API v3 analytics (titles, tags, view counts, likes, and top-performing topics).
 */
@Composable
private fun GoogleCloudSingleKeyCard(
    savedApiKey: String,
    savedChannelId: String,
    statusText: String?,
    isBusy: Boolean,
    topTopics: List<String>,
    videoStats: List<com.example.youtube.VideoPerformanceItem>,
    onSave: (apiKey: String, channelId: String) -> Unit,
    onFetchChannelStats: (apiKey: String, channelId: String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var apiKeyDraft by remember(savedApiKey) { mutableStateOf(savedApiKey) }
    var channelIdDraft by remember(savedChannelId) { mutableStateOf(savedChannelId) }
    val hasKey = savedApiKey.isNotBlank()

    SettingsCard(
        title = "Google Cloud Console API Key",
        icon = Icons.Rounded.Key,
        accentColor = if (hasKey) StatusGreen else colors.primary
    ) {
        Text(
            text = "Single encrypted key slot (starts with \"AIza...\", separate from Gemini/AI Studio keys). Used for YouTube Data API v3 analytics & enabled Google APIs.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(10.dp))

        MaskedKeySlotField(
            label = "Google Cloud API Key (AIza...)",
            value = apiKeyDraft,
            onValueChange = { apiKeyDraft = it },
            testTag = "google_cloud_single_api_key_input"
        )
        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = channelIdDraft,
            onValueChange = { channelIdDraft = it },
            label = { Text("YouTube Channel Handle / ID (@handle or UC...)") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("youtube_channel_id_input")
        )

        if (!statusText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (statusText.contains("✓") || statusText.contains("stats", ignoreCase = true)) {
                    StatusGreen
                } else {
                    colors.onSurfaceVariant
                },
                modifier = Modifier.testTag("google_cloud_status_text")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onSave(apiKeyDraft, channelIdDraft) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("save_google_cloud_key_button")
            ) {
                Text("Save Key")
            }
            Button(
                onClick = { onFetchChannelStats(apiKeyDraft, channelIdDraft) },
                enabled = !isBusy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1.25f)
                    .height(48.dp)
                    .testTag("fetch_youtube_stats_button")
            ) {
                Text(if (isBusy) "Fetching…" else "Fetch Channel Stats")
            }
        }

        if (topTopics.isNotEmpty() || videoStats.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceVariant)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (topTopics.isNotEmpty()) {
                    Text(
                        text = "Top Topics: ${topTopics.take(5).joinToString(" • ")}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary
                    )
                }
                videoStats.take(4).forEach { v ->
                    Text(
                        text = "• ${v.title} — ${v.viewCount} views · ${v.likeCount} likes",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface
                    )
                }
            }
        }
    }
}

/**
 * Hidden / collapsible remote worker bridge config for Google Colab (Tesla T4 GPU)
 * and GitHub Actions webhooks. Heavy video tasks dispatch strictly here — never on-device.
 */
@Composable
private fun RemoteWorkerBridgeCard(
    savedWebhookUrl: String,
    statusText: String?,
    isBusy: Boolean,
    onSaveUrl: (url: String) -> Unit,
    onPingWorker: (url: String) -> Unit,
    onDispatchTask: (task: com.example.cloud.RemoteWorkerTask, topic: String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    var urlDraft by remember(savedWebhookUrl) { mutableStateOf(savedWebhookUrl) }
    var topicDraft by remember { mutableStateOf("") }
    val hasUrl = savedWebhookUrl.isNotBlank()

    SettingsCard(
        title = "Colab / GitHub Worker Bridge",
        icon = Icons.Rounded.Cloud,
        accentColor = if (hasUrl) StatusGreen else colors.secondary
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceVariant)
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp)
                .testTag("toggle_remote_worker_section"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (hasUrl) "Remote Worker Connected (HTTPS)" else "Configure Worker Webhook (Hidden)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface
                )
                Text(
                    text = "Offloads MoneyPrinterTurbo, ShortGPT, clips-studio & Coqui TTS to Tesla T4 GPU",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse worker bridge" else "Expand worker bridge",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    label = { Text("Colab / GitHub Worker Webhook URL (HTTPS)") },
                    placeholder = { Text("https://xxxx.ngrok-free.app") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("remote_worker_webhook_input")
                )

                if (!statusText.isNullOrBlank()) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusText.contains("✓") || statusText.contains("OK", ignoreCase = true)) {
                            StatusGreen
                        } else {
                            colors.onSurfaceVariant
                        },
                        modifier = Modifier.testTag("remote_worker_status_text")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSaveUrl(urlDraft) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_remote_worker_url_button")
                    ) {
                        Text("Save URL")
                    }
                    Button(
                        onClick = { onPingWorker(urlDraft) },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("ping_remote_worker_button")
                    ) {
                        Text(if (isBusy) "Pinging…" else "Ping Worker")
                    }
                }

                OutlinedTextField(
                    value = topicDraft,
                    onValueChange = { topicDraft = it },
                    label = { Text("Video Topic for Remote Dispatch") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("remote_worker_topic_input")
                )

                val remoteTasks = listOf(
                    com.example.cloud.RemoteWorkerTask.MONEY_PRINTER_TURBO,
                    com.example.cloud.RemoteWorkerTask.SHORT_GPT,
                    com.example.cloud.RemoteWorkerTask.CLIPS_STUDIO,
                    com.example.cloud.RemoteWorkerTask.COQUI_TTS
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    remoteTasks.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { task ->
                                OutlinedButton(
                                    onClick = {
                                        onDispatchTask(
                                            task,
                                            topicDraft.trim().ifBlank { "Trending creator topic" }
                                        )
                                    },
                                    enabled = !isBusy && hasUrl,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("dispatch_${task.id}_button")
                                ) {
                                    Text(
                                        text = task.label.substringBefore(" ("),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
