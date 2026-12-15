package moe.okay.hermes_master.core.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme

/**
 * Curated expressive polygon shapes wrapping MaterialShapes inside core/designsystem
 * so feature modules never depend directly on @ExperimentalMaterial3ExpressiveApi.
 */
enum class HermesExpressiveShape {
    SoftBurst,
    Cookie,
    Clover,
    Slanted,
    Pill,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HermesExpressiveShape.toComposeShape(): Shape = when (this) {
    HermesExpressiveShape.SoftBurst -> MaterialShapes.SoftBurst.toShape()
    HermesExpressiveShape.Cookie -> MaterialShapes.Cookie7Sided.toShape()
    HermesExpressiveShape.Clover -> MaterialShapes.Clover4Leaf.toShape()
    HermesExpressiveShape.Slanted -> MaterialShapes.Slanted.toShape()
    HermesExpressiveShape.Pill -> MaterialShapes.Pill.toShape()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HermesLoadingMorph(
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    contained: Boolean = false,
    indicatorColor: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
) {
    val reducedMotion = HermesTheme.reducedMotion
    Box(
        modifier = modifier
            .size(size)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        if (reducedMotion) {
            if (contained) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = containerColor,
                    modifier = Modifier.size(size),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { 0.72f },
                            modifier = Modifier.size(size * 0.56f),
                            color = indicatorColor,
                            trackColor = indicatorColor.copy(alpha = 0.24f),
                        )
                    }
                }
            } else {
                CircularProgressIndicator(
                    progress = { 0.72f },
                    modifier = Modifier.size(size * 0.65f),
                    color = indicatorColor,
                    trackColor = indicatorColor.copy(alpha = 0.24f),
                )
            }
        } else {
            if (contained) {
                ContainedLoadingIndicator(
                    modifier = Modifier.size(size),
                    containerColor = containerColor,
                    indicatorColor = indicatorColor,
                )
            } else {
                LoadingIndicator(
                    modifier = Modifier.size(size),
                    color = indicatorColor,
                )
            }
        }
    }
}

@Composable
fun HermesWavyProgress(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    linear: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val reducedMotion = HermesTheme.reducedMotion
    if (reducedMotion) {
        if (linear) {
            if (progress != null) {
                LinearProgressIndicator(
                    progress = progress,
                    modifier = modifier.fillMaxWidth(),
                    color = color,
                    trackColor = trackColor,
                )
            } else {
                LinearProgressIndicator(
                    modifier = modifier.fillMaxWidth(),
                    color = color,
                    trackColor = trackColor,
                )
            }
        } else {
            if (progress != null) {
                CircularProgressIndicator(
                    progress = progress,
                    modifier = modifier,
                    color = color,
                    trackColor = trackColor,
                )
            } else {
                CircularProgressIndicator(
                    modifier = modifier,
                    color = color,
                    trackColor = trackColor,
                )
            }
        }
    } else {
        if (linear) {
            if (progress != null) {
                LinearWavyProgressIndicator(
                    progress = progress,
                    modifier = modifier.fillMaxWidth(),
                    color = color,
                    trackColor = trackColor,
                )
            } else {
                LinearWavyProgressIndicator(
                    modifier = modifier.fillMaxWidth(),
                    color = color,
                    trackColor = trackColor,
                )
            }
        } else {
            if (progress != null) {
                CircularWavyProgressIndicator(
                    progress = progress,
                    modifier = modifier,
                    color = color,
                    trackColor = trackColor,
                )
            } else {
                CircularWavyProgressIndicator(
                    modifier = modifier,
                    color = color,
                    trackColor = trackColor,
                )
            }
        }
    }
}

@Composable
fun HermesCompactSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    color: Color = LocalContentColor.current,
    strokeWidth: Dp = 2.dp,
    contentDescription: String? = null,
) {
    val reducedMotion = HermesTheme.reducedMotion
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }
    if (reducedMotion) {
        CircularProgressIndicator(
            progress = { 0.72f },
            modifier = semanticsModifier.size(size),
            color = color,
            trackColor = color.copy(alpha = 0.22f),
            strokeWidth = strokeWidth,
        )
    } else {
        CircularProgressIndicator(
            modifier = semanticsModifier.size(size),
            color = color,
            trackColor = color.copy(alpha = 0.22f),
            strokeWidth = strokeWidth,
        )
    }
}
