package com.unremarkable.android.epub

import java.net.URLDecoder

/** ZIP names are literal. Decode references once, and never interpret the result as a URL or file. */
internal object EpubPathSafety {
    private fun unsafe(path: String) = path.isBlank() || path.startsWith('/') ||
        path.any { it.isISOControl() || it == '\\' || it == ':' }

    fun validEntry(name: String) = !unsafe(name) && name.split('/').none { it in listOf("", ".", "..") }

    fun resolve(baseFile: String, href: String): String? {
        val path = href.trim().substringBefore('#').substringBefore('?')
        val decoded = try {
            URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (unsafe(decoded) || '%' in decoded) return null
        val parts = baseFile.split('/').dropLast(1).toMutableList()
        for (part in decoded.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/").takeIf(::validEntry)
    }
}
