package com.unremarkable.android.render

import androidx.compose.ui.geometry.Offset
import com.unremarkable.android.ui.components.DrawnStroke
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import com.unremarkable.core.render.Highlight
import com.unremarkable.core.render.PenColor
import com.unremarkable.core.render.ToolType
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DocumentExporterTest {

    @Test
    fun `resolvePdfPageIndex respects redir and inserted blank pages`() {
        val doc = DocumentItem(
            id = "pdf-1",
            visibleName = "Book",
            fileType = "pdf",
            pages = listOf(
                PageRef("p0", redir = 0),
                PageRef("blank-note", redir = -1),
                PageRef("p1", redir = 1)
            )
        )

        assertEquals(0, DocumentExporter.resolvePdfPageIndex(doc, 0))
        assertEquals(-1, DocumentExporter.resolvePdfPageIndex(doc, 1))
        assertEquals(1, DocumentExporter.resolvePdfPageIndex(doc, 2))
        assertEquals(3, DocumentExporter.resolvePdfPageIndex(doc, 3))
    }

    @Test
    fun `resolveRmBlobHash matches pageId and falls back cleanly`() {
        val doc = DocumentItem(
            id = "doc-1",
            visibleName = "Notebook",
            pages = listOf(PageRef("uuid-a", -1), PageRef("uuid-b", -1)),
            subfiles = mapOf(
                "doc-1/uuid-a.rm" to "hash-a",
                "doc-1/uuid-b.rm" to "hash-b"
            )
        )

        assertEquals("hash-a", DocumentExporter.resolveRmBlobHash(doc, 0))
        assertEquals("hash-b", DocumentExporter.resolveRmBlobHash(doc, 1))
    }

    @Test
    fun `strokeScaleFor scales normalized strokes and preserves legacy pixel strokes`() {
        val normalized = DrawnStroke(
            points = listOf(Offset(0.2f, 0.3f), Offset(0.8f, 0.9f)),
            tool = ToolType.FINELINER,
            color = PenColor.BLACK,
            strokeWidth = 3f,
            opacity = 1f
        )
        assertEquals(1404f to 1872f, DocumentExporter.strokeScaleFor(normalized, 1404, 1872))

        val legacy = DrawnStroke(
            points = listOf(Offset(120f, 340f), Offset(450f, 600f)),
            tool = ToolType.FINELINER,
            color = PenColor.BLACK,
            strokeWidth = 3f,
            opacity = 1f
        )
        assertEquals(1f to 1f, DocumentExporter.strokeScaleFor(legacy, 1404, 1872))
    }

    @Test
    fun `formatHighlightsMarkdown groups by page in ascending order and skips blank highlights`() {
        val md = DocumentExporter.formatHighlightsMarkdown(
            documentTitle = "Designing Data-Intensive Applications",
            highlights = listOf(
                12 to Highlight(text = "Line one\nLine two"),
                3 to Highlight(text = "First insight"),
                5 to Highlight(text = "   ")
            )
        )
        assertNotNull(md)
        val expected = """
            # Designing Data-Intensive Applications — Highlights

            ## Page 3

            > First insight


            ## Page 12

            > Line one
            > Line two

        """.trimIndent() + "\n"
        assertEquals(expected, md)
        assertNull(DocumentExporter.formatHighlightsMarkdown("Empty", listOf(1 to Highlight("  "))))
    }

    @Test
    fun `collectFolderDocuments walks nested folders safely, skips trash, and deduplicates zip names`() {
        val rootFolder = DocumentItem(id = "f-root", visibleName = "Courses", isFolder = true)
        val subFolder = DocumentItem(id = "f-sub", visibleName = "Week 1/Intro", parent = "f-root", isFolder = true)
        val cycleFolder = DocumentItem(id = "f-cycle", visibleName = "Loop", parent = "f-sub", isFolder = true)
        val doc1 = DocumentItem(id = "d1", visibleName = "Syllabus", parent = "f-root")
        val doc2 = DocumentItem(id = "d2", visibleName = "Notes", parent = "f-sub")
        val trashed = DocumentItem(id = "d3", visibleName = "Old", parent = "f-root", deleted = true)
        val outside = DocumentItem(id = "d4", visibleName = "Other", parent = "")

        val collected = DocumentExporter.collectFolderDocuments(
            folder = rootFolder,
            allDocuments = listOf(rootFolder, subFolder, cycleFolder, doc1, doc2, trashed, outside)
        )
        assertEquals(listOf("" to "d1", "Week 1Intro" to "d2"), collected.map { it.first to it.second.id })

        val used = mutableSetOf<String>()
        assertEquals("Notes_annotated.pdf", DocumentExporter.uniqueZipEntryName("Notes_annotated.pdf", used))
        assertEquals("Notes_annotated_2.pdf", DocumentExporter.uniqueZipEntryName("Notes_annotated.pdf", used))
        assertEquals("Notes_annotated_3.pdf", DocumentExporter.uniqueZipEntryName("Notes_annotated.pdf", used))
    }
}
