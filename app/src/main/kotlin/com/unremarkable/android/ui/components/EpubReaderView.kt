package com.unremarkable.android.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.view.View
import android.graphics.Color as AndroidColor
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.unremarkable.android.epub.EpubBook
import com.unremarkable.android.storage.AppSettings
import com.unremarkable.android.storage.DocumentDarkModeOverride
import com.unremarkable.android.ui.theme.Zinc900
import com.unremarkable.core.model.DocumentItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

/**
 * Chooses initial EPUB chapter from the newer of local saved reading position and the tablet's
 * paginated reading position (matching Mac `EpubReaderView`).
 */
internal fun resolveInitialEpubChapter(
    book: EpubBook,
    localChapter: Int,
    localTimestampMs: Long,
    tabletPage: Int,
    tabletTotalPages: Int,
    tabletLastModifiedMs: Long
): Int {
    val normalizedTabletMs = if (tabletLastModifiedMs in 1..99_999_999_999L) {
        tabletLastModifiedMs * 1000L
    } else {
        tabletLastModifiedMs
    }
    if (normalizedTabletMs > localTimestampMs + 60_000L && tabletTotalPages > 1 && tabletPage > 0) {
        return book.chapterAtPage(tabletPage, tabletTotalPages).coerceIn(0, book.chapters.lastIndex)
    }
    return localChapter.coerceIn(0, book.chapters.lastIndex)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpubReaderView(
    document: DocumentItem,
    book: EpubBook,
    isAppDark: Boolean,
    darkModeOverride: DocumentDarkModeOverride,
    onDarkModeOverrideChanged: (DocumentDarkModeOverride) -> Unit,
    appSettings: AppSettings?,
    hasOriginalPdfLayout: Boolean,
    onSwitchToOriginalLayout: (() -> Unit)?,
    onPageChanged: ((docId: String, pageIndex: Int) -> Unit)?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tabletTotalPages = maxOf(document.pages.size, document.pageCount, 1)
    var chapterIndex by remember(document.id, book) {
        mutableIntStateOf(
            resolveInitialEpubChapter(
                book = book,
                localChapter = appSettings?.getEpubChapter(document.id) ?: 0,
                localTimestampMs = appSettings?.getEpubPositionTimestamp(document.id) ?: 0L,
                tabletPage = document.lastOpenedPage,
                tabletTotalPages = tabletTotalPages,
                tabletLastModifiedMs = document.lastModified
            )
        )
    }
    var fontScale by remember(appSettings) {
        mutableFloatStateOf(appSettings?.epubFontScale ?: 1.0f)
    }
    var savedScrollFraction by remember(document.id) {
        mutableFloatStateOf(appSettings?.getEpubScrollFraction(document.id) ?: 0f)
    }
    var showTocSheet by remember { mutableStateOf(false) }
    var showDarkMenu by remember { mutableStateOf(false) }
    var isHudVisible by remember { mutableStateOf(true) }

    val effectiveDark = when (darkModeOverride) {
        DocumentDarkModeOverride.ALWAYS -> true
        DocumentDarkModeOverride.NEVER -> false
        DocumentDarkModeOverride.AUTO -> isAppDark
    }

    var renderedHtml by remember(document.id, chapterIndex, effectiveDark, fontScale) {
        mutableStateOf<String?>(null)
    }

    LaunchedEffect(document.id, book, chapterIndex, effectiveDark, fontScale) {
        renderedHtml = withContext(Dispatchers.Default) {
            runCatching { book.readChapter(chapterIndex, effectiveDark, fontScale) }
                .getOrElse { "<!doctype html><html><body><p>Could not display chapter.</p></body></html>" }
        }
    }

    fun selectChapter(target: Int) {
        val clamped = target.coerceIn(0, book.chapters.lastIndex)
        if (clamped != chapterIndex) {
            chapterIndex = clamped
            savedScrollFraction = 0f
            appSettings?.setEpubChapter(document.id, clamped)
            appSettings?.setEpubScrollFraction(document.id, 0f)
            appSettings?.setEpubPositionTimestamp(document.id, System.currentTimeMillis())
            if (tabletTotalPages > 1) {
                onPageChanged?.invoke(document.id, book.pageAtChapter(clamped, tabletTotalPages))
            }
        }
    }

    val stageBg = if (effectiveDark) Color(0xFF18181B) else Color(0xFFFBFAF7)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(stageBg)
    ) {
        val html = renderedHtml
        if (html == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            OfflineSanitizedWebView(
                html = html,
                darkBackground = effectiveDark,
                initialScrollFraction = savedScrollFraction,
                onScrollFractionChanged = { fraction ->
                    savedScrollFraction = fraction
                    appSettings?.setEpubScrollFraction(document.id, fraction)
                    appSettings?.setEpubPositionTimestamp(document.id, System.currentTimeMillis())
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = if (isHudVisible) 64.dp else 0.dp)
            )
        }

        // Top HUD
        AnimatedVisibility(
            visible = isHudVisible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = Zinc900.copy(alpha = 0.94f),
                contentColor = Color.White,
                shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
                modifier = Modifier.fillMaxWidth().statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = document.visibleName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = book.chapters.getOrNull(chapterIndex)?.title.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { showTocSheet = true }) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Chapters")
                    }
                    IconButton(
                        onClick = {
                            val next = (fontScale - 0.1f).coerceIn(0.7f, 2.0f)
                            fontScale = next
                            appSettings?.epubFontScale = next
                        },
                        enabled = fontScale > 0.71f
                    ) {
                        Icon(Icons.Default.TextDecrease, contentDescription = "Smaller text")
                    }
                    IconButton(
                        onClick = {
                            val next = (fontScale + 0.1f).coerceIn(0.7f, 2.0f)
                            fontScale = next
                            appSettings?.epubFontScale = next
                        },
                        enabled = fontScale < 1.99f
                    ) {
                        Icon(Icons.Default.TextIncrease, contentDescription = "Larger text")
                    }
                    Box {
                        IconButton(onClick = { showDarkMenu = true }) {
                            Icon(Icons.Default.Contrast, contentDescription = "Dark mode override")
                        }
                        DropdownMenu(
                            expanded = showDarkMenu,
                            onDismissRequest = { showDarkMenu = false }
                        ) {
                            DocumentDarkModeOverride.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(mode.label) },
                                    trailingIcon = if (mode == darkModeOverride) {
                                        { Icon(Icons.Default.Check, contentDescription = null) }
                                    } else null,
                                    onClick = {
                                        showDarkMenu = false
                                        onDarkModeOverrideChanged(mode)
                                    }
                                )
                            }
                        }
                    }
                    if (hasOriginalPdfLayout && onSwitchToOriginalLayout != null) {
                        IconButton(onClick = onSwitchToOriginalLayout) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = "Original layout (PDF)")
                        }
                    }
                }
            }
        }

        // Bottom Chapter Navigation Bar
        AnimatedVisibility(
            visible = isHudVisible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Surface(
                color = Zinc900.copy(alpha = 0.94f),
                contentColor = Color.White,
                shape = if (book.chapters.size > 1) RoundedCornerShape(24.dp) else CircleShape,
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = { selectChapter(chapterIndex - 1) },
                            enabled = chapterIndex > 0
                        ) {
                            Icon(Icons.Default.ChevronLeft, contentDescription = "Previous chapter")
                        }
                        TextButton(onClick = { showTocSheet = true }) {
                            Text(
                                text = "Chapter ${chapterIndex + 1} of ${book.chapters.size} • ${(fontScale * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                        IconButton(
                            onClick = { selectChapter(chapterIndex + 1) },
                            enabled = chapterIndex < book.chapters.lastIndex
                        ) {
                            Icon(Icons.Default.ChevronRight, contentDescription = "Next chapter")
                        }
                    }
                    if (book.chapters.size > 1) {
                        Slider(
                            value = chapterIndex.toFloat(),
                            onValueChange = { selectChapter(it.roundToInt()) },
                            valueRange = 0f..book.chapters.lastIndex.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White.copy(alpha = 0.85f),
                                inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                            ),
                            modifier = Modifier
                                .widthIn(min = 210.dp, max = 320.dp)
                                .height(26.dp)
                                .padding(horizontal = 6.dp)
                        )
                    }
                }
            }
        }
    }

    if (showTocSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTocSheet = false },
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Table of Contents",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    IconButton(onClick = { showTocSheet = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                HorizontalDivider()
                Spacer(Modifier.height(4.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().height(380.dp)) {
                    itemsIndexed(book.chapters) { idx, ch ->
                        val isCurrent = idx == chapterIndex
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = ch.title,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            supportingContent = {
                                Text("Chapter ${idx + 1}", style = MaterialTheme.typography.labelSmall)
                            },
                            trailingContent = if (isCurrent) {
                                {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "Current chapter",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            modifier = Modifier.clickable {
                                selectChapter(idx)
                                showTocSheet = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineSanitizedWebView(
    html: String,
    darkBackground: Boolean,
    initialScrollFraction: Float,
    onScrollFractionChanged: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var lastLoadedHtml by remember { mutableStateOf<String?>(null) }
    var pendingRestoreFraction by remember(html) { mutableFloatStateOf(initialScrollFraction) }
    // A missing, disabled or mid-update Android System WebView makes WebView(ctx) throw.
    var webViewUnavailable by remember { mutableStateOf(false) }
    val bgColorInt = if (darkBackground) AndroidColor.parseColor("#18181B") else AndroidColor.parseColor("#FBFAF7")

    if (webViewUnavailable) {
        Box(modifier.padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "This book needs Android System WebView, which isn't available on this device right now. " +
                    "Install or update it from the Play Store, then reopen the book.",
                color = if (darkBackground) Color.White else Color.Black
            )
        }
    } else {
        AndroidView<View>(
            modifier = modifier,
            factory = { ctx ->
                try {
                    createSanitizedWebView(ctx, bgColorInt, { pendingRestoreFraction }, { pendingRestoreFraction = it }, onScrollFractionChanged)
                } catch (e: RuntimeException) {
                    Log.w("EpubReaderView", "WebView unavailable", e)
                    webViewUnavailable = true
                    View(ctx)
                }
            },
            update = { view ->
                val webView = view as? WebView ?: return@AndroidView
                webView.setBackgroundColor(bgColorInt)
                if (lastLoadedHtml != html) {
                    lastLoadedHtml = html
                    webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                }
            },
            onRelease = { view ->
                val webView = view as? WebView ?: return@AndroidView
                webView.setOnScrollChangeListener(null)
                webView.webViewClient = WebViewClient()
                webView.stopLoading()
                webView.destroy()
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createSanitizedWebView(
    ctx: Context,
    bgColorInt: Int,
    pendingRestoreFraction: () -> Float,
    clearPendingRestore: (Float) -> Unit,
    onScrollFractionChanged: (Float) -> Unit
): WebView =
    WebView(ctx).apply {
        setBackgroundColor(bgColorInt)
        settings.apply {
            javaScriptEnabled = false
            domStorageEnabled = false
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            blockNetworkImage = true
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            setGeolocationEnabled(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                // Block all navigation (external, javascript:, file:, intent:)
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                // The chapter and its images are inlined as data: URLs, which carry their own bytes.
                // Newer WebViews route even the main data: page through here, so let data: pass and
                // reject everything else (network, file, content).
                if (request?.url?.scheme.equals("data", ignoreCase = true)) return null
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    403,
                    "Blocked",
                    emptyMap(),
                    ByteArrayInputStream(ByteArray(0))
                )
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val frac = pendingRestoreFraction()
                if (view != null && frac > 0.01f) {
                    view.post {
                        val maxScroll = ((view.contentHeight * view.resources.displayMetrics.density).toInt() - view.height).coerceAtLeast(0)
                        if (maxScroll > 0) {
                            view.scrollTo(0, (maxScroll * frac).toInt().coerceIn(0, maxScroll))
                        }
                    }
                    clearPendingRestore(0f)
                }
            }
        }
        setOnScrollChangeListener { v, _, scrollY, _, _ ->
            val wv = v as WebView
            // Older WebViews fire scroll events while detaching; never write state mid-teardown.
            if (!wv.isAttachedToWindow) return@setOnScrollChangeListener
            val maxScroll = ((wv.contentHeight * wv.resources.displayMetrics.density).toInt() - wv.height).coerceAtLeast(0)
            if (maxScroll > 0) {
                onScrollFractionChanged((scrollY.toFloat() / maxScroll.toFloat()).coerceIn(0f, 1f))
            }
        }
    }
