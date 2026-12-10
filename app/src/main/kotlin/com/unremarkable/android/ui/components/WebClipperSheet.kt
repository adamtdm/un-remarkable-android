package com.unremarkable.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.unremarkable.android.web.WebCaptureMode
import com.unremarkable.android.web.WebPageParser
import com.unremarkable.core.model.DocumentItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebClipperSheet(
    initialUrl: String,
    initialTitle: String,
    folders: List<DocumentItem>,
    initialFolderId: String,
    isSaving: Boolean,
    progressMessage: String,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (url: String, title: String, folderId: String, mode: WebCaptureMode) -> Unit
) {
    var urlText by remember(initialUrl) { mutableStateOf(initialUrl) }
    var titleText by remember(initialTitle, initialUrl) { mutableStateOf(initialTitle) }
    var selectedFolderId by remember(initialFolderId) { mutableStateOf(initialFolderId) }
    var captureMode by remember { mutableStateOf(WebCaptureMode.READER_ARTICLE) }

    val domain = remember(urlText) { WebPageParser.hostFromUrl(urlText.trim()) }
    val canSubmit = !isSaving && urlText.trim().length >= 4

    ModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Save Web Page to reMarkable",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = domain.ifBlank { "Turn any web link into a clean PDF" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // URL Input
            OutlinedTextField(
                value = urlText,
                onValueChange = { urlText = it },
                enabled = !isSaving,
                singleLine = true,
                label = { Text("Web Link") },
                placeholder = { Text("https://example.com/article") },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Editable Title
            OutlinedTextField(
                value = titleText,
                onValueChange = { titleText = it },
                enabled = !isSaving,
                singleLine = true,
                label = { Text("Document Title (optional)") },
                placeholder = { Text("Auto-detected from page title") },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Format Selector (Reader Article vs Full Page)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "PDF Layout",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    WebCaptureMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = captureMode == mode,
                            onClick = { if (!isSaving) captureMode = mode },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = WebCaptureMode.entries.size)
                        ) {
                            Text(mode.label, maxLines = 1)
                        }
                    }
                }
                Text(
                    text = captureMode.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Destination Folder Picker
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Save to Folder",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = selectedFolderId.isEmpty(),
                        onClick = { if (!isSaving) selectedFolderId = "" },
                        label = { Text("Root Library") },
                        shape = CircleShape
                    )
                    folders.forEach { folder ->
                        FilterChip(
                            selected = selectedFolderId == folder.id,
                            onClick = { if (!isSaving) selectedFolderId = folder.id },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(folder.visibleName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = CircleShape
                        )
                    }
                }
            }

            // Progress State
            if (isSaving) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = progressMessage.ifBlank { "Converting web page..." },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Error State
            if (!errorMessage.isNullOrBlank() && !isSaving) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !isSaving,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        onSave(urlText.trim(), titleText.trim(), selectedFolderId, captureMode)
                    },
                    enabled = canSubmit,
                    modifier = Modifier
                        .weight(1.6f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = if (isSaving) "Saving..." else "Save to reMarkable",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
