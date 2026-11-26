package com.prince.clearit.data.video

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileKind
import com.prince.clearit.domain.model.FileSource
import com.prince.clearit.domain.model.VideoSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The Photo Picker hands back picker/document URIs, which the system trash request cannot take. This finds the real
 * MediaStore row for a picked video: by its id when the URI carries one, otherwise by an exact name + size match that
 * must be unique. If it cannot be found with certainty it returns null and nothing is ever trashed by guesswork.
 */
@Singleton
class OriginalLocator @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    private val columns = arrayOf(
        MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DATE_MODIFIED, MediaStore.Video.Media.MIME_TYPE,
    )

    suspend fun locate(source: VideoSource): FileItem? = withContext(io) {
        try {
            val uri = Uri.parse(source.uri)
            val id = when {
                uri.authority == MediaStore.AUTHORITY && uri.pathSegments.contains("video") && uri.pathSegments.contains("media") ->
                    uri.lastPathSegment?.toLongOrNull()
                uri.authority == "com.android.providers.media.documents" ->
                    DocumentsContract.getDocumentId(uri).takeIf { it.startsWith("video:") }?.substringAfter(':')?.toLongOrNull()
                else -> null
            }
            if (id != null) query("${MediaStore.Video.Media._ID} = ?", arrayOf(id.toString())).singleOrNull()
            else if (source.sizeBytes > 0) {
                query("${MediaStore.Video.Media.DISPLAY_NAME} = ? AND ${MediaStore.Video.Media.SIZE} = ?", arrayOf(source.name, source.sizeBytes.toString()))
                    .singleOrNull() // exactly one match, or we do not guess
            } else null
        } catch (_: Exception) { null }
    }

    private fun query(selection: String, args: Array<String>): List<FileItem> {
        val out = ArrayList<FileItem>()
        context.contentResolver.query(base, columns, selection, args, null)?.use { c ->
            while (c.moveToNext() && out.size < 3) {
                val id = c.getLong(0)
                out += FileItem(
                    id = "vid:$id", uri = ContentUris.withAppendedId(base, id).toString(), name = c.getString(1) ?: "video",
                    size = c.getLong(2), dateModifiedSec = c.getLong(3), mime = c.getString(4), kind = FileKind.VIDEO, source = FileSource.MEDIASTORE,
                )
            }
        }
        return out
    }
}
