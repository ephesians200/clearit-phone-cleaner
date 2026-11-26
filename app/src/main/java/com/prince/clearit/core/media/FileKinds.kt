package com.prince.clearit.core.media

import com.prince.clearit.domain.model.FileKind

object FileKinds {
    private val documents = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "md", "rtf", "odt", "epub")
    private val archives = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2")

    fun classify(name: String, mime: String?): FileKind {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext == "apk" || mime == "application/vnd.android.package-archive" -> FileKind.APK
            ext in archives -> FileKind.ARCHIVE
            ext in documents -> FileKind.DOCUMENT
            mime?.startsWith("image/") == true -> FileKind.PHOTO
            mime?.startsWith("video/") == true -> FileKind.VIDEO
            mime?.startsWith("audio/") == true -> FileKind.AUDIO
            mime == "application/pdf" -> FileKind.DOCUMENT
            else -> FileKind.OTHER
        }
    }
}
