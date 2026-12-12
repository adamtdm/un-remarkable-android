package com.unremarkable.core.cloud

import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.Entry
import com.unremarkable.core.model.NotebookEdit
import com.unremarkable.core.model.SyncRepository
import com.unremarkable.core.model.TaskText
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.RmWriter
import com.unremarkable.core.render.TypedParagraph
import kotlinx.coroutines.CancellationException

/** All calls run under SyncEngine's mutex. The document record and its pending edits persist together. */
internal class NotebookStore(
    private val client: RMCloudClient,
    private val blobs: BlobStore,
    private val repository: SyncRepository,
    private val readDocument: suspend (String, String) -> DocumentItem,
    private val readBlob: suspend (String, String) -> ByteArray
) {
    var lastError: String? = null
        private set

    fun store(bytes: ByteArray): String =
        IndexParser.computeRootHash(bytes).also { blobs.putBlob(it, bytes) }

    suspend fun save(doc: DocumentItem): DocumentItem {
        repository.upsertDocument(doc)
        return try {
            push(doc)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e.message
            repository.getDocument(doc.id) ?: doc
        }
    }

    suspend fun edit(doc: DocumentItem, change: NotebookEdit, now: Long): DocumentItem? {
        require(TypedNotebook.isNativeNotebook(doc))
        val creating = doc.localOnly && doc.notebookEdits.isEmpty()
        val preview = try {
            applyEdit(doc, change, online = false) ?: return null
        } catch (_: UncachedPage) {
            // Queue the intent, never substitute an empty page for a missing blob.
            check(!creating)
            doc
        }
        return save(preview.copy(
            lastModified = now, localOnly = true,
            notebookEdits = if (creating) emptyList() else doc.notebookEdits + change,
            pendingNotebookHash = null
        ))
    }

    private class UncachedPage : Exception()

    private suspend fun applyEdit(doc: DocumentItem, edit: NotebookEdit, online: Boolean): DocumentItem? {
        val files = doc.subfiles.toMutableMap()
        suspend fun bytes(key: String): ByteArray? {
            val hash = files[key] ?: return null
            return if (online) readBlob(hash, key) else blobs.getBlob(hash) ?: throw UncachedPage()
        }
        fun pageKey(id: String): String {
            require(doc.pages.any { it.pageId == id }) { "Notebook page was removed" }
            return files.keys.firstOrNull { it == "$id.rm" || it.endsWith("/$id.rm") } ?: "${doc.id}/$id.rm"
        }
        fun requireTasks() = require(doc.tags.any { it.equals(TaskText.GENERATED_TAG, ignoreCase = true) }) {
            "Tasks tag was removed"
        }
        when (edit) {
            is NotebookEdit.Tick -> {
                requireTasks()
                for (page in doc.pages) {
                    val key = pageKey(page.pageId)
                    val old = bytes(key) ?: continue
                    val ticked = RmWriter.tickCheckbox(old) { TaskText.normalizeTaskText(it) == edit.text } ?: continue
                    return doc.copy(subfiles = files + (key to store(ticked)))
                }
                return null
            }
            is NotebookEdit.Append -> {
                if (edit.task) requireTasks()
                else require(doc.tags.none { it.equals(TaskText.GENERATED_TAG, ignoreCase = true) })
                val targetPageId = if (edit.task) doc.pages.lastOrNull()?.pageId ?: edit.pageId else edit.pageId
                val key = pageKey(targetPageId)
                val lines = edit.lines.map { TypedParagraph(it.text, ParagraphStyle.fromCode(it.style)) }
                val old = bytes(key)
                val updated = if (old == null) RmWriter.page(lines) else
                    requireNotNull(RmWriter.appendingText(old, lines)) { "Cannot safely append to this page" }
                files[key] = store(updated)
            }
            is NotebookEdit.Replace -> {
                require(TypedNotebook.canReplaceText(doc))
                val key = pageKey(edit.pageId)
                check(files[key] == edit.before || files[key] == edit.after) {
                    "Page changed on the tablet. Your edit is saved locally."
                }
                files[key] = edit.after
            }
            is NotebookEdit.Tags -> {
                require(TypedNotebook.isNativeNotebook(doc))
                val key = files.keys.firstOrNull { it.endsWith(".content") } ?: "${doc.id}.content"
                val existingContent = bytes(key)
                val tags = edit.values.map { TypedNotebook.ContentTag(it.key, it.value) }
                val updatedContent = if (existingContent != null) {
                    TypedNotebook.setTagsInContent(existingContent, tags)
                } else {
                    TypedNotebook.buildContentJson(doc.pages.map { it.pageId }, 0, tags)
                }
                files[key] = store(updatedContent)
                return doc.copy(subfiles = files, tags = edit.values.keys.toList())
            }
        }
        return doc.copy(subfiles = files)
    }

    suspend fun push(local: DocumentItem): DocumentItem {
        check(TypedNotebook.isNativeNotebook(local))
        check(repository.getDocument(local.parent)?.localOnly != true) { "Waiting for the parent folder" }
        val root = client.getRoot()
        val (entries, schema) = client.getRootIndex(root.hash)
        val remote = entries.singleOrNull { it.docId == local.id }
        fun finish(doc: DocumentItem): DocumentItem {
            lastError = null
            return doc.copy(localOnly = false, notebookEdits = emptyList(), pendingNotebookHash = null)
                .also(repository::upsertDocument)
        }

        val previous = mutableMapOf<String, Entry>()
        var docSchema = schema
        var target = local
        if (remote != null) {
            val latest = readDocument(local.id, remote.hash)
            // A lost updateRoot response can leave an already-committed edit queued.
            if (remote.hash == local.pendingNotebookHash || latest.subfiles == local.subfiles && local.notebookEdits.isEmpty()) {
                return finish(latest)
            }
            check(local.notebookEdits.isNotEmpty()) { "Notebook ID already exists" }
            check(TypedNotebook.isNativeNotebook(latest)) { "Notebook removed or moved to trash" }
            val (oldFiles, version) = IndexParser.parseIndex(readBlob(remote.hash, "${local.id}.docSchema"))
            docSchema = version
            previous.putAll(oldFiles.associateBy { it.docId })
            target = latest
            for (edit in local.notebookEdits) {
                target = applyEdit(target, edit, online = true) ?: target
            }
            if (target.subfiles == latest.subfiles) return finish(latest)
        } else {
            check(local.notebookEdits.isEmpty() && local.authoredHere) { "Notebook no longer in cloud" }
        }

        val metaKey = target.subfiles.keys.firstOrNull { it.endsWith(".metadata") } ?: "${local.id}.metadata"
        val meta = target.subfiles[metaKey]?.let { readBlob(it, metaKey) }
            ?: TypedNotebook.buildMetadataJson(target.visibleName, target.parent, local.lastModified, target.pinned)
        val touched = TypedNotebook.touchMetadata(meta, local.lastModified)
        target = target.copy(lastModified = local.lastModified, subfiles = target.subfiles + (metaKey to store(touched)))
        val files = target.subfiles.map { (key, hash) ->
            previous[key]?.takeIf { it.hash == hash } ?: run {
                val data = checkNotNull(blobs.getBlob(hash)) { "Missing local file $key" }
                client.putBlob(hash, data, key)
                Entry(hash, Entry.FILE_TYPE, key, 0, data.size.toLong())
            }
        }
        val (index, hash) = IndexParser.buildDocSchema(files, docSchema, local.id)
        client.putBlob(hash, index, "${local.id}.docSchema", "text/plain; charset=UTF-8")
        blobs.putBlob(hash, index)
        val entry = Entry(hash, Entry.DOC_TYPE, local.id, files.size, files.sumOf { it.size })
        val updated = entries.filterNot { it.docId == local.id } + entry
        val rootBytes = IndexParser.formatIndex(updated, schema, ".").toByteArray()
        val newRoot = store(rootBytes)
        client.putBlob(newRoot, rootBytes, "root.docSchema", "text/plain; charset=UTF-8")
        repository.upsertDocument(local.copy(pendingNotebookHash = hash))
        val generation = client.updateRoot(newRoot, root.generation, broadcast = true)
        val synced = finish(target.copy(hash = hash))
        if (root.hash == repository.getLocalRootHash()) repository.saveRoot(newRoot, generation)
        return synced
    }
}
