package com.unremarkable.android.companion

import com.unremarkable.core.cloud.CompanionClient
import com.unremarkable.core.cloud.CompanionException
import com.unremarkable.core.cloud.CompanionMeetingTranscriptLine
import com.unremarkable.core.cloud.SubmitMeetingRequest
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.concurrent.TimeUnit

class CompanionClientTest {

    private lateinit var server: MockWebServer
    private lateinit var baseUrl: String

    @BeforeEach
    fun setup() {
        server = MockWebServer()
        server.start()
        baseUrl = server.url("").toString().trimEnd('/')
    }

    @AfterEach
    fun teardown() {
        server.shutdown()
    }

    private fun newClient(token: String = ""): CompanionClient = CompanionClient(
        baseUrl = baseUrl,
        token = token,
        client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
    )

    @Test
    fun `getStatus parses contract v1 JSON and omits Authorization header even when token is set`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "contract": 1,
                      "app": "container",
                      "version": "0.9.2",
                      "auth_required": true,
                      "engine": true,
                      "capabilities": ["search", "tasks", "highlights", "meetings", "ask", "handwriting", "converter"],
                      "demo_mode": false,
                      "sync": {"status": "idle"}
                    }
                    """.trimIndent()
                )
        )

        val client = newClient(token = "super-secret-token")
        val status = client.getStatus()

        assertEquals(1, status.contract)
        assertEquals("container", status.app)
        assertEquals("0.9.2", status.version)
        assertTrue(status.authRequired)
        assertTrue(status.engine)
        assertTrue(status.hasCapability("ask"))
        assertTrue(status.hasCapability("SEARCH"))
        assertFalse(status.hasCapability("unknown"))

        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/status", req.path)
        assertNull(req.getHeader("Authorization"), "GET /api/status must never send Authorization header")
    }

    @Test
    fun `authed routes include Bearer token when configured and omit when blank`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"engine": true}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"engine": false}"""))

        val authedClient = newClient(token = "my-token-123")
        assertTrue(authedClient.getTaskEngineStatus().engine)
        val req1 = server.takeRequest()
        assertEquals("Bearer my-token-123", req1.getHeader("Authorization"))

        val openClient = newClient(token = "")
        assertFalse(openClient.getTaskEngineStatus().engine)
        val req2 = server.takeRequest()
        assertNull(req2.getHeader("Authorization"))
    }

    @Test
    fun `search parses contract JSON with marked snippets and query params`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "doc_id": "doc-1",
                        "title": "Architecture Notes",
                        "page_idx": 4,
                        "snippet": "Review the <mark>companion</mark> API contract",
                        "file_type": "notebook",
                        "score": 9.5
                      },
                      {
                        "doc_id": "doc-2",
                        "visible_name": "Legacy Title Field",
                        "page_idx": 1,
                        "snippet": "Fallback <mark>match</mark>",
                        "file_type": "pdf"
                      }
                    ]
                    """.trimIndent()
                )
        )

        val results = newClient(token = "tok").search(query = "companion", limit = 10, onlyNotes = true)
        assertEquals(2, results.size)
        assertEquals("doc-1", results[0].docId)
        assertEquals("Architecture Notes", results[0].title)
        assertEquals(4, results[0].pageIdx)
        assertEquals("Review the <mark>companion</mark> API contract", results[0].snippet)
        assertEquals("notebook", results[0].fileType)
        assertEquals(9.5, results[0].score, 0.001)
        assertEquals("Legacy Title Field", results[1].title)

        val req = server.takeRequest()
        assertEquals("/api/search?q=companion&limit=10&only_notes=true", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
    }

    @Test
    fun `tasks routes parse contract JSON and send expected payloads`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "id": "task-1",
                        "clean_text": "Ship Android companion client",
                        "status": "open",
                        "doc_id": "nb-1",
                        "doc_title": "Roadmap",
                        "page_idx": 2,
                        "provider": "todoist",
                        "external_id": "ext-42",
                        "created_at": 1796769346.5,
                        "completed_at": null
                      },
                      {
                        "id": "task-2",
                        "clean_text": "Verify live schema",
                        "status": "completed",
                        "doc_id": "nb-2",
                        "doc_name": "Notes",
                        "page_idx": 0,
                        "external_provider": "todoist",
                        "created_at": "2026-12-12T08:00:00Z",
                        "completed_at": 1796800306000
                      }
                    ]
                    """.trimIndent()
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(201)
                .setBody("""{"id": "android_stable_1", "clean_text": "Buy coffee", "status": "open"}""")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok": true}"""))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"id": "android_stable_1", "clean_text": "Buy oat milk", "status": "open"}""")
        )
        server.enqueue(MockResponse().setResponseCode(204))

        val client = newClient(token = "t")

        val listed = client.listTasks(status = "open")
        assertEquals(2, listed.size)
        assertEquals("Roadmap", listed[0].docTitle)
        assertEquals("todoist", listed[0].provider)
        assertEquals(1796769346500L, listed[0].createdAt)
        assertFalse(listed[0].isCompleted)
        assertEquals("Notes", listed[1].docTitle)
        assertTrue(listed[1].isCompleted)
        assertEquals(1796800306000L, listed[1].completedAt)
        assertEquals("/api/tasks?status=open", server.takeRequest().path)

        val added = client.addTask(text = "Buy coffee", id = "android_stable_1")
        assertEquals("android_stable_1", added.id)
        val addReq = server.takeRequest()
        assertEquals("POST", addReq.method)
        assertEquals("/api/tasks", addReq.path)
        assertTrue(addReq.body.readUtf8().contains(""""id":"android_stable_1""""))

        client.setTaskStatus("android_stable_1", completed = true)
        val statusReq = server.takeRequest()
        assertEquals("POST", statusReq.method)
        assertEquals("/api/tasks/android_stable_1/status", statusReq.path)
        assertEquals("""{"status":"completed"}""", statusReq.body.readUtf8())

        val edited = client.editTask("android_stable_1", "Buy oat milk")
        assertEquals("Buy oat milk", edited?.cleanText)
        val editReq = server.takeRequest()
        assertEquals("PATCH", editReq.method)
        assertEquals("/api/tasks/android_stable_1", editReq.path)
        assertEquals("""{"text":"Buy oat milk"}""", editReq.body.readUtf8())

        client.deleteTask("android_stable_1")
        val deleteReq = server.takeRequest()
        assertEquals("DELETE", deleteReq.method)
        assertEquals("/api/tasks/android_stable_1", deleteReq.path)
    }

    @Test
    fun `highlights parses contract page_idx and live page fallback`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "books": [
                        {
                          "doc_id": "book-1",
                          "title": "Strategy Book",
                          "last_opened": "1796293219217",
                          "highlights": [
                            {"page_idx": 3, "text": "Contract highlight", "color": "yellow"},
                            {"page": 2, "text": "Legacy 1-based page", "color": "rgba(242, 158, 255, 1.000)"}
                          ]
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val resp = newClient().getHighlights()
        assertEquals(1, resp.books.size)
        val book = resp.books[0]
        assertEquals("book-1", book.docId)
        assertEquals("Strategy Book", book.title)
        assertEquals(2, book.highlights.size)
        assertEquals(3, book.highlights[0].resolvedPageIndex)
        assertEquals(1, book.highlights[1].resolvedPageIndex)
    }

    @Test
    fun `ask parses answer and tappable sources`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "answer": "You decided to ship v1.5.0 on Friday.",
                      "sources": [
                        {
                          "doc_id": "doc-plan",
                          "title": "Release Plan",
                          "page_idx": 5,
                          "snippet": "Ship v1.5.0 on Friday after tests pass."
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val resp = newClient(token = "t").ask(question = "When do we ship?", docIds = listOf("doc-plan"))
        assertEquals("You decided to ship v1.5.0 on Friday.", resp.answer)
        assertEquals(1, resp.sources.size)
        assertEquals("doc-plan", resp.sources[0].docId)
        assertEquals(5, resp.sources[0].pageIdx)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/ask", req.path)
        val body = req.body.readUtf8()
        assertTrue(body.contains(""""question":"When do we ship?""""))
        assertTrue(body.contains(""""doc_ids":["doc-plan"]"""))
    }

    @Test
    fun `meetings submit, list and get parse contract JSON`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setBody("""{"id": "mtg-1", "status": "processing"}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {"id": "mtg-1", "title": "Weekly Sync", "started_at": "2026-12-12T09:00:00Z", "status": "done", "doc_id": "doc-mtg-1"}
                    ]
                    """.trimIndent()
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": "mtg-1",
                      "title": "Weekly Sync",
                      "started_at": "2026-12-12T09:00:00Z",
                      "ended_at": "2026-12-12T09:30:00Z",
                      "status": "done",
                      "doc_id": "doc-mtg-1",
                      "markdown": "# Weekly Sync",
                      "summary": {
                        "overview": "Aligned on v1.5.0",
                        "decisions": ["Use WorkManager"],
                        "actions": [{"owner": "Me", "text": "Merge PR"}],
                        "questions": ["Any blocker?"]
                      }
                    }
                    """.trimIndent()
                )
        )

        val client = newClient(token = "t")
        val submitted = client.submitMeeting(
            SubmitMeetingRequest(
                id = "mtg-1",
                title = "Weekly Sync",
                startedAt = "2026-12-12T09:00:00Z",
                endedAt = "2026-12-12T09:30:00Z",
                attendees = listOf("Alice", "Me"),
                notes = "Agenda notes",
                transcript = listOf(CompanionMeetingTranscriptLine(speaker = "Me", start = 12.5, text = "Hello"))
            )
        )
        assertEquals("mtg-1", submitted.id)
        assertEquals("processing", submitted.status)
        assertEquals("/api/meetings", server.takeRequest().path)

        val list = client.listMeetings()
        assertEquals(1, list.size)
        assertEquals("doc-mtg-1", list[0].docId)
        assertEquals("/api/meetings", server.takeRequest().path)

        val detail = client.getMeeting("mtg-1")
        assertNotNull(detail.summary)
        assertEquals("Aligned on v1.5.0", detail.summary?.overview)
        assertEquals("Merge PR", detail.summary?.actions?.first()?.text)
        assertEquals("/api/meetings/mtg-1", server.takeRequest().path)
    }

    @Test
    fun `handwriting single page and all pages routes parse responses`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"text": "Hello handwritten world", "engine": "remarkable"}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"pages": [{"page_idx": 0, "text": "Page one"}, {"page_idx": 1, "text": "Page two"}]}""")
        )

        val client = newClient(token = "t")
        val page = client.convertHandwritingPage("doc-9", 2, language = "en_GB")
        assertEquals("Hello handwritten world", page.text)
        assertEquals("remarkable", page.engine)
        val req1 = server.takeRequest()
        assertEquals("/api/documents/doc-9/pages/2/handwriting", req1.path)
        assertTrue(req1.body.readUtf8().contains("en_GB"))

        val all = client.convertHandwritingAllPages("doc-9")
        assertEquals(2, all.pages.size)
        assertEquals("Page two", all.pages[1].text)
        val req2 = server.takeRequest()
        assertEquals("/api/documents/doc-9/pages/0/handwriting?all=1", req2.path)
    }

    @Test
    fun `error mapping handles 401, 409, 503, 422, and unreachable network`() = runTest {
        val client = newClient()

        // 401 -> Token needed
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail": "token required"}"""))
        val e401 = assertThrows<CompanionException.Unauthorized> { client.listTasks() }
        assertEquals("Token needed", e401.userMessage)

        // 409 -> EngineOff
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"detail": "Task engine is disabled"}"""))
        val e409 = assertThrows<CompanionException.EngineOff> { client.addTask("Test") }
        assertEquals("Task engine is disabled", e409.userMessage)

        // 503 -> FeatureUnavailable
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"detail": "AI provider not configured"}"""))
        val e503 = assertThrows<CompanionException.FeatureUnavailable> { client.ask("Hello?") }
        assertEquals("AI provider not configured", e503.userMessage)

        // 422 -> HttpError preserving detail
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"detail": "question is required"}"""))
        val e422 = assertThrows<CompanionException.HttpError> { client.ask("") }
        assertEquals(422, e422.statusCode)
        assertEquals("question is required", e422.userMessage)

        // Network unreachable
        server.shutdown()
        val eNet = assertThrows<CompanionException.Unreachable> { client.getStatus() }
        assertEquals("Companion unreachable", eNet.userMessage)
    }

    @Test
    fun `rejects non-v1 contract, malformed JSON, invalid URLs and invalid tokens`() = runTest {
        // Non-v1 contract
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"contract": 0, "app": "container"}"""))
        val eContract = assertThrows<CompanionException.InvalidConfiguration> { newClient().getStatus() }
        assertEquals("Companion API v1 required", eContract.userMessage)

        // Malformed JSON
        server.enqueue(MockResponse().setResponseCode(200).setBody("""not json"""))
        assertThrows<CompanionException.InvalidResponse> { newClient().getHighlights() }

        // Invalid URL with credentials or query
        assertThrows<CompanionException.InvalidConfiguration> {
            CompanionClient.validate("http://user:pass@127.0.0.1:8099", "")
        }
        assertThrows<CompanionException.InvalidConfiguration> {
            CompanionClient.validate("http://127.0.0.1:8099?foo=bar", "")
        }

        // Invalid token containing newline/spaces
        assertThrows<CompanionException.InvalidConfiguration> {
            CompanionClient.validate("http://127.0.0.1:8099", "bad\ntoken")
        }
    }

    @Test
    fun `convertOnCompanion uploads with device, quality, and push=false, polls the job and downloads the PDF`() = runTest {
        val pdf = "%PDF-1.7 fake".toByteArray()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok": true, "job_id": "job-1"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"job_id": "job-1", "status": "processing"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"job_id": "job-1", "status": "done", "error": ""}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(pdf)))

        val out = newClient(token = "secret").convertOnCompanion(
            fileName = "Novel.epub",
            bytes = "epub-bytes".toByteArray(),
            device = "rm2",
            qualityStop = 4,
            splitSpreads = true,
            mangaMode = false
        )
        assertTrue(out.contentEquals(pdf))

        val upload = server.takeRequest()
        assertEquals("POST", upload.method)
        assertEquals("/api/converter/upload", upload.path)
        assertEquals("Bearer secret", upload.getHeader("Authorization"))
        val form = upload.body.readUtf8()
        assertTrue(form.contains("filename=\"Novel.epub\""))
        assertTrue(form.contains("name=\"device\"") && form.contains("rm2"))
        assertTrue(form.contains("name=\"quality_stop\"") && form.contains("4"))
        assertTrue(form.contains("name=\"split_spreads\"") && form.contains("true"))
        assertTrue(form.contains("name=\"manga_mode\"") && form.contains("false"))
        assertTrue(form.contains("name=\"push\"") && form.contains("false"))
        assertEquals("/api/converter/jobs/job-1", server.takeRequest().path)
        assertEquals("/api/converter/jobs/job-1", server.takeRequest().path)
        assertEquals("/api/converter/jobs/job-1/download", server.takeRequest().path)
    }

    @Test
    fun `convertOnCompanion surfaces the companion's conversion error`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok": true, "job_id": "job-2"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status": "error", "error": "LibreOffice couldn't convert this .pptx file"}"""))
        val e = assertThrows<CompanionException.HttpError> { newClient().convertOnCompanion("Deck.pptx", ByteArray(3)) }
        assertEquals("LibreOffice couldn't convert this .pptx file", e.userMessage)
    }
}
