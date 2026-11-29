package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PrintForgeDarkColorScheme = darkColorScheme(
    primary = HotendOrange,
    onPrimary = OnHotendOrange,
    primaryContainer = HotendOrangeContainer,
    onPrimaryContainer = HotendOrangeBright,
    secondary = TechCyan,
    onSecondary = OnTechCyan,
    secondaryContainer = TechCyanContainer,
    onSecondaryContainer = TechCyan,
    tertiary = EmeraldReady,
    onTertiary = OnTechCyan,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldReady,
    error = RubyHole,
    onError = InkPrimary,
    errorContainer = RubyContainer,
    onErrorContainer = RubyHole,
    background = ForgeCharcoal,
    onBackground = InkPrimary,
    surface = ForgeSurface,
    onSurface = InkPrimary,
    surfaceVariant = ForgeSurfaceHigh,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = ForgeCharcoal,
    surfaceContainerLow = ForgeSurface,
    surfaceContainer = ForgeSurfaceHigh,
    surfaceContainerHigh = ForgeSurfaceHighest,
    surfaceContainerHighest = ForgeSurfaceHighest,
    outline = ForgeOutline,
    outlineVariant = ForgeOutlineSubtle
)

private val PrintForgeShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun PrintForgeTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PrintForgeDarkColorScheme,
        typography = PrintForgeTypography,
        shapes = PrintForgeShapes,
        content = content
    )
}
