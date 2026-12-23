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
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Widgets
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
 * Intentionally omits all manual API key input forms, provider slot lists, GitHub, Code Editor, and Termux UI.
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
