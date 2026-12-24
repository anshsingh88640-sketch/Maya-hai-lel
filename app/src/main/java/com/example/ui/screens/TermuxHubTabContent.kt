package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.termux.AutoSetupState
import com.example.termux.AutoSetupStepStatus
import com.example.termux.DependencyInstallState
import com.example.termux.ManagedTermuxDependency
import com.example.termux.SigningVariantStatus
import com.example.termux.TermuxBridge
import com.example.termux.TermuxCommandResult
import com.example.termux.TermuxEnvironmentStatus
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen

@Composable
fun TermuxHubTabContent(
    envStatus: TermuxEnvironmentStatus,
    commandHistory: List<TermuxCommandResult>,
    autoSetupState: AutoSetupState = AutoSetupState(),
    dependencies: List<ManagedTermuxDependency> = emptyList(),
    onRefreshStatus: () -> Unit,
    onInstallOfficial: (Boolean) -> Unit,
    onGenerateSetupScript: (List<String>) -> Unit,
    onRunCommand: (String) -> Unit,
    onRunAutoSetup: () -> Unit = {},
    onResetAutoSetup: () -> Unit = {},
    onOpenUnknownAppsSettings: () -> Unit = {},
    onRequestRunCommandPermission: () -> Unit = {},
    onLaunchTermuxApp: () -> Unit = {},
    onCopyExternalAppsSnippet: () -> Unit = {},
    onUpdateGitIdentity: (String, String) -> Unit = { _, _ -> },
    onToggleIncludeApiAddon: (Boolean) -> Unit = {},
    onRequestInstallDependency: (String) -> Unit = {},
    onResetDependencyRetries: () -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    var selectedPackages by remember { mutableStateOf(setOf("git", "python", "python-pip", "curl")) }
    var commandInput by remember { mutableStateOf("python3 --version") }
    var gitNameDraft by remember(autoSetupState.gitUserName) { mutableStateOf(autoSetupState.gitUserName) }
    var gitEmailDraft by remember(autoSetupState.gitUserEmail) { mutableStateOf(autoSetupState.gitUserEmail) }

    // 1. One-Click Automated Setup Hero Card
    HubSectionCard {
        Text(
            "One-Click Termux Self-Setup",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            autoSetupState.statusHeadline,
            style = MaterialTheme.typography.bodySmall,
            color = if (autoSetupState.lastError != null) StatusAmber else colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

        val progress = if (autoSetupState.totalCount > 0) {
            autoSetupState.doneCount.toFloat() / autoSetupState.totalCount.toFloat()
        } else 0f
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Progress: ${autoSetupState.doneCount}/${autoSetupState.totalCount} steps • Resumable after app close or restart",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )

        autoSetupState.downloadProgress?.let { dl ->
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { dl.percent / 100f },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Downloading ${dl.label}: ${dl.percent}% (${dl.bytesDownloaded / 1024} KB / ${dl.totalBytes / 1024} KB)",
                style = MaterialTheme.typography.labelSmall,
                color = colors.primary
            )
        }

        autoSetupState.pendingActionHint?.let { hint ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "Next step: $hint",
                style = MaterialTheme.typography.labelSmall,
                color = StatusAmber,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = onRunAutoSetup,
            enabled = !autoSetupState.isRunning,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("termux_one_click_setup_button")
        ) {
            Text(
                when {
                    autoSetupState.isRunning -> "SETTING UP ENVIRONMENT…"
                    autoSetupState.canResume -> "RESUME MAYA ENVIRONMENT SETUP"
                    else -> "SET UP MAYA ENVIRONMENT"
                },
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!envStatus.canInstallPackages && !envStatus.isTermuxInstalled) {
                OutlinedButton(
                    onClick = onOpenUnknownAppsSettings,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("termux_allow_unknown_apps_button")
                ) { Text("Unknown Apps") }
            }
            if (envStatus.isTermuxInstalled && !envStatus.hasRunCommandPermission) {
                OutlinedButton(
                    onClick = onRequestRunCommandPermission,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("termux_grant_run_cmd_button")
                ) { Text("Grant RUN") }
            }
            if (envStatus.isTermuxInstalled) {
                OutlinedButton(
                    onClick = onLaunchTermuxApp,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("termux_open_app_button")
                ) { Text("Open Termux") }
            }
            OutlinedButton(
                onClick = onResetAutoSetup,
                enabled = !autoSetupState.isRunning,
                modifier = Modifier.height(48.dp).testTag("termux_reset_setup_button")
            ) { Text("Reset") }
        }

        if (envStatus.isTermuxInstalled && !envStatus.hasRunCommandPermission) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = onCopyExternalAppsSnippet,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("termux_copy_snippet_button")
            ) {
                Text("Copy allow-external-apps Snippet")
            }
        }
    }

    // 2. Step-by-Step Checklist
    HubSectionCard {
        Text("Setup Pipeline Checklist", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        autoSetupState.steps.forEachIndexed { idx, step ->
            val badgeColor = when (step.status) {
                AutoSetupStepStatus.DONE -> StatusGreen
                AutoSetupStepStatus.RUNNING -> colors.primary
                AutoSetupStepStatus.WAITING_USER, AutoSetupStepStatus.SKIPPED -> StatusAmber
                AutoSetupStepStatus.FAILED -> StatusError
                AutoSetupStepStatus.PENDING -> colors.onSurfaceVariant
            }
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${idx + 1}. ${step.id.title}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(step.status.badge, style = MaterialTheme.typography.labelSmall, color = badgeColor, fontWeight = FontWeight.Bold)
                }
                if (step.detail.isNotBlank()) {
                    Text(step.detail, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }

    // 3. Environment & Signing Compatibility Card
    HubSectionCard {
        Text("Termux Status & Signing Check", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "ABI: ${envStatus.devicePrimaryAbi} • Unknown apps: ${if (envStatus.canInstallPackages) "Allowed" else "Off"}",
            style = MaterialTheme.typography.labelSmall,
            color = if (envStatus.canInstallPackages) StatusGreen else StatusAmber
        )
        Text(
            "Termux: ${if (envStatus.isTermuxInstalled) "v${envStatus.termuxVersion}" else "Missing"} • " +
                "Termux:API: ${if (envStatus.isTermuxApiInstalled) "v${envStatus.termuxApiVersion}" else "Missing"}",
            style = MaterialTheme.typography.labelSmall,
            color = if (envStatus.isTermuxInstalled) StatusGreen else StatusAmber,
            fontWeight = FontWeight.SemiBold
        )
        val signColor = when (envStatus.signingVariantStatus) {
            SigningVariantStatus.COMPATIBLE -> StatusGreen
            SigningVariantStatus.MISMATCH -> StatusError
            else -> StatusAmber
        }
        Text(
            "Signing Variant: ${envStatus.signingVariantStatus.label} • RUN_COMMAND: ${if (envStatus.hasRunCommandPermission) "Granted" else "Not granted"}",
            style = MaterialTheme.typography.labelSmall,
            color = signColor
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(envStatus.guidanceNote, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onRefreshStatus, modifier = Modifier.weight(1f).height(48.dp)) { Text("Refresh") }
            OutlinedButton(onClick = { onInstallOfficial(false) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Termux Page") }
            OutlinedButton(onClick = { onInstallOfficial(true) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("API Page") }
        }
    }

    // 4. Optional Setup Preferences & Git Identity
    HubSectionCard {
        Text("Git Identity & Setup Options", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Install matching Termux:API addon", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            Switch(
                checked = autoSetupState.includeTermuxApiAddon,
                onCheckedChange = onToggleIncludeApiAddon,
                modifier = Modifier.testTag("termux_include_api_switch")
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = gitNameDraft,
                onValueChange = { gitNameDraft = it },
                label = { Text("Git name (optional)") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("termux_git_name_input")
            )
            OutlinedTextField(
                value = gitEmailDraft,
                onValueChange = { gitEmailDraft = it },
                label = { Text("Git email") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("termux_git_email_input")
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = { onUpdateGitIdentity(gitNameDraft, gitEmailDraft) },
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("termux_save_git_identity_button")
        ) {
            Text("Save Git Identity Locally")
        }
        Text("No API keys or tokens are ever written into Termux scripts or logs.", style = MaterialTheme.typography.labelSmall, color = StatusGreen)
    }

    // 5. Termux Dependency Manager
    if (dependencies.isNotEmpty()) {
        HubSectionCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Termux Dependency Manager", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                OutlinedButton(onClick = onResetDependencyRetries, modifier = Modifier.height(48.dp)) { Text("Reset Retries") }
            }
            Text("On-demand installs check ABI, RAM & storage first and require approval.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(6.dp))
            dependencies.forEach { dep ->
                val stateColor = when (dep.state) {
                    DependencyInstallState.INSTALLED -> StatusGreen
                    DependencyInstallState.INSTALLING, DependencyInstallState.PENDING_APPROVAL -> StatusAmber
                    DependencyInstallState.FAILED -> StatusError
                    DependencyInstallState.NOT_INSTALLED -> colors.onSurfaceVariant
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            "${dep.displayName} (${dep.pkgName}) • ~${dep.approxDownloadMb}MB" +
                                if (dep.requiredByDefault) " • Core" else "",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface
                        )
                        Text(
                            "${dep.state.label}${if (dep.installedVersion.isNotBlank()) " v${dep.installedVersion}" else ""} — ${dep.purpose}",
                            style = MaterialTheme.typography.labelSmall,
                            color = stateColor
                        )
                        if (dep.lastError.isNotBlank()) {
                            Text(dep.lastError, style = MaterialTheme.typography.labelSmall, color = StatusError)
                        }
                    }
                    OutlinedButton(
                        onClick = { onRequestInstallDependency(dep.pkgName) },
                        enabled = dep.state != DependencyInstallState.INSTALLED,
                        modifier = Modifier.height(48.dp).testTag("termux_dep_install_${dep.pkgName}")
                    ) {
                        Text(if (dep.state == DependencyInstallState.INSTALLED) "OK" else "Install")
                    }
                }
            }
        }
    }

    // 6. Setup Report Viewer
    if (autoSetupState.reportSummary.isNotBlank()) {
        HubSectionCard {
            Text("Latest Setup Report", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            if (autoSetupState.lastReportPath.isNotBlank()) {
                Text(autoSetupState.lastReportPath, style = MaterialTheme.typography.labelSmall, color = colors.primary)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(autoSetupState.reportSummary, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }

    // 7. Existing Selective Script Generator
    HubSectionCard {
        Text("Selective Package Setup Script", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text("Only selected packages are included in maya_termux_setup.sh.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        TermuxBridge.SUPPORTED_PACKAGES.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth()) {
                pair.forEach { pkg ->
                    val checked = pkg in selectedPackages
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = {
                                selectedPackages = if (it) selectedPackages + pkg else selectedPackages - pkg
                            }
                        )
                        Text(pkg, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                    }
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { onGenerateSetupScript(selectedPackages.toList()) },
            enabled = selectedPackages.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("termux_generate_script_button")
        ) {
            Text("Save Selective Setup Script")
        }
    }

    // 8. Existing Controlled TermuxBridge Runner
    HubSectionCard {
        Text("Controlled TermuxBridge Runner", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text("Routine commands run when permitted; others pause in Permission Center; dangerous shell pipes are blocked.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = commandInput,
            onValueChange = { commandInput = it },
            label = { Text("Command (e.g., python3 --version, git status)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("termux_command_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { onRunCommand(commandInput) },
            enabled = commandInput.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("termux_run_button")
        ) {
            Text("Validate & Dispatch Command")
        }
    }

    if (commandHistory.isNotEmpty()) {
        HubSectionCard {
            Text("Recent Command Results", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(6.dp))
            commandHistory.take(8).forEach { res ->
                val c = when (res.status) {
                    "DISPATCHED" -> StatusGreen
                    "AWAITING_APPROVAL", "MISSING_TERMUX", "MISSING_PERMISSION" -> StatusAmber
                    else -> StatusError
                }
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text("[${res.status}] ${res.command} (exit=${res.exitCode}, ${res.durationMs}ms)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = c)
                    Text(res.stdout.ifBlank { res.stderr }, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}
