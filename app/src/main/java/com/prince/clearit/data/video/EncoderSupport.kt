package com.prince.clearit.data.video

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import com.prince.clearit.domain.usecase.CompressionPlanner
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What this phone's H.264 encoder can really produce. 4K and 2K encoding is common on flagships but missing on many
 * mid-range phones, and asking an encoder for a size it cannot do is a classic reason video exports fail. The answer
 * is computed once and used to grey out unsupported sizes and to cap every plan.
 */
@Singleton
class EncoderSupport @Inject constructor() {

    /** Tallest height in [CompressionPlanner.customHeights] (16:9, landscape and portrait) the encoder accepts. */
    val maxEncodeHeight: Int by lazy { compute() }

    fun supports(height: Int) = height <= maxEncodeHeight

    private fun compute(): Int = try {
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
            .mapNotNull { info ->
                try { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities } catch (_: Exception) { null }
            }
        CompressionPlanner.customHeights.firstOrNull { h -> encoders.any { it.canEncode(h) } } ?: FALLBACK_HEIGHT
    } catch (_: Throwable) {
        FALLBACK_HEIGHT
    }

    private fun MediaCodecInfo.VideoCapabilities.canEncode(height: Int): Boolean {
        val width = height * 16 / 9
        return try { isSizeSupported(width, height) && isSizeSupported(height, width) } catch (_: Exception) { false }
    }

    private companion object { const val FALLBACK_HEIGHT = 1080 }
}
