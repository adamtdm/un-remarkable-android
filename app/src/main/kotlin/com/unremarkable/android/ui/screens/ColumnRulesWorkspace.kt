package com.unremarkable.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.unremarkable.android.R
import com.unremarkable.android.render.rememberCoverThumbnail
import com.unremarkable.android.storage.AccentColorPreset
import com.unremarkable.android.storage.TaskItem
import com.unremarkable.android.ui.theme.resolveAccentColors
import com.unremarkable.android.update.RemoteReleaseInfo
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.model.DocumentItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Exact "Column Rules" visual tokens matching the Experimental Mac App UI (v0.36):
 * monochrome paper ground, 0dp geometry, 1dp hairline column dividers, 1dp full-ink row rules,
 * tabular monospace chrome, and flat pink accent.
 */
data class ColumnRulesPalette(
    val bg: Color,
    val raised: Color,
    val hairline: Color,
    val borderStrong: Color,
    val rule: Color,
    val ink: Color,
    val inkSec: Color,
    val inkMuted: Color,
    val accent: Color,
    val onAccent: Color
)

private val ColumnRulesDark = ColumnRulesPalette(
    bg = Color(0xFF0B0B0C),
    raised = Color(0xFF19191B),
    hairline = Color(0xFF26272A),
    borderStrong = Color(0xFF4A4B4F),
    rule = Color(0xFFD9D9D6),
    ink = Color(0xFFF1F1EE),
    inkSec = Color(0xFFB5B6B9),
    inkMuted = Color(0xFF8C8E93),
    accent = Color(0xFFFF4D94),
    onAccent = Color(0xFF0B0B0C)
)

private val ColumnRulesLight = ColumnRulesPalette(
    bg = Color(0xFFFFFFFF),
    raised = Color(0xFFF3F3F2),
    hairline = Color(0xFFE3E3E3),
    borderStrong = Color(0xFFBDBDBD),
    rule = Color(0xFF0A0A0A),
    ink = Color(0xFF0A0A0A),
    inkSec = Color(0xFF4A4A4A),
    inkMuted = Color(0xFF6E6E6E),
    accent = Color(0xFFE0006B),
    onAccent = Color(0xFFFFFFFF)
)

private enum class CrPhoneTab(val label: String) {
    LIBRARY("library"),
    TODAY("today"),
    TASKS("tasks"),
    TABLET("tablet")
}

private enum class CrMainSection(val label: String) {
    LIBRARY("library"),
    TASKS("tasks")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColumnRulesWorkspace(
    darkTheme: Boolean,
    accentPreset: AccentColorPreset = AccentColorPreset.DEFAULT,
    customAccentHex: String = "#FF4D94",
    documents: List<DocumentItem>,
    tasks: List<TaskItem>,
    isAuthenticated: Boolean,
    isSyncing: Boolean,
    isScanningTasks: Boolean,
    syncStatusMessage: String,
    syncGeneration: Long,
    currentFolderId: String,
    availableUpdate: RemoteReleaseInfo?,
    blobStore: BlobStore?,
    onOpenFolder: (String) -> Unit,
    onOpenDocument: (DocumentItem) -> Unit,
    onOpenDocumentAtPage: (DocumentItem, Int) -> Unit,
    onSyncNow: () -> Unit,
    onPairAccount: () -> Unit,
    onQuickCapture: () -> Unit,
    onOpenWebClipper: () -> Unit,
    onOpenMeetingRecorder: () -> Unit,
    onOpenConverter: () -> Unit,
    onOpenBulkImport: () -> Unit = {},
    onOptimizeDocument: (DocumentItem) -> Unit,
    onOpenSettings: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onAddTask: (String) -> Unit,
    onToggleTask: (TaskItem, Boolean) -> Unit,
    onDeleteTask: (TaskItem) -> Unit,
    onRestoreTask: (TaskItem) -> Unit,
    onMarkAllTasksComplete: () -> List<TaskItem>,
    onRestoreTasks: (List<TaskItem>) -> Unit,
    onScanNotebooksForTasks: () -> Unit,
    onSyncTasksNotebook: () -> Unit,
    onTogglePin: (DocumentItem) -> Unit,
    onRenameDocument: (DocumentItem, String) -> Unit,
    onDeleteDocument: (DocumentItem) -> Unit,
    onRestoreDocument: (DocumentItem) -> Unit,
    onCreateFolder: (name: String, parentId: String) -> Unit = { _, _ -> },
    onMoveDocuments: (docIds: List<String>, destFolderId: String) -> Unit = { _, _ -> },
    onEditTask: (String, String) -> Unit = { _, _ -> },
    tasksNotebookSyncEnabled: Boolean = true,
    onToggleTasksNotebookSync: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val resolvedAccent = remember(darkTheme, accentPreset, customAccentHex) {
        resolveAccentColors(
            preset = accentPreset,
            customHex = customAccentHex,
            darkTheme = darkTheme,
            experimentalUi = true
        )
    }
    val palette = (if (darkTheme) ColumnRulesDark else ColumnRulesLight).copy(
        accent = resolvedAccent.accent,
        onAccent = resolvedAccent.onAccent
    )
    val configuration = LocalConfiguration.current
    val screenWidthDp = configuration.screenWidthDp
    val isUnfolded = screenWidthDp >= 600
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    // Form-factor-aware collapsible column defaults:
    // - Unfolded phone (600..959dp): Library + Today expanded, Tablet folded to 34dp vertical rail (1-tap expand!)
    // - Large tablet (>=960dp): all 3 columns expanded
    var todayCollapsed by remember(isUnfolded) { mutableStateOf(false) }
    var tabletCollapsed by remember(screenWidthDp >= 960) { mutableStateOf(screenWidthDp < 960) }

    var activeMainSection by remember { mutableStateOf(CrMainSection.LIBRARY) }
    var activePhoneTab by remember { mutableStateOf(CrPhoneTab.LIBRARY) }

    var searchQuery by remember { mutableStateOf("") }
    var isPhoneSearchOpen by remember { mutableStateOf(false) }
    var selectedFilter by remember { mutableStateOf(DocumentFilter.ALL) }
    var sortMode by remember { mutableStateOf(LibrarySort.MODIFIED) }
    var viewMode by remember { mutableStateOf(LibraryViewMode.GRID) }

    var showSortMenu by remember { mutableStateOf(false) }
    var showNewMenu by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var contextMenuDoc by remember { mutableStateOf<DocumentItem?>(null) }
    var docsPendingMove by remember { mutableStateOf<List<DocumentItem>>(emptyList()) }
    var docPendingDelete by remember { mutableStateOf<DocumentItem?>(null) }
    var docPendingRename by remember { mutableStateOf<DocumentItem?>(null) }

    // Live clock for "today" & "tablet" top bands (updates every 30s)
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val openTasks = remember(tasks) { tasks.filter { !it.completed } }
    val activeDocs = remember(documents) { documents.filter { !it.deleted && it.parent != "trash" } }
    val nonFolderDocs = remember(activeDocs) { activeDocs.filter { !it.isFolder } }
    val rootFolders = remember(activeDocs) {
        activeDocs.filter { it.isFolder && it.parent.isEmpty() }
            .sortedBy { it.visibleName.lowercase(Locale.US) }
    }
    val docsById = remember(activeDocs) { activeDocs.associateBy { it.id } }
    val currentFolder = remember(docsById, currentFolderId) { docsById[currentFolderId] }

    val topPickupDoc = remember(nonFolderDocs) {
        nonFolderDocs
            .sortedByDescending { it.lastModified }
            .firstOrNull()
    }

    BackHandler(
        enabled = isPhoneSearchOpen || searchQuery.isNotEmpty() || currentFolderId.isNotEmpty() ||
            (!isUnfolded && activePhoneTab != CrPhoneTab.LIBRARY) ||
            (isUnfolded && activeMainSection != CrMainSection.LIBRARY)
    ) {
        when {
            searchQuery.isNotEmpty() -> searchQuery = ""
            isPhoneSearchOpen -> isPhoneSearchOpen = false
            currentFolderId.isNotEmpty() -> onOpenFolder(currentFolder?.parent.orEmpty())
            !isUnfolded && activePhoneTab != CrPhoneTab.LIBRARY -> activePhoneTab = CrPhoneTab.LIBRARY
            isUnfolded && activeMainSection != CrMainSection.LIBRARY -> activeMainSection = CrMainSection.LIBRARY
        }
    }

    fun showUndoTaskToggle(task: TaskItem, checked: Boolean) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onToggleTask(task, checked)
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = if (checked) "completed \"${task.text.take(36)}\"" else "reopened task",
                actionLabel = "undo",
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                onToggleTask(task, !checked)
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = palette.bg,
        bottomBar = {
            if (!isUnfolded) {
                ColumnRulesPhoneBottomBar(
                    palette = palette,
                    activeTab = activePhoneTab,
                    openTaskCount = openTasks.size,
                    hasUpdate = availableUpdate != null,
                    onSelectTab = { tab ->
                        if (tab == CrPhoneTab.LIBRARY && activePhoneTab == CrPhoneTab.LIBRARY) {
                            onOpenFolder("")
                        }
                        activePhoneTab = tab
                    }
                )
            }
        },
        floatingActionButton = {
            if (!isUnfolded && activePhoneTab == CrPhoneTab.LIBRARY) {
                Surface(
                    color = palette.accent,
                    contentColor = palette.onAccent,
                    shape = RectangleShape,
                    modifier = Modifier
                        .size(48.dp)
                        .clickable { showNewMenu = true }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Add, contentDescription = "new item", modifier = Modifier.size(22.dp))
                    }
                }
            }
        },
        modifier = modifier
    ) { scaffoldPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.bg)
                .statusBarsPadding()
                .padding(bottom = scaffoldPadding.calculateBottomPadding())
        ) {
            if (isUnfolded) {
                // === UNFOLDED FOLDABLE / TABLET: UNIFIED MAC COLUMN-RULES TOOLBAR ===
                ColumnRulesUnfoldedToolbar(
                    palette = palette,
                    activeSection = activeMainSection,
                    openTaskCount = openTasks.size,
                    searchQuery = searchQuery,
                    isSyncing = isSyncing,
                    hasUpdate = availableUpdate != null,
                    onSearchChange = {
                        searchQuery = it
                        if (it.isNotEmpty()) activeMainSection = CrMainSection.LIBRARY
                    },
                    onSelectSection = { activeMainSection = it },
                    onGoHome = {
                        searchQuery = ""
                        selectedFilter = DocumentFilter.ALL
                        activeMainSection = CrMainSection.LIBRARY
                        onOpenFolder("")
                    },
                    onOpenNew = { showNewMenu = true },
                    onSyncNow = onSyncNow,
                    onOpenSettings = onOpenSettings
                )

                // === MULTI-COLUMN WORKSPACE WITH 1dp VERTICAL HAIRLINES & COLLAPSIBLE 34dp RAILS ===
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    // Main Column (Library or Full Tasks)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        if (activeMainSection == CrMainSection.TASKS) {
                            ColumnRulesTasksPane(
                                palette = palette,
                                tasks = tasks,
                                documents = activeDocs,
                                isScanning = isScanningTasks,
                                onAddTask = onAddTask,
                                onToggleTask = ::showUndoTaskToggle,
                                onDeleteTask = { t ->
                                    onDeleteTask(t)
                                    coroutineScope.launch {
                                        val res = snackbarHostState.showSnackbar("task removed", "undo", duration = SnackbarDuration.Short)
                                        if (res == SnackbarResult.ActionPerformed) onRestoreTask(t)
                                    }
                                },
                                onMarkAllComplete = {
                                    val changed = onMarkAllTasksComplete()
                                    if (changed.isNotEmpty()) {
                                        coroutineScope.launch {
                                            val res = snackbarHostState.showSnackbar("completed ${changed.size} tasks", "undo", duration = SnackbarDuration.Short)
                                            if (res == SnackbarResult.ActionPerformed) onRestoreTasks(changed)
                                        }
                                    }
                                },
                                onScanNotebooks = onScanNotebooksForTasks,
                                onSyncTasksNotebook = onSyncTasksNotebook,
                                onOpenDocumentAtPage = onOpenDocumentAtPage,
                                onEditTask = onEditTask,
                                tasksNotebookSyncEnabled = tasksNotebookSyncEnabled,
                                onToggleTasksNotebookSync = onToggleTasksNotebookSync
                            )
                        } else {
                            val coverCols = when {
                                todayCollapsed && tabletCollapsed -> 4
                                todayCollapsed || tabletCollapsed -> 3
                                else -> 2
                            }
                            ColumnRulesLibraryPane(
                                palette = palette,
                                documents = activeDocs,
                                currentFolderId = currentFolderId,
                                currentFolder = currentFolder,
                                topPickupDoc = topPickupDoc,
                                searchQuery = searchQuery,
                                selectedFilter = selectedFilter,
                                sortMode = sortMode,
                                viewMode = viewMode,
                                isSyncing = isSyncing,
                                isAuthenticated = isAuthenticated,
                                gridColumns = coverCols,
                                twoColFolders = true,
                                blobStore = blobStore,
                                showSortMenu = showSortMenu,
                                onToggleSortMenu = { showSortMenu = it },
                                onSelectFilter = { selectedFilter = it },
                                onSelectSort = { sortMode = it },
                                onToggleViewMode = {
                                    viewMode = if (viewMode == LibraryViewMode.GRID) LibraryViewMode.LIST else LibraryViewMode.GRID
                                },
                                onOpenFolder = onOpenFolder,
                                onOpenDocument = onOpenDocument,
                                onLongClickDoc = { doc ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    contextMenuDoc = doc
                                },
                                onSyncNow = onSyncNow,
                                onPairAccount = onPairAccount
                            )
                        }
                    }

                    // Column 3: "today" (collapsible to 34dp vertical rail)
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(palette.hairline)
                    )
                    if (todayCollapsed) {
                        ColumnRulesCollapsedRail(
                            palette = palette,
                            label = "today",
                            badge = if (openTasks.isNotEmpty()) "${openTasks.size}" else null,
                            onExpand = { todayCollapsed = false }
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .width(236.dp)
                                .fillMaxHeight()
                        ) {
                            ColumnRulesTodayPane(
                                palette = palette,
                                nowMs = nowMs,
                                openTasks = openTasks,
                                recentDocs = nonFolderDocs.sortedByDescending { it.lastModified }.take(8),
                                docsById = docsById,
                                showCollapseButton = true,
                                onCollapse = { todayCollapsed = true },
                                onAddTask = onAddTask,
                                onToggleTask = ::showUndoTaskToggle,
                                onOpenAllTasks = { activeMainSection = CrMainSection.TASKS },
                                onOpenDocument = onOpenDocument,
                                onOpenDocumentAtPage = onOpenDocumentAtPage
                            )
                        }
                    }

                    // Column 4: "tablet" (collapsible to 34dp vertical rail)
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(palette.hairline)
                    )
                    if (tabletCollapsed) {
                        ColumnRulesCollapsedRail(
                            palette = palette,
                            label = "tablet",
                            badge = if (availableUpdate != null) "!" else null,
                            onExpand = { tabletCollapsed = false }
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .width(224.dp)
                                .fillMaxHeight()
                        ) {
                            ColumnRulesTabletPane(
                                palette = palette,
                                nowMs = nowMs,
                                isAuthenticated = isAuthenticated,
                                isSyncing = isSyncing,
                                syncStatusMessage = syncStatusMessage,
                                syncGeneration = syncGeneration,
                                itemCount = nonFolderDocs.size,
                                rootFolders = rootFolders,
                                allNonFolders = nonFolderDocs,
                                availableUpdate = availableUpdate,
                                showCollapseButton = true,
                                onCollapse = { tabletCollapsed = true },
                                onSyncNow = onSyncNow,
                                onPairAccount = onPairAccount,
                                onCheckForUpdate = onCheckForUpdate,
                                onOpenFolder = { fid ->
                                    activeMainSection = CrMainSection.LIBRARY
                                    onOpenFolder(fid)
                                },
                                onSelectFilter = { filter ->
                                    activeMainSection = CrMainSection.LIBRARY
                                    onOpenFolder("")
                                    selectedFilter = filter
                                },
                                onQuickCapture = onQuickCapture,
                                onOpenWebClipper = onOpenWebClipper,
                                onOpenMeetingRecorder = onOpenMeetingRecorder,
                                onOpenConverter = onOpenConverter,
                                onOpenBulkImport = onOpenBulkImport,
                                onOpenSettings = onOpenSettings
                            )
                        }
                    }
                }
            } else {
                // === FOLDED / STANDARD PHONE: COLUMN RULES 4-PANE FORM FACTOR ===
                ColumnRulesPhoneTopBar(
                    palette = palette,
                    activeTab = activePhoneTab,
                    currentFolder = currentFolder,
                    itemCount = nonFolderDocs.size,
                    openTaskCount = openTasks.size,
                    isSearchOpen = isPhoneSearchOpen,
                    searchQuery = searchQuery,
                    isSyncing = isSyncing,
                    onSearchChange = { searchQuery = it },
                    onToggleSearch = { open ->
                        isPhoneSearchOpen = open
                        if (!open) searchQuery = ""
                    },
                    onNavigateUp = { onOpenFolder(currentFolder?.parent.orEmpty()) },
                    onSyncNow = onSyncNow,
                    onOpenSettings = onOpenSettings
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    when (activePhoneTab) {
                        CrPhoneTab.LIBRARY -> {
                            ColumnRulesLibraryPane(
                                palette = palette,
                                documents = activeDocs,
                                currentFolderId = currentFolderId,
                                currentFolder = currentFolder,
                                topPickupDoc = topPickupDoc,
                                searchQuery = searchQuery,
                                selectedFilter = selectedFilter,
                                sortMode = sortMode,
                                viewMode = viewMode,
                                isSyncing = isSyncing,
                                isAuthenticated = isAuthenticated,
                                gridColumns = 2,
                                twoColFolders = false,
                                blobStore = blobStore,
                                showSortMenu = showSortMenu,
                                onToggleSortMenu = { showSortMenu = it },
                                onSelectFilter = { selectedFilter = it },
                                onSelectSort = { sortMode = it },
                                onToggleViewMode = {
                                    viewMode = if (viewMode == LibraryViewMode.GRID) LibraryViewMode.LIST else LibraryViewMode.GRID
                                },
                                onOpenFolder = onOpenFolder,
                                onOpenDocument = onOpenDocument,
                                onLongClickDoc = { doc ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    contextMenuDoc = doc
                                },
                                onSyncNow = onSyncNow,
                                onPairAccount = onPairAccount
                            )
                        }
                        CrPhoneTab.TODAY -> {
                            ColumnRulesTodayPane(
                                palette = palette,
                                nowMs = nowMs,
                                openTasks = openTasks,
                                recentDocs = nonFolderDocs.sortedByDescending { it.lastModified }.take(8),
                                docsById = docsById,
                                showCollapseButton = false,
                                onCollapse = {},
                                onAddTask = onAddTask,
                                onToggleTask = ::showUndoTaskToggle,
                                onOpenAllTasks = { activePhoneTab = CrPhoneTab.TASKS },
                                onOpenDocument = onOpenDocument,
                                onOpenDocumentAtPage = onOpenDocumentAtPage
                            )
                        }
                        CrPhoneTab.TASKS -> {
                            ColumnRulesTasksPane(
                                palette = palette,
                                tasks = tasks,
                                documents = activeDocs,
                                isScanning = isScanningTasks,
                                onAddTask = onAddTask,
                                onToggleTask = ::showUndoTaskToggle,
                                onDeleteTask = { t ->
                                    onDeleteTask(t)
                                    coroutineScope.launch {
                                        val res = snackbarHostState.showSnackbar("task removed", "undo", duration = SnackbarDuration.Short)
                                        if (res == SnackbarResult.ActionPerformed) onRestoreTask(t)
                                    }
                                },
                                onMarkAllComplete = {
                                    val changed = onMarkAllTasksComplete()
                                    if (changed.isNotEmpty()) {
                                        coroutineScope.launch {
                                            val res = snackbarHostState.showSnackbar("completed ${changed.size} tasks", "undo", duration = SnackbarDuration.Short)
                                            if (res == SnackbarResult.ActionPerformed) onRestoreTasks(changed)
                                        }
                                    }
                                },
                                onScanNotebooks = onScanNotebooksForTasks,
                                onSyncTasksNotebook = onSyncTasksNotebook,
                                onOpenDocumentAtPage = onOpenDocumentAtPage,
                                onEditTask = onEditTask,
                                tasksNotebookSyncEnabled = tasksNotebookSyncEnabled,
                                onToggleTasksNotebookSync = onToggleTasksNotebookSync
                            )
                        }
                        CrPhoneTab.TABLET -> {
                            ColumnRulesTabletPane(
                                palette = palette,
                                nowMs = nowMs,
                                isAuthenticated = isAuthenticated,
                                isSyncing = isSyncing,
                                syncStatusMessage = syncStatusMessage,
                                syncGeneration = syncGeneration,
                                itemCount = nonFolderDocs.size,
                                rootFolders = rootFolders,
                                allNonFolders = nonFolderDocs,
                                availableUpdate = availableUpdate,
                                showCollapseButton = false,
                                onCollapse = {},
                                onSyncNow = onSyncNow,
                                onPairAccount = onPairAccount,
                                onCheckForUpdate = onCheckForUpdate,
                                onOpenFolder = { fid ->
                                    activePhoneTab = CrPhoneTab.LIBRARY
                                    onOpenFolder(fid)
                                },
                                onSelectFilter = { filter ->
                                    activePhoneTab = CrPhoneTab.LIBRARY
                                    onOpenFolder("")
                                    selectedFilter = filter
                                },
                                onQuickCapture = onQuickCapture,
                                onOpenWebClipper = onOpenWebClipper,
                                onOpenMeetingRecorder = onOpenMeetingRecorder,
                                onOpenConverter = onOpenConverter,
                                onOpenBulkImport = onOpenBulkImport,
                                onOpenSettings = onOpenSettings
                            )
                        }
                    }
                }
            }
        }
    }

    // === NEW ACTION SHEET (Square Column Rules Style) ===
    if (showNewMenu) {
        ModalBottomSheet(
            onDismissRequest = { showNewMenu = false },
            shape = RectangleShape,
            containerColor = palette.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, palette.rule)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .padding(bottom = 18.dp)
            ) {
                Text(
                    text = "new item",
                    style = crMonoStyle(palette.ink, 13.sp, FontWeight.Medium),
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                CrRuledRow(palette, "new folder", "→") {
                    showNewMenu = false; showNewFolderDialog = true
                }
                CrRuledRow(palette, "quick capture (task or note)", "→") {
                    showNewMenu = false; onQuickCapture()
                }
                CrRuledRow(palette, "save web page (url to pdf)", "→") {
                    showNewMenu = false; onOpenWebClipper()
                }
                CrRuledRow(palette, "record meeting notes", "→") {
                    showNewMenu = false; onOpenMeetingRecorder()
                }
                CrRuledRow(palette, "optimize pdf / cbz / image", "→") {
                    showNewMenu = false; onOpenConverter()
                }
                CrRuledRow(palette, "bulk import files", "→") {
                    showNewMenu = false; onOpenBulkImport()
                }
            }
        }
    }

    // === ITEM CONTEXT MENU SHEET ===
    if (contextMenuDoc != null) {
        val doc = contextMenuDoc!!
        ModalBottomSheet(
            onDismissRequest = { contextMenuDoc = null },
            shape = RectangleShape,
            containerColor = palette.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, palette.rule)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .padding(bottom = 18.dp)
            ) {
                Text(
                    text = doc.visibleName,
                    style = crMonoStyle(palette.ink, 13.sp, FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                CrRuledRow(palette, if (doc.isFolder) "open folder" else "open & read", "→") {
                    contextMenuDoc = null
                    if (doc.isFolder) onOpenFolder(doc.id) else onOpenDocument(doc)
                }
                CrRuledRow(palette, if (doc.pinned) "unpin" else "pin", if (doc.pinned) "★" else "☆") {
                    contextMenuDoc = null
                    onTogglePin(doc)
                }
                CrRuledRow(palette, "rename", "✎") {
                    contextMenuDoc = null
                    docPendingRename = doc
                }
                if (!isProtectedRootTasksNotebook(doc)) {
                    CrRuledRow(palette, "move to folder...", "↳") {
                        contextMenuDoc = null
                        docsPendingMove = listOf(doc)
                    }
                }
                if (!doc.isFolder) {
                    CrRuledRow(palette, "optimize for remarkable", "⚡") {
                        contextMenuDoc = null
                        onOptimizeDocument(doc)
                    }
                }
                CrRuledRow(palette, "delete", "✕", titleColor = palette.accent) {
                    contextMenuDoc = null
                    docPendingDelete = doc
                }
            }
        }
    }

    if (docPendingDelete != null) {
        val target = docPendingDelete!!
        AlertDialog(
            onDismissRequest = { docPendingDelete = null },
            shape = RectangleShape,
            containerColor = palette.bg,
            title = { Text("delete \"${target.visibleName}\"?", style = crMonoStyle(palette.ink, 14.sp, FontWeight.Medium)) },
            text = { Text("item will be moved to trash. you can undo right after.", style = crMonoStyle(palette.inkMuted, 12.sp)) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteDocument(target)
                    docPendingDelete = null
                    coroutineScope.launch {
                        val res = snackbarHostState.showSnackbar("moved to trash", "undo", duration = SnackbarDuration.Short)
                        if (res == SnackbarResult.ActionPerformed) onRestoreDocument(target)
                    }
                }) {
                    Text("delete", style = crMonoStyle(palette.accent, 13.sp, FontWeight.SemiBold))
                }
            },
            dismissButton = {
                TextButton(onClick = { docPendingDelete = null }) {
                    Text("cancel", style = crMonoStyle(palette.inkMuted, 13.sp))
                }
            }
        )
    }

    if (docPendingRename != null) {
        val target = docPendingRename!!
        var draft by remember(target.id) { mutableStateOf(target.visibleName) }
        AlertDialog(
            onDismissRequest = { docPendingRename = null },
            shape = RectangleShape,
            containerColor = palette.bg,
            title = { Text("rename", style = crMonoStyle(palette.ink, 14.sp, FontWeight.Medium)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    shape = RectangleShape,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draft.isNotBlank(),
                    onClick = {
                        onRenameDocument(target, draft.trim())
                        docPendingRename = null
                    }
                ) {
                    Text("save", style = crMonoStyle(palette.accent, 13.sp, FontWeight.SemiBold))
                }
            },
            dismissButton = {
                TextButton(onClick = { docPendingRename = null }) {
                    Text("cancel", style = crMonoStyle(palette.inkMuted, 13.sp))
                }
            }
        )
    }

    if (showNewFolderDialog) {
        NewFolderDialog(
            onDismiss = { showNewFolderDialog = false },
            onCreate = { name ->
                onCreateFolder(name, currentFolderId)
                showNewFolderDialog = false
            }
        )
    }

    if (docsPendingMove.isNotEmpty()) {
        val movingList = docsPendingMove
        val commonParent = movingList.map { it.parent }.distinct().singleOrNull()
        MoveToFolderDialog(
            allDocuments = documents,
            movingIds = movingList.mapTo(HashSet()) { it.id },
            currentParentId = commonParent,
            defaultNewFolderParentId = currentFolderId,
            onDismiss = { docsPendingMove = emptyList() },
            onCreateFolder = onCreateFolder,
            onSelectDestination = { destFolderId ->
                val ids = movingList.map { it.id }
                val destName = if (destFolderId.isEmpty()) {
                    "home"
                } else {
                    docsById[destFolderId]?.visibleName?.lowercase(Locale.US) ?: "folder"
                }
                onMoveDocuments(ids, destFolderId)
                docsPendingMove = emptyList()
                coroutineScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar("moved to $destName", duration = SnackbarDuration.Short)
                }
            }
        )
    }
}

@Composable
private fun ColumnRulesUnfoldedToolbar(
    palette: ColumnRulesPalette,
    activeSection: CrMainSection,
    openTaskCount: Int,
    searchQuery: String,
    isSyncing: Boolean,
    hasUpdate: Boolean,
    onSearchChange: (String) -> Unit,
    onSelectSection: (CrMainSection) -> Unit,
    onGoHome: () -> Unit,
    onOpenNew: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(palette.bg)
            .drawBehind {
                drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Brand (Square bordered UR monogram + lowercase name)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .clickable(onClick = onGoHome)
                .padding(vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .border(1.dp, palette.hairline),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_ur_logo),
                    contentDescription = "un-remarkable",
                    modifier = Modifier.size(16.dp)
                )
            }
            Text("un-remarkable", style = crMonoStyle(palette.ink, 12.5.sp, FontWeight.Medium))
        }

        // Center Section Tabs: library · tasks · settings
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CrSectionTab(
                palette = palette,
                label = "library",
                selected = activeSection == CrMainSection.LIBRARY,
                onClick = { onSelectSection(CrMainSection.LIBRARY) }
            )
            CrSectionTab(
                palette = palette,
                label = if (openTaskCount > 0) "tasks $openTaskCount" else "tasks",
                selected = activeSection == CrMainSection.TASKS,
                onClick = { onSelectSection(CrMainSection.TASKS) }
            )
            CrSectionTab(
                palette = palette,
                label = if (hasUpdate) "settings •" else "settings",
                selected = false,
                onClick = onOpenSettings
            )
        }

        // Right 1dp full-ink bottom-ruled search field
        Box(
            modifier = Modifier
                .widthIn(min = 120.dp, max = 210.dp)
                .height(30.dp)
                .drawBehind {
                    drawLine(palette.rule, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                },
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = palette.inkMuted, modifier = Modifier.size(14.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    textStyle = crMonoStyle(palette.ink, 12.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (searchQuery.isEmpty()) {
                            Text("search...", style = crMonoStyle(palette.inkMuted, 12.sp), maxLines = 1)
                        }
                        inner()
                    }
                )
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "clear",
                        tint = palette.inkMuted,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { onSearchChange("") }
                    )
                }
            }
        }

        // Flat Pink Square CTA (+ new)
        Box(
            modifier = Modifier
                .height(32.dp)
                .background(palette.accent)
                .clickable(onClick = onOpenNew)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("+ new", style = crMonoStyle(palette.onAccent, 12.5.sp, FontWeight.Medium))
        }

        IconButton(onClick = onSyncNow, enabled = !isSyncing, modifier = Modifier.size(36.dp)) {
            if (isSyncing) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 1.5.dp, color = palette.accent)
            } else {
                Icon(Icons.Default.Sync, contentDescription = "sync", tint = palette.inkMuted, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun ColumnRulesPhoneTopBar(
    palette: ColumnRulesPalette,
    activeTab: CrPhoneTab,
    currentFolder: DocumentItem?,
    itemCount: Int,
    openTaskCount: Int,
    isSearchOpen: Boolean,
    searchQuery: String,
    isSyncing: Boolean,
    onSearchChange: (String) -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onNavigateUp: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .background(palette.bg)
            .drawBehind {
                drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isSearchOpen && activeTab == CrPhoneTab.LIBRARY) {
            IconButton(onClick = { onToggleSearch(false) }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "close search", tint = palette.inkMuted)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .drawBehind {
                        drawLine(palette.rule, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    textStyle = crMonoStyle(palette.ink, 13.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (searchQuery.isEmpty()) {
                            Text("search library...", style = crMonoStyle(palette.inkMuted, 13.sp))
                        }
                        inner()
                    }
                )
            }
            if (searchQuery.isNotEmpty()) {
                IconButton(onClick = { onSearchChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = "clear", tint = palette.inkMuted)
                }
            }
        } else {
            if (activeTab == CrPhoneTab.LIBRARY && currentFolder != null) {
                IconButton(onClick = onNavigateUp) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "up", tint = palette.inkMuted)
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .border(1.dp, palette.hairline),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_ur_logo),
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            val heading = when {
                activeTab == CrPhoneTab.LIBRARY && currentFolder != null -> currentFolder.visibleName.lowercase(Locale.US)
                else -> activeTab.label
            }
            val countSuffix = when (activeTab) {
                CrPhoneTab.LIBRARY -> if (currentFolder == null) "$itemCount" else ""
                CrPhoneTab.TASKS -> "$openTaskCount open"
                CrPhoneTab.TODAY -> if (openTaskCount > 0) "$openTaskCount open" else "all clear"
                CrPhoneTab.TABLET -> ""
            }

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = heading,
                    style = crMonoStyle(palette.ink, 14.sp, FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (countSuffix.isNotEmpty()) {
                    Text(countSuffix, style = crMonoStyle(palette.inkMuted, 12.sp))
                }
            }

            if (activeTab == CrPhoneTab.LIBRARY) {
                IconButton(onClick = { onToggleSearch(true) }) {
                    Icon(Icons.Default.Search, contentDescription = "search", tint = palette.inkMuted, modifier = Modifier.size(20.dp))
                }
            }
            IconButton(onClick = onSyncNow, enabled = !isSyncing) {
                if (isSyncing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 1.5.dp, color = palette.accent)
                } else {
                    Icon(Icons.Default.Sync, contentDescription = "sync", tint = palette.inkMuted, modifier = Modifier.size(20.dp))
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, contentDescription = "settings", tint = palette.inkMuted, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun ColumnRulesPhoneBottomBar(
    palette: ColumnRulesPalette,
    activeTab: CrPhoneTab,
    openTaskCount: Int,
    hasUpdate: Boolean,
    onSelectTab: (CrPhoneTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.bg)
            .navigationBarsPadding()
            .height(54.dp)
            .drawBehind {
                drawLine(palette.hairline, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
    ) {
        CrPhoneTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val displayLabel = when {
                tab == CrPhoneTab.TASKS && openTaskCount > 0 -> "tasks $openTaskCount"
                tab == CrPhoneTab.TABLET && hasUpdate -> "tablet •"
                else -> tab.label
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable { onSelectTab(tab) }
                    .drawBehind {
                        if (selected) {
                            drawLine(palette.accent, Offset(0f, 0f), Offset(size.width, 0f), 2.dp.toPx())
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = displayLabel,
                    style = crMonoStyle(
                        color = if (selected) palette.ink else palette.inkMuted,
                        size = 12.sp,
                        weight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColumnRulesLibraryPane(
    palette: ColumnRulesPalette,
    documents: List<DocumentItem>,
    currentFolderId: String,
    currentFolder: DocumentItem?,
    topPickupDoc: DocumentItem?,
    searchQuery: String,
    selectedFilter: DocumentFilter,
    sortMode: LibrarySort,
    viewMode: LibraryViewMode,
    isSyncing: Boolean,
    isAuthenticated: Boolean,
    gridColumns: Int,
    twoColFolders: Boolean,
    blobStore: BlobStore?,
    showSortMenu: Boolean,
    onToggleSortMenu: (Boolean) -> Unit,
    onSelectFilter: (DocumentFilter) -> Unit,
    onSelectSort: (LibrarySort) -> Unit,
    onToggleViewMode: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenDocument: (DocumentItem) -> Unit,
    onLongClickDoc: (DocumentItem) -> Unit,
    onSyncNow: () -> Unit,
    onPairAccount: () -> Unit
) {
    val filteredDocs = remember(documents, searchQuery, currentFolderId, selectedFilter, sortMode) {
        val base = when {
            selectedFilter == DocumentFilter.PINNED -> {
                if (searchQuery.isBlank()) documents.filter { it.pinned }
                else documents.filter { it.pinned && it.visibleName.contains(searchQuery, ignoreCase = true) }
            }
            searchQuery.isBlank() -> documents.filter { it.parent == currentFolderId }
            else -> documents.filter {
                it.visibleName.contains(searchQuery, ignoreCase = true) ||
                    it.tags.any { t -> t.contains(searchQuery, ignoreCase = true) }
            }
        }
        val typed = when (selectedFilter) {
            DocumentFilter.ALL, DocumentFilter.PINNED -> base
            DocumentFilter.NOTEBOOKS -> base.filter { !it.isFolder && (it.fileType.isBlank() || it.fileType == "notebook") }
            DocumentFilter.PDFS -> base.filter { !it.isFolder && (it.fileType == "pdf" || it.fileType == "epub") }
            DocumentFilter.COMICS -> base.filter { !it.isFolder && (it.tags.contains("Optimized") || it.tags.contains("Comic")) }
        }
        val pinTasksFirst = currentFolderId.isEmpty() && selectedFilter != DocumentFilter.PINNED
        val cmp = compareByDescending<DocumentItem> { it.isFolder }
            .thenByDescending { pinTasksFirst && isProtectedRootTasksNotebook(it) }
            .thenByDescending { it.pinned }
            .let { b ->
                when (sortMode) {
                    LibrarySort.MODIFIED -> b.thenByDescending { it.lastModified }
                    LibrarySort.NAME -> b.thenBy { it.visibleName.lowercase(Locale.US) }
                    LibrarySort.PAGES -> b.thenByDescending { maxOf(it.pages.size, it.pageCount) }
                }
            }
        typed.sortedWith(cmp)
    }

    val (folders, nonFolders) = remember(filteredDocs) { filteredDocs.partition { it.isFolder } }
    val showPickupBand = currentFolderId.isEmpty() && searchQuery.isBlank() && selectedFilter == DocumentFilter.ALL && topPickupDoc != null

    Column(modifier = Modifier.fillMaxSize()) {
        // 40dp Column Header: breadcrumbs/filter underlines + sort & view toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .drawBehind {
                    drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                }
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (currentFolder != null) {
                Text(
                    text = "← library / ${currentFolder.visibleName.lowercase(Locale.US)}",
                    style = crMonoStyle(palette.ink, 12.sp, FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clickable { onOpenFolder(currentFolder.parent) }
                        .padding(vertical = 6.dp)
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    DocumentFilter.ALL to "all",
                    DocumentFilter.NOTEBOOKS to "notebooks",
                    DocumentFilter.PDFS to "pdfs",
                    DocumentFilter.PINNED to "pinned"
                ).forEach { (filter, label) ->
                    val active = selectedFilter == filter
                    Box(
                        modifier = Modifier
                            .clickable { onSelectFilter(filter) }
                            .padding(vertical = 6.dp)
                            .drawBehind {
                                if (active) {
                                    drawLine(palette.ink, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                                }
                            }
                    ) {
                        Text(
                            text = label,
                            style = crMonoStyle(
                                color = if (active) palette.ink else palette.inkMuted,
                                size = 12.sp,
                                weight = if (active) FontWeight.Medium else FontWeight.Normal
                            )
                        )
                    }
                }
            }

            Box {
                IconButton(onClick = { onToggleSortMenu(true) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "sort", tint = palette.inkMuted, modifier = Modifier.size(17.dp))
                }
                DropdownMenu(expanded = showSortMenu, onDismissRequest = { onToggleSortMenu(false) }) {
                    LibrarySort.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label.lowercase(Locale.US), style = crMonoStyle(palette.ink, 12.5.sp)) },
                            leadingIcon = { if (sortMode == mode) Icon(Icons.Default.Check, null, tint = palette.accent) },
                            onClick = { onSelectSort(mode); onToggleSortMenu(false) }
                        )
                    }
                }
            }

            IconButton(onClick = onToggleViewMode, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (viewMode == LibraryViewMode.GRID) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                    contentDescription = "toggle view",
                    tint = palette.inkMuted,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        PullToRefreshBox(
            isRefreshing = isSyncing,
            onRefresh = onSyncNow,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (viewMode == LibraryViewMode.GRID) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(gridColumns.coerceAtLeast(2)),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 84.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    if (!isAuthenticated && currentFolderId.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.raised)
                                    .drawBehind {
                                        drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("not connected to remarkable cloud", style = crMonoStyle(palette.inkSec, 12.sp))
                                Box(
                                    modifier = Modifier
                                        .background(palette.accent)
                                        .clickable(onClick = onPairAccount)
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("pair", style = crMonoStyle(palette.onAccent, 12.sp, FontWeight.Medium))
                                }
                            }
                        }
                    }

                    if (showPickupBand) {
                        val pickup = topPickupDoc!!
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ColumnRulesPickUpBand(
                                palette = palette,
                                document = pickup,
                                blobStore = blobStore,
                                onOpen = { onOpenDocument(pickup) }
                            )
                        }
                    }

                    if (folders.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                if (twoColFolders) {
                                    folders.chunked(2).forEach { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(22.dp)
                                        ) {
                                            val c0 = documents.count { it.parent == pair[0].id }
                                            Box(modifier = Modifier.weight(1f)) {
                                                CrRuledRow(
                                                    palette = palette,
                                                    title = pair[0].visibleName,
                                                    trailing = "$c0",
                                                    onLongClick = { onLongClickDoc(pair[0]) },
                                                    onClick = { onOpenFolder(pair[0].id) }
                                                )
                                            }
                                            if (pair.size > 1) {
                                                val c1 = documents.count { it.parent == pair[1].id }
                                                Box(modifier = Modifier.weight(1f)) {
                                                    CrRuledRow(
                                                        palette = palette,
                                                        title = pair[1].visibleName,
                                                        trailing = "$c1",
                                                        onLongClick = { onLongClickDoc(pair[1]) },
                                                        onClick = { onOpenFolder(pair[1].id) }
                                                    )
                                                }
                                            } else {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                } else {
                                    folders.forEach { folder ->
                                        val count = documents.count { it.parent == folder.id }
                                        CrRuledRow(
                                            palette = palette,
                                            title = folder.visibleName,
                                            trailing = "$count",
                                            onLongClick = { onLongClickDoc(folder) },
                                            onClick = { onOpenFolder(folder.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    items(nonFolders, key = { it.id }) { doc ->
                        Box(modifier = Modifier.padding(horizontal = 14.dp)) {
                            ColumnRulesCoverCell(
                                palette = palette,
                                document = doc,
                                blobStore = blobStore,
                                onClick = { onOpenDocument(doc) },
                                onLongClick = { onLongClickDoc(doc) }
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    if (showPickupBand) {
                        val pickup = topPickupDoc!!
                        item {
                            ColumnRulesPickUpBand(
                                palette = palette,
                                document = pickup,
                                blobStore = blobStore,
                                onOpen = { onOpenDocument(pickup) }
                            )
                        }
                    }
                    items(folders, key = { "f:${it.id}" }) { folder ->
                        val count = documents.count { it.parent == folder.id }
                        Box(modifier = Modifier.padding(horizontal = 14.dp)) {
                            CrRuledRow(
                                palette = palette,
                                title = "${folder.visibleName}/",
                                trailing = "$count",
                                onLongClick = { onLongClickDoc(folder) },
                                onClick = { onOpenFolder(folder.id) }
                            )
                        }
                    }
                    items(nonFolders, key = { it.id }) { doc ->
                        val total = maxOf(doc.pages.size, doc.pageCount)
                        val meta = if (doc.lastOpenedPage > 0 && total > 0) "p.${doc.lastOpenedPage + 1}/$total" else "${total}p"
                        Box(modifier = Modifier.padding(horizontal = 14.dp)) {
                            CrRuledRow(
                                palette = palette,
                                title = doc.visibleName,
                                trailing = meta,
                                onLongClick = { onLongClickDoc(doc) },
                                onClick = { onOpenDocument(doc) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnRulesPickUpBand(
    palette: ColumnRulesPalette,
    document: DocumentItem,
    blobStore: BlobStore?,
    onOpen: () -> Unit
) {
    val thumb = rememberCoverThumbnail(
        doc = document,
        blobStore = blobStore,
        targetWidth = 180,
        targetHeight = 240
    )
    val isNotebook = document.fileType.isBlank() || document.fileType == "notebook"
    val total = maxOf(document.pages.size, document.pageCount, 1)
    val current = (document.lastOpenedPage + 1).coerceIn(1, total)
    val pct = ((current.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(0, 100)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = if (isNotebook) "continue writing" else "continue reading",
            style = crMonoStyle(palette.inkMuted, 12.sp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(width = 92.dp, height = 123.dp)
                    .background(palette.raised)
                    .border(1.dp, palette.hairline)
                    .clickable(onClick = onOpen),
                contentAlignment = Alignment.Center
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (document.fileType == "pdf") Icons.Default.PictureAsPdf else Icons.Default.EditNote,
                        contentDescription = null,
                        tint = palette.inkMuted,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = document.visibleName,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 23.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.Normal,
                        letterSpacing = (-0.5).sp,
                        color = palette.ink
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onOpen)
                )
                Text(
                    text = if (isNotebook) "$total pages" else "page $current of $total · $pct%",
                    style = crMonoStyle(palette.inkSec, 12.sp)
                )
                if (!isNotebook) {
                    Box(
                        modifier = Modifier
                            .width(150.dp)
                            .height(3.dp)
                            .background(palette.raised)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction = (pct / 100f).coerceAtLeast(0.03f))
                                .background(palette.accent)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .background(palette.accent)
                        .clickable(onClick = onOpen)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("continue", style = crMonoStyle(palette.onAccent, 12.5.sp, FontWeight.Medium))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnRulesCoverCell(
    palette: ColumnRulesPalette,
    document: DocumentItem,
    blobStore: BlobStore?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val thumb = rememberCoverThumbnail(
        doc = document,
        blobStore = blobStore,
        targetWidth = 150,
        targetHeight = 200
    )
    val total = maxOf(document.pages.size, document.pageCount)
    val meta = if (document.lastOpenedPage > 0 && total > 0) {
        "p.${document.lastOpenedPage + 1}/$total"
    } else if (total > 0) {
        "${total}p"
    } else {
        document.fileType.ifBlank { "note" }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .background(palette.raised)
                .border(1.dp, palette.hairline),
            contentAlignment = Alignment.Center
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = if (document.fileType == "pdf") Icons.Default.PictureAsPdf else Icons.Default.EditNote,
                    contentDescription = null,
                    tint = palette.inkMuted,
                    modifier = Modifier.size(28.dp)
                )
            }
            if (document.pinned) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .background(palette.accent)
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text("★", style = crMonoStyle(palette.onAccent, 10.sp, FontWeight.Bold))
                }
            }
        }
        Text(
            text = document.visibleName,
            style = crMonoStyle(palette.ink, 11.5.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = meta,
            style = crMonoStyle(palette.inkMuted, 11.sp),
            maxLines = 1
        )
    }
}

@Composable
private fun ColumnRulesTodayPane(
    palette: ColumnRulesPalette,
    nowMs: Long,
    openTasks: List<TaskItem>,
    recentDocs: List<DocumentItem>,
    docsById: Map<String, DocumentItem>,
    showCollapseButton: Boolean,
    onCollapse: () -> Unit,
    onAddTask: (String) -> Unit,
    onToggleTask: (TaskItem, Boolean) -> Unit,
    onOpenAllTasks: () -> Unit,
    onOpenDocument: (DocumentItem) -> Unit,
    onOpenDocumentAtPage: (DocumentItem, Int) -> Unit
) {
    val timeStr = remember(nowMs) { SimpleDateFormat("HH:mm", Locale.US).format(Date(nowMs)) }
    val dateStr = remember(nowMs) { SimpleDateFormat("EEE, MMM d", Locale.US).format(Date(nowMs)).lowercase(Locale.US) }
    var quickTask by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        if (showCollapseButton) {
            CrColumnHeader(palette, "today", onCollapse)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            // Top Clock & Facts Band
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = timeStr,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-1).sp,
                        color = palette.ink
                    )
                )
                Text(dateStr, style = crMonoStyle(palette.inkMuted, 12.sp))
                Text("${openTasks.size} open ${if (openTasks.size == 1) "task" else "tasks"}", style = crMonoStyle(palette.ink, 12.sp))
                Text("${recentDocs.size} recent items", style = crMonoStyle(palette.inkMuted, 12.sp))
            }

            // Open Tasks Ruled Section
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("open tasks · ${openTasks.size}", style = crMonoStyle(palette.inkMuted, 12.sp))
                    Text(
                        text = "all →",
                        style = crMonoStyle(palette.inkMuted, 12.sp),
                        modifier = Modifier
                            .clickable(onClick = onOpenAllTasks)
                            .padding(vertical = 4.dp)
                    )
                }

                // Inline 1dp bottom-ruled quick task input
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .drawBehind {
                                drawLine(palette.rule, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                            },
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = quickTask,
                            onValueChange = { quickTask = it },
                            singleLine = true,
                            textStyle = crMonoStyle(palette.ink, 12.5.sp),
                            cursorBrush = SolidColor(palette.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                if (quickTask.isNotBlank()) {
                                    onAddTask(quickTask.trim())
                                    quickTask = ""
                                }
                            }),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                if (quickTask.isEmpty()) {
                                    Text("+ add task...", style = crMonoStyle(palette.inkMuted, 12.sp))
                                }
                                inner()
                            }
                        )
                    }
                    if (quickTask.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .height(30.dp)
                                .background(palette.accent)
                                .clickable {
                                    onAddTask(quickTask.trim())
                                    quickTask = ""
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("add", style = crMonoStyle(palette.onAccent, 12.sp, FontWeight.Medium))
                        }
                    }
                }

                if (openTasks.isEmpty()) {
                    CrRuledEmpty(palette, "all clear")
                } else {
                    openTasks.take(8).forEach { task ->
                        val srcDoc = task.sourceDocId?.let { docsById[it] }
                        CrTaskRuledRow(
                            palette = palette,
                            task = task,
                            onToggle = { onToggleTask(task, !task.completed) },
                            onClickBody = {
                                if (srcDoc != null) onOpenDocumentAtPage(srcDoc, task.sourcePageIndex)
                                else onOpenAllTasks()
                            }
                        )
                    }
                }
            }

            // Changed Recently Ruled Section
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(
                    text = "changed recently",
                    style = crMonoStyle(palette.inkMuted, 12.sp),
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                if (recentDocs.isEmpty()) {
                    CrRuledEmpty(palette, "nothing yet")
                } else {
                    recentDocs.forEach { doc ->
                        CrRuledRow(
                            palette = palette,
                            title = doc.visibleName,
                            trailing = doc.fileType.ifBlank { "note" }.lowercase(Locale.US)
                        ) { onOpenDocument(doc) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnRulesTabletPane(
    palette: ColumnRulesPalette,
    nowMs: Long,
    isAuthenticated: Boolean,
    isSyncing: Boolean,
    syncStatusMessage: String,
    syncGeneration: Long,
    itemCount: Int,
    rootFolders: List<DocumentItem>,
    allNonFolders: List<DocumentItem>,
    availableUpdate: RemoteReleaseInfo?,
    showCollapseButton: Boolean,
    onCollapse: () -> Unit,
    onSyncNow: () -> Unit,
    onPairAccount: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onSelectFilter: (DocumentFilter) -> Unit,
    onQuickCapture: () -> Unit,
    onOpenWebClipper: () -> Unit,
    onOpenMeetingRecorder: () -> Unit,
    onOpenConverter: () -> Unit,
    onOpenBulkImport: () -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val dateStr = remember(nowMs) { SimpleDateFormat("HH:mm · EEE MMM d", Locale.US).format(Date(nowMs)).lowercase(Locale.US) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (showCollapseButton) {
            CrColumnHeader(palette, "tablet", onCollapse)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            // Sync Status Top Band
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val syncLabel = when {
                    isSyncing -> syncStatusMessage.ifBlank { "syncing..." }.lowercase(Locale.US)
                    isAuthenticated && syncGeneration > 0L -> "synced"
                    isAuthenticated -> "connected"
                    else -> "not connected"
                }
                Text(syncLabel, style = crMonoStyle(palette.ink, 13.sp, FontWeight.Medium))
                Text("$itemCount items · ${rootFolders.size} folders", style = crMonoStyle(palette.inkMuted, 12.sp))
                Text(dateStr, style = crMonoStyle(palette.inkMuted, 11.5.sp))
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        text = if (isAuthenticated) "sync now" else "pair device",
                        style = crMonoStyle(palette.ink, 12.sp).copy(textDecoration = TextDecoration.Underline),
                        modifier = Modifier
                            .clickable(enabled = !isSyncing) {
                                if (isAuthenticated) onSyncNow() else onPairAccount()
                            }
                            .padding(vertical = 4.dp)
                    )
                    Text(
                        text = if (availableUpdate != null) "update v${availableUpdate.versionName}" else "check update",
                        style = crMonoStyle(
                            if (availableUpdate != null) palette.accent else palette.inkMuted,
                            12.sp
                        ).copy(textDecoration = TextDecoration.Underline),
                        modifier = Modifier
                            .clickable(onClick = onCheckForUpdate)
                            .padding(vertical = 4.dp)
                    )
                }
            }

            // Actions Ruled Section
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                Text("actions", style = crMonoStyle(palette.inkMuted, 12.sp), modifier = Modifier.padding(bottom = 8.dp))
                CrRuledRow(palette, "quick capture", "→", onClick = onQuickCapture)
                CrRuledRow(palette, "save web page", "→", onClick = onOpenWebClipper)
                CrRuledRow(palette, "record meeting", "→", onClick = onOpenMeetingRecorder)
                CrRuledRow(palette, "optimize file", "→", onClick = onOpenConverter)
                CrRuledRow(palette, "bulk import files", "→", onClick = onOpenBulkImport)
                CrRuledRow(palette, "settings", "→", onClick = onOpenSettings)
            }

            // Folders Ruled Section
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text("folders", style = crMonoStyle(palette.inkMuted, 12.sp), modifier = Modifier.padding(bottom = 8.dp))
                if (rootFolders.isEmpty()) {
                    CrRuledEmpty(palette, "no folders")
                } else {
                    rootFolders.take(10).forEach { f ->
                        CrRuledRow(palette, f.visibleName, "→") { onOpenFolder(f.id) }
                    }
                }
            }

            // Kinds Ruled Section
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                val nbCount = allNonFolders.count { it.fileType.isBlank() || it.fileType == "notebook" }
                val pdfCount = allNonFolders.count { it.fileType == "pdf" || it.fileType == "epub" }
                val pinCount = allNonFolders.count { it.pinned }
                Text("kinds", style = crMonoStyle(palette.inkMuted, 12.sp), modifier = Modifier.padding(bottom = 8.dp))
                CrRuledRow(palette, "notebooks", "$nbCount") { onSelectFilter(DocumentFilter.NOTEBOOKS) }
                CrRuledRow(palette, "pdfs & epubs", "$pdfCount") { onSelectFilter(DocumentFilter.PDFS) }
                CrRuledRow(palette, "pinned", "$pinCount") { onSelectFilter(DocumentFilter.PINNED) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColumnRulesTasksPane(
    palette: ColumnRulesPalette,
    tasks: List<TaskItem>,
    documents: List<DocumentItem>,
    isScanning: Boolean,
    onAddTask: (String) -> Unit,
    onToggleTask: (TaskItem, Boolean) -> Unit,
    onDeleteTask: (TaskItem) -> Unit,
    onMarkAllComplete: () -> Unit,
    onScanNotebooks: () -> Unit,
    onSyncTasksNotebook: () -> Unit,
    onOpenDocumentAtPage: (DocumentItem, Int) -> Unit,
    onEditTask: (String, String) -> Unit = { _, _ -> },
    tasksNotebookSyncEnabled: Boolean = true,
    onToggleTasksNotebookSync: (Boolean) -> Unit = {}
) {
    var showCompleted by remember { mutableStateOf(false) }
    var draftTask by remember { mutableStateOf("") }
    var editingTask by remember { mutableStateOf<TaskItem?>(null) }
    val docsById = remember(documents) { documents.associateBy { it.id } }

    editingTask?.let { target ->
        var editDraft by remember(target.id) { mutableStateOf(target.text) }
        AlertDialog(
            onDismissRequest = { editingTask = null },
            shape = RectangleShape,
            containerColor = palette.bg,
            title = { Text("edit task", style = crMonoStyle(palette.ink, 14.sp, FontWeight.Medium)) },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    maxLines = 4,
                    shape = RectangleShape,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            val clean = editDraft.trim()
                            if (clean.isNotEmpty() && clean != target.text) {
                                onEditTask(target.id, clean)
                            }
                            editingTask = null
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = editDraft.isNotBlank(),
                    onClick = {
                        val clean = editDraft.trim()
                        if (clean.isNotEmpty() && clean != target.text) {
                            onEditTask(target.id, clean)
                        }
                        editingTask = null
                    }
                ) {
                    Text("save", style = crMonoStyle(palette.accent, 13.sp, FontWeight.SemiBold))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingTask = null }) {
                    Text("cancel", style = crMonoStyle(palette.inkMuted, 13.sp))
                }
            }
        )
    }

    val openCount = remember(tasks) { tasks.count { !it.completed } }
    val doneCount = remember(tasks) { tasks.count { it.completed } }
    val visible = remember(tasks, showCompleted) { tasks.filter { it.completed == showCompleted } }
    val grouped = remember(visible, docsById) {
        visible.groupBy { t ->
            val doc = t.sourceDocId?.let { docsById[it] }
            doc?.visibleName ?: t.sourceDocName
        }
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        // Header filter & utility strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .drawBehind {
                    drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                }
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .clickable { showCompleted = false }
                    .padding(vertical = 6.dp)
                    .drawBehind {
                        if (!showCompleted) drawLine(palette.ink, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }
            ) {
                Text("open ($openCount)", style = crMonoStyle(if (!showCompleted) palette.ink else palette.inkMuted, 12.sp))
            }
            Box(
                modifier = Modifier
                    .clickable { showCompleted = true }
                    .padding(vertical = 6.dp)
                    .drawBehind {
                        if (showCompleted) drawLine(palette.ink, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }
            ) {
                Text("completed ($doneCount)", style = crMonoStyle(if (showCompleted) palette.ink else palette.inkMuted, 12.sp))
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = if (tasksNotebookSyncEnabled) "nb:on" else "nb:off",
                style = crMonoStyle(if (tasksNotebookSyncEnabled) palette.ink else palette.inkMuted, 11.5.sp),
                modifier = Modifier
                    .clickable { onToggleTasksNotebookSync(!tasksNotebookSyncEnabled) }
                    .padding(vertical = 6.dp)
            )
            Text(
                text = if (tasksNotebookSyncEnabled) "sync" else "scan",
                style = crMonoStyle(palette.inkMuted, 12.sp),
                modifier = Modifier
                    .clickable(onClick = if (tasksNotebookSyncEnabled) onSyncTasksNotebook else onScanNotebooks)
                    .padding(vertical = 6.dp)
            )
            if (openCount > 0 && !showCompleted) {
                Text(
                    text = "done all",
                    style = crMonoStyle(palette.accent, 12.sp),
                    modifier = Modifier.clickable(onClick = onMarkAllComplete).padding(vertical = 6.dp)
                )
            }
        }

        PullToRefreshBox(
            isRefreshing = isScanning,
            onRefresh = onScanNotebooks,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (grouped.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (showCompleted) "no completed tasks" else "all clear",
                        style = crMonoStyle(palette.inkMuted, 13.sp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    grouped.forEach { (groupTitle, itemsInGroup) ->
                        item(key = "grp:$groupTitle") {
                            Column {
                                Text(
                                    text = "${groupTitle.lowercase(Locale.US)} · ${itemsInGroup.size}",
                                    style = crMonoStyle(palette.inkMuted, 12.sp),
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
                                itemsInGroup.forEach { task ->
                                    val srcDoc = task.sourceDocId?.let { docsById[it] }
                                    CrTaskRuledRow(
                                        palette = palette,
                                        task = task,
                                        pageBadge = if (srcDoc != null) "p.${task.sourcePageIndex + 1} ↗" else null,
                                        onToggle = { onToggleTask(task, !task.completed) },
                                        onClickBody = {
                                            if (srcDoc != null) onOpenDocumentAtPage(srcDoc, task.sourcePageIndex)
                                            else onToggleTask(task, !task.completed)
                                        },
                                        onEdit = { editingTask = task },
                                        onDelete = { onDeleteTask(task) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sticky Bottom 1dp-Ruled Quick-Add Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.bg)
                .drawBehind {
                    drawLine(palette.hairline, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .drawBehind {
                        drawLine(palette.rule, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = draftTask,
                    onValueChange = { draftTask = it },
                    singleLine = true,
                    textStyle = crMonoStyle(palette.ink, 13.sp),
                    cursorBrush = SolidColor(palette.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (draftTask.isNotBlank()) {
                            onAddTask(draftTask.trim())
                            draftTask = ""
                            showCompleted = false
                        }
                    }),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (draftTask.isEmpty()) {
                            Text("+ add a task...", style = crMonoStyle(palette.inkMuted, 13.sp))
                        }
                        inner()
                    }
                )
            }
            Box(
                modifier = Modifier
                    .height(38.dp)
                    .background(if (draftTask.isNotBlank()) palette.accent else palette.raised)
                    .clickable(enabled = draftTask.isNotBlank()) {
                        onAddTask(draftTask.trim())
                        draftTask = ""
                        showCompleted = false
                    }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "add",
                    style = crMonoStyle(
                        if (draftTask.isNotBlank()) palette.onAccent else palette.inkMuted,
                        12.5.sp,
                        FontWeight.Medium
                    )
                )
            }
        }
    }
}

@Composable
private fun CrSectionTab(
    palette: ColumnRulesPalette,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = crMonoStyle(
            color = if (selected) palette.ink else palette.inkMuted,
            size = 13.sp,
            weight = if (selected) FontWeight.Medium else FontWeight.Normal
        ),
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    )
}

@Composable
private fun CrColumnHeader(
    palette: ColumnRulesPalette,
    title: String,
    onCollapse: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .drawBehind {
                drawLine(palette.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = crMonoStyle(palette.ink, 12.5.sp, FontWeight.Medium))
        Box(
            modifier = Modifier
                .size(32.dp)
                .clickable(onClick = onCollapse),
            contentAlignment = Alignment.Center
        ) {
            Text("⇥", style = crMonoStyle(palette.inkMuted, 12.sp))
        }
    }
}

@Composable
private fun ColumnRulesCollapsedRail(
    palette: ColumnRulesPalette,
    label: String,
    badge: String?,
    onExpand: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(34.dp)
            .fillMaxHeight()
            .background(palette.bg)
            .clickable(onClick = onExpand)
            .padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text("⇤", style = crMonoStyle(palette.inkMuted, 12.sp))
        if (badge != null) {
            Text(badge, style = crMonoStyle(palette.accent, 11.sp, FontWeight.SemiBold))
        }
        Text(
            text = label,
            style = crMonoStyle(palette.inkMuted, 12.sp),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .rotate(90f)
                .wrapContentWidth(unbounded = true)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CrRuledRow(
    palette: ColumnRulesPalette,
    title: String,
    trailing: String = "",
    titleColor: Color = palette.ink,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .drawBehind {
                drawLine(palette.rule, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = crMonoStyle(titleColor, 12.5.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (trailing.isNotEmpty()) {
            Text(trailing, style = crMonoStyle(palette.inkMuted, 11.5.sp))
        }
    }
}

@Composable
private fun CrTaskRuledRow(
    palette: ColumnRulesPalette,
    task: TaskItem,
    pageBadge: String? = null,
    onToggle: () -> Unit,
    onClickBody: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .drawBehind {
                drawLine(palette.rule, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .clickable(onClick = onClickBody)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 40dp touch hit area wrapping the crisp 13dp square Column Rules checkbox
        Box(
            modifier = Modifier
                .size(36.dp)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .border(1.dp, if (task.completed) palette.ink else palette.inkMuted),
                contentAlignment = Alignment.Center
            ) {
                if (task.completed) {
                    Text("✓", style = crMonoStyle(palette.ink, 10.sp, FontWeight.Bold))
                }
            }
        }

        Text(
            text = task.text,
            style = crMonoStyle(
                color = if (task.completed) palette.inkMuted else palette.ink,
                size = 12.5.sp
            ).copy(textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (pageBadge != null) {
            Text(
                text = pageBadge,
                style = crMonoStyle(palette.accent, 11.sp),
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        if (onEdit != null) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clickable(onClick = onEdit),
                contentAlignment = Alignment.Center
            ) {
                Text("✎", style = crMonoStyle(palette.inkMuted, 11.sp))
            }
        }

        if (onDelete != null) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Text("✕", style = crMonoStyle(palette.inkMuted, 11.sp))
            }
        }
    }
}

@Composable
private fun CrRuledEmpty(palette: ColumnRulesPalette, text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                drawLine(palette.hairline, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .padding(vertical = 10.dp)
    ) {
        Text(text, style = crMonoStyle(palette.inkMuted, 12.sp))
    }
}

private fun crMonoStyle(
    color: Color,
    size: androidx.compose.ui.unit.TextUnit,
    weight: FontWeight = FontWeight.Normal
) = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = size,
    fontWeight = weight,
    color = color,
    fontFeatureSettings = "tnum"
)
