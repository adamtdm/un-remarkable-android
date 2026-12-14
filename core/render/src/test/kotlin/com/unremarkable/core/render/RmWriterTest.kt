package com.unremarkable.core.render

import kotlin.test.assertNotNull
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class RmWriterTest {

    private val author: UUID = UUID.fromString("12345678-1234-5678-9ABC-DEF012345678")

    private val styled: List<TypedParagraph> = listOf(
        TypedParagraph("Weekly review", ParagraphStyle.HEADING),
        TypedParagraph("Tasks", ParagraphStyle.BOLD),
        TypedParagraph("Send budget", ParagraphStyle.CHECKBOX),
        TypedParagraph("Book room", ParagraphStyle.CHECKBOX_CHECKED),
        TypedParagraph("Point", ParagraphStyle.BULLET),
        TypedParagraph("Sub point", ParagraphStyle.BULLET2),
        TypedParagraph("Body text", ParagraphStyle.PLAIN)
    )

    private fun readFixture(path: String): ByteArray {
        val stream = javaClass.classLoader.getResourceAsStream("fixtures/$path")
            ?: error("Missing test fixture: fixtures/$path")
        return stream.use { it.readBytes() }
    }

    private fun hexDiff(a: ByteArray, b: ByteArray): String {
        val minLen = minOf(a.size, b.size)
        val i = (0 until minLen).firstOrNull { a[it] != b[it] } ?: minLen
        fun sliceHex(v: ByteArray): String {
            val start = (i - 8).coerceAtLeast(0)
            val end = (i + 16).coerceAtMost(v.size)
            return (start until end).joinToString(" ") { "%02x".format(v[it].toInt() and 0xFF) }
        }
        return "sizes ${a.size}/${b.size}, first diff at $i\nours: ${sliceHex(a)}\nref:  ${sliceHex(b)}"
    }

    @Test
    fun `plain empty and unicode pages are byte-identical to rmscene fixtures`() {
        val cases = listOf(
            "plain" to "Hello world\nSecond line",
            "empty" to "",
            "unicode" to "Café ✓ – naïve 日本"
        )
        for ((name, text) in cases) {
            val ours = RmWriter.page(text = text, author = author)
            val ref = readFixture("writer/$name.rm")
            assertArrayEquals(ref, ours, "Mismatch for $name:\n${hexDiff(ours, ref)}")
        }
    }

    @Test
    fun `styled paragraphs page is byte-identical to rmscene fixture`() {
        val ours = RmWriter.page(paragraphs = styled, author = author)
        val ref = readFixture("writer/styled.rm")
        assertArrayEquals(ref, ours, "Mismatch for styled:\n${hexDiff(ours, ref)}")
    }

    @Test
    fun `styled page round-trips through RmBinaryParser`() {
        val bytes = RmWriter.page(paragraphs = styled)
        val page = assertNotNull(RmBinaryParser.parse(bytes))
        assertEquals(styled.map { it.text }, page.typedParagraphs.map { it.text })
        assertEquals(styled.map { it.style }, page.typedParagraphs.map { it.style })
    }

    @Test
    fun `markdown converts to styled multi-page paragraphs and round-trips`() {
        val md = """
            # Plan
            Intro with **bold** and a [link](https://x.y).

            ## Tasks
            - [ ] Send budget
            - [x] Book room
            - Point
              - Sub point
            ---
            **Notes**
            1. First
        """.trimIndent()

        val pages = TypedTextMarkdown.pagesFromMarkdown(md)
        assertEquals(2, pages.size)
        assertEquals(
            listOf(
                ParagraphStyle.HEADING,
                ParagraphStyle.PLAIN,
                ParagraphStyle.PLAIN,
                ParagraphStyle.BOLD,
                ParagraphStyle.CHECKBOX,
                ParagraphStyle.CHECKBOX_CHECKED,
                ParagraphStyle.BULLET,
                ParagraphStyle.BULLET2
            ),
            pages[0].map { it.style }
        )
        assertEquals("Intro with bold and a link.", pages[0][1].text)
        assertEquals("Send budget", pages[0][4].text)
        assertEquals(listOf("Notes", "1. First"), pages[1].map { it.text })
        assertEquals(ParagraphStyle.BOLD, pages[1][0].style)

        // Round-trip page 0 through RmWriter -> RmBinaryParser -> toMarkdown -> pagesFromMarkdown
        val written = RmWriter.page(paragraphs = pages[0])
        val parsed = assertNotNull(RmBinaryParser.parse(written))
        val backToMd = TypedTextMarkdown.toMarkdown(parsed)
        val reparsed = TypedTextMarkdown.pagesFromMarkdown(backToMd)
        assertEquals(1, reparsed.size)
        assertEquals(pages[0], reparsed[0])
    }

    @Test
    fun `replacingText keeps handwriting strokes intact`() {
        val original = readFixture("Normal_A_stroke_2_layers.rm")
        val before = assertNotNull(RmBinaryParser.parse(original))
        val updated = RmWriter.replacingText(
            existing = original,
            paragraphs = listOf(
                TypedParagraph("Quick note", ParagraphStyle.BOLD),
                TypedParagraph("More", ParagraphStyle.PLAIN)
            )
        )
        val after = assertNotNull(RmBinaryParser.parse(updated))
        assertEquals(listOf("Quick note", "More"), after.typedParagraphs.map { it.text })
        assertEquals(before.layers.map { it.strokes.size }, after.layers.map { it.strokes.size })
        assertTrue(after.layers.sumOf { it.strokes.size } > 0)
    }

    @Test
    fun `appendingText preserves existing CRDT item IDs and stacks multiple appends`() {
        val original = RmWriter.page(
            paragraphs = listOf(
                TypedParagraph("Quick Notes", ParagraphStyle.HEADING),
                TypedParagraph("First", ParagraphStyle.PLAIN)
            ),
            author = author
        )
        val idsBefore = RmWriter.extractRootTextItemIds(original)
        assertEquals(1, idsBefore.size)

        val once = assertNotNull(
            RmWriter.appendingText(
                existing = original,
                paragraphs = listOf(
                    TypedParagraph("", ParagraphStyle.PLAIN),
                    TypedParagraph("16 Nov", ParagraphStyle.BOLD),
                    TypedParagraph("Call Rhys", ParagraphStyle.CHECKBOX)
                )
            )
        )
        val idsAfterOnce = RmWriter.extractRootTextItemIds(once)
        assertEquals(2, idsAfterOnce.size)
        assertEquals(idsBefore, idsAfterOnce.take(idsBefore.size), "Existing CRDT item IDs must remain unchanged")

        val pageOnce = assertNotNull(RmBinaryParser.parse(once))
        assertEquals(
            listOf("Quick Notes", "First", "", "16 Nov", "Call Rhys"),
            pageOnce.typedParagraphs.map { it.text }
        )
        assertEquals(
            listOf(
                ParagraphStyle.HEADING,
                ParagraphStyle.PLAIN,
                ParagraphStyle.PLAIN,
                ParagraphStyle.BOLD,
                ParagraphStyle.CHECKBOX
            ),
            pageOnce.typedParagraphs.map { it.style }
        )

        // Append again on top of an already-appended page
        val twice = assertNotNull(
            RmWriter.appendingText(
                existing = once,
                paragraphs = listOf(TypedParagraph("Second", ParagraphStyle.BULLET))
            )
        )
        val idsAfterTwice = RmWriter.extractRootTextItemIds(twice)
        assertEquals(3, idsAfterTwice.size)
        assertEquals(idsAfterOnce, idsAfterTwice.take(idsAfterOnce.size), "Earlier CRDT item IDs must stay stable on repeated append")

        val pageTwice = assertNotNull(RmBinaryParser.parse(twice))
        assertEquals(listOf("Call Rhys", "Second"), pageTwice.typedParagraphs.map { it.text }.takeLast(2))
        assertEquals(ParagraphStyle.BULLET, pageTwice.typedParagraphs.last().style)
    }

    @Test
    fun `appendingText on tablet-written fixtures preserves text item IDs paragraphs and stroke positions`() {
        val fixtures = listOf(
            "Bold_Heading_Bullet_Normal.rm",
            "Normal_A_stroke_2_layers.rm",
            "test-crdt-ordering.rm",
            "Normal_AB.rm"
        )
        for (name in fixtures) {
            val data = readFixture(name)
            val before = assertNotNull(RmBinaryParser.parse(data), "Failed to parse $name")
            val idsBefore = RmWriter.extractRootTextItemIds(data)
            val out = RmWriter.appendingText(data, listOf(TypedParagraph("Added", ParagraphStyle.PLAIN)))
            if (out == null) {
                assertTrue(before.typedParagraphs.isEmpty(), "$name has text but append failed")
                continue
            }
            val idsAfter = RmWriter.extractRootTextItemIds(out)
            assertEquals(idsBefore.size + 1, idsAfter.size, "$name should add exactly 1 CRDT item")
            assertEquals(idsBefore, idsAfter.take(idsBefore.size), "$name must keep existing CRDT item IDs")

            val after = assertNotNull(RmBinaryParser.parse(out), "Failed to parse appended $name")
            assertEquals(
                before.typedParagraphs,
                after.typedParagraphs.take(before.typedParagraphs.size),
                "$name existing paragraphs changed"
            )
            assertEquals("Added", after.typedParagraphs.last().text, "$name missing appended paragraph")
        assertEquals(
            before.layers.map { l -> l.strokes.map { it.points.firstOrNull()?.y } },
            after.layers.map { l -> l.strokes.map { it.points.firstOrNull()?.y } },
            "$name stroke anchor Y positions shifted"
        )
        }
    }

    @Test
    fun `tickCheckbox patches only the target marker in place preserving CRDT IDs and never reopening`() {
        val pageBytes = RmWriter.page(
            paragraphs = listOf(
                TypedParagraph("[ ] First task", ParagraphStyle.PLAIN),
                TypedParagraph("[x] Done task", ParagraphStyle.PLAIN),
                TypedParagraph("Styled checkbox task", ParagraphStyle.CHECKBOX),
                TypedParagraph("Unrelated line", ParagraphStyle.PLAIN)
            ),
            author = author
        )
        val idsBefore = RmWriter.extractRootTextItemIds(pageBytes)

        // 1. Plain [ ] -> [x]: identical byte length and identical CRDT item IDs
        val tickedPlain = assertNotNull(RmWriter.tickCheckbox(pageBytes) { it.equals("first task", ignoreCase = true) })
        assertEquals(pageBytes.size, tickedPlain.size)
        assertEquals(idsBefore, RmWriter.extractRootTextItemIds(tickedPlain))
        val parsedPlain = assertNotNull(RmBinaryParser.parse(tickedPlain))
        assertEquals("[x] First task", parsedPlain.typedParagraphs[0].text)
        assertEquals("Unrelated line", parsedPlain.typedParagraphs[3].text)

        // 2. ParagraphStyle.CHECKBOX -> CHECKBOX_CHECKED: identical byte length and identical CRDT item IDs
        val tickedStyled = assertNotNull(RmWriter.tickCheckbox(tickedPlain) { it.equals("styled checkbox task", ignoreCase = true) })
        assertEquals(pageBytes.size, tickedStyled.size)
        assertEquals(idsBefore, RmWriter.extractRootTextItemIds(tickedStyled))
        val parsedStyled = assertNotNull(RmBinaryParser.parse(tickedStyled))
        assertEquals(ParagraphStyle.CHECKBOX_CHECKED, parsedStyled.typedParagraphs[2].style)

        // 3. Never reopens already checked items
        assertTrue(RmWriter.tickCheckbox(tickedStyled) { it.equals("done task", ignoreCase = true) } == null)
        assertTrue(RmWriter.tickCheckbox(tickedStyled) { it.equals("first task", ignoreCase = true) } == null)
        assertTrue(RmWriter.tickCheckbox(tickedStyled) { it.equals("styled checkbox task", ignoreCase = true) } == null)
    }
}
