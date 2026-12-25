package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ai.NetworkUsageSnapshot
import com.example.data.DeviceResourceSnapshot
import com.example.dev.RecoveryCheckpoint
import com.example.dev.SelfDevAuditSnapshot
import com.example.engines.ComputerUsePhase
import com.example.engines.ComputerUseState
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import java.util.Locale

@Composable
fun ComputerUseTabContent(
    state: ComputerUseState,
    onObserve: () -> Unit,
    onRunAction: (String, String, String) -> Unit,
    onClearLog: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var target by remember { mutableStateOf("") }
    var valueText by remember { mutableStateOf("") }

    HubSectionCard {
        Text("Computer-Use Control Loop", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text(
            "OBSERVE → UNDERSTAND → PLAN → ACT → VERIFY. Blocks banking, UPI, auth, and password windows automatically.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            "Phase: ${state.phase.label} • App: ${state.activePackage.ifBlank { "—" }}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = when (state.phase) {
                ComputerUsePhase.BLOCKED -> StatusError
                ComputerUsePhase.AWAITING_APPROVAL -> StatusAmber
                ComputerUsePhase.COMPLETED -> StatusGreen
                else -> colors.primary
            }
        )
        if (state.safetyMessage.isNotBlank()) {
            Text(state.safetyMessage, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onObserve,
                modifier = Modifier.weight(1f).height(48.dp).testTag("cu_observe_button")
            ) { Text("Observe Screen") }
            OutlinedButton(
                onClick = onClearLog,
                modifier = Modifier.height(48.dp)
            ) { Text("Clear Log") }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = target,
            onValueChange = { target = it },
            label = { Text("App / button / scroll dir (e.g. DOWN)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("cu_target_input")
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = valueText,
            onValueChange = { valueText = it },
            label = { Text("Optional text to type") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("open_app" to "Open", "click" to "Click", "type" to "Type", "scroll" to "Scroll").forEach { (act, lbl) ->
                OutlinedButton(
                    onClick = { onRunAction(act, target, valueText) },
                    enabled = target.isNotBlank() || act == "scroll" || (act == "type" && valueText.isNotBlank()),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text(lbl) }
            }
        }
    }

    if (state.stepsLog.isNotEmpty()) {
        HubSectionCard {
            Text("Execution Verification Log", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(4.dp))
            state.stepsLog.take(10).forEach { s ->
                Text(
                    "[${s.timestamp}] ${s.phase.label}: ${s.detail}",
                    style = MaterialTheme.typography.labelSmall,
                    color = when (s.verifiedChanged) {
                        true -> StatusGreen
                        false -> StatusAmber
                        null -> colors.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@Composable
fun OfflineDataTabContent(
    isOfflineMode: Boolean,
    networkUsage: NetworkUsageSnapshot?,
    deviceResources: DeviceResourceSnapshot?,
    onToggleOfflineMode: (Boolean) -> Unit,
    onRefreshResources: () -> Unit,
    onResetUsageCounters: () -> Unit
) {
    val colors = MaterialTheme.colorScheme

    HubSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                Text("Offline Mode Guard", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Text(
                    if (isOfflineMode) "ON — Cloud AI requests paused; local tools & memory active."
                    else "OFF — Online AI routing & APIs enabled.",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isOfflineMode) StatusAmber else StatusGreen
                )
            }
            Switch(
                checked = isOfflineMode,
                onCheckedChange = onToggleOfflineMode,
                modifier = Modifier.testTag("offline_mode_switch")
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onRefreshResources,
                modifier = Modifier.weight(1f).height(48.dp).testTag("offline_refresh_button")
            ) { Text("Refresh Stats") }
            OutlinedButton(
                onClick = onResetUsageCounters,
                modifier = Modifier.height(48.dp)
            ) { Text("Reset Usage") }
        }
    }

    if (networkUsage != null) {
        HubSectionCard {
            Text("API Data Usage Tracker", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(
                "Today (${networkUsage.todayDate}): ${networkUsage.todayRequests} reqs • ${formatKbMb(networkUsage.todayBytes)}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary
            )
            Text(
                "Month (${networkUsage.monthKey}): ${networkUsage.monthRequests} reqs • ${formatKbMb(networkUsage.monthBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            networkUsage.providers.forEach { p ->
                Text(
                    "• ${p.displayName}: ${p.totalRequests} req (${p.successCount} ok / ${p.rateLimitHits} 429) • avg ${p.avgLatencyMs}ms • ${formatKbMb(p.bytesTransferred)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (p.rateLimitHits > 0) StatusAmber else colors.onSurface
                )
            }
        }
    }

    if (deviceResources != null) {
        HubSectionCard {
            Text("Device Resources & Storage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(
                "Network: ${deviceResources.networkTransportLabel}" + if (deviceResources.isMeteredConnection) " (Metered)" else "",
                style = MaterialTheme.typography.labelSmall,
                color = if (deviceResources.isNetworkConnected) StatusGreen else StatusAmber
            )
            Text(
                "RAM: ${deviceResources.availableRamMb} MB free / ${deviceResources.totalRamMb} MB • Battery: ${deviceResources.batteryPercent}% (${deviceResources.batteryTempCelsius}°C${if (deviceResources.isCharging) ", Charging" else ""})",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurface
            )
            Text(
                "Storage: ${String.format(Locale.US, "%.2f / %.2f GB free", deviceResources.freeStorageGb, deviceResources.totalStorageGb)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            deviceResources.folderBreakdown.take(8).forEach { folder ->
                Text(
                    "📁 ${folder.folderName}: ${formatKbMb(folder.bytes)} (${folder.fileCount} files)",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun SelfDevTabContent(
    audit: SelfDevAuditSnapshot?,
    checkpoints: List<RecoveryCheckpoint>,
    lastMessage: String,
    onRefreshAudit: () -> Unit,
    onCreateCheckpoint: (String) -> Unit,
    onGenerateModule: (String, String) -> Unit,
    onRollbackCheckpoint: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var cpLabel by remember { mutableStateOf("") }
    var moduleName by remember { mutableStateOf("") }

    HubSectionCard {
        Text("Controlled Self-Development Sandbox", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text(
            "Android APKs are read-only at runtime. Maya creates isolated Kotlin/SKILL.md drafts in Projects/Maya_Source/sandbox/ with SHA-256 recovery checkpoints.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        if (lastMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(lastMessage, style = MaterialTheme.typography.labelSmall, color = StatusGreen, fontWeight = FontWeight.SemiBold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = cpLabel,
            onValueChange = { cpLabel = it },
            label = { Text("Checkpoint label") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("selfdev_checkpoint_input")
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onCreateCheckpoint(cpLabel); cpLabel = "" },
                modifier = Modifier.weight(1f).height(48.dp).testTag("selfdev_create_checkpoint_button")
            ) { Text("Save Checkpoint") }
            OutlinedButton(
                onClick = onRefreshAudit,
                modifier = Modifier.height(48.dp)
            ) { Text("Refresh") }
        }
    }

    HubSectionCard {
        Text("Generate Sandbox Draft", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = moduleName,
            onValueChange = { moduleName = it },
            label = { Text("Module or skill name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { if (moduleName.isNotBlank()) { onGenerateModule(moduleName, "kotlin"); moduleName = "" } },
                enabled = moduleName.isNotBlank(),
                modifier = Modifier.weight(1f).height(48.dp)
            ) { Text("Kotlin Module") }
            OutlinedButton(
                onClick = { if (moduleName.isNotBlank()) { onGenerateModule(moduleName, "skill"); moduleName = "" } },
                enabled = moduleName.isNotBlank(),
                modifier = Modifier.weight(1f).height(48.dp)
            ) { Text("SKILL.md Draft") }
        }
        if (audit != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Skills: ${audit.installedSkillsCount} • Workspace Files: ${audit.workspaceFilesCount} • Sandbox Items: ${audit.sandboxModulesCount}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )
        }
    }

    if (checkpoints.isNotEmpty()) {
        HubSectionCard {
            Text("Recovery Checkpoints", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(4.dp))
            checkpoints.take(8).forEach { cp ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                            Text(cp.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                            Text("${cp.createdAt} • ${cp.fileCount} files • sha:${cp.manifestHash}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                        OutlinedButton(
                            onClick = { onRollbackCheckpoint(cp.id) },
                            modifier = Modifier.height(48.dp)
                        ) { Text("Restore") }
                    }
                }
            }
        }
    }
}

private fun formatKbMb(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(Locale.US, "%.2f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(Locale.US, "%.1f KB", bytes / 1_024.0)
    else -> "$bytes B"
}
