package moe.okay.hermes_master.core.designsystem.theme

import android.graphics.Typeface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.io.File
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.model.CodeFontPreset
import moe.okay.hermes_master.core.model.HermesUserPreferences

val HermesTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.25).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.2.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.3.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
)

val IosevkaFontFamily: FontFamily = FontFamily(
    Font(R.font.iosevka_regular, FontWeight.Normal),
    Font(R.font.iosevka_medium, FontWeight.Medium),
    Font(R.font.iosevka_semibold, FontWeight.SemiBold),
    Font(R.font.iosevka_bold, FontWeight.Bold),
)

val JetBrainsMonoFontFamily: FontFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.SemiBold),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

val SourceCodeProFontFamily: FontFamily = FontFamily(
    Font(R.font.source_code_pro_regular, FontWeight.Normal),
    Font(R.font.source_code_pro_medium, FontWeight.Medium),
    Font(R.font.source_code_pro_bold, FontWeight.SemiBold),
    Font(R.font.source_code_pro_bold, FontWeight.Bold),
)

/**
 * Resolves the active monospace [FontFamily], safely falling back to [IosevkaFontFamily]
 * if a previously imported custom font file is missing or cannot be loaded.
 */
fun resolveCodeFontFamily(
    preset: CodeFontPreset,
    customFontPath: String?,
): FontFamily = when (preset) {
    CodeFontPreset.IOSEVKA -> IosevkaFontFamily
    CodeFontPreset.JETBRAINS_MONO -> JetBrainsMonoFontFamily
    CodeFontPreset.SOURCE_CODE_PRO -> SourceCodeProFontFamily
    CodeFontPreset.SYSTEM_MONOSPACE -> FontFamily.Monospace
    CodeFontPreset.CUSTOM -> {
        val file = customFontPath?.takeIf { it.isNotBlank() }?.let(::File)
        if (file != null && file.isFile) {
            runCatching { FontFamily(Typeface.createFromFile(file)) }
                .getOrNull() ?: IosevkaFontFamily
        } else {
            IosevkaFontFamily
        }
    }
}

@Immutable
data class HermesCodeTypography(
    val codeBlock: TextStyle,
    val inlineCode: TextStyle,
    val terminal: TextStyle,
    val telemetry: TextStyle,
)

/**
 * Builds the code/telemetry typography scale for the selected monospace [fontFamily] and size.
 */
fun createHermesCodeTypography(
    fontFamily: FontFamily,
    codeFontSizeSp: Int = HermesUserPreferences.DEFAULT_CODE_FONT_SIZE_SP,
): HermesCodeTypography {
    val size = codeFontSizeSp.coerceIn(
        HermesUserPreferences.MIN_CODE_FONT_SIZE_SP,
        HermesUserPreferences.MAX_CODE_FONT_SIZE_SP,
    )
    val terminalSize = (size - 1).coerceAtLeast(10)
    return HermesCodeTypography(
        codeBlock = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = size.sp,
            lineHeight = (size + 7).sp,
        ),
        inlineCode = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = size.sp,
            lineHeight = (size + 5).sp,
        ),
        terminal = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = terminalSize.sp,
            lineHeight = (terminalSize + 6).sp,
            fontFeatureSettings = "tnum",
        ),
        telemetry = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontFeatureSettings = "tnum",
        ),
    )
}

val DefaultHermesCodeTypography = createHermesCodeTypography(IosevkaFontFamily)

val LocalHermesCodeTypography = staticCompositionLocalOf { DefaultHermesCodeTypography }
