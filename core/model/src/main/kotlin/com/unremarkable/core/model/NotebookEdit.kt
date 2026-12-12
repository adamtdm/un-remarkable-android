package com.unremarkable.core.model

import kotlinx.serialization.Serializable

/** Durable operations replayed against the latest tablet revision under the sync lock. */
@Serializable
sealed class NotebookEdit {
    @Serializable
    data class Append(val pageId: String, val lines: List<Line>, val task: Boolean = false) : NotebookEdit()

    @Serializable
    data class Line(val text: String, val style: Int)

    @Serializable
    data class Tick(val text: String) : NotebookEdit()

    @Serializable
    data class Replace(val pageId: String, val before: String?, val after: String) : NotebookEdit()

    @Serializable
    data class Tags(val values: Map<String, Long>) : NotebookEdit()
}
