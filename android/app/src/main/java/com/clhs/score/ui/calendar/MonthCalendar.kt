package com.clhs.score.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.dropWhile

private val spokenDate = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日 EEEE", Locale.TAIWAN)
private val weekdays = listOf("日", "一", "二", "三", "四", "五", "六")
private const val MONTH_TRACK_COUNT = 3
private val monthTrackHeight = 11.dp

internal fun YearMonth.calendarWeekCount(): Int = (atDay(1).dayOfWeek.value % 7 + lengthOfMonth() + 6) / 7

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
) {
    val month = YearMonth.from(selected)
    val colors = MaterialTheme.colorScheme
    val dayLabelHeight = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    val weekHeight = calendarWeekHeight()
    val selectMonth: (YearMonth) -> Unit = { target ->
        onSelect(if (target == YearMonth.from(today)) today else target.atDay(1))
    }
    val changeMonth: (Long) -> Unit = { delta -> selectMonth(month.plusMonths(delta)) }
    val onMonthSettled = rememberUpdatedState(selectMonth)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = hapticClick(onPickDate),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { heading() },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${month.year} 年 ${month.monthValue} 月", Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                    Spacer(Modifier.width(4.dp))
                    OutlinedRoundedSymbol("keyboard_arrow_down", size = 18.dp, contentDescription = "跳至日期")
                }
            }
            IconButton(onClick = hapticClick { changeMonth(-1) }) {
                OutlinedRoundedSymbol("arrow_back", contentDescription = "上一個月")
            }
            IconButton(onClick = hapticClick { changeMonth(1) }) {
                OutlinedRoundedSymbol("arrow_forward", contentDescription = "下一個月")
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 336.dp) {
                val pageIndex = (month.year + 10000) * 12 + month.monthValue - 1
                val pager = rememberPagerState(initialPage = pageIndex) { 240000 }
                LaunchedEffect(pager, pageIndex) {
                    if (pager.settledPage != pageIndex || pager.currentPage != pageIndex) {
                        pager.requestScrollToPage(pageIndex)
                    }
                    snapshotFlow { pager.settledPage }.dropWhile { it != pageIndex }.collect { settled ->
                        if (settled != pageIndex) {
                            val target = YearMonth.of(settled / 12 - 10000, settled % 12 + 1)
                            onMonthSettled.value(target)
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
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) { index ->
                        val page = YearMonth.of(index / 12 - 10000, index % 12 + 1)
                        val first = page.atDay(1)
                        val firstOffset = first.dayOfWeek.value % 7
                        val dates = remember(page) {
                            val weeks = page.calendarWeekCount()
                            List(weeks * 7) { first.plusDays((it - firstOffset).toLong()) }
                        }
                        val schoolCounts = remember(schoolEvents, dates) { calendarDayCounts(schoolEvents, dates) }
                        val personalCounts = remember(personalEvents, dates) { calendarDayCounts(personalEvents, dates) }
                        val countdownCounts = remember(countdowns, dates) { calendarDayCounts(countdowns, dates) }
                        val weeksWithTracks = remember(dates, schoolEvents, personalEvents, countdowns) {
                            val start = dates.first().atStartOfDay()
                            val end = dates.last().plusDays(1).atStartOfDay()
                            val events = (schoolEvents.map { it to false } + (personalEvents + countdowns).map { it to true })
                                .filter { it.first.overlaps(start, end) }
                                .sortedWith(compareBy<Pair<SchoolCalendarEvent, Boolean>> { it.first.start }
                                    .thenByDescending { it.first.endExclusive })
                            dates.chunked(7).map { week -> week to calendarWeekTracks(week.first(), events) }
                        }
                        val focusDay = when (page) {
                            month -> selected.dayOfMonth
                            YearMonth.from(today) -> today.dayOfMonth
                            else -> 1
                        }
                        val focusWeek = (firstOffset + focusDay - 1) / 7
                        val gridSemantics = if (page == month) Modifier.selectableGroup() else Modifier.clearAndSetSemantics {}
                        Column(Modifier.clipToBounds().layout { measurable, constraints ->
                            val grid = measurable.measure(constraints.copy(minHeight = 0))
                            val rowHeight = weekHeight.roundToPx()
                            val fraction = collapseFraction()
                            val hideAbove = (focusWeek * rowHeight * fraction).roundToInt()
                            val hidden = ((grid.height - rowHeight).coerceAtLeast(0) * fraction).roundToInt()
                            layout(grid.width, (grid.height - hidden).coerceIn(constraints.minHeight, constraints.maxHeight)) {
                                grid.placeRelative(0, -hideAbove)
                            }
                        }.then(gridSemantics)) {
                            weeksWithTracks.forEach { (week, tracks) ->
                                Box(Modifier.fillMaxWidth().height(weekHeight).padding(bottom = 3.dp)) {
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
                                                onClick = { if (page == month) onSelect(date) },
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
    val visibleEvents = events.filter {
        it.overlaps(dates.first().atStartOfDay(), dates.last().plusDays(1).atStartOfDay())
    }
    return dates.associateWith { date ->
        visibleEvents.count { it.overlaps(date.atStartOfDay(), date.plusDays(1).atStartOfDay()) }
    }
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
    val label = buildList {
        add(date.format(spokenDate))
        if (today) add("今天")
        if (schoolCount > 0) add("${schoolCount} 筆校方行程")
        if (personalCount > 0) add("${personalCount} 筆個人行程")
        if (countdownCount > 0) add("${countdownCount} 筆首頁倒數")
        if (schoolCount + personalCount + countdownCount == 0) add("沒有行程")
    }.joinToString("，")
    Box(
        modifier.clip(shape)
            .selectable(selected, onClick = hapticClick(onClick), role = Role.Button)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 1.5.dp)
                .clip(shape)
                .background(if (selected) scheme.primaryContainer else if (inMonth) scheme.surfaceContainerLow else scheme.surface)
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
                        date.dayOfWeek.value >= 6 -> scheme.onSurface
                        else -> scheme.onSurface
                    })
            }
            Spacer(Modifier.height(2.dp + monthTrackHeight))
            Text(if (hiddenCount > 0) "+$hiddenCount" else " ", style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant, maxLines = 1)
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
