package com.prince.clearit.core.hash

import android.content.Context
import android.net.Uri
import com.prince.clearit.data.db.HashCacheDao
import com.prince.clearit.data.db.HashCacheEntity
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.repository.FileHasher
import com.prince.clearit.domain.repository.FileHasher.Companion.PARTIAL_BYTES
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Singleton
class FileHasherImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: HashCacheDao,
    @IoDispatcher private val io: CoroutineDispatcher,
) : FileHasher {

    override suspend fun partialHash(item: FileItem): String? = withContext(io) {
        dao.find(item.id, item.size, item.dateModifiedSec)?.partialHash?.let { return@withContext it }
        // Small files: hash everything, so a partial match is a full match (see FileHasher contract).
        val hash = if (item.size <= 2 * PARTIAL_BYTES) sha256Stream(item) else samplePartial(item)
        if (hash != null) save(item) { copy(partialHash = hash, fullHash = if (item.size <= 2 * PARTIAL_BYTES) hash else fullHash) }
        hash
    }

    override suspend fun fullHash(item: FileItem): String? = withContext(io) {
        dao.find(item.id, item.size, item.dateModifiedSec)?.fullHash?.let { return@withContext it }
        val hash = sha256Stream(item)
        if (hash != null) save(item) { copy(fullHash = hash) }
        hash
    }

    private suspend fun save(item: FileItem, update: HashCacheEntity.() -> HashCacheEntity) {
        val row = dao.find(item.id, item.size, item.dateModifiedSec)
            ?: HashCacheEntity(item.id, item.size, item.dateModifiedSec)
        dao.upsert(row.update())
    }

    /** SHA-256 over size + first 64 KB + last 64 KB, using positional reads so only 128 KB are touched. */
    private fun samplePartial(item: FileItem): String? = try {
        context.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { stream ->
                val ch = stream.channel
                val size = ch.size()
                val md = MessageDigest.getInstance("SHA-256")
                md.update(size.toString().toByteArray())
                // Only called for size > 2 * PARTIAL_BYTES, so the two windows never overlap.
                md.update(readAt(ch, 0, PARTIAL_BYTES.toInt()))
                md.update(readAt(ch, size - PARTIAL_BYTES, PARTIAL_BYTES.toInt()))
                md.digest().toHex()
            }
        }
    } catch (_: IOException) { null } catch (_: SecurityException) { null }

    private fun readAt(ch: FileChannel, position: Long, length: Int): ByteArray {
        val buf = ByteBuffer.allocate(length)
        var pos = position
        while (buf.hasRemaining()) {
            val n = ch.read(buf, pos)
            if (n < 0) break
            pos += n
        }
        return buf.array().copyOf(buf.position())
    }

    private suspend fun sha256Stream(item: FileItem): String? = try {
        context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                kotlin.coroutines.coroutineContext.ensureActive() // let a cancelled scan stop mid-file
            }
            md.digest().toHex()
        }
    } catch (_: IOException) { null } catch (_: SecurityException) { null }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
