package com.prince.clearit.data.video

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.VideoSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

@Singleton
class VideoMetadataReader @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    /** Reads size, duration, dimensions (rotation-corrected) and bit rate. Null if this is not a readable video. */
    suspend fun read(uri: Uri): VideoSource? = withContext(io) {
        var name = "video.mp4"
        var size = 0L
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) name = c.getString(0).substringAfterLast('/').take(200)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (_: Exception) { }

        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            fun meta(k: Int) = r.extractMetadata(k)
            if (meta(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == null) return@withContext null
            var w = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) { val t = w; w = h; h = t } // phones often store portrait video rotated
            val duration = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val bitrate = meta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
            if (size <= 0 && duration > 0 && bitrate > 0) size = duration * bitrate / 8000 // last-resort guess, only if the provider gave no size
            VideoSource(uri.toString(), name, size, duration, w, h, bitrate)
        } catch (_: Exception) { null } finally { runCatching { r.release() } }
    }
}
