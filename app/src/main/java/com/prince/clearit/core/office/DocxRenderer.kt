package com.prince.clearit.core.office

import org.xml.sax.Attributes

/**
 * Renders a .docx to static, escaped HTML: headings, formatted runs, lists, tables, images, hyperlinks (as text).
 * It reads the document structure itself and never executes anything, so the output can be shown with JavaScript off.
 * Not rendered: headers/footers, footnotes, text boxes, charts, equations, tracked deletions, page layout.
 */
class DocxRenderer(private val zip: SafeZip) {
    data class Result(val html: String, val truncated: Boolean)

    fun render(): Result {
        val main = Rels.mainPart(zip, "word/document.xml")
        val docBytes = zip.read(main) ?: throw OfficeException(OfficeException.Reason.CORRUPT, "No document part")
        val rels = Rels.of(zip, main)
        fun part(typeSuffix: String, default: String): ByteArray? {
            val r = rels.values.firstOrNull { it.type.endsWith(typeSuffix) }
            return zip.read((r?.let { Rels.target(main, it) } ?: default))
        }
        val styles = StylesInfo().also { s -> part("/styles", "word/styles.xml")?.let { XmlSafe.parse(it, s) } }
        val numbering = NumberingInfo().also { n -> part("/numbering", "word/numbering.xml")?.let { XmlSafe.parse(it, n) } }
        val body = Body(zip, main, rels, styles, numbering, ImageBudget())
        XmlSafe.parse(docBytes, body)
        return Result(body.root.toString(), body.truncated)
    }

    // ---- styles: which paragraph styles are headings ----
    private class StylesInfo : Sax() {
        private val headings = HashMap<String, Int>()
        private val styleNumbering = HashMap<String, Pair<String, Int>>()
        private var styleId: String? = null
        private var inStylePPr = false
        private var sNumId: String? = null
        private var sIlvl = 0
        override fun start(name: String, a: Attributes) {
            when (name) {
                "style" -> { styleId = a.any("styleId"); sNumId = null; sIlvl = 0 }
                "pPr" -> if (styleId != null) inStylePPr = true
                "numId" -> if (inStylePPr) sNumId = a.any("val")
                "ilvl" -> if (inStylePPr) sIlvl = a.any("val")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
                "name" -> {
                    val id = styleId ?: return
                    val n = (a.any("val") ?: return).lowercase()
                    when {
                        n == "title" -> headings[id] = 0
                        n.startsWith("heading ") -> n.removePrefix("heading ").toIntOrNull()?.takeIf { it in 1..6 }?.let { headings[id] = it }
                    }
                }
            }
        }
        override fun end(name: String) {
            when (name) {
                "pPr" -> inStylePPr = false
                "style" -> { styleId?.let { id -> sNumId?.let { styleNumbering[id] = it to sIlvl } }; styleId = null }
            }
        }
        /** 0 = title, 1..6 = heading level, null = normal paragraph */
        fun level(styleId: String?): Int? = styleId?.let { headings[it] }
        /** List numbering that a paragraph style (e.g. "List Bullet") applies by itself: (numId, level). */
        fun numbering(styleId: String?): Pair<String, Int>? = styleId?.let { styleNumbering[it] }
    }

    // ---- numbering: bullet vs 1. / a. / i. ----
    private class NumberingInfo : Sax() {
        private val numToAbstract = HashMap<String, String>()
        private val fmt = HashMap<String, String>()
        private var abs: String? = null
        private var lvl: Int? = null
        private var num: String? = null
        private val counters = HashMap<String, IntArray>()

        override fun start(name: String, a: Attributes) {
            when (name) {
                "abstractNum" -> abs = a.any("abstractNumId")
                "lvl" -> lvl = a.any("ilvl")?.toIntOrNull()
                "numFmt" -> if (abs != null && lvl != null) fmt["$abs:$lvl"] = a.any("val") ?: "decimal"
                "num" -> num = a.any("numId")
                "abstractNumId" -> if (num != null) numToAbstract[num!!] = a.any("val") ?: ""
            }
        }
        override fun end(name: String) {
            when (name) { "abstractNum" -> { abs = null; lvl = null }; "lvl" -> lvl = null; "num" -> num = null }
        }

        fun marker(numId: String, ilvl: Int): String {
            val abs = numToAbstract[numId] ?: return "•"
            val f = fmt["$abs:$ilvl"] ?: "decimal"
            if (f == "bullet" || f == "none") return "•"
            val c = counters.getOrPut(numId) { IntArray(9) }
            val l = ilvl.coerceIn(0, 8)
            c[l]++
            for (k in l + 1..8) c[k] = 0
            return when (f) {
                "lowerLetter" -> letters(c[l]).lowercase()
                "upperLetter" -> letters(c[l])
                "lowerRoman" -> roman(c[l]).lowercase()
                "upperRoman" -> roman(c[l])
                else -> c[l].toString()
            } + "."
        }

        private fun letters(n0: Int): String {
            var n = n0; val sb = StringBuilder()
            while (n > 0) { n--; sb.insert(0, 'A' + n % 26); n /= 26 }
            return sb.toString()
        }

        private fun roman(n0: Int): String {
            var n = n0.coerceIn(1, 3999); val sb = StringBuilder()
            for ((v, s) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I"))
                while (n >= v) { sb.append(s); n -= v }
            return sb.toString()
        }
    }

    // ---- the document body ----
    private class Body(
        val zip: SafeZip, val docPath: String, val rels: Map<String, Rel>,
        val styles: StylesInfo, val numbering: NumberingInfo, val images: ImageBudget,
    ) : Sax() {
        val root = StringBuilder()
        var truncated = false

        private val frames = ArrayDeque<StringBuilder>().also { it.addLast(root) }
        private val top get() = frames.last()
        private class Table(val sb: StringBuilder = StringBuilder("<table>"))
        private val tables = ArrayDeque<Table>()
        private var span = 1
        private var vMergeContinue = false

        private var skipDepth = 0
        private var inP = false; private var inPPr = false; private var inRPr = false; private var inR = false; private var inT = false
        private var pStyle: String? = null; private var jc: String? = null; private var numId: String? = null; private var ilvl = 0
        private val pHtml = StringBuilder(); private var pHasContent = false
        private var bold = false; private var italic = false; private var underline = false; private var strike = false
        private var color: String? = null; private var sizePt: Double? = null; private var vert: String? = null; private var highlight: String? = null
        private val runText = StringBuilder()
        private var linkTitle: String? = null
        private var extentCx = 0L
        private var paragraphs = 0

        override fun start(name: String, a: Attributes) {
            if (skipDepth > 0) { skipDepth++; return }
            // mc:Fallback duplicates mc:Choice; w:del is deleted text; text boxes hold nested paragraphs we do not model.
            if (name == "Fallback" || name == "del" || name == "txbxContent") { skipDepth = 1; return }
            when (name) {
                "tbl" -> {
                    // Real documents nest tables a few levels deep; thousands of levels is an attack on rendering time.
                    if (tables.size >= MAX_TABLE_DEPTH) { truncated = true; throw StopParsing() }
                    tables.addLast(Table())
                }
                "tr" -> tables.lastOrNull()?.sb?.append("<tr>")
                "tc" -> { frames.addLast(StringBuilder()); span = 1; vMergeContinue = false }
                "gridSpan" -> span = (a.any("val")?.toIntOrNull() ?: 1).coerceIn(1, 50)
                "vMerge" -> vMergeContinue = a.any("val") != "restart"
                "p" -> {
                    if (++paragraphs > MAX_PARAGRAPHS) { truncated = true; throw StopParsing() }
                    inP = true; pStyle = null; jc = null; numId = null; ilvl = 0; pHtml.setLength(0); pHasContent = false
                }
                "pPr" -> inPPr = true
                "pStyle" -> if (inPPr) pStyle = a.any("val")
                "jc" -> if (inPPr) jc = a.any("val")
                "numId" -> if (inPPr) numId = a.any("val")
                "ilvl" -> if (inPPr) ilvl = a.any("val")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
                "r" -> { inR = true; bold = false; italic = false; underline = false; strike = false; color = null; sizePt = null; vert = null; highlight = null }
                "rPr" -> inRPr = true
                "b" -> if (inRPr && !inPPr) bold = on(a)
                "i" -> if (inRPr && !inPPr) italic = on(a)
                "u" -> if (inRPr && !inPPr) underline = a.any("val") != "none"
                "strike", "dstrike" -> if (inRPr && !inPPr) strike = on(a)
                "color" -> if (inRPr && !inPPr) color = HtmlOut.color(a.any("val"))
                "sz" -> if (inRPr && !inPPr) sizePt = a.any("val")?.toDoubleOrNull()?.div(2)?.coerceIn(1.0, 200.0)
                "vertAlign" -> if (inRPr && !inPPr) vert = a.any("val")
                "highlight" -> if (inRPr && !inPPr) highlight = HtmlOut.highlight(a.any("val"))
                "t" -> if (inR) inT = true
                "tab" -> if (inR) runText.append('\t')
                "noBreakHyphen" -> if (inR) runText.append('-')
                "br" -> if (inR) {
                    if (a.any("type") == "page") { flushRun(); pHtml.append("<hr class=\"pb\">"); pHasContent = true } else runText.append('\n')
                }
                "hyperlink" -> {
                    val target = a.rel("id")?.let { rels[it] }?.takeIf { it.external }?.target
                    linkTitle = target?.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("mailto:") }
                }
                "extent" -> extentCx = a.any("cx")?.toLongOrNull() ?: 0L
                "blip" -> addImage(a.rel("embed"))
                "imagedata" -> addImage(a.rel("id"))
            }
        }

        private fun on(a: Attributes) = a.any("val").let { it != "0" && it != "false" && it != "off" }

        private fun addImage(relId: String?) {
            flushRun()
            val rel = relId?.let { rels[it] }
            val path = rel?.let { Rels.target(docPath, it) }
            val uri = try { images.load(zip, path) } catch (e: OfficeException) { if (e.reason == OfficeException.Reason.TOO_BIG) throw e else null }
            if (uri != null) {
                val w = (extentCx / 9525).toInt().coerceIn(1, 1600)
                pHtml.append("<img src=\"").append(uri).append("\" alt=\"\"").append(if (extentCx > 0) " style=\"width:${w}px;max-width:100%\"" else "").append('>')
            } else pHtml.append("<span class=\"ph\">[image]</span>")
            pHasContent = true; extentCx = 0
        }

        override fun text(s: String) { if (skipDepth == 0 && inT) runText.append(s) }

        override fun end(name: String) {
            if (skipDepth > 0) { skipDepth--; return }
            when (name) {
                "t" -> inT = false
                "r" -> { flushRun(); inR = false }
                "rPr" -> inRPr = false
                "pPr" -> inPPr = false
                "hyperlink" -> linkTitle = null
                "p" -> { emitParagraph(); inP = false }
                "tc" -> {
                    val cell = frames.removeLast()
                    val t = tables.lastOrNull() ?: return
                    if (vMergeContinue) t.sb.append("<td></td>")
                    else t.sb.append("<td").append(if (span > 1) " colspan=\"$span\"" else "").append('>').append(if (cell.isEmpty()) "&nbsp;" else cell).append("</td>")
                }
                "tr" -> tables.lastOrNull()?.sb?.append("</tr>")
                "tbl" -> { val t = tables.removeLastOrNull() ?: return; t.sb.append("</table>"); top.append(t.sb) }
            }
        }

        private fun flushRun() {
            if (runText.isEmpty()) return
            val css = ArrayList<String>()
            if (bold) css += "font-weight:bold"
            if (italic) css += "font-style:italic"
            val deco = listOfNotNull(if (underline) "underline" else null, if (strike) "line-through" else null)
            if (deco.isNotEmpty()) css += "text-decoration:${deco.joinToString(" ")}"
            color?.let { css += "color:$it" }
            sizePt?.let { css += "font-size:${HtmlOut.num(it)}pt" }
            highlight?.let { css += "background:$it" }
            when (vert) { "superscript" -> css += "vertical-align:super;font-size:smaller"; "subscript" -> css += "vertical-align:sub;font-size:smaller" }
            val txt = HtmlOut.esc(runText).replace("\t", "&emsp;").replace("\n", "<br>")
            val title = linkTitle?.let { " title=\"${HtmlOut.esc(it)}\"" } ?: ""
            if (css.isEmpty() && title.isEmpty()) pHtml.append(txt)
            else pHtml.append("<span").append(if (css.isEmpty()) "" else " style=\"${css.joinToString(";")}\"").append(title).append('>').append(txt).append("</span>")
            pHasContent = true
            runText.setLength(0)
        }

        private fun emitParagraph() {
            val level = styles.level(pStyle)
            // numbering can come from the paragraph itself or from its style; an explicit numId of 0 means "no list"
            val styleNum = if (numId == null) styles.numbering(pStyle) else null
            val effNum = numId ?: styleNum?.first
            val effLvl = if (numId != null) ilvl else styleNum?.second ?: 0
            val isList = effNum != null && effNum != "0"
            if (!pHasContent && !isList) { top.append("<p class=\"empty\"></p>"); return }
            if (pHtml.toString() == PAGE_BREAK) { top.append(PAGE_BREAK); return } // a bare page break is not a paragraph
            val tag = when { level == 0 -> "h1"; level != null -> "h$level"; else -> "p" }
            val css = ArrayList<String>()
            when (jc) { "center" -> css += "text-align:center"; "right", "end" -> css += "text-align:right"; "both", "distribute" -> css += "text-align:justify" }
            if (isList) css += "margin-left:${(effLvl + 1) * 1.5}em"
            top.append('<').append(tag).append(if (level == 0) " class=\"title\"" else "")
            if (css.isNotEmpty()) top.append(" style=\"").append(css.joinToString(";")).append('"')
            top.append('>')
            if (isList) top.append("<span class=\"mk\">").append(HtmlOut.esc(numbering.marker(effNum!!, effLvl))).append("</span>")
            top.append(pHtml).append("</").append(tag).append('>')
        }

        private companion object { const val MAX_PARAGRAPHS = 20_000; const val MAX_TABLE_DEPTH = 12; const val PAGE_BREAK = "<hr class=\"pb\">" }
    }
}
