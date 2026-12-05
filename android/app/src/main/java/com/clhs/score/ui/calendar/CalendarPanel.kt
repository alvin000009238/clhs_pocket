package com.clhs.score.ui.calendar

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.flow.first

internal val calendarPanelSettleAnimation = tween<Float>(durationMillis = 200, easing = LinearOutSlowInEasing)

internal fun calendarPanelDragThreshold(distance: Float, maxDistance: Float): Float =
    (distance * 0.25f).coerceAtMost(maxDistance)

private val firstCalendarDay = LocalDate.of(-10000, 1, 1).toEpochDay()
private val calendarDayCount = (LocalDate.of(10000, 1, 1).toEpochDay() - firstCalendarDay).toInt()
private val calendarDaySnap = tween<Float>(durationMillis = 140, easing = FastOutSlowInEasing)

private fun LocalDate.calendarDayPage() = (toEpochDay() - firstCalendarDay).toInt()
private fun calendarDayAtPage(page: Int) = LocalDate.ofEpochDay(firstCalendarDay + page)

@Composable
internal fun rememberCalendarDayPagerState(selected: LocalDate): PagerState =
    rememberPagerState(initialPage = selected.calendarDayPage()) { calendarDayCount }

internal fun PagerState.visibleCalendarDay(): LocalDate = calendarDayAtPage(currentPage)

@Composable
internal fun CalendarDayPager(
    pager: PagerState,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier,
    content: @Composable (LocalDate) -> Unit,
) {
    val selectedPage = selected.calendarDayPage()
    val selectDate = rememberUpdatedState(onSelect)
    val reportedPage = remember(pager) { mutableIntStateOf(-1) }
    LaunchedEffect(pager, selectedPage) {
        val fromPager = reportedPage.intValue == selectedPage
        reportedPage.intValue = -1
        // A selection echoed by the screen must not interrupt the next drag.
        if (!fromPager && (pager.settledPage != selectedPage || pager.currentPage != selectedPage ||
                pager.currentPageOffsetFraction != 0f)) {
            pager.requestScrollToPage(selectedPage)
            snapshotFlow { pager.settledPage }.first { it == selectedPage }
        }
        snapshotFlow { pager.settledPage }.collect { page ->
            if (page != selectedPage) {
                reportedPage.intValue = page
                selectDate.value(calendarDayAtPage(page))
            }
        }
    }
    HorizontalPager(
        state = pager,
        modifier = modifier,
        beyondViewportPageCount = 1,
        flingBehavior = PagerDefaults.flingBehavior(
            pager, snapAnimationSpec = calendarDaySnap, snapPositionalThreshold = 0.35f,
        ),
    ) { page ->
        content(calendarDayAtPage(page))
    }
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
internal fun Modifier.calendarPanelScroll(
    state: AnchoredDraggableState<Boolean>,
    list: LazyListState,
): Modifier {
    val density = LocalDensity.current
    val flingThreshold = with(density) { 125.dp.toPx() }
    val maxDragThreshold = with(density) { 48.dp.toPx() }
    val connection = remember(state, list, flingThreshold, maxDragThreshold) {
        object : NestedScrollConnection {
            private var panelOwnsDrag: Boolean? = null
            private var dragOrigin = false
            var touchActive = false
                private set

            fun beginTouch(type: PointerType) {
                panelOwnsDrag = null
                dragOrigin = state.settledValue
                touchActive = type == PointerType.Touch || type == PointerType.Stylus
            }

            fun endTouch() { touchActive = false }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!touchActive || source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
                if (panelOwnsDrag == null) {
                    val offset = state.offset
                    panelOwnsDrag = !offset.isNaN() && !state.isAnimationRunning && if (available.y < 0f) {
                        offset > state.anchors.minPosition()
                    } else {
                        offset < 0f && !list.canScrollBackward
                    }
                }
                if (panelOwnsDrag != true) return Offset.Zero
                // Resizing the viewport and scrolling its list in the same gesture can shift rows.
                state.dispatchRawDelta(available.y)
                return Offset(0f, available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!touchActive || source != NestedScrollSource.UserInput || available.y <= 0f ||
                    list.canScrollBackward || state.isAnimationRunning || state.offset.isNaN() || state.offset >= 0f
                ) return Offset.Zero
                // Hand off the rest of the same downward drag once the list reaches its top.
                panelOwnsDrag = true
                state.dispatchRawDelta(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val ownsDrag = panelOwnsDrag == true
                panelOwnsDrag = null
                if (!ownsDrag) return Velocity.Zero
                val offset = state.offset
                if (offset.isNaN()) return Velocity(0f, available.y)
                if (offset == state.anchors.minPosition() || offset == 0f) {
                    state.snapTo(offset != 0f)
                    return Velocity(0f, available.y)
                }
                val origin = state.anchors.positionOf(dragOrigin)
                val threshold = calendarPanelDragThreshold(-state.anchors.minPosition(), maxDragThreshold)
                val target = if (abs(available.y) >= flingThreshold) available.y < 0f
                    else if (abs(offset - origin) >= threshold) !dragOrigin else dragOrigin
                state.anchoredDrag(target) { anchors, latest ->
                    animate(state.requireOffset(), anchors.positionOf(latest), animationSpec = calendarPanelSettleAnimation) { value, velocity ->
                        dragTo(value.coerceIn(anchors.minPosition(), 0f), velocity)
                    }
                }
                return Velocity(0f, available.y)
            }
        }
    }
    return nestedScroll(connection).pointerInput(connection) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            connection.beginTouch(down.type)
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
            } finally {
                connection.endTouch()
            }
        }
    }
}
