package com.prince.clearit.core.office

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.util.Locale
import java.util.TreeMap
import org.xml.sax.Attributes

/**
 * Reads .xlsx into one static HTML table per visible sheet. Shows the values Excel last calculated (formulas are
 * never evaluated). Not supported: charts, images, conditional formatting, column widths, rich-text styling.
 * Caps keep a hostile or enormous workbook bounded: 3,000 rows, 100 columns, 100,000 cells per sheet.
 */
class XlsxReader(private val zip: SafeZip) {
    data class Sheet(val name: String, val html: String, val truncated: Boolean)

    fun read(): List<Sheet> {
        val wbPath = Rels.mainPart(zip, "xl/workbook.xml")
        val wb = Workbook().also { XmlSafe.parse(zip.read(wbPath) ?: throw OfficeException(OfficeException.Reason.CORRUPT, "No workbook"), it) }
        val rels = Rels.of(zip, wbPath)
        fun partBytes(suffix: String, default: String): ByteArray? =
            zip.read(rels.values.firstOrNull { it.type.endsWith(suffix) }?.let { Rels.target(wbPath, it) } ?: default)

        val shared = SharedStrings().also { s -> partBytes("/sharedStrings", "xl/sharedStrings.xml")?.let { XmlSafe.parse(it, s) } }
        val styles = Styles().also { s -> partBytes("/styles", "xl/styles.xml")?.let { XmlSafe.parse(it, s) } }

        val out = ArrayList<Sheet>()
        var htmlBudget = MAX_TOTAL_HTML
        for (sh in wb.sheets) {
            if (sh.hidden) continue
            if (out.size >= MAX_SHEETS || htmlBudget <= 0) { return out.also { it.add(Sheet("…", NOTE_TRUNCATED, true)) } }
            val path = rels[sh.relId]?.let { Rels.target(wbPath, it) } ?: continue
            val bytes = zip.read(path) ?: continue
            val sheet = SheetParser(shared.list, styles, wb.date1904).also { XmlSafe.parse(bytes, it) }
            val html = sheet.toHtml()
            htmlBudget -= html.length
            out += Sheet(sh.name, html, sheet.truncated)
        }
        return out
    }

    // ---- workbook.xml ----
    private class SheetRef(val name: String, val relId: String, val hidden: Boolean)
    private class Workbook : Sax() {
        val sheets = ArrayList<SheetRef>()
        var date1904 = false
        override fun start(name: String, a: Attributes) {
            when (name) {
                "workbookPr" -> date1904 = a.any("date1904").let { it == "1" || it == "true" }
                "sheet" -> sheets += SheetRef(a.plain("name") ?: "Sheet", a.rel("id") ?: return, a.plain("state").let { it == "hidden" || it == "veryHidden" })
            }
        }
    }

    // ---- sharedStrings.xml ----
    private class SharedStrings : Sax() {
        val list = ArrayList<String>()
        private val sb = StringBuilder()
        private var inSi = false; private var inT = false; private var phonetic = 0
        private var budget = 10_000_000
        override fun start(name: String, a: Attributes) {
            when (name) { "si" -> { inSi = true; sb.setLength(0) }; "t" -> inT = phonetic == 0; "rPh" -> phonetic++ }
        }
        override fun end(name: String) {
            when (name) {
                "t" -> inT = false
                "rPh" -> phonetic--
                "si" -> {
                    inSi = false
                    list += sb.toString().take(MAX_CELL_CHARS)
                    budget -= sb.length
                    if (budget < 0 || list.size > 500_000) throw StopParsing()
                }
            }
        }
        override fun text(s: String) { if (inSi && inT) sb.append(s) }
    }

    // ---- styles.xml: which cell styles are dates / percentages / fixed decimals ----
    internal enum class Kind { GENERAL, DATE, TIME, PERCENT, FIXED }
    internal data class Fmt(val kind: Kind, val decimals: Int = 0, val thousands: Boolean = false)

    internal class Styles : Sax() {
        private val custom = HashMap<Int, String>()
        private val xfIds = ArrayList<Int>()
        private var inCellXfs = false
        override fun start(name: String, a: Attributes) {
            when (name) {
                "numFmt" -> { val id = a.any("numFmtId")?.toIntOrNull(); val code = a.any("formatCode"); if (id != null && code != null) custom[id] = code }
                "cellXfs" -> inCellXfs = true
                "xf" -> if (inCellXfs) xfIds += a.any("numFmtId")?.toIntOrNull() ?: 0
            }
        }
        override fun end(name: String) { if (name == "cellXfs") inCellXfs = false }
        fun fmt(styleIndex: Int?): Fmt {
            val id = styleIndex?.let { xfIds.getOrNull(it) } ?: 0
            return classify(id, custom[id])
        }
    }

    // ---- one worksheet ----
    private class Cell(val text: String, val numeric: Boolean)

    private class SheetParser(val shared: List<String>, val styles: Styles, val date1904: Boolean) : Sax() {
        val rows = TreeMap<Int, HashMap<Int, Cell>>()
        val merges = ArrayList<String>()
        var truncated = false
        private var curRow = 0; private var lastRow = 0; private var skipRow = false
        private var col = 0; private var lastCol = -1
        private var type: String? = null; private var style: Int? = null
        private val v = StringBuilder(); private val inline = StringBuilder()
        private var inV = false; private var inIs = false; private var inT = false
        private var cells = 0

        override fun start(name: String, a: Attributes) {
            when (name) {
                "row" -> {
                    curRow = a.plain("r")?.toIntOrNull() ?: (lastRow + 1)
                    if (curRow > MAX_ROWS) { truncated = true; throw StopParsing() }
                    lastRow = curRow; lastCol = -1
                    skipRow = a.plain("hidden").let { it == "1" || it == "true" }
                }
                "c" -> {
                    col = a.plain("r")?.let { colIndex(it) } ?: (lastCol + 1)
                    lastCol = col
                    type = a.plain("t"); style = a.plain("s")?.toIntOrNull()
                    v.setLength(0); inline.setLength(0)
                }
                "v" -> inV = true
                "is" -> inIs = true
                "t" -> if (inIs) inT = true
                "mergeCell" -> a.plain("ref")?.let { if (merges.size < 10_000) merges += it }
            }
        }

        override fun text(s: String) {
            if (inV && v.length < MAX_CELL_CHARS) v.append(s)
            if (inIs && inT && inline.length < MAX_CELL_CHARS) inline.append(s)
        }

        override fun end(name: String) {
            when (name) {
                "v" -> inV = false
                "t" -> inT = false
                "is" -> inIs = false
                "c" -> finishCell()
            }
        }

        private fun finishCell() {
            if (skipRow) return
            val raw = v.toString()
            var numeric = false
            val text = when (type) {
                "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                "str", "e", "d" -> raw
                "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                "inlineStr" -> inline.toString()
                else -> if (raw.isBlank()) "" else { numeric = true; formatNumber(raw.trim(), styles.fmt(style), date1904) }
            }
            if (text.isEmpty()) return
            if (col >= MAX_COLS) { truncated = true; return }
            if (++cells > MAX_CELLS) { truncated = true; throw StopParsing() }
            rows.getOrPut(curRow) { HashMap() }[col] = Cell(text.take(MAX_CELL_CHARS), numeric)
        }

        fun toHtml(): String {
            if (rows.isEmpty()) return "<div class=\"paper\"><p class=\"empty\">This sheet is empty.</p></div>"
            val maxRow = rows.lastKey()
            val maxCol = rows.values.maxOf { r -> r.keys.max() } + 1
            // merged ranges: the top-left cell gets spans, the other cells in the range are skipped
            val spans = HashMap<Long, IntArray>()
            val covered = HashSet<Long>()
            for (m in merges) {
                val parts = m.split(':'); if (parts.size != 2) continue
                val c1 = colIndex(parts[0]); val c2 = colIndex(parts[1]).coerceAtMost(maxCol - 1)
                val r1 = parts[0].dropWhile { it.isLetter() }.toIntOrNull() ?: continue
                val r2 = (parts[1].dropWhile { it.isLetter() }.toIntOrNull() ?: continue).coerceAtMost(maxRow)
                if (c1 < 0 || c2 < c1 || r2 < r1) continue
                spans[key(r1, c1)] = intArrayOf(r2 - r1 + 1, c2 - c1 + 1)
                for (r in r1..r2) for (c in c1..c2) if (r != r1 || c != c1) covered += key(r, c)
            }
            val sb = StringBuilder("<div class=\"paper\">")
            if (truncated) sb.append(NOTE_TRUNCATED)
            sb.append("<table class=\"sheet\"><thead><tr><th></th>")
            for (c in 0 until maxCol) sb.append("<th>").append(colName(c)).append("</th>")
            sb.append("</tr></thead><tbody>")
            for (r in 1..maxRow) {
                sb.append("<tr><th>").append(r).append("</th>")
                val row = rows[r]
                for (c in 0 until maxCol) {
                    if (key(r, c) in covered) continue
                    val cell = row?.get(c)
                    val sp = spans[key(r, c)]
                    sb.append("<td")
                    if (cell?.numeric == true) sb.append(" class=\"num\"")
                    if (sp != null) { if (sp[0] > 1) sb.append(" rowspan=\"${sp[0]}\""); if (sp[1] > 1) sb.append(" colspan=\"${sp[1]}\"") }
                    sb.append('>').append(cell?.let { HtmlOut.esc(it.text) } ?: "").append("</td>")
                }
                sb.append("</tr>")
            }
            return sb.append("</tbody></table></div>").toString()
        }

        private fun key(r: Int, c: Int) = r.toLong() * 1000 + c
    }

    companion object {
        private const val MAX_SHEETS = 50
        private const val MAX_ROWS = 3000
        private const val MAX_COLS = 100
        private const val MAX_CELLS = 100_000
        private const val MAX_CELL_CHARS = 2000
        private const val MAX_TOTAL_HTML = 24_000_000
        private const val NOTE_TRUNCATED = "<div class=\"note\">Only the first part of this workbook is shown. Open it with another app to see everything.</div>"

        /** "AB12" -> 27 (zero-based column index from the letters), -1 if there are none. */
        fun colIndex(ref: String): Int {
            var n = 0; var any = false
            for (ch in ref) { if (ch in 'A'..'Z' || ch in 'a'..'z') { n = n * 26 + (ch.uppercaseChar() - 'A' + 1); any = true } else break }
            return if (any) n - 1 else -1
        }

        fun colName(i: Int): String {
            var n = i + 1; val sb = StringBuilder()
            while (n > 0) { n--; sb.insert(0, 'A' + n % 26); n /= 26 }
            return sb.toString()
        }

        internal fun classify(id: Int, code: String?): Fmt = when (id) {
            0 -> Fmt(Kind.GENERAL)
            1 -> Fmt(Kind.FIXED, 0); 2 -> Fmt(Kind.FIXED, 2)
            3 -> Fmt(Kind.FIXED, 0, true); 4 -> Fmt(Kind.FIXED, 2, true)
            9 -> Fmt(Kind.PERCENT, 0); 10 -> Fmt(Kind.PERCENT, 2)
            in 14..17, in 22..22, in 27..31, in 34..36, in 50..58 -> Fmt(Kind.DATE)
            in 18..21, in 45..47 -> Fmt(Kind.TIME)
            else -> code?.let { classifyCode(it) } ?: Fmt(Kind.GENERAL)
        }

        private fun classifyCode(code: String): Fmt {
            val stripped = code.substringBefore(';').replace(Regex("\"[^\"]*\""), "").replace(Regex("\\[(?!h|m|s)[^\\]]*\\]", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\\\."), "").replace(Regex("_."), "")
            val low = stripped.lowercase()
            return when {
                low.contains('y') || low.contains('d') -> Fmt(Kind.DATE)
                low.contains('h') || low.contains('s') -> Fmt(Kind.TIME)
                low.contains('%') -> Fmt(Kind.PERCENT, low.substringAfter('.', "").takeWhile { it == '0' || it == '#' || it == '?' }.length)
                else -> {
                    val num = low.replace(Regex("[$€£¥\\s]"), "")
                    if (Regex("^[#0?,]*(\\.[0#?]+)?$").matches(num) && (num.contains('0') || num.contains('#')))
                        Fmt(Kind.FIXED, num.substringAfter('.', "").length, num.contains(','))
                    else Fmt(Kind.GENERAL)
                }
            }
        }

        internal fun formatNumber(raw: String, fmt: Fmt, date1904: Boolean): String {
            val d = raw.toDoubleOrNull() ?: return raw
            if (d.isNaN() || d.isInfinite()) return raw
            return when (fmt.kind) {
                Kind.DATE, Kind.TIME -> serialToText(d, date1904, fmt.kind == Kind.TIME) ?: general(d, raw)
                Kind.PERCENT -> String.format(Locale.US, "%.${fmt.decimals}f", d * 100) + "%"
                Kind.FIXED -> String.format(Locale.US, if (fmt.thousands) "%,.${fmt.decimals}f" else "%.${fmt.decimals}f", d)
                Kind.GENERAL -> general(d, raw)
            }
        }

        private fun general(d: Double, raw: String): String =
            if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString()
            else try { BigDecimal(raw).round(MathContext(12)).stripTrailingZeros().toPlainString() } catch (_: Exception) { raw }

        private fun serialToText(d: Double, date1904: Boolean, timeOnly: Boolean): String? {
            if (d < 0 || d > 2_958_465) return null
            val days = Math.floor(d).toLong()
            val secs = Math.round((d - days) * 86400).toInt().coerceIn(0, 86399)
            val time = String.format(Locale.US, "%02d:%02d", secs / 3600, secs % 3600 / 60) + if (secs % 60 != 0) String.format(Locale.US, ":%02d", secs % 60) else ""
            if (timeOnly) return time
            val date = (if (date1904) LocalDate.of(1904, 1, 1) else LocalDate.of(1899, 12, 30)).plusDays(days).toString()
            return if (secs == 0) date else "$date $time"
        }
    }
}
