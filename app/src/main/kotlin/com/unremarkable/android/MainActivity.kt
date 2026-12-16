package com.unremarkable.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.unremarkable.core.cloud.SubmitMeetingRequest
import com.unremarkable.core.cloud.CompanionMeetingTranscriptLine
import com.unremarkable.android.audio.PendingMeetingNotebook
import com.unremarkable.android.companion.CompanionCache
import com.unremarkable.android.companion.CompanionConnectionState
import com.unremarkable.android.companion.CompanionManager
import com.unremarkable.android.companion.TaskOpResult
import com.unremarkable.android.companion.TasksNotebookFallback
import com.unremarkable.android.epub.EpubBook
import com.unremarkable.android.render.AndroidDocumentOptimizer
import com.unremarkable.android.render.CoverThumbnailCache
import com.unremarkable.android.render.DocumentExporter
import com.unremarkable.android.render.DocumentImportRules
import com.unremarkable.android.render.ImportFileKind
import com.unremarkable.android.render.OfficeFormats
import com.unremarkable.android.render.PdfDocumentRenderer
import com.unremarkable.android.storage.AndroidTokenStorage
import com.unremarkable.android.storage.AnnotationStore
import com.unremarkable.android.storage.AppSettings
import com.unremarkable.android.storage.PersistentDocumentRepository
import com.unremarkable.android.storage.TaskExtractor
import com.unremarkable.android.storage.TaskItem
import com.unremarkable.android.storage.TaskRepository
import com.unremarkable.android.storage.TasksNotebookEditor
import com.unremarkable.android.storage.TestDataSeeder
import com.unremarkable.android.storage.ThemeMode
import com.unremarkable.android.sync.BackgroundSyncScheduler
import com.unremarkable.android.ui.components.AdaptiveScaffold
import com.unremarkable.android.ui.components.ConverterSheet
import com.unremarkable.android.ui.components.FOLDABLE_BREAKPOINT_DP
import com.unremarkable.android.ui.components.MeetingRecorderDialog
import com.unremarkable.android.ui.components.NewTypedNotebookDialog
import com.unremarkable.android.ui.components.QuickCaptureDialog
import com.unremarkable.android.ui.components.WebClipperSheet
import com.unremarkable.android.ui.screens.ColumnRulesWorkspace
import com.unremarkable.android.ui.screens.OnboardingScreen
import com.unremarkable.android.ui.screens.ReaderScreen
import com.unremarkable.android.ui.screens.SettingsScreen
import com.unremarkable.android.ui.theme.UnremarkableTheme
import com.unremarkable.android.update.AppUpdater
import com.unremarkable.android.update.InstallLaunchResult
import com.unremarkable.android.update.RemoteReleaseInfo
import com.unremarkable.android.update.UpdateCheckResult
import com.unremarkable.android.web.WebPageParser
import com.unremarkable.android.web.WebPagePdfConverter
import com.unremarkable.core.cloud.AuthManager
import com.unremarkable.core.cloud.CompanionException
import com.unremarkable.core.cloud.CompanionSearchResult
import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.cloud.RMCloudClient
import com.unremarkable.core.cloud.SyncEngine
import com.unremarkable.core.cloud.SyncResult
import com.unremarkable.core.converter.ConverterConfig
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile

class MainActivity : ComponentActivity() {

    private lateinit var tokenStorage: AndroidTokenStorage
    private lateinit var authManager: AuthManager
    private lateinit var appSettings: AppSettings
    private lateinit var repository: PersistentDocumentRepository
    private lateinit var taskRepository: TaskRepository
    private lateinit var blobStore: FileBlobStore
    private lateinit var annotationStore: AnnotationStore
    private lateinit var cloudClient: RMCloudClient
    private lateinit var syncEngine: SyncEngine
    lateinit var companionManager: CompanionManager
        private set
    private lateinit var tasksNotebookEditor: TasksNotebookEditor
    private var onImmediateSyncAction: (() -> Unit)? = null

    private var pendingShareIntent by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tokenStorage = AndroidTokenStorage(applicationContext)
        authManager = AuthManager(storage = tokenStorage)
        appSettings = AppSettings(applicationContext)
        repository = PersistentDocumentRepository(applicationContext)
        taskRepository = TaskRepository(applicationContext)
        blobStore = FileBlobStore(File(filesDir, "blobs"))
        annotationStore = AnnotationStore(File(filesDir, "annotations"))
        cloudClient = RMCloudClient(auth = authManager)
        syncEngine = SyncEngine(client = cloudClient, blobStore = blobStore, repository = repository)
        companionManager = CompanionManager.shared(
            context = applicationContext,
            tokenStorage = tokenStorage,
            taskRepository = taskRepository
        )
        BackgroundSyncScheduler.configure(applicationContext, appSettings.backgroundSyncEnabled)
        tasksNotebookEditor = TasksNotebookEditor(syncEngine = syncEngine, repository = repository, blobStore = blobStore)
        companionManager.notebookFallback = object : TasksNotebookFallback {
            // Unticking can't be expressed on paper (a stale [ ] never reopens a task), so only completions go through.
            override suspend fun setTaskCompleted(task: TaskItem, completed: Boolean) =
                completed && tasksNotebookEditor.tick(task.text)
            override suspend fun addTask(text: String) = tasksNotebookEditor.append(text)
        }

        if (savedInstanceState == null) {
            pendingShareIntent = intent
        }

        setContent {
            var themeModeState by remember { mutableStateOf(appSettings.themeMode) }
            var experimentalMacUiState by remember { mutableStateOf(appSettings.experimentalMacUi) }
            var accentPresetState by remember { mutableStateOf(appSettings.accentColorPreset) }
            var customAccentHexState by remember { mutableStateOf(appSettings.customAccentHex) }
            var defaultReadingModeState by remember { mutableStateOf(appSettings.defaultReadingMode) }
            var tasksNotebookSyncEnabledState by remember { mutableStateOf(appSettings.tasksNotebookSyncEnabled) }
            var backgroundSyncEnabledState by remember { mutableStateOf(appSettings.backgroundSyncEnabled) }
            val companionState by companionManager.state.collectAsState()
            val activeTaskBackend = remember(companionState.connectionState) {
                companionManager.currentTaskBackend()
            }
            val isDarkTheme = when (themeModeState) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }

            UnremarkableTheme(
                darkTheme = isDarkTheme,
                accentPreset = accentPresetState,
                customAccentHex = customAccentHexState
            ) {
                val installedVersionName = remember { AppUpdater.getInstalledVersion(this@MainActivity).second }
                var availableUpdate by remember { mutableStateOf<RemoteReleaseInfo?>(null) }
                var isCheckingUpdate by remember { mutableStateOf(false) }
                var isDownloadingUpdate by remember { mutableStateOf(false) }
                var updateDownloadProgress by remember { mutableFloatStateOf(0f) }
                var updateStatusMessage by remember { mutableStateOf<String?>(null) }
                var showUpdateDialog by remember { mutableStateOf(false) }

                fun checkForAppUpdate(silent: Boolean = false, openDialogIfAvailable: Boolean = false) {
                    if (isCheckingUpdate || isDownloadingUpdate) return
                    lifecycleScope.launch {
                        isCheckingUpdate = true
                        if (!silent) updateStatusMessage = "Checking for updates..."
                        val result = AppUpdater.checkForUpdate(this@MainActivity)
                        isCheckingUpdate = false
                        when (result) {
                            is UpdateCheckResult.UpdateAvailable -> {
                                availableUpdate = result.release
                                updateStatusMessage = if (result.isNewBuildOfSameVersion) {
                                    "Newer build available (v${result.release.versionName})."
                                } else {
                                    result.release.notes.ifBlank { "Version ${result.release.versionName} is ready to install." }
                                }
                                if (openDialogIfAvailable) {
                                    showUpdateDialog = true
                                }
                            }
                            is UpdateCheckResult.UpToDate -> {
                                availableUpdate = null
                                updateStatusMessage = "You're on the latest version (v${result.currentVersionName})."
                                if (!silent) {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Un-remarkable is up to date (v${result.currentVersionName})",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                            is UpdateCheckResult.Error -> {
                                if (!silent) {
                                    updateStatusMessage = result.message
                                    Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                }

                fun downloadAndInstallAppUpdate() {
                    val release = availableUpdate ?: return
                    if (isDownloadingUpdate) return
                    lifecycleScope.launch {
                        isDownloadingUpdate = true
                        updateDownloadProgress = 0f
                        updateStatusMessage = "Starting download..."
                        try {
                            val apkFile = AppUpdater.downloadUpdateApk(
                                context = this@MainActivity,
                                release = release,
                                onProgress = { progress, label ->
                                    lifecycleScope.launch(Dispatchers.Main) {
                                        if (isDownloadingUpdate) {
                                            updateDownloadProgress = progress
                                            updateStatusMessage = label
                                        }
                                    }
                                }
                            )
                            isDownloadingUpdate = false
                            updateStatusMessage = "Ready to install v${release.versionName}"
                            when (val launch = AppUpdater.launchInstaller(this@MainActivity, apkFile)) {
                                is InstallLaunchResult.LaunchedInstaller -> {
                                    showUpdateDialog = false
                                }
                                is InstallLaunchResult.NeedsUnknownSourcesPermission -> {
                                    updateStatusMessage = "Enable 'Allow from this source', then tap Install again."
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Allow Un-remarkable to install updates, then return and tap Install again",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                is InstallLaunchResult.Error -> {
                                    updateStatusMessage = launch.message
                                    Toast.makeText(this@MainActivity, launch.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        } catch (e: Exception) {
                            isDownloadingUpdate = false
                            val msg = e.message ?: "Update download failed"
                            updateStatusMessage = msg
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                var documents by remember { mutableStateOf(repository.getAllDocuments()) }
                var localTasks by remember { mutableStateOf(taskRepository.getAllTasks()) }
                val tasks = if (activeTaskBackend.isCompanionMode) companionState.tasks else localTasks
                var isScanningTasks by remember { mutableStateOf(false) }
                var activeSearchQuery by remember { mutableStateOf("") }
                var companionSearchResults by remember { mutableStateOf<List<CompanionSearchResult>>(emptyList()) }
                var isSearchingCompanion by remember { mutableStateOf(false) }
                var companionSearchError by remember { mutableStateOf<String?>(null) }
                var companionSearchJob by remember { mutableStateOf<Job?>(null) }

                val cachedOfflineSearch = remember(activeSearchQuery, companionState.connectionState) {
                    if (!companionState.isConnected && companionState.isConfigured && activeSearchQuery.isNotBlank()) {
                        companionManager.cachedSearch(activeSearchQuery)
                    } else {
                        null
                    }
                }
                val useCompanionSearch = companionState.canUseCompanionSearch || cachedOfflineSearch != null

                fun refreshCompanionAndTasks(showFeedback: Boolean = false) {
                    if (!companionManager.state.value.isConfigured) return
                    lifecycleScope.launch {
                        isScanningTasks = true
                        try {
                            val conn = companionManager.refresh()
                            if (showFeedback) {
                                val msg = when (conn) {
                                    is CompanionConnectionState.Connected -> "Companion synced"
                                    is CompanionConnectionState.Unreachable ->
                                        companionManager.state.value.unreachableBanner ?: conn.reason
                                    is CompanionConnectionState.NotConfigured -> ""
                                }
                                if (msg.isNotEmpty()) {
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        } finally {
                            isScanningTasks = false
                        }
                    }
                }

                fun triggerCompanionSearch(query: String) {
                    activeSearchQuery = query
                    companionSearchJob?.cancel()
                    val clean = query.trim()
                    if (clean.isEmpty()) {
                        companionSearchResults = emptyList()
                        companionSearchError = null
                        isSearchingCompanion = false
                        return
                    }
                    val current = companionManager.state.value
                    if (!current.canUseCompanionSearch) {
                        val cached = if (current.isConfigured) companionManager.cachedSearch(clean) else null
                        companionSearchResults = cached.orEmpty()
                        companionSearchError = null
                        isSearchingCompanion = false
                        return
                    }
                    companionSearchJob = lifecycleScope.launch {
                        isSearchingCompanion = true
                        companionSearchError = null
                        delay(250)
                        val result = companionManager.search(clean)
                        isSearchingCompanion = false
                        result.onSuccess { list ->
                            companionSearchResults = list
                            companionSearchError = null
                        }.onFailure { err ->
                            val cached = companionManager.cachedSearch(clean)
                            if (cached != null) {
                                companionSearchResults = cached
                                companionSearchError = null
                            } else {
                                companionSearchResults = emptyList()
                                companionSearchError = err.message ?: "Search failed"
                            }
                        }
                    }
                }

                // Retry companion every 5 minutes while the app is open
                LaunchedEffect(companionState.url) {
                    if (companionState.url.isNotBlank()) {
                        while (true) {
                            delay(5L * 60L * 1000L)
                            companionManager.refresh()
                        }
                    }
                }
                var isPopulatingTestData by remember { mutableStateOf(false) }
                var selectedDocument by remember { mutableStateOf<DocumentItem?>(null) }
                var selectedDocumentInitialPage by remember { mutableStateOf<Int?>(null) }
                var currentFolderId by remember { mutableStateOf("") }
                var isSyncing by remember { mutableStateOf(false) }
                var syncStatusMessage by remember { mutableStateOf("") }
                var syncGeneration by remember { mutableLongStateOf(repository.getLocalGeneration()) }
                var cachedBlobSizeBytes by remember { mutableLongStateOf(0L) }
                var cachedBlobCount by remember { mutableIntStateOf(0) }
                var cacheVersion by remember { mutableIntStateOf(0) }

                fun syncTasksFromTasksNotebook(
                    showFeedback: Boolean = false,
                    syncCloudFirst: Boolean = false
                ) {
                    if (isScanningTasks || isSyncing) return
                    lifecycleScope.launch {
                        isScanningTasks = true
                        var statusToast = ""
                        var downloadedAnyBlobs = false
                        try {
                            if (syncCloudFirst && authManager.isAuthenticated) {
                                isSyncing = true
                                val syncRes = try {
                                    syncEngine.sync()
                                } finally {
                                    isSyncing = false
                                }
                                if (syncRes is SyncResult.Success || syncRes is SyncResult.UpToDate) {
                                    documents = repository.getAllDocuments()
                                    syncGeneration = repository.getLocalGeneration()
                                    if (syncRes is SyncResult.Success) {
                                        downloadedAnyBlobs = true
                                    }
                                }
                            }

                            val preferTasksNotebook = tasksNotebookSyncEnabledState
                            var currentDocs = repository.getAllDocuments()
                            val tasksDoc = if (preferTasksNotebook) {
                                TaskExtractor.findMainPageTasksNotebook(currentDocs)
                            } else {
                                null
                            }

                            if (tasksDoc != null) {
                                // Clean up any stale local-only PDF shadow named "Tasks" once the cloud notebook exists
                                if (!tasksDoc.localOnly) {
                                    val staleLocalShadows = currentDocs.filter {
                                        it.id != tasksDoc.id &&
                                            it.localOnly &&
                                            !it.isFolder &&
                                            it.parent.isBlank() &&
                                            it.visibleName.trim().equals("Tasks", ignoreCase = true)
                                    }
                                    if (staleLocalShadows.isNotEmpty()) {
                                        staleLocalShadows.forEach { repository.removeDocument(it.id) }
                                        currentDocs = repository.getAllDocuments()
                                        documents = currentDocs
                                    }
                                }

                                // Ensure all .rm page blobs of the "Tasks" notebook are downloaded before parsing
                                statusToast = withContext(Dispatchers.IO) {
                                    if (authManager.isAuthenticated) {
                                        for ((subKey, rmHash) in tasksDoc.subfiles) {
                                            if (subKey.endsWith(".rm", ignoreCase = true) && !blobStore.hasBlob(rmHash)) {
                                                runCatching {
                                                    val fetched = cloudClient.getBlob(rmHash, subKey)
                                                    blobStore.putBlob(rmHash, fetched)
                                                    downloadedAnyBlobs = true
                                                }
                                            }
                                        }
                                    }
                                    val extracted = TaskExtractor.extractFromDocuments(
                                        documents = currentDocs,
                                        blobStore = blobStore,
                                        now = System.currentTimeMillis(),
                                        preferTasksNotebook = true
                                    )
                                    val (addedCount, completedCount) = taskRepository.reconcileTasksFromNotebook(extracted)
                                    when {
                                        addedCount > 0 && completedCount > 0 ->
                                            "Synced 'Tasks': +$addedCount new, $completedCount completed"
                                        addedCount > 0 ->
                                            "Synced $addedCount new ${if (addedCount == 1) "task" else "tasks"} from 'Tasks' notebook"
                                        completedCount > 0 ->
                                            "Marked $completedCount ${if (completedCount == 1) "task" else "tasks"} complete from 'Tasks' notebook"
                                        extracted.isNotEmpty() ->
                                            "Tasks up to date (${extracted.size} in 'Tasks' notebook)"
                                        else ->
                                            "'Tasks' notebook has no open tasks"
                                    }
                                }
                            } else {
                                // Fall back cleanly to scanning individual synced notebooks
                                statusToast = withContext(Dispatchers.IO) {
                                    val extracted = TaskExtractor.extractFromDocuments(
                                        documents = currentDocs,
                                        blobStore = blobStore,
                                        now = System.currentTimeMillis(),
                                        preferTasksNotebook = preferTasksNotebook
                                    )
                                    val addedCount = taskRepository.upsertExtractedTasks(extracted)
                                    when {
                                        addedCount > 0 ->
                                            "Found $addedCount new ${if (addedCount == 1) "task" else "tasks"} in notebooks"
                                        extracted.isNotEmpty() ->
                                            "Tasks up to date (${extracted.size} found in notebooks)"
                                        else ->
                                            "No tasks found in synced notebooks yet"
                                    }
                                }
                            }
                            if (downloadedAnyBlobs) {
                                cacheVersion++
                            }
                            localTasks = taskRepository.getAllTasks()
                        } finally {
                            isScanningTasks = false
                        }
                        if (showFeedback && statusToast.isNotEmpty()) {
                            Toast.makeText(this@MainActivity, statusToast, Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                fun scanNotebooksForTasks(showFeedback: Boolean = false) {
                    if (companionManager.currentTaskBackend().isCompanionMode) {
                        refreshCompanionAndTasks(showFeedback = showFeedback)
                    } else {
                        syncTasksFromTasksNotebook(showFeedback = showFeedback, syncCloudFirst = showFeedback)
                    }
                }

                fun syncConsolidatedTasksNotebook() {
                    if (companionManager.currentTaskBackend().isCompanionMode) {
                        refreshCompanionAndTasks(showFeedback = true)
                    } else {
                        syncTasksFromTasksNotebook(showFeedback = true, syncCloudFirst = true)
                    }
                }

                var showSettings by remember { mutableStateOf(false) }
                LaunchedEffect(showSettings, cacheVersion) {
                    if (showSettings) {
                        val (sizeBytes, count) = withContext(Dispatchers.IO) {
                            blobStore.totalSizeBytes() to blobStore.blobCount()
                        }
                        cachedBlobSizeBytes = sizeBytes
                        cachedBlobCount = count
                    }
                }
                var showOnboarding by remember {
                    mutableStateOf(!authManager.isAuthenticated && repository.getAllDocuments().isEmpty())
                }
                var isPairing by remember { mutableStateOf(false) }
                var pairingError by remember { mutableStateOf<String?>(null) }

                var showQuickCapture by remember { mutableStateOf(false) }
                var quickCaptureInitialText by remember { mutableStateOf("") }
                var quickCaptureInitialIsTask by remember { mutableStateOf(true) }
                var showNewTypedNotebook by remember { mutableStateOf(false) }
                var newNotebookInitialTitle by remember { mutableStateOf("") }
                var newNotebookInitialMarkdown by remember { mutableStateOf("") }
                var isCreatingTypedNotebook by remember { mutableStateOf(false) }
                var showWebClipper by remember { mutableStateOf(false) }
                var webClipUrl by remember { mutableStateOf("") }
                var webClipTitle by remember { mutableStateOf("") }
                var isWebClipping by remember { mutableStateOf(false) }
                var webClipProgress by remember { mutableStateOf("") }
                var webClipError by remember { mutableStateOf<String?>(null) }
                var showMeetingRecorder by remember { mutableStateOf(false) }
                var showConverterSheet by remember { mutableStateOf(false) }
                var converterFileName by remember { mutableStateOf("") }
                var converterUri by remember { mutableStateOf<Uri?>(null) }
                var converterSourceFile by remember { mutableStateOf<File?>(null) }
                var pendingShareUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
                var converterBatchMode by remember { mutableStateOf(false) }
                var isReflowableEpub by remember { mutableStateOf(false) }
                var isConverting by remember { mutableStateOf(false) }
                var conversionProgress by remember { mutableStateOf("") }

                LaunchedEffect(showConverterSheet, converterUri, converterSourceFile, converterFileName, converterBatchMode, pendingShareUris) {
                    isReflowableEpub = false
                    if (!showConverterSheet) return@LaunchedEffect
                    val isSingleFile = !converterBatchMode || pendingShareUris.isEmpty()
                    if (isSingleFile && converterFileName.endsWith(".epub", ignoreCase = true)) {
                        isReflowableEpub = withContext(Dispatchers.IO) {
                            isReflowableEpubSource(converterSourceFile, converterUri)
                        }
                    }
                }

                fun advancePendingShareQueue() {
                    val remaining = pendingShareUris
                    if (!converterBatchMode && remaining.isNotEmpty()) {
                        val nextUri = remaining.first()
                        pendingShareUris = remaining.drop(1)
                        converterSourceFile = null
                        converterUri = nextUri
                        converterFileName = resolveUriDisplayName(nextUri, "Shared Document")
                        showConverterSheet = true
                    } else {
                        pendingShareUris = emptyList()
                        converterBatchMode = false
                        converterUri = null
                        converterSourceFile = null
                        showConverterSheet = false
                    }
                }

                val documentPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        pendingShareUris = emptyList()
                        converterBatchMode = false
                        converterSourceFile = null
                        converterUri = uri
                        converterFileName = resolveUriDisplayName(uri, "Selected Document")
                        showConverterSheet = true
                    }
                }

                val bulkDocumentPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenMultipleDocuments()
                ) { uris ->
                    if (uris.isNotEmpty()) {
                        converterSourceFile = null
                        converterUri = uris.first()
                        pendingShareUris = uris.drop(1)
                        converterBatchMode = true
                        converterFileName = resolveUriDisplayName(uris.first(), "Selected Document")
                        showConverterSheet = true
                    }
                }

                fun runSync(
                    silentIfUnauthenticated: Boolean = false,
                    refreshCompanion: Boolean = true
                ) {
                    if (refreshCompanion && companionManager.state.value.isConfigured) {
                        refreshCompanionAndTasks(showFeedback = false)
                    }
                    if (isSyncing) return
                    if (!authManager.isAuthenticated) {
                        if (!silentIfUnauthenticated && !companionManager.state.value.isConfigured) {
                            Toast.makeText(
                                this@MainActivity,
                                "Connect your reMarkable account in Settings to sync",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        return
                    }
                    lifecycleScope.launch {
                        isSyncing = true
                        syncStatusMessage = "Connecting to reMarkable Cloud..."
                        val lastProgressEmitMs = AtomicLong(0L)
                        val result = syncEngine.sync { progress ->
                            val nowMs = System.currentTimeMillis()
                            val isTerminal = progress.stage == "Complete" || (progress.total > 0 && progress.current >= progress.total)
                            val prevMs = lastProgressEmitMs.get()
                            if (isTerminal || (nowMs - prevMs >= 100L && lastProgressEmitMs.compareAndSet(prevMs, nowMs))) {
                                if (isTerminal) lastProgressEmitMs.set(nowMs)
                                val msg = progress.message
                                lifecycleScope.launch(Dispatchers.Main) {
                                    if (isSyncing) {
                                        syncStatusMessage = msg
                                    }
                                }
                            }
                        }
                        isSyncing = false
                        syncStatusMessage = ""
                        when (result) {
                            is SyncResult.Success -> {
                                val updated = repository.getAllDocuments()
                                documents = updated
                                syncGeneration = repository.getLocalGeneration()
                                cacheVersion++
                                selectedDocument?.let { openDoc ->
                                    selectedDocument = updated.find { it.id == openDoc.id }
                                        ?: updated.find { !it.isFolder && it.visibleName == openDoc.visibleName }
                                }
                                Toast.makeText(
                                    this@MainActivity,
                                    "Synced ${result.syncedDocs} documents",
                                    Toast.LENGTH_SHORT
                                ).show()
                                scanNotebooksForTasks(showFeedback = false)
                            }
                            is SyncResult.UpToDate -> {
                                documents = repository.getAllDocuments()
                                syncGeneration = repository.getLocalGeneration()
                                if (!silentIfUnauthenticated) {
                                    Toast.makeText(this@MainActivity, "Library is up to date", Toast.LENGTH_SHORT).show()
                                }
                                scanNotebooksForTasks(showFeedback = false)
                            }
                            is SyncResult.Error -> {
                                documents = repository.getAllDocuments()
                                Toast.makeText(this@MainActivity, "Sync: ${result.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    val backfilled = withContext(Dispatchers.IO) {
                        val existingDocs = repository.getAllDocuments()
                        if (existingDocs.any { !it.isFolder && !it.localOnly && it.subfiles.isEmpty() }) {
                            repository.saveRoot("", 0L)
                        }
                        var updatedAny = false
                        for (doc in existingDocs) {
                            if (!doc.isFolder && doc.lastOpenedPage == 0) {
                                val metaHash = doc.subfiles.entries.firstOrNull { it.key.endsWith(".metadata") }?.value
                                val cachedMeta = metaHash?.let { blobStore.getBlob(it) }
                                if (cachedMeta != null) {
                                    val contentHash = doc.subfiles.entries.firstOrNull { it.key.endsWith(".content") }?.value
                                    val cachedContent = contentHash?.let { blobStore.getBlob(it) }
                                    val meta = com.unremarkable.core.model.DocumentMetadata.parseFromRaw(
                                        String(cachedMeta, java.nio.charset.StandardCharsets.UTF_8),
                                        cachedContent?.let { String(it, java.nio.charset.StandardCharsets.UTF_8) }
                                    )
                                    if (meta.lastOpenedPage > 0) {
                                        repository.upsertDocument(doc.copy(lastOpenedPage = meta.lastOpenedPage))
                                        updatedAny = true
                                    }
                                }
                            }
                        }
                        updatedAny
                    }
                    if (backfilled) {
                        documents = repository.getAllDocuments()
                    }
                    if (companionManager.state.value.isConfigured) {
                        companionManager.refresh()
                    } else {
                        scanNotebooksForTasks(showFeedback = false)
                    }
                    checkForAppUpdate(silent = true, openDialogIfAvailable = false)
                    if (authManager.isAuthenticated && appSettings.autoSyncOnStart) {
                        runSync(silentIfUnauthenticated = true, refreshCompanion = false)
                    }
                }

                LaunchedEffect(pendingShareIntent) {
                    val incoming = pendingShareIntent ?: return@LaunchedEffect
                    pendingShareIntent = null
                    handleIncomingShareIntent(
                        intent = incoming,
                        onFilesReceived = { uris ->
                            showOnboarding = false
                            val firstUri = uris.first()
                            val firstName = queryFileName(firstUri).orEmpty()
                            val isMarkdown = uris.size == 1 && (
                                firstName.endsWith(".md", ignoreCase = true) ||
                                    firstName.endsWith(".markdown", ignoreCase = true) ||
                                    incoming.type.equals("text/markdown", ignoreCase = true) ||
                                    incoming.type.equals("text/x-markdown", ignoreCase = true)
                                )
                            if (isMarkdown) {
                                lifecycleScope.launch {
                                    val mdText = withContext(Dispatchers.IO) {
                                        runCatching {
                                            contentResolver.openInputStream(firstUri)?.use { it.readBytes().decodeToString() }
                                        }.getOrNull().orEmpty()
                                    }
                                    newNotebookInitialTitle = firstName
                                        .removeSuffix(".markdown")
                                        .removeSuffix(".md")
                                        .ifBlank { "Imported Markdown" }
                                    newNotebookInitialMarkdown = mdText
                                    showNewTypedNotebook = true
                                }
                            } else {
                                converterSourceFile = null
                                converterBatchMode = false
                                converterUri = firstUri
                                converterFileName = resolveUriDisplayName(firstUri, "Shared Document")
                                pendingShareUris = uris.drop(1)
                                showConverterSheet = true
                                if (uris.size > 1) {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Queued ${uris.size} shared files for optimization",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        onWebUrlReceived = { url, title ->
                            showOnboarding = false
                            webClipUrl = url
                            webClipTitle = title
                            webClipError = null
                            webClipProgress = ""
                            showWebClipper = true
                        },
                        onPlainTextReceived = { sharedText ->
                            showOnboarding = false
                            quickCaptureInitialText = sharedText
                            quickCaptureInitialIsTask = false
                            showQuickCapture = true
                        }
                    )
                }

                var pageSyncJob by remember { mutableStateOf<Job?>(null) }

                fun handlePageChanged(docId: String, pageIndex: Int, immediate: Boolean = false) {
                    val prevDoc = repository.getDocument(docId)
                    val pageActuallyChanged = prevDoc == null || prevDoc.lastOpenedPage != pageIndex
                    val isPending = repository.getPendingPageSyncDocIds().contains(docId)

                    if (pageActuallyChanged) {
                        repository.updateLastOpenedPage(docId, pageIndex)
                        documents = repository.getAllDocuments()
                        if (selectedDocument?.id == docId && selectedDocument?.lastOpenedPage != pageIndex) {
                            selectedDocument = selectedDocument?.copy(lastOpenedPage = pageIndex)
                        }
                    }

                    val doc = repository.getDocument(docId) ?: return
                    if (!authManager.isAuthenticated || doc.localOnly) return

                    // Skip network call if page hasn't changed and no sync is pending
                    if (!pageActuallyChanged && !isPending) {
                        return
                    }

                    pageSyncJob?.cancel()
                    pageSyncJob = lifecycleScope.launch {
                        if (!immediate) {
                            delay(2000)
                        }
                        try {
                            val success = syncEngine.updateRemotePosition(docId, pageIndex)
                            if (success) {
                                syncGeneration = repository.getLocalGeneration()
                                documents = repository.getAllDocuments()
                            } else {
                                // Stays queued in pending_page_syncs; retried on the next library sync
                                repository.markPageSyncPending(docId)
                                val reason = syncEngine.lastPositionSyncError ?: "unknown error"
                                android.util.Log.w("UnremarkableSync", "Position push failed for $docId p$pageIndex: $reason")
                                if (immediate) {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Couldn't sync reading position: $reason",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("UnremarkableSync", "Position push crashed for $docId", e)
                        }
                    }
                }

                DisposableEffect(selectedDocument) {
                    onImmediateSyncAction = {
                        selectedDocument?.let { doc ->
                            handlePageChanged(doc.id, doc.lastOpenedPage, immediate = true)
                        }
                    }
                    onDispose {
                        onImmediateSyncAction = null
                    }
                }

                val easeOutExpo = remember { CubicBezierEasing(0.16f, 1f, 0.3f, 1f) }

                BackHandler(enabled = selectedDocument != null && !showSettings) {
                    selectedDocument?.let { doc ->
                        handlePageChanged(doc.id, doc.lastOpenedPage, immediate = true)
                    }
                    selectedDocument = null
                }

                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (showOnboarding) {
                            OnboardingScreen(
                                isPairing = isPairing,
                                errorMessage = pairingError,
                                onPairCode = { code ->
                                    lifecycleScope.launch {
                                        isPairing = true
                                        pairingError = null
                                        val res = authManager.registerDevice(code)
                                        isPairing = false
                                        if (res.isSuccess) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                "reMarkable Connected Successfully!",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            showOnboarding = false
                                            runSync()
                                        } else {
                                            val error = res.exceptionOrNull()
                                            pairingError = when {
                                                error is java.net.SocketTimeoutException ||
                                                    error?.message?.contains("timeout", ignoreCase = true) == true ->
                                                    "Connection timed out. Please check your network and try again."
                                                error is java.net.UnknownHostException ->
                                                    "Cannot reach reMarkable cloud. Verify your internet connection."
                                                error?.message?.contains("Invalid", ignoreCase = true) == true ||
                                                    error?.message?.contains("400") == true ->
                                                    "Invalid or expired one-time code. Generate a fresh code at my.remarkable.com."
                                                else ->
                                                    error?.message ?: "Pairing failed. Please check the code and try again."
                                            }
                                        }
                                    }
                                },
                                onSkip = { showOnboarding = false }
                            )
                        } else {
                            val optimizeDocAction: (DocumentItem) -> Unit = { doc ->
                                val payloadEntry = doc.subfiles.entries.firstOrNull {
                                    it.key.endsWith(".pdf", ignoreCase = true) ||
                                        it.key.endsWith(".epub", ignoreCase = true)
                                }
                                val cachedPayload = payloadEntry?.value
                                    ?.takeIf { blobStore.hasBlob(it) }
                                    ?.let { blobStore.getBlobFile(it) }
                                val ext = payloadEntry?.key?.substringAfterLast('.', "pdf")?.lowercase() ?: "pdf"
                                pendingShareUris = emptyList()
                                converterBatchMode = false
                                converterUri = null
                                converterSourceFile = cachedPayload
                                converterFileName = if (cachedPayload != null) "${doc.visibleName}.$ext" else ""
                                showConverterSheet = true
                            }
                            val exportFolderAction: (DocumentItem) -> Unit = { folder ->
                                lifecycleScope.launch {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Exporting \"${folder.visibleName}\" as ZIP...",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    try {
                                        val zipFile = DocumentExporter.exportFolderAsZip(
                                            context = this@MainActivity,
                                            folder = folder,
                                            allDocuments = documents,
                                            blobStore = blobStore,
                                            annotationStore = annotationStore
                                        )
                                        DocumentExporter.shareExportedFile(
                                            context = this@MainActivity,
                                            file = zipFile,
                                            mimeType = "application/zip",
                                            title = "${folder.visibleName} (Export)"
                                        )
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Folder export failed: ${e.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                            val openQuickCaptureAction: () -> Unit = {
                                quickCaptureInitialText = ""
                                quickCaptureInitialIsTask = true
                                showQuickCapture = true
                            }
                            val openNewTypedNotebookAction: () -> Unit = {
                                newNotebookInitialTitle = ""
                                newNotebookInitialMarkdown = ""
                                showNewTypedNotebook = true
                            }
                            val editPageTextAction: suspend (String, Int, String) -> DocumentItem? = { docId, pageIdx, md ->
                                val updated = syncEngine.replacePageText(docId, pageIdx, md)
                                if (updated != null) {
                                    documents = repository.getAllDocuments()
                                    syncGeneration = repository.getLocalGeneration()
                                    cacheVersion++
                                    if (selectedDocument?.id == updated.id) {
                                        selectedDocument = updated
                                    }
                                }
                                updated
                            }
                            val openWebClipperAction: () -> Unit = {
                                webClipUrl = ""
                                webClipTitle = ""
                                webClipError = null
                                webClipProgress = ""
                                showWebClipper = true
                            }
                            val openConverterAction: () -> Unit = {
                                pendingShareUris = emptyList()
                                converterBatchMode = false
                                converterUri = null
                                converterSourceFile = null
                                converterFileName = ""
                                showConverterSheet = true
                            }
                            val openBulkImportAction: () -> Unit = {
                                bulkDocumentPickerLauncher.launch(DocumentImportRules.supportedMimeTypes)
                            }
                            val checkUpdateAction: () -> Unit = {
                                if (availableUpdate != null) {
                                    showUpdateDialog = true
                                } else {
                                    checkForAppUpdate(silent = false, openDialogIfAvailable = true)
                                }
                            }
                            // Local mode only: keep the generated Tasks notebook in step (companion engines own it otherwise).
                            suspend fun mirrorToTasksNotebook(edit: suspend TasksNotebookEditor.() -> Boolean) {
                                if (tasksNotebookEditor.edit()) {
                                    documents = repository.getAllDocuments()
                                    syncGeneration = repository.getLocalGeneration()
                                }
                            }
                            fun runTaskMutation(
                                afterLocal: (suspend () -> Unit)? = null,
                                action: suspend com.unremarkable.android.companion.TaskBackend.() -> TaskOpResult<*>
                            ) {
                                lifecycleScope.launch {
                                    when (val res = companionManager.taskAction(action)) {
                                        is TaskOpResult.Success -> {
                                            if (!companionManager.currentTaskBackend().isCompanionMode) {
                                                localTasks = taskRepository.getAllTasks()
                                                afterLocal?.invoke()
                                            }
                                        }
                                        is TaskOpResult.ReadOnly ->
                                            Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_SHORT).show()
                                        is TaskOpResult.Error ->
                                            Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            val addTaskAction: (String) -> Unit = { text ->
                                runTaskMutation(afterLocal = { mirrorToTasksNotebook { append(text) } }) { addTask(text) }
                            }
                            val toggleTaskAction: (TaskItem, Boolean) -> Unit = { item, completed ->
                                runTaskMutation(
                                    afterLocal = if (completed) ({ mirrorToTasksNotebook { tick(item.text) } }) else null
                                ) { setTaskCompleted(item, completed) }
                            }
                            val deleteTaskAction: (TaskItem) -> Unit = { item ->
                                runTaskMutation { deleteTask(item) }
                            }
                            val restoreTaskAction: (TaskItem) -> Unit = { item ->
                                runTaskMutation { restoreTask(item) }
                            }
                            val markAllTasksCompleteAction: () -> List<TaskItem> = {
                                val backend = companionManager.currentTaskBackend()
                                if (backend.isReadOnly) {
                                    backend.unreachableBanner?.let {
                                        Toast.makeText(this@MainActivity, it, Toast.LENGTH_SHORT).show()
                                    }
                                    emptyList()
                                } else {
                                    val openSnapshot = tasks.filter { !it.completed }
                                    runTaskMutation(afterLocal = {
                                        mirrorToTasksNotebook { openSnapshot.map { tick(it.text) }.any { it } }
                                    }) { markAllOpenCompleted() }
                                    openSnapshot
                                }
                            }
                            val restoreTasksAction: (List<TaskItem>) -> Unit = { restored ->
                                runTaskMutation { restoreTasks(restored) }
                            }
                            val editTaskAction: (String, String) -> Unit = { id, text ->
                                runTaskMutation { editTask(id, text) }
                            }
                            val toggleTasksNotebookSyncAction: (Boolean) -> Unit = { enabled ->
                                appSettings.tasksNotebookSyncEnabled = enabled
                                tasksNotebookSyncEnabledState = enabled
                            }
                            val togglePinAction: (DocumentItem) -> Unit = { doc ->
                                val newPinned = !doc.pinned
                                repository.setDocumentPinned(doc.id, newPinned)
                                documents = repository.getAllDocuments()
                                if (selectedDocument?.id == doc.id) {
                                    selectedDocument = selectedDocument?.copy(pinned = newPinned)
                                }
                                if (authManager.isAuthenticated && !doc.isDemoSeed) {
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        val ok = syncEngine.pinRemoteDocument(doc.id, newPinned)
                                        if (ok) {
                                            withContext(Dispatchers.Main) {
                                                documents = repository.getAllDocuments()
                                                syncGeneration = repository.getLocalGeneration()
                                            }
                                        }
                                    }
                                }
                            }
                            val renameDocAction: (DocumentItem, String) -> Unit = { doc, newName ->
                                val clean = newName.trim()
                                if (clean.isNotEmpty()) {
                                    repository.renameDocument(doc.id, clean)
                                    documents = repository.getAllDocuments()
                                    if (selectedDocument?.id == doc.id) {
                                        selectedDocument = selectedDocument?.copy(visibleName = clean)
                                    }
                                    if (authManager.isAuthenticated && !doc.isDemoSeed) {
                                        lifecycleScope.launch(Dispatchers.IO) {
                                            val ok = syncEngine.renameRemoteDocument(doc.id, clean)
                                            if (ok) {
                                                withContext(Dispatchers.Main) {
                                                    documents = repository.getAllDocuments()
                                                    syncGeneration = repository.getLocalGeneration()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            val moveDocsAction: (List<String>, String) -> Unit = { docIds, destParentId ->
                                if (docIds.isNotEmpty()) {
                                    repository.moveDocuments(docIds, destParentId)
                                    documents = repository.getAllDocuments()
                                    if (authManager.isAuthenticated) {
                                        val remoteMoves = docIds
                                            .filterNot { it.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX) }
                                            .map { it to destParentId }
                                        if (remoteMoves.isNotEmpty()) {
                                            lifecycleScope.launch(Dispatchers.IO) {
                                                val ok = syncEngine.moveRemoteDocuments(remoteMoves)
                                                if (ok) {
                                                    withContext(Dispatchers.Main) {
                                                        documents = repository.getAllDocuments()
                                                        syncGeneration = repository.getLocalGeneration()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            val createFolderAction: (String, String) -> Unit = { name, parentId ->
                                val folder = repository.createLocalFolder(name, parentId)
                                documents = repository.getAllDocuments()
                                if (authManager.isAuthenticated) {
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        val ok = syncEngine.pushFolderCreation(folder)
                                        if (ok) {
                                            withContext(Dispatchers.Main) {
                                                documents = repository.getAllDocuments()
                                                syncGeneration = repository.getLocalGeneration()
                                            }
                                        }
                                    }
                                }
                            }
                            val deleteDocAction: (DocumentItem) -> Unit = { doc ->
                                repository.markDocumentDeleted(doc.id)
                                documents = repository.getAllDocuments()
                                if (selectedDocument?.id == doc.id) {
                                    selectedDocument = null
                                }
                                if (authManager.isAuthenticated && !doc.isDemoSeed) {
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        val ok = syncEngine.moveRemoteDocuments(listOf(doc.id to "trash"))
                                        if (ok) {
                                            withContext(Dispatchers.Main) {
                                                documents = repository.getAllDocuments()
                                                syncGeneration = repository.getLocalGeneration()
                                            }
                                        }
                                    }
                                }
                            }
                            val deleteDocsAction: (List<DocumentItem>) -> Unit = { docsToDelete ->
                                val ids = docsToDelete.map { it.id }
                                if (ids.isNotEmpty()) {
                                    repository.markDocumentsDeleted(ids)
                                    documents = repository.getAllDocuments()
                                    if (selectedDocument?.id in ids) {
                                        selectedDocument = null
                                    }
                                    if (authManager.isAuthenticated) {
                                        val remoteMoves = docsToDelete
                                            .filterNot { it.isDemoSeed }
                                            .map { it.id to "trash" }
                                        if (remoteMoves.isNotEmpty()) {
                                            lifecycleScope.launch(Dispatchers.IO) {
                                                val ok = syncEngine.moveRemoteDocuments(remoteMoves)
                                                if (ok) {
                                                    withContext(Dispatchers.Main) {
                                                        documents = repository.getAllDocuments()
                                                        syncGeneration = repository.getLocalGeneration()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            val restoreDocAction: (DocumentItem) -> Unit = { doc ->
                                repository.restoreDocument(doc.id)
                                documents = repository.getAllDocuments()
                                if (authManager.isAuthenticated && !doc.isDemoSeed) {
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        val ok = syncEngine.moveRemoteDocuments(listOf(doc.id to doc.parent))
                                        if (ok) {
                                            withContext(Dispatchers.Main) {
                                                documents = repository.getAllDocuments()
                                                syncGeneration = repository.getLocalGeneration()
                                            }
                                        }
                                    }
                                }
                            }

                            if (experimentalMacUiState) {
                                val openDoc = selectedDocument
                                if (openDoc != null) {
                                    val isFoldableWidth = LocalConfiguration.current.screenWidthDp >= FOLDABLE_BREAKPOINT_DP
                                    ReaderScreen(
                                        document = openDoc,
                                        allDocuments = documents,
                                        blobStore = blobStore,
                                        annotationStore = annotationStore,
                                        appSettings = appSettings,
                                        cloudClient = cloudClient,
                                        isFoldable = isFoldableWidth,
                                        isFullscreen = false,
                                        isBackEnabled = true,
                                        initialPageOverride = selectedDocumentInitialPage,
                                        onSelectDocument = { nextDoc ->
                                            selectedDocumentInitialPage = null
                                            selectedDocument = nextDoc
                                        },
                                        onOpenMeetingRecorder = { showMeetingRecorder = true },
                                        onOptimizeCurrentPdf = { file, name ->
                                            pendingShareUris = emptyList()
                                            converterBatchMode = false
                                            converterUri = null
                                            converterSourceFile = file
                                            converterFileName = name
                                            showConverterSheet = true
                                        },
                                        onPageChanged = { docId, pageIndex ->
                                            handlePageChanged(docId, pageIndex, immediate = false)
                                        },
                                        onEditPageText = editPageTextAction,
                                        onBack = {
                                            handlePageChanged(openDoc.id, openDoc.lastOpenedPage, immediate = true)
                                            selectedDocumentInitialPage = null
                                            selectedDocument = null
                                        }
                                    )
                                } else {
                                    ColumnRulesWorkspace(
                                        darkTheme = isDarkTheme,
                                        accentPreset = accentPresetState,
                                        customAccentHex = customAccentHexState,
                                        documents = documents,
                                        tasks = tasks,
                                        isAuthenticated = authManager.isAuthenticated,
                                        isSyncing = isSyncing,
                                        isScanningTasks = isScanningTasks,
                                        syncStatusMessage = syncStatusMessage,
                                        syncGeneration = syncGeneration,
                                        currentFolderId = currentFolderId,
                                        availableUpdate = availableUpdate,
                                        blobStore = blobStore,
                                        onOpenFolder = { currentFolderId = it },
                                        onOpenDocument = { doc ->
                                            selectedDocumentInitialPage = null
                                            selectedDocument = doc
                                        },
                                        onOpenDocumentAtPage = { doc, pageIdx ->
                                            selectedDocumentInitialPage = pageIdx
                                            selectedDocument = doc
                                        },
                                        onSyncNow = { runSync() },
                                        onPairAccount = { showOnboarding = true },
                                        onQuickCapture = openQuickCaptureAction,
                                        onOpenWebClipper = openWebClipperAction,
                                        onOpenMeetingRecorder = { showMeetingRecorder = true },
                                        onOpenConverter = openConverterAction,
                                        onOpenBulkImport = openBulkImportAction,
                                        onOptimizeDocument = optimizeDocAction,
                                        onOpenSettings = { showSettings = true },
                                        onCheckForUpdate = checkUpdateAction,
                                        onAddTask = addTaskAction,
                                        onToggleTask = toggleTaskAction,
                                        onDeleteTask = deleteTaskAction,
                                        onRestoreTask = restoreTaskAction,
                                        onMarkAllTasksComplete = markAllTasksCompleteAction,
                                        onRestoreTasks = restoreTasksAction,
                                        onScanNotebooksForTasks = {
                                            scanNotebooksForTasks(showFeedback = true)
                                        },
                                        onSyncTasksNotebook = {
                                            syncConsolidatedTasksNotebook()
                                        },
                                        onEditTask = editTaskAction,
                                        tasksNotebookSyncEnabled = tasksNotebookSyncEnabledState,
                                        onToggleTasksNotebookSync = toggleTasksNotebookSyncAction,
                                        onTogglePin = togglePinAction,
                                        onRenameDocument = renameDocAction,
                                        onDeleteDocument = deleteDocAction,
                                        onRestoreDocument = restoreDocAction,
                                        onCreateFolder = createFolderAction,
                                        onMoveDocuments = moveDocsAction
                                    )
                                }
                            } else {
                            AdaptiveScaffold(
                                documents = documents,
                                tasks = tasks,
                                isAuthenticated = authManager.isAuthenticated,
                                isSyncing = isSyncing,
                                isScanningTasks = isScanningTasks,
                                syncStatusMessage = syncStatusMessage,
                                syncGeneration = syncGeneration,
                                currentFolderId = currentFolderId,
                                onOpenFolder = { currentFolderId = it },
                                onSyncNow = { runSync() },
                                onPairAccount = { showOnboarding = true },
                                onQuickCapture = openQuickCaptureAction,
                                onNewTypedNotebook = openNewTypedNotebookAction,
                                onOpenWebClipper = openWebClipperAction,
                                onOpenConverter = openConverterAction,
                                onOpenBulkImport = openBulkImportAction,
                                onOptimizeDocument = optimizeDocAction,
                                onExportFolder = exportFolderAction,
                                availableUpdateVersion = availableUpdate?.versionName,
                                onCheckForUpdate = checkUpdateAction,
                                onOpenSettings = { showSettings = true },
                                onOpenMeetingRecorder = { showMeetingRecorder = true },
                                onOptimizeCurrentPdf = { file, name ->
                                    pendingShareUris = emptyList()
                                    converterBatchMode = false
                                    converterUri = null
                                    converterSourceFile = file
                                    converterFileName = name
                                    showConverterSheet = true
                                },
                                selectedDocument = selectedDocument,
                                selectedDocumentInitialPage = selectedDocumentInitialPage,
                                onSelectDocument = { nextDoc ->
                                    if (nextDoc == null && selectedDocument != null) {
                                        val curr = selectedDocument!!
                                        handlePageChanged(curr.id, curr.lastOpenedPage, immediate = true)
                                    }
                                    selectedDocumentInitialPage = null
                                    selectedDocument = nextDoc
                                },
                                onOpenDocumentAtPage = { doc, pageIdx ->
                                    selectedDocumentInitialPage = pageIdx
                                    selectedDocument = doc
                                },
                                onAddTask = addTaskAction,
                                onToggleTask = toggleTaskAction,
                                onDeleteTask = deleteTaskAction,
                                onRestoreTask = restoreTaskAction,
                                onMarkAllTasksComplete = markAllTasksCompleteAction,
                                onRestoreTasks = restoreTasksAction,
                                onScanNotebooksForTasks = {
                                    scanNotebooksForTasks(showFeedback = true)
                                },
                                onSyncTasksNotebook = {
                                    syncConsolidatedTasksNotebook()
                                },
                                onPageChanged = { docId, pageIndex ->
                                    handlePageChanged(docId, pageIndex, immediate = false)
                                },
                                onEditPageText = editPageTextAction,
                                blobStore = blobStore,
                                annotationStore = annotationStore,
                                appSettings = appSettings,
                                cloudClient = cloudClient,
                                initialIsSidebarMinimized = appSettings.isSidebarMinimized,
                                onSidebarMinimizedChanged = { isMin -> appSettings.isSidebarMinimized = isMin },
                                onTogglePin = togglePinAction,
                                onRenameDocument = renameDocAction,
                                onDeleteDocument = deleteDocAction,
                                onDeleteDocuments = deleteDocsAction,
                                onRestoreDocument = restoreDocAction,
                                onCreateFolder = createFolderAction,
                                onMoveDocuments = moveDocsAction,
                                onEditTask = editTaskAction,
                                tasksNotebookSyncEnabled = tasksNotebookSyncEnabledState,
                                onToggleTasksNotebookSync = toggleTasksNotebookSyncAction,
                                isTasksCompanionMode = activeTaskBackend.isCompanionMode,
                                isTasksReadOnly = activeTaskBackend.isReadOnly,
                                tasksCompanionBanner = activeTaskBackend.unreachableBanner,
                                companionSearchEnabled = useCompanionSearch,
                                companionSearchResults = cachedOfflineSearch ?: companionSearchResults,
                                isSearchingCompanion = isSearchingCompanion,
                                companionSearchError = companionSearchError,
                                companionUnreachableBanner = companionState.unreachableBanner,
                                onCompanionSearchQueryChanged = ::triggerCompanionSearch,
                                companionShowHighlights = companionState.canShowHighlights,
                                companionHighlights = companionState.highlights,
                                isRefreshingHighlights = companionState.isRefreshing,
                                onRefreshHighlights = {
                                    lifecycleScope.launch {
                                        companionManager.refresh()
                                    }
                                },
                                companionShowAsk = companionState.canUseAsk,
                                onAskCompanion = { q -> companionManager.ask(q) },
                                companionStatusSummary = when (val cs = companionState.connectionState) {
                                    is CompanionConnectionState.Connected ->
                                        "Companion (${cs.status.app})"
                                    is CompanionConnectionState.Unreachable ->
                                        companionState.unreachableBanner ?: "Companion (offline)"
                                    is CompanionConnectionState.NotConfigured -> null
                                }
                            )
                            }

                            AnimatedVisibility(
                                visible = showSettings,
                                enter = slideInHorizontally(tween(240, easing = easeOutExpo)) { it / 8 } + fadeIn(tween(180)),
                                exit = slideOutHorizontally(tween(200, easing = easeOutExpo)) { it / 8 } + fadeOut(tween(140)),
                                label = "SettingsOverlayTransition"
                            ) {
                                BackHandler(enabled = showSettings) {
                                    themeModeState = appSettings.themeMode
                                    experimentalMacUiState = appSettings.experimentalMacUi
                                    accentPresetState = appSettings.accentColorPreset
                                    customAccentHexState = appSettings.customAccentHex
                                    defaultReadingModeState = appSettings.defaultReadingMode
                                    tasksNotebookSyncEnabledState = appSettings.tasksNotebookSyncEnabled
                                    showSettings = false
                                }
                                val (demoDocCount, demoTaskCount) = remember(documents, tasks) {
                                    TestDataSeeder.countTestData(documents, tasks)
                                }
                                SettingsScreen(
                                    isAuthenticated = authManager.isAuthenticated,
                                    deviceId = authManager.currentTokens.deviceId,
                                    totalCacheSizeMb = cachedBlobSizeBytes / (1024f * 1024f),
                                    cachedBlobCount = cachedBlobCount,
                                    appSettings = appSettings,
                                    onThemeChanged = { themeModeState = it },
                                    onExperimentalMacUiChanged = { experimentalMacUiState = it },
                                    onAccentColorChanged = { preset, hex ->
                                        accentPresetState = preset
                                        customAccentHexState = hex
                                    },
                                    defaultReadingMode = defaultReadingModeState,
                                    onDefaultReadingModeChange = { mode ->
                                        appSettings.defaultReadingMode = mode
                                        defaultReadingModeState = mode
                                    },
                                    tasksNotebookSyncEnabled = tasksNotebookSyncEnabledState,
                                    onTasksNotebookSyncChange = toggleTasksNotebookSyncAction,
                                    backgroundSyncEnabled = backgroundSyncEnabledState,
                                    onBackgroundSyncChange = { enabled ->
                                        backgroundSyncEnabledState = enabled
                                        appSettings.backgroundSyncEnabled = enabled
                                        BackgroundSyncScheduler.configure(applicationContext, enabled)
                                    },
                                    companionState = companionState,
                                    initialCompanionToken = companionManager.currentToken(),
                                    onSaveCompanionConfig = { url, token ->
                                        lifecycleScope.launch {
                                            try {
                                                companionManager.saveConfig(url, token)
                                                companionSearchResults = emptyList()
                                                companionSearchError = null
                                                if (url.trim().isNotEmpty()) {
                                                    refreshCompanionAndTasks(showFeedback = true)
                                                } else {
                                                    localTasks = taskRepository.getAllTasks()
                                                    Toast.makeText(this@MainActivity, "Companion disconnected", Toast.LENGTH_SHORT).show()
                                                }
                                            } catch (e: CompanionException) {
                                                Toast.makeText(this@MainActivity, e.userMessage, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    },
                                    onClearCompanionConfig = {
                                        lifecycleScope.launch {
                                            try {
                                                companionManager.saveConfig("", "")
                                                companionSearchResults = emptyList()
                                                companionSearchError = null
                                                localTasks = taskRepository.getAllTasks()
                                                Toast.makeText(this@MainActivity, "Companion disconnected", Toast.LENGTH_SHORT).show()
                                            } catch (e: CompanionException) {
                                                Toast.makeText(this@MainActivity, e.userMessage, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    },
                                    onTestCompanionConnection = { url, token ->
                                        companionManager.testConnection(url, token)
                                    },
                                    installedVersionName = installedVersionName,
                                    availableUpdate = availableUpdate,
                                    isCheckingUpdate = isCheckingUpdate,
                                    isDownloadingUpdate = isDownloadingUpdate,
                                    updateProgress = updateDownloadProgress,
                                    updateStatusMessage = updateStatusMessage,
                                    onCheckForUpdate = { checkForAppUpdate(silent = false, openDialogIfAvailable = false) },
                                    onDownloadAndInstallUpdate = { downloadAndInstallAppUpdate() },
                                    hasTestData = demoDocCount > 0 || demoTaskCount > 0,
                                    testDataDocCount = demoDocCount,
                                    testDataTaskCount = demoTaskCount,
                                    isPopulatingTestData = isPopulatingTestData,
                                    onPopulateTestData = {
                                        if (!isPopulatingTestData) {
                                            lifecycleScope.launch {
                                                isPopulatingTestData = true
                                                val summary = withContext(Dispatchers.IO) {
                                                    TestDataSeeder.populate(
                                                        context = this@MainActivity,
                                                        repository = repository,
                                                        blobStore = blobStore,
                                                        taskRepository = taskRepository,
                                                        annotationStore = annotationStore
                                                    )
                                                }
                                                documents = repository.getAllDocuments()
                                                localTasks = taskRepository.getAllTasks()
                                                cacheVersion++
                                                currentFolderId = ""
                                                showOnboarding = false
                                                isPopulatingTestData = false
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Loaded ${summary.folderCount} folders, ${summary.documentCount} files & ${summary.taskCount} tasks",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    },
                                    onClearTestData = {
                                        if (!isPopulatingTestData) {
                                            lifecycleScope.launch {
                                                isPopulatingTestData = true
                                                val (removedDocs, removedTasks) = withContext(Dispatchers.IO) {
                                                    TestDataSeeder.clear(
                                                        repository = repository,
                                                        taskRepository = taskRepository,
                                                        annotationStore = annotationStore
                                                    )
                                                }
                                                documents = repository.getAllDocuments()
                                                localTasks = taskRepository.getAllTasks()
                                                cacheVersion++
                                                if (selectedDocument?.isDemoSeed == true) {
                                                    selectedDocument = null
                                                    selectedDocumentInitialPage = null
                                                }
                                                if (currentFolderId.startsWith(TestDataSeeder.PREFIX)) {
                                                    currentFolderId = ""
                                                }
                                                isPopulatingTestData = false
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Cleared $removedDocs test items & $removedTasks test tasks",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    },
                                    onBack = {
                                        themeModeState = appSettings.themeMode
                                        experimentalMacUiState = appSettings.experimentalMacUi
                                        accentPresetState = appSettings.accentColorPreset
                                        customAccentHexState = appSettings.customAccentHex
                                        defaultReadingModeState = appSettings.defaultReadingMode
                                        tasksNotebookSyncEnabledState = appSettings.tasksNotebookSyncEnabled
                                        showSettings = false
                                    },
                                    onPairAccount = {
                                        showSettings = false
                                        showOnboarding = true
                                    },
                                    onUnpairAccount = {
                                        authManager.clearTokens()
                                        repository.clearAll()
                                        taskRepository.clearAll()
                                        CoverThumbnailCache.evictAll()
                                        lifecycleScope.launch {
                                            withContext(Dispatchers.IO) {
                                                blobStore.clear()
                                                annotationStore.clearAll()
                                            }
                                            cacheVersion++
                                        }
                                        documents = emptyList()
                                        localTasks = emptyList()
                                        selectedDocument = null
                                        selectedDocumentInitialPage = null
                                        syncGeneration = 0L
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Device unpaired and cache cleared",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    onForceResync = {
                                        repository.saveRoot("", 0L)
                                        showSettings = false
                                        runSync()
                                    },
                                    onClearCache = {
                                        CoverThumbnailCache.evictAll()
                                        lifecycleScope.launch {
                                            withContext(Dispatchers.IO) {
                                                blobStore.clear()
                                            }
                                            cacheVersion++
                                            Toast.makeText(this@MainActivity, "Local cache cleared", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    if (showUpdateDialog && availableUpdate != null) {
                        val rel = availableUpdate!!
                        AlertDialog(
                            onDismissRequest = { if (!isDownloadingUpdate) showUpdateDialog = false },
                            title = { Text("Update Available — v${rel.versionName}") },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = rel.notes.ifBlank { "A newer build of Un-remarkable is ready to install." },
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (rel.size > 0L) {
                                        Text(
                                            text = String.format(
                                                java.util.Locale.US,
                                                "Size: %.1f MB  •  Commit: %s",
                                                rel.size / (1024f * 1024f),
                                                rel.commit.ifBlank { "latest" }
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isDownloadingUpdate) {
                                        LinearProgressIndicator(
                                            progress = { updateDownloadProgress.coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth(),
                                            gapSize = 0.dp,
                                            drawStopIndicator = {}
                                        )
                                        Text(
                                            text = updateStatusMessage ?: "Downloading...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else if (!updateStatusMessage.isNullOrBlank()) {
                                        Text(
                                            text = updateStatusMessage!!,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = { downloadAndInstallAppUpdate() },
                                    enabled = !isDownloadingUpdate
                                ) {
                                    Text(if (isDownloadingUpdate) "Downloading..." else "Download & Install")
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showUpdateDialog = false },
                                    enabled = !isDownloadingUpdate
                                ) {
                                    Text("Later")
                                }
                            }
                        )
                    }

                    if (showQuickCapture) {
                        QuickCaptureDialog(
                            initialText = quickCaptureInitialText,
                            initialIsTask = quickCaptureInitialIsTask,
                            onDismiss = {
                                showQuickCapture = false
                                quickCaptureInitialText = ""
                                quickCaptureInitialIsTask = true
                            },
                            onCapture = { text, isTask ->
                                if (isTask) {
                                    // Route through TaskBackend (companion when connected & engine on, local otherwise)
                                    val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                                    lifecycleScope.launch {
                                        val backend = companionManager.currentTaskBackend()
                                        if (backend.isReadOnly) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                backend.unreachableBanner ?: "Companion unreachable (read-only)",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            return@launch
                                        }
                                        var added = 0
                                        var lastError: String? = null
                                        for (line in lines) {
                                            when (val res = companionManager.taskAction { addTask(line) }) {
                                                is TaskOpResult.Success -> added++
                                                is TaskOpResult.ReadOnly -> lastError = res.message
                                                is TaskOpResult.Error -> lastError = res.message
                                            }
                                        }
                                        if (!companionManager.currentTaskBackend().isCompanionMode) {
                                            localTasks = taskRepository.getAllTasks()
                                            if (added > 0) {
                                                var synced = false
                                                for (line in lines) if (tasksNotebookEditor.append(line)) synced = true
                                                if (synced) {
                                                    documents = repository.getAllDocuments()
                                                    syncGeneration = repository.getLocalGeneration()
                                                }
                                            }
                                        }
                                        val toastText = when {
                                            added > 1 -> "Added $added tasks to Tasks"
                                            added == 1 -> "Added to Tasks"
                                            lastError != null -> lastError!!
                                            else -> ""
                                        }
                                        if (toastText.isNotEmpty()) {
                                            Toast.makeText(this@MainActivity, toastText, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } else {
                                    lifecycleScope.launch {
                                        val updatedDoc = syncEngine.appendQuickNote(text = text)
                                        documents = repository.getAllDocuments()
                                        syncGeneration = repository.getLocalGeneration()
                                        cacheVersion++
                                        selectedDocumentInitialPage = 0
                                        selectedDocument = updatedDoc
                                        Toast.makeText(
                                            this@MainActivity,
                                            if (!updatedDoc.localOnly) {
                                                "Appended to Quick Notes & synced"
                                            } else {
                                                "Saved to Quick Notes (will sync when online)"
                                            },
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        )
                    }

                    if (showWebClipper) {
                        val folders = remember(documents) {
                            documents
                                .filter { it.isFolder && !it.deleted && it.parent != "trash" }
                                .sortedBy { it.visibleName.lowercase(java.util.Locale.US) }
                        }
                        val defaultFolderId = remember(folders, currentFolderId) {
                            val saved = appSettings.lastWebClipFolderId
                            when {
                                saved.isNotEmpty() && folders.any { it.id == saved } -> saved
                                currentFolderId.isNotEmpty() && folders.any { it.id == currentFolderId } -> currentFolderId
                                else -> ""
                            }
                        }
                        WebClipperSheet(
                            initialUrl = webClipUrl,
                            initialTitle = webClipTitle,
                            folders = folders,
                            initialFolderId = defaultFolderId,
                            isSaving = isWebClipping,
                            progressMessage = webClipProgress,
                            errorMessage = webClipError,
                            onDismiss = {
                                if (!isWebClipping) {
                                    showWebClipper = false
                                    webClipError = null
                                }
                            },
                            onSave = { url, customTitle, folderId, mode ->
                                lifecycleScope.launch {
                                    isWebClipping = true
                                    webClipError = null
                                    webClipProgress = "Fetching web page..."
                                    try {
                                        val result = WebPagePdfConverter.convertUrlToPdf(
                                            context = this@MainActivity,
                                            url = url,
                                            preferredTitle = customTitle.takeIf { it.isNotBlank() },
                                            mode = mode,
                                            onProgress = { msg ->
                                                lifecycleScope.launch(Dispatchers.Main) {
                                                    if (isWebClipping) webClipProgress = msg
                                                }
                                            }
                                        )
                                        webClipProgress = "Saving to library..."
                                        val pdfHash = FileBlobStore.sha256(result.pdfBytes)
                                        withContext(Dispatchers.IO) {
                                            blobStore.putBlob(pdfHash, result.pdfBytes)
                                        }
                                        val docId = UUID.randomUUID().toString()
                                        val now = System.currentTimeMillis()
                                        val safeTitle = result.resolvedTitle
                                            .replace(Regex("""[\\/:*?"<>|]"""), " ")
                                            .replace(Regex("""\s+"""), " ")
                                            .trim()
                                            .take(80)
                                            .ifBlank { "Saved Web Page" }

                                        val clippedDoc = DocumentItem(
                                            id = docId,
                                            visibleName = safeTitle,
                                            parent = folderId,
                                            isFolder = false,
                                            fileType = "pdf",
                                            pageCount = result.pageCount,
                                            pages = (0 until result.pageCount).map { PageRef("page-$it", it) },
                                            pinned = false,
                                            lastModified = now,
                                            hash = pdfHash,
                                            subfiles = mapOf("$docId.pdf" to pdfHash),
                                            tags = listOf("Web"),
                                            localOnly = true
                                        )
                                        appSettings.lastWebClipFolderId = folderId
                                        repository.upsertDocument(clippedDoc)
                                        documents = repository.getAllDocuments()
                                        currentFolderId = folderId
                                        selectedDocumentInitialPage = null
                                        selectedDocument = clippedDoc
                                        isWebClipping = false
                                        showWebClipper = false
                                        Toast.makeText(
                                            this@MainActivity,
                                            if (authManager.isAuthenticated) {
                                                "Saved \"${safeTitle}\" (${result.pageCount}p) & syncing to reMarkable..."
                                            } else {
                                                "Saved \"${safeTitle}\" (${result.pageCount}p) to library"
                                            },
                                            Toast.LENGTH_LONG
                                        ).show()
                                        runSync(silentIfUnauthenticated = true)
                                    } catch (e: Exception) {
                                        isWebClipping = false
                                        webClipError = e.message ?: "Could not convert this web page to PDF."
                                    }
                                }
                            }
                        )
                    }

                    if (showNewTypedNotebook) {
                        val folders = remember(documents) {
                            documents
                                .filter { it.isFolder && !it.deleted && it.parent != "trash" }
                                .sortedBy { it.visibleName.lowercase(java.util.Locale.US) }
                        }
                        NewTypedNotebookDialog(
                            folders = folders,
                            initialFolderId = currentFolderId,
                            initialTitle = newNotebookInitialTitle,
                            initialMarkdown = newNotebookInitialMarkdown,
                            isSaving = isCreatingTypedNotebook,
                            onDismiss = {
                                if (!isCreatingTypedNotebook) {
                                    showNewTypedNotebook = false
                                    newNotebookInitialTitle = ""
                                    newNotebookInitialMarkdown = ""
                                }
                            },
                            onCreate = { title, folderId, markdown ->
                                lifecycleScope.launch {
                                    isCreatingTypedNotebook = true
                                    try {
                                        val created = syncEngine.createTypedNotebook(
                                            title = title,
                                            markdown = markdown,
                                            parentId = folderId
                                        )
                                        documents = repository.getAllDocuments()
                                        syncGeneration = repository.getLocalGeneration()
                                        cacheVersion++
                                        currentFolderId = folderId
                                        selectedDocumentInitialPage = 0
                                        selectedDocument = created
                                        showNewTypedNotebook = false
                                        newNotebookInitialTitle = ""
                                        newNotebookInitialMarkdown = ""
                                        Toast.makeText(
                                            this@MainActivity,
                                            if (!created.localOnly) {
                                                "Created \"${created.visibleName}\" & synced"
                                            } else {
                                                "Created \"${created.visibleName}\" (will sync when online)"
                                            },
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Could not create notebook: ${e.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } finally {
                                        isCreatingTypedNotebook = false
                                    }
                                }
                            }
                        )
                    }

                    if (showMeetingRecorder) {
                        MeetingRecorderDialog(
                            repository = repository,
                            blobStore = blobStore,
                            syncEngine = syncEngine,
                            // Direct HTTP when a companion serves meetings; otherwise PendingMeetingNotebook falls back to the cloud bus.
                            directCompanionSubmit = if (companionState.canSubmitMeetings) { p ->
                                companionManager.submitMeeting(
                                    SubmitMeetingRequest(
                                        id = p.id,
                                        title = p.title,
                                        startedAt = PendingMeetingNotebook.formatIso8601(p.startedAtMs),
                                        endedAt = PendingMeetingNotebook.formatIso8601(p.endedAtMs),
                                        attendees = p.attendees,
                                        notes = p.notes,
                                        transcript = p.transcript.map {
                                            CompanionMeetingTranscriptLine(it.speaker, it.startSeconds.toDouble(), it.text)
                                        },
                                        linkedDocId = p.linkedDocId
                                    )
                                ).isSuccess
                            } else null,
                            onNotebookCreated = { notebook ->
                                documents = repository.getAllDocuments()
                                syncGeneration = repository.getLocalGeneration()
                                cacheVersion++
                                currentFolderId = notebook.parent
                                selectedDocument = notebook
                                if (notebook.localOnly) {
                                    runSync(silentIfUnauthenticated = true)
                                }
                            },
                            onDismiss = { showMeetingRecorder = false }
                        )
                    }

                    if (showConverterSheet) {
                        val hasSource = converterUri != null || converterSourceFile != null
                        val batchUris = if (converterBatchMode) listOfNotNull(converterUri) + pendingShareUris else emptyList()
                        val batchNames = remember(converterBatchMode, converterUri, pendingShareUris, converterFileName) {
                            if (converterBatchMode) {
                                batchUris.map { resolveUriDisplayName(it) }
                            } else {
                                listOfNotNull(converterFileName.takeIf { it.isNotBlank() })
                            }
                        }
                        val batchMimes = remember(converterBatchMode, converterUri, pendingShareUris) {
                            if (converterBatchMode) {
                                batchUris.map { contentResolver.getType(it) }
                            } else {
                                listOf(converterUri?.let { contentResolver.getType(it) })
                            }
                        }
                        val noConversionDisabledReason = DocumentImportRules.noConversionDisabledReason(batchNames, batchMimes)
                        val canUseNoConversion = noConversionDisabledReason == null
                        val displayConverterFileName = when {
                            converterBatchMode -> batchNames.take(2).joinToString(", ") +
                                if (batchNames.size > 2) " +${batchNames.size - 2} more" else ""
                            pendingShareUris.isNotEmpty() && converterFileName.isNotBlank() ->
                                "$converterFileName (+${pendingShareUris.size} queued)"
                            else -> converterFileName
                        }
                        ConverterSheet(
                            fileName = displayConverterFileName,
                            hasInputSource = hasSource,
                            isBulkImport = converterBatchMode,
                            bulkFileCount = batchNames.size,
                            canUseNoConversion = canUseNoConversion,
                            noConversionDisabledReason = noConversionDisabledReason,
                            defaultNoConversion = isReflowableEpub,
                            defaultProfile = appSettings.defaultDeviceProfile,
                            isConverting = isConverting,
                            progressMessage = conversionProgress,
                            onPickFile = {
                                if (converterBatchMode) {
                                    bulkDocumentPickerLauncher.launch(DocumentImportRules.supportedMimeTypes)
                                } else {
                                    documentPickerLauncher.launch(DocumentImportRules.supportedMimeTypes)
                                }
                            },
                            onDismiss = {
                                if (!isConverting) {
                                    advancePendingShareQueue()
                                }
                            },
                            onStartConversion = { config ->
                                val srcFile = converterSourceFile
                                val srcUri = converterUri
                                if (converterBatchMode) {
                                    val urisToImport = listOfNotNull(srcUri) + pendingShareUris
                                    if (urisToImport.isEmpty()) return@ConverterSheet
                                    lifecycleScope.launch {
                                        isConverting = true
                                        var importedCount = 0
                                        val failures = mutableListOf<Pair<String, String>>()
                                        val total = urisToImport.size
                                        try {
                                            for ((index, uri) in urisToImport.withIndex()) {
                                                val itemName = resolveUriDisplayName(uri, "Document ${index + 1}")
                                                val prefix = "File ${index + 1} of $total"
                                                conversionProgress = "$prefix: $itemName..."
                                                try {
                                                    importDocumentSource(
                                                        srcFile = null,
                                                        srcUri = uri,
                                                        fileName = itemName,
                                                        config = config,
                                                        parentFolderId = currentFolderId,
                                                        onProgress = { msg ->
                                                            lifecycleScope.launch(Dispatchers.Main) {
                                                                if (isConverting) conversionProgress = "$prefix: $msg"
                                                            }
                                                        }
                                                    )
                                                    importedCount++
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (e: Exception) {
                                                    failures += itemName to (e.message?.takeIf { it.isNotBlank() } ?: "Import failed")
                                                }
                                            }
                                            if (importedCount > 0) {
                                                cacheVersion++
                                                documents = repository.getAllDocuments()
                                            }
                                            Toast.makeText(
                                                this@MainActivity,
                                                DocumentImportRules.formatBulkSummary(importedCount, failures),
                                                Toast.LENGTH_LONG
                                            ).show()
                                            pendingShareUris = emptyList()
                                            converterBatchMode = false
                                            converterUri = null
                                            converterSourceFile = null
                                            showConverterSheet = false
                                            if (importedCount > 0) {
                                                runSync(silentIfUnauthenticated = true)
                                            }
                                        } finally {
                                            isConverting = false
                                        }
                                    }
                                } else {
                                    if (srcFile == null && srcUri == null) return@ConverterSheet
                                    lifecycleScope.launch {
                                        isConverting = true
                                        conversionProgress = "Preparing document..."
                                        val isOffice = OfficeFormats.isOffice(converterFileName)
                                        try {
                                            val (convertedDoc, wasConverted) = importDocumentSource(
                                                srcFile = srcFile,
                                                srcUri = srcUri,
                                                fileName = converterFileName,
                                                config = config,
                                                parentFolderId = currentFolderId,
                                                onProgress = { msg ->
                                                    lifecycleScope.launch(Dispatchers.Main) {
                                                        if (isConverting) conversionProgress = msg
                                                    }
                                                }
                                            )
                                            cacheVersion++
                                            documents = repository.getAllDocuments()
                                            if (pendingShareUris.isEmpty()) {
                                                selectedDocument = convertedDoc
                                            }
                                            isConverting = false
                                            val toastMsg = when {
                                                !wasConverted -> "Imported ${convertedDoc.visibleName} (${convertedDoc.fileType.uppercase(java.util.Locale.US)})"
                                                isOffice -> "Converted ${convertedDoc.visibleName} (${convertedDoc.pageCount} pages)"
                                                else -> "Optimized ${convertedDoc.pageCount} pages for ${config.targetProfile.displayName}"
                                            }
                                            Toast.makeText(
                                                this@MainActivity,
                                                toastMsg,
                                                Toast.LENGTH_LONG
                                            ).show()
                                            advancePendingShareQueue()
                                            if (pendingShareUris.isEmpty() && !showConverterSheet) {
                                                runSync(silentIfUnauthenticated = true)
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            isConverting = false
                                            val errMsg = if (e is AndroidDocumentOptimizer.ReflowableEpubException) {
                                                e.message ?: AndroidDocumentOptimizer.REFLOWABLE_EPUB_MESSAGE
                                            } else {
                                                "${if (isOffice) "Conversion" else "Optimization"} failed: ${e.message}"
                                            }
                                            Toast.makeText(
                                                this@MainActivity,
                                                errMsg,
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingShareIntent = intent
    }

    @Suppress("DEPRECATION")
    private fun handleIncomingShareIntent(
        intent: Intent?,
        onFilesReceived: (List<Uri>) -> Unit,
        onWebUrlReceived: (url: String, title: String) -> Unit,
        onPlainTextReceived: (text: String) -> Unit
    ) {
        if (intent == null) return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.data
            )
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            onFilesReceived(uris)
            return
        }

        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()
            if (sharedText.isEmpty()) return

            val extractedUrl = WebPageParser.extractSharedUrl(sharedText)
            if (extractedUrl != null) {
                val initialTitle = WebPageParser.extractSharedTitle(subject, sharedText, extractedUrl)
                onWebUrlReceived(extractedUrl, initialTitle)
            } else {
                onPlainTextReceived(sharedText)
            }
        }
    }

    private suspend fun importDocumentSource(
        srcFile: File?,
        srcUri: Uri?,
        fileName: String,
        config: ConverterConfig,
        parentFolderId: String,
        onProgress: (String) -> Unit
    ): Pair<DocumentItem, Boolean> {
        val mimeType = srcUri?.let { contentResolver.getType(it) }
        val kind = DocumentImportRules.classify(fileName, mimeType)
        val effectiveFileName = when {
            kind == ImportFileKind.EPUB && !fileName.endsWith(".epub", ignoreCase = true) -> "$fileName.epub"
            kind == ImportFileKind.PDF && !fileName.endsWith(".pdf", ignoreCase = true) -> "$fileName.pdf"
            else -> fileName
        }

        suspend fun readSourceBytes(): ByteArray = withContext(Dispatchers.IO) {
            srcFile?.readBytes()
                ?: contentResolver.openInputStream(srcUri!!)?.use { it.readBytes() }
                ?: throw IllegalStateException("Couldn't read $fileName")
        }

        if (config.noConversion && (kind == ImportFileKind.PDF || kind == ImportFileKind.EPUB)) {
            onProgress("Importing $fileName...")
            val bytes = readSourceBytes()
            if (bytes.isEmpty()) throw IllegalArgumentException("File is empty")
            val hash = FileBlobStore.sha256(bytes)
            withContext(Dispatchers.IO) {
                blobStore.putBlob(hash, bytes)
            }
            val docId = UUID.randomUUID().toString()
            val pageCount = if (kind == ImportFileKind.PDF) {
                PdfDocumentRenderer.countPages(cacheDir, bytes)
            } else {
                withContext(Dispatchers.IO) {
                    runCatching { EpubBook.open(blobStore.getBlobFile(hash)).chapters.size }.getOrDefault(0)
                }
            }
            val doc = DocumentImportRules.buildImportedDocument(
                docId = docId,
                rawFileName = effectiveFileName,
                parentId = parentFolderId,
                fileType = if (kind == ImportFileKind.EPUB) "epub" else "pdf",
                hash = hash,
                sizeBytes = bytes.size.toLong(),
                pageCount = pageCount,
                config = config,
                isOffice = false,
                wasConverted = false
            )
            repository.upsertDocument(doc)
            return doc to false
        }

        val isOffice = kind == ImportFileKind.OFFICE
        val effectiveConfig = if (config.noConversion) config.copy(noConversion = false) else config
        val result = if (isOffice) {
            if (!companionManager.state.value.canConvertOffice) {
                throw IllegalStateException(
                    "Word, PowerPoint and Excel files are converted by your container or Mac. " +
                        "Connect to one in Settings, then try again."
                )
            }
            onProgress("Converting on your companion...")
            val input = readSourceBytes()
            val pdf = companionManager.convertOnCompanion(
                fileName = effectiveFileName,
                bytes = input,
                device = effectiveConfig.targetProfile,
                qualityStop = effectiveConfig.qualityStop,
                splitSpreads = effectiveConfig.splitSpreads,
                mangaMode = effectiveConfig.mangaOrder
            ).getOrThrow()
            AndroidDocumentOptimizer.OptimizedResult(pdf, PdfDocumentRenderer.countPages(cacheDir, pdf))
        } else {
            try {
                if (srcFile != null) {
                    AndroidDocumentOptimizer.optimizeFile(
                        inputFile = srcFile,
                        fileName = effectiveFileName,
                        config = effectiveConfig,
                        onProgress = { p -> onProgress(p.message) }
                    )
                } else {
                    AndroidDocumentOptimizer.optimizeUri(
                        context = this@MainActivity,
                        uri = srcUri!!,
                        fileName = effectiveFileName,
                        config = effectiveConfig,
                        onProgress = { p -> onProgress(p.message) }
                    )
                }
            } catch (e: AndroidDocumentOptimizer.ReflowableEpubException) {
                if (!companionManager.state.value.canConvertDocuments) {
                    throw e
                }
                onProgress("Converting EPUB on your companion...")
                val input = readSourceBytes()
                val pdf = companionManager.convertOnCompanion(
                    fileName = effectiveFileName,
                    bytes = input,
                    device = effectiveConfig.targetProfile,
                    qualityStop = effectiveConfig.qualityStop,
                    splitSpreads = effectiveConfig.splitSpreads,
                    mangaMode = effectiveConfig.mangaOrder
                ).getOrThrow()
                AndroidDocumentOptimizer.OptimizedResult(pdf, PdfDocumentRenderer.countPages(cacheDir, pdf))
            }
        }

        val pdfHash = FileBlobStore.sha256(result.pdfBytes)
        withContext(Dispatchers.IO) {
            blobStore.putBlob(pdfHash, result.pdfBytes)
        }
        val docId = UUID.randomUUID().toString()
        val doc = DocumentImportRules.buildImportedDocument(
            docId = docId,
            rawFileName = effectiveFileName,
            parentId = parentFolderId,
            fileType = "pdf",
            hash = pdfHash,
            sizeBytes = result.pdfBytes.size.toLong(),
            pageCount = result.pageCount,
            config = effectiveConfig,
            isOffice = isOffice,
            wasConverted = true
        )
        repository.upsertDocument(doc)
        return doc to true
    }

    private fun isReflowableEpubSource(srcFile: File?, srcUri: Uri?): Boolean {
        if (srcFile != null) {
            return runCatching {
                ZipFile(srcFile).use { !EpubBook.isImageBased(it) }
            }.getOrDefault(false)
        }
        if (srcUri != null) {
            val tmp = File.createTempFile("epub_probe_", ".epub", cacheDir)
            return try {
                contentResolver.openInputStream(srcUri)?.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                } ?: return false
                ZipFile(tmp).use { !EpubBook.isImageBased(it) }
            } catch (_: Exception) {
                false
            } finally {
                tmp.delete()
            }
        }
        return false
    }

    private fun resolveUriDisplayName(uri: Uri, fallbackBase: String = "Document"): String {
        val queried = queryFileName(uri)?.takeIf { it.isNotBlank() }
        if (queried != null) return queried
        val mime = contentResolver.getType(uri)?.lowercase(java.util.Locale.US)
        val ext = when {
            mime == "application/epub+zip" -> "epub"
            mime?.startsWith("image/") == true -> "jpg"
            else -> "pdf"
        }
        return "$fallbackBase.$ext"
    }

    private fun queryFileName(uri: Uri): String? {
        var name: String? = null
        if (uri.scheme == "content") {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) name = cursor.getString(index)
                }
            }
        }
        return name ?: uri.path?.substringAfterLast('/')
    }

    override fun onStop() {
        super.onStop()
        onImmediateSyncAction?.invoke()
    }
}
