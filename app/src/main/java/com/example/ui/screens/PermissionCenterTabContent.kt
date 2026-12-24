package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.security.ActionRiskTier
import com.example.security.ApprovalDecisionStatus
import com.example.security.PermissionApprovalRequest
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen

@Composable
fun PermissionCenterTabContent(
    requests: List<PermissionApprovalRequest>,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
    onStopAllTasks: () -> Unit,
    onClearHistory: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val pending = requests.filter { it.status == ApprovalDecisionStatus.PENDING }
    val resolved = requests.filter { it.status != ApprovalDecisionStatus.PENDING }

    HubSectionCard {
        Text("Universal Permission Center", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Every Maya agent uses this shared gate. Sensitive & external actions pause here — silence never equals approval.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onStopAllTasks,
                colors = ButtonDefaults.buttonColors(containerColor = StatusError),
                modifier = Modifier.weight(1f).height(48.dp).testTag("perm_stop_all_button")
            ) {
                Text("Stop All Tasks")
            }
            OutlinedButton(
                onClick = onClearHistory,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Clear Log")
            }
        }
    }

    if (pending.isEmpty()) {
        HubSectionCard {
            Text("No pending approvals.", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = StatusGreen)
            Text("All agents are currently idle or executing internal-safe planning only.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    } else {
        pending.forEach { req ->
            val tierColor = if (req.riskTier == ActionRiskTier.EXTERNAL) StatusError else StatusAmber
            HubSectionCard {
                Text(
                    "${req.riskTier.label.uppercase()} • ${req.agentName}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tierColor
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(req.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(modifier = Modifier.height(4.dp))
                Text("Action: ${req.actionDescription}", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                Text("Target: ${req.targetAppOrAccount}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text("Data: ${req.dataInvolved}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text("Impact: ${req.expectedConsequences}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text("Reversible: ${if (req.isReversible) "Yes" else "No — confirm carefully"}", style = MaterialTheme.typography.labelSmall, color = tierColor)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onApprove(req.id) },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("perm_approve_${req.id}")
                    ) { Text("Approve") }
                    OutlinedButton(
                        onClick = { onDeny(req.id) },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("perm_deny_${req.id}")
                    ) { Text("Deny") }
                }
            }
        }
    }

    if (resolved.isNotEmpty()) {
        HubSectionCard {
            Text("Decision Audit History", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(6.dp))
            resolved.take(20).forEach { item ->
                val color = when (item.status) {
                    ApprovalDecisionStatus.APPROVED -> StatusGreen
                    ApprovalDecisionStatus.DENIED, ApprovalDecisionStatus.CANCELLED -> StatusError
                    ApprovalDecisionStatus.PENDING -> StatusAmber
                }
                Text(
                    "• [${item.status.label}] ${item.title} (${item.agentName}) — ${item.outcomeMessage.orEmpty()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = color
                )
                Spacer(modifier = Modifier.height(3.dp))
            }
        }
    }
}
