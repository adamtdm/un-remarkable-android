package com.unremarkable.android.render

/** Word/PowerPoint/Excel/OpenDocument files. The phone has no Office engine, so a companion converts them. */
object OfficeFormats {
    private val extensions = setOf("doc", "docx", "odt", "rtf", "ppt", "pptx", "odp", "xls", "xlsx", "ods")

    val mimeTypes = arrayOf(
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.oasis.opendocument.text",
        "application/rtf",
        "text/rtf",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.presentation",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.oasis.opendocument.spreadsheet"
    )

    fun isOffice(fileName: String): Boolean = fileName.substringAfterLast('.', "").lowercase() in extensions
}
