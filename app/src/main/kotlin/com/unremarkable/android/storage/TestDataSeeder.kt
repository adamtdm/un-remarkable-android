package com.unremarkable.android.storage

import android.content.Context
import androidx.compose.ui.geometry.Offset
import com.unremarkable.android.ui.components.DrawnStroke
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import com.unremarkable.core.render.PenColor
import com.unremarkable.core.render.ToolType
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class TestDataSeedSummary(
    val folderCount: Int,
    val documentCount: Int,
    val taskCount: Int,
    val bookmarkCount: Int
)

/**
 * Populates the entire Un-remarkable Android app with realistic, cloud-safe test data:
 * folders, real `.rm` v6 notebooks (including a main-page `Tasks` notebook), multi-page PDFs
 * (with `.rm` highlight overlays), a multi-chapter EPUB, a vivid full-color Comic/Optimized PDF,
 * grouped Open & Completed tasks, bookmarks, and sample local stylus annotations.
 *
 * Every seeded item uses [DocumentItem.DEMO_SEED_ID_PREFIX] (`demo_seed_`) so [SyncEngine]
 * never uploads test data to reMarkable Cloud and [clear] removes ONLY test data.
 */
object TestDataSeeder {

    const val PREFIX = DocumentItem.DEMO_SEED_ID_PREFIX
    const val TASK_PREFIX = "demo_seed_task_"

    private const val FOLDER_WORK = "${PREFIX}folder_work"
    private const val FOLDER_READING = "${PREFIX}folder_reading"
    private const val FOLDER_COMICS = "${PREFIX}folder_comics"

    private const val DOC_TASKS_NB = "${PREFIX}doc_tasks_notebook"
    private const val DOC_STANDUP = "${PREFIX}doc_weekly_standup"
    private const val DOC_QUICKSHEETS = "${PREFIX}doc_quick_sheets"
    private const val DOC_ARCH = "${PREFIX}doc_architecture"
    private const val DOC_ROADMAP_PDF = "${PREFIX}doc_roadmap_pdf"
    private const val DOC_TYPOGRAPHY_PDF = "${PREFIX}doc_typography_pdf"
    private const val DOC_WEBCLIP_PDF = "${PREFIX}doc_webclip_pdf"
    private const val DOC_EPUB = "${PREFIX}doc_manifesto_epub"
    private const val DOC_COMIC = "${PREFIX}doc_neon_akira_comic"

    fun hasTestData(
        documents: List<DocumentItem>,
        tasks: List<TaskItem>
    ): Boolean =
        documents.any { it.isDemoSeed } || tasks.any { isDemoTask(it) }

    fun countTestData(
        documents: List<DocumentItem>,
        tasks: List<TaskItem>
    ): Pair<Int, Int> {
        val docCount = documents.count { it.isDemoSeed }
        val taskCount = tasks.count { isDemoTask(it) }
        return docCount to taskCount
    }

    fun isDemoTask(task: TaskItem): Boolean =
        task.id.startsWith(TASK_PREFIX) || (task.sourceDocId?.startsWith(PREFIX) == true)

    fun populate(
        context: Context,
        repository: PersistentDocumentRepository,
        blobStore: BlobStore,
        taskRepository: TaskRepository,
        annotationStore: AnnotationStore
    ): TestDataSeedSummary {
        val assetLoader: (String) -> ByteArray? = { name ->
            runCatching { context.assets.open("demo/$name").use { it.readBytes() } }.getOrNull()
        }
        return populateWithLoader(
            assetLoader = assetLoader,
            repository = repository,
            blobStore = blobStore,
            taskRepository = taskRepository,
            annotationStore = annotationStore
        )
    }

    internal fun populateWithLoader(
        assetLoader: (String) -> ByteArray?,
        repository: PersistentDocumentRepository,
        blobStore: BlobStore,
        taskRepository: TaskRepository,
        annotationStore: AnnotationStore,
        now: Long = System.currentTimeMillis()
    ): TestDataSeedSummary {
        // Clear any previous demo seed first so repeated clicks remain clean & idempotent
        clear(repository, taskRepository, annotationStore)

        fun storeBlob(bytes: ByteArray): String {
            val hash = FileBlobStore.sha256(bytes)
            blobStore.putBlob(hash, bytes)
            return hash
        }

        val rmBold = assetLoader("Bold_Heading_Bullet_Normal.rm")
        val rmColor = assetLoader("Color_and_tool_v3.14.4.rm")
        val rmLines = assetLoader("Lines_v2.rm")
        val rmShader = assetLoader("More_color_highlight_shader_v3.15.4.2.rm")
        val rmTwoLayers = assetLoader("Normal_A_stroke_2_layers_v3.3.2.rm")
        val rmHighlight = assetLoader("Wikipedia_highlighted_p1.rm")
        val rmTasksPage = assetLoader("sample_tasks_notebook.rm")

        fun buildRmNotebook(
            docId: String,
            visibleName: String,
            parent: String,
            pinned: Boolean,
            lastOpenedPage: Int,
            lastModified: Long,
            tags: List<String>,
            pagesBytes: List<ByteArray?>
        ): DocumentItem {
            val nonNullPages = pagesBytes.filterNotNull()
            val subfiles = LinkedHashMap<String, String>()
            val pages = mutableListOf<PageRef>()
            nonNullPages.forEachIndexed { idx, bytes ->
                val hash = storeBlob(bytes)
                val pid = "page-$idx"
                subfiles["$docId/$pid.rm"] = hash
                pages.add(PageRef(pid, -1))
            }
            return DocumentItem(
                id = docId,
                visibleName = visibleName,
                parent = parent,
                isFolder = false,
                pageCount = pages.size.coerceAtLeast(1),
                pinned = pinned,
                deleted = false,
                lastModified = lastModified,
                tags = tags + "Demo",
                hash = docId,
                fileType = "notebook",
                subfiles = subfiles,
                pages = pages,
                localOnly = true,
                lastOpenedPage = lastOpenedPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            )
        }

        val hour = 3_600_000L
        val day = 86_400_000L

        // 1. Folders
        val folders = listOf(
            DocumentItem(
                id = FOLDER_WORK,
                visibleName = "Work & Projects",
                parent = "",
                isFolder = true,
                pinned = true,
                lastModified = now - 2 * hour,
                tags = listOf("Demo"),
                localOnly = true
            ),
            DocumentItem(
                id = FOLDER_READING,
                visibleName = "Reading List",
                parent = "",
                isFolder = true,
                lastModified = now - 6 * hour,
                tags = listOf("Demo"),
                localOnly = true
            ),
            DocumentItem(
                id = FOLDER_COMICS,
                visibleName = "Comics & Art",
                parent = "",
                isFolder = true,
                lastModified = now - day,
                tags = listOf("Demo"),
                localOnly = true
            )
        )

        // 2. Native .rm v6 Notebooks (only seed Tasks notebook if user does not already have a real cloud one)
        val hasRealTasksNotebook = repository.getAllDocuments().any {
            !it.deleted && !it.isFolder && !it.isDemoSeed &&
                it.parent.isBlank() && it.visibleName.trim().equals("Tasks", ignoreCase = true)
        }

        val notebooks = mutableListOf<DocumentItem>()
        if (!hasRealTasksNotebook && rmTasksPage != null) {
            notebooks.add(
                buildRmNotebook(
                    docId = DOC_TASKS_NB,
                    visibleName = "Tasks",
                    parent = "",
                    pinned = true,
                    lastOpenedPage = 0,
                    lastModified = now - 20 * 60_000L,
                    tags = listOf("Tasks"),
                    pagesBytes = listOf(rmTasksPage)
                )
            )
        }
        notebooks.add(
            buildRmNotebook(
                docId = DOC_QUICKSHEETS,
                visibleName = "Quick sheets",
                parent = "",
                pinned = true,
                lastOpenedPage = 1,
                lastModified = now - 45 * 60_000L,
                tags = listOf("Note"),
                pagesBytes = listOf(rmColor, rmLines, rmBold)
            )
        )
        notebooks.add(
            buildRmNotebook(
                docId = DOC_STANDUP,
                visibleName = "Weekly Standup",
                parent = FOLDER_WORK,
                pinned = true,
                lastOpenedPage = 2,
                lastModified = now - 3 * hour,
                tags = listOf("Note", "Work"),
                pagesBytes = listOf(rmBold, rmColor, rmLines, rmShader, rmTwoLayers)
            )
        )
        notebooks.add(
            buildRmNotebook(
                docId = DOC_ARCH,
                visibleName = "Architecture Sketchbook",
                parent = FOLDER_WORK,
                pinned = false,
                lastOpenedPage = 1,
                lastModified = now - 14 * hour,
                tags = listOf("Note"),
                pagesBytes = listOf(rmShader, rmTwoLayers, rmColor, rmLines)
            )
        )

        // 3. Multi-page PDFs (generated cleanly as valid PDF 1.4 documents)
        val roadmapPdfBytes = buildEditorialPdf(
            listOf(
                PdfPageSpec("Q4 Product Roadmap", "Executive Summary & Release Milestones", "Page 1 of 6", Triple(0.98f, 0.98f, 0.96f), Triple(0.10f, 0.10f, 0.12f)),
                PdfPageSpec("Mobile Companion v1.3", "Accent colours, Tasks sync, and fast reader turns", "Page 2 of 6 (+ .rm highlight)", Triple(0.96f, 0.97f, 0.99f), Triple(0.10f, 0.12f, 0.18f)),
                PdfPageSpec("Experimental Column Rules", "Three-pane foldable workspace & monochrome chrome", "Page 3 of 6", Triple(0.97f, 0.98f, 0.96f), Triple(0.10f, 0.16f, 0.12f)),
                PdfPageSpec("Web Clipper Pipeline", "Article reader mode with Chromium fallback", "Page 4 of 6 (Bookmarked)", Triple(0.99f, 0.97f, 0.94f), Triple(0.20f, 0.12f, 0.08f)),
                PdfPageSpec("Comic & Manga Engine", "5-stop optimizer and dual-page 2-up spreads", "Page 5 of 6", Triple(0.98f, 0.95f, 0.98f), Triple(0.18f, 0.10f, 0.18f)),
                PdfPageSpec("Next Quarter Priorities", "Offline search, handwriting index & widgets", "Page 6 of 6", Triple(0.96f, 0.96f, 0.95f), Triple(0.12f, 0.12f, 0.14f))
            )
        )
        val roadmapHash = storeBlob(roadmapPdfBytes)
        val roadmapSubfiles = linkedMapOf("$DOC_ROADMAP_PDF.pdf" to roadmapHash)
        if (rmHighlight != null) {
            roadmapSubfiles["$DOC_ROADMAP_PDF/p2.rm"] = storeBlob(rmHighlight)
        }
        val roadmapDoc = DocumentItem(
            id = DOC_ROADMAP_PDF,
            visibleName = "Q4 Product Roadmap",
            parent = "",
            isFolder = false,
            pageCount = 6,
            pinned = true,
            lastModified = now - 90 * 60_000L,
            tags = listOf("Work", "Demo"),
            hash = roadmapHash,
            fileType = "pdf",
            subfiles = roadmapSubfiles,
            pages = (0 until 6).map { PageRef("p${it + 1}", it) },
            localOnly = true,
            lastOpenedPage = 3
        )

        val typoPdfBytes = buildEditorialPdf(
            listOf(
                PdfPageSpec("Field Guide to E-Ink", "Designing calm, high-contrast reading interfaces", "Chapter 1 - Paper Surfaces", Triple(0.97f, 0.96f, 0.93f), Triple(0.12f, 0.11f, 0.10f)),
                PdfPageSpec("Serif vs Sans on E-Ink", "Optical weight, x-height, and line spacing", "Chapter 2 - Type Hierarchy", Triple(0.97f, 0.96f, 0.93f), Triple(0.12f, 0.11f, 0.10f)),
                PdfPageSpec("Hairline Grid Systems", "1px rules, tabular numerals, and quiet margins", "Chapter 3 - Spatial Rhythm", Triple(0.97f, 0.96f, 0.93f), Triple(0.12f, 0.11f, 0.10f)),
                PdfPageSpec("Accent Restraint", "One focused colour across monochrome paper", "Chapter 4 - Colour Discipline", Triple(0.97f, 0.96f, 0.93f), Triple(0.12f, 0.11f, 0.10f)),
                PdfPageSpec("Dark Basalt Mode", "Low-glare night reading without harsh contrast", "Chapter 5 - Night Ergonomics", Triple(0.97f, 0.96f, 0.93f), Triple(0.12f, 0.11f, 0.10f))
            )
        )
        val typoHash = storeBlob(typoPdfBytes)
        val typoDoc = DocumentItem(
            id = DOC_TYPOGRAPHY_PDF,
            visibleName = "Field Guide to E-Ink Typography",
            parent = FOLDER_READING,
            isFolder = false,
            pageCount = 5,
            pinned = false,
            lastModified = now - 8 * hour,
            tags = listOf("Design", "Demo"),
            hash = typoHash,
            fileType = "pdf",
            subfiles = mapOf("$DOC_TYPOGRAPHY_PDF.pdf" to typoHash),
            pages = (0 until 5).map { PageRef("t${it + 1}", it) },
            localOnly = true,
            lastOpenedPage = 1
        )

        val webClipPdfBytes = buildEditorialPdf(
            listOf(
                PdfPageSpec("Web Clip: Longform Essay", "Saved via Share -> Save Web Page to reMarkable", "Page 1 of 4", Triple(0.99f, 0.99f, 0.98f), Triple(0.10f, 0.10f, 0.12f)),
                PdfPageSpec("Clean Reader Typography", "Distraction-free article layout with wide margins", "Page 2 of 4", Triple(0.99f, 0.99f, 0.98f), Triple(0.10f, 0.10f, 0.12f)),
                PdfPageSpec("Offline Archive Ready", "Cached locally for instant reading on the go", "Page 3 of 4", Triple(0.99f, 0.99f, 0.98f), Triple(0.10f, 0.10f, 0.12f)),
                PdfPageSpec("End of Clipped Article", "Source: clipped article sample", "Page 4 of 4", Triple(0.99f, 0.99f, 0.98f), Triple(0.10f, 0.10f, 0.12f))
            )
        )
        val webClipHash = storeBlob(webClipPdfBytes)
        val webClipDoc = DocumentItem(
            id = DOC_WEBCLIP_PDF,
            visibleName = "Longform Web Clip Sample",
            parent = "",
            isFolder = false,
            pageCount = 4,
            pinned = false,
            lastModified = now - 5 * hour,
            tags = listOf("Web Clip", "Demo"),
            hash = webClipHash,
            fileType = "pdf",
            subfiles = mapOf("$DOC_WEBCLIP_PDF.pdf" to webClipHash),
            pages = (0 until 4).map { PageRef("w${it + 1}", it) },
            localOnly = true,
            lastOpenedPage = 2
        )

        // 4. Multi-page EPUB
        val epubBytes = buildSampleEpub()
        val epubHash = storeBlob(epubBytes)
        val epubDoc = DocumentItem(
            id = DOC_EPUB,
            visibleName = "The Paper Notebook Manifesto",
            parent = FOLDER_READING,
            isFolder = false,
            pageCount = 7,
            pinned = true,
            lastModified = now - 4 * hour,
            tags = listOf("Book", "Demo"),
            hash = epubHash,
            fileType = "epub",
            subfiles = mapOf("$DOC_EPUB.epub" to epubHash),
            pages = emptyList(),
            localOnly = true,
            lastOpenedPage = 2
        )

        // 5. Vivid Full-Color Comic / Optimized PDF
        val comicPdfBytes = buildEditorialPdf(
            listOf(
                PdfPageSpec("NEON AKIRA #01", "COVER - Neo-Tokyo Rooftops", "Panel 1 / 6", Triple(0.88f, 0.22f, 0.28f), Triple(1.0f, 0.98f, 0.94f)),
                PdfPageSpec("SCENE 02: RAIN", "Highway pursuit across Sector 7", "Panel 2 / 6", Triple(0.16f, 0.42f, 0.82f), Triple(1.0f, 0.98f, 0.94f)),
                PdfPageSpec("SCENE 03: SIGNAL", "Encrypted transmission intercepted", "Panel 3 / 6", Triple(0.14f, 0.62f, 0.44f), Triple(1.0f, 0.98f, 0.94f)),
                PdfPageSpec("SCENE 04: ROOFTOP", "Dual-page spread showcase", "Panel 4 / 6", Triple(0.82f, 0.46f, 0.14f), Triple(1.0f, 0.98f, 0.94f)),
                PdfPageSpec("SCENE 05: BREAK", "Into the neon canyon", "Panel 5 / 6", Triple(0.46f, 0.22f, 0.72f), Triple(1.0f, 0.98f, 0.94f)),
                PdfPageSpec("TO BE CONTINUED", "Issue #02 preview", "Panel 6 / 6", Triple(0.18f, 0.20f, 0.28f), Triple(1.0f, 0.94f, 0.42f))
            )
        )
        val comicHash = storeBlob(comicPdfBytes)
        val comicDoc = DocumentItem(
            id = DOC_COMIC,
            visibleName = "Neon Akira — Issue 01",
            parent = FOLDER_COMICS,
            isFolder = false,
            pageCount = 6,
            pinned = true,
            lastModified = now - 11 * hour,
            tags = listOf("Comic", "Optimized", "Demo"),
            hash = comicHash,
            fileType = "pdf",
            subfiles = mapOf("$DOC_COMIC.pdf" to comicHash),
            pages = (0 until 6).map { PageRef("c${it + 1}", it) },
            localOnly = true,
            lastOpenedPage = 2
        )

        val allDocs = folders + notebooks + listOf(roadmapDoc, typoDoc, webClipDoc, epubDoc, comicDoc)
        repository.upsertDocuments(allDocs)

        // 6. Bookmarks & Sample Local Stylus Stroke
        annotationStore.setBookmarks(DOC_ROADMAP_PDF, setOf(2, 4))
        annotationStore.setBookmarks(DOC_STANDUP, setOf(2))
        annotationStore.saveStrokes(
            DOC_TYPOGRAPHY_PDF,
            1,
            listOf(
                DrawnStroke(
                    points = listOf(
                        Offset(0.14f, 0.30f),
                        Offset(0.32f, 0.295f),
                        Offset(0.54f, 0.305f),
                        Offset(0.76f, 0.30f)
                    ),
                    tool = ToolType.HIGHLIGHTER,
                    color = PenColor.YELLOW,
                    strokeWidth = 18f,
                    opacity = 0.42f
                )
            )
        )

        // 7. Seed Tasks (open + completed, grouped across notebooks and external lists)
        val demoTasks = listOf(
            TaskItem(
                id = "${TASK_PREFIX}1",
                text = "Send Q4 slides to Sarah",
                completed = false,
                sourceDocId = DOC_STANDUP,
                sourceDocName = "Weekly Standup",
                sourcePageIndex = 0,
                marker = TaskMarker.CHECKBOX,
                fingerprint = "${TASK_PREFIX}fp_1",
                createdAt = now - 20 * 60_000L,
                fromTasksNotebook = true
            ),
            TaskItem(
                id = "${TASK_PREFIX}2",
                text = "Review Android PR",
                completed = false,
                sourceDocId = DOC_STANDUP,
                sourceDocName = "Weekly Standup",
                sourcePageIndex = 1,
                marker = TaskMarker.CHECKBOX,
                fingerprint = "${TASK_PREFIX}fp_2",
                createdAt = now - 35 * 60_000L,
                fromTasksNotebook = true
            ),
            TaskItem(
                id = "${TASK_PREFIX}3",
                text = "Finalize comic optimizer default preset",
                completed = false,
                sourceDocId = DOC_ROADMAP_PDF,
                sourceDocName = "Q4 Product Roadmap",
                sourcePageIndex = 4,
                marker = TaskMarker.STAR,
                fingerprint = "${TASK_PREFIX}fp_3",
                createdAt = now - 2 * hour,
                fromTasksNotebook = true
            ),
            TaskItem(
                id = "${TASK_PREFIX}4",
                text = "Buy coffee beans",
                completed = false,
                sourceDocId = null,
                sourceDocName = "Quick Capture",
                sourcePageIndex = 0,
                marker = TaskMarker.CHECKBOX,
                fingerprint = "${TASK_PREFIX}fp_4",
                createdAt = now - 3 * hour,
                fromTasksNotebook = true
            ),
            TaskItem(
                id = "${TASK_PREFIX}5",
                text = "Renew passport",
                completed = false,
                sourceDocId = null,
                sourceDocName = "Todoist · Inbox",
                sourcePageIndex = 0,
                marker = TaskMarker.CHECKBOX,
                fingerprint = "${TASK_PREFIX}fp_5",
                createdAt = now - 5 * hour,
                fromTasksNotebook = true
            ),
            TaskItem(
                id = "${TASK_PREFIX}6",
                text = "Try Accent Colour picker in Experimental UI",
                completed = false,
                sourceDocId = null,
                sourceDocName = TaskItem.QUICK_TASKS_GROUP_NAME,
                sourcePageIndex = 0,
                marker = TaskMarker.QUICK,
                fingerprint = "${TASK_PREFIX}fp_6",
                createdAt = now - 10 * 60_000L,
                fromTasksNotebook = false
            ),
            TaskItem(
                id = "${TASK_PREFIX}7",
                text = "Test dual-page spread on Neon Akira",
                completed = false,
                sourceDocId = DOC_COMIC,
                sourceDocName = "Neon Akira — Issue 01",
                sourcePageIndex = 2,
                marker = TaskMarker.TODO,
                fingerprint = "${TASK_PREFIX}fp_7",
                createdAt = now - 15 * 60_000L,
                fromTasksNotebook = false
            ),
            TaskItem(
                id = "${TASK_PREFIX}8",
                text = "Verify EPUB multi-page swiping",
                completed = true,
                sourceDocId = DOC_EPUB,
                sourceDocName = "The Paper Notebook Manifesto",
                sourcePageIndex = 0,
                marker = TaskMarker.CHECKBOX,
                fingerprint = "${TASK_PREFIX}fp_8",
                createdAt = now - day,
                completedAt = now - 4 * hour,
                fromTasksNotebook = true
            ),
            TaskItem(
                id = "${TASK_PREFIX}9",
                text = "Pair reMarkable Paper Pro",
                completed = true,
                sourceDocId = null,
                sourceDocName = TaskItem.QUICK_TASKS_GROUP_NAME,
                sourcePageIndex = 0,
                marker = TaskMarker.QUICK,
                fingerprint = "${TASK_PREFIX}fp_9",
                createdAt = now - 2 * day,
                completedAt = now - day,
                fromTasksNotebook = false
            )
        )
        taskRepository.restoreTasks(demoTasks)

        return TestDataSeedSummary(
            folderCount = folders.size,
            documentCount = allDocs.size - folders.size,
            taskCount = demoTasks.size,
            bookmarkCount = 3
        )
    }

    /**
     * Removes ONLY seeded demo documents, folders, tasks, bookmarks, and local demo strokes.
     * Leaves all real synced reMarkable documents and user tasks untouched.
     */
    fun clear(
        repository: PersistentDocumentRepository,
        taskRepository: TaskRepository,
        annotationStore: AnnotationStore
    ): Pair<Int, Int> {
        val demoDocs = repository.getAllDocuments().filter { it.isDemoSeed }
        for (doc in demoDocs) {
            repository.removeDocument(doc.id)
        }
        val removedTasks = taskRepository.removeTasksMatching { isDemoTask(it) }
        annotationStore.clearByPrefix(PREFIX)
        return demoDocs.size to removedTasks
    }

    private data class PdfPageSpec(
        val title: String,
        val subtitle: String,
        val footer: String,
        val bgRgb: Triple<Float, Float, Float>,
        val fgRgb: Triple<Float, Float, Float>
    )

    private fun escapePdfText(text: String): String =
        text.replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")
            .map { ch -> if (ch.code in 32..126) ch else '-' }
            .joinToString("")

    private fun buildEditorialPdf(pages: List<PdfPageSpec>): ByteArray {
        val objects = mutableListOf<ByteArray>()
        fun addObj(body: ByteArray): Int {
            objects.add(body)
            return objects.size
        }

        addObj("<< /Type /Catalog /Pages 2 0 R >>".toByteArray(StandardCharsets.US_ASCII))
        addObj(ByteArray(0)) // placeholder for /Pages
        val fontBoldId = addObj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>".toByteArray(StandardCharsets.US_ASCII))
        val fontRegId = addObj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".toByteArray(StandardCharsets.US_ASCII))

        val pageIds = mutableListOf<Int>()
        pages.forEachIndexed { idx, spec ->
            val (r, g, b) = spec.bgRgb
            val (fr, fg, fb) = spec.fgRgb
            val streamText = buildString {
                append(String.format(java.util.Locale.US, "%.2f %.2f %.2f rg 0 0 595 842 re f\n", r, g, b))
                append(String.format(java.util.Locale.US, "%.2f %.2f %.2f RG 2 w 40 40 515 762 re S\n", fr, fg, fb))
                append(String.format(java.util.Locale.US, "%.2f %.2f %.2f rg\n", fr, fg, fb))
                append("BT /F1 34 Tf 68 650 Td (${escapePdfText(spec.title)}) Tj ET\n")
                append("BT /F2 18 Tf 68 598 Td (${escapePdfText(spec.subtitle)}) Tj ET\n")
                append("BT /F2 14 Tf 68 530 Td (Sample test content generated locally for reader, zoom, search, and) Tj ET\n")
                append("BT /F2 14 Tf 68 508 Td (page-turn verification. Never uploaded to reMarkable Cloud.) Tj ET\n")
                append("BT /F1 110 Tf 265 290 Td (${idx + 1}) Tj ET\n")
                append("BT /F2 13 Tf 68 78 Td (${escapePdfText(spec.footer)}) Tj ET\n")
            }
            val streamBytes = streamText.toByteArray(StandardCharsets.ISO_8859_1)
            val contentOut = ByteArrayOutputStream()
            contentOut.write("<< /Length ${streamBytes.size} >>\nstream\n".toByteArray(StandardCharsets.US_ASCII))
            contentOut.write(streamBytes)
            contentOut.write("endstream".toByteArray(StandardCharsets.US_ASCII))
            val contentId = addObj(contentOut.toByteArray())
            val pageId = addObj(
                (
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                        "/Resources << /Font << /F1 $fontBoldId 0 R /F2 $fontRegId 0 R >> >> " +
                        "/Contents $contentId 0 R >>"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            pageIds.add(pageId)
        }

        val kids = pageIds.joinToString(" ") { "$it 0 R" }
        objects[1] = "<< /Type /Pages /Kids [$kids] /Count ${pageIds.size} >>".toByteArray(StandardCharsets.US_ASCII)

        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(StandardCharsets.US_ASCII))
        val offsets = mutableListOf(0)
        objects.forEachIndexed { idx, obj ->
            offsets.add(out.size())
            out.write("${idx + 1} 0 obj\n".toByteArray(StandardCharsets.US_ASCII))
            out.write(obj)
            out.write("\nendobj\n".toByteArray(StandardCharsets.US_ASCII))
        }
        val xrefPos = out.size()
        out.write("xref\n0 ${objects.size + 1}\n".toByteArray(StandardCharsets.US_ASCII))
        out.write("0000000000 65535 f \n".toByteArray(StandardCharsets.US_ASCII))
        for (i in 1 until offsets.size) {
            out.write(String.format(java.util.Locale.US, "%010d 00000 n \n", offsets[i]).toByteArray(StandardCharsets.US_ASCII))
        }
        out.write(
            (
                "trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n" +
                    "startxref\n$xrefPos\n%%EOF\n"
                ).toByteArray(StandardCharsets.US_ASCII)
        )
        return out.toByteArray()
    }

    private fun buildSampleEpub(): ByteArray {
        val chapters = listOf(
            "Chapter 1: Thinking on Paper" to "Handwriting slows thought down just enough for clarity to emerge.",
            "Chapter 2: Calm Interfaces" to "Monochrome grounds, hairline rules, and a single intentional accent colour let content breathe.",
            "Chapter 3: The Companion Workflow" to "Sketch ideas on e-ink, review them on your phone, and carry open tasks effortlessly between screens.",
            "Chapter 4: Fast Page Turns" to "Responsive gestures and zero-flicker rendering make long reading sessions feel effortless.",
            "Chapter 5: Local First" to "Cached blobs keep your notebooks readable on flights, trains, and quiet weekends offline.",
            "Chapter 6: Epilogue" to "Close the screen, pick up the stylus, and write the next page."
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            val mime = "application/epub+zip".toByteArray(StandardCharsets.UTF_8)
            zos.putNextEntry(
                ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mime.size.toLong()
                    compressedSize = mime.size.toLong()
                    crc = CRC32().apply { update(mime) }.value
                }
            )
            zos.write(mime)
            zos.closeEntry()

            fun putText(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }

            putText(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
            )

            val manifest = StringBuilder()
            val spine = StringBuilder()
            chapters.forEachIndexed { idx, (heading, lead) ->
                val chNum = idx + 1
                val fname = "ch%02d.xhtml".format(chNum)
                manifest.append("""<item id="ch$chNum" href="$fname" media-type="application/xhtml+xml"/>""")
                spine.append("""<itemref idref="ch$chNum"/>""")
                val body = buildString {
                    append("<h1>$heading</h1>")
                    append("<p>$lead</p>")
                    for (p in 1..10) {
                        append(
                            "<p>Section $chNum.$p — This locally seeded EPUB book lets you test chapter pagination, " +
                                "dark/light page inversion, bookmarks, and swipe navigation across multiple pages without needing an external download.</p>"
                        )
                    }
                }
                putText(
                    "OEBPS/$fname",
                    """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>$heading</title></head><body>$body</body></html>"""
                )
            }

            putText(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>The Paper Notebook Manifesto</dc:title><dc:language>en</dc:language></metadata><manifest>$manifest</manifest><spine>$spine</spine></package>"""
            )
        }
        return out.toByteArray()
    }
}
