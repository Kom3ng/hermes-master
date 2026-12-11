package moe.okay.hermes_master.feature.chat

/**
 * Lightweight, streaming-safe Markdown AST & syntax tokenizer designed for remote agent replies.
 * Handles unclosed fenced code blocks gracefully while chunks are still arriving.
 */
sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletList(val items: List<String>, val ordered: Boolean = false) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String, val isClosed: Boolean) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
}

enum class InlineSpanKind {
    PLAIN,
    BOLD,
    ITALIC,
    CODE,
}

data class InlineSpan(
    val text: String,
    val kind: InlineSpanKind,
)

enum class CodeTokenKind {
    PLAIN,
    KEYWORD,
    STRING,
    COMMENT,
    NUMBER,
    TYPE,
}

data class CodeToken(
    val text: String,
    val kind: CodeTokenKind,
)

object ChatMarkdownParser {
    private val unorderedListRegex = Regex("""^\s*[-*+]\s+(.+)$""")
    private val orderedListRegex = Regex("""^\s*\d+\.\s+(.+)$""")
    private val headingRegex = Regex("""^(#{1,3})\s+(.+)$""")
    private val tableSeparatorCellRegex = Regex("""^:?-{2,}:?$""")

    private val commonKeywords = setOf(
        "fun", "val", "var", "class", "interface", "object", "sealed", "data", "enum",
        "if", "else", "when", "for", "while", "return", "suspend", "import", "package",
        "override", "private", "public", "internal", "def", "async", "await", "from",
        "const", "let", "function", "export", "true", "false", "null", "None", "True",
        "False", "sudo", "echo", "export", "cd", "ls", "grep", "curl", "try", "catch",
    )

    fun parse(markdown: String): List<MarkdownBlock> {
        if (markdown.isEmpty()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // 1. Fenced code block (```lang ... ``` or unclosed during live streaming)
            if (trimmed.startsWith("```")) {
                val language = trimmed.removePrefix("```").trim().ifEmpty { null }
                val codeLines = mutableListOf<String>()
                var closed = false
                i++
                while (i < lines.size) {
                    if (lines[i].trim().startsWith("```")) {
                        closed = true
                        i++
                        break
                    }
                    codeLines += lines[i]
                    i++
                }
                blocks += MarkdownBlock.CodeBlock(
                    language = language,
                    code = codeLines.joinToString("\n"),
                    isClosed = closed,
                )
                continue
            }

            // 2. Headings (#, ##, ###)
            val headingMatch = headingRegex.matchEntire(trimmed)
            if (headingMatch != null) {
                blocks += MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    text = headingMatch.groupValues[2].trim(),
                )
                i++
                continue
            }

            // 3. GFM Pipe Table (header + separator + data rows)
            if (trimmed.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
                val headers = splitTableRow(trimmed)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size) {
                    val rowLine = lines[i].trim()
                    if (rowLine.isEmpty() || !rowLine.contains('|')) break
                    val cells = splitTableRow(rowLine)
                    val normalized = List(headers.size) { idx -> cells.getOrElse(idx) { "" } }
                    rows += normalized
                    i++
                }
                blocks += MarkdownBlock.Table(headers = headers, rows = rows)
                continue
            }

            // 4. Unordered or Ordered lists
            val unordered = unorderedListRegex.matchEntire(line)
            if (unordered != null) {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val match = unorderedListRegex.matchEntire(lines[i]) ?: break
                    items += match.groupValues[1].trim()
                    i++
                }
                blocks += MarkdownBlock.BulletList(items = items, ordered = false)
                continue
            }

            val ordered = orderedListRegex.matchEntire(line)
            if (ordered != null) {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val match = orderedListRegex.matchEntire(lines[i]) ?: break
                    items += match.groupValues[1].trim()
                    i++
                }
                blocks += MarkdownBlock.BulletList(items = items, ordered = true)
                continue
            }

            // 5. Paragraph
            val paragraphLines = mutableListOf<String>()
            while (i < lines.size) {
                val current = lines[i]
                val currentTrimmed = current.trim()
                if (currentTrimmed.isEmpty() ||
                    currentTrimmed.startsWith("```") ||
                    headingRegex.matches(currentTrimmed) ||
                    unorderedListRegex.matches(current) ||
                    orderedListRegex.matches(current) ||
                    (currentTrimmed.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1]))
                ) {
                    break
                }
                paragraphLines += currentTrimmed
                i++
            }
            if (paragraphLines.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(paragraphLines.joinToString(" "))
            }
        }
        return blocks
    }

    fun parseInline(text: String): List<InlineSpan> {
        if (text.isEmpty()) return emptyList()
        val spans = mutableListOf<InlineSpan>()
        val plainBuffer = StringBuilder()

        fun flushPlain() {
            if (plainBuffer.isNotEmpty()) {
                spans += InlineSpan(plainBuffer.toString(), InlineSpanKind.PLAIN)
                plainBuffer.clear()
            }
        }

        var index = 0
        while (index < text.length) {
            when {
                text[index] == '`' -> {
                    val end = text.indexOf('`', startIndex = index + 1)
                    if (end > index) {
                        flushPlain()
                        spans += InlineSpan(text.substring(index + 1, end), InlineSpanKind.CODE)
                        index = end + 1
                    } else {
                        plainBuffer.append(text[index])
                        index++
                    }
                }
                text.startsWith("**", startIndex = index) -> {
                    val end = text.indexOf("**", startIndex = index + 2)
                    if (end > index + 1) {
                        flushPlain()
                        spans += InlineSpan(text.substring(index + 2, end), InlineSpanKind.BOLD)
                        index = end + 2
                    } else {
                        plainBuffer.append("**")
                        index += 2
                    }
                }
                text[index] == '*' && !text.startsWith("**", startIndex = index) -> {
                    val end = text.indexOf('*', startIndex = index + 1)
                    if (end > index + 1) {
                        flushPlain()
                        spans += InlineSpan(text.substring(index + 1, end), InlineSpanKind.ITALIC)
                        index = end + 1
                    } else {
                        plainBuffer.append('*')
                        index++
                    }
                }
                else -> {
                    plainBuffer.append(text[index])
                    index++
                }
            }
        }
        flushPlain()
        return spans
    }

    fun tokenizeCodeLine(line: String, language: String?): List<CodeToken> {
        if (line.isEmpty()) return emptyList()
        val lang = language?.lowercase().orEmpty()
        val tokens = mutableListOf<CodeToken>()
        var i = 0

        fun pushPlain(text: String) {
            if (text.isEmpty()) return
            val last = tokens.lastOrNull()
            if (last != null && last.kind == CodeTokenKind.PLAIN) {
                tokens[tokens.lastIndex] = last.copy(text = last.text + text)
            } else {
                tokens += CodeToken(text, CodeTokenKind.PLAIN)
            }
        }

        while (i < line.length) {
            val ch = line[i]
            val rest = line.substring(i)

            // Line comments
            if (rest.startsWith("//") || (ch == '#' && lang in setOf("", "py", "python", "sh", "bash", "zsh", "yaml", "yml", "toml"))) {
                tokens += CodeToken(rest, CodeTokenKind.COMMENT)
                break
            }

            // String literals
            if (ch == '"' || ch == '\'') {
                var end = i + 1
                while (end < line.length) {
                    if (line[end] == '\\' && end + 1 < line.length) {
                        end += 2
                        continue
                    }
                    if (line[end] == ch) {
                        end++
                        break
                    }
                    end++
                }
                tokens += CodeToken(line.substring(i, end), CodeTokenKind.STRING)
                i = end
                continue
            }

            // Numbers
            if (ch.isDigit()) {
                var end = i + 1
                while (end < line.length && (line[end].isDigit() || line[end] == '.' || line[end] == '_' || line[end] == 'L')) {
                    end++
                }
                tokens += CodeToken(line.substring(i, end), CodeTokenKind.NUMBER)
                i = end
                continue
            }

            // Identifiers / Keywords / PascalCase Types
            if (ch.isLetter() || ch == '_') {
                var end = i + 1
                while (end < line.length && (line[end].isLetterOrDigit() || line[end] == '_')) {
                    end++
                }
                val word = line.substring(i, end)
                val kind = when {
                    word in commonKeywords -> CodeTokenKind.KEYWORD
                    word.first().isUpperCase() && word.any { it.isLowerCase() } -> CodeTokenKind.TYPE
                    else -> CodeTokenKind.PLAIN
                }
                tokens += CodeToken(word, kind)
                i = end
                continue
            }

            pushPlain(ch.toString())
            i++
        }

        return tokens
    }

    private fun isTableSeparator(rawLine: String): Boolean {
        val trimmed = rawLine.trim()
        if (!trimmed.contains('|')) return false
        val cells = splitTableRow(trimmed)
        return cells.isNotEmpty() && cells.all { tableSeparatorCellRegex.matches(it.trim()) }
    }

    private fun splitTableRow(rawLine: String): List<String> =
        rawLine
            .trim()
            .removePrefix("|")
            .removeSuffix("|")
            .split('|')
            .map { it.trim() }
}
