package com.unremarkable.android.companion

import android.content.Context
import com.unremarkable.core.cloud.CompanionHighlightBook
import com.unremarkable.core.cloud.CompanionSearchResult
import com.unremarkable.core.cloud.CompanionStatus
import com.unremarkable.core.cloud.CompanionTask
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
data class CompanionCacheSnapshot(
    val lastStatus: CompanionStatus? = null,
    val lastTasks: List<CompanionTask> = emptyList(),
    val lastHighlights: List<CompanionHighlightBook> = emptyList(),
    val lastSearchQuery: String = "",
    val lastSearchResults: List<CompanionSearchResult> = emptyList(),
    val lastSuccessfulSyncAtMs: Long? = null,
    val unreachableSinceMs: Long? = null
)

/**
 * Atomic on-disk cache for the last successful companion status, tasks, highlights,
 * and search results so the client can render read-only cached data while offline.
 */
class CompanionCache(
    private val cacheFile: File
) {
    constructor(context: Context) : this(File(context.filesDir, "companion_cache.json"))

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private var snapshot: CompanionCacheSnapshot = CompanionCacheSnapshot()

    init {
        synchronized(lock) {
            loadFromDisk()
        }
    }

    fun read(): CompanionCacheSnapshot = synchronized(lock) { snapshot }

    fun saveStatus(status: CompanionStatus, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        snapshot = snapshot.copy(
            lastStatus = status,
            unreachableSinceMs = null,
            lastSuccessfulSyncAtMs = nowMs
        )
        persistToDisk(snapshot)
    }

    fun saveTasks(tasks: List<CompanionTask>, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        snapshot = snapshot.copy(
            lastTasks = tasks,
            lastSuccessfulSyncAtMs = nowMs
        )
        persistToDisk(snapshot)
    }

    fun saveHighlights(books: List<CompanionHighlightBook>, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        snapshot = snapshot.copy(
            lastHighlights = books,
            lastSuccessfulSyncAtMs = nowMs
        )
        persistToDisk(snapshot)
    }

    fun saveSearch(query: String, results: List<CompanionSearchResult>, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        snapshot = snapshot.copy(
            lastSearchQuery = query,
            lastSearchResults = results,
            lastSuccessfulSyncAtMs = nowMs
        )
        persistToDisk(snapshot)
    }

    /**
     * Records the timestamp when the companion first became unreachable.
     * Preserves an earlier [CompanionCacheSnapshot.unreachableSinceMs] if already unreachable.
     */
    fun markUnreachable(nowMs: Long = System.currentTimeMillis()): Long = synchronized(lock) {
        val since = snapshot.unreachableSinceMs ?: nowMs
        if (snapshot.unreachableSinceMs == null) {
            snapshot = snapshot.copy(unreachableSinceMs = since)
            persistToDisk(snapshot)
        }
        since
    }

    fun clear() = synchronized(lock) {
        snapshot = CompanionCacheSnapshot()
        if (cacheFile.exists()) {
            cacheFile.delete()
        }
    }

    private fun loadFromDisk() {
        if (!cacheFile.exists() || cacheFile.length() == 0L) return
        try {
            val raw = cacheFile.readText(StandardCharsets.UTF_8).trim()
            if (raw.isEmpty()) return
            snapshot = json.decodeFromString(raw)
        } catch (_: Exception) {
            // Keep default empty snapshot on corrupt file
        }
    }

    private fun persistToDisk(data: CompanionCacheSnapshot) {
        val parent = cacheFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent ?: File("."), "${cacheFile.name}.tmp")
        try {
            tmpFile.writeText(json.encodeToString(data), StandardCharsets.UTF_8)
            try {
                Files.move(
                    tmpFile.toPath(),
                    cacheFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Exception) {
                Files.move(tmpFile.toPath(), cacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: Exception) {
            // Ignore transient disk write failures
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }
    }

    companion object {
        private val HH_MM_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        fun formatUnreachableTime(epochMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
            Instant.ofEpochMilli(epochMillis).atZone(zoneId).format(HH_MM_FORMATTER)

        fun unreachableBanner(sinceMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
            "Companion unreachable since ${formatUnreachableTime(sinceMs, zoneId)}"
    }
}
