package com.unremarkable.android.render

import com.unremarkable.android.epub.EpubBook
import com.unremarkable.core.converter.ConverterConfig
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidDocumentOptimizerTest {

    @Test
    fun `naturalCompare orders multi-digit comic and chapter filenames numerically`() {
        val raw = listOf(
            "Vol1/page_10.jpg",
            "Vol1/page_2.jpg",
            "Vol1/page_1.jpg",
            "Vol1/page_020.jpg",
            "Vol1/page_009.jpg"
        )
        val sorted = raw.sortedWith { a, b -> AndroidDocumentOptimizer.naturalCompare(a, b) }
        assertEquals(
            listOf(
                "Vol1/page_1.jpg",
                "Vol1/page_2.jpg",
                "Vol1/page_009.jpg",
                "Vol1/page_10.jpg",
                "Vol1/page_020.jpg"
            ),
            sorted
        )
    }

    @Test
    fun `extractEpubPages strips markup and orders chapters naturally`() {
        val tmp = File.createTempFile("sample_book_", ".epub")
        try {
            ZipOutputStream(tmp.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("OEBPS/toc.xhtml"))
                zos.write("<html><body><p>Skip TOC</p></body></html>".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/ch10.xhtml"))
                zos.write("<html><head><title>Ignored</title></head><body><h1>Chapter Ten</h1><p>Tenth body.</p></body></html>".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/ch2.xhtml"))
                zos.write("<html><body><h1>Chapter Two</h1><p>Second &amp; clean.</p></body></html>".toByteArray())
                zos.closeEntry()
            }

            val pages = RmPageCanvasRenderer.extractEpubPages(tmp)
            assertTrue(pages.isNotEmpty())
            val joined = pages.flatten().joinToString("\n")
            assertTrue(!joined.contains("Skip TOC"))
            assertTrue(!joined.contains("Ignored"))
            val idxTwo = joined.indexOf("Chapter Two")
            val idxTen = joined.indexOf("Chapter Ten")
            assertTrue(idxTwo in 0 until idxTen, "Expected ch2 before ch10, got:\n$joined")
            assertTrue(joined.contains("Second & clean."))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `resolvePdfPageIndex handles both omitted redir and inserted blank note pages`() {
        val unopenedPdf = DocumentItem(
            id = "doc-1",
            visibleName = "Unopened",
            pages = listOf(PageRef("p0", -1), PageRef("p1", -1))
        )
        assertEquals(0, DocumentExporter.resolvePdfPageIndex(unopenedPdf, 0))
        assertEquals(1, DocumentExporter.resolvePdfPageIndex(unopenedPdf, 1))

        val annotatedWithInsertedNote = DocumentItem(
            id = "doc-2",
            visibleName = "Inserted",
            pages = listOf(PageRef("p0", 0), PageRef("inserted-note", -1), PageRef("p1", 1))
        )
        assertEquals(0, DocumentExporter.resolvePdfPageIndex(annotatedWithInsertedNote, 0))
        assertEquals(-1, DocumentExporter.resolvePdfPageIndex(annotatedWithInsertedNote, 1))
        assertEquals(1, DocumentExporter.resolvePdfPageIndex(annotatedWithInsertedNote, 2))
    }

    @Test
    fun `image-based EPUB extracts spine images in order and rejects text-only EPUBs`() {
        val comicEpub = File.createTempFile("fixed_comic_", ".epub")
        val textEpub = File.createTempFile("text_only_", ".epub")
        val outPdf = File.createTempFile("out_", ".pdf")
        try {
            ZipOutputStream(comicEpub.outputStream()).use { zos ->
                fun put(name: String, data: ByteArray) {
                    zos.putNextEntry(ZipEntry(name)); zos.write(data); zos.closeEntry()
                }
                put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""".toByteArray())
                put("OEBPS/book.opf", """
                    <package>
                      <manifest>
                        <item id="p1" href="pages/p1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="p2" href="pages/p2.xhtml" media-type="application/xhtml+xml"/>
                        <item id="i1" href="img/02.jpg" media-type="image/jpeg"/>
                        <item id="i2" href="img/01.jpg" media-type="image/jpeg"/>
                      </manifest>
                      <spine><itemref idref="p1"/><itemref idref="p2"/></spine>
                    </package>
                """.trimIndent().toByteArray())
                put("OEBPS/pages/p1.xhtml", """<html><body><svg><image xlink:href="../img/02.jpg"/></svg></body></html>""".toByteArray())
                put("OEBPS/pages/p2.xhtml", """<html><body><img src="../img/01.jpg"/></body></html>""".toByteArray())
                put("OEBPS/img/02.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
                put("OEBPS/img/01.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            }

            ZipFile(comicEpub).use { zip ->
                assertEquals(listOf("OEBPS/img/02.jpg", "OEBPS/img/01.jpg"), EpubBook.imagePages(zip))
                assertTrue(EpubBook.isImageBased(zip))
            }

            ZipOutputStream(textEpub.outputStream()).use { zos ->
                fun put(name: String, s: String) {
                    zos.putNextEntry(ZipEntry(name)); zos.write(s.toByteArray()); zos.closeEntry()
                }
                put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>""")
                put("content.opf", """<package><manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""")
                put("c1.xhtml", "<html><body><p>Just text, no images.</p></body></html>")
            }

            ZipFile(textEpub).use { zip ->
                assertFalse(EpubBook.isImageBased(zip))
            }

            val ex = assertThrows(AndroidDocumentOptimizer.ReflowableEpubException::class.java) {
                runBlocking {
                    AndroidDocumentOptimizer.optimizeFileToFile(textEpub, "novel.epub", ConverterConfig(), outPdf)
                }
            }
            assertEquals(AndroidDocumentOptimizer.REFLOWABLE_EPUB_MESSAGE, ex.message)
        } finally {
            comicEpub.delete()
            textEpub.delete()
            outPdf.delete()
        }
    }

    @Test
    fun `reflowable EPUB with cover and illustrations is not truncated to image-only pages`() {
        val novelEpub = File.createTempFile("novel_with_cover_", ".epub")
        val outPdf = File.createTempFile("out_novel_", ".pdf")
        try {
            ZipOutputStream(novelEpub.outputStream()).use { zos ->
                fun put(name: String, bytes: ByteArray) {
                    zos.putNextEntry(ZipEntry(name)); zos.write(bytes); zos.closeEntry()
                }
                fun putText(name: String, text: String) = put(name, text.toByteArray())
                putText("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""")
                putText("OEBPS/content.opf", """
                    <package>
                      <manifest>
                        <item id="cover" href="cover.xhtml" media-type="application/xhtml+xml"/>
                        <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                        <item id="img" href="cover.jpg" media-type="image/jpeg"/>
                      </manifest>
                      <spine>
                        <itemref idref="cover"/>
                        <itemref idref="c1"/>
                        <itemref idref="c2"/>
                      </spine>
                    </package>
                """.trimIndent())
                putText("OEBPS/cover.xhtml", """<html><body><img src="cover.jpg"/></body></html>""")
                putText("OEBPS/ch1.xhtml", """<html><body><p>Chapter 1 text</p></body></html>""")
                putText("OEBPS/ch2.xhtml", """<html><body><p>Chapter 2 text</p></body></html>""")
                put("OEBPS/cover.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            }

            ZipFile(novelEpub).use { zip ->
                // Cover image exists, yet 2 of 3 spine items are text-only -> reflowable
                assertEquals(listOf("OEBPS/cover.jpg"), EpubBook.imagePages(zip))
                assertFalse(EpubBook.isImageBased(zip))
            }

            outPdf.delete()
            assertThrows(AndroidDocumentOptimizer.ReflowableEpubException::class.java) {
                runBlocking {
                    AndroidDocumentOptimizer.optimizeFileToFile(novelEpub, "novel.epub", ConverterConfig(), outPdf)
                }
            }
            assertFalse(outPdf.exists(), "Reflowable EPUB must not produce a truncated PDF")
        } finally {
            novelEpub.delete()
            outPdf.delete()
        }
    }
}
