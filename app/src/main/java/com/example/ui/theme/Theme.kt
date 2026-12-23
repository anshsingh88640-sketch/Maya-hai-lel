package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val MayaDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = MidnightIndigoDeep,
    primaryContainer = MidnightIndigoElevated,
    onPrimaryContainer = NeonCyan,
    secondary = ElectricPurple,
    onSecondary = TextPrimary,
    secondaryContainer = MidnightIndigoCardSolid,
    onSecondaryContainer = TextPrimary,
    tertiary = StatusGreen,
    onTertiary = MidnightIndigoDeep,
    background = MidnightIndigoDeep,
    onBackground = TextPrimary,
    surface = MidnightIndigoMid,
    onSurface = TextPrimary,
    surfaceVariant = MidnightIndigoCardSolid,
    onSurfaceVariant = TextSecondary,
    outline = NeonCyanSoft,
    outlineVariant = ElectricPurpleSoft,
    error = StatusError,
    onError = TextPrimary
)

private val MayaLightColorScheme = lightColorScheme(
    primary = CloudCyanPrimary,
    onPrimary = CloudSurface,
    primaryContainer = CloudSurfaceVariant,
    onPrimaryContainer = CloudCyanPrimary,
    secondary = CloudPurpleSecondary,
    onSecondary = CloudSurface,
    secondaryContainer = CloudSurfaceVariant,
    onSecondaryContainer = CloudTextPrimary,
    tertiary = StatusGreenDark,
    onTertiary = CloudSurface,
    background = CloudMistBg,
    onBackground = CloudTextPrimary,
    surface = CloudSurface,
    onSurface = CloudTextPrimary,
    surfaceVariant = CloudSurfaceVariant,
    onSurfaceVariant = CloudTextSecondary,
    outline = CloudOutline,
    outlineVariant = CloudPurpleSecondary.copy(alpha = 0.25f),
    error = StatusError,
    onError = CloudSurface
)

@Composable
fun MayaAiTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) MayaDarkColorScheme else MayaLightColorScheme,
        typography = MayaTypography,
        content = content
    )
}
