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
    val pendingNotebookHash: String? = null
) {
    val isDemoSeed: Boolean
        get() = id.startsWith(DEMO_SEED_ID_PREFIX)

    companion object {
        const val DEMO_SEED_ID_PREFIX = "demo_seed_"
    }
}
