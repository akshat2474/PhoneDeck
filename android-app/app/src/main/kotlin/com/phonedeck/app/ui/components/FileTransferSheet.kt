package com.phonedeck.app.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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

private val TraySurface = Color(0xFF0A0A0C)
private val PathBarSurface = Color(0xFF08080A)

/**
 * Full-screen OLED Mac <-> Android directory browser & transfer console.
 * Zero stacked pill boxes: quiet hairline-divided rows, real Home-scoped Mac folder navigation,
 * live Mac target directory for uploads, and Android SAF destination folder selection for pulls.
 */
@Composable
fun FileTransferSheetDialog(
    transfers: List<FileTransferRecord>,
    macFolder: String,
    macPath: String,
    macDisplayPath: String,
    macParentPath: String?,
    macFiles: List<MacFileItem>,
    phoneSaveFolderLabel: String,
    hasCustomPhoneSaveFolder: Boolean,
    onPickFilesToSend: () -> Unit,
    onSelectMacRoot: (String) -> Unit,
    onOpenMacDirectory: (String) -> Unit,
    onRefreshCurrentDir: () -> Unit,
    onPullMacFile: (MacFileItem) -> Unit,
    onPickPhoneFolder: () -> Unit,
    onResetPhoneFolder: () -> Unit,
    onCancelTransfer: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var showActivity by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val activeCount = transfers.count { it.status == FileTransferStatus.ACTIVE }
    val latestTransfer = transfers.firstOrNull()

    LaunchedEffect(Unit) {
        if (macPath.isBlank()) {
            onSelectMacRoot(macFolder)
        } else {
            onRefreshCurrentDir()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(DeckColors.Canvas)
                .safeDrawingPadding()
        ) {
            FilesTopBar(
                showActivity = showActivity,
                transferCount = transfers.size,
                activeCount = activeCount,
                onBack = {
                    if (showActivity) showActivity = false else onDismiss()
                },
                onToggleActivity = { showActivity = !showActivity },
                onRefresh = onRefreshCurrentDir
            )
            HairlineDivider()

            if (showActivity) {
                TransfersActivityList(
                    transfers = transfers,
                    phoneSaveFolderLabel = phoneSaveFolderLabel,
                    onCancel = onCancelTransfer,
                    onOpenUri = { uriStr, mime -> openReceivedFile(context, uriStr, mime, phoneSaveFolderLabel) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                QuickRootTabs(
                    selectedRoot = macFolder,
                    onSelectRoot = onSelectMacRoot
                )
                HairlineDivider()

                PathBreadcrumbStrip(
                    displayPath = macDisplayPath,
                    parentPath = macParentPath,
                    itemCount = macFiles.size,
                    onNavigateUp = { parent -> onOpenMacDirectory(parent) }
                )
                HairlineDivider()

                MacDirectoryList(
                    items = macFiles,
                    onOpenDirectory = onOpenMacDirectory,
                    onPullFile = onPullMacFile,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )

                if (latestTransfer != null) {
                    HairlineDivider()
                    InlineLatestTransferStrip(
                        record = latestTransfer,
                        onOpenActivity = { showActivity = true },
                        onOpenFile = {
                            val uri = latestTransfer.savedUri
                            if (uri != null) {
                                openReceivedFile(context, uri, latestTransfer.mimeType, phoneSaveFolderLabel)
                            } else {
                                showActivity = true
                            }
                        }
                    )
                }
            }

            HairlineDivider(DeckColors.HairlineStrong)
            DestinationActionTray(
                phoneSaveFolderLabel = phoneSaveFolderLabel,
                hasCustomPhoneSaveFolder = hasCustomPhoneSaveFolder,
                macDisplayPath = macDisplayPath,
                onPickPhoneFolder = onPickPhoneFolder,
                onResetPhoneFolder = onResetPhoneFolder,
                onPickFilesToSend = onPickFilesToSend
            )
        }
    }
}

@Composable
private fun FilesTopBar(
    showActivity: Boolean,
    transferCount: Int,
    activeCount: Int,
    onBack: () -> Unit,
    onToggleActivity: () -> Unit,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = DeckColors.InkPrimary,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        Text(
            text = if (showActivity) "Transfers" else "Files",
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            modifier = Modifier.weight(1f)
        )

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggleActivity)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!showActivity && activeCount > 0) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(DeckColors.SignalRed)
                )
            }
            val label = when {
                showActivity -> "Browse"
                transferCount > 0 -> "Activity ($transferCount)"
                else -> "Activity"
            }
            Text(
                text = label,
                color = if (showActivity || activeCount > 0) DeckColors.InkPrimary else DeckColors.InkSecondary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp
            )
        }

        if (!showActivity) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRefresh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh",
                    tint = DeckColors.InkMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun QuickRootTabs(
    selectedRoot: String,
    onSelectRoot: (String) -> Unit
) {
    val roots = remember {
        listOf(
            "home" to "Home",
            "desktop" to "Desktop",
            "documents" to "Documents",
            "downloads" to "Downloads"
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        roots.forEach { (key, label) ->
            val selected = selectedRoot.equals(key, ignoreCase = true)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable { onSelectRoot(key) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = label,
                    color = if (selected) DeckColors.InkPrimary else DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    fontSize = 13.sp,
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(2.dp)
                        .background(if (selected) DeckColors.InkPrimary else Color.Transparent)
                )
            }
        }
    }
}

@Composable
private fun PathBreadcrumbStrip(
    displayPath: String,
    parentPath: String?,
    itemCount: Int,
    onNavigateUp: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(PathBarSurface)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (parentPath != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onNavigateUp(parentPath) }
                    .padding(end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = "Parent folder",
                    tint = DeckColors.InkPrimary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Up",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(14.dp)
                    .background(DeckColors.HairlineStrong)
            )
        }

        Text(
            text = displayPath.ifBlank { "~/Downloads" },
            color = DeckColors.InkSecondary,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontSize = 11.5.sp,
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Text(
            text = if (itemCount == 1) "1 item" else "$itemCount items",
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontSize = 11.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

@Composable
private fun MacDirectoryList(
    items: List<MacFileItem>,
    onOpenDirectory: (String) -> Unit,
    onPullFile: (MacFileItem) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) {
        Box(
            modifier = modifier.padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Folder is empty",
                color = DeckColors.InkMuted,
                fontFamily = DeckFonts.Interface,
                fontSize = 13.sp
            )
        }
        return
    }

    LazyColumn(modifier = modifier) {
        itemsIndexed(items, key = { _, item -> item.path }) { idx, item ->
            DirectoryEntryRow(
                item = item,
                onClick = {
                    if (item.isDirectory) onOpenDirectory(item.path) else onPullFile(item)
                }
            )
            if (idx < items.lastIndex) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 52.dp)
                        .height(1.dp)
                        .background(DeckColors.Hairline)
                )
            }
        }
    }
}

@Composable
private fun DirectoryEntryRow(
    item: MacFileItem,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (item.isDirectory) Icons.Rounded.Folder else iconForFile(item.name, item.mimeType),
            contentDescription = null,
            tint = if (item.isDirectory) DeckColors.InkPrimary else DeckColors.InkSecondary,
            modifier = Modifier.size(20.dp)
        )

        Text(
            text = item.name,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = if (item.isDirectory) FontWeight.Medium else FontWeight.Normal,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (item.isDirectory) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Open folder",
                tint = DeckColors.InkMuted,
                modifier = Modifier.size(18.dp)
            )
        } else {
            Text(
                text = formatFileSize(item.sizeBytes),
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 11.5.sp,
                    fontFeatureSettings = "tnum"
                )
            )
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = "Download to phone",
                tint = DeckColors.InkSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun InlineLatestTransferStrip(
    record: FileTransferRecord,
    onOpenActivity: () -> Unit,
    onOpenFile: () -> Unit
) {
    val progress = if (record.totalBytes > 0L) {
        (record.transferredBytes.toFloat() / record.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 1f
    val isActive = record.status == FileTransferStatus.ACTIVE
    val canOpen = record.status == FileTransferStatus.COMPLETED &&
        record.direction == "mac_to_phone" &&
        !record.savedUri.isNullOrBlank()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PathBarSurface)
            .clickable(onClick = onOpenActivity)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(
                        when (record.status) {
                            FileTransferStatus.ACTIVE -> DeckColors.SignalRed
                            FileTransferStatus.COMPLETED -> DeckColors.SemanticPositive
                            else -> DeckColors.InkMuted
                        }
                    )
            )
            Text(
                text = record.fileName,
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Medium,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (canOpen) {
                Text(
                    text = "Open",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable(onClick = onOpenFile)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            } else {
                val meta = when (record.status) {
                    FileTransferStatus.ACTIVE -> "${(progress * 100).toInt()}%"
                    FileTransferStatus.COMPLETED -> "Verified"
                    FileTransferStatus.FAILED -> "Failed"
                    FileTransferStatus.CANCELLED -> "Cancelled"
                }
                Text(
                    text = meta,
                    color = DeckColors.InkSecondary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
            }
        }
        if (isActive) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(DeckColors.HairlineStrong)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(DeckColors.InkPrimary)
                )
            }
        }
    }
}

@Composable
private fun DestinationActionTray(
    phoneSaveFolderLabel: String,
    hasCustomPhoneSaveFolder: Boolean,
    macDisplayPath: String,
    onPickPhoneFolder: () -> Unit,
    onResetPhoneFolder: () -> Unit,
    onPickFilesToSend: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(TraySurface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onPickPhoneFolder)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Phone folder",
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp,
                    modifier = Modifier.width(84.dp)
                )
                Text(
                    text = phoneSaveFolderLabel,
                    color = DeckColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.5.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (hasCustomPhoneSaveFolder) {
                    Text(
                        text = "Reset",
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Interface,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable(onClick = onResetPhoneFolder)
                            .padding(horizontal = 4.dp)
                    )
                }
                Text(
                    text = "Change",
                    color = DeckColors.InkSecondary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Mac target",
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp,
                    modifier = Modifier.width(84.dp)
                )
                Text(
                    text = macDisplayPath.ifBlank { "~/Downloads" },
                    color = DeckColors.InkSecondary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.5.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        val ctaShape = RoundedCornerShape(10.dp)
        val shortTarget = macDisplayPath.ifBlank { "~/Downloads" }
            .substringAfterLast('/')
            .ifBlank { "Home" }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(ctaShape)
                .background(DeckColors.SurfaceInverted)
                .clickable(onClick = onPickFilesToSend)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Upload,
                contentDescription = null,
                tint = DeckColors.Canvas,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Send files to $shortTarget",
                color = DeckColors.Canvas,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TransfersActivityList(
    transfers: List<FileTransferRecord>,
    phoneSaveFolderLabel: String,
    onCancel: (String) -> Unit,
    onOpenUri: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (transfers.isEmpty()) {
        Box(
            modifier = modifier.padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "No transfers yet",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                )
                Text(
                    text = "Incoming files save to $phoneSaveFolderLabel",
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp
                )
            }
        }
        return
    }

    LazyColumn(modifier = modifier) {
        itemsIndexed(transfers, key = { _, item -> item.transferId }) { idx, rec ->
            TransferActivityRow(
                record = rec,
                onCancel = { onCancel(rec.transferId) },
                onOpen = {
                    val uri = rec.savedUri
                    if (uri != null) onOpenUri(uri, rec.mimeType)
                }
            )
            if (idx < transfers.lastIndex) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 52.dp)
                        .height(1.dp)
                        .background(DeckColors.Hairline)
                )
            }
        }
    }
}

@Composable
private fun TransferActivityRow(
    record: FileTransferRecord,
    onCancel: () -> Unit,
    onOpen: () -> Unit
) {
    val progress = if (record.totalBytes > 0L) {
        (record.transferredBytes.toFloat() / record.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else if (record.status == FileTransferStatus.COMPLETED) 1f else 0f

    val dirLabel = if (record.direction == "phone_to_mac") "To Mac" else "From Mac"
    val statusDetail = when (record.status) {
        FileTransferStatus.ACTIVE -> {
            val speed = if (record.speedBytesPerSec > 0L) " · ${formatFileSize(record.speedBytesPerSec)}/s" else ""
            "$dirLabel · ${formatFileSize(record.transferredBytes)} / ${formatFileSize(record.totalBytes)}$speed"
        }
        FileTransferStatus.COMPLETED -> {
            val verified = if (record.sha256Verified) " · Verified" else ""
            val dest = record.savedPathLabel?.let { " · $it" } ?: ""
            "$dirLabel · ${formatFileSize(record.totalBytes)}$verified$dest"
        }
        FileTransferStatus.FAILED -> "$dirLabel · ${record.error ?: "Failed"}"
        FileTransferStatus.CANCELLED -> "$dirLabel · Cancelled"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = iconForFile(record.fileName, record.mimeType),
                contentDescription = null,
                tint = DeckColors.InkSecondary,
                modifier = Modifier.size(20.dp)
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
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusDetail,
                    color = if (record.status == FileTransferStatus.FAILED) DeckColors.SignalRed else DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            when {
                record.status == FileTransferStatus.ACTIVE -> {
                    Text(
                        text = "Cancel",
                        color = DeckColors.InkSecondary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
                record.status == FileTransferStatus.COMPLETED &&
                    record.direction == "mac_to_phone" &&
                    !record.savedUri.isNullOrBlank() -> {
                    Text(
                        text = "Open",
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.5.sp,
                        modifier = Modifier
                            .clickable(onClick = onOpen)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (record.status == FileTransferStatus.ACTIVE) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 32.dp)
                    .height(2.dp)
                    .background(DeckColors.HairlineStrong)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(DeckColors.InkPrimary)
                )
            }
        }
    }
}

@Composable
private fun HairlineDivider(color: Color = DeckColors.Hairline) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color)
    )
}

private fun iconForFile(name: String, mimeType: String): ImageVector {
    val lower = name.lowercase(Locale.US)
    return when {
        mimeType.startsWith("image/") || lower.endsWith(".png") || lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") || lower.endsWith(".webp") || lower.endsWith(".heic") -> Icons.Rounded.Image
        mimeType.startsWith("video/") || lower.endsWith(".mp4") || lower.endsWith(".mov") ||
            lower.endsWith(".mkv") -> Icons.Rounded.Movie
        mimeType.startsWith("audio/") || lower.endsWith(".mp3") || lower.endsWith(".wav") ||
            lower.endsWith(".m4a") || lower.endsWith(".flac") -> Icons.Rounded.AudioFile
        mimeType == "application/pdf" || lower.endsWith(".pdf") -> Icons.Rounded.PictureAsPdf
        else -> Icons.AutoMirrored.Rounded.InsertDriveFile
    }
}

private fun openReceivedFile(context: android.content.Context, uriStr: String, mime: String, fallbackFolder: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uriStr), mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "Saved in $fallbackFolder", Toast.LENGTH_SHORT).show()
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
