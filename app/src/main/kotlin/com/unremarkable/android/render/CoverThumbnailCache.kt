package com.unremarkable.android.render

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.render.RmBinaryParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shared in-memory LRU cache (16 MB cap by allocation byte count) for document cover thumbnails,
 * preventing redundant PDF/`.rm` re-rendering across library cards, shelves, and workspace panes.
 */
object CoverThumbnailCache {

    private const val MAX_CACHE_BYTES = 16 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)
    }

    fun cacheKey(
        docId: String,
        docHash: String,
        subfileCount: Int,
        isDarkTheme: Boolean,
        targetWidth: Int,
        targetHeight: Int
    ): String = "$docId|$docHash|$subfileCount|$isDarkTheme|${targetWidth}x$targetHeight"

    fun get(key: String): Bitmap? = cache.get(key)?.takeUnless { it.isRecycled }

    fun put(key: String, bitmap: Bitmap) {
        if (!bitmap.isRecycled) {
            cache.put(key, bitmap)
        }
    }

    fun evictAll() {
        cache.evictAll()
    }
}

@Composable
fun rememberCoverThumbnail(
    doc: DocumentItem,
    blobStore: BlobStore?,
    isDarkTheme: Boolean = false,
    targetWidth: Int,
    targetHeight: Int
): Bitmap? {
    val key = CoverThumbnailCache.cacheKey(
        docId = doc.id,
        docHash = doc.hash,
        subfileCount = doc.subfiles.size,
        isDarkTheme = isDarkTheme,
        targetWidth = targetWidth,
        targetHeight = targetHeight
    )

    var coverThumb by remember(key) {
        mutableStateOf(CoverThumbnailCache.get(key))
    }

    LaunchedEffect(doc.id, doc.hash, doc.subfiles.size, isDarkTheme, targetWidth, targetHeight) {
        if (doc.isFolder || blobStore == null) return@LaunchedEffect

        CoverThumbnailCache.get(key)?.let { cached ->
            coverThumb = cached
            return@LaunchedEffect
        }

        val rendered = withContext(Dispatchers.IO) {
            try {
                val pdfEntry = doc.subfiles.entries.firstOrNull { it.key.endsWith(".pdf", ignoreCase = true) }
                if (pdfEntry != null && blobStore.hasBlob(pdfEntry.value)) {
                    val file = blobStore.getBlobFile(pdfEntry.value)
                    PdfDocumentRenderer.open(file)?.use { pdf ->
                        val pageIdx = doc.pages.firstOrNull()?.redir?.takeIf { it >= 0 } ?: 0
                        if (pageIdx in 0 until pdf.pageCount) {
                            return@withContext pdf.renderPage(pageIdx, targetWidth, targetHeight)
                        }
                    }
                }

                val rmHash = DocumentExporter.resolveRmBlobHash(doc, 0)
                if (rmHash != null && blobStore.hasBlob(rmHash)) {
                    val bytes = blobStore.getBlob(rmHash) ?: return@withContext null
                    val scene = RmBinaryParser.parse(bytes) ?: return@withContext null
                    val imageResolver = DocumentExporter.buildPageImageResolver(doc, 0, blobStore)
                    return@withContext RmPageCanvasRenderer.renderNotebookPage(
                        rmPage = scene,
                        darkMode = isDarkTheme,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        imageResolver = imageResolver
                    )
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        if (rendered != null) {
            CoverThumbnailCache.put(key, rendered)
            coverThumb = rendered
        }
    }

    return coverThumb
}
