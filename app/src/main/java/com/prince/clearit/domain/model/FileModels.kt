package com.prince.clearit.domain.model

enum class FileKind { PHOTO, VIDEO, AUDIO, DOCUMENT, APK, ARCHIVE, OTHER }

/** MEDIASTORE items come from the system media library; SAF items come from a folder the user granted. */
enum class FileSource { MEDIASTORE, SAF }

/**
 * A file Clearit can see. [uri] is a string so the domain layer and its tests stay free of Android types.
 * [id] is globally unique and doubles as the hash-cache key (e.g. "img:42", "saf:primary:Download/a.pdf").
 */
data class FileItem(
    val id: String,
    val uri: String,
    val name: String,
    val size: Long,
    val dateModifiedSec: Long,
    val mime: String?,
    val kind: FileKind,
    val source: FileSource,
    val relativePath: String? = null,
    val durationMs: Long? = null,
)

enum class GroupType { EXACT, SIMILAR, SAME_NAME }

data class DuplicateGroup(
    val id: String,
    val type: GroupType,
    val kind: FileKind,
    val items: List<FileItem>,
    val suggestedKeepId: String,
    val blurryIds: Set<String> = emptySet(),
) {
    /** Bytes freed if everything except the suggested copy were removed. */
    val reclaimableBytes: Long
        get() = items.sumOf { it.size } - (items.firstOrNull { it.id == suggestedKeepId }?.size ?: 0L)
}

data class DuplicateResult(val groups: List<DuplicateGroup>)

enum class ScanPhase { LISTING, EXACT_PARTIAL, EXACT_FULL, PHOTO_ANALYSIS, GROUPING }

sealed interface ScanEvent {
    data class Progress(val phase: ScanPhase, val done: Int, val total: Int) : ScanEvent
    data class Done(val result: DuplicateResult) : ScanEvent
}

/** Perceptual signature of a photo: 64-bit dHash plus Laplacian-variance sharpness. */
data class ImageSignature(val dHash: Long, val sharpness: Float)

/** A file sitting in Clearit's own trash. The file itself is untouched on the phone until it is deleted from the trash. */
data class TrashedItem(val item: FileItem, val trashedAtMs: Long)
