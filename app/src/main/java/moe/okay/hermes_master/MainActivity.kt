package moe.okay.hermes_master

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.okay.hermes_master.app.ui.HermesAppShell
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.designsystem.theme.HermesThemeMode

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as HermesApplication).container
        setContent {
            val prefs by container.hermesRepository.preferences.collectAsStateWithLifecycle()

            val themeMode = when (prefs.themeMode) {
                HermesThemeMode.Light.name -> HermesThemeMode.Light
                HermesThemeMode.Dark.name -> HermesThemeMode.Dark
                else -> HermesThemeMode.System
            }

            HermesTheme(
                themeMode = themeMode,
                dynamicColor = prefs.dynamicColor,
                reducedMotionOverride = prefs.reducedMotionOverride,
                codeFontPreset = prefs.codeFontPreset,
                customCodeFontPath = prefs.customCodeFontPath,
                codeFontSizeSp = prefs.codeFontSizeSp,
            ) {
                HermesAppShell(container = container)
            }
        }
    }
}
