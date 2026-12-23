package com.example.ui.screens

import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LineWeight
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engines.StudyRevisionQuestion
import com.example.engines.StudyTeacherEngine
import com.example.model.WhiteboardDrawCommand
import com.example.model.WhiteboardNote
import com.example.model.WhiteboardStroke
import com.example.ui.MayaUiControlState
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElectricPurpleSoft
import com.example.ui.theme.MidnightIndigoCard
import com.example.ui.theme.MidnightIndigoDeep
import com.example.ui.theme.MidnightIndigoElevated
import com.example.ui.theme.MidnightIndigoMid
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanSoft
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusGreen
import com.example.ui.theme.StatusRose
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class StudyTeacherUiState(
    val selectedPhotos: List<Uri> = emptyList(),
    val isAnalyzingPhotos: Boolean = false,
    val activeTopicTitle: String = "",
    val statusMessage: String? = null,
    // Interactive 3-5 Question Voice Q&A Revision Mode
    val isRevisionActive: Boolean = false,
    val revisionQuestions: List<StudyRevisionQuestion> = emptyList(),
    val currentQuestionIndex: Int = 0,
    val correctCount: Int = 0,
    val lastEvaluationFeedback: String? = null
) {
    val maxReached: Boolean get() = selectedPhotos.size >= StudyTeacherEngine.MAX_STUDY_PHOTOS
    val remainingSlots: Int get() = (StudyTeacherEngine.MAX_STUDY_PHOTOS - selectedPhotos.size).coerceAtLeast(0)
    val currentQuestion: StudyRevisionQuestion? get() = revisionQuestions.getOrNull(currentQuestionIndex)
}

/**
 * ENGINE 3 + 15-PHOTO STUDY TEACHER (`WhiteboardOverlayScreen`):
 * - Dynamic Interactive Whiteboard for any topic.
 * - **15-Photo Study Teacher**: Clean "Add Study Photos (Max 15)" picker enforcing a strict
 *   1..15 photo limit (`15/15 Max` auto-blocked once full), Gemini Multimodal explanation + live
 *   Whiteboard diagrams, and an automatic 3 to 5 question interactive Voice/Text Q&A Revision Quiz!
 */
@Composable
fun WhiteboardOverlayScreen(
    uiState: MayaUiControlState,
    studyState: StudyTeacherUiState,
    notes: List<WhiteboardNote>,
    drawCommands: List<WhiteboardDrawCommand>,
    onAddStudyPhotos: () -> Unit,
    onRemoveStudyPhoto: (Uri) -> Unit,
    onClearStudyPhotos: () -> Unit,
    onTeachSelectedPhotos: () -> Unit,
    onSkipRevisionQuestion: () -> Unit,
    onEndRevisionMode: () -> Unit,
    onAddStroke: (WhiteboardStroke) -> Unit,
    onSelectInk: (Long) -> Unit,
    onToggleEraser: () -> Unit,
    onCycleStrokeWidth: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onQueryChange: (String) -> Unit,
    onAskMaya: () -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val activePoints = remember { mutableStateListOf<Pair<Float, Float>>() }
    var showNotesDrawer by remember { mutableStateOf(true) }

    val inkPalette = remember {
        listOf(
            0xFF00E5FFL,
            0xFF7C4DFFL,
            0xFFFF4081L,
            0xFF00E676L,
            0xFFF2F8FFL
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(MidnightIndigoDeep, MidnightIndigoMid))
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(14.dp)
            .testTag("whiteboard_fullscreen")
    ) {
        // Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(MidnightIndigoCard)
                .border(1.dp, ElectricPurple, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Rounded.School,
                    contentDescription = null,
                    tint = ElectricPurple,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "MAYA STUDY TEACHER & WHITEBOARD",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Add up to 15 study photos • Live diagrams & Voice Q&A Revision",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { showNotesDrawer = !showNotesDrawer },
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("whiteboard_toggle_notes")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "Toggle Maya AI Notes",
                        tint = if (showNotesDrawer) NeonCyan else TextMuted
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("whiteboard_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_close_modal),
                        tint = TextPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // ==================== 15-PHOTO STUDY TEACHER BAR ====================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MidnightIndigoCard)
                .border(
                    1.dp,
                    if (studyState.maxReached) StatusAmber else NeonCyanSoft,
                    RoundedCornerShape(16.dp)
                )
                .padding(10.dp)
                .testTag("study_photo_teacher_bar")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onAddStudyPhotos,
                    enabled = !studyState.maxReached && !studyState.isAnalyzingPhotos,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("add_study_photos_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddPhotoAlternate,
                        contentDescription = null,
                        tint = if (studyState.maxReached) StatusAmber else NeonCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (studyState.maxReached) {
                            "15/15 Max Selected"
                        } else {
                            "Add Study Photos (${studyState.selectedPhotos.size}/15)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (studyState.maxReached) StatusAmber else NeonCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (studyState.selectedPhotos.isNotEmpty()) {
                    Button(
                        onClick = onTeachSelectedPhotos,
                        enabled = !studyState.isAnalyzingPhotos,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricPurple,
                            contentColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("teach_study_photos_button")
                    ) {
                        if (studyState.isAnalyzingPhotos) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = NeonCyan
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Teaching…", style = MaterialTheme.typography.labelMedium)
                        } else {
                            Text(
                                text = "Teach (${studyState.selectedPhotos.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (studyState.selectedPhotos.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(studyState.selectedPhotos) { idx, uri ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MidnightIndigoElevated)
                                    .border(1.dp, ElectricPurpleSoft, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Page ${idx + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyan
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove page ${idx + 1}",
                                    tint = StatusRose,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onRemoveStudyPhoto(uri) }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusRose,
                        modifier = Modifier
                            .clickable(onClick = onClearStudyPhotos)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            if (!studyState.statusMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = studyState.statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusGreen,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // ==================== ACTIVE VOICE Q&A REVISION QUIZ CARD ====================
        if (studyState.isRevisionActive && studyState.currentQuestion != null) {
            val activeQ = studyState.currentQuestion!!
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(ElectricPurple.copy(alpha = 0.22f))
                    .border(1.dp, NeonCyan, RoundedCornerShape(16.dp))
                    .padding(10.dp)
                    .testTag("study_revision_qa_card")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Quiz, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Voice Q&A Revision • Q${studyState.currentQuestionIndex + 1}/${studyState.revisionQuestions.size} (Score ${studyState.correctCount})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeonCyan
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Skip",
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusAmber,
                            modifier = Modifier.clickable(onClick = onSkipRevisionQuestion)
                        )
                        Text(
                            text = "Finish",
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusRose,
                            modifier = Modifier.clickable(onClick = onEndRevisionMode)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = activeQ.question,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                if (!studyState.lastEvaluationFeedback.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = studyState.lastEvaluationFeedback,
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusGreen
                    )
                }
                Text(
                    text = "Speak your answer to Maya or type it below!",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Interactive Neon Drawing Canvas + Gemini Live Vector Commands
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF0A0D20))
                .border(1.dp, ElectricPurpleSoft, RoundedCornerShape(20.dp))
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(uiState.selectedInkArgb, uiState.strokeWidth, uiState.isEraserMode) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                activePoints.clear()
                                activePoints.add(offset.x to offset.y)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                activePoints.add(change.position.x to change.position.y)
                            },
                            onDragEnd = {
                                if (activePoints.size >= 2) {
                                    val color = if (uiState.isEraserMode) 0xFF0A0D20L else uiState.selectedInkArgb
                                    val width = if (uiState.isEraserMode) uiState.strokeWidth * 3.2f else uiState.strokeWidth
                                    onAddStroke(
                                        WhiteboardStroke(
                                            points = activePoints.toList(),
                                            colorArgb = color,
                                            strokeWidth = width
                                        )
                                    )
                                }
                                activePoints.clear()
                            },
                            onDragCancel = { activePoints.clear() }
                        )
                    }
                    .testTag("whiteboard_canvas")
            ) {
                val spacing = 26.dp.toPx()
                var gx = spacing
                while (gx < size.width) {
                    var gy = spacing
                    while (gy < size.height) {
                        drawCircle(
                            color = Color(0x2800E5FF),
                            radius = 1.2.dp.toPx(),
                            center = Offset(gx, gy)
                        )
                        gy += spacing
                    }
                    gx += spacing
                }

                drawCommands.forEach { cmd ->
                    when (cmd) {
                        is WhiteboardDrawCommand.DrawDiagram -> renderDiagramCommand(cmd)
                        is WhiteboardDrawCommand.DrawArrow -> renderArrowCommand(cmd)
                        is WhiteboardDrawCommand.DrawFormula -> renderFormulaCommand(cmd)
                        is WhiteboardDrawCommand.HighlightBox -> renderHighlightBoxCommand(cmd)
                        else -> Unit
                    }
                }

                uiState.whiteboardStrokes.forEach { stroke ->
                    drawFreehandPath(stroke.points, Color(stroke.colorArgb), stroke.strokeWidth)
                }

                if (activePoints.size >= 2) {
                    val liveColor = if (uiState.isEraserMode) Color(0xFF0A0D20) else Color(uiState.selectedInkArgb)
                    val liveWidth = if (uiState.isEraserMode) uiState.strokeWidth * 3.2f else uiState.strokeWidth
                    drawFreehandPath(activePoints, liveColor, liveWidth)
                }
            }

            // Collapsible Maya AI Live Step-by-Step Notes Panel
            if (showNotesDrawer && notes.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .heightIn(max = 165.dp)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MidnightIndigoElevated)
                        .border(1.dp, NeonCyanSoft, RoundedCornerShape(14.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(notes, key = { it.id }) { note ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MidnightIndigoCard)
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = note.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonCyan
                                )
                                Text(
                                    text = note.timestamp,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = note.body,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Drawing Tools Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MidnightIndigoCard)
                .border(1.dp, ElectricPurpleSoft, RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                inkPalette.forEach { argb ->
                    val isSelected = !uiState.isEraserMode && uiState.selectedInkArgb == argb
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) Color.White else Color.Transparent,
                                shape = CircleShape
                            )
                            .clickable { onSelectInk(argb) }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleEraser, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Brush,
                        contentDescription = "Toggle Eraser",
                        tint = if (uiState.isEraserMode) StatusRose else TextSecondary
                    )
                }
                IconButton(onClick = onCycleStrokeWidth, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.LineWeight,
                        contentDescription = "Cycle brush thickness",
                        tint = NeonCyan
                    )
                }
                IconButton(onClick = onUndo, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "Undo stroke",
                        tint = TextPrimary
                    )
                }
                IconButton(onClick = onClear, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear whiteboard",
                        tint = StatusRose
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Ask Maya / Answer Revision Q&A Input Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(MidnightIndigoElevated)
                .border(1.dp, NeonCyanSoft, RoundedCornerShape(18.dp))
                .padding(start = 8.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = uiState.whiteboardQuery,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        text = if (studyState.isRevisionActive) {
                            "Type your revision answer here (or speak to Maya)…"
                        } else {
                            "Ask Maya: 'Whiteboard pe [any topic] samjhao'…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted
                    )
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = NeonCyan
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onAskMaya() }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("whiteboard_ask_input")
            )
            IconButton(
                onClick = onAskMaya,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(ElectricPurple.copy(alpha = 0.25f))
                    .testTag("whiteboard_ask_send")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Send to Maya Study Teacher",
                    tint = NeonCyan
                )
            }
        }
    }
}

private fun parseAccentColor(hex: String, fallback: Color = NeonCyan): Color {
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(fallback)
}

private fun DrawScope.renderDiagramCommand(cmd: WhiteboardDrawCommand.DrawDiagram) {
    val color = parseAccentColor(cmd.colorHex, NeonCyan)
    val left = cmd.xNorm * size.width
    val top = cmd.yNorm * size.height
    val w = cmd.widthNorm * size.width
    val h = cmd.heightNorm * size.height
    val cx = left + w / 2f
    val cy = top + h / 2f

    when (cmd.shape.lowercase()) {
        "circle", "node" -> {
            val r = minOf(w, h) / 2f
            drawCircle(color = color.copy(alpha = 0.14f), radius = r, center = Offset(cx, cy))
            drawCircle(color = color, radius = r, center = Offset(cx, cy), style = Stroke(2.2.dp.toPx()))
        }
        "triangle" -> {
            val path = Path().apply {
                moveTo(cx, top)
                lineTo(left + w, top + h)
                lineTo(left, top + h)
                close()
            }
            drawPath(path, color = color.copy(alpha = 0.14f))
            drawPath(path, color = color, style = Stroke(2.2.dp.toPx()))
        }
        "diamond" -> {
            val path = Path().apply {
                moveTo(cx, top)
                lineTo(left + w, cy)
                lineTo(cx, top + h)
                lineTo(left, cy)
                close()
            }
            drawPath(path, color = color.copy(alpha = 0.14f))
            drawPath(path, color = color, style = Stroke(2.2.dp.toPx()))
        }
        else -> {
            drawRoundRect(
                color = color.copy(alpha = 0.14f),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                style = Stroke(2.dp.toPx())
            )
        }
    }

    if (cmd.label.isNotBlank()) {
        drawCenteredLabel(cmd.label, cx, cy, Color.White, 13.dp.toPx())
    }
}

private fun DrawScope.renderArrowCommand(cmd: WhiteboardDrawCommand.DrawArrow) {
    val color = parseAccentColor(cmd.colorHex, ElectricPurple)
    val start = Offset(cmd.fromX * size.width, cmd.fromY * size.height)
    val end = Offset(cmd.toX * size.width, cmd.toY * size.height)
    drawLine(color = color, start = start, end = end, strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)

    val angle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())
    val headLen = 11.dp.toPx()
    val a1 = angle - Math.PI / 6.0
    val a2 = angle + Math.PI / 6.0
    val p1 = Offset((end.x - headLen * cos(a1)).toFloat(), (end.y - headLen * sin(a1)).toFloat())
    val p2 = Offset((end.x - headLen * cos(a2)).toFloat(), (end.y - headLen * sin(a2)).toFloat())
    drawLine(color = color, start = end, end = p1, strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
    drawLine(color = color, start = end, end = p2, strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)

    if (cmd.label.isNotBlank()) {
        drawCenteredLabel(cmd.label, (start.x + end.x) / 2f, (start.y + end.y) / 2f - 12.dp.toPx(), color, 11.dp.toPx())
    }
}

private fun DrawScope.renderFormulaCommand(cmd: WhiteboardDrawCommand.DrawFormula) {
    val color = parseAccentColor(cmd.colorHex, Color(0xFF00E676))
    val pretty = prettifyMathFormula(cmd.formulaText)
    val cx = cmd.xNorm * size.width
    val cy = cmd.yNorm * size.height
    val boxW = (pretty.length * 10.dp.toPx() + 28.dp.toPx()).coerceIn(110.dp.toPx(), size.width * 0.86f)
    val boxH = 38.dp.toPx()

    drawRoundRect(
        color = Color(0xDD111530),
        topLeft = Offset(cx - boxW / 2f, cy - boxH / 2f),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(cx - boxW / 2f, cy - boxH / 2f),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
        style = Stroke(1.8.dp.toPx())
    )
    drawCenteredLabel(pretty, cx, cy, color, 15.dp.toPx(), bold = true)
}

private fun DrawScope.renderHighlightBoxCommand(cmd: WhiteboardDrawCommand.HighlightBox) {
    val color = parseAccentColor(cmd.colorHex, Color(0xFFFFB300))
    val left = cmd.xNorm * size.width
    val top = cmd.yNorm * size.height
    val w = cmd.widthNorm * size.width
    val h = cmd.heightNorm * size.height

    drawRoundRect(
        color = color.copy(alpha = 0.10f),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
        style = Stroke(
            width = 2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        )
    )
    if (cmd.label.isNotBlank()) {
        drawCenteredLabel(cmd.label, left + w / 2f, top + h / 2f, color, 12.5.dp.toPx(), bold = true)
    }
}

private fun DrawScope.drawCenteredLabel(
    text: String,
    cx: Float,
    cy: Float,
    color: Color,
    textSizePx: Float,
    bold: Boolean = false
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        textSize = textSizePx
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    val baseline = cy - (paint.descent() + paint.ascent()) / 2f
    drawContext.canvas.nativeCanvas.drawText(text.take(44), cx, baseline, paint)
}

private fun prettifyMathFormula(raw: String): String = raw
    .replace("\\pi", "π")
    .replace("\\theta", "θ")
    .replace("\\Delta", "Δ")
    .replace("\\sqrt", "√")
    .replace("\\sum", "∑")
    .replace("\\int", "∫")
    .replace("\\infty", "∞")
    .replace("<=", "≤")
    .replace(">=", "≥")
    .replace("!=", "≠")
    .replace("->", "→")
    .replace("^2", "²")
    .replace("^3", "³")
    .replace("*", "×")

private fun DrawScope.drawFreehandPath(
    points: List<Pair<Float, Float>>,
    color: Color,
    strokeWidthPx: Float
) {
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points.first().first, points.first().second)
        for (i in 1 until points.size) {
            lineTo(points[i].first, points[i].second)
        }
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = strokeWidthPx,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}
