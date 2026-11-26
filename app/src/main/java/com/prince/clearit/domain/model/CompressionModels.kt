package com.prince.clearit.domain.model

/** Facts read from the source video. [bitrate] is the container's overall bit rate in bps, 0 if unknown. */
data class VideoSource(
    val uri: String,
    val name: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val bitrate: Int,
)

enum class CompressionPreset { HIGH, BALANCED, SMALL, CUSTOM }

/** User-chosen limits for the Custom preset. */
data class CustomOptions(val maxHeight: Int = 720, val videoKbps: Int = 2500)

/**
 * What will be asked of the encoder. [estimatedBytes] is a prediction from bitrate x duration (always shown as
 * "estimated"); the real size is only known after encoding and is measured from the output file.
 */
data class CompressionPlan(
    val targetWidth: Int,
    val targetHeight: Int,
    val videoBitrate: Int,
    val scales: Boolean,
    val estimatedBytes: Long?,
    val likelyShrinks: Boolean,
)
