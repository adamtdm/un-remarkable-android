package com.unremarkable.android.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.unremarkable.android.R
import com.unremarkable.android.storage.AnnotationStore
import com.unremarkable.android.storage.AppSettings
import com.unremarkable.android.storage.TaskItem
import com.unremarkable.android.ui.screens.AskScreen
import com.unremarkable.android.ui.screens.DocumentFilter
import com.unremarkable.android.ui.screens.HighlightsScreen
import com.unremarkable.android.ui.screens.LibraryScreen
import com.unremarkable.android.ui.screens.LibrarySort
import com.unremarkable.android.ui.screens.LibraryViewMode
import com.unremarkable.android.ui.screens.ReaderScreen
import com.unremarkable.android.ui.screens.TasksScreen
import com.unremarkable.android.ui.screens.ToolsScreen
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.cloud.CompanionAskResponse
import com.unremarkable.core.cloud.CompanionHighlightBook
import com.unremarkable.core.cloud.CompanionSearchResult
import com.unremarkable.core.cloud.RMCloudClient
import com.unremarkable.core.model.DocumentItem
import java.io.File

const val FOLDABLE_BREAKPOINT_DP = 600

private val EaseOutExpo = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val SIDEBAR_MINIMIZED_WIDTH = 72.dp
private val SIDEBAR_EXPANDED_WIDTH = 248.dp

enum class PhoneTab(val label: String) {
    LIBRARY("Library"),
    TASKS("Tasks"),
    PINNED("Pinned"),
    TOOLS("Tools")
}

private enum class FoldablePane {
    LIBRARY,
    TASKS,
    HIGHLIGHTS,
    ASK
}

private enum class PhoneCompanionOverlay {
    HIGHLIGHTS,
    ASK
}

@Composable
fun AdaptiveScaffold(
    documents: List<DocumentItem>,
    tasks: List<TaskItem> = emptyList(),
    isAuthenticated: Boolean = true,
    isSyncing: Boolean,
    isScanningTasks: Boolean = false,
    syncStatusMessage: String = "",
    syncGeneration: Long,
    currentFolderId: String,
    onOpenFolder: (String) -> Unit,
    onSyncNow: () -> Unit,
    onPairAccount: () -> Unit = {},
    onQuickCapture: () -> Unit,
    onNewTypedNotebook: () -> Unit = {},
    onOpenWebClipper: () -> Unit = {},
    onOpenConverter: () -> Unit,
    onOpenBulkImport: () -> Unit = {},
    onOptimizeDocument: ((DocumentItem) -> Unit)? = null,
    onExportFolder: ((DocumentItem) -> Unit)? = null,
    availableUpdateVersion: String? = null,
    onCheckForUpdate: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenMeetingRecorder: () -> Unit = {},
    onOptimizeCurrentPdf: ((File, String) -> Unit)? = null,
    selectedDocument: DocumentItem?,
    selectedDocumentInitialPage: Int? = null,
    onSelectDocument: (DocumentItem?) -> Unit,
    onOpenDocumentAtPage: (DocumentItem, Int) -> Unit = { doc, _ -> onSelectDocument(doc) },
    onAddTask: (String) -> Unit = {},
    onToggleTask: (TaskItem, Boolean) -> Unit = { _, _ -> },
    onDeleteTask: (TaskItem) -> Unit = {},
    onRestoreTask: (TaskItem) -> Unit = {},
    onMarkAllTasksComplete: () -> List<TaskItem> = { emptyList() },
    onRestoreTasks: (List<TaskItem>) -> Unit = {},
    onScanNotebooksForTasks: () -> Unit = {},
    onSyncTasksNotebook: () -> Unit = {},
    blobStore: BlobStore? = null,
    annotationStore: AnnotationStore? = null,
    appSettings: AppSettings? = null,
    cloudClient: RMCloudClient? = null,
    initialIsSidebarMinimized: Boolean = false,
    onSidebarMinimizedChanged: ((Boolean) -> Unit)? = null,
    onTogglePin: (DocumentItem) -> Unit = {},
    onRenameDocument: (DocumentItem, String) -> Unit = { _, _ -> },
    onDeleteDocument: (DocumentItem) -> Unit = {},
    onDeleteDocuments: ((List<DocumentItem>) -> Unit)? = null,
    onRestoreDocument: (DocumentItem) -> Unit = {},
    onCreateFolder: (name: String, parentId: String) -> Unit = { _, _ -> },
    onMoveDocuments: (docIds: List<String>, destFolderId: String) -> Unit = { _, _ -> },
    onEditTask: (String, String) -> Unit = { _, _ -> },
    tasksNotebookSyncEnabled: Boolean = true,
    onToggleTasksNotebookSync: (Boolean) -> Unit = {},
    onPageChanged: ((docId: String, pageIndex: Int) -> Unit)? = null,
    isTasksCompanionMode: Boolean = false,
    isTasksReadOnly: Boolean = false,
    tasksCompanionBanner: String? = null,
    companionSearchEnabled: Boolean = false,
    companionSearchResults: List<CompanionSearchResult> = emptyList(),
    isSearchingCompanion: Boolean = false,
    companionSearchError: String? = null,
    companionUnreachableBanner: String? = null,
    onCompanionSearchQueryChanged: (String) -> Unit = {},
    companionShowHighlights: Boolean = false,
    companionHighlights: List<CompanionHighlightBook> = emptyList(),
    isRefreshingHighlights: Boolean = false,
    onRefreshHighlights: () -> Unit = {},
    companionShowAsk: Boolean = false,
    onAskCompanion: (suspend (String) -> Result<CompanionAskResponse>)? = null,
    companionStatusSummary: String? = null,
    onEditPageText: (suspend (docId: String, pageIndex: Int, markdown: String) -> DocumentItem?)? = null,
    modifier: Modifier = Modifier
) {
    val configuration = LocalConfiguration.current
    val isFoldableOrExpanded = configuration.screenWidthDp >= FOLDABLE_BREAKPOINT_DP

    var isSidebarMinimized by remember { mutableStateOf(initialIsSidebarMinimized) }
    var isReaderFullscreen by remember(selectedDocument?.id) { mutableStateOf(false) }
    var focusSearchTrigger by remember { mutableLongStateOf(0L) }
    var showFavoritesShelf by remember { mutableStateOf(false) }
    var activePhoneTab by remember { mutableStateOf(PhoneTab.LIBRARY) }
    var activeFoldablePane by remember { mutableStateOf(FoldablePane.LIBRARY) }
    var phoneCompanionOverlay by remember { mutableStateOf<PhoneCompanionOverlay?>(null) }

    LaunchedEffect(companionShowHighlights, companionShowAsk) {
        if (activeFoldablePane == FoldablePane.HIGHLIGHTS && !companionShowHighlights) {
            activeFoldablePane = FoldablePane.LIBRARY
        }
        if (activeFoldablePane == FoldablePane.ASK && !companionShowAsk) {
            activeFoldablePane = FoldablePane.LIBRARY
        }
        if (phoneCompanionOverlay == PhoneCompanionOverlay.HIGHLIGHTS && !companionShowHighlights) {
            phoneCompanionOverlay = null
        }
        if (phoneCompanionOverlay == PhoneCompanionOverlay.ASK && !companionShowAsk) {
            phoneCompanionOverlay = null
        }
    }

    val openTaskCount = remember(tasks) { tasks.count { !it.completed } }
    val activeDocCount = remember(documents) {
        documents.count { !it.isFolder && !it.deleted && it.parent != "trash" }
    }

    // Hoisted Library UI & per-folder scroll states so navigating between Grid <-> Reader never resets context
    val gridStates = remember { mutableMapOf<String, LazyGridState>() }
    val listStates = remember { mutableMapOf<String, LazyListState>() }
    var searchQuery by remember { mutableStateOf("") }
    LaunchedEffect(searchQuery, companionSearchEnabled) {
        onCompanionSearchQueryChanged(searchQuery)
    }
    var selectedFilter by remember { mutableStateOf(DocumentFilter.ALL) }
    var sortMode by remember { mutableStateOf(LibrarySort.MODIFIED) }
    var viewMode by remember {
        mutableStateOf(if (appSettings?.isGridView != false) LibraryViewMode.GRID else LibraryViewMode.LIST)
    }

    fun updateViewMode(mode: LibraryViewMode) {
        viewMode = mode
        appSettings?.isGridView = (mode == LibraryViewMode.GRID)
    }

    fun setMinimized(minimized: Boolean) {
        isSidebarMinimized = minimized
        isReaderFullscreen = false
        onSidebarMinimizedChanged?.invoke(minimized)
    }

    fun goHome() {
        searchQuery = ""
        selectedFilter = DocumentFilter.ALL
        activeFoldablePane = FoldablePane.LIBRARY
        phoneCompanionOverlay = null
        activePhoneTab = PhoneTab.LIBRARY
        onOpenFolder("")
        onSelectDocument(null)
    }

    val keyModifier = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown) {
            if (event.isCtrlPressed || event.isMetaPressed) {
                when (event.key) {
                    Key.F -> {
                        activeFoldablePane = FoldablePane.LIBRARY
                        phoneCompanionOverlay = null
                        activePhoneTab = PhoneTab.LIBRARY
                        onSelectDocument(null)
                        focusSearchTrigger = System.currentTimeMillis()
                        true
                    }
                    Key.N -> {
                        onQuickCapture()
                        true
                    }
                    Key.R -> {
                        onSyncNow()
                        true
                    }
                    else -> false
                }
            } else if (event.key == Key.Escape) {
                if (selectedDocument != null) {
                    onSelectDocument(null)
                    true
                } else false
            } else false
        } else false
    }

    if (isFoldableOrExpanded) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .then(keyModifier)
        ) {
            AnimatedVisibility(
                visible = !(selectedDocument != null && isReaderFullscreen),
                enter = expandHorizontally(tween(240, easing = EaseOutExpo)) + fadeIn(tween(180)),
                exit = shrinkHorizontally(tween(200, easing = EaseOutExpo)) + fadeOut(tween(140)),
                label = "FoldableSideMenuVisibility"
            ) {
                Row(modifier = Modifier.fillMaxHeight()) {
                    FoldableSideMenu(
                        isMinimized = isSidebarMinimized,
                        isSyncing = isSyncing,
                        documents = documents,
                        openTaskCount = openTaskCount,
                        activePane = if (selectedDocument == null) activeFoldablePane else FoldablePane.LIBRARY,
                        showHighlights = companionShowHighlights,
                        showAsk = companionShowAsk,
                        currentFolderId = currentFolderId,
                        selectedDocument = selectedDocument,
                        selectedFilter = selectedFilter,
                        searchQuery = searchQuery,
                        onToggleMinimized = { setMinimized(!isSidebarMinimized) },
                        onGoHome = ::goHome,
                        onBackToLibrary = {
                            activeFoldablePane = FoldablePane.LIBRARY
                            if (selectedDocument != null) {
                                onSelectDocument(null)
                            } else {
                                goHome()
                            }
                        },
                        onTasksClick = {
                            onSelectDocument(null)
                            activeFoldablePane = FoldablePane.TASKS
                        },
                        onHighlightsClick = {
                            onSelectDocument(null)
                            activeFoldablePane = FoldablePane.HIGHLIGHTS
                            onRefreshHighlights()
                        },
                        onAskClick = {
                            onSelectDocument(null)
                            activeFoldablePane = FoldablePane.ASK
                        },
                        onSearchClick = {
                            activeFoldablePane = FoldablePane.LIBRARY
                            if (selectedDocument != null) {
                                onSelectDocument(null)
                            }
                            focusSearchTrigger = System.currentTimeMillis()
                        },
                        onPinnedClick = {
                            activeFoldablePane = FoldablePane.LIBRARY
                            if (selectedDocument != null) {
                                showFavoritesShelf = true
                            } else {
                                selectedFilter = if (selectedFilter == DocumentFilter.PINNED) {
                                    DocumentFilter.ALL
                                } else {
                                    DocumentFilter.PINNED
                                }
                            }
                        },
                        onOpenMeetingRecorder = onOpenMeetingRecorder,
                        onNewTypedNotebook = onNewTypedNotebook,
                        onQuickCapture = onQuickCapture,
                        onOpenWebClipper = onOpenWebClipper,
                        onOpenConverter = onOpenConverter,
                        onOpenBulkImport = onOpenBulkImport,
                        onSyncNow = onSyncNow,
                        onOpenSettings = onOpenSettings,
                        onEnterFullscreen = { isReaderFullscreen = true },
                        onSelectDocument = { doc ->
                            activeFoldablePane = FoldablePane.LIBRARY
                            onSelectDocument(doc)
                        }
                    )
                    VerticalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                AnimatedContent(
                    targetState = Triple(selectedDocument, activeFoldablePane, selectedDocumentInitialPage),
                    contentKey = { (doc, pane, _) ->
                        when {
                            doc != null -> "reader:${doc.id}"
                            else -> pane.name
                        }
                    },
                    transitionSpec = {
                        fadeIn(tween(200, easing = EaseOutExpo)) togetherWith fadeOut(tween(140))
                    },
                    label = "FoldableStageTransition",
                    modifier = Modifier.fillMaxSize()
                ) { (targetDoc, pane, pageOverride) ->
                    when {
                        targetDoc != null -> {
                            ReaderScreen(
                                document = targetDoc,
                                allDocuments = documents,
                                blobStore = blobStore,
                                annotationStore = annotationStore,
                                appSettings = appSettings,
                                cloudClient = cloudClient,
                                isFoldable = true,
                                isFullscreen = isReaderFullscreen,
                                isBackEnabled = selectedDocument != null,
                                initialPageOverride = pageOverride,
                                onToggleFullscreen = { isReaderFullscreen = !isReaderFullscreen },
                                onSelectDocument = { onSelectDocument(it) },
                                onOpenMeetingRecorder = onOpenMeetingRecorder,
                                onOptimizeCurrentPdf = onOptimizeCurrentPdf,
                                onPageChanged = onPageChanged,
                                onEditPageText = onEditPageText,
                                onBack = { onSelectDocument(null) }
                            )
                        }
                        pane == FoldablePane.TASKS -> {
                            TasksScreen(
                                tasks = tasks,
                                documents = documents,
                                isScanning = isScanningTasks,
                                hasSideRail = true,
                                onAddTask = onAddTask,
                                onToggleTask = onToggleTask,
                                onDeleteTask = onDeleteTask,
                                onRestoreTask = onRestoreTask,
                                onMarkAllOpenComplete = onMarkAllTasksComplete,
                                onRestoreTasks = onRestoreTasks,
                                onScanNotebooks = onScanNotebooksForTasks,
                                onSyncTasksNotebook = onSyncTasksNotebook,
                                onOpenDocumentAtPage = onOpenDocumentAtPage,
                                onEditTask = onEditTask,
                                tasksNotebookSyncEnabled = tasksNotebookSyncEnabled,
                                onToggleTasksNotebookSync = onToggleTasksNotebookSync,
                                isCompanionMode = isTasksCompanionMode,
                                isReadOnly = isTasksReadOnly,
                                companionBanner = tasksCompanionBanner,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        pane == FoldablePane.HIGHLIGHTS -> {
                            HighlightsScreen(
                                books = companionHighlights,
                                documents = documents,
                                isRefreshing = isRefreshingHighlights,
                                unreachableBanner = companionUnreachableBanner,
                                hasSideRail = true,
                                onRefresh = onRefreshHighlights,
                                onOpenDocumentAtPage = onOpenDocumentAtPage,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        pane == FoldablePane.ASK && onAskCompanion != null -> {
                            AskScreen(
                                documents = documents,
                                hasSideRail = true,
                                onAsk = onAskCompanion,
                                onOpenDocumentAtPage = onOpenDocumentAtPage,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        else -> {
                            LibraryScreen(
                                documents = documents,
                                isSyncing = isSyncing,
                                syncStatusMessage = syncStatusMessage,
                                syncGeneration = syncGeneration,
                                currentFolderId = currentFolderId,
                                blobStore = blobStore,
                                isFoldable = true,
                                hasSideRail = true,
                                isAuthenticated = isAuthenticated,
                                isBackEnabled = selectedDocument == null,
                                focusSearchTrigger = focusSearchTrigger,
                                gridStates = gridStates,
                                listStates = listStates,
                                externalSearchQuery = searchQuery,
                                onExternalSearchQueryChange = { searchQuery = it },
                                externalFilter = selectedFilter,
                                onExternalFilterChange = { selectedFilter = it },
                                externalSortMode = sortMode,
                                onExternalSortModeChange = { sortMode = it },
                                externalViewMode = viewMode,
                                onExternalViewModeChange = ::updateViewMode,
                                onMinimizeSidebar = { setMinimized(!isSidebarMinimized) },
                                onGoHome = ::goHome,
                                onOpenDocument = { onSelectDocument(it) },
                                onOpenDocumentAtPage = onOpenDocumentAtPage,
                                onOpenFolder = onOpenFolder,
                                onSyncNow = onSyncNow,
                                onPairAccount = onPairAccount,
                                onQuickCapture = onQuickCapture,
                                onNewTypedNotebook = onNewTypedNotebook,
                                onOpenWebClipper = onOpenWebClipper,
                                onOpenConverter = onOpenConverter,
                                onOpenBulkImport = onOpenBulkImport,
                                onOptimizeDocument = onOptimizeDocument,
                                onExportFolder = onExportFolder,
                                onOpenSettings = onOpenSettings,
                                onOpenMeetingRecorder = onOpenMeetingRecorder,
                                onTogglePin = onTogglePin,
                                onRenameDocument = onRenameDocument,
                                onDeleteDocument = onDeleteDocument,
                                onDeleteDocuments = onDeleteDocuments,
                                onRestoreDocument = onRestoreDocument,
                                onCreateFolder = onCreateFolder,
                                onMoveDocuments = onMoveDocuments,
                                companionSearchEnabled = companionSearchEnabled,
                                companionSearchResults = companionSearchResults,
                                isSearchingCompanion = isSearchingCompanion,
                                companionSearchError = companionSearchError,
                                companionUnreachableBanner = companionUnreachableBanner,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                FavoritesShelf(
                    isVisible = showFavoritesShelf,
                    documents = documents,
                    onSelectDocument = {
                        onSelectDocument(it)
                        showFavoritesShelf = false
                    },
                    onDismiss = { showFavoritesShelf = false }
                )
            }
        }
    } else {
        // Standard Phone Layout A: Thumb-Zone Material 3 Workspace (4-tab Bottom Navigation Bar)
        BackHandler(enabled = selectedDocument == null && activePhoneTab != PhoneTab.LIBRARY) {
            activePhoneTab = PhoneTab.LIBRARY
        }

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .then(keyModifier)
        ) {
            AnimatedContent(
                targetState = Pair(selectedDocument, selectedDocumentInitialPage),
                contentKey = { (doc, _) -> doc != null },
                transitionSpec = {
                    if (targetState.first != null) {
                        (slideInHorizontally(tween(260, easing = EaseOutExpo)) { it / 7 } +
                            fadeIn(tween(200)))
                            .togetherWith(
                                slideOutHorizontally(tween(240, easing = EaseOutExpo)) { -it / 14 } +
                                    fadeOut(tween(150))
                            )
                    } else {
                        (slideInHorizontally(tween(240, easing = EaseOutExpo)) { -it / 14 } +
                            fadeIn(tween(180)))
                            .togetherWith(
                                slideOutHorizontally(tween(240, easing = EaseOutExpo)) { it / 7 } +
                                    fadeOut(tween(150))
                            )
                    }
                },
                label = "PhoneStageTransition",
                modifier = Modifier.fillMaxSize()
            ) { (targetDoc, pageOverride) ->
                if (targetDoc != null) {
                    ReaderScreen(
                        document = targetDoc,
                        allDocuments = documents,
                        blobStore = blobStore,
                        annotationStore = annotationStore,
                        appSettings = appSettings,
                        cloudClient = cloudClient,
                        isFoldable = false,
                        isFullscreen = false,
                        isBackEnabled = selectedDocument != null,
                        initialPageOverride = pageOverride,
                        onSelectDocument = { onSelectDocument(it) },
                        onOpenMeetingRecorder = onOpenMeetingRecorder,
                        onOptimizeCurrentPdf = onOptimizeCurrentPdf,
                        onPageChanged = onPageChanged,
                        onEditPageText = onEditPageText,
                        onBack = { onSelectDocument(null) }
                    )
                } else {
                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp
                            ) {
                                NavigationBarItem(
                                    selected = activePhoneTab == PhoneTab.LIBRARY,
                                    onClick = {
                                        if (activePhoneTab == PhoneTab.LIBRARY) {
                                            onOpenFolder("")
                                        } else {
                                            activePhoneTab = PhoneTab.LIBRARY
                                        }
                                    },
                                    icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                                    label = { Text(PhoneTab.LIBRARY.label) }
                                )

                                NavigationBarItem(
                                    selected = activePhoneTab == PhoneTab.TASKS,
                                    onClick = { activePhoneTab = PhoneTab.TASKS },
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (openTaskCount > 0) {
                                                    Badge {
                                                        Text(
                                                            text = if (openTaskCount > 99) "99+" else "$openTaskCount"
                                                        )
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.TaskAlt, contentDescription = null)
                                        }
                                    },
                                    label = { Text(PhoneTab.TASKS.label) }
                                )

                                NavigationBarItem(
                                    selected = activePhoneTab == PhoneTab.PINNED,
                                    onClick = { activePhoneTab = PhoneTab.PINNED },
                                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                                    label = { Text(PhoneTab.PINNED.label) }
                                )

                                NavigationBarItem(
                                    selected = activePhoneTab == PhoneTab.TOOLS,
                                    onClick = { activePhoneTab = PhoneTab.TOOLS },
                                    icon = { Icon(Icons.Default.Bolt, contentDescription = null) },
                                    label = { Text(PhoneTab.TOOLS.label) }
                                )
                            }
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = innerPadding.calculateBottomPadding())
                        ) {
                            when (activePhoneTab) {
                                PhoneTab.LIBRARY -> {
                                    LibraryScreen(
                                        documents = documents,
                                        isSyncing = isSyncing,
                                        syncStatusMessage = syncStatusMessage,
                                        syncGeneration = syncGeneration,
                                        currentFolderId = currentFolderId,
                                        blobStore = blobStore,
                                        isFoldable = false,
                                        hasSideRail = false,
                                        pinnedOnlyMode = false,
                                        isAuthenticated = isAuthenticated,
                                        isBackEnabled = selectedDocument == null,
                                        focusSearchTrigger = focusSearchTrigger,
                                        gridStates = gridStates,
                                        listStates = listStates,
                                        externalSearchQuery = searchQuery,
                                        onExternalSearchQueryChange = { searchQuery = it },
                                        externalFilter = if (selectedFilter == DocumentFilter.PINNED) DocumentFilter.ALL else selectedFilter,
                                        onExternalFilterChange = { selectedFilter = it },
                                        externalSortMode = sortMode,
                                        onExternalSortModeChange = { sortMode = it },
                                        externalViewMode = viewMode,
                                        onExternalViewModeChange = ::updateViewMode,
                                        onGoHome = ::goHome,
                                        onOpenDocument = { onSelectDocument(it) },
                                        onOpenDocumentAtPage = onOpenDocumentAtPage,
                                        onOpenFolder = onOpenFolder,
                                        onSyncNow = onSyncNow,
                                        onPairAccount = onPairAccount,
                                        onQuickCapture = onQuickCapture,
                                        onNewTypedNotebook = onNewTypedNotebook,
                                        onOpenWebClipper = onOpenWebClipper,
                                        onOpenConverter = onOpenConverter,
                                        onOpenBulkImport = onOpenBulkImport,
                                        onOptimizeDocument = onOptimizeDocument,
                                onExportFolder = onExportFolder,
                                        onOpenSettings = onOpenSettings,
                                        onOpenMeetingRecorder = onOpenMeetingRecorder,
                                        onTogglePin = onTogglePin,
                                        onRenameDocument = onRenameDocument,
                                        onDeleteDocument = onDeleteDocument,
                                        onDeleteDocuments = onDeleteDocuments,
                                        onRestoreDocument = onRestoreDocument,
                                        onCreateFolder = onCreateFolder,
                                        onMoveDocuments = onMoveDocuments,
                                        companionSearchEnabled = companionSearchEnabled,
                                        companionSearchResults = companionSearchResults,
                                        isSearchingCompanion = isSearchingCompanion,
                                        companionSearchError = companionSearchError,
                                        companionUnreachableBanner = companionUnreachableBanner,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                PhoneTab.TASKS -> {
                                    TasksScreen(
                                        tasks = tasks,
                                        documents = documents,
                                        isScanning = isScanningTasks,
                                        hasSideRail = false,
                                        onAddTask = onAddTask,
                                        onToggleTask = onToggleTask,
                                        onDeleteTask = onDeleteTask,
                                        onRestoreTask = onRestoreTask,
                                        onMarkAllOpenComplete = onMarkAllTasksComplete,
                                        onRestoreTasks = onRestoreTasks,
                                        onScanNotebooks = onScanNotebooksForTasks,
                                        onSyncTasksNotebook = onSyncTasksNotebook,
                                        onOpenDocumentAtPage = onOpenDocumentAtPage,
                                        onEditTask = onEditTask,
                                        tasksNotebookSyncEnabled = tasksNotebookSyncEnabled,
                                        onToggleTasksNotebookSync = onToggleTasksNotebookSync,
                                        isCompanionMode = isTasksCompanionMode,
                                        isReadOnly = isTasksReadOnly,
                                        companionBanner = tasksCompanionBanner,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                PhoneTab.PINNED -> {
                                    LibraryScreen(
                                        documents = documents,
                                        isSyncing = isSyncing,
                                        syncStatusMessage = syncStatusMessage,
                                        syncGeneration = syncGeneration,
                                        currentFolderId = "",
                                        blobStore = blobStore,
                                        isFoldable = false,
                                        hasSideRail = false,
                                        pinnedOnlyMode = true,
                                        isAuthenticated = isAuthenticated,
                                        isBackEnabled = false,
                                        gridStates = gridStates,
                                        listStates = listStates,
                                        externalSortMode = sortMode,
                                        onExternalSortModeChange = { sortMode = it },
                                        externalViewMode = viewMode,
                                        onExternalViewModeChange = ::updateViewMode,
                                        onOpenDocument = { onSelectDocument(it) },
                                        onOpenFolder = { folderId ->
                                            activePhoneTab = PhoneTab.LIBRARY
                                            onOpenFolder(folderId)
                                        },
                                        onSyncNow = onSyncNow,
                                        onQuickCapture = onQuickCapture,
                                        onNewTypedNotebook = onNewTypedNotebook,
                                        onOpenWebClipper = onOpenWebClipper,
                                        onOpenConverter = onOpenConverter,
                                        onOpenBulkImport = onOpenBulkImport,
                                        onOptimizeDocument = onOptimizeDocument,
                                onExportFolder = onExportFolder,
                                        onOpenSettings = onOpenSettings,
                                        onOpenMeetingRecorder = onOpenMeetingRecorder,
                                        onTogglePin = onTogglePin,
                                        onRenameDocument = onRenameDocument,
                                        onDeleteDocument = onDeleteDocument,
                                        onDeleteDocuments = onDeleteDocuments,
                                        onRestoreDocument = onRestoreDocument,
                                        onCreateFolder = onCreateFolder,
                                        onMoveDocuments = onMoveDocuments,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                PhoneTab.TOOLS -> {
                                    ToolsScreen(
                                        isAuthenticated = isAuthenticated,
                                        isSyncing = isSyncing,
                                        syncStatusMessage = syncStatusMessage,
                                        documentCount = activeDocCount,
                                        openTaskCount = openTaskCount,
                                        availableUpdateVersion = availableUpdateVersion,
                                        onQuickCapture = onQuickCapture,
                                        onNewTypedNotebook = onNewTypedNotebook,
                                        onOpenWebClipper = onOpenWebClipper,
                                        onOpenMeetingRecorder = onOpenMeetingRecorder,
                                        onOpenConverter = onOpenConverter,
                                        onOpenBulkImport = onOpenBulkImport,
                                        onScanNotebooksForTasks = {
                                            onScanNotebooksForTasks()
                                            activePhoneTab = PhoneTab.TASKS
                                        },
                                        onSyncNow = onSyncNow,
                                        onCheckForUpdate = onCheckForUpdate,
                                        onOpenSettings = onOpenSettings,
                                        onPairAccount = onPairAccount,
                                        companionShowHighlights = companionShowHighlights,
                                        companionShowAsk = companionShowAsk,
                                        companionStatusSummary = companionStatusSummary,
                                        onOpenHighlights = {
                                            onRefreshHighlights()
                                            phoneCompanionOverlay = PhoneCompanionOverlay.HIGHLIGHTS
                                        },
                                        onOpenAsk = {
                                            phoneCompanionOverlay = PhoneCompanionOverlay.ASK
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }

                    when (phoneCompanionOverlay) {
                        PhoneCompanionOverlay.HIGHLIGHTS -> {
                            HighlightsScreen(
                                books = companionHighlights,
                                documents = documents,
                                isRefreshing = isRefreshingHighlights,
                                unreachableBanner = companionUnreachableBanner,
                                hasSideRail = false,
                                onRefresh = onRefreshHighlights,
                                onOpenDocumentAtPage = { doc, pageIdx ->
                                    phoneCompanionOverlay = null
                                    onOpenDocumentAtPage(doc, pageIdx)
                                },
                                onBack = { phoneCompanionOverlay = null },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        PhoneCompanionOverlay.ASK -> {
                            if (onAskCompanion != null) {
                                AskScreen(
                                    documents = documents,
                                    hasSideRail = false,
                                    onAsk = onAskCompanion,
                                    onOpenDocumentAtPage = { doc, pageIdx ->
                                        phoneCompanionOverlay = null
                                        onOpenDocumentAtPage(doc, pageIdx)
                                    },
                                    onBack = { phoneCompanionOverlay = null },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        null -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun FoldableSideMenu(
    isMinimized: Boolean,
    isSyncing: Boolean,
    documents: List<DocumentItem>,
    openTaskCount: Int,
    activePane: FoldablePane,
    showHighlights: Boolean,
    showAsk: Boolean,
    currentFolderId: String,
    selectedDocument: DocumentItem?,
    selectedFilter: DocumentFilter,
    searchQuery: String,
    onToggleMinimized: () -> Unit,
    onGoHome: () -> Unit,
    onBackToLibrary: () -> Unit,
    onTasksClick: () -> Unit,
    onHighlightsClick: () -> Unit,
    onAskClick: () -> Unit,
    onSearchClick: () -> Unit,
    onPinnedClick: () -> Unit,
    onOpenMeetingRecorder: () -> Unit,
    onQuickCapture: () -> Unit,
    onNewTypedNotebook: () -> Unit = {},
    onOpenWebClipper: () -> Unit = {},
    onOpenConverter: () -> Unit,
    onOpenBulkImport: () -> Unit = {},
    onSyncNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onSelectDocument: (DocumentItem) -> Unit
) {
    val sidebarWidth by animateDpAsState(
        targetValue = if (isMinimized) SIDEBAR_MINIMIZED_WIDTH else SIDEBAR_EXPANDED_WIDTH,
        animationSpec = tween(durationMillis = 240, easing = EaseOutExpo),
        label = "FoldableSidebarWidth"
    )
    val expandAlpha by animateFloatAsState(
        targetValue = if (isMinimized) 0f else 1f,
        animationSpec = tween(durationMillis = 190, easing = EaseOutExpo),
        label = "FoldableSidebarLabelAlpha"
    )

    val siblingDocs = remember(documents, currentFolderId, selectedDocument?.parent) {
        val activeParent = selectedDocument?.parent ?: currentFolderId
        documents
            .filter { !it.isFolder && !it.deleted && it.parent != "trash" && it.parent == activeParent }
            .sortedByDescending { it.lastModified }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .width(sidebarWidth)
            .fillMaxHeight()
            .clipToBounds()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // 1. Brand Home Button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onGoHome),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier.size(width = 48.dp, height = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_ur_logo),
                        contentDescription = "Un-remarkable Home",
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                }
                Text(
                    text = "Un-remarkable",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 52.dp)
                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                        .width(168.dp)
                        .graphicsLayer { alpha = expandAlpha }
                )
            }

            // 2. Collapse / Expand Side Menu Toggle
            SideMenuItem(
                icon = if (isMinimized) Icons.AutoMirrored.Filled.ViewSidebar else Icons.AutoMirrored.Filled.MenuOpen,
                label = if (isMinimized) "Expand Menu" else "Minimize Menu",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onToggleMinimized
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                modifier = Modifier.padding(vertical = 4.dp)
            )

            // 3. Core Workspace Navigation
            val isLibraryActive = selectedDocument == null &&
                activePane == FoldablePane.LIBRARY &&
                selectedFilter != DocumentFilter.PINNED &&
                searchQuery.isBlank()

            SideMenuItem(
                icon = if (selectedDocument != null) Icons.Default.GridView else Icons.Default.Folder,
                label = if (selectedDocument != null) "Back to Grid" else "Library",
                selected = isLibraryActive,
                expandAlpha = expandAlpha,
                onClick = onBackToLibrary
            )

            SideMenuItem(
                icon = Icons.Default.TaskAlt,
                label = if (openTaskCount > 0) "Tasks ($openTaskCount)" else "Tasks",
                selected = selectedDocument == null && activePane == FoldablePane.TASKS,
                expandAlpha = expandAlpha,
                badgeCount = openTaskCount,
                onClick = onTasksClick
            )

            SideMenuItem(
                icon = Icons.Default.Search,
                label = "Search",
                selected = selectedDocument == null && activePane == FoldablePane.LIBRARY && searchQuery.isNotBlank(),
                expandAlpha = expandAlpha,
                onClick = onSearchClick
            )

            SideMenuItem(
                icon = Icons.Default.Star,
                label = "Pinned",
                selected = selectedDocument == null && activePane == FoldablePane.LIBRARY && selectedFilter == DocumentFilter.PINNED,
                expandAlpha = expandAlpha,
                onClick = onPinnedClick
            )

            if (showHighlights) {
                SideMenuItem(
                    icon = Icons.Default.FormatQuote,
                    label = "Highlights",
                    selected = selectedDocument == null && activePane == FoldablePane.HIGHLIGHTS,
                    expandAlpha = expandAlpha,
                    onClick = onHighlightsClick
                )
            }

            if (showAsk) {
                SideMenuItem(
                    icon = Icons.Default.AutoAwesome,
                    label = "Ask Library",
                    selected = selectedDocument == null && activePane == FoldablePane.ASK,
                    expandAlpha = expandAlpha,
                    onClick = onAskClick
                )
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                modifier = Modifier.padding(vertical = 4.dp)
            )

            // 4. Creation & Capture Actions
            SideMenuItem(
                icon = Icons.AutoMirrored.Filled.NoteAdd,
                label = "New Notebook",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onNewTypedNotebook
            )

            SideMenuItem(
                icon = Icons.Default.Mic,
                label = "Record Meeting",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onOpenMeetingRecorder
            )

            SideMenuItem(
                icon = Icons.Default.EditNote,
                label = "Quick Note",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onQuickCapture
            )

            SideMenuItem(
                icon = Icons.Default.Language,
                label = "Save Web Page",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onOpenWebClipper
            )

            SideMenuItem(
                icon = Icons.Default.FlashOn,
                label = "Optimize File",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onOpenConverter
            )

            SideMenuItem(
                icon = Icons.Default.LibraryAdd,
                label = "Bulk Import",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onOpenBulkImport
            )

            // 5. Contextual Sibling File Switcher when reading a document with expanded menu
            if (selectedDocument != null && !isMinimized && siblingDocs.size > 1) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                    modifier = Modifier.padding(vertical = 4.dp)
                )
                Text(
                    text = "IN THIS FOLDER",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.7.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                        .width(196.dp)
                        .graphicsLayer { alpha = expandAlpha }
                )
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(siblingDocs, key = { it.id }) { doc ->
                        val isCurrent = doc.id == selectedDocument.id
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isCurrent) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent
                                )
                                .clickable {
                                    if (!isCurrent) onSelectDocument(doc)
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = doc.visibleName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.graphicsLayer { alpha = expandAlpha }
                            )
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            // 6. Bottom Utility Controls
            if (selectedDocument != null) {
                SideMenuItem(
                    icon = Icons.Default.Fullscreen,
                    label = "Fullscreen Reader",
                    selected = false,
                    expandAlpha = expandAlpha,
                    onClick = onEnterFullscreen
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !isSyncing, onClick = onSyncNow),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier.size(width = 48.dp, height = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = "Sync Library",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = if (isSyncing) "Syncing..." else "Sync Cloud",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 52.dp)
                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                        .width(164.dp)
                        .graphicsLayer { alpha = expandAlpha }
                )
            }

            SideMenuItem(
                icon = Icons.Default.Settings,
                label = "Settings",
                selected = false,
                expandAlpha = expandAlpha,
                onClick = onOpenSettings
            )
        }
    }
}

@Composable
private fun SideMenuItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    expandAlpha: Float,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier.size(width = 48.dp, height = 48.dp),
            contentAlignment = Alignment.Center
        ) {
            if (badgeCount > 0) {
                BadgedBox(
                    badge = {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiary)
                        )
                    }
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = contentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) MaterialTheme.colorScheme.onSurface else contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = 52.dp)
                .wrapContentWidth(align = Alignment.Start, unbounded = true)
                .width(164.dp)
                .graphicsLayer { alpha = expandAlpha }
        )
    }
}
