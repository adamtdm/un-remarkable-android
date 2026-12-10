package com.unremarkable.android.storage

import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.TypedParagraph
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TaskRepositoryTest {

    @Test
    fun `extracts checkbox, star, and todo markers from typed paragraphs`() {
        val paragraphs = listOf(
            TypedParagraph("Send architecture notes", ParagraphStyle.CHECKBOX),
            TypedParagraph("Prepare kickoff deck", ParagraphStyle.CHECKBOX_CHECKED),
            TypedParagraph("- [ ] Follow up with design team", ParagraphStyle.PLAIN),
            TypedParagraph("- [x] Publish release APK", ParagraphStyle.PLAIN),
            TypedParagraph("* Order extra Paper Pro nibs. Ignore trailing sentence.", ParagraphStyle.PLAIN),
            TypedParagraph("TODO: Benchmark OKLCH shader", ParagraphStyle.PLAIN),
            TypedParagraph("Regular paragraph without markers", ParagraphStyle.PLAIN)
        )

        val tasks = TaskExtractor.extractFromTypedParagraphs(
            docId = "nb-1",
            docName = "Sprint Planning",
            pageIndex = 3,
            paragraphs = paragraphs
        )

        assertEquals(6, tasks.size)
        assertEquals("Send architecture notes", tasks[0].text)
        assertFalse(tasks[0].completed)
        assertEquals(TaskMarker.CHECKBOX, tasks[0].marker)
        assertEquals(3, tasks[0].sourcePageIndex)

        assertEquals("Prepare kickoff deck", tasks[1].text)
        assertTrue(tasks[1].completed)

        assertEquals("Follow up with design team", tasks[2].text)
        assertFalse(tasks[2].completed)

        assertEquals("Publish release APK", tasks[3].text)
        assertTrue(tasks[3].completed)

        assertEquals("Order extra Paper Pro nibs", tasks[4].text)
        assertEquals(TaskMarker.STAR, tasks[4].marker)

        assertEquals("Benchmark OKLCH shader", tasks[5].text)
        assertEquals(TaskMarker.TODO, tasks[5].marker)
    }

    @Test
    fun `persists quick tasks, toggle completion, delete and undo restore`(@TempDir tempDir: File) {
        val file = File(tempDir, "tasks.json")
        val repo1 = TaskRepository(file)

        val added = repo1.addQuickTask("Review pull request")
        assertEquals(1, repo1.getAllTasks().size)
        assertFalse(added.completed)

        val completed = repo1.setTaskCompleted(added.id, true)
        assertNotNull(completed)
        assertTrue(completed!!.completed)

        val repo2 = TaskRepository(file)
        assertEquals(1, repo2.getAllTasks().size)
        assertTrue(repo2.getAllTasks().first().completed)

        val deleted = repo2.deleteTask(added.id)
        assertNotNull(deleted)
        assertTrue(repo2.getAllTasks().isEmpty())

        repo2.restoreTask(deleted!!)
        assertEquals(1, repo2.getAllTasks().size)
    }

    @Test
    fun `upsertExtractedTasks deduplicates by fingerprint and preserves completion`(@TempDir tempDir: File) {
        val file = File(tempDir, "tasks.json")
        val repo = TaskRepository(file)

        val scan1 = TaskExtractor.extractFromTypedParagraphs(
            docId = "doc-1",
            docName = "Meeting Notes",
            pageIndex = 0,
            paragraphs = listOf(TypedParagraph("Ship tasks screen", ParagraphStyle.CHECKBOX))
        )
        assertEquals(1, repo.upsertExtractedTasks(scan1))

        val id = repo.getAllTasks().first().id
        repo.setTaskCompleted(id, true)

        // Rescan same open checkbox — user's completion must be preserved
        assertEquals(0, repo.upsertExtractedTasks(scan1))
        assertEquals(1, repo.getAllTasks().size)
        assertTrue(repo.getAllTasks().first().completed)
    }

    @Test
    fun `resolves consolidated Tasks notebook on main page and returns empty when blobs unavailable`() {
        val docs = listOf(
            DocumentItem(id = "tasks-nb", visibleName = "Tasks", parent = "", fileType = "notebook", tags = listOf("Tasks")),
            DocumentItem(id = "other-nb", visibleName = "Daily Notes", parent = "", fileType = "notebook")
        )

        assertEquals("tasks-nb", TaskExtractor.findMainPageTasksNotebook(docs)?.id)
        val extracted = TaskExtractor.extractFromDocuments(docs, blobStore = null)
        assertTrue(extracted.isEmpty())
    }

    @Test
    fun `deleted tasks stay tombstoned across resync until restored`(@TempDir tempDir: File) {
        val file = File(tempDir, "tasks.json")
        val repo1 = TaskRepository(file)

        val scan = TaskExtractor.extractFromTypedParagraphs(
            docId = "doc-1",
            docName = "Meeting Notes",
            pageIndex = 0,
            paragraphs = listOf(TypedParagraph("Follow up on launch", ParagraphStyle.CHECKBOX))
        )
        assertEquals(1, repo1.upsertExtractedTasks(scan))
        val task = repo1.getAllTasks().single()

        val deleted = repo1.deleteTask(task.id)
        assertNotNull(deleted)
        assertTrue(repo1.getAllTasks().isEmpty())

        // Reload from disk and rescan / reconcile — tombstone must block resurrection
        val repo2 = TaskRepository(file)
        assertEquals(0, repo2.upsertExtractedTasks(scan))
        assertEquals(0 to 0, repo2.reconcileTasksFromNotebook(scan))
        assertTrue(repo2.getAllTasks().isEmpty())

        // Undo restore clears the tombstone
        repo2.restoreTask(deleted!!)
        assertEquals(1, repo2.getAllTasks().size)
    }

    @Test
    fun `page-free identity avoids duplicates when task moves pages and supports inline edit`(@TempDir tempDir: File) {
        val file = File(tempDir, "tasks.json")
        val repo = TaskRepository(file)

        val page0 = TaskExtractor.extractFromTypedParagraphs(
            docId = "nb-1",
            docName = "Journal",
            pageIndex = 0,
            paragraphs = listOf(TypedParagraph("**Ship** dark mode.", ParagraphStyle.CHECKBOX))
        )
        assertEquals(1, repo.upsertExtractedTasks(page0))

        val page4 = TaskExtractor.extractFromTypedParagraphs(
            docId = "nb-1",
            docName = "Journal",
            pageIndex = 4,
            paragraphs = listOf(TypedParagraph("ship   dark mode", ParagraphStyle.CHECKBOX))
        )
        assertEquals(0, repo.upsertExtractedTasks(page4))
        assertEquals(1, repo.getAllTasks().size)

        val id = repo.getAllTasks().single().id
        assertNull(repo.editTask(id, "   "))
        val edited = repo.editTask(id, "Ship dark mode v2")
        assertNotNull(edited)
        assertEquals("Ship dark mode v2", edited!!.text)
        assertEquals("Ship dark mode v2", TaskRepository(file).getAllTasks().single().text)
    }

    @Test
    fun `loads legacy json array tasks file seamlessly`(@TempDir tempDir: File) {
        val file = File(tempDir, "tasks.json")
        file.writeText(
            """
            [
              {
                "id": "legacy-1",
                "text": "Legacy task item",
                "completed": false,
                "sourceDocName": "Quick Tasks",
                "marker": "QUICK",
                "fingerprint": "legacy-fp-1"
              }
            ]
            """.trimIndent()
        )
        val repo = TaskRepository(file)
        assertEquals(1, repo.getAllTasks().size)
        assertEquals("Legacy task item", repo.getAllTasks().single().text)
    }
}
