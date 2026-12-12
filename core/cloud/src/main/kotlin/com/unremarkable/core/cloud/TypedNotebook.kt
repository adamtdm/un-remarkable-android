package com.unremarkable.core.cloud

import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.DocumentMetadata
import com.unremarkable.core.model.PageRef
import com.unremarkable.core.render.RmWriter
import com.unremarkable.core.render.TypedParagraph
import com.unremarkable.core.render.TypedTextMarkdown
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Builds and updates native reMarkable typed-text notebook files (`.rm`, `.content`, `.metadata`,
 * `.pagedata`) compatible with firmware 3.x (`cPages`) and `sync15`.
 */
object TypedNotebook {

    data class NotebookFile(
        val name: String,
        val data: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is NotebookFile) return false
            return name == other.name && data.contentEquals(other.data)
        }

        override fun hashCode(): Int = 31 * name.hashCode() + data.contentHashCode()
    }

    data class ContentTag(
        val name: String,
        val timestamp: Long
    )

    private val prettyJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val parseJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Generates all files (`.rm` per page, `.pagedata`, `.content`, `.metadata`) for a native
     * typed-text notebook. Pass an existing [docId] to rebuild in place under the same ID.
     */
    fun files(
        docId: String,
        title: String,
        parentId: String = "",
        pages: List<List<TypedParagraph>>,
        tags: List<ContentTag> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        pageIds: List<String>? = null,
        styleEveryParagraph: Boolean = true
    ): Pair<List<NotebookFile>, List<String>> {
        val normalizedPages = if (pages.isEmpty()) listOf(listOf(TypedParagraph(""))) else pages
        val resolvedPageIds = pageIds?.takeIf { it.size == normalizedPages.size }
            ?: normalizedPages.map { UUID.randomUUID().toString().lowercase() }

        val out = ArrayList<NotebookFile>(normalizedPages.size + 3)
        var totalSize = 0
        for (i in normalizedPages.indices) {
            val pid = resolvedPageIds[i]
            val rmBytes = if (styleEveryParagraph) {
                RmWriter.page(paragraphs = normalizedPages[i])
            } else {
                RmWriter.page(text = normalizedPages[i].joinToString("\n") { it.text })
            }
            totalSize += rmBytes.size
            out.add(NotebookFile("$docId/$pid.rm", rmBytes))
        }

        val pagedata = (resolvedPageIds.joinToString("\n") { "P Blank" } + "\n")
            .toByteArray(StandardCharsets.UTF_8)
        out.add(NotebookFile("$docId.pagedata", pagedata))
        out.add(NotebookFile("$docId.content", buildContentJson(resolvedPageIds, totalSize, tags)))
        out.add(NotebookFile("$docId.metadata", buildMetadataJson(title, parentId, nowMs)))
        return out to resolvedPageIds
    }

    /**
     * Convenience wrapper that converts Markdown (`---` = new page) into typed notebook files.
     */
    fun filesFromMarkdown(
        docId: String,
        title: String,
        markdown: String,
        parentId: String = "",
        tags: List<ContentTag> = emptyList(),
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<NotebookFile>, List<String>> {
        val pages = TypedTextMarkdown.pagesFromMarkdown(markdown)
        return files(
            docId = docId,
            title = title,
            parentId = parentId,
            pages = pages,
            tags = tags,
            nowMs = nowMs
        )
    }

    /**
     * Builds `.content` JSON with firmware 3.x `cPages` and optional `tags` array
     * (`[{"name": "<tag>", "timestamp": <ms>}]`).
     */
    fun buildContentJson(
        pageIds: List<String>,
        sizeInBytes: Int,
        tags: List<ContentTag> = emptyList()
    ): ByteArray {
        val cPagesArray = buildJsonArray {
            pageIds.forEachIndexed { i, id ->
                add(
                    buildJsonObject {
                        put("id", JsonPrimitive(id))
                        put(
                            "idx",
                            buildJsonObject {
                                put("timestamp", JsonPrimitive("1:${i + 1}"))
                                put("value", JsonPrimitive(pageOrderKey(i)))
                            }
                        )
                        put(
                            "template",
                            buildJsonObject {
                                put("timestamp", JsonPrimitive("1:1"))
                                put("value", JsonPrimitive("P Blank"))
                            }
                        )
                    }
                )
            }
        }

        val obj = buildJsonObject {
            put(
                "cPages",
                buildJsonObject {
                    put(
                        "lastOpened",
                        buildJsonObject {
                            put("timestamp", JsonPrimitive("1:1"))
                            put("value", JsonPrimitive(pageIds.firstOrNull().orEmpty()))
                        }
                    )
                    put(
                        "original",
                        buildJsonObject {
                            put("timestamp", JsonPrimitive("0:0"))
                            put("value", JsonPrimitive(-1))
                        }
                    )
                    put("pages", cPagesArray)
                }
            )
            put("crdt", JsonPrimitive(true))
            put("dummyDocument", JsonPrimitive(false))
            put("extraMetadata", buildJsonObject { put("unremarkableWriter", JsonPrimitive("android")) })
            put("fileType", JsonPrimitive("notebook"))
            put("fontName", JsonPrimitive(""))
            put("formatVersion", JsonPrimitive(2))
            put("lineHeight", JsonPrimitive(-1))
            put("margins", JsonPrimitive(125))
            put("orientation", JsonPrimitive("portrait"))
            put("originalPageCount", JsonPrimitive(-1))
            put("pageCount", JsonPrimitive(pageIds.size))
            put("pages", buildJsonArray { pageIds.forEach { add(JsonPrimitive(it)) } })
            put("pageTags", buildJsonArray {})
            put("sizeInBytes", JsonPrimitive(sizeInBytes.toString()))
            if (tags.isNotEmpty()) {
                put("tags", encodeTagsArray(tags))
            }
            put("textAlignment", JsonPrimitive("left"))
            put("textScale", JsonPrimitive(1))
        }
        return prettyJson.encodeToString(JsonObject.serializer(), obj).toByteArray(StandardCharsets.UTF_8)
    }

    fun buildMetadataJson(
        title: String,
        parentId: String,
        nowMs: Long,
        pinned: Boolean = false
    ): ByteArray {
        val ms = nowMs.toString()
        val obj = buildJsonObject {
            put("createdTime", JsonPrimitive(ms))
            put("lastModified", JsonPrimitive(ms))
            put("lastOpened", JsonPrimitive(ms))
            put("lastOpenedPage", JsonPrimitive(0))
            put("new", JsonPrimitive(false))
            put("parent", JsonPrimitive(parentId))
            put("pinned", JsonPrimitive(pinned))
            put("source", JsonPrimitive(""))
            put("type", JsonPrimitive(DocumentMetadata.TYPE_DOCUMENT))
            put("visibleName", JsonPrimitive(title))
        }
        return prettyJson.encodeToString(JsonObject.serializer(), obj).toByteArray(StandardCharsets.UTF_8)
    }

    /**
     * Updates the `tags` array in an existing `.content` JSON blob to `[{"name", "timestamp"}]`,
     * preserving all other `.content` fields.
     */
    fun setTagsInContent(contentBytes: ByteArray, tags: List<ContentTag>): ByteArray {
        val root = parseJson.parseToJsonElement(String(contentBytes, StandardCharsets.UTF_8)).jsonObject
        val mutable = root.toMutableMap()
        val deduped = LinkedHashMap<String, ContentTag>()
        for (tag in tags) {
            val clean = tag.name.trim()
            if (clean.isNotEmpty()) {
                deduped[clean] = ContentTag(clean, tag.timestamp)
            }
        }
        mutable["tags"] = encodeTagsArray(deduped.values.toList())
        return prettyJson.encodeToString(JsonObject.serializer(), JsonObject(mutable))
            .toByteArray(StandardCharsets.UTF_8)
    }

    /**
     * Updates `lastModified` in an existing `.metadata` JSON blob, preserving all other fields.
     */
    fun touchMetadata(metaBytes: ByteArray, nowMs: Long): ByteArray {
        val root = parseJson.parseToJsonElement(String(metaBytes, StandardCharsets.UTF_8)).jsonObject
        val mutable = root.toMutableMap()
        mutable["lastModified"] = JsonPrimitive(nowMs.toString())
        return prettyJson.encodeToString(JsonObject.serializer(), JsonObject(mutable))
            .toByteArray(StandardCharsets.UTF_8)
    }

    /**
     * Fixed-width lexicographically sortable page position string for `.content` `cPages`
     * (`"baaa"`, `"baab"`, ..., `"baba"`, ...).
     */
    fun pageOrderKey(index: Int): String {
        var idx = index.coerceAtLeast(0)
        val chars = CharArray(3)
        for (i in 2 downTo 0) {
            chars[i] = ('a'.code + (idx % 26)).toChar()
            idx /= 26
        }
        return "b" + String(chars)
    }

    /**
     * Appends [newPageIds] after the last live page in `.content` `cPages`, optionally marking
     * [removing] page IDs deleted with fresh LWW timestamps.
     */
    fun appendingPages(
        contentBytes: ByteArray,
        newPageIds: List<String>,
        removing: List<String> = emptyList()
    ): ByteArray {
        val root = parseJson.parseToJsonElement(String(contentBytes, StandardCharsets.UTF_8)).jsonObject
        val cPagesObj = root["cPages"]?.jsonObject
            ?: throw IllegalArgumentException("Notebook has no cPages list")
        val existingPages = cPagesObj["pages"]?.jsonArray?.mapNotNull { it as? JsonObject } ?: emptyList()

        var maxCounter = 0
        fun scan(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    val ts = el["timestamp"]?.jsonPrimitive?.contentOrNull
                    val n = ts?.substringAfterLast(':')?.toIntOrNull()
                    if (n != null && n > maxCounter) maxCounter = n
                    el.values.forEach(::scan)
                }
                is JsonArray -> el.forEach(::scan)
                else -> Unit
            }
        }
        scan(cPagesObj)
        fun nextStamp(): String {
            maxCounter += 1
            return "1:$maxCounter"
        }

        val dropSet = removing.toSet()
        val updatedPages = existingPages.map { pageObj ->
            val id = pageObj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (id in dropSet) {
                val m = pageObj.toMutableMap()
                m["deleted"] = buildJsonObject {
                    put("timestamp", JsonPrimitive(nextStamp()))
                    put("value", JsonPrimitive(1))
                }
                JsonObject(m)
            } else {
                pageObj
            }
        }.toMutableList()

        val livePages = updatedPages.filter { obj ->
            val del = obj["deleted"]
            val isDel = (del as? JsonObject)?.get("value")?.jsonPrimitive?.intOrNull == 1 ||
                (del as? JsonPrimitive)?.intOrNull == 1
            !isDel
        }
        val maxKey = livePages.mapNotNull { obj ->
            (obj["idx"] as? JsonObject)?.get("value")?.jsonPrimitive?.contentOrNull
                ?: (obj["idx"] as? JsonPrimitive)?.contentOrNull
        }.maxOrNull() ?: "b"

        newPageIds.forEachIndexed { i, id ->
            val suffix = "${('n'.code + i / 26).toChar()}${('a'.code + i % 26).toChar()}"
            updatedPages.add(
                buildJsonObject {
                    put("id", JsonPrimitive(id))
                    put(
                        "idx",
                        buildJsonObject {
                            put("timestamp", JsonPrimitive(nextStamp()))
                            put("value", JsonPrimitive(maxKey + suffix))
                        }
                    )
                    put(
                        "template",
                        buildJsonObject {
                            put("timestamp", JsonPrimitive(nextStamp()))
                            put("value", JsonPrimitive("Blank"))
                        }
                    )
                }
            )
        }

        val newCPages = cPagesObj.toMutableMap()
        newCPages["pages"] = JsonArray(updatedPages)
        val newRoot = root.toMutableMap()
        newRoot["cPages"] = JsonObject(newCPages)
        newRoot["pageCount"] = JsonPrimitive(livePages.size + newPageIds.size)
        return prettyJson.encodeToString(JsonObject.serializer(), JsonObject(newRoot))
            .toByteArray(StandardCharsets.UTF_8)
    }

    /**
     * Stores [files] into [blobStore] and returns a [DocumentItem] representing the notebook.
     */
    fun persistLocally(
        docId: String,
        title: String,
        parentId: String,
        files: List<NotebookFile>,
        pageIds: List<String>,
        tags: List<ContentTag>,
        nowMs: Long,
        blobStore: BlobStore,
        localOnly: Boolean = true
    ): DocumentItem {
        val subfiles = LinkedHashMap<String, String>(files.size)
        val entries = ArrayList<com.unremarkable.core.model.Entry>(files.size)
        for (f in files) {
            val hash = IndexParser.computeRootHash(f.data)
            blobStore.putBlob(hash, f.data)
            subfiles[f.name] = hash
            entries.add(
                com.unremarkable.core.model.Entry(
                    hash = hash,
                    type = com.unremarkable.core.model.Entry.FILE_TYPE,
                    docId = f.name,
                    subfiles = 0,
                    size = f.data.size.toLong()
                )
            )
        }
        val (schemaBytes, docHash) = IndexParser.buildDocSchema(entries, com.unremarkable.core.model.Entry.SCHEMA_V4, docId)
        blobStore.putBlob(docHash, schemaBytes)

        return DocumentItem(
            id = docId,
            visibleName = title,
            parent = parentId,
            isFolder = false,
            pageCount = pageIds.size,
            pinned = false,
            deleted = false,
            lastModified = nowMs,
            tags = tags.map { it.name },
            hash = docHash,
            fileType = "notebook",
            subfiles = subfiles,
            pages = pageIds.map { PageRef(it, -1) },
            localOnly = localOnly,
            authoredHere = true
        )
    }

    /**
     * Checks whether a [DocumentItem] is a native `.rm` notebook (as opposed to a PDF or EPUB).
     */
    fun isNativeNotebook(doc: DocumentItem): Boolean =
        !doc.isFolder && !doc.deleted && !doc.isDemoSeed && doc.parent != "trash" &&
            (doc.fileType.equals("notebook", true) || doc.fileType.isBlank() && doc.subfiles.keys.any { it.endsWith(".rm") }) &&
            doc.subfiles.keys.none { it.endsWith(".pdf", true) || it.endsWith(".epub", true) }

    fun canReplaceText(doc: DocumentItem): Boolean = isNativeNotebook(doc) &&
        doc.tags.none { it.equals(com.unremarkable.core.model.TaskText.GENERATED_TAG, ignoreCase = true) }

    internal fun wasAuthoredHere(content: String?): Boolean = content != null && runCatching {
        parseJson.parseToJsonElement(content).jsonObject["extraMetadata"]?.jsonObject
            ?.get("unremarkableWriter")?.jsonPrimitive?.content == "android"
    }.getOrDefault(false)

    private fun encodeTagsArray(tags: List<ContentTag>): JsonArray = buildJsonArray {
        for (t in tags) {
            add(
                buildJsonObject {
                    put("name", JsonPrimitive(t.name))
                    put("timestamp", JsonPrimitive(t.timestamp))
                }
            )
        }
    }
}
