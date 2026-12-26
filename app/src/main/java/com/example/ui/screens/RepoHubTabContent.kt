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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import com.example.github.GitHubArtifactInfo
import com.example.github.GitHubSearchRepoItem
import com.example.github.GitHubWorkflowInfo
import com.example.github.GitHubWorkflowRunInfo
import com.example.github.RepoDeepAnalysisReport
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
    onCreateSelfUpgradePlan: (String) -> Unit,
    searchResults: List<GitHubSearchRepoItem> = emptyList(),
    deepAnalysis: RepoDeepAnalysisReport? = null,
    workflows: List<GitHubWorkflowInfo> = emptyList(),
    workflowRuns: List<GitHubWorkflowRunInfo> = emptyList(),
    runArtifacts: List<GitHubArtifactInfo> = emptyList(),
    onSearchRepos: (String) -> Unit = {},
    onDeepAnalyzeRepo: (String) -> Unit = {},
    onLoadActionsInfo: (String) -> Unit = {},
    onLoadRunArtifacts: (String, Long) -> Unit = { _, _ -> },
    onRerunFailedJobs: (String, Long) -> Unit = { _, _ -> },
    onAbsorbRepo: (String) -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    var repoUrl by remember { mutableStateOf("") }
    var absorbUrl by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var actionsRepo by remember { mutableStateOf("") }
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
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onInspectRepoUrl(repoUrl); repoUrl = "" },
                enabled = repoUrl.startsWith("https://github.com/") && !isBusy,
                modifier = Modifier.weight(1f).height(48.dp).testTag("repo_inspect_button")
            ) {
                Text(if (isBusy) "Working…" else "Inspect")
            }
            OutlinedButton(
                onClick = { onDeepAnalyzeRepo(repoUrl) },
                enabled = repoUrl.contains("/") && !isBusy,
                modifier = Modifier.weight(1f).height(48.dp).testTag("repo_deep_audit_button")
            ) { Text("Deep Audit") }
        }
        if (deepAnalysis != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "Audit: ${deepAnalysis.fullName} (${deepAnalysis.language} • ${deepAnalysis.license}) • ${if (deepAnalysis.safeToStage) "Safe to Stage ✓" else "Review Risk ⚠"}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (deepAnalysis.safeToStage) StatusGreen else StatusError
            )
            Text(deepAnalysis.androidCompatibility, style = MaterialTheme.typography.labelSmall, color = colors.onSurface)
            if (deepAnalysis.detectedDependencies.isNotEmpty()) {
                Text("Deps: ${deepAnalysis.detectedDependencies.take(8).joinToString()}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            if (deepAnalysis.securityFindings.isNotEmpty()) {
                Text("Security: ${deepAnalysis.securityFindings.joinToString(" | ")}", style = MaterialTheme.typography.labelSmall, color = StatusAmber)
            }
        }
    }

    HubSectionCard {
        Text("Absorb Full GitHub Repo (Code + Features)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text("Paste a repo link. Maya clones the full repo into workspace, scans every text file, detects features, checks unsafe scripts, and saves it as a skill.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = absorbUrl,
            onValueChange = { absorbUrl = it },
            label = { Text("Repo link to absorb") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("repo_absorb_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { onAbsorbRepo(absorbUrl); absorbUrl = "" },
            enabled = absorbUrl.contains("/") && !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("repo_absorb_button")
        ) {
            Text(if (isBusy) "Absorbing…" else "Absorb Full Code & Features")
        }
    }

    // Part 5: Dynamic GitHub Search
    HubSectionCard {
        Text("GitHub Ecosystem Search", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search repos (e.g., kotlin ai agent)") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onSearchRepos(searchQuery) },
                enabled = searchQuery.isNotBlank() && !isBusy,
                modifier = Modifier.height(56.dp)
            ) { Text("Find") }
        }
        searchResults.take(5).forEach { item ->
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text("${item.fullName} (★${item.stars} • ${item.language})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                Text(item.description.take(110), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { onDeepAnalyzeRepo(item.fullName) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Deep Audit") }
                    OutlinedButton(onClick = { onInspectRepoUrl(item.url) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Evaluate") }
                }
            }
        }
    }

    // Part 6: GitHub Actions Resource Manager
    HubSectionCard {
        Text("GitHub Actions Resource Manager", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text("Optional cloud builds & tests (phone remains primary). Monitor workflows, runs, artifacts & retry failed jobs.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = actionsRepo,
                onValueChange = { actionsRepo = it },
                label = { Text("owner/repo (blank = default)") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onLoadActionsInfo(actionsRepo) },
                enabled = !isBusy,
                modifier = Modifier.height(56.dp)
            ) { Text("Load") }
        }
        if (workflows.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text("Workflows: ${workflows.joinToString { "${it.name} (${it.state})" }}", style = MaterialTheme.typography.labelSmall, color = colors.primary)
        }
        workflowRuns.take(4).forEach { run ->
            Spacer(modifier = Modifier.height(4.dp))
            Text("#${run.id} ${run.name} [${run.status}/${run.conclusion}] (${run.branch})", style = MaterialTheme.typography.labelSmall, color = colors.onSurface)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onLoadRunArtifacts(actionsRepo, run.id) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Artifacts") }
                if (run.conclusion == "failure") {
                    OutlinedButton(onClick = { onRerunFailedJobs(actionsRepo, run.id) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Retry Failed") }
                }
            }
        }
        if (runArtifacts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text("Artifacts: ${runArtifacts.joinToString { "${it.name} (${it.sizeBytes / 1024}KB)" }}", style = MaterialTheme.typography.labelSmall, color = StatusGreen)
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
