package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.dev.AutoSetupReport
import com.example.dev.LocalRuntimeSnapshot
import com.example.dev.ManagedBackgroundTask
import com.example.dev.SetupStepStatus
import com.example.dev.TerminalEntry
import com.example.dev.WorkspaceFileItem
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import java.util.Locale

@Composable
fun DevTerminalTabContent(
    history: List<TerminalEntry>,
    cwdRelative: String,
    runtimeSnapshot: LocalRuntimeSnapshot?,
    workspaceFiles: List<WorkspaceFileItem>,
    backgroundTasks: List<ManagedBackgroundTask>,
    setupReport: AutoSetupReport?,
    isSetupRunning: Boolean,
    onExecuteCommand: (String) -> Unit,
    onProbeRuntime: () -> Unit,
    onScaffoldProject: (String, String) -> Unit,
    onRefreshFiles: () -> Unit,
    onRunAutoSetup: () -> Unit,
    onCancelTasks: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var cmdInput by remember { mutableStateOf("") }
    var projectName by remember { mutableStateOf("") }

    // 1. Auto-Setup & Sequential Diagnostics (Part 3)
    HubSectionCard {
        Text("Auto-Setup & Device Diagnostics", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text(
            "Checks Android compatibility, permissions, workspace, binaries, encrypted key slots, GitHub, YouTube OAuth, and SHA-256 verified skills.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = onRunAutoSetup,
            enabled = !isSetupRunning,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("dev_run_auto_setup_button")
        ) {
            Text(if (isSetupRunning) "Running Diagnostics…" else "Run Sequential Auto-Setup Check")
        }
        if (setupReport != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "${setupReport.verifiedCount} OK • ${setupReport.warningCount} Warn • ${setupReport.actionRequiredCount} Action Needed (${setupReport.timestamp})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (setupReport.actionRequiredCount == 0) StatusGreen else StatusAmber
            )
            Text(setupReport.deviceSummary, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(4.dp))
            setupReport.steps.forEach { step ->
                val tone = when (step.status) {
                    SetupStepStatus.VERIFIED -> StatusGreen
                    SetupStepStatus.WARNING -> StatusAmber
                    SetupStepStatus.ACTION_REQUIRED -> StatusError
                    SetupStepStatus.PENDING -> colors.onSurfaceVariant
                }
                Text("• ${step.title}: ${step.detail}", style = MaterialTheme.typography.labelSmall, color = tone)
            }
        }
    }

    // 2. Local Terminal (Part 2)
    HubSectionCard {
        Text("Maya Local Terminal (cwd: $cwdRelative)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text(
            runtimeSnapshot?.limitationNote
                ?: "Sandboxed real ProcessBuilder + built-in shell commands in Projects/Coding. Tap 'Probe' to verify device binaries & Termux.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("status", "ls", "pkg list", "df", "projects", "help", "clear").forEach { quick ->
                OutlinedButton(
                    onClick = { onExecuteCommand(quick) },
                    modifier = Modifier.height(48.dp)
                ) { Text(quick) }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = cmdInput,
            onValueChange = { cmdInput = it },
            label = { Text("Enter command (e.g. mkdir demo, ls, sha256 file)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dev_terminal_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val trimmed = cmdInput.trim()
                    if (trimmed.isNotEmpty()) {
                        onExecuteCommand(trimmed)
                        cmdInput = ""
                    }
                },
                enabled = cmdInput.isNotBlank(),
                modifier = Modifier.weight(1f).height(48.dp).testTag("dev_terminal_run_button")
            ) { Text("Run") }
            OutlinedButton(
                onClick = onProbeRuntime,
                modifier = Modifier.height(48.dp).testTag("dev_probe_runtime_button")
            ) { Text("Probe") }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceVariant.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            history.takeLast(8).forEach { entry ->
                Text(
                    "$ [${entry.cwdRelative}] ${entry.command}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.Bold,
                    color = colors.primary
                )
                if (entry.output.isNotBlank()) {
                    Text(
                        entry.output.take(700),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (entry.exitCode == 0) colors.onSurface else StatusError
                    )
                }
            }
        }
    }

    // 3. Verified Binaries & Termux Status
    if (runtimeSnapshot != null) {
        HubSectionCard {
            Text(
                "Runtime Binaries • Termux: ${if (runtimeSnapshot.termuxInstalled) "Installed" else "Not Installed"}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface
            )
            Text(
                "ABIs: ${runtimeSnapshot.supportedAbis.joinToString()} • Free: ${String.format(Locale.US, "%.1f GB", runtimeSnapshot.freeStorageGb)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            runtimeSnapshot.binaries.forEach { b ->
                Text(
                    "${if (b.available) "✓" else "○"} ${b.tool} — ${if (b.available) "${b.resolvedPath} (${b.versionHint})" else b.versionHint}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (b.available) StatusGreen else colors.onSurfaceVariant
                )
            }
        }
    }

    // 4. Workspace Files & Project Scaffolder
    HubSectionCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Projects/Coding Workspace", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            OutlinedButton(onClick = onRefreshFiles, modifier = Modifier.height(48.dp)) { Text("Refresh") }
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = projectName,
            onValueChange = { projectName = it },
            label = { Text("New project name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("kotlin" to "Kotlin", "python" to "Python", "node" to "Node").forEach { (kind, label) ->
                OutlinedButton(
                    onClick = {
                        if (projectName.isNotBlank()) {
                            onScaffoldProject(projectName.trim(), kind)
                            projectName = ""
                        }
                    },
                    enabled = projectName.isNotBlank(),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("+ $label") }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (workspaceFiles.isEmpty()) {
            Text("No files in current directory yet.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        } else {
            workspaceFiles.take(12).forEach { f ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                ) {
                    Text(
                        "${if (f.isDirectory) "📁" else "📄"} ${f.name}" + if (!f.isDirectory) " (${f.sizeBytes} B)" else "/",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    // 5. Background Tasks
    if (backgroundTasks.isNotEmpty()) {
        HubSectionCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Background Tasks", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                OutlinedButton(onClick = onCancelTasks, modifier = Modifier.height(48.dp)) { Text("Cancel All") }
            }
            Spacer(modifier = Modifier.height(4.dp))
            backgroundTasks.take(6).forEach { t ->
                Text("• ${t.label} [${t.status}] ${t.summary}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
