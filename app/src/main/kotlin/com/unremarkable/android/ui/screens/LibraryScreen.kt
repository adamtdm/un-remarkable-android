package com.unremarkable.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.unremarkable.android.R
import com.unremarkable.android.render.rememberCoverThumbnail
import com.unremarkable.android.ui.components.CompanionSearchResultsList
import com.unremarkable.android.ui.theme.StatusSuccess
import com.unremarkable.android.ui.theme.StatusWarning
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.cloud.CompanionSearchResult
import com.unremarkable.core.model.DocumentItem
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DocumentFilter(val label: String) {
    ALL("All"),
    NOTEBOOKS("Notebooks"),
    PDFS("PDF & EPUB"),
    COMICS("Optimized"),
    PINNED("Pinned")
}

enum class LibrarySort(val label: String) {
    MODIFIED("Modified"),
    NAME("Name (A–Z)"),
    PAGES("Page Count")
}

enum class LibraryViewMode {
    LIST,
    GRID
}

private val LibraryEaseOutExpo = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    documents: List<DocumentItem>,
    isSyncing: Boolean = false,
    syncStatusMessage: String = "",
    syncGeneration: Long = 0L,
    currentFolderId: String = "",
    blobStore: BlobStore? = null,
    isFoldable: Boolean = false,
    hasSideRail: Boolean = false,
    pinnedOnlyMode: Boolean = false,
    isAuthenticated: Boolean = true,
    isBackEnabled: Boolean = true,
    focusSearchTrigger: Long = 0L,
    gridStates: MutableMap<String, LazyGridState>? = null,
    listStates: MutableMap<String, LazyListState>? = null,
    externalSearchQuery: String? = null,
    onExternalSearchQueryChange: ((String) -> Unit)? = null,
    externalFilter: DocumentFilter? = null,
    onExternalFilterChange: ((DocumentFilter) -> Unit)? = null,
    externalSortMode: LibrarySort? = null,
    onExternalSortModeChange: ((LibrarySort) -> Unit)? = null,
    externalViewMode: LibraryViewMode? = null,
    onExternalViewModeChange: ((LibraryViewMode) -> Unit)? = null,
    onMinimizeSidebar: () -> Unit = {},
    onGoHome: () -> Unit = {},
    onOpenDocument: (DocumentItem) -> Unit,
    onOpenFolder: (String) -> Unit,
    onSyncNow: () -> Unit,
    onQuickCapture: () -> Unit,
    onNewTypedNotebook: () -> Unit = {},
    onOpenWebClipper: () -> Unit = {},
    onOpenConverter: () -> Unit,
    onOpenBulkImport: () -> Unit = {},
    onOptimizeDocument: ((DocumentItem) -> Unit)? = null,
    onExportFolder: ((DocumentItem) -> Unit)? = null,
    onOpenSettings: () -> Unit = {},
    onOpenMeetingRecorder: () -> Unit = {},
    onPairAccount: () -> Unit = {},
    onTogglePin: (DocumentItem) -> Unit = {},
    onRenameDocument: (DocumentItem, String) -> Unit = { _, _ -> },
    onDeleteDocument: (DocumentItem) -> Unit = {},
    onRestoreDocument: (DocumentItem) -> Unit = {},
    onCreateFolder: (name: String, parentId: String) -> Unit = { _, _ -> },
    onMoveDocuments: (docIds: List<String>, destFolderId: String) -> Unit = { _, _ -> },
    onDeleteDocuments: ((List<DocumentItem>) -> Unit)? = null,
    companionSearchEnabled: Boolean = false,
    companionSearchResults: List<CompanionSearchResult> = emptyList(),
    isSearchingCompanion: Boolean = false,
    companionSearchError: String? = null,
    companionUnreachableBanner: String? = null,
    onOpenDocumentAtPage: (DocumentItem, Int) -> Unit = { doc, _ -> onOpenDocument(doc) },
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val localGridStates = remember { mutableMapOf<String, LazyGridState>() }
    val localListStates = remember { mutableMapOf<String, LazyListState>() }
    val activeGridStates = gridStates ?: localGridStates
    val activeListStates = listStates ?: localListStates

    var internalSearchQuery by remember { mutableStateOf("") }
    var internalSelectedFilter by remember { mutableStateOf(DocumentFilter.ALL) }
    var internalSortMode by remember { mutableStateOf(LibrarySort.MODIFIED) }
    var internalViewMode by remember { mutableStateOf(LibraryViewMode.GRID) }

    val searchQuery = externalSearchQuery ?: internalSearchQuery
    val selectedFilter = if (pinnedOnlyMode) DocumentFilter.PINNED else (externalFilter ?: internalSelectedFilter)
    val sortMode = externalSortMode ?: internalSortMode
    val viewMode = externalViewMode ?: internalViewMode

    fun setSearchQuery(value: String) {
        if (onExternalSearchQueryChange != null) onExternalSearchQueryChange(value) else internalSearchQuery = value
    }
    fun setSelectedFilter(value: DocumentFilter) {
        if (onExternalFilterChange != null) onExternalFilterChange(value) else internalSelectedFilter = value
    }
    fun setSortMode(value: LibrarySort) {
        if (onExternalSortModeChange != null) onExternalSortModeChange(value) else internalSortMode = value
    }
    fun setViewMode(value: LibraryViewMode) {
        if (onExternalViewModeChange != null) onExternalViewModeChange(value) else internalViewMode = value
    }

    var isSearchExpanded by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var documentPendingDelete by remember { mutableStateOf<DocumentItem?>(null) }
    var documentPendingRename by remember { mutableStateOf<DocumentItem?>(null) }
    var contextMenuDoc by remember { mutableStateOf<DocumentItem?>(null) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var docsPendingMove by remember { mutableStateOf<List<DocumentItem>>(emptyList()) }

    val inSelectionMode = isSelectionMode || selectedIds.isNotEmpty()

    LaunchedEffect(currentFolderId, pinnedOnlyMode) {
        isSelectionMode = false
        selectedIds = emptySet()
    }

    LaunchedEffect(documents) {
        if (selectedIds.isNotEmpty()) {
            val activeIds = documents.asSequence().filter { !it.deleted && it.parent != "trash" }.map { it.id }.toSet()
            val pruned = selectedIds.intersect(activeIds)
            if (pruned.size != selectedIds.size) {
                selectedIds = pruned
            }
        }
    }

    fun toggleItemSelection(docId: String) {
        selectedIds = if (docId in selectedIds) selectedIds - docId else selectedIds + docId
    }

    fun exitSelectionMode() {
        isSelectionMode = false
        selectedIds = emptySet()
    }

    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(focusSearchTrigger) {
        if (focusSearchTrigger > 0L) {
            isSearchExpanded = true
            searchFocusRequester.requestFocus()
        }
    }
    LaunchedEffect(isSearchExpanded) {
        if (isSearchExpanded && !hasSideRail) {
            searchFocusRequester.requestFocus()
        }
    }

    val docsById = remember(documents) { documents.associateBy { it.id } }
    val currentFolder = remember(docsById, currentFolderId) { docsById[currentFolderId] }
    val parentFolderId = remember(currentFolder) { currentFolder?.parent.orEmpty() }

    val breadcrumbs = remember(docsById, currentFolderId) {
        val trail = mutableListOf<DocumentItem>()
        val visited = HashSet<String>()
        var cursor = docsById[currentFolderId]
        while (cursor != null && visited.add(cursor.id)) {
            trail.add(cursor)
            cursor = if (cursor.parent.isNotEmpty()) docsById[cursor.parent] else null
        }
        trail.asReversed()
    }

    val activeDocCount = remember(documents) {
        documents.count { !it.isFolder && !it.deleted && it.parent != "trash" }
    }
    val pinnedCount = remember(documents) {
        documents.count { it.pinned && !it.deleted && it.parent != "trash" }
    }

    BackHandler(
        enabled = isBackEnabled && (inSelectionMode || isSearchExpanded || searchQuery.isNotEmpty() || (!pinnedOnlyMode && currentFolderId.isNotEmpty()))
    ) {
        when {
            inSelectionMode -> exitSelectionMode()
            searchQuery.isNotEmpty() -> setSearchQuery("")
            isSearchExpanded -> isSearchExpanded = false
            else -> onOpenFolder(parentFolderId)
        }
    }

    // Filter chips shown on phone (Pinned lives in its own bottom nav tab!)
    val visibleFilters = remember(hasSideRail) {
        if (hasSideRail) {
            DocumentFilter.entries
        } else {
            listOf(DocumentFilter.ALL, DocumentFilter.NOTEBOOKS, DocumentFilter.PDFS, DocumentFilter.COMICS)
        }
    }

    // Visible items in the current view (for "Select all" in Bulk Selection Mode)
    val currentVisibleIds = remember(documents, searchQuery, currentFolderId, selectedFilter, pinnedOnlyMode) {
        val activeDocs = documents.filter { it.parent != "trash" && !it.deleted }
        val baseList = when {
            pinnedOnlyMode || selectedFilter == DocumentFilter.PINNED -> {
                if (searchQuery.isBlank()) activeDocs.filter { it.pinned }
                else activeDocs.filter {
                    it.pinned && (
                        it.visibleName.contains(searchQuery, ignoreCase = true) ||
                            it.tags.any { tag -> tag.contains(searchQuery, ignoreCase = true) }
                        )
                }
            }
            searchQuery.isBlank() -> activeDocs.filter { it.parent == currentFolderId }
            else -> activeDocs.filter {
                it.visibleName.contains(searchQuery, ignoreCase = true) ||
                    it.tags.any { tag -> tag.contains(searchQuery, ignoreCase = true) }
            }
        }
        val filtered = when (selectedFilter) {
            DocumentFilter.ALL, DocumentFilter.PINNED -> baseList
            DocumentFilter.NOTEBOOKS -> baseList.filter {
                !it.isFolder && (it.fileType.isBlank() || it.fileType == "notebook" || it.tags.contains("Note"))
            }
            DocumentFilter.PDFS -> baseList.filter {
                !it.isFolder && (
                    it.fileType == "pdf" ||
                        it.fileType == "epub" ||
                        it.visibleName.endsWith(".pdf", ignoreCase = true) ||
                        it.visibleName.endsWith(".epub", ignoreCase = true)
                    )
            }
            DocumentFilter.COMICS -> baseList.filter {
                !it.isFolder && (it.tags.contains("Comic") || it.tags.contains("Optimized"))
            }
        }
        filtered.mapTo(LinkedHashSet()) { it.id }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = if (hasSideRail) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        topBar = {
            if (!hasSideRail) {
                if (isSearchExpanded || searchQuery.isNotEmpty()) {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    setSearchQuery("")
                                    isSearchExpanded = false
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search")
                            }
                        },
                        title = {
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { setSearchQuery(it) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester),
                                decorationBox = { inner ->
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = if (pinnedOnlyMode) "Search pinned..." else "Search notebooks, PDFs, tags...",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    inner()
                                }
                            )
                        },
                        actions = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { setSearchQuery("") }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface,
                            navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                } else {
                    TopAppBar(
                        navigationIcon = {
                            if (!pinnedOnlyMode && currentFolderId.isNotEmpty()) {
                                IconButton(onClick = { onOpenFolder(parentFolderId) }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up to parent folder")
                                }
                            }
                        },
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        setSearchQuery("")
                                        if (!pinnedOnlyMode) {
                                            setSelectedFilter(DocumentFilter.ALL)
                                            onOpenFolder("")
                                            onGoHome()
                                        }
                                    }
                                    .padding(vertical = 2.dp)
                            ) {
                                if (!pinnedOnlyMode && currentFolderId.isEmpty()) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_ur_logo),
                                        contentDescription = "Un-remarkable Logo",
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                Column {
                                    Text(
                                        text = when {
                                            pinnedOnlyMode -> "Pinned"
                                            currentFolder != null -> currentFolder.visibleName
                                            else -> "Library"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val dotColor = when {
                                        isSyncing -> StatusWarning
                                        syncGeneration > 0L -> StatusSuccess
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    }
                                    val subtitleText = when {
                                        pinnedOnlyMode -> "$pinnedCount pinned ${if (pinnedCount == 1) "item" else "items"}"
                                        isSyncing -> syncStatusMessage.ifBlank { "Syncing..." }
                                        currentFolder != null -> {
                                            val count = documents.count { it.parent == currentFolder.id && !it.deleted && it.parent != "trash" }
                                            "$count ${if (count == 1) "item" else "items"}"
                                        }
                                        syncGeneration > 0L -> "Synced • $activeDocCount docs"
                                        else -> "$activeDocCount local docs"
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.semantics(mergeDescendants = true) {
                                            contentDescription = subtitleText
                                        }
                                    ) {
                                        if (!pinnedOnlyMode && currentFolder == null) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(dotColor)
                                            )
                                        }
                                        Text(
                                            text = subtitleText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        },
                        actions = {
                            IconButton(onClick = { isSearchExpanded = true }) {
                                Icon(Icons.Default.Search, contentDescription = "Search library")
                            }
                            if (!pinnedOnlyMode) {
                                IconButton(onClick = onSyncNow, enabled = !isSyncing) {
                                    if (isSyncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    } else {
                                        Icon(Icons.Default.Sync, contentDescription = "Sync library")
                                    }
                                }
                            }
                            if (isFoldable) {
                                IconButton(onClick = onMinimizeSidebar) {
                                    Icon(Icons.AutoMirrored.Filled.ViewSidebar, contentDescription = "Minimize to rail")
                                }
                            }
                            IconButton(onClick = onOpenSettings) {
                                Icon(Icons.Default.Settings, contentDescription = "Settings")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            titleContentColor = MaterialTheme.colorScheme.onBackground,
                            navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        },
        bottomBar = {
            if (inSelectionMode) {
                val selectedDocs = selectedIds.mapNotNull { docsById[it] }
                val movableDocs = selectedDocs.filterNot(::isProtectedRootTasksNotebook)
                val allVisibleSelected = currentVisibleIds.isNotEmpty() && currentVisibleIds.all { it in selectedIds }

                BulkSelectionActionBar(
                    selectedCount = selectedDocs.size,
                    allSelected = allVisibleSelected,
                    canSelectAll = currentVisibleIds.isNotEmpty(),
                    canMove = movableDocs.isNotEmpty(),
                    canDelete = selectedDocs.isNotEmpty(),
                    onToggleSelectAll = {
                        selectedIds = if (allVisibleSelected) emptySet() else currentVisibleIds
                    },
                    onMove = {
                        if (movableDocs.isNotEmpty()) {
                            docsPendingMove = movableDocs
                        }
                    },
                    onDelete = {
                        if (selectedDocs.isNotEmpty()) {
                            val targets = selectedDocs.toList()
                            if (onDeleteDocuments != null) {
                                onDeleteDocuments(targets)
                            } else {
                                targets.forEach(onDeleteDocument)
                            }
                            exitSelectionMode()
                            coroutineScope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                val label = if (targets.size == 1) {
                                    "\"${targets.first().visibleName}\" moved to trash"
                                } else {
                                    "${targets.size} items moved to trash"
                                }
                                val res = snackbarHostState.showSnackbar(
                                    message = label,
                                    actionLabel = "Undo",
                                    duration = SnackbarDuration.Short
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    targets.forEach(onRestoreDocument)
                                }
                            }
                        }
                    },
                    onDone = { exitSelectionMode() }
                )
            }
        },
        floatingActionButton = {
            if (!pinnedOnlyMode && !inSelectionMode) {
                FloatingActionButton(
                    onClick = { showCreateMenu = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(16.dp),
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Create new item")
                }
            }
        },
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                .then(if (hasSideRail) Modifier.statusBarsPadding().padding(top = 6.dp) else Modifier)
        ) {
            // Foldable/Desktop-rail compact search bar (since side rail replaces TopAppBar)
            if (hasSideRail) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .heightIn(min = 48.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 14.dp, end = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { setSearchQuery(it) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(searchFocusRequester),
                            decorationBox = { innerTextField ->
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search library...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                innerTextField()
                            }
                        )
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { setSearchQuery("") }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Single Compact Filter + Sort/View Control Row (48dp touch targets)
            if (!pinnedOnlyMode || hasSideRail) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        visibleFilters.forEach { filter ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { setSelectedFilter(filter) },
                                label = { Text(filter.label, maxLines = 1) },
                                shape = CircleShape
                            )
                        }
                    }

                    // Sort Menu (48dp touch target)
                    Box {
                        IconButton(onClick = { showSortMenu = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "Sort by ${sortMode.label}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            LibrarySort.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(mode.label) },
                                    leadingIcon = {
                                        if (sortMode == mode) {
                                            Icon(Icons.Default.Check, contentDescription = null)
                                        }
                                    },
                                    onClick = {
                                        setSortMode(mode)
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // Grid / List Toggle (48dp touch target)
                    IconButton(
                        onClick = {
                            setViewMode(if (viewMode == LibraryViewMode.LIST) LibraryViewMode.GRID else LibraryViewMode.LIST)
                        }
                    ) {
                        Icon(
                            imageVector = if (viewMode == LibraryViewMode.LIST) Icons.Default.GridView else Icons.AutoMirrored.Filled.ViewList,
                            contentDescription = if (viewMode == LibraryViewMode.LIST) "Switch to grid view" else "Switch to list view",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Nested Breadcrumb Trail (only when ≥2 levels deep on phone, or ≥1 on foldable with no TopAppBar back)
            val showBreadcrumbs = !pinnedOnlyMode &&
                searchQuery.isBlank() &&
                selectedFilter != DocumentFilter.PINNED &&
                ((hasSideRail && breadcrumbs.isNotEmpty()) || (!hasSideRail && breadcrumbs.size >= 2))

            if (showBreadcrumbs) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { onOpenFolder("") },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text("Library", style = MaterialTheme.typography.labelMedium)
                    }
                    breadcrumbs.forEachIndexed { idx, folder ->
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val isLast = idx == breadcrumbs.lastIndex
                        TextButton(
                            onClick = { onOpenFolder(folder.id) },
                            enabled = !isLast,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) {
                            Text(
                                text = folder.visibleName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Main Content Area with Pull-to-Refresh & Smooth Folder Transitions
            PullToRefreshBox(
                isRefreshing = isSyncing,
                onRefresh = onSyncNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                AnimatedContent(
                    targetState = if (pinnedOnlyMode) "__pinned__" else currentFolderId,
                    transitionSpec = {
                        fadeIn(tween(180, easing = LibraryEaseOutExpo)) togetherWith fadeOut(tween(120))
                    },
                    label = "FolderContentTransition",
                    modifier = Modifier.fillMaxSize()
                ) { transitionKey ->
                    val targetFolderId = if (pinnedOnlyMode) "" else transitionKey

                    val recentDocs = remember(documents, targetFolderId, searchQuery, selectedFilter, pinnedOnlyMode) {
                        if (!pinnedOnlyMode && targetFolderId.isEmpty() && searchQuery.isBlank() && selectedFilter == DocumentFilter.ALL) {
                            documents
                                .filter { !it.isFolder && !it.deleted && it.parent != "trash" }
                                .sortedByDescending { it.lastModified }
                                .take(4)
                        } else {
                            emptyList()
                        }
                    }

                    val filteredDocs = remember(documents, searchQuery, targetFolderId, selectedFilter, sortMode, pinnedOnlyMode) {
                        val activeDocs = documents.filter { it.parent != "trash" && !it.deleted }

                        val baseList = when {
                            pinnedOnlyMode || selectedFilter == DocumentFilter.PINNED -> {
                                if (searchQuery.isBlank()) {
                                    activeDocs.filter { it.pinned }
                                } else {
                                    activeDocs.filter {
                                        it.pinned && (
                                            it.visibleName.contains(searchQuery, ignoreCase = true) ||
                                                it.tags.any { tag -> tag.contains(searchQuery, ignoreCase = true) }
                                            )
                                    }
                                }
                            }
                            searchQuery.isBlank() -> activeDocs.filter { it.parent == targetFolderId }
                            else -> activeDocs.filter {
                                it.visibleName.contains(searchQuery, ignoreCase = true) ||
                                    it.tags.any { tag -> tag.contains(searchQuery, ignoreCase = true) }
                            }
                        }

                        val filtered = when (selectedFilter) {
                            DocumentFilter.ALL -> baseList
                            DocumentFilter.PINNED -> baseList
                            DocumentFilter.NOTEBOOKS -> baseList.filter {
                                !it.isFolder && (it.fileType.isBlank() || it.fileType == "notebook" || it.tags.contains("Note"))
                            }
                            DocumentFilter.PDFS -> baseList.filter {
                                !it.isFolder && (
                                    it.fileType == "pdf" ||
                                        it.fileType == "epub" ||
                                        it.visibleName.endsWith(".pdf", ignoreCase = true) ||
                                        it.visibleName.endsWith(".epub", ignoreCase = true)
                                    )
                            }
                            DocumentFilter.COMICS -> baseList.filter {
                                !it.isFolder && (it.tags.contains("Comic") || it.tags.contains("Optimized"))
                            }
                        }

                        val pinTasksFirst = !pinnedOnlyMode && targetFolderId.isEmpty()
                        val comparator = compareByDescending<DocumentItem> { it.isFolder }
                            .thenByDescending { pinTasksFirst && isProtectedRootTasksNotebook(it) }
                            .thenByDescending { it.pinned }
                            .let { base ->
                                when (sortMode) {
                                    LibrarySort.MODIFIED -> base.thenByDescending { it.lastModified }
                                    LibrarySort.NAME -> base.thenBy { it.visibleName.lowercase(Locale.US) }
                                    LibrarySort.PAGES -> base.thenByDescending { maxOf(it.pages.size, it.pageCount) }
                                }
                            }
                        filtered.sortedWith(comparator)
                    }

                    val (folders, nonFolders) = remember(filteredDocs) {
                        filteredDocs.partition { it.isFolder }
                    }

                    val folderGridState = remember(transitionKey) {
                        activeGridStates.getOrPut(transitionKey) { LazyGridState() }
                    }
                    val folderListState = remember(transitionKey) {
                        activeListStates.getOrPut(transitionKey) { LazyListState() }
                    }

                    val showConnectBanner = !isAuthenticated && !pinnedOnlyMode && targetFolderId.isEmpty() && searchQuery.isBlank()
                    val showCompanionSearch = companionSearchEnabled && !pinnedOnlyMode && searchQuery.isNotBlank()

                    if (showCompanionSearch) {
                        CompanionSearchResultsList(
                            query = searchQuery,
                            results = companionSearchResults,
                            isSearching = isSearchingCompanion,
                            errorMessage = companionSearchError,
                            unreachableBanner = companionUnreachableBanner,
                            docsById = docsById,
                            onOpenResult = { result, doc ->
                                if (doc != null) {
                                    onOpenDocumentAtPage(doc, result.pageIdx.coerceAtLeast(0))
                                } else {
                                    coroutineScope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("Sync your cloud library to open \"${result.title.ifBlank { "this document" }}\"")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (filteredDocs.isEmpty() && !showConnectBanner) {
                        LibraryEmptyState(
                            pinnedOnlyMode = pinnedOnlyMode,
                            searchQuery = searchQuery,
                            selectedFilter = selectedFilter,
                            onClearFilter = {
                                setSearchQuery("")
                                setSelectedFilter(DocumentFilter.ALL)
                            }
                        )
                    } else if (viewMode == LibraryViewMode.GRID) {
                        LazyVerticalGrid(
                            state = folderGridState,
                            columns = GridCells.Adaptive(minSize = 152.dp),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (showConnectBanner) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    ConnectCloudInlineBanner(onPairAccount = onPairAccount)
                                }
                            }

                            if (recentDocs.isNotEmpty() && !inSelectionMode) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    ContinueShelfSection(
                                        recentDocs = recentDocs,
                                        blobStore = blobStore,
                                        onOpenDocument = onOpenDocument,
                                        onLongClick = { doc ->
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextMenuDoc = doc
                                        }
                                    )
                                }
                            }

                            if (folders.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    SectionHeader(title = "Folders", count = folders.size)
                                }
                                items(folders, key = { it.id }) { folder ->
                                    val isSelected = folder.id in selectedIds
                                    FolderCompactTile(
                                        folder = folder,
                                        allDocuments = documents,
                                        isSelectionMode = inSelectionMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (inSelectionMode) toggleItemSelection(folder.id)
                                            else onOpenFolder(folder.id)
                                        },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (inSelectionMode) toggleItemSelection(folder.id)
                                            else contextMenuDoc = folder
                                        }
                                    )
                                }
                            }

                            if (nonFolders.isNotEmpty()) {
                                if (folders.isNotEmpty() || (recentDocs.isNotEmpty() && !inSelectionMode)) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        SectionHeader(
                                            title = if (pinnedOnlyMode) "Pinned Documents" else if (targetFolderId.isEmpty()) "Notebooks & Documents" else "Documents",
                                            count = nonFolders.size
                                        )
                                    }
                                }
                                items(nonFolders, key = { it.id }) { doc ->
                                    val isSelected = doc.id in selectedIds
                                    // No SwipeToDismissBox on 2-column grid cards to avoid clashing with system Back gesture
                                    DocumentGridCard(
                                        document = doc,
                                        blobStore = blobStore,
                                        isSelectionMode = inSelectionMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (inSelectionMode) toggleItemSelection(doc.id)
                                            else onOpenDocument(doc)
                                        },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (inSelectionMode) toggleItemSelection(doc.id)
                                            else contextMenuDoc = doc
                                        },
                                        onOptionsClick = if (inSelectionMode) null else {
                                            { contextMenuDoc = doc }
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = folderListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (showConnectBanner) {
                                item {
                                    ConnectCloudInlineBanner(onPairAccount = onPairAccount)
                                }
                            }

                            if (recentDocs.isNotEmpty() && !inSelectionMode) {
                                item {
                                    ContinueShelfSection(
                                        recentDocs = recentDocs,
                                        blobStore = blobStore,
                                        onOpenDocument = onOpenDocument,
                                        onLongClick = { doc ->
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextMenuDoc = doc
                                        }
                                    )
                                }
                            }

                            if (folders.isNotEmpty()) {
                                item {
                                    SectionHeader(title = "Folders", count = folders.size)
                                }
                                val folderPairs = folders.chunked(2)
                                items(folderPairs, key = { pair -> pair.joinToString(":") { it.id } }) { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        FolderCompactTile(
                                            folder = pair[0],
                                            allDocuments = documents,
                                            isSelectionMode = inSelectionMode,
                                            isSelected = pair[0].id in selectedIds,
                                            onClick = {
                                                if (inSelectionMode) toggleItemSelection(pair[0].id)
                                                else onOpenFolder(pair[0].id)
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (inSelectionMode) toggleItemSelection(pair[0].id)
                                                else contextMenuDoc = pair[0]
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (pair.size > 1) {
                                            FolderCompactTile(
                                                folder = pair[1],
                                                allDocuments = documents,
                                                isSelectionMode = inSelectionMode,
                                                isSelected = pair[1].id in selectedIds,
                                                onClick = {
                                                    if (inSelectionMode) toggleItemSelection(pair[1].id)
                                                    else onOpenFolder(pair[1].id)
                                                },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    if (inSelectionMode) toggleItemSelection(pair[1].id)
                                                    else contextMenuDoc = pair[1]
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        } else {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                                if (nonFolders.isNotEmpty()) {
                                    item {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        SectionHeader(
                                            title = if (pinnedOnlyMode) "Pinned Documents" else if (targetFolderId.isEmpty()) "Notebooks & Documents" else "Documents",
                                            count = nonFolders.size
                                        )
                                    }
                                }
                            }

                            items(nonFolders, key = { it.id }) { doc ->
                                val isSelected = doc.id in selectedIds
                                val dismissState = rememberSwipeToDismissBoxState(
                                    confirmValueChange = { dismissValue ->
                                        if (!inSelectionMode && dismissValue == SwipeToDismissBoxValue.EndToStart) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            documentPendingDelete = doc
                                            false
                                        } else false
                                    }
                                )

                                // End-to-start swipe only so Android's left-edge system Back gesture is never hijacked
                                SwipeToDismissBox(
                                    state = dismissState,
                                    enableDismissFromStartToEnd = false,
                                    enableDismissFromEndToStart = !inSelectionMode,
                                    backgroundContent = {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.errorContainer)
                                                .padding(horizontal = 20.dp),
                                            contentAlignment = Alignment.CenterEnd
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = "Delete",
                                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                                )
                                                Text(
                                                    text = "Delete",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onErrorContainer
                                                )
                                            }
                                        }
                                    }
                                ) {
                                    DocumentCard(
                                        document = doc,
                                        blobStore = blobStore,
                                        isSelectionMode = inSelectionMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (inSelectionMode) toggleItemSelection(doc.id)
                                            else onOpenDocument(doc)
                                        },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (inSelectionMode) toggleItemSelection(doc.id)
                                            else contextMenuDoc = doc
                                        },
                                        onOptionsClick = if (inSelectionMode) null else {
                                            { contextMenuDoc = doc }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Delete Confirmation Dialog with Snackbar Undo
    if (documentPendingDelete != null) {
        val docToDelete = documentPendingDelete!!
        AlertDialog(
            onDismissRequest = { documentPendingDelete = null },
            icon = {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(
                    text = if (docToDelete.isFolder) "Delete Folder?" else "Delete Document?",
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = "Move \"${docToDelete.visibleName}\" to trash? You can undo right after.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDocument(docToDelete)
                        documentPendingDelete = null
                        coroutineScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val res = snackbarHostState.showSnackbar(
                                message = "\"${docToDelete.visibleName}\" moved to trash",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                onRestoreDocument(docToDelete)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { documentPendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Rename Dialog
    if (documentPendingRename != null) {
        val targetDoc = documentPendingRename!!
        var draftName by remember(targetDoc.id) { mutableStateOf(targetDoc.visibleName) }
        AlertDialog(
            onDismissRequest = { documentPendingRename = null },
            title = {
                Text(
                    text = if (targetDoc.isFolder) "Rename Folder" else "Rename Document",
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    singleLine = true,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = draftName.trim()
                        if (cleaned.isNotEmpty() && cleaned != targetDoc.visibleName) {
                            onRenameDocument(targetDoc, cleaned)
                        }
                        documentPendingRename = null
                    },
                    enabled = draftName.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { documentPendingRename = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Enriched Context Menu Bottom Sheet (Open, Pin/Unpin, Rename, Optimize, Delete)
    if (contextMenuDoc != null) {
        val doc = contextMenuDoc!!
        ModalBottomSheet(
            onDismissRequest = { contextMenuDoc = null },
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (doc.isFolder) Icons.Default.Folder else Icons.Default.EditNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = doc.visibleName,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val totalPgs = maxOf(doc.pages.size, doc.pageCount)
                        val pageDesc = if (doc.isFolder) {
                            "Folder"
                        } else if (doc.lastOpenedPage > 0 && totalPgs > 0) {
                            "Page ${doc.lastOpenedPage + 1}/$totalPgs • ${formatRelativeDate(doc.lastModified)}"
                        } else {
                            "$totalPgs pages • ${formatRelativeDate(doc.lastModified)}"
                        }
                        Text(
                            text = pageDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                ListItem(
                    headlineContent = { Text(if (doc.isFolder) "Open Folder" else "Open & Read") },
                    leadingContent = {
                        Icon(if (doc.isFolder) Icons.Default.FolderOpen else Icons.Default.AutoStories, contentDescription = null)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            contextMenuDoc = null
                            if (doc.isFolder) onOpenFolder(doc.id) else onOpenDocument(doc)
                        }
                )

                ListItem(
                    headlineContent = { Text(if (doc.pinned) "Unpin" else "Pin to Favorites") },
                    leadingContent = {
                        Icon(
                            imageVector = if (doc.pinned) Icons.Default.StarOutline else Icons.Default.Star,
                            contentDescription = null,
                            tint = if (doc.pinned) MaterialTheme.colorScheme.onSurfaceVariant else StatusWarning
                        )
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            contextMenuDoc = null
                            onTogglePin(doc)
                        }
                )

                ListItem(
                    headlineContent = { Text("Rename") },
                    leadingContent = {
                        Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            contextMenuDoc = null
                            documentPendingRename = doc
                        }
                )

                if (!isProtectedRootTasksNotebook(doc)) {
                    ListItem(
                        headlineContent = { Text("Move to Folder…") },
                        leadingContent = {
                            Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null)
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                contextMenuDoc = null
                                docsPendingMove = listOf(doc)
                            }
                    )
                }

                ListItem(
                    headlineContent = { Text("Select Multiple") },
                    leadingContent = {
                        Icon(Icons.Default.CheckBox, contentDescription = null)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            contextMenuDoc = null
                            isSelectionMode = true
                            selectedIds = setOf(doc.id)
                        }
                )

                if (!doc.isFolder) {
                    val heavy = doc.needsOptimization(cachedDocumentSizeBytes(doc, blobStore))
                    ListItem(
                        headlineContent = { Text("Optimize for reMarkable") },
                        supportingContent = if (heavy) {
                            { Text("Needs optimisation (>30 MB or >150 pages)") }
                        } else null,
                        leadingContent = {
                            Icon(
                                Icons.Default.FlashOn,
                                contentDescription = null,
                                tint = if (heavy) StatusWarning else LocalContentColor.current
                            )
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                contextMenuDoc = null
                                if (onOptimizeDocument != null) {
                                    onOptimizeDocument(doc)
                                } else {
                                    onOpenConverter()
                                }
                            }
                    )
                } else if (onExportFolder != null) {
                    ListItem(
                        headlineContent = { Text("Export Folder as ZIP") },
                        supportingContent = { Text("Annotated PDFs and cached originals") },
                        leadingContent = {
                            Icon(Icons.Default.Share, contentDescription = null)
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                contextMenuDoc = null
                                onExportFolder(doc)
                            }
                    )
                }

                ListItem(
                    headlineContent = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    leadingContent = {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            val target = doc
                            contextMenuDoc = null
                            documentPendingDelete = target
                        }
                )
            }
        }
    }

    // Creation Bottom Sheet
    if (showCreateMenu) {
        ModalBottomSheet(
            onDismissRequest = { showCreateMenu = false },
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "New Item",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 4.dp)
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                ListItem(
                    headlineContent = { Text("New Folder", fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(
                            if (currentFolder != null) "Create a subfolder inside ${currentFolder.visibleName}"
                            else "Organize your notebooks and PDFs"
                        )
                    },
                    leadingContent = {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showCreateMenu = false
                            showNewFolderDialog = true
                        }
                )

                ListItem(
                    headlineContent = { Text("New Typed Notebook / Import .md", fontWeight = FontWeight.Medium) },
                    supportingContent = { Text("Write a native notebook (--- for pages) or import Markdown") },
                    leadingContent = {
                        Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showCreateMenu = false
                            onNewTypedNotebook()
                        }
                )

                ListItem(
                    headlineContent = { Text("Quick Capture (Task or Note)", fontWeight = FontWeight.Medium) },
                    supportingContent = { Text("Add to Tasks or append to your Quick Notes notebook") },
                    leadingContent = {
                        Icon(Icons.Default.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showCreateMenu = false
                            onQuickCapture()
                        }
                )

                ListItem(
                    headlineContent = { Text("Save Web Page (URL)", fontWeight = FontWeight.Medium) },
                    supportingContent = { Text("Turn a link into a clean PDF synced to reMarkable") },
                    leadingContent = {
                        Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showCreateMenu = false
                            onOpenWebClipper()
                        }
                )

                ListItem(
                    headlineContent = { Text("Record Meeting Notes", fontWeight = FontWeight.Medium) },
                    supportingContent = { Text("Live transcription & auto-generated notebook") },
                    leadingContent = {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showCreateMenu = false
                            onOpenMeetingRecorder()
                        }
                )

                ListItem(
                    headlineContent = { Text("Optimize for reMarkable", fontWeight = FontWeight.Medium) },
                    supportingContent = { Text("Convert PDF, EPUB, CBZ, Office or image") },
                    leadingContent = {
                        Icon(Icons.Default.FlashOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showCreateMenu = false
                            onOpenConverter()
                        }
                )

                ListItem(
                    headlineContent = { Text("Bulk import files", fontWeight = FontWeight.Medium) },
                    supportingContent = { Text("Import multiple PDFs, EPUBs, Office files or images") },
                    leadingContent = {
                        Icon(Icons.Default.LibraryAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showCreateMenu = false
                            onOpenBulkImport()
                        }
                )
            }
        }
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
                    "Home"
                } else {
                    docsById[destFolderId]?.visibleName ?: "folder"
                }
                onMoveDocuments(ids, destFolderId)
                docsPendingMove = emptyList()
                exitSelectionMode()
                coroutineScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val msg = if (ids.size == 1) {
                        "Moved \"${movingList.first().visibleName}\" to $destName"
                    } else {
                        "Moved ${ids.size} items to $destName"
                    }
                    snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
                }
            }
        )
    }
}

@Composable
private fun ConnectCloudInlineBanner(
    onPairAccount: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Connect reMarkable Cloud",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Sync your notebooks, reading progress, and tasks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onPairAccount,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 40.dp)
            ) {
                Text("Pair")
            }
        }
    }
}

@Composable
private fun LibraryEmptyState(
    pinnedOnlyMode: Boolean,
    searchQuery: String,
    selectedFilter: DocumentFilter,
    onClearFilter: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = if (pinnedOnlyMode) Icons.Default.StarOutline else Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = when {
                    searchQuery.isNotBlank() -> "No matching notes or documents"
                    pinnedOnlyMode -> "No pinned items yet"
                    selectedFilter != DocumentFilter.ALL -> "No ${selectedFilter.label.lowercase(Locale.US)} here"
                    else -> "Folder is empty"
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = when {
                    searchQuery.isNotBlank() -> "Try a different keyword or clear your filter."
                    pinnedOnlyMode -> "Long-press or tap ⋮ on any notebook or PDF to pin it here for quick access."
                    selectedFilter != DocumentFilter.ALL -> "Switch back to All to browse your full library."
                    else -> "Tap + to create a quick note, record a meeting, or optimize a document."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (searchQuery.isNotBlank() || (!pinnedOnlyMode && selectedFilter != DocumentFilter.ALL)) {
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(onClick = onClearFilter) {
                    Text("Show All")
                }
            }
        }
    }
}

@Composable
private fun ContinueShelfSection(
    recentDocs: List<DocumentItem>,
    blobStore: BlobStore?,
    onOpenDocument: (DocumentItem) -> Unit,
    onLongClick: (DocumentItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader(title = "Continue", count = recentDocs.size)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            recentDocs.forEach { recent ->
                RecentJumpCard(
                    document = recent,
                    blobStore = blobStore,
                    onClick = { onOpenDocument(recent) },
                    onLongClick = { onLongClick(recent) }
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title.uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.7.sp
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecentJumpCard(
    document: DocumentItem,
    blobStore: BlobStore? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val thumb = rememberCoverThumbnail(
        doc = document,
        blobStore = blobStore,
        targetWidth = 84,
        targetHeight = 112
    )
    val totalPgs = maxOf(document.pages.size, document.pageCount)
    val progress = if (totalPgs > 1 && document.lastOpenedPage > 0) {
        ((document.lastOpenedPage + 1).toFloat() / totalPgs.toFloat()).coerceIn(0.05f, 1f)
    } else 0f

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .width(216.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.size(width = 40.dp, height = 52.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        val icon = when {
                            document.fileType == "pdf" -> Icons.Default.PictureAsPdf
                            document.fileType == "epub" -> Icons.Default.Book
                            else -> Icons.Default.EditNote
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = document.visibleName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = if (document.lastOpenedPage > 0 && totalPgs > 0) {
                    "p. ${document.lastOpenedPage + 1}/$totalPgs • ${formatRelativeDate(document.lastModified)}"
                } else {
                    formatRelativeDate(document.lastModified)
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        gapSize = 0.dp,
                        drawStopIndicator = {}
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderCompactTile(
    folder: DocumentItem,
    allDocuments: List<DocumentItem>,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val childCount = remember(folder.id, allDocuments) {
        allDocuments.count { it.parent == folder.id && !it.deleted && it.parent != "trash" }
    }

    Surface(
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.visibleName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (childCount == 0) "Empty" else "$childCount ${if (childCount == 1) "item" else "items"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DocumentCard(
    document: DocumentItem,
    blobStore: BlobStore? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onOptionsClick: (() -> Unit)? = null
) {
    val coverThumb = rememberCoverThumbnail(
        doc = document,
        blobStore = blobStore,
        targetWidth = 96,
        targetHeight = 128
    )
    val totalPgs = maxOf(document.pages.size, document.pageCount)

    Surface(
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (isSelectionMode) 12.dp else 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.size(width = 44.dp, height = 56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (coverThumb != null && !document.isFolder) {
                        Image(
                            bitmap = coverThumb.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        val icon = when {
                            document.isFolder -> Icons.Default.Folder
                            document.fileType == "pdf" -> Icons.Default.PictureAsPdf
                            document.fileType == "epub" -> Icons.Default.Book
                            else -> Icons.Default.EditNote
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = document.visibleName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (document.pinned) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = "Pinned",
                            tint = StatusWarning,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!document.isFolder && totalPgs > 0) {
                        val pageLabel = if (document.lastOpenedPage > 0) {
                            "p. ${document.lastOpenedPage + 1}/$totalPgs"
                        } else {
                            "$totalPgs ${if (totalPgs == 1) "pg" else "pgs"}"
                        }
                        Text(
                            text = pageLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (document.lastModified > 0L) {
                        Text(
                            text = formatRelativeDate(document.lastModified),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (document.needsOptimization(cachedDocumentSizeBytes(document, blobStore))) {
                        Surface(
                            color = StatusWarning.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Needs optimisation",
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (document.localOnly) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Local",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            } else if (onOptionsClick != null) {
                // Full 48dp Material 3 touch target
                IconButton(onClick = onOptionsClick) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Options for ${document.visibleName}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DocumentGridCard(
    document: DocumentItem,
    blobStore: BlobStore? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onOptionsClick: (() -> Unit)? = null
) {
    val coverThumb = rememberCoverThumbnail(
        doc = document,
        blobStore = blobStore,
        targetWidth = 140,
        targetHeight = 186
    )
    val totalPgs = maxOf(document.pages.size, document.pageCount)
    val progress = if (totalPgs > 1 && document.lastOpenedPage > 0) {
        ((document.lastOpenedPage + 1).toFloat() / totalPgs.toFloat()).coerceIn(0.05f, 1f)
    } else 0f

    Surface(
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.82f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (coverThumb != null && !document.isFolder) {
                    Image(
                        bitmap = coverThumb.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val icon = when {
                        document.fileType == "pdf" -> Icons.Default.PictureAsPdf
                        document.fileType == "epub" -> Icons.Default.Book
                        else -> Icons.Default.EditNote
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp)
                    )
                }

                if (isSelectionMode) {
                    Surface(
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        shape = CircleShape,
                        border = if (isSelected) null else BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(26.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                if (document.pinned) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(26.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = "Pinned",
                                tint = StatusWarning,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }

                if (document.needsOptimization(cachedDocumentSizeBytes(document, blobStore))) {
                    Surface(
                        color = StatusWarning.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 6.dp, bottom = if (progress > 0f) 9.dp else 6.dp)
                    ) {
                        Text(
                            text = "Optimize",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF18181B),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                if (progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(3.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                        gapSize = 0.dp,
                        drawStopIndicator = {}
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 0.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = document.visibleName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val desc = if (document.lastOpenedPage > 0 && totalPgs > 0) {
                        "p. ${document.lastOpenedPage + 1}/$totalPgs • ${formatRelativeDate(document.lastModified)}"
                    } else if (totalPgs > 0) {
                        "$totalPgs pgs • ${formatRelativeDate(document.lastModified)}"
                    } else {
                        formatRelativeDate(document.lastModified)
                    }
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onOptionsClick != null) {
                    // Full 48dp Material 3 touch target
                    IconButton(onClick = onOptionsClick) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Options for ${document.visibleName}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun cachedDocumentSizeBytes(doc: DocumentItem, blobStore: BlobStore?): Long {
    if (doc.sizeBytes > 0L || blobStore == null || doc.isFolder) return doc.sizeBytes
    val payloadHash = doc.subfiles.entries.firstOrNull {
        it.key.endsWith(".pdf", ignoreCase = true) || it.key.endsWith(".epub", ignoreCase = true)
    }?.value ?: return 0L
    return runCatching {
        val f = blobStore.getBlobFile(payloadHash)
        if (f.exists()) f.length() else 0L
    }.getOrDefault(0L)
}

private fun formatRelativeDate(epochMs: Long): String {
    val ms = if (epochMs in 1..99_999_999_999L) epochMs * 1000L else epochMs
    val diffMs = System.currentTimeMillis() - ms
    val mins = diffMs / 60_000L
    val hours = mins / 60L
    val days = hours / 24L
    return when {
        diffMs < 0 -> SimpleDateFormat("MMM d", Locale.US).format(Date(ms))
        mins < 1 -> "Just now"
        mins < 60 -> "${mins}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago"
        else -> SimpleDateFormat("MMM d", Locale.US).format(Date(ms))
    }
}

internal fun isProtectedRootTasksNotebook(doc: DocumentItem): Boolean =
    !doc.isFolder && doc.parent.isEmpty() && doc.visibleName.trim().equals("Tasks", ignoreCase = true)

internal fun computeExcludedMoveTargetIds(
    allDocuments: List<DocumentItem>,
    movingIds: Set<String>
): Set<String> {
    if (movingIds.isEmpty()) return emptySet()
    val excluded = HashSet<String>(movingIds)
    val childrenByParent = allDocuments
        .filter { it.isFolder && !it.deleted && it.parent != "trash" }
        .groupBy { it.parent }
    val queue = ArrayDeque<String>(movingIds)
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        val children = childrenByParent[current].orEmpty()
        for (child in children) {
            if (excluded.add(child.id)) {
                queue.addLast(child.id)
            }
        }
    }
    return excluded
}

private data class MoveFolderRow(
    val id: String,
    val name: String,
    val depth: Int
)

private fun buildMoveFolderRows(
    allDocuments: List<DocumentItem>,
    excludedIds: Set<String>
): List<MoveFolderRow> {
    val validFolders = allDocuments.filter {
        it.isFolder && !it.deleted && it.parent != "trash" && it.id !in excludedIds
    }
    val validIds = validFolders.mapTo(HashSet()) { it.id }
    val childrenByParent = validFolders.groupBy { folder ->
        if (folder.parent.isEmpty() || folder.parent !in validIds) "" else folder.parent
    }
    val result = mutableListOf<MoveFolderRow>()
    val visited = HashSet<String>()

    fun traverse(parentId: String, depth: Int) {
        val children = childrenByParent[parentId]
            .orEmpty()
            .sortedBy { it.visibleName.lowercase(Locale.US) }
        for (child in children) {
            if (visited.add(child.id)) {
                result.add(MoveFolderRow(id = child.id, name = child.visibleName, depth = depth))
                traverse(child.id, depth + 1)
            }
        }
    }

    traverse("", 0)
    return result
}

@Composable
internal fun NewFolderDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var folderName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.CreateNewFolder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "New Folder",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            OutlinedTextField(
                value = folderName,
                onValueChange = { folderName = it },
                singleLine = true,
                label = { Text("Folder name") },
                placeholder = { Text("e.g. Reading List") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        val clean = folderName.trim()
                        if (clean.isNotEmpty()) {
                            onCreate(clean)
                        }
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val clean = folderName.trim()
                    if (clean.isNotEmpty()) {
                        onCreate(clean)
                    }
                },
                enabled = folderName.isNotBlank()
            ) {
                Text("Create")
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
internal fun MoveToFolderDialog(
    allDocuments: List<DocumentItem>,
    movingIds: Set<String>,
    currentParentId: String?,
    defaultNewFolderParentId: String = "",
    onDismiss: () -> Unit,
    onSelectDestination: (String) -> Unit,
    onCreateFolder: (name: String, parentId: String) -> Unit
) {
    var showInlineCreate by remember { mutableStateOf(false) }

    val excludedIds = remember(allDocuments, movingIds) {
        computeExcludedMoveTargetIds(allDocuments, movingIds)
    }
    val folderRows = remember(allDocuments, excludedIds) {
        buildMoveFolderRows(allDocuments, excludedIds)
    }

    if (showInlineCreate) {
        val safeNewParent = if (defaultNewFolderParentId in excludedIds) "" else defaultNewFolderParentId
        NewFolderDialog(
            onDismiss = { showInlineCreate = false },
            onCreate = { name ->
                onCreateFolder(name, safeNewParent)
                showInlineCreate = false
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (movingIds.size > 1) "Move ${movingIds.size} Items" else "Move to Folder",
                    style = MaterialTheme.typography.titleMedium
                )
                TextButton(
                    onClick = { showInlineCreate = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New Folder", style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item(key = "__root__") {
                    val isCurrent = currentParentId == ""
                    Surface(
                        color = if (isCurrent) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f) else Color.Transparent,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isCurrent) { onSelectDestination("") }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Home,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Home (Root)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCurrent) {
                                Text(
                                    text = "Current",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                items(folderRows, key = { it.id }) { row ->
                    val isCurrent = currentParentId == row.id
                    Surface(
                        color = if (isCurrent) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f) else Color.Transparent,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isCurrent) { onSelectDestination(row.id) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = (10 + (row.depth.coerceAtMost(5) * 16)).dp,
                                    end = 10.dp,
                                    top = 11.dp,
                                    bottom = 11.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                text = row.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCurrent) {
                                Text(
                                    text = "Current",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (folderRows.isEmpty()) {
                    item(key = "__empty__") {
                        Text(
                            text = "No other folders available. Tap \"+ New Folder\" to create one.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun BulkSelectionActionBar(
    selectedCount: Int,
    allSelected: Boolean,
    canSelectAll: Boolean,
    canMove: Boolean,
    canDelete: Boolean,
    onToggleSelectAll: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "$selectedCount selected",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(
                        onClick = onToggleSelectAll,
                        enabled = canSelectAll
                    ) {
                        Text(if (allSelected) "Clear" else "Select all")
                    }
                    TextButton(onClick = onDone) {
                        Text("Done")
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onMove,
                    enabled = canMove,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Move")
                }
                Button(
                    onClick = onDelete,
                    enabled = canDelete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete")
                }
            }
        }
    }
}
