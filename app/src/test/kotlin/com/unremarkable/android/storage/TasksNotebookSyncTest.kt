package com.unremarkable.android.storage

import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.TypedParagraph
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TasksNotebookSyncTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `parses real webapp rmscene Tasks notebook binary and links source notebooks`() {
        val rmBytes = javaClass.classLoader
            ?.getResourceAsStream("sample_tasks_notebook.rm")
            ?.readBytes()
        assertNotNull(rmBytes, "sample_tasks_notebook.rm fixture missing")

        val blobStore = FileBlobStore(File(tempDir, "blobs"))
        val rmHash = FileBlobStore.sha256(rmBytes!!)
        blobStore.putBlob(rmHash, rmBytes)

        val tasksDoc = DocumentItem(
            id = "tasks-doc-1",
            visibleName = "Tasks",
            parent = "",
            isFolder = false,
            fileType = "notebook",
            pageCount = 1,
            pages = listOf(PageRef("page-0", -1)),
            subfiles = mapOf("tasks-doc-1/page-0.rm" to rmHash),
            localOnly = false
        )
        val standupDoc = DocumentItem(
            id = "standup-doc-99",
            visibleName = "Weekly Standup",
            parent = "folder-work",
            isFolder = false,
            fileType = "notebook"
        )
        val staleLocalPdf = DocumentItem(
            id = "local-tasks-pdf",
            visibleName = "Tasks",
            parent = "",
            isFolder = false,
            fileType = "pdf",
            localOnly = true
        )
        val allDocs = listOf(staleLocalPdf, tasksDoc, standupDoc)

        // Prefers the cloud-synced .rm Tasks notebook on the main page over stale local PDF
        val found = TaskExtractor.findMainPageTasksNotebook(allDocs)
        assertEquals("tasks-doc-1", found?.id)

        val extracted = TaskExtractor.extractFromTasksNotebook(tasksDoc, allDocs, blobStore, now = 1000L)
        assertEquals(4, extracted.size)

        val byText = extracted.associateBy { it.text }
        val coffee = byText["Buy coffee beans"]!!
        assertEquals("Quick Capture", coffee.sourceDocName)
        assertNull(coffee.sourceDocId)
        assertFalse(coffee.completed)
        assertTrue(coffee.fromTasksNotebook)

        val slides = byText["Send Q4 slides to Sarah"]!!
        assertEquals("Weekly Standup", slides.sourceDocName)
        assertEquals("standup-doc-99", slides.sourceDocId)

        val pr = byText["Review Android PR"]!!
        assertEquals("Weekly Standup", pr.sourceDocName)
        assertEquals("standup-doc-99", pr.sourceDocId)

        val passport = byText["Renew passport"]!!
        assertEquals("Todoist · Inbox", passport.sourceDocName)
        assertNull(passport.sourceDocId)
    }

    @Test
    fun `findMainPageTasksNotebook ignores folders and subfolder notebooks`() {
        val docs = listOf(
            DocumentItem(id = "f1", visibleName = "Tasks", parent = "", isFolder = true),
            DocumentItem(id = "sub1", visibleName = "Tasks", parent = "folder-a", isFolder = false, fileType = "notebook"),
            DocumentItem(id = "del1", visibleName = "Tasks", parent = "", isFolder = false, deleted = true, fileType = "notebook")
        )
        assertNull(TaskExtractor.findMainPageTasksNotebook(docs))
    }

    @Test
    fun `reconcileTasksFromNotebook adds new tasks, completes removed ones, and preserves local quick tasks`() {
        val repo = TaskRepository(File(tempDir, "tasks.json"))
        val localQuick = repo.addQuickTask("Pick up dry cleaning")

        val tasksDoc = DocumentItem(id = "tasks-doc", visibleName = "Tasks", parent = "", fileType = "notebook")
        val initial = mutableListOf<TaskItem>()
        TaskExtractor.parseTasksNotebookParagraphs(
            tasksDoc = tasksDoc,
            pageIndex = 0,
            paragraphs = listOf(
                TypedParagraph("Tasks - 2 open - page 1/1", ParagraphStyle.PLAIN),
                TypedParagraph("", ParagraphStyle.PLAIN),
                TypedParagraph("Captured", ParagraphStyle.PLAIN),
                TypedParagraph("[ ] Buy milk", ParagraphStyle.PLAIN),
                TypedParagraph("[ ] Email Alex", ParagraphStyle.PLAIN)
            ),
            docsByLowerName = emptyMap(),
            out = initial,
            now = 2000L
        )
        val (added1, completed1) = repo.reconcileTasksFromNotebook(initial)
        assertEquals(2, added1)
        assertEquals(0, completed1)
        assertEquals(3, repo.getAllTasks().count { !it.completed })

        // Webapp completes "Buy milk" and adds "Ship v1.2.1"
        val updated = mutableListOf<TaskItem>()
        TaskExtractor.parseTasksNotebookParagraphs(
            tasksDoc = tasksDoc,
            pageIndex = 0,
            paragraphs = listOf(
                TypedParagraph("Tasks - 2 open - page 1/1", ParagraphStyle.PLAIN),
                TypedParagraph("", ParagraphStyle.PLAIN),
                TypedParagraph("Captured", ParagraphStyle.PLAIN),
                TypedParagraph("[ ] Email Alex", ParagraphStyle.PLAIN),
                TypedParagraph("[ ] Ship v1.2.1", ParagraphStyle.PLAIN)
            ),
            docsByLowerName = emptyMap(),
            out = updated,
            now = 3000L
        )
        val (added2, completed2) = repo.reconcileTasksFromNotebook(updated)
        assertEquals(1, added2)
        assertEquals(1, completed2)

        val allAfter = repo.getAllTasks().associateBy { it.text }
        assertTrue(allAfter["Buy milk"]!!.completed)
        assertFalse(allAfter["Email Alex"]!!.completed)
        assertFalse(allAfter["Ship v1.2.1"]!!.completed)
        assertFalse(allAfter[localQuick.text]!!.completed)
    }
}
