package com.unremarkable.android.storage

import com.unremarkable.core.cloud.AuthManager
import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.cloud.InMemoryTokenStorage
import com.unremarkable.core.cloud.RMCloudClient
import com.unremarkable.core.cloud.SyncEngine
import com.unremarkable.core.cloud.TypedNotebook
import com.unremarkable.core.model.AuthTokens
import com.unremarkable.core.model.InMemorySyncRepository
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.RmBinaryParser
import com.unremarkable.core.render.RmWriter
import com.unremarkable.core.render.TypedParagraph
import kotlinx.coroutines.runBlocking
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TasksNotebookEditorTest {

    @Test
    fun `N-5 tick changes only matching unchecked plain or checkbox line to checked and preserves other lines`() {
        val pageBytes = RmWriter.page(
            paragraphs = listOf(
                TypedParagraph("Tasks - 2 open - page 1/1", ParagraphStyle.PLAIN),
                TypedParagraph("Captured", ParagraphStyle.BOLD),
                TypedParagraph("[ ] Buy milk", ParagraphStyle.PLAIN),
                TypedParagraph("[x] Already done", ParagraphStyle.PLAIN),
                TypedParagraph("Call dentist", ParagraphStyle.CHECKBOX),
                TypedParagraph("Keep this note", ParagraphStyle.PLAIN)
            )
        )

        // Tick plain "[ ] Buy milk" -> "[x] Buy milk"
        val tickedPlain = assertNotNull(TasksNotebookEditor.tickInPageBytes(pageBytes, "buy milk."))
        val parsed1 = assertNotNull(RmBinaryParser.parse(tickedPlain))
        assertEquals(
            listOf(
                TypedParagraph("Tasks - 2 open - page 1/1", ParagraphStyle.PLAIN),
                TypedParagraph("Captured", ParagraphStyle.BOLD),
                TypedParagraph("[x] Buy milk", ParagraphStyle.PLAIN),
                TypedParagraph("[x] Already done", ParagraphStyle.PLAIN),
                TypedParagraph("Call dentist", ParagraphStyle.CHECKBOX),
                TypedParagraph("Keep this note", ParagraphStyle.PLAIN)
            ),
            parsed1.typedParagraphs
        )

        // Tick styled CHECKBOX "Call dentist" -> CHECKBOX_CHECKED
        val tickedStyled = assertNotNull(TasksNotebookEditor.tickInPageBytes(tickedPlain, "Call dentist"))
        val parsed2 = assertNotNull(RmBinaryParser.parse(tickedStyled))
        assertEquals(ParagraphStyle.CHECKBOX_CHECKED, parsed2.typedParagraphs[4].style)
        assertEquals("Call dentist", parsed2.typedParagraphs[4].text)

        // B-10: Never reopen an already ticked [x] or CHECKBOX_CHECKED task (no-op returns null)
        assertNull(TasksNotebookEditor.tickInPageBytes(tickedStyled, "Already done"))
        assertNull(TasksNotebookEditor.tickInPageBytes(tickedStyled, "Buy milk"))
        assertNull(TasksNotebookEditor.tickInPageBytes(tickedStyled, "Call dentist"))
        assertNull(TasksNotebookEditor.tickInPageBytes(tickedStyled, "Nonexistent task"))
    }

    @Test
    fun `N-6 append adds new unchecked line without altering existing lines`() {
        val original = RmWriter.page(
            paragraphs = listOf(
                TypedParagraph("Tasks - 1 open - page 1/1", ParagraphStyle.PLAIN),
                TypedParagraph("[ ] Existing task", ParagraphStyle.PLAIN)
            )
        )

        val updated = assertNotNull(TasksNotebookEditor.appendToPageBytes(original, "Send quarterly report"))
        val parsed = assertNotNull(RmBinaryParser.parse(updated))
        assertEquals(
            listOf("Tasks - 1 open - page 1/1", "[ ] Existing task", "[ ] Send quarterly report"),
            parsed.typedParagraphs.map { it.text }
        )

        // Strips duplicate leading checkbox marker
        val updated2 = assertNotNull(TasksNotebookEditor.appendToPageBytes(updated, "- [ ] Book flights"))
        val parsed2 = assertNotNull(RmBinaryParser.parse(updated2))
        assertEquals("[ ] Book flights", parsed2.typedParagraphs.last().text)
    }

    @Test
    fun `TasksNotebookEditor only edits notebook tagged generated-tasks and ignores untagged Tasks notebook`(@TempDir tempDir: File) = runBlocking {
        val repo = InMemorySyncRepository()
        val blobStore = FileBlobStore(tempDir)
        val unauth = AuthManager(storage = InMemoryTokenStorage(AuthTokens()), authHost = "http://127.0.0.1:1")
        val engine = SyncEngine(RMCloudClient(unauth, syncHost = "http://127.0.0.1:1"), blobStore, repo)
        val editor = TasksNotebookEditor(engine, repo, blobStore)

        // 1. Untagged personal notebook named "Tasks" must NEVER be touched
        val personal = engine.createTypedNotebook(
            title = "Tasks",
            markdown = "[ ] Personal item",
            tags = emptyList(),
            docId = "personal-tasks"
        )
        assertFalse(editor.tick("Personal item"))
        assertFalse(editor.append("New task"))
        val personalRmHash = repo.getDocument(personal.id)!!.subfiles.entries.single { it.key.endsWith(".rm") }.value
        val personalPage = RmBinaryParser.parse(blobStore.getBlob(personalRmHash)!!)!!
        assertEquals(
            listOf(TypedParagraph("Personal item", ParagraphStyle.CHECKBOX)),
            personalPage.typedParagraphs
        )

        // 2. Tagged generated-tasks notebook IS ticked and appended in place (same docId)
        val generated = engine.createTypedNotebookPages(
            title = "Tasks",
            pages = listOf(
                listOf(
                    TypedParagraph("Tasks - 1 open - page 1/1", ParagraphStyle.PLAIN),
                    TypedParagraph("[ ] Review PR", ParagraphStyle.PLAIN)
                )
            ),
            tags = listOf(TypedNotebook.ContentTag(TaskExtractor.GENERATED_TASK_TAG, 1730900000000L)),
            docId = "gen-tasks"
        )

        assertTrue(editor.tick("Review PR"))
        assertFalse(editor.tick("Review PR"), "Second tick on already-checked task must be a no-op")
        assertTrue(editor.append("Prepare demo"))

        val updatedDoc = repo.getDocument(generated.id)!!
        assertEquals("gen-tasks", updatedDoc.id)
        val rmHash = updatedDoc.subfiles.entries.single { it.key.endsWith(".rm") }.value
        val page = RmBinaryParser.parse(blobStore.getBlob(rmHash)!!)!!
        assertEquals(
            listOf(
                "Tasks - 1 open - page 1/1",
                "[x] Review PR",
                "[ ] Prepare demo"
            ),
            page.typedParagraphs.map { it.text }
        )
    }
}
