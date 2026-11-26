package com.prince.clearit.core.office

import java.util.Base64
import java.util.Locale

enum class DocTheme { LIGHT, SEPIA, DARK }

/** Everything that ends up inside generated HTML goes through these helpers. */
object HtmlOut {
    fun esc(s: CharSequence): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) when {
            c == '&' -> sb.append("&amp;")
            c == '<' -> sb.append("&lt;")
            c == '>' -> sb.append("&gt;")
            c == '"' -> sb.append("&quot;")
            c == '\'' -> sb.append("&#39;")
            c.code < 0x20 && c != '\t' && c != '\n' && c != '\r' -> {} // drop control characters
            else -> sb.append(c)
        }
        return sb.toString()
    }

    private val hex6 = Regex("^[0-9A-Fa-f]{6}$")

    /** A colour value taken from a document, or null. Only exact 6-digit hex is accepted, so no CSS can be smuggled in. */
    fun color(v: String?): String? = v?.takeIf { hex6.matches(it) }?.let { "#" + it.uppercase() }

    fun num(v: Double): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    private val highlights = mapOf(
        "yellow" to "#FFFF00", "green" to "#00FF00", "cyan" to "#00FFFF", "magenta" to "#FF00FF", "blue" to "#0000FF",
        "red" to "#FF0000", "darkYellow" to "#808000", "lightGray" to "#D3D3D3", "darkGray" to "#A9A9A9",
    )
    fun highlight(name: String?): String? = name?.let { highlights[it] }

    private const val BASE_CSS = """
html,body{margin:0;padding:0}
body{font-family:sans-serif;line-height:1.45;overflow-wrap:anywhere}
.paper{max-width:920px;margin:0 auto;padding:14px 16px;box-sizing:border-box}
img{max-width:100%;height:auto}
h1,h2,h3,h4,h5,h6{line-height:1.25;margin:.9em 0 .4em}
p{margin:.45em 0}
p.empty{min-height:.8em;margin:.2em 0}
.mk{display:inline-block;min-width:1.6em}
.ph{color:#888;font-style:italic}
hr.pb{border:0;border-top:1px dashed #aaa;margin:1.2em 0}
table{border-collapse:collapse;margin:.6em 0;max-width:100%}
td,th{border:1px solid #b8bec9;padding:3px 6px;vertical-align:top}
.sheet th{background:#eef1f6;font-weight:600;font-size:.85em;color:#4a5875;position:sticky;top:0}
.sheet td.num{text-align:right}
.note{margin:10px 0;padding:8px 10px;background:#fff4d6;color:#5b4300;border-radius:6px;font-size:.9em}
"""

    private fun themeCss(t: DocTheme) = when (t) {
        DocTheme.LIGHT -> "body{background:#fff;color:#1b2433}.paper{background:#fff}"
        DocTheme.SEPIA -> "body{background:#f4ecd8;color:#3b3226}.paper{background:#f4ecd8}td,th{border-color:#cdbf9f}"
        // Dark mode inverts the whole "paper"; pictures are inverted back so photos keep their colours.
        DocTheme.DARK -> "body{background:#101215}.paper{background:#fff;color:#1b2433;filter:invert(.92) hue-rotate(180deg)}.paper img{filter:invert(1) hue-rotate(180deg)}"
    }

    fun page(body: String, theme: DocTheme, viewport: String = "width=device-width, initial-scale=1", extraCss: String = ""): String =
        "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"$viewport\"><style>" +
            BASE_CSS + themeCss(theme) + extraCss + "</style></head><body>$body</body></html>"
}

/** Embeds images as data: URIs within per-image and total byte budgets. Unsupported types (svg, emf, wmf) return null. */
class ImageBudget(
    private val maxEach: Long = OfficeLimits.MAX_IMAGE_BYTES,
    private val maxTotal: Long = OfficeLimits.MAX_TOTAL_IMAGE_BYTES,
) {
    private var used = 0L
    private val mimes = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif", "bmp" to "image/bmp", "webp" to "image/webp")

    fun mimeFor(path: String): String? = mimes[path.substringAfterLast('.', "").lowercase()]

    fun load(zip: SafeZip, path: String?): String? {
        if (path == null) return null
        val mime = mimeFor(path) ?: return null
        val bytes = try { zip.read(path, maxEach) } catch (e: OfficeException) { if (e.reason == OfficeException.Reason.TOO_BIG) return null else throw e } ?: return null
        if (used + bytes.size > maxTotal) return null
        used += bytes.size
        return "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes)
    }
}
