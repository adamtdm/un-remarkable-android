package com.unremarkable.core.cloud

import com.unremarkable.core.model.AuthTokens
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.Entry
import com.unremarkable.core.model.InMemorySyncRepository
import com.unremarkable.core.model.PageRef
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.TimeUnit

class SyncEngineTest {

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
    fun `sync downloads manifests populates cPages and skips unchanged docs incrementally`(@TempDir tempDir: File) = runBlocking {
        val serverUrl = server.url("").toString().removeSuffix("/")
        val storage = InMemoryTokenStorage(
            AuthTokens(deviceToken = "dev-token", userToken = "user-token")
        )
        val auth = AuthManager(storage = storage, authHost = serverUrl)
        val client = RMCloudClient(auth = auth, syncHost = serverUrl)
        val blobStore = FileBlobStore(tempDir)
        val repository = InMemorySyncRepository()

        // Seed an unpushed local-only note (no blob yet) to ensure sync never wipes local documents
        repository.upsertDocument(
            DocumentItem(
                id = "local-note-1",
                visibleName = "Offline Meeting Note",
                pageCount = 2,
                localOnly = true
            )
        )

        val engine = SyncEngine(client, blobStore, repository)

        // 1. Root info response: generation 10
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"hash": "root-hash-1", "generation": 10, "schemaVersion": "4"}""")
        )

        // 2. Root manifest: 1 document
        val rootManifest = """
            4
            0:.:1:200
            doc1-hash:80000000:doc-uuid-1:1:200
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(rootManifest))

        // 3. Document manifest for doc-uuid-1: has .content and .rm subfile (payload NOT eagerly downloaded)
        val docManifest = """
            4
            0:.:2:5100
            content-hash-1:0:doc-uuid-1.content:0:100
            rm-hash-1:0:doc-uuid-1/page-a.rm:0:5000
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(docManifest))

        // 4. .content JSON body with cPages
        val contentJson = """
            {
                "visibleName": "Meeting Notes",
                "type": "DocumentType",
                "parent": "",
                "lastModified": "1730500000000",
                "pinned": true,
                "deleted": false,
                "fileType": "notebook",
                "cPages": {
                    "pages": [
                        {"id": "page-a", "idx": {"value": "ba"}}
                    ]
                },
                "tags": ["Meeting", "Action"]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(contentJson))

        val result = engine.sync()
        assertTrue(result is SyncResult.Success)
        val success = result as SyncResult.Success
        assertEquals(1, success.syncedDocs)
        assertEquals(10L, success.generation)

        val doc = repository.getDocument("doc-uuid-1")
        assertNotNull(doc)
        assertEquals("Meeting Notes", doc?.visibleName)
        assertTrue(doc?.pinned == true)
        assertEquals(1, doc?.pageCount)
        assertEquals(listOf(PageRef("page-a", -1)), doc?.pages)
        assertEquals(listOf("Meeting", "Action"), doc?.tags)

        // Local-only document must NOT be wiped by remote deletion pass
        assertNotNull(repository.getDocument("local-note-1"))

        // Verify incremental sync when root changes to generation 11 with a 2nd doc:
        // doc-uuid-1 has the SAME hash (doc1-hash) so zero subfile requests are made for doc-uuid-1!
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"hash": "root-hash-2", "generation": 11, "schemaVersion": "4"}""")
        )
        val rootManifest2 = """
            4
            0:.:2:300
            doc1-hash:80000000:doc-uuid-1:1:200
            folder-hash:80000000:folder-1:1:100
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(rootManifest2))
        val folderManifest = """
            4
            0:.:1:80
            folder-meta-hash:0:folder-1.metadata:0:80
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(folderManifest))
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"visibleName":"Projects","type":"CollectionType","lastModified":"1730600000000"}""")
        )

        val incResult = engine.sync()
        assertTrue(incResult is SyncResult.Success)
        assertEquals(true, repository.getDocument("folder-1")?.isFolder)
        assertEquals("Meeting Notes", repository.getDocument("doc-uuid-1")?.visibleName)

        // Verify UpToDate when root hash & generation match
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"hash": "root-hash-2", "generation": 11, "schemaVersion": "4"}""")
        )
        assertTrue(engine.sync() is SyncResult.UpToDate)
    }

    @Test
    fun `sync pushes localOnly folder to cloud before pulling root`(@TempDir tempDir: File) = runBlocking {
        val serverUrl = server.url("").toString().removeSuffix("/")
        val storage = InMemoryTokenStorage(
            AuthTokens(deviceToken = "dev-token", userToken = "user-token")
        )
        val auth = AuthManager(storage = storage, authHost = serverUrl)
        val client = RMCloudClient(auth = auth, syncHost = serverUrl)
        val blobStore = FileBlobStore(tempDir)
        val repository = InMemorySyncRepository()

        repository.upsertDocument(
            DocumentItem(
                id = "folder-meeting-1",
                visibleName = "Meeting Notes",
                parent = "",
                isFolder = true,
                lastModified = 1730700000000L,
                localOnly = true
            )
        )

        val engine = SyncEngine(client, blobStore, repository)

        // Read the root and its schema before uploading folder blobs.
        enqueueRoot("initial-root", 1, "3")
        enqueue("3\n")
        enqueue()
        enqueue()
        // 5. putBlob(new root.docSchema)
        server.enqueue(MockResponse().setResponseCode(200))
        // 6. updateRoot()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"hash": "updated-root", "generation": 2}""")
        )

        // Subsequent pull phase:
        // 7. getRoot()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"hash": "updated-root", "generation": 2, "schemaVersion": "3"}""")
        )
        // 8. getRootIndex()
        val folderRootManifest = """
            3
            folder-doc-hash:80000000:folder-meeting-1:1:120
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(folderRootManifest))
        // 9. getBlob(folder-doc-hash)
        val folderManifest = """
            3
            folder-meta-hash:0:folder-meeting-1.metadata:0:120
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(folderManifest))
        // 10. getBlob(folder-meta-hash)
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"visibleName":"Meeting Notes","type":"CollectionType","parent":"","lastModified":"1730700000000"}""")
        )

        val res = engine.sync()
        assertTrue(res is SyncResult.Success)
        val syncedFolder = repository.getDocument("folder-meeting-1")
        assertNotNull(syncedFolder)
        assertEquals("Meeting Notes", syncedFolder?.visibleName)
        assertTrue(syncedFolder?.isFolder == true)
        assertFalse(syncedFolder?.localOnly ?: true)
    }

    @Test
    fun `sync retrieves lastOpenedPage from cloud metadata`(@TempDir tempDir: File) = runBlocking {
        val serverUrl = server.url("").toString().removeSuffix("/")
        val storage = InMemoryTokenStorage(
            AuthTokens(deviceToken = "dev-token", userToken = "user-token")
        )
        val auth = AuthManager(storage = storage, authHost = serverUrl)
        val client = RMCloudClient(auth = auth, syncHost = serverUrl)
        val blobStore = FileBlobStore(tempDir)
        val repository = InMemorySyncRepository()
        val engine = SyncEngine(client, blobStore, repository)

        // 1. Root info
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"hash": "root-h1", "generation": 20, "schemaVersion": "4"}""")
        )
        // 2. Root docSchema
        val rootIndex = """
            4
            0:.:1:200
            doc-h1:80000000:doc-book-1:1:200
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(rootIndex))

        // 3. Doc docSchema
        val docIndex = """
            4
            0:.:1:150
            meta-h1:0:doc-book-1.metadata:0:150
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(docIndex))

        // 4. .metadata with lastOpenedPage = 14
        val metaJson = """
            {
                "visibleName": "Science Fiction Novel",
                "type": "DocumentType",
                "lastModified": "1730800000000",
                "lastOpened": "1730805000000",
                "lastOpenedPage": 14,
                "pinned": false
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(metaJson))

        val result = engine.sync()
        assertTrue(result is SyncResult.Success)

        val doc = repository.getDocument("doc-book-1")
        assertNotNull(doc)
        assertEquals("Science Fiction Novel", doc?.visibleName)
        assertEquals(14, doc?.lastOpenedPage)
    }

    @Test
    fun `updateRemotePosition updates metadata content and broadcasts root update`(@TempDir tempDir: File) = runBlocking {
        val serverUrl = server.url("").toString().removeSuffix("/")
        val storage = InMemoryTokenStorage(
            AuthTokens(deviceToken = "dev-token", userToken = "user-token")
        )
        val auth = AuthManager(storage = storage, authHost = serverUrl)
        val client = RMCloudClient(auth = auth, syncHost = serverUrl)
        val blobStore = FileBlobStore(tempDir)
        val repository = InMemorySyncRepository()
        val engine = SyncEngine(client, blobStore, repository)

        repository.saveRoot("root-h1", 10L)

        val docId = "doc-uuid-99"
        repository.upsertDocument(
            DocumentItem(
                id = docId,
                visibleName = "Reading Book",
                lastOpenedPage = 0,
                pageCount = 10,
                hash = "doc-schema-h1",
                subfiles = mapOf("$docId.metadata" to "meta-h1", "$docId.content" to "content-h1")
            )
        )

        // 1. getRoot()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"hash": "root-h1", "generation": 10, "schemaVersion": "4"}""")
        )
        // 2. getRootIndex() (download root.docSchema)
        val rootIndex = """
            4
            0:.:1:200
            doc-schema-h1:80000000:$docId:1:200
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(rootIndex))

        // 3. getBlob(docEntry.hash, doc-uuid-99.docSchema)
        val docIndex = """
            4
            0:.:2:200
            meta-h1:0:$docId.metadata:0:100
            content-h1:0:$docId.content:0:100
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(docIndex))

        // 4. getBlob(metaEntry.hash, doc-uuid-99.metadata)
        val metaJson = """{"visibleName":"Reading Book","type":"DocumentType","lastOpenedPage":0}"""
        server.enqueue(MockResponse().setResponseCode(200).setBody(metaJson))

        // 5. putBlob(newMetaHash)
        server.enqueue(MockResponse().setResponseCode(200))

        // 6. getBlob(contentEntry.hash, doc-uuid-99.content)
        val contentJson = """
            {
                "cPages": {
                    "pages": [
                        {"id": "page-0", "idx": {"value": "aa"}},
                        {"id": "page-1", "idx": {"value": "ab"}},
                        {"id": "page-2", "idx": {"value": "ac"}}
                    ]
                }
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(contentJson))

        // 7. putBlob(newContentHash)
        server.enqueue(MockResponse().setResponseCode(200))

        // 8. putBlob(newDocHash, doc-uuid-99.docSchema)
        server.enqueue(MockResponse().setResponseCode(200))

        // 9. putBlob(newRootHash, root.docSchema)
        server.enqueue(MockResponse().setResponseCode(200))

        // 10. updateRoot()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"hash": "new-root-h2", "generation": 11}""")
        )

        // User reads to page index 2 (Page 3)
        val success = engine.updateRemotePosition(docId, 2)
        assertTrue(success, engine.lastPositionSyncError)

        // The uploaded .docSchema must be named by the sha256 of its own bytes and carry the doc UUID header
        val requests = (0 until server.requestCount).map { server.takeRequest() }
        val docSchemaPut = requests.single { it.method == "PUT" && it.getHeader("rm-filename") == "$docId.docSchema" }
        val docSchemaBody = docSchemaPut.body.readByteArray()
        val uploadedHash = docSchemaPut.path!!.substringAfterLast('/')
        assertEquals(IndexParser.computeRootHash(docSchemaBody), uploadedHash)
        assertTrue(String(docSchemaBody, Charsets.UTF_8).lines()[1].startsWith("0:$docId:2:"))

        // Root entry for the doc must point at the new doc index with updated subfile count/size
        val rootPut = requests.single { it.method == "PUT" && it.getHeader("rm-filename") == "root.docSchema" }
        val rootLines = rootPut.body.readUtf8().lines()
        assertEquals("0:.:1:${rootLines[2].split(":")[4]}", rootLines[1])
        assertTrue(rootLines[2].startsWith("$uploadedHash:80000000:$docId:2:"))

        // Metadata keeps existing fields and gains the new page
        val metaPut = requests.single { it.method == "PUT" && it.getHeader("rm-filename") == "$docId.metadata" }
        val metaBody = metaPut.body.readUtf8()
        assertTrue(metaBody.contains("\"lastOpenedPage\":2"))
        assertTrue(metaBody.contains("\"visibleName\":\"Reading Book\""))

        // .content cPages.lastOpened points at the 3rd page id
        val contentPut = requests.single { it.method == "PUT" && it.getHeader("rm-filename") == "$docId.content" }
        assertTrue(contentPut.body.readUtf8().contains("\"lastOpened\":{\"value\":\"page-2\""))

        val updatedDoc = repository.getDocument(docId)
        assertNotNull(updatedDoc)
        assertEquals(2, updatedDoc?.lastOpenedPage)
        assertEquals(rootPut.path!!.substringAfterLast('/'), repository.getLocalRootHash())
        assertEquals(11L, repository.getLocalGeneration())
        assertFalse(repository.getPendingPageSyncDocIds().contains(docId))
    }

    @Test
    fun `folder creation uses the v4 document header and content hash`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository()
        repository.saveRoot("old-root", 9)
        val engine = engine(FileBlobStore(tempDir), repository)
        val folder = DocumentItem(id = "folder", visibleName = "Projects", parent = "work", isFolder = true, localOnly = true)
        enqueueRoot("tablet-root", 10)
        enqueue("4\n0:.:0:0\n")
        repeat(3) { enqueue() }
        enqueue("""{"generation":11}""")

        assertTrue(engine.pushFolderCreation(folder))

        val requests = requests()
        assertEquals(listOf("GET", "GET", "PUT", "PUT", "PUT", "PUT"), requests.map { it.method })
        val metadata = requests.blobUpload("folder.metadata")
        val schema = requests.blobUpload("folder.docSchema")
        val bytes = schema.body.readByteArray()
        assertEquals(FileBlobStore.sha256(bytes), schema.blobHash())
        assertEquals(listOf("4", "0:folder:1:${metadata.body.size}"), bytes.decodeToString().lines().take(2))
        val entry = IndexParser.parseIndex(bytes).first.single()
        assertEquals("folder.metadata", entry.docId)
        assertEquals(metadata.blobHash(), entry.hash)
        val root = requests.blobUpload("root.docSchema")
        assertEquals(schema.blobHash(), IndexParser.parseIndex(root.body.readUtf8()).first.single().hash)
        assertRootCommit(requests, root.blobHash(), 10)
        assertEquals(schema.blobHash(), repository.getDocument(folder.id)?.hash)
        assertEquals("old-root", repository.getLocalRootHash())
        assertEquals(9L, repository.getLocalGeneration())
    }

    @Test
    fun `position push against newer root pulls missed document and tablet rename on next sync`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository().apply {
            saveRoot("old-root", 10)
            upsertDocument(DocumentItem(id = "book", visibleName = "Old name", hash = "old-book"))
            markPageSyncPending("book")
        }
        val blobStore = FileBlobStore(tempDir)
        val engine = engine(blobStore, repository)
        val tabletBook = cachedRemoteDocument(blobStore, "book", "Name from tablet")
        val missedBook = cachedRemoteDocument(blobStore, "missed", "Added on tablet")
        enqueueRoot("tablet-root", 11)
        enqueue(IndexParser.formatIndex(listOf(tabletBook, missedBook)))
        repeat(3) { enqueue() }
        enqueue("""{"generation":12}""")

        assertTrue(engine.updateRemotePosition("book", 2), engine.lastPositionSyncError)
        assertEquals("old-root", repository.getLocalRootHash())
        assertEquals(10L, repository.getLocalGeneration())
        assertNull(repository.getDocument("missed"))
        assertFalse(repository.getPendingPageSyncDocIds().contains("book"))
        val pushRequests = requests()
        val newRoot = pushRequests.blobUpload("root.docSchema").blobHash()
        assertRootCommit(pushRequests, newRoot, 11)
        enqueueRoot(newRoot, 12)

        assertEquals(SyncResult.Success(2, 12), engine.sync())
        assertEquals("Added on tablet", repository.getDocument("missed")?.visibleName)
        assertEquals("Name from tablet", repository.getDocument("book")?.visibleName)
        assertEquals(2, repository.getDocument("book")?.lastOpenedPage)
        assertEquals(newRoot, repository.getLocalRootHash())
        assertEquals(12L, repository.getLocalGeneration())
    }

    @Test
    fun `metadata patches merge rename pin move and trash into one root commit`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository().apply { saveRoot("old-root", 4) }
        val blobStore = FileBlobStore(tempDir)
        val engine = engine(blobStore, repository)
        val book = cachedRemoteDocument(blobStore, "book", "Draft")
        val toTrash = cachedRemoteDocument(blobStore, "trash-me", "Old notes")
        val untouched = cachedRemoteDocument(blobStore, "untouched", "Other")
        repository.upsertDocument(DocumentItem(id = "book", visibleName = "Draft", hash = book.hash))
        enqueueRoot("old-root", 4)
        enqueue(IndexParser.formatIndex(listOf(book, toTrash, untouched)))
        repeat(5) { enqueue() }
        enqueue("""{"generation":5}""")

        assertTrue(engine.updateRemoteMetadataBatch(listOf(
            MetadataPatch("book", visibleName = "Final"),
            MetadataPatch("book", pinned = true, parent = "archive"),
            MetadataPatch("trash-me", parent = "trash")
        )), engine.lastMetadataSyncError)

        val requests = requests()
        val bookMeta = Json.parseToJsonElement(requests.blobUpload("book.metadata").body.readUtf8()).jsonObject
        assertEquals("\"Final\"", bookMeta["visibleName"].toString())
        assertEquals("true", bookMeta["pinned"].toString())
        assertEquals("\"archive\"", bookMeta["parent"].toString())
        assertEquals("42", bookMeta["custom"].toString())
        val trashMeta = Json.parseToJsonElement(requests.blobUpload("trash-me.metadata").body.readUtf8()).jsonObject
        assertEquals("\"trash\"", trashMeta["parent"].toString())
        val root = requests.blobUpload("root.docSchema")
        val entries = IndexParser.parseIndex(root.body.readUtf8()).first.associateBy { it.docId }
        assertEquals(requests.blobUpload("book.docSchema").blobHash(), entries["book"]?.hash)
        assertEquals(requests.blobUpload("trash-me.docSchema").blobHash(), entries["trash-me"]?.hash)
        assertEquals(untouched, entries["untouched"])
        assertRootCommit(requests, root.blobHash(), 4)
        assertEquals(root.blobHash(), repository.getLocalRootHash())
        assertEquals(5L, repository.getLocalGeneration())
        val localBook = repository.getDocument("book")
        assertEquals("Final", localBook?.visibleName)
        assertEquals("archive", localBook?.parent)
        assertEquals(true, localBook?.pinned)
    }

    @Test
    fun `failed batch move does not commit root or publish partial local changes`(@TempDir tempDir: File) = runBlocking {
        val repository = InMemorySyncRepository().apply { saveRoot("old-root", 4) }
        val blobStore = FileBlobStore(tempDir)
        val first = cachedRemoteDocument(blobStore, "first", "First")
        val second = cachedRemoteDocument(blobStore, "second", "Second")
        repository.upsertDocument(DocumentItem(id = "first", visibleName = "First", hash = first.hash))
        enqueueRoot("old-root", 4)
        enqueue(IndexParser.formatIndex(listOf(first, second)))
        enqueue()
        enqueue()
        server.enqueue(MockResponse().setResponseCode(400).setBody("upload rejected"))

        assertFalse(engine(blobStore, repository).moveRemoteDocuments(listOf("first" to "folder", "second" to "trash")))

        val requests = requests()
        assertEquals(1, requests.count { it.method == "PUT" && it.getHeader("rm-filename") == "first.docSchema" })
        assertFalse(requests.any { it.method == "PUT" && it.path == "/sync/v3/root" })
        assertEquals("old-root", repository.getLocalRootHash())
        assertEquals(4L, repository.getLocalGeneration())
        assertEquals("", repository.getDocument("first")?.parent)
    }

    @Test
    fun `sync uploads localOnly EPUB with epub content-type and filename`(@TempDir tempDir: File) = runBlocking {
        val blobStore = FileBlobStore(tempDir)
        val repository = InMemorySyncRepository()
        val epubBytes = "PK\u0003\u0004fake-epub".toByteArray()
        val epubHash = FileBlobStore.sha256(epubBytes)
        blobStore.putBlob(epubHash, epubBytes)

        val localId = "local-epub-1"
        repository.upsertDocument(
            DocumentItem(
                id = localId,
                visibleName = "Dune",
                parent = "books-folder",
                fileType = "epub",
                hash = epubHash,
                subfiles = mapOf("$localId.epub" to epubHash),
                localOnly = true
            )
        )

        // 1. Upload response from /doc/v2/files
        enqueue("""{"docID":"cloud-epub-1"}""")
        // 2. Root info + root docSchema containing cloud-epub-1
        val cloudMetadata = """{"visibleName":"Dune","type":"DocumentType","parent":"books-folder"}""".encodeToByteArray()
        val cloudMetaHash = FileBlobStore.sha256(cloudMetadata)
        val cloudContent = """{"fileType":"epub"}""".encodeToByteArray()
        val cloudContentHash = FileBlobStore.sha256(cloudContent)
        val (cloudDocSchema, cloudDocHash) = IndexParser.buildDocSchema(
            listOf(
                Entry(cloudMetaHash, Entry.FILE_TYPE, "cloud-epub-1.metadata", 0, cloudMetadata.size.toLong()),
                Entry(cloudContentHash, Entry.FILE_TYPE, "cloud-epub-1.content", 0, cloudContent.size.toLong())
            ),
            "4",
            "cloud-epub-1"
        )
        val rootSchema = IndexParser.formatIndex(
            listOf(Entry(cloudDocHash, Entry.DOC_TYPE, "cloud-epub-1", 2, 100L))
        )
        enqueueRoot("root-after-epub", 12)
        enqueue(rootSchema)
        enqueue(String(cloudDocSchema))
        enqueue(String(cloudMetadata))
        enqueue(String(cloudContent))

        val result = engine(blobStore, repository).sync()
        assertTrue(result is SyncResult.Success)

        val reqs = requests()
        val uploadReq = reqs.single { it.method == "POST" && it.path == "/doc/v2/files" }
        assertEquals("application/epub+zip", uploadReq.getHeader("Content-Type"))
        val metaJson = String(java.util.Base64.getDecoder().decode(uploadReq.getHeader("rm-meta")))
        assertTrue(metaJson.contains("Dune.epub"))
        assertTrue(metaJson.contains("books-folder"))

        // Local placeholder is replaced by the synced cloud EPUB
        assertNull(repository.getDocument(localId))
        val synced = repository.getDocument("cloud-epub-1")
        assertNotNull(synced)
        assertEquals("epub", synced?.fileType)
        assertFalse(synced?.localOnly ?: true)
    }

    private fun engine(blobStore: BlobStore, repository: InMemorySyncRepository): SyncEngine {
        val url = server.url("/").toString().removeSuffix("/")
        val storage = InMemoryTokenStorage(AuthTokens(deviceToken = "device", userToken = "user"))
        return SyncEngine(RMCloudClient(AuthManager(storage = storage, authHost = url), syncHost = url), blobStore, repository)
    }

    private fun cachedRemoteDocument(store: BlobStore, id: String, name: String): Entry {
        val metadata = """{"visibleName":"$name","type":"DocumentType","custom":42}""".encodeToByteArray()
        val metaHash = FileBlobStore.sha256(metadata)
        store.putBlob(metaHash, metadata)
        val entry = Entry(metaHash, Entry.FILE_TYPE, "$id.metadata", 0, metadata.size.toLong())
        val (schema, hash) = IndexParser.buildDocSchema(listOf(entry), "4", id)
        store.putBlob(hash, schema)
        return Entry(hash, Entry.DOC_TYPE, id, 1, entry.size)
    }

    private fun enqueue(body: String = "") {
        server.enqueue(MockResponse().setBody(body))
    }

    private fun enqueueRoot(hash: String, generation: Long, schema: String = "4") {
        enqueue("""{"hash":"$hash","generation":$generation,"schemaVersion":"$schema"}""")
    }

    private fun requests(): List<RecordedRequest> = buildList {
        while (true) add(server.takeRequest(100, TimeUnit.MILLISECONDS) ?: break)
    }

    private fun List<RecordedRequest>.blobUpload(name: String): RecordedRequest =
        single { it.method == "PUT" && it.getHeader("rm-filename") == name }

    private fun RecordedRequest.blobHash(): String = path!!.substringAfterLast('/')

    private fun assertRootCommit(requests: List<RecordedRequest>, hash: String, generation: Long) {
        val commit = requests.single { it.method == "PUT" && it.path == "/sync/v3/root" }
        assertEquals(commit, requests.last())
        val expected = Json.parseToJsonElement("""{"hash":"$hash","generation":$generation,"broadcast":true}""")
        assertEquals(expected, Json.parseToJsonElement(commit.body.readUtf8()))
    }
}
