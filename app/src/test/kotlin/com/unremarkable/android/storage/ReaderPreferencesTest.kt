package com.unremarkable.android.storage

import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import com.unremarkable.android.render.DocumentExporter
import com.unremarkable.android.ui.screens.isHorizontalPageSwipe
import com.unremarkable.android.ui.screens.nextPageAfterTurn
import com.unremarkable.android.ui.screens.readerSpreadStart
import com.unremarkable.android.ui.theme.computeOnAccentColor
import com.unremarkable.android.ui.theme.normalizeAccentHex
import com.unremarkable.android.ui.theme.resolveAccentColors
import com.unremarkable.core.model.DocumentItem
import com.unremarkable.core.model.PageRef
import java.lang.reflect.Proxy
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ReaderPreferencesTest {
    private fun preferences(): SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when (method.name) {
                "putString", "putBoolean", "putInt", "putFloat", "putLong" -> { values[args[0] as String] = args[1]; proxy }
                "remove" -> { values.remove(args[0] as String); proxy }
                "commit" -> true
                else -> null
            }
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "edit" -> editor
                "getString", "getBoolean", "getInt", "getFloat", "getLong" -> values[args[0] as String] ?: args[1]
                "contains" -> values.containsKey(args[0])
                else -> null
            }
        } as SharedPreferences
    }

    @Test fun `preferences survive reopening without leaking to another file`() {
        val prefs = preferences()
        val settings = AppSettings(prefs)
        settings.pageTurnMode = PageTurnMode.SWIPE
        settings.setDocumentReadingMode("comic", "scroll")
        settings.setDocumentPageTurnMode("comic", PageTurnMode.BOTH)
        settings.setDocumentInvertPreference("comic", false)
        for (flag in listOf("fit_width", "dual_page", "rtl")) {
            settings.setDocumentReaderFlag("comic", flag, true)
        }
        settings.setDocumentReaderFlag("comic", "cover_alone", false)
        val reopened = AppSettings(prefs)
        assertEquals("scroll", reopened.getDocumentReadingMode("comic"))
        assertEquals(PageTurnMode.BOTH, reopened.getDocumentPageTurnMode("comic"))
        assertEquals(false, reopened.getDocumentInvertPreference("comic"))
        assertEquals("paged", reopened.getDocumentReadingMode("book"))
        assertEquals(PageTurnMode.SWIPE, reopened.getDocumentPageTurnMode("book"))
        assertNull(reopened.getDocumentInvertPreference("book"))
        for (flag in listOf("fit_width", "dual_page", "rtl")) {
            assertTrue(reopened.getDocumentReaderFlag("comic", flag))
            assertFalse(reopened.getDocumentReaderFlag("book", flag))
        }
        assertFalse(reopened.getDocumentReaderFlag("comic", "cover_alone"))
        assertTrue(reopened.getDocumentReaderFlag("book", "cover_alone"))
    }

    @Test fun `dark mode override supports Auto Always and Never per document`() {
        val prefs = preferences()
        val settings = AppSettings(prefs)
        assertEquals(DocumentDarkModeOverride.AUTO, settings.getDocumentDarkModeOverride("docA"))

        settings.setDocumentDarkModeOverride("docA", DocumentDarkModeOverride.ALWAYS)
        settings.setDocumentDarkModeOverride("docB", DocumentDarkModeOverride.NEVER)
        val reopened = AppSettings(prefs)
        assertEquals(DocumentDarkModeOverride.ALWAYS, reopened.getDocumentDarkModeOverride("docA"))
        assertEquals(DocumentDarkModeOverride.NEVER, reopened.getDocumentDarkModeOverride("docB"))
        assertEquals(DocumentDarkModeOverride.AUTO, reopened.getDocumentDarkModeOverride("docC"))

        reopened.setDocumentDarkModeOverride("docA", DocumentDarkModeOverride.AUTO)
        assertEquals(DocumentDarkModeOverride.AUTO, AppSettings(prefs).getDocumentDarkModeOverride("docA"))
        assertNull(AppSettings(prefs).getDocumentInvertPreference("docA"))
    }

    @Test fun `epub reading position and font scale persist per book`() {
        val prefs = preferences()
        val settings = AppSettings(prefs)
        settings.epubFontScale = 1.3f
        settings.setEpubChapter("book1", 4)
        settings.setEpubScrollFraction("book1", 0.42f)
        settings.setEpubPositionTimestamp("book1", 1_700_000_000_000L)
        settings.setEpubPreferOriginalLayout("book1", false)

        val reopened = AppSettings(prefs)
        assertEquals(1.3f, reopened.epubFontScale, 0.001f)
        assertEquals(4, reopened.getEpubChapter("book1"))
        assertEquals(0.42f, reopened.getEpubScrollFraction("book1"), 0.001f)
        assertEquals(1_700_000_000_000L, reopened.getEpubPositionTimestamp("book1"))
        assertFalse(reopened.getEpubPreferOriginalLayout("book1"))
        assertEquals(0, reopened.getEpubChapter("book2"))
        assertTrue(reopened.getEpubPreferOriginalLayout("book2"))
    }

    @Test fun `vertical scrolling on long pages is never treated as a horizontal page swipe`() {
        val threshold = 48f
        assertTrue(isHorizontalPageSwipe(dx = -120f, dy = 10f, thresholdPx = threshold))
        assertTrue(isHorizontalPageSwipe(dx = 120f, dy = -20f, thresholdPx = threshold))
        assertFalse(isHorizontalPageSwipe(dx = 20f, dy = -250f, thresholdPx = threshold))
        assertFalse(isHorizontalPageSwipe(dx = -90f, dy = -80f, thresholdPx = threshold))
        assertFalse(isHorizontalPageSwipe(dx = -140f, dy = 10f, thresholdPx = threshold, consumedByVerticalScroll = true))
        assertFalse(isHorizontalPageSwipe(dx = 30f, dy = 0f, thresholdPx = threshold))
    }

    @Test fun `cover offset preserves forward and backward spread boundaries`() {
        assertEquals(listOf(1, 2, 2, 4, 4, 6), (1..6).map { readerSpreadStart(it, true, true) })
        assertEquals(listOf(1, 1, 3, 3, 5, 5), (1..6).map { readerSpreadStart(it, true, false) })
        assertEquals((1..6).toList(), (1..6).map { readerSpreadStart(it, false, true) })
    }

    @Test fun `sequential page turns advance across every page and back in single and dual modes`() {
        // Single page: 1 -> 2 -> 3 -> 4 -> 5 -> 5 -> 4 -> 3 -> 2 -> 1
        var page = 1
        val forward = (1..5).map {
            page = nextPageAfterTurn(page, totalPages = 5, forward = true, isDualPageMode = false, coverAlone = true)
            page
        }
        assertEquals(listOf(2, 3, 4, 5, 5), forward)

        val backward = (1..5).map {
            page = nextPageAfterTurn(page, totalPages = 5, forward = false, isDualPageMode = false, coverAlone = true)
            page
        }
        assertEquals(listOf(4, 3, 2, 1, 1), backward)

        // Dual page with cover alone (6 pages): 1 -> 2(2-3) -> 4(4-5) -> 6 -> 4 -> 2 -> 1
        var dual = 1
        dual = nextPageAfterTurn(dual, 6, forward = true, isDualPageMode = true, coverAlone = true)
        assertEquals(2, dual)
        dual = nextPageAfterTurn(dual, 6, forward = true, isDualPageMode = true, coverAlone = true)
        assertEquals(4, dual)
        dual = nextPageAfterTurn(dual, 6, forward = true, isDualPageMode = true, coverAlone = true)
        assertEquals(6, dual)
        dual = nextPageAfterTurn(dual, 6, forward = false, isDualPageMode = true, coverAlone = true)
        assertEquals(4, dual)
        dual = nextPageAfterTurn(dual, 6, forward = false, isDualPageMode = true, coverAlone = true)
        assertEquals(2, dual)
        dual = nextPageAfterTurn(dual, 6, forward = false, isDualPageMode = true, coverAlone = true)
        assertEquals(1, dual)
    }

    @Test fun `resolvePdfPageIndex handles explicit redir and out-of-range fallback cleanly`() {
        val docWithBlankInsert = DocumentItem(
            id = "pdf-1",
            visibleName = "Book",
            fileType = "pdf",
            pages = listOf(PageRef("p0", 0), PageRef("blank", -1), PageRef("p1", 1))
        )
        assertEquals(0, DocumentExporter.resolvePdfPageIndex(docWithBlankInsert, 0))
        assertEquals(-1, DocumentExporter.resolvePdfPageIndex(docWithBlankInsert, 1))
        assertEquals(1, DocumentExporter.resolvePdfPageIndex(docWithBlankInsert, 2))
        // If PDF has more pages than stubbed metadata list, fall back to pageIdx
        assertEquals(3, DocumentExporter.resolvePdfPageIndex(docWithBlankInsert, 3))
    }

    @Test fun `accent colour presets persist and resolve across normal and experimental UI`() {
        val prefs = preferences()
        val settings = AppSettings(prefs)
        assertEquals(AccentColorPreset.DEFAULT, settings.accentColorPreset)

        settings.accentColorPreset = AccentColorPreset.COBALT
        settings.customAccentHex = "#12ab34"
        val reopened = AppSettings(prefs)
        assertEquals(AccentColorPreset.COBALT, reopened.accentColorPreset)
        assertEquals("#12ab34", reopened.customAccentHex)

        // Default adapts: Normal UI -> monochrome ink; Experimental UI -> signature Rose
        val normalDefaultDark = resolveAccentColors(AccentColorPreset.DEFAULT, "#FF4D94", darkTheme = true, experimentalUi = false)
        assertEquals(Color(0xFFF5F4EF), normalDefaultDark.accent)

        val expDefaultDark = resolveAccentColors(AccentColorPreset.DEFAULT, "#FF4D94", darkTheme = true, experimentalUi = true)
        assertEquals(Color(0xFFFF4D94), expDefaultDark.accent)
        assertEquals(Color(0xFF0B0B0C), expDefaultDark.onAccent)

        // Cobalt resolves identically across both UIs in light mode with white contrast text
        val normalCobaltLight = resolveAccentColors(AccentColorPreset.COBALT, "#FF4D94", darkTheme = false, experimentalUi = false)
        val expCobaltLight = resolveAccentColors(AccentColorPreset.COBALT, "#FF4D94", darkTheme = false, experimentalUi = true)
        assertEquals(Color(0xFF1D5CE6), normalCobaltLight.accent)
        assertEquals(normalCobaltLight.accent, expCobaltLight.accent)
        assertEquals(Color.White, normalCobaltLight.onAccent)

        // Custom hex normalization and WCAG luminance contrast
        assertEquals("#112233", normalizeAccentHex("123"))
        assertEquals("#FFEA00", normalizeAccentHex(" #ffea00 "))
        val brightCustom = resolveAccentColors(AccentColorPreset.CUSTOM, "#FFEA00", darkTheme = true, experimentalUi = true)
        assertEquals(Color(0xFF0B0B0C), brightCustom.onAccent)
        assertEquals(Color.White, computeOnAccentColor(Color(0xFF112233)))
    }
}
