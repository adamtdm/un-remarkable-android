package com.unremarkable.core.cloud

import com.unremarkable.core.model.AuthTokens
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.DocumentMetadata
import com.unremarkable.core.model.Entry
import com.unremarkable.core.model.InMemorySyncRepository
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.RmBinaryParser
import com.unremarkable.core.render.RmWriter
import com.unremarkable.core.render.TypedParagraph
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlin.test.assertNotNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class NotebookSyncTest {

    private lateinit var server: MockWebServer

    @BeforeEach
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun `pageOrderKey produces fixed-width lexicographically sorted keys`() {
        val keys = (0 until 60).map { TypedNotebook.pageOrderKey(it) }
        assertEquals("baaa", keys[0])
        assertEquals("baab", keys[1])
        assertEquals("baba", keys[26])
        assertEquals(keys.sorted(), keys)
    }

    @Test
    fun `TypedNotebook files produce valid content metadata pagedata tags and rm pages`() {
        val now = 1730900000000L
        val (files, pageIds) = TypedNotebook.files(
            docId = "doc-1",
            title = "Plan",
            parentId = "folder-a",
            pages = listOf(
                listOf(TypedParagraph("A", ParagraphStyle.HEADING)),
                listOf(TypedParagraph("B", ParagraphStyle.CHECKBOX))
            ),
            tags = listOf(TypedNotebook.ContentTag("un-remarkable:meeting-pending", now)),
            nowMs = now
        )

        assertEquals(2, pageIds.size)
        assertEquals(2, files.count { it.name.endsWith(".rm") })

        val content = files.single { it.name == "doc-1.content" }
        val meta = files.single { it.name == "doc-1.metadata" }
        val pagedata = files.single { it.name == "doc-1.pagedata" }
        assertEquals("P Blank\nP Blank\n", String(pagedata.data, StandardCharsets.UTF_8))

        val parsed = DocumentMetadata.parseFromRaw(
            String(meta.data, StandardCharsets.UTF_8),
            String(content.data, StandardCharsets.UTF_8)
        )
        assertEquals("Plan", parsed.visibleName)
        assertEquals("folder-a", parsed.parent)
        assertEquals("notebook", parsed.fileType)
        assertEquals(2, parsed.pages.size)
        assertEquals(listOf("un-remarkable:meeting-pending"), parsed.tags)

        // Verify .content tags JSON structure matches [{"name", "timestamp"}]
        val contentJson = Json.parseToJsonElement(String(content.data, StandardCharsets.UTF_8)).jsonObject
        val tagObj = contentJson["tags"]!!.jsonArray.single().jsonObject
        assertEquals("un-remarkable:meeting-pending", tagObj["name"]!!.jsonPrimitive.content)
        assertEquals(now.toString(), tagObj["timestamp"]!!.jsonPrimitive.content)

        val firstRm = files.single { it.name == "doc-1/${parsed.pages[0].pageId}.rm" }
        val page0 = assertNotNull(RmBinaryParser.parse(firstRm.data))
        assertEquals("A", page0.typedParagraphs.single().text)
        assertEquals(ParagraphStyle.HEADING, page0.typedParagraphs.single().style)
    }

    @Test
    fun `TypedNotebook appendingPages sorts new pages after existing and marks removed deleted`() {
        val initial = """
            {"cPages":{"lastOpened":{"timestamp":"0:0","value":""},"pages":[
              {"id":"p1","idx":{"timestamp":"1:2","value":"ba"},"scrollTime":{"timestamp":"1:5","value":"x"}},
              {"id":"p2","idx":{"timestamp":"1:3","value":"bb"}}]},"pageCount":2}
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val once = TypedNotebook.appendingPages(initial, newPageIds = listOf("n1", "n2"))
        var meta = DocumentMetadata.parseFromRaw(null, String(once, StandardCharsets.UTF_8))
        assertEquals(listOf("p1", "p2", "n1", "n2"), meta.pages.map { it.pageId })
        assertEquals(4, meta.pageCount)

        val twice = TypedNotebook.appendingPages(once, newPageIds = listOf("n3"), removing = listOf("n1", "n2"))
        meta = DocumentMetadata.parseFromRaw(null, String(twice, StandardCharsets.UTF_8))
        assertEquals(listOf("p1", "p2", "n3"), meta.pages.map { it.pageId })
        assertEquals(3, meta.pageCount)
    }

    @Test
    fun `createTypedNotebook pushes over sync15 when online and keeps localOnly when offline`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository().apply { saveRoot("old-root", 3) }
        val blobStore = FileBlobStore(tempDir)
        val engine = buildEngine(blobStore, repository)

        // Online creation: 1 page -> 4 files (.rm, .pagedata, .content, .metadata) + .docSchema + root.docSchema + updateRoot
        enqueueRoot("old-root", 3)
        enqueue("4\n0:.:0:0\n")
        repeat(6) { enqueue() }
        enqueue("""{"generation":4}""")

        val created = engine.createTypedNotebook(
            title = "Weekly Notes",
            markdown = "# Weekly Notes\n- [ ] Ship writer",
            parentId = "work-folder",
            tags = listOf(TypedNotebook.ContentTag("un-remarkable:meeting-pending", 1730900000000L)),
            docId = "nb-1",
            nowMs = 1730900000000L
        )
        assertFalse(created.localOnly, engine.lastNotebookSyncError)
        assertEquals("nb-1", created.id)
        assertEquals("notebook", created.fileType)
        assertEquals(listOf("un-remarkable:meeting-pending"), created.tags)
        assertEquals(4L, repository.getLocalGeneration())

        val reqs = drainRequests()
        assertNotNull(reqs.singleOrNull { it.method == "PUT" && it.getHeader("rm-filename") == "nb-1.content" })
        assertNotNull(reqs.singleOrNull { it.method == "PUT" && it.getHeader("rm-filename") == "nb-1.metadata" })
        assertNotNull(reqs.singleOrNull { it.method == "PUT" && it.getHeader("rm-filename") == "nb-1.pagedata" })
        assertNotNull(reqs.singleOrNull { it.method == "PUT" && it.getHeader("rm-filename") == "nb-1.docSchema" })
        assertEquals("/sync/v3/root", reqs.last().path)

        // Offline creation (server rejects root fetch): stays localOnly = true and data is preserved
        server.enqueue(MockResponse().setResponseCode(400).setBody("offline"))
        val offlineDoc = engine.createTypedNotebook(
            title = "Offline Draft",
            markdown = "Saved while offline",
            docId = "nb-offline",
            nowMs = 1730900001000L
        )
        assertTrue(offlineDoc.localOnly)
        assertEquals("nb-offline", repository.getDocument("nb-offline")?.id)
        val offlineRmHash = offlineDoc.subfiles.entries.single { it.key.endsWith(".rm") }.value
        val offlinePage = assertNotNull(RmBinaryParser.parse(assertNotNull(blobStore.getBlob(offlineRmHash))))
        assertEquals("Saved while offline", offlinePage.typedParagraphs.single().text)
        drainRequests()

        // Next sync() pushes the localOnly notebook before pulling root
        enqueueRoot("root-4", 4)
        enqueue("4\n0:.:0:0\n")
        repeat(6) { enqueue() } // 4 files + .docSchema + root.docSchema
        enqueue("""{"generation":5}""")
        // Pull phase: getRoot returns same gen 5 with the pushed doc
        val pushedDoc = repository.getDocument("nb-offline")!!
        val pushedEntries = pushedDoc.subfiles.entries.map { (k, h) ->
            Entry(h, Entry.FILE_TYPE, k, 0, blobStore.getBlob(h)!!.size.toLong())
        }
        val (_, expectedDocHash) = IndexParser.buildDocSchema(pushedEntries, "4", "nb-offline")
        val rootAfter = IndexParser.formatIndex(
            listOf(Entry(expectedDocHash, Entry.DOC_TYPE, "nb-offline", pushedEntries.size, pushedEntries.sumOf { it.size })),
            "4",
            "."
        )
        val rootAfterHash = IndexParser.computeRootHash(rootAfter.toByteArray(StandardCharsets.UTF_8))
        enqueueRoot(rootAfterHash, 5)
        enqueue(rootAfter)

        val syncRes = engine.sync()
        assertTrue(syncRes is SyncResult.Success, "Unexpected sync result: $syncRes")
        val syncedOffline = repository.getDocument("nb-offline")
        assertNotNull(syncedOffline)
        assertFalse(syncedOffline!!.localOnly)
    }

    @Test
    fun `appendQuickNote creates Quick Notes notebook then appends in place preserving docId`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository()
        val blobStore = FileBlobStore(tempDir)
        // Offline client (unauthenticated) to exercise local-first behavior cleanly
        val url = server.url("/").toString().removeSuffix("/")
        val unauth = AuthManager(storage = InMemoryTokenStorage(AuthTokens()), authHost = url)
        val engine = SyncEngine(RMCloudClient(unauth, syncHost = url), blobStore, repository)

        val first = engine.appendQuickNote(
            text = "First thought",
            nowMs = 1730900000000L
        )
        assertEquals("Quick Notes", first.visibleName)
        assertEquals("notebook", first.fileType)
        assertTrue(first.localOnly)

        val second = engine.appendQuickNote(
            text = "- [ ] Follow up with team",
            nowMs = 1730903600000L
        )
        // Must update the same Quick Notes notebook in place, never creating a duplicate
        assertEquals(first.id, second.id)
        assertEquals(1, repository.getAllDocuments().count { it.visibleName == "Quick Notes" })

        val rmHash = second.subfiles.entries.single { it.key.endsWith(".rm") }.value
        val page = assertNotNull(RmBinaryParser.parse(assertNotNull(blobStore.getBlob(rmHash))))
        val texts = page.typedParagraphs.map { it.text }
        assertEquals("Quick Notes", texts.first())
        assertTrue(texts.contains("First thought"), "Missing first note in $texts")
        assertTrue(texts.contains("Follow up with team"), "Missing appended note in $texts")
        assertEquals(ParagraphStyle.CHECKBOX, page.typedParagraphs.last().style)
    }

    @Test
    fun `replacePageText and setDocumentTags update existing notebook in place over sync15`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository().apply { saveRoot("root-1", 1) }
        val blobStore = FileBlobStore(tempDir)
        val engine = buildEngine(blobStore, repository)

        val docId = "nb-edit"
        val (files, pageIds) = TypedNotebook.files(
            docId = docId,
            title = "Editable",
            pages = listOf(listOf(TypedParagraph("Original text", ParagraphStyle.PLAIN))),
            nowMs = 1000L
        )
        val local = TypedNotebook.persistLocally(
            docId = docId,
            title = "Editable",
            parentId = "",
            files = files,
            pageIds = pageIds,
            tags = emptyList(),
            nowMs = 1000L,
            blobStore = blobStore,
            localOnly = false
        )
        repository.upsertDocument(local)

        val docEntry = Entry(
            hash = local.hash,
            type = Entry.DOC_TYPE,
            docId = docId,
            subfiles = files.size,
            size = files.sumOf { it.data.size.toLong() }
        )
        val rootIndex1 = IndexParser.formatIndex(listOf(docEntry), "4", ".")

        // 1. Replace page 0 text
        enqueueRoot("root-1", 1)
        enqueue(rootIndex1)
        repeat(4) { enqueue() } // .rm, .metadata, .docSchema, root.docSchema
        enqueue("""{"generation":2}""")

        val edited = assertNotNull(engine.replacePageText(docId, 0, "# Updated\nLine two", nowMs = 2000L))
        assertEquals(docId, edited.id)
        assertFalse(edited.localOnly, engine.lastNotebookSyncError)

        val rmHash = edited.subfiles["$docId/${pageIds[0]}.rm"]!!
        val parsedPage = assertNotNull(RmBinaryParser.parse(blobStore.getBlob(rmHash)!!))
        assertEquals(listOf("Updated", "Line two"), parsedPage.typedParagraphs.map { it.text })
        assertEquals(ParagraphStyle.HEADING, parsedPage.typedParagraphs[0].style)

        val reqs1 = drainRequests()
        val rootPut1 = reqs1.single { it.method == "PUT" && it.getHeader("rm-filename") == "root.docSchema" }
        val rootHash2 = rootPut1.path!!.substringAfterLast('/')
        val rootIndex2 = rootPut1.body.readUtf8()

        // 2. Set tags in .content
        enqueueRoot(rootHash2, 2)
        enqueue(rootIndex2)
        repeat(4) { enqueue() } // .content, .metadata, .docSchema, root.docSchema
        enqueue("""{"generation":3}""")

        val tagged = assertNotNull(
            engine.setDocumentTags(
                docId = docId,
                tags = listOf(TypedNotebook.ContentTag("un-remarkable:meeting-pending", 3000L)),
                nowMs = 3000L
            )
        )
        assertEquals(docId, tagged.id)
        assertFalse(tagged.localOnly, engine.lastNotebookSyncError)
        assertEquals(listOf("un-remarkable:meeting-pending"), tagged.tags)

        val contentHash = tagged.subfiles["$docId.content"]!!
        val contentJson = Json.parseToJsonElement(String(blobStore.getBlob(contentHash)!!, StandardCharsets.UTF_8)).jsonObject
        val tagObj = contentJson["tags"]!!.jsonArray.single().jsonObject
        assertEquals("un-remarkable:meeting-pending", tagObj["name"]!!.jsonPrimitive.content)
        assertEquals("3000", tagObj["timestamp"]!!.jsonPrimitive.content)
    }

    @Test
    fun `offline append replays against newer tablet revision without losing either edit`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository().apply { saveRoot("root-1", 1) }
        val blobStore = FileBlobStore(tempDir)
        val engine = buildEngine(blobStore, repository)

        val docId = "quick-notes-1"
        val pageId = "page-1"
        val (filesV1, _) = TypedNotebook.files(
            docId = docId,
            title = "Quick Notes",
            pages = listOf(listOf(TypedParagraph("Quick Notes", ParagraphStyle.HEADING), TypedParagraph("Original"))),
            pageIds = listOf(pageId),
            nowMs = 1000L
        )
        val localV1 = TypedNotebook.persistLocally(
            docId = docId,
            title = "Quick Notes",
            parentId = "",
            files = filesV1,
            pageIds = listOf(pageId),
            tags = emptyList(),
            nowMs = 1000L,
            blobStore = blobStore,
            localOnly = false
        )
        repository.upsertDocument(localV1)

        // Append while offline (server rejects with 400) -> edit is queued in notebookEdits
        server.enqueue(MockResponse().setResponseCode(400).setBody("offline"))
        val offlineDoc = engine.appendQuickNote("Offline phone note", nowMs = 2000L)
        assertTrue(offlineDoc.localOnly)
        assertEquals(1, offlineDoc.notebookEdits.size)
        drainRequests()

        // Meanwhile the tablet appended "Tablet line" to the same page
        val originalRm = filesV1.single { it.name == "$docId/$pageId.rm" }.data
        val tabletRm = assertNotNull(RmWriter.appendingText(originalRm, listOf(TypedParagraph("Tablet line"))))
        val tabletFiles = filesV1.map { if (it.name == "$docId/$pageId.rm") it.copy(data = tabletRm) else it }
        val tabletEntries = tabletFiles.map { f ->
            val h = IndexParser.computeRootHash(f.data)
            blobStore.putBlob(h, f.data)
            Entry(h, Entry.FILE_TYPE, f.name, 0, f.data.size.toLong())
        }
        val (tabletDocSchema, tabletDocHash) = IndexParser.buildDocSchema(tabletEntries, "4", docId)
        blobStore.putBlob(tabletDocHash, tabletDocSchema)
        val rootV2 = IndexParser.formatIndex(
            listOf(Entry(tabletDocHash, Entry.DOC_TYPE, docId, tabletEntries.size, tabletEntries.sumOf { it.size })),
            "4",
            "."
        )
        val rootV2Hash = IndexParser.computeRootHash(rootV2.toByteArray(StandardCharsets.UTF_8))

        // Next sync() pushes the queued append replayed on top of tabletRm!
        enqueueRoot(rootV2Hash, 2)
        enqueue(rootV2)
        repeat(4) { enqueue() } // updated .rm, .metadata, .docSchema, root.docSchema
        enqueue("""{"generation":3}""")
        // Pull phase sees gen 3 with same doc hash (we can return root-3 -> UpToDate or Success)
        // Return a clean root pointing to the new synced doc hash after push:
        // Use a Dispatcher or just enqueue rootV2 for push and inspect the PUT request!
        // Note: sync() calls getRoot() again in pull phase; let's check what we can verify via a second getRoot -> 400 isn't needed if we just test push via append/sync.
        // Actually, let's check pull phase by calling sync() where pull fails gracefully or succeeds:
        enqueueRoot("root-after", 3)
        server.enqueue(MockResponse().setResponseCode(400).setBody("stop after push"))
        engine.sync()

        val syncedDoc = assertNotNull(repository.getDocument(docId))
        assertFalse(syncedDoc.localOnly, engine.lastNotebookSyncError)
        assertTrue(syncedDoc.notebookEdits.isEmpty())

        val finalRmHash = assertNotNull(syncedDoc.subfiles["$docId/$pageId.rm"])
        val finalPage = assertNotNull(RmBinaryParser.parse(assertNotNull(blobStore.getBlob(finalRmHash))))
        val texts = finalPage.typedParagraphs.map { it.text }
        assertTrue(texts.contains("Original"), "Lost original text: $texts")
        assertTrue(texts.contains("Tablet line"), "Lost concurrent tablet edit: $texts")
        assertTrue(texts.contains("Offline phone note"), "Lost offline phone note: $texts")
    }

    private fun buildEngine(blobStore: BlobStore, repository: InMemorySyncRepository): SyncEngine {
        val url = server.url("/").toString().removeSuffix("/")
        val storage = InMemoryTokenStorage(AuthTokens(deviceToken = "device", userToken = "user"))
        return SyncEngine(RMCloudClient(AuthManager(storage = storage, authHost = url), syncHost = url), blobStore, repository)
    }

    private fun enqueue(body: String = "") {
        server.enqueue(MockResponse().setBody(body))
    }

    private fun enqueueRoot(hash: String, generation: Long, schema: String = "4") {
        enqueue("""{"hash":"$hash","generation":$generation,"schemaVersion":"$schema"}""")
    }

    private fun drainRequests(): List<RecordedRequest> = buildList {
        while (true) add(server.takeRequest(100, TimeUnit.MILLISECONDS) ?: break)
    }
}
