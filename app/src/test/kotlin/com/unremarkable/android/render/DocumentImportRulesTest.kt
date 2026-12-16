package com.unremarkable.android.render

import com.unremarkable.core.converter.ConverterConfig
import com.unremarkable.core.model.DeviceProfile
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentImportRulesTest {

    @Test
    fun `supportsNoConversion allows PDF and EPUB and rejects Office, images, and CBZ`() {
        assertTrue(DocumentImportRules.supportsNoConversion("paper.pdf"))
        assertTrue(DocumentImportRules.supportsNoConversion("novel.EPUB"))
        assertTrue(DocumentImportRules.supportsNoConversion("Untitled", "application/epub+zip"))

        assertFalse(DocumentImportRules.supportsNoConversion("notes.docx"))
        assertFalse(DocumentImportRules.supportsNoConversion("deck.pptx"))
        assertFalse(DocumentImportRules.supportsNoConversion("comic.cbz"))
        assertFalse(DocumentImportRules.supportsNoConversion("scan.jpg"))
        assertFalse(DocumentImportRules.supportsNoConversion("archive.zip"))
    }

    @Test
    fun `noConversionDisabledReason allows mixed batches containing PDF or EPUB and explains others`() {
        assertNull(DocumentImportRules.noConversionDisabledReason(listOf("novel.epub", "cover.jpg")))
        assertNull(DocumentImportRules.noConversionDisabledReason(listOf("report.pdf")))

        val officeReason = DocumentImportRules.noConversionDisabledReason(listOf("memo.docx", "slides.pptx"))
        assertTrue(officeReason.orEmpty().contains("Office", ignoreCase = true))

        val imageReason = DocumentImportRules.noConversionDisabledReason(listOf("page1.png", "issue1.cbz"))
        assertTrue(imageReason.orEmpty().contains("Images and CBZ", ignoreCase = true))
    }

    @Test
    fun `formatBulkSummary matches expected summary phrasing`() {
        assertEquals(
            "Imported 5 files",
            DocumentImportRules.formatBulkSummary(5, emptyList())
        )
        assertEquals(
            "Imported 5, 1 failed: broken.cbz — Archive corrupt",
            DocumentImportRules.formatBulkSummary(5, listOf("broken.cbz" to "Archive corrupt"))
        )
        assertEquals(
            "Imported 2, 2 failed: a.docx — Companion unreachable (+1 more)",
            DocumentImportRules.formatBulkSummary(
                2,
                listOf("a.docx" to "Companion unreachable", "b.jpg" to "Bad image")
            )
        )
    }

    @Test
    fun `buildImportedDocument sets localOnly, fileType, subfiles, and naming for raw EPUB and converted PDF`() {
        val rawEpub = DocumentImportRules.buildImportedDocument(
            docId = "doc-epub-1",
            rawFileName = "Dune.epub",
            parentId = "folder-sci-fi",
            fileType = "epub",
            hash = "abc123",
            sizeBytes = 2048L,
            pageCount = 12,
            config = ConverterConfig(noConversion = true),
            isOffice = false,
            wasConverted = false,
            nowMs = 1000L
        )
        assertEquals("Dune", rawEpub.visibleName)
        assertEquals("folder-sci-fi", rawEpub.parent)
        assertEquals("epub", rawEpub.fileType)
        assertEquals(mapOf("doc-epub-1.epub" to "abc123"), rawEpub.subfiles)
        assertTrue(rawEpub.localOnly)
        assertEquals(emptyList(), rawEpub.tags)
        assertEquals(emptyList(), rawEpub.pages)

        val convertedPdf = DocumentImportRules.buildImportedDocument(
            docId = "doc-pdf-2",
            rawFileName = "Manga.cbz",
            parentId = "",
            fileType = "pdf",
            hash = "def456",
            sizeBytes = 4096L,
            pageCount = 2,
            config = ConverterConfig(targetProfile = DeviceProfile.RM2),
            isOffice = false,
            wasConverted = true,
            nowMs = 2000L
        )
        assertEquals("Manga (RM2)", convertedPdf.visibleName)
        assertEquals("pdf", convertedPdf.fileType)
        assertEquals(mapOf("doc-pdf-2.pdf" to "def456"), convertedPdf.subfiles)
        assertTrue(convertedPdf.localOnly)
        assertEquals(listOf("Optimized", "rm2"), convertedPdf.tags)
        assertEquals(2, convertedPdf.pages.size)
    }
}
