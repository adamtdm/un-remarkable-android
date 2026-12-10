package com.unremarkable.android.web

import java.net.URI
import java.util.Locale

sealed class ArticleBlock {
    data class Heading(val level: Int, val text: String) : ArticleBlock()
    data class Paragraph(val text: String) : ArticleBlock()
    data class BulletItem(val text: String, val orderedPrefix: String? = null) : ArticleBlock()
    data class Quote(val text: String) : ArticleBlock()
    data class CodeBlock(val code: String) : ArticleBlock()
    data class ImageRef(val url: String, val alt: String) : ArticleBlock()
}

data class ParsedWebArticle(
    val title: String,
    val byline: String?,
    val siteName: String?,
    val sourceUrl: String,
    val blocks: List<ArticleBlock>
) {
    val wordCount: Int
        get() = blocks.sumOf { block ->
            val t = when (block) {
                is ArticleBlock.Heading -> block.text
                is ArticleBlock.Paragraph -> block.text
                is ArticleBlock.BulletItem -> block.text
                is ArticleBlock.Quote -> block.text
                is ArticleBlock.CodeBlock -> block.code
                is ArticleBlock.ImageRef -> ""
            }
            if (t.isBlank()) 0 else t.trim().split(Regex("\\s+")).size
        }
}

object WebPageParser {

    private val urlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val trailingPunctuation = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"')

    /**
     * Extracts the first HTTP(S) URL from Android's `Intent.EXTRA_TEXT` payload
     * (e.g., `"Article Title\nhttps://example.com/post"`).
     */
    fun extractSharedUrl(sharedText: String?): String? {
        if (sharedText.isNullOrBlank()) return null
        val match = urlRegex.find(sharedText) ?: return null
        var url = match.value.trim()
        while (url.isNotEmpty() && url.last() in trailingPunctuation) {
            // Keep balanced closing parentheses in Wikipedia-style URLs like .../Foo_(bar)
            if (url.last() == ')' && url.count { it == '(' } >= url.count { it == ')' }) {
                break
            }
            url = url.dropLast(1)
        }
        return url.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    /**
     * Derives a clean initial title from Android's `EXTRA_SUBJECT`, any text accompanying
     * the URL in `EXTRA_TEXT`, or the URL host/path.
     */
    fun extractSharedTitle(subject: String?, sharedText: String?, url: String): String {
        val cleanSubject = subject?.trim().orEmpty()
        if (cleanSubject.isNotEmpty() && !cleanSubject.startsWith("http", ignoreCase = true)) {
            return cleanSubject.take(120)
        }
        if (!sharedText.isNullOrBlank()) {
            val withoutUrl = sharedText.replace(url, "").trim()
                .trim('"', '\'', '-', '—', ':', '|', '\n', '\r')
                .trim()
            val firstLine = withoutUrl.lineSequence().firstOrNull()?.trim().orEmpty()
            if (firstLine.length in 3..120 && !firstLine.startsWith("http", ignoreCase = true)) {
                return firstLine
            }
        }
        return fallbackTitleFromUrl(url)
    }

    fun fallbackTitleFromUrl(url: String): String {
        return try {
            val uri = URI(url)
            val host = uri.host?.removePrefix("www.").orEmpty()
            val lastSeg = uri.path
                ?.trimEnd('/')
                ?.substringAfterLast('/')
                ?.substringBeforeLast('.')
                ?.replace('-', ' ')
                ?.replace('_', ' ')
                ?.trim()
                .orEmpty()
            when {
                lastSeg.length >= 3 -> lastSeg.replaceFirstChar { it.titlecase(Locale.US) }
                host.isNotBlank() -> host
                else -> "Saved Web Page"
            }
        } catch (_: Exception) {
            "Saved Web Page"
        }
    }

    fun hostFromUrl(url: String): String {
        return try {
            URI(url).host?.removePrefix("www.").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun parseHtmlToArticle(
        html: String,
        sourceUrl: String,
        fallbackTitle: String? = null
    ): ParsedWebArticle {
        val ogTitle = extractMetaContent(html, "property", "og:title")
            ?: extractMetaContent(html, "name", "twitter:title")
        val htmlTitle = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { decodeEntities(stripTags(it)).trim() }
        val resolvedTitle = listOfNotNull(
            ogTitle?.takeIf { it.isNotBlank() },
            htmlTitle?.takeIf { it.isNotBlank() },
            fallbackTitle?.takeIf { it.isNotBlank() }
        ).firstOrNull() ?: fallbackTitleFromUrl(sourceUrl)

        val siteName = extractMetaContent(html, "property", "og:site_name")
            ?.takeIf { it.isNotBlank() }
            ?: hostFromUrl(sourceUrl).takeIf { it.isNotBlank() }

        val byline = extractMetaContent(html, "name", "author")
            ?: extractMetaContent(html, "property", "article:author")

        // Strip non-content sections
        var cleaned = html
            .replace(Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("""<(script|style|noscript|svg|iframe|template|canvas|form|nav|footer|aside)\b[^>]*>.*?</\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")

        // Prefer <article> or <main> if it carries meaningful content
        val articleBody = extractTagBody(cleaned, "article")
            ?: extractTagBody(cleaned, "main")
        val contentRoot = if (articleBody != null && stripTags(articleBody).trim().length >= 180) {
            articleBody
        } else {
            // Strip top-level header when falling back to full <body>
            val bodyOnly = extractTagBody(cleaned, "body") ?: cleaned
            bodyOnly.replace(Regex("""<header\b[^>]*>.*?</header>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
        }

        val blocks = mutableListOf<ArticleBlock>()
        val seenTexts = HashSet<String>()

        // Capture og:image as hero image if content has no images
        val ogImage = extractMetaContent(html, "property", "og:image")?.let { resolveUrl(sourceUrl, it) }

        val blockRegex = Regex(
            """<(h[1-4]|p|li|blockquote|pre)\b[^>]*>(.*?)</\1>|<img\b([^>]*)/?>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        var listCounter = 0
        for (match in blockRegex.findAll(contentRoot)) {
            val tag = match.groupValues[1].lowercase(Locale.US)
            if (tag.isEmpty()) {
                // <img> tag
                val attrs = match.groupValues[3]
                val rawSrc = extractAttr(attrs, "src") ?: extractAttr(attrs, "data-src")
                val resolvedImg = rawSrc?.let { resolveUrl(sourceUrl, it) }
                val alt = extractAttr(attrs, "alt")?.let { decodeEntities(it).trim() }.orEmpty()
                if (resolvedImg != null &&
                    !resolvedImg.startsWith("data:", ignoreCase = true) &&
                    !resolvedImg.endsWith(".svg", ignoreCase = true) &&
                    blocks.count { it is ArticleBlock.ImageRef } < 6
                ) {
                    blocks.add(ArticleBlock.ImageRef(resolvedImg, alt))
                }
                continue
            }

            val innerHtml = match.groupValues[2]
            if (tag == "pre") {
                val codeText = decodeEntities(
                    innerHtml
                        .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                        .replace(Regex("""<[^>]+>"""), "")
                ).trim()
                if (codeText.isNotBlank()) {
                    blocks.add(ArticleBlock.CodeBlock(codeText))
                }
                listCounter = 0
                continue
            }

            val plain = normalizeInlineText(innerHtml)
            if (plain.isBlank()) continue

            when (tag) {
                "h1", "h2", "h3", "h4" -> {
                    listCounter = 0
                    val level = tag.substring(1).toIntOrNull() ?: 2
                    // Skip repeating exact page title as first H1
                    if (blocks.isEmpty() && plain.equals(resolvedTitle, ignoreCase = true)) continue
                    if (seenTexts.add("h:$plain")) {
                        blocks.add(ArticleBlock.Heading(level, plain))
                    }
                }
                "li" -> {
                    listCounter++
                    if (plain.length >= 2 && seenTexts.add("li:$plain")) {
                        blocks.add(ArticleBlock.BulletItem(plain))
                    }
                }
                "blockquote" -> {
                    listCounter = 0
                    if (plain.length >= 3 && seenTexts.add("q:$plain")) {
                        blocks.add(ArticleBlock.Quote(plain))
                    }
                }
                "p" -> {
                    listCounter = 0
                    if (plain.length >= 2 && seenTexts.add("p:$plain")) {
                        blocks.add(ArticleBlock.Paragraph(plain))
                    }
                }
            }
        }

        // Fallback: if page used <div>s instead of <p> tags, extract text chunks split by double breaks
        if (blocks.none { it is ArticleBlock.Paragraph || it is ArticleBlock.BulletItem }) {
            val rawText = decodeEntities(
                contentRoot
                    .replace(Regex("""<(br|div|section|tr)\b[^>]*>""", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("""</(div|section|tr|p)>""", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("""<[^>]+>"""), " ")
            )
            for (line in rawText.lineSequence()) {
                val cleanedLine = line.replace(Regex("""\s+"""), " ").trim()
                if (cleanedLine.length >= 25 && seenTexts.add("fallback:$cleanedLine")) {
                    blocks.add(ArticleBlock.Paragraph(cleanedLine))
                }
            }
        }

        if (ogImage != null && blocks.none { it is ArticleBlock.ImageRef } && !ogImage.endsWith(".svg", true)) {
            blocks.add(0, ArticleBlock.ImageRef(ogImage, ""))
        }

        return ParsedWebArticle(
            title = resolvedTitle,
            byline = byline?.takeIf { it.isNotBlank() && !it.startsWith("http", true) },
            siteName = siteName,
            sourceUrl = sourceUrl,
            blocks = blocks
        )
    }

    private fun extractTagBody(html: String, tagName: String): String? {
        val regex = Regex("""<$tagName\b[^>]*>(.*?)</$tagName>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return regex.findAll(html)
            .map { it.groupValues[1] }
            .maxByOrNull { it.length }
    }

    private fun extractMetaContent(html: String, attrName: String, attrValue: String): String? {
        val metaRegex = Regex("""<meta\b([^>]+)>""", RegexOption.IGNORE_CASE)
        for (m in metaRegex.findAll(html)) {
            val attrs = m.groupValues[1]
            val keyVal = extractAttr(attrs, attrName)
            if (keyVal != null && keyVal.equals(attrValue, ignoreCase = true)) {
                return extractAttr(attrs, "content")?.let { decodeEntities(it).trim() }
            }
        }
        return null
    }

    private fun extractAttr(attrs: String, name: String): String? {
        val dq = Regex("""\b$name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(attrs)
        if (dq != null) return dq.groupValues[1]
        val sq = Regex("""\b$name\s*=\s*'([^']*)'""", RegexOption.IGNORE_CASE).find(attrs)
        if (sq != null) return sq.groupValues[1]
        return null
    }

    private fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String? {
        val trimmed = decodeEntities(relativeOrAbsolute).trim()
        if (trimmed.isEmpty()) return null
        return try {
            URI(baseUrl).resolve(trimmed).toString()
        } catch (_: Exception) {
            trimmed.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        }
    }

    private fun normalizeInlineText(htmlFragment: String): String {
        val withBreaks = htmlFragment
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""<[^>]+>"""), " ")
        return decodeEntities(withBreaks)
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun stripTags(raw: String): String = raw.replace(Regex("""<[^>]+>"""), " ")

    internal fun decodeEntities(input: String): String {
        var out = input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")
            .replace("&lsquo;", "‘")
            .replace("&rsquo;", "’")
            .replace("&bull;", "•")

        out = Regex("""&#(\d+);""").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else " "
        }
        out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else " "
        }
        return out
    }
}
