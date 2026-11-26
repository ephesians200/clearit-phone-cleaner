package com.prince.clearit.data.media

import android.app.usage.StorageStatsManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.CategoryUsage
import com.prince.clearit.domain.model.DeviceStorage
import com.prince.clearit.domain.model.FileCategory
import com.prince.clearit.domain.repository.StorageRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Singleton
class StorageRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : StorageRepository {

    override suspend fun deviceStorage(): DeviceStorage = withContext(io) {
        try {
            // StorageStatsManager reports the advertised capacity and counts reclaimable cache as free,
            // matching what system Settings shows.
            val stats = context.getSystemService(StorageStatsManager::class.java)
            DeviceStorage(
                totalBytes = stats.getTotalBytes(StorageManager.UUID_DEFAULT),
                freeBytes = stats.getFreeBytes(StorageManager.UUID_DEFAULT),
            )
        } catch (_: IOException) {
            val fs = StatFs(Environment.getDataDirectory().path)
            DeviceStorage(fs.totalBytes, fs.availableBytes)
        }
    }

    override suspend fun categoryUsage(): List<CategoryUsage> = withContext(io) {
        buildList {
            add(sum(FileCategory.PHOTOS, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
            add(sum(FileCategory.VIDEOS, MediaStore.Video.Media.EXTERNAL_CONTENT_URI))
            add(sum(FileCategory.AUDIO, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI))
            // From Android 13, MediaStore.Files only exposes media types to apps with READ_MEDIA_*, so documents
            // and APKs cannot be measured honestly without SAF folder access (added in Phase 2).
            if (Build.VERSION.SDK_INT < 33) {
                val files = MediaStore.Files.getContentUri("external")
                add(sum(FileCategory.DOCUMENTS, files, mimeSelection(DOC_MIMES), DOC_MIMES))
                add(sum(FileCategory.APKS, files, mimeSelection(APK_MIMES), APK_MIMES))
            }
        }
    }

    private fun mimeSelection(mimes: Array<String>) =
        "${MediaStore.Files.FileColumns.MIME_TYPE} IN (${mimes.joinToString(",") { "?" }})"

    private suspend fun sum(
        category: FileCategory,
        uri: Uri,
        selection: String? = null,
        args: Array<String>? = null,
    ): CategoryUsage {
        var bytes = 0L
        var count = 0
        try {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), selection, args, null)
                ?.use { c ->
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    while (c.moveToNext()) {
                        bytes += c.getLong(sizeCol)
                        if (++count % 2000 == 0) currentCoroutineContext().ensureActive()
                    }
                }
        } catch (_: SecurityException) {
            // Permission revoked mid-scan: report what we have (zero) rather than crash.
        }
        return CategoryUsage(category, bytes, count)
    }

    private companion object {
        val DOC_MIMES = arrayOf(
            "application/pdf", "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "text/plain", "text/csv",
        )
        val APK_MIMES = arrayOf("application/vnd.android.package-archive")
    }
}
