package com.prince.clearit.core.office

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Hard limits for opening untrusted documents (rule 9). Sizes are enforced on bytes actually read. */
object OfficeLimits {
    const val MAX_FILE_BYTES = 50L shl 20
    const val MAX_EPUB_BYTES = 100L shl 20
    const val MAX_ENTRY_BYTES = 40L shl 20
    const val MAX_TOTAL_BYTES = 300L shl 20
    const val MAX_ENTRIES = 20_000
    const val MAX_IMAGE_BYTES = 8L shl 20
    const val MAX_TOTAL_IMAGE_BYTES = 24L shl 20
}

class OfficeException(val reason: Reason, message: String) : Exception(message) {
    /** NOT_A_PACKAGE also covers password-protected Office files, which are not ZIP archives. */
    enum class Reason { NOT_A_PACKAGE, TOO_BIG, UNSAFE, CORRUPT }
}

/**
 * Read-only access to a ZIP-based container (OOXML or EPUB). Entries are looked up by normalised name, nothing is ever
 * written to disk (so zip-slip cannot happen), and decompressed size is capped per entry and in total, which defeats
 * zip bombs because the cap counts real bytes, not the sizes declared in the archive.
 */
class SafeZip(file: File, private val maxTotal: Long = OfficeLimits.MAX_TOTAL_BYTES) : Closeable {
    private val zip: ZipFile
    private val entries = HashMap<String, ZipEntry>()
    private val consumed = AtomicLong()

    init {
        zip = try { ZipFile(file) } catch (e: Exception) { throw OfficeException(OfficeException.Reason.NOT_A_PACKAGE, "Not a ZIP container") }
        try {
            var n = 0
            val en = zip.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (++n > OfficeLimits.MAX_ENTRIES) throw OfficeException(OfficeException.Reason.TOO_BIG, "Too many entries")
                if (e.isDirectory) continue
                val key = normalize(e.name) ?: continue // names that try to escape the root are ignored
                entries.putIfAbsent(key, e)
            }
        } catch (e: OfficeException) { zip.close(); throw e }
        catch (e: Exception) { zip.close(); throw OfficeException(OfficeException.Reason.CORRUPT, "Unreadable archive") }
    }

    fun has(path: String) = entries.containsKey(path)
    fun names(): Set<String> = entries.keys

    /** Reads a part and counts it against the total budget. Null if the part does not exist. */
    fun read(path: String, maxBytes: Long = OfficeLimits.MAX_ENTRY_BYTES): ByteArray? = readEntry(path, maxBytes, counted = true)

    /** Same, without the total budget (for EPUB resources that a page may request repeatedly). Still capped per entry. */
    fun readUncounted(path: String, maxBytes: Long = OfficeLimits.MAX_ENTRY_BYTES): ByteArray? = readEntry(path, maxBytes, counted = false)

    private fun readEntry(path: String, maxBytes: Long, counted: Boolean): ByteArray? {
        val e = entries[path] ?: return null
        zip.getInputStream(e).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw OfficeException(OfficeException.Reason.TOO_BIG, "Part too large: $path")
                if (counted && consumed.addAndGet(n.toLong()) > maxTotal) throw OfficeException(OfficeException.Reason.TOO_BIG, "Document expands too much")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    override fun close() = zip.close()

    companion object {
        /** Package-root-relative name, or null if it would escape the root. */
        fun normalize(name: String): String? {
            val parts = ArrayList<String>()
            for (p in name.replace('\\', '/').split('/')) {
                if (p.isEmpty() || p == ".") continue
                if (p == "..") return null
                parts += p
            }
            return if (parts.isEmpty()) null else parts.joinToString("/")
        }

        /**
         * Resolves a relationship/href [target] against the directory [baseDir] of the part that contains it.
         * Handles ../, absolute targets, fragments, queries and %XX escapes. Null if it would leave the package.
         */
        fun resolve(baseDir: String, target: String): String? {
            var t = target.substringBefore('#').substringBefore('?')
            t = percentDecode(t).replace('\\', '/')
            val stack = ArrayList<String>()
            if (!t.startsWith("/")) baseDir.split('/').filter { it.isNotEmpty() }.forEach { stack += it }
            for (seg in t.split('/')) {
                when (seg) {
                    "", "." -> {}
                    ".." -> if (stack.isEmpty()) return null else stack.removeAt(stack.size - 1)
                    else -> stack += seg
                }
            }
            return if (stack.isEmpty()) null else stack.joinToString("/")
        }

        fun dirOf(path: String) = path.substringBeforeLast('/', "")

        private fun percentDecode(s: String): String {
            if ('%' !in s) return s
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 3 <= s.length) {
                    val h = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (h != null) { out.write(h); i += 3; continue }
                }
                out.write(c.toString().toByteArray(Charsets.UTF_8)); i++
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    }
}
