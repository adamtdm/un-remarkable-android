package com.unremarkable.android.render

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.unremarkable.android.storage.AnnotationStore
import com.unremarkable.android.ui.components.DrawnStroke
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.render.Highlight
import com.unremarkable.core.render.RmBinaryParser
import com.unremarkable.core.render.RmPalette
import com.unremarkable.core.render.ToolType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DocumentExporter {

    suspend fun exportAnnotatedPdf(
        context: Context,
        document: DocumentItem,
        totalPages: Int,
        pdfRenderer: PdfDocumentRenderer?,
        blobStore: BlobStore?,
        annotationStore: AnnotationStore?,
        saveToPublicDownloads: Boolean = true
    ): File = withContext(Dispatchers.Default) {
        val pdfDoc = PdfDocument()

        val safeTitle = sanitizeExportName(document.visibleName, "Notebook")
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val outputFile = File(exportDir, "${safeTitle}_annotated.pdf")

        try {
            val pageW = 1404
            val pageH = 1872

            for (pageIdx in 0 until totalPages) {
                val pageNum = pageIdx + 1

                // Locate cached .rm page scene & pasted-image resolver if present
                val rmHash = resolveRmBlobHash(document, pageIdx)
                val rmPage = rmHash?.let { blobStore?.getBlob(it) }?.let { RmBinaryParser.parse(it) }
                val imageResolver = buildPageImageResolver(document, pageIdx, blobStore)

                val pdfIdx = resolvePdfPageIndex(document, pageIdx)
                val isPdfPage = pdfRenderer != null && pdfIdx in 0 until pdfRenderer.pageCount
                val pageBitmap = if (isPdfPage) {
                    pdfRenderer!!.renderPage(pdfIdx, pageW, pageH)
                } else {
                    RmPageCanvasRenderer.renderNotebookPage(
                        rmPage = rmPage,
                        darkMode = false,
                        targetWidth = pageW,
                        targetHeight = pageH,
                        extendLongPages = true,
                        imageResolver = imageResolver
                    )
                }

                try {
                    val outW = pageBitmap.width.coerceAtLeast(1)
                    val outH = pageBitmap.height.coerceAtLeast(1)
                    val pageInfo = PdfDocument.PageInfo.Builder(outW, outH, pageNum).create()
                    val page = pdfDoc.startPage(pageInfo)
                    val canvas = page.canvas

                    canvas.drawBitmap(pageBitmap, 0f, 0f, null)
                    if (isPdfPage && rmPage != null) {
                        RmPageCanvasRenderer.drawRmOverlay(
                            canvas = canvas,
                            rmPage = rmPage,
                            darkMode = false,
                            targetWidth = outW,
                            targetHeight = outH,
                            imageResolver = imageResolver
                        )
                    }

                    // Draw local Android touch/stylus annotations scaled to actual page dimensions
                    val strokes = annotationStore?.loadStrokes(document.id, pageNum).orEmpty()
                    drawStrokesToCanvas(canvas, strokes, outW, outH)

                    pdfDoc.finishPage(page)
                } finally {
                    if (!pageBitmap.isRecycled) pageBitmap.recycle()
                }
            }

            FileOutputStream(outputFile).use { out ->
                pdfDoc.writeTo(out)
            }
        } finally {
            pdfDoc.close()
        }

        if (saveToPublicDownloads) {
            saveCopyToPublicDownloads(context, outputFile, "${safeTitle}_annotated.pdf", "application/pdf")
        }
        outputFile
    }

    internal fun sanitizeExportName(raw: String, fallback: String): String =
        raw.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }
            .trim()
            .ifBlank { fallback }

    /**
     * Collects all non-deleted documents inside [folder] recursively, paired with their
     * sanitized relative subfolder path (empty string for direct children). Cycle-safe.
     */
    internal fun collectFolderDocuments(
        folder: DocumentItem,
        allDocuments: List<DocumentItem>
    ): List<Pair<String, DocumentItem>> {
        val active = allDocuments.filter { !it.deleted && it.parent != "trash" }
        val childrenByParent = active.groupBy { it.parent }
        val out = mutableListOf<Pair<String, DocumentItem>>()
        val visitedFolders = hashSetOf(folder.id)

        fun walk(parentId: String, prefix: String) {
            val children = childrenByParent[parentId]
                .orEmpty()
                .sortedWith(compareBy<DocumentItem>({ it.isFolder }, { it.visibleName.lowercase() }))
            for (child in children) {
                if (child.isFolder) {
                    if (visitedFolders.add(child.id)) {
                        val sub = sanitizeExportName(child.visibleName, "Folder")
                        val nextPrefix = if (prefix.isEmpty()) sub else "$prefix/$sub"
                        walk(child.id, nextPrefix)
                    }
                } else {
                    out.add(prefix to child)
                }
            }
        }

        walk(folder.id, "")
        return out
    }

    internal fun uniqueZipEntryName(desired: String, used: MutableSet<String>): String {
        if (used.add(desired)) return desired
        val dot = desired.lastIndexOf('.')
        val base = if (dot > 0) desired.substring(0, dot) else desired
        val ext = if (dot > 0) desired.substring(dot) else ""
        var n = 2
        while (true) {
            val candidate = "${base}_$n$ext"
            if (used.add(candidate)) return candidate
            n++
        }
    }

    /**
     * Exports a folder recursively as a ZIP containing annotated PDFs and cached original files.
     */
    suspend fun exportFolderAsZip(
        context: Context,
        folder: DocumentItem,
        allDocuments: List<DocumentItem>,
        blobStore: BlobStore?,
        annotationStore: AnnotationStore?
    ): File = withContext(Dispatchers.Default) {
        val items = collectFolderDocuments(folder, allDocuments)
        if (items.isEmpty()) {
            throw IllegalStateException("Folder \"${folder.visibleName}\" has no documents to export")
        }

        val safeFolderName = sanitizeExportName(folder.visibleName, "Folder")
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val zipFile = File(exportDir, "${safeFolderName}_export.zip")
        val usedEntries = HashSet<String>()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            for ((relDir, doc) in items) {
                val safeTitle = sanitizeExportName(doc.visibleName, "Document")
                val dirPrefix = if (relDir.isEmpty()) "" else "$relDir/"

                // 1. Include cached original payload (.pdf or .epub) when available locally
                val origEntry = doc.subfiles.entries.firstOrNull {
                    it.key.endsWith(".pdf", ignoreCase = true) || it.key.endsWith(".epub", ignoreCase = true)
                }
                val origFile = origEntry?.value
                    ?.takeIf { blobStore?.hasBlob(it) == true }
                    ?.let { blobStore?.getBlobFile(it) }
                    ?.takeIf { it.exists() && it.length() > 0L }

                if (origFile != null) {
                    val ext = origEntry.key.substringAfterLast('.', "pdf").lowercase()
                    val entryName = uniqueZipEntryName("${dirPrefix}originals/${safeTitle}.$ext", usedEntries)
                    zos.putNextEntry(ZipEntry(entryName))
                    origFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }

                // 2. Render & include annotated PDF
                val pdfRenderer = if (origFile != null && origEntry.key.endsWith(".pdf", ignoreCase = true)) {
                    PdfDocumentRenderer.open(origFile)
                } else null
                val totalPages = maxOf(doc.pages.size, doc.pageCount, pdfRenderer?.pageCount ?: 0, 1)
                var annotatedFile: File? = null
                try {
                    annotatedFile = exportAnnotatedPdf(
                        context = context,
                        document = doc,
                        totalPages = totalPages,
                        pdfRenderer = pdfRenderer,
                        blobStore = blobStore,
                        annotationStore = annotationStore,
                        saveToPublicDownloads = false
                    )
                    val entryName = uniqueZipEntryName("${dirPrefix}${safeTitle}_annotated.pdf", usedEntries)
                    zos.putNextEntry(ZipEntry(entryName))
                    annotatedFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                } finally {
                    pdfRenderer?.close()
                    annotatedFile?.delete()
                }
            }
        }

        saveCopyToPublicDownloads(context, zipFile, "${safeFolderName}_export.zip", "application/zip")
        zipFile
    }

    /**
     * Maps a logical page index to its backing PDF page index (`-1` for inserted blank note pages).
     * When `cPages` omits `redir` across the entire document, falls back to 1:1 `pageIdx` mapping.
     */
    fun resolvePdfPageIndex(document: DocumentItem, pageIdx: Int): Int {
        if (document.pages.isEmpty()) return pageIdx
        val hasExplicitRedir = document.pages.any { it.redir >= 0 }
        if (!hasExplicitRedir) return pageIdx
        if (pageIdx >= document.pages.size) return pageIdx
        return document.pages[pageIdx].redir
    }

    fun resolveRmBlobHash(document: DocumentItem, pageIdx: Int): String? {
        val pageId = document.pages.getOrNull(pageIdx)?.pageId
        if (!pageId.isNullOrBlank()) {
            document.subfiles["${document.id}/$pageId.rm"]?.let { return it }
            document.subfiles.entries.firstOrNull { it.key.endsWith("/$pageId.rm") || it.key == "$pageId.rm" }?.let { return it.value }
        }
        // Fallback if pages array was absent in legacy metadata
        val rmEntries = document.subfiles.entries.filter { it.key.endsWith(".rm", ignoreCase = true) }
        return rmEntries.getOrNull(pageIdx)?.value
    }

    fun buildPageImageResolver(
        document: DocumentItem,
        pageIdx: Int,
        blobStore: BlobStore?
    ): ((String) -> ByteArray?)? {
        if (blobStore == null) return null
        val pageId = document.pages.getOrNull(pageIdx)?.pageId
        return { fileName ->
            val directKey = if (!pageId.isNullOrBlank()) "${document.id}/$pageId/$fileName" else null
            val hash = directKey?.let { document.subfiles[it] }
                ?: document.subfiles.entries.firstOrNull { (k, _) ->
                    (!pageId.isNullOrBlank() && k.endsWith("/$pageId/$fileName")) ||
                        k.endsWith("/$fileName") || k == fileName
                }?.value
            hash?.let { blobStore.getBlob(it) }
        }
    }

    fun formatHighlightsMarkdown(
        documentTitle: String,
        highlights: List<Pair<Int, Highlight>>
    ): String? {
        val valid = highlights.filter { it.second.text.isNotBlank() }
        if (valid.isEmpty()) return null

        val displayTitle = documentTitle.ifBlank { "Document" }
        val sb = StringBuilder()
        sb.append("# ").append(displayTitle).append(" — Highlights\n")

        val grouped = valid.groupBy({ it.first }, { it.second }).toSortedMap()
        for ((pageNum, pageHighlights) in grouped) {
            sb.append("\n## Page ").append(pageNum).append("\n\n")
            for (hl in pageHighlights) {
                for (line in hl.text.trim().lines()) {
                    sb.append("> ").append(line.trimEnd()).append("\n")
                }
                sb.append("\n")
            }
        }
        return sb.toString()
    }

    internal fun strokeScaleFor(stroke: DrawnStroke, width: Int, height: Int): Pair<Float, Float> {
        val isNormalized = stroke.points.all { it.x <= 1.5f && it.y <= 1.5f }
        return if (isNormalized) width.toFloat() to height.toFloat() else 1f to 1f
    }

    fun exportHighlightsMarkdown(
        context: Context,
        documentTitle: String,
        highlights: List<Pair<Int, Highlight>>
    ): File? {
        val markdown = formatHighlightsMarkdown(documentTitle, highlights) ?: return null

        val safeTitle = documentTitle
            .filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }
            .trim()
            .ifBlank { "Document" }

        return try {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val fileName = "${safeTitle}_highlights.md"
            val outputFile = File(exportDir, fileName)
            outputFile.writeText(markdown, StandardCharsets.UTF_8)
            saveCopyToPublicDownloads(context, outputFile, fileName, "text/markdown")
            outputFile
        } catch (_: Exception) {
            null
        }
    }

    private fun drawStrokesToCanvas(canvas: Canvas, strokes: List<DrawnStroke>, width: Int, height: Int) {
        if (strokes.isEmpty()) return

        val path = android.graphics.Path()
        for (stroke in strokes) {
            if (stroke.points.size < 2) continue
            val (sx, sy) = strokeScaleFor(stroke, width, height)
            val rgba = RmPalette.getColor(stroke.color.value, darkMode = false)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = rgba.toArgbInt(stroke.opacity)
                strokeWidth = stroke.strokeWidth * (width / 600f).coerceAtLeast(1f)
                style = Paint.Style.STROKE
                strokeCap = if (stroke.tool == ToolType.HIGHLIGHTER) Paint.Cap.SQUARE else Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

            path.reset()
            path.moveTo(stroke.points[0].x * sx, stroke.points[0].y * sy)
            for (i in 1 until stroke.points.size) {
                path.lineTo(stroke.points[i].x * sx, stroke.points[i].y * sy)
            }
            canvas.drawPath(path, paint)
        }
    }

    fun saveCopyToPublicDownloads(context: Context, sourceFile: File, displayName: String, mimeType: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
        } catch (_: Exception) {
            // Non-fatal: Share sheet still works from cacheDir via FileProvider
        }
    }

    fun shareExportedFile(context: Context, file: File, mimeType: String, title: String) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share $title"))
        } catch (_: Exception) {}
    }
}
