package com.unremarkable.android.web

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WebPageParserTest {

    @Test
    fun `extracts URL from typical Android share payloads and strips trailing punctuation`() {
        assertEquals(
            "https://example.com/posts/e-ink-design",
            WebPageParser.extractSharedUrl("Check out this post: https://example.com/posts/e-ink-design.")
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/E_Ink_(company)",
            WebPageParser.extractSharedUrl("https://en.wikipedia.org/wiki/E_Ink_(company)")
        )
        assertEquals(
            "https://news.ycombinator.com/item?id=12345",
            WebPageParser.extractSharedUrl("Hacker News Thread\nhttps://news.ycombinator.com/item?id=12345")
        )
        assertNull(WebPageParser.extractSharedUrl("Just a plain highlighted quote with no link"))
    }

    @Test
    fun `derives shared title from subject, shared text, or URL fallback`() {
        assertEquals(
            "Designing for E-Ink",
            WebPageParser.extractSharedTitle(
                subject = "Designing for E-Ink",
                sharedText = "https://blog.example.com/designing-for-e-ink",
                url = "https://blog.example.com/designing-for-e-ink"
            )
        )
        assertEquals(
            "Designing for E-Ink",
            WebPageParser.extractSharedTitle(
                subject = null,
                sharedText = "Designing for E-Ink\nhttps://blog.example.com/designing-for-e-ink",
                url = "https://blog.example.com/designing-for-e-ink"
            )
        )
        assertEquals(
            "Designing for e ink",
            WebPageParser.extractSharedTitle(
                subject = null,
                sharedText = "https://blog.example.com/designing-for-e-ink",
                url = "https://blog.example.com/designing-for-e-ink"
            )
        )
    }

    @Test
    fun `parses article HTML cleanly while stripping scripts, nav, and footer`() {
        val html = """
            <!doctype html>
            <html>
            <head>
              <title>Fallback Page Title</title>
              <meta property="og:title" content="The Calm Web &amp; E-Ink" />
              <meta property="og:site_name" content="Paper Notes" />
              <meta name="author" content="Ada Lovelace" />
              <style>body { color: red; }</style>
            </head>
            <body>
              <nav><a href="/">Home</a><a href="/about">About</a></nav>
              <article>
                <h1>The Calm Web &amp; E-Ink</h1>
                <p>Reading long articles on an e-ink tablet is wonderfully restful &mdash; no notifications, no glare, and room to scribble in the margins.</p>
                <h2>Key Principles</h2>
                <ul>
                  <li>Generous margins for handwriting</li>
                  <li>Crisp contrast without clutter</li>
                </ul>
                <blockquote>Paper invites slower, deeper thinking.</blockquote>
                <pre><code>val mode = WebCaptureMode.READER_ARTICLE</code></pre>
                <img src="/images/diagram.png" alt="Paper margin layout" />
              </article>
              <footer>Copyright 2026 Noise Footer</footer>
              <script>console.log("should not appear");</script>
            </body>
            </html>
        """.trimIndent()

        val parsed = WebPageParser.parseHtmlToArticle(
            html = html,
            sourceUrl = "https://papernotes.dev/posts/calm-web"
        )

        assertEquals("The Calm Web & E-Ink", parsed.title)
        assertEquals("Paper Notes", parsed.siteName)
        assertEquals("Ada Lovelace", parsed.byline)
        assertTrue(parsed.wordCount > 25)

        // Should skip duplicate H1 matching title, keep H2, paragraph, bullets, quote, code, and resolved image
        assertTrue(parsed.blocks.any { it is ArticleBlock.Paragraph && it.text.contains("wonderfully restful —") })
        assertTrue(parsed.blocks.any { it is ArticleBlock.Heading && it.text == "Key Principles" })
        assertTrue(parsed.blocks.any { it is ArticleBlock.BulletItem && it.text == "Generous margins for handwriting" })
        assertTrue(parsed.blocks.any { it is ArticleBlock.Quote && it.text == "Paper invites slower, deeper thinking." })
        assertTrue(parsed.blocks.any { it is ArticleBlock.CodeBlock && it.code.contains("WebCaptureMode.READER_ARTICLE") })
        assertTrue(parsed.blocks.any { it is ArticleBlock.ImageRef && it.url == "https://papernotes.dev/images/diagram.png" })

        // Boilerplate must be excluded
        val allText = parsed.blocks.joinToString("\n")
        assertFalse(allText.contains("Noise Footer"))
        assertFalse(allText.contains("should not appear"))
    }
}
