package com.example.ui.screens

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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.LiveActivityEvent
import com.example.data.LiveStatusLevel
import com.example.data.PipelineStage
import com.example.ui.components.LiveActivityCard
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LiveAmber
import com.example.ui.theme.LiveCyan
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.LiveRose
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceBorder
import com.example.ui.theme.SurfaceSoft
import com.example.ui.theme.SurfaceWhite
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LogFilter(val label: String) {
    ALL("Todo"),
    MEMORY("Memoria"),
    WORKSHOP("Taller"),
    WEB("Web"),
    ERRORS("Errores"),
}

@Composable
fun OjitoScreen(
    liveStage: PipelineStage,
    liveHeadline: String,
    liveLevel: LiveStatusLevel,
    isBusy: Boolean,
    logs: List<LiveActivityEvent>,
    memoryMessages: List<com.example.data.ChatMessage>,
    activeEngineLabel: String,
    onOpenModelSettings: () -> Unit,
    onOpenSystemPermissions: () -> Unit = {},
    onOpenApkCompiler: () -> Unit = {},
    onNewFolder: () -> Unit,
    onClearChat: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedFilter by remember { mutableStateOf(LogFilter.ALL) }
    val filteredLogs = remember(logs, selectedFilter) {
        when (selectedFilter) {
            LogFilter.ALL, LogFilter.MEMORY -> logs
            LogFilter.WORKSHOP -> logs.filter {
                it.stage in listOf(PipelineStage.TALLER, PipelineStage.PROBADOR, PipelineStage.HABILIDADES, PipelineStage.APROBACION)
            }
            LogFilter.WEB -> logs.filter { it.level == LiveStatusLevel.WEB }
            LogFilter.ERRORS -> logs.filter { it.level == LiveStatusLevel.ERROR }
        }
    }

    val accentColor by animateColorAsState(
        targetValue = when (liveLevel) {
            LiveStatusLevel.OK, LiveStatusLevel.IDLE -> LiveGreen
            LiveStatusLevel.THINKING, LiveStatusLevel.WORKSHOP -> LiveAmber
            LiveStatusLevel.WEB -> LiveCyan
            LiveStatusLevel.ERROR -> LiveRose
        },
        label = "ojitoAccent",
    )

    val pulse = rememberInfiniteTransition(label = "ojitoPulse")
    val ringScale by pulse.animateFloat(
        initialValue = 0.92f,
        targetValue = if (isBusy) 1.38f else 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isBusy) 750 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "ringScale",
    )

    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 640.dp),
    ) {
        val hPadding = if (maxWidth < 360.dp) 12.dp else 18.dp
        val isShortHeight = maxHeight < 640.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = hPadding),
        ) {
            Spacer(Modifier.height(if (isShortHeight) 6.dp else 10.dp))

        LiveActivityCard(
            headline = liveHeadline,
            level = liveLevel,
            isBusy = isBusy,
            expanded = false,
            recentLogs = logs,
            onCardClick = {},
            onOpenModelSettings = onOpenModelSettings,
            onOpenSystemPermissions = onOpenSystemPermissions,
            onOpenApkCompiler = onOpenApkCompiler,
            onNewFolder = onNewFolder,
            onClearChat = onClearChat,
            onClearLogs = onClearLogs,
        )

        Spacer(Modifier.height(14.dp))

        // Pulsing Ojito live monitor hero card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SurfaceBorder, RoundedCornerShape(24.dp)),
            shape = RoundedCornerShape(24.dp),
            color = SurfaceWhite,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier.size(68.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .scale(ringScale)
                            .alpha(0.32f)
                            .background(
                                Brush.radialGradient(listOf(accentColor, Color.Transparent)),
                                CircleShape,
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .background(ObsidianBlack, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = "Monitor Ojito",
                            tint = accentColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = liveHeadline,
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = activeEngineLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary,
                )

                Spacer(Modifier.height(14.dp))

                // Pipeline stages horizontal strip
                val stages = listOf(
                    PipelineStage.PLANIFICADOR,
                    PipelineStage.HERRAMIENTAS,
                    PipelineStage.TALLER,
                    PipelineStage.PROBADOR,
                    PipelineStage.APROBACION,
                    PipelineStage.HABILIDADES,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    stages.forEach { stage ->
                        val active = liveStage == stage
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) ObsidianBlack else SurfaceSoft)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stage.label,
                                fontFamily = JetBrainsMono,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                color = if (active) accentColor else InkSecondary,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LogFilter.entries.forEach { filter ->
                val selected = selectedFilter == filter
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, if (selected) ObsidianBlack else SurfaceBorder, RoundedCornerShape(18.dp))
                        .clickable { selectedFilter = filter }
                        .testTag("ojito_filter_${filter.name.lowercase()}"),
                    shape = RoundedCornerShape(18.dp),
                    color = if (selected) ObsidianBlack else SurfaceWhite,
                ) {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) SurfaceWhite else InkSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Chronological live activity stream / memoria.py view
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(bottom = 122.dp + navBarBottom),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (selectedFilter == LogFilter.MEMORY) {
                val recentMemory = memoryMessages.asReversed()
                if (recentMemory.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "memoria/historial.json está vacío todavía.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkTertiary,
                            )
                        }
                    }
                } else {
                    items(recentMemory, key = { "mem_${it.id}" }) { msg ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SurfaceBorder, RoundedCornerShape(16.dp)),
                            shape = RoundedCornerShape(16.dp),
                            color = SurfaceWhite,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = if (msg.sender == com.example.data.MessageSender.USER) "usuario" else "agente",
                                        fontFamily = JetBrainsMono,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = InkPrimary,
                                    )
                                    Text(
                                        text = timeFormat.format(Date(msg.timestampMs)),
                                        fontFamily = JetBrainsMono,
                                        fontSize = 10.sp,
                                        color = InkTertiary,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = msg.text.take(240),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary,
                                )
                            }
                        }
                    }
                }
            } else if (filteredLogs.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Sin eventos en esta categoría todavía.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkTertiary,
                        )
                    }
                }
            } else {
                items(filteredLogs, key = { it.id }) { event ->
                    val dotColor = when (event.level) {
                        LiveStatusLevel.OK, LiveStatusLevel.IDLE -> LiveGreen
                        LiveStatusLevel.THINKING, LiveStatusLevel.WORKSHOP -> LiveAmber
                        LiveStatusLevel.WEB -> LiveCyan
                        LiveStatusLevel.ERROR -> LiveRose
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, SurfaceBorder, RoundedCornerShape(16.dp)),
                        shape = RoundedCornerShape(16.dp),
                        color = SurfaceWhite,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 5.dp)
                                    .size(8.dp)
                                    .background(dotColor, CircleShape),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = event.stage.label,
                                        fontFamily = JetBrainsMono,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = InkPrimary,
                                    )
                                    Text(
                                        text = timeFormat.format(Date(event.timestampMs)),
                                        fontFamily = JetBrainsMono,
                                        fontSize = 10.sp,
                                        color = InkTertiary,
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = event.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
