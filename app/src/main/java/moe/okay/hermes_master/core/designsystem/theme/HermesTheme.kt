package moe.okay.hermes_master.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import moe.okay.hermes_master.core.model.CodeFontPreset
import moe.okay.hermes_master.core.model.HermesUserPreferences

enum class HermesThemeMode {
    System,
    Light,
    Dark,
}

@Composable
fun HermesTheme(
    themeMode: HermesThemeMode = HermesThemeMode.System,
    dynamicColor: Boolean = false,
    reducedMotionOverride: Boolean? = null,
    codeFontPreset: CodeFontPreset = CodeFontPreset.IOSEVKA,
    customCodeFontPath: String? = null,
    codeFontSizeSp: Int = HermesUserPreferences.DEFAULT_CODE_FONT_SIZE_SP,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        HermesThemeMode.System -> isSystemInDarkTheme()
        HermesThemeMode.Light -> false
        HermesThemeMode.Dark -> true
    }

    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && darkTheme -> dynamicDarkColorScheme(context)
        dynamicColor && !darkTheme -> dynamicLightColorScheme(context)
        darkTheme -> HermesDarkColorScheme
        else -> HermesLightColorScheme
    }

    val extendedColors = if (darkTheme) DarkHermesExtendedColors else LightHermesExtendedColors
    val systemReducedMotion = rememberSystemReducedMotion()
    val reducedMotion = reducedMotionOverride ?: systemReducedMotion
    val codeTypography = remember(codeFontPreset, customCodeFontPath, codeFontSizeSp) {
        createHermesCodeTypography(
            fontFamily = resolveCodeFontFamily(
                preset = codeFontPreset,
                customFontPath = customCodeFontPath,
            ),
            codeFontSizeSp = codeFontSizeSp,
        )
    }

    CompositionLocalProvider(
        LocalHermesExtendedColors provides extendedColors,
        LocalHermesCodeTypography provides codeTypography,
        LocalHermesReducedMotion provides reducedMotion,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = if (reducedMotion) MotionScheme.standard() else MotionScheme.expressive(),
            shapes = HermesShapes,
            typography = HermesTypography,
            content = content,
        )
    }
}

object HermesTheme {
    val extendedColors: HermesExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalHermesExtendedColors.current

    val codeTypography: HermesCodeTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalHermesCodeTypography.current

    val reducedMotion: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalHermesReducedMotion.current
}
