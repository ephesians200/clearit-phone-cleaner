package com.prince.clearit.data.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.prince.clearit.core.media.FileKinds
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileKind
import com.prince.clearit.domain.model.FileSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Lists images, video and audio via MediaStore (trashed and pending items are excluded by default).
 * Non-media files (documents, APKs, archives) are only listed on Android 8–9, where MediaStore.Files exposes
 * them; from Android 10 they must come from user-granted SAF folders.
 */
@Singleton
class MediaStoreScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun scan(): List<FileItem> = withContext(io) {
        buildList {
            addAll(query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "img", FileKind.PHOTO, withDuration = false))
            addAll(query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "vid", FileKind.VIDEO, withDuration = true))
            addAll(query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "aud", FileKind.AUDIO, withDuration = true))
            if (Build.VERSION.SDK_INT < 29) {
                addAll(
                    query(
                        MediaStore.Files.getContentUri("external"), "file", null, withDuration = false,
                        selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_NONE}",
                    ),
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun query(
        uri: Uri, prefix: String, fixedKind: FileKind?, withDuration: Boolean, selection: String? = null,
    ): List<FileItem> {
        val modern = Build.VERSION.SDK_INT >= 29
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.MIME_TYPE)
            if (modern) add(MediaStore.MediaColumns.RELATIVE_PATH) else add(MediaStore.MediaColumns.DATA)
            if (modern && withDuration) add(MediaStore.MediaColumns.DURATION)
        }.toTypedArray()

        val out = ArrayList<FileItem>()
        try {
            context.contentResolver.query(uri, projection, selection, null, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iDate = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val iPath = c.getColumnIndexOrThrow(if (modern) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA)
                val iDur = if (modern && withDuration) c.getColumnIndex(MediaStore.MediaColumns.DURATION) else -1
                var n = 0
                while (c.moveToNext()) {
                    if (++n % 2000 == 0) currentCoroutineContext().ensureActive()
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: continue
                    val mime = c.getString(iMime)
                    val rawPath = c.getString(iPath)
                    val rel = if (modern) rawPath else rawPath?.substringAfter("/storage/emulated/0/", "")?.substringBeforeLast('/', "")?.let { "$it/" }
                    out += FileItem(
                        id = "$prefix:$id",
                        uri = ContentUris.withAppendedId(uri, id).toString(),
                        name = name,
                        size = c.getLong(iSize),
                        dateModifiedSec = c.getLong(iDate),
                        mime = mime,
                        kind = fixedKind ?: FileKinds.classify(name, mime),
                        source = FileSource.MEDIASTORE,
                        relativePath = rel,
                        durationMs = if (iDur >= 0 && !c.isNull(iDur)) c.getLong(iDur) else null,
                    )
                }
            }
        } catch (_: SecurityException) {
            // Permission revoked mid-scan: return what we have.
        }
        return out
    }
}
