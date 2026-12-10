package com.unremarkable.android.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.unremarkable.android.render.PdfDocumentRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class WebCaptureMode(val label: String, val subtitle: String) {
    READER_ARTICLE("Reader Article", "Clean e-ink typography, no clutter"),
    FULL_PAGE("Full Page", "Exact web layout (best for JS apps)")
}

data class WebPdfResult(
    val pdfBytes: ByteArray,
    val pageCount: Int,
    val resolvedTitle: String,
    val usedMode: WebCaptureMode
)

/**
 * Converts a shared web URL into a reMarkable-proportioned multi-page PDF (`1404×1872`),
 * supporting clean Reader-Mode article formatting (with inline images), direct PDF links,
 * and full WebView rendering with automatic SPA fallback.
 */
object WebPagePdfConverter {

    private const val PAGE_W = 1404
    private const val PAGE_H = 1872
    private const val MARGIN_X = 104f
    private const val MARGIN_TOP = 108f
    private const val MARGIN_BOTTOM = 112f
    private const val USABLE_W = PAGE_W - MARGIN_X * 2
    private const val MAX_WEBVIEW_PAGES = 35
    private const val MIN_READER_WORDS = 35
    private const val MAX_DOWNLOAD_BYTES = 35L * 1024L * 1024L
    private const val MAX_IMAGE_BYTES = 6L * 1024L * 1024L

    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    @Volatile
    private var slowWholeDocumentDrawEnabled = false

    suspend fun convertUrlToPdf(
        context: Context,
        url: String,
        preferredTitle: String?,
        mode: WebCaptureMode,
        onProgress: (String) -> Unit = {}
    ): WebPdfResult {
        val normalizedUrl = url.trim().let { raw ->
            if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
        }

        if (mode == WebCaptureMode.FULL_PAGE) {
            // Direct PDF links don't need WebView rendering
            val directPdf = tryFetchDirectPdf(context, normalizedUrl, preferredTitle, onProgress)
            if (directPdf != null) return directPdf
            return renderWithWebView(context, normalizedUrl, preferredTitle, onProgress)
        }

        onProgress("Fetching web page...")
        val htmlAndFinalUrl: Pair<String, String> = try {
            val fetched = fetchUrl(normalizedUrl)

            // If the shared link points directly to a PDF (e.g., arXiv, government reports), keep it native
            if (fetched.contentType.contains("application/pdf", ignoreCase = true) ||
                (fetched.bytes.size >= 4 && String(fetched.bytes, 0, 4) == "%PDF")
            ) {
                onProgress("Saving linked PDF...")
                val pageCount = countPdfPages(context, fetched.bytes)
                val title = preferredTitle?.takeIf { it.isNotBlank() } ?: WebPageParser.fallbackTitleFromUrl(fetched.finalUrl)
                return WebPdfResult(
                    pdfBytes = fetched.bytes,
                    pageCount = pageCount,
                    resolvedTitle = title,
                    usedMode = WebCaptureMode.READER_ARTICLE
                )
            }
            String(fetched.bytes, Charsets.UTF_8) to fetched.finalUrl
        } catch (e: HttpStatusException) {
            // Sites like The Guardian / CDN-fronted publishers reject bare HTTP clients with 403/406;
            // fall back cleanly to Android's native Chromium WebView to load the page normally.
            if (e.code in setOf(401, 403, 406, 429, 503)) {
                onProgress("Loading via Android browser engine...")
                fetchHtmlWithWebView(context, normalizedUrl, onProgress)
            } else {
                throw e
            }
        }

        val (html, finalUrl) = htmlAndFinalUrl
        onProgress("Extracting article...")
        val article = WebPageParser.parseHtmlToArticle(
            html = html,
            sourceUrl = finalUrl,
            fallbackTitle = preferredTitle
        )

        // If the page is a JS-rendered SPA with almost no static body text, automatically fall back to WebView
        if (article.wordCount < MIN_READER_WORDS) {
            onProgress("Dynamic page detected — capturing full layout...")
            return renderWithWebView(
                context = context,
                url = finalUrl,
                preferredTitle = preferredTitle?.takeIf { it.isNotBlank() } ?: article.title,
                onProgress = onProgress
            )
        }

        val finalTitle = preferredTitle?.takeIf { it.isNotBlank() } ?: article.title
        val articleWithTitle = article.copy(title = finalTitle)

        // Download key inline images (best-effort)
        val imageUrls = articleWithTitle.blocks.filterIsInstance<ArticleBlock.ImageRef>().map { it.url }.distinct().take(6)
        val bitmaps = if (imageUrls.isNotEmpty()) {
            onProgress("Loading article images...")
            fetchArticleImages(imageUrls)
        } else {
            emptyMap()
        }

        onProgress("Formatting e-ink PDF...")
        val (pdfBytes, pageCount) = withContext(Dispatchers.Default) {
            try {
                renderArticleToPdf(articleWithTitle, bitmaps)
            } finally {
                bitmaps.values.forEach { it.recycle() }
            }
        }

        return WebPdfResult(
            pdfBytes = pdfBytes,
            pageCount = pageCount,
            resolvedTitle = finalTitle,
            usedMode = WebCaptureMode.READER_ARTICLE
        )
    }

    private class HttpStatusException(val code: Int) : IllegalStateException("Page returned HTTP $code")

    private data class FetchedPayload(
        val bytes: ByteArray,
        val contentType: String,
        val finalUrl: String
    )

    private suspend fun fetchUrl(url: String): FetchedPayload = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/pdf;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Upgrade-Insecure-Requests", "1")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Sec-Fetch-User", "?1")
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw HttpStatusException(resp.code)
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body")
            val bytes = readBoundedBytes(body, MAX_DOWNLOAD_BYTES)
            val contentType = resp.header("Content-Type").orEmpty()
            FetchedPayload(
                bytes = bytes,
                contentType = contentType,
                finalUrl = resp.request.url.toString()
            )
        }
    }

    private fun readBoundedBytes(body: ResponseBody, maxBytes: Long): ByteArray {
        val declaredLen = body.contentLength()
        if (declaredLen > maxBytes) {
            throw IllegalStateException("Response exceeds ${maxBytes / (1024 * 1024)} MB limit")
        }
        val baos = ByteArrayOutputStream(
            if (declaredLen in 1..1_048_576L) declaredLen.toInt() else 16 * 1024
        )
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalStateException("Response exceeds ${maxBytes / (1024 * 1024)} MB limit")
                }
                baos.write(buffer, 0, read)
            }
        }
        return baos.toByteArray()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetchHtmlWithWebView(
        context: Context,
        url: String,
        onProgress: (String) -> Unit
    ): Pair<String, String> = withContext(Dispatchers.Main) {
        val webView = WebView(context.applicationContext)
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                loadsImagesAutomatically = false
                blockNetworkImage = true
                allowFileAccess = false
                allowContentAccess = false
            }
            webView.measure(
                View.MeasureSpec.makeMeasureSpec(760, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, 760, 1200)

            var mainFrameHttpError: Int? = null
            var loadError: String? = null
            var finalUrl = url

            val loaded = withTimeoutOrNull(18_000L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val scheme = request?.url?.scheme?.lowercase(Locale.US)
                            return scheme != "http" && scheme != "https"
                        }

                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            if (!finishedUrl.isNullOrBlank()) finalUrl = finishedUrl
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            if (request?.isForMainFrame == true) {
                                mainFrameHttpError = errorResponse?.statusCode
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true) {
                                loadError = error?.description?.toString() ?: "Failed to load web page"
                                if (cont.isActive) cont.resume(false)
                            }
                        }
                    }
                    webView.loadUrl(url)
                }
            }

            if (loaded == false && loadError != null) {
                throw IllegalStateException(loadError)
            }

            delay(1100L)
            onProgress("Reading article content...")

            val rawJsonHtml = withTimeoutOrNull(5_000L) {
                suspendCancellableCoroutine<String?> { cont ->
                    webView.evaluateJavascript(
                        "(function(){return document.documentElement ? document.documentElement.outerHTML : '';})()"
                    ) { value ->
                        if (cont.isActive) cont.resume(value)
                    }
                }
            }

            val html = if (!rawJsonHtml.isNullOrBlank() && rawJsonHtml != "null") {
                try {
                    Json.decodeFromString<String>(rawJsonHtml)
                } catch (_: Exception) {
                    rawJsonHtml
                }
            } else {
                ""
            }

            val parsedPreview = WebPageParser.parseHtmlToArticle(html, finalUrl)
            val errCode = mainFrameHttpError
            if (errCode != null && errCode >= 400 && parsedPreview.wordCount < MIN_READER_WORDS) {
                throw IllegalStateException(
                    "This site blocked access (HTTP $errCode). You can print to PDF from your browser and share the PDF to Un-remarkable."
                )
            }
            if (html.isBlank()) {
                throw IllegalStateException("Could not read page content. Try Full Page mode or share a PDF from your browser.")
            }

            html to finalUrl
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private suspend fun tryFetchDirectPdf(
        context: Context,
        url: String,
        preferredTitle: String?,
        onProgress: (String) -> Unit
    ): WebPdfResult? {
        if (!url.lowercase(Locale.US).substringBefore('?').endsWith(".pdf")) return null
        return try {
            onProgress("Downloading linked PDF...")
            val fetched = fetchUrl(url)
            if (fetched.bytes.size >= 4 && String(fetched.bytes, 0, 4) == "%PDF") {
                val destFile = File(context.cacheDir, "web_clip_direct_${System.currentTimeMillis()}.pdf")
                val pageCount = withContext(Dispatchers.IO) {
                    try {
                        destFile.writeBytes(fetched.bytes)
                        countPdfPages(destFile)
                    } finally {
                        destFile.delete()
                    }
                }
                val title = preferredTitle?.takeIf { it.isNotBlank() } ?: WebPageParser.fallbackTitleFromUrl(fetched.finalUrl)
                WebPdfResult(
                    pdfBytes = fetched.bytes,
                    pageCount = pageCount,
                    resolvedTitle = title,
                    usedMode = WebCaptureMode.FULL_PAGE
                )
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun countPdfPages(destFile: File): Int {
        return try {
            PdfDocumentRenderer.open(destFile)?.use { it.pageCount.coerceAtLeast(1) } ?: 1
        } catch (_: Exception) {
            1
        }
    }

    private suspend fun countPdfPages(context: Context, pdfBytes: ByteArray): Int = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "web_clip_count_${System.currentTimeMillis()}.pdf")
        try {
            tmp.writeBytes(pdfBytes)
            countPdfPages(tmp)
        } catch (_: Exception) {
            1
        } finally {
            tmp.delete()
        }
    }

    private suspend fun fetchArticleImages(urls: List<String>): Map<String, Bitmap> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<String, Bitmap>()
        for (imgUrl in urls) {
            try {
                val req = Request.Builder()
                    .url(imgUrl)
                    .header("User-Agent", BROWSER_USER_AGENT)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body ?: return@use
                    val bytes = readBoundedBytes(body, MAX_IMAGE_BYTES)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    // Skip tiny icons / tracking pixels
                    if (bounds.outWidth < 140 || bounds.outHeight < 90) return@use

                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= 1200) sample *= 2
                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    if (bmp != null) {
                        out[imgUrl] = bmp
                    }
                }
            } catch (_: Exception) {
                // Skip individual broken images without failing the article
            }
        }
        out
    }

    private fun renderArticleToPdf(
        article: ParsedWebArticle,
        images: Map<String, Bitmap>
    ): Pair<ByteArray, Int> {
        val pdfDoc = PdfDocument()
        try {
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#181816")
                textSize = 54f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#585750")
                textSize = 24f
                typeface = Typeface.SANS_SERIF
            }
            val h2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#181816")
                textSize = 40f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            val h3Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#181816")
                textSize = 35f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#181816")
                textSize = 33f
                typeface = Typeface.SERIF
            }
            val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#3F3E3A")
                textSize = 31f
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            }
            val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#181816")
                textSize = 25f
                typeface = Typeface.MONOSPACE
            }
            val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#585750")
                textSize = 23f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
            }
            val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#D4D1C7")
                strokeWidth = 2f
            }
            val quoteBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#8C8A81")
                strokeWidth = 6f
            }
            val codeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F2F1EC")
                style = Paint.Style.FILL
            }
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#8C8A81")
                textSize = 22f
                typeface = Typeface.SANS_SERIF
            }

            val dateStr = SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date())
            val siteLabel = article.siteName?.uppercase(Locale.US)?.take(48).orEmpty()

            var pageNum = 1
            var page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
            var canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            var y = MARGIN_TOP

            fun drawFooter(c: Canvas, num: Int) {
                val footerY = PAGE_H - 48f
                c.drawLine(MARGIN_X, footerY - 30f, PAGE_W - MARGIN_X, footerY - 30f, rulePaint)
                val leftText = article.title.take(54)
                c.drawText(leftText, MARGIN_X, footerY, footerPaint)
                val numText = "$num"
                val w = footerPaint.measureText(numText)
                c.drawText(numText, PAGE_W - MARGIN_X - w, footerY, footerPaint)
            }

            fun newPage() {
                drawFooter(canvas, pageNum)
                pdfDoc.finishPage(page)
                pageNum++
                page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
                canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                y = MARGIN_TOP
            }

            fun ensureSpace(needed: Float) {
                if (y + needed > PAGE_H - MARGIN_BOTTOM) {
                    newPage()
                }
            }

            // Editorial Header Block
            val kicker = listOfNotNull(siteLabel.takeIf { it.isNotBlank() }, dateStr).joinToString("  •  ")
            canvas.drawText(kicker, MARGIN_X, y, metaPaint)
            y += 58f

            for (line in wrapText(article.title, titlePaint, USABLE_W)) {
                ensureSpace(68f)
                canvas.drawText(line, MARGIN_X, y, titlePaint)
                y += 66f
            }

            if (!article.byline.isNullOrBlank()) {
                y += 6f
                canvas.drawText("By ${article.byline}", MARGIN_X, y, metaPaint)
                y += 34f
            }

            val shortUrl = article.sourceUrl.removePrefix("https://").removePrefix("http://").take(88)
            canvas.drawText(shortUrl, MARGIN_X, y, footerPaint)
            y += 28f
            canvas.drawLine(MARGIN_X, y, PAGE_W - MARGIN_X, y, rulePaint)
            y += 56f

            // Article Body Blocks
            for (block in article.blocks) {
                when (block) {
                    is ArticleBlock.Heading -> {
                        val paint = if (block.level <= 2) h2Paint else h3Paint
                        val lineH = if (block.level <= 2) 54f else 48f
                        y += 18f
                        val lines = wrapText(block.text, paint, USABLE_W)
                        ensureSpace(lineH * minOf(lines.size, 2) + 40f)
                        for (line in lines) {
                            ensureSpace(lineH)
                            canvas.drawText(line, MARGIN_X, y, paint)
                            y += lineH
                        }
                        y += 14f
                    }
                    is ArticleBlock.Paragraph -> {
                        val lines = wrapText(block.text, bodyPaint, USABLE_W)
                        for (line in lines) {
                            ensureSpace(50f)
                            canvas.drawText(line, MARGIN_X, y, bodyPaint)
                            y += 49f
                        }
                        y += 22f
                    }
                    is ArticleBlock.BulletItem -> {
                        val indent = 36f
                        val prefix = block.orderedPrefix ?: "•"
                        val lines = wrapText(block.text, bodyPaint, USABLE_W - indent)
                        lines.forEachIndexed { idx, line ->
                            ensureSpace(48f)
                            if (idx == 0) {
                                canvas.drawText(prefix, MARGIN_X + 8f, y, bodyPaint)
                            }
                            canvas.drawText(line, MARGIN_X + indent, y, bodyPaint)
                            y += 47f
                        }
                        y += 12f
                    }
                    is ArticleBlock.Quote -> {
                        val indent = 38f
                        val lines = wrapText(block.text, quotePaint, USABLE_W - indent)
                        var startY = y
                        for (line in lines) {
                            if (y + 46f > PAGE_H - MARGIN_BOTTOM) {
                                if (y > startY) {
                                    canvas.drawLine(
                                        MARGIN_X + 10f,
                                        (startY - 28f).coerceAtLeast(MARGIN_TOP - 20f),
                                        MARGIN_X + 10f,
                                        y - 14f,
                                        quoteBarPaint
                                    )
                                }
                                newPage()
                                startY = MARGIN_TOP
                            }
                            canvas.drawText(line, MARGIN_X + indent, y, quotePaint)
                            y += 46f
                        }
                        if (y > startY) {
                            canvas.drawLine(
                                MARGIN_X + 10f,
                                (startY - 28f).coerceAtLeast(MARGIN_TOP - 20f),
                                MARGIN_X + 10f,
                                y - 14f,
                                quoteBarPaint
                            )
                        }
                        y += 22f
                    }
                    is ArticleBlock.CodeBlock -> {
                        val codeLines = block.code.lines().flatMap { raw ->
                            wrapText(raw.ifEmpty { " " }, codePaint, USABLE_W - 40f)
                        }
                        val lineH = 36f
                        var idx = 0
                        while (idx < codeLines.size) {
                            val remainingHeight = (PAGE_H - MARGIN_BOTTOM) - y - 28f
                            val fitCount = (remainingHeight / lineH).toInt()
                            if (fitCount <= 0) {
                                newPage()
                                continue
                            }
                            val chunkEnd = minOf(codeLines.size, idx + fitCount)
                            val chunk = codeLines.subList(idx, chunkEnd)
                            val boxHeight = chunk.size * lineH + 28f
                            canvas.drawRoundRect(
                                RectF(MARGIN_X, y - 24f, PAGE_W - MARGIN_X, y - 24f + boxHeight),
                                12f,
                                12f,
                                codeBgPaint
                            )
                            var cy = y + 8f
                            for (cl in chunk) {
                                canvas.drawText(cl, MARGIN_X + 20f, cy, codePaint)
                                cy += lineH
                            }
                            y = y - 24f + boxHeight + 28f
                            idx = chunkEnd
                        }
                    }
                    is ArticleBlock.ImageRef -> {
                        val bmp = images[block.url] ?: continue
                        val maxImgH = 740f
                        val scale = minOf(USABLE_W / bmp.width.toFloat(), maxImgH / bmp.height.toFloat(), 1.5f)
                        val drawW = bmp.width * scale
                        val drawH = bmp.height * scale
                        val captionH = if (block.alt.isNotBlank()) 38f else 0f
                        ensureSpace(drawH + captionH + 36f)
                        val left = MARGIN_X + (USABLE_W - drawW) / 2f
                        canvas.drawBitmap(bmp, null, RectF(left, y, left + drawW, y + drawH), null)
                        y += drawH + 14f
                        if (block.alt.isNotBlank()) {
                            val cap = wrapText(block.alt, captionPaint, USABLE_W).firstOrNull().orEmpty()
                            canvas.drawText(cap, MARGIN_X, y + 18f, captionPaint)
                            y += 36f
                        }
                        y += 24f
                    }
                }
            }

            drawFooter(canvas, pageNum)
            pdfDoc.finishPage(page)

            val baos = ByteArrayOutputStream()
            pdfDoc.writeTo(baos)
            return baos.toByteArray() to pageNum
        } finally {
            pdfDoc.close()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun renderWithWebView(
        context: Context,
        url: String,
        preferredTitle: String?,
        onProgress: (String) -> Unit
    ): WebPdfResult = withContext(Dispatchers.Main) {
        if (!slowWholeDocumentDrawEnabled) {
            try {
                WebView.enableSlowWholeDocumentDraw()
            } catch (_: Exception) {
                // Safe to ignore if a WebView was already created earlier in the process
            }
            slowWholeDocumentDrawEnabled = true
        }

        val viewportW = 760
        val initialViewportH = 1400
        val webView = WebView(context.applicationContext)

        try {
            CookieManager.getInstance().setAcceptCookie(true)
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                loadsImagesAutomatically = true
                blockNetworkImage = false
                allowFileAccess = false
                allowContentAccess = false
            }
            webView.setBackgroundColor(Color.WHITE)
            webView.measure(
                View.MeasureSpec.makeMeasureSpec(viewportW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(initialViewportH, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, viewportW, initialViewportH)

            onProgress("Loading full web page...")

            var loadError: String? = null
            val loaded = withTimeoutOrNull(18_000L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val scheme = request?.url?.scheme?.lowercase(Locale.US)
                            return scheme != "http" && scheme != "https"
                        }

                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true) {
                                loadError = error?.description?.toString() ?: "Failed to load web page"
                                if (cont.isActive) cont.resume(false)
                            }
                        }
                    }
                    webView.loadUrl(url)
                }
            }

            if (loaded == false && loadError != null) {
                throw IllegalStateException(loadError)
            }

            // Let dynamic JS & fonts finish painting
            delay(900L)

            val resolvedTitle = preferredTitle?.takeIf { it.isNotBlank() }
                ?: webView.title?.takeIf { it.isNotBlank() }
                ?: WebPageParser.fallbackTitleFromUrl(url)

            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val measuredContentH = (webView.contentHeight * density).roundToInt().coerceAtLeast(initialViewportH)
            val cappedTotalH = measuredContentH.coerceAtMost(viewportW * MAX_WEBVIEW_PAGES)

            webView.measure(
                View.MeasureSpec.makeMeasureSpec(viewportW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(cappedTotalH, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, viewportW, cappedTotalH)
            delay(150L)

            onProgress("Rendering PDF pages...")

            val pdfMargin = 48f
            val contentScale = (PAGE_W - pdfMargin * 2) / viewportW.toFloat()
            val sliceHeightWebPx = ((PAGE_H - pdfMargin * 2) / contentScale)
            val totalPages = ceil(cappedTotalH / sliceHeightWebPx).toInt().coerceIn(1, MAX_WEBVIEW_PAGES)

            val pdfDoc = PdfDocument()
            try {
                for (i in 0 until totalPages) {
                    val page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, i + 1).create())
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)

                    canvas.save()
                    canvas.clipRect(pdfMargin, pdfMargin, PAGE_W - pdfMargin, PAGE_H - pdfMargin)
                    canvas.translate(pdfMargin, pdfMargin)
                    canvas.scale(contentScale, contentScale)
                    canvas.translate(0f, -(i * sliceHeightWebPx))
                    webView.draw(canvas)
                    canvas.restore()

                    pdfDoc.finishPage(page)
                }

                val baos = ByteArrayOutputStream()
                pdfDoc.writeTo(baos)
                WebPdfResult(
                    pdfBytes = baos.toByteArray(),
                    pageCount = totalPages,
                    resolvedTitle = resolvedTitle,
                    usedMode = WebCaptureMode.FULL_PAGE
                )
            } finally {
                pdfDoc.close()
            }
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        for (para in text.lines()) {
            val words = para.split(" ").filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                result.add("")
                continue
            }
            val current = StringBuilder()
            for (word in words) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    current.clear().append(candidate)
                } else {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.clear()
                    }
                    // Break extra-long tokens (like raw URLs) gracefully
                    if (paint.measureText(word) > maxWidth) {
                        var start = 0
                        while (start < word.length) {
                            val count = paint.breakText(word, start, word.length, true, maxWidth, null).coerceAtLeast(1)
                            result.add(word.substring(start, start + count))
                            start += count
                        }
                    } else {
                        current.append(word)
                    }
                }
            }
            if (current.isNotEmpty()) {
                result.add(current.toString())
            }
        }
        return result
    }
}
