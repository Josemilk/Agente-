package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.NavTab
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceWhite
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure obsidian bottom navigation bar with an animated liquid water-drop notch
 * cradling the active floating circular button, plus expanding water ripples on tap.
 */
@Composable
fun LiquidBottomNavBar(
    activeTab: NavTab,
    onSelectTab: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val targetFraction = when (activeTab) {
        NavTab.HOME -> 0f
        NavTab.CHAT -> 1f
        NavTab.OJITO -> 2f
    }
    val notchPosition by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "liquidNotchPosition",
    )

    // Water ripple pulse on every icon tap
    val rippleProgress = remember { Animatable(1f) }
    val rippleOrigin = remember { androidx.compose.runtime.mutableFloatStateOf(targetFraction) }
    val bounceScale = remember { Animatable(1f) }

    fun handleTap(tab: NavTab, index: Float) {
        rippleOrigin.floatValue = index
        scope.launch {
            rippleProgress.snapTo(0f)
            launch {
                rippleProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
                )
            }
            launch {
                bounceScale.snapTo(0.84f)
                bounceScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                )
            }
        }
        onSelectTab(tab)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .height(86.dp),
        ) {
            val isNarrow = maxWidth < 330.dp
            val widthPx = with(density) { maxWidth.toPx() }
            val barTopPx = with(density) { 22.dp.toPx() }
            val barHeightPx = with(density) { 64.dp.toPx() }
            val cornerPx = with(density) { (if (isNarrow) 22.dp else 26.dp).toPx() }
            val notchRadiusPx = with(density) { (if (isNarrow) 31.dp else 36.dp).toPx() }
            val notchDepthPx = with(density) { (if (isNarrow) 29.dp else 32.dp).toPx() }
            val circleSize = if (isNarrow) 48.dp else 54.dp
            val circleSizePx = with(density) { circleSize.toPx() }

            // Compute smooth horizontal centers inside the 3 equal segments
            val sideInsetPx = widthPx * 0.175f
            val centerSpanPx = widthPx - sideInsetPx * 2f
            fun tabCenterX(idx: Float): Float = sideInsetPx + (idx / 2f) * centerSpanPx

            val currentCenterX = tabCenterX(notchPosition)

            // Liquid curved obsidian bar
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val top = barTopPx
                val bottom = top + barHeightPx
                val cx = currentCenterX.coerceIn(cornerPx + notchRadiusPx * 0.65f, w - cornerPx - notchRadiusPx * 0.65f)

                // Subtle water wave dip distortion while ripple expands
                val rp = rippleProgress.value
                val waveBoost = if (rp < 1f) sin(rp * Math.PI).toFloat() * 14f else 0f
                val effectiveDepth = notchDepthPx + waveBoost * 0.45f
                val shoulderSpread = notchRadiusPx * 1.48f

                val path = Path().apply {
                    // Start top-left rounded corner
                    moveTo(0f, top + cornerPx)
                    quadraticTo(0f, top, cornerPx, top)

                    // Left edge leading into the liquid dip
                    val leftShoulderStart = (cx - shoulderSpread).coerceAtLeast(cornerPx * 0.8f)
                    lineTo(leftShoulderStart, top)

                    // Smooth cubic liquid cradle downward
                    cubicTo(
                        cx - notchRadiusPx * 1.02f,
                        top,
                        cx - notchRadiusPx * 0.88f,
                        top + effectiveDepth,
                        cx,
                        top + effectiveDepth,
                    )
                    // Smooth cubic liquid cradle rising back up
                    cubicTo(
                        cx + notchRadiusPx * 0.88f,
                        top + effectiveDepth,
                        cx + notchRadiusPx * 1.02f,
                        top,
                        (cx + shoulderSpread).coerceAtMost(w - cornerPx * 0.8f),
                        top,
                    )

                    // Top-right corner
                    lineTo(w - cornerPx, top)
                    quadraticTo(w, top, w, top + cornerPx)

                    // Bottom-right corner
                    lineTo(w, bottom - cornerPx)
                    quadraticTo(w, bottom, w - cornerPx, bottom)

                    // Bottom-left corner
                    lineTo(cornerPx, bottom)
                    quadraticTo(0f, bottom, 0f, bottom - cornerPx)
                    close()
                }

                // Soft liquid shadow underneath
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.08f),
                    topLeft = Offset(4f, top + 6f),
                    size = androidx.compose.ui.geometry.Size(w - 8f, barHeightPx),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                )

                drawPath(path = path, color = ObsidianBlack)

                // Expanding translucent water ripple rings when tapping an icon
                if (rp < 1f) {
                    val ox = tabCenterX(rippleOrigin.floatValue)
                    val oy = top + barHeightPx * 0.42f
                    val maxRadius = with(density) { 58.dp.toPx() }
                    val alpha1 = (1f - rp) * 0.38f
                    drawCircle(
                        color = Color.White.copy(alpha = alpha1),
                        radius = 12f + rp * maxRadius,
                        center = Offset(ox, oy),
                        style = Stroke(width = 3.5f * (1f - rp * 0.6f)),
                    )
                    if (rp > 0.18f) {
                        val rp2 = ((rp - 0.18f) / 0.82f).coerceIn(0f, 1f)
                        drawCircle(
                            color = Color.White.copy(alpha = (1f - rp2) * 0.25f),
                            radius = 8f + rp2 * maxRadius * 0.72f,
                            center = Offset(ox, oy),
                            style = Stroke(width = 2.5f),
                        )
                    }
                }
            }

            // Floating active black circle inside the liquid cradle
            val activeCircleOffsetX = (currentCenterX - circleSizePx / 2f).roundToInt()
            val activeCircleOffsetY = with(density) { (-3).dp.toPx() }.roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(activeCircleOffsetX, activeCircleOffsetY) }
                    .size(circleSize)
                    .scale(bounceScale.value)
                    .shadow(elevation = 8.dp, shape = CircleShape)
                    .clip(CircleShape)
                    .background(ObsidianBlack),
                contentAlignment = Alignment.Center,
            ) {
                // Expanding subtle water droplet ring inside the floating bubble
                if (rippleProgress.value < 1f) {
                    val rp = rippleProgress.value
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            color = Color.White.copy(alpha = (1f - rp) * 0.42f),
                            radius = (size.minDimension * 0.18f) + rp * (size.minDimension * 0.34f),
                            style = Stroke(width = 2.5f),
                        )
                    }
                }
                Icon(
                    imageVector = when (activeTab) {
                        NavTab.HOME -> Icons.Rounded.Home
                        NavTab.CHAT -> Icons.Rounded.ChatBubble
                        NavTab.OJITO -> Icons.Rounded.Visibility
                    },
                    contentDescription = when (activeTab) {
                        NavTab.HOME -> stringResource(R.string.nav_home)
                        NavTab.CHAT -> stringResource(R.string.nav_chat)
                        NavTab.OJITO -> stringResource(R.string.nav_eye)
                    },
                    tint = SurfaceWhite,
                    modifier = Modifier.size(25.dp),
                )
            }

            // Accessible >=48dp touch targets for all 3 tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .height(64.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                NavHitSlot(
                    isSelected = activeTab == NavTab.HOME,
                    contentDescription = stringResource(R.string.nav_home),
                    testTag = "nav_home_button",
                    onClick = { handleTap(NavTab.HOME, 0f) },
                    icon = Icons.Rounded.Home,
                    modifier = Modifier.weight(1f),
                )
                NavHitSlot(
                    isSelected = activeTab == NavTab.CHAT,
                    contentDescription = stringResource(R.string.nav_chat),
                    testTag = "nav_chat_button",
                    onClick = { handleTap(NavTab.CHAT, 1f) },
                    icon = Icons.Rounded.ChatBubble,
                    modifier = Modifier.weight(1f),
                )
                NavHitSlot(
                    isSelected = activeTab == NavTab.OJITO,
                    contentDescription = stringResource(R.string.nav_eye),
                    testTag = "nav_eye_button",
                    onClick = { handleTap(NavTab.OJITO, 2f) },
                    icon = Icons.Outlined.Visibility,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun NavHitSlot(
    isSelected: Boolean,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(64.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        if (!isSelected) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = SurfaceWhite.copy(alpha = 0.92f),
                modifier = Modifier.size(24.dp),
            )
        }
    }
}
