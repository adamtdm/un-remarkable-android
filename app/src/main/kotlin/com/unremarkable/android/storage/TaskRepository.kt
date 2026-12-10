package com.unremarkable.android.storage

import android.content.Context
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.RmBinaryParser
import com.unremarkable.core.render.TypedParagraph
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

@Serializable
enum class TaskMarker {
    CHECKBOX,
    STAR,
    TODO,
    QUICK
}

@Serializable
data class TaskItem(
    val id: String,
    val text: String,
    val completed: Boolean = false,
    val sourceDocId: String? = null,
    val sourceDocName: String = QUICK_TASKS_GROUP_NAME,
    val sourcePageIndex: Int = 0,
    val marker: TaskMarker = TaskMarker.QUICK,
    val fingerprint: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val fromTasksNotebook: Boolean = false,
    val updatedAt: Long = createdAt
) {
    companion object {
        const val QUICK_TASKS_GROUP_NAME = "Quick Tasks"
    }
}

@Serializable
private data class TaskStorePayload(
    val version: Int = 2,
    val tasks: List<TaskItem> = emptyList(),
    val deletedFingerprints: List<String> = emptyList()
)

/**
 * Extracts tasks from the consolidated "Tasks" notebook maintained by the companion web app
 * on the main library page, and falls back to scanning individual synced `.rm` notebooks
 * when no consolidated "Tasks" notebook is present.
 *
 * Text normalization, grammar, and page-free SHA-256 fingerprinting match webapp `task_rules.py`.
 */
object TaskExtractor {

    const val GENERATED_TASK_TAG = "un-remarkable:generated-tasks"

    private val leadingBulletRegex = Regex("""^(?:[-•]\s+)""")
    private val leadingMarkersRegex = Regex(
        """^(?:(?:[-•]\s+|\*\s*|(?:☐|☑)\s*|\[\s*[xX]?\s*\]\s*|(?:TODO|FIXME)\b\s*:\s*|(?:TODO|FIXME)\b\s+))+""",
        RegexOption.IGNORE_CASE
    )
    private val whitespaceRegex = Regex("""\s+""")
    private val starStartRegex = Regex("""^(?:[-•]\s*)?\*\s*(.+)$""")
    private val checkboxRegex = Regex("""^(?:\*\s*)?(?:\[([xX ]?)\]|([☐☑]))\s*(.+)$""")
    private val todoRegex = Regex("""^(?:TODO|FIXME)\b(?:\s*:\s*|\s+)(.+)$""", RegexOption.IGNORE_CASE)
    private val sentenceSplitRegex = Regex("""(?<!\b[a-zA-Z]\.)(?<=\.)(?:\s|$)""")
    private val tasksHeaderLineRegex = Regex("""^.+?\s+-\s+\d+\s+open\s+-\s+page\s+\d+/\d+$""", RegexOption.IGNORE_CASE)

    /**
     * Cleans raw task text to match webapp `task_rules.clean_task_text`:
     * strips Markdown `**`/`__`, strips leading bullet/checkbox/`*`/`TODO:`/`FIXME:` markers,
     * collapses whitespace, and strips trailing `.`.
     */
    fun cleanTaskText(text: String): String {
        var cleaned = text.replace("**", "").replace("__", "").trim()
        cleaned = leadingMarkersRegex.replace(cleaned, "")
        cleaned = whitespaceRegex.replace(cleaned, " ").trim()
        return cleaned.trimEnd('.').trim()
    }

    /**
     * Normalizes task text for identity & deduplication (matches webapp `task_rules.normalize_task_text`).
     */
    fun normalizeTaskText(text: String): String =
        cleanTaskText(text).lowercase(Locale.US)

    fun isConsolidatedTasksNotebook(doc: DocumentItem): Boolean =
        !doc.isFolder && doc.visibleName.trim().equals("Tasks", ignoreCase = true)

    fun isGeneratedTasksNotebook(doc: DocumentItem): Boolean =
        isConsolidatedTasksNotebook(doc) ||
            doc.tags.any { it.equals(GENERATED_TASK_TAG, ignoreCase = true) }

    /**
     * Locates the consolidated "Tasks" notebook on the main page (root folder).
     * Prefers the cloud-synced `.rm` notebook maintained by the web app over any local-only copy.
     */
    fun findMainPageTasksNotebook(documents: List<DocumentItem>): DocumentItem? {
        val candidates = documents.filter { doc ->
            !doc.deleted &&
                !doc.isFolder &&
                doc.parent.isBlank() &&
                doc.visibleName.trim().equals("Tasks", ignoreCase = true)
        }
        if (candidates.isEmpty()) return null
        return candidates.sortedWith(
            compareByDescending<DocumentItem> { !it.localOnly }
                .thenByDescending { it.subfiles.keys.any { k -> k.endsWith(".rm", ignoreCase = true) } }
                .thenByDescending { it.fileType.equals("notebook", ignoreCase = true) || it.fileType.isBlank() }
                .thenByDescending { it.lastModified }
        ).first()
    }

    private fun orderedPageIdsFor(doc: DocumentItem): List<Pair<Int, String>> =
        if (doc.pages.isNotEmpty()) {
            doc.pages.mapIndexed { idx, ref -> idx to ref.pageId }
        } else {
            doc.subfiles.keys
                .filter { it.endsWith(".rm", ignoreCase = true) }
                .sorted()
                .mapIndexed { idx, key -> idx to key.substringAfterLast('/').removeSuffix(".rm") }
        }

    /**
     * Parses tasks from the web-app-generated "Tasks" notebook on the main page.
     * Preserves source notebook / external list group headings (e.g. "Weekly Standup", "Todoist · Inbox",
     * "Captured") and links matching notebooks in [allDocuments] so tapping a group opens the source doc.
     */
    fun extractFromTasksNotebook(
        tasksDoc: DocumentItem,
        allDocuments: List<DocumentItem>,
        blobStore: BlobStore?,
        now: Long = System.currentTimeMillis()
    ): List<TaskItem> {
        if (blobStore == null) return emptyList()

        val docsByLowerName = allDocuments
            .filter { !it.deleted && !it.isFolder && it.id != tasksDoc.id }
            .associateBy { it.visibleName.trim().lowercase(Locale.US) }

        val orderedPageIds = orderedPageIdsFor(tasksDoc)

        val results = mutableListOf<TaskItem>()
        val seenKeys = HashSet<String>()
        var currentGroupName = "Tasks"

        for ((pageIdx, pageId) in orderedPageIds) {
            val rmHash = tasksDoc.subfiles.entries.firstOrNull { (k, _) ->
                k == "$pageId.rm" || k.endsWith("/$pageId.rm") || k.endsWith("$pageId.rm")
            }?.value ?: continue
            if (!blobStore.hasBlob(rmHash)) continue
            val bytes = blobStore.getBlob(rmHash) ?: continue
            val page = try {
                RmBinaryParser.parse(bytes)
            } catch (_: Exception) {
                null
            } ?: continue

            currentGroupName = parseTasksNotebookParagraphs(
                tasksDoc = tasksDoc,
                pageIndex = pageIdx,
                paragraphs = page.typedParagraphs,
                docsByLowerName = docsByLowerName,
                initialGroupName = currentGroupName,
                seenKeys = seenKeys,
                out = results,
                now = now
            )
        }

        return results
    }

    internal fun parseTasksNotebookParagraphs(
        tasksDoc: DocumentItem,
        pageIndex: Int,
        paragraphs: List<TypedParagraph>,
        docsByLowerName: Map<String, DocumentItem>,
        initialGroupName: String = "Tasks",
        seenKeys: MutableSet<String> = HashSet(),
        out: MutableList<TaskItem> = mutableListOf(),
        now: Long = System.currentTimeMillis()
    ): String {
        var currentGroup = initialGroupName

        fun emitTask(rawText: String, completed: Boolean, marker: TaskMarker) {
            val clean = cleanTaskText(rawText)
            if (clean.length < 2) return
            val groupName = currentGroup.ifBlank { "Tasks" }
            val matchedDoc = docsByLowerName[groupName.lowercase(Locale.US)]
            val fpScope = matchedDoc?.id ?: "tasks_notebook:${groupName.trim().lowercase(Locale.US)}"
            val dedupeKey = "$fpScope|${clean.lowercase(Locale.US)}"
            if (!seenKeys.add(dedupeKey)) return
            val fp = fingerprintFor(fpScope, clean)
            out.add(
                TaskItem(
                    id = "task_${fp.take(12)}",
                    text = clean,
                    completed = completed,
                    sourceDocId = matchedDoc?.id,
                    sourceDocName = matchedDoc?.visibleName ?: groupName,
                    sourcePageIndex = if (matchedDoc != null) 0 else pageIndex,
                    marker = marker,
                    fingerprint = fp,
                    createdAt = now,
                    completedAt = if (completed) now else null,
                    fromTasksNotebook = true,
                    updatedAt = now
                )
            )
        }

        for (para in paragraphs) {
            val trimmed = para.text.trim()
            if (trimmed.isEmpty()) continue

            when (para.style) {
                ParagraphStyle.CHECKBOX -> {
                    emitTask(trimmed, completed = false, marker = TaskMarker.CHECKBOX)
                    continue
                }
                ParagraphStyle.CHECKBOX_CHECKED -> {
                    emitTask(trimmed, completed = true, marker = TaskMarker.CHECKBOX)
                    continue
                }
                else -> Unit
            }

            for (rawLine in trimmed.lineSequence()) {
                val strippedMd = rawLine.trim().replace("**", "").replace("__", "")
                val line = leadingBulletRegex.replace(strippedMd, "").trim()
                if (line.isEmpty()) continue
                if (tasksHeaderLineRegex.matches(line)) continue
                if (line.equals("No open tasks.", ignoreCase = true)) continue
                if (line.equals("No open tasks", ignoreCase = true)) continue
                if (line.equals("# ${tasksDoc.visibleName}", ignoreCase = true)) continue

                val cb = checkboxRegex.matchEntire(line)
                if (cb != null) {
                    val isDone = cb.groupValues[1].equals("x", ignoreCase = true) || cb.groupValues[2] == "☑"
                    emitTask(cb.groupValues[3], completed = isDone, marker = TaskMarker.CHECKBOX)
                    continue
                }

                val todo = todoRegex.matchEntire(line)
                if (todo != null) {
                    emitTask(todo.groupValues[1], completed = false, marker = TaskMarker.TODO)
                    continue
                }

                val star = starStartRegex.matchEntire(line)
                if (star != null) {
                    emitTask(extractStarBody(star.groupValues[1]), completed = false, marker = TaskMarker.STAR)
                    continue
                }

                // Non-task line inside the consolidated Tasks notebook is a source group heading
                val heading = line.trimStart('#').trim()
                if (heading.isNotEmpty()) {
                    currentGroup = heading
                }
            }
        }

        return currentGroup
    }

    fun extractFromTypedParagraphs(
        docId: String,
        docName: String,
        pageIndex: Int,
        paragraphs: List<TypedParagraph>,
        now: Long = System.currentTimeMillis()
    ): List<TaskItem> = extractFromTypedParagraphs(
        docId = docId,
        docName = docName,
        pageIndex = pageIndex,
        paragraphs = paragraphs,
        now = now,
        bulletAware = true
    )

    fun extractFromTypedParagraphs(
        docId: String,
        docName: String,
        pageIndex: Int,
        paragraphs: List<TypedParagraph>,
        now: Long,
        bulletAware: Boolean
    ): List<TaskItem> {
        val results = mutableListOf<TaskItem>()
        val seenKeys = HashSet<String>()

        val starLineCount = paragraphs
            .filter { it.style != ParagraphStyle.CHECKBOX && it.style != ParagraphStyle.CHECKBOX_CHECKED }
            .sumOf { para ->
                para.text.lineSequence().count { raw ->
                    val ltrimmed = raw.trimStart()
                    ltrimmed.startsWith("*") && !ltrimmed.startsWith("**")
                }
            }
        val pastedList = bulletAware && starLineCount > 8

        fun emit(rawText: String, completed: Boolean, marker: TaskMarker) {
            val clean = cleanTaskText(rawText)
            if (clean.length < 2) return
            val key = clean.lowercase(Locale.US)
            if (!seenKeys.add(key)) return
            val fp = fingerprintFor(docId, clean)
            results.add(
                TaskItem(
                    id = "task_${fp.take(12)}",
                    text = clean,
                    completed = completed,
                    sourceDocId = docId,
                    sourceDocName = docName,
                    sourcePageIndex = pageIndex,
                    marker = marker,
                    fingerprint = fp,
                    createdAt = now,
                    completedAt = if (completed) now else null,
                    updatedAt = now
                )
            )
        }

        for (para in paragraphs) {
            val trimmed = para.text.trim()
            if (trimmed.isEmpty()) continue

            when (para.style) {
                ParagraphStyle.CHECKBOX -> {
                    emit(trimmed, completed = false, marker = TaskMarker.CHECKBOX)
                    continue
                }
                ParagraphStyle.CHECKBOX_CHECKED -> {
                    emit(trimmed, completed = true, marker = TaskMarker.CHECKBOX)
                    continue
                }
                else -> Unit
            }

            for (rawLine in para.text.lineSequence()) {
                val strippedMd = rawLine.trim().replace("**", "").replace("__", "")
                val line = leadingBulletRegex.replace(strippedMd, "").trim()
                if (line.isEmpty()) continue

                val cb = checkboxRegex.matchEntire(line)
                if (cb != null) {
                    val isDone = cb.groupValues[1].equals("x", ignoreCase = true) || cb.groupValues[2] == "☑"
                    emit(cb.groupValues[3], completed = isDone, marker = TaskMarker.CHECKBOX)
                    continue
                }

                val todo = todoRegex.matchEntire(line)
                if (todo != null) {
                    emit(todo.groupValues[1], completed = false, marker = TaskMarker.TODO)
                    continue
                }

                val indentedStarBullet =
                    bulletAware && rawLine.firstOrNull()?.isWhitespace() == true && line.startsWith("*")
                if (!pastedList && !indentedStarBullet && line.contains('*')) {
                    for (segment in line.split('*').drop(1)) {
                        val body = extractStarBody(segment)
                        if (cleanTaskText(body).isNotEmpty()) {
                            emit(body, completed = false, marker = TaskMarker.STAR)
                        }
                    }
                }
            }
        }

        return results
    }

    /**
     * Scans individual synced `.rm` notebooks for typed tasks (checkboxes, `*` items, `TODO:`/`FIXME:`).
     * Excludes generated task notebooks (consolidated "Tasks" notebook and docs tagged [GENERATED_TASK_TAG]).
     */
    fun extractFromIndividualNotebooks(
        documents: List<DocumentItem>,
        blobStore: BlobStore?,
        now: Long = System.currentTimeMillis()
    ): List<TaskItem> {
        if (blobStore == null) return emptyList()

        val results = mutableListOf<TaskItem>()
        val seenFingerprints = HashSet<String>()

        for (doc in documents) {
            if (doc.deleted || doc.isFolder || isGeneratedTasksNotebook(doc)) continue
            val orderedPageIds = orderedPageIdsFor(doc)
            if (orderedPageIds.isEmpty()) continue

            for ((pageIdx, pageId) in orderedPageIds) {
                val rmHash = doc.subfiles.entries.firstOrNull { (k, _) ->
                    k == "$pageId.rm" || k.endsWith("/$pageId.rm") || k.endsWith("$pageId.rm")
                }?.value ?: continue
                if (!blobStore.hasBlob(rmHash)) continue
                val bytes = blobStore.getBlob(rmHash) ?: continue
                val page = try {
                    RmBinaryParser.parse(bytes)
                } catch (_: Exception) {
                    null
                } ?: continue

                if (page.typedParagraphs.isEmpty()) continue
                val extracted = extractFromTypedParagraphs(
                    docId = doc.id,
                    docName = doc.visibleName,
                    pageIndex = pageIdx,
                    paragraphs = page.typedParagraphs,
                    now = now
                )
                for (task in extracted) {
                    if (seenFingerprints.add(task.fingerprint)) {
                        results.add(task)
                    }
                }
            }
        }

        return results
    }

    /**
     * Extracts tasks using the consolidated cloud "Tasks" notebook when available,
     * falling back to scanning individual synced `.rm` notebooks when no consolidated "Tasks" notebook is present.
     */
    fun extractFromDocuments(
        documents: List<DocumentItem>,
        blobStore: BlobStore?,
        now: Long = System.currentTimeMillis()
    ): List<TaskItem> = extractFromDocuments(
        documents = documents,
        blobStore = blobStore,
        now = now,
        preferTasksNotebook = true
    )

    /**
     * Extracts tasks using the consolidated cloud "Tasks" notebook when available (and [preferTasksNotebook] is true),
     * falling back to scanning individual synced `.rm` notebooks when no consolidated "Tasks" notebook is present
     * or when [preferTasksNotebook] is false.
     */
    fun extractFromDocuments(
        documents: List<DocumentItem>,
        blobStore: BlobStore?,
        now: Long,
        preferTasksNotebook: Boolean
    ): List<TaskItem> {
        if (blobStore == null) return emptyList()
        if (preferTasksNotebook) {
            val tasksNotebook = findMainPageTasksNotebook(documents)
            if (tasksNotebook != null) {
                return extractFromTasksNotebook(tasksNotebook, documents, blobStore, now)
            }
        }
        return extractFromIndividualNotebooks(documents, blobStore, now)
    }

    private fun extractStarBody(segment: String): String {
        val trimmed = segment.trim()
        if (trimmed.isEmpty()) return ""
        return sentenceSplitRegex.split(trimmed, limit = 2).first().trim()
    }

    /**
     * Page-free task identity matching webapp `task_rules.source_fingerprint(doc_id, text)`:
     * `SHA-256("$docId:${normalizeTaskText(text)}")`.
     */
    fun fingerprintFor(docId: String, text: String): String {
        val payload = "$docId:${normalizeTaskText(text)}"
        return MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    internal fun fingerprintFor(docId: String, @Suppress("UNUSED_PARAMETER") pageIndex: Int, cleanText: String): String =
        fingerprintFor(docId, cleanText)
}

class TaskRepository(
    private val taskFile: File
) {
    constructor(context: Context) : this(File(context.filesDir, "tasks.json"))

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val tasksById = LinkedHashMap<String, TaskItem>()
    private val deletedFingerprints: MutableSet<String> = LinkedHashSet()

    init {
        synchronized(lock) {
            loadFromDisk()
        }
    }

    private fun canonicalFingerprintFor(item: TaskItem, textOverride: String = item.text): String {
        val docScope = when {
            !item.sourceDocId.isNullOrBlank() -> item.sourceDocId
            item.fromTasksNotebook -> "tasks_notebook:${item.sourceDocName.trim().lowercase(Locale.US)}"
            else -> "quick"
        }
        return TaskExtractor.fingerprintFor(docScope, textOverride)
    }

    private fun fingerprintsForItem(item: TaskItem): Set<String> {
        val result = LinkedHashSet<String>(2)
        if (item.fingerprint.isNotEmpty()) {
            result.add(item.fingerprint)
        }
        val canonical = canonicalFingerprintFor(item)
        if (canonical.isNotEmpty()) {
            result.add(canonical)
        }
        return result
    }

    private fun loadFromDisk() {
        if (!taskFile.exists() || taskFile.length() == 0L) return
        try {
            val raw = taskFile.readText(StandardCharsets.UTF_8).trim()
            if (raw.isEmpty()) return
            if (raw.startsWith("[")) {
                // Backward-compatible load for legacy JSON array of TaskItem
                val list = json.decodeFromString<List<TaskItem>>(raw)
                tasksById.clear()
                deletedFingerprints.clear()
                for (item in list) {
                    tasksById[item.id] = item
                }
            } else {
                val payload = json.decodeFromString<TaskStorePayload>(raw)
                tasksById.clear()
                deletedFingerprints.clear()
                for (item in payload.tasks) {
                    tasksById[item.id] = item
                }
                deletedFingerprints.addAll(payload.deletedFingerprints.filter { it.isNotBlank() })
            }
        } catch (_: Exception) {
            // Preserve in-memory state if file is unreadable
        }
    }

    private fun persistToDisk() {
        val parent = taskFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent ?: File("."), "${taskFile.name}.tmp")
        try {
            val snapshot = synchronized(lock) {
                TaskStorePayload(
                    version = 2,
                    tasks = tasksById.values.toList(),
                    deletedFingerprints = deletedFingerprints.toList()
                )
            }
            tmpFile.writeText(json.encodeToString(snapshot), StandardCharsets.UTF_8)
            try {
                Files.move(
                    tmpFile.toPath(),
                    taskFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Exception) {
                Files.move(tmpFile.toPath(), taskFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: Exception) {
            // Ignore transient disk write failures
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }
    }

    fun getAllTasks(): List<TaskItem> = synchronized(lock) {
        tasksById.values.sortedWith(
            compareBy<TaskItem> { it.completed }
                .thenByDescending { it.completedAt ?: it.createdAt }
        )
    }

    fun getDeletedFingerprints(): Set<String> = synchronized(lock) {
        deletedFingerprints.toSet()
    }

    fun addQuickTask(
        text: String,
        sourceDocId: String? = null,
        sourceDocName: String = TaskItem.QUICK_TASKS_GROUP_NAME,
        sourcePageIndex: Int = 0
    ): TaskItem {
        val clean = text.trim()
        require(clean.isNotEmpty()) { "Task text must not be blank" }
        val now = System.currentTimeMillis()
        val id = "task_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val stableFp = TaskExtractor.fingerprintFor(sourceDocId ?: "quick", clean)
        val item = TaskItem(
            id = id,
            text = clean,
            completed = false,
            sourceDocId = sourceDocId,
            sourceDocName = sourceDocName,
            sourcePageIndex = sourcePageIndex,
            marker = TaskMarker.QUICK,
            fingerprint = stableFp,
            createdAt = now,
            updatedAt = now
        )
        synchronized(lock) {
            deletedFingerprints.remove(stableFp)
            if (sourceDocId == null) {
                deletedFingerprints.remove(
                    TaskExtractor.fingerprintFor("tasks_notebook:${sourceDocName.trim().lowercase(Locale.US)}", clean)
                )
                deletedFingerprints.remove(TaskExtractor.fingerprintFor("tasks_notebook:captured", clean))
                deletedFingerprints.remove(TaskExtractor.fingerprintFor("tasks_notebook:quick capture", clean))
                deletedFingerprints.remove(TaskExtractor.fingerprintFor("tasks_notebook:tasks", clean))
            }
            tasksById[item.id] = item
            persistToDisk()
        }
        return item
    }

    fun editTask(taskId: String, newText: String): TaskItem? = synchronized(lock) {
        val existing = tasksById[taskId] ?: return null
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        val newFp = canonicalFingerprintFor(existing, trimmed)
        val updated = existing.copy(
            text = trimmed,
            fingerprint = newFp,
            updatedAt = now
        )
        deletedFingerprints.remove(newFp)
        tasksById[taskId] = updated
        persistToDisk()
        updated
    }

    fun setTaskCompleted(id: String, completed: Boolean): TaskItem? = synchronized(lock) {
        val existing = tasksById[id] ?: return null
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            completed = completed,
            completedAt = if (completed) now else null,
            updatedAt = now
        )
        tasksById[id] = updated
        persistToDisk()
        updated
    }

    fun deleteTask(id: String): TaskItem? = synchronized(lock) {
        val removed = tasksById.remove(id) ?: return null
        deletedFingerprints.addAll(fingerprintsForItem(removed))
        persistToDisk()
        removed
    }

    fun restoreTask(item: TaskItem) = synchronized(lock) {
        deletedFingerprints.removeAll(fingerprintsForItem(item))
        tasksById[item.id] = item
        persistToDisk()
    }

    fun markAllOpenCompleted(): List<TaskItem> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val previouslyOpen = tasksById.values.filter { !it.completed }
        if (previouslyOpen.isEmpty()) return emptyList()
        for (item in previouslyOpen) {
            tasksById[item.id] = item.copy(completed = true, completedAt = now, updatedAt = now)
        }
        persistToDisk()
        previouslyOpen
    }

    fun restoreTasks(items: List<TaskItem>) = synchronized(lock) {
        if (items.isEmpty()) return
        for (item in items) {
            deletedFingerprints.removeAll(fingerprintsForItem(item))
            tasksById[item.id] = item
        }
        persistToDisk()
    }

    fun removeTasksMatching(predicate: (TaskItem) -> Boolean): Int = synchronized(lock) {
        val toRemove = tasksById.values.filter(predicate).map { it.id }
        if (toRemove.isEmpty()) return 0
        for (id in toRemove) {
            tasksById.remove(id)
        }
        persistToDisk()
        toRemove.size
    }

    private fun buildFingerprintIndex(): MutableMap<String, TaskItem> {
        val byFingerprint = HashMap<String, TaskItem>()
        for (item in tasksById.values) {
            for (fp in fingerprintsForItem(item)) {
                byFingerprint.putIfAbsent(fp, item)
            }
        }
        return byFingerprint
    }

    /**
     * Merges scanned notebook tasks by page-free fingerprint.
     * - Never resurrects tasks recorded in [deletedFingerprints].
     * - Preserves existing user completion state unless the notebook itself explicitly checked the box.
     * - Updates `sourcePageIndex` in place if a task reflowed across pages.
     * Returns the number of newly added tasks.
     */
    fun upsertExtractedTasks(extracted: List<TaskItem>): Int = synchronized(lock) {
        if (extracted.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val byFingerprint = buildFingerprintIndex()

        var addedCount = 0
        for (candidate in extracted) {
            val candidateFps = fingerprintsForItem(candidate)
            if (candidateFps.any { it in deletedFingerprints }) continue

            val existing = candidateFps.firstNotNullOfOrNull { byFingerprint[it] }
            if (existing != null) {
                val updated = existing.copy(
                    text = candidate.text,
                    sourceDocName = candidate.sourceDocName,
                    sourcePageIndex = candidate.sourcePageIndex,
                    fingerprint = candidate.fingerprint.ifBlank { existing.fingerprint },
                    completed = existing.completed || candidate.completed,
                    completedAt = existing.completedAt ?: candidate.completedAt,
                    updatedAt = if (
                        existing.text != candidate.text ||
                        existing.sourcePageIndex != candidate.sourcePageIndex ||
                        existing.completed != (existing.completed || candidate.completed)
                    ) now else existing.updatedAt
                )
                tasksById[existing.id] = updated
                for (fp in fingerprintsForItem(updated)) {
                    byFingerprint[fp] = updated
                }
            } else {
                tasksById[candidate.id] = candidate
                for (fp in candidateFps) {
                    byFingerprint[fp] = candidate
                }
                addedCount++
            }
        }
        persistToDisk()
        addedCount
    }

    /**
     * Reconciles tasks against the authoritative list parsed from the web app's "Tasks" notebook
     * on the main page.
     * - Never resurrects tasks recorded in [deletedFingerprints].
     * - Adds any new tasks found in the "Tasks" notebook.
     * - Updates group / completion status for existing synced tasks.
     * - Marks previously synced open tasks that disappeared from the "Tasks" notebook as completed.
     * - Preserves user-created local Quick Tasks (`fromTasksNotebook == false`).
     *
     * Returns `(addedCount, completedCount)`.
     */
    fun reconcileTasksFromNotebook(extracted: List<TaskItem>): Pair<Int, Int> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val byFingerprint = buildFingerprintIndex()
        val byNormalizedText = tasksById.values
            .groupBy { TaskExtractor.normalizeTaskText(it.text) }

        val activeSyncedIds = HashSet<String>()
        var addedCount = 0

        for (candidate in extracted) {
            val candidateFps = fingerprintsForItem(candidate)
            if (candidateFps.any { it in deletedFingerprints }) continue

            val normalizedText = TaskExtractor.normalizeTaskText(candidate.text)
            val textMatches = byNormalizedText[normalizedText].orEmpty()
            val existing = candidateFps.firstNotNullOfOrNull { byFingerprint[it] }
                ?: textMatches.firstOrNull { it.fromTasksNotebook }
                ?: textMatches.firstOrNull { it.sourceDocId != null && it.sourceDocId == candidate.sourceDocId }
                ?: textMatches.firstOrNull()

            if (existing != null) {
                // Preserve local completions: Android does not write [x] back to the cloud "Tasks"
                // notebook, so stale [ ] lines in the notebook must never reopen tasks already done.
                val mergedCompleted = existing.completed || candidate.completed
                val updated = existing.copy(
                    text = candidate.text,
                    sourceDocId = candidate.sourceDocId,
                    sourceDocName = candidate.sourceDocName,
                    sourcePageIndex = candidate.sourcePageIndex,
                    marker = candidate.marker,
                    fingerprint = candidate.fingerprint.ifBlank { existing.fingerprint },
                    completed = mergedCompleted,
                    completedAt = if (mergedCompleted) existing.completedAt ?: candidate.completedAt ?: now else null,
                    fromTasksNotebook = true,
                    updatedAt = if (
                        existing.text != candidate.text ||
                        existing.completed != mergedCompleted ||
                        existing.sourceDocName != candidate.sourceDocName ||
                        existing.sourcePageIndex != candidate.sourcePageIndex
                    ) now else existing.updatedAt
                )
                tasksById[existing.id] = updated
                activeSyncedIds.add(existing.id)
                for (fp in fingerprintsForItem(updated)) {
                    byFingerprint[fp] = updated
                }
            } else {
                val inserted = candidate.copy(fromTasksNotebook = true)
                tasksById[inserted.id] = inserted
                activeSyncedIds.add(inserted.id)
                for (fp in fingerprintsForItem(inserted)) {
                    byFingerprint[fp] = inserted
                }
                addedCount++
            }
        }

        // Any previously imported open task that is no longer listed in the "Tasks" notebook was completed/removed in the web app.
        var completedCount = 0
        for ((id, item) in tasksById.entries.toList()) {
            if (item.fromTasksNotebook && !item.completed && id !in activeSyncedIds) {
                tasksById[id] = item.copy(completed = true, completedAt = now, updatedAt = now)
                completedCount++
            }
        }

        persistToDisk()
        addedCount to completedCount
    }

    fun clearAll() = synchronized(lock) {
        tasksById.clear()
        deletedFingerprints.clear()
        if (taskFile.exists()) {
            taskFile.delete()
        }
    }
}
