package com.bhuvan.dox.data

/** The five document kinds Dox supports. */
enum class DocType(val label: String, val ext: String, val mime: String) {
    DOCX("Word document", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    XLSX("Excel spreadsheet", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PPTX("PowerPoint presentation", "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    PDF("PDF document", "pdf", "application/pdf"),
    TXT("Text file", "txt", "text/plain");

    companion object {
        /** Passed to the system file picker so it only offers supported files. */
        val pickerMimeTypes: Array<String> = entries.map { it.mime }.toTypedArray()

        fun detect(fileName: String, mime: String?): DocType? =
            entries.firstOrNull { fileName.endsWith(".${it.ext}", ignoreCase = true) }
                ?: entries.firstOrNull { it.mime == mime }
    }
}

/**
 * One file Dox knows about. A file lives in the app's list while it is a recent
 * ([lastOpened] != null) and/or a favourite ([favouritedAt] != null).
 */
data class DoxFile(
    val uri: String,
    val name: String,
    val type: DocType,
    val size: Long,
    val lastModified: Long,
    val lastOpened: Long? = null,
    val favouritedAt: Long? = null,
) {
    val isRecent get() = lastOpened != null
    val isFavourite get() = favouritedAt != null

    /** "Report.docx" -> "Report" */
    val baseName get() = if (name.contains('.')) name.substringBeforeLast('.') else name

    /** The extension the file really has (keeps ".DOCX" upper-case if that's what it is). */
    val extension get() = if (name.contains('.')) name.substringAfterLast('.') else type.ext
}
