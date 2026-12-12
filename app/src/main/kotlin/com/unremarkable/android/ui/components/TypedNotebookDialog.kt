package com.unremarkable.android.ui.components

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.render.TypedTextMarkdown
import java.nio.charset.StandardCharsets

/**
 * Dialog for creating a new native typed-text reMarkable notebook or importing a Markdown (`.md`) file.
 * Supports `---` on its own line as a page break.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewTypedNotebookDialog(
    folders: List<DocumentItem>,
    initialFolderId: String = "",
    initialTitle: String = "",
    initialMarkdown: String = "",
    isSaving: Boolean = false,
    onDismiss: () -> Unit,
    onCreate: (title: String, folderId: String, markdown: String) -> Unit
) {
    val context = LocalContext.current
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var markdown by remember(initialMarkdown) { mutableStateOf(initialMarkdown) }
    var selectedFolderId by remember(initialFolderId, folders) {
        mutableStateOf(
            if (initialFolderId.isNotEmpty() && folders.any { it.id == initialFolderId }) {
                initialFolderId
            } else {
                ""
            }
        )
    }
    var folderMenuExpanded by remember { mutableStateOf(false) }

    val pageCount = remember(markdown) {
        TypedTextMarkdown.pagesFromMarkdown(markdown).size.coerceAtLeast(1)
    }
    val selectedFolderName = remember(selectedFolderId, folders) {
        if (selectedFolderId.isEmpty()) "My files (root)"
        else folders.firstOrNull { it.id == selectedFolderId }?.visibleName ?: "My files (root)"
    }

    val markdownPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.readBytes().toString(StandardCharsets.UTF_8)
            }.orEmpty()
            var displayName: String? = null
            if (uri.scheme == "content") {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) displayName = cursor.getString(idx)
                    }
                }
            }
            val rawName = displayName ?: uri.path?.substringAfterLast('/') ?: "Imported Note"
            val strippedTitle = rawName
                .removeSuffix(".markdown")
                .removeSuffix(".md")
                .removeSuffix(".txt")
                .trim()
                .ifBlank { "Imported Note" }
            if (title.isBlank()) {
                title = strippedTitle
            }
            markdown = content
        } catch (e: Exception) {
            Toast.makeText(context, "Could not read file: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Text(
                text = "New Typed Notebook",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Notebook Title") },
                    placeholder = { Text("e.g. Project Plan") },
                    singleLine = true,
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                ExposedDropdownMenuBox(
                    expanded = folderMenuExpanded,
                    onExpandedChange = { if (!isSaving) folderMenuExpanded = !folderMenuExpanded }
                ) {
                    OutlinedTextField(
                        value = selectedFolderName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Folder") },
                        leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = folderMenuExpanded) },
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    ExposedDropdownMenu(
                        expanded = folderMenuExpanded,
                        onDismissRequest = { folderMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("My files (root)") },
                            onClick = {
                                selectedFolderId = ""
                                folderMenuExpanded = false
                            }
                        )
                        folders.forEach { folder ->
                            DropdownMenuItem(
                                text = { Text(folder.visibleName) },
                                onClick = {
                                    selectedFolderId = folder.id
                                    folderMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$pageCount ${if (pageCount == 1) "page" else "pages"} • --- starts a new page",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            markdownPicker.launch(
                                arrayOf("text/markdown", "text/x-markdown", "text/plain", "application/octet-stream")
                            )
                        },
                        enabled = !isSaving
                    ) {
                        Icon(
                            Icons.Default.Description,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Import .md")
                    }
                }

                OutlinedTextField(
                    value = markdown,
                    onValueChange = { markdown = it },
                    label = { Text("Text (Markdown supported)") },
                    placeholder = { Text("# Heading\n- [ ] Task item\n---\nSecond page...") },
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    shape = RoundedCornerShape(12.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val safeTitle = title.trim().ifBlank { "Untitled Notebook" }
                    onCreate(safeTitle, selectedFolderId, markdown)
                },
                enabled = !isSaving && (title.isNotBlank() || markdown.isNotBlank())
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Creating...")
                } else {
                    Text("Create Notebook")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Dialog for editing the typed text of a single notebook page from the Reader.
 * Handwriting strokes on the page are preserved by `RmWriter.replacingText`.
 */
@Composable
fun EditPageTextDialog(
    documentTitle: String,
    pageNumber: Int,
    initialMarkdown: String,
    isSaving: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (markdown: String) -> Unit
) {
    var draft by remember(initialMarkdown) { mutableStateOf(initialMarkdown) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Column {
                Text(
                    text = "Edit Page $pageNumber Text",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = documentTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Markdown supported (# Heading, ## Bold, - Bullet, - [ ] Task). Handwriting on this page is preserved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Enter typed text for this page...") },
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    shape = RoundedCornerShape(12.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(draft) },
                enabled = !isSaving
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Saving...")
                } else {
                    Text("Save")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text("Cancel")
            }
        }
    )
}
