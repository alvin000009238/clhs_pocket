package com.clhs.score.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

internal val PocketFloatingShadowBleedTop = 10.dp
internal val PocketFloatingShadowBleedHorizontal = 12.dp
internal val PocketFloatingShadowBleedBottom = 14.dp

@Composable
internal fun Modifier.pocketFloatingShadow(shape: Shape, fraction: Float = 1f): Modifier = dropShadow(
    shape = shape,
    shadow = Shadow(
        radius = 8.dp,
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.16f * fraction.coerceIn(0f, 1f)),
        offset = DpOffset(0.dp, 2.dp),
    ),
)

/**
 * Preserves the outer halo of [pocketFloatingShadow] while [AnimatedVisibility] animates alpha.
 *
 * When a fade transition renders at `alpha < 1f`, Android composites the node into an offscreen
 * layer clipped to its layout bounds. Adding shadow bleed inside the fade layer and compensating
 * with a negative layout inset outside keeps the external footprint unchanged without clipping the
 * shadow into a rectangle mid-animation.
 */
@Composable
internal fun PocketFloatingShadowAnimatedVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    enter: EnterTransition = fadeIn(),
    exit: ExitTransition = fadeOut(),
    label: String = "PocketFloatingShadowAnimatedVisibility",
    content: @Composable AnimatedVisibilityScope.() -> Unit,
) {
    Box(
        modifier = modifier.layout { measurable, constraints ->
            val padHorizontal = PocketFloatingShadowBleedHorizontal.roundToPx()
            val padTop = PocketFloatingShadowBleedTop.roundToPx()
            val padBottom = PocketFloatingShadowBleedBottom.roundToPx()
            val expanded = constraints.offset(
                horizontal = padHorizontal * 2,
                vertical = padTop + padBottom,
            )
            val expandedConstraints = expanded.copy(
                minWidth = if (constraints.minWidth == 0) 0 else expanded.minWidth,
                minHeight = if (constraints.minHeight == 0) 0 else expanded.minHeight,
            )
            val placeable = measurable.measure(expandedConstraints)
            val width = (placeable.width - padHorizontal * 2).coerceAtLeast(0)
            val height = (placeable.height - padTop - padBottom).coerceAtLeast(0)
            layout(width, height) {
                placeable.placeRelative(-padHorizontal, -padTop)
            }
        },
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = enter,
            exit = exit,
            label = label,
        ) {
            Box(
                Modifier.padding(
                    start = PocketFloatingShadowBleedHorizontal,
                    top = PocketFloatingShadowBleedTop,
                    end = PocketFloatingShadowBleedHorizontal,
                    bottom = PocketFloatingShadowBleedBottom,
                ),
            ) {
                content()
            }
        }
    }
}
