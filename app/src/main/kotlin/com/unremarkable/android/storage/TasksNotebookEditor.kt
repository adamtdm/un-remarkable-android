package com.unremarkable.android.storage

import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.cloud.SyncEngine
import com.unremarkable.core.cloud.TypedNotebook
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.SyncRepository
import com.unremarkable.core.model.TaskText
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.RmBinaryParser
import com.unremarkable.core.render.RmWriter
import com.unremarkable.core.render.TypedParagraph
import com.unremarkable.core.render.TypedTextMarkdown

/**
 * Cloud-bus offline fallback editor for the generated Tasks notebook (tagged
 * `un-remarkable:generated-tasks`).
 *
 * Strictly adheres to `docs/TASKS.md` (N-5, N-6, B-10) and `docs/COMPANION_API.md` section 6:
 * - Only edits a notebook explicitly tagged `un-remarkable:generated-tasks`.
 * - [tick] ONLY changes matching unchecked `[ ]` lines (or `CHECKBOX` paragraphs) to `[x]`
 *   (or `CHECKBOX_CHECKED`) in place without altering CRDT item IDs or rewriting other content.
 *   Never reopens `[x]` lines.
 * - [append] ONLY appends new `[ ] <text>` lines using CRDT-safe append (preserving existing
 *   text item IDs and anchored handwriting).
 */
class TasksNotebookEditor(
    private val syncEngine: SyncEngine,
    private val repository: SyncRepository,
    @Suppress("UNUSED_PARAMETER") private val blobStore: BlobStore
) {

    /**
     * Marks a matching open task as checked (`[ ]` -> `[x]`) in the generated Tasks notebook.
     * Returns `true` if the generated Tasks notebook existed and an unchecked match was ticked
     * (or queued durably when the page blob isn't cached locally yet).
     */
    suspend fun tick(taskText: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val targetNorm = TaskText.normalizeTaskText(taskText)
        if (targetNorm.isEmpty()) return false
        val doc = findGeneratedTasksNotebook(repository.getAllDocuments()) ?: return false
        return syncEngine.tickTaskInNotebook(doc.id, taskText, nowMs)
    }

    /**
     * Appends a new unchecked task line (`[ ] <text>`) to the end of the generated Tasks notebook.
     * Uses CRDT-safe append so existing text item IDs and handwriting stay intact.
     * Returns `true` if the generated Tasks notebook existed and the line was appended.
     */
    suspend fun append(text: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = sanitizeNewTaskLine(text)
        if (clean.isEmpty()) return false
        val doc = findGeneratedTasksNotebook(repository.getAllDocuments()) ?: return false
        return syncEngine.appendTaskToNotebook(doc.id, "[ ] $clean", nowMs)
    }

    companion object {
        private val leadingCheckboxPrefixRegex = Regex("""^(?:[-*+•]\s+)?(?:\[\s*[xX ]?\s*\]|☐|☑)\s*""")

        /**
         * Finds the active native notebook tagged `un-remarkable:generated-tasks`.
         * Never matches untagged user notebooks.
         */
        fun findGeneratedTasksNotebook(documents: List<DocumentItem>): DocumentItem? {
            return documents
                .filter { doc ->
                    !doc.deleted &&
                        !doc.isFolder &&
                        doc.parent != "trash" &&
                        TypedNotebook.isNativeNotebook(doc) &&
                        doc.tags.any { it.equals(TaskText.GENERATED_TAG, ignoreCase = true) }
                }
                .sortedWith(
                    compareBy<DocumentItem> { it.parent.isNotEmpty() }
                        .thenBy { it.localOnly }
                        .thenByDescending { it.lastModified }
                )
                .firstOrNull()
        }

        /**
         * Pure `.rm` page transformation: ticks the first matching unchecked task in place
         * (`[ ]` -> `[x]` or `ParagraphStyle.CHECKBOX` -> `CHECKBOX_CHECKED`).
         * Returns `null` if no unchecked match exists (including when already `[x]`), never reopening
         * or rewriting unrelated content.
         */
        fun tickInPageBytes(existingBytes: ByteArray, taskText: String): ByteArray? {
            val targetNorm = TaskText.normalizeTaskText(taskText)
            if (targetNorm.isEmpty()) return null
            return RmWriter.tickCheckbox(existingBytes) { candidate ->
                TaskText.normalizeTaskText(candidate) == targetNorm
            }
        }

        /**
         * Pure `.rm` page transformation: appends `[ ] <clean>` using CRDT-safe [RmWriter.appendingText],
         * preserving every existing text item's ID and all other content untouched.
         */
        fun appendToPageBytes(existingBytes: ByteArray?, taskText: String): ByteArray? {
            val clean = sanitizeNewTaskLine(taskText)
            if (clean.isEmpty()) return null
            val newPara = TypedParagraph("[ ] $clean", ParagraphStyle.PLAIN)
            if (existingBytes == null) {
                return RmWriter.page(paragraphs = listOf(newPara))
            }
            return RmWriter.appendingText(existingBytes, listOf(newPara)) ?: run {
                val existing = RmBinaryParser.parse(existingBytes)
                    ?.let { TypedTextMarkdown.paragraphsFromPage(it) }
                    .orEmpty()
                RmWriter.replacingText(existingBytes, existing + newPara)
            }
        }

        private fun sanitizeNewTaskLine(text: String): String {
            val singleLine = text.replace("\r\n", "\n").replace("\n", " ").trim()
            return leadingCheckboxPrefixRegex.replace(singleLine, "").trim()
        }
    }
}
