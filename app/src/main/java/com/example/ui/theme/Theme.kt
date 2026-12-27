package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AgenteLightColorScheme = lightColorScheme(
    primary = ObsidianBlack,
    onPrimary = SurfaceWhite,
    primaryContainer = SurfaceSoft,
    onPrimaryContainer = InkPrimary,
    secondary = LiveGreen,
    onSecondary = ObsidianBlack,
    secondaryContainer = FolderGreenTint,
    onSecondaryContainer = InkPrimary,
    tertiary = FolderBlueTab,
    onTertiary = SurfaceWhite,
    background = CanvasWhite,
    onBackground = InkPrimary,
    surface = SurfaceWhite,
    onSurface = InkPrimary,
    surfaceVariant = SurfaceSoft,
    onSurfaceVariant = InkSecondary,
    outline = SurfaceBorder,
    outlineVariant = SurfaceBorder,
    error = LiveRose,
    onError = SurfaceWhite,
)

private val AgenteShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun AgenteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AgenteLightColorScheme,
        typography = AppTypography,
        shapes = AgenteShapes,
        content = content,
    )
}
