package com.unremarkable.android.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.unremarkable.android.companion.CompanionManager
import com.unremarkable.android.storage.AndroidTokenStorage
import com.unremarkable.android.storage.AppSettings
import com.unremarkable.android.storage.PersistentDocumentRepository
import com.unremarkable.android.storage.TaskRepository
import com.unremarkable.core.cloud.AuthManager
import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.cloud.RMCloudClient
import com.unremarkable.core.cloud.SyncEngine
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Periodic background worker running cloud library sync and refreshing the companion cache.
 */
class BackgroundSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val appSettings = AppSettings(context)
        if (!appSettings.backgroundSyncEnabled) {
            return Result.success()
        }

        val tokenStorage = AndroidTokenStorage(context)
        val authManager = AuthManager(storage = tokenStorage)
        val repository = PersistentDocumentRepository(context)
        val blobStore = FileBlobStore(File(context.filesDir, "blobs"))
        val taskRepository = TaskRepository(context)

        if (authManager.isAuthenticated) {
            val cloudClient = RMCloudClient(auth = authManager)
            val syncEngine = SyncEngine(
                client = cloudClient,
                blobStore = blobStore,
                repository = repository
            )
            runCatching {
                syncEngine.sync()
                repository.flush()
            }
        }

        if (tokenStorage.companionUrl.isNotBlank()) {
            val companionManager = CompanionManager.shared(
                context = context,
                tokenStorage = tokenStorage,
                taskRepository = taskRepository
            )
            runCatching {
                companionManager.refresh()
            }
        }

        return Result.success()
    }
}

object BackgroundSyncScheduler {
    const val UNIQUE_WORK_NAME = "unremarkable_background_sync"
    const val REPEAT_INTERVAL_MINUTES = 30L

    fun configure(context: Context, enabled: Boolean) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<BackgroundSyncWorker>(
            REPEAT_INTERVAL_MINUTES,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
