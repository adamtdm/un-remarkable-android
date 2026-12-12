package com.unremarkable.android.audio

import com.unremarkable.core.cloud.AuthManager
import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.cloud.InMemoryTokenStorage
import com.unremarkable.core.cloud.RMCloudClient
import com.unremarkable.core.cloud.SyncEngine
import com.unremarkable.core.model.AuthTokens
import com.unremarkable.core.model.InMemorySyncRepository
import com.unremarkable.core.render.RmBinaryParser
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant

class PendingMeetingNotebookTest {

    @Test
    fun `formatPages produces exact UNREMARKABLE-MEETING v1 contract text`() {
        val startedMs = Instant.parse("2026-12-12T10:00:00Z").toEpochMilli()
        val endedMs = Instant.parse("2026-12-12T10:30:00Z").toEpochMilli()
        val payload = MeetingSubmissionPayload(
            id = "mtg-2026-12-12-001",
            title = "Q4 Planning",
            startedAtMs = startedMs,
            endedAtMs = endedMs,
            attendees = listOf("Alice", "Bob"),
            notes = "Confirm release date\nReview hiring plan",
            transcript = listOf(
                MeetingTranscriptLine(speaker = "Me", startSeconds = 0, text = "Let's kick off Q4 planning."),
                MeetingTranscriptLine(speaker = "Alice", startSeconds = 42, text = "Target launch is Friday.")
            )
        )

        val pages = PendingMeetingNotebook.formatPages(payload)
        assertEquals(1, pages.size)

        val expected = """
            UNREMARKABLE-MEETING v1
            id: mtg-2026-12-12-001
            title: Q4 Planning
            started_at: 2026-12-12T10:00:00Z
            ended_at: 2026-12-12T10:30:00Z
            attendees: Alice, Bob
            --- notes ---
            Confirm release date
            Review hiring plan
            --- transcript ---
            [0] Me: Let's kick off Q4 planning.
            [42] Alice: Target launch is Friday.
        """.trimIndent()

        assertEquals(expected, pages[0])
    }

    @Test
    fun `formatPages splits long transcript onto continuation pages without repeating header`() {
        val startedMs = Instant.parse("2026-12-12T10:00:00Z").toEpochMilli()
        val endedMs = Instant.parse("2026-12-12T10:15:00Z").toEpochMilli()
        val segments = (0 until 5).map { i ->
            MeetingTranscriptLine(speaker = "Me", startSeconds = i * 10L, text = "Line $i")
        }
        val payload = MeetingSubmissionPayload(
            id = "mtg-multi",
            title = "Long Sync",
            startedAtMs = startedMs,
            endedAtMs = endedMs,
            attendees = emptyList(),
            notes = "",
            transcript = segments
        )

        val pages = PendingMeetingNotebook.formatPages(
            payload,
            firstPageTranscriptLimit = 2,
            continuationPageLimit = 2
        )
        assertEquals(3, pages.size)
        assertEquals(
            """
            UNREMARKABLE-MEETING v1
            id: mtg-multi
            title: Long Sync
            started_at: 2026-12-12T10:00:00Z
            ended_at: 2026-12-12T10:15:00Z
            attendees: 
            --- notes ---
            --- transcript ---
            [0] Me: Line 0
            [10] Me: Line 1
            """.trimIndent(),
            pages[0]
        )
        assertEquals("[20] Me: Line 2\n[30] Me: Line 3", pages[1])
        assertEquals("[40] Me: Line 4", pages[2])
    }

    @Test
    fun `parseTranscriptText converts MM SS recorder output into seconds and speaker`() {
        val raw = "[00:05] Hello everyone\n\n[01:23] Alice: Let's ship it\n[02:00] Agreed."
        val parsed = PendingMeetingNotebook.parseTranscriptText(raw)
        assertEquals(
            listOf(
                MeetingTranscriptLine("Me", 5L, "Hello everyone"),
                MeetingTranscriptLine("Alice", 83L, "Let's ship it"),
                MeetingTranscriptLine("Me", 120L, "Agreed.")
            ),
            parsed
        )
    }

    @Test
    fun `submitMeeting prefers direct companion API when connected and falls back to pending notebook`(@TempDir tempDir: File) = runBlocking {
        val repo = InMemorySyncRepository()
        val blobStore = FileBlobStore(tempDir)
        val unauth = AuthManager(storage = InMemoryTokenStorage(AuthTokens()), authHost = "http://127.0.0.1:1")
        val engine = SyncEngine(RMCloudClient(unauth, syncHost = "http://127.0.0.1:1"), blobStore, repo)

        val startedMs = Instant.parse("2026-12-12T14:00:00Z").toEpochMilli()
        val endedMs = Instant.parse("2026-12-12T14:20:00Z").toEpochMilli()
        val payload = MeetingSubmissionPayload(
            id = "stable-meeting-42",
            title = "Design Review",
            startedAtMs = startedMs,
            endedAtMs = endedMs,
            notes = "Check typography",
            transcript = listOf(MeetingTranscriptLine("Me", 12, "Looks sharp"))
        )

        // 1. Direct companion path succeeds -> no pending notebook created
        val directOutcome = PendingMeetingNotebook.submitMeeting(
            payload = payload,
            syncEngine = engine,
            repository = repo,
            directCompanionSubmit = { p -> p.id == "stable-meeting-42" }
        )
        assertEquals(MeetingSubmitOutcome.SentToCompanion("stable-meeting-42"), directOutcome)
        assertTrue(repo.getAllDocuments().isEmpty())

        // 2. Fallback path (no companion) -> creates typed notebook in "Meeting Notes" tagged meeting-pending
        val fallbackOutcome = PendingMeetingNotebook.submitMeeting(
            payload = payload,
            syncEngine = engine,
            repository = repo,
            directCompanionSubmit = null
        )
        assertTrue(fallbackOutcome is MeetingSubmitOutcome.SavedPendingNotebook)
        val savedDoc = (fallbackOutcome as MeetingSubmitOutcome.SavedPendingNotebook).document
        assertEquals("Design Review", savedDoc.visibleName)
        assertEquals("notebook", savedDoc.fileType)
        assertEquals(listOf(PendingMeetingNotebook.TAG_MEETING_PENDING), savedDoc.tags)

        val folder = repo.getDocument(savedDoc.parent)
        assertEquals("Meeting Notes", folder?.visibleName)
        assertEquals(true, folder?.isFolder)

        // Verify .content JSON carries the tag and page 0 .rm parses back to the exact contract text
        val contentHash = savedDoc.subfiles["${savedDoc.id}.content"]!!
        val contentJson = Json.parseToJsonElement(String(blobStore.getBlob(contentHash)!!, StandardCharsets.UTF_8)).jsonObject
        val tagName = contentJson["tags"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content
        assertEquals(PendingMeetingNotebook.TAG_MEETING_PENDING, tagName)

        val rmHash = savedDoc.subfiles["${savedDoc.id}/${savedDoc.pages[0].pageId}.rm"]!!
        val parsedPage = RmBinaryParser.parse(blobStore.getBlob(rmHash)!!)!!
        val actualText = parsedPage.typedParagraphs.joinToString("\n") { it.text }
        assertEquals(PendingMeetingNotebook.formatPages(payload)[0], actualText)
    }
}
