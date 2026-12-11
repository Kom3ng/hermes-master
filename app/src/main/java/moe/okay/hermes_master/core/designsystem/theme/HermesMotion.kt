package moe.okay.hermes_master.core.designsystem.theme

import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

val LocalHermesReducedMotion = staticCompositionLocalOf { false }

@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
    return scale == 0f
}

/**
 * Motion helpers backed strictly by MaterialTheme.motionScheme with Reduced Motion snap fallbacks.
 */
object HermesMotion {
    @Composable
    fun <T> spatialSpec(): FiniteAnimationSpec<T> =
        if (LocalHermesReducedMotion.current) {
            snap()
        } else {
            MaterialTheme.motionScheme.defaultSpatialSpec()
        }

    @Composable
    fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        if (LocalHermesReducedMotion.current) {
            snap()
        } else {
            MaterialTheme.motionScheme.fastSpatialSpec()
        }

    @Composable
    fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        if (LocalHermesReducedMotion.current) {
            snap()
        } else {
            MaterialTheme.motionScheme.slowSpatialSpec()
        }

    @Composable
    fun <T> effectsSpec(): FiniteAnimationSpec<T> =
        if (LocalHermesReducedMotion.current) {
            snap()
        } else {
            MaterialTheme.motionScheme.defaultEffectsSpec()
        }

    @Composable
    fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> =
        if (LocalHermesReducedMotion.current) {
            snap()
        } else {
            MaterialTheme.motionScheme.fastEffectsSpec()
        }
}
