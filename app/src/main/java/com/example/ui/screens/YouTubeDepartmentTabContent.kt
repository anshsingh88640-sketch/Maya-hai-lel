package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import com.example.youtube.department.GoogleServiceProbeResult
import com.example.youtube.department.PolicyAuditResult
import com.example.youtube.department.YouTubeAnalyticsReportRow
import com.example.youtube.department.YouTubeCalendarItem
import com.example.youtube.department.YouTubeCommentItem
import com.example.youtube.department.YouTubeSpecialistAgent

@Composable
fun YouTubeDepartmentTabContent(
    serviceProbes: List<GoogleServiceProbeResult>,
    analyticsRows: List<YouTubeAnalyticsReportRow>,
    comments: List<YouTubeCommentItem>,
    policyAudit: PolicyAuditResult?,
    calendarItems: List<YouTubeCalendarItem>,
    isBusy: Boolean,
    onProbeGoogleServices: () -> Unit,
    onFetchAnalytics28d: () -> Unit,
    onFetchComments: (String) -> Unit,
    onExportSheetReport: (String) -> Unit,
    onRunPolicyCheck: (String, String, String) -> Unit,
    onAddCalendarItem: (String, String) -> Unit,
    onOpenOAuthSetup: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var videoId by remember { mutableStateOf("") }
    var sheetTitle by remember { mutableStateOf("Maya YouTube Report") }
    var checkTitle by remember { mutableStateOf("") }
    var checkDesc by remember { mutableStateOf("") }
    var checkScript by remember { mutableStateOf("") }
    var calTitle by remember { mutableStateOf("") }
    var calDate by remember { mutableStateOf("2026-12-30") }

    // 1. Department Header & Google Services Probe
    HubSectionCard {
        Text("YouTube Department (${YouTubeSpecialistAgent.entries.size} Specialists)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text(
            "Modular department covering strategy, scripts, SEO, policy checks, and live Google APIs (Analytics, Reporting, Comments, Sheets, Drive).",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onProbeGoogleServices,
                enabled = !isBusy,
                modifier = Modifier.weight(1f).height(48.dp).testTag("yt_dept_probe_button")
            ) { Text("Probe APIs") }
            OutlinedButton(
                onClick = onOpenOAuthSetup,
                modifier = Modifier.weight(1f).height(48.dp).testTag("yt_dept_oauth_button")
            ) { Text("OAuth Vault") }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onFetchAnalytics28d,
                enabled = !isBusy,
                modifier = Modifier.weight(1f).height(48.dp)
            ) { Text("28d Analytics") }
            OutlinedButton(
                onClick = { onExportSheetReport(sheetTitle) },
                enabled = !isBusy,
                modifier = Modifier.weight(1f).height(48.dp)
            ) { Text("Export Sheet") }
        }
        if (serviceProbes.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            serviceProbes.forEach { p ->
                Text(
                    "${if (p.connected) "✓" else "○"} ${p.serviceName}: ${p.detail}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (p.connected) StatusGreen else StatusAmber
                )
            }
        }
        if (analyticsRows.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            val totalViews = analyticsRows.sumOf { it.views }
            val totalMins = analyticsRows.sumOf { it.estimatedMinutesWatched }
            val totalSubs = analyticsRows.sumOf { it.subscribersGained }
            Text(
                "Real 28d Total: $totalViews views • $totalMins watch mins • +$totalSubs subs (${analyticsRows.size} days)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = StatusGreen
            )
        }
    }

    // 2. Copyright & Policy Checker
    HubSectionCard {
        Text("Copyright, Spam & Policy Checker", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = checkTitle,
            onValueChange = { checkTitle = it },
            label = { Text("Video title") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("yt_policy_title_input")
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = checkDesc,
            onValueChange = { checkDesc = it },
            label = { Text("Description / tags") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = checkScript,
            onValueChange = { checkScript = it },
            label = { Text("Script excerpt") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { onRunPolicyCheck(checkTitle, checkDesc, checkScript) },
            enabled = checkTitle.isNotBlank() || checkScript.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("yt_policy_check_button")
        ) { Text("Run Policy Audit") }
        if (policyAudit != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "Score: ${policyAudit.score}/100 • ${if (policyAudit.passed) "PASSED ✓" else "REVIEW NEEDED"}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (policyAudit.passed) StatusGreen else StatusError
            )
            policyAudit.warnings.forEach { w ->
                Text("⚠ $w", style = MaterialTheme.typography.labelSmall, color = StatusError)
            }
            policyAudit.suggestions.forEach { s ->
                Text("• $s", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }

    // 3. Recent Video Comments Lookup
    HubSectionCard {
        Text("Video Comments (Data API v3)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = videoId,
                onValueChange = { videoId = it },
                label = { Text("YouTube Video ID") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onFetchComments(videoId) },
                enabled = videoId.isNotBlank() && !isBusy,
                modifier = Modifier.height(56.dp)
            ) { Text("Fetch") }
        }
        comments.take(5).forEach { c ->
            Spacer(modifier = Modifier.height(4.dp))
            Text("${c.authorName} (👍${c.likeCount}): ${c.text.take(140)}", style = MaterialTheme.typography.labelSmall, color = colors.onSurface)
        }
    }

    // 4. Content Calendar
    HubSectionCard {
        Text("Content Calendar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = calTitle,
                onValueChange = { calTitle = it },
                label = { Text("Topic / title") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = calDate,
                onValueChange = { calDate = it },
                label = { Text("Date") },
                singleLine = true,
                modifier = Modifier.weight(0.65f)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = {
                if (calTitle.isNotBlank()) {
                    onAddCalendarItem(calTitle.trim(), calDate.trim())
                    calTitle = ""
                }
            },
            enabled = calTitle.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) { Text("Add to Calendar") }
        calendarItems.take(8).forEach { item ->
            Text("• [${item.targetDateIso}] ${item.title} (${item.status})", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }

    // 5. All 17 Specialist Agents
    HubSectionCard {
        Text("Department Specialist Roster (17)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        YouTubeSpecialistAgent.entries.forEach { agent ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = colors.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(
                        "${agent.displayName}" + if (agent.requiresOAuth) " • OAuth" else "",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                    Text(agent.responsibility, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}
