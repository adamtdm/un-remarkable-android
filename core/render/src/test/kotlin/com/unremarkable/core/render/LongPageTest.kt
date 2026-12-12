package com.unremarkable.core.render

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LongPageTest {
    private fun page(bottom: Float) = Page(
        layers = listOf(
            Layer(
                "Layer 1",
                listOf(Stroke(ToolType.BALLPOINT, PenColor.BLACK, 1f, listOf(StrokePoint(0f, 100f), StrokePoint(10f, bottom))))
            )
        ),
        centerOriginX = true
    )

    @Test
    fun `page within the frame keeps the frame height`() = assertEquals(1872, page(1500f).contentHeight)

    @Test
    fun `scrolled page grows in thirds of a frame to hold its ink`() {
        assertEquals(1872, page(1500f).height)
        assertEquals(1872 + 624, page(2172f).contentHeight)
        val long = page(5000f).contentHeight
        assertTrue(long > 5000 && long % 624 == 0)
    }

    @Test fun `bounds include highlights and measured text but exclude erasers`() {
        val eraser = Stroke(ToolType.ERASER, PenColor.BLACK, 1f, listOf(StrokePoint(0f, 9000f)))
        val page = Page(layers = listOf(Layer("Erased", listOf(eraser))))
        assertEquals(1872, page.contentHeight)
        assertEquals(2496, page.copy(highlights = listOf(HighlightRect(0f, 1800f, 20f, 150f))).contentHeight)
        val typed = page.copy(typedParagraphs = listOf(TypedParagraph("Wrapped text")))
        assertEquals(3120, typed.heightForText(2600f))
        assertEquals(1872, typed.height)
        assertEquals(1872, page(1752f).contentHeight)
        assertEquals(2496, page(1753f).contentHeight)
    }
}
