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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.repos.EvaluatedRepository
import com.example.repos.SelfUpgradePlan
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen

@Composable
fun RepoHubTabContent(
    repositories: List<EvaluatedRepository>,
    upgradePlans: List<SelfUpgradePlan>,
    isBusy: Boolean,
    onInspectRepoUrl: (String) -> Unit,
    onRequestIntegration: (String) -> Unit,
    onToggleDisable: (String) -> Unit,
    onRemoveRepo: (String) -> Unit,
    onCreateSelfUpgradePlan: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var repoUrl by remember { mutableStateOf("") }
    var upgradeFeature by remember { mutableStateOf("") }

    HubSectionCard {
        Text("GitHub Repository & Skill Hub", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text("Inspects public metadata, language, license & runtime safety. External code is never merged blindly into the APK.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = repoUrl,
            onValueChange = { repoUrl = it },
            label = { Text("https://github.com/owner/repo") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("repo_url_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { onInspectRepoUrl(repoUrl); repoUrl = "" },
            enabled = repoUrl.startsWith("https://github.com/") && !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("repo_inspect_button")
        ) {
            Text(if (isBusy) "Inspecting…" else "Inspect Repository")
        }
    }

    HubSectionCard {
        Text("Controlled Self-Upgrade Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text("Generates feature-branch → review → test → APK build → approval-before-merge plans. Never overwrites main directly.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = upgradeFeature,
            onValueChange = { upgradeFeature = it },
            label = { Text("Describe upgrade (e.g., Add PDF table parser)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = { onCreateSelfUpgradePlan(upgradeFeature); upgradeFeature = "" },
            enabled = upgradeFeature.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) { Text("Create Feature-Branch Plan") }
        upgradePlans.take(2).forEach { plan ->
            Spacer(modifier = Modifier.height(6.dp))
            Text("Branch: ${plan.featureBranch} (${plan.status})", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = StatusAmber)
            plan.steps.forEach { step ->
                Text(step, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }

    repositories.forEach { repo ->
        val statusColor = when (repo.status) {
            "REGISTERED" -> StatusGreen
            "PENDING_APPROVAL" -> StatusAmber
            "DISABLED" -> StatusError
            else -> colors.primary
        }
        HubSectionCard {
            Text(repo.fullName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(
                "${repo.targetRuntime.label} • ${repo.primaryLanguage} • ${repo.licenseName} • ${repo.status}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = statusColor
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(repo.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            Text("Risk: ${repo.riskSummary}", style = MaterialTheme.typography.labelSmall, color = StatusAmber)
            Text(repo.integrationNotes, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { onRequestIntegration(repo.id) },
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Approve Plan") }
                OutlinedButton(onClick = { onToggleDisable(repo.id) }, modifier = Modifier.height(48.dp)) {
                    Text(if (repo.status == "DISABLED") "Enable" else "Disable")
                }
                OutlinedButton(onClick = { onRemoveRepo(repo.id) }, modifier = Modifier.height(48.dp)) { Text("Del") }
            }
        }
    }
}
