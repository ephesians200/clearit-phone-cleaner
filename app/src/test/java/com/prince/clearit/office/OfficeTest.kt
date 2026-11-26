package com.prince.clearit.office

import com.prince.clearit.core.office.DocxRenderer
import com.prince.clearit.core.office.EpubParser
import com.prince.clearit.core.office.OfficeException
import com.prince.clearit.core.office.PptxReader
import com.prince.clearit.core.office.SafeZip
import com.prince.clearit.core.office.Sax
import com.prince.clearit.core.office.XlsxReader
import com.prince.clearit.core.office.XmlSafe
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\""
private const val REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val OD = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

private fun pkg(vararg parts: Pair<String, Any>): File {
    val f = File.createTempFile("ooxml", ".zip").also { it.deleteOnExit() }
    ZipOutputStream(f.outputStream()).use { z ->
        for ((name, data) in parts) {
            z.putNextEntry(ZipEntry(name))
            z.write(if (data is ByteArray) data else (data as String).toByteArray())
            z.closeEntry()
        }
    }
    return f
}

private fun rootRels(target: String) = "_rels/.rels" to """<Relationships xmlns="$REL_NS"><Relationship Id="rId1" Type="$OD/officeDocument" Target="$target"/></Relationships>"""
private fun rels(path: String, vararg r: Triple<String, String, String>) =
    path to "<Relationships xmlns=\"$REL_NS\">" + r.joinToString("") { "<Relationship Id=\"${it.first}\" Type=\"$OD/${it.second}\" Target=\"${it.third}\"/>" } + "</Relationships>"

private inline fun <T> expectOffice(reason: OfficeException.Reason, block: () -> T) {
    try { block(); throw AssertionError("expected OfficeException($reason)") }
    catch (e: OfficeException) { assertEquals(reason, e.reason) }
}

class SafeZipTest {
    @Test fun `resolve handles relative absolute and escaping targets`() {
        assertEquals("media/a.png", SafeZip.resolve("word", "../media/a.png"))
        assertEquals("word/media/a.png", SafeZip.resolve("word", "media/a.png"))
        assertEquals("word/media/a.png", SafeZip.resolve("xl", "/word/media/a.png"))
        assertEquals("word/my file.png", SafeZip.resolve("word", "my%20file.png#frag"))
        assertNull(SafeZip.resolve("word", "../../etc/passwd"))
        assertNull(SafeZip.resolve("", "../x"))
    }

    @Test fun `entries that try to escape the root are ignored`() {
        val z = SafeZip(pkg("ok/a.txt" to "x", "../evil.txt" to "y", "/abs.txt" to "z"))
        assertTrue(z.has("ok/a.txt")); assertFalse(z.has("../evil.txt")); assertTrue(z.has("abs.txt"))
        z.close()
    }

    @Test fun `a file that is not a zip is reported as such (covers password protected Office files)`() {
        val f = File.createTempFile("bad", ".docx").also { it.writeText("not a zip"); it.deleteOnExit() }
        expectOffice(OfficeException.Reason.NOT_A_PACKAGE) { SafeZip(f) }
    }

    @Test fun `per-entry and total decompression budgets are enforced on real bytes`() {
        val z = SafeZip(pkg("a" to ByteArray(60), "b" to ByteArray(60)), maxTotal = 100)
        expectOffice(OfficeException.Reason.TOO_BIG) { z.read("a", maxBytes = 10) }
        z.read("a"); expectOffice(OfficeException.Reason.TOO_BIG) { z.read("b") }
        assertEquals(60, z.readUncounted("b")!!.size) // uncounted reads are only capped per entry
        z.close()
    }
}

class XmlSafeTest {
    private val noop = object : Sax() {}
    @Test fun `DOCTYPE and entity bombs are refused`() {
        val bomb = """<?xml version="1.0"?><!DOCTYPE lolz [<!ENTITY a "aaaa"><!ENTITY b "&a;&a;&a;&a;">]><r>&b;</r>"""
        expectOffice(OfficeException.Reason.UNSAFE) { XmlSafe.parse(bomb.toByteArray(), noop) }
        expectOffice(OfficeException.Reason.UNSAFE) { XmlSafe.parse(bomb.toByteArray(), noop, allowDoctype = true) } // ENTITY still refused
        expectOffice(OfficeException.Reason.UNSAFE) { XmlSafe.parse("<!DOCTYPE html><r/>".toByteArray(), noop) }
        XmlSafe.parse("<!DOCTYPE html><r/>".toByteArray(), noop, allowDoctype = true) // plain DOCTYPE is fine for XHTML
    }

    @Test fun `xxe external entity is refused and UTF-16 is not accepted`() {
        val xxe = """<?xml version="1.0"?><!DOCTYPE r [<!ENTITY x SYSTEM "file:///etc/passwd">]><r>&x;</r>"""
        expectOffice(OfficeException.Reason.UNSAFE) { XmlSafe.parse(xxe.toByteArray(), noop, allowDoctype = true) }
        expectOffice(OfficeException.Reason.UNSAFE) { XmlSafe.parse("<r/>".toByteArray(Charsets.UTF_16), noop) }
    }

    @Test fun `malformed xml is reported as corrupt`() {
        expectOffice(OfficeException.Reason.CORRUPT) { XmlSafe.parse("<r><x></r>".toByteArray(), noop) }
    }
}

class DocxRendererTest {
    private fun docx(body: String, extra: List<Pair<String, Any>> = emptyList(), docRels: String? = null): SafeZip {
        val parts = mutableListOf<Pair<String, Any>>(
            rootRels("word/document.xml"),
            "word/document.xml" to "<w:document $W><w:body>$body</w:body></w:document>",
            "word/styles.xml" to "<w:styles $W><w:style w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/></w:style><w:style w:styleId=\"Title\"><w:name w:val=\"Title\"/></w:style><w:style w:styleId=\"ListBullet\"><w:name w:val=\"List Bullet\"/><w:pPr><w:numPr><w:numId w:val=\"2\"/></w:numPr></w:pPr></w:style></w:styles>",
            "word/numbering.xml" to "<w:numbering $W><w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:numFmt w:val=\"decimal\"/></w:lvl></w:abstractNum><w:abstractNum w:abstractNumId=\"1\"><w:lvl w:ilvl=\"0\"><w:numFmt w:val=\"bullet\"/></w:lvl></w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"1\"/></w:num></w:numbering>",
        )
        if (docRels != null) parts += "word/_rels/document.xml.rels" to docRels
        parts += extra
        return SafeZip(pkg(*parts.toTypedArray()))
    }

    @Test fun `headings formatting lists and tables`() {
        val html = DocxRenderer(docx("""
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Hello</w:t></w:r></w:p>
            <w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:b/><w:i/><w:color w:val="FF0000"/><w:sz w:val="28"/></w:rPr><w:t>Bold red</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>first</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>second</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="2"/></w:numPr></w:pPr><w:r><w:t>dot</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr><w:p><w:r><w:t>wide</w:t></w:r></w:p></w:tc></w:tr><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
        """)).render().html
        assertTrue(html.contains("<h1>Hello</h1>"))
        assertTrue(html.contains("font-weight:bold") && html.contains("font-style:italic") && html.contains("color:#FF0000") && html.contains("font-size:14pt"))
        assertTrue(html.contains("text-align:center"))
        assertTrue(html.contains("<span class=\"mk\">1.</span>first") && html.contains("<span class=\"mk\">2.</span>second") && html.contains("<span class=\"mk\">•</span>dot"))
        assertTrue(html.contains("<table>") && html.contains("colspan=\"2\"") && html.contains(">A<") && html.contains(">B<"))
    }

    @Test fun `list numbering defined by the paragraph style and bare page breaks`() {
        val html = DocxRenderer(docx("""<w:p><w:pPr><w:pStyle w:val="ListBullet"/></w:pPr><w:r><w:t>styled bullet</w:t></w:r></w:p>
            <w:p><w:pPr><w:pStyle w:val="ListBullet"/><w:numPr><w:numId w:val="0"/></w:numPr></w:pPr><w:r><w:t>not a list</w:t></w:r></w:p>
            <w:p><w:r><w:br w:type="page"/></w:r></w:p>""")).render().html
        assertTrue(html.contains("<span class=\"mk\">•</span>styled bullet"))
        assertTrue(html.contains(">not a list<") && !html.contains("•</span>not a list"))
        assertTrue(html.contains("<hr class=\"pb\">") && !html.contains("<p><hr"))
    }

    @Test fun `absurdly deep table nesting is cut off instead of stalling the device`() {
        val n = 5000
        val body = "<w:tbl><w:tr><w:tc>".repeat(n) + "<w:p><w:r><w:t>x</w:t></w:r></w:p>" + "</w:tc></w:tr></w:tbl>".repeat(n)
        val t0 = System.nanoTime()
        val r = DocxRenderer(docx(body)).render()
        assertTrue(r.truncated); assertTrue((System.nanoTime() - t0) / 1_000_000 < 3000)
    }

    @Test fun `document text can never inject markup or css`() {
        val html = DocxRenderer(docx("""<w:p><w:r><w:rPr><w:color w:val="red;background:url(http://evil/x)"/></w:rPr><w:t>&lt;script&gt;alert(1)&lt;/script&gt; &lt;img src=x onerror=y&gt;</w:t></w:r></w:p>""")).render().html
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertFalse(html.contains("<script")); assertFalse(html.contains("<img src=x")); assertFalse(html.contains("evil")); assertFalse(html.contains("color:"))
    }

    @Test fun `fallback copies and tracked deletions do not duplicate text`() {
        val html = DocxRenderer(docx("""
            <w:p><mc:AlternateContent><mc:Choice><w:r><w:t>one</w:t></w:r></mc:Choice><mc:Fallback><w:r><w:t>dup</w:t></w:r></mc:Fallback></mc:AlternateContent>
            <w:del><w:r><w:delText>gone</w:delText></w:r></w:del><w:ins><w:r><w:t>kept</w:t></w:r></w:ins></w:p>""")).render().html
        assertTrue(html.contains("one") && html.contains("kept")); assertFalse(html.contains("dup")); assertFalse(html.contains("gone"))
    }

    @Test fun `images are embedded as data uris, unsupported types become placeholders`() {
        val drawing = { rid: String -> """<w:r><w:drawing><wp:inline><wp:extent cx="1905000" cy="952500"/><a:graphic><a:graphicData><a:blip r:embed="$rid"/></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>""" }
        val z = docx("<w:p>${drawing("rId1")}</w:p><w:p>${drawing("rId2")}</w:p>",
            extra = listOf("word/media/a.png" to byteArrayOf(1, 2, 3), "word/media/b.svg" to "<svg onload=alert(1)/>"),
            docRels = "<Relationships xmlns=\"$REL_NS\"><Relationship Id=\"rId1\" Type=\"$OD/image\" Target=\"media/a.png\"/><Relationship Id=\"rId2\" Type=\"$OD/image\" Target=\"media/b.svg\"/></Relationships>")
        val html = DocxRenderer(z).render().html
        assertTrue(html.contains("src=\"data:image/png;base64,AQID\"") && html.contains("width:200px"))
        assertTrue(html.contains("[image]")); assertFalse(html.contains("svg"))
    }

    @Test fun `hyperlinks keep their text but are never clickable`() {
        val z = docx("""<w:p><w:hyperlink r:id="rId1"><w:r><w:t>site</w:t></w:r></w:hyperlink></w:p>""",
            docRels = "<Relationships xmlns=\"$REL_NS\"><Relationship Id=\"rId1\" Type=\"$OD/hyperlink\" Target=\"https://example.com/\" TargetMode=\"External\"/></Relationships>")
        val html = DocxRenderer(z).render().html
        assertTrue(html.contains("site") && html.contains("title=\"https://example.com/\"")); assertFalse(html.contains("<a "))
    }

    @Test fun `doctype in a document part is refused`() {
        val z = SafeZip(pkg(rootRels("word/document.xml"), "word/document.xml" to """<!DOCTYPE w [<!ENTITY x "y">]><w:document $W><w:body><w:p><w:r><w:t>&x;</w:t></w:r></w:p></w:body></w:document>"""))
        expectOffice(OfficeException.Reason.UNSAFE) { DocxRenderer(z).render() }
    }
}

class XlsxReaderTest {
    private val ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$OD\""

    private fun xlsx(sheet: String, hiddenSecond: Boolean = true): SafeZip = SafeZip(pkg(
        rootRels("xl/workbook.xml"),
        "xl/workbook.xml" to "<workbook $ns><workbookPr/><sheets><sheet name=\"Data &amp; Co\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Secret\" sheetId=\"2\" state=\"${if (hiddenSecond) "hidden" else "visible"}\" r:id=\"rId2\"/></sheets></workbook>",
        rels("xl/_rels/workbook.xml.rels", Triple("rId1", "worksheet", "worksheets/sheet1.xml"), Triple("rId2", "worksheet", "worksheets/sheet2.xml"),
            Triple("rId3", "sharedStrings", "sharedStrings.xml"), Triple("rId4", "styles", "styles.xml")),
        "xl/sharedStrings.xml" to "<sst $ns><si><t>Name</t></si><si><r><t>Rich</t></r><r><t> text</t></r></si><si><t>&lt;b&gt;x&lt;/b&gt;</t></si></sst>",
        "xl/styles.xml" to "<styleSheet $ns><numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"0.0%\"/></numFmts><cellXfs count=\"4\"><xf numFmtId=\"0\"/><xf numFmtId=\"14\"/><xf numFmtId=\"10\"/><xf numFmtId=\"164\"/></cellXfs></styleSheet>",
        "xl/worksheets/sheet1.xml" to sheet,
        "xl/worksheets/sheet2.xml" to "<worksheet $ns><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>hidden data</t></is></c></row></sheetData></worksheet>",
    ))

    @Test fun `values strings dates percentages merges and escaping`() {
        val serial = ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), LocalDate.of(2024, 1, 15))
        val sheets = XlsxReader(xlsx("""<worksheet $ns><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c></row>
            <row r="2"><c r="A2"><v>1234.50</v></c><c r="B2" s="1"><v>$serial</v></c><c r="C2" s="2"><v>0.256</v></c><c r="D2" s="3"><v>0.1234</v></c><c r="E2" t="b"><v>1</v></c></row>
            <row r="3"><c r="A3"><f>1/3</f><v>0.333333333333333</v></c><c r="C3" t="e"><v>#DIV/0!</v></c></row>
            </sheetData><mergeCells><mergeCell ref="D1:E1"/></mergeCells></worksheet>""")).read()
        assertEquals(listOf("Data & Co"), sheets.map { it.name })
        val h = sheets[0].html
        assertTrue(h.contains(">Name<")); assertTrue(h.contains(">Rich text<"))
        assertTrue(h.contains("&lt;b&gt;x&lt;/b&gt;")); assertFalse(h.contains("<b>x"))
        assertTrue(h.contains(">1235<") || h.contains(">1234.5<")) // general format
        assertTrue(h.contains(">2024-01-15<")); assertTrue(h.contains(">25.60%<")); assertTrue(h.contains(">12.3%<")); assertTrue(h.contains(">TRUE<"))
        assertTrue(h.contains(">0.333333333333<")); assertTrue(h.contains(">#DIV/0!<"))
        assertTrue(h.contains("colspan=\"2\"")); assertTrue(h.contains("<th>A</th>") && h.contains("<th>E</th>"))
    }

    @Test fun `hidden sheets are skipped and empty sheets say so`() {
        val sheets = XlsxReader(xlsx("<worksheet $ns><sheetData/></worksheet>", hiddenSecond = true)).read()
        assertEquals(1, sheets.size); assertTrue(sheets[0].html.contains("empty")); assertFalse(sheets[0].html.contains("hidden data"))
    }

    @Test fun `row cap truncates and flags it`() {
        val rows = (1..3005).joinToString("") { "<row r=\"$it\"><c r=\"A$it\"><v>$it</v></c></row>" }
        val s = XlsxReader(xlsx("<worksheet $ns><sheetData>$rows</sheetData></worksheet>")).read()[0]
        assertTrue(s.truncated); assertTrue(s.html.contains(">3000<")); assertFalse(s.html.contains(">3001<"))
    }

    @Test fun `column helpers`() {
        assertEquals(27, XlsxReader.colIndex("AB12")); assertEquals("AB", XlsxReader.colName(27)); assertEquals(-1, XlsxReader.colIndex("12"))
    }
}

class PptxReaderTest {
    private val ns = "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$OD\""

    private fun deck(slideBody: String): PptxReader.Deck = PptxReader(SafeZip(pkg(
        rootRels("ppt/presentation.xml"),
        "ppt/presentation.xml" to "<p:presentation $ns><p:sldIdLst><p:sldId id=\"256\" r:id=\"rId2\"/></p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"5143500\"/></p:presentation>",
        rels("ppt/_rels/presentation.xml.rels", Triple("rId2", "slide", "slides/slide1.xml")),
        "ppt/slides/slide1.xml" to "<p:sld $ns><p:cSld><p:spTree>$slideBody</p:spTree></p:cSld></p:sld>",
        rels("ppt/slides/_rels/slide1.xml.rels", Triple("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"), Triple("rId2", "image", "../media/image1.png")),
        "ppt/slideLayouts/slideLayout1.xml" to "<p:sldLayout $ns><p:cSld><p:spTree><p:sp><p:nvSpPr><p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"457200\" y=\"205979\"/><a:ext cx=\"8229600\" cy=\"857250\"/></a:xfrm></p:spPr></p:sp></p:spTree></p:cSld></p:sldLayout>",
        "ppt/media/image1.png" to byteArrayOf(9, 9, 9),
        "ppt/theme/theme1.xml" to "<a:theme $ns><a:themeElements><a:clrScheme name=\"x\"><a:dk1><a:sysClr val=\"windowText\" lastClr=\"111111\"/></a:dk1><a:lt1><a:sysClr val=\"window\" lastClr=\"FAFAFA\"/></a:lt1><a:accent1><a:srgbClr val=\"123456\"/></a:accent1></a:clrScheme></a:themeElements></a:theme>",
    ))).read()

    private fun text(t: String, extra: String = "") = "<p:txBody><a:p><a:r><a:rPr lang=\"en\" $extra/><a:t>$t</a:t></a:r></a:p></p:txBody>"

    @Test fun `size, placeholder inheritance, formatting, fills and theme colours`() {
        val d = deck("""
          <p:sp><p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr><p:spPr/>
            <p:txBody><a:p><a:r><a:rPr sz="4400" b="1"><a:solidFill><a:srgbClr val="FF0000"/></a:solidFill></a:rPr><a:t>Hello &lt;b&gt;</a:t></a:r></a:p></p:txBody></p:sp>
          <p:sp><p:nvSpPr><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="914400" y="1828800"/><a:ext cx="3657600" cy="914400"/></a:xfrm><a:solidFill><a:schemeClr val="accent1"/></a:solidFill></p:spPr>${text("Box")}</p:sp>
        """)
        assertEquals(960, d.widthPx); assertEquals(540, d.heightPx); assertEquals(1, d.slides.size)
        val s = d.slides[0]
        assertTrue(s.contains("left:48px;top:22px;width:864px;height:90px")) // from the layout, not the slide
        assertTrue(s.contains("font-size:58.67px") && s.contains("font-weight:bold") && s.contains("color:#FF0000"))
        assertTrue(s.contains("Hello &lt;b&gt;")); assertFalse(s.contains("<b>"))
        assertTrue(s.contains("left:96px;top:192px;width:384px;height:96px") && s.contains("background:#123456"))
        assertTrue(s.contains("background:#FAFAFA") && s.contains("color:#111111")) // theme bg1 / tx1
    }

    @Test fun `group transforms, tables, pictures and bullets`() {
        val d = deck("""
          <p:grpSp><p:nvGrpSpPr/><p:grpSpPr><a:xfrm><a:off x="1000000" y="1000000"/><a:ext cx="2000000" cy="2000000"/><a:chOff x="0" y="0"/><a:chExt cx="4000000" cy="4000000"/></a:xfrm></p:grpSpPr>
            <p:sp><p:nvSpPr><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="2000000" y="2000000"/><a:ext cx="1000000" cy="1000000"/></a:xfrm></p:spPr>${text("inGroup")}</p:sp></p:grpSp>
          <p:graphicFrame><p:xfrm><a:off x="95250" y="95250"/><a:ext cx="952500" cy="476250"/></p:xfrm><a:graphic><a:graphicData><a:tbl><a:tr><a:tc><p:txBody><a:p><a:r><a:t>c1</a:t></a:r></a:p></p:txBody></a:tc><a:tc gridSpan="1"><p:txBody><a:p><a:r><a:t>c2</a:t></a:r></a:p></p:txBody></a:tc></a:tr></a:tbl></a:graphicData></a:graphic></p:graphicFrame>
          <p:pic><p:nvPicPr/><p:blipFill><a:blip r:embed="rId2"/></p:blipFill><p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="952500" cy="952500"/></a:xfrm></p:spPr></p:pic>
          <p:sp><p:nvSpPr><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="0" y="3000000"/><a:ext cx="3000000" cy="900000"/></a:xfrm></p:spPr><p:txBody><a:p><a:pPr><a:buChar char="x"/></a:pPr><a:r><a:t>point</a:t></a:r></a:p></p:txBody></p:sp>
        """)
        val s = d.slides[0]
        assertTrue(s.contains("left:210px;top:210px;width:52px;height:52px")) // group offset + scale applied to the child
        assertTrue(s.contains("<table class=\"pt\"><tr><td><p") && s.contains("c1") && s.contains("c2"))
        assertTrue(s.contains("src=\"data:image/png;base64,CQkJ\""))
        assertTrue(s.contains("&bull; point"))
    }

    @Test fun `body placeholders get bullets unless the paragraph says none, subtitles and text boxes do not`() {
        val xf = "<p:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"952500\" cy=\"952500\"/></a:xfrm></p:spPr>"
        val d = deck("""
          <p:sp><p:nvSpPr><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr>$xf<p:txBody><a:p><a:r><a:t>inherited</a:t></a:r></a:p><a:p><a:pPr><a:buNone/></a:pPr><a:r><a:t>plain</a:t></a:r></a:p></p:txBody></p:sp>
          <p:sp><p:nvSpPr><p:nvPr><p:ph type="subTitle" idx="1"/></p:nvPr></p:nvSpPr>$xf${text("sub")}</p:sp>
          <p:sp><p:nvSpPr><p:nvPr/></p:nvSpPr>$xf${text("box")}</p:sp>""")
        val s = d.slides[0]
        assertTrue(s.contains("&bull; inherited")); assertFalse(s.contains("&bull; plain")); assertFalse(s.contains("&bull; sub")); assertFalse(s.contains("&bull; box"))
    }

    @Test fun `unpositionable shapes are skipped rather than guessed`() {
        val d = deck("""<p:sp><p:nvSpPr><p:nvPr/></p:nvSpPr><p:spPr/>${text("floating")}</p:sp>""")
        assertFalse(d.slides[0].contains("floating"))
    }
}

class EpubParserTest {
    private fun epub(vararg extra: Pair<String, Any>): SafeZip {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>My Book</dc:title></metadata>
            <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
            <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/><item id="img" href="img/a.png" media-type="image/png"/></manifest>
            <spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>"""
        val nav = """<!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="text/ch1.xhtml">Intro</a></li><li><a href="text/ch2.xhtml#s1">Second  part</a></li></ol></nav></body></html>"""
        return SafeZip(pkg(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/content.opf" to opf, "OEBPS/nav.xhtml" to nav, "OEBPS/text/ch1.xhtml" to "<html/>", "OEBPS/text/ch2.xhtml" to "<html/>", *extra,
        ))
    }

    @Test fun `reading order titles and media types`() {
        val b = EpubParser.parse(epub())
        assertEquals("My Book", b.title)
        assertEquals(listOf("OEBPS/text/ch1.xhtml" to "Intro", "OEBPS/text/ch2.xhtml" to "Second part"), b.chapters.map { it.path to it.title })
        assertEquals("image/png", b.mediaTypes["OEBPS/img/a.png"]); assertFalse(b.drm)
    }

    @Test fun `the table of contents page in the spine is not listed as a chapter`() {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf"><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="a.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="nav"/><itemref idref="c1"/></spine></package>"""
        val z = SafeZip(pkg("META-INF/container.xml" to """<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>""", "b.opf" to opf,
            "nav.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="a.xhtml">Only chapter</a></li></ol></nav></body></html>""", "a.xhtml" to "<html/>"))
        assertEquals(listOf("Only chapter"), EpubParser.parse(z).chapters.map { it.title })
    }

    @Test fun `ncx titles are used when there is no nav document`() {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf"><manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="c1" href="a.xhtml" media-type="application/xhtml+xml"/></manifest><spine toc="ncx"><itemref idref="c1"/></spine></package>"""
        val ncx = """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap><navPoint><navLabel><text>Chapter One</text></navLabel><content src="a.xhtml"/></navPoint></navMap></ncx>"""
        val z = SafeZip(pkg("META-INF/container.xml" to """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""", "book.opf" to opf, "toc.ncx" to ncx, "a.xhtml" to "<html/>"))
        assertEquals("Chapter One", EpubParser.parse(z).chapters.single().title)
    }

    @Test fun `drm is detected but font obfuscation is not drm`() {
        val fonts = """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><EncryptedData><EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/></EncryptedData></encryption>"""
        val aes = """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><EncryptedData><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/></EncryptedData></encryption>"""
        assertFalse(EpubParser.parse(epub("META-INF/encryption.xml" to fonts)).drm)
        assertTrue(EpubParser.parse(epub("META-INF/encryption.xml" to aes)).drm)
    }

    @Test fun `a package without readable chapters is corrupt`() {
        val z = SafeZip(pkg("META-INF/container.xml" to """<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>""", "b.opf" to """<package xmlns="http://www.idpf.org/2007/opf"><manifest/><spine/></package>"""))
        expectOffice(OfficeException.Reason.CORRUPT) { EpubParser.parse(z) }
    }
}

class EpubSourceTest {
    private fun source(theme: com.prince.clearit.core.office.DocTheme = com.prince.clearit.core.office.DocTheme.LIGHT): com.prince.clearit.core.office.EpubSource {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf"><manifest><item id="c1" href="t/a.xhtml" media-type="application/xhtml+xml"/><item id="s" href="s.js" media-type="text/javascript"/></manifest><spine><itemref idref="c1"/></spine></package>"""
        val z = SafeZip(pkg(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/c.opf"/></rootfiles></container>""",
            "OEBPS/c.opf" to opf,
            "OEBPS/t/a.xhtml" to "<html><head><title>x</title></head><body><script>alert(1)</script><p>hi</p></body></html>",
            "OEBPS/s.js" to "alert(1)", "OEBPS/pic.png" to byteArrayOf(1, 2), "secret.txt" to "no",
        ))
        return com.prince.clearit.core.office.EpubSource(z, EpubParser.parse(z), theme)
    }

    @Test fun `serves chapter with theme css injected and images raw`() {
        val s = source(com.prince.clearit.core.office.DocTheme.DARK)
        val ch = s.resolve("/OEBPS/t/a.xhtml")!!
        val html = String(ch.bytes)
        assertEquals("text/html", ch.mime)
        assertTrue(html.contains("#101215") && html.contains("viewport") && html.indexOf("<style>") < html.indexOf("</head>"))
        assertEquals("image/png", s.resolve("/OEBPS/pic.png")!!.mime)
    }

    @Test fun `scripts, unknown files and traversal are refused`() {
        val s = source()
        assertNull(s.resolve("/OEBPS/s.js")); assertNull(s.resolve("/nope.html")); assertNull(s.resolve("/../etc/passwd")); assertNull(s.resolve("/secret.txt"))
    }

    @Test fun `theme can change without recreating the source`() {
        val s = source()
        assertFalse(String(s.resolve("/OEBPS/t/a.xhtml")!!.bytes).contains("#f4ecd8"))
        s.theme = com.prince.clearit.core.office.DocTheme.SEPIA
        assertTrue(String(s.resolve("/OEBPS/t/a.xhtml")!!.bytes).contains("#f4ecd8"))
    }
}
