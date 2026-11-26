package com.prince.clearit.data.video

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.CompressionPlan
import com.prince.clearit.domain.model.CompressionPreset
import com.prince.clearit.domain.model.CustomOptions
import com.prince.clearit.domain.model.VideoSource
import com.prince.clearit.domain.usecase.CompressionPlanner
import com.prince.clearit.feature.compression.CompressionService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

enum class ItemStatus { WAITING, RUNNING, DONE, FAILED, CANCELLED }
enum class ItemError { NOT_ENOUGH_SPACE, CODEC, IO, MEMORY, UNKNOWN }

/** Everything below is measured from the finished file, never predicted. */
data class CompressionResult(
    val outputUri: String,
    val outputName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val verified: Boolean,
) {
    val savedBytes: Long get() = originalBytes - outputBytes
}

data class ItemState(
    val source: VideoSource,
    val plan: CompressionPlan,
    val status: ItemStatus = ItemStatus.WAITING,
    val progress: Float = 0f,
    val result: CompressionResult? = null,
    val error: ItemError? = null,
    val discarded: Boolean = false,
)

data class BatchState(val items: List<ItemState>, val active: Boolean) {
    val doneCount: Int get() = items.count { it.status == ItemStatus.DONE }
    val overallProgress: Float
        get() = if (items.isEmpty()) 0f else items.sumOf { i ->
            when (i.status) { ItemStatus.DONE, ItemStatus.FAILED, ItemStatus.CANCELLED -> 1.0; ItemStatus.RUNNING -> i.progress.toDouble(); else -> 0.0 }
        }.toFloat() / items.size
}

/**
 * Runs the compression queue one video at a time with Media3 Transformer (which must live on a Looper thread, so
 * work is driven from Main). A foreground service keeps the process alive when the app is in the background.
 * Output is written to the app cache first, copied into MediaStore (Movies/Clearit), then verified. The original
 * file is never touched.
 */
@OptIn(UnstableApi::class)
@Singleton
class CompressionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
    private val encoderSupport: EncoderSupport,
) {
    private val _state = MutableStateFlow<BatchState?>(null)
    val state: StateFlow<BatchState?> = _state.asStateFlow()
    private var job: Job? = null

    /**
     * Last line of defence: anything that escapes a coroutine in this scope (a codec or GL error, a bad provider...)
     * would otherwise reach the thread's uncaught-exception handler and close the app. Instead, whatever was still
     * queued or running is marked failed and the user sees an error on the item.
     */
    private val safetyNet = CoroutineExceptionHandler { _, _ ->
        _state.update { s ->
            s?.copy(active = false, items = s.items.map {
                if (it.status == ItemStatus.WAITING || it.status == ItemStatus.RUNNING) it.copy(status = ItemStatus.FAILED, error = ItemError.UNKNOWN) else it
            })
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + safetyNet)

    val isRunning: Boolean get() = job?.isActive == true

    fun start(sources: List<VideoSource>, preset: CompressionPreset, custom: CustomOptions) {
        if (isRunning || sources.isEmpty()) return
        val cap = encoderSupport.maxEncodeHeight
        _state.value = BatchState(sources.map { ItemState(it, CompressionPlanner.plan(it, preset, custom, cap)) }, active = true)
        try {
            ContextCompat.startForegroundService(context, Intent(context, CompressionService::class.java))
        } catch (_: Exception) { /* e.g. background-start restrictions: still works while the app stays open */ }
        job = scope.launch {
            try {
                for (i in sources.indices) runItem(i)
            } finally {
                _state.update { s ->
                    s?.copy(active = false, items = s.items.map {
                        if (it.status == ItemStatus.WAITING || it.status == ItemStatus.RUNNING) it.copy(status = ItemStatus.CANCELLED) else it
                    })
                }
            }
        }
    }

    fun cancel() { job?.cancel() }

    /** Forget the finished batch (results stay in the gallery). */
    fun clear() { if (!isRunning) _state.value = null }

    /** Deletes a compressed copy this app created (allowed without a prompt because Clearit owns it). */
    suspend fun discard(index: Int) {
        val r = _state.value?.items?.getOrNull(index)?.result ?: return
        val removed = withContext(io) { runCatching { context.contentResolver.delete(Uri.parse(r.outputUri), null, null) > 0 }.getOrDefault(false) }
        if (removed) update(index) { it.copy(discarded = true) }
    }

    private fun update(i: Int, f: (ItemState) -> ItemState) =
        _state.update { s -> s?.copy(items = s.items.mapIndexed { idx, it -> if (idx == i) f(it) else it }) }

    private suspend fun runItem(i: Int) {
        val item = _state.value?.items?.getOrNull(i) ?: return
        update(i) { it.copy(status = ItemStatus.RUNNING, progress = 0f) }
        val dir = File(context.cacheDir, "compress").apply { mkdirs() }
        val temp = File(dir, "${UUID.randomUUID()}.mp4")
        try {
            // Temp file + final copy can briefly coexist, so require room for about two outputs plus a margin.
            val expected = item.plan.estimatedBytes ?: (item.source.sizeBytes / 2)
            if (dir.usableSpace < expected * 22 / 10 + (32L shl 20)) throw NotEnoughSpace()

            transform(item.source, item.plan, temp) { p -> update(i) { it.copy(progress = p) } }
            val outBytes = temp.length()
            val saved = withContext(io) { saveToMediaStore(temp, outputName(item.source.name)) }
            val ok = withContext(io) { verify(saved.first, item.source) }
            update(i) {
                it.copy(
                    status = ItemStatus.DONE, progress = 1f,
                    result = CompressionResult(saved.first.toString(), saved.second, item.source.sizeBytes, outBytes, ok),
                )
            }
        } catch (e: CancellationException) {
            update(i) { it.copy(status = ItemStatus.CANCELLED) }
            throw e
        } catch (e: Throwable) {
            // Throwable on purpose: an OutOfMemoryError or a native codec Error on a 2K/4K video must fail this one
            // item, not take the whole app down.
            update(i) { it.copy(status = ItemStatus.FAILED, error = classify(e)) }
        } finally {
            temp.delete()
        }
    }

    private class NotEnoughSpace : IOException("Not enough free space")

    private fun classify(e: Throwable): ItemError = when {
        e is NotEnoughSpace -> ItemError.NOT_ENOUGH_SPACE
        e is ExportException && e.errorCode in codecErrors -> ItemError.CODEC
        e is ExportException || e is IOException -> ItemError.IO
        e is OutOfMemoryError -> ItemError.MEMORY
        else -> ItemError.UNKNOWN
    }

    private val codecErrors = setOf(
        ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FAILED,
        ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, ExportException.ERROR_CODE_ENCODER_INIT_FAILED,
        ExportException.ERROR_CODE_ENCODING_FAILED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
    )

    private suspend fun transform(src: VideoSource, plan: CompressionPlan, out: File, onProgress: (Float) -> Unit) =
        suspendCancellableCoroutine<Unit> { cont ->
            var poll: Job? = null
            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    poll?.cancel(); if (cont.isActive) cont.resume(Unit)
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    poll?.cancel(); if (cont.isActive) cont.resumeWithException(exportException)
                }
            }
            val encoder = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(plan.videoBitrate).build())
                .build()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264) // H.264 plays everywhere; smaller HEVC output is not worth broken playback
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoder)
                .addListener(listener)
                .build()
            val videoEffects = if (plan.scales) listOf(Presentation.createForHeight(plan.targetHeight)) else emptyList()
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(src.uri))
                .setEffects(Effects(emptyList(), videoEffects))
                .build()
            transformer.start(edited, out.absolutePath)

            // Real progress from the transformer itself, polled; only reported when it says it is available.
            poll = scope.launch {
                val holder = ProgressHolder()
                while (isActive) {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    delay(400)
                }
            }
            cont.invokeOnCancellation {
                poll?.cancel()
                Handler(Looper.getMainLooper()).post { transformer.cancel() }
            }
        }

    private fun outputName(original: String): String = original.substringBeforeLast('.', original).take(120) + "_compressed.mp4"

    /** Returns the new item's URI and the display name MediaStore actually assigned (it renames on collision). */
    @Suppress("DEPRECATION")
    private fun saveToMediaStore(file: File, displayName: String): Pair<Uri, String> {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Clearit")
                put(MediaStore.Video.Media.IS_PENDING, 1) // hidden from other apps until fully written
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Clearit").apply { mkdirs() }
                put(MediaStore.Video.Media.DATA, File(dir, displayName).absolutePath)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("MediaStore insert failed")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("Cannot open output")
            out.use { o -> file.inputStream().use { it.copyTo(o) } }
            if (Build.VERSION.SDK_INT >= 29) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            }
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        var name = displayName
        var path: String? = null
        resolver.query(uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) { c.getString(0)?.let { name = it }; path = c.getString(1) }
        }
        if (Build.VERSION.SDK_INT < 29) path?.let { MediaScannerConnection.scanFile(context, arrayOf(it), arrayOf("video/mp4"), null) }
        return uri to name
    }

    /** Output must be a playable video whose duration matches the source (within 3%, at least 1 s of slack). */
    private fun verify(uri: Uri, src: VideoSource): Boolean {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            w > 0 && h > 0 && d > 0 && (src.durationMs <= 0 || abs(d - src.durationMs) <= maxOf(1000L, src.durationMs * 3 / 100))
        } catch (_: Exception) { false } finally { runCatching { r.release() } }
    }
}
