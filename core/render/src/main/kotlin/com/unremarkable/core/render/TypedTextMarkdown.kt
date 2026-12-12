package com.unremarkable.core.render

/**
 * Bidirectional Markdown <-> [TypedParagraph] conversion matching the Mac app's `TypedNotebook`
 * Markdown rules:
 * - `---` or `***` on its own line starts a new page
 * - `#` -> HEADING, `##`/`###` or whole-line `**bold**` -> BOLD
 * - `- [ ]` / `[ ]` -> CHECKBOX, `- [x]` / `[x]` -> CHECKBOX_CHECKED
 * - `- ` / `* ` / `+ ` / `• ` -> BULLET (or BULLET2 when indented >= 2 spaces / 1 tab)
 * - Inline emphasis (`**`, `__`, `` ` ``) and Markdown links (`[label](url)`) stripped cleanly
 */
object TypedTextMarkdown {

    private val checkboxRegex = Regex("""^(?:[-*+]\s+)?\[( |x|X)\]\s*(.*)$""")
    private val bulletRegex = Regex("""^[-*+•]\s+(.*)$""")
    private val linkRegex = Regex("""\[([^\]]+)\]\([^)]+\)""")

    fun pagesFromMarkdown(markdown: String): List<List<TypedParagraph>> {
        val pages = mutableListOf(mutableListOf<TypedParagraph>())
        val normalized = markdown.replace("\r\n", "\n")
        for (raw in normalized.split("\n")) {
            var indent = 0
            for (c in raw) {
                when (c) {
                    ' ' -> indent += 1
                    '\t' -> indent += 4
                    else -> break
                }
            }
            val line = raw.trim()
            if (line == "---" || line == "***") {
                if (pages.last().isNotEmpty()) {
                    pages.add(mutableListOf())
                }
                continue
            }
            pages.last().add(paragraphFromLine(line, indent))
        }
        return pages.map { p ->
            val trimmed = p.toMutableList()
            while (trimmed.isNotEmpty() && trimmed.first().text.isEmpty()) trimmed.removeAt(0)
            while (trimmed.isNotEmpty() && trimmed.last().text.isEmpty()) trimmed.removeAt(trimmed.lastIndex)
            trimmed.toList()
        }.filter { it.isNotEmpty() }
    }

    fun paragraphFromLine(line: String, indent: Int = 0): TypedParagraph {
        if (line.startsWith("#")) {
            val level = line.takeWhile { it == '#' }.length
            val text = stripInline(line.drop(level).trim())
            return TypedParagraph(text, if (level == 1) ParagraphStyle.HEADING else ParagraphStyle.BOLD)
        }
        val cbMatch = checkboxRegex.matchEntire(line)
        if (cbMatch != null) {
            val mark = cbMatch.groupValues[1]
            val body = stripInline(cbMatch.groupValues[2])
            return TypedParagraph(body, if (mark == " ") ParagraphStyle.CHECKBOX else ParagraphStyle.CHECKBOX_CHECKED)
        }
        val bulletMatch = bulletRegex.matchEntire(line)
        if (bulletMatch != null) {
            val body = stripInline(bulletMatch.groupValues[1])
            return TypedParagraph(body, if (indent >= 2) ParagraphStyle.BULLET2 else ParagraphStyle.BULLET)
        }
        if (line.startsWith("**") && line.endsWith("**") && line.length > 4 && !line.substring(2, line.length - 2).contains("**")) {
            return TypedParagraph(line.substring(2, line.length - 2), ParagraphStyle.BOLD)
        }
        return TypedParagraph(stripInline(line), ParagraphStyle.PLAIN)
    }

    fun stripInline(s: String): String {
        var t = linkRegex.replace(s) { it.groupValues[1] }
        t = t.replace("**", "").replace("__", "").replace("`", "")
        return t
    }

    fun paragraphsFromPage(page: Page): List<TypedParagraph> =
        page.typedParagraphs.map {
            TypedParagraph(it.text, if (it.style == ParagraphStyle.BASIC) ParagraphStyle.PLAIN else it.style)
        }

    fun toMarkdown(page: Page): String = toMarkdown(paragraphsFromPage(page))

    fun toMarkdown(paragraphs: List<TypedParagraph>): String {
        val lines = paragraphs.map { p ->
            when (p.style) {
                ParagraphStyle.HEADING -> "# ${p.text}"
                ParagraphStyle.BOLD -> "## ${p.text}"
                ParagraphStyle.BULLET -> "- ${p.text}"
                ParagraphStyle.BULLET2 -> "  - ${p.text}"
                ParagraphStyle.CHECKBOX -> "- [ ] ${p.text}"
                ParagraphStyle.CHECKBOX_CHECKED -> "- [x] ${p.text}"
                ParagraphStyle.BASIC, ParagraphStyle.PLAIN -> p.text
            }
        }.toMutableList()
        while (lines.isNotEmpty() && lines.last().isEmpty()) {
            lines.removeAt(lines.lastIndex)
        }
        return lines.joinToString("\n")
    }
}
