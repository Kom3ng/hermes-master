package moe.okay.hermes_master.core.designsystem.text

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle

data class AnsiSegment(
    val text: String,
    val foreground: Color? = null,
    val background: Color? = null,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val inverse: Boolean = false,
)

data class AnsiPalette(
    val standardFg: List<Color>,
    val brightFg: List<Color>,
    val standardBg: List<Color>,
    val brightBg: List<Color>,
)

object AnsiTextParser {
    val DarkSurfacePalette = AnsiPalette(
        standardFg = listOf(
            Color(0xFF7A849E),
            Color(0xFFF38BA8),
            Color(0xFF8BE5B3),
            Color(0xFFF6C26B),
            Color(0xFF89B4FA),
            Color(0xFFD7B6FF),
            Color(0xFF7CE0E8),
            Color(0xFFDCE2F2),
        ),
        brightFg = listOf(
            Color(0xFF9AA3BA),
            Color(0xFFFFA5B8),
            Color(0xFFA6F0C6),
            Color(0xFFFFD88A),
            Color(0xFFA8C7FF),
            Color(0xFFE5CEFF),
            Color(0xFFA3F0F5),
            Color(0xFFFFFFFF),
        ),
        standardBg = listOf(
            Color(0xFF23293A),
            Color(0xFF7A232E),
            Color(0xFF1D5C3E),
            Color(0xFF6B4F14),
            Color(0xFF1E3F7A),
            Color(0xFF5A2E7A),
            Color(0xFF185866),
            Color(0xFF505970),
        ),
        brightBg = listOf(
            Color(0xFF39425B),
            Color(0xFF9C303D),
            Color(0xFF287A52),
            Color(0xFF8A671C),
            Color(0xFF2C58A6),
            Color(0xFF763E9E),
            Color(0xFF227687),
            Color(0xFF6C7691),
        ),
    )

    private val CUBE_LEVELS = intArrayOf(0, 95, 135, 175, 215, 255)
    private val DEFAULT_INVERSE_FALLBACK_BG = Color(0xFF141824)
    private val DIFF_HEADER_COLOR = Color(0xFF7CE0E8)
    private val DIFF_HUNK_COLOR = Color(0xFFD7B6FF)
    private val DIFF_ADD_FG = Color(0xFF8BE5B3)
    private val DIFF_ADD_BG = Color(0xFF153826)
    private val DIFF_REMOVE_FG = Color(0xFFF38BA8)
    private val DIFF_REMOVE_BG = Color(0xFF421C22)

    private data class SgrState(
        var foreground: Color? = null,
        var background: Color? = null,
        var bold: Boolean = false,
        var dim: Boolean = false,
        var italic: Boolean = false,
        var underline: Boolean = false,
        var strikethrough: Boolean = false,
        var inverse: Boolean = false,
    ) {
        fun reset() {
            foreground = null
            background = null
            bold = false
            dim = false
            italic = false
            underline = false
            strikethrough = false
            inverse = false
        }

        fun matches(segment: AnsiSegment): Boolean =
            segment.foreground == foreground &&
                segment.background == background &&
                segment.bold == bold &&
                segment.dim == dim &&
                segment.italic == italic &&
                segment.underline == underline &&
                segment.strikethrough == strikethrough &&
                segment.inverse == inverse
    }

    fun containsAnsi(input: String): Boolean = input.indexOf('\u001B') >= 0

    fun stripAnsi(input: String): String {
        if (input.indexOf('\u001B') < 0 && input.indexOf('\r') < 0) {
            return input
        }
        val segments = parse(input)
        if (segments.isEmpty()) return ""
        return buildString(input.length) {
            for (segment in segments) {
                append(segment.text)
            }
        }
    }

    fun parse(
        input: String,
        palette: AnsiPalette = DarkSurfacePalette,
    ): List<AnsiSegment> {
        if (input.isEmpty()) return emptyList()

        val segments = mutableListOf<AnsiSegment>()
        val state = SgrState()
        val textBuffer = StringBuilder()
        var pendingCarriageReturn = false

        fun flushBuffer() {
            if (textBuffer.isEmpty()) return
            val chunk = textBuffer.toString()
            textBuffer.setLength(0)
            val lastIndex = segments.lastIndex
            if (lastIndex >= 0 && state.matches(segments[lastIndex])) {
                val previous = segments[lastIndex]
                segments[lastIndex] = previous.copy(text = previous.text + chunk)
            } else {
                segments.add(
                    AnsiSegment(
                        text = chunk,
                        foreground = state.foreground,
                        background = state.background,
                        bold = state.bold,
                        dim = state.dim,
                        italic = state.italic,
                        underline = state.underline,
                        strikethrough = state.strikethrough,
                        inverse = state.inverse,
                    ),
                )
            }
        }

        fun rewindCurrentLine() {
            flushBuffer()
            while (segments.isNotEmpty()) {
                val last = segments.last()
                val nlIndex = last.text.lastIndexOf('\n')
                if (nlIndex >= 0) {
                    val kept = last.text.substring(0, nlIndex + 1)
                    segments[segments.lastIndex] = last.copy(text = kept)
                    return
                }
                segments.removeAt(segments.lastIndex)
            }
        }

        fun appendVisibleChar(ch: Char) {
            if (pendingCarriageReturn) {
                pendingCarriageReturn = false
                if (ch == '\n') {
                    textBuffer.append('\n')
                    return
                }
                rewindCurrentLine()
            }
            if (ch == '\r') {
                pendingCarriageReturn = true
            } else {
                textBuffer.append(ch)
            }
        }

        var index = 0
        val length = input.length
        while (index < length) {
            val ch = input[index]
            if (ch != '\u001B') {
                appendVisibleChar(ch)
                index += 1
                continue
            }

            // Escape sequence handling
            if (index + 1 >= length) {
                // Incomplete ESC at EOF: drop silently.
                break
            }
            val next = input[index + 1]
            when (next) {
                '[' -> {
                    // CSI sequence: ESC [ <parameter bytes 0x30..0x3F>* <intermediate 0x20..0x2F>* <final 0x40..0x7E>
                    var cursor = index + 2
                    while (cursor < length) {
                        val c = input[cursor]
                        if (c.code in 0x40..0x7E) {
                            if (c == 'm') {
                                flushBuffer()
                                val params = input.substring(index + 2, cursor)
                                applySgrParams(params, state, palette)
                            }
                            cursor += 1
                            break
                        }
                        cursor += 1
                    }
                    index = cursor
                }

                ']' -> {
                    // OSC sequence: ESC ] ... (BEL | ESC \)
                    var cursor = index + 2
                    while (cursor < length) {
                        val c = input[cursor]
                        if (c == '\u0007') {
                            cursor += 1
                            break
                        }
                        if (c == '\u001B' && cursor + 1 < length && input[cursor + 1] == '\\') {
                            cursor += 2
                            break
                        }
                        cursor += 1
                    }
                    index = cursor
                }

                '(', ')', '*', '+', '#', '%' -> {
                    // Charset / G0..G3 / DEC line attributes: 3 bytes total if complete
                    index = if (index + 2 < length) index + 3 else length
                }

                'P', 'X', '^', '_' -> {
                    // DCS / SOS / PM / APC terminated by ST (ESC \)
                    var cursor = index + 2
                    while (cursor < length) {
                        if (input[cursor] == '\u001B' && cursor + 1 < length && input[cursor + 1] == '\\') {
                            cursor += 2
                            break
                        }
                        cursor += 1
                    }
                    index = cursor
                }

                else -> {
                    // Single-character ESC sequence (e.g. ESC M, ESC =, ESC >)
                    index += 2
                }
            }
        }

        // If a trailing '\r' was at EOF, ignore without wiping the line.
        flushBuffer()
        return segments
    }

    fun toAnnotatedString(
        input: String,
        defaultForeground: Color,
        defaultBackground: Color = Color.Unspecified,
        palette: AnsiPalette = DarkSurfacePalette,
    ): AnnotatedString {
        if (input.indexOf('\u001B') < 0 && input.indexOf('\r') < 0) {
            return AnnotatedString(input)
        }
        val segments = parse(input, palette)
        if (segments.isEmpty()) return AnnotatedString("")

        return buildAnnotatedString {
            for (seg in segments) {
                val style = segmentSpanStyle(seg, defaultForeground, defaultBackground)
                if (style != null) {
                    withStyle(style) {
                        append(seg.text)
                    }
                } else {
                    append(seg.text)
                }
            }
        }
    }

    fun formatUnifiedDiff(
        diff: String,
        defaultForeground: Color,
        defaultBackground: Color = Color.Unspecified,
        palette: AnsiPalette = DarkSurfacePalette,
    ): AnnotatedString {
        if (diff.isEmpty()) return AnnotatedString("")
        if (containsAnsi(diff)) {
            return toAnnotatedString(
                input = diff,
                defaultForeground = defaultForeground,
                defaultBackground = defaultBackground,
                palette = palette,
            )
        }

        val lines = diff.split('\n')
        return buildAnnotatedString {
            lines.forEachIndexed { idx, line ->
                val style = when {
                    line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff --git") -> SpanStyle(
                        color = DIFF_HEADER_COLOR,
                        fontWeight = FontWeight.SemiBold,
                    )
                    line.startsWith("@@") -> SpanStyle(
                        color = DIFF_HUNK_COLOR,
                    )
                    line.startsWith("+") -> SpanStyle(
                        color = DIFF_ADD_FG,
                        background = DIFF_ADD_BG,
                    )
                    line.startsWith("-") -> SpanStyle(
                        color = DIFF_REMOVE_FG,
                        background = DIFF_REMOVE_BG,
                    )
                    else -> null
                }
                if (style != null) {
                    withStyle(style) {
                        append(line)
                    }
                } else {
                    append(line)
                }
                if (idx < lines.lastIndex) append('\n')
            }
        }
    }

    private fun segmentSpanStyle(
        seg: AnsiSegment,
        defaultForeground: Color,
        defaultBackground: Color,
    ): SpanStyle? {
        val hasAnyStyle = seg.foreground != null ||
            seg.background != null ||
            seg.bold ||
            seg.dim ||
            seg.italic ||
            seg.underline ||
            seg.strikethrough ||
            seg.inverse
        if (!hasAnyStyle) return null

        var fg: Color
        var bg: Color
        if (seg.inverse) {
            fg = seg.background
                ?: defaultBackground.takeIf { it != Color.Unspecified }
                ?: DEFAULT_INVERSE_FALLBACK_BG
            bg = seg.foreground ?: defaultForeground
        } else {
            fg = seg.foreground ?: Color.Unspecified
            bg = seg.background ?: Color.Unspecified
        }

        if (seg.dim) {
            val baseFg = if (fg != Color.Unspecified) fg else defaultForeground
            fg = baseFg.copy(alpha = baseFg.alpha * 0.62f)
        }

        val decoration = when {
            seg.underline && seg.strikethrough -> TextDecoration.combine(
                listOf(TextDecoration.Underline, TextDecoration.LineThrough),
            )
            seg.underline -> TextDecoration.Underline
            seg.strikethrough -> TextDecoration.LineThrough
            else -> null
        }

        return SpanStyle(
            color = fg,
            background = bg,
            fontWeight = if (seg.bold) FontWeight.SemiBold else null,
            fontStyle = if (seg.italic) FontStyle.Italic else null,
            textDecoration = decoration,
        )
    }

    private fun applySgrParams(
        rawParams: String,
        state: SgrState,
        palette: AnsiPalette,
    ) {
        if (rawParams.isEmpty()) {
            state.reset()
            return
        }

        val groups = rawParams.split(';')
        var idx = 0
        while (idx < groups.size) {
            val token = groups[idx]
            if (token.isEmpty()) {
                state.reset()
                idx += 1
                continue
            }

            if (':' in token) {
                applyColonSgrToken(token, state, palette)
                idx += 1
                continue
            }

            val code = token.toIntOrNull()
            if (code == null) {
                idx += 1
                continue
            }

            when (code) {
                0 -> state.reset()
                1 -> state.bold = true
                2 -> state.dim = true
                3 -> state.italic = true
                4 -> state.underline = true
                7 -> state.inverse = true
                9 -> state.strikethrough = true
                21, 22 -> {
                    state.bold = false
                    state.dim = false
                }
                23 -> state.italic = false
                24 -> state.underline = false
                27 -> state.inverse = false
                29 -> state.strikethrough = false
                in 30..37 -> state.foreground = palette.standardFg[code - 30]
                39 -> state.foreground = null
                in 40..47 -> state.background = palette.standardBg[code - 40]
                49 -> state.background = null
                in 90..97 -> state.foreground = palette.brightFg[code - 90]
                in 100..107 -> state.background = palette.brightBg[code - 100]
                38, 48 -> {
                    val isFg = code == 38
                    val mode = groups.getOrNull(idx + 1)?.toIntOrNull()
                    when (mode) {
                        5 -> {
                            val colorIndex = groups.getOrNull(idx + 2)?.toIntOrNull()
                            if (colorIndex != null) {
                                val resolved = resolve256Color(colorIndex, palette, isForeground = isFg)
                                if (isFg) state.foreground = resolved else state.background = resolved
                                idx += 3
                                continue
                            }
                        }
                        2 -> {
                            val r = groups.getOrNull(idx + 2)?.toIntOrNull()
                            val g = groups.getOrNull(idx + 3)?.toIntOrNull()
                            val b = groups.getOrNull(idx + 4)?.toIntOrNull()
                            if (r != null && g != null && b != null) {
                                val resolved = Color(
                                    red = r.coerceIn(0, 255),
                                    green = g.coerceIn(0, 255),
                                    blue = b.coerceIn(0, 255),
                                )
                                if (isFg) state.foreground = resolved else state.background = resolved
                                idx += 5
                                continue
                            }
                        }
                    }
                }
            }
            idx += 1
        }
    }

    private fun applyColonSgrToken(
        token: String,
        state: SgrState,
        palette: AnsiPalette,
    ) {
        val parts = token.split(':')
        val attr = parts.firstOrNull()?.toIntOrNull() ?: return
        when (attr) {
            4 -> {
                val sub = parts.getOrNull(1)?.toIntOrNull()
                state.underline = sub != 0
            }
            38, 48 -> {
                val isFg = attr == 38
                val mode = parts.getOrNull(1)?.toIntOrNull()
                when (mode) {
                    5 -> {
                        val colorIndex = parts.getOrNull(2)?.toIntOrNull() ?: return
                        val resolved = resolve256Color(colorIndex, palette, isForeground = isFg)
                        if (isFg) state.foreground = resolved else state.background = resolved
                    }
                    2 -> {
                        // Supports both `38:2::r:g:b` (ISO-8613-6 with colorspace id slot) and `38:2:r:g:b`.
                        val offset = if (parts.size >= 6) 3 else 2
                        val r = parts.getOrNull(offset)?.toIntOrNull() ?: return
                        val g = parts.getOrNull(offset + 1)?.toIntOrNull() ?: return
                        val b = parts.getOrNull(offset + 2)?.toIntOrNull() ?: return
                        val resolved = Color(
                            red = r.coerceIn(0, 255),
                            green = g.coerceIn(0, 255),
                            blue = b.coerceIn(0, 255),
                        )
                        if (isFg) state.foreground = resolved else state.background = resolved
                    }
                }
            }
        }
    }

    private fun resolve256Color(
        index: Int,
        palette: AnsiPalette,
        isForeground: Boolean,
    ): Color {
        val clamped = index.coerceIn(0, 255)
        return when (clamped) {
            in 0..7 -> if (isForeground) palette.standardFg[clamped] else palette.standardBg[clamped]
            in 8..15 -> if (isForeground) palette.brightFg[clamped - 8] else palette.brightBg[clamped - 8]
            in 16..231 -> {
                val cube = clamped - 16
                val rIdx = cube / 36
                val gIdx = (cube % 36) / 6
                val bIdx = cube % 6
                Color(
                    red = CUBE_LEVELS[rIdx],
                    green = CUBE_LEVELS[gIdx],
                    blue = CUBE_LEVELS[bIdx],
                )
            }
            else -> {
                val gray = 8 + (clamped - 232) * 10
                Color(red = gray, green = gray, blue = gray)
            }
        }
    }
}
