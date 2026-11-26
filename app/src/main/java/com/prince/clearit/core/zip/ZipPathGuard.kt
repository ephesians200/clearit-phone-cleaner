package com.prince.clearit.core.zip

/**
 * Zip-slip protection. Entry names come from an untrusted archive, so they are never used as paths directly:
 * every name is reduced to a list of safe, relative path segments, or rejected.
 */
object ZipPathGuard {
    private const val MAX_SEGMENT = 255
    private const val MAX_DEPTH = 64
    private val driveLetter = Regex("^[A-Za-z]:")

    /** Returns safe path segments, or null if the entry must be refused (traversal, absolute path, NUL, too deep). */
    fun sanitize(rawName: String): List<String>? {
        if (rawName.isEmpty() || '\u0000' in rawName) return null
        val name = rawName.replace('\\', '/')
        if (name.startsWith("/") || driveLetter.containsMatchIn(name)) return null
        val parts = name.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.size > MAX_DEPTH) return null
        if (parts.any { it == ".." || it.length > MAX_SEGMENT }) return null
        return parts
    }
}
