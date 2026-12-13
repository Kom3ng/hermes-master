package moe.okay.hermes_master.core.designsystem.text

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsiTextParserTest {

    private val defaultFg = Color(0xFFE6EBF7)
    private val defaultBg = Color(0xFF0B0E17)

    @Test
    fun plainText_fastPathPreservesExactTextWithoutSpans() {
        val input = "systemctl status sshd\nActive: active (running)"
        assertFalse(AnsiTextParser.containsAnsi(input))

        val annotated = AnsiTextParser.toAnnotatedString(input, defaultFg, defaultBg)
        assertEquals(input, annotated.text)
        assertTrue(annotated.spanStyles.isEmpty())
    }

    @Test
    fun parse_standardBrightBoldDimItalicUnderlineStrikethroughInverseAndReset() {
        val input = buildString {
            append("\u001B[32mgreen ")
            append("\u001B[1;91mbright-red-bold ")
            append("\u001B[0mplain ")
            append("\u001B[2mdim ")
            append("\u001B[22;3;4;9mstyled ")
            append("\u001B[0;7minv")
            append("\u001B[mreset")
        }

        val annotated = AnsiTextParser.toAnnotatedString(input, defaultFg, defaultBg)
        assertEquals("green bright-red-bold plain dim styled invreset", annotated.text)

        val greenSpan = annotated.spanStyles.first { annotated.text.substring(it.start, it.end) == "green " }
        assertEquals(AnsiTextParser.DarkSurfacePalette.standardFg[2], greenSpan.item.color)

        val brightRedBold = annotated.spanStyles.first {
            annotated.text.substring(it.start, it.end) == "bright-red-bold "
        }
        assertEquals(AnsiTextParser.DarkSurfacePalette.brightFg[1], brightRedBold.item.color)
        assertEquals(FontWeight.SemiBold, brightRedBold.item.fontWeight)

        // Plain segment has no span styles
        val plainStart = annotated.text.indexOf("plain ")
        assertTrue(annotated.spanStyles.none { it.start <= plainStart && it.end > plainStart })

        // Dim reduces alpha even when fg was unspecified
        val dimSpan = annotated.spanStyles.first { annotated.text.substring(it.start, it.end) == "dim " }
        assertEquals(defaultFg.copy(alpha = defaultFg.alpha * 0.62f), dimSpan.item.color)

        // Italic + Underline + LineThrough
        val styledSpan = annotated.spanStyles.first { annotated.text.substring(it.start, it.end) == "styled " }
        assertEquals(FontStyle.Italic, styledSpan.item.fontStyle)
        assertEquals(
            TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough)),
            styledSpan.item.textDecoration,
        )

        // Inverse swaps foreground/background
        val invSpan = annotated.spanStyles.first { annotated.text.substring(it.start, it.end) == "inv" }
        assertEquals(defaultBg, invSpan.item.color)
        assertEquals(defaultFg, invSpan.item.background)

        // Reset with empty ESC[m produces plain segment
        val resetStart = annotated.text.indexOf("reset")
        assertTrue(annotated.spanStyles.none { it.start <= resetStart && it.end > resetStart })
    }

    @Test
    fun parse_256ColorSemicolonAndColonForms() {
        val input = "\u001B[38;5;2mstd \u001B[38;5;9mbright \u001B[38;5;196mcube \u001B[48:5:240mgray\u001B[0m"
        val segments = AnsiTextParser.parse(input)

        assertEquals(4, segments.size)
        assertEquals(AnsiTextParser.DarkSurfacePalette.standardFg[2], segments[0].foreground)
        assertEquals(AnsiTextParser.DarkSurfacePalette.brightFg[1], segments[1].foreground)
        // 196 = 16 + 180 -> rIdx=5 (255), gIdx=0 (0), bIdx=0 (0)
        assertEquals(Color(255, 0, 0), segments[2].foreground)
        // 240 -> grayscale: 8 + (240 - 232) * 10 = 88
        assertEquals(Color(88, 88, 88), segments[3].background)
    }

    @Test
    fun parse_trueColorSemicolonAndColonFormsIncludingHermesDiffEscape() {
        val input = "\u001B[38;2;255;255;255;48;2;20;90;20m+added\u001B[0m \u001B[38:2::12:34:56mcolon\u001B[0m"
        val segments = AnsiTextParser.parse(input)

        assertEquals(3, segments.size)
        assertEquals("+added", segments[0].text)
        assertEquals(Color(255, 255, 255), segments[0].foreground)
        assertEquals(Color(20, 90, 20), segments[0].background)

        assertEquals(" ", segments[1].text)
        assertEquals("colon", segments[2].text)
        assertEquals(Color(12, 34, 56), segments[2].foreground)
    }

    @Test
    fun parse_stripsNonSgrCsiOscAndIncompleteTrailingEscapes() {
        val input = buildString {
            append("\u001B]0;Window Title\u0007")
            append("\u001B[?25l")
            append("\u001B]8;;https://example.com\u001B\\link\u001B]8;;\u001B\\")
            append("\u001B[2K")
            append("\u001B[36mclean")
            append("\u001B[31") // incomplete trailing CSI
        }

        val annotated = AnsiTextParser.toAnnotatedString(input, defaultFg, defaultBg)
        assertEquals("linkclean", annotated.text)
        val cleanSpan = annotated.spanStyles.first { annotated.text.substring(it.start, it.end) == "clean" }
        assertEquals(AnsiTextParser.DarkSurfacePalette.standardFg[6], cleanSpan.item.color)
    }

    @Test
    fun parse_handlesCrlfAndCarriageReturnOverwriteAndTrailingCr() {
        val input = "line1\r\nstep 10%\r\u001B[32mstep 100%\u001B[0m\ntrailing\r"
        val segments = AnsiTextParser.parse(input)
        val rendered = segments.joinToString("") { it.text }
        assertEquals("line1\nstep 100%\ntrailing", rendered)
        assertEquals("line1\nstep 100%\ntrailing", AnsiTextParser.stripAnsi(input))
    }

    @Test
    fun formatUnifiedDiff_stylesPlainAndAnsiDiffs() {
        val plainDiff = """
            --- a/Foo.kt
            +++ b/Foo.kt
            @@ -1,2 +1,2 @@
            -val x = 1
            +val x = 2
             return x
        """.trimIndent()
        val styledPlain = AnsiTextParser.formatUnifiedDiff(plainDiff, defaultFg, defaultBg)
        assertEquals(plainDiff, styledPlain.text)
        assertTrue(styledPlain.spanStyles.any { styledPlain.text.substring(it.start, it.end) == "-val x = 1" })
        assertTrue(styledPlain.spanStyles.any { styledPlain.text.substring(it.start, it.end) == "+val x = 2" })

        val ansiDiff = "\u001B[38;2;255;255;255;48;2;20;90;20m+added\u001B[0m"
        val styledAnsi = AnsiTextParser.formatUnifiedDiff(ansiDiff, defaultFg, defaultBg)
        assertEquals("+added", styledAnsi.text)
        assertEquals(Color(20, 90, 20), styledAnsi.spanStyles.first().item.background)
    }
}
