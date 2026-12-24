package com.phonedeck.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.data.protocol.MacAppItem
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts

/**
 * Nothing-styled Mac application launchpad with real cached macOS app icons,
 * monochrome dot-matrix framing, and surgical Nothing Red active indicators.
 */
@Composable
fun MacAppsView(
    apps: List<MacAppItem>,
    onRefresh: () -> Unit,
    onLaunchApp: (MacAppItem) -> Unit,
    modifier: Modifier = Modifier
) {
    var filter by remember { mutableStateOf("") }
    val filtered = remember(apps, filter) {
        if (filter.isBlank()) apps
        else apps.filter { it.name.contains(filter, ignoreCase = true) }
    }
    val runningCount = remember(apps) { apps.count { it.isRunning } }

    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .dotMatrixBackdrop(spacing = 12.dp, dotRadius = 0.75.dp)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(DeckColors.Canvas)
                    .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = DeckColors.InkMuted,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (filter.isEmpty()) {
                        Text(
                            text = "Filter Mac apps",
                            color = DeckColors.InkMuted,
                            fontFamily = DeckFonts.Interface,
                            fontSize = 12.sp
                        )
                    }
                    BasicTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = DeckColors.InkPrimary,
                            fontFamily = DeckFonts.Interface,
                            fontSize = 12.sp
                        ),
                        cursorBrush = SolidColor(DeckColors.SignalRed),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = "$runningCount RUN",
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(DeckColors.Surface)
                    .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh apps",
                        tint = DeckColors.InkSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 152.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 4.dp)
        ) {
            items(
                items = filtered,
                key = { it.bundleId },
                contentType = { "mac_app" }
            ) { app ->
                MacAppTile(app = app, onClick = { onLaunchApp(app) })
            }
        }
    }
}

@Composable
private fun MacAppTile(app: MacAppItem, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val surface = if (app.isFrontmost) DeckColors.SurfaceInverted else DeckColors.Surface
    val border = if (app.isFrontmost) DeckColors.SurfaceInverted else DeckColors.Hairline
    val nameInk = if (app.isFrontmost) DeckColors.Canvas else DeckColors.InkPrimary
    val statusText = when {
        app.isFrontmost -> "ACTIVE"
        app.isRunning -> "RUNNING"
        else -> "IDLE"
    }
    val statusColor = when {
        app.isFrontmost -> DeckColors.SignalRed
        app.isRunning -> DeckColors.InkSecondary
        else -> DeckColors.InkMuted
    }
    val dotColor = when {
        app.isFrontmost -> DeckColors.SignalRed
        app.isRunning -> DeckColors.SemanticPositive
        else -> DeckColors.DotMid
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(shape)
            .background(surface)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MacAppIcon(
            bundleId = app.bundleId,
            appName = app.name,
            iconBase64 = app.iconBase64,
            size = 34.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = app.name,
                color = nameInk,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = statusText,
                    color = statusColor,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.sp,
                        letterSpacing = 0.5.sp
                    )
                )
            }
        }
    }
}
