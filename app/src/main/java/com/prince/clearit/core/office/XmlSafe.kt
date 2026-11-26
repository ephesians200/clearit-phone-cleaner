package com.prince.clearit.core.office

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

/** Thrown by a handler to stop parsing early (row/slide caps). SAXException is the sanctioned way to abort a parse. */
class StopParsing : SAXException("stop")

/** First attribute with this local name, in any namespace (w:val, a:val ...). */
fun Attributes.any(local: String): String? {
    for (i in 0 until length) if (getLocalName(i) == local) return getValue(i)
    return null
}

/** Attribute with this local name and NO namespace (e.g. p:sldId's numeric id). */
fun Attributes.plain(local: String): String? {
    for (i in 0 until length) if (getLocalName(i) == local && getURI(i).isNullOrEmpty()) return getValue(i)
    return null
}

/** Attribute in the officeDocument relationships namespace (r:id, r:embed). */
fun Attributes.rel(local: String): String? {
    for (i in 0 until length) if (getLocalName(i) == local && getURI(i) == R_NS) return getValue(i)
    return null
}

/** Namespace-aware SAX base class that hands subclasses plain local element names. */
abstract class Sax : DefaultHandler() {
    open fun start(name: String, a: Attributes) {}
    open fun end(name: String) {}
    open fun text(s: String) {}

    final override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) = start(nameOf(localName, qName), attributes)
    final override fun endElement(uri: String?, localName: String?, qName: String?) = end(nameOf(localName, qName))
    final override fun characters(ch: CharArray, start: Int, length: Int) = text(String(ch, start, length))

    /** Never fetch a DTD or external entity, whatever the document asks for. */
    final override fun resolveEntity(publicId: String?, systemId: String?): InputSource = InputSource(StringReader(""))

    private fun nameOf(local: String?, q: String?) = if (!local.isNullOrEmpty()) local else (q ?: "").substringAfter(':')
}

object XmlSafe {
    /**
     * Parses untrusted XML. OOXML never needs a DTD, so any DOCTYPE or ENTITY declaration is refused outright
     * (blocks XXE and entity-expansion "billion laughs" bombs). EPUB XHTML often carries a plain DOCTYPE, so callers can
     * set [allowDoctype]; entity declarations are still refused and external subsets are never loaded.
     */
    fun parse(bytes: ByteArray, handler: Sax, allowDoctype: Boolean = false) {
        reject(bytes, allowDoctype)
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            for ((f, v) in listOf(
                "http://javax.xml.XMLConstants/feature/secure-processing" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
                "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
            )) try { setFeature(f, v) } catch (_: Exception) { /* not supported by this parser: the other layers still apply */ }
        }
        try {
            factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
        } catch (_: StopParsing) {
            // intentional early stop
        } catch (e: SAXException) {
            throw OfficeException(OfficeException.Reason.CORRUPT, "Malformed XML")
        } catch (e: IOException) {
            throw OfficeException(OfficeException.Reason.CORRUPT, "Unreadable XML")
        }
    }

    private fun reject(b: ByteArray, allowDoctype: Boolean) {
        if (b.size >= 2) { // UTF-16 would hide the markers from the byte scan below
            val b0 = b[0].toInt() and 0xFF; val b1 = b[1].toInt() and 0xFF
            if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF) || (b0 == 0x3C && b1 == 0x00) || (b0 == 0x00 && b1 == 0x3C))
                throw OfficeException(OfficeException.Reason.UNSAFE, "UTF-16 XML is not accepted")
        }
        if (!allowDoctype && contains(b, "<!DOCTYPE")) throw OfficeException(OfficeException.Reason.UNSAFE, "DOCTYPE is not allowed")
        if (contains(b, "<!ENTITY")) throw OfficeException(OfficeException.Reason.UNSAFE, "ENTITY is not allowed")
    }

    private fun contains(b: ByteArray, needle: String): Boolean {
        val n = needle.toByteArray(Charsets.US_ASCII)
        outer@ for (i in 0..b.size - n.size) {
            for (j in n.indices) if (b[i + j] != n[j]) continue@outer
            return true
        }
        return false
    }
}
