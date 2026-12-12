package com.unremarkable.android.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.unremarkable.android.storage.TaskItem
import com.unremarkable.android.storage.TaskMarker
import com.unremarkable.core.model.DocumentItem
import kotlinx.coroutines.launch

enum class TaskFilter {
    OPEN,
    COMPLETED,
    ALL
}

private data class TaskNotebookGroup(
    val key: String,
    val title: String,
    val sourceDoc: DocumentItem?,
    val isQuickTasks: Boolean,
    val tasks: List<TaskItem>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    tasks: List<TaskItem>,
    documents: List<DocumentItem>,
    isScanning: Boolean = false,
    hasSideRail: Boolean = false,
    onAddTask: (String) -> Unit,
    onToggleTask: (TaskItem, Boolean) -> Unit,
    onDeleteTask: (TaskItem) -> Unit,
    onRestoreTask: (TaskItem) -> Unit,
    onMarkAllOpenComplete: () -> List<TaskItem>,
    onRestoreTasks: (List<TaskItem>) -> Unit,
    onScanNotebooks: () -> Unit,
    onSyncTasksNotebook: () -> Unit,
    onOpenDocumentAtPage: (DocumentItem, Int) -> Unit,
    onEditTask: (String, String) -> Unit = { _, _ -> },
    tasksNotebookSyncEnabled: Boolean = true,
    onToggleTasksNotebookSync: (Boolean) -> Unit = {},
    isCompanionMode: Boolean = false,
    isReadOnly: Boolean = false,
    companionBanner: String? = null,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var activeFilter by remember { mutableStateOf(TaskFilter.OPEN) }
    var quickInput by remember { mutableStateOf("") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskItem?>(null) }
    val collapsedGroups = remember { mutableStateMapOf<String, Boolean>() }

    val docsById = remember(documents) { documents.associateBy { it.id } }
    val openCount = remember(tasks) { tasks.count { !it.completed } }
    val completedCount = remember(tasks) { tasks.count { it.completed } }

    val visibleTasks = remember(tasks, activeFilter) {
        when (activeFilter) {
            TaskFilter.OPEN -> tasks.filter { !it.completed }
            TaskFilter.COMPLETED -> tasks.filter { it.completed }
            TaskFilter.ALL -> tasks
        }
    }

    val groupedTasks = remember(visibleTasks, docsById) {
        visibleTasks
            .groupBy { task ->
                val resolvedDoc = task.sourceDocId?.let { docsById[it] }
                if (resolvedDoc != null && !resolvedDoc.deleted) {
                    "doc:${resolvedDoc.id}"
                } else {
                    "quick:${task.sourceDocName}"
                }
            }
            .map { (groupKey, groupItems) ->
                val sample = groupItems.first()
                val doc = sample.sourceDocId?.let { docsById[it] }?.takeIf { !it.deleted }
                val isQuick = doc == null || sample.sourceDocName == TaskItem.QUICK_TASKS_GROUP_NAME
                TaskNotebookGroup(
                    key = groupKey,
                    title = doc?.visibleName ?: sample.sourceDocName,
                    sourceDoc = doc,
                    isQuickTasks = isQuick,
                    tasks = groupItems.sortedWith(
                        compareBy<TaskItem> { it.completed }
                            .thenByDescending { it.completedAt ?: it.createdAt }
                    )
                )
            }
            .sortedWith(
                compareBy<TaskNotebookGroup> { it.isQuickTasks }
                    .thenByDescending { group -> group.tasks.maxOfOrNull { it.completedAt ?: it.createdAt } ?: 0L }
            )
    }

    fun submitQuickTask() {
        if (isReadOnly) return
        val cleaned = quickInput.trim()
        if (cleaned.isEmpty()) return
        onAddTask(cleaned)
        quickInput = ""
        if (activeFilter == TaskFilter.COMPLETED) {
            activeFilter = TaskFilter.OPEN
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    editingTask?.let { target ->
        EditTaskDialog(
            initialText = target.text,
            onDismiss = { editingTask = null },
            onSave = { updatedText ->
                val cleaned = updatedText.trim()
                if (cleaned.isNotEmpty() && cleaned != target.text) {
                    onEditTask(target.id, cleaned)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                editingTask = null
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Tasks",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Text(
                                text = if (openCount == 0) "All clear" else "$openCount open",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = if (isCompanionMode || tasksNotebookSyncEnabled) onSyncTasksNotebook else onScanNotebooks,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isCompanionMode) "Refresh" else if (tasksNotebookSyncEnabled) "Sync" else "Scan",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More task options")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            if (!isCompanionMode) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Keep Tasks synced from 'Tasks' notebook",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    },
                                    trailingIcon = {
                                        Switch(
                                            checked = tasksNotebookSyncEnabled,
                                            onCheckedChange = null
                                        )
                                    },
                                    onClick = {
                                        val next = !tasksNotebookSyncEnabled
                                        showOverflowMenu = false
                                        onToggleTasksNotebookSync(next)
                                        coroutineScope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar(
                                                message = if (next) {
                                                    "Syncing tasks from 'Tasks' notebook"
                                                } else {
                                                    "'Tasks' notebook sync paused"
                                                },
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Sync from 'Tasks' notebook") },
                                    enabled = tasksNotebookSyncEnabled,
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onSyncTasksNotebook()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Scan notebooks for tasks") },
                                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onScanNotebooks()
                                    }
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Refresh from companion") },
                                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onSyncTasksNotebook()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Mark all open complete") },
                                enabled = openCount > 0 && !isReadOnly,
                                leadingIcon = { Icon(Icons.Default.DoneAll, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    val changed = onMarkAllOpenComplete()
                                    if (changed.isNotEmpty()) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        coroutineScope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            val res = snackbarHostState.showSnackbar(
                                                message = "Completed ${changed.size} ${if (changed.size == 1) "task" else "tasks"}",
                                                actionLabel = "Undo",
                                                duration = SnackbarDuration.Short
                                            )
                                            if (res == SnackbarResult.ActionPerformed) {
                                                onRestoreTasks(changed)
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                windowInsets = if (hasSideRail) WindowInsets.statusBars else TopAppBarDefaults.windowInsets
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            if (!companionBanner.isNullOrBlank()) {
                Surface(
                    color = if (isReadOnly) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (isReadOnly) Icons.Default.CloudOff else Icons.Default.CloudDone,
                            contentDescription = null,
                            tint = if (isReadOnly) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (isReadOnly) "$companionBanner (read-only)" else companionBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isReadOnly) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            // Open / Completed / All filter strip (matches webapp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = activeFilter == TaskFilter.OPEN,
                    onClick = { activeFilter = TaskFilter.OPEN },
                    label = { Text("Open ($openCount)") },
                    shape = CircleShape
                )
                FilterChip(
                    selected = activeFilter == TaskFilter.COMPLETED,
                    onClick = { activeFilter = TaskFilter.COMPLETED },
                    label = { Text("Completed ($completedCount)") },
                    shape = CircleShape
                )
                FilterChip(
                    selected = activeFilter == TaskFilter.ALL,
                    onClick = { activeFilter = TaskFilter.ALL },
                    label = { Text("All (${tasks.size})") },
                    shape = CircleShape
                )
            }

            // Main Notebook-Grouped Checklist
            PullToRefreshBox(
                isRefreshing = isScanning,
                onRefresh = onScanNotebooks,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (groupedTasks.isEmpty()) {
                    TasksEmptyState(
                        activeFilter = activeFilter,
                        totalTasks = tasks.size,
                        tasksNotebookSyncEnabled = tasksNotebookSyncEnabled,
                        onScanNotebooks = onScanNotebooks
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(groupedTasks, key = { it.key }) { group ->
                            val isCollapsed = collapsedGroups[group.key] == true
                            NotebookTaskGroupCard(
                                group = group,
                                isCollapsed = isCollapsed,
                                isReadOnly = isReadOnly,
                                onToggleCollapse = {
                                    collapsedGroups[group.key] = !isCollapsed
                                },
                                onOpenNotebook = { doc ->
                                    onOpenDocumentAtPage(doc, doc.lastOpenedPage)
                                },
                                onOpenPage = { doc, pageIndex ->
                                    onOpenDocumentAtPage(doc, pageIndex)
                                },
                                onToggleTask = { task, checked ->
                                    if (isReadOnly) return@NotebookTaskGroupCard
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleTask(task, checked)
                                    coroutineScope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        val res = snackbarHostState.showSnackbar(
                                            message = if (checked) "Completed \"${task.text.take(36)}\"" else "Reopened task",
                                            actionLabel = "Undo",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            onToggleTask(task, !checked)
                                        }
                                    }
                                },
                                onEditTask = { task ->
                                    if (!isReadOnly) {
                                        editingTask = task
                                    }
                                },
                                onDeleteTask = { task ->
                                    if (isReadOnly) return@NotebookTaskGroupCard
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onDeleteTask(task)
                                    coroutineScope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        val res = snackbarHostState.showSnackbar(
                                            message = "Task removed",
                                            actionLabel = if (isCompanionMode) null else "Undo",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            onRestoreTask(task)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Sticky Thumb-Reach Quick-Add Bar (hidden when read-only offline)
            if (!isReadOnly) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                BasicTextField(
                                    value = quickInput,
                                    onValueChange = { quickInput = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { submitQuickTask() }),
                                    modifier = Modifier.fillMaxWidth(),
                                    decorationBox = { inner ->
                                        if (quickInput.isEmpty()) {
                                            Text(
                                                text = "Add a task...",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        inner()
                                    }
                                )
                            }
                        }

                        FilledIconButton(
                            onClick = { submitQuickTask() },
                            enabled = quickInput.isNotBlank(),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ArrowUpward,
                                contentDescription = "Add task"
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotebookTaskGroupCard(
    group: TaskNotebookGroup,
    isCollapsed: Boolean,
    isReadOnly: Boolean = false,
    onToggleCollapse: () -> Unit,
    onOpenNotebook: (DocumentItem) -> Unit,
    onOpenPage: (DocumentItem, Int) -> Unit,
    onToggleTask: (TaskItem, Boolean) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onDeleteTask: (TaskItem) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Group Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                    .clickable(onClick = onToggleCollapse)
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (group.isQuickTasks) Icons.Default.Bolt else Icons.Default.EditNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${group.tasks.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (group.sourceDoc != null) {
                    TextButton(
                        onClick = { onOpenNotebook(group.sourceDoc) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text("Open", style = MaterialTheme.typography.labelMedium)
                        Spacer(modifier = Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Open ${group.title}",
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Icon(
                    imageVector = if (isCollapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                    contentDescription = if (isCollapsed) "Expand group" else "Collapse group",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }

            AnimatedVisibility(
                visible = !isCollapsed,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    group.tasks.forEachIndexed { idx, task ->
                        key(task.id) {
                            if (idx > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                                    modifier = Modifier.padding(start = 52.dp)
                                )
                            }

                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (!isReadOnly && value == SwipeToDismissBoxValue.EndToStart) {
                                        onDeleteTask(task)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            )

                            SwipeToDismissBox(
                                state = dismissState,
                                enableDismissFromStartToEnd = false,
                                enableDismissFromEndToStart = !isReadOnly,
                                backgroundContent = {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.errorContainer)
                                            .padding(horizontal = 20.dp),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete task",
                                            tint = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            ) {
                                TaskChecklistRow(
                                    task = task,
                                    sourceDoc = group.sourceDoc,
                                    isReadOnly = isReadOnly,
                                    onToggle = { checked -> onToggleTask(task, checked) },
                                    onJumpToPage = { doc -> onOpenPage(doc, task.sourcePageIndex) },
                                    onEdit = { onEditTask(task) },
                                    onDelete = { onDeleteTask(task) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskChecklistRow(
    task: TaskItem,
    sourceDoc: DocumentItem?,
    isReadOnly: Boolean = false,
    onToggle: (Boolean) -> Unit,
    onJumpToPage: (DocumentItem) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clickable(enabled = !isReadOnly) { onToggle(!task.completed) }
            .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Full 48dp minimum touch target Checkbox
        Checkbox(
            checked = task.completed,
            enabled = !isReadOnly,
            onCheckedChange = if (isReadOnly) null else onToggle,
            modifier = Modifier.semantics {
                contentDescription = if (task.completed) {
                    "Mark ${task.text} as open"
                } else {
                    "Mark ${task.text} as complete"
                }
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp, horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = task.text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None
                ),
                color = if (task.completed) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val markerLabel = when (task.marker) {
                    TaskMarker.CHECKBOX -> "Checkbox"
                    TaskMarker.STAR -> "Starred (*)"
                    TaskMarker.TODO -> "TODO"
                    TaskMarker.QUICK -> "Quick task"
                }
                Text(
                    text = markerLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (sourceDoc != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onJumpToPage(sourceDoc) }
                    ) {
                        Text(
                            text = "p. ${task.sourcePageIndex + 1} ↗",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        if (!isReadOnly) {
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "Edit task",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Delete task",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun EditTaskDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(initialText) { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit task") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Task") },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (draft.trim().isNotEmpty()) {
                            onSave(draft)
                        }
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(draft) },
                enabled = draft.trim().isNotEmpty()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun TasksEmptyState(
    activeFilter: TaskFilter,
    totalTasks: Int,
    tasksNotebookSyncEnabled: Boolean,
    onScanNotebooks: () -> Unit
) {
    val showingCompleted = activeFilter == TaskFilter.COMPLETED
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = if (activeFilter == TaskFilter.OPEN && totalTasks > 0) {
                    Icons.Default.CheckCircleOutline
                } else {
                    Icons.Default.Checklist
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = when {
                    showingCompleted -> "No completed tasks yet"
                    activeFilter == TaskFilter.OPEN && totalTasks > 0 -> "All caught up"
                    else -> "No tasks yet"
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = when {
                    showingCompleted -> "Check off open items and they will collect here."
                    activeFilter == TaskFilter.OPEN && totalTasks > 0 ->
                        "Every open task is checked off. Add a new one below or switch to All to review completed tasks."
                    tasksNotebookSyncEnabled ->
                        "Tasks sync from the 'Tasks' notebook on your main page, or scan your synced notebooks locally."
                    else ->
                        "'Tasks' notebook sync is paused. Pull down or tap Scan below to extract typed tasks from your synced notebooks."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (!showingCompleted) {
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(onClick = onScanNotebooks) {
                    Icon(
                        imageVector = Icons.Default.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (tasksNotebookSyncEnabled) "Sync Tasks Notebook" else "Scan Notebooks")
                }
            }
        }
    }
}
