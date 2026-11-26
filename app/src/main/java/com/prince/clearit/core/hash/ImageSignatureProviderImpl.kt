package com.prince.clearit.core.hash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.prince.clearit.data.db.HashCacheDao
import com.prince.clearit.data.db.HashCacheEntity
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.ImageSignature
import com.prince.clearit.domain.repository.ImageSignatureProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Decodes a downscaled (~256 px) bitmap, never the full photo, then derives dHash and sharpness. */
@Singleton
class ImageSignatureProviderImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: HashCacheDao,
    @IoDispatcher private val io: CoroutineDispatcher,
) : ImageSignatureProvider {

    override suspend fun signature(item: FileItem): ImageSignature? = withContext(io) {
        val cached = dao.find(item.id, item.size, item.dateModifiedSec)
        if (cached?.perceptualHash != null && cached.sharpness != null) {
            return@withContext ImageSignature(cached.perceptualHash, cached.sharpness)
        }
        val sig = compute(Uri.parse(item.uri)) ?: return@withContext null
        val row = cached ?: HashCacheEntity(item.id, item.size, item.dateModifiedSec)
        dao.upsert(row.copy(perceptualHash = sig.dHash, sharpness = sig.sharpness))
        sig
    }

    private fun compute(uri: Uri): ImageSignature? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 256) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            bmp?.let { analyse(it) }
        }
    } catch (_: IOException) { null } catch (_: SecurityException) { null } catch (_: OutOfMemoryError) { null }

    private fun analyse(bmp: Bitmap): ImageSignature {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        val sharp = PerceptualHash.laplacianVariance(IntArray(px.size) { PerceptualHash.luma(px[it]) }, w, h)
        val small = Bitmap.createScaledBitmap(bmp, 9, 8, true)
        val sp = IntArray(72).also { small.getPixels(it, 0, 9, 0, 0, 9, 8) }
        val hash = PerceptualHash.dHash(IntArray(72) { PerceptualHash.luma(sp[it]) })
        if (small !== bmp) small.recycle()
        bmp.recycle()
        return ImageSignature(hash, sharp)
    }
}
