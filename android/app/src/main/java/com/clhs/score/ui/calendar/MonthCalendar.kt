package com.clhs.score.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.lastOccupiedDate
import com.clhs.score.data.overlaps
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.hapticClick
import com.clhs.score.ui.theme.PocketMotion
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val spokenDate = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日 EEEE", Locale.TAIWAN)
private val weekdays = listOf("日", "一", "二", "三", "四", "五", "六")
private const val MONTH_TRACK_COUNT = 3
private val monthTrackHeight = 11.dp

internal fun YearMonth.calendarWeekCount(): Int = (atDay(1).dayOfWeek.value % 7 + lengthOfMonth() + 6) / 7

private fun YearMonth.pageIndex(): Int = (year + 10000) * 12 + monthValue - 1
private fun monthAtPage(page: Int): YearMonth = YearMonth.of(page / 12 - 10000, page % 12 + 1)
private val calendarPageSpring = spring<Float>(Spring.DampingRatioNoBouncy, stiffness = 550f, visibilityThreshold = 1f)

@Composable
internal fun calendarWeekHeight(): Dp = with(LocalDensity.current) {
    val typography = MaterialTheme.typography
    val content = typography.bodyMedium.lineHeight.toDp() + typography.labelSmall.lineHeight.toDp()
    (content + monthTrackHeight + 5.dp).coerceAtLeast(48.dp) + 3.dp
}

@Composable
internal fun MonthCalendar(
    selected: LocalDate,
    today: LocalDate,
    schoolEvents: List<SchoolCalendarEvent>,
    personalEvents: List<SchoolCalendarEvent>,
    countdowns: List<SchoolCalendarEvent>,
    onSelect: (LocalDate) -> Unit,
    onPickDate: () -> Unit,
    collapseFraction: () -> Float,
    modifier: Modifier = Modifier,
    selectionRevealRequest: Int? = null,
) {
    val month = remember(selected.year, selected.monthValue) { YearMonth.from(selected) }
    val currentMonth = remember(today.year, today.monthValue) { YearMonth.from(today) }
    val colors = MaterialTheme.colorScheme
    val dayLabelHeight = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    val weekHeight = calendarWeekHeight()
    val selectMonth: (YearMonth) -> Unit = { target ->
        onSelect(if (target == currentMonth) today else target.atDay(1))
    }
    val onMonthSettled = rememberUpdatedState(selectMonth)
    val pageIndex = month.pageIndex()
    val pager = rememberPagerState(initialPage = pageIndex) { 240000 }
    val swipeSelection = remember(pager) { mutableIntStateOf(-1) }
    LaunchedEffect(pager, pageIndex) {
        val fromSwipe = pageIndex == swipeSelection.intValue
        swipeSelection.intValue = -1
        if (!fromSwipe && (pager.settledPage != pageIndex || pager.currentPage != pageIndex)) {
            if (abs(pager.currentPage - pageIndex) <= 1) {
                coroutineScope { launch { pager.animateScrollToPage(pageIndex, animationSpec = calendarPageSpring) }.join() }
            } else {
                pager.requestScrollToPage(pageIndex)
                snapshotFlow { pager.settledPage }.first { it == pageIndex }
            }
        }
        snapshotFlow { pager.settledPage }.collect { settled ->
            if (settled != pageIndex) {
                swipeSelection.intValue = settled
                onMonthSettled.value(monthAtPage(settled))
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = hapticClick(onPickDate),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                    heading()
                    customActions = listOf(
                        CustomAccessibilityAction("上一個月") { selectMonth(monthAtPage(pager.currentPage).minusMonths(1)); true },
                        CustomAccessibilityAction("下一個月") { selectMonth(monthAtPage(pager.currentPage).plusMonths(1)); true },
                    )
                },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val visibleMonth = monthAtPage(pager.currentPage)
                    Text("${visibleMonth.year} 年 ${visibleMonth.monthValue} 月", Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                    Spacer(Modifier.width(4.dp))
                    OutlinedRoundedSymbol("keyboard_arrow_down", size = 18.dp, contentDescription = "跳至日期")
                }
            }
        }
        Column {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                weekdays.forEach { weekday ->
                    Text(weekday, Modifier.weight(1f).padding(vertical = 3.dp),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant)
                }
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                    val grid = measurable.measure(constraints)
                    val page = pager.currentPage
                    val offset = pager.currentPageOffsetFraction
                    val weeks = monthAtPage(page).calendarWeekCount()
                    val neighbor = (page + offset.sign.toInt()).coerceIn(0, pager.pageCount - 1)
                    val interpolated = weeks + (monthAtPage(neighbor).calendarWeekCount() - weeks) * abs(offset)
                    val height = ((interpolated - 1f) * (1f - collapseFraction()) + 1f) * weekHeight.roundToPx()
                    layout(grid.width, height.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)) {
                        grid.placeRelative(0, 0)
                    }
                },
                beyondViewportPageCount = 1,
                flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = calendarPageSpring, snapPositionalThreshold = 0.35f),
                verticalAlignment = Alignment.Top,
            ) { index ->
                val page = remember(index) { monthAtPage(index) }
                val first = page.atDay(1)
                val firstOffset = first.dayOfWeek.value % 7
                val dates = remember(page) {
                    val weeks = page.calendarWeekCount()
                    List(weeks * 7) { first.plusDays((it - firstOffset).toLong()) }
                }
                val (counts, weeksWithTracks) = remember(dates, schoolEvents, personalEvents, countdowns) {
                    val start = dates.first().atStartOfDay()
                    val end = dates.last().plusDays(1).atStartOfDay()
                    val school = schoolEvents.filter { it.overlaps(start, end) }
                    val personal = personalEvents.filter { it.overlaps(start, end) }
                    val reminders = countdowns.filter { it.overlaps(start, end) }
                    val events = (school.map { it to false } + (personal + reminders).map { it to true })
                        .sortedWith(compareBy<Pair<SchoolCalendarEvent, Boolean>> { it.first.start }
                            .thenByDescending { it.first.endExclusive })
                    Triple(calendarDayCounts(school, dates), calendarDayCounts(personal, dates), calendarDayCounts(reminders, dates)) to
                        dates.chunked(7).map { week -> week to calendarWeekTracks(week.first(), events) }
                }
                val (schoolCounts, personalCounts, countdownCounts) = counts
                val focusDay = when (page) {
                    month -> selected.dayOfMonth
                    currentMonth -> today.dayOfMonth
                    else -> 1
                }
                val focusWeek = (firstOffset + focusDay - 1) / 7
                val gridSemantics = if (page == month) Modifier.selectableGroup() else Modifier.clearAndSetSemantics {}
                Column(Modifier.clipToBounds().layout { measurable, constraints ->
                    val rowHeight = weekHeight.roundToPx()
                    val grid = measurable.measure(constraints.copy(
                        minHeight = 0,
                        maxHeight = rowHeight * weeksWithTracks.size,
                    ))
                    val fraction = collapseFraction()
                    val hideAbove = (focusWeek * rowHeight * fraction).roundToInt()
                    val hidden = ((grid.height - rowHeight).coerceAtLeast(0) * fraction).roundToInt()
                    layout(grid.width, (grid.height - hidden).coerceIn(constraints.minHeight, constraints.maxHeight)) {
                        grid.placeRelative(0, -hideAbove)
                    }
                }.then(gridSemantics)) {
                    weeksWithTracks.forEachIndexed { weekIndex, (week, tracks) ->
                        val revealWeek = if (selectionRevealRequest != null && page == month && weekIndex == focusWeek) {
                            val requester = remember(week.first()) { BringIntoViewRequester() }
                            val placed = remember(requester) { mutableStateOf(false) }
                            LaunchedEffect(requester, selected, selectionRevealRequest) {
                                snapshotFlow { placed.value && pager.settledPage == index }.first { it }
                                requester.bringIntoView()
                            }
                            Modifier.bringIntoViewRequester(requester).onPlaced { placed.value = true }
                        } else Modifier
                        Box(Modifier.fillMaxWidth().height(weekHeight).then(revealWeek).padding(bottom = 3.dp)) {
                            Row(Modifier.fillMaxSize()) {
                                week.forEachIndexed { column, date ->
                                    CalendarDay(
                                        date, date == selected, date == today,
                                        inMonth = YearMonth.from(date) == page, past = date < today,
                                        schoolCount = schoolCounts.getValue(date),
                                        personalCount = personalCounts.getValue(date),
                                        countdownCount = countdownCounts.getValue(date),
                                        hiddenCount = tracks.hiddenByDay[column],
                                        dayLabelHeight = dayLabelHeight, modifier = Modifier.weight(1f).fillMaxHeight(),
                                        onClick = { if (index == pager.currentPage) onSelect(date) },
                                    )
                                }
                            }
                            MonthTracks(tracks.spans, Modifier.align(Alignment.TopStart).padding(top = dayLabelHeight + 4.dp))
                        }
                    }
                }
            }
        }
    }
}

internal data class MonthTrackSpan(val start: Int, val end: Int, val lane: Int, val personal: Boolean, val allDay: Boolean)

internal data class MonthWeekTracks(val spans: List<MonthTrackSpan>, val hiddenByDay: List<Int>)

internal fun calendarWeekTracks(
    weekStart: LocalDate,
    eventsInStartOrder: List<Pair<SchoolCalendarEvent, Boolean>>,
): MonthWeekTracks {
    val first = weekStart
    val last = weekStart.plusDays(6)
    val lanesEnd = IntArray(MONTH_TRACK_COUNT) { -1 }
    val hidden = IntArray(7)
    val spans = buildList {
        for ((event, personal) in eventsInStartOrder) {
            if (event.endExclusive.isBefore(event.start)) continue
            val start = maxOf(event.start.toLocalDate(), first)
            val end = minOf(event.lastOccupiedDate(), last)
            if (end < start) continue
            val startColumn = (start.toEpochDay() - weekStart.toEpochDay()).toInt()
            val endColumn = (end.toEpochDay() - weekStart.toEpochDay()).toInt()
            val lane = lanesEnd.indexOfFirst { it < startColumn }
            if (lane == -1) {
                for (day in startColumn..endColumn) hidden[day]++
            } else {
                lanesEnd[lane] = endColumn
                add(MonthTrackSpan(startColumn, endColumn, lane, personal, event.isAllDay))
            }
        }
    }
    return MonthWeekTracks(spans, hidden.toList())
}

@Composable
private fun MonthTracks(spans: List<MonthTrackSpan>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.fillMaxWidth().height(monthTrackHeight)) {
        val columnWidth = size.width / 7f
        val inset = 4.dp.toPx()
        val radius = 2.dp.toPx()
        for (span in spans) {
            val accent = if (span.personal) colors.tertiary else colors.primary
            val start = if (layoutDirection == LayoutDirection.Rtl) 6 - span.end else span.start
            drawRoundRect(
                color = accent.copy(alpha = if (span.allDay) 0.72f else 0.48f),
                topLeft = Offset(start * columnWidth + inset, span.lane * 4.dp.toPx()),
                size = Size((span.end - span.start + 1) * columnWidth - inset * 2, 3.dp.toPx()),
                cornerRadius = CornerRadius(radius),
            )
        }
    }
}

internal fun calendarDayCounts(events: List<SchoolCalendarEvent>, dates: List<LocalDate>): Map<LocalDate, Int> {
    if (dates.isEmpty()) return emptyMap()
    val firstDay = dates.first().toEpochDay()
    val lastDay = dates.last().toEpochDay()
    val differences = IntArray((lastDay - firstDay + 2).toInt())
    for (event in events) {
        if (event.endExclusive < event.start) continue
        val first = maxOf(firstDay, event.start.toLocalDate().toEpochDay())
        val last = minOf(lastDay, event.lastOccupiedDate().toEpochDay())
        if (first <= last) {
            differences[(first - firstDay).toInt()]++
            differences[(last - firstDay + 1).toInt()]--
        }
    }
    for (index in 1 until differences.size) differences[index] += differences[index - 1]
    return dates.associateWith { differences[(it.toEpochDay() - firstDay).toInt()] }
}

@Composable
private fun CalendarDay(
    date: LocalDate,
    selected: Boolean,
    today: Boolean,
    inMonth: Boolean,
    past: Boolean,
    schoolCount: Int,
    personalCount: Int,
    countdownCount: Int,
    hiddenCount: Int,
    dayLabelHeight: Dp,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraSmall
    val label = remember(date, today, schoolCount, personalCount, countdownCount) { buildList {
        add(date.format(spokenDate))
        if (today) add("今天")
        if (schoolCount > 0) add("${schoolCount} 筆校方行程")
        if (personalCount > 0) add("${personalCount} 筆個人行程")
        if (countdownCount > 0) add("${countdownCount} 筆首頁倒數")
        if (schoolCount + personalCount + countdownCount == 0) add("沒有行程")
    }.joinToString("，") }
    val selectionColor = animateColorAsState(
        if (selected) scheme.primaryContainer else Color.Transparent,
        PocketMotion.microVisualState(), label = "日期選取",
    )
    Box(
        modifier.clip(shape)
            .selectable(selected, onClick = hapticClick(onClick), role = Role.Button)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 1.5.dp)
                .clip(shape)
                .background(if (inMonth) scheme.surfaceContainerLow else scheme.surface)
                .drawBehind { drawRect(selectionColor.value) }
                .then(if (selected) Modifier.border(1.dp, scheme.primary, shape) else Modifier)
                .padding(top = 2.dp, bottom = 1.dp).clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.height(dayLabelHeight), contentAlignment = Alignment.Center) {
                Text(date.dayOfMonth.toString(),
                    modifier = if (today) Modifier.background(scheme.primary, MaterialTheme.shapes.extraSmall)
                        .padding(horizontal = 4.dp) else Modifier,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = when {
                        today -> scheme.onPrimary
                        selected -> scheme.onPrimaryContainer
                        !inMonth -> scheme.onSurfaceVariant.copy(alpha = 0.72f)
                        past -> scheme.onSurfaceVariant
                        else -> scheme.onSurface
                    })
            }
            if (hiddenCount > 0) {
                Spacer(Modifier.height(2.dp + monthTrackHeight))
                Text("+$hiddenCount", style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarDatePicker(date: LocalDate, onDismiss: () -> Unit, onSelect: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = minOf(1900, date.year)..maxOf(2100, date.year),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    state.selectedDateMillis?.let { onSelect(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                },
            ) { Text("確定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    ) {
        DatePicker(state)
    }
}
