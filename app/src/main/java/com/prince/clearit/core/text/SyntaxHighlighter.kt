package com.prince.clearit.core.text

enum class Lang { PLAIN, JSON, XML, MARKDOWN, CODE_SLASH, CODE_HASH }
enum class Token { KEYWORD, STRING, NUMBER, COMMENT, TAG, ATTRIBUTE, HEADING }
data class Span(val start: Int, val end: Int, val token: Token)

/**
 * Deliberately small, line-based highlighter (no parser, no state between lines), so it is fast on huge files and
 * cannot be driven into pathological behaviour by hostile input. Multi-line constructs are not tracked.
 */
object SyntaxHighlighter {
    private val slash = setOf("kt", "kts", "java", "js", "ts", "c", "h", "cpp", "hpp", "cs", "go", "rs", "php", "swift", "css", "gradle", "sql")
    private val hash = setOf("py", "sh", "rb", "yml", "yaml", "toml", "ini", "conf", "properties")

    private val keywords = setOf(
        "if", "else", "for", "while", "do", "return", "fun", "val", "var", "class", "object", "interface", "import",
        "package", "def", "function", "const", "let", "public", "private", "protected", "static", "void", "new",
        "null", "true", "false", "try", "catch", "finally", "throw", "when", "in", "is", "as", "from", "with",
        "struct", "enum", "impl", "fn", "async", "await", "switch", "case", "break", "continue", "None", "True", "False",
        "select", "insert", "update", "delete", "where", "elif", "lambda", "yield", "override", "this", "self",
    )

    fun langFor(fileName: String): Lang {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when {
            ext == "json" -> Lang.JSON
            ext in setOf("xml", "html", "htm", "svg") -> Lang.XML
            ext in setOf("md", "markdown") -> Lang.MARKDOWN
            ext in slash -> Lang.CODE_SLASH
            ext in hash -> Lang.CODE_HASH
            else -> Lang.PLAIN
        }
    }

    private val codeSlash = Regex("""(//.*)|("(?:\\.|[^"\\])*"?|'(?:\\.|[^'\\])*'?)|(\b\d+(?:\.\d+)?\b)|([A-Za-z_]\w*)""")
    private val codeHash = Regex("""(#.*)|("(?:\\.|[^"\\])*"?|'(?:\\.|[^'\\])*'?)|(\b\d+(?:\.\d+)?\b)|([A-Za-z_]\w*)""")
    private val jsonTok = Regex("""("(?:\\.|[^"\\])*"?)(\s*:)?|(-?\b\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b)|\b(true|false|null)\b""")
    private val xmlComment = Regex("""<!--.*?(-->|$)""")
    private val xmlTag = Regex("""</?[A-Za-z_][\w:.-]*|/?>""")
    private val xmlAttr = Regex("""\s([A-Za-z_][\w:.-]*)=""")
    private val xmlStr = Regex(""""[^"]*"?|'[^']*'?""")
    private val mdCode = Regex("""`[^`]*`""")

    fun spans(line: String, lang: Lang): List<Span> {
        if (line.isEmpty() || lang == Lang.PLAIN) return emptyList()
        return when (lang) {
            Lang.JSON -> json(line)
            Lang.XML -> xml(line)
            Lang.MARKDOWN -> markdown(line)
            Lang.CODE_SLASH -> code(line, codeSlash)
            Lang.CODE_HASH -> code(line, codeHash)
            Lang.PLAIN -> emptyList()
        }
    }

    private fun code(line: String, re: Regex): List<Span> {
        val out = ArrayList<Span>()
        for (m in re.findAll(line)) {
            val token = when {
                m.groups[1] != null -> Token.COMMENT
                m.groups[2] != null -> Token.STRING
                m.groups[3] != null -> Token.NUMBER
                m.groups[4] != null && m.value in keywords -> Token.KEYWORD
                else -> null
            } ?: continue
            out += Span(m.range.first, m.range.last + 1, token)
            if (token == Token.COMMENT) break
        }
        return out
    }

    private fun json(line: String): List<Span> = jsonTok.findAll(line).map { m ->
        val token = when {
            m.groups[1] != null -> if (m.groups[2] != null) Token.ATTRIBUTE else Token.STRING
            m.groups[3] != null -> Token.NUMBER
            else -> Token.KEYWORD
        }
        // For keys, colour only the quoted part, not the colon.
        val end = if (m.groups[1] != null) m.groups[1]!!.range.last + 1 else m.range.last + 1
        Span(m.range.first, end, token)
    }.toList()

    private fun xml(line: String): List<Span> {
        val out = ArrayList<Span>()
        val comments = xmlComment.findAll(line).map { it.range }.toList()
        comments.forEach { out += Span(it.first, it.last + 1, Token.COMMENT) }
        fun inComment(i: Int) = comments.any { i in it }
        xmlTag.findAll(line).filterNot { inComment(it.range.first) }.forEach { out += Span(it.range.first, it.range.last + 1, Token.TAG) }
        xmlAttr.findAll(line).filterNot { inComment(it.range.first) }.forEach {
            val g = it.groups[1]!!.range; out += Span(g.first, g.last + 1, Token.ATTRIBUTE)
        }
        xmlStr.findAll(line).filterNot { inComment(it.range.first) }.forEach { out += Span(it.range.first, it.range.last + 1, Token.STRING) }
        return out.sortedBy { it.start }
    }

    private fun markdown(line: String): List<Span> = when {
        line.startsWith("#") -> listOf(Span(0, line.length, Token.HEADING))
        line.startsWith("```") -> listOf(Span(0, line.length, Token.COMMENT))
        else -> mdCode.findAll(line).map { Span(it.range.first, it.range.last + 1, Token.STRING) }.toList()
    }
}
