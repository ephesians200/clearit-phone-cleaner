package com.prince.clearit.data.reader

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.prince.clearit.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

data class UriMeta(val name: String, val size: Long?, val mime: String?)

@Singleton
class UriMetaResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    /** Names come from other apps: keep only the last path segment and cap the length. */
    suspend fun resolve(uri: Uri, hintName: String?, hintMime: String?): UriMeta = withContext(io) {
        var name = hintName
        var size: Long? = null
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0 && !c.isNull(i)) name = c.getString(i)
                    val j = c.getColumnIndex(OpenableColumns.SIZE)
                    if (j >= 0 && !c.isNull(j)) size = c.getLong(j)
                }
            }
        } catch (_: Exception) { /* provider without OpenableColumns: fall back to hints */ }
        val mime = hintMime ?: try { context.contentResolver.getType(uri) } catch (_: Exception) { null }
        val clean = (name ?: uri.lastPathSegment ?: "file").substringAfterLast('/').take(200).ifBlank { "file" }
        UriMeta(clean, size, mime)
    }
}
