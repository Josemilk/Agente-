package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AgentFolder
import com.example.data.LiveActivityEvent
import com.example.data.LiveStatusLevel
import com.example.ui.components.LiveActivityCard
import com.example.ui.components.PastelFolderIcon
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceBorder
import com.example.ui.theme.SurfaceWhite

@Composable
fun HomeScreen(
    folders: List<AgentFolder>,
    liveHeadline: String,
    liveLevel: LiveStatusLevel,
    isBusy: Boolean,
    recentLogs: List<LiveActivityEvent>,
    onFolderClick: (AgentFolder) -> Unit,
    onLiveCardClick: () -> Unit,
    onOpenModelSettings: () -> Unit,
    onOpenSystemPermissions: () -> Unit = {},
    onOpenApkCompiler: () -> Unit = {},
    onNewFolder: () -> Unit,
    onClearChat: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
    ) {
        val columnCount = when {
            maxWidth < 330.dp -> 2
            maxWidth >= 560.dp -> 4
            else -> 3
        }
        val hPadding = if (maxWidth < 360.dp) 14.dp else 20.dp
        val tileGap = if (maxWidth < 360.dp) 10.dp else 14.dp
        val innerIconPad = if (maxWidth < 360.dp) 12.dp else 16.dp
        val isShortHeight = maxHeight < 640.dp
        val headerSpacer = if (isShortHeight) 14.dp else 22.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = hPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(if (isShortHeight) 6.dp else 10.dp))

            LiveActivityCard(
                headline = liveHeadline,
                level = liveLevel,
                isBusy = isBusy,
                expanded = false,
                recentLogs = recentLogs,
                onCardClick = onLiveCardClick,
                onOpenModelSettings = onOpenModelSettings,
                onOpenSystemPermissions = onOpenSystemPermissions,
                onOpenApkCompiler = onOpenApkCompiler,
                onNewFolder = onNewFolder,
                onClearChat = onClearChat,
                onClearLogs = onClearLogs,
            )

            Spacer(Modifier.height(headerSpacer))

            // Adaptive pastel folder grid with crisp folder labels (including agente.md)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columnCount),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(top = 4.dp, bottom = 122.dp + navBarBottom),
                horizontalArrangement = Arrangement.spacedBy(tileGap),
                verticalArrangement = Arrangement.spacedBy(if (isShortHeight) 14.dp else 18.dp),
            ) {
                items(folders, key = { it.id }) { folder ->
                    FolderTile(
                        folder = folder,
                        iconPadding = innerIconPad,
                        onClick = { onFolderClick(folder) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderTile(
    folder: AgentFolder,
    iconPadding: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val isSpecFile = folder.id == "agente_md"
    val shape = RoundedCornerShape(22.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics { contentDescription = "${folder.displayName}, ${folder.fileCount} archivos" }
            .testTag("folder_tile_${folder.id}"),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .shadow(
                    elevation = 8.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.05f),
                    spotColor = Color.Black.copy(alpha = 0.07f),
                )
                .clip(shape)
                .border(
                    width = if (isSpecFile) 1.5.dp else 1.dp,
                    color = if (isSpecFile) ObsidianBlack.copy(alpha = 0.75f) else SurfaceBorder.copy(alpha = 0.85f),
                    shape = shape,
                ),
            color = SurfaceWhite,
            shape = shape,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(iconPadding),
                contentAlignment = Alignment.Center,
            ) {
                PastelFolderIcon(
                    palette = folder.palette,
                    modifier = Modifier.fillMaxSize(),
                )
                if (folder.hasBadge) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(9.dp)
                            .background(folder.palette.tabColor, CircleShape)
                            .border(1.5.dp, SurfaceWhite, CircleShape),
                    )
                }
            }
        }

        Spacer(Modifier.height(7.dp))

        Text(
            text = folder.displayName,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 12.sp,
                fontWeight = if (isSpecFile) FontWeight.Bold else FontWeight.SemiBold,
            ),
            color = InkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
