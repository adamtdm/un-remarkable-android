package com.unremarkable.core.cloud

import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.DocumentMetadata
import com.unremarkable.core.model.Entry
import com.unremarkable.core.model.NotebookEdit
import com.unremarkable.core.model.PageRef
import com.unremarkable.core.model.SyncRepository
import com.unremarkable.core.model.TaskText
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.RmBinaryParser
import com.unremarkable.core.render.RmWriter
import com.unremarkable.core.render.TypedParagraph
import com.unremarkable.core.render.TypedTextMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

sealed class SyncResult {
    data class Success(val syncedDocs: Int, val generation: Long) : SyncResult()
    data object UpToDate : SyncResult()
    data class Error(val message: String, val cause: Throwable? = null) : SyncResult()
}

data class SyncProgress(
    val stage: String,
    val current: Int,
    val total: Int,
    val message: String = ""
)

data class MetadataPatch(
    val docId: String,
    val visibleName: String? = null,
    val pinned: Boolean? = null,
    val parent: String? = null
)

class SyncEngine(
    private val client: RMCloudClient,
    private val blobStore: BlobStore,
    private val repository: SyncRepository,
    private val maxConcurrency: Int = 3
) {
    private val syncMutex = Mutex()
    private val lastPushedPositionByDocId = ConcurrentHashMap<String, Int>()
    private val notebookStore by lazy {
        NotebookStore(
            client = client,
            blobs = blobStore,
            repository = repository,
            readDocument = ::fetchDocumentMetadata,
            readBlob = ::getOrFetchBlob
        )
    }

    suspend fun sync(onProgress: (SyncProgress) -> Unit = {}): SyncResult = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                // 0. Push any pending reading position updates (never push local demo seed items)
                val pendingPageDocIds = repository.getPendingPageSyncDocIds()
                for (docId in pendingPageDocIds) {
                    if (docId.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX)) continue
                    val doc = repository.getDocument(docId)
                    if (doc != null && !doc.localOnly && !doc.isDemoSeed) {
                        try {
                            updateRemotePositionLocked(docId, doc.lastOpenedPage)
                        } catch (_: Exception) {}
                    }
                }

                // 1. Push any pending local-only folders first, then PDFs/EPUBs before reading cloud root so new docs are ingested in one pass
                val uploadedLocalIds = mutableSetOf<String>()
                val allLocalItems = repository.getAllDocuments()
                val pendingLocalFolders = allLocalItems.filter { it.localOnly && it.isFolder && !it.isDemoSeed }
                for (localFolder in pendingLocalFolders) {
                    try {
                        onProgress(SyncProgress("Uploading", 1, 100, "Creating folder ${localFolder.visibleName}..."))
                        createRemoteFolderLocked(localFolder)
                        uploadedLocalIds.add(localFolder.id)
                    } catch (_: Exception) {
                        // Keep localOnly = true so transient failure never loses folder structure
                    }
                }

                val pendingLocalDocs = allLocalItems.filter { it.localOnly && !it.isFolder && !it.isDemoSeed }
                for (localDoc in pendingLocalDocs) {
                    if (TypedNotebook.isNativeNotebook(localDoc)) {
                        try {
                            onProgress(SyncProgress("Uploading", 2, 100, "Syncing notebook ${localDoc.visibleName}..."))
                            notebookStore.push(localDoc)
                            lastNotebookSyncError = null
                            uploadedLocalIds.add(localDoc.id)
                        } catch (e: Exception) {
                            lastNotebookSyncError = "${e::class.simpleName}: ${e.message}"
                            // Keep localOnly = true so offline or transient failure never loses user edits
                        }
                        continue
                    }

                    val payloadHash = localDoc.subfiles.entries
                        .firstOrNull { it.key.endsWith(".pdf", true) || it.key.endsWith(".epub", true) }
                        ?.value
                        ?: localDoc.hash.takeIf { it.isNotBlank() }
                    val ext = if (localDoc.fileType.equals("epub", true)) "epub" else "pdf"
                    val uploadName = if (localDoc.visibleName.endsWith(".$ext", true)) {
                        localDoc.visibleName
                    } else {
                        "${localDoc.visibleName}.$ext"
                    }
                    val contentType = if (ext == "epub") "application/epub+zip" else "application/pdf"

                    val payloadFile = payloadHash?.let { runCatching { blobStore.getBlobFile(it) }.getOrNull() }
                        ?.takeIf { it.exists() && it.isFile && it.length() > 0L }

                    if (payloadFile != null) {
                        try {
                            onProgress(SyncProgress("Uploading", 2, 100, "Uploading ${localDoc.visibleName}..."))
                            val uploaded = client.uploadDocument(
                                file = payloadFile,
                                visibleName = uploadName,
                                contentType = contentType,
                                parentId = localDoc.parent
                            )
                            if (uploaded) {
                                uploadedLocalIds.add(localDoc.id)
                            }
                        } catch (_: Exception) {
                            // Keep localOnly = true so offline or transient failure never loses user data
                        }
                    } else {
                        val bytes = payloadHash?.let { blobStore.getBlob(it) }
                        if (bytes != null && bytes.isNotEmpty()) {
                            try {
                                onProgress(SyncProgress("Uploading", 2, 100, "Uploading ${localDoc.visibleName}..."))
                                client.uploadDocument(
                                    fileBytes = bytes,
                                    filename = uploadName,
                                    parentId = localDoc.parent,
                                    fileType = ext
                                )
                                uploadedLocalIds.add(localDoc.id)
                            } catch (_: Exception) {
                                // Keep localOnly = true so offline or transient failure never loses user data
                            }
                        }
                    }
                }

                onProgress(SyncProgress("Connecting", 5, 100, "Checking cloud root generation..."))
                val root = client.getRoot()

                val localHash = repository.getLocalRootHash()
                val localGen = repository.getLocalGeneration()

                if (uploadedLocalIds.isEmpty() && localHash == root.hash && localGen >= root.generation) {
                    return@withLock SyncResult.UpToDate
                }

                onProgress(SyncProgress("Root Index", 10, 100, "Downloading root directory manifest..."))
                val rawRoot = getOrFetchBlob(root.hash, "root.docSchema")

                val (rootEntries, _) = IndexParser.parseIndex(rawRoot)
                val docEntries = rootEntries.filter { it.isDocument }
                val totalDocs = docEntries.size
                val remoteDocIds = docEntries.mapTo(mutableSetOf()) { it.docId }
                val existingById = repository.getAllDocuments().associateBy { it.id }

                val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
                val completed = AtomicInteger(0)

                // 2. Sync only changed/new document manifests & metadata concurrently; payloads download on-demand in Reader
                val syncedDocsList = coroutineScope {
                    docEntries.map { docEntry ->
                        async {
                            semaphore.withPermit {
                                val prev = existingById[docEntry.docId]
                                val item = if (
                                    prev != null &&
                                    prev.localOnly &&
                                    prev.id !in uploadedLocalIds
                                ) {
                                    // Preserve unpushed local edits rather than overwriting with stale cloud state
                                    prev
                                } else if (
                                    prev != null &&
                                    !prev.localOnly &&
                                    prev.hash == docEntry.hash &&
                                    (prev.isFolder || prev.subfiles.isNotEmpty())
                                ) {
                                    if (prev.lastOpenedPage == 0 && !prev.isFolder) {
                                        val metaHash = prev.subfiles.entries.firstOrNull { it.key.endsWith(".metadata") }?.value
                                        val cachedMeta = metaHash?.let { blobStore.getBlob(it) }
                                        if (cachedMeta != null) {
                                            val contentHash = prev.subfiles.entries.firstOrNull { it.key.endsWith(".content") }?.value
                                            val cachedContent = contentHash?.let { blobStore.getBlob(it) }
                                            val meta = DocumentMetadata.parseFromRaw(
                                                String(cachedMeta, StandardCharsets.UTF_8),
                                                cachedContent?.let { String(it, StandardCharsets.UTF_8) }
                                            )
                                            if (meta.lastOpenedPage > 0) {
                                                prev.copy(
                                                    lastOpenedPage = meta.lastOpenedPage,
                                                    sizeBytes = if (prev.sizeBytes > 0L) prev.sizeBytes else docEntry.size
                                                )
                                            } else if (prev.sizeBytes == 0L && docEntry.size > 0L) {
                                                prev.copy(sizeBytes = docEntry.size)
                                            } else {
                                                prev
                                            }
                                        } else if (prev.sizeBytes == 0L && docEntry.size > 0L) {
                                            prev.copy(sizeBytes = docEntry.size)
                                        } else {
                                            prev
                                        }
                                    } else if (prev.sizeBytes == 0L && docEntry.size > 0L) {
                                        prev.copy(sizeBytes = docEntry.size)
                                    } else {
                                        prev
                                    }
                                } else {
                                    fetchDocumentMetadata(docEntry.docId, docEntry.hash)
                                }
                                val done = completed.incrementAndGet()
                                onProgress(
                                    SyncProgress(
                                        stage = "Syncing Library",
                                        current = done,
                                        total = totalDocs.coerceAtLeast(1),
                                        message = "Synced $done of $totalDocs items"
                                    )
                                )
                                if (!item.localOnly && !item.isFolder) {
                                    lastPushedPositionByDocId[item.id] = item.lastOpenedPage
                                }
                                item
                            }
                        }
                    }.awaitAll()
                }

                repository.upsertDocuments(syncedDocsList)

                // 3. Detect remote deletions without wiping unpushed localOnly or demo seed documents
                val toDelete = repository.getAllDocuments()
                    .filter { existing ->
                        !existing.isDemoSeed &&
                            existing.id !in remoteDocIds &&
                            (!existing.localOnly || existing.id in uploadedLocalIds)
                    }
                    .map { it.id }
                if (toDelete.isNotEmpty()) {
                    repository.markDocumentsDeleted(toDelete)
                }

                repository.saveRoot(root.hash, root.generation)
                onProgress(SyncProgress("Complete", 100, 100, "Library synchronized successfully."))

                SyncResult.Success(syncedDocs = totalDocs, generation = root.generation)
            } catch (e: Exception) {
                SyncResult.Error(e.message ?: "Unknown sync error", e)
            }
        }
    }

    private suspend fun fetchDocumentMetadata(docId: String, docHash: String): DocumentItem {
        val rawDocIndex = getOrFetchBlob(docHash, "$docId.docSchema")
        val (subfiles, _) = IndexParser.parseIndex(rawDocIndex)
        val metadataEntry = subfiles.find { it.docId.endsWith(".metadata") }
        val contentEntry = subfiles.find { it.docId.endsWith(".content") }

        val metadataJson = metadataEntry?.let {
            String(getOrFetchBlob(it.hash, it.docId), StandardCharsets.UTF_8)
        }
        val contentJson = contentEntry?.let {
            String(getOrFetchBlob(it.hash, it.docId), StandardCharsets.UTF_8)
        }

        val metadata = DocumentMetadata.parseFromRaw(metadataJson, contentJson)
        val subfileMap = subfiles.associate { it.docId to it.hash }
        val totalSizeBytes = subfiles.sumOf { it.size.coerceAtLeast(0L) }

        return DocumentItem(
            id = docId,
            visibleName = metadata.visibleName.ifBlank { docId },
            parent = metadata.parent,
            isFolder = metadata.isFolder,
            pageCount = metadata.pageCount,
            pinned = metadata.pinned,
            deleted = metadata.deleted,
            lastModified = metadata.lastModified.toLongOrNull() ?: System.currentTimeMillis(),
            tags = metadata.tags,
            hash = docHash,
            fileType = metadata.fileType,
            subfiles = subfileMap,
            pages = metadata.pages,
            localOnly = false,
            lastOpenedPage = metadata.lastOpenedPage,
            authoredHere = TypedNotebook.wasAuthoredHere(contentJson),
            sizeBytes = totalSizeBytes
        )
    }

    suspend fun updateRemotePosition(docId: String, pageIndex: Int): Boolean = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            updateRemotePositionLocked(docId, pageIndex)
        }
    }

    private suspend fun updateRemotePositionLocked(docId: String, pageIndex: Int): Boolean {
        if (lastPushedPositionByDocId[docId] == pageIndex && !repository.getPendingPageSyncDocIds().contains(docId)) {
            return true
        }
        return try {
            val localRootBeforePush = repository.getLocalRootHash()
            val root = client.getRoot()
            val (rootEntries, rootSchema) = client.getRootIndex(root.hash)

            val docEntry = rootEntries.firstOrNull { it.docId == docId }
                ?: throw IllegalStateException("Document $docId not found in cloud root")

            val rawDocIndex = getOrFetchBlob(docEntry.hash, "$docId.docSchema")
            val (subfiles, docSchemaVer) = IndexParser.parseIndex(rawDocIndex)

            val metaEntry = subfiles.firstOrNull { it.docId.endsWith(".metadata") }
                ?: throw IllegalStateException("Document $docId has no .metadata subfile")
            val contentEntry = subfiles.firstOrNull { it.docId.endsWith(".content") }

            val nowMs = System.currentTimeMillis().toString()

            // 1. Update .metadata (never upload a blank metadata if parsing fails: that would wipe name/parent)
            val rawMeta = getOrFetchBlob(metaEntry.hash, metaEntry.docId)
            val metaElement = Json.parseToJsonElement(String(rawMeta, StandardCharsets.UTF_8)).jsonObject
            val metaMap = metaElement.toMutableMap()
            metaMap["lastOpenedPage"] = JsonPrimitive(pageIndex)
            metaMap["lastOpened"] = JsonPrimitive(nowMs)
            val newMetaBytes = JsonObject(metaMap).toString().toByteArray(StandardCharsets.UTF_8)
            val newMetaHash = IndexParser.computeRootHash(newMetaBytes)

            client.putBlob(newMetaHash, newMetaBytes, metaEntry.docId)
            blobStore.putBlob(newMetaHash, newMetaBytes)

            // 2. Update .content if present (cPages.lastOpened for firmware 3.x)
            var newContentHash: String? = null
            var newContentBytes: ByteArray? = null
            if (contentEntry != null) {
                try {
                    val rawContent = getOrFetchBlob(contentEntry.hash, contentEntry.docId)
                    val contentElement = Json.parseToJsonElement(String(rawContent, StandardCharsets.UTF_8)).jsonObject
                    val contentMap = contentElement.toMutableMap()

                    var pageId = ""
                    val cPagesElement = contentElement["cPages"]?.jsonObject
                    if (cPagesElement != null) {
                        val pagesArray = cPagesElement["pages"]?.jsonArray
                        if (pagesArray != null) {
                            val activePages = mutableListOf<Pair<String, String>>()
                            for ((pos, item) in pagesArray.withIndex()) {
                                val obj = item as? JsonObject ?: continue
                                val pid = obj["id"]?.jsonPrimitive?.contentOrNull ?: continue
                                val delEl = obj["deleted"]
                                val isDel = (delEl as? JsonObject)?.get("value")?.jsonPrimitive?.intOrNull == 1 ||
                                    (delEl as? JsonPrimitive)?.intOrNull == 1 ||
                                    (delEl as? JsonPrimitive)?.booleanOrNull == true
                                if (isDel) continue
                                val idxVal = (obj["idx"] as? JsonObject)?.get("value")?.jsonPrimitive?.contentOrNull
                                    ?: (obj["idx"] as? JsonPrimitive)?.contentOrNull
                                    ?: String.format("%06d", pos)
                                activePages.add(idxVal to pid)
                            }
                            activePages.sortBy { it.first }
                            if (pageIndex in activePages.indices) {
                                pageId = activePages[pageIndex].second
                            }
                        }
                    } else {
                        val legacyPages = contentElement["pages"]?.jsonArray
                        if (legacyPages != null && pageIndex in 0 until legacyPages.size) {
                            pageId = (legacyPages[pageIndex] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        }
                    }

                    if (cPagesElement != null && pageId.isNotEmpty()) {
                        val mutableCPages = cPagesElement.toMutableMap()
                        val lastOpenedObj = buildJsonObject {
                            put("value", JsonPrimitive(pageId))
                            put("timestamp", JsonPrimitive("1:${pageIndex + 1}"))
                        }
                        mutableCPages["lastOpened"] = lastOpenedObj
                        contentMap["cPages"] = JsonObject(mutableCPages)

                        val updatedContentStr = JsonObject(contentMap).toString()
                        val bytes = updatedContentStr.toByteArray(StandardCharsets.UTF_8)
                        val hash = IndexParser.computeRootHash(bytes)
                        client.putBlob(hash, bytes, contentEntry.docId)
                        blobStore.putBlob(hash, bytes)
                        newContentHash = hash
                        newContentBytes = bytes
                    }
                } catch (_: Exception) {}
            }

            // 3. Update doc index
            val updatedDocEntries = subfiles.map { entry ->
                when (entry.docId) {
                    metaEntry.docId -> Entry(
                        hash = newMetaHash,
                        type = entry.type,
                        docId = entry.docId,
                        subfiles = entry.subfiles,
                        size = newMetaBytes.size.toLong()
                    )
                    contentEntry?.docId -> if (newContentHash != null && newContentBytes != null) {
                        Entry(
                            hash = newContentHash,
                            type = entry.type,
                            docId = entry.docId,
                            subfiles = entry.subfiles,
                            size = newContentBytes.size.toLong()
                        )
                    } else entry
                    else -> entry
                }
            }

            // Schema v4 doc hashes are sha256 of the serialized .docSchema (header carries the doc UUID);
            // the old schema-3 hash-of-hashes produced a blob whose name didn't match its contents.
            val (docSchemaBytes, newDocHash) = IndexParser.buildDocSchema(updatedDocEntries, docSchemaVer, docId)
            client.putBlob(newDocHash, docSchemaBytes, "$docId.docSchema", "text/plain; charset=UTF-8")
            blobStore.putBlob(newDocHash, docSchemaBytes)

            // 4. Update root index (subfile count and total size must reflect the new doc index)
            val updatedRootEntries = rootEntries.map { entry ->
                if (entry.docId == docId) {
                    Entry(
                        hash = newDocHash,
                        type = entry.type,
                        docId = entry.docId,
                        subfiles = updatedDocEntries.size,
                        size = updatedDocEntries.sumOf { it.size }
                    )
                } else entry
            }

            val newRootBytes = IndexParser.formatIndex(updatedRootEntries, rootSchema, ".").toByteArray(StandardCharsets.UTF_8)
            val newRootHash = IndexParser.computeRootHash(newRootBytes)
            client.putBlob(newRootHash, newRootBytes, "root.docSchema", "text/plain; charset=UTF-8")
            blobStore.putBlob(newRootHash, newRootBytes)

            val newGen = client.updateRoot(newRootHash, root.generation, broadcast = true)
            val existingDoc = repository.getDocument(docId)
            if (existingDoc != null) {
                val updatedSubfiles = existingDoc.subfiles.toMutableMap()
                updatedSubfiles[metaEntry.docId] = newMetaHash
                if (contentEntry != null && newContentHash != null) {
                    updatedSubfiles[contentEntry.docId] = newContentHash
                }
                repository.upsertDocument(
                    existingDoc.copy(
                        hash = if (existingDoc.hash == docEntry.hash) newDocHash else existingDoc.hash,
                        subfiles = updatedSubfiles,
                        lastOpenedPage = pageIndex
                    )
                )
            }
            if (root.hash == localRootBeforePush) {
                repository.saveRoot(newRootHash, newGen)
            }
            repository.clearPageSyncPending(docId)
            lastPushedPositionByDocId[docId] = pageIndex
            lastPositionSyncError = null
            true
        } catch (e: Exception) {
            lastPositionSyncError = "${e::class.simpleName}: ${e.message}"
            false
        }
    }

    /** Human-readable reason for the most recent failed [updateRemotePosition] call, or null. */
    @Volatile
    var lastPositionSyncError: String? = null
        private set

    /** Human-readable reason for the most recent failed [updateRemoteMetadataBatch] call, or null. */
    @Volatile
    var lastMetadataSyncError: String? = null
        private set

    /** Human-readable reason for the most recent failed notebook sync operation, or null. */
    @Volatile
    var lastNotebookSyncError: String? = null
        private set

    /**
     * Creates a native typed-text notebook from Markdown (`---` starts a new page).
     * Persists locally first (`localOnly = true`) so offline or failed cloud writes are never lost,
     * then immediately attempts to push over sync15.
     */
    suspend fun createTypedNotebook(
        title: String,
        markdown: String,
        parentId: String = "",
        tags: List<TypedNotebook.ContentTag> = emptyList(),
        docId: String = UUID.randomUUID().toString().lowercase(Locale.US),
        nowMs: Long = System.currentTimeMillis()
    ): DocumentItem {
        val pages = TypedTextMarkdown.pagesFromMarkdown(markdown)
            .ifEmpty { listOf(listOf(TypedParagraph(""))) }
        return createTypedNotebookPages(
            title = title,
            pages = pages,
            parentId = parentId,
            tags = tags,
            docId = docId,
            nowMs = nowMs
        )
    }

    /**
     * Creates (or rebuilds in place when an existing [docId] is passed) a native typed-text
     * notebook with the given styled pages. Saves locally before attempting sync15 upload.
     */
    suspend fun createTypedNotebookPages(
        title: String,
        pages: List<List<TypedParagraph>>,
        parentId: String = "",
        tags: List<TypedNotebook.ContentTag> = emptyList(),
        docId: String = UUID.randomUUID().toString().lowercase(Locale.US),
        nowMs: Long = System.currentTimeMillis(),
        styleEveryParagraph: Boolean = true
    ): DocumentItem = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim().ifEmpty { "Untitled Notebook" }
        val (files, pageIds) = TypedNotebook.files(
            docId = docId,
            title = cleanTitle,
            parentId = parentId,
            pages = pages,
            tags = tags,
            nowMs = nowMs,
            styleEveryParagraph = styleEveryParagraph
        )
        val localDoc = TypedNotebook.persistLocally(
            docId = docId,
            title = cleanTitle,
            parentId = parentId,
            files = files,
            pageIds = pageIds,
            tags = tags,
            nowMs = nowMs,
            blobStore = blobStore,
            localOnly = true
        )
        repository.upsertDocument(localDoc)

        syncMutex.withLock {
            val saved = notebookStore.save(localDoc)
            lastNotebookSyncError = notebookStore.lastError
            saved
        }
    }

    /**
     * Replaces the typed text of one page in a notebook (Markdown), preserving handwriting strokes.
     * Updates the document in place (same [docId]). Offline edits stay `localOnly = true` and sync later.
     */
    suspend fun replacePageText(
        docId: String,
        pageIndex: Int,
        markdown: String,
        nowMs: Long = System.currentTimeMillis()
    ): DocumentItem? {
        val paragraphs = TypedTextMarkdown.pagesFromMarkdown(markdown).flatten()
            .ifEmpty { listOf(TypedParagraph("")) }
        return replacePageParagraphs(docId, pageIndex, paragraphs, nowMs)
    }

    /**
     * Replaces the typed paragraphs of one page in a notebook, preserving handwriting strokes.
     * Refuses to overwrite uncached pages blindly or clobber concurrent tablet edits.
     */
    suspend fun replacePageParagraphs(
        docId: String,
        pageIndex: Int,
        paragraphs: List<TypedParagraph>,
        nowMs: Long = System.currentTimeMillis()
    ): DocumentItem? = withContext(Dispatchers.IO) {
        if (docId.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX)) return@withContext null
        syncMutex.withLock {
            val doc = repository.getDocument(docId) ?: return@withLock null
            if (!TypedNotebook.canReplaceText(doc)) return@withLock null
            val pageId = resolvePageId(doc, pageIndex) ?: return@withLock null
            val rmKey = doc.subfiles.keys.firstOrNull {
                it == "$docId/$pageId.rm" || it == "$pageId.rm" || it.endsWith("/$pageId.rm")
            } ?: "$docId/$pageId.rm"
            val beforeHash = doc.subfiles[rmKey]
            val existingBytes = if (beforeHash != null) {
                blobStore.getBlob(beforeHash) ?: runCatching { getOrFetchBlob(beforeHash, rmKey) }.getOrNull()
                    ?: return@withLock null
            } else {
                null
            }
            val updatedBytes = if (existingBytes != null) {
                RmWriter.replacingText(existingBytes, paragraphs)
            } else {
                RmWriter.page(paragraphs = paragraphs)
            }
            val afterHash = notebookStore.store(updatedBytes)
            val result = notebookStore.edit(doc, NotebookEdit.Replace(pageId, beforeHash, afterHash), nowMs)
            lastNotebookSyncError = notebookStore.lastError
            result
        }
    }

    /**
     * Appends paragraphs to a notebook page using CRDT-safe append (preserving existing text item IDs
     * so anchored handwriting stays put). Durable offline edits replay against the latest tablet copy.
     */
    suspend fun appendToNotebook(
        docId: String,
        paragraphs: List<TypedParagraph>,
        pageIndex: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): DocumentItem? = withContext(Dispatchers.IO) {
        if (paragraphs.isEmpty()) return@withContext repository.getDocument(docId)
        if (docId.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX)) return@withContext null
        syncMutex.withLock {
            val doc = repository.getDocument(docId) ?: return@withLock null
            if (!TypedNotebook.isNativeNotebook(doc)) return@withLock null
            val pageId = resolvePageId(doc, pageIndex) ?: return@withLock null
            val lines = paragraphs.map { NotebookEdit.Line(it.text, it.style.code) }
            val result = notebookStore.edit(doc, NotebookEdit.Append(pageId, lines, task = false), nowMs)
            lastNotebookSyncError = notebookStore.lastError
            result
        }
    }

    /**
     * Ticks an unchecked task (`[ ]` -> `[x]` or `CHECKBOX` -> `CHECKBOX_CHECKED`) in the generated
     * Tasks notebook without rewriting other content. Replays durably if offline or uncached.
     */
    suspend fun tickTaskInNotebook(
        docId: String,
        taskText: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = withContext(Dispatchers.IO) {
        val norm = TaskText.normalizeTaskText(taskText)
        if (norm.isEmpty() || docId.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX)) return@withContext false
        syncMutex.withLock {
            val doc = repository.getDocument(docId) ?: return@withLock false
            if (!TypedNotebook.isNativeNotebook(doc)) return@withLock false
            if (doc.tags.none { it.equals(TaskText.GENERATED_TAG, ignoreCase = true) }) return@withLock false
            val updated = notebookStore.edit(doc, NotebookEdit.Tick(norm), nowMs)
            lastNotebookSyncError = notebookStore.lastError
            updated != null
        }
    }

    /**
     * Appends a new `[ ] <taskText>` line to the end of the generated Tasks notebook using CRDT-safe
     * append. Replays durably if offline or uncached.
     */
    suspend fun appendTaskToNotebook(
        docId: String,
        taskLineText: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = withContext(Dispatchers.IO) {
        if (taskLineText.isBlank() || docId.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX)) return@withContext false
        syncMutex.withLock {
            val doc = repository.getDocument(docId) ?: return@withLock false
            if (!TypedNotebook.isNativeNotebook(doc)) return@withLock false
            if (doc.tags.none { it.equals(TaskText.GENERATED_TAG, ignoreCase = true) }) return@withLock false
            val lastPageId = doc.pages.lastOrNull()?.pageId ?: resolvePageId(doc, 0) ?: return@withLock false
            val line = NotebookEdit.Line(taskLineText, ParagraphStyle.PLAIN.code)
            val updated = notebookStore.edit(doc, NotebookEdit.Append(lastPageId, listOf(line), task = true), nowMs)
            lastNotebookSyncError = notebookStore.lastError
            updated != null
        }
    }

    /**
     * Appends a timestamped entry to a "Quick Notes" typed notebook, creating it if missing.
     */
    suspend fun appendQuickNote(
        text: String,
        notebookTitle: String = DEFAULT_QUICK_NOTES_TITLE,
        parentId: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): DocumentItem {
        val stamp = QUICK_NOTE_DATE_FORMAT.format(Instant.ofEpochMilli(nowMs))
        val bodyParagraphs = TypedTextMarkdown.pagesFromMarkdown(text).flatten()
            .ifEmpty { listOf(TypedParagraph(text.trim(), ParagraphStyle.PLAIN)) }
        val entry = listOf(
            TypedParagraph("", ParagraphStyle.PLAIN),
            TypedParagraph(stamp, ParagraphStyle.BOLD)
        ) + bodyParagraphs

        val existing = repository.getAllDocuments()
            .filter {
                !it.deleted &&
                    !it.isFolder &&
                    it.parent != "trash" &&
                    TypedNotebook.isNativeNotebook(it) &&
                    it.tags.none { tag -> tag.equals(TaskText.GENERATED_TAG, ignoreCase = true) } &&
                    it.visibleName.trim().equals(notebookTitle.trim(), ignoreCase = true)
            }
            .sortedWith(
                compareBy<DocumentItem> { it.parent != parentId }
                    .thenBy { it.localOnly }
                    .thenByDescending { it.lastModified }
            )
            .firstOrNull()

        if (existing == null) {
            val initialPage = listOf(TypedParagraph(notebookTitle.trim(), ParagraphStyle.HEADING)) + entry
            return createTypedNotebookPages(
                title = notebookTitle.trim(),
                pages = listOf(initialPage),
                parentId = parentId,
                nowMs = nowMs
            )
        }
        return appendToNotebook(existing.id, entry, pageIndex = 0, nowMs = nowMs) ?: existing
    }

    /**
     * Sets `.content` `tags` (`[{"name", "timestamp"}]`) on a document in place (same [docId]).
     */
    suspend fun setDocumentTags(
        docId: String,
        tags: List<TypedNotebook.ContentTag>,
        nowMs: Long = System.currentTimeMillis()
    ): DocumentItem? = withContext(Dispatchers.IO) {
        if (docId.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX)) return@withContext null
        syncMutex.withLock {
            val doc = repository.getDocument(docId) ?: return@withLock null
            if (!TypedNotebook.isNativeNotebook(doc)) return@withLock null
            val tagMap = LinkedHashMap<String, Long>()
            for (tag in tags) {
                val clean = tag.name.trim()
                if (clean.isNotEmpty()) tagMap[clean] = tag.timestamp
            }
            val result = notebookStore.edit(doc, NotebookEdit.Tags(tagMap), nowMs)
            lastNotebookSyncError = notebookStore.lastError
            result
        }
    }

    private fun resolvePageId(doc: DocumentItem, pageIndex: Int): String? {
        if (pageIndex < 0) return null
        if (pageIndex in doc.pages.indices) return doc.pages[pageIndex].pageId
        val rmIds = doc.subfiles.keys
            .filter { it.endsWith(".rm", ignoreCase = true) }
            .sorted()
            .map { it.substringAfterLast('/').removeSuffix(".rm") }
        return rmIds.getOrNull(pageIndex)
    }

    suspend fun updateRemoteMetadataBatch(patches: List<MetadataPatch>): Boolean = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            updateRemoteMetadataBatchLocked(patches)
        }
    }

    private suspend fun updateRemoteMetadataBatchLocked(patches: List<MetadataPatch>): Boolean {
        val validPatches = patches.filter {
            it.docId.isNotBlank() &&
                !it.docId.startsWith(DocumentItem.DEMO_SEED_ID_PREFIX) &&
                (it.visibleName != null || it.pinned != null || it.parent != null)
        }
        if (validPatches.isEmpty()) return true

        val mergedPatches = LinkedHashMap<String, MetadataPatch>()
        for (patch in validPatches) {
            val prev = mergedPatches[patch.docId]
            mergedPatches[patch.docId] = if (prev == null) {
                patch
            } else {
                MetadataPatch(
                    docId = patch.docId,
                    visibleName = patch.visibleName ?: prev.visibleName,
                    pinned = patch.pinned ?: prev.pinned,
                    parent = patch.parent ?: prev.parent
                )
            }
        }

        return try {
            val localRootBeforePush = repository.getLocalRootHash()
            val root = client.getRoot()
            val (rootEntries, rootSchema) = client.getRootIndex(root.hash)
            val rootEntriesById = rootEntries.associateBy { it.docId }.toMutableMap()

            val nowMsLong = System.currentTimeMillis()
            val nowMs = nowMsLong.toString()
            val updatedLocalDocs = mutableListOf<DocumentItem>()
            var anyUpdated = false

            for (patch in mergedPatches.values) {
                val docEntry = rootEntriesById[patch.docId] ?: continue
                val rawDocIndex = getOrFetchBlob(docEntry.hash, "${patch.docId}.docSchema")
                val (subfiles, docSchemaVer) = IndexParser.parseIndex(rawDocIndex)
                val metaEntry = subfiles.firstOrNull { it.docId.endsWith(".metadata") } ?: continue

                val rawMeta = getOrFetchBlob(metaEntry.hash, metaEntry.docId)
                val metaElement = Json.parseToJsonElement(String(rawMeta, StandardCharsets.UTF_8)).jsonObject
                val metaMap = metaElement.toMutableMap()

                patch.visibleName?.let { metaMap["visibleName"] = JsonPrimitive(it) }
                patch.pinned?.let { metaMap["pinned"] = JsonPrimitive(it) }
                patch.parent?.let { metaMap["parent"] = JsonPrimitive(it) }
                metaMap["lastModified"] = JsonPrimitive(nowMs)

                val newMetaBytes = JsonObject(metaMap).toString().toByteArray(StandardCharsets.UTF_8)
                val newMetaHash = IndexParser.computeRootHash(newMetaBytes)
                client.putBlob(newMetaHash, newMetaBytes, metaEntry.docId)
                blobStore.putBlob(newMetaHash, newMetaBytes)

                val updatedDocEntries = subfiles.map { entry ->
                    if (entry.docId == metaEntry.docId) {
                        Entry(
                            hash = newMetaHash,
                            type = entry.type,
                            docId = entry.docId,
                            subfiles = entry.subfiles,
                            size = newMetaBytes.size.toLong()
                        )
                    } else entry
                }

                val (docSchemaBytes, newDocHash) = IndexParser.buildDocSchema(updatedDocEntries, docSchemaVer, patch.docId)
                client.putBlob(newDocHash, docSchemaBytes, "${patch.docId}.docSchema", "text/plain; charset=UTF-8")
                blobStore.putBlob(newDocHash, docSchemaBytes)

                rootEntriesById[patch.docId] = Entry(
                    hash = newDocHash,
                    type = docEntry.type,
                    docId = docEntry.docId,
                    subfiles = updatedDocEntries.size,
                    size = updatedDocEntries.sumOf { it.size }
                )
                anyUpdated = true

                val existingDoc = repository.getDocument(patch.docId)
                if (existingDoc != null) {
                    val updatedSubfiles = existingDoc.subfiles.toMutableMap()
                    updatedSubfiles[metaEntry.docId] = newMetaHash
                    updatedLocalDocs.add(
                        existingDoc.copy(
                            visibleName = patch.visibleName ?: existingDoc.visibleName,
                            pinned = patch.pinned ?: existingDoc.pinned,
                            parent = patch.parent ?: existingDoc.parent,
                            lastModified = nowMsLong,
                            hash = if (existingDoc.hash == docEntry.hash) newDocHash else existingDoc.hash,
                            subfiles = updatedSubfiles
                        )
                    )
                }
            }

            if (!anyUpdated) {
                lastMetadataSyncError = null
                return true
            }

            val updatedRootEntries = rootEntries.map { rootEntriesById[it.docId] ?: it }
            val newRootBytes = IndexParser.formatIndex(updatedRootEntries, rootSchema, ".").toByteArray(StandardCharsets.UTF_8)
            val newRootHash = IndexParser.computeRootHash(newRootBytes)
            client.putBlob(newRootHash, newRootBytes, "root.docSchema", "text/plain; charset=UTF-8")
            blobStore.putBlob(newRootHash, newRootBytes)

            val newGen = client.updateRoot(newRootHash, root.generation, broadcast = true)
            if (updatedLocalDocs.isNotEmpty()) {
                repository.upsertDocuments(updatedLocalDocs)
            }
            if (root.hash == localRootBeforePush) {
                repository.saveRoot(newRootHash, newGen)
            }
            lastMetadataSyncError = null
            true
        } catch (e: Exception) {
            lastMetadataSyncError = "${e::class.simpleName}: ${e.message}"
            false
        }
    }

    suspend fun pushFolderCreation(folder: DocumentItem): Boolean = withContext(Dispatchers.IO) {
        if (folder.isDemoSeed || !folder.isFolder) return@withContext false
        syncMutex.withLock {
            try {
                createRemoteFolderLocked(folder)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun moveRemoteDocuments(moves: List<Pair<String, String>>): Boolean {
        if (moves.isEmpty()) return true
        return updateRemoteMetadataBatch(
            moves.map { (docId, newParent) -> MetadataPatch(docId = docId, parent = newParent) }
        )
    }

    suspend fun renameRemoteDocument(docId: String, newName: String): Boolean {
        val clean = newName.trim()
        if (clean.isEmpty()) return false
        return updateRemoteMetadataBatch(
            listOf(MetadataPatch(docId = docId, visibleName = clean))
        )
    }

    suspend fun pinRemoteDocument(docId: String, pinned: Boolean): Boolean {
        return updateRemoteMetadataBatch(
            listOf(MetadataPatch(docId = docId, pinned = pinned))
        )
    }

    private suspend fun createRemoteFolderLocked(folder: DocumentItem) {
        val localRootBeforePush = repository.getLocalRootHash()
        val root = client.getRoot()
        val (entries, schema) = client.getRootIndex(root.hash)

        val nowMs = folder.lastModified.takeIf { it > 0L }?.toString() ?: System.currentTimeMillis().toString()
        val metaJson = buildJsonObject {
            put("createdTime", JsonPrimitive(nowMs))
            put("lastModified", JsonPrimitive(nowMs))
            put("new", JsonPrimitive(true))
            put("parent", JsonPrimitive(folder.parent))
            put("pinned", JsonPrimitive(folder.pinned))
            put("source", JsonPrimitive(""))
            put("type", JsonPrimitive("CollectionType"))
            put("visibleName", JsonPrimitive(folder.visibleName))
        }.toString()
        val metaBytes = metaJson.toByteArray(StandardCharsets.UTF_8)
        val metaHash = IndexParser.computeRootHash(metaBytes)

        val metaEntry = Entry(
            hash = metaHash,
            type = Entry.FILE_TYPE,
            docId = "${folder.id}.metadata",
            subfiles = 0,
            size = metaBytes.size.toLong()
        )
        val (docSchemaBytes, folderDocHash) = IndexParser.buildDocSchema(listOf(metaEntry), schema, folder.id)

        client.putBlob(metaHash, metaBytes, "${folder.id}.metadata")
        blobStore.putBlob(metaHash, metaBytes)
        client.putBlob(folderDocHash, docSchemaBytes, "${folder.id}.docSchema", "text/plain; charset=UTF-8")
        blobStore.putBlob(folderDocHash, docSchemaBytes)

        val updatedEntries = entries.filterNot { it.docId == folder.id } + Entry(
            hash = folderDocHash,
            type = Entry.DOC_TYPE,
            docId = folder.id,
            subfiles = 1,
            size = metaBytes.size.toLong()
        )
        val newRootBytes = IndexParser.formatIndex(updatedEntries, schema, ".").toByteArray(StandardCharsets.UTF_8)
        val newRootHash = IndexParser.computeRootHash(newRootBytes)
        client.putBlob(newRootHash, newRootBytes, "root.docSchema", "text/plain; charset=UTF-8")
        blobStore.putBlob(newRootHash, newRootBytes)

        val newGen = client.updateRoot(newRootHash, root.generation, broadcast = true)
        repository.upsertDocument(
            folder.copy(
                localOnly = false,
                hash = folderDocHash,
                subfiles = mapOf("${folder.id}.metadata" to metaHash)
            )
        )
        if (root.hash == localRootBeforePush) {
            repository.saveRoot(newRootHash, newGen)
        }
    }

    private suspend fun getOrFetchBlob(hash: String, filename: String): ByteArray {
        if (blobStore.hasBlob(hash)) {
            blobStore.getBlob(hash)?.let { return it }
        }
        val fetched = client.getBlob(hash, filename)
        blobStore.putBlob(hash, fetched)
        return fetched
    }

    companion object {
        const val DEFAULT_QUICK_NOTES_TITLE = "Quick Notes"
        private val QUICK_NOTE_DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
                .withZone(ZoneId.systemDefault())
    }
}
