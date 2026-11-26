package com.prince.clearit.core.storage

import android.content.Context
import android.net.Uri
import com.prince.clearit.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class TooLargeException(val limit: Long) : IOException("File exceeds the $limit byte limit")

/**
 * Copies a content:// stream into app cache for APIs that need a real file (ZipFile, PackageManager).
 * The limit is enforced on bytes actually read, not on the size the provider claims. Wiped on every app start.
 */
@Singleton
class UriCache @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun copy(uri: Uri, maxBytes: Long, suffix: String): File = withContext(io) {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val out = File.createTempFile("r", suffix, dir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
            input.use { i ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw TooLargeException(maxBytes)
                        o.write(buf, 0, n)
                        ensureActive()
                    }
                }
            }
            out
        } catch (e: Throwable) {
            out.delete(); throw e
        }
    }

    companion object {
        const val DIR = "reader"
        fun purge(context: Context) { File(context.cacheDir, DIR).deleteRecursively() }
    }
}
