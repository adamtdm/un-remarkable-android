@file:OptIn(ExperimentalSerializationApi::class)

package com.unremarkable.core.cloud

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * Deserializes timestamps that may arrive as Unix epoch seconds (float/int),
 * epoch milliseconds, ISO-8601 strings, or JSON null into nullable epoch milliseconds.
 */
object FlexibleEpochMillisSerializer : KSerializer<Long?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleEpochMillis", PrimitiveKind.LONG)

    override fun serialize(encoder: Encoder, value: Long?) {
        if (value == null) {
            encoder.encodeNull()
        } else {
            encoder.encodeLong(value)
        }
    }

    override fun deserialize(decoder: Decoder): Long? {
        if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            if (element is JsonNull) return null
            val primitive = element as? JsonPrimitive ?: return null
            if (primitive.isString) {
                val text = primitive.content.trim()
                if (text.isEmpty()) return null
                text.toLongOrNull()?.let { return normalizeEpoch(it) }
                text.toDoubleOrNull()?.let { return normalizeEpochDouble(it) }
                return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            }
            primitive.longOrNull?.let { return normalizeEpoch(it) }
            primitive.doubleOrNull?.let { return normalizeEpochDouble(it) }
            return null
        }
        return runCatching { normalizeEpoch(decoder.decodeLong()) }.getOrNull()
    }

    private fun normalizeEpoch(raw: Long): Long =
        if (raw in 1L..99_999_999_999L) raw * 1000L else raw

    private fun normalizeEpochDouble(raw: Double): Long =
        if (raw > 0.0 && raw < 100_000_000_000.0) (raw * 1000.0).toLong() else raw.toLong()
}

/**
 * Deserializes a value that may arrive as a JSON string, number, or null into a nullable String.
 */
object FlexibleStringSerializer : KSerializer<String?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleString", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) {
            encoder.encodeNull()
        } else {
            encoder.encodeString(value)
        }
    }

    override fun deserialize(decoder: Decoder): String? {
        if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            if (element is JsonNull) return null
            return (element as? JsonPrimitive)?.content
        }
        return runCatching { decoder.decodeString() }.getOrNull()
    }
}

@Serializable
data class CompanionErrorBody(
    val detail: String? = null
)

@Serializable
data class CompanionStatus(
    val contract: Int = 0,
    val app: String = "container",
    val version: String = "",
    @SerialName("auth_required") val authRequired: Boolean = false,
    val engine: Boolean = false,
    val capabilities: List<String> = emptyList(),
    @SerialName("demo_mode") val demoMode: Boolean = false
) {
    fun hasCapability(capability: String): Boolean =
        capabilities.any { it.equals(capability, ignoreCase = true) }
}

@Serializable
data class CompanionSearchResult(
    @SerialName("doc_id") val docId: String,
    @JsonNames("visible_name") val title: String = "",
    @SerialName("page_idx") val pageIdx: Int = 0,
    val snippet: String = "",
    @SerialName("file_type") val fileType: String = "",
    val score: Double = 0.0
)

@Serializable
data class CompanionTaskEngineStatus(
    val engine: Boolean = false
)

@Serializable
data class CompanionTask(
    val id: String,
    @SerialName("clean_text") val cleanText: String = "",
    val status: String = "open",
    @SerialName("doc_id") val docId: String? = null,
    @SerialName("doc_title") @JsonNames("doc_name") val docTitle: String? = null,
    @SerialName("page_idx") val pageIdx: Int = 0,
    @JsonNames("external_provider") val provider: String? = null,
    @SerialName("external_id") val externalId: String? = null,
    @SerialName("created_at") @Serializable(with = FlexibleEpochMillisSerializer::class) val createdAt: Long? = null,
    @SerialName("completed_at") @Serializable(with = FlexibleEpochMillisSerializer::class) val completedAt: Long? = null
) {
    val isCompleted: Boolean
        get() = status.equals("completed", ignoreCase = true)
}

@Serializable
data class CreateCompanionTaskRequest(
    val id: String? = null,
    val text: String
)

@Serializable
data class UpdateCompanionTaskStatusRequest(
    val status: String
)

@Serializable
data class EditCompanionTaskRequest(
    val text: String
)

@Serializable
data class CompanionHighlightsResponse(
    val books: List<CompanionHighlightBook> = emptyList()
)

@Serializable
data class CompanionHighlightBook(
    @SerialName("doc_id") val docId: String,
    val title: String = "",
    @SerialName("last_opened") @Serializable(with = FlexibleStringSerializer::class) val lastOpened: String? = null,
    val highlights: List<CompanionHighlight> = emptyList()
)

@Serializable
data class CompanionHighlight(
    @SerialName("page_idx") val pageIdx: Int? = null,
    @SerialName("page") val legacyPage: Int? = null,
    val text: String = "",
    val color: String = ""
) {
    val resolvedPageIndex: Int
        get() = pageIdx ?: ((legacyPage ?: 1) - 1).coerceAtLeast(0)
}

@Serializable
data class CompanionAskRequest(
    val question: String,
    @SerialName("doc_ids") val docIds: List<String>? = null
)

@Serializable
data class CompanionAskSource(
    @SerialName("doc_id") val docId: String,
    val title: String = "",
    @SerialName("page_idx") val pageIdx: Int = 0,
    val snippet: String = ""
)

@Serializable
data class CompanionAskResponse(
    val answer: String = "",
    val sources: List<CompanionAskSource> = emptyList()
)

@Serializable
data class CompanionMeetingTranscriptLine(
    val speaker: String,
    val start: Double,
    val text: String
)

@Serializable
data class SubmitMeetingRequest(
    val id: String,
    val title: String,
    @SerialName("started_at") val startedAt: String,
    @SerialName("ended_at") val endedAt: String,
    val attendees: List<String> = emptyList(),
    val notes: String = "",
    val transcript: List<CompanionMeetingTranscriptLine> = emptyList(),
    @SerialName("linked_doc_id") val linkedDocId: String? = null
)

@Serializable
data class SubmitMeetingResponse(
    val id: String,
    val status: String
)

@Serializable
data class CompanionMeetingListItem(
    val id: String,
    val title: String = "",
    @SerialName("started_at") val startedAt: String = "",
    val status: String = "processing",
    @SerialName("doc_id") val docId: String? = null
)

@Serializable
data class CompanionMeetingActionItem(
    val owner: String = "",
    val text: String = ""
)

@Serializable
data class CompanionMeetingSummary(
    val overview: String = "",
    val decisions: List<String> = emptyList(),
    val actions: List<CompanionMeetingActionItem> = emptyList(),
    val questions: List<String> = emptyList()
)

@Serializable
data class CompanionMeetingDetail(
    val id: String,
    val title: String = "",
    @SerialName("started_at") val startedAt: String = "",
    @SerialName("ended_at") val endedAt: String? = null,
    val attendees: List<String> = emptyList(),
    val notes: String = "",
    val transcript: List<CompanionMeetingTranscriptLine> = emptyList(),
    val status: String = "processing",
    val summary: CompanionMeetingSummary? = null,
    val markdown: String? = null,
    @SerialName("linked_doc_id") val linkedDocId: String? = null,
    @SerialName("doc_id") val docId: String? = null,
    val error: String? = null
)

@Serializable
data class CompanionHandwritingRequest(
    val language: String? = null
)

@Serializable
data class CompanionHandwritingPageResponse(
    val text: String = "",
    val engine: String = "remarkable"
)

@Serializable
data class CompanionHandwritingPageText(
    @SerialName("page_idx") val pageIdx: Int,
    val text: String = ""
)

@Serializable
data class CompanionHandwritingAllResponse(
    val pages: List<CompanionHandwritingPageText> = emptyList()
)

@Serializable
data class CompanionConvertStart(
    @SerialName("job_id") val jobId: String
)

@Serializable
data class CompanionConvertJob(
    val status: String = "",
    val error: String = ""
)
