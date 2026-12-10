package com.unremarkable.android.storage

import android.content.Context
import android.content.SharedPreferences
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.SyncRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class PersistentDocumentRepository(
    private val docFile: File,
    private val prefs: SharedPreferences? = null,
    private val persistAsync: Boolean = false
) : SyncRepository {

    constructor(context: Context) : this(
        docFile = File(context.filesDir, "library_documents.json"),
        prefs = context.getSharedPreferences("rm_sync_state", Context.MODE_PRIVATE),
        persistAsync = true
    )

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val docsMap = mutableMapOf<String, DocumentItem>()
    private val pendingPageSyncIds = mutableSetOf<String>()
    private val ioExecutor: ExecutorService? = if (persistAsync) {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "repo-disk-writer").apply { isDaemon = true }
        }
    } else {
        null
    }

    @Volatile
    private var localRootHash: String = ""
    @Volatile
    private var localGeneration: Long = 0L

    init {
        synchronized(lock) {
            localRootHash = prefs?.getString("root_hash", "").orEmpty()
            localGeneration = prefs?.getLong("generation", 0L) ?: 0L
            pendingPageSyncIds.addAll(prefs?.getStringSet("pending_page_syncs", emptySet()).orEmpty())
            loadFromDisk()
        }
    }

    private fun loadFromDisk() {
        if (!docFile.exists() || docFile.length() == 0L) return
        try {
            val text = docFile.readText(StandardCharsets.UTF_8)
            val list = json.decodeFromString<List<DocumentItem>>(text)
            docsMap.clear()
            for (doc in list) {
                docsMap[doc.id] = doc
            }
        } catch (e: Exception) {
            // Preserve in-memory state on parse failure
        }
    }

    private fun saveToDisk(snapshot: List<DocumentItem>) {
        val executor = ioExecutor
        if (executor != null) {
            executor.execute { writeSnapshotToDisk(snapshot) }
        } else {
            writeSnapshotToDisk(snapshot)
        }
    }

    private fun writeSnapshotToDisk(snapshot: List<DocumentItem>) {
        val parent = (docFile.parentFile ?: File(".")).apply {
            if (!exists()) {
                mkdirs()
            }
        }
        val tmpFile = File.createTempFile("${docFile.name}.", ".tmp", parent)
        try {
            val text = json.encodeToString(snapshot)
            tmpFile.writeText(text, StandardCharsets.UTF_8)
            try {
                Files.move(
                    tmpFile.toPath(),
                    docFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (e: Exception) {
                // Fallback if filesystem does not support ATOMIC_MOVE
                Files.move(tmpFile.toPath(), docFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            // Ignore persistence errors
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }
    }

    /** Wait for any queued async disk writes to complete. */
    fun flush() {
        val executor = ioExecutor ?: return
        try {
            executor.submit {}.get()
        } catch (_: Exception) {
            // Ignore flush interruption/execution errors
        }
    }

    override fun getLocalRootHash(): String = synchronized(lock) {
        localRootHash
    }

    override fun getLocalGeneration(): Long = synchronized(lock) {
        localGeneration
    }

    override fun saveRoot(hash: String, generation: Long) {
        val snapshot = synchronized(lock) {
            localRootHash = hash
            localGeneration = generation
            prefs?.edit()
                ?.putString("root_hash", hash)
                ?.putLong("generation", generation)
                ?.apply()
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun upsertDocument(doc: DocumentItem) {
        val snapshot = synchronized(lock) {
            docsMap[doc.id] = doc
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun upsertDocuments(docs: List<DocumentItem>) {
        if (docs.isEmpty()) return
        val snapshot = synchronized(lock) {
            for (doc in docs) {
                docsMap[doc.id] = doc
            }
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun markDocumentDeleted(id: String) {
        val snapshot = synchronized(lock) {
            val existing = docsMap[id] ?: return
            docsMap[id] = existing.copy(deleted = true)
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun markDocumentsDeleted(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val snapshot = synchronized(lock) {
            var changed = false
            for (id in ids) {
                val existing = docsMap[id] ?: continue
                if (!existing.deleted) {
                    docsMap[id] = existing.copy(deleted = true)
                    changed = true
                }
            }
            if (!changed) return
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun moveDocuments(ids: Collection<String>, newParentId: String) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val snapshot = synchronized(lock) {
            var changed = false
            for (id in ids) {
                val existing = docsMap[id] ?: continue
                if (!existing.deleted && existing.parent != newParentId) {
                    docsMap[id] = existing.copy(parent = newParentId, lastModified = now)
                    changed = true
                }
            }
            if (!changed) return
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun createLocalFolder(name: String, parentId: String): DocumentItem {
        val clean = name.trim().ifEmpty { "New Folder" }
        val folder = DocumentItem(
            id = UUID.randomUUID().toString(),
            visibleName = clean,
            parent = parentId,
            isFolder = true,
            lastModified = System.currentTimeMillis(),
            localOnly = true
        )
        val snapshot = synchronized(lock) {
            docsMap[folder.id] = folder
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
        return folder
    }

    fun restoreDocument(id: String) {
        val snapshot = synchronized(lock) {
            val existing = docsMap[id] ?: return
            docsMap[id] = existing.copy(deleted = false)
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    fun setDocumentPinned(id: String, pinned: Boolean) {
        val snapshot = synchronized(lock) {
            val existing = docsMap[id] ?: return
            docsMap[id] = existing.copy(pinned = pinned, lastModified = System.currentTimeMillis())
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    fun renameDocument(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val snapshot = synchronized(lock) {
            val existing = docsMap[id] ?: return
            docsMap[id] = existing.copy(visibleName = clean, lastModified = System.currentTimeMillis())
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun updateLastOpenedPage(id: String, pageIndex: Int) {
        val snapshot = synchronized(lock) {
            val existing = docsMap[id] ?: return
            docsMap[id] = existing.copy(lastOpenedPage = pageIndex)
            if (!existing.localOnly) {
                pendingPageSyncIds.add(id)
                prefs?.edit()?.putStringSet("pending_page_syncs", pendingPageSyncIds.toSet())?.apply()
            }
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun getPendingPageSyncDocIds(): Set<String> = synchronized(lock) {
        pendingPageSyncIds.toSet()
    }

    override fun markPageSyncPending(id: String) {
        synchronized(lock) {
            pendingPageSyncIds.add(id)
            prefs?.edit()?.putStringSet("pending_page_syncs", pendingPageSyncIds.toSet())?.apply()
        }
    }

    override fun clearPageSyncPending(id: String) {
        synchronized(lock) {
            pendingPageSyncIds.remove(id)
            prefs?.edit()?.putStringSet("pending_page_syncs", pendingPageSyncIds.toSet())?.apply()
        }
    }

    fun removeDocument(id: String) {
        val snapshot = synchronized(lock) {
            docsMap.remove(id)
            docsMap.values.toList()
        }
        saveToDisk(snapshot)
    }

    override fun getAllDocuments(): List<DocumentItem> = synchronized(lock) {
        docsMap.values.filter { !it.deleted }
            .sortedWith(
                compareByDescending<DocumentItem> { it.isFolder }
                    .thenByDescending { it.pinned }
                    .thenByDescending { it.lastModified }
            )
    }

    override fun getDocumentsInFolder(parentId: String): List<DocumentItem> = synchronized(lock) {
        docsMap.values.filter { !it.deleted && it.parent == parentId }
            .sortedWith(
                compareByDescending<DocumentItem> { it.isFolder }
                    .thenByDescending { it.pinned }
                    .thenByDescending { it.lastModified }
            )
    }

    override fun getDocument(id: String): DocumentItem? = synchronized(lock) {
        val doc = docsMap[id]
        if (doc?.deleted == false) doc else null
    }

    override fun searchDocuments(query: String): List<DocumentItem> = synchronized(lock) {
        if (query.isBlank()) return emptyList()
        val lower = query.lowercase().trim()
        docsMap.values.filter {
            !it.deleted && (
                it.visibleName.lowercase().contains(lower) ||
                it.tags.any { tag -> tag.lowercase().contains(lower) }
            )
        }.sortedByDescending { it.lastModified }
    }

    fun clearAll() {
        synchronized(lock) {
            docsMap.clear()
            pendingPageSyncIds.clear()
            localRootHash = ""
            localGeneration = 0L
            prefs?.edit()?.clear()?.apply()
        }
        val executor = ioExecutor
        if (executor != null) {
            executor.execute {
                if (docFile.exists()) docFile.delete()
            }
        } else {
            if (docFile.exists()) docFile.delete()
        }
    }
}
