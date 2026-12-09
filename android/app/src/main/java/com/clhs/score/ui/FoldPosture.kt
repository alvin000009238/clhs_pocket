package com.clhs.score.ui

import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

private val MinFoldPaneWidth = 280.dp

@Immutable
internal data class FoldInset(val left: Float, val right: Float)

/**
 * Horizontal insets that centre [left]..[right] on [hingeX], so even column grids split along the fold.
 * Returns null when the hinge is outside the content or either half would become narrower than [minPane].
 */
internal fun foldCenteringInset(left: Float, right: Float, hingeX: Float, minPane: Float): FoldInset? {
    if (hingeX <= left || hingeX >= right) return null
    val half = minOf(hingeX - left, right - hingeX)
    if (half < minPane) return null
    return FoldInset(left = hingeX - left - half, right = right - hingeX - half)
}

/**
 * Window bounds of a vertical fold that separates the window into two panes (book posture), or null.
 * A flat but separating hinge is a dual-screen device fully opened, which keeps its normal layout.
 */
@Composable
internal fun separatingVerticalHingeBounds(): androidx.compose.ui.geometry.Rect? = currentWindowAdaptiveInfoV2().windowPosture.hingeList
    .firstOrNull { it.isSeparating && it.isVertical && !it.isFlat }?.bounds

@Composable
internal fun separatingVerticalHingeCenterX(): Float? = separatingVerticalHingeBounds()?.center?.x

/** In book posture, pads the wider side so this content's horizontal centre sits on the fold. */
@Composable
internal fun Modifier.centerOnFold(): Modifier {
    val hingeX = separatingVerticalHingeCenterX() ?: return this
    val density = LocalDensity.current
    var bounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val inset = bounds?.let {
        foldCenteringInset(it.left, it.right, hingeX, with(density) { MinFoldPaneWidth.toPx() })
    }
    return onGloballyPositioned { coordinates ->
        val next = coordinates.boundsInWindow()
        if (bounds != next) bounds = next
    }
        .absolutePadding(
            left = with(density) { (inset?.left ?: 0f).toDp() },
            right = with(density) { (inset?.right ?: 0f).toDp() },
        )
}
