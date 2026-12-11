package moe.okay.hermes_master.core.designsystem.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.MorphPolygonShape
import androidx.compose.foundation.shape.PolygonShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.toPolygonShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

val HermesShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/**
 * Foundation PolygonShape tokens for semantic shape morphing in Compose 1.13+.
 */
object HermesPolygonShapes {
    val sendPill: PolygonShape = RoundedCornerShape(50).toPolygonShape()
    val stopRoundedSquare: PolygonShape = RoundedCornerShape(12.dp).toPolygonShape()
    val approvalOctagon: PolygonShape = CutCornerShape(10.dp).toPolygonShape()
}

@Composable
fun rememberHermesMorphShape(
    start: PolygonShape,
    end: PolygonShape,
    progress: () -> Float,
): Shape = remember(start, end, progress) {
    MorphPolygonShape(start = start, end = end, progress = progress)
}
