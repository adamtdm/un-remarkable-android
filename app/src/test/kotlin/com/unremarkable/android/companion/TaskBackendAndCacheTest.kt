package com.unremarkable.android.companion

import com.unremarkable.android.storage.TaskItem
import com.unremarkable.android.storage.TaskRepository
import com.unremarkable.android.ui.components.parseMarkedSnippetSegments
import com.unremarkable.core.cloud.CompanionClient
import com.unremarkable.core.cloud.CompanionHighlight
import com.unremarkable.core.cloud.CompanionHighlightBook
import com.unremarkable.core.cloud.CompanionSearchResult
import com.unremarkable.core.cloud.CompanionStatus
import com.unremarkable.core.cloud.CompanionTask
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

class TaskBackendAndCacheTest {

    @Test
    fun `CompanionCache persists status, tasks, highlights, search and unreachable timestamp across reloads`(@TempDir tempDir: File) {
        val file = File(tempDir, "companion_cache.json")
        val cache1 = CompanionCache(file)

        val status = CompanionStatus(
            contract = 1,
            app = "container",
            version = "0.9.0",
            engine = true,
            capabilities = listOf("search", "tasks", "highlights", "ask")
        )
        cache1.saveStatus(status, nowMs = 1_700_000_000_000L)
        cache1.saveTasks(
            listOf(CompanionTask(id = "t1", cleanText = "Cached task", status = "open")),
            nowMs = 1_700_000_000_000L
        )
        cache1.saveHighlights(
            listOf(
                CompanionHighlightBook(
                    docId = "d1",
                    title = "Book",
                    highlights = listOf(CompanionHighlight(pageIdx = 2, text = "Quote", color = "yellow"))
                )
            ),
            nowMs = 1_700_000_000_000L
        )
        cache1.saveSearch(
            query = "quote",
            results = listOf(CompanionSearchResult(docId = "d1", title = "Book", pageIdx = 2, snippet = "<mark>Quote</mark>")),
            nowMs = 1_700_000_000_000L
        )

        // Marking unreachable records first timestamp and preserves it on repeated failures
        val firstFailMs = Instant.parse("2026-12-12T14:35:00Z").toEpochMilli()
        val laterFailMs = Instant.parse("2026-12-12T14:40:00Z").toEpochMilli()
        assertEquals(firstFailMs, cache1.markUnreachable(firstFailMs))
        assertEquals(firstFailMs, cache1.markUnreachable(laterFailMs))

        val cache2 = CompanionCache(file)
        val snap = cache2.read()
        assertEquals("container", snap.lastStatus?.app)
        assertEquals(1, snap.lastTasks.size)
        assertEquals("Cached task", snap.lastTasks[0].cleanText)
        assertEquals(1, snap.lastHighlights.size)
        assertEquals("quote", snap.lastSearchQuery)
        assertEquals(1, snap.lastSearchResults.size)
        assertEquals(firstFailMs, snap.unreachableSinceMs)
        assertEquals(
            "Companion unreachable since 14:35",
            CompanionCache.unreachableBanner(firstFailMs, ZoneOffset.UTC)
        )

        // Saving fresh status clears unreachableSinceMs
        cache2.saveStatus(status, nowMs = laterFailMs)
        assertNull(cache2.read().unreachableSinceMs)
    }

    @Test
    fun `TaskBackendSelector chooses Local when no companion configured or companion engine is off`(@TempDir tempDir: File) = runTest {
        val repo = TaskRepository(File(tempDir, "tasks.json"))
        val cache = CompanionCache(File(tempDir, "cache.json"))
        val dummyClient = CompanionClient(baseUrl = "http://127.0.0.1:1")

        // 1. Not configured -> LocalTaskBackend
        val localBackend = TaskBackendSelector.select(
            connectionState = CompanionConnectionState.NotConfigured,
            taskRepository = repo,
            companionClient = dummyClient,
            companionCache = cache
        )
        assertTrue(localBackend is LocalTaskBackend)
        assertFalse(localBackend.isCompanionMode)
        assertFalse(localBackend.isReadOnly)

        val added = localBackend.addTask("Local only task")
        assertTrue(added is TaskOpResult.Success)
        assertEquals(1, localBackend.listTasks().size)

        // 2. Connected with engine = false -> LocalTaskBackend
        val engineOffStatus = CompanionStatus(contract = 1, app = "container", engine = false, capabilities = listOf("search"))
        val backendWhenEngineOff = TaskBackendSelector.select(
            connectionState = CompanionConnectionState.Connected(engineOffStatus, 1000L),
            taskRepository = repo,
            companionClient = dummyClient,
            companionCache = cache
        )
        assertTrue(backendWhenEngineOff is LocalTaskBackend)
    }

    @Test
    fun `TaskBackendSelector chooses CompanionOnline when connected with engine true and routes writes to API`(@TempDir tempDir: File) = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val repo = TaskRepository(File(tempDir, "tasks.json"))
            val cache = CompanionCache(File(tempDir, "cache.json"))
            val client = CompanionClient(baseUrl = baseUrl, token = "tok")
            val status = CompanionStatus(
                contract = 1,
                app = "container",
                engine = true,
                capabilities = listOf("tasks", "search")
            )

            val backend = TaskBackendSelector.select(
                connectionState = CompanionConnectionState.Connected(status, 1000L),
                taskRepository = repo,
                companionClient = client,
                companionCache = cache
            )
            assertTrue(backend is CompanionOnlineTaskBackend)
            assertTrue(backend.isCompanionMode)
            assertFalse(backend.isReadOnly)

            // List tasks from companion
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""[{"id":"c-1","clean_text":"Remote task","status":"open","doc_title":"Daily"}]""")
            )
            val listed = backend.listTasks()
            assertEquals(1, listed.size)
            assertEquals("Remote task", listed[0].text)
            assertEquals("Daily", listed[0].sourceDocName)
            assertEquals(0, repo.getAllTasks().size, "Companion tasks must not pollute local TaskRepository")

            // Add task sends stable ID to companion
            server.enqueue(
                MockResponse()
                    .setResponseCode(201)
                    .setBody("""{"id":"stable-42","clean_text":"New remote task","status":"open"}""")
            )
            val addRes = backend.addTask("New remote task", stableId = "stable-42")
            assertTrue(addRes is TaskOpResult.Success)
            val listReq = server.takeRequest()
            assertEquals("/api/tasks", listReq.path)
            val postReq = server.takeRequest()
            assertEquals("POST", postReq.method)
            assertTrue(postReq.body.readUtf8().contains(""""id":"stable-42""""))

            // Toggle complete hits /api/tasks/{id}/status
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{}"""))
            val toggleRes = backend.setTaskCompleted(listed[0], completed = true)
            assertTrue(toggleRes is TaskOpResult.Success)
            val statusReq = server.takeRequest()
            assertEquals("/api/tasks/c-1/status", statusReq.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `TaskBackendSelector serves cached tasks read-only when companion is unreachable and exposes notebook fallback seam`(@TempDir tempDir: File) = runTest {
        val repo = TaskRepository(File(tempDir, "tasks.json"))
        val cache = CompanionCache(File(tempDir, "cache.json"))
        val dummyClient = CompanionClient(baseUrl = "http://127.0.0.1:1")
        val status = CompanionStatus(contract = 1, app = "container", engine = true, capabilities = listOf("tasks"))
        cache.saveStatus(status, 1000L)
        cache.saveTasks(
            listOf(CompanionTask(id = "c-1", cleanText = "Offline visible task", status = "open")),
            1000L
        )
        val sinceMs = Instant.parse("2026-12-12T09:15:00Z").toEpochMilli()

        // Without fallback seam -> strictly read-only
        val readOnlyBackend = TaskBackendSelector.select(
            connectionState = CompanionConnectionState.Unreachable(sinceMs, "Companion unreachable", status),
            taskRepository = repo,
            companionClient = dummyClient,
            companionCache = cache,
            zoneId = ZoneOffset.UTC
        )
        assertTrue(readOnlyBackend is CompanionOfflineTaskBackend)
        assertTrue(readOnlyBackend.isReadOnly)
        assertEquals("Companion unreachable since 09:15", readOnlyBackend.unreachableBanner)

        val cachedTasks = readOnlyBackend.listTasks()
        assertEquals(1, cachedTasks.size)
        assertEquals("Offline visible task", cachedTasks[0].text)

        val addBlocked = readOnlyBackend.addTask("Should not queue")
        assertTrue(addBlocked is TaskOpResult.ReadOnly)
        val tickBlocked = readOnlyBackend.setTaskCompleted(cachedTasks[0], true)
        assertTrue(tickBlocked is TaskOpResult.ReadOnly)
        val editBlocked = readOnlyBackend.editTask("c-1", "Edited")
        assertTrue(editBlocked is TaskOpResult.ReadOnly)
        val deleteBlocked = readOnlyBackend.deleteTask(cachedTasks[0])
        assertTrue(deleteBlocked is TaskOpResult.ReadOnly)
        val markAllBlocked = readOnlyBackend.markAllOpenCompleted()
        assertTrue(markAllBlocked is TaskOpResult.ReadOnly)

        // With TasksNotebookFallback plugged into the seam -> delegates tick & add
        var tickedId: String? = null
        var appendedText: String? = null
        val fakeFallback = object : TasksNotebookFallback {
            override suspend fun setTaskCompleted(task: TaskItem, completed: Boolean): Boolean {
                tickedId = "${task.id}:$completed"
                return true
            }

            override suspend fun addTask(text: String): Boolean {
                appendedText = text
                return true
            }
        }
        val seamBackend = TaskBackendSelector.select(
            connectionState = CompanionConnectionState.Unreachable(sinceMs, "Companion unreachable", status),
            taskRepository = repo,
            companionClient = dummyClient,
            companionCache = cache,
            notebookFallback = fakeFallback,
            zoneId = ZoneOffset.UTC
        )
        assertFalse(seamBackend.isReadOnly)
        assertTrue(seamBackend.setTaskCompleted(cachedTasks[0], true) is TaskOpResult.Success)
        assertTrue(seamBackend.addTask("Fallback note") is TaskOpResult.Success)
        assertEquals("c-1:true", tickedId)
        assertEquals("Fallback note", appendedText)
    }

    @Test
    fun `parseMarkedSnippetSegments splits mark tags into highlighted segments`() {
        val segments = parseMarkedSnippetSegments("Find <mark>tasks</mark> across <MARK>notes</MARK> easily")
        assertEquals(5, segments.size)
        assertEquals("Find ", segments[0].text)
        assertFalse(segments[0].highlighted)
        assertEquals("tasks", segments[1].text)
        assertTrue(segments[1].highlighted)
        assertEquals(" across ", segments[2].text)
        assertFalse(segments[2].highlighted)
        assertEquals("notes", segments[3].text)
        assertTrue(segments[3].highlighted)
        assertEquals(" easily", segments[4].text)
        assertFalse(segments[4].highlighted)
    }

    @Test
    fun `CompanionOnlineTaskBackend preserves acknowledged ticks if markAllOpenCompleted fails midway`(@TempDir tempDir: File) = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val cache = CompanionCache(File(tempDir, "cache.json"))
            val client = CompanionClient(baseUrl = baseUrl, token = "tok")
            val status = CompanionStatus(contract = 1, app = "container", engine = true, capabilities = listOf("tasks"))
            cache.saveTasks(
                listOf(
                    CompanionTask(id = "t-1", cleanText = "First", status = "open"),
                    CompanionTask(id = "t-2", cleanText = "Second", status = "open")
                ),
                nowMs = 1000L
            )
            val backend = CompanionOnlineTaskBackend(
                client = client,
                cache = cache,
                mode = TaskBackendMode.CompanionOnline(status)
            )

            // First succeeds, second fails with 503
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{}"""))
            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"detail":"upstream down"}"""))

            val res = backend.markAllOpenCompleted()
            assertTrue(res is TaskOpResult.Error)

            val after = cache.read().lastTasks.associateBy { it.id }
            assertTrue(after.getValue("t-1").isCompleted, "Acknowledged first task must remain completed in cache")
            assertFalse(after.getValue("t-2").isCompleted, "Failed second task must remain open in cache")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `CompanionManager gates capabilities, fails saveConfig on Keystore failure, and caches offline search`(@TempDir tempDir: File) = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            var storedUrl = baseUrl
            var storedToken = "tok"
            var allowSave = true
            val store = object : CompanionConfigStore {
                override val companionUrl: String get() = storedUrl
                override fun loadCompanionToken(): String = storedToken
                override fun saveCompanion(url: String, token: String): Boolean {
                    if (!allowSave) return false
                    storedUrl = url
                    storedToken = token
                    return true
                }
            }
            val cache = CompanionCache(File(tempDir, "cache.json"))
            val repo = TaskRepository(File(tempDir, "tasks.json"))
            val manager = CompanionManager(store = store, cache = cache, taskRepository = repo)

            // Refresh with search + tasks only (no highlights, no ask)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"contract":1,"app":"mac","version":"1.0","auth_required":false,"engine":true,"capabilities":["search","tasks"]}"""
                )
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """[{"id":"m-1","clean_text":"Mac task","status":"open"}]"""
                )
            )
            val conn = manager.refresh()
            assertTrue(conn is CompanionConnectionState.Connected)
            assertTrue(manager.state.value.canUseCompanionSearch)
            assertFalse(manager.state.value.canShowHighlights)
            assertFalse(manager.state.value.canUseAsk)
            assertEquals(1, manager.state.value.tasks.size)

            // Search caches last query/results
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """[{"doc_id":"d-1","title":"Design","page_idx":2,"snippet":"<mark>plan</mark>"}]"""
                )
            )
            assertTrue(manager.search("plan").isSuccess)
            assertEquals(1, manager.cachedSearch("PLAN")?.size)
            assertNull(manager.cachedSearch("other"))

            // When companion goes down, refresh transitions to Unreachable and preserves cached tasks read-only
            server.shutdown()
            val offline = manager.refresh()
            assertTrue(offline is CompanionConnectionState.Unreachable)
            assertFalse(manager.state.value.canUseCompanionSearch)
            assertEquals(1, manager.state.value.tasks.size)
            assertTrue(manager.currentTaskBackend().isReadOnly)
            assertEquals(1, manager.cachedSearch("plan")?.size)

            // Keystore failure refuses to persist config
            allowSave = false
            val failed = runCatching { manager.saveConfig("http://127.0.0.1:8099", "secret") }
            assertTrue(failed.isFailure)
        } finally {
            runCatching { server.shutdown() }
        }
    }
}
