package com.unremarkable.android.storage

import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.model.DocumentItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TestDataSeederTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `populates all file types, tasks, and bookmarks and clears without touching real user data`() {
        val docRepo = PersistentDocumentRepository(File(tempDir, "library_documents.json"))
        val blobStore = FileBlobStore(File(tempDir, "blobs"))
        val taskRepo = TaskRepository(File(tempDir, "tasks.json"))
        val annotationStore = AnnotationStore(File(tempDir, "annotations"))

        // Pre-existing real user document & task that must survive both populate and clear
        val realDoc = DocumentItem(
            id = "real-user-doc-1",
            visibleName = "My Real Journal",
            parent = "",
            fileType = "notebook",
            localOnly = false
        )
        docRepo.upsertDocument(realDoc)
        val realTask = taskRepo.addQuickTask("Keep my real task safe")

        val assetLoader: (String) -> ByteArray? = { name ->
            val f = File("src/main/assets/demo/$name")
            if (f.exists()) f.readBytes() else null
        }

        val summary = TestDataSeeder.populateWithLoader(
            assetLoader = assetLoader,
            repository = docRepo,
            blobStore = blobStore,
            taskRepository = taskRepo,
            annotationStore = annotationStore,
            now = 1_700_000_000_000L
        )

        assertEquals(3, summary.folderCount)
        assertTrue(summary.documentCount >= 8)
        assertEquals(9, summary.taskCount)

        val docs = docRepo.getAllDocuments()
        assertTrue(docs.any { it.id == realDoc.id })
        assertTrue(docs.any { it.isDemoSeed && it.fileType == "notebook" && it.visibleName == "Weekly Standup" })
        assertTrue(docs.any { it.isDemoSeed && it.fileType == "pdf" && it.visibleName == "Q4 Product Roadmap" })
        assertTrue(docs.any { it.isDemoSeed && it.fileType == "epub" && it.visibleName == "The Paper Notebook Manifesto" })
        assertTrue(docs.any { it.isDemoSeed && it.tags.contains("Comic") })
        assertTrue(docs.any { it.isDemoSeed && it.visibleName == "Tasks" && it.parent.isEmpty() })

        // Verify all demo items are flagged as isDemoSeed so SyncEngine never uploads them
        val demoDocs = docs.filter { it.id != realDoc.id }
        assertTrue(demoDocs.all { it.isDemoSeed })
        assertTrue(TestDataSeeder.hasTestData(docs, taskRepo.getAllTasks()))

        // Verify bookmarks & local annotations were seeded
        assertTrue(annotationStore.isBookmarked("${TestDataSeeder.PREFIX}doc_roadmap_pdf", 4))
        assertTrue(annotationStore.hasAnnotations("${TestDataSeeder.PREFIX}doc_typography_pdf", 1))

        // Verify clear() removes ONLY demo data and preserves real user data
        val (removedDocs, removedTasks) = TestDataSeeder.clear(docRepo, taskRepo, annotationStore)
        assertTrue(removedDocs >= 11)
        assertEquals(9, removedTasks)

        val docsAfter = docRepo.getAllDocuments()
        assertEquals(listOf(realDoc.id), docsAfter.map { it.id })
        assertEquals(listOf(realTask.id), taskRepo.getAllTasks().map { it.id })
        assertFalse(TestDataSeeder.hasTestData(docsAfter, taskRepo.getAllTasks()))
        assertFalse(annotationStore.isBookmarked("${TestDataSeeder.PREFIX}doc_roadmap_pdf", 4))
        assertFalse(annotationStore.hasAnnotations("${TestDataSeeder.PREFIX}doc_typography_pdf", 1))
    }
}
