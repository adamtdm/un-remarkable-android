package com.unremarkable.core.converter

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.random.Random

class PdfImageWriterTest {

    @Test
    fun `streaming PDF preserves JPEGs dimensions and cross-reference offsets`(@TempDir tempDir: File) {
        val pages = listOf(250 to 350, 120 to 90).mapIndexed { index, (width, height) ->
            val file = File(tempDir, "page-$index.jpg")
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val random = Random(index)
            for (y in 0 until height) {
                for (x in 0 until width) image.setRGB(x, y, random.nextInt())
            }
            assertTrue(ImageIO.write(image, "jpeg", file))
            file to (width to height)
        }
        assertTrue(pages.first().first.length() > 16 * 1024)
        val output = File(tempDir, "out/document.pdf")

        PdfImageWriter.writePdfToFile(pages, output)

        val bytes = output.readBytes()
        val pdf = bytes.toString(Charsets.ISO_8859_1)
        assertTrue(pdf.startsWith("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n"))
        assertTrue(pdf.endsWith("%%EOF\n"))
        assertTrue(pdf.contains("/Kids [ 3 0 R 6 0 R ]\n  /Count 2"))
        val startXref = pdf.substringAfterLast("startxref\n").lineSequence().first().toInt()
        val xref = pdf.substring(startXref).lines()
        assertEquals(listOf("xref", "0 9", "0000000000 65535 f "), xref.take(3))
        val offsets = (1..8).map { objectId ->
            val row = xref[objectId + 2]
            assertTrue(row.matches(Regex("[0-9]{10} 00000 n ")))
            row.take(10).toInt().also { assertTrue(pdf.startsWith("$objectId 0 obj\n", it)) }
        }
        pages.forEachIndexed { index, (file, dims) ->
            val (width, height) = dims
            assertTrue(pdf.startsWith("${3 + index * 3} 0 obj\n<<\n  /Type /Page\n  /Parent 2 0 R\n  /MediaBox [0 0 $width $height]", offsets[index * 3 + 2]))
            val jpeg = file.readBytes()
            val streamStart = pdf.indexOf("\nstream\n", offsets[index * 3 + 4]) + "\nstream\n".length
            assertArrayEquals(jpeg, bytes.copyOfRange(streamStart, streamStart + jpeg.size))
            assertTrue(pdf.startsWith("\nendstream", streamStart + jpeg.size))
        }
    }
}
