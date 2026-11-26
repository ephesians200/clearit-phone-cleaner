package com.prince.clearit.core.office

import org.xml.sax.Attributes

/**
 * Renders each slide of a .pptx to absolutely-positioned static HTML at its natural pixel size (1 px = 9525 EMU), so a
 * viewport of that width scales the whole slide to the screen. Handles text boxes, placeholders that inherit their
 * position from the layout/master, groups, tables, pictures and theme colours. Not rendered: charts, SmartArt, video,
 * animations, shape geometry (all shapes are rectangles), gradients, text auto-fit and notes.
 */
class PptxReader(private val zip: SafeZip) {
    data class Deck(val widthPx: Int, val heightPx: Int, val slides: List<String>, val truncated: Boolean)

    fun read(): Deck {
        val presPath = Rels.mainPart(zip, "ppt/presentation.xml")
        val pres = Presentation().also { XmlSafe.parse(zip.read(presPath) ?: throw OfficeException(OfficeException.Reason.CORRUPT, "No presentation"), it) }
        val rels = Rels.of(zip, presPath)
        val theme = ThemeColors.parse(zip.read("ppt/theme/theme1.xml"))
        val images = ImageBudget()
        val placeholders = HashMap<String, PlaceholderMap>()
        fun phMap(path: String?): PlaceholderMap? = path?.let { p -> placeholders.getOrPut(p) { PlaceholderMap.parse(zip.read(p)) } }

        val w = (pres.cx / 9525).toInt().coerceIn(100, 4000)
        val h = (pres.cy / 9525).toInt().coerceIn(100, 4000)
        val slides = ArrayList<String>()
        var truncated = pres.slideRelIds.size > MAX_SLIDES
        for (rid in pres.slideRelIds.take(MAX_SLIDES)) {
            val slidePath = rels[rid]?.let { Rels.target(presPath, it) } ?: continue
            val bytes = zip.read(slidePath) ?: continue
            val srels = Rels.of(zip, slidePath)
            val layoutPath = srels.values.firstOrNull { it.type.endsWith("/slideLayout") }?.let { Rels.target(slidePath, it) }
            val masterPath = layoutPath?.let { lp ->
                Rels.of(zip, lp).values.firstOrNull { it.type.endsWith("/slideMaster") }?.let { Rels.target(lp, it) }
            }
            val b = SlideBuilder(zip, slidePath, srels, phMap(layoutPath), phMap(masterPath), theme, images)
            XmlSafe.parse(bytes, b)
            if (b.truncated) truncated = true
            val bg = b.bg ?: theme.resolve("bg1") ?: "#FFFFFF"
            val fg = theme.resolve("tx1") ?: "#000000"
            slides += "<div class=\"slide\" style=\"width:${w}px;height:${h}px;background:$bg;color:$fg\">${b.out}</div>"
        }
        return Deck(w, h, slides, truncated)
    }

    private class Presentation : Sax() {
        var cx = 9144000L; var cy = 5143500L
        val slideRelIds = ArrayList<String>()
        override fun start(name: String, a: Attributes) {
            when (name) {
                "sldSz" -> { cx = a.plain("cx")?.toLongOrNull() ?: cx; cy = a.plain("cy")?.toLongOrNull() ?: cy }
                "sldId" -> a.rel("id")?.let { slideRelIds += it }
            }
        }
    }

    internal data class Xfrm(val x: Long, val y: Long, val cx: Long, val cy: Long)

    internal class ThemeColors(private val m: Map<String, String>) {
        fun resolve(name: String?): String? {
            val n = when (name) { "tx1" -> "dk1"; "bg1" -> "lt1"; "tx2" -> "dk2"; "bg2" -> "lt2"; else -> name } ?: return null
            return m[n]
        }
        companion object {
            private val names = setOf("dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink")
            fun parse(bytes: ByteArray?): ThemeColors {
                val m = HashMap<String, String>()
                if (bytes != null) try {
                    XmlSafe.parse(bytes, object : Sax() {
                        var cur: String? = null
                        override fun start(name: String, a: Attributes) {
                            if (name in names) { cur = name; return }
                            val c = cur ?: return
                            when (name) {
                                "srgbClr" -> HtmlOut.color(a.plain("val"))?.let { m[c] = it }
                                "sysClr" -> HtmlOut.color(a.plain("lastClr"))?.let { m[c] = it }
                            }
                        }
                        override fun end(name: String) { if (name == cur) cur = null }
                    })
                } catch (e: OfficeException) { if (e.reason == OfficeException.Reason.TOO_BIG) throw e }
                return ThemeColors(m)
            }
        }
    }

    /** Positions of placeholders on a layout/master, so slide shapes without their own xfrm can still be placed. */
    internal class PlaceholderMap(private val byKey: Map<String, Xfrm>) {
        fun find(type: String?, idx: String?): Xfrm? {
            val t = norm(type)
            return byKey["$t|${idx ?: ""}"] ?: byKey["$t|"] ?: idx?.let { byKey["|$it"] }
        }
        companion object {
            fun norm(type: String?) = when (type) { null, "obj", "subTitle", "body" -> "body"; "ctrTitle" -> "title"; else -> type }
            fun parse(bytes: ByteArray?): PlaceholderMap {
                val m = HashMap<String, Xfrm>()
                if (bytes != null) try {
                    XmlSafe.parse(bytes, object : Sax() {
                        var hasPh = false; var type: String? = null; var idx: String? = null
                        var x = 0L; var y = 0L; var cx = -1L; var cy = 0L
                        override fun start(name: String, a: Attributes) {
                            when (name) {
                                "sp" -> { hasPh = false; type = null; idx = null; cx = -1 }
                                "ph" -> { hasPh = true; type = a.plain("type"); idx = a.plain("idx") }
                                "off" -> { x = a.plain("x")?.toLongOrNull() ?: 0; y = a.plain("y")?.toLongOrNull() ?: 0 }
                                "ext" -> a.plain("cx")?.toLongOrNull()?.let { cx = it; cy = a.plain("cy")?.toLongOrNull() ?: 0 }
                            }
                        }
                        override fun end(name: String) {
                            if (name == "sp" && hasPh && cx >= 0) {
                                val xf = Xfrm(x, y, cx, cy); val t = norm(type)
                                m.putIfAbsent("$t|${idx ?: ""}", xf); m.putIfAbsent("$t|", xf)
                                idx?.let { m.putIfAbsent("|$it", xf) }
                            }
                        }
                    })
                } catch (e: OfficeException) { if (e.reason == OfficeException.Reason.TOO_BIG) throw e }
                return PlaceholderMap(m)
            }
        }
    }

    private class Tx(val ox: Double, val oy: Double, val sx: Double, val sy: Double)

    private class Shape(val kind: Int) { // 0 = shape/text box, 1 = picture, 2 = table frame
        var isPh = false; var phType: String? = null; var phIdx: String? = null
        var xfrm: Xfrm? = null; var fill: String? = null
        val text = StringBuilder(); var blip: String? = null; var table: StringBuilder? = null
    }

    private class SlideBuilder(
        val zip: SafeZip, val slidePath: String, val rels: Map<String, Rel>,
        val layout: PlaceholderMap?, val master: PlaceholderMap?, val theme: ThemeColors, val images: ImageBudget,
    ) : Sax() {
        val out = StringBuilder()
        var bg: String? = null
        var truncated = false

        private var skipDepth = 0
        private val tx = ArrayDeque<Tx>().also { it.addLast(Tx(0.0, 0.0, 1.0, 1.0)) }
        private var groupDepth = 0; private var inGrpSpPr = false
        private var gx = 0.0; private var gy = 0.0; private var gcx = 0.0; private var gcy = 0.0
        private var gchx = 0.0; private var gchy = 0.0; private var gchcx = 0.0; private var gchcy = 0.0
        private var inXfrm = false
        private var ox: Long? = null; private var oy: Long? = null; private var ecx: Long? = null; private var ecy: Long? = null

        private var shape: Shape? = null
        private var shapes = 0
        private var inSpPr = false; private var inLn = false; private var inSolid = false; private var inBg = false
        private var inRPr = false; private var inT = false; private var inTc = false

        // paragraph / run state
        private var algn: String? = null; private var lvl = 0; private var bullet = false; private var numbered = false; private var noBullet = false; private var numCounter = 0
        private val para = StringBuilder()
        private val run = StringBuilder()
        private var runSz: Int? = null; private var runB = false; private var runI = false; private var runU = false; private var runColor: String? = null

        // table state
        private var tbl: StringBuilder? = null; private var cell: StringBuilder? = null; private var cellSpan = 1; private var cellMerged = false

        override fun start(name: String, a: Attributes) {
            if (skipDepth > 0) { skipDepth++; return }
            when (name) {
                "cxnSp" -> { skipDepth = 1; return }
                "sp" -> shape = Shape(0)
                "pic" -> shape = Shape(1)
                "graphicFrame" -> shape = Shape(2)
                "grpSp" -> {
                    if (groupDepth >= MAX_GROUP_DEPTH) { truncated = true; throw StopParsing() }
                    groupDepth++; tx.addLast(tx.last())
                }
                "grpSpPr" -> if (groupDepth > 0) inGrpSpPr = true
                "xfrm" -> { inXfrm = true; ox = null; oy = null; ecx = null; ecy = null }
                "off" -> if (inXfrm) { ox = a.plain("x")?.toLongOrNull(); oy = a.plain("y")?.toLongOrNull() }
                "ext" -> if (inXfrm && a.plain("cx") != null) { ecx = a.plain("cx")?.toLongOrNull(); ecy = a.plain("cy")?.toLongOrNull() }
                "chOff" -> if (inXfrm) { gchx = a.plain("x")?.toDoubleOrNull() ?: 0.0; gchy = a.plain("y")?.toDoubleOrNull() ?: 0.0 }
                "chExt" -> if (inXfrm) { gchcx = a.plain("cx")?.toDoubleOrNull() ?: 0.0; gchcy = a.plain("cy")?.toDoubleOrNull() ?: 0.0 }
                "ph" -> shape?.let { it.isPh = true; it.phType = a.plain("type"); it.phIdx = a.plain("idx") }
                "spPr" -> inSpPr = true
                "ln" -> inLn = true
                "bg" -> inBg = true
                "solidFill" -> inSolid = true
                "srgbClr", "schemeClr", "sysClr" -> if (inSolid) applyColor(
                    when (name) { "srgbClr" -> HtmlOut.color(a.plain("val")); "schemeClr" -> theme.resolve(a.plain("val")); else -> HtmlOut.color(a.plain("lastClr")) },
                )
                "blip" -> if (shape?.kind == 1) shape?.blip = a.rel("embed")
                "tbl" -> tbl = StringBuilder("<table class=\"pt\">")
                "tr" -> tbl?.append("<tr>")
                "tc" -> { inTc = true; cell = StringBuilder(); cellSpan = (a.plain("gridSpan")?.toIntOrNull() ?: 1).coerceIn(1, 50); cellMerged = a.plain("hMerge") == "1" || a.plain("vMerge") == "1" }
                "p" -> { algn = null; lvl = 0; bullet = false; numbered = false; noBullet = false; para.setLength(0); run.setLength(0) }
                "pPr" -> { algn = a.plain("algn"); lvl = a.plain("lvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0 }
                "buChar" -> bullet = true
                "buAutoNum" -> numbered = true
                "buNone" -> { bullet = false; numbered = false; noBullet = true }
                "r", "fld" -> { runSz = null; runB = false; runI = false; runU = false; runColor = null; run.setLength(0) }
                "rPr" -> {
                    inRPr = true
                    runSz = a.plain("sz")?.toIntOrNull(); runB = a.plain("b") == "1"; runI = a.plain("i") == "1"
                    runU = a.plain("u").let { it != null && it != "none" }
                }
                "t" -> inT = true
                "br" -> para.append("<br>")
            }
        }

        private fun applyColor(hex: String?) {
            hex ?: return
            when {
                inRPr -> runColor = hex
                inBg -> bg = hex
                inSpPr && !inLn -> shape?.fill = hex
            }
        }

        override fun text(s: String) { if (skipDepth == 0 && inT && run.length < 20_000) run.append(s) }

        override fun end(name: String) {
            if (skipDepth > 0) { skipDepth--; return }
            when (name) {
                "xfrm" -> {
                    inXfrm = false
                    if (inGrpSpPr) { gx = (ox ?: 0).toDouble(); gy = (oy ?: 0).toDouble(); gcx = (ecx ?: 0).toDouble(); gcy = (ecy ?: 0).toDouble() }
                    else shape?.xfrm = if (ecx != null) Xfrm(ox ?: 0, oy ?: 0, ecx ?: 0, ecy ?: 0) else null
                }
                "grpSpPr" -> if (inGrpSpPr) {
                    inGrpSpPr = false
                    if (gchcx > 0 && gchcy > 0 && gcx > 0 && gcy > 0) {
                        val kx = gcx / gchcx; val ky = gcy / gchcy
                        val p = tx.removeLast()
                        tx.addLast(Tx(p.ox + p.sx * (gx - gchx * kx), p.oy + p.sy * (gy - gchy * ky), p.sx * kx, p.sy * ky))
                    }
                }
                "grpSp" -> { groupDepth--; if (tx.size > 1) tx.removeLast() }
                "spPr" -> inSpPr = false
                "ln" -> inLn = false
                "bg" -> inBg = false
                "solidFill" -> inSolid = false
                "t" -> inT = false
                "rPr" -> inRPr = false
                "r", "fld" -> flushRun()
                "p" -> endParagraph()
                "tc" -> {
                    inTc = false
                    val t = tbl
                    if (!cellMerged && t != null) t.append("<td").append(if (cellSpan > 1) " colspan=\"$cellSpan\"" else "").append('>').append(cell ?: "").append("</td>")
                    cell = null
                }
                "tr" -> tbl?.append("</tr>")
                "tbl" -> { tbl?.append("</table>"); shape?.table = tbl; tbl = null }
                "sp", "pic", "graphicFrame" -> { shape?.let { emit(it) }; shape = null }
            }
        }

        private fun flushRun() {
            if (run.isEmpty()) return
            val css = ArrayList<String>()
            runSz?.let { css += "font-size:${HtmlOut.num(it / 100.0 * 96 / 72)}px" }
            if (runB) css += "font-weight:bold"
            if (runI) css += "font-style:italic"
            if (runU) css += "text-decoration:underline"
            runColor?.let { css += "color:$it" }
            val t = HtmlOut.esc(run).replace("\n", "<br>")
            para.append(if (css.isEmpty()) t else "<span style=\"${css.joinToString(";")}\">$t</span>")
            run.setLength(0)
        }

        private fun endParagraph() {
            flushRun()
            val s = shape
            val defaultPt = if (s != null && PlaceholderMap.norm(s.phType) == "title" && s.isPh) 32 else 18
            val css = ArrayList<String>()
            css += "font-size:${HtmlOut.num(defaultPt * 96.0 / 72)}px"
            when (algn) { "ctr" -> css += "text-align:center"; "r" -> css += "text-align:right"; "just" -> css += "text-align:justify" }
            if (lvl > 0) css += "margin-left:${lvl * 24}px"
            numCounter = if (numbered) numCounter + 1 else 0
            // Body placeholders get their bullets from the master (not read here), so bullet them unless told otherwise.
            val inheritsBullet = !bullet && !numbered && !noBullet && !inTc && s != null && s.isPh && (s.phType == null || s.phType == "body" || s.phType == "obj")
            val prefix = when { bullet || inheritsBullet -> "&bull; "; numbered -> "$numCounter. "; else -> "" }
            val html = "<p style=\"${css.joinToString(";")}\">$prefix${if (para.isEmpty()) "&nbsp;" else para}</p>"
            if (inTc) cell?.append(html) else s?.text?.append(html)
            para.setLength(0)
        }

        private fun emit(s: Shape) {
            if (++shapes > MAX_SHAPES || out.length > MAX_SLIDE_HTML) { truncated = true; throw StopParsing() }
            val x = s.xfrm ?: if (s.isPh) (layout?.find(s.phType, s.phIdx) ?: master?.find(s.phType, s.phIdx)) else null
            x ?: return // cannot be placed
            val t = tx.last()
            fun px(v: Double) = Math.round(v / 9525.0).toInt()
            val pos = "left:${px(t.ox + x.x * t.sx)}px;top:${px(t.oy + x.y * t.sy)}px;width:${px(x.cx * t.sx)}px;height:${px(x.cy * t.sy)}px"
            when (s.kind) {
                0 -> {
                    if (s.text.isEmpty() && s.fill == null) return
                    out.append("<div class=\"sh\" style=\"$pos").append(s.fill?.let { ";background:$it" } ?: "").append("\">").append(s.text).append("</div>")
                }
                1 -> {
                    val uri = try { images.load(zip, s.blip?.let { rels[it] }?.let { Rels.target(slidePath, it) }) } catch (e: OfficeException) { if (e.reason == OfficeException.Reason.TOO_BIG) throw e else null }
                    if (uri != null) out.append("<img class=\"sh\" alt=\"\" src=\"").append(uri).append("\" style=\"$pos\">")
                    else out.append("<div class=\"sh ph\" style=\"$pos\">[image]</div>")
                }
                2 -> s.table?.let { out.append("<div class=\"sh\" style=\"$pos\">").append(it).append("</div>") }
            }
        }
    }

    companion object {
        private const val MAX_SLIDES = 300
        private const val MAX_SHAPES = 2000
        private const val MAX_GROUP_DEPTH = 50
        private const val MAX_SLIDE_HTML = 6_000_000
        const val SLIDE_CSS = ".slide{position:relative;overflow:hidden;margin:0 auto;font-family:sans-serif}" +
            ".sh{position:absolute;box-sizing:border-box;padding:4px 7px;line-height:1.2;overflow-wrap:anywhere}" +
            ".sh p{margin:0}img.sh{padding:0;object-fit:fill}table.pt{border-collapse:collapse;width:100%}table.pt td{border:1px solid #999;padding:3px 5px;vertical-align:top}"
    }
}
