package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.LiveActivityEvent
import com.example.data.LiveStatusLevel
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.LiveAmber
import com.example.ui.theme.LiveAmberGlow
import com.example.ui.theme.LiveCyan
import com.example.ui.theme.LiveCyanGlow
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.LiveGreenGlow
import com.example.ui.theme.LiveRose
import com.example.ui.theme.LiveRoseGlow
import com.example.ui.theme.SurfaceBorder
import com.example.ui.theme.SurfaceWhite

@Composable
fun LiveActivityCard(
    headline: String,
    level: LiveStatusLevel,
    isBusy: Boolean,
    expanded: Boolean,
    recentLogs: List<LiveActivityEvent>,
    onCardClick: () -> Unit,
    onOpenModelSettings: () -> Unit,
    onOpenSystemPermissions: () -> Unit = {},
    onOpenApkCompiler: () -> Unit = {},
    onNewFolder: () -> Unit,
    onClearChat: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val coreColor by animateColorAsState(
        targetValue = when (level) {
            LiveStatusLevel.OK, LiveStatusLevel.IDLE -> LiveGreen
            LiveStatusLevel.THINKING, LiveStatusLevel.WORKSHOP -> LiveAmber
            LiveStatusLevel.WEB -> LiveCyan
            LiveStatusLevel.ERROR -> LiveRose
        },
        label = "liveCoreColor",
    )
    val glowColor by animateColorAsState(
        targetValue = when (level) {
            LiveStatusLevel.OK, LiveStatusLevel.IDLE -> LiveGreenGlow
            LiveStatusLevel.THINKING, LiveStatusLevel.WORKSHOP -> LiveAmberGlow
            LiveStatusLevel.WEB -> LiveCyanGlow
            LiveStatusLevel.ERROR -> LiveRoseGlow
        },
        label = "liveGlowColor",
    )

    val pulseTransition = rememberInfiniteTransition(label = "liveDotPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 0.9f,
        targetValue = if (isBusy) 1.55f else 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isBusy) 700 else 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseScale",
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = if (isBusy) 0.9f else 0.7f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isBusy) 700 else 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )

    val shape = RoundedCornerShape(if (expanded) 24.dp else 28.dp)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 10.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.06f),
                spotColor = Color.Black.copy(alpha = 0.08f),
            )
            .clip(shape)
            .border(1.dp, SurfaceBorder.copy(alpha = 0.8f), shape)
            .clickable(onClick = onCardClick)
            .testTag("live_activity_card"),
        color = SurfaceWhite,
        shape = shape,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header row showing glowing indicator + "activo" + overflow menu
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(26.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .scale(pulseScale)
                            .alpha(pulseAlpha)
                            .background(
                                brush = Brush.radialGradient(
                                    colors = listOf(glowColor, Color.Transparent),
                                ),
                                shape = CircleShape,
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .background(coreColor, CircleShape),
                    )
                }

                Spacer(Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.actividad_bold),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isBusy) {
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("live_activity_menu_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = stringResource(R.string.menu_more),
                            tint = InkTertiary,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = SurfaceWhite,
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.model_settings)) },
                            onClick = {
                                menuExpanded = false
                                onOpenModelSettings()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.system_permissions)) },
                            onClick = {
                                menuExpanded = false
                                onOpenSystemPermissions()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apk_compiler)) },
                            onClick = {
                                menuExpanded = false
                                onOpenApkCompiler()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Nueva carpeta") },
                            onClick = {
                                menuExpanded = false
                                onNewFolder()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.clear_logs)) },
                            onClick = {
                                menuExpanded = false
                                onClearLogs()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.clear_chat)) },
                            onClick = {
                                menuExpanded = false
                                onClearChat()
                            },
                        )
                    }
                }
            }
        }
    }
}
