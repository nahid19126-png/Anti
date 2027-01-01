package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DefaultDarkColorScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = PureBlackBackground,
    primaryContainer = SwitchTrackChecked,
    onPrimaryContainer = TextPrimary,
    secondary = SectionBlue,
    onSecondary = TextPrimary,
    background = PureBlackBackground,
    onBackground = TextPrimary,
    surface = DarkSurface,
    onSurface = TextPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outlineVariant = DividerSubtle,
    error = DangerRed
)

private val AmoledDarkColorScheme = DefaultDarkColorScheme.copy(
    background = AmoledBlackBackground,
    surface = PureBlackBackground,
    surfaceVariant = DarkSurface
)

private val MidnightDarkColorScheme = DefaultDarkColorScheme.copy(
    background = MidnightBackground,
    surface = MidnightSurface,
    surfaceVariant = MidnightSurfaceElevated
)

@Composable
fun AntiFlashLightTheme(
    themeVariant: String = "Default",
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeVariant) {
        "Pure Black" -> AmoledDarkColorScheme
        "Midnight" -> MidnightDarkColorScheme
        else -> DefaultDarkColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        content = content
    )
}
