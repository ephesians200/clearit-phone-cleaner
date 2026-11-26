package com.prince.clearit.core.media

enum class ReaderType { PDF, IMAGE, VIDEO, AUDIO, TEXT, HTML, DOCX, XLSX, PPTX, EPUB, ZIP, APK, UNSUPPORTED }

object ReaderTypes {
    private val image = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
    private val video = setOf("mp4", "mkv", "webm", "3gp", "mov", "m4v")
    private val audio = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr")
    private val text = setOf(
        "txt", "md", "markdown", "log", "json", "xml", "csv", "tsv", "css", "js", "ts", "kt", "kts",
        "java", "py", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "sh", "bat", "yml", "yaml", "toml",
        "ini", "conf", "properties", "gradle", "sql", "swift", "svg",
    )
    /** Legacy binary Office files and other formats Clearit does not render: offer "Open with another app". */
    private val external = setOf("doc", "xls", "ppt", "odt", "ods", "odp", "rtf", "dot", "xlt", "pot")

    private const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    private const val PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

    /** Extension wins over MIME because other apps often send "application/octet-stream" or a wrong type. */
    fun detect(name: String, mime: String?): ReaderType {
        val ext = name.substringAfterLast('.', "").lowercase()
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        return when {
            ext == "pdf" -> ReaderType.PDF
            ext == "apk" -> ReaderType.APK
            ext == "zip" -> ReaderType.ZIP
            ext == "docx" -> ReaderType.DOCX
            ext == "xlsx" -> ReaderType.XLSX
            ext == "pptx" -> ReaderType.PPTX
            ext == "epub" -> ReaderType.EPUB
            ext == "html" || ext == "htm" || ext == "xhtml" -> ReaderType.HTML
            ext in external -> ReaderType.UNSUPPORTED
            ext in image -> ReaderType.IMAGE
            ext in video -> ReaderType.VIDEO
            ext in audio -> ReaderType.AUDIO
            ext in text -> ReaderType.TEXT
            m == "application/pdf" -> ReaderType.PDF
            m == "application/vnd.android.package-archive" -> ReaderType.APK
            m == "application/zip" || m == "application/x-zip-compressed" -> ReaderType.ZIP
            m == DOCX -> ReaderType.DOCX
            m == XLSX -> ReaderType.XLSX
            m == PPTX -> ReaderType.PPTX
            m == "application/epub+zip" -> ReaderType.EPUB
            m == "text/html" || m == "application/xhtml+xml" -> ReaderType.HTML
            m == "image/svg+xml" -> ReaderType.TEXT
            m?.startsWith("image/") == true -> ReaderType.IMAGE
            m?.startsWith("video/") == true -> ReaderType.VIDEO
            m?.startsWith("audio/") == true -> ReaderType.AUDIO
            m?.startsWith("text/") == true || m == "application/json" || m == "application/xml" -> ReaderType.TEXT
            else -> ReaderType.UNSUPPORTED
        }
    }
}
