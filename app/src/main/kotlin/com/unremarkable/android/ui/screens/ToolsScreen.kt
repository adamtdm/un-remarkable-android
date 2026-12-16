package com.unremarkable.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.unremarkable.android.ui.theme.StatusSuccess
import com.unremarkable.android.ui.theme.StatusWarning

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    isAuthenticated: Boolean,
    isSyncing: Boolean,
    syncStatusMessage: String,
    documentCount: Int,
    openTaskCount: Int,
    availableUpdateVersion: String? = null,
    onQuickCapture: () -> Unit,
    onNewTypedNotebook: () -> Unit = {},
    onOpenWebClipper: () -> Unit = {},
    onOpenMeetingRecorder: () -> Unit,
    onOpenConverter: () -> Unit,
    onOpenBulkImport: () -> Unit = {},
    onScanNotebooksForTasks: () -> Unit,
    onSyncNow: () -> Unit,
    onCheckForUpdate: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onPairAccount: () -> Unit,
    companionShowHighlights: Boolean = false,
    companionShowAsk: Boolean = false,
    companionStatusSummary: String? = null,
    onOpenHighlights: () -> Unit = {},
    onOpenAsk: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Tools",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Cloud Status Banner
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val statusColor = when {
                        isSyncing -> StatusWarning
                        isAuthenticated -> StatusSuccess
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        color = statusColor.copy(alpha = 0.16f),
                        shape = CircleShape,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = statusColor
                                )
                            } else {
                                Icon(
                                    imageVector = if (isAuthenticated) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = statusColor,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isSyncing -> syncStatusMessage.ifBlank { "Syncing with reMarkable..." }
                                isAuthenticated -> "reMarkable Cloud Connected"
                                else -> "Not Connected to Cloud"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$documentCount docs • $openTaskCount open ${if (openTaskCount == 1) "task" else "tasks"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isAuthenticated) {
                        FilledTonalButton(
                            onClick = onSyncNow,
                            enabled = !isSyncing
                        ) {
                            Text("Sync")
                        }
                    } else {
                        Button(onClick = onPairAccount) {
                            Text("Pair")
                        }
                    }
                }
            }

            // Companion Features (only shown when companion provides matching capabilities)
            if (companionShowHighlights || companionShowAsk) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = companionStatusSummary ?: "Companion",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            if (companionShowHighlights) {
                                ToolRowItem(
                                    icon = Icons.Default.FormatQuote,
                                    title = "Highlights",
                                    subtitle = "Browse highlights across your entire library",
                                    onClick = onOpenHighlights
                                )
                            }
                            if (companionShowHighlights && companionShowAsk) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                                    modifier = Modifier.padding(start = 64.dp)
                                )
                            }
                            if (companionShowAsk) {
                                ToolRowItem(
                                    icon = Icons.Default.AutoAwesome,
                                    title = "Ask Library",
                                    subtitle = "Ask questions and jump straight to cited pages",
                                    onClick = onOpenAsk
                                )
                            }
                        }
                    }
                }
            }

            // Capture & Create
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Create & Capture",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        ToolRowItem(
                            icon = Icons.AutoMirrored.Filled.NoteAdd,
                            title = "New Typed Notebook",
                            subtitle = "Create a native notebook or import a Markdown (.md) file",
                            onClick = onNewTypedNotebook
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                        ToolRowItem(
                            icon = Icons.Default.EditNote,
                            title = "Quick Capture",
                            subtitle = "Add a task or append a timestamped note to Quick Notes",
                            onClick = onQuickCapture
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                        ToolRowItem(
                            icon = Icons.Default.Language,
                            title = "Save Web Page",
                            subtitle = "Convert any web link into a clean PDF for your tablet",
                            onClick = onOpenWebClipper
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                        ToolRowItem(
                            icon = Icons.Default.Mic,
                            title = "Record Meeting Notes",
                            subtitle = "Live transcription into a structured notebook",
                            onClick = onOpenMeetingRecorder
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                        ToolRowItem(
                            icon = Icons.Default.FlashOn,
                            title = "Optimize PDF, CBZ or Image",
                            subtitle = "Resize & split spreads for Paper Pro, RM2 or RM1",
                            onClick = onOpenConverter
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                        ToolRowItem(
                            icon = Icons.Default.LibraryAdd,
                            title = "Bulk Import Files",
                            subtitle = "Import multiple PDFs, EPUBs, Office files or images",
                            onClick = onOpenBulkImport
                        )
                    }
                }
            }

            // Library Maintenance
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Library Utilities",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        ToolRowItem(
                            icon = Icons.Default.DocumentScanner,
                            title = "Scan Notebooks for Tasks",
                            subtitle = "Find typed checkboxes, * items, and TODO lines",
                            onClick = onScanNotebooksForTasks
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                        ToolRowItem(
                            icon = Icons.Default.SystemUpdate,
                            title = if (availableUpdateVersion != null) "Update Available (v$availableUpdateVersion)" else "Check for App Updates",
                            subtitle = if (availableUpdateVersion != null) "Download & install the newest build in-app" else "Check server for newer Un-remarkable builds",
                            onClick = onCheckForUpdate
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                        ToolRowItem(
                            icon = Icons.Default.Settings,
                            title = "App Settings",
                            subtitle = "Theme, page-turn gestures, device profile & cache",
                            onClick = onOpenSettings
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ToolRowItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        )
    }
}
