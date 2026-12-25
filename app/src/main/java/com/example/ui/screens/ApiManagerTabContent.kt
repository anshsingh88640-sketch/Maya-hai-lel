package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.example.ai.AiProviderKind
import com.example.ai.ApiHealthTracker
import com.example.ai.NetworkUsageSnapshot
import com.example.integrations.ApiIntegrationManager
import com.example.integrations.IntegrationHealthStatus
import com.example.integrations.ManagedIntegration
import com.example.integrations.YouTubeSetupWizardState
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import java.util.Locale

@Composable
fun ApiManagerTabContent(
    integrations: List<ManagedIntegration>,
    youtubeWizard: YouTubeSetupWizardState,
    isBusy: Boolean,
    onTestIntegration: (String) -> Unit,
    onToggleIntegration: (String, Boolean) -> Unit,
    onDisconnectIntegration: (String) -> Unit,
    onRemoveOptional: (String) -> Unit,
    onRestoreRemoved: () -> Unit,
    onOpenOfficialGoogleUrl: (String) -> Unit,
    onSaveYouTubeCredentials: (String, String, String) -> Unit,
    networkUsage: NetworkUsageSnapshot? = null,
    onSetProviderModelOverride: (AiProviderKind, String) -> Unit = { _, _ -> },
    onSaveYouTubeClientSecret: (String) -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    var showDiscovery by remember { mutableStateOf(false) }
    var showYouTubeWizard by remember { mutableStateOf(false) }
    var ytClientId by remember { mutableStateOf("") }
    var ytClientSecret by remember { mutableStateOf("") }
    var ytAccessToken by remember { mutableStateOf("") }
    var ytApiKey by remember { mutableStateOf("") }

    val connectedCount = integrations.count {
        it.status == IntegrationHealthStatus.CONNECTED || it.status == IntegrationHealthStatus.READY_LOCAL
    }

    HubSectionCard {
        Text("API Manager & Health", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "$connectedCount / ${integrations.size} active or ready locally • Keys encrypted via Android Keystore / EncryptedSharedPreferences",
            style = MaterialTheme.typography.labelSmall,
            color = StatusGreen
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { showYouTubeWizard = !showYouTubeWizard },
                modifier = Modifier.weight(1f).height(48.dp).testTag("api_youtube_wizard_toggle")
            ) {
                Text(if (showYouTubeWizard) "Hide YouTube" else "YouTube Setup")
            }
            OutlinedButton(
                onClick = { showDiscovery = !showDiscovery },
                modifier = Modifier.weight(1f).height(48.dp).testTag("api_discovery_toggle")
            ) {
                Text(if (showDiscovery) "Hide Catalog" else "Discover APIs")
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = onRestoreRemoved,
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            Text("Restore Removed Optional Integrations")
        }
    }

    // Part 4: Live Provider Usage, 429 Detection & Manual Model Selection
    if (networkUsage != null) {
        HubSectionCard {
            Text("AI Router Health & Model Selection", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(
                "Today: ${networkUsage.todayRequests} reqs • Month: ${networkUsage.monthRequests} reqs (${String.format(Locale.US, "%.1f KB", networkUsage.monthBytes / 1024.0)})",
                style = MaterialTheme.typography.labelSmall,
                color = colors.primary
            )
            Spacer(modifier = Modifier.height(6.dp))
            AiProviderKind.entries.forEach { kind ->
                val stat = networkUsage.providers.find { it.providerKey == kind.name }
                val models = ApiHealthTracker.RECOMMENDED_MODELS[kind.name].orEmpty()
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(
                        "${kind.displayName}: ${stat?.totalRequests ?: 0} req • ${stat?.rateLimitHits ?: 0} 429s • ${stat?.avgLatencyMs ?: 0}ms avg",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if ((stat?.rateLimitHits ?: 0) > 0) StatusAmber else colors.onSurface
                    )
                    if (models.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            models.forEach { modelId ->
                                OutlinedButton(
                                    onClick = { onSetProviderModelOverride(kind, modelId) },
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text(modelId.substringAfterLast("/").take(22), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Optional YouTube OAuth 2.0 Setup Wizard
    AnimatedVisibility(visible = showYouTubeWizard) {
        HubSectionCard {
            Text("Optional YouTube Connection Wizard", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Data API v3: ${youtubeWizard.dataApiStatus.label} • Analytics API: ${youtubeWizard.analyticsApiStatus.label}",
                style = MaterialTheme.typography.labelSmall,
                color = if (youtubeWizard.dataApiStatus == IntegrationHealthStatus.CONNECTED) StatusGreen else StatusAmber
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(youtubeWizard.lastWizardNote, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Google requires manual sign-in & OAuth consent for private channel analytics or uploads. Maya never fakes a connected status.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { onOpenOfficialGoogleUrl(ApiIntegrationManager.GOOGLE_CLOUD_CONSOLE_URL) },
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Data API") }
                OutlinedButton(
                    onClick = { onOpenOfficialGoogleUrl(ApiIntegrationManager.GOOGLE_YT_ANALYTICS_API_URL) },
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Analytics") }
                OutlinedButton(
                    onClick = { onOpenOfficialGoogleUrl(ApiIntegrationManager.GOOGLE_OAUTH_CONSENT_URL) },
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("OAuth") }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = ytClientId,
                onValueChange = { ytClientId = it },
                label = { Text("OAuth Client ID (encrypted)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = ytClientSecret,
                onValueChange = { ytClientSecret = it },
                label = { Text("OAuth Client Secret (optional, encrypted)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = ytAccessToken,
                onValueChange = { ytAccessToken = it },
                label = { Text("OAuth Access Token (optional, encrypted)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = ytApiKey,
                onValueChange = { ytApiKey = it },
                label = { Text("YouTube Public API Key (optional, encrypted)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onSaveYouTubeCredentials(ytClientId, ytAccessToken, ytApiKey)
                        if (ytClientSecret.isNotBlank()) onSaveYouTubeClientSecret(ytClientSecret)
                        ytClientId = ""; ytClientSecret = ""; ytAccessToken = ""; ytApiKey = ""
                    },
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Save Encrypted") }
                OutlinedButton(
                    onClick = { onTestIntegration("youtube_data") },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Test Connection") }
            }
        }
    }

    // Vetted Public API Discovery Catalog
    AnimatedVisibility(visible = showDiscovery) {
        HubSectionCard {
            Text("Trusted Public API Discovery", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(4.dp))
            ApiIntegrationManager.trustedDiscoveryCatalog.forEach { api ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text(
                        "${api.name} (${api.authType.label})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (api.vettedSafe) colors.onSurface else StatusError
                    )
                    Text(
                        "${api.provider} • ${api.licenseNote} • ${api.freeTierSummary}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (api.vettedSafe) colors.onSurfaceVariant else StatusError
                    )
                    if (api.warningNote.isNotBlank()) {
                        Text(api.warningNote, style = MaterialTheme.typography.labelSmall, color = StatusError)
                    }
                }
            }
        }
    }

    // Managed Integrations List
    integrations.forEach { item ->
        val statusColor = when (item.status) {
            IntegrationHealthStatus.CONNECTED, IntegrationHealthStatus.READY_LOCAL -> StatusGreen
            IntegrationHealthStatus.NOT_CONFIGURED, IntegrationHealthStatus.RATE_LIMITED -> StatusAmber
            IntegrationHealthStatus.AUTH_FAILED, IntegrationHealthStatus.OFFLINE_ERROR -> StatusError
            IntegrationHealthStatus.DISABLED -> colors.onSurfaceVariant
        }
        HubSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text("${item.provider} • ${item.category} • ${item.authType.label}", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
                Switch(
                    checked = item.enabled,
                    onCheckedChange = { onToggleIntegration(item.id, it) }
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Status: ${item.status.label} • Quota: ${item.quotaStatus}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = statusColor
            )
            Text("Limits: ${item.rateLimitNote} • License: ${item.licenseNote}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            if (item.lastError.isNotBlank()) {
                Text("Error: ${item.lastError}", style = MaterialTheme.typography.labelSmall, color = StatusError)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { onTestIntegration(item.id) },
                    enabled = !isBusy && item.enabled,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Test") }
                OutlinedButton(
                    onClick = { onDisconnectIntegration(item.id) },
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Disconnect") }
                if (item.isOptional) {
                    Spacer(modifier = Modifier.width(2.dp))
                    OutlinedButton(
                        onClick = { onRemoveOptional(item.id) },
                        modifier = Modifier.height(48.dp)
                    ) { Text("Remove") }
                }
            }
        }
    }
}
