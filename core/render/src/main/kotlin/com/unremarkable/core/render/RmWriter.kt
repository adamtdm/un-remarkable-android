package com.unremarkable.core.render

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import com.unremarkable.core.render.RmBinaryParser.SeqItem
import java.util.UUID

/**
 * Writes reMarkable v6 `.rm` page files containing typed text.
 *
 * Byte-identical to `rmscene`'s `simple_text_document` (extended with paragraph styles:
 * heading, bold, bullet, bullet2, checkbox, checkboxChecked, plain) for the same author UUID.
 * Also supports replacing typed text while preserving handwriting strokes, and CRDT-safe
 * appending that keeps every existing text item's bytes and ID intact so anchored handwriting stays put.
 */
object RmWriter {

    private val HEADER_V6: ByteArray =
        "reMarkable .lines file, version=6          ".toByteArray(StandardCharsets.US_ASCII)

    /** One page of plain typed text. Lines are separated by `"\n"`. */
    fun page(text: String, author: UUID = UUID.randomUUID()): ByteArray {
        val paragraphs = text.split("\n").map { TypedParagraph(it, ParagraphStyle.PLAIN) }
        return page(paragraphs = paragraphs, author = author, styleEveryParagraph = false)
    }

    /** One page of styled paragraphs. */
    fun page(paragraphs: List<TypedParagraph>, author: UUID = UUID.randomUUID()): ByteArray {
        return page(paragraphs = paragraphs, author = author, styleEveryParagraph = true)
    }

    internal fun page(
        paragraphs: List<TypedParagraph>,
        author: UUID,
        styleEveryParagraph: Boolean
    ): ByteArray {
        val normalized = if (paragraphs.isEmpty()) listOf(TypedParagraph("")) else paragraphs
        val text = normalized.joinToString("\n") { it.text }
        val scalarCount = text.codePointCount(0, text.length)

        val w = TaggedWriter()
        w.bytes(HEADER_V6)

        // Author IDs (0x09)
        w.block(type = 0x09, min = 1, current = 1) { b ->
            b.varuint(1L)
            b.subblock(0) { s ->
                val le = uuidBytesLE(author)
                s.varuint(le.size.toLong())
                s.bytes(le)
                s.u16(1)
            }
        }
        // Migration info (0x00)
        w.block(type = 0x00, min = 1, current = 1) { b ->
            b.id(1, 1, 1L)
            b.bool(2, true)
            b.bool(3, false)
        }
        // Page info (0x0A)
        w.block(type = 0x0A, min = 0, current = 1) { b ->
            b.int(1, 1)
            b.int(2, 0)
            b.int(3, scalarCount + 1)
            b.int(4, text.count { it == '\n' } + 1)
            b.int(5, 0)
        }
        // Scene tree (0x01): layer node (0,11) under root group (0,1)
        w.block(type = 0x01, min = 1, current = 1) { b ->
            b.id(1, 0, 11L)
            b.id(2, 0, 0L)
            b.bool(3, true)
            b.subblock(4) { s -> s.id(1, 0, 1L) }
        }
        // Root text (0x07)
        rootTextBlock(w, normalized, text, styleEveryParagraph)
        // Tree nodes (0x02): root group and "Layer 1"
        w.block(type = 0x02, min = 1, current = 2) { b ->
            b.id(1, 0, 1L)
            b.lwwString(2, 0, 0L, "")
            b.lwwBool(3, 0, 0L, true)
        }
        w.block(type = 0x02, min = 1, current = 2) { b ->
            b.id(1, 0, 11L)
            b.lwwString(2, 0, 12L, "Layer 1")
            b.lwwBool(3, 0, 0L, true)
        }
        // Scene group item (0x04): puts the layer in the root group
        w.block(type = 0x04, min = 1, current = 1) { b ->
            b.id(1, 0, 1L)
            b.id(2, 0, 13L)
            b.id(3, 0, 0L)
            b.id(4, 0, 0L)
            b.int(5, 0)
            b.subblock(6) { s ->
                s.u8(0x02)
                s.id(2, 0, 11L)
            }
        }
        return w.toByteArray()
    }

    private fun rootTextBlock(
        w: TaggedWriter,
        paragraphs: List<TypedParagraph>,
        text: String,
        styleEveryParagraph: Boolean
    ) {
        w.block(type = 0x07, min = 1, current = 1) { b ->
            b.id(1, 0, 0L)
            b.subblock(2) { s2 ->
                s2.subblock(1) { s21 ->
                    s21.subblock(1) { s211 ->
                        s211.varuint(1L)
                        s211.subblock(0) { item ->
                            item.id(2, 1, 16L)
                            item.id(3, 0, 0L)
                            item.id(4, 0, 0L)
                            item.int(5, 0)
                            if (text.isNotEmpty()) {
                                item.string(6, text)
                            }
                        }
                    }
                }
                // Paragraph styles keyed by the ID of the newline that starts each paragraph
                val styles = mutableListOf<Triple<Int, Long, ParagraphStyle>>()
                styles.add(Triple(0, 0L, paragraphs[0].style))
                var offset = 0L
                paragraphs.forEachIndexed { i, p ->
                    if (i > 0 && styleEveryParagraph) {
                        styles.add(Triple(1, 16L + offset - 1L, p.style))
                    }
                    offset += p.text.codePointCount(0, p.text.length).toLong() + 1L
                }
                s2.subblock(2) { s22 ->
                    s22.subblock(1) { s221 ->
                        s221.varuint(styles.size.toLong())
                        for ((part1, part2, style) in styles) {
                            s221.crdtId(part1, part2)
                            s221.id(1, 1, 15L)
                            s221.subblock(2) { st ->
                                st.u8(17)
                                st.u8(style.code)
                            }
                        }
                    }
                }
            }
            b.subblock(3) { pos ->
                pos.f64(-468.0)
                pos.f64(234.0)
            }
            b.float(4, 936f)
        }
    }

    /**
     * Replaces the typed text of an existing v6 `.rm` page, keeping its handwriting strokes
     * and all other blocks intact. Refuse unsupported or truncated pages.
     */
    fun replacingText(existing: ByteArray, paragraphs: List<TypedParagraph>): ByteArray {
        require(hasV6Header(existing)) { "Only v6 pages can be edited" }
        val normalized = if (paragraphs.isEmpty()) listOf(TypedParagraph("")) else paragraphs
        val text = normalized.joinToString("\n") { it.text }
        val newRoot = TaggedWriter()
        rootTextBlock(newRoot, normalized, text, styleEveryParagraph = true)
        val newRootBytes = newRoot.toByteArray()

        val out = ByteArrayOutputStream(existing.size + newRootBytes.size)
        out.write(HEADER_V6)
        var pos = HEADER_V6.size
        var replaced = false
        while (pos + 8 <= existing.size) {
            val len = readU32LE(existing, pos)
            if (len < 0 || pos + 8L + len > existing.size) break
            val type = existing[pos + 7].toInt() and 0xFF
            val end = pos + 8 + len
            if (type == 0x07) {
                out.write(newRootBytes)
                replaced = true
            } else {
                out.write(existing, pos, end - pos)
            }
            pos = end
        }
        require(pos == existing.size) { "Truncated notebook page" }
        if (!replaced) {
            out.write(newRootBytes)
        }
        return out.toByteArray()
    }

    /**
     * Appends paragraphs after the last character of a page's typed text in CRDT order:
     * every existing text item keeps its exact bytes and CRDT ID (so handwriting anchored
     * to existing text stays put) and a single new CRDT item + style entries are added.
     *
     * Returns `null` for unsupported or malformed pages. Adds a text block on ink-only pages.
     */
    fun appendingText(existing: ByteArray, paragraphs: List<TypedParagraph>): ByteArray? =
        editText(existing, paragraphs, null)

    /**
     * Ticks the first matching unchecked task in place without altering any CRDT item IDs,
     * byte lengths, handwriting strokes, or unrelated lines:
     * - For plain `[ ] <text>` lines: flips the single ASCII space byte inside `[ ]` to `'x'`.
     * - For `ParagraphStyle.CHECKBOX` paragraphs: flips the single style byte from `6` (`CHECKBOX`)
     *   to `7` (`CHECKBOX_CHECKED`).
     * Never reopens already-checked `[x]` or `CHECKBOX_CHECKED` items.
     */
    fun tickCheckbox(existing: ByteArray, matches: (String) -> Boolean): ByteArray? =
        editText(existing, emptyList(), matches)

    private val unchecked = Regex("""^(\s*(?:[-*+•]\s+)?)\[ ]\s+(.+)$""")

    private fun editText(
        existing: ByteArray,
        paragraphs: List<TypedParagraph>,
        matches: ((String) -> Boolean)?
    ): ByteArray? {
        if (paragraphs.isEmpty() && matches == null) return existing
        if (!hasV6Header(existing)) return null

        // Find the RootText (0x07) block
        var pos = HEADER_V6.size
        var foundStart = -1
        var foundPayloadStart = -1
        var foundPayloadEnd = -1
        while (pos + 8 <= existing.size) {
            val len = readU32LE(existing, pos)
            if (len < 0 || pos + 8L + len > existing.size) return null
            val end = pos + 8 + len
            if ((existing[pos + 7].toInt() and 0xFF) == 0x07) {
                foundStart = pos
                foundPayloadStart = pos + 8
                foundPayloadEnd = end
            }
            pos = end
        }
        if (pos != existing.size) return null
        if (foundStart < 0) return if (matches == null) replacingText(existing, paragraphs) else null

        return try {
            val r = Cursor(existing, foundPayloadStart)

            // id(1)
            val idStart = r.pos
            r.expectTag(1, 0xF)
            r.crdtId()
            val idBytes = existing.copyOfRange(idStart, r.pos)

            // subblock 2 { subblock 1 { subblock 1 { count, items... } }, [subblock 2 { subblock 1 { count, styles... } }] }
            val sub2End = r.subblock(2)
            val sub21End = r.subblock(1)
            val sub211End = r.subblock(1)
            val itemCount = r.varuint()
            val itemsStart = r.pos
            val items = ArrayList<SeqItem<Any>>(itemCount.toInt().coerceIn(0, 10_000))
            for (i in 0L until itemCount) {
                val itemEnd = r.subblock(0)
                r.expectTag(2, 0xF); val id = r.crdtId()
                r.expectTag(3, 0xF); val left = r.crdtId()
                r.expectTag(4, 0xF); val right = r.crdtId()
                r.expectTag(5, 0x4); val del = r.u32()
                var textValue: Any = ""
                var textOffset = -1
                if (r.pos < itemEnd) {
                    val peek = r.peekTag()
                    if (peek != null && peek.first == 6 && peek.second == 0xC) {
                        val strEnd = r.subblock(6)
                        val n = r.varuint().toInt()
                        r.pos += 1 // isAscii flag
                        require(n >= 0 && n <= strEnd - r.pos && strEnd <= itemEnd)
                        textOffset = r.pos
                        textValue = if (n == 0 && strEnd > r.pos) 0 else existing.decodeToString(r.pos, r.pos + n, true)
                    }
                }
                require(itemEnd <= sub211End && del >= 0)
                r.pos = itemEnd
                items.add(SeqItem(id, left, right, del, textValue, textOffset))
            }
            require(r.pos == sub211End && sub211End == sub21End && sub21End <= sub2End)
            val expanded = RmBinaryParser.expandTextItems(items, strict = true)
            val order = RmBinaryParser.toposortIds(expanded, strict = true)
            val itemsBlob = existing.copyOfRange(itemsStart, sub211End)
            r.pos = sub21End

            var styleCount = 0L
            var stylesBlob = ByteArray(0)
            val styleInfoByCharId = HashMap<RmBinaryParser.CrdtId, Pair<Int, Int>>()
            if (r.pos < sub2End) {
                val peek = r.peekTag()
                if (peek != null && peek.first == 2 && peek.second == 0xC) {
                    val sub22End = r.subblock(2)
                    val sub221End = r.subblock(1)
                    styleCount = r.varuint()
                    val stylesStart = r.pos
                    if (matches != null) {
                        for (sIdx in 0L until styleCount) {
                            if (r.pos >= sub221End) break
                            val charId = r.crdtId()
                            r.expectTag(1, 0xF)
                            r.crdtId() // timestamp
                            val fmtEnd = r.subblock(2)
                            if (r.pos + 2 <= fmtEnd) {
                                r.pos += 1 // 17 marker
                                val styleOffset = r.pos
                                val styleCode = existing[styleOffset].toInt() and 0xFF
                                styleInfoByCharId[charId] = styleCode to styleOffset
                            }
                            r.pos = fmtEnd
                        }
                    }
                    stylesBlob = existing.copyOfRange(stylesStart, sub221End)
                    r.pos = sub22End
                }
            }
            require(r.pos == sub2End && sub2End <= foundPayloadEnd)

            if (matches != null) {
                val byId = expanded.associateBy { it.itemId }
                val line = StringBuilder()
                val offsets = mutableListOf<Int>()
                var currentParaStartId = RmBinaryParser.CrdtId.END

                fun tryTickCurrentLine(): ByteArray? {
                    val styleInfo = styleInfoByCharId[currentParaStartId]
                    val styleCode = styleInfo?.first ?: ParagraphStyle.PLAIN.code
                    if (styleCode == ParagraphStyle.CHECKBOX.code) {
                        if (matches(line.toString())) {
                            val styleOffset = styleInfo!!.second
                            require((existing[styleOffset].toInt() and 0xFF) == ParagraphStyle.CHECKBOX.code)
                            return existing.copyOf().also { it[styleOffset] = ParagraphStyle.CHECKBOX_CHECKED.code.toByte() }
                        }
                        return null
                    }
                    if (styleCode == ParagraphStyle.CHECKBOX_CHECKED.code) {
                        // Never reopen an already-checked paragraph
                        return null
                    }
                    val match = unchecked.matchEntire(line)
                    if (match != null && matches(match.groupValues[2])) {
                        val offset = offsets[match.groupValues[1].length + 1]
                        require(existing[offset] == ' '.code.toByte())
                        return existing.copyOf().also { it[offset] = 'x'.code.toByte() }
                    }
                    return null
                }

                for (id in order) {
                    val item = byId[id] ?: continue
                    if (item.deletedLength > 0 || item.value !is String) continue
                    if (item.value == "\n") {
                        tryTickCurrentLine()?.let { return it }
                        line.clear()
                        offsets.clear()
                        currentParaStartId = item.itemId
                    } else {
                        line.append(item.value)
                        repeat((item.value as String).length) { offsets.add(item.textOffset) }
                    }
                }
                return tryTickCurrentLine()
            }

            val remainder = existing.copyOfRange(sub2End, foundPayloadEnd)

            // Find the last character in document order; allocate new IDs strictly above all existing counters
            val last = order.lastOrNull() ?: RmBinaryParser.CrdtId.END
            val maxCounter = maxOf(
                items.maxOfOrNull { it.itemId.part2 } ?: 0L,
                order.maxOfOrNull { it.part2 } ?: 0L
            ) + 1L
            val author = 1
            val base = maxCounter + 10L
            val appendedText = "\n" + paragraphs.joinToString("\n") { it.text }
            val stampBase = base + appendedText.codePointCount(0, appendedText.length).toLong() + 10L

            val newStyles = ArrayList<Triple<Long, ParagraphStyle, Long>>(paragraphs.size)
            var offset = 0L
            paragraphs.forEachIndexed { idx, p ->
                newStyles.add(Triple(base + offset, p.style, stampBase + idx.toLong()))
                offset += p.text.codePointCount(0, p.text.length).toLong() + 1L
            }

            val w = TaggedWriter()
            w.bytes(idBytes)
            w.subblock(2) { s2 ->
                s2.subblock(1) { s21 ->
                    s21.subblock(1) { s211 ->
                        s211.varuint(itemCount + 1L)
                        s211.bytes(itemsBlob)
                        s211.subblock(0) { item ->
                            item.id(2, author, base)
                            item.id(3, last.part1.coerceIn(0, 255), last.part2)
                            item.id(4, 0, 0L)
                            item.int(5, 0)
                            item.string(6, appendedText)
                        }
                    }
                }
                s2.subblock(2) { s22 ->
                    s22.subblock(1) { s221 ->
                        s221.varuint(styleCount + newStyles.size.toLong())
                        s221.bytes(stylesBlob)
                        for ((charCounter, style, stamp) in newStyles) {
                            s221.crdtId(author, charCounter)
                            s221.id(1, author, stamp)
                            s221.subblock(2) { st ->
                                st.u8(17)
                                st.u8(style.code)
                            }
                        }
                    }
                }
            }
            w.bytes(remainder)

            val newPayload = w.toByteArray()
            val out = ByteArrayOutputStream(existing.size + newPayload.size)
            out.write(existing, 0, foundStart)
            out.write(u32LEBytes(newPayload.size))
            out.write(existing, foundStart + 4, 4) // unknown, minVersion, currentVersion, blockType
            out.write(newPayload)
            out.write(existing, foundPayloadEnd, existing.size - foundPayloadEnd)
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Extracts raw CRDT sequence item IDs from the RootText block (useful for verifying
     * ID stability across [appendingText] operations).
     */
    internal fun extractRootTextItemIds(bytes: ByteArray): List<RmBinaryParser.CrdtId> {
        if (!hasV6Header(bytes)) return emptyList()
        var pos = HEADER_V6.size
        var payloadStart = -1
        var payloadEnd = -1
        while (pos + 8 <= bytes.size) {
            val len = readU32LE(bytes, pos)
            if (len < 0 || pos + 8L + len > bytes.size) return emptyList()
            val end = pos + 8 + len
            if ((bytes[pos + 7].toInt() and 0xFF) == 0x07) {
                payloadStart = pos + 8
                payloadEnd = end
            }
            pos = end
        }
        if (payloadStart < 0 || payloadEnd < payloadStart) return emptyList()
        return try {
            val r = Cursor(bytes, payloadStart)
            r.expectTag(1, 0xF)
            r.crdtId()
            r.subblock(2)
            r.subblock(1)
            r.subblock(1)
            val count = r.varuint()
            val ids = ArrayList<RmBinaryParser.CrdtId>(count.toInt().coerceIn(0, 10_000))
            for (i in 0L until count) {
                val itemEnd = r.subblock(0)
                r.expectTag(2, 0xF)
                ids.add(r.crdtId())
                r.pos = itemEnd
            }
            ids
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun uuidBytesLE(uuid: UUID): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        buf.putLong(uuid.mostSignificantBits)
        buf.putLong(uuid.leastSignificantBits)
        val b = buf.array()
        return byteArrayOf(
            b[3], b[2], b[1], b[0],
            b[5], b[4],
            b[7], b[6],
            b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]
        )
    }

    private fun hasV6Header(bytes: ByteArray): Boolean {
        if (bytes.size <= HEADER_V6.size) return false
        for (i in HEADER_V6.indices) {
            if (bytes[i] != HEADER_V6[i]) return false
        }
        return true
    }

    private fun readU32LE(b: ByteArray, p: Int): Int {
        return (b[p].toInt() and 0xFF) or
            ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or
            ((b[p + 3].toInt() and 0xFF) shl 24)
    }

    private fun u32LEBytes(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 24) and 0xFF).toByte()
    )

    private class Cursor(private val bytes: ByteArray, var pos: Int) {
        class MalformedException : RuntimeException()

        fun varuint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                if (pos >= bytes.size) throw MalformedException()
                val b = bytes[pos++].toInt() and 0xFF
                v = v or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return v
                shift += 7
                if (shift > 63) throw MalformedException()
            }
        }

        fun u32(): Int {
            if (pos + 4 > bytes.size) throw MalformedException()
            val v = readU32LE(bytes, pos)
            pos += 4
            return v
        }

        fun peekTag(): Pair<Int, Int>? {
            val saved = pos
            return try {
                val t = varuint()
                ((t ushr 4).toInt()) to ((t and 0xFL).toInt())
            } catch (_: Exception) {
                null
            } finally {
                pos = saved
            }
        }

        fun expectTag(index: Int, type: Int) {
            val t = varuint()
            if ((t ushr 4).toInt() != index || (t and 0xFL).toInt() != type) {
                throw MalformedException()
            }
        }

        fun crdtId(): RmBinaryParser.CrdtId {
            if (pos >= bytes.size) throw MalformedException()
            val p1 = bytes[pos++].toInt() and 0xFF
            return RmBinaryParser.CrdtId(p1, varuint())
        }

        fun subblock(index: Int): Int {
            expectTag(index, 0xC)
            val len = u32()
            if (len < 0 || pos + len > bytes.size) throw MalformedException()
            return pos + len
        }
    }

    /** rmscene's TaggedBlockWriter: tagged values, length-prefixed blocks and subblocks. */
    private class TaggedWriter {
        private val out = ByteArrayOutputStream(256)

        fun toByteArray(): ByteArray = out.toByteArray()

        fun bytes(b: ByteArray) {
            out.write(b)
        }

        fun u8(v: Int) {
            out.write(v and 0xFF)
        }

        fun u16(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }

        fun u32(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }

        fun f32(v: Float) {
            u32(java.lang.Float.floatToRawIntBits(v))
        }

        fun f64(v: Double) {
            val bits = java.lang.Double.doubleToRawLongBits(v)
            u32((bits and 0xFFFFFFFFL).toInt())
            u32(((bits ushr 32) and 0xFFFFFFFFL).toInt())
        }

        fun varuint(value: Long) {
            var v = value
            while (true) {
                var byte = (v and 0x7FL).toInt()
                v = v ushr 7
                if (v != 0L) byte = byte or 0x80
                out.write(byte)
                if (v == 0L) break
            }
        }

        fun tag(index: Int, type: Int) {
            varuint((index.toLong() shl 4) or (type.toLong() and 0xFL))
        }

        fun crdtId(part1: Int, part2: Long) {
            u8(part1)
            varuint(part2)
        }

        fun id(index: Int, part1: Int, part2: Long) {
            tag(index, 0xF)
            crdtId(part1, part2)
        }

        fun bool(index: Int, v: Boolean) {
            tag(index, 0x1)
            u8(if (v) 1 else 0)
        }

        fun int(index: Int, v: Int) {
            tag(index, 0x4)
            u32(v)
        }

        fun float(index: Int, v: Float) {
            tag(index, 0x4)
            f32(v)
        }

        fun string(index: Int, s: String) {
            subblock(index) { w ->
                val b = s.toByteArray(StandardCharsets.UTF_8)
                w.varuint(b.size.toLong())
                w.u8(1) // "is ascii" flag; rmscene always writes 1
                w.bytes(b)
            }
        }

        fun lwwString(index: Int, tsPart1: Int, tsPart2: Long, s: String) {
            subblock(index) { w ->
                w.id(1, tsPart1, tsPart2)
                w.string(2, s)
            }
        }

        fun lwwBool(index: Int, tsPart1: Int, tsPart2: Long, v: Boolean) {
            subblock(index) { w ->
                w.id(1, tsPart1, tsPart2)
                w.bool(2, v)
            }
        }

        fun subblock(index: Int, body: (TaggedWriter) -> Unit) {
            val inner = TaggedWriter()
            body(inner)
            val data = inner.toByteArray()
            tag(index, 0xC)
            u32(data.size)
            bytes(data)
        }

        fun block(type: Int, min: Int, current: Int, body: (TaggedWriter) -> Unit) {
            val inner = TaggedWriter()
            body(inner)
            val data = inner.toByteArray()
            u32(data.size)
            u8(0)
            u8(min)
            u8(current)
            u8(type)
            bytes(data)
        }
    }
}
