package moe.okay.hermes_master

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.designsystem.theme.HermesThemeMode
import moe.okay.hermes_master.feature.settings.DesignSystemGalleryScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var themeMode by rememberSaveable { mutableStateOf(HermesThemeMode.System) }
            var dynamicColor by rememberSaveable { mutableStateOf(false) }
            var reducedMotionOverride by rememberSaveable { mutableStateOf(false) }

            HermesTheme(
                themeMode = themeMode,
                dynamicColor = dynamicColor,
                reducedMotionOverride = reducedMotionOverride,
            ) {
                DesignSystemGalleryScreen(
                    themeMode = themeMode,
                    onThemeModeChange = { themeMode = it },
                    dynamicColor = dynamicColor,
                    onDynamicColorChange = { dynamicColor = it },
                    reducedMotion = reducedMotionOverride,
                    onReducedMotionChange = { reducedMotionOverride = it },
                )
            }
        }
    }
}
