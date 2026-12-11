package moe.okay.hermes_master.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import moe.okay.hermes_master.core.designsystem.theme.DarkHermesExtendedColors
import moe.okay.hermes_master.core.designsystem.theme.HermesDarkColorScheme
import moe.okay.hermes_master.core.designsystem.theme.HermesExtendedColors
import moe.okay.hermes_master.core.designsystem.theme.HermesLightColorScheme
import moe.okay.hermes_master.core.designsystem.theme.LightHermesExtendedColors
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesColorContrastTest {

    @Test
    fun lightSchemeAndExtendedColorsMeetWcagAa() {
        verifySchemePairs("LightColorScheme", HermesLightColorScheme)
        verifyExtendedPairs("LightExtendedColors", LightHermesExtendedColors)
    }

    @Test
    fun darkSchemeAndExtendedColorsMeetWcagAa() {
        verifySchemePairs("DarkColorScheme", HermesDarkColorScheme)
        verifyExtendedPairs("DarkExtendedColors", DarkHermesExtendedColors)
    }

    private fun verifySchemePairs(label: String, scheme: ColorScheme) {
        val textPairs = listOf(
            "primary" to (scheme.onPrimary to scheme.primary),
            "primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
            "secondary" to (scheme.onSecondary to scheme.secondary),
            "secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "tertiary" to (scheme.onTertiary to scheme.tertiary),
            "tertiaryContainer" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
            "error" to (scheme.onError to scheme.error),
            "errorContainer" to (scheme.onErrorContainer to scheme.errorContainer),
            "surface" to (scheme.onSurface to scheme.surface),
            "surfaceVariantText" to (scheme.onSurfaceVariant to scheme.surface),
            "surfaceContainerLowest" to (scheme.onSurface to scheme.surfaceContainerLowest),
            "surfaceContainerLow" to (scheme.onSurface to scheme.surfaceContainerLow),
            "surfaceContainer" to (scheme.onSurface to scheme.surfaceContainer),
            "surfaceContainerHigh" to (scheme.onSurface to scheme.surfaceContainerHigh),
            "surfaceContainerHighest" to (scheme.onSurface to scheme.surfaceContainerHighest),
            "inverseSurface" to (scheme.inverseOnSurface to scheme.inverseSurface),
        )
        textPairs.forEach { (name, pair) ->
            assertContrast("$label.$name", pair.first, pair.second, 4.5)
        }
        assertContrast("$label.outlineOnSurface", scheme.outline, scheme.surface, 3.0)
    }

    private fun verifyExtendedPairs(label: String, extended: HermesExtendedColors) {
        val textPairs = listOf(
            "success" to (extended.onSuccess to extended.success),
            "successContainer" to (extended.onSuccessContainer to extended.successContainer),
            "warning" to (extended.onWarning to extended.warning),
            "warningContainer" to (extended.onWarningContainer to extended.warningContainer),
            "dangerApproval" to (extended.onDangerApproval to extended.dangerApproval),
            "dangerApprovalContainer" to (extended.onDangerApprovalContainer to extended.dangerApprovalContainer),
            "thinkingAccent" to (extended.onThinkingAccent to extended.thinkingAccent),
            "thinkingContainer" to (extended.onThinkingContainer to extended.thinkingContainer),
            "toolCallContainer" to (extended.onToolCallContainer to extended.toolCallContainer),
            "codeSurface" to (extended.onCodeSurface to extended.codeSurface),
            "reconnectingContainer" to (extended.onReconnectingContainer to extended.reconnectingContainer),
        )
        textPairs.forEach { (name, pair) ->
            assertContrast("$label.$name", pair.first, pair.second, 4.5)
        }
    }

    private fun assertContrast(pairName: String, fg: Color, bg: Color, minimum: Double) {
        val ratio = contrastRatio(fg, bg)
        assertTrue(
            "Contrast for $pairName was ${"%.2f".format(ratio)}:1, expected >= $minimum:1",
            ratio >= minimum,
        )
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double = if (c <= 0.04045f) {
            c / 12.92
        } else {
            ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }
}
