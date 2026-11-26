package com.prince.clearit.core.office

import org.xml.sax.Attributes

data class EpubChapter(val path: String, val title: String)

/** Parsed structure of an EPUB: reading order, chapter titles, media types. [drm] means the content is encrypted. */
class EpubBook(
    val title: String?,
    val chapters: List<EpubChapter>,
    val mediaTypes: Map<String, String>,
    val drm: Boolean,
)

object EpubParser {
    private const val MAX_CHAPTERS = 2000
    private val fontAlgorithms = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")

    fun parse(zip: SafeZip): EpubBook {
        val container = zip.read("META-INF/container.xml") ?: throw OfficeException(OfficeException.Reason.CORRUPT, "Missing container.xml")
        var opfPath: String? = null
        XmlSafe.parse(container, object : Sax() {
            override fun start(name: String, a: Attributes) { if (name == "rootfile" && opfPath == null) opfPath = a.plain("full-path") }
        }, allowDoctype = true)
        val opf = opfPath?.let { SafeZip.normalize(it) } ?: throw OfficeException(OfficeException.Reason.CORRUPT, "No package document")
        val opfDir = SafeZip.dirOf(opf)

        class Item(val id: String, val path: String, val type: String, val props: String)
        val items = LinkedHashMap<String, Item>()
        val spine = ArrayList<String>()
        var tocId: String? = null
        var title: String? = null
        XmlSafe.parse(zip.read(opf) ?: throw OfficeException(OfficeException.Reason.CORRUPT, "Missing package document"), object : Sax() {
            var inTitle = false
            override fun start(name: String, a: Attributes) {
                when (name) {
                    "item" -> {
                        val id = a.plain("id") ?: return
                        val path = SafeZip.resolve(opfDir, a.plain("href") ?: return) ?: return
                        items[id] = Item(id, path, a.plain("media-type") ?: "", a.plain("properties") ?: "")
                    }
                    "spine" -> tocId = a.plain("toc")
                    "itemref" -> a.plain("idref")?.let { if (spine.size < MAX_CHAPTERS) spine += it }
                    "title" -> if (title == null) inTitle = true
                }
            }
            override fun end(name: String) { if (name == "title") inTitle = false }
            override fun text(s: String) { if (inTitle) title = ((title ?: "") + s).take(300) }
        }, allowDoctype = true)

        // Chapter titles from the EPUB3 nav document, or the EPUB2 NCX.
        val titles = HashMap<String, String>()
        try {
            items.values.firstOrNull { "nav" in it.props.split(' ') }?.let { nav ->
                zip.read(nav.path)?.let { readNav(it, SafeZip.dirOf(nav.path), titles) }
            }
            if (titles.isEmpty()) tocId?.let { items[it] }?.let { ncx ->
                zip.read(ncx.path)?.let { readNcx(it, SafeZip.dirOf(ncx.path), titles) }
            }
        } catch (e: OfficeException) { if (e.reason == OfficeException.Reason.TOO_BIG) throw e /* a broken TOC is not fatal */ }

        val readable = spine.mapNotNull { items[it] }.filter { it.type == "application/xhtml+xml" || it.type == "text/html" }
        // Many books list the table-of-contents page in the spine; it is navigation, not a chapter.
        val chapterItems = readable.filterNot { "nav" in it.props.split(' ') }.ifEmpty { readable }
        val chapters = chapterItems.mapIndexed { i, it -> EpubChapter(it.path, titles[it.path] ?: "Section ${i + 1}") }
        if (chapters.isEmpty()) throw OfficeException(OfficeException.Reason.CORRUPT, "No readable chapters")

        return EpubBook(title, chapters, items.values.associate { it.path to it.type }, isDrm(zip))
    }

    /** True if any resource is encrypted with something other than the font-obfuscation algorithms. */
    private fun isDrm(zip: SafeZip): Boolean {
        val b = zip.read("META-INF/encryption.xml") ?: return false
        val text = String(b, Charsets.UTF_8)
        return Regex("Algorithm\\s*=\\s*[\"']([^\"']+)[\"']").findAll(text).any { it.groupValues[1] !in fontAlgorithms }
    }

    private fun readNav(bytes: ByteArray, dir: String, out: MutableMap<String, String>) {
        XmlSafe.parse(bytes, object : Sax() {
            var inToc = false; var href: String? = null; val sb = StringBuilder()
            override fun start(name: String, a: Attributes) {
                when (name) {
                    "nav" -> inToc = a.any("type")?.split(' ')?.contains("toc") == true
                    "a" -> if (inToc) { href = a.plain("href"); sb.setLength(0) }
                }
            }
            override fun text(s: String) { if (inToc && href != null) sb.append(s) }
            override fun end(name: String) {
                when (name) {
                    "a" -> if (inToc) {
                        href?.let { h -> SafeZip.resolve(dir, h)?.let { p -> out.putIfAbsent(p, sb.toString().trim().replace(Regex("\\s+"), " ").take(200)) } }
                        href = null
                    }
                    "nav" -> inToc = false
                }
            }
        }, allowDoctype = true)
    }

    private fun readNcx(bytes: ByteArray, dir: String, out: MutableMap<String, String>) {
        XmlSafe.parse(bytes, object : Sax() {
            var inLabel = false; var label = StringBuilder()
            override fun start(name: String, a: Attributes) {
                when (name) {
                    "navLabel" -> { inLabel = true; label = StringBuilder() }
                    "content" -> a.plain("src")?.let { s -> SafeZip.resolve(dir, s)?.let { p -> out.putIfAbsent(p, label.toString().trim().take(200)) } }
                }
            }
            override fun text(s: String) { if (inLabel) label.append(s) }
            override fun end(name: String) { if (name == "navLabel") inLabel = false }
        }, allowDoctype = true)
    }
}
