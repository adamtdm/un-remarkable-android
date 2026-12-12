package com.unremarkable.android.epub

import com.unremarkable.android.ui.components.resolveInitialEpubChapter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class EpubReaderSecurityTest {

    @Test
    fun `path safety rejects traversal, absolute paths, schemes, backslashes, and control chars`() {
        assertTrue(EpubPathSafety.validEntry("OEBPS/text/ch1.xhtml"))
        assertFalse(EpubPathSafety.validEntry("../etc/passwd"))
        assertFalse(EpubPathSafety.validEntry("OEBPS/../../etc/passwd"))
        assertFalse(EpubPathSafety.validEntry("/etc/passwd"))
        assertFalse(EpubPathSafety.validEntry("C:\\Windows\\system.ini"))
        assertFalse(EpubPathSafety.validEntry("OEBPS\\text\\ch1.xhtml"))
        assertFalse(EpubPathSafety.validEntry("OEBPS/bad\u0000name.xhtml"))

        // Relative resolution stays strictly inside the archive root
        assertEquals("OEBPS/images/fig1.png", EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "../images/fig1.png"))
        assertEquals("OEBPS/text/ch2.xhtml", EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "ch2.xhtml#sec1"))
        assertNull(EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "../../../etc/passwd"))
        assertNull(EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "/etc/passwd"))
        assertNull(EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "%2e%2e/%2e%2e/%2e%2e/etc/passwd"))
        assertNull(EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "%252e%252e/secret"))
        assertNull(EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "https://evil.example/img.png"))
        assertNull(EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "javascript:alert(1)"))
        assertNull(EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", "file:///etc/passwd"))
    }

    @Test
    fun `sanitizer strips scripts, event handlers, javascript URLs, iframes, and external loads`() {
        val hostileHtml = """
            <html>
              <head>
                <script>alert('xss')</script>
                <link rel="stylesheet" href="https://evil.example/track.css" />
                <style>body { background-image: url('https://evil.example/pixel.png'); }</style>
              </head>
              <body onload="alert(1)">
                <h1 onclick="steal()">Safe Heading</h1>
                <p>Hello <a href="javascript:alert(2)">click me</a> and <a href="https://evil.example/phish">external</a></p>
                <img src="https://evil.example/tracker.png" onerror="alert(3)" alt="tracker" />
                <img src="javascript:alert(4)" alt="jsimg" />
                <img src="../../etc/passwd" alt="traversal" />
                <img src="/etc/passwd" alt="abs" />
                <img src="../images/ok.png" alt="good" />
                <iframe src="https://evil.example/frame"></iframe>
                <object data="https://evil.example/obj"></object>
                <embed src="https://evil.example/emb" />
                <form action="https://evil.example/steal"><input name="pw" /></form>
                <svg onload="alert(5)"><script>alert(6)</script><image xlink:href="../images/ok.png"/></svg>
              </body>
            </html>
        """.trimIndent()

        val parsed = EpubSanitizer.parse(hostileHtml)
        val rendered = EpubSanitizer.render(parsed, dark = true, fontScale = 1.2f) { src ->
            val resolved = EpubPathSafety.resolve("OEBPS/text/ch1.xhtml", src)
            if (resolved == "OEBPS/images/ok.png") "data:image/png;base64,iVBORw0KGgo=" else null
        }

        // Strict CSP and theme present
        assertTrue(rendered.contains("default-src 'none'"))
        assertTrue(rendered.contains("#18181b"))
        assertTrue(rendered.contains("21px"))
        assertTrue(rendered.contains("Safe Heading"))
        assertTrue(rendered.contains("click me"))

        // No active content, no scripts, no javascript: URLs, no external URLs, no traversal
        val lower = rendered.lowercase()
        assertFalse(lower.contains("<script"))
        assertFalse(lower.contains("alert("))
        assertFalse(lower.contains("javascript:"))
        assertFalse(lower.contains("onload"))
        assertFalse(lower.contains("onclick"))
        assertFalse(lower.contains("onerror"))
        assertFalse(lower.contains("evil.example"))
        assertFalse(lower.contains("/etc/passwd"))
        assertFalse(lower.contains("<iframe"))
        assertFalse(lower.contains("<object"))
        assertFalse(lower.contains("<embed"))
        assertFalse(lower.contains("<form"))
        assertFalse(lower.contains("<link"))

        // Only safe in-archive raster images become data URIs
        assertTrue(rendered.contains("data:image/png;base64,iVBORw0KGgo="))
    }

    @Test
    fun `epub book parses OPF spine, TOC titles, proportional page sync, and ignores unsafe zip entries`() {
        val epubFile = File.createTempFile("secure_test_", ".epub")
        try {
            val tinyPng = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
            )
            ZipOutputStream(epubFile.outputStream()).use { zos ->
                fun put(name: String, bytes: ByteArray) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(bytes)
                    zos.closeEntry()
                }
                fun putText(name: String, text: String) = put(name, text.toByteArray(Charsets.UTF_8))

                // Malicious zip entries that must be ignored
                putText("../evil.xhtml", "<html><body>Evil traversal</body></html>")
                putText("/abs.xhtml", "<html><body>Evil absolute</body></html>")

                putText(
                    "META-INF/container.xml",
                    """<?xml version="1.0"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>"""
                )
                putText(
                    "OEBPS/content.opf",
                    """<?xml version="1.0"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                      <manifest>
                        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                        <item id="img1" href="images/fig.png" media-type="image/png"/>
                      </manifest>
                      <spine>
                        <itemref idref="c1"/>
                        <itemref idref="c2"/>
                      </spine>
                    </package>"""
                )
                putText(
                    "OEBPS/nav.xhtml",
                    """<html xmlns="http://www.w3.org/1999/xhtml"><body>
                      <nav><ol>
                        <li><a href="text/ch1.xhtml">Prologue</a></li>
                        <li><a href="text/ch2.xhtml">The Journey</a></li>
                      </ol></nav>
                    </body></html>"""
                )
                putText(
                    "OEBPS/text/ch1.xhtml",
                    """<html><body><h1>Prologue</h1><p>${"Short intro. ".repeat(10)}</p><img src="../images/fig.png"/><img src="https://evil.example/x.png"/></body></html>"""
                )
                putText(
                    "OEBPS/text/ch2.xhtml",
                    """<html><body><h1>The Journey</h1><p>${"Long body text. ".repeat(200)}</p></body></html>"""
                )
                put("OEBPS/images/fig.png", tinyPng)
            }

            val book = EpubBook.open(epubFile)
            assertEquals(2, book.chapters.size)
            assertEquals(listOf("Prologue", "The Journey"), book.chapters.map { it.title })

            // Chapter 0 HTML inlines the safe image and blocks external image
            val ch0Html = book.readChapter(0, dark = false, fontScale = 1.0f)
            assertTrue(ch0Html.contains("Prologue"))
            assertTrue(ch0Html.contains("data:image/png;base64,"))
            assertFalse(ch0Html.contains("evil.example"))

            // Proportional chapter <-> page mapping (chapter 2 is much larger than chapter 1)
            assertEquals(0, book.chapterAtPage(0, 100))
            assertEquals(1, book.chapterAtPage(50, 100))
            assertEquals(0, book.pageAtChapter(0, 100))
            val ch1StartPage = book.pageAtChapter(1, 100)
            assertTrue(ch1StartPage in 1..25, "Expected small ch1 weight to put ch2 near start, got $ch1StartPage")

            // Newer tablet position overrides older local chapter; newer local chapter wins otherwise
            assertEquals(
                1,
                resolveInitialEpubChapter(
                    book = book,
                    localChapter = 0,
                    localTimestampMs = 1_700_000_000_000L,
                    tabletPage = 60,
                    tabletTotalPages = 100,
                    tabletLastModifiedMs = 1_700_000_200_000L
                )
            )
            assertEquals(
                0,
                resolveInitialEpubChapter(
                    book = book,
                    localChapter = 0,
                    localTimestampMs = 1_700_000_500_000L,
                    tabletPage = 60,
                    tabletTotalPages = 100,
                    tabletLastModifiedMs = 1_700_000_200_000L
                )
            )

            // Image page extraction finds the safe in-spine image
            ZipFile(epubFile).use { zip ->
                val imgs = EpubBook.imagePages(zip)
                assertEquals(listOf("OEBPS/images/fig.png"), imgs)
            }
        } finally {
            epubFile.delete()
        }
    }
}
