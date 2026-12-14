package com.unremarkable.core.model

import kotlinx.serialization.Serializable

@Serializable
data class PageRef(
    val pageId: String,
    val redir: Int = -1
)

@Serializable
data class DocumentItem(
    val id: String,
    val visibleName: String,
    val parent: String = "",
    val isFolder: Boolean = false,
    val pageCount: Int = 0,
    val pinned: Boolean = false,
    val deleted: Boolean = false,
    val lastModified: Long = 0L,
    val tags: List<String> = emptyList(),
    val hash: String = "",
    val fileType: String = "",
    val subfiles: Map<String, String> = emptyMap(),
    val pages: List<PageRef> = emptyList(),
    val localOnly: Boolean = false,
    val lastOpenedPage: Int = 0,
    val authoredHere: Boolean = false,
    val notebookEdits: List<NotebookEdit> = emptyList(),
    val pendingNotebookHash: String? = null,
    val sizeBytes: Long = 0L
) {
    val isDemoSeed: Boolean
        get() = id.startsWith(DEMO_SEED_ID_PREFIX)

    /**
     * Same threshold rule as the container (`store/db.py`): non-folder files >30 MB,
     * EPUBs >15 MB, or documents >150 pages benefit from reMarkable optimization.
     */
    fun needsOptimization(cachedSizeBytes: Long = 0L): Boolean {
        if (isFolder) return false
        val effectiveSize = maxOf(sizeBytes, cachedSizeBytes)
        val effectivePages = maxOf(pages.size, pageCount)
        return effectiveSize > OPTIMIZE_SIZE_THRESHOLD_BYTES ||
            (fileType.equals("epub", ignoreCase = true) && effectiveSize > OPTIMIZE_EPUB_SIZE_THRESHOLD_BYTES) ||
            effectivePages > OPTIMIZE_PAGE_COUNT_THRESHOLD
    }

    companion object {
        const val DEMO_SEED_ID_PREFIX = "demo_seed_"
        const val OPTIMIZE_SIZE_THRESHOLD_BYTES = 30L * 1024L * 1024L
        const val OPTIMIZE_EPUB_SIZE_THRESHOLD_BYTES = 15L * 1024L * 1024L
        const val OPTIMIZE_PAGE_COUNT_THRESHOLD = 150
    }
}
