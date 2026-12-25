package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.memory.sdcard.ConversationRecord
import com.example.memory.sdcard.MemorySearchResult
import com.example.memory.sdcard.SdBackupMetadata
import com.example.memory.sdcard.SdCardStatus
import com.example.memory.sdcard.SdMemoryStats
import com.example.memory.sdcard.StoredMessageRecord
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SdMemoryTabContent(
    status: SdCardStatus,
    stats: SdMemoryStats,
    conversations: List<ConversationRecord>,
    searchResult: MemorySearchResult?,
    backups: List<SdBackupMetadata>,
    alertBanner: String?,
    selectedConvId: String?,
    selectedConvMessages: List<StoredMessageRecord>,
    onPickSdFolder: () -> Unit,
    onRefreshStatus: () -> Unit,
    onSyncQueue: () -> Unit,
    onVerifyIntegrity: () -> Unit,
    onCompressOld: () -> Unit,
    onBackupNow: () -> Unit,
    onRestoreBackup: () -> Unit,
    onExportJson: () -> Unit,
    onSearchOffline: (String, String?, String?, String?) -> Unit,
    onSelectConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var searchQuery by remember { mutableStateOf("") }
    var projectFilter by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf("") }
    var endDate by remember { mutableStateOf("") }
    var confirmDeleteConvId by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Alert banner for offline queue / auto-sync / low space
        if (!alertBanner.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (status.isWritable) StatusGreen.copy(alpha = 0.14f) else StatusAmber.copy(alpha = 0.18f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        if (status.isWritable) StatusGreen.copy(alpha = 0.5f) else StatusAmber.copy(alpha = 0.6f),
                        RoundedCornerShape(14.dp)
                    )
                    .testTag("sd_memory_alert_banner")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (status.isWritable) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = if (status.isWritable) StatusGreen else StatusAmber,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = alertBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface
                    )
                }
            }
        }

        // 1. SD Card Status & SAF Authorization Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                .testTag("sd_memory_status_card")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SdStorage,
                            contentDescription = "SD card storage",
                            tint = if (status.isWritable) StatusGreen else colors.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "SD Card Permanent Memory",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface
                            )
                            Text(
                                text = "Zero-Cloud • Local SQLite + FTS4 • AES-256-GCM",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = (if (status.isWritable) StatusGreen else StatusAmber).copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = if (status.isWritable) "ACTIVE" else if (status.physicalSdDetected) "SETUP" else "NO SD",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (status.isWritable) StatusGreen else StatusAmber,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Text(
                    text = status.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SdInfoChip(
                        label = if (status.physicalSdDetected) "SD: ${status.physicalSdLabel}" else "SD: Not detected",
                        tint = if (status.physicalSdDetected) StatusGreen else StatusAmber
                    )
                    SdInfoChip(
                        label = if (status.folderStructureVerified) "8/8 Folders Verified" else "Folders Pending",
                        tint = if (status.folderStructureVerified) StatusGreen else colors.onSurfaceVariant
                    )
                    SdInfoChip(
                        label = if (status.authorizedTreeUri.isNotBlank()) "SAF URI Authorized" else "SAF Not Picked",
                        tint = if (status.authorizedTreeUri.isNotBlank()) colors.primary else StatusAmber
                    )
                    if (status.lowSpaceWarning) {
                        SdInfoChip(label = "LOW SPACE WARNING", tint = StatusError)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onPickSdFolder,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("sd_pick_folder_button")
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Select SD Folder", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onRefreshStatus,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("sd_refresh_status_button")
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = "Refresh SD status", modifier = Modifier.size(18.dp))
                    }
                }

                Text(
                    text = "Note: On Android 15 SAF, SQLite + FTS4 runs on app-local POSIX storage and mirrors snapshots + encrypted .msg.enc archives onto MayaMemory/ on your SD card.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
            }
        }

        // 2. Storage & Integrity Telemetry Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                .testTag("sd_memory_stats_card")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Storage & Archive Stats",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SdStatTile("Conversations", stats.totalConversations.toString(), Modifier.weight(1f))
                    SdStatTile("Messages", stats.totalMessages.toString(), Modifier.weight(1f))
                    SdStatTile(
                        "Queued Offline",
                        stats.queuedOfflineCount.toString(),
                        Modifier.weight(1f),
                        accent = if (stats.queuedOfflineCount > 0) StatusAmber else StatusGreen
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SdStatTile("SD Free", formatBytes(status.sdFreeBytes), Modifier.weight(1f))
                    SdStatTile("Archive Used", formatBytes(stats.archiveBytesUsed), Modifier.weight(1f))
                    SdStatTile("Dupes Blocked", stats.duplicatesBlocked.toString(), Modifier.weight(1f))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = if (stats.integrityOk) Icons.Rounded.VerifiedUser else Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = if (stats.integrityOk) StatusGreen else StatusError,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Integrity: ${stats.integrityDetail}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "Sync: ${stats.lastSyncTimestamp}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SdActionBtn("Sync Queue", Icons.Rounded.Sync, "sd_sync_queue_button", onSyncQueue)
                    SdActionBtn("Verify Integrity", Icons.Rounded.Security, "sd_verify_integrity_button", onVerifyIntegrity)
                    SdActionBtn("Compress Old", Icons.Rounded.Archive, "sd_compress_old_button", onCompressOld)
                    SdActionBtn("Backup Now", Icons.Rounded.Backup, "sd_backup_now_button", onBackupNow)
                    SdActionBtn("Restore Backup", Icons.Rounded.Restore, "sd_restore_backup_button", onRestoreBackup)
                    SdActionBtn("Export JSON", Icons.Rounded.Download, "sd_export_json_button", onExportJson)
                }

                if (backups.isNotEmpty()) {
                    Text(
                        text = "Latest SD backup: ${backups.first().fileName} (${backups.first().messageCount} msgs • ${formatBytes(backups.first().sizeBytes)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary
                    )
                }
            }
        }

        // 3. Offline Search Console (Separates Verified Originals vs Generated Summaries)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                .testTag("sd_memory_search_card")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Offline Full-Text Search",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search query (e.g. YouTube, last month, GitHub)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sd_search_query_input")
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = projectFilter,
                        onValueChange = { projectFilter = it },
                        label = { Text("Project") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sd_search_project_input")
                    )
                    OutlinedTextField(
                        value = startDate,
                        onValueChange = { startDate = it },
                        label = { Text("From YYYY-MM-DD") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sd_search_from_input")
                    )
                    OutlinedTextField(
                        value = endDate,
                        onValueChange = { endDate = it },
                        label = { Text("To YYYY-MM-DD") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sd_search_to_input")
                    )
                }
                Button(
                    onClick = {
                        onSearchOffline(
                            searchQuery.trim(),
                            projectFilter.trim().ifBlank { null },
                            startDate.trim().ifBlank { null },
                            endDate.trim().ifBlank { null }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("sd_search_offline_button")
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Search Offline")
                }

                if (searchResult != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Mode: ${searchResult.searchMode}${if (searchResult.dateRangeApplied.isNotBlank()) " • ${searchResult.dateRangeApplied}" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )

                    Text(
                        text = "Verified Original Messages (${searchResult.verifiedOriginalMessages.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = StatusGreen
                    )
                    if (searchResult.verifiedOriginalMessages.isEmpty()) {
                        Text(
                            text = "No matching verified original messages found (zero fabricated memory).",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    } else {
                        searchResult.verifiedOriginalMessages.take(10).forEach { hit ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, StatusGreen.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "${hit.message.role} • ${hit.message.dateIso} • #${hit.message.seqOrder} • ${hit.conversationTitle}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StatusGreen,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = hit.message.exactText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurface
                                    )
                                }
                            }
                        }
                    }

                    if (searchResult.generatedSummaries.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Generated Summaries (${searchResult.generatedSummaries.size}) — separate from originals",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = StatusAmber
                        )
                        searchResult.generatedSummaries.forEach { conv ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, StatusAmber.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "SUMMARY • ${conv.title}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StatusAmber,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = conv.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Saved Conversations List (Expandable Original Messages + User-Controlled Delete)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                .testTag("sd_conversations_card")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Saved Conversations (${conversations.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface
                )
                if (conversations.isEmpty()) {
                    Text(
                        text = "Every user & Maya exchange auto-saves here without pressing Save.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                } else {
                    conversations.take(25).forEach { conv ->
                        val isExpanded = conv.conversationId == selectedConvId
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    if (isExpanded) colors.primary else colors.outline.copy(alpha = 0.2f),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { onSelectConversation(conv.conversationId) }
                                .testTag("sd_conv_item_${conv.conversationId}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = conv.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatShortDate(conv.updatedAtMs)} • ${conv.messageCount} msgs" +
                                                (if (conv.projectRef.isNotBlank()) " • ${conv.projectRef}" else "") +
                                                (if (conv.isCompressed) " • GZIP+ENC" else ""),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                    if (confirmDeleteConvId == conv.conversationId) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            TextButton(
                                                onClick = {
                                                    onDeleteConversation(conv.conversationId)
                                                    confirmDeleteConvId = null
                                                },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("sd_confirm_delete_${conv.conversationId}")
                                            ) {
                                                Text("Confirm", color = StatusError)
                                            }
                                            TextButton(
                                                onClick = { confirmDeleteConvId = null },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) {
                                                Text("Cancel")
                                            }
                                        }
                                    } else {
                                        TextButton(
                                            onClick = { confirmDeleteConvId = conv.conversationId },
                                            colors = ButtonDefaults.textButtonColors(contentColor = StatusError),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("sd_delete_conv_${conv.conversationId}")
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete conversation", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }

                                if (isExpanded) {
                                    if (conv.summary.isNotBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = StatusAmber.copy(alpha = 0.12f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Generated Summary: ${conv.summary}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurface,
                                                modifier = Modifier.padding(8.dp)
                                            )
                                        }
                                    }
                                    if (selectedConvMessages.isEmpty()) {
                                        Text(
                                            text = "Loading original messages…",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant
                                        )
                                    } else {
                                        selectedConvMessages.take(20).forEach { msg ->
                                            val isUser = msg.role == "USER"
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(
                                                        color = if (isUser) colors.primary.copy(alpha = 0.08f) else colors.surfaceVariant,
                                                        shape = RoundedCornerShape(8.dp)
                                                    )
                                                    .padding(8.dp)
                                            ) {
                                                Text(
                                                    text = "${msg.role} • #${msg.seqOrder} • ${msg.dateIso} • ${msg.syncStatus}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isUser) colors.primary else StatusGreen,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = msg.exactText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SdInfoChip(label: String, tint: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.14f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SdStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colors.surface,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SdActionBtn(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatShortDate(ms: Long): String =
    runCatching { SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(ms)) }.getOrDefault("")
