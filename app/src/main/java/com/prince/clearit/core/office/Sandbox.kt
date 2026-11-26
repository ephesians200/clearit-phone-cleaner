package com.prince.clearit.core.office

class SandboxResponse(val mime: String, val bytes: ByteArray)

/** Supplies the only bytes a sandboxed page may ever load. [path] is the decoded URL path on the sandbox origin. */
fun interface SandboxSource { fun resolve(path: String): SandboxResponse? }

object Sandbox {
    /** `.invalid` never resolves, so even a request that slipped past the interceptor could not reach a real server. */
    const val HOST = "docs.clearit.invalid"
    const val ORIGIN = "https://$HOST"

    /** Everything is denied except images/styles/fonts from our own origin. No scripts, frames, plugins, forms or network. */
    const val CSP = "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; font-src 'self' data:; " +
        "script-src 'none'; connect-src 'none'; media-src 'none'; frame-src 'none'; object-src 'none'; " +
        "base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
}

/** One generated HTML page (DOCX/XLSX/PPTX/HTML view). Any path under /doc/ returns it, so a new path forces a reload. */
class HtmlSource(private val html: String) : SandboxSource {
    private val bytes = html.toByteArray(Charsets.UTF_8)
    override fun resolve(path: String): SandboxResponse? = if (path.startsWith("/doc/")) SandboxResponse("text/html", bytes) else null
}

object EpubCss {
    private const val BASE = "body{overflow-wrap:anywhere;padding:0 6px;line-height:1.5}img,svg,video{max-width:100%;height:auto}"
    private fun css(theme: DocTheme) = BASE + when (theme) {
        DocTheme.LIGHT -> ""
        DocTheme.SEPIA -> "html,body{background:#f4ecd8!important;color:#3b3226!important}body *{background-color:transparent!important;color:inherit!important}"
        DocTheme.DARK -> "html,body{background:#101215!important;color:#e3e8f0!important}body *{background-color:transparent!important;color:inherit!important}a{color:#82aaff!important}"
    }

    /** Adds viewport + theme CSS to a chapter. Very large chapters are served untouched rather than rewritten in memory. */
    fun inject(html: ByteArray, theme: DocTheme): ByteArray {
        if (html.size > 5_000_000) return html
        val s = String(html, Charsets.UTF_8)
        val block = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>${css(theme)}</style>"
        val i = s.indexOf("</head>", ignoreCase = true)
        val out = if (i >= 0) s.substring(0, i) + block + s.substring(i) else block + s
        return out.toByteArray(Charsets.UTF_8)
    }
}

/**
 * Serves an EPUB's own files at their package paths so relative links between chapters, styles, fonts and images work.
 * Only files inside the book are reachable; scripts and everything unrecognised are refused.
 */
class EpubSource(private val zip: SafeZip, private val book: EpubBook, @Volatile var theme: DocTheme = DocTheme.LIGHT) : SandboxSource {
    private val byExt = mapOf(
        "xhtml" to "text/html", "html" to "text/html", "htm" to "text/html", "css" to "text/css",
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp", "svg" to "image/svg+xml",
        "ttf" to "font/ttf", "otf" to "font/otf", "woff" to "font/woff", "woff2" to "font/woff2",
    )

    override fun resolve(path: String): SandboxResponse? {
        val key = SafeZip.normalize(path) ?: return null
        if (!zip.has(key)) return null
        val ext = key.substringAfterLast('.', "").lowercase()
        val mime = (byExt[ext] ?: book.mediaTypes[key]?.substringBefore(';'))?.let { if (it == "application/xhtml+xml") "text/html" else it } ?: return null
        val ok = mime == "text/html" || mime == "text/css" || mime.startsWith("image/") || mime.startsWith("font/") ||
            mime == "application/vnd.ms-opentype" || mime == "application/font-woff" || mime == "application/x-font-ttf"
        if (!ok || ext == "js" || ext == "mjs") return null
        val bytes = try { zip.readUncounted(key) } catch (e: OfficeException) { null } ?: return null
        return SandboxResponse(mime, if (mime == "text/html") EpubCss.inject(bytes, theme) else bytes)
    }
}
