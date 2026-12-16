package com.unremarkable.android.render

import com.unremarkable.core.converter.ConverterConfig
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import java.util.Locale

enum class ImportFileKind {
    PDF,
    EPUB,
    OFFICE,
    IMAGE_OR_CBZ
}

object DocumentImportRules {
    val supportedMimeTypes: Array<String> = arrayOf(
        "application/pdf",
        "application/epub+zip",
        "application/vnd.comicbook+zip",
        "application/x-cbz",
        "application/zip",
        "image/*",
        *OfficeFormats.mimeTypes
    )

    fun classify(fileName: String, mimeType: String? = null): ImportFileKind {
        if (OfficeFormats.isOffice(fileName)) return ImportFileKind.OFFICE
        val lower = fileName.lowercase(Locale.US)
        if (lower.endsWith(".pdf")) return ImportFileKind.PDF
        if (lower.endsWith(".epub")) return ImportFileKind.EPUB
        val mime = mimeType?.lowercase(Locale.US)
        return when {
            mime == "application/pdf" -> ImportFileKind.PDF
            mime == "application/epub+zip" -> ImportFileKind.EPUB
            mime != null && mime in OfficeFormats.mimeTypes -> ImportFileKind.OFFICE
            else -> ImportFileKind.IMAGE_OR_CBZ
        }
    }

    fun supportsNoConversion(fileName: String, mimeType: String? = null): Boolean {
        val kind = classify(fileName, mimeType)
        return kind == ImportFileKind.PDF || kind == ImportFileKind.EPUB
    }

    fun noConversionDisabledReason(
        fileNames: List<String>,
        mimeTypes: List<String?> = emptyList()
    ): String? {
        if (fileNames.isEmpty()) return null
        val kinds = fileNames.mapIndexed { index, name -> classify(name, mimeTypes.getOrNull(index)) }
        if (kinds.any { it == ImportFileKind.PDF || it == ImportFileKind.EPUB }) return null
        return if (kinds.all { it == ImportFileKind.OFFICE }) {
            "Office files must be converted to PDF on your companion."
        } else {
            "Images and CBZ archives must be converted to PDF."
        }
    }

    fun formatBulkSummary(importedCount: Int, failures: List<Pair<String, String>>): String {
        if (failures.isEmpty()) {
            return "Imported $importedCount file${if (importedCount == 1) "" else "s"}"
        }
        val (firstName, firstReason) = failures.first()
        val suffix = if (failures.size > 1) " (+${failures.size - 1} more)" else ""
        return "Imported $importedCount, ${failures.size} failed: $firstName — $firstReason$suffix"
    }

    fun buildImportedDocument(
        docId: String,
        rawFileName: String,
        parentId: String,
        fileType: String,
        hash: String,
        sizeBytes: Long,
        pageCount: Int,
        config: ConverterConfig,
        isOffice: Boolean,
        wasConverted: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): DocumentItem {
        val baseName = rawFileName.substringBeforeLast('.').ifBlank { "Document" }
        val ext = if (fileType.equals("epub", ignoreCase = true)) "epub" else "pdf"
        val visibleName = when {
            !wasConverted || isOffice -> baseName
            else -> "$baseName (${config.targetProfile.id.uppercase(Locale.US)})"
        }
        val tags = when {
            isOffice -> listOf("Office")
            wasConverted -> listOf("Optimized", config.targetProfile.id)
            else -> emptyList()
        }
        val pages = if (ext == "pdf" && pageCount > 0) {
            (0 until pageCount).map { PageRef("page-$it", it) }
        } else {
            emptyList()
        }
        return DocumentItem(
            id = docId,
            visibleName = visibleName,
            parent = parentId,
            isFolder = false,
            fileType = ext,
            pageCount = pageCount,
            pages = pages,
            pinned = false,
            lastModified = nowMs,
            hash = hash,
            subfiles = mapOf("$docId.$ext" to hash),
            tags = tags,
            localOnly = true,
            sizeBytes = sizeBytes
        )
    }
}
