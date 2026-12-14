package com.unremarkable.android.storage

import android.content.Context
import android.content.SharedPreferences
import com.unremarkable.core.model.DeviceProfile

enum class ThemeMode {
    SYSTEM, DARK, LIGHT
}

enum class PageTurnMode {
    SWIPE, TAP, BOTH
}

enum class DocumentDarkModeOverride(val label: String) {
    AUTO("Auto"),
    ALWAYS("Always invert"),
    NEVER("Never")
}

enum class AccentColorPreset(val id: String, val label: String) {
    DEFAULT("default", "Default"),
    ROSE("rose", "Rose"),
    COBALT("cobalt", "Cobalt"),
    EMERALD("emerald", "Emerald"),
    AMBER("amber", "Amber"),
    VIOLET("violet", "Violet"),
    CORAL("coral", "Coral"),
    TEAL("teal", "Teal"),
    MONO("mono", "Ink"),
    CUSTOM("custom", "Custom");

    companion object {
        fun fromId(id: String?): AccentColorPreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}

class AppSettings internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("rm_app_settings", Context.MODE_PRIVATE))

    var pageTurnMode: PageTurnMode
        get() {
            val name = prefs.getString("page_turn_mode", PageTurnMode.SWIPE.name) ?: PageTurnMode.SWIPE.name
            return try {
                PageTurnMode.valueOf(name)
            } catch (_: Exception) {
                PageTurnMode.SWIPE
            }
        }
        set(value) {
            prefs.edit().putString("page_turn_mode", value.name).apply()
        }

    var themeMode: ThemeMode
        get() {
            val name = prefs.getString("theme_mode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
            return try {
                ThemeMode.valueOf(name)
            } catch (e: Exception) {
                ThemeMode.SYSTEM
            }
        }
        set(value) {
            prefs.edit().putString("theme_mode", value.name).apply()
        }

    var defaultDeviceProfile: DeviceProfile
        get() {
            val id = prefs.getString("device_profile", DeviceProfile.PAPER_PRO.id) ?: DeviceProfile.PAPER_PRO.id
            return DeviceProfile.fromId(id)
        }
        set(value) {
            prefs.edit().putString("device_profile", value.id).apply()
        }

    var autoSyncOnStart: Boolean
        get() = prefs.getBoolean("auto_sync", true)
        set(value) {
            prefs.edit().putBoolean("auto_sync", value).apply()
        }

    var backgroundSyncEnabled: Boolean
        get() = prefs.getBoolean("background_sync_enabled", false)
        set(value) {
            prefs.edit().putBoolean("background_sync_enabled", value).apply()
        }

    var isSidebarMinimized: Boolean
        get() = prefs.getBoolean("sidebar_minimized", false)
        set(value) {
            prefs.edit().putBoolean("sidebar_minimized", value).apply()
        }

    var isGridView: Boolean
        get() = prefs.getBoolean("library_grid_view", true)
        set(value) {
            prefs.edit().putBoolean("library_grid_view", value).apply()
        }

    var lastWebClipFolderId: String
        get() = prefs.getString("last_web_clip_folder_id", "").orEmpty()
        set(value) {
            prefs.edit().putString("last_web_clip_folder_id", value).apply()
        }

    var experimentalMacUi: Boolean
        get() = prefs.getBoolean("experimental_mac_ui", false)
        set(value) {
            prefs.edit().putBoolean("experimental_mac_ui", value).apply()
        }

    var accentColorPreset: AccentColorPreset
        get() = AccentColorPreset.fromId(prefs.getString("accent_color_preset", AccentColorPreset.DEFAULT.id))
        set(value) {
            prefs.edit().putString("accent_color_preset", value.id).apply()
        }

    var customAccentHex: String
        get() = prefs.getString("accent_color_custom_hex", "#FF4D94") ?: "#FF4D94"
        set(value) {
            prefs.edit().putString("accent_color_custom_hex", value).apply()
        }

    var tasksNotebookSyncEnabled: Boolean
        get() = prefs.getBoolean("tasks_notebook_sync_enabled", true)
        set(value) {
            prefs.edit().putBoolean("tasks_notebook_sync_enabled", value).apply()
        }

    var defaultReadingMode: String
        get() = prefs.getString("default_reading_mode", "paged")?.takeIf { it in setOf("paged", "scroll") } ?: "paged"
        set(value) {
            val normalized = if (value in setOf("paged", "scroll")) value else "paged"
            prefs.edit().putString("default_reading_mode", normalized).apply()
        }

    fun getDocumentReadingMode(docId: String): String =
        prefs.getString("doc_reading_mode_$docId", defaultReadingMode)?.takeIf { it in setOf("paged", "scroll") } ?: defaultReadingMode

    fun setDocumentReadingMode(docId: String, mode: String) {
        require(mode in setOf("paged", "scroll"))
        prefs.edit().putString("doc_reading_mode_$docId", mode).apply()
    }

    fun getDocumentPageTurnMode(docId: String): PageTurnMode =
        runCatching { PageTurnMode.valueOf(prefs.getString("doc_turn_$docId", pageTurnMode.name)!!) }.getOrDefault(pageTurnMode)

    fun setDocumentPageTurnMode(docId: String, mode: PageTurnMode) {
        prefs.edit().putString("doc_turn_$docId", mode.name).apply()
    }

    fun getDocumentReaderFlag(docId: String, flag: String): Boolean =
        prefs.getBoolean("doc_reader_${flag}_$docId", flag == "cover_alone")

    fun setDocumentReaderFlag(docId: String, flag: String, value: Boolean) {
        require(flag in setOf("fit_width", "dual_page", "rtl", "cover_alone"))
        prefs.edit().putBoolean("doc_reader_${flag}_$docId", value).apply()
    }

    fun getDocumentInvertPreference(docId: String): Boolean? {
        if (docId.isBlank()) return null
        val key = "doc_invert_$docId"
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    }

    fun setDocumentInvertPreference(docId: String, invert: Boolean?) {
        if (docId.isBlank()) return
        val key = "doc_invert_$docId"
        if (invert == null) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putBoolean(key, invert).apply()
        }
    }

    fun getDocumentDarkModeOverride(docId: String): DocumentDarkModeOverride =
        when (getDocumentInvertPreference(docId)) {
            true -> DocumentDarkModeOverride.ALWAYS
            false -> DocumentDarkModeOverride.NEVER
            null -> DocumentDarkModeOverride.AUTO
        }

    fun setDocumentDarkModeOverride(docId: String, override: DocumentDarkModeOverride) {
        when (override) {
            DocumentDarkModeOverride.AUTO -> setDocumentInvertPreference(docId, null)
            DocumentDarkModeOverride.ALWAYS -> setDocumentInvertPreference(docId, true)
            DocumentDarkModeOverride.NEVER -> setDocumentInvertPreference(docId, false)
        }
    }

    var epubFontScale: Float
        get() = prefs.getFloat("epub_font_scale", 1.0f).coerceIn(0.7f, 2.0f)
        set(value) {
            prefs.edit().putFloat("epub_font_scale", value.coerceIn(0.7f, 2.0f)).apply()
        }

    fun getEpubChapter(docId: String): Int {
        if (docId.isBlank()) return 0
        return prefs.getInt("epub_chapter_$docId", 0).coerceAtLeast(0)
    }

    fun setEpubChapter(docId: String, chapter: Int) {
        if (docId.isBlank()) return
        prefs.edit().putInt("epub_chapter_$docId", chapter.coerceAtLeast(0)).apply()
    }

    fun getEpubScrollFraction(docId: String): Float {
        if (docId.isBlank()) return 0f
        return prefs.getFloat("epub_scroll_$docId", 0f).coerceIn(0f, 1f)
    }

    fun setEpubScrollFraction(docId: String, fraction: Float) {
        if (docId.isBlank()) return
        prefs.edit().putFloat("epub_scroll_$docId", fraction.coerceIn(0f, 1f)).apply()
    }

    fun getEpubPositionTimestamp(docId: String): Long {
        if (docId.isBlank()) return 0L
        return prefs.getLong("epub_time_$docId", 0L)
    }

    fun setEpubPositionTimestamp(docId: String, timestampMs: Long) {
        if (docId.isBlank()) return
        prefs.edit().putLong("epub_time_$docId", timestampMs).apply()
    }

    fun getEpubPreferOriginalLayout(docId: String): Boolean {
        if (docId.isBlank()) return true
        return prefs.getBoolean("epub_prefer_pdf_$docId", true)
    }

    fun setEpubPreferOriginalLayout(docId: String, preferPdf: Boolean) {
        if (docId.isBlank()) return
        prefs.edit().putBoolean("epub_prefer_pdf_$docId", preferPdf).apply()
    }
}
