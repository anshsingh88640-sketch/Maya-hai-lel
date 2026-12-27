package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StatusGreen
import com.example.youtube.ChannelGrowthInsights
import com.example.youtube.ReadyToUploadItem

/**
 * Clean, dark, minimal Daily YouTube Content Pipeline & "Ready to Upload" Library card.
 *
 * STRICT RULE: Zero YouTube OAuth auto-upload buttons. Videos save directly to
 * `Movies/Maya/YYYY-MM-DD_video.mp4` with one-tap Copy buttons for Title, Description, and Tags.
 */
@Composable
fun DailyYouTubePipelineCard(
    insights: ChannelGrowthInsights?,
    isRunning: Boolean,
    progressPercent: Int,
    stageMessage: String?,
    dailyScheduleEnabled: Boolean,
    readyItems: List<ReadyToUploadItem>,
    onGenerateToday: (format: String, engine: String, language: String, customTopic: String) -> Unit,
    onToggleDailySchedule: (enabled: Boolean, format: String, engine: String, language: String) -> Unit,
    onSelectTitle: (itemId: String, title: String) -> Unit,
    onDeleteItem: (itemId: String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current

    var selectedFormat by remember { mutableStateOf("shorts") }
    var selectedEngine by remember { mutableStateOf("money_printer_turbo") }
    var selectedLanguage by remember { mutableStateOf("hinglish") }
    var customTopic by remember { mutableStateOf("") }
    var showLibrary by remember { mutableStateOf(true) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.primary.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Daily YouTube Content Pipeline",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                    Text(
                        text = "Saves MP4 to Movies/Maya • Manual upload only (no OAuth auto-upload)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
            }

            // 1. Self-Improvement Loop Insights Pill
            if (insights != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceVariant)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "Self-Improvement Insights (${insights.analyzedVideoCount} videos)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = StatusGreen
                    )
                    Text(
                        text = insights.summaryLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface
                    )
                    if (insights.audienceSignals.isNotEmpty()) {
                        Text(
                            text = "Audience signal: \"${insights.audienceSignals.first().take(90)}\"",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 2. Compact Format / Worker Engine / Language selectors
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactChoiceChip(
                    label = "9:16 Shorts",
                    selected = selectedFormat == "shorts",
                    onClick = { selectedFormat = "shorts" },
                    modifier = Modifier.weight(1f).testTag("pipeline_format_shorts")
                )
                CompactChoiceChip(
                    label = "16:9 Long",
                    selected = selectedFormat == "long",
                    onClick = { selectedFormat = "long" },
                    modifier = Modifier.weight(1f).testTag("pipeline_format_long")
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "money_printer_turbo" to "MoneyPrinter",
                    "short_gpt" to "ShortGPT",
                    "clips_studio" to "clips-studio"
                ).forEach { (id, label) ->
                    CompactChoiceChip(
                        label = label,
                        selected = selectedEngine == id,
                        onClick = { selectedEngine = id },
                        modifier = Modifier.weight(1f).testTag("pipeline_engine_$id")
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("hinglish" to "Hinglish", "hindi" to "Hindi", "english" to "English").forEach { (id, label) ->
                    CompactChoiceChip(
                        label = label,
                        selected = selectedLanguage == id,
                        onClick = { selectedLanguage = id },
                        modifier = Modifier.weight(1f).testTag("pipeline_lang_$id")
                    )
                }
            }

            OutlinedTextField(
                value = customTopic,
                onValueChange = { customTopic = it },
                label = { Text("Optional Topic (blank = auto-pick fresh angle)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pipeline_custom_topic_input")
            )

            // 3. Primary "Generate Today's Video" Trigger
            Button(
                onClick = {
                    onGenerateToday(selectedFormat, selectedEngine, selectedLanguage, customTopic)
                },
                enabled = !isRunning,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("generate_today_video_button")
            ) {
                Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isRunning) "Pipeline Running ($progressPercent%)…" else "Generate Today's Video",
                    fontWeight = FontWeight.SemiBold
                )
            }

            // 4. Clean Live Progress Bar & Stage Label
            if (isRunning || !stageMessage.isNullOrBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isRunning || progressPercent in 1..99) {
                        LinearProgressIndicator(
                            progress = { (progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .testTag("pipeline_progress_bar")
                        )
                    }
                    if (!stageMessage.isNullOrBlank()) {
                        Text(
                            text = stageMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (stageMessage.contains("✓")) StatusGreen else colors.onSurfaceVariant,
                            modifier = Modifier.testTag("pipeline_stage_text")
                        )
                    }
                }
            }

            // 5. Scheduled Daily Background Trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Daily Auto-Run (24h)", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    Text(
                        "Runs analytics → script → Colab render → Gallery save",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
                Switch(
                    checked = dailyScheduleEnabled,
                    onCheckedChange = { enabled ->
                        onToggleDailySchedule(enabled, selectedFormat, selectedEngine, selectedLanguage)
                    },
                    modifier = Modifier.testTag("daily_pipeline_schedule_switch")
                )
            }

            // 6. Ready to Upload Library (one-tap Copy buttons for Title, Description, Tags)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceVariant)
                    .clickable { showLibrary = !showLibrary }
                    .padding(horizontal = 12.dp)
                    .testTag("toggle_ready_to_upload_library"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Ready to Upload (${readyItems.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                }
                Icon(
                    imageVector = if (showLibrary) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (showLibrary) "Collapse library" else "Expand library",
                    tint = colors.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = showLibrary) {
                if (readyItems.isEmpty()) {
                    Text(
                        text = "No daily packages yet. Tap \"Generate Today's Video\" to create a monetization-safe script, metadata, and MP4 saved to Movies/Maya/.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        readyItems.take(6).forEach { item ->
                            ReadyToUploadItemCard(
                                item = item,
                                onSelectTitle = { onSelectTitle(item.id, it) },
                                onCopy = { label, text -> copyToClipboard(context, label, text) },
                                onDelete = { onDeleteItem(item.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadyToUploadItemCard(
    item: ReadyToUploadItem,
    onSelectTitle: (String) -> Unit,
    onCopy: (label: String, text: String) -> Unit,
    onDelete: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceVariant)
            .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${item.dateIso} • ${if (item.status == "READY_TO_UPLOAD") "Saved in Gallery" else "Plan Ready"}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.status == "READY_TO_UPLOAD") StatusGreen else colors.primary
                )
                Text(
                    text = item.relativePath,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_ready_item_${item.id}")
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete ready to upload item",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 3 Clickable Title Options
        Text("Pick Title Option (3):", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        item.titleOptions.forEach { option ->
            val selected = option == item.selectedTitle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) colors.primary.copy(alpha = 0.16f) else colors.surface)
                    .border(
                        width = 1.dp,
                        color = if (selected) colors.primary else colors.outline.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable { onSelectTitle(option) }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selected) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = option,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // One-tap Copy buttons for Title, Description, Tags
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CopyMetaButton(
                label = "Copy Title",
                onClick = { onCopy("Title", item.selectedTitle) },
                modifier = Modifier.weight(1f).testTag("copy_title_${item.id}")
            )
            CopyMetaButton(
                label = "Copy Desc",
                onClick = { onCopy("Description", item.description) },
                modifier = Modifier.weight(1f).testTag("copy_desc_${item.id}")
            )
            CopyMetaButton(
                label = "Copy Tags",
                onClick = { onCopy("Tags", item.formattedTagsForCopy()) },
                modifier = Modifier.weight(1f).testTag("copy_tags_${item.id}")
            )
        }
    }
}

@Composable
private fun CopyMetaButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.height(48.dp)
    ) {
        Icon(Icons.Rounded.ContentCopy, contentDescription = label, modifier = Modifier.size(14.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun CompactChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.primary.copy(alpha = 0.18f) else colors.surfaceVariant)
            .border(
                width = 1.dp,
                color = if (selected) colors.primary else colors.outline.copy(alpha = 0.25f),
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied ✓", Toast.LENGTH_SHORT).show()
}
