package com.unremarkable.android.companion

import com.unremarkable.android.storage.TaskItem
import com.unremarkable.android.storage.TaskMarker
import com.unremarkable.android.storage.TaskRepository
import com.unremarkable.core.cloud.CompanionClient
import com.unremarkable.core.cloud.CompanionException
import com.unremarkable.core.cloud.CompanionStatus
import com.unremarkable.core.cloud.CompanionTask
import kotlinx.coroutines.CancellationException
import java.time.ZoneId
import java.util.UUID

/**
 * Plug-in seam for the cloud-bus fallback (COMPANION_API.md section 6) when a companion
 * is unreachable. Adapt TasksNotebookEditor here for notebook ticks and additions.
 */
interface TasksNotebookFallback {
    suspend fun setTaskCompleted(task: TaskItem, completed: Boolean): Boolean
    suspend fun addTask(text: String): Boolean
}

sealed class TaskBackendMode {
    data object Local : TaskBackendMode()
    data class CompanionOnline(val status: CompanionStatus) : TaskBackendMode()
    data class CompanionReadOnly(val sinceMs: Long, val reason: String) : TaskBackendMode()
}

sealed class TaskOpResult<out T> {
    data class Success<T>(val value: T) : TaskOpResult<T>()
    data class ReadOnly(val message: String) : TaskOpResult<Nothing>()
    data class Error(val message: String, val cause: Throwable? = null) : TaskOpResult<Nothing>()
}

interface TaskBackend {
    val mode: TaskBackendMode
    val isReadOnly: Boolean
    val isCompanionMode: Boolean
    val unreachableBanner: String?

    suspend fun listTasks(): List<TaskItem>
    suspend fun addTask(text: String, stableId: String? = null): TaskOpResult<TaskItem>
    suspend fun setTaskCompleted(task: TaskItem, completed: Boolean): TaskOpResult<TaskItem>
    suspend fun editTask(taskId: String, newText: String): TaskOpResult<TaskItem>
    suspend fun deleteTask(task: TaskItem): TaskOpResult<Unit>
    suspend fun markAllOpenCompleted(): TaskOpResult<List<TaskItem>>
    suspend fun restoreTask(task: TaskItem): TaskOpResult<Unit>
    suspend fun restoreTasks(tasks: List<TaskItem>): TaskOpResult<Unit>
}

fun CompanionTask.toTaskItem(): TaskItem {
    val groupName = when {
        !docTitle.isNullOrBlank() -> docTitle.orEmpty()
        !provider.isNullOrBlank() -> provider.orEmpty().replaceFirstChar { it.uppercaseChar() }
        else -> TaskItem.QUICK_TASKS_GROUP_NAME
    }
    val now = System.currentTimeMillis()
    return TaskItem(
        id = id,
        text = cleanText,
        completed = isCompleted,
        sourceDocId = docId?.takeIf { it.isNotBlank() },
        sourceDocName = groupName,
        sourcePageIndex = pageIdx.coerceAtLeast(0),
        marker = if (docId.isNullOrBlank()) TaskMarker.QUICK else TaskMarker.CHECKBOX,
        createdAt = createdAt ?: now,
        completedAt = completedAt,
        fromTasksNotebook = false,
        updatedAt = completedAt ?: createdAt ?: now
    )
}

class LocalTaskBackend(
    private val taskRepository: TaskRepository
) : TaskBackend {
    override val mode: TaskBackendMode = TaskBackendMode.Local
    override val isReadOnly: Boolean = false
    override val isCompanionMode: Boolean = false
    override val unreachableBanner: String? = null

    override suspend fun listTasks(): List<TaskItem> = taskRepository.getAllTasks()

    override suspend fun addTask(text: String, stableId: String?): TaskOpResult<TaskItem> {
        val clean = text.trim()
        if (clean.isEmpty()) return TaskOpResult.Error("Task text must not be blank")
        return TaskOpResult.Success(taskRepository.addQuickTask(clean))
    }

    override suspend fun setTaskCompleted(task: TaskItem, completed: Boolean): TaskOpResult<TaskItem> {
        val updated = taskRepository.setTaskCompleted(task.id, completed)
            ?: return TaskOpResult.Error("Task not found")
        return TaskOpResult.Success(updated)
    }

    override suspend fun editTask(taskId: String, newText: String): TaskOpResult<TaskItem> {
        val updated = taskRepository.editTask(taskId, newText)
            ?: return TaskOpResult.Error("Task not found")
        return TaskOpResult.Success(updated)
    }

    override suspend fun deleteTask(task: TaskItem): TaskOpResult<Unit> {
        taskRepository.deleteTask(task.id)
        return TaskOpResult.Success(Unit)
    }

    override suspend fun markAllOpenCompleted(): TaskOpResult<List<TaskItem>> =
        TaskOpResult.Success(taskRepository.markAllOpenCompleted())

    override suspend fun restoreTask(task: TaskItem): TaskOpResult<Unit> {
        taskRepository.restoreTask(task)
        return TaskOpResult.Success(Unit)
    }

    override suspend fun restoreTasks(tasks: List<TaskItem>): TaskOpResult<Unit> {
        taskRepository.restoreTasks(tasks)
        return TaskOpResult.Success(Unit)
    }
}

class CompanionOnlineTaskBackend(
    private val client: CompanionClient,
    private val cache: CompanionCache,
    override val mode: TaskBackendMode.CompanionOnline,
    private val onCompanionFailure: ((CompanionException) -> Unit)? = null
) : TaskBackend {
    override val isReadOnly: Boolean = false
    override val isCompanionMode: Boolean = true
    override val unreachableBanner: String? = null

    override suspend fun listTasks(): List<TaskItem> {
        val remote = try {
            client.listTasks()
        } catch (e: CompanionException) {
            onCompanionFailure?.invoke(e)
            return sortTasks(cache.read().lastTasks.map { it.toTaskItem() })
        }
        cache.saveTasks(remote)
        return sortTasks(remote.map { it.toTaskItem() })
    }

    override suspend fun addTask(text: String, stableId: String?): TaskOpResult<TaskItem> {
        val clean = text.trim()
        if (clean.isEmpty()) return TaskOpResult.Error("Task text must not be blank")
        val idToUse = stableId?.takeIf { it.isNotBlank() }
            ?: "android_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        return runCompanionWrite {
            val created = client.addTask(text = clean, id = idToUse)
            val resolved = if (created.id.isBlank()) {
                created.copy(id = idToUse, cleanText = clean, status = "open")
            } else {
                created
            }
            val current = cache.read().lastTasks.toMutableList()
            if (current.none { it.id == resolved.id }) {
                current.add(0, resolved)
                cache.saveTasks(current)
            }
            resolved.toTaskItem()
        }
    }

    override suspend fun setTaskCompleted(task: TaskItem, completed: Boolean): TaskOpResult<TaskItem> {
        return runCompanionWrite {
            client.setTaskStatus(task.id, completed)
            val now = System.currentTimeMillis()
            val updatedCache = cache.read().lastTasks.map { existing ->
                if (existing.id == task.id) {
                    existing.copy(
                        status = if (completed) "completed" else "open",
                        completedAt = if (completed) now else null
                    )
                } else {
                    existing
                }
            }
            cache.saveTasks(updatedCache)
            task.copy(completed = completed, completedAt = if (completed) now else null, updatedAt = now)
        }
    }

    override suspend fun editTask(taskId: String, newText: String): TaskOpResult<TaskItem> {
        val clean = newText.trim()
        if (clean.isEmpty()) return TaskOpResult.Error("Task text must not be blank")
        return runCompanionWrite {
            val remote = client.editTask(taskId, clean)
            val updatedCache = cache.read().lastTasks.map { existing ->
                if (existing.id == taskId) {
                    remote ?: existing.copy(cleanText = clean)
                } else {
                    existing
                }
            }
            cache.saveTasks(updatedCache)
            updatedCache.firstOrNull { it.id == taskId }?.toTaskItem()
                ?: TaskItem(id = taskId, text = clean)
        }
    }

    override suspend fun deleteTask(task: TaskItem): TaskOpResult<Unit> {
        return runCompanionWrite {
            client.deleteTask(task.id)
            val updatedCache = cache.read().lastTasks.filterNot { it.id == task.id }
            cache.saveTasks(updatedCache)
        }
    }

    override suspend fun markAllOpenCompleted(): TaskOpResult<List<TaskItem>> = runCompanionWrite {
        val open = cache.read().lastTasks.filterNot { it.isCompleted }.map { it.toTaskItem() }
        updateStatuses(open.map { it.copy(completed = true, completedAt = System.currentTimeMillis()) })
        open
    }

    // A deleted remote ID is a tombstone (TASKS.md I-5). Only the local backend offers delete undo.
    override suspend fun restoreTask(task: TaskItem) = TaskOpResult.Error("Cannot restore a deleted companion task")

    override suspend fun restoreTasks(tasks: List<TaskItem>) = runCompanionWrite { updateStatuses(tasks) }

    private suspend fun updateStatuses(tasks: List<TaskItem>) {
        val applied = mutableMapOf<String, TaskItem>()
        try {
            for (task in tasks) {
                client.setTaskStatus(task.id, task.completed)
                applied[task.id] = task
            }
        } finally {
            // A disconnect midway through mark-all must preserve every acknowledged change.
            if (applied.isNotEmpty()) {
                cache.saveTasks(
                    cache.read().lastTasks.map { existing ->
                        val target = applied[existing.id] ?: return@map existing
                        existing.copy(
                            status = if (target.completed) "completed" else "open",
                            completedAt = target.completedAt
                        )
                    }
                )
            }
        }
    }

    private suspend fun <T> runCompanionWrite(block: suspend () -> T): TaskOpResult<T> {
        return try {
            TaskOpResult.Success(block())
        } catch (e: CompanionException) {
            onCompanionFailure?.invoke(e)
            TaskOpResult.Error(e.userMessage, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TaskOpResult.Error("Companion request failed", e)
        }
    }
}

/**
 * Used when a companion is configured (and was/is serving tasks) but is currently unreachable.
 * Shows the last cached task list read-only with "Companion unreachable since HH:MM"
 * unless a [TasksNotebookFallback] (`TasksNotebookEditor`) is plugged into the seam.
 */
class CompanionOfflineTaskBackend(
    private val cache: CompanionCache,
    sinceMs: Long,
    reason: String,
    val notebookFallback: TasksNotebookFallback? = null,
    zoneId: ZoneId = ZoneId.systemDefault()
) : TaskBackend {
    override val mode: TaskBackendMode = TaskBackendMode.CompanionReadOnly(sinceMs, reason)
    override val isReadOnly: Boolean = notebookFallback == null
    override val isCompanionMode: Boolean = true
    override val unreachableBanner: String = if (reason == "Companion unreachable") {
        CompanionCache.unreachableBanner(sinceMs, zoneId)
    } else reason

    override suspend fun listTasks(): List<TaskItem> =
        sortTasks(cache.read().lastTasks.map { it.toTaskItem() })

    override suspend fun addTask(text: String, stableId: String?): TaskOpResult<TaskItem> {
        val fallback = notebookFallback ?: return TaskOpResult.ReadOnly(unreachableBanner)
        val clean = text.trim()
        if (clean.isEmpty()) return TaskOpResult.Error("Task text must not be blank")
        val ok = fallback.addTask(clean)
        return if (ok) {
            TaskOpResult.Success(
                TaskItem(
                    id = stableId ?: "offline_${UUID.randomUUID().toString().take(12)}",
                    text = clean,
                    completed = false
                )
            )
        } else {
            TaskOpResult.Error("Could not append task to Tasks notebook")
        }
    }

    override suspend fun setTaskCompleted(task: TaskItem, completed: Boolean): TaskOpResult<TaskItem> {
        val fallback = notebookFallback ?: return TaskOpResult.ReadOnly(unreachableBanner)
        val ok = fallback.setTaskCompleted(task, completed)
        return if (ok) {
            TaskOpResult.Success(task.copy(completed = completed))
        } else {
            TaskOpResult.Error("Could not update task in Tasks notebook")
        }
    }

    override suspend fun editTask(taskId: String, newText: String): TaskOpResult<TaskItem> =
        TaskOpResult.ReadOnly(unreachableBanner)

    override suspend fun deleteTask(task: TaskItem): TaskOpResult<Unit> =
        TaskOpResult.ReadOnly(unreachableBanner)

    override suspend fun markAllOpenCompleted(): TaskOpResult<List<TaskItem>> =
        TaskOpResult.ReadOnly(unreachableBanner)

    override suspend fun restoreTask(task: TaskItem): TaskOpResult<Unit> =
        TaskOpResult.ReadOnly(unreachableBanner)

    override suspend fun restoreTasks(tasks: List<TaskItem>): TaskOpResult<Unit> =
        TaskOpResult.ReadOnly(unreachableBanner)
}

sealed class CompanionConnectionState {
    data object NotConfigured : CompanionConnectionState()

    data class Connected(
        val status: CompanionStatus,
        val lastUpdatedAtMs: Long
    ) : CompanionConnectionState()

    data class Unreachable(
        val sinceMs: Long,
        val reason: String,
        val lastKnownStatus: CompanionStatus?
    ) : CompanionConnectionState()
}

/**
 * Single runtime decision point choosing which [TaskBackend] serves the Tasks screen.
 */
object TaskBackendSelector {
    fun select(
        connectionState: CompanionConnectionState,
        taskRepository: TaskRepository,
        companionClient: CompanionClient,
        companionCache: CompanionCache,
        notebookFallback: TasksNotebookFallback? = null,
        onCompanionFailure: ((CompanionException) -> Unit)? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): TaskBackend {
        return when (connectionState) {
            is CompanionConnectionState.NotConfigured -> LocalTaskBackend(taskRepository)
            is CompanionConnectionState.Connected -> {
                val status = connectionState.status
                val companionOwnsTasks = status.servesTasks
                if (companionOwnsTasks) {
                    CompanionOnlineTaskBackend(
                        client = companionClient,
                        cache = companionCache,
                        mode = TaskBackendMode.CompanionOnline(status),
                        onCompanionFailure = onCompanionFailure
                    )
                } else {
                    LocalTaskBackend(taskRepository)
                }
            }
            is CompanionConnectionState.Unreachable -> {
                val lastKnown = connectionState.lastKnownStatus
                if (lastKnown != null && !lastKnown.servesTasks) {
                    LocalTaskBackend(taskRepository)
                } else {
                    CompanionOfflineTaskBackend(
                        cache = companionCache,
                        sinceMs = connectionState.sinceMs,
                        reason = connectionState.reason,
                        notebookFallback = notebookFallback,
                        zoneId = zoneId
                    )
                }
            }
        }
    }
}

internal val CompanionStatus.servesTasks: Boolean get() = engine && hasCapability("tasks")

internal fun sortTasks(items: List<TaskItem>): List<TaskItem> = items.sortedWith(
    compareBy<TaskItem> { it.completed }
        .thenByDescending { it.completedAt ?: it.createdAt }
)
