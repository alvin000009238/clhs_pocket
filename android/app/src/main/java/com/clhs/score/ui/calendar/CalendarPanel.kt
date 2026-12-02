package com.clhs.score.ui.calendar

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal val calendarPanelSpring = spring<Float>(Spring.DampingRatioNoBouncy, stiffness = 900f, visibilityThreshold = 0.5f)

internal fun Modifier.calendarDaySwipe(onChangeDay: (Long) -> Unit): Modifier = pointerInput(onChangeDay) {
    val threshold = 40.dp.toPx()
    var distance = 0f
    detectHorizontalDragGestures(
        onDragStart = { distance = 0f },
        onHorizontalDrag = { _, delta -> distance += delta },
        onDragEnd = {
            if (abs(distance) >= threshold) onChangeDay(if (distance < 0f) 1L else -1L)
        },
    )
}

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
    return remember(state, flingThreshold) {
        object : NestedScrollConnection {
            private var restoringMonth = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && available.y < 0f) consume(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                val moved = consume(available.y)
                restoringMonth = restoringMonth || moved.y != 0f
                // A gesture that restores the month must not continue into pull-to-refresh.
                return if (restoringMonth) Offset(0f, available.y) else moved
            }

            private fun consume(delta: Float): Offset =
                if (state.offset.isNaN() || state.isAnimationRunning) Offset.Zero
                else Offset(0f, state.dispatchRawDelta(delta))

            override suspend fun onPreFling(available: Velocity): Velocity {
                val offset = state.offset
                restoringMonth = false
                if (offset.isNaN() || offset == state.anchors.minPosition() || offset == 0f) return Velocity.Zero
                val target = if (abs(available.y) >= flingThreshold) available.y < 0f
                    else state.anchors.closestAnchor(offset) ?: state.currentValue
                state.anchoredDrag(target) { anchors, latest ->
                    animate(state.requireOffset(), anchors.positionOf(latest), available.y, calendarPanelSpring) { value, velocity ->
                        dragTo(value.coerceIn(anchors.minPosition(), 0f), velocity)
                    }
                }
                return Velocity(0f, available.y)
            }
        }
    }
}
