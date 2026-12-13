package moe.okay.hermes_master.feature.chat.components

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.text.AnsiTextParser
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.feature.chat.ChatMarkdownParser
import moe.okay.hermes_master.feature.chat.CodeTokenKind
import moe.okay.hermes_master.feature.chat.InlineSpanKind
import moe.okay.hermes_master.feature.chat.MarkdownBlock

@Composable
fun ChatMarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { ChatMarkdownParser.parse(markdown) }
    val colorScheme = MaterialTheme.colorScheme
    val extended = HermesTheme.extendedColors
    val inlineCodeFontFamily = HermesTheme.codeTypography.inlineCode.fontFamily ?: FontFamily.Monospace

    SelectionContainer {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }
                        Text(
                            text = buildInlineAnnotatedString(
                                text = block.text,
                                inlineCodeBg = colorScheme.surfaceContainerHighest,
                                inlineCodeFontFamily = inlineCodeFontFamily,
                            ),
                            style = style,
                            color = colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    is MarkdownBlock.Paragraph -> {
                        Text(
                            text = buildInlineAnnotatedString(
                                text = block.text,
                                inlineCodeBg = colorScheme.surfaceContainerHighest,
                                inlineCodeFontFamily = inlineCodeFontFamily,
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colorScheme.onSurface,
                        )
                    }
                    is MarkdownBlock.BulletList -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            block.items.forEachIndexed { idx, item ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = if (block.ordered) "${idx + 1}." else "•",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.primary,
                                    )
                                    Text(
                                        text = buildInlineAnnotatedString(
                                            text = item,
                                            inlineCodeBg = colorScheme.surfaceContainerHighest,
                                            inlineCodeFontFamily = inlineCodeFontFamily,
                                        ),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                    is MarkdownBlock.CodeBlock -> {
                        MarkdownCodeBlockCard(
                            language = block.language,
                            code = block.code,
                            isClosed = block.isClosed,
                            codeSurface = extended.codeSurface,
                            onCodeSurface = extended.onCodeSurface,
                            codeBorder = extended.codeBorder,
                        )
                    }
                    is MarkdownBlock.Table -> {
                        MarkdownTableCard(
                            headers = block.headers,
                            rows = block.rows,
                            inlineCodeFontFamily = inlineCodeFontFamily,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownCodeBlockCard(
    language: String?,
    code: String,
    isClosed: Boolean,
    codeSurface: Color,
    onCodeSurface: Color,
    codeBorder: Color,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800L)
            copied = false
        }
    }

    val highlighted = remember(code, language, onCodeSurface, codeSurface) {
        if (AnsiTextParser.containsAnsi(code)) {
            AnsiTextParser.toAnnotatedString(
                input = code,
                defaultForeground = onCodeSurface,
                defaultBackground = codeSurface,
            )
        } else {
            buildSyntaxHighlightedCode(code = code, language = language, defaultColor = onCodeSurface)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = codeSurface,
        contentColor = onCodeSurface,
        border = BorderStroke(1.dp, codeBorder),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(onCodeSurface.copy(alpha = 0.06f))
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = language?.lowercase() ?: stringResource(R.string.chat_code_default_lang),
                        style = HermesTheme.codeTypography.telemetry,
                        color = onCodeSurface.copy(alpha = 0.78f),
                    )
                    if (!isClosed) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                TextButton(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        val plainCode = if (AnsiTextParser.containsAnsi(code)) AnsiTextParser.stripAnsi(code) else code
                        cm?.setPrimaryClip(ClipData.newPlainText(language ?: "hermes-code", plainCode))
                        copied = true
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                ) {
                    Icon(
                        imageVector = if (copied) HermesIcons.Check else HermesIcons.Copy,
                        contentDescription = null,
                        tint = onCodeSurface,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(if (copied) R.string.chat_code_copied else R.string.chat_code_copy),
                        style = MaterialTheme.typography.labelMedium,
                        color = onCodeSurface,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = highlighted,
                    style = HermesTheme.codeTypography.codeBlock,
                )
            }
        }
    }
}

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    inlineCodeFontFamily: FontFamily,
) {
    val columnCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    val columnWidths = remember(headers, rows, columnCount) {
        List(columnCount) { colIdx ->
            val maxUnits = maxOf(
                estimateDisplayUnits(headers.getOrNull(colIdx).orEmpty()),
                rows.maxOfOrNull { row -> estimateDisplayUnits(row.getOrNull(colIdx).orEmpty()) } ?: 0,
            )
            (maxUnits * 9 + 24).coerceIn(104, 220).dp
        }
    }
    val columnSpacing = 16.dp
    val horizontalPadding = 24.dp
    val totalTableWidth = columnWidths.fold(0.dp) { acc, w -> acc + w } +
        columnSpacing * (columnCount - 1).coerceAtLeast(0) +
        horizontalPadding

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier
                    .width(totalTableWidth)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(vertical = 10.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(columnSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (colIdx in 0 until columnCount) {
                    val header = headers.getOrNull(colIdx).orEmpty()
                    Text(
                        text = buildInlineAnnotatedString(
                            text = header,
                            inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHighest,
                            inlineCodeFontFamily = inlineCodeFontFamily,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(columnWidths[colIdx]),
                    )
                }
            }

            rows.forEachIndexed { rowIdx, row ->
                HorizontalDivider(
                    modifier = Modifier.width(totalTableWidth),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                val rowBg = if (rowIdx % 2 == 1) {
                    MaterialTheme.colorScheme.surfaceContainerLow
                } else {
                    Color.Transparent
                }
                Row(
                    modifier = Modifier
                        .width(totalTableWidth)
                        .background(rowBg)
                        .padding(vertical = 8.dp, horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(columnSpacing),
                    verticalAlignment = Alignment.Top,
                ) {
                    for (colIdx in 0 until columnCount) {
                        val cell = row.getOrNull(colIdx).orEmpty()
                        Text(
                            text = buildInlineAnnotatedString(
                                text = cell,
                                inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHighest,
                                inlineCodeFontFamily = inlineCodeFontFamily,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.width(columnWidths[colIdx]),
                        )
                    }
                }
            }
        }
    }
}

private fun estimateDisplayUnits(text: String): Int {
    var units = 0
    for (ch in text.trim()) {
        units += if (ch.code >= 0x2E80) 2 else 1
    }
    return units
}

private fun buildInlineAnnotatedString(
    text: String,
    inlineCodeBg: Color,
    inlineCodeFontFamily: FontFamily,
): AnnotatedString {
    val spans = ChatMarkdownParser.parseInline(text)
    return buildAnnotatedString {
        spans.forEach { span ->
            when (span.kind) {
                InlineSpanKind.PLAIN -> append(span.text)
                InlineSpanKind.BOLD -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(span.text)
                }
                InlineSpanKind.ITALIC -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(span.text)
                }
                InlineSpanKind.CODE -> withStyle(
                    SpanStyle(
                        fontFamily = inlineCodeFontFamily,
                        fontWeight = FontWeight.Medium,
                        background = inlineCodeBg,
                    ),
                ) {
                    append(" ${span.text} ")
                }
            }
        }
    }
}

private fun buildSyntaxHighlightedCode(
    code: String,
    language: String?,
    defaultColor: Color,
): AnnotatedString {
    val keywordColor = Color(0xFF93B4FF)
    val stringColor = Color(0xFF8BE5B3)
    val commentColor = Color(0xFF9AA3BA)
    val numberColor = Color(0xFFF6C26B)
    val typeColor = Color(0xFFD7B6FF)

    val lines = code.split('\n')
    return buildAnnotatedString {
        lines.forEachIndexed { idx, line ->
            val tokens = ChatMarkdownParser.tokenizeCodeLine(line, language)
            tokens.forEach { token ->
                val color = when (token.kind) {
                    CodeTokenKind.KEYWORD -> keywordColor
                    CodeTokenKind.STRING -> stringColor
                    CodeTokenKind.COMMENT -> commentColor
                    CodeTokenKind.NUMBER -> numberColor
                    CodeTokenKind.TYPE -> typeColor
                    CodeTokenKind.PLAIN -> defaultColor
                }
                val weight = if (token.kind == CodeTokenKind.KEYWORD) FontWeight.SemiBold else FontWeight.Normal
                withStyle(SpanStyle(color = color, fontWeight = weight)) {
                    append(token.text)
                }
            }
            if (idx < lines.lastIndex) append('\n')
        }
    }
}
