package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.TaskHistoryRecord
import com.example.data.WorkspaceHealthSummary
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import java.util.Locale

@Composable
fun TaskReportsTabContent(
    workspaceHealth: WorkspaceHealthSummary?,
    dailyReport: String,
    historyRecords: List<TaskHistoryRecord>,
    queryReply: String?,
    onInitWorkspace: () -> Unit,
    onRefreshTodayReport: () -> Unit,
    onAskHistoryQuery: (String) -> Unit,
    onClearHistory: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }

    if (workspaceHealth != null) {
        HubSectionCard {
            Text("Internal Storage Workspace (Maya/)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(
                "Folders: ${workspaceHealth.createdFolderCount}/${workspaceHealth.totalFolderCount} • Files: ${workspaceHealth.fileCount} • Free: ${String.format(Locale.US, "%.2f GB", workspaceHealth.freeStorageGb)}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (workspaceHealth.lowStorageWarning) StatusError else StatusGreen
            )
            Text(workspaceHealth.rootPath, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(workspaceHealth.backupNote, style = MaterialTheme.typography.labelSmall, color = StatusAmber)
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(onClick = onInitWorkspace, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Verify / Create Maya Folders")
            }
        }
    }

    HubSectionCard {
        Text("Ask Maya About Activity", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("e.g., Aaj tumne kya kiya? / Pichla failed task") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onAskHistoryQuery(query.ifBlank { "aaj tumne kya kiya" }) },
                modifier = Modifier.weight(1f).height(48.dp)
            ) { Text("Ask") }
            OutlinedButton(onClick = onRefreshTodayReport, modifier = Modifier.height(48.dp)) { Text("Today") }
            OutlinedButton(onClick = onClearHistory, modifier = Modifier.height(48.dp)) { Text("Clear") }
        }
        if (!queryReply.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(queryReply, style = MaterialTheme.typography.bodySmall, color = colors.primary)
        }
    }

    HubSectionCard {
        Text("Daily Summary Report", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(4.dp))
        Text(dailyReport.ifBlank { "No activity recorded yet today." }, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
    }

    historyRecords.take(25).forEach { rec ->
        val c = when (rec.finalStatus) {
            "COMPLETED" -> StatusGreen
            "AWAITING_APPROVAL" -> StatusAmber
            else -> StatusError
        }
        HubSectionCard {
            Text("[${rec.finalStatus}] ${rec.userRequest}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = c)
            Text(
                "ID: ${rec.taskId.take(8)} • ${rec.executionMode} • ${rec.durationMs}ms • Provider: ${rec.providerUsed}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )
            Text("Agents: ${rec.assignedAgents.joinToString()}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            if (rec.actionsSummary.isNotBlank()) {
                Text(rec.actionsSummary, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            }
            if (rec.errors.isNotBlank()) {
                Text("Error: ${rec.errors}", style = MaterialTheme.typography.labelSmall, color = StatusError)
            }
        }
    }
}
