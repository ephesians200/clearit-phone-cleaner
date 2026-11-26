package com.prince.clearit.reader

import com.prince.clearit.core.media.ReaderType
import com.prince.clearit.core.media.ReaderTypes
import com.prince.clearit.core.text.Lang
import com.prince.clearit.core.text.SyntaxHighlighter
import com.prince.clearit.core.text.TextChunker
import com.prince.clearit.core.text.Token
import com.prince.clearit.core.zip.ExtractSink
import com.prince.clearit.core.zip.ZipPathGuard
import com.prince.clearit.core.zip.ZipTools
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTypesTest {
    @Test fun `extension beats a wrong mime and office files never become zip`() {
        assertEquals(ReaderType.PDF, ReaderTypes.detect("a.PDF", "application/octet-stream"))
        assertEquals(ReaderType.DOCX, ReaderTypes.detect("a.docx", "application/zip")) // a docx is a zip, but must open as a document
        assertEquals(ReaderType.XLSX, ReaderTypes.detect("a.XLSX", null))
        assertEquals(ReaderType.PPTX, ReaderTypes.detect("x", "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
        assertEquals(ReaderType.EPUB, ReaderTypes.detect("b.epub", null))
        assertEquals(ReaderType.HTML, ReaderTypes.detect("p.htm", "text/plain"))
        assertEquals(ReaderType.UNSUPPORTED, ReaderTypes.detect("legacy.doc", "application/msword"))
        assertEquals(ReaderType.UNSUPPORTED, ReaderTypes.detect("legacy.xls", null))
        assertEquals(ReaderType.ZIP, ReaderTypes.detect("a.zip", null))
        assertEquals(ReaderType.IMAGE, ReaderTypes.detect("noext", "image/png"))
        assertEquals(ReaderType.TEXT, ReaderTypes.detect("x", "image/svg+xml"))
        assertEquals(ReaderType.AUDIO, ReaderTypes.detect("x.m4a", null))
        assertEquals(ReaderType.UNSUPPORTED, ReaderTypes.detect("x.bin", null))
    }
}

class ZipPathGuardTest {
    @Test fun `traversal absolute and drive paths are refused`() {
        listOf("../evil", "a/../../evil", "/etc/passwd", "C:\\win\\x", "a\\..\\..\\x", "", "a\u0000b", "..").forEach {
            assertNull("should reject '$it'", ZipPathGuard.sanitize(it))
        }
    }

    @Test fun `normal names are normalised`() {
        assertEquals(listOf("a", "b.txt"), ZipPathGuard.sanitize("a//./b.txt"))
        assertEquals(listOf("dir", "f"), ZipPathGuard.sanitize("dir\\f"))
        assertEquals(listOf("dir"), ZipPathGuard.sanitize("dir/"))
        assertNull(ZipPathGuard.sanitize("a/" .repeat(70)))
    }
}

class ZipToolsTest {
    private class MemorySink : ExtractSink {
        val files = LinkedHashMap<String, ByteArray>()
        val dirs = mutableSetOf<String>()
        override fun mkdirs(path: List<String>) { dirs += path.joinToString("/") }
        override fun create(path: List<String>): OutputStream = object : ByteArrayOutputStream() {
            override fun close() { super.close(); files[path.joinToString("/")] = toByteArray() }
        }
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): File {
        val f = File.createTempFile("zip", ".zip").also { it.deleteOnExit() }
        ZipOutputStream(f.outputStream()).use { z -> entries.forEach { (n, d) -> z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
        return f
    }

    @Test fun `slip entries are listed as unsafe and never extracted`() {
        val f = zip("ok/a.txt" to "hi".toByteArray(), "../evil.txt" to "x".toByteArray(), "/abs.txt" to "x".toByteArray())
        val list = ZipTools.list(f)
        assertEquals(2, list.count { it.unsafe })
        val sink = MemorySink()
        val r = ZipTools.extract(f, sink)
        assertEquals(listOf("ok/a.txt"), sink.files.keys.toList())
        assertEquals(1, r.files); assertEquals(2, r.skippedUnsafe)
        assertTrue("ok" in sink.dirs)
    }

    @Test fun `extraction stops at the byte limit using real bytes written`() {
        val f = zip("big.bin" to ByteArray(200_000), "next.bin" to ByteArray(10))
        val sink = MemorySink()
        val r = ZipTools.extract(f, sink, maxTotalBytes = 50_000)
        assertNotNull(r.abortedReason)
        assertTrue(sink.files.isEmpty() || sink.files.values.all { it.size <= 50_000 })
    }

    @Test fun `cancel stops extraction`() {
        val f = zip("a" to ByteArray(10), "b" to ByteArray(10))
        val r = ZipTools.extract(f, MemorySink(), shouldContinue = { false })
        assertEquals("cancelled", r.abortedReason); assertEquals(0, r.files)
    }

    @Test fun `include filter limits what is extracted`() {
        val f = zip("a/x" to ByteArray(1), "b/y" to ByteArray(1))
        val sink = MemorySink()
        ZipTools.extract(f, sink, include = { it.path.startsWith("b/") })
        assertEquals(listOf("b/y"), sink.files.keys.toList())
    }
}

class TextChunkerTest {
    private fun readAll(text: String, chunk: Int, maxLine: Int = 4000): List<String> {
        val c = TextChunker(ByteArrayInputStream(text.toByteArray()), chunk, maxLine)
        return generateSequence { c.next() }.flatten().toList()
    }

    @Test fun `lines survive chunk boundaries and multibyte characters`() {
        val text = "héllo\nwörld ünï\n日本語のテキスト\nlast"
        for (chunk in listOf(7, 8, 16, 1024)) assertEquals("chunk=$chunk", text.split('\n'), readAll(text, chunk))
    }

    @Test fun `crlf and trailing newline are handled`() {
        assertEquals(listOf("a", "b"), readAll("a\r\nb\r\n", 64))
        assertEquals(emptyList<String>(), readAll("", 64))
    }

    @Test fun `very long lines are split and nothing is lost`() {
        val long = "x".repeat(10_000)
        val lines = readAll(long, 4096, maxLine = 4000)
        assertTrue(lines.all { it.length <= 4000 })
        assertEquals(long, lines.joinToString(""))
    }
}

class SyntaxHighlighterTest {
    @Test fun `kotlin line gets keyword string and comment spans`() {
        val line = """val x = "a" // hi"""
        val spans = SyntaxHighlighter.spans(line, Lang.CODE_SLASH)
        assertEquals(Token.KEYWORD, spans[0].token)
        assertTrue(spans.any { it.token == Token.STRING })
        val c = spans.last(); assertEquals(Token.COMMENT, c.token); assertEquals(line.length, c.end)
    }

    @Test fun `json keys and values differ`() {
        val spans = SyntaxHighlighter.spans("""  "k": "v", "n": 12, "b": true""", Lang.JSON)
        assertEquals(listOf(Token.ATTRIBUTE, Token.STRING, Token.ATTRIBUTE, Token.NUMBER, Token.ATTRIBUTE, Token.KEYWORD), spans.map { it.token })
    }

    @Test fun `xml tags attributes and strings`() {
        val tokens = SyntaxHighlighter.spans("""<a href="x">""", Lang.XML).map { it.token }
        assertTrue(Token.TAG in tokens && Token.ATTRIBUTE in tokens && Token.STRING in tokens)
    }

    @Test fun `language by extension`() {
        assertEquals(Lang.JSON, SyntaxHighlighter.langFor("a.JSON"))
        assertEquals(Lang.PLAIN, SyntaxHighlighter.langFor("a.txt"))
        assertEquals(Lang.MARKDOWN, SyntaxHighlighter.langFor("README.md"))
    }
}

class ZipTreeTest {
    private fun e(path: String, dir: Boolean = false, unsafe: Boolean = false) =
        com.prince.clearit.core.zip.ZipEntryInfo(path, 1, 1, dir, unsafe)

    @Test fun `builds folders from flat paths and hides unsafe entries`() {
        val entries = listOf(e("a.txt"), e("docs/b.txt"), e("docs/sub/c.txt"), e("empty/", dir = true), e("../x", unsafe = true))
        val root = com.prince.clearit.core.zip.ZipTree.children(entries, emptyList())
        assertEquals(listOf("docs", "empty", "a.txt"), root.map { it.name })
        val docs = com.prince.clearit.core.zip.ZipTree.children(entries, listOf("docs"))
        assertEquals(listOf("sub", "b.txt"), docs.map { it.name })
        assertEquals("docs/sub", docs.first().fullPath)
    }
}
