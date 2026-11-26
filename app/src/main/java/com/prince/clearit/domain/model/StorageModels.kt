package com.prince.clearit.domain.model

import com.prince.clearit.core.permissions.MediaAccess

/** Real device capacity numbers (never estimated). */
data class DeviceStorage(val totalBytes: Long, val freeBytes: Long) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
    val usedFraction: Float
        get() = if (totalBytes <= 0L) 0f else (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

enum class FileCategory { PHOTOS, VIDEOS, AUDIO, DOCUMENTS, APKS }

/** Bytes and item count MediaStore reports for a category, within the current access level. */
data class CategoryUsage(val category: FileCategory, val bytes: Long, val count: Int)

data class StorageOverview(
    val device: DeviceStorage,
    val categories: List<CategoryUsage>,
    val access: MediaAccess,
) {
    /** Categories Clearit cannot measure yet (e.g. documents on Android 13+ need folder access). */
    val unmeasured: List<FileCategory>
        get() = FileCategory.entries.filter { c -> categories.none { it.category == c } }
}
