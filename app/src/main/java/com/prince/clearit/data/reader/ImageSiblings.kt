package com.prince.clearit.data.reader

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.prince.clearit.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

data class ImageSet(val uris: List<String>, val startIndex: Int)

/** Finds the other images in the same MediaStore album/folder so the viewer can swipe between them. */
@Singleton
class ImageSiblings @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun find(uri: Uri): ImageSet = withContext(io) {
        val single = ImageSet(listOf(uri.toString()), 0)
        if (uri.authority != MediaStore.AUTHORITY) return@withContext single // SAF/other providers: no folder listing
        try {
            val resolver = context.contentResolver
            val bucket = resolver.query(uri, arrayOf(MediaStore.Images.Media.BUCKET_ID), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
            } ?: return@withContext single
            val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val uris = ArrayList<String>()
            resolver.query(
                base, arrayOf(MediaStore.Images.Media._ID), "${MediaStore.Images.Media.BUCKET_ID} = ?", arrayOf(bucket),
                "${MediaStore.Images.Media.DISPLAY_NAME} COLLATE NOCASE ASC",
            )?.use { c -> while (c.moveToNext() && uris.size < 2000) uris += ContentUris.withAppendedId(base, c.getLong(0)).toString() }
            val id = uri.lastPathSegment
            val idx = uris.indexOfFirst { it.substringAfterLast('/') == id }
            if (idx < 0) single else ImageSet(uris, idx)
        } catch (_: Exception) { single }
    }
}
