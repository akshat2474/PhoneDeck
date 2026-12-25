package com.phonedeck.app.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phonedeck.app.data.protocol.MacFileItem
import com.phonedeck.app.data.transport.FileTransferRecord
import com.phonedeck.app.data.transport.FileTransferStatus
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import java.util.Locale

/**
 * Unslopped OLED Two-Way File Transfer Sheet:
 * - Send any files from Android -> Mac (system picker + Share Sheet supported)
 * - Browse & pull files from Mac Downloads / Desktop / Documents -> Android Downloads/PhoneDeck
 * - Live progress bars, throughput (MB/s), SHA-256 verification status, and 1-tap Open
 */
@Composable
fun FileTransferSheetDialog(
    transfers: List<FileTransferRecord>,
    macFolder: String,
    macFiles: List<MacFileItem>,
    onPickFilesToSend: () -> Unit,
    onSelectMacFolder: (String) -> Unit,
    onPullMacFile: (MacFileItem) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(if (transfers.isEmpty()) 1 else 0) }
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        onSelectMacFolder(macFolder)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val sheetShape = RoundedCornerShape(20.dp)
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .fillMaxWidth(0.94f)
                .clip(sheetShape)
                .background(DeckColors.Canvas)
                .border(1.dp, DeckColors.HairlineStrong, sheetShape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FileSheetHeader(
                onRefresh = { onSelectMacFolder(macFolder) },
                onDismiss = onDismiss
            )

            // Primary CTA: Send any files from phone to Mac
            val sendShape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(sendShape)
                    .background(DeckColors.SurfaceInverted)
                    .clickable(onClick = onPickFilesToSend)
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.UploadFile,
                    contentDescription = null,
                    tint = DeckColors.Canvas,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Send files to Mac",
                    color = DeckColors.Canvas,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                )
            }

            // Segmented Tabs: Transfers | Mac Files
            FileSheetTabs(
                selectedTab = selectedTab,
                transferCount = transfers.size,
                macFileCount = macFiles.size,
                onSelectTab = { tab ->
                    selectedTab = tab
                    if (tab == 1) onSelectMacFolder(macFolder)
                }
            )

            if (selectedTab == 0) {
                TransfersListPane(
                    transfers = transfers,
                    onCancel = onCancelTransfer,
                    onOpenUri = { uriStr, mime ->
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.parse(uriStr), mime.ifBlank { "*/*" })
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }.onFailure {
                            Toast.makeText(context, "Saved in Downloads/PhoneDeck", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            } else {
                MacFilesBrowserPane(
                    selectedFolder = macFolder,
                    files = macFiles,
                    onSelectFolder = onSelectMacFolder,
                    onPullFile = { file ->
                        onPullMacFile(file)
                        selectedTab = 0
                    }
                )
            }
        }
    }
}

@Composable
private fun FileSheetHeader(
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Files",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp
            )
            Text(
                text = "Two-way Mac & Android transfer",
                color = DeckColors.InkMuted,
                fontFamily = DeckFonts.Interface,
                fontSize = 12.sp
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetIconTile(icon = Icons.Rounded.Refresh, description = "Refresh Mac files", onClick = onRefresh)
            SheetIconTile(icon = Icons.Rounded.Close, description = "Close files", onClick = onDismiss)
        }
    }
}

@Composable
private fun SheetIconTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = DeckColors.InkSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun FileSheetTabs(
    selectedTab: Int,
    transferCount: Int,
    macFileCount: Int,
    onSelectTab: (Int) -> Unit
) {
    val shape = RoundedCornerShape(11.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val tLabel = if (transferCount > 0) "Transfers ($transferCount)" else "Transfers"
        val mLabel = if (macFileCount > 0) "Mac files ($macFileCount)" else "Mac files"
        FileTabChip(tLabel, selectedTab == 0, Modifier.weight(1f)) { onSelectTab(0) }
        FileTabChip(mLabel, selectedTab == 1, Modifier.weight(1f)) { onSelectTab(1) }
    }
}

@Composable
private fun FileTabChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(if (selected) DeckColors.SurfaceRaised else Color.Transparent)
            .border(1.dp, if (selected) DeckColors.HairlineStrong else Color.Transparent, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) DeckColors.InkPrimary else DeckColors.InkMuted,
            fontFamily = DeckFonts.Interface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun TransfersListPane(
    transfers: List<FileTransferRecord>,
    onCancel: (String) -> Unit,
    onOpenUri: (String, String) -> Unit
) {
    val listShape = RoundedCornerShape(14.dp)
    if (transfers.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(listShape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.Hairline, listShape)
                .padding(18.dp)
        ) {
            Text(
                text = "No transfers yet. Send any file above, pull a file from Mac files, or share from Gallery / WhatsApp → PhoneDeck.",
                color = DeckColors.InkSecondary,
                fontFamily = DeckFonts.Interface,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp)
            .clip(listShape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, listShape)
    ) {
        itemsIndexed(transfers, key = { _, item -> item.transferId }) { idx, rec ->
            TransferRow(
                record = rec,
                onCancel = { onCancel(rec.transferId) },
                onOpen = {
                    rec.savedUri?.let { onOpenUri(it, rec.mimeType) }
                }
            )
            if (idx < transfers.lastIndex) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .height(1.dp)
                        .background(DeckColors.Hairline)
                )
            }
        }
    }
}

@Composable
private fun TransferRow(
    record: FileTransferRecord,
    onCancel: () -> Unit,
    onOpen: () -> Unit
) {
    val isOutgoing = record.direction == "phone_to_mac"
    val progress = if (record.totalBytes > 0L) {
        (record.transferredBytes.toFloat() / record.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else if (record.status == FileTransferStatus.COMPLETED) 1f else 0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.InsertDriveFile,
                contentDescription = null,
                tint = DeckColors.InkSecondary,
                modifier = Modifier.size(18.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = record.fileName,
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val dirLabel = if (isOutgoing) "To Mac" else "From Mac"
                val meta = when (record.status) {
                    FileTransferStatus.ACTIVE -> {
                        val pct = (progress * 100).toInt()
                        val spd = if (record.speedBytesPerSec > 0) " · ${formatFileSize(record.speedBytesPerSec)}/s" else ""
                        "$dirLabel · $pct%$spd"
                    }
                    FileTransferStatus.COMPLETED -> {
                        val ver = if (record.sha256Verified) " · Verified" else ""
                        "$dirLabel · ${formatFileSize(record.totalBytes)}$ver"
                    }
                    FileTransferStatus.FAILED -> record.error ?: "Transfer failed"
                    FileTransferStatus.CANCELLED -> "Cancelled"
                }
                Text(
                    text = meta,
                    color = if (record.status == FileTransferStatus.FAILED) DeckColors.SignalRed else DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            when {
                record.status == FileTransferStatus.ACTIVE -> {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(DeckColors.Surface)
                            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
                            .clickable(onClick = onCancel),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel transfer",
                            tint = DeckColors.InkSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                record.status == FileTransferStatus.COMPLETED && !isOutgoing && record.savedUri != null -> {
                    Row(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(DeckColors.Surface)
                            .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpen)
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Open",
                            color = DeckColors.InkPrimary,
                            fontFamily = DeckFonts.Interface,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open file",
                            tint = DeckColors.InkPrimary,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                record.status == FileTransferStatus.COMPLETED -> {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(DeckColors.SemanticPositive.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Completed",
                            tint = DeckColors.SemanticPositive,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }

        if (record.status == FileTransferStatus.ACTIVE) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(DeckColors.Surface)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress)
                        .background(if (isOutgoing) DeckColors.SurfaceInverted else DeckColors.SignalRed)
                )
            }
        }
    }
}

@Composable
private fun MacFilesBrowserPane(
    selectedFolder: String,
    files: List<MacFileItem>,
    onSelectFolder: (String) -> Unit,
    onPullFile: (MacFileItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("downloads" to "Downloads", "desktop" to "Desktop", "documents" to "Documents").forEach { (key, title) ->
                val selected = selectedFolder.equals(key, ignoreCase = true)
                val shape = RoundedCornerShape(9.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(shape)
                        .background(if (selected) DeckColors.SurfaceInverted else DeckColors.Surface)
                        .border(1.dp, if (selected) DeckColors.SurfaceInverted else DeckColors.Hairline, shape)
                        .clickable { onSelectFolder(key) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        color = if (selected) DeckColors.Canvas else DeckColors.InkSecondary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 11.5.sp
                    )
                }
            }
        }

        val listShape = RoundedCornerShape(14.dp)
        if (files.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(listShape)
                    .background(DeckColors.SurfaceRecessed)
                    .border(1.dp, DeckColors.Hairline, listShape)
                    .padding(18.dp)
            ) {
                Text(
                    text = "No files in Mac ${selectedFolder.replaceFirstChar { it.uppercase() }}.",
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.5.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 330.dp)
                    .clip(listShape)
                    .background(DeckColors.SurfaceRecessed)
                    .border(1.dp, DeckColors.Hairline, listShape)
            ) {
                itemsIndexed(files, key = { _, item -> item.path }) { idx, file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPullFile(file) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.InsertDriveFile,
                            contentDescription = null,
                            tint = DeckColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = file.name,
                                color = DeckColors.InkPrimary,
                                fontFamily = DeckFonts.Interface,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formatFileSize(file.sizeBytes),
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
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(DeckColors.Surface)
                                .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(9.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "Download ${file.name}",
                                tint = DeckColors.InkPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    if (idx < files.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp)
                                .height(1.dp)
                                .background(DeckColors.Hairline)
                        )
                    }
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
