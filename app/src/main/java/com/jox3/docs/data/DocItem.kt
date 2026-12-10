package com.jox3.docs.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DocType(val label: String, val color: Long) {
    PDF("PDF", 0xFFE53935),
    WORD("DOC", 0xFF1E88E5),
    EXCEL("XLS", 0xFF2E7D32),
    TEXT("TXT", 0xFF546E7A),
    IMAGE("IMG", 0xFF8E24AA),
    OTHER("ARCH", 0xFF757575),
}

private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
private val wordExt = setOf("doc", "docx", "odt", "rtf")
private val excelExt = setOf("xls", "xlsx", "ods", "csv")
private val textExt = setOf(
    "txt", "log", "md", "json", "xml", "html", "htm", "ini", "cfg", "conf",
    "yml", "yaml", "kt", "java", "py", "js", "css", "sql", "sh", "m3u", "m3u8", "srt",
)

fun detectType(name: String, mime: String?): DocType {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val m = mime?.lowercase(Locale.ROOT) ?: ""
    return when {
        m == "application/pdf" || ext == "pdf" -> DocType.PDF
        m.startsWith("image/") || ext in imageExt -> DocType.IMAGE
        ext in wordExt || m.contains("wordprocessingml") || m == "application/msword" -> DocType.WORD
        ext in excelExt || m.contains("spreadsheetml") || m.contains("ms-excel") ||
            m == "text/csv" || m == "text/comma-separated-values" || m.contains("opendocument.spreadsheet") -> DocType.EXCEL
        ext in textExt || m.startsWith("text/") || m == "application/json" -> DocType.TEXT
        else -> DocType.OTHER
    }
}

data class DocItem(
    val uri: String,
    val name: String,
    val mime: String,
    val size: Long,
    val time: Long,
) {
    val type: DocType get() = detectType(name, mime)
}

fun formatSize(bytes: Long): String = when {
    bytes < 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

private val dateFormat = SimpleDateFormat("d MMM yyyy, h:mm a", Locale("es", "CO"))

fun formatDate(time: Long): String = if (time <= 0) "" else dateFormat.format(Date(time))
