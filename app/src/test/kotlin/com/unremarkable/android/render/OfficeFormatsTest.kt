package com.unremarkable.android.render

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OfficeFormatsTest {
    @Test
    fun `recognises Office extensions case-insensitively and nothing else`() {
        listOf("Plan.docx", "OLD.DOC", "deck.pptx", "budget.xlsx", "notes.odt", "letter.rtf").forEach {
            assertTrue(OfficeFormats.isOffice(it), it)
        }
        listOf("book.pdf", "novel.epub", "docx", "photo.jpg", "").forEach {
            assertFalse(OfficeFormats.isOffice(it), it)
        }
    }
}
