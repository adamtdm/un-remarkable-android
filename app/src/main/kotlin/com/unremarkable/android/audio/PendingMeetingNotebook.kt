package com.unremarkable.android.audio

import com.unremarkable.core.cloud.SyncEngine
import com.unremarkable.core.cloud.TypedNotebook
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.SyncRepository
import com.unremarkable.core.render.ParagraphStyle
import com.unremarkable.core.render.TypedParagraph
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

data class MeetingTranscriptLine(
    val speaker: String = "Me",
    val startSeconds: Long = 0L,
    val text: String
)

data class MeetingSubmissionPayload(
    val id: String = UUID.randomUUID().toString().lowercase(Locale.US),
    val title: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val attendees: List<String> = emptyList(),
    val notes: String = "",
    val transcript: List<MeetingTranscriptLine> = emptyList(),
    val linkedDocId: String? = null
)

sealed class MeetingSubmitOutcome {
    data class SentToCompanion(val meetingId: String) : MeetingSubmitOutcome()
    data class SavedPendingNotebook(val document: DocumentItem, val meetingId: String) : MeetingSubmitOutcome()
}

/**
 * Formats and writes pending-meeting typed notebooks in the exact `UNREMARKABLE-MEETING v1`
 * cloud-bus format (`docs/COMPANION_API.md` section 6), tagged `un-remarkable:meeting-pending`,
 * into the "Meeting Notes" folder.
 */
object PendingMeetingNotebook {

    const val TAG_MEETING_PENDING = "un-remarkable:meeting-pending"
    const val FORMAT_HEADER = "UNREMARKABLE-MEETING v1"
    const val DEFAULT_FIRST_PAGE_TRANSCRIPT_LINES = 40
    const val DEFAULT_CONTINUATION_PAGE_LINES = 60

    private val mmssLineRegex = Regex("""^\[(\d+):(\d{2})\]\s*(.+)$""")
    private val secondsSpeakerLineRegex = Regex("""^\[(\d+)\]\s*([^:]+?):\s*(.+)$""")
    private val secondsOnlyLineRegex = Regex("""^\[(\d+)\]\s*(.+)$""")

    /**
     * Formats [payload] into one or more plain-text pages matching `docs/COMPANION_API.md` section 6:
     * ```
     * UNREMARKABLE-MEETING v1
     * id: <stable id>
     * title: <title>
     * started_at: <ISO-8601>
     * ended_at: <ISO-8601>
     * attendees: <comma-separated, may be empty>
     * --- notes ---
     * <typed notes, any number of lines>
     * --- transcript ---
     * [<seconds>] <speaker>: <text>
     * ```
     * Pages after the first continue the transcript lines.
     */
    fun formatPages(
        payload: MeetingSubmissionPayload,
        firstPageTranscriptLimit: Int = DEFAULT_FIRST_PAGE_TRANSCRIPT_LINES,
        continuationPageLimit: Int = DEFAULT_CONTINUATION_PAGE_LINES
    ): List<String> {
        val cleanTitle = payload.title.replace("\r\n", " ").replace("\n", " ").trim().ifEmpty { "Meeting" }
        val startedIso = formatIso8601(payload.startedAtMs)
        val endedIso = formatIso8601(payload.endedAtMs)
        val attendeesStr = payload.attendees
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(", ")

        val normalizedNotes = payload.notes.replace("\r\n", "\n").trimEnd('\n')
        val formattedTranscriptLines = payload.transcript
            .mapNotNull { seg ->
                val cleanText = seg.text.replace("\r\n", " ").replace("\n", " ").trim()
                if (cleanText.isEmpty()) null
                else {
                    val speaker = seg.speaker.trim().ifEmpty { "Me" }
                    val sec = seg.startSeconds.coerceAtLeast(0L)
                    "[$sec] $speaker: $cleanText"
                }
            }

        val firstPageTranscript = formattedTranscriptLines.take(firstPageTranscriptLimit.coerceAtLeast(1))
        val remainingTranscript = formattedTranscriptLines.drop(firstPageTranscript.size)

        val page1Lines = buildList {
            add(FORMAT_HEADER)
            add("id: ${payload.id.trim()}")
            add("title: $cleanTitle")
            add("started_at: $startedIso")
            add("ended_at: $endedIso")
            add("attendees: $attendeesStr")
            add("--- notes ---")
            if (normalizedNotes.isNotEmpty()) {
                addAll(normalizedNotes.split("\n"))
            }
            add("--- transcript ---")
            addAll(firstPageTranscript)
        }

        val pages = mutableListOf(page1Lines.joinToString("\n"))
        if (remainingTranscript.isNotEmpty()) {
            val step = continuationPageLimit.coerceAtLeast(1)
            var idx = 0
            while (idx < remainingTranscript.size) {
                val end = minOf(idx + step, remainingTranscript.size)
                pages.add(remainingTranscript.subList(idx, end).joinToString("\n"))
                idx = end
            }
        }
        return pages
    }

    /**
     * Parses raw transcript text (e.g. `[01:23] Hello` from [MeetingRecorderEngine] or
     * `[83] Me: Hello`) into structured [MeetingTranscriptLine] entries.
     */
    fun parseTranscriptText(
        rawTranscript: String,
        defaultSpeaker: String = "Me"
    ): List<MeetingTranscriptLine> {
        if (rawTranscript.isBlank()) return emptyList()
        val result = mutableListOf<MeetingTranscriptLine>()
        var lastSeconds = 0L

        for (raw in rawTranscript.replace("\r\n", "\n").split("\n")) {
            val line = raw.trim()
            if (line.isEmpty()) continue

            val secSpeaker = secondsSpeakerLineRegex.matchEntire(line)
            if (secSpeaker != null) {
                val sec = secSpeaker.groupValues[1].toLongOrNull() ?: lastSeconds
                lastSeconds = sec
                result.add(
                    MeetingTranscriptLine(
                        speaker = secSpeaker.groupValues[2].trim().ifEmpty { defaultSpeaker },
                        startSeconds = sec,
                        text = secSpeaker.groupValues[3].trim()
                    )
                )
                continue
            }

            val mmss = mmssLineRegex.matchEntire(line)
            if (mmss != null) {
                val mins = mmss.groupValues[1].toLongOrNull() ?: 0L
                val secs = mmss.groupValues[2].toLongOrNull() ?: 0L
                val totalSec = mins * 60L + secs
                lastSeconds = totalSec
                val body = mmss.groupValues[3].trim()
                result.add(parseSpeakerAndText(body, totalSec, defaultSpeaker))
                continue
            }

            val secOnly = secondsOnlyLineRegex.matchEntire(line)
            if (secOnly != null) {
                val sec = secOnly.groupValues[1].toLongOrNull() ?: lastSeconds
                lastSeconds = sec
                val body = secOnly.groupValues[2].trim()
                result.add(parseSpeakerAndText(body, sec, defaultSpeaker))
                continue
            }

            result.add(MeetingTranscriptLine(speaker = defaultSpeaker, startSeconds = lastSeconds, text = line))
        }
        return result
    }

    private fun parseSpeakerAndText(body: String, seconds: Long, defaultSpeaker: String): MeetingTranscriptLine {
        val colonIdx = body.indexOf(':')
        if (colonIdx in 1..30) {
            val candidateSpeaker = body.substring(0, colonIdx).trim()
            val remainder = body.substring(colonIdx + 1).trim()
            if (candidateSpeaker.isNotEmpty() && remainder.isNotEmpty() && !candidateSpeaker.contains("http")) {
                return MeetingTranscriptLine(speaker = candidateSpeaker, startSeconds = seconds, text = remainder)
            }
        }
        return MeetingTranscriptLine(speaker = defaultSpeaker, startSeconds = seconds, text = body)
    }

    /**
     * Single handoff call site for recorded meetings.
     *
     * When a companion server is connected, supply [directCompanionSubmit] (which invokes
     * `CompanionClient.submitMeeting`) so direct HTTP submission is preferred. If no companion
     * is connected or direct submission fails/returns `false`, falls back to writing a typed
     * pending-meeting notebook tagged `un-remarkable:meeting-pending` into "Meeting Notes".
     */
    suspend fun submitMeeting(
        payload: MeetingSubmissionPayload,
        syncEngine: SyncEngine,
        repository: SyncRepository,
        directCompanionSubmit: (suspend (MeetingSubmissionPayload) -> Boolean)? = null
    ): MeetingSubmitOutcome {
        if (directCompanionSubmit != null) {
            val sent = runCatching { directCompanionSubmit(payload) }.getOrDefault(false)
            if (sent) {
                return MeetingSubmitOutcome.SentToCompanion(payload.id)
            }
        }

        val doc = writePendingNotebook(payload, syncEngine, repository)
        return MeetingSubmitOutcome.SavedPendingNotebook(document = doc, meetingId = payload.id)
    }

    /**
     * Writes the pending-meeting typed notebook into the "Meeting Notes" folder tagged
     * `un-remarkable:meeting-pending`. Uses `payload.id` as the stable meeting identifier.
     */
    suspend fun writePendingNotebook(
        payload: MeetingSubmissionPayload,
        syncEngine: SyncEngine,
        repository: SyncRepository
    ): DocumentItem {
        val nowMs = payload.endedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val folder = MeetingNotebookGenerator.resolveOrCreateMeetingNotesFolder(repository, nowMs)
        if (folder.localOnly) {
            runCatching { syncEngine.pushFolderCreation(folder) }
        }

        val pageTexts = formatPages(payload)
        val pages = pageTexts.map { pageText ->
            pageText.split("\n").map { line -> TypedParagraph(line, ParagraphStyle.PLAIN) }
        }
        val safeTitle = payload.title.trim().ifEmpty { "Meeting" }
        val tags = listOf(TypedNotebook.ContentTag(TAG_MEETING_PENDING, nowMs))

        return syncEngine.createTypedNotebookPages(
            title = safeTitle,
            pages = pages,
            parentId = folder.id,
            tags = tags,
            nowMs = nowMs,
            styleEveryParagraph = false
        )
    }

    fun formatIso8601(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).truncatedTo(ChronoUnit.SECONDS).toString()
}
