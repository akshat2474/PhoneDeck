package com.phonedeck.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.data.protocol.MacAppItem
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts

/**
 * Quiet matte Mac application launcher: sentence-case status, uniform tile rhythm,
 * and ember highlight strictly on the currently active frontmost app.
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

    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                placeholder = { Text("Filter apps", color = DeckColors.InkMuted, fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh apps",
                    tint = DeckColors.InkSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 144.dp),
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
    val surface = if (app.isFrontmost) DeckColors.SurfaceRaised else DeckColors.SurfaceRecessed
    val border = if (app.isFrontmost) DeckColors.HairlineStrong else DeckColors.Hairline
    val statusText = when {
        app.isFrontmost -> "Active"
        app.isRunning -> "Running"
        else -> "Closed"
    }
    val dotColor = when {
        app.isFrontmost -> DeckColors.Ember
        app.isRunning -> DeckColors.SemanticPositive
        else -> DeckColors.SurfaceRaised
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(shape)
            .background(surface)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = statusText,
                color = if (app.isFrontmost) DeckColors.InkSecondary else DeckColors.InkMuted,
                fontFamily = DeckFonts.Mono,
                fontSize = 11.sp
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Text(
            text = app.name,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
