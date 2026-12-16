package com.unremarkable.android.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.unremarkable.android.epub.EpubBook
import com.unremarkable.android.render.DocumentExporter
import com.unremarkable.android.render.PdfDocumentRenderer
import com.unremarkable.android.render.PdfOutlineParser
import com.unremarkable.android.render.RmPageCanvasRenderer
import com.unremarkable.android.render.TocEntry
import com.unremarkable.android.storage.AnnotationStore
import com.unremarkable.android.storage.AppSettings
import com.unremarkable.android.storage.DocumentDarkModeOverride
import com.unremarkable.android.storage.PageTurnMode
import com.unremarkable.android.ui.components.*
import com.unremarkable.android.ui.theme.BasaltBgPrimary
import com.unremarkable.android.ui.theme.BasaltBgSecondary
import com.unremarkable.android.ui.theme.BasaltBgTertiary
import com.unremarkable.android.ui.theme.BasaltBorder
import com.unremarkable.android.ui.theme.PaperBgPrimary
import com.unremarkable.android.ui.theme.PaperBorder
import com.unremarkable.android.ui.theme.Zinc800
import com.unremarkable.android.ui.theme.Zinc900
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.cloud.RMCloudClient
import com.unremarkable.core.cloud.TypedNotebook
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.render.Highlight
import com.unremarkable.core.render.RmBinaryParser
import com.unremarkable.core.render.TypedTextMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class FitMode { FIT_PAGE, FIT_WIDTH }

private class RenderedSpread(
    val docId: String,
    val leftPage: Int,
    val rightPage: Int?,
    val leftBitmap: Bitmap?,
    val rightBitmap: Bitmap?
)

@Composable
fun ReaderScreen(
    document: DocumentItem,
    allDocuments: List<DocumentItem> = emptyList(),
    blobStore: BlobStore? = null,
    annotationStore: AnnotationStore? = null,
    appSettings: AppSettings? = null,
    cloudClient: RMCloudClient? = null,
    isFoldable: Boolean = false,
    isFullscreen: Boolean = false,
    isBackEnabled: Boolean = true,
    onToggleFullscreen: () -> Unit = {},
    onSelectDocument: (DocumentItem) -> Unit = {},
    onOpenMeetingRecorder: () -> Unit = {},
    onOptimizeCurrentPdf: ((File, String) -> Unit)? = null,
    onPageChanged: ((docId: String, pageIndex: Int) -> Unit)? = null,
    onEditPageText: (suspend (docId: String, pageIndex: Int, markdown: String) -> DocumentItem?)? = null,
    initialPageOverride: Int? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    val resolvedInitialIdx = initialPageOverride ?: document.lastOpenedPage
    val initialPage = (resolvedInitialIdx + 1).coerceAtLeast(1)
    var totalPages by remember(document.id) {
        mutableIntStateOf(maxOf(document.pages.size, document.pageCount, 1))
    }
    var currentPage by remember(document.id, initialPageOverride) {
        mutableIntStateOf(if (totalPages > 1) initialPage.coerceIn(1, totalPages) else initialPage)
    }

    val currentReadingPage by rememberUpdatedState(currentPage)
    val currentDoc by rememberUpdatedState(document)
    var lastNotifiedPage by remember(document.id) { mutableIntStateOf(currentPage) }

    LaunchedEffect(document.id, currentPage) {
        if (currentPage != lastNotifiedPage) {
            lastNotifiedPage = currentPage
            onPageChanged?.invoke(document.id, currentPage - 1)
        }
    }

    val isAppDark = MaterialTheme.colorScheme.background == BasaltBgPrimary
    val isComicTag = remember(document) {
        document.tags.any { it.equals("Comic", ignoreCase = true) || it.equals("Optimized", ignoreCase = true) } ||
            document.visibleName.endsWith(".cbz", ignoreCase = true) ||
            document.visibleName.contains("comic", ignoreCase = true)
    }

    // Per-file persisted dark-mode override (Auto / Always invert / Never)
    var darkModeOverride by remember(document.id) {
        mutableStateOf(appSettings?.getDocumentDarkModeOverride(document.id) ?: DocumentDarkModeOverride.AUTO)
    }
    var autoDetectedArtwork by remember(document.id) { mutableStateOf(isComicTag) }
    val effectiveInvert = when (darkModeOverride) {
        DocumentDarkModeOverride.ALWAYS -> true
        DocumentDarkModeOverride.NEVER -> false
        DocumentDarkModeOverride.AUTO -> isAppDark && !autoDetectedArtwork
    }
    var showDarkModeMenu by remember { mutableStateOf(false) }

    fun setDarkModeOverrideForDocument(next: DocumentDarkModeOverride) {
        darkModeOverride = next
        appSettings?.setDocumentDarkModeOverride(document.id, next)
        val msg = when (next) {
            DocumentDarkModeOverride.AUTO -> "Dark mode: Auto (saved for this file)"
            DocumentDarkModeOverride.ALWAYS -> "Dark mode: Always invert (saved for this file)"
            DocumentDarkModeOverride.NEVER -> "Dark mode: Original colors (saved for this file)"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    val globalReadingMode = appSettings?.defaultReadingMode ?: "paged"
    val globalPageTurnMode = appSettings?.pageTurnMode ?: PageTurnMode.SWIPE
    var readingMode by remember(document.id, globalReadingMode) {
        mutableStateOf(appSettings?.getDocumentReadingMode(document.id) ?: globalReadingMode)
    }
    val isScrollMode = readingMode == "scroll"
    var pageTurnMode by remember(document.id, globalPageTurnMode) {
        mutableStateOf(appSettings?.getDocumentPageTurnMode(document.id) ?: globalPageTurnMode)
    }
    var fitMode by remember(document.id) { mutableStateOf(if (appSettings?.getDocumentReaderFlag(document.id, "fit_width") == true) FitMode.FIT_WIDTH else FitMode.FIT_PAGE) }
    var isRtl by remember(document.id) { mutableStateOf(appSettings?.getDocumentReaderFlag(document.id, "rtl") == true) }
    var coverAlone by remember(document.id) { mutableStateOf(appSettings?.getDocumentReaderFlag(document.id, "cover_alone") ?: true) }
    var isHudVisible by remember { mutableStateOf(true) }
    var isDrawingMode by remember { mutableStateOf(false) }
    var dualPagePreference by remember(document.id) { mutableStateOf(appSettings?.getDocumentReaderFlag(document.id, "dual_page") == true) }
    val isDualPageMode = dualPagePreference && !isScrollMode
    var isScrubbing by remember(document.id) { mutableStateOf(false) }
    var scrubPageIdx by remember(document.id) { mutableIntStateOf((currentPage - 1).coerceAtLeast(0)) }

    // Pinch-to-Zoom & Pan state (reset atomically with renderedSpread so old page never jumps before swap)
    var zoomScale by remember(document.id) { mutableFloatStateOf(1f) }
    var panOffset by remember(document.id) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    fun resetZoom() {
        zoomScale = 1f
        panOffset = Offset.Zero
    }

    fun clampPan(offset: Offset, scale: Float): Offset {
        if (scale <= 1.01f || viewportSize.width == 0 || viewportSize.height == 0) return Offset.Zero
        val maxX = (viewportSize.width * (scale - 1f)) / 2f + 48f
        val maxY = (viewportSize.height * (scale - 1f)) / 2f + 48f
        return Offset(
            offset.x.coerceIn(-maxX, maxX),
            offset.y.coerceIn(-maxY, maxY)
        )
    }

    // System Back gesture: exit drawing -> reset zoom -> back to library
    BackHandler(enabled = isBackEnabled) {
        when {
            isDrawingMode -> isDrawingMode = false
            zoomScale > 1.05f -> resetZoom()
            else -> onBack()
        }
    }

    // Dialog & Menu States
    var showThumbnailGrid by remember { mutableStateOf(false) }
    var showPageJumpDialog by remember { mutableStateOf(false) }
    var showTocDialog by remember { mutableStateOf(false) }
    var showSleepScreenStudio by remember { mutableStateOf(false) }
    var showFavoritesShelf by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    var bookmarkedPages by remember(document.id) { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(document.id, annotationStore) {
        bookmarkedPages = if (annotationStore != null) {
            withContext(Dispatchers.IO) { annotationStore.getBookmarks(document.id) }
        } else {
            emptySet()
        }
    }
    val isCurrentPageBookmarked = currentPage in bookmarkedPages

    val leftPage = remember(currentPage, isDualPageMode, coverAlone) {
        readerSpreadStart(currentPage, isDualPageMode, coverAlone)
    }
    val rightPage = remember(leftPage, isDualPageMode, totalPages, coverAlone) {
        if (!isDualPageMode || (coverAlone && leftPage == 1)) null else (leftPage + 1).takeIf { it <= totalPages }
    }

    // Local stylus/touch annotation strokes (loaded off main thread)
    var pageStrokesMap by remember(document.id) { mutableStateOf<Map<Int, List<DrawnStroke>>>(emptyMap()) }
    LaunchedEffect(document.id, leftPage, rightPage, annotationStore) {
        if (annotationStore != null) {
            val (leftStrokes, rightStrokes) = withContext(Dispatchers.IO) {
                annotationStore.loadStrokes(document.id, leftPage) to
                    rightPage?.let { annotationStore.loadStrokes(document.id, it) }
            }
            val updated = pageStrokesMap.toMutableMap()
            updated[leftPage] = leftStrokes
            if (rightPage != null && rightStrokes != null) {
                updated[rightPage] = rightStrokes
            }
            pageStrokesMap = updated
        }
    }

    // Auto-hide HUD after 4.5s of inactivity while reading cleanly
    LaunchedEffect(isHudVisible, isDrawingMode, currentPage, isScrubbing) {
        if (isHudVisible && !isDrawingMode && !isScrubbing) {
            delay(4500)
            isHudVisible = false
        }
    }

    // Payload detection: PDF ("original layout"), reflowable EPUB, or native .rm Notebook
    val pdfEntry = remember(document.id, document.subfiles) {
        document.subfiles.entries.find { it.key.endsWith(".pdf", ignoreCase = true) }
    }
    val pdfHash = pdfEntry?.value ?: if (document.fileType.equals("pdf", ignoreCase = true)) document.hash.takeIf { it.isNotBlank() } else null
    val epubEntry = remember(document.id, document.subfiles) {
        document.subfiles.entries.find { it.key.endsWith(".epub", ignoreCase = true) }
    }
    val epubHash = epubEntry?.value ?: if (pdfHash == null && document.fileType.equals("epub", ignoreCase = true)) document.hash.takeIf { it.isNotBlank() } else null
    var preferOriginalPdfLayout by remember(document.id) {
        mutableStateOf(appSettings?.getEpubPreferOriginalLayout(document.id) ?: true)
    }
    val useReflowableEpub = !epubHash.isNullOrBlank() && (pdfHash.isNullOrBlank() || !preferOriginalPdfLayout)

    // The reflowable EPUB reader reports its own position; currentPage is never updated there,
    // so reporting it on close would send the tablet back to page 1.
    val epubReportsOwnPosition by rememberUpdatedState(useReflowableEpub)
    DisposableEffect(document.id) {
        onDispose {
            if (epubReportsOwnPosition) return@onDispose
            val pageIdx = currentReadingPage - 1
            if (pageIdx != currentDoc.lastOpenedPage) {
                onPageChanged?.invoke(currentDoc.id, pageIdx)
            }
        }
    }

    var pdfRenderer by remember(document.id, pdfHash) { mutableStateOf<PdfDocumentRenderer?>(null) }
    var epubBook by remember(document.id, epubHash) { mutableStateOf<EpubBook?>(null) }
    var isLoadingFile by remember(document.id, pdfHash, epubHash, useReflowableEpub) {
        mutableStateOf(blobStore != null && (!pdfHash.isNullOrBlank() || !epubHash.isNullOrBlank()))
    }
    var loadError by remember(document.id) { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    var showEditPageTextDialog by remember { mutableStateOf(false) }
    var editPageInitialMarkdown by remember { mutableStateOf("") }
    var isSavingPageText by remember { mutableStateOf(false) }
    val canEditTypedText = remember(document, pdfHash, epubHash, onEditPageText) {
        onEditPageText != null && pdfHash == null && epubHash == null && TypedNotebook.canReplaceText(document)
    }

    fun openEditCurrentPageText() {
        val pageIdx = (currentPage - 1).coerceAtLeast(0)
        coroutineScope.launch {
            val initialMd = withContext(Dispatchers.IO) {
                val hash = DocumentExporter.resolveRmBlobHash(document, pageIdx)
                val bytes = if (!hash.isNullOrBlank() && blobStore != null) {
                    blobStore.getBlob(hash) ?: run {
                        val key = document.subfiles.entries.firstOrNull { it.value == hash }?.key.orEmpty()
                        if (cloudClient != null) {
                            runCatching {
                                cloudClient.getBlob(hash, key).also { blobStore.putBlob(hash, it) }
                            }.getOrNull()
                        } else null
                    }
                } else null
                bytes?.let { RmBinaryParser.parse(it) }?.let { TypedTextMarkdown.toMarkdown(it) }.orEmpty()
            }
            editPageInitialMarkdown = initialMd
            showEditPageTextDialog = true
        }
    }

    var renderedSpread by remember(document.id) {
        mutableStateOf(RenderedSpread(document.id, 1, null, null, null))
    }
    val displayedLeftPage = renderedSpread.leftPage
    val displayedRightPage = renderedSpread.rightPage
    val leftBitmap = renderedSpread.leftBitmap
    val rightBitmap = renderedSpread.rightBitmap
    var isPageRendering by remember(document.id) { mutableStateOf(false) }

    // Download & open base PDF or EPUB container on-demand
    LaunchedEffect(document.id, pdfHash, epubHash, useReflowableEpub, retryToken) {
        loadError = null
        if (blobStore == null) {
            isLoadingFile = false
            return@LaunchedEffect
        }

        if (useReflowableEpub && !epubHash.isNullOrBlank()) {
            isLoadingFile = true
            try {
                val blobFile = blobStore.getBlobFile(epubHash)
                if (!blobFile.exists() || blobFile.length() == 0L) {
                    if (cloudClient != null) {
                        try {
                            cloudClient.downloadBlobToFile(epubHash, blobFile, epubEntry?.key ?: "${document.id}.epub")
                        } catch (e: Exception) {
                            loadError = e.message ?: "Unable to download EPUB from reMarkable Cloud"
                        }
                    } else {
                        loadError = "Connect to reMarkable Cloud to download this EPUB"
                    }
                }
                if (blobFile.exists() && blobFile.length() > 0L) {
                    val opened = withContext(Dispatchers.Default) {
                        runCatching { EpubBook.open(blobFile) }
                    }
                    opened.onSuccess { book ->
                        epubBook = book
                    }.onFailure { err ->
                        loadError = err.message ?: "EPUB file could not be opened"
                    }
                }
            } finally {
                isLoadingFile = false
            }
        } else if (!pdfHash.isNullOrBlank()) {
            isLoadingFile = true
            try {
                val blobFile = blobStore.getBlobFile(pdfHash)
                if (!blobFile.exists() || blobFile.length() == 0L) {
                    if (cloudClient != null) {
                        try {
                            cloudClient.downloadBlobToFile(pdfHash, blobFile, pdfEntry?.key ?: "${document.id}.pdf")
                        } catch (e: Exception) {
                            loadError = e.message ?: "Unable to download PDF from reMarkable Cloud"
                        }
                    } else {
                        loadError = "Connect to reMarkable Cloud to download this PDF"
                    }
                }
                if (blobFile.exists() && blobFile.length() > 0L) {
                    val opened = withContext(Dispatchers.IO) { PdfDocumentRenderer.open(blobFile) }
                    if (opened != null) {
                        pdfRenderer = opened
                        totalPages = maxOf(document.pages.size, opened.pageCount, 1)
                    } else {
                        loadError = "PDF file could not be opened"
                    }
                }
            } finally {
                isLoadingFile = false
            }
        } else {
            isLoadingFile = false
            val rmCount = document.subfiles.keys.count { it.endsWith(".rm", ignoreCase = true) }
            totalPages = maxOf(document.pages.size, document.pageCount, rmCount, 1)
        }
        if (currentPage > totalPages) {
            currentPage = totalPages
        } else if (currentPage == 1 && initialPage > 1 && totalPages >= initialPage) {
            currentPage = initialPage
        }
    }

    // Helper that downloads any missing .rm page blob and composites PDF + .rm ink/highlights/text
    suspend fun loadCompositePage(pageNum: Int): Bitmap? = withContext(Dispatchers.IO) {
        val pageIdx = (pageNum - 1).coerceAtLeast(0)
        val pageRef = document.pages.getOrNull(pageIdx)
        val rmHash = DocumentExporter.resolveRmBlobHash(document, pageIdx)

        // Download .rm stroke/text blob on-demand if missing locally
        var rmBytes: ByteArray? = null
        if (!rmHash.isNullOrBlank() && blobStore != null) {
            if (!blobStore.hasBlob(rmHash) && cloudClient != null) {
                try {
                    val rmKey = document.subfiles.entries.firstOrNull { it.value == rmHash }?.key ?: "${document.id}.rm"
                    val fetched = cloudClient.getBlob(rmHash, rmKey)
                    blobStore.putBlob(rmHash, fetched)
                    rmBytes = fetched
                } catch (_: Exception) {}
            } else {
                rmBytes = blobStore.getBlob(rmHash)
            }
        }

        val rmPage = withContext(Dispatchers.Default) {
            rmBytes?.let { RmBinaryParser.parse(it) }
        }

        // Download any missing pasted-image blobs on-demand if cloudClient is available
        if (rmPage != null && rmPage.pastedImages.isNotEmpty() && blobStore != null && cloudClient != null) {
            val pageId = pageRef?.pageId
            for (img in rmPage.pastedImages) {
                val directKey = if (!pageId.isNullOrBlank()) "${document.id}/$pageId/${img.fileName}" else null
                val entry = directKey?.let { key -> document.subfiles[key]?.let { key to it } }
                    ?: document.subfiles.entries.firstOrNull { (k, _) ->
                        (!pageId.isNullOrBlank() && k.endsWith("/$pageId/${img.fileName}")) ||
                            k.endsWith("/${img.fileName}") || k == img.fileName
                    }?.let { it.key to it.value }
                if (entry != null && !blobStore.hasBlob(entry.second)) {
                    runCatching {
                        val imgBytes = cloudClient.getBlob(entry.second, entry.first)
                        blobStore.putBlob(entry.second, imgBytes)
                    }
                }
            }
        }
        val imageResolver = DocumentExporter.buildPageImageResolver(document, pageIdx, blobStore)

        withContext(Dispatchers.Default) {
            val renderer = pdfRenderer
            val rawPdfIdx = DocumentExporter.resolvePdfPageIndex(document, pageIdx)
            val hasPdfBacking = renderer != null && rawPdfIdx in 0 until renderer.pageCount

            when {
                hasPdfBacking -> {
                    val rawPdfBmp = renderer!!.renderPage(rawPdfIdx, 1404, 1872)
                    val pageIsArtwork = isComicTag || isArtworkOrComicBitmap(rawPdfBmp)
                    if (pageIsArtwork && !autoDetectedArtwork) {
                        withContext(Dispatchers.Main) { autoDetectedArtwork = true }
                    }
                    val shouldInvertColors = when (darkModeOverride) {
                        DocumentDarkModeOverride.ALWAYS -> true
                        DocumentDarkModeOverride.NEVER -> false
                        DocumentDarkModeOverride.AUTO -> isAppDark && !pageIsArtwork
                    }
                    val baseBmp = if (shouldInvertColors) {
                        RmPageCanvasRenderer.invertBitmapForDarkMode(rawPdfBmp).also {
                            if (!rawPdfBmp.isRecycled) rawPdfBmp.recycle()
                        }
                    } else {
                        rawPdfBmp
                    }
                    val outBmp = if (rmPage != null) {
                        val mutable = if (baseBmp.isMutable) {
                            baseBmp
                        } else {
                            baseBmp.copy(Bitmap.Config.ARGB_8888, true).also {
                                if (!baseBmp.isRecycled) baseBmp.recycle()
                            }
                        }
                        RmPageCanvasRenderer.drawRmOverlay(
                            canvas = Canvas(mutable),
                            rmPage = rmPage,
                            darkMode = shouldInvertColors,
                            targetWidth = mutable.width,
                            targetHeight = mutable.height,
                            imageResolver = imageResolver
                        )
                        mutable
                    } else {
                        baseBmp
                    }
                    outBmp
                }

                else -> {
                    RmPageCanvasRenderer.renderNotebookPage(
                        rmPage = rmPage,
                        darkMode = effectiveInvert,
                        targetWidth = 1404,
                        targetHeight = 1872,
                        extendLongPages = true,
                        imageResolver = imageResolver
                    )
                }
            }
        }
    }

    // Render active page(s) and prefetch adjacent .rm blobs in background
    LaunchedEffect(document.id, document.subfiles, leftPage, rightPage, pdfRenderer, useReflowableEpub, isLoadingFile, isAppDark, darkModeOverride, retryToken, isScrollMode) {
        if (isLoadingFile || isScrollMode || useReflowableEpub) return@LaunchedEffect
        isPageRendering = true
        val nextLeft = loadCompositePage(leftPage)
        val nextRight = rightPage?.let { loadCompositePage(it) }
        val pageChanged = renderedSpread.docId != document.id ||
            renderedSpread.leftPage != leftPage ||
            renderedSpread.rightPage != rightPage
        if (pageChanged) {
            zoomScale = 1f
            panOffset = Offset.Zero
        }
        renderedSpread = RenderedSpread(
            docId = document.id,
            leftPage = leftPage,
            rightPage = rightPage,
            leftBitmap = nextLeft,
            rightBitmap = nextRight
        )
        isPageRendering = false

        // Background prefetch adjacent .rm blobs (matching Docker preloadAdjacentPages)
        if (blobStore != null && cloudClient != null) {
            launch(Dispatchers.IO) {
                for (adj in listOf(currentPage + 1, currentPage + 2, currentPage - 1)) {
                    if (adj in 1..totalPages) {
                        val h = DocumentExporter.resolveRmBlobHash(document, adj - 1)
                        if (!h.isNullOrBlank() && !blobStore.hasBlob(h)) {
                            val k = document.subfiles.entries.firstOrNull { it.value == h }?.key ?: ""
                            runCatching { blobStore.putBlob(h, cloudClient.getBlob(h, k)) }
                        }
                    }
                }
            }
        }
    }

    var tocEntries by remember(document.id) { mutableStateOf<List<TocEntry>>(emptyList()) }
    var docHighlights by remember(document.id) { mutableStateOf<List<Pair<Int, Highlight>>>(emptyList()) }
    var isLoadingContents by remember(document.id) { mutableStateOf(false) }

    LaunchedEffect(showTocDialog, document.id, pdfRenderer?.sourceFile, totalPages) {
        if (!showTocDialog) return@LaunchedEffect
        isLoadingContents = true
        try {
            val pdfFile = pdfRenderer?.sourceFile
            val (loadedToc, loadedHighlights, loadedBookmarks) = withContext(Dispatchers.IO) {
                val toc = if (pdfFile != null && pdfFile.exists()) {
                    PdfOutlineParser.extractToc(pdfFile, totalPages)
                } else {
                    PdfOutlineParser.extractToc(File(""), totalPages)
                }

                val highlightsList = mutableListOf<Pair<Int, Highlight>>()
                if (blobStore != null) {
                    val pageCountToScan = maxOf(document.pages.size, totalPages)
                    val seenHashes = HashSet<String>()
                    for (pageIdx in 0 until pageCountToScan) {
                        val rmHash = DocumentExporter.resolveRmBlobHash(document, pageIdx) ?: continue
                        if (!seenHashes.add(rmHash)) continue
                        val rmBytes = blobStore.getBlob(rmHash) ?: continue
                        val parsed = runCatching { RmBinaryParser.parse(rmBytes) }.getOrNull() ?: continue
                        for (hl in parsed.textHighlights) {
                            if (hl.text.isNotBlank()) {
                                highlightsList.add(pageIdx to hl)
                            }
                        }
                    }
                }

                val bookmarks = annotationStore?.getBookmarks(document.id).orEmpty()
                Triple(toc, highlightsList, bookmarks)
            }
            tocEntries = loadedToc
            docHighlights = loadedHighlights
            bookmarkedPages = loadedBookmarks
        } finally {
            isLoadingContents = false
        }
    }

    val activeRenderer = pdfRenderer
    DisposableEffect(activeRenderer) {
        onDispose { activeRenderer?.close() }
    }

    val isDarkView = isAppDark || effectiveInvert
    val canvasBackground = when {
        isAppDark -> Color.Black
        effectiveInvert -> BasaltBgPrimary
        else -> PaperBgPrimary
    }
    val swipeThresholdPx = with(density) { 48.dp.toPx() }

    // Always compute turns from live MutableState (`currentPage`, `totalPages`) so long-lived
    // pointerInput gesture coroutines never read a stale `leftPage`/`rightPage` snapshot.
    fun turnPage(forward: Boolean, hideHud: Boolean = true) {
        currentPage = nextPageAfterTurn(
            currentPage = currentPage,
            totalPages = totalPages,
            forward = forward,
            isDualPageMode = isDualPageMode,
            coverAlone = coverAlone
        )
        if (hideHud) {
            isHudVisible = false
        }
    }
    val latestTurnPage by rememberUpdatedState<(Boolean) -> Unit>({ forward -> turnPage(forward, hideHud = true) })
    val latestPageTurnMode by rememberUpdatedState(pageTurnMode)
    val latestIsRtl by rememberUpdatedState(isRtl)


    if (useReflowableEpub && !isLoadingFile && loadError == null && epubBook != null) {
        EpubReaderView(
            document = document,
            book = epubBook!!,
            isAppDark = isAppDark,
            darkModeOverride = darkModeOverride,
            onDarkModeOverrideChanged = { setDarkModeOverrideForDocument(it) },
            appSettings = appSettings,
            hasOriginalPdfLayout = !pdfHash.isNullOrBlank(),
            onSwitchToOriginalLayout = if (!pdfHash.isNullOrBlank()) {
                {
                    preferOriginalPdfLayout = true
                    appSettings?.setEpubPreferOriginalLayout(document.id, true)
                }
            } else null,
            onPageChanged = onPageChanged,
            onBack = onBack,
            modifier = modifier
        )
        return
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(canvasBackground)
            .onSizeChanged { viewportSize = it }
            // Pinch-to-zoom, focal pan when zoomed, and horizontal swipe page turn at 1x
            .pointerInput(document.id, isDrawingMode, fitMode, isDualPageMode, isFullscreen, isScrollMode, coverAlone) {
                if (isDrawingMode || isScrollMode) return@pointerInput
                awaitEachGesture {
                    // The sibling tap detector consumes down; swipes must still observe it.
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var wasMultiTouch = false
                    var consumedByVerticalScroll = false
                    val startPos = down.position
                    var lastPos = down.position

                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            wasMultiTouch = true
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                val oldScale = zoomScale
                                val newScale = (oldScale * zoomChange).coerceIn(1f, 4.5f)
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val focal = if (centroid != Offset.Unspecified) centroid - center else Offset.Zero
                                val scaleRatio = newScale / oldScale
                                val rawOffset = (panOffset - focal) * scaleRatio + focal + panChange
                                zoomScale = newScale
                                panOffset = clampPan(rawOffset, newScale)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (pressed.size == 1 && !wasMultiTouch) {
                            val current = pressed.first()
                            if (current.isConsumed && current.positionChanged()) {
                                consumedByVerticalScroll = true
                            }
                            lastPos = current.position
                            if (zoomScale > 1.04f) {
                                val pan = event.calculatePan()
                                if (pan != Offset.Zero) {
                                    panOffset = clampPan(panOffset + pan, zoomScale)
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        }
                        if (!wasMultiTouch && isHorizontalPageSwipe(
                                dx = lastPos.x - startPos.x,
                                dy = lastPos.y - startPos.y,
                                thresholdPx = swipeThresholdPx,
                                consumedByVerticalScroll = consumedByVerticalScroll
                            )) {
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })

                    if (zoomScale < 1.03f) {
                        resetZoom()
                    }
                    val mode = latestPageTurnMode
                    val canSwipeTurn = mode == PageTurnMode.SWIPE || mode == PageTurnMode.BOTH
                    if (canSwipeTurn && !wasMultiTouch && zoomScale <= 1.04f) {
                        val totalSwipeX = lastPos.x - startPos.x
                        val totalSwipeY = lastPos.y - startPos.y
                        if (isHorizontalPageSwipe(totalSwipeX, totalSwipeY, swipeThresholdPx, consumedByVerticalScroll)) {
                            latestTurnPage((totalSwipeX < 0) != latestIsRtl)
                        }
                    }
                }
            }
            // Double-tap 2.25x zoom toggle + edge-tap page turns + center tap HUD toggle
            .pointerInput(document.id, isDrawingMode, isDualPageMode, isFullscreen, isScrollMode, coverAlone) {
                if (isDrawingMode || isScrollMode) return@pointerInput
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (zoomScale > 1.08f) {
                            resetZoom()
                        } else {
                            val target = 2.25f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val focal = tapOffset - center
                            zoomScale = target
                            panOffset = clampPan(-focal * (target - 1f), target)
                        }
                    },
                    onTap = { tapOffset ->
                        val mode = latestPageTurnMode
                        val canTapTurn = mode == PageTurnMode.TAP || mode == PageTurnMode.BOTH
                        if (tapOffset.y < with(density) { 60.dp.toPx() }) {
                            isHudVisible = !isHudVisible
                        } else if (zoomScale <= 1.05f && canTapTurn && tapOffset.x < size.width * 0.22f) {
                            latestTurnPage(latestIsRtl)
                        } else if (zoomScale <= 1.05f && canTapTurn && tapOffset.x > size.width * 0.78f) {
                            latestTurnPage(!latestIsRtl)
                        } else {
                            isHudVisible = !isHudVisible
                        }
                    }
                )
            }
    ) {
        // Main Viewport
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isFullscreen || isDarkView) 0.dp else 8.dp)
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = panOffset.x
                    translationY = panOffset.y
                }
        ) {
            when {
                isLoadingFile -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(38.dp))
                            Text(
                                "Downloading from reMarkable Cloud...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                loadError != null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 4.dp,
                            modifier = Modifier.padding(24.dp).widthIn(max = 420.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp))
                                Text("Could not load document", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(loadError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Button(onClick = { retryToken++ }) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry Download")
                                }
                            }
                        }
                    }
                }

                isScrollMode -> {
                    key(document.id) {
                        ContinuousDocumentReader(
                            totalPages = totalPages, currentPage = currentPage,
                            renderKey = listOf(pdfRenderer, isAppDark, darkModeOverride, retryToken),
                            loadPage = { loadCompositePage(it) },
                            onPageVisible = { currentPage = it },
                            annotationStore = annotationStore, documentId = document.id,
                            isInverted = effectiveInvert,
                        )
                    }
                }
                isDualPageMode && displayedRightPage != null -> {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ReaderPageCard(
                            documentId = document.id,
                            bitmap = leftBitmap,
                            pageNum = displayedLeftPage,
                            isPageInverted = effectiveInvert,
                            isStageDark = isDarkView,
                            fitWidth = false,
                            isDrawingMode = isDrawingMode,
                            strokes = pageStrokesMap[displayedLeftPage].orEmpty(),
                            onStrokesChanged = { updated ->
                                pageStrokesMap = pageStrokesMap + (displayedLeftPage to updated)
                                val targetPage = displayedLeftPage
                                coroutineScope.launch(Dispatchers.IO) {
                                    annotationStore?.saveStrokes(document.id, targetPage, updated)
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight().graphicsLayer {
                                translationX = if (isRtl) size.width + with(density) { 18.dp.toPx() } else 0f
                            }
                        )
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .fillMaxHeight(0.96f)
                                .background(if (isDarkView) BasaltBgTertiary else Color(0xFFD4D4D8))
                        )
                        ReaderPageCard(
                            documentId = document.id,
                            bitmap = rightBitmap,
                            pageNum = displayedRightPage,
                            isPageInverted = effectiveInvert,
                            isStageDark = isDarkView,
                            fitWidth = false,
                            isDrawingMode = isDrawingMode,
                            strokes = pageStrokesMap[displayedRightPage].orEmpty(),
                            onStrokesChanged = { updated ->
                                pageStrokesMap = pageStrokesMap + (displayedRightPage to updated)
                                val targetPage = displayedRightPage
                                coroutineScope.launch(Dispatchers.IO) {
                                    annotationStore?.saveStrokes(document.id, targetPage, updated)
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight().graphicsLayer {
                                translationX = if (isRtl) -size.width - with(density) { 18.dp.toPx() } else 0f
                            }
                        )
                    }
                }

                else -> {
                    ReaderPageCard(
                        documentId = document.id,
                        bitmap = leftBitmap,
                        pageNum = displayedLeftPage,
                        isPageInverted = effectiveInvert,
                        isStageDark = isDarkView,
                        fitWidth = fitMode == FitMode.FIT_WIDTH,
                        isDrawingMode = isDrawingMode,
                        strokes = pageStrokesMap[displayedLeftPage].orEmpty(),
                        onStrokesChanged = { updated ->
                            pageStrokesMap = pageStrokesMap + (displayedLeftPage to updated)
                            val targetPage = displayedLeftPage
                            coroutineScope.launch(Dispatchers.IO) {
                                annotationStore?.saveStrokes(document.id, targetPage, updated)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        if (isScrollMode && !isHudVisible) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(48.dp)
                .pointerInput(Unit) { detectTapGestures(onTap = { isHudVisible = true }) })
        }

        // Auto-Hiding Top HUD
        AnimatedVisibility(
            visible = isHudVisible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = Zinc900.copy(alpha = 0.94f),
                contentColor = Color.White,
                shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
                modifier = Modifier.fillMaxWidth().statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                        if (isFoldable) {
                            IconButton(onClick = onToggleFullscreen) {
                                Icon(
                                    imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    contentDescription = "Toggle Fullscreen"
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = document.visibleName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        IconButton(
                            onClick = {
                                if (annotationStore != null) {
                                    val pageToToggle = currentPage
                                    coroutineScope.launch {
                                        val nowBookmarked = withContext(Dispatchers.IO) {
                                            annotationStore.toggleBookmark(document.id, pageToToggle)
                                        }
                                        bookmarkedPages = if (nowBookmarked) {
                                            bookmarkedPages + pageToToggle
                                        } else {
                                            bookmarkedPages - pageToToggle
                                        }
                                        val msg = if (nowBookmarked) "Page $pageToToggle bookmarked" else "Bookmark removed"
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (isCurrentPageBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                contentDescription = "Bookmark Page",
                                tint = if (isCurrentPageBookmarked) Color(0xFFF59E0B) else Color.White.copy(alpha = 0.75f)
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Fit Width / Fit Page Toggle (matches Docker btnFitToggle)
                        IconButton(
                            onClick = {
                                val nextFit = if (fitMode == FitMode.FIT_PAGE) FitMode.FIT_WIDTH else FitMode.FIT_PAGE
                                fitMode = nextFit
                                appSettings?.setDocumentReaderFlag(document.id, "fit_width", nextFit == FitMode.FIT_WIDTH)
                                resetZoom()
                            }
                        ) {
                            Icon(
                                imageVector = if (fitMode == FitMode.FIT_PAGE) Icons.Default.FitScreen else Icons.Default.SwapVert,
                                contentDescription = if (fitMode == FitMode.FIT_PAGE) "Switch to Fit Width" else "Switch to Fit Page"
                            )
                        }

                        // Per-File Dark-Mode Override (Auto / Always invert / Never)
                        Box {
                            IconButton(
                                onClick = { showDarkModeMenu = true },
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = if (darkModeOverride != DocumentDarkModeOverride.AUTO || effectiveInvert) {
                                        Color.White.copy(alpha = 0.14f)
                                    } else {
                                        Color.Transparent
                                    },
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(
                                    imageVector = when (darkModeOverride) {
                                        DocumentDarkModeOverride.AUTO -> Icons.Default.Contrast
                                        DocumentDarkModeOverride.ALWAYS -> Icons.Default.InvertColors
                                        DocumentDarkModeOverride.NEVER -> Icons.Default.InvertColorsOff
                                    },
                                    contentDescription = "Dark mode: ${darkModeOverride.label}"
                                )
                            }
                            DropdownMenu(
                                expanded = showDarkModeMenu,
                                onDismissRequest = { showDarkModeMenu = false }
                            ) {
                                DocumentDarkModeOverride.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text(mode.label) },
                                        trailingIcon = if (mode == darkModeOverride) {
                                            { Icon(Icons.Default.Check, contentDescription = null) }
                                        } else null,
                                        onClick = {
                                            showDarkModeMenu = false
                                            setDarkModeOverrideForDocument(mode)
                                        }
                                    )
                                }
                            }
                        }

                        // Edit Typed Text (native notebooks)
                        if (canEditTypedText) {
                            IconButton(onClick = { openEditCurrentPageText() }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit Page Text")
                            }
                        }

                        // Stylus / Touch Drawing Toggle
                        IconButton(
                            onClick = {
                                if (isScrollMode) readingMode = "paged"
                                isDrawingMode = !isDrawingMode
                                if (isDrawingMode) resetZoom()
                            },
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = if (isDrawingMode) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                contentColor = if (isDrawingMode) MaterialTheme.colorScheme.onPrimaryContainer else Color.White
                            )
                        ) {
                            Icon(Icons.Default.Draw, contentDescription = "Annotate")
                        }

                        // Page Thumbnail Grid
                        IconButton(onClick = { showThumbnailGrid = true }) {
                            Icon(Icons.Default.GridView, contentDescription = "Page Grid")
                        }

                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More Options")
                            }

                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (isScrollMode) "Paged reading (this file)" else "Continuous scroll (this file)") },
                                    onClick = {
                                        val nextMode = if (isScrollMode) "paged" else "scroll"
                                        readingMode = nextMode
                                        appSettings?.setDocumentReadingMode(document.id, nextMode)
                                        isDrawingMode = false
                                        resetZoom()
                                        showOverflowMenu = false
                                    }
                                )
                                PageTurnMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text("${if (mode == pageTurnMode) "✓ " else ""}Page turns: ${mode.name.lowercase()} (this file)") },
                                        onClick = {
                                            pageTurnMode = mode
                                            appSettings?.setDocumentPageTurnMode(document.id, mode)
                                            showOverflowMenu = false
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Right-to-left: ${if (isRtl) "On" else "Off"}") },
                                    onClick = {
                                        val nextRtl = !isRtl
                                        isRtl = nextRtl
                                        appSettings?.setDocumentReaderFlag(document.id, "rtl", nextRtl)
                                        showOverflowMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Cover alone: ${if (coverAlone) "On" else "Off"}") },
                                    onClick = {
                                        val nextCoverAlone = !coverAlone
                                        coverAlone = nextCoverAlone
                                        appSettings?.setDocumentReaderFlag(document.id, "cover_alone", nextCoverAlone)
                                        showOverflowMenu = false
                                    }
                                )
                                DocumentDarkModeOverride.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text("${if (mode == darkModeOverride) "✓ " else ""}Dark mode: ${mode.label}") },
                                        leadingIcon = {
                                            Icon(
                                                when (mode) {
                                                    DocumentDarkModeOverride.AUTO -> Icons.Default.Contrast
                                                    DocumentDarkModeOverride.ALWAYS -> Icons.Default.InvertColors
                                                    DocumentDarkModeOverride.NEVER -> Icons.Default.InvertColorsOff
                                                },
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            setDarkModeOverrideForDocument(mode)
                                        }
                                    )
                                }
                                if (!epubHash.isNullOrBlank() && !pdfHash.isNullOrBlank()) {
                                    DropdownMenuItem(
                                        text = { Text("Reflowable EPUB View") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            preferOriginalPdfLayout = false
                                            appSettings?.setEpubPreferOriginalLayout(document.id, false)
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (fitMode == FitMode.FIT_PAGE) "Fit Width" else "Fit Page") },
                                    leadingIcon = { Icon(Icons.Default.FitScreen, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val nextFit = if (fitMode == FitMode.FIT_PAGE) FitMode.FIT_WIDTH else FitMode.FIT_PAGE
                                        fitMode = nextFit
                                        appSettings?.setDocumentReaderFlag(document.id, "fit_width", nextFit == FitMode.FIT_WIDTH)
                                        resetZoom()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Table of Contents") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showTocDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (isDualPageMode) "Single Page View" else "Dual-Page Spread (2-Up)") },
                                    leadingIcon = { Icon(Icons.Default.AutoStories, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val nextDual = !dualPagePreference
                                        dualPagePreference = nextDual
                                        appSettings?.setDocumentReaderFlag(document.id, "dual_page", nextDual)
                                        resetZoom()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Pinned Favorites") },
                                    leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showFavoritesShelf = true
                                    }
                                )
                                if (pdfRenderer?.sourceFile != null && onOptimizeCurrentPdf != null) {
                                    DropdownMenuItem(
                                        text = { Text("Optimize for reMarkable") },
                                        leadingIcon = { Icon(Icons.Default.FlashOn, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            pdfRenderer?.sourceFile?.let { f ->
                                                onOptimizeCurrentPdf(f, document.visibleName)
                                            }
                                        }
                                    )
                                }
                                if (canEditTypedText) {
                                    DropdownMenuItem(
                                        text = { Text("Edit Page Text") },
                                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            openEditCurrentPageText()
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Record Meeting Notes") },
                                    leadingIcon = { Icon(Icons.Default.Mic, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onOpenMeetingRecorder()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Sleep Screen Studio") },
                                    leadingIcon = { Icon(Icons.Default.Palette, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showSleepScreenStudio = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Export Annotated PDF") },
                                    leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        coroutineScope.launch {
                                            try {
                                                val file = DocumentExporter.exportAnnotatedPdf(
                                                    context = context,
                                                    document = document,
                                                    totalPages = totalPages,
                                                    pdfRenderer = pdfRenderer,
                                                    blobStore = blobStore,
                                                    annotationStore = annotationStore
                                                )
                                                DocumentExporter.shareExportedFile(context, file, "application/pdf", "${document.visibleName} (Annotated)")
                                            } catch (e: Exception) {
                                                Toast.makeText(context, "Export error: ${e.message}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Navigation, Interactive Page Scrubber & Zoom Reset Pill
        AnimatedVisibility(
            visible = (isHudVisible || zoomScale > 1.08f) && !isDrawingMode,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isScrubbing && totalPages > 1) {
                    Surface(
                        color = Zinc900.copy(alpha = 0.96f),
                        contentColor = Color.White,
                        shape = CircleShape,
                        shadowElevation = 6.dp
                    ) {
                        Text(
                            text = "Page ${scrubPageIdx + 1} of $totalPages",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = Zinc900.copy(alpha = 0.94f),
                        contentColor = Color.White,
                        shape = if (totalPages > 1) RoundedCornerShape(24.dp) else CircleShape,
                        shadowElevation = 8.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(
                                horizontal = 12.dp,
                                vertical = if (totalPages > 1) 6.dp else 4.dp
                            ),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IconButton(
                                    onClick = { turnPage(isRtl, hideHud = false) },
                                    enabled = if (isRtl) currentPage < totalPages else currentPage > 1
                                ) {
                                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous Page")
                                }

                                TextButton(onClick = { showPageJumpDialog = true }) {
                                    if (isPageRendering) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = Color.White
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    val labelText = when {
                                        isScrubbing -> "Page ${scrubPageIdx + 1} of $totalPages"
                                        isDualPageMode && rightPage != null -> "pp. $leftPage-$rightPage / $totalPages"
                                        else -> "Page $currentPage of $totalPages"
                                    }
                                    Text(
                                        text = labelText,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }

                                IconButton(
                                    onClick = { turnPage(!isRtl, hideHud = false) },
                                    enabled = if (isRtl) currentPage > 1 else currentPage < totalPages
                                ) {
                                    Icon(Icons.Default.ChevronRight, contentDescription = "Next Page")
                                }
                            }

                            if (totalPages > 1) {
                                val maxIdx = (totalPages - 1).coerceAtLeast(1)
                                val activePageIdx = if (isScrubbing) scrubPageIdx else (currentPage - 1).coerceIn(0, maxIdx)
                                val sliderValue = if (isRtl) {
                                    (maxIdx - activePageIdx).toFloat()
                                } else {
                                    activePageIdx.toFloat()
                                }
                                Slider(
                                    value = sliderValue,
                                    onValueChange = { raw ->
                                        val snapped = raw.roundToInt().coerceIn(0, maxIdx)
                                        scrubPageIdx = if (isRtl) (maxIdx - snapped) else snapped
                                        isScrubbing = true
                                    },
                                    onValueChangeFinished = {
                                        val targetPage = (scrubPageIdx + 1).coerceIn(1, totalPages)
                                        isScrubbing = false
                                        currentPage = targetPage
                                    },
                                    valueRange = 0f..maxIdx.toFloat(),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color.White.copy(alpha = 0.85f),
                                        inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                                    ),
                                    modifier = Modifier
                                        .widthIn(min = 210.dp, max = 320.dp)
                                        .height(28.dp)
                                        .padding(horizontal = 6.dp)
                                )
                            }
                        }
                    }

                    if (zoomScale > 1.08f) {
                        FilledTonalButton(
                            onClick = { resetZoom() },
                            shape = CircleShape
                        ) {
                            Text("${(zoomScale * 100).toInt()}% ↺", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        FavoritesShelf(
            isVisible = showFavoritesShelf,
            documents = allDocuments,
            onSelectDocument = {
                onPageChanged?.invoke(document.id, currentPage - 1)
                onSelectDocument(it)
                showFavoritesShelf = false
            },
            onDismiss = { showFavoritesShelf = false }
        )

        if (showEditPageTextDialog && onEditPageText != null) {
            EditPageTextDialog(
                documentTitle = document.visibleName,
                pageNumber = currentPage,
                initialMarkdown = editPageInitialMarkdown,
                isSaving = isSavingPageText,
                onDismiss = { if (!isSavingPageText) showEditPageTextDialog = false },
                onSave = { updatedMarkdown ->
                    val pageIdx = (currentPage - 1).coerceAtLeast(0)
                    coroutineScope.launch {
                        isSavingPageText = true
                        try {
                            val updated = onEditPageText(document.id, pageIdx, updatedMarkdown)
                            if (updated != null) {
                                retryToken++
                                showEditPageTextDialog = false
                                val msg = if (updated.localOnly) {
                                    "Saved locally (will sync when online)"
                                } else {
                                    "Saved & synced to reMarkable"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Could not update page text", Toast.LENGTH_LONG).show()
                            }
                        } catch (e: Exception) {
                            Toast.makeText(context, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
                        } finally {
                            isSavingPageText = false
                        }
                    }
                }
            )
        }

        if (showPageJumpDialog) {
            var pageInput by remember(currentPage) { mutableStateOf(currentPage.toString()) }
            AlertDialog(
                onDismissRequest = { showPageJumpDialog = false },
                title = { Text("Jump to Page") },
                text = {
                    OutlinedTextField(
                        value = pageInput,
                        onValueChange = { pageInput = it.filter(Char::isDigit) },
                        label = { Text("Page (1 – $totalPages)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            pageInput.toIntOrNull()?.let { target ->
                                currentPage = target.coerceIn(1, totalPages)
                            }
                            showPageJumpDialog = false
                        }
                    ) { Text("Go") }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showPageJumpDialog = false
                            showThumbnailGrid = true
                        }
                    ) { Text("Browse Grid") }
                }
            )
        }

        if (showThumbnailGrid) {
            PageThumbnailGridDialog(
                document = document,
                totalPages = totalPages,
                currentPage = currentPage,
                pdfRenderer = pdfRenderer,
                blobStore = blobStore,
                annotationStore = annotationStore,
                onSelectPage = { currentPage = it },
                onDismiss = { showThumbnailGrid = false }
            )
        }

        if (showTocDialog) {
            PdfTocDialog(
                tocEntries = tocEntries,
                currentPage = currentPage,
                onSelectPage = { currentPage = it },
                onDismiss = { showTocDialog = false },
                bookmarkedPages = bookmarkedPages,
                onRemoveBookmark = if (annotationStore != null) {
                    { pageToRemove ->
                        coroutineScope.launch {
                            withContext(Dispatchers.IO) {
                                if (annotationStore.isBookmarked(document.id, pageToRemove)) {
                                    annotationStore.toggleBookmark(document.id, pageToRemove)
                                }
                            }
                            bookmarkedPages = bookmarkedPages - pageToRemove
                        }
                    }
                } else null,
                highlights = docHighlights,
                onExportHighlightsMarkdown = {
                    coroutineScope.launch {
                        val exported = withContext(Dispatchers.IO) {
                            DocumentExporter.exportHighlightsMarkdown(
                                context = context,
                                documentTitle = document.visibleName,
                                highlights = docHighlights.map { (idx, hl) -> (idx + 1) to hl }
                            )
                        }
                        if (exported != null) {
                            DocumentExporter.shareExportedFile(
                                context = context,
                                file = exported,
                                mimeType = "text/markdown",
                                title = "${document.visibleName} Highlights"
                            )
                        } else {
                            Toast.makeText(context, "No highlights to export", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                isLoadingContents = isLoadingContents
            )
        }

        if (showSleepScreenStudio) {
            SleepScreenStudioDialog(
                sourceBitmap = leftBitmap,
                documentTitle = document.visibleName,
                onDismiss = { showSleepScreenStudio = false }
            )
        }
    }
}

@Composable
private fun ReaderPageCard(
    documentId: String,
    bitmap: Bitmap?,
    pageNum: Int,
    isPageInverted: Boolean,
    isStageDark: Boolean,
    fitWidth: Boolean,
    isDrawingMode: Boolean,
    strokes: List<DrawnStroke>,
    onStrokesChanged: (List<DrawnStroke>) -> Unit,
    modifier: Modifier = Modifier
) {
    // Synchronously instantiate a fresh ScrollState(0) on the exact composition frame that `pageNum`
    // (derived from `renderedSpread.leftPage`) commits with the new bitmap — preventing both:
    //  1) jumping the old page back to 0 while the next page is still rendering, and
    //  2) a 1-frame post-draw flash from an asynchronous LaunchedEffect scrollTo(0).
    val scrollState = remember(documentId, pageNum, fitWidth) { ScrollState(initial = 0) }

    // Outer container is strictly transparent so the dark stage (Color.Black in Dark Mode) always
    // shows cleanly behind letterbox/pillarbox regions without any white bars around the file.
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (bitmap == null) {
            CircularProgressIndicator(
                modifier = Modifier.size(30.dp),
                color = if (isStageDark) Color.White else MaterialTheme.colorScheme.primary
            )
        } else {
            val pageRatio = (bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)).coerceIn(0.05f, 5f)
            val pageBorderModifier = if (!isStageDark && !isPageInverted) {
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, PaperBorder, RoundedCornerShape(6.dp))
            } else {
                Modifier
            }

            // A notebook page scrolled down past its frame on the tablet is longer than a sheet: it scrolls
            // in fit-page mode too, at the width a normal page would have.
            val isLongPage = pageRatio < 0.7f
            if ((fitWidth || isLongPage) && !isDrawingMode) {
                val pageWidthModifier = if (fitWidth) Modifier.fillMaxWidth() else Modifier.width(minOf(maxWidth, maxHeight * 0.75f))
                Box(
                    modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        modifier = pageWidthModifier
                            .aspectRatio(pageRatio)
                            .then(pageBorderModifier)
                    ) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Page $pageNum",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                        DrawingCanvas(
                            isDarkMode = isPageInverted,
                            isDrawingEnabled = false,
                            strokes = strokes,
                            onStrokesChanged = onStrokesChanged,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                }
            } else {
                val containerRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
                val fittedPageModifier = if (containerRatio > pageRatio) {
                    Modifier.fillMaxHeight().aspectRatio(pageRatio, matchHeightConstraintsFirst = true)
                } else {
                    Modifier.fillMaxWidth().aspectRatio(pageRatio, matchHeightConstraintsFirst = false)
                }

                Box(
                    modifier = fittedPageModifier.then(pageBorderModifier)
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Page $pageNum",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                    DrawingCanvas(
                        isDarkMode = isPageInverted,
                        isDrawingEnabled = isDrawingMode,
                        strokes = strokes,
                        onStrokesChanged = onStrokesChanged,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }
        }
    }
}

/**
 * Fast interior pixel sampling matching container app's `pdf_render.py` comic/artwork detector:
 * preserves authentic colors on graphic novels, comics, and image-heavy pages instead of inverting them.
 */
internal fun isArtworkOrComicBitmap(bmp: Bitmap): Boolean {
    val w = bmp.width
    val h = bmp.height
    if (w < 16 || h < 16) return false

    val cols = 24
    val rows = 32
    val xStart = (w * 0.06f).toInt()
    val xEnd = (w * 0.94f).toInt().coerceAtLeast(xStart + 1)
    val yStart = (h * 0.06f).toInt()
    val yEnd = (h * 0.94f).toInt().coerceAtLeast(yStart + 1)

    var total = 0
    var whitePaper = 0
    var colorful = 0

    for (ry in 0 until rows) {
        val y = yStart + ((yEnd - yStart) * ry) / rows
        for (cx in 0 until cols) {
            val x = xStart + ((xEnd - xStart) * cx) / cols
            val px = bmp.getPixel(x, y)
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            total++
            if (r >= 232 && g >= 232 && b >= 232) {
                whitePaper++
            }
            val spread = maxOf(r, g, b) - minOf(r, g, b)
            if (spread >= 38) {
                colorful++
            }
        }
    }

    if (total == 0) return false
    val whiteFraction = whitePaper.toFloat() / total
    val colorFraction = colorful.toFloat() / total
    return whiteFraction < 0.55f || colorFraction > 0.18f
}


internal fun isHorizontalPageSwipe(
    dx: Float,
    dy: Float,
    thresholdPx: Float,
    consumedByVerticalScroll: Boolean = false
): Boolean {
    if (consumedByVerticalScroll) return false
    val absX = abs(dx)
    val absY = abs(dy)
    return absX > thresholdPx && absX > absY * 1.5f
}

internal fun readerSpreadStart(page: Int, dual: Boolean, coverAlone: Boolean): Int {
    if (!dual || (coverAlone && page == 1)) return page
    val first = if (coverAlone) 2 else 1
    return first + ((page - first) / 2) * 2
}

internal fun nextPageAfterTurn(
    currentPage: Int,
    totalPages: Int,
    forward: Boolean,
    isDualPageMode: Boolean,
    coverAlone: Boolean
): Int {
    val safeTotal = totalPages.coerceAtLeast(1)
    val safeCurrent = currentPage.coerceIn(1, safeTotal)
    val curLeft = readerSpreadStart(safeCurrent, isDualPageMode, coverAlone)
    val curRight = if (!isDualPageMode || (coverAlone && curLeft == 1)) null else (curLeft + 1).takeIf { it <= safeTotal }
    val next = if (forward) (curRight ?: curLeft) + 1 else curLeft - 1
    return readerSpreadStart(next.coerceIn(1, safeTotal), isDualPageMode, coverAlone)
}

@Composable
private fun ContinuousDocumentReader(
    totalPages: Int, currentPage: Int, renderKey: Any,
    loadPage: suspend (Int) -> Bitmap?, onPageVisible: (Int) -> Unit,
    annotationStore: AnnotationStore?, documentId: String, isInverted: Boolean,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentPage - 1).coerceIn(0, totalPages - 1))
    val reportPage by rememberUpdatedState(onPageVisible)
    LaunchedEffect(currentPage) {
        if (!listState.isScrollInProgress && listState.firstVisibleItemIndex != currentPage - 1) {
            listState.scrollToItem((currentPage - 1).coerceIn(0, totalPages - 1))
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.distinctUntilChanged().collect { reportPage(it + 1) }
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(totalPages, key = { it }) { index ->
            var bitmap by remember(index, renderKey) { mutableStateOf<Bitmap?>(null) }
            var failed by remember(index, renderKey) { mutableStateOf(false) }
            var retry by remember(index) { mutableIntStateOf(0) }
            val strokes by produceState<List<DrawnStroke>>(initialValue = emptyList(), documentId, index, annotationStore) {
                value = if (annotationStore != null) {
                    withContext(Dispatchers.IO) { annotationStore.loadStrokes(documentId, index + 1) }
                } else {
                    emptyList()
                }
            }
            LaunchedEffect(index, renderKey, retry) {
                failed = false
                try { bitmap = loadPage(index + 1); failed = bitmap == null }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
            }
            val image = bitmap
            val ratio = image?.let { it.width.toFloat() / it.height } ?: 0.75f
            Box(Modifier.fillMaxWidth().aspectRatio(ratio), contentAlignment = Alignment.Center) {
                if (image != null) {
                    Image(image.asImageBitmap(), "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    DrawingCanvas(isDarkMode = isInverted, isDrawingEnabled = false, strokes = strokes,
                        onStrokesChanged = {}, modifier = Modifier.matchParentSize())
                } else if (failed) {
                    TextButton(onClick = { retry++ }) { Text("Page ${index + 1} unavailable — Retry") }
                } else CircularProgressIndicator()
            }
        }
    }
}
