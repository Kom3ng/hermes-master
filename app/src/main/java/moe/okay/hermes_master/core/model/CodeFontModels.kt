package moe.okay.hermes_master.core.model

import kotlinx.serialization.Serializable

/**
 * Available monospace font presets for code blocks, inline code, and terminal viewports.
 */
@Serializable
enum class CodeFontPreset {
    IOSEVKA,
    JETBRAINS_MONO,
    SOURCE_CODE_PRO,
    SYSTEM_MONOSPACE,
    CUSTOM,
}
