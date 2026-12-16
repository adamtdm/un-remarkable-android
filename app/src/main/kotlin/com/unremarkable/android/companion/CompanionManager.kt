package com.unremarkable.android.companion

import android.content.Context
import com.unremarkable.android.storage.AndroidTokenStorage
import com.unremarkable.android.storage.TaskItem
import com.unremarkable.android.storage.TaskRepository
import com.unremarkable.core.cloud.CompanionAskResponse
import com.unremarkable.core.cloud.CompanionClient
import com.unremarkable.core.cloud.CompanionException
import com.unremarkable.core.cloud.CompanionHandwritingAllResponse
import com.unremarkable.core.cloud.CompanionHandwritingPageResponse
import com.unremarkable.core.cloud.CompanionHighlightBook
import com.unremarkable.core.cloud.CompanionMeetingDetail
import com.unremarkable.core.cloud.CompanionMeetingListItem
import com.unremarkable.core.cloud.CompanionSearchResult
import com.unremarkable.core.cloud.CompanionStatus
import com.unremarkable.core.cloud.SubmitMeetingRequest
import com.unremarkable.core.cloud.SubmitMeetingResponse
import com.unremarkable.core.model.DeviceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface CompanionConfigStore {
    val companionUrl: String
    fun loadCompanionToken(): String
    fun saveCompanion(url: String, token: String): Boolean
}

sealed class CompanionTestResult {
    data class Success(val status: CompanionStatus) : CompanionTestResult()
    data class Failure(val message: String, val status: CompanionStatus? = null) : CompanionTestResult()
}

data class CompanionUiState(
    val url: String = "",
    val connectionState: CompanionConnectionState = CompanionConnectionState.NotConfigured,
    val tasks: List<TaskItem> = emptyList(),
    val highlights: List<CompanionHighlightBook> = emptyList(),
    val isRefreshing: Boolean = false,
    val highlightsError: String? = null
) {
    val isConfigured get() = url.isNotBlank()
    val isConnected get() = connectionState is CompanionConnectionState.Connected
    val status
        get() = when (connectionState) {
            is CompanionConnectionState.Connected -> connectionState.status
            is CompanionConnectionState.Unreachable -> connectionState.lastKnownStatus
            CompanionConnectionState.NotConfigured -> null
        }
    val unreachableBanner
        get() = (connectionState as? CompanionConnectionState.Unreachable)?.let {
            if (it.reason == "Companion unreachable") CompanionCache.unreachableBanner(it.sinceMs) else it.reason
        }
    val canUseCompanionSearch get() = isConnected && status?.hasCapability("search") == true
    val canShowHighlights get() = isConfigured && status?.hasCapability("highlights") == true
    val canUseAsk get() = isConnected && status?.hasCapability("ask") == true
    val canSubmitMeetings get() = isConnected && status?.hasCapability("meetings") == true
    val canConvertOffice get() = isConnected && status?.hasCapability("office") == true
    val canConvertDocuments get() = isConnected && status?.hasCapability("converter") == true
}

/** One cache and one writer for the foreground UI and WorkManager. */
class CompanionManager(
    private val store: CompanionConfigStore,
    private val cache: CompanionCache,
    private val taskRepository: TaskRepository,
    /** Set by the UI once the Tasks notebook editor exists; read on every backend selection. */
    @Volatile var notebookFallback: TasksNotebookFallback? = null
) {
    private val mutex = Mutex()
    @Volatile
    private var client = CompanionClient(store.companionUrl, store.loadCompanionToken())
    private val _state = MutableStateFlow(initialState())
    val state = _state.asStateFlow()

    private fun initialState(): CompanionUiState {
        if (store.companionUrl.isBlank()) return CompanionUiState()
        val cached = cache.read()
        val since = cached.unreachableSinceMs
        // A previous session's successful status is not proof of current connectivity.
        return CompanionUiState(
            url = store.companionUrl,
            connectionState = CompanionConnectionState.Unreachable(
                since ?: System.currentTimeMillis(),
                if (since == null) "Connecting…" else "Companion unreachable",
                cached.lastStatus
            ),
            tasks = cached.taskItems(),
            highlights = cached.lastHighlights
        )
    }

    private fun CompanionCacheSnapshot.taskItems() = sortTasks(lastTasks.map { it.toTaskItem() })

    fun currentToken() = store.loadCompanionToken()

    fun currentTaskBackend() = TaskBackendSelector.select(
        state.value.connectionState,
        taskRepository,
        client,
        cache,
        notebookFallback,
        onCompanionFailure = { error ->
            if (error is CompanionException.Unreachable ||
                error is CompanionException.Unauthorized ||
                error is CompanionException.EngineOff
            ) {
                disconnected(error)
            }
        }
    )

    suspend fun saveConfig(url: String, token: String) = withContext(Dispatchers.IO) {
        val base = url.trim().trimEnd('/')
        val secret = if (base.isBlank()) "" else token.trim()
        if (base.isNotBlank()) CompanionClient.validate(base, secret)
        mutex.withLock {
            val changed = base != store.companionUrl || secret != currentToken()
            if (!store.saveCompanion(base, secret)) {
                throw CompanionException.InvalidConfiguration("Could not encrypt companion token")
            }
            if (changed || base.isBlank()) cache.clear()
            client = CompanionClient(base, secret)
            _state.value = initialState()
        }
    }

    suspend fun testConnection(url: String, token: String): CompanionTestResult = withContext(Dispatchers.IO) {
        val probe = CompanionClient(url, token)
        var status: CompanionStatus? = null
        try {
            CompanionClient.validate(url, token)
            status = probe.getStatus()
            if (status.authRequired || token.isNotBlank()) probe.checkAuthentication(status)
            CompanionTestResult.Success(status)
        } catch (e: CompanionException) {
            CompanionTestResult.Failure(e.userMessage, status)
        }
    }

    suspend fun refresh(): CompanionConnectionState = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!state.value.isConfigured) return@withLock CompanionConnectionState.NotConfigured
            _state.value = state.value.copy(isRefreshing = true, highlightsError = null)
            try {
                val status = client.getStatus()
                if (status.authRequired && !status.servesTasks && !status.hasCapability("highlights")) {
                    client.checkAuthentication(status)
                }
                if (status.servesTasks) cache.saveTasks(client.listTasks())
                var highlightsError: String? = null
                if (status.hasCapability("highlights")) {
                    try {
                        cache.saveHighlights(client.getHighlights().books)
                    } catch (e: CompanionException) {
                        if (e is CompanionException.Unreachable || e is CompanionException.Unauthorized) throw e
                        highlightsError = e.userMessage
                    }
                }
                val now = System.currentTimeMillis()
                cache.saveStatus(status, now)
                val snapshot = cache.read()
                val connected = CompanionConnectionState.Connected(status, now)
                _state.value = state.value.copy(
                    connectionState = connected,
                    tasks = snapshot.taskItems(),
                    highlights = if (status.hasCapability("highlights")) snapshot.lastHighlights else emptyList(),
                    highlightsError = highlightsError
                )
                connected
            } catch (e: CompanionException) {
                disconnected(e)
            } finally {
                _state.value = state.value.copy(isRefreshing = false)
            }
        }
    }

    private fun disconnected(error: CompanionException): CompanionConnectionState.Unreachable {
        val since = if (error is CompanionException.Unreachable) cache.markUnreachable() else System.currentTimeMillis()
        val snapshot = cache.read()
        val unreachable = CompanionConnectionState.Unreachable(since, error.userMessage, snapshot.lastStatus)
        _state.value = state.value.copy(
            connectionState = unreachable,
            tasks = snapshot.taskItems(),
            highlights = snapshot.lastHighlights
        )
        return unreachable
    }

    suspend fun <T> taskAction(action: suspend TaskBackend.() -> TaskOpResult<T>): TaskOpResult<T> {
        val session = client
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (session !== client) return@withLock TaskOpResult.Error("Companion changed")
                val backend = currentTaskBackend()
                val result = backend.action()
                if (backend.isCompanionMode) _state.value = state.value.copy(tasks = cache.read().taskItems())
                result
            }
        }
    }

    fun cachedSearch(query: String): List<CompanionSearchResult>? = cache.read().let {
        if (it.lastSearchQuery.equals(query.trim(), ignoreCase = true)) it.lastSearchResults else null
    }

    suspend fun search(query: String): Result<List<CompanionSearchResult>> =
        call { session ->
            val results = session.search(query.trim())
            mutex.withLock {
                if (session === client) cache.saveSearch(query.trim(), results)
            }
            results
        }

    suspend fun ask(question: String, docIds: List<String>? = null): Result<CompanionAskResponse> =
        call { it.ask(question.trim(), docIds) }

    /** Exposed for the meeting recorder to submit transcripts to the companion. */
    suspend fun submitMeeting(request: SubmitMeetingRequest): Result<SubmitMeetingResponse> =
        call { it.submitMeeting(request) }

    suspend fun convertOnCompanion(
        fileName: String,
        bytes: ByteArray,
        device: DeviceProfile = DeviceProfile.PAPER_PRO,
        qualityStop: Int = 3,
        splitSpreads: Boolean = false,
        mangaMode: Boolean = false
    ): Result<ByteArray> = call {
        it.convertOnCompanion(
            fileName = fileName,
            bytes = bytes,
            device = device.converterKey,
            qualityStop = qualityStop,
            splitSpreads = splitSpreads,
            mangaMode = mangaMode
        )
    }

    suspend fun listMeetings(): Result<List<CompanionMeetingListItem>> =
        call { it.listMeetings() }

    suspend fun getMeeting(meetingId: String): Result<CompanionMeetingDetail> =
        call { it.getMeeting(meetingId) }

    suspend fun convertHandwritingPage(
        docId: String,
        pageIndex: Int,
        language: String? = null
    ): Result<CompanionHandwritingPageResponse> =
        call { it.convertHandwritingPage(docId, pageIndex, language) }

    suspend fun convertHandwritingAllPages(
        docId: String,
        language: String? = null
    ): Result<CompanionHandwritingAllResponse> =
        call { it.convertHandwritingAllPages(docId, language) }

    private suspend fun <T> call(block: suspend (CompanionClient) -> T): Result<T> = withContext(Dispatchers.IO) {
        val session = client
        try {
            Result.success(block(session))
        } catch (e: CompanionException) {
            if (e is CompanionException.Unreachable || e is CompanionException.Unauthorized) {
                mutex.withLock { if (session === client) disconnected(e) }
            }
            Result.failure(e)
        }
    }

    companion object {
        @Volatile
        private var instance: CompanionManager? = null

        fun shared(
            context: Context,
            tokenStorage: AndroidTokenStorage = AndroidTokenStorage(context.applicationContext),
            taskRepository: TaskRepository = TaskRepository(context.applicationContext)
        ): CompanionManager = instance ?: synchronized(this) {
            instance ?: CompanionManager(
                store = tokenStorage,
                cache = CompanionCache(context.applicationContext),
                taskRepository = taskRepository
            ).also { instance = it }
        }
    }
}
