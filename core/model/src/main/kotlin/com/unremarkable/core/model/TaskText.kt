package com.unremarkable.core.model

import java.util.Locale

object TaskText {
    const val GENERATED_TAG = "un-remarkable:generated-tasks"
    private val leadingMarkersRegex = Regex(
        """^(?:(?:[-•]\s+|\*\s*|(?:☐|☑)\s*|\[\s*[xX]?\s*\]\s*|(?:TODO|FIXME)\b\s*:\s*|(?:TODO|FIXME)\b\s+))+""",
        RegexOption.IGNORE_CASE
    )
    private val whitespaceRegex = Regex("""\s+""")

    fun cleanTaskText(text: String): String {
        var cleaned = text.replace("**", "").replace("__", "").trim()
        cleaned = leadingMarkersRegex.replace(cleaned, "")
        cleaned = whitespaceRegex.replace(cleaned, " ").trim()
        return cleaned.trimEnd('.').trim()
    }

    /**
     * Normalizes task text for identity & deduplication (matches webapp `task_rules.normalize_task_text`).
     */
    fun normalizeTaskText(text: String): String =
        cleanTaskText(text).lowercase(Locale.US)
}
