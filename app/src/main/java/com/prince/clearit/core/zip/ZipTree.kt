package com.prince.clearit.core.zip

data class ZipChild(val name: String, val isDirectory: Boolean, val size: Long, val fullPath: String)

/** Presents a flat zip listing as folders. Unsafe entries are never shown as browsable children. */
object ZipTree {
    fun children(entries: List<ZipEntryInfo>, path: List<String>): List<ZipChild> {
        val prefix = if (path.isEmpty()) "" else path.joinToString("/") + "/"
        val dirs = java.util.TreeSet<String>()
        val files = ArrayList<ZipChild>()
        for (e in entries) {
            if (e.unsafe || !e.path.startsWith(prefix)) continue
            val rest = e.path.removePrefix(prefix).trimEnd('/')
            if (rest.isEmpty()) continue
            val slash = rest.indexOf('/')
            when {
                slash >= 0 -> dirs += rest.substring(0, slash)
                e.isDirectory -> dirs += rest
                else -> files += ZipChild(rest, false, e.size, e.path)
            }
        }
        return dirs.map { ZipChild(it, true, -1, prefix + it) } + files.sortedBy { it.name.lowercase() }
    }
}
