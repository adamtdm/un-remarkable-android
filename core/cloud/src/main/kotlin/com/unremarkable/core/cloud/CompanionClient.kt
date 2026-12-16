@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.unremarkable.core.cloud

import com.unremarkable.core.model.DeviceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class CompanionException(
    val userMessage: String,
    cause: Throwable? = null
) : Exception(userMessage, cause) {
    class Unauthorized(val detail: String? = null) :
        CompanionException("Token needed")

    class EngineOff(val detail: String? = null) :
        CompanionException(detail?.takeIf { it.isNotBlank() } ?: "Companion task engine is off")

    class FeatureUnavailable(val detail: String? = null) :
        CompanionException(detail?.takeIf { it.isNotBlank() } ?: "Feature unavailable on companion")

    class Unreachable(cause: Throwable? = null) :
        CompanionException("Companion unreachable", cause)

    class HttpError(val statusCode: Int, val detail: String? = null) :
        CompanionException(detail?.takeIf { it.isNotBlank() } ?: "Companion error (HTTP $statusCode)")

    class InvalidResponse : CompanionException("Invalid companion response")

    class InvalidConfiguration(message: String) :
        CompanionException(message)
}

/** Each instance binds credentials to a single companion, even while Settings changes. */
class CompanionClient(
    private val baseUrl: String,
    private val token: String = "",
    private val client: OkHttpClient = http
) {
    companion object {
        private val http = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        private val mediaType = "application/json; charset=utf-8".toMediaType()
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        fun validate(url: String, token: String) {
            val base = url.trim().toHttpUrlOrNull()
            if (base == null || base.username.isNotEmpty() || base.password.isNotEmpty() ||
                base.query != null || base.fragment != null
            ) throw CompanionException.InvalidConfiguration("Enter an HTTP or HTTPS companion URL")
            if (token.trim().any { it !in '!'..'~' }) {
                throw CompanionException.InvalidConfiguration("Invalid companion token")
            }
        }
    }

    private suspend fun request(
        vararg path: String,
        method: String = "GET",
        body: String? = null,
        query: Map<String, String> = emptyMap(),
        auth: Boolean = true
    ): String = requestBytes(*path, method = method, body = body?.toRequestBody(mediaType), query = query, auth = auth)
        .decodeToString()

    private suspend fun requestBytes(
        vararg path: String,
        method: String = "GET",
        body: RequestBody? = null,
        query: Map<String, String> = emptyMap(),
        auth: Boolean = true
    ): ByteArray = withContext(Dispatchers.IO) {
        validate(baseUrl, if (auth) token else "")
        val url = baseUrl.trim().toHttpUrlOrNull()!!.newBuilder().addPathSegment("api")
        for (segment in path) {
            if (segment.isBlank() || segment == "." || segment == "..") {
                throw CompanionException.InvalidConfiguration("Invalid companion ID")
            }
            url.addPathSegment(segment)
        }
        query.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val request = Request.Builder().url(url.build())
            .header("Accept", "application/json")
            .method(method, body)
        if (auth && token.isNotBlank()) request.header("Authorization", "Bearer ${token.trim()}")

        try {
            client.newCall(request.build()).execute().use { response ->
                val bytes = response.body?.bytes() ?: ByteArray(0)
                if (response.isSuccessful) return@withContext bytes
                val raw = bytes.decodeToString()
                val detail = runCatching { json.decodeFromString<CompanionErrorBody>(raw).detail }.getOrNull()
                throw when (response.code) {
                    401 -> CompanionException.Unauthorized(detail)
                    409 -> CompanionException.EngineOff(detail)
                    503 -> CompanionException.FeatureUnavailable(detail)
                    else -> CompanionException.HttpError(response.code, detail)
                }
            }
        } catch (e: IOException) {
            throw CompanionException.Unreachable(e)
        }
    }

    private inline fun <reified T> decode(raw: String): T = try {
        json.decodeFromString<T>(raw)
    } catch (_: SerializationException) {
        throw CompanionException.InvalidResponse()
    }

    suspend fun getStatus(): CompanionStatus {
        val status = decode<CompanionStatus>(request("status", auth = false))
        if (status.contract != 1) throw CompanionException.InvalidConfiguration("Companion API v1 required")
        return status
    }

    suspend fun checkAuthentication(status: CompanionStatus) {
        if (status.authRequired && token.isBlank()) throw CompanionException.Unauthorized()
        if (status.hasCapability("tasks")) getTaskEngineStatus()
        else request("documents", query = mapOf("parent" to ""))
    }

    suspend fun search(query: String, limit: Int = 25, onlyNotes: Boolean = false): List<CompanionSearchResult> =
        decode(request("search", query = mapOf(
            "q" to query, "limit" to limit.toString(), "only_notes" to onlyNotes.toString()
        )))

    suspend fun getTaskEngineStatus(): CompanionTaskEngineStatus = decode(request("tasks", "engine"))

    suspend fun listTasks(status: String? = null): List<CompanionTask> =
        decode(request("tasks", query = if (status == null) emptyMap() else mapOf("status" to status)))

    // Task writes may return a task, an acknowledgement, or no body.
    private fun taskResponse(raw: String): CompanionTask? =
        runCatching { json.decodeFromString<CompanionTask>(raw) }.getOrNull()?.takeIf { it.cleanText.isNotBlank() }

    suspend fun addTask(text: String, id: String? = null): CompanionTask {
        val body = json.encodeToString(CreateCompanionTaskRequest(id, text))
        return taskResponse(request("tasks", method = "POST", body = body))
            ?: CompanionTask(id.orEmpty(), text)
    }

    suspend fun setTaskStatus(taskId: String, completed: Boolean) {
        val body = json.encodeToString(UpdateCompanionTaskStatusRequest(if (completed) "completed" else "open"))
        request("tasks", taskId, "status", method = "POST", body = body)
    }

    suspend fun editTask(taskId: String, text: String): CompanionTask? {
        val body = json.encodeToString(EditCompanionTaskRequest(text))
        return taskResponse(request("tasks", taskId, method = "PATCH", body = body))
    }

    suspend fun deleteTask(taskId: String) {
        request("tasks", taskId, method = "DELETE")
    }

    suspend fun getHighlights(): CompanionHighlightsResponse = decode(request("highlights"))

    suspend fun ask(question: String, docIds: List<String>? = null): CompanionAskResponse =
        decode(request("ask", method = "POST", body = json.encodeToString(CompanionAskRequest(question, docIds))))

    suspend fun submitMeeting(request: SubmitMeetingRequest): SubmitMeetingResponse =
        decode(request("meetings", method = "POST", body = json.encodeToString(request)))

    suspend fun listMeetings(): List<CompanionMeetingListItem> = decode(request("meetings"))

    suspend fun getMeeting(meetingId: String): CompanionMeetingDetail = decode(request("meetings", meetingId))

    /**
     * Converts Office documents (capability "office") or documents/EPUBs (capability "converter")
     * to PDF on the companion. The companion keeps the PDF to itself (push=false); the caller delivers it.
     */
    suspend fun convertOnCompanion(
        fileName: String,
        bytes: ByteArray,
        device: String = DeviceProfile.PAPER_PRO.converterKey,
        qualityStop: Int = 3,
        splitSpreads: Boolean = false,
        mangaMode: Boolean = false,
        pollMs: Long = 1_500,
        timeoutMs: Long = 300_000
    ): ByteArray {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody("application/octet-stream".toMediaType()))
            .addFormDataPart("device", device)
            .addFormDataPart("quality_stop", qualityStop.coerceIn(1, 5).toString())
            .addFormDataPart("split_spreads", splitSpreads.toString())
            .addFormDataPart("manga_mode", mangaMode.toString())
            .addFormDataPart("push", "false")
            .build()
        val start = decode<CompanionConvertStart>(
            requestBytes("converter", "upload", method = "POST", body = form).decodeToString()
        )
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val job = decode<CompanionConvertJob>(request("converter", "jobs", start.jobId))
            when (job.status) {
                "done" -> return requestBytes("converter", "jobs", start.jobId, "download")
                "error" -> throw CompanionException.HttpError(500, job.error.ifBlank { "Conversion failed on companion" })
            }
            if (System.currentTimeMillis() > deadline) {
                throw CompanionException.HttpError(504, "Companion took too long converting $fileName")
            }
            delay(pollMs)
        }
    }

    suspend fun convertHandwritingPage(
        docId: String, pageIndex: Int, language: String? = null
    ): CompanionHandwritingPageResponse = decode(request(
        "documents", docId, "pages", pageIndex.toString(), "handwriting", method = "POST",
        body = json.encodeToString(CompanionHandwritingRequest(language))
    ))

    suspend fun convertHandwritingAllPages(docId: String, language: String? = null): CompanionHandwritingAllResponse =
        decode(request(
            "documents", docId, "pages", "0", "handwriting", method = "POST",
            body = json.encodeToString(CompanionHandwritingRequest(language)), query = mapOf("all" to "1")
        ))
}
