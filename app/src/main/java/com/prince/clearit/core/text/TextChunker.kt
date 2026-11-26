package com.prince.clearit.core.text

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream

/**
 * Streams a UTF-8 text file in ~[chunkBytes] pieces and returns only complete lines, so a multi-hundred-MB log is never
 * fully in memory. Cuts happen at a newline (0x0A never occurs inside a UTF-8 multibyte sequence) or, for newline-free
 * data after chunkBytes * 4 bytes, at a character boundary. next() may return an empty list while a long line accumulates. Lines longer than [maxLine] are split so one minified line cannot stall the UI.
 */
class TextChunker(
    private val input: InputStream,
    private val chunkBytes: Int = 1 shl 20,
    private val maxLine: Int = 4000,
) : Closeable {
    private val carry = ByteArrayOutputStream()
    var bytesRead = 0L
        private set
    private var finished = false
    private var done = false

    /** True once the whole stream has been consumed. */
    val isExhausted: Boolean get() = done

    /** Next batch of lines, or null when the stream is exhausted. */
    fun next(): List<String>? {
        if (done) return null
        val buf = ByteArray(chunkBytes)
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) { finished = true; break }
            n += r
        }
        bytesRead += n
        val all = carry.toByteArray() + buf.copyOf(n)
        carry.reset()
        if (finished) done = true
        if (all.isEmpty()) return if (done) null else emptyList()

        var end = all.size
        if (!finished) {
            val nl = all.lastIndexOf(0x0A.toByte())
            end = when {
                nl >= 0 -> nl + 1
                // No newline yet: keep accumulating so the line stays whole; only force a cut for absurdly long lines.
                all.size < chunkBytes * 4 -> 0
                else -> utf8Boundary(all)
            }
        }
        if (end < all.size) carry.write(all, end, all.size - end)

        val text = String(all, 0, end, Charsets.UTF_8)
        val raw = text.split('\n').toMutableList()
        if (raw.isNotEmpty() && raw.last().isEmpty()) raw.removeAt(raw.size - 1)
        val lines = ArrayList<String>(raw.size)
        for (l in raw) {
            val line = l.trimEnd('\r')
            if (line.length <= maxLine) lines += line else line.chunked(maxLine).forEach { lines += it }
        }
        return lines
    }

    /** Largest end <= size that does not split a multibyte character (conservative: may defer a whole char). */
    private fun utf8Boundary(b: ByteArray): Int {
        var e = b.size
        while (e > 0 && (b[e - 1].toInt() and 0xC0) == 0x80) e--
        if (e > 0 && (b[e - 1].toInt() and 0xC0) == 0xC0) e--
        return if (e == 0) b.size else e
    }

    override fun close() = input.close()
}
