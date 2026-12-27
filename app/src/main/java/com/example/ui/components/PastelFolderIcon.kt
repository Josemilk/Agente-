package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import com.example.data.FolderPalette

/**
 * Layered minimalist macOS-style pastel folder matching the Home screen design.
 */
@Composable
fun PastelFolderIcon(
    palette: FolderPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        // Back plate + rounded top-left tab
        val backTop = h * 0.14f
        val tabHeight = h * 0.16f
        val tabWidth = w * 0.42f
        val bodyLeft = w * 0.06f
        val bodyRight = w * 0.94f
        val bodyWidth = bodyRight - bodyLeft
        val bodyBottom = h * 0.88f
        val corner = w * 0.10f

        val backPath = Path().apply {
            moveTo(bodyLeft, backTop + corner * 0.6f)
            quadraticTo(bodyLeft, backTop, bodyLeft + corner * 0.6f, backTop)
            lineTo(bodyLeft + tabWidth - corner * 0.6f, backTop)
            quadraticTo(
                bodyLeft + tabWidth,
                backTop,
                bodyLeft + tabWidth + corner * 0.45f,
                backTop + tabHeight * 0.48f,
            )
            quadraticTo(
                bodyLeft + tabWidth + corner * 0.85f,
                backTop + tabHeight * 0.85f,
                bodyLeft + tabWidth + corner * 1.45f,
                backTop + tabHeight * 0.85f,
            )
            lineTo(bodyRight - corner * 0.7f, backTop + tabHeight * 0.85f)
            quadraticTo(
                bodyRight,
                backTop + tabHeight * 0.85f,
                bodyRight,
                backTop + tabHeight * 0.85f + corner * 0.7f,
            )
            lineTo(bodyRight, bodyBottom - corner)
            quadraticTo(bodyRight, bodyBottom, bodyRight - corner, bodyBottom)
            lineTo(bodyLeft + corner, bodyBottom)
            quadraticTo(bodyLeft, bodyBottom, bodyLeft, bodyBottom - corner)
            close()
        }
        drawPath(
            path = backPath,
            color = palette.tabColor,
        )

        // Subtle inner white paper edge peeking out
        drawRoundRect(
            color = Color.White.copy(alpha = 0.55f),
            topLeft = Offset(bodyLeft + w * 0.06f, backTop + tabHeight * 0.92f),
            size = Size(bodyWidth - w * 0.12f, h * 0.16f),
            cornerRadius = CornerRadius(corner * 0.45f, corner * 0.45f),
        )

        // Front translucent rounded flap with vertical pastel sheen
        val frontTop = backTop + tabHeight * 1.15f
        val frontHeight = bodyBottom - frontTop
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    palette.bodyColor.copy(alpha = 0.96f),
                    palette.bodyColor.copy(alpha = 0.86f),
                ),
                startY = frontTop,
                endY = bodyBottom,
            ),
            topLeft = Offset(bodyLeft, frontTop),
            size = Size(bodyWidth, frontHeight),
            cornerRadius = CornerRadius(corner, corner),
        )

        // Crisp delicate top highlight stroke across the front flap
        drawRoundRect(
            color = Color.White.copy(alpha = 0.35f),
            topLeft = Offset(bodyLeft + w * 0.02f, frontTop + h * 0.015f),
            size = Size(bodyWidth - w * 0.04f, h * 0.03f),
            cornerRadius = CornerRadius(corner * 0.5f, corner * 0.5f),
        )
    }
}
