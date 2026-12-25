package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audio.VoiceLockManager
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen

/**
 * Snapshot of runtime and special Android permissions displayed during onboarding.
 */
data class PermissionStatusSnapshot(
    val hasCoreRuntime: Boolean = false,
    val hasMicrophone: Boolean = false,
    val hasNotifications: Boolean = false,
    val hasOverlay: Boolean = false,
    val hasWriteSettings: Boolean = false,
    val hasExactAlarms: Boolean = true,
    val hasBatteryUnrestricted: Boolean = true,
    val hasAccessibility: Boolean = false,
    val hasNotificationListener: Boolean = false,
    val hasDeviceAdmin: Boolean = false,
    val hasCallScreeningRole: Boolean = false
)

/**
 * Clean Permissions & Optional Voice Setup Onboarding Gate.
 * Intentionally contains NO manual API key forms.
 */
@Composable
fun MayaOnboardingGateScreen(
    permissionStatus: PermissionStatusSnapshot,
    enrolledSamplesCount: Int,
    isAutoListeningVoice: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestWriteSettings: () -> Unit,
    onRequestExactAlarms: () -> Unit = {},
    onRequestBatteryUnrestricted: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit = {},
    onGrantAllPermissions: () -> Unit = onRequestPermissions,
    onOpenAccessibility: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onStartAutoVadListening: () -> Unit,
    onTestVoiceMatch: () -> Unit,
    onClearVoiceSamples: () -> Unit,
    onCompleteOnboarding: () -> Unit,
    runtimeSnapshot: com.example.dev.RuntimeBootstrapSnapshot? = null,
    onInstallInternalRuntime: () -> Unit = {},
    onRecoverInternalRuntime: () -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    val step1Done = permissionStatus.hasCoreRuntime &&
        permissionStatus.hasOverlay &&
        permissionStatus.hasWriteSettings &&
        permissionStatus.hasAccessibility &&
        permissionStatus.hasNotificationListener
    val step2Done = enrolledSamplesCount >= 3

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = colors.primary.copy(alpha = 0.16f),
                modifier = Modifier.size(52.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = colors.primary, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "Maya AI Setup",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground
                )
                Text(
                    text = "Permissions & Optional Voice Lock",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OnboardingStepCard(
            stepNumber = "1",
            title = "Android Permissions",
            isComplete = step1Done
        ) {
            Text(
                text = "Tap the button below to grant all runtime permissions in one go, then Maya guides you through each special Android toggle automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onGrantAllPermissions,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("grant_all_permissions_button")
            ) {
                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (step1Done) "All Core Permissions Granted ✓" else "Grant All Permissions (A to Z)",
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            PermissionRow("Mic, Camera, Calls, SMS, Location & Calendar", permissionStatus.hasCoreRuntime, onRequestPermissions)
            PermissionRow("Display Over Other Apps", permissionStatus.hasOverlay, onRequestOverlay)
            PermissionRow("Modify System Settings", permissionStatus.hasWriteSettings, onRequestWriteSettings)
            PermissionRow("Exact Alarms & Reminders", permissionStatus.hasExactAlarms, onRequestExactAlarms)
            PermissionRow("Unrestricted Battery (Background)", permissionStatus.hasBatteryUnrestricted, onRequestBatteryUnrestricted)
            PermissionRow("Accessibility Service", permissionStatus.hasAccessibility, onOpenAccessibility)
            PermissionRow("Notification Access", permissionStatus.hasNotificationListener, onOpenNotificationListener)
            PermissionRow("Device Admin (Screen Lock)", permissionStatus.hasDeviceAdmin, onRequestDeviceAdmin)
        }

        Spacer(modifier = Modifier.height(14.dp))

        OnboardingStepCard(
            stepNumber = "2",
            title = "Voice Setup (Optional • $enrolledSamplesCount/3)",
            isComplete = step2Done
        ) {
            Text(
                text = "Optionally enroll 3 short voice phrases so Maya can recognize you before sensitive actions.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            val promptText = VoiceLockManager.GUIDED_PROMPTS.getOrElse(enrolledSamplesCount) { "All samples recorded" }
            if (enrolledSamplesCount < 3) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Say: \"$promptText\"",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onStartAutoVadListening,
                    enabled = !isAutoListeningVoice,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("auto_vad_listen_button")
                ) {
                    if (isAutoListeningVoice) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Listening...")
                    } else {
                        Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Record Voice Sample")
                    }
                }
            } else {
                Text(
                    text = "3 voice samples saved.",
                    style = MaterialTheme.typography.labelLarge,
                    color = StatusGreen
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onTestVoiceMatch,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Verify Match")
                    }
                    OutlinedButton(
                        onClick = onClearVoiceSamples,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Reset", color = StatusError)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (runtimeSnapshot != null) {
            val rtDone = runtimeSnapshot.state == com.example.dev.RuntimeInstallState.INSTALLED
            OnboardingStepCard(
                stepNumber = "3",
                title = "Internal Runtime (No Termux Needed)",
                isComplete = rtDone
            ) {
                Text(
                    text = "Sets up Maya's private workspace inside app storage (~${runtimeSnapshot.estimatedSizeMb} MB, local setup uses 0 MB mobile data unless you add an optional bundle). Enables embedded Git (JGit) and JavaScript (Rhino) right on your phone. Android 15 keeps native ELF tools (CPython, full FFmpeg) in optional cloud workers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Status: ${runtimeSnapshot.state.label} — ${runtimeSnapshot.statusMessage}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (rtDone) StatusGreen else colors.onSurface
                )
                if (runtimeSnapshot.verifications.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Checks: ${runtimeSnapshot.verifications.count { it.passed }}/${runtimeSnapshot.verifications.size} passed",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                if (!rtDone) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onInstallInternalRuntime,
                            enabled = runtimeSnapshot.state != com.example.dev.RuntimeInstallState.INSTALLING &&
                                runtimeSnapshot.state != com.example.dev.RuntimeInstallState.VERIFYING,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("install_internal_runtime_button")
                        ) {
                            Text(if (runtimeSnapshot.state == com.example.dev.RuntimeInstallState.INSTALLING) "Installing…" else "Install Runtime")
                        }
                        if (runtimeSnapshot.state == com.example.dev.RuntimeInstallState.INTERRUPTED_RECOVERABLE ||
                            runtimeSnapshot.state == com.example.dev.RuntimeInstallState.FAILED
                        ) {
                            OutlinedButton(
                                onClick = onRecoverInternalRuntime,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Recover")
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        } else {
            Spacer(modifier = Modifier.height(6.dp))
        }

        Button(
            onClick = onCompleteOnboarding,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .height(52.dp)
                .testTag("enter_maya_button")
        ) {
            Text(
                text = if (step1Done) "Launch Maya AI" else "Continue to Maya AI",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun OnboardingStepCard(
    stepNumber: String,
    title: String,
    isComplete: Boolean,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 600.dp)
            .border(
                width = 1.dp,
                color = if (isComplete) StatusGreen.copy(alpha = 0.6f) else colors.outline.copy(alpha = 0.35f),
                shape = RoundedCornerShape(18.dp)
            )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = if (isComplete) StatusGreen.copy(alpha = 0.16f) else colors.primary.copy(alpha = 0.14f),
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = stepNumber,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isComplete) StatusGreen else colors.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (isComplete) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = StatusGreen, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        if (granted) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = StatusGreen.copy(alpha = 0.16f)
            ) {
                Text(
                    text = "GRANTED",
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusGreen,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        } else {
            OutlinedButton(
                onClick = onRequest,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(48.dp)
            ) {
                Text("Grant", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
