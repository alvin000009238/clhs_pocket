package com.clhs.score.ui.calendar

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.flow.first

internal val calendarPanelSpring = spring<Float>(Spring.DampingRatioNoBouncy, stiffness = 900f, visibilityThreshold = 0.5f)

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
