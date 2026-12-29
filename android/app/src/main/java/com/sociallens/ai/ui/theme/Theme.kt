package com.sociallens.ai.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.sociallens.ai.data.ThemeMode

private val Ink = Color(0xFF15171C)
private val Paper = Color(0xFFFAF9F6)

private val LightColors = lightColorScheme(
    primary = Ink,
    onPrimary = Paper,
    primaryContainer = Color(0xFFE6E4DD),
    onPrimaryContainer = Ink,
    secondary = Color(0xFF5B5F68),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9E7E1),
    onSecondaryContainer = Ink,
    tertiary = Color(0xFFC23414), // The brand orange, darkened until text on it is readable.
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE0D8),
    onTertiaryContainer = Color(0xFF5C1405),
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEFEDE7),
    onSurfaceVariant = Color(0xFF5B5F68),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F3EE),
    surfaceContainer = Color(0xFFF1EFE9),
    surfaceContainerHigh = Color(0xFFECEAE3),
    surfaceContainerHighest = Color(0xFFE6E4DD),
    outline = Color(0xFF8A8D94),
    outlineVariant = Color(0xFFDAD7CE),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF4F3EF),
    onPrimary = Ink,
    primaryContainer = Color(0xFF33373F),
    onPrimaryContainer = Color(0xFFF4F3EF),
    secondary = Color(0xFFB4B8C1),
    onSecondary = Ink,
    secondaryContainer = Color(0xFF2C3038),
    onSecondaryContainer = Color(0xFFF4F3EF),
    tertiary = Color(0xFFFF8A6D),
    onTertiary = Color(0xFF451004),
    tertiaryContainer = Color(0xFF5E2213),
    onTertiaryContainer = Color(0xFFFFDBD1),
    background = Color(0xFF101216),
    onBackground = Color(0xFFEDECE8),
    surface = Color(0xFF101216),
    onSurface = Color(0xFFEDECE8),
    surfaceVariant = Color(0xFF23262D),
    onSurfaceVariant = Color(0xFFB4B8C1),
    surfaceContainerLowest = Color(0xFF0B0D10),
    surfaceContainerLow = Color(0xFF171A1F),
    surfaceContainer = Color(0xFF1B1E24),
    surfaceContainerHigh = Color(0xFF23262D),
    surfaceContainerHighest = Color(0xFF2C3038),
    outline = Color(0xFF80848D),
    outlineVariant = Color(0xFF363A42),
)

private val AppTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.02).em,
        ),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun SocialLensTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
