package com.unremarkable.android

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.unremarkable.android.storage.AppSettings
import com.unremarkable.android.storage.PageTurnMode
import com.unremarkable.android.ui.screens.ReaderScreen
import com.unremarkable.android.ui.theme.UnremarkableTheme
import com.unremarkable.core.cloud.FileBlobStore
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * End-to-end Compose UI instrumentation tests running on a real Android device/emulator.
 * Opens every supported file type (.rm Notebook, PDF + .rm overlay, EPUB, Comic/Optimized PDF)
 * and verifies continuous multi-page navigation (4+ consecutive turns forward and back) via
 * swipe gestures, edge taps, HUD buttons, and dual-page spreads.
 */
@RunWith(AndroidJUnit4::class)
class ReaderFileTypesInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var targetContext: Context
    private lateinit var testContext: Context
    private lateinit var tempDir: File
    private lateinit var blobStore: FileBlobStore
    private lateinit var appSettings: AppSettings

    @Before
    fun setUp() {
        targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        testContext = InstrumentationRegistry.getInstrumentation().context
        tempDir = File(targetContext.cacheDir, "reader_filetype_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        blobStore = FileBlobStore(File(tempDir, "blobs"))
        val prefs = targetContext.getSharedPreferences("reader_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        appSettings = AppSettings(prefs)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
        targetContext.getSharedPreferences("reader_test_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun readAsset(path: String): ByteArray =
        testContext.assets.open(path).use { it.readBytes() }

    private fun buildPdfBytes(pageCount: Int, comicMode: Boolean): ByteArray {
        val pdf = PdfDocument()
        val colors = intArrayOf(
            Color.rgb(230, 64, 64),
            Color.rgb(46, 115, 217),
            Color.rgb(40, 166, 108),
            Color.rgb(199, 118, 30),
            Color.rgb(122, 56, 184)
        )
        for (i in 1..pageCount) {
            val info = PdfDocument.PageInfo.Builder(595, 842, i).create()
            val page = pdf.startPage(info)
            val c = page.canvas
            val bgPaint = Paint().apply {
                color = if (comicMode) colors[(i - 1) % colors.size] else Color.WHITE
            }
            c.drawRect(0f, 0f, 595f, 842f, bgPaint)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (comicMode) Color.WHITE else Color.BLACK
                textSize = 48f
            }
            val label = if (comicMode) "COMIC PAGE $i" else "PDF PAGE $i"
            c.drawText(label, 80f, 240f, textPaint)
            pdf.finishPage(page)
        }
        val out = ByteArrayOutputStream()
        pdf.writeTo(out)
        pdf.close()
        return out.toByteArray()
    }

    private fun buildEpubBytes(chapters: Int = 6): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            val mimetypeBytes = "application/epub+zip".toByteArray(Charsets.UTF_8)
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimetypeBytes.size.toLong()
                compressedSize = mimetypeBytes.size.toLong()
                crc = CRC32().apply { update(mimetypeBytes) }.value
            }
            zos.putNextEntry(mimeEntry)
            zos.write(mimetypeBytes)
            zos.closeEntry()

            fun writeEntry(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            writeEntry(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">""" +
                    """<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
            )

            val manifest = StringBuilder()
            val spine = StringBuilder()
            for (ch in 1..chapters) {
                val fname = "ch%02d.xhtml".format(ch)
                manifest.append("""<item id="ch$ch" href="$fname" media-type="application/xhtml+xml"/>""")
                spine.append("""<itemref idref="ch$ch"/>""")
                val paras = StringBuilder("<h1>CHAPTER $ch</h1>")
                for (p in 1..14) {
                    paras.append(
                        "<p>Chapter $ch Paragraph $p: Verifying multi-page EPUB text rendering and reliable " +
                            "page-turn gestures beyond the first two turns without stalling on a stale page snapshot.</p>"
                    )
                }
                writeEntry(
                    "OEBPS/$fname",
                    """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>Ch $ch</title></head><body>$paras</body></html>"""
                )
            }
            writeEntry(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0">""" +
                    """<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Test EPUB</dc:title></metadata>""" +
                    """<manifest>$manifest</manifest><spine>$spine</spine></package>"""
            )
        }
        return out.toByteArray()
    }

    private fun waitForPage(pageNum: Int, timeoutMs: Long = 10_000L) {
        composeRule.waitUntil(timeoutMillis = timeoutMs) {
            composeRule.onAllNodesWithContentDescription("Page $pageNum")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Page $pageNum").assertIsDisplayed()
    }

    private fun swipeForward() {
        composeRule.onNodeWithTag("reader_root").performTouchInput {
            swipeLeft(startX = width * 0.85f, endX = width * 0.15f, durationMillis = 150)
        }
        composeRule.waitForIdle()
    }

    private fun swipeBackward() {
        composeRule.onNodeWithTag("reader_root").performTouchInput {
            swipeRight(startX = width * 0.15f, endX = width * 0.85f, durationMillis = 150)
        }
        composeRule.waitForIdle()
    }

    private fun tapCenter() {
        composeRule.onNodeWithTag("reader_root").performTouchInput {
            click(Offset(width * 0.5f, height * 0.5f))
        }
        composeRule.waitForIdle()
    }

    @Test
    fun notebookRm_turnsThroughAll5PagesAndBackBySwipeAndHud() {
        val rmAssets = listOf(
            "rm/Bold_Heading_Bullet_Normal.rm",
            "rm/Color_and_tool_v3.14.4.rm",
            "rm/Lines_v2.rm",
            "rm/More_color_highlight_shader_v3.15.4.2.rm",
            "rm/Normal_A_stroke_2_layers_v3.3.2.rm"
        )
        val docId = "test-nb-rm"
        val subfiles = mutableMapOf<String, String>()
        val pages = mutableListOf<PageRef>()
        rmAssets.forEachIndexed { idx, assetPath ->
            val bytes = readAsset(assetPath)
            val hash = FileBlobStore.sha256(bytes)
            blobStore.putBlob(hash, bytes)
            val pid = "page-${idx + 1}"
            pages.add(PageRef(pid, -1))
            subfiles["$docId/$pid.rm"] = hash
        }

        val doc = DocumentItem(
            id = docId,
            visibleName = "Test Notebook RM",
            fileType = "notebook",
            pageCount = 5,
            subfiles = subfiles,
            pages = pages,
            localOnly = true
        )

        composeRule.setContent {
            UnremarkableTheme(darkTheme = false) {
                ReaderScreen(
                    document = doc,
                    blobStore = blobStore,
                    appSettings = appSettings,
                    onBack = {},
                    modifier = Modifier.testTag("reader_root")
                )
            }
        }

        waitForPage(1)

        // 4 consecutive forward swipes: 1 -> 2 -> 3 -> 4 -> 5
        for (expected in 2..5) {
            swipeForward()
            waitForPage(expected)
        }

        // 3 consecutive backward swipes: 5 -> 4 -> 3 -> 2
        for (expected in listOf(4, 3, 2)) {
            swipeBackward()
            waitForPage(expected)
        }

        // Center tap toggles HUD open and displays exact page indicator
        tapCenter()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithText("Page 2 of 5").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Page 2 of 5").assertIsDisplayed()

        // Tapping HUD Next Page twice in a row keeps HUD open and advances 2 -> 3 -> 4
        composeRule.onNodeWithContentDescription("Next Page").performClick()
        waitForPage(3)
        composeRule.onNodeWithText("Page 3 of 5").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Next Page").performClick()
        waitForPage(4)
        composeRule.onNodeWithText("Page 4 of 5").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Previous Page").performClick()
        waitForPage(3)
        composeRule.onNodeWithText("Page 3 of 5").assertIsDisplayed()
    }

    @Test
    fun pdfWithRmOverlay_turnsThroughAll5PagesAndBackBySwipeAndEdgeTap() {
        val pdfBytes = buildPdfBytes(pageCount = 5, comicMode = false)
        val pdfHash = FileBlobStore.sha256(pdfBytes)
        blobStore.putBlob(pdfHash, pdfBytes)

        val rmBytes = readAsset("rm/Wikipedia_highlighted_p1.rm")
        val rmHash = FileBlobStore.sha256(rmBytes)
        blobStore.putBlob(rmHash, rmBytes)

        val docId = "test-pdf-doc"
        appSettings.setDocumentPageTurnMode(docId, PageTurnMode.BOTH)

        val doc = DocumentItem(
            id = docId,
            visibleName = "Test Document PDF",
            fileType = "pdf",
            pageCount = 5,
            hash = pdfHash,
            subfiles = mapOf(
                "$docId.pdf" to pdfHash,
                "$docId/pdf-p2.rm" to rmHash
            ),
            pages = (0 until 5).map { PageRef("pdf-p${it + 1}", it) },
            localOnly = true
        )

        composeRule.setContent {
            UnremarkableTheme(darkTheme = false) {
                ReaderScreen(
                    document = doc,
                    blobStore = blobStore,
                    appSettings = appSettings,
                    onBack = {},
                    modifier = Modifier.testTag("reader_root")
                )
            }
        }

        waitForPage(1)

        // Swipe forward across all 5 pages (including page 2 with .rm highlight overlay)
        for (expected in 2..5) {
            swipeForward()
            waitForPage(expected)
        }

        // Swipe backward 5 -> 4 -> 3 -> 2 -> 1
        for (expected in listOf(4, 3, 2, 1)) {
            swipeBackward()
            waitForPage(expected)
        }

        // Edge taps in BOTH mode: right edge advances 1 -> 2 -> 3 -> 4 -> 5
        for (expected in 2..5) {
            composeRule.onNodeWithTag("reader_root").performTouchInput {
                click(Offset(width * 0.92f, height * 0.5f))
            }
            composeRule.waitForIdle()
            waitForPage(expected)
        }

        // Left edge retreats 5 -> 4 -> 3
        for (expected in listOf(4, 3)) {
            composeRule.onNodeWithTag("reader_root").performTouchInput {
                click(Offset(width * 0.08f, height * 0.5f))
            }
            composeRule.waitForIdle()
            waitForPage(expected)
        }
    }

    private fun waitForChapter(chapter: Int, of: Int, timeoutMs: Long = 10_000L) {
        val label = "Chapter $chapter of $of"
        composeRule.waitUntil(timeoutMillis = timeoutMs) {
            composeRule.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(label, substring = true).assertIsDisplayed()
    }

    @Test
    fun epubBook_opensReflowableAndStepsThroughChaptersAndBack() {
        val epubBytes = buildEpubBytes(chapters = 6)
        val epubHash = FileBlobStore.sha256(epubBytes)
        blobStore.putBlob(epubHash, epubBytes)

        val docId = "test-epub-book"
        val doc = DocumentItem(
            id = docId,
            visibleName = "Test Book EPUB",
            fileType = "epub",
            pageCount = 60, // Tablet pagination; chapter moves are reported back as page positions
            hash = epubHash,
            subfiles = mapOf("$docId.epub" to epubHash),
            pages = emptyList(),
            localOnly = true
        )
        val reportedPages = mutableListOf<Int>()
        // Like MainActivity: reported positions update the open document, and closing removes the reader.
        var currentDoc by mutableStateOf(doc)
        var readerOpen by mutableStateOf(true)

        composeRule.setContent {
            UnremarkableTheme(darkTheme = false) {
                if (readerOpen) {
                    ReaderScreen(
                        document = currentDoc,
                        blobStore = blobStore,
                        appSettings = appSettings,
                        onBack = {},
                        onPageChanged = { id, page ->
                            if (id == docId) {
                                reportedPages += page
                                currentDoc = currentDoc.copy(lastOpenedPage = page)
                            }
                        },
                        modifier = Modifier.testTag("reader_root")
                    )
                }
            }
        }

        // EPUBs open in the reflowable reader at chapter 1, with Previous disabled.
        waitForChapter(1, of = 6)
        composeRule.onNodeWithText("Test Book EPUB").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Previous chapter").assertIsNotEnabled()
        // Without a system WebView (e.g. the stock API 26 emulator image) the reader explains why
        // instead of crashing, and chapter navigation still works.
        if (WebView.getCurrentWebViewPackage() == null) {
            val notice = "needs Android System WebView"
            composeRule.waitUntil(10_000L) {
                composeRule.onAllNodesWithText(notice, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(notice, substring = true).assertIsDisplayed()
        }

        // Forward four chapters (1 -> 5), then back three (5 -> 2).
        for (expected in 2..5) {
            composeRule.onNodeWithContentDescription("Next chapter").performClick()
            waitForChapter(expected, of = 6)
        }
        for (expected in listOf(4, 3, 2)) {
            composeRule.onNodeWithContentDescription("Previous chapter").performClick()
            waitForChapter(expected, of = 6)
        }

        // Position is saved for the next open (0-based chapter index)...
        assertEquals(1, appSettings.getEpubChapter(docId))
        // ...and each move is reported as a tablet page, rising then falling.
        assertEquals(7, reportedPages.size)
        assertTrue("forward: $reportedPages", reportedPages.take(4).zipWithNext().all { (a, b) -> b > a })
        assertTrue("back: $reportedPages", reportedPages.drop(3).zipWithNext().all { (a, b) -> b < a })

        // Closing the book must not report page 0 and reset the tablet's position.
        composeRule.runOnIdle { readerOpen = false }
        composeRule.waitForIdle()
        assertEquals("close: $reportedPages", 7, reportedPages.size)
    }

    @Test
    fun comicOptimizedPdf_turnsThroughAll5PagesAndDualPageSpreads() {
        val comicBytes = buildPdfBytes(pageCount = 6, comicMode = true)
        val comicHash = FileBlobStore.sha256(comicBytes)
        blobStore.putBlob(comicHash, comicBytes)

        val docId = "test-comic-opt"
        val doc = DocumentItem(
            id = docId,
            visibleName = "Test Comic Optimized",
            fileType = "pdf",
            tags = listOf("Comic", "Optimized"),
            pageCount = 6,
            hash = comicHash,
            subfiles = mapOf("$docId.pdf" to comicHash),
            pages = (0 until 6).map { PageRef("comic-p${it + 1}", it) },
            localOnly = true
        )

        composeRule.setContent {
            UnremarkableTheme(darkTheme = true) {
                ReaderScreen(
                    document = doc,
                    blobStore = blobStore,
                    appSettings = appSettings,
                    onBack = {},
                    modifier = Modifier.testTag("reader_root")
                )
            }
        }

        waitForPage(1)

        // Single-page turns across all 6 pages: 1 -> 2 -> 3 -> 4 -> 5 -> 6
        for (expected in 2..6) {
            swipeForward()
            waitForPage(expected)
        }
        // Back to cover: 6 -> 5 -> 4 -> 3 -> 2 -> 1
        for (expected in listOf(5, 4, 3, 2, 1)) {
            swipeBackward()
            waitForPage(expected)
        }

        // Enable Dual-Page Spread (2-Up) from overflow menu and swipe through every spread
        tapCenter()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithContentDescription("More Options").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("More Options").performClick()
        composeRule.onNodeWithText("Dual-Page Spread (2-Up)").performClick()
        composeRule.waitForIdle()

        // Cover alone (1) -> spread 2-3 -> spread 4-5 -> page 6 -> back to 4-5 -> 2-3 -> 1
        waitForPage(1)
        swipeForward()
        waitForPage(2)
        waitForPage(3)

        swipeForward()
        waitForPage(4)
        waitForPage(5)

        swipeForward()
        waitForPage(6)

        swipeBackward()
        waitForPage(4)
        waitForPage(5)

        swipeBackward()
        waitForPage(2)
        waitForPage(3)

        swipeBackward()
        waitForPage(1)
    }
}
