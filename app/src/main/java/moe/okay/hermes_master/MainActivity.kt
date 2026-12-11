package moe.okay.hermes_master

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.designsystem.theme.HermesThemeMode
import moe.okay.hermes_master.feature.settings.DesignSystemGalleryScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as HermesApplication).container
        setContent {
            val prefs by container.hermesRepository.preferences.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()

            val themeMode = when (prefs.themeMode) {
                HermesThemeMode.Light.name -> HermesThemeMode.Light
                HermesThemeMode.Dark.name -> HermesThemeMode.Dark
                else -> HermesThemeMode.System
            }
            val reducedMotion = prefs.reducedMotionOverride ?: false

            HermesTheme(
                themeMode = themeMode,
                dynamicColor = prefs.dynamicColor,
                reducedMotionOverride = prefs.reducedMotionOverride,
            ) {
                DesignSystemGalleryScreen(
                    themeMode = themeMode,
                    onThemeModeChange = { next ->
                        scope.launch { container.preferencesStore.updateThemeMode(next.name) }
                    },
                    dynamicColor = prefs.dynamicColor,
                    onDynamicColorChange = { next ->
                        scope.launch { container.preferencesStore.updateDynamicColor(next) }
                    },
                    reducedMotion = reducedMotion,
                    onReducedMotionChange = { next ->
                        scope.launch {
                            container.preferencesStore.updateReducedMotionOverride(if (next) true else null)
                        }
                    },
                )
            }
        }
    }
}
