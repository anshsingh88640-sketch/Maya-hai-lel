package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.EngineCheckItem
import com.example.model.EngineVerificationSnapshot
import com.example.model.EngineVerifyPhase
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.MidnightIndigoCard
import com.example.ui.theme.MidnightIndigoDeep
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Reusable Live Hardware & Engine Verification Panel shown on BOTH the Maya Launch Setup Screen
 * and the Settings Screen:
 * 1. Test Key & Aoede Voice -> Auto-resolves Gemini Flash model (200 OK) & plays live Google Aoede Hindi greeting
 * 2. Test Native Hinglish Mic -> Verifies Android built-in SpeechRecognizer (hi-IN + en-IN, zero downloads)
 * 3. Check Video Engine -> Checks if local FFmpeg binary exists or cloud workflow is required
 */
@Composable
fun EngineVerificationPanel(
    verification: EngineVerificationSnapshot,
    onTestAoedeVoice: () -> Unit,
    onTestNativeMic: () -> Unit,
    onTestFfmpegStudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val verifiedCount = listOf(
        verification.aoedeVoice,
        verification.nativeMic,
        verification.ffmpegStudio
    ).count { it.phase == EngineVerifyPhase.VERIFIED }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MidnightIndigoCard)
            .border(
                width = 1.dp,
                color = if (verifiedCount == 3) StatusGreen else NeonCyan,
                shape = RoundedCornerShape(18.dp)
            )
            .padding(14.dp)
            .testTag("verify_downloaded_engines_panel")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Verified,
                    contentDescription = null,
                    tint = if (verifiedCount == 3) StatusGreen else NeonCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Live Engine Verification",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background((if (verifiedCount == 3) StatusGreen else NeonCyan).copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        (if (verifiedCount == 3) StatusGreen else NeonCyan).copy(alpha = 0.65f),
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "$verifiedCount/3 VERIFIED",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (verifiedCount == 3) StatusGreen else NeonCyan
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Run real checks on Google Aoede Voice, Silent Live Hinglish Mic, and Video Engine availability (local vs cloud).",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )

        Spacer(modifier = Modifier.height(10.dp))

        EngineVerifyRow(
            icon = Icons.Rounded.RecordVoiceOver,
            buttonTitle = "Test Key & Aoede Voice",
            item = verification.aoedeVoice,
            accentColor = NeonCyan,
            testTagKey = "verify_aoede_voice_button",
            onRunTest = onTestAoedeVoice
        )

        Spacer(modifier = Modifier.height(8.dp))

        EngineVerifyRow(
            icon = Icons.Rounded.Hearing,
            buttonTitle = "Test Silent Live Mic (Zero Beeps)",
            item = verification.nativeMic,
            accentColor = ElectricPurple,
            testTagKey = "verify_offline_stt_button",
            onRunTest = onTestNativeMic
        )

        Spacer(modifier = Modifier.height(8.dp))

        EngineVerifyRow(
            icon = Icons.Rounded.MovieCreation,
            buttonTitle = "Check Video Engine (Local/Cloud)",
            item = verification.ffmpegStudio,
            accentColor = StatusGreen,
            testTagKey = "verify_ffmpeg_studio_button",
            onRunTest = onTestFfmpegStudio
        )
    }
}

@Composable
private fun EngineVerifyRow(
    icon: ImageVector,
    buttonTitle: String,
    item: EngineCheckItem,
    accentColor: Color,
    testTagKey: String,
    onRunTest: () -> Unit
) {
    val badgeColor = when (item.phase) {
        EngineVerifyPhase.VERIFIED -> StatusGreen
        EngineVerifyPhase.TESTING -> NeonCyan
        EngineVerifyPhase.FAILED -> StatusError
        EngineVerifyPhase.UNVERIFIED -> StatusAmber
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MidnightIndigoDeep.copy(alpha = 0.80f))
            .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = when (item.phase) {
                        EngineVerifyPhase.VERIFIED -> Icons.Rounded.CheckCircle
                        EngineVerifyPhase.FAILED -> Icons.Rounded.ErrorOutline
                        else -> icon
                    },
                    contentDescription = null,
                    tint = if (item.phase == EngineVerifyPhase.VERIFIED) StatusGreen else accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = item.badgeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
            }
            if (item.phase == EngineVerifyPhase.TESTING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = NeonCyan
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = item.detailText,
            style = MaterialTheme.typography.labelSmall,
            color = if (item.phase == EngineVerifyPhase.VERIFIED) TextPrimary else TextSecondary
        )

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onRunTest,
            enabled = item.phase != EngineVerifyPhase.TESTING,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag(testTagKey)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (item.phase == EngineVerifyPhase.TESTING) "Running Live Check…" else buttonTitle,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
        }
    }
}
