package com.clhs.score.ui.calendar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.clhs.score.ui.theme.PocketMotion
import kotlin.math.abs

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberCalendarPanel(collapseDistance: Float, initiallyExpanded: Boolean): AnchoredDraggableState<Boolean> {
    val anchors = remember(collapseDistance) {
        DraggableAnchors {
            false at 0f
            true at -collapseDistance
        }
    }
    val state = rememberSaveable(saver = AnchoredDraggableState.Saver<Boolean>()) {
        AnchoredDraggableState(initiallyExpanded, anchors)
    }
    SideEffect { state.updateAnchors(anchors, newTarget = state.targetValue) }
    return state
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberCalendarPanelScroll(state: AnchoredDraggableState<Boolean>): NestedScrollConnection {
    val flingThreshold = with(LocalDensity.current) { 125.dp.toPx() }
    val animation = PocketMotion.contentReflow<Float>()
    return remember(state, flingThreshold, animation) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && available.y < 0f) consume(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && available.y > 0f) consume(available.y) else Offset.Zero

            private fun consume(delta: Float): Offset =
                if (state.offset.isNaN() || state.isAnimationRunning) Offset.Zero
                else Offset(0f, state.dispatchRawDelta(delta))

            override suspend fun onPreFling(available: Velocity): Velocity {
                val offset = state.offset
                if (offset.isNaN() || offset == state.anchors.minPosition() || offset == 0f) return Velocity.Zero
                if (abs(available.y) >= flingThreshold) {
                    state.animateTo(available.y < 0f, animation)
                } else {
                    state.settle(animation)
                }
                return Velocity(0f, available.y)
            }
        }
    }
}
