package com.unremarkable.core.render

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class RmBinaryParserTest {

    @Test
    fun `v3 and v5 use different stroke headers and top left coordinates`() {
        for (version in listOf(3, 5)) checkLegacy(version)
    }

    private fun checkLegacy(version: Int) {
        val out = ByteArrayOutputStream()
        out.write("reMarkable .lines file, version=$version          ".toByteArray(StandardCharsets.US_ASCII))

        val body = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
        body.putInt(1) // 1 layer
        body.putInt(1) // 1 stroke
        body.putInt(17) // FINELINER_2
        body.putInt(6) // BLUE
        body.putInt(0) // unk1
        body.putFloat(2.0f) // width
        if (version == 5) body.putInt(123) // unk2
        body.putInt(2) // 2 points
        // Point 1
        body.putFloat(120f); body.putFloat(240f); body.putFloat(1f); body.putFloat(0f); body.putFloat(2f); body.putFloat(0.8f)
        // Point 2
        body.putFloat(300f); body.putFloat(420f); body.putFloat(1f); body.putFloat(0f); body.putFloat(2f); body.putFloat(1.5f)

        out.write(body.array(), 0, body.position())

        val page = RmBinaryParser.parse(out.toByteArray())
        assertNotNull(page)
        assertFalse(page!!.centerOriginX)
        assertEquals(1, page.layers.size)
        assertEquals(1, page.layers[0].strokes.size)
        val stroke = page.layers[0].strokes[0]
        assertEquals(ToolType.FINELINER, stroke.tool)
        assertEquals(PenColor.BLUE, stroke.color)
        assertEquals(2, stroke.points.size)
        assertEquals(120f, stroke.points[0].x, 0.01f)
        assertEquals(420f, stroke.points[1].y, 0.01f)
        assertEquals(1f, stroke.points[1].pressure)
        assertNull(RmBinaryParser.parse(out.toByteArray().copyOf(out.size() - 1)))
    }

    @Test
    fun `Mac scene fixtures retain layers and typed content`() {
        fun parse(name: String): Page {
            val bytes = javaClass.getResourceAsStream("/fixtures/$name.rm")!!.use { it.readBytes() }
            return requireNotNull(RmBinaryParser.parse(bytes)).also { assertTrue(it.hasContent, name) }
        }
        assertEquals(2, parse("Normal_A_stroke_2_layers").layers.size)
        assertTrue(parse("Normal_AB").typedParagraphs.joinToString("") { it.text }.contains("AB"))
        assertTrue(parse("With_SceneInfo_Block").centerOriginX)
    }

    @Test
    fun `parses v6 CRDT scene with stroke explicit RGBA and typed text`() {
        // Real v6 binary fixture generated from rmscene specification:
        // Contains SceneInfo (1620x2160), SceneTreeBlock, TreeNodeBlock, SceneLineItemBlock v2 with explicit BGRA, and RootTextBlock
        val out = ByteArrayOutputStream()
        out.write("reMarkable .lines file, version=6          ".toByteArray(StandardCharsets.US_ASCII))

        // 1. SceneInfo block (0x0D) with paper_size = 1620 x 2160
        val sceneInfoPayload = subblock(5, u32(1620) + u32(2160))
        out.write(mainBlock(0x0D, 1, sceneInfoPayload))

        // 2. SceneLineItemBlock (0x05, v2) under root (0, 1)
        val ptBytes = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
            putFloat(-200f); putFloat(400f); putShort(10); putShort(8); put(0); put(200.toByte())
            putFloat(250f); putFloat(550f); putShort(10); putShort(8); put(0); put(220.toByte())
        }.array()
        val lineBody = ByteArrayOutputStream().apply {
            write(0x03) // ITEM_TYPE line
            write(tag(1, 0x4)); write(u32(15)) // BALLPOINT_2
            write(tag(2, 0x4)); write(u32(9))  // HIGHLIGHT
            write(tag(3, 0x8)); write(f64(2.0)) // thickness_scale
            write(tag(4, 0x4)); write(f32(0f))  // starting_length
            write(subblock(5, ptBytes))
            write(crdtId(6, 0, 1)) // timestamp
            // Tag 8 explicit BGRA color: R=37, G=99, B=235, A=255 -> packed (255<<24)|(37<<16)|(99<<8)|235
            val packedBgra = (255 shl 24) or (37 shl 16) or (99 shl 8) or 235
            write(tag(8, 0x4)); write(u32(packedBgra))
        }.toByteArray()

        val lineBlockPayload =
            crdtId(1, 0, 1) + // parentId = root
            crdtId(2, 1, 10) + // itemId
            crdtId(3, 0, 0) + // leftId
            crdtId(4, 0, 0) + // rightId
            tag(5, 0x4) + u32(0) + // deletedLength = 0
            subblock(6, lineBody)
        out.write(mainBlock(0x05, 2, lineBlockPayload))

        // 3. RootTextBlock (0x07) with "# Agenda\nShip sync fix"
        val textStr = "Agenda\nShip sync fix".toByteArray(StandardCharsets.UTF_8)
        val strSub = varuint(textStr.size.toLong()) + byteArrayOf(1) + textStr
        val textItem0 = subblock(
            0,
            crdtId(2, 1, 16) + crdtId(3, 0, 0) + crdtId(4, 0, 0) + tag(5, 0x4) + u32(0) + subblock(6, strSub)
        )
        val textItemsSection = subblock(1, subblock(1, varuint(1) + textItem0))
        val fmtEntry = byteArrayOf(0) + varuint(0) + crdtId(1, 1, 15) + subblock(2, byteArrayOf(17, 2)) // HEADING (2)
        val formatsSection = subblock(2, subblock(1, varuint(1) + fmtEntry))
        val rootTextPayload =
            crdtId(1, 0, 0) +
            subblock(2, textItemsSection + formatsSection) +
            subblock(3, f64(-468.0) + f64(234.0)) +
            tag(4, 0x4) + f32(936f)
        out.write(mainBlock(0x07, 1, rootTextPayload))

        val page = RmBinaryParser.parse(out.toByteArray())
        assertNotNull(page)
        assertTrue(page!!.centerOriginX)
        assertEquals(1620, page.width)
        assertEquals(2160, page.height)
        assertEquals(1, page.layers.size)
        val stroke = page.layers[0].strokes[0]
        assertEquals(ToolType.BALLPOINT, stroke.tool)
        assertEquals(37, stroke.explicitColor?.r)
        assertEquals(99, stroke.explicitColor?.g)
        assertEquals(235, stroke.explicitColor?.b)
        assertEquals(-200f, stroke.points[0].x, 0.01f)
        assertEquals(2, page.typedParagraphs.size)
        assertEquals("Agenda", page.typedParagraphs[0].text)
        assertEquals(ParagraphStyle.HEADING, page.typedParagraphs[0].style)
        assertEquals("Ship sync fix", page.typedParagraphs[1].text)
    }

    @Test
    fun `v6 pasted image definitions resolve quads and tombstones across blocks`() {
        val imageId = ByteArray(16) { (it + 128).toByte() }
        val definition = imageId + subblock(1, byteArrayOf()) + crdtId(1, 0, 1) +
            subblock(2, rmString("photo.png"))
        val page = parseV6(
            imageItem(10, imageId, y = 2100f),
            imageItem(11, imageId, y = 6000f),
            mainBlock(15, 1, sceneItemHeader(11, deletedLength = 1)),
            imageItem(12, ByteArray(16), y = 9000f),
            mainBlock(14, 1, definition)
        )

        val image = page.pastedImages.single()
        assertEquals("photo.png", image.fileName)
        assertEquals(-20f, image.x)
        assertEquals(2100f, image.y)
        assertEquals(100f, image.width)
        assertEquals(200f, image.height)
        assertEquals(Page.DEFAULT_HEIGHT, page.height)
        assertEquals(2496, page.contentHeight)
    }

    @Test
    fun `v6 text highlights retain quote color and reading order and honor tombstones`() {
        val page = parseV6(
            glyphItem(10, "Second", 70.0),
            glyphItem(11, "  First quote  ", 5.0),
            glyphItem(12, "Removed", 1.0),
            mainBlock(3, 1, sceneItemHeader(12, deletedLength = 1)),
            glyphItem(13, "  ", 100.0)
        )

        assertEquals(listOf("First quote", "Second"), page.textHighlights.map { it.text })
        val first = page.textHighlights.first()
        assertEquals(10f, first.x)
        assertEquals(5f, first.y)
        assertEquals(Rgba(37, 99, 235, 1f), first.explicitColor)
        assertEquals(3, page.highlights.size)
        assertEquals(PenColor.fromValue(9), first.color)
    }

    @Test
    fun `oversized and corrupt v6 deleted lengths leave following text readable`() {
        val root = crdtId(1, 0, 0)
        val deleted = subblock(0, crdtId(2, 1, 100) + crdtId(3, 0, 0) + crdtId(4, 0, 0) +
            tag(5, 4) + u32(Int.MAX_VALUE))
        val corrupt = subblock(0, crdtId(2, 2, 1) + crdtId(3, 0, 0) + crdtId(4, 0, 0) +
            tag(5, 4) + u32(-1))
        val visible = subblock(0, crdtId(2, 3, 1) + crdtId(3, 0, 0) + crdtId(4, 0, 0) +
            tag(5, 4) + u32(0) + subblock(6, rmString("Still readable")))
        val text = root + subblock(2,
            subblock(1, subblock(1, varuint(3) + deleted + corrupt + visible)) +
                subblock(2, subblock(1, varuint(0)))
        ) + subblock(3, f64(-468.0) + f64(234.0)) + tag(4, 4) + f32(936f)

        val page = assertTimeout(
            java.time.Duration.ofSeconds(3),
            org.junit.jupiter.api.function.ThrowingSupplier { parseV6(mainBlock(7, 1, text)) }
        )
        assertEquals(listOf("Still readable"), page.typedParagraphs.map { it.text })
    }

    private fun parseV6(vararg blocks: ByteArray): Page {
        val bytes = ByteArrayOutputStream().apply {
            write("reMarkable .lines file, version=6          ".toByteArray(StandardCharsets.US_ASCII))
            for (block in blocks) write(block)
        }.toByteArray()
        return requireNotNull(RmBinaryParser.parse(bytes))
    }

    private fun sceneItemHeader(id: Long, deletedLength: Int = 0): ByteArray =
        crdtId(1, 0, 1) + crdtId(2, 1, id) + crdtId(3, 0, 0) + crdtId(4, 0, 0) +
            tag(5, 4) + u32(deletedLength)

    private fun imageItem(id: Long, imageId: ByteArray, y: Float): ByteArray {
        val ref = subblock(1, crdtId(1, 0, 1) + subblock(2, imageId))
        val corners = ByteArrayOutputStream().apply {
            write(varuint(16))
            for ((x, cornerY) in listOf(-20f to y, 80f to y, 80f to y + 200f, -20f to y + 200f)) {
                write(f32(x)); write(f32(cornerY)); write(f32(0f)); write(f32(0f))
            }
        }.toByteArray()
        val placement = byteArrayOf(4) + ref + crdtId(2, 0, 1) + subblock(3, corners)
        return mainBlock(15, 1, sceneItemHeader(id) + subblock(6, placement))
    }

    private fun glyphItem(id: Long, text: String, y: Double): ByteArray {
        val rect = f64(10.0) + f64(y) + f64(20.0) + f64(30.0)
        val glyph = byteArrayOf(1) + tag(4, 4) + u32(9) + subblock(5, rmString(text)) +
            subblock(6, varuint(1) + rect) + tag(10, 4) + u32(0xFF2563EB.toInt())
        return mainBlock(3, 1, sceneItemHeader(id) + subblock(6, glyph))
    }

    private fun rmString(text: String): ByteArray {
        val bytes = text.encodeToByteArray()
        return varuint(bytes.size.toLong()) + byteArrayOf(1) + bytes
    }

    private fun varuint(v: Long): ByteArray {
        val b = ByteArrayOutputStream()
        var cur = v
        while (true) {
            val chunk = (cur and 0x7F).toInt()
            cur = cur ushr 7
            if (cur != 0L) b.write(chunk or 0x80) else { b.write(chunk); break }
        }
        return b.toByteArray()
    }
    private fun tag(index: Int, type: Int): ByteArray = varuint(((index shl 4) or type).toLong())
    private fun u32(v: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun f32(v: Float): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array()
    private fun f64(v: Double): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(v).array()
    private fun crdtId(index: Int, p1: Int, p2: Long): ByteArray =
        tag(index, 0xF) + byteArrayOf(p1.toByte()) + varuint(p2)
    private fun subblock(index: Int, payload: ByteArray): ByteArray =
        tag(index, 0xC) + u32(payload.size) + payload
    private fun mainBlock(type: Int, curVer: Int, payload: ByteArray): ByteArray =
        u32(payload.size) + byteArrayOf(0, 1, curVer.toByte(), type.toByte()) + payload

}
