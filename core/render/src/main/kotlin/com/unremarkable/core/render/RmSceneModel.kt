package com.unremarkable.core.render

data class StrokePoint(
    val x: Float,
    val y: Float,
    val speed: Float = 0.0f,
    val direction: Float = 0.0f,
    val width: Float = 1.0f,
    val pressure: Float = 0.5f
)

data class Stroke(
    val tool: ToolType,
    val color: PenColor,
    val thicknessScale: Float,
    val points: List<StrokePoint>,
    val explicitColor: Rgba? = null
)

data class Layer(
    val name: String,
    val strokes: List<Stroke>
)

data class HighlightRect(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val color: PenColor = PenColor.HIGHLIGHT,
    val explicitColor: Rgba? = null,
    val text: String = ""
)

data class Highlight(
    val text: String,
    val color: PenColor = PenColor.HIGHLIGHT,
    val explicitColor: Rgba? = null,
    val y: Float = 0f,
    val x: Float = 0f
)

data class PastedImage(
    val fileName: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val parentGroupId: Pair<Int, Int>? = null
)

enum class ParagraphStyle(val code: Int, val lineHeight: Float) {
    BASIC(0, 70f),
    PLAIN(1, 70f),
    HEADING(2, 140f),
    BOLD(3, 70f),
    BULLET(4, 45f),
    BULLET2(5, 45f),
    CHECKBOX(6, 45f),
    CHECKBOX_CHECKED(7, 45f);

    companion object {
        fun fromCode(code: Int): ParagraphStyle = entries.find { it.code == code } ?: PLAIN
    }
}

data class TypedParagraph(
    val text: String,
    val style: ParagraphStyle = ParagraphStyle.PLAIN
)

data class Page(
    val width: Int = DEFAULT_WIDTH,
    val height: Int = DEFAULT_HEIGHT,
    val layers: List<Layer> = emptyList(),
    val centerOriginX: Boolean = false,
    val highlights: List<HighlightRect> = emptyList(),
    val textHighlights: List<Highlight> = emptyList(),
    val typedParagraphs: List<TypedParagraph> = emptyList(),
    val pastedImages: List<PastedImage> = emptyList(),
    val textPosX: Float = -468f,
    val textPosY: Float = 234f,
    val textWidth: Float = 936f
) {
    val hasContent: Boolean
        get() = layers.any { it.strokes.isNotEmpty() } ||
            highlights.isNotEmpty() ||
            pastedImages.isNotEmpty() ||
            typedParagraphs.any { it.text.isNotBlank() }

    /**
     * The tablet lets you scroll a notebook page down past its frame. This is the page's full height:
     * the frame ([height]), grown in thirds of a frame to hold all ink, highlights, pasted images,
     * and typed text plus a margin.
     * [height] stays the frame so PDF annotation overlays keep their scale.
     */
    val contentHeight: Int by lazy { heightForText(0f) }

    /** The renderer can supply its measured last baseline to include wrapped lines. */
    fun heightForText(lastBaseline: Float): Int {
        var bottom = 0f
        for (l in layers) for (s in l.strokes) if (s.tool != ToolType.ERASER) for (p in s.points) if (p.y > bottom) bottom = p.y
        for (h in highlights) bottom = maxOf(bottom, h.y + h.h)
        for (img in pastedImages) bottom = maxOf(bottom, img.y + img.height)
        if (typedParagraphs.any { it.text.isNotBlank() }) {
            val unwrapped = textPosY + TEXT_TOP_Y + typedParagraphs.sumOf { it.style.lineHeight.toDouble() }.toFloat()
            bottom = maxOf(bottom, unwrapped, lastBaseline)
        }
        val needed = bottom + 120f
        return if (needed <= height) height
        else {
            val step = height / 3f
            (height + kotlin.math.ceil((needed - height) / step) * step).toInt()
        }
    }

    companion object {
        const val DEFAULT_WIDTH = 1404
        const val DEFAULT_HEIGHT = 1872
        const val PAPER_PRO_WIDTH = 1620
        const val PAPER_PRO_HEIGHT = 2160
        private const val TEXT_TOP_Y = -88f
    }
}
