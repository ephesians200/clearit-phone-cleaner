package com.prince.clearit.core.office

import org.xml.sax.Attributes

data class Rel(val id: String, val type: String, val target: String, val external: Boolean)

object Rels {
    fun relsPathFor(part: String): String {
        val dir = SafeZip.dirOf(part)
        val name = part.substringAfterLast('/')
        return (if (dir.isEmpty()) "" else "$dir/") + "_rels/$name.rels"
    }

    fun parse(bytes: ByteArray?): Map<String, Rel> {
        if (bytes == null) return emptyMap()
        val out = LinkedHashMap<String, Rel>()
        XmlSafe.parse(bytes, object : Sax() {
            override fun start(name: String, a: Attributes) {
                if (name != "Relationship") return
                val id = a.plain("Id") ?: return
                out[id] = Rel(id, a.plain("Type") ?: "", a.plain("Target") ?: return, a.plain("TargetMode") == "External")
            }
        })
        return out
    }

    /** Relationships of [part] by id. A missing or broken .rels file simply yields no relationships. */
    fun of(zip: SafeZip, part: String): Map<String, Rel> =
        try { parse(zip.read(relsPathFor(part))) } catch (e: OfficeException) { if (e.reason == OfficeException.Reason.TOO_BIG) throw e else emptyMap() }

    /** Absolute package path of the target of [rel], or null for external links / paths that leave the package. */
    fun target(part: String, rel: Rel): String? = if (rel.external) null else SafeZip.resolve(SafeZip.dirOf(part), rel.target)

    /** The main part (word/document.xml, xl/workbook.xml, ppt/presentation.xml) via the package's root relationships. */
    fun mainPart(zip: SafeZip, default: String): String {
        val root = try { parse(zip.read("_rels/.rels")) } catch (e: OfficeException) { emptyMap() }
        val r = root.values.firstOrNull { it.type.endsWith("/officeDocument") }
        return (r?.let { SafeZip.resolve("", it.target) } ?: default).takeIf { zip.has(it) } ?: default
    }
}
