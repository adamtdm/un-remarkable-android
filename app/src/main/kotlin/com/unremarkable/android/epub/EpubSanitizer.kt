package com.unremarkable.android.epub

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist

internal object EpubSanitizer {
    // No author CSS, URLs, event handlers, forms, embedded documents or foreign markup.
    private val cleaner = Cleaner(Safelist.none().addTags(
        "article", "section", "aside", "div", "p", "span", "h1", "h2", "h3", "h4", "h5", "h6",
        "em", "i", "b", "strong", "small", "sub", "sup", "u", "s", "br", "hr", "blockquote",
        "pre", "code", "ul", "ol", "li", "dl", "dt", "dd", "table", "thead", "tbody", "tr",
        "th", "td", "figure", "figcaption", "img", "ruby", "rt", "rp"
    ).addAttributes("img", "alt", "src").addAttributes(":all", "dir", "id"))

    fun parse(html: String): Document = Jsoup.parse(html).apply {
        select("script,style,iframe,object,embed,template,form,video,audio,math").remove()
        // Fixed-layout books frequently wrap a single raster image in SVG.
        for (image in select("image")) {
            val href = image.attr("xlink:href").ifEmpty { image.attr("href") }
            image.replaceWith(Element("img").attr("src", href))
        }
    }

    /** Only app-generated, bounded raster data URIs can reach a browser resource attribute. */
    fun render(raw: Document, dark: Boolean, fontScale: Float, imageData: (String) -> String?): String {
        val clean = cleaner.clean(raw)
        for (image in clean.select("img")) {
            val data = imageData(image.attr("src"))
            if (data == null) image.removeAttr("src") else image.attr("src", data)
        }
        val paper = if (dark) "#18181b" else "#fbfaf7"
        val ink = if (dark) "#e4e4e7" else "#1c1917"
        val size = (18 * fontScale.coerceIn(0.7f, 2f)).toInt()
        clean.outputSettings().prettyPrint(false)
        return """
            <!doctype html><html><head><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
            body { margin: 1.5em auto 3em; padding: 0 1em; max-width: 40em; color: $ink;
                   background: $paper; font: ${size}px/1.6 Georgia, serif; overflow-wrap: anywhere }
            img { max-width: 100%; height: auto } pre { white-space: pre-wrap }
            h1,h2,h3,h4 { line-height: 1.25 } table { display: block; overflow-x: auto }
            </style></head><body>${clean.body().html()}</body></html>
        """.trimIndent()
    }
}
