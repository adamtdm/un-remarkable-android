package com.unremarkable.core.converter

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

data class ConversionProgress(
    val current: Int,
    val total: Int,
    val message: String
)

data class PdfPageImage(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int
)

object PdfImageWriter {

    fun writePdf(pages: List<PdfPageImage>, out: OutputStream) {
        val offsets = mutableListOf<Long>()
        var byteCount = 0L

        fun writeString(s: String) {
            val b = s.toByteArray(StandardCharsets.US_ASCII)
            out.write(b)
            byteCount += b.size
        }

        fun writeBytes(b: ByteArray) {
            out.write(b)
            byteCount += b.size
        }

        // Header
        writeBytes("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n".toByteArray(StandardCharsets.ISO_8859_1))

        val numPages = pages.size
        val totalObjects = 2 + numPages * 3

        // 1 0 obj: Catalog
        offsets.add(byteCount)
        writeString("1 0 obj\n<<\n  /Type /Catalog\n  /Pages 2 0 R\n>>\nendobj\n")

        // 2 0 obj: Pages
        offsets.add(byteCount)
        val kids = (0 until numPages).joinToString(" ") { "${3 + it * 3} 0 R" }
        writeString("2 0 obj\n<<\n  /Type /Pages\n  /Kids [ $kids ]\n  /Count $numPages\n>>\nendobj\n")

        // Page objects
        for (i in 0 until numPages) {
            val page = pages[i]
            val pageObjId = 3 + i * 3
            val contentObjId = 4 + i * 3
            val imageObjId = 5 + i * 3

            // Page Object
            offsets.add(byteCount)
            writeString(
                "$pageObjId 0 obj\n<<\n  /Type /Page\n  /Parent 2 0 R\n  /MediaBox [0 0 ${page.width} ${page.height}]\n" +
                    "  /Contents $contentObjId 0 R\n  /Resources <<\n    /ProcSet [/PDF /ImageC]\n" +
                    "    /XObject << /Im1 $imageObjId 0 R >>\n  >>\n>>\nendobj\n"
            )

            // Content Stream Object
            offsets.add(byteCount)
            val streamContent = "q\n${page.width} 0 0 ${page.height} 0 0 cm\n/Im1 Do\nQ\n"
            val streamBytes = streamContent.toByteArray(StandardCharsets.US_ASCII)
            writeString("$contentObjId 0 obj\n<<\n  /Length ${streamBytes.size}\n>>\nstream\n")
            writeBytes(streamBytes)
            writeString("endstream\nendobj\n")

            // Image Object
            offsets.add(byteCount)
            writeString(
                "$imageObjId 0 obj\n<<\n  /Type /XObject\n  /Subtype /Image\n  /Width ${page.width}\n" +
                    "  /Height ${page.height}\n  /ColorSpace /DeviceRGB\n  /BitsPerComponent 8\n" +
                    "  /Filter /DCTDecode\n  /Length ${page.jpegBytes.size}\n>>\nstream\n"
            )
            writeBytes(page.jpegBytes)
            writeString("\nendstream\nendobj\n")
        }

        // Cross-Reference Table
        val startXref = byteCount
        writeString("xref\n0 ${totalObjects + 1}\n0000000000 65535 f \n")
        for (offset in offsets) {
            writeString(String.format(java.util.Locale.US, "%010d 00000 n \n", offset))
        }

        // Trailer
        writeString(
            "trailer\n<<\n  /Size ${totalObjects + 1}\n  /Root 1 0 R\n>>\nstartxref\n$startXref\n%%EOF\n"
        )
    }

    /**
     * Streams JPEG page files directly into [outputFile] without holding all page byte arrays
     * or the assembled PDF buffer in RAM.
     */
    fun writePdfToFile(
        jpegFiles: List<Pair<File, Pair<Int, Int>>>,
        outputFile: File
    ) {
        outputFile.parentFile?.mkdirs()
        BufferedOutputStream(FileOutputStream(outputFile), 32 * 1024).use { out ->
            writePdfFiles(jpegFiles, out)
            out.flush()
        }
    }

    fun writePdfFiles(
        jpegFiles: List<Pair<File, Pair<Int, Int>>>,
        out: OutputStream
    ) {
        val offsets = mutableListOf<Long>()
        var byteCount = 0L
        val copyBuffer = ByteArray(16 * 1024)

        fun writeString(s: String) {
            val b = s.toByteArray(StandardCharsets.US_ASCII)
            out.write(b)
            byteCount += b.size
        }

        fun writeBytes(b: ByteArray) {
            out.write(b)
            byteCount += b.size
        }

        fun streamFile(file: File) {
            FileInputStream(file).use { input ->
                while (true) {
                    val n = input.read(copyBuffer)
                    if (n <= 0) break
                    out.write(copyBuffer, 0, n)
                    byteCount += n
                }
            }
        }

        // Header
        writeBytes("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n".toByteArray(StandardCharsets.ISO_8859_1))

        val numPages = jpegFiles.size
        val totalObjects = 2 + numPages * 3

        // 1 0 obj: Catalog
        offsets.add(byteCount)
        writeString("1 0 obj\n<<\n  /Type /Catalog\n  /Pages 2 0 R\n>>\nendobj\n")

        // 2 0 obj: Pages
        offsets.add(byteCount)
        val kids = (0 until numPages).joinToString(" ") { "${3 + it * 3} 0 R" }
        writeString("2 0 obj\n<<\n  /Type /Pages\n  /Kids [ $kids ]\n  /Count $numPages\n>>\nendobj\n")

        // Page objects
        for (i in 0 until numPages) {
            val (jpegFile, dims) = jpegFiles[i]
            val (width, height) = dims
            val pageObjId = 3 + i * 3
            val contentObjId = 4 + i * 3
            val imageObjId = 5 + i * 3
            val jpegLen = jpegFile.length()

            // Page Object
            offsets.add(byteCount)
            writeString(
                "$pageObjId 0 obj\n<<\n  /Type /Page\n  /Parent 2 0 R\n  /MediaBox [0 0 $width $height]\n" +
                    "  /Contents $contentObjId 0 R\n  /Resources <<\n    /ProcSet [/PDF /ImageC]\n" +
                    "    /XObject << /Im1 $imageObjId 0 R >>\n  >>\n>>\nendobj\n"
            )

            // Content Stream Object
            offsets.add(byteCount)
            val streamContent = "q\n$width 0 0 $height 0 0 cm\n/Im1 Do\nQ\n"
            val streamBytes = streamContent.toByteArray(StandardCharsets.US_ASCII)
            writeString("$contentObjId 0 obj\n<<\n  /Length ${streamBytes.size}\n>>\nstream\n")
            writeBytes(streamBytes)
            writeString("endstream\nendobj\n")

            // Image Object
            offsets.add(byteCount)
            writeString(
                "$imageObjId 0 obj\n<<\n  /Type /XObject\n  /Subtype /Image\n  /Width $width\n" +
                    "  /Height $height\n  /ColorSpace /DeviceRGB\n  /BitsPerComponent 8\n" +
                    "  /Filter /DCTDecode\n  /Length $jpegLen\n>>\nstream\n"
            )
            streamFile(jpegFile)
            writeString("\nendstream\nendobj\n")
        }

        // Cross-Reference Table
        val startXref = byteCount
        writeString("xref\n0 ${totalObjects + 1}\n0000000000 65535 f \n")
        for (offset in offsets) {
            writeString(String.format(java.util.Locale.US, "%010d 00000 n \n", offset))
        }

        // Trailer
        writeString(
            "trailer\n<<\n  /Size ${totalObjects + 1}\n  /Root 1 0 R\n>>\nstartxref\n$startXref\n%%EOF\n"
        )
    }

    fun toByteArray(pages: List<PdfPageImage>): ByteArray {
        val baos = ByteArrayOutputStream()
        writePdf(pages, baos)
        return baos.toByteArray()
    }
}
