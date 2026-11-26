package com.prince.clearit.core.zip

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipFile

data class ZipEntryInfo(
    val path: String,
    val size: Long,
    val compressedSize: Long,
    val isDirectory: Boolean,
    /** True when the entry name failed the zip-slip guard; such entries are listed but never extracted. */
    val unsafe: Boolean,
)

/** Destination for extraction. Receives only sanitised relative path segments. */
interface ExtractSink {
    fun mkdirs(path: List<String>)
    fun create(path: List<String>): OutputStream
}

data class ExtractResult(
    val files: Int,
    val bytes: Long,
    val skippedUnsafe: Int,
    val failed: Int,
    /** Non-null when extraction stopped early (limit reached or cancelled). */
    val abortedReason: String? = null,
)

object ZipTools {
    const val MAX_LIST_ENTRIES = 50_000
    const val MAX_EXTRACT_ENTRIES = 20_000
    const val DEFAULT_MAX_BYTES = 4L shl 30

    @Throws(IOException::class)
    fun list(file: File): List<ZipEntryInfo> = ZipFile(file).use { zip ->
        val out = ArrayList<ZipEntryInfo>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            if (out.size >= MAX_LIST_ENTRIES) throw IOException("Archive has too many entries")
            val e = entries.nextElement()
            val safe = ZipPathGuard.sanitize(e.name)
            out += ZipEntryInfo(
                path = safe?.joinToString("/") ?: e.name,
                size = e.size, compressedSize = e.compressedSize,
                isDirectory = e.isDirectory, unsafe = safe == null,
            )
        }
        out
    }

    /**
     * Extracts entries accepted by [include]. Sizes in the zip header are NOT trusted (they can lie): the bytes
     * actually written are counted and extraction stops at [maxTotalBytes], which defeats zip bombs.
     */
    fun extract(
        file: File,
        sink: ExtractSink,
        include: (ZipEntryInfo) -> Boolean = { true },
        maxTotalBytes: Long = DEFAULT_MAX_BYTES,
        maxEntries: Int = MAX_EXTRACT_ENTRIES,
        shouldContinue: () -> Boolean = { true },
    ): ExtractResult = ZipFile(file).use { zip ->
        var files = 0; var bytes = 0L; var unsafe = 0; var failed = 0; var aborted: String? = null
        val buf = ByteArray(64 * 1024)
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            val parts = ZipPathGuard.sanitize(e.name)
            val info = ZipEntryInfo(parts?.joinToString("/") ?: e.name, e.size, e.compressedSize, e.isDirectory, parts == null)
            if (!include(info)) continue
            if (parts == null) { unsafe++; continue }
            if (!shouldContinue()) { aborted = "cancelled"; break }
            if (files >= maxEntries) { aborted = "too many files"; break }
            try {
                if (e.isDirectory) { sink.mkdirs(parts); continue }
                sink.mkdirs(parts.dropLast(1))
                var stopped = false
                sink.create(parts).use { out ->
                    zip.getInputStream(e).use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            bytes += n
                            if (bytes > maxTotalBytes) { aborted = "size limit reached"; stopped = true; break }
                            if (!shouldContinue()) { aborted = "cancelled"; stopped = true; break }
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (stopped) break // (no labelled break across inline lambdas: not supported before Kotlin 2.2)
                files++
            } catch (_: IOException) {
                failed++ // e.g. encrypted entry (java.util.zip cannot decrypt) or write error
            }
        }
        ExtractResult(files, bytes, unsafe, failed, aborted)
    }
}
