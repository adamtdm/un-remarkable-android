package com.unremarkable.android.epub

import com.unremarkable.android.render.AndroidDocumentOptimizer
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.ZipFile

internal data class EpubChapter(val path: String, val title: String, val weight: Long)

internal class EpubBook private constructor(val file: File, val chapters: List<EpubChapter>) {
    private val totalWeight = chapters.sumOf { it.weight }

    fun chapterAtPage(page: Int, pages: Int): Int {
        var position = page.toDouble() / pages.coerceAtLeast(1) * totalWeight
        for ((index, chapter) in chapters.withIndex()) {
            position -= chapter.weight
            if (position < 0) return index
        }
        return chapters.lastIndex
    }

    fun pageAtChapter(index: Int, pages: Int): Int =
        (chapters.take(index).sumOf { it.weight }.toDouble() / totalWeight * pages).toInt()
            .coerceIn(0, (pages - 1).coerceAtLeast(0))

    fun readChapter(index: Int, dark: Boolean, fontScale: Float): String = ZipFile(file).use { zip ->
        val path = chapters[index].path
        val raw = if (mime(path) != null) {
            Jsoup.parse("<img>")
        } else {
            EpubSanitizer.parse(zip.markup(path))
        }
        var remaining = 12 * 1024 * 1024
        EpubSanitizer.render(raw, dark, fontScale) { src ->
            val target = if (mime(path) != null) path else EpubPathSafety.resolve(path, src)
            val type = target?.let(::mime)
            if (type == null) null else {
                val data = zip.readBounded(target, remaining) ?: return@render null
                remaining -= data.size
                "data:$type;base64,${Base64.getEncoder().encodeToString(data)}"
            }
        }
    }

    companion object {
        private const val MAX_MARKUP = 2 * 1024 * 1024

        private fun mime(path: String) = when (path.substringAfterLast('.').lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            else -> null
        }

        fun open(file: File): EpubBook = ZipFile(file).use { zip ->
            val paths = zip.spine().ifEmpty {
                // Some older exports have only numbered XHTML files.
                zip.entries().asSequence().map { it.name }.filter(EpubPathSafety::validEntry)
                    .filter { it.substringAfterLast('.').lowercase() in setOf("xhtml", "html", "htm") }
                    .filterNot { it.substringAfterLast('/').substringBefore('.').lowercase() in setOf("nav", "toc") }
                    .sortedWith(AndroidDocumentOptimizer::naturalCompare).toList().map { it to null }
            }
            require(paths.isNotEmpty()) { "No readable chapters in this EPUB" }
            EpubBook(file, paths.mapIndexed { i, (path, title) ->
                EpubChapter(path, title ?: "Chapter ${i + 1}", zip.getEntry(path).size.coerceIn(1, 32L * 1024 * 1024))
            })
        }

        /** Match the Mac converter, using the first page image in each spine item. */
        fun imagePages(zip: ZipFile): List<String> = imagePagesForSpine(zip, zip.spine())

        /** True when at least 90% of spine items are page images (comics may add a text title or credits page). */
        fun isImageBased(zip: ZipFile): Boolean {
            val spine = zip.spine()
            return spine.isNotEmpty() && imagePagesForSpine(zip, spine).size * 10 >= spine.size * 9
        }

        private fun imagePagesForSpine(zip: ZipFile, spine: List<Pair<String, String?>>): List<String> =
            spine.mapNotNull { (path, _) ->
                if (mime(path) != null) return@mapNotNull path
                val page = EpubSanitizer.parse(zip.markup(path))
                page.select("img[src]").asSequence().mapNotNull { EpubPathSafety.resolve(path, it.attr("src")) }
                    .firstOrNull { mime(it) != null && zip.getEntry(it) != null }
            }

        // jsoup's XML tree parser never fetches DTDs or expands user-defined entities.
        private fun ZipFile.xml(path: String): Document = Jsoup.parse(markup(path), "", Parser.xmlParser())

        private fun ZipFile.spine(): List<Pair<String, String?>> {
            require(size() <= 20_000) { "Too many EPUB entries" }
            val container = "META-INF/container.xml"
            if (getEntry(container) == null) return emptyList()
            val root = xml(container).selectFirst("rootfile, *|rootfile")?.attr("full-path").orEmpty()
            val opf = requireNotNull(EpubPathSafety.resolve("", root)) { "Invalid EPUB package path" }
            val pkg = xml(opf)
            val items = pkg.select("item, *|item").associateBy { it.attr("id") }
            fun resolve(item: Element?): String? = item?.let { EpubPathSafety.resolve(opf, it.attr("href")) }
                ?.takeIf { getEntry(it) != null }
            val nav = items.values.firstOrNull { "nav" in it.attr("properties").split(Regex("\\s+")) }
                ?: items.values.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" }
            val labels = mutableMapOf<String, String>()
            resolve(nav)?.let { path ->
                val toc = xml(path)
                for (link in toc.select("a[href], content[src]")) {
                    val ncx = link.hasAttr("src")
                    val href = link.attr(if (ncx) "src" else "href")
                    val label = if (ncx) link.parent()?.selectFirst("navLabel, *|navLabel")?.text() else link.text()
                    val target = EpubPathSafety.resolve(path, href) ?: continue
                    if (!label.isNullOrBlank()) labels.putIfAbsent(target, label)
                }
            }
            return pkg.select("itemref, *|itemref").mapNotNull { ref ->
                resolve(items[ref.attr("idref")])?.let { it to labels[it] }
            }.also { require(it.isNotEmpty()) { "No readable EPUB spine" } }
        }

        private fun ZipFile.markup(path: String): String =
            requireNotNull(readBounded(path, MAX_MARKUP)) { "Missing or oversized EPUB markup" }.toString(Charsets.UTF_8)

        internal fun ZipFile.readBounded(path: String, limit: Int): ByteArray? {
            if (!EpubPathSafety.validEntry(path)) return null
            val entry = getEntry(path) ?: return null
            if (entry.isDirectory || entry.size > limit.toLong()) return null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            getInputStream(entry).use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    if (out.size() + n > limit) return null
                    out.write(buffer, 0, n)
                }
            }
            return if (out.size() == 0) null else out.toByteArray()
        }
    }
}
