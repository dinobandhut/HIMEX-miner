package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val HimexDarkColorScheme = darkColorScheme(
    primary = HimexCyan,
    onPrimary = ObsidianBg,
    primaryContainer = HimexCyanContainer,
    onPrimaryContainer = HimexCyan,
    secondary = MiningEmerald,
    onSecondary = ObsidianBg,
    secondaryContainer = MiningEmeraldContainer,
    onSecondaryContainer = MiningEmerald,
    tertiary = RewardAmber,
    onTertiary = ObsidianBg,
    tertiaryContainer = RewardAmberContainer,
    onTertiaryContainer = RewardAmber,
    error = AlertCoral,
    onError = ObsidianBg,
    errorContainer = AlertCoralContainer,
    onErrorContainer = AlertCoral,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceHigh,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    outline = ObsidianBorder,
    outlineVariant = ObsidianBorder.copy(alpha = 0.6f)
)

private val HimexShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun HimexMinerTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = HimexDarkColorScheme,
        typography = AppTypography,
        shapes = HimexShapes,
        content = content
    )
}
