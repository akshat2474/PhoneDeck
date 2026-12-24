package com.phonedeck.app.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.data.protocol.BrowserTabItem
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts

/**
 * Quiet editorial browser tab workbench: hairline browser selector, clean URL bar,
 * uniform tab rows with ember active edge, and muted monochrome actions.
 */
@Composable
fun BrowserTabsView(
    browserName: String,
    tabs: List<BrowserTabItem>,
    onSelectBrowser: (String) -> Unit,
    onRefresh: () -> Unit,
    onFocusTab: (BrowserTabItem) -> Unit,
    onReloadTab: (BrowserTabItem) -> Unit,
    onCloseTab: (BrowserTabItem) -> Unit,
    onUpdateTabUrl: (BrowserTabItem, String) -> Unit,
    onOpenNewTab: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var newUrlInput by remember { mutableStateOf("") }
    var editingTab by remember { mutableStateOf<BrowserTabItem?>(null) }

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
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrowserUnderlineTab(
                    label = "Brave",
                    selected = browserName.contains("Brave", ignoreCase = true),
                    onClick = { onSelectBrowser("Brave Browser") }
                )
                BrowserUnderlineTab(
                    label = "Chrome",
                    selected = browserName.contains("Chrome", ignoreCase = true),
                    onClick = { onSelectBrowser("Google Chrome") }
                )
                val countLabel = if (tabs.size == 1) "1 tab" else "${tabs.size} tabs"
                Text(
                    text = countLabel,
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
            }
            IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh tabs",
                    tint = DeckColors.InkSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newUrlInput,
                onValueChange = { newUrlInput = it },
                placeholder = { Text("URL or search", color = DeckColors.InkMuted, fontSize = 13.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (newUrlInput.isNotBlank()) {
                            onOpenNewTab(newUrlInput.trim())
                            newUrlInput = ""
                        }
                    }
                ),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    onOpenNewTab(newUrlInput.trim())
                    newUrlInput = ""
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = DeckColors.InkPrimary,
                    contentColor = DeckColors.Canvas
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = "Open",
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp
                )
            }
        }

        if (tabs.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No tabs in $browserName",
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 4.dp)
            ) {
                items(
                    items = tabs,
                    key = { "${it.windowIndex}:${it.tabIndex}:${it.url}" },
                    contentType = { "browser_tab" }
                ) { tab ->
                    BrowserTabRow(
                        tab = tab,
                        onFocus = { onFocusTab(tab) },
                        onReload = { onReloadTab(tab) },
                        onEdit = { editingTab = tab },
                        onClose = { onCloseTab(tab) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }

    editingTab?.let { tab ->
        EditTabUrlDialog(
            tab = tab,
            onDismiss = { editingTab = null },
            onSave = { newUrl ->
                editingTab = null
                onUpdateTabUrl(tab, newUrl)
            }
        )
    }
}

@Composable
private fun BrowserUnderlineTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(IntrinsicSize.Max)
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = if (selected) DeckColors.InkPrimary else DeckColors.InkMuted,
            fontFamily = DeckFonts.Interface,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 13.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.5.dp)
                .background(if (selected) DeckColors.Ember else Color.Transparent)
        )
    }
}

@Composable
private fun BrowserTabRow(
    tab: BrowserTabItem,
    onFocus: () -> Unit,
    onReload: () -> Unit,
    onEdit: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val host = remember(tab.url) {
        runCatching { Uri.parse(tab.url).host }.getOrNull()?.removePrefix("www.") ?: tab.url
    }
    val shape = RoundedCornerShape(8.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(shape)
            .background(if (tab.isActive) DeckColors.SurfaceRaised else DeckColors.SurfaceRecessed)
            .border(1.dp, if (tab.isActive) DeckColors.HairlineStrong else DeckColors.Hairline, shape)
            .clickable(onClick = onFocus)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(if (tab.isActive) DeckColors.Ember else Color.Transparent)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = tab.title.ifBlank { host },
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = if (tab.isActive) FontWeight.Medium else FontWeight.Normal,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${tab.tabIndex} · $host",
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onReload, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Rounded.Refresh, contentDescription = "Reload", tint = DeckColors.InkMuted, modifier = Modifier.size(16.dp))
        }
        IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Rounded.Edit, contentDescription = "Edit URL", tint = DeckColors.InkMuted, modifier = Modifier.size(16.dp))
        }
        IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = "Close tab", tint = DeckColors.InkMuted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun EditTabUrlDialog(
    tab: BrowserTabItem,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var urlText by remember(tab) { mutableStateOf(tab.url) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DeckColors.Surface,
        title = {
            Text(
                text = "Edit tab ${tab.tabIndex}",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Editorial,
                fontWeight = FontWeight.Medium,
                fontSize = 20.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = tab.title,
                    color = DeckColors.InkSecondary,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("URL or search") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(urlText.trim()) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = DeckColors.InkPrimary,
                    contentColor = DeckColors.Canvas
                )
            ) {
                Text("Navigate", fontFamily = DeckFonts.Interface, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel", color = DeckColors.InkSecondary)
            }
        }
    )
}
