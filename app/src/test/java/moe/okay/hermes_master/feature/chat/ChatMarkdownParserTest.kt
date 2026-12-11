package moe.okay.hermes_master.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMarkdownParserTest {
    @Test
    fun parse_headingsListsTablesAndClosedCodeBlocks() {
        val sample = """
            # Release Summary
            Running **final** checks for `hermes serve` with *zero* regressions.

            - Build verified
            - Tests passing

            | Target | Protocol | Status |
            |---|---|---|
            | Gateway | `/api/ws` | Ready |
            | Storage | Tink AEAD | Verified |

            ```kotlin
            fun probe(port: Int): String = "ok"
            ```
        """.trimIndent()

        val blocks = ChatMarkdownParser.parse(sample)
        assertEquals(5, blocks.size)

        val heading = blocks[0] as MarkdownBlock.Heading
        assertEquals(1, heading.level)
        assertEquals("Release Summary", heading.text)

        assertTrue(blocks[1] is MarkdownBlock.Paragraph)

        val list = blocks[2] as MarkdownBlock.BulletList
        assertFalse(list.ordered)
        assertEquals(listOf("Build verified", "Tests passing"), list.items)

        val table = blocks[3] as MarkdownBlock.Table
        assertEquals(listOf("Target", "Protocol", "Status"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("Gateway", "`/api/ws`", "Ready"), table.rows[0])

        val code = blocks[4] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertTrue(code.isClosed)
        assertTrue(code.code.contains("fun probe"))
    }

    @Test
    fun parse_unclosedStreamingFenceRemainsRenderable() {
        val partial = """
            Streaming snippet:

            ```bash
            hermes serve --port 9119
        """.trimIndent()

        val blocks = ChatMarkdownParser.parse(partial)
        assertEquals(2, blocks.size)
        val code = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("bash", code.language)
        assertFalse(code.isClosed)
        assertEquals("hermes serve --port 9119", code.code)
    }

    @Test
    fun parseInline_extractsBoldItalicAndInlineCode() {
        val spans = ChatMarkdownParser.parseInline("Use **AeadSerializer** with *zero* `TODO` tokens.")
        assertTrue(spans.any { it.kind == InlineSpanKind.BOLD && it.text == "AeadSerializer" })
        assertTrue(spans.any { it.kind == InlineSpanKind.ITALIC && it.text == "zero" })
        assertTrue(spans.any { it.kind == InlineSpanKind.CODE && it.text == "TODO" })
    }

    @Test
    fun tokenizeCodeLine_highlightsKeywordsStringsNumbersComments() {
        val tokens = ChatMarkdownParser.tokenizeCodeLine(
            line = """val port = 9119 // default""",
            language = "kotlin",
        )
        assertTrue(tokens.any { it.kind == CodeTokenKind.KEYWORD && it.text == "val" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.NUMBER && it.text == "9119" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.COMMENT && it.text.contains("default") })
    }
}
