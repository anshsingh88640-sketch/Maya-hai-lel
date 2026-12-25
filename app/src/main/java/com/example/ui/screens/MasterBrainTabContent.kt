package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.brain.AgentTaskStatus
import com.example.brain.MasterBrainRun
import com.example.brain.SpecializedAgent
import com.example.security.ActionRiskTier
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen

@Composable
fun MasterBrainTabContent(
    activeRun: MasterBrainRun?,
    agentStatuses: Map<SpecializedAgent, String>,
    runHistory: List<MasterBrainRun>,
    isBusy: Boolean,
    onSubmitGoal: (String) -> Unit,
    onCancelAll: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var goalInput by remember { mutableStateOf("") }

    HubSectionCard {
        Text(
            "Master Brain Supervisor",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Breaks complex goals across 20 specialized agents with bounded concurrency (max 3 parallel independent agents). Sensitive or external actions pause in Permission Center.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = goalInput,
            onValueChange = { goalInput = it },
            label = { Text("Give Maya a goal (e.g., YouTube plan, Kotlin upgrade, API audit)") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().testTag("brain_goal_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val trimmed = goalInput.trim()
                    if (trimmed.isNotEmpty()) {
                        onSubmitGoal(trimmed)
                        goalInput = ""
                    }
                },
                enabled = goalInput.isNotBlank() && !isBusy,
                modifier = Modifier.weight(1f).height(48.dp).testTag("brain_run_goal_button")
            ) {
                Text(if (activeRun?.isRunning == true) "Running…" else "Delegate Goal")
            }
            OutlinedButton(
                onClick = onCancelAll,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                modifier = Modifier.height(48.dp).testTag("brain_stop_all_button")
            ) {
                Text("Stop All")
            }
        }
    }

    if (activeRun != null) {
        HubSectionCard {
            Text("Active Execution Plan • ${activeRun.executionMode}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(activeRun.goal, style = MaterialTheme.typography.bodySmall, color = colors.primary)
            Text("Route: ${activeRun.intentSummary}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            if (activeRun.completedReport.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(activeRun.completedReport, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = StatusGreen)
            }
            Spacer(modifier = Modifier.height(8.dp))
            activeRun.steps.forEachIndexed { idx, step ->
                val statusColor = when (step.status) {
                    AgentTaskStatus.COMPLETED -> StatusGreen
                    AgentTaskStatus.AWAITING_APPROVAL -> StatusAmber
                    AgentTaskStatus.FAILED, AgentTaskStatus.CANCELLED -> StatusError
                    AgentTaskStatus.RUNNING -> colors.primary
                    AgentTaskStatus.QUEUED -> colors.onSurfaceVariant
                }
                val riskLabel = when (step.riskTier) {
                    ActionRiskTier.INTERNAL_SAFE -> "Safe"
                    ActionRiskTier.SENSITIVE -> "Sensitive"
                    ActionRiskTier.EXTERNAL -> "External"
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${idx + 1}. ${step.agent.displayName}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "${step.status.label} • $riskLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text("${step.title} • ${step.providerUsed} • ${step.durationMs}ms", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                        if (step.outputSummary.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(step.outputSummary, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    HubSectionCard {
        Text("Specialized Agents (${SpecializedAgent.entries.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        SpecializedAgent.entries.forEach { agent ->
            val st = agentStatuses[agent] ?: "Ready"
            val stColor = when {
                st.contains("Completed", true) -> StatusGreen
                st.contains("Awaiting", true) -> StatusAmber
                st.contains("Error", true) -> StatusError
                st.contains("Working", true) -> colors.primary
                else -> colors.onSurfaceVariant
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(agent.displayName, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    Text(agent.specialty, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                Text(st, style = MaterialTheme.typography.labelSmall, color = stColor, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (runHistory.size > 1) {
        HubSectionCard {
            Text("Recent Runs", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(4.dp))
            runHistory.drop(1).take(5).forEach { past ->
                Text(
                    "• ${past.goal.take(48)} — ${past.completedReport}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
internal fun HubSectionCard(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            content()
        }
    }
}
