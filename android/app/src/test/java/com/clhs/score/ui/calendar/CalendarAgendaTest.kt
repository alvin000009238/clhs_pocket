package com.clhs.score.ui.calendar

import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.lastOccupiedDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CalendarAgendaTest {
    @Test
    fun midnightPointAppearsOnlyOnItsStartDate() {
        val monday = LocalDate.of(2026, 9, 7)
        val midnight = monday.atStartOfDay()
        val point = SchoolCalendarEvent("point", "活動開始", midnight, midnight, false)
        val dates = listOf(monday.minusDays(1), monday, monday.plusDays(1))

        assertEquals(listOf(monday), CalendarAgendaDates(listOf(point), emptyList()))
        assertEquals(listOf(0, 1, 0), calendarDayCounts(listOf(point), dates).values.toList())
        assertEquals(emptyList<MonthTrackSpan>(), calendarWeekTracks(monday.minusDays(7), listOf(point to false)).spans)
        assertEquals(listOf(MonthTrackSpan(0, 0, 0, personal = false, allDay = false)),
            calendarWeekTracks(monday, listOf(point to false)).spans)
    }

    @Test
    fun monthTracksContinueAcrossWeeksAndCountOverflowPerDate() {
        val monday = LocalDate.of(2026, 9, 7)
        val continuation = SchoolCalendarEvent("fair", "書展", monday.minusDays(2).atStartOfDay(),
            monday.plusDays(3).atStartOfDay(), true)
        val packed = calendarWeekTracks(monday, listOf(
            continuation to false,
            SchoolCalendarEvent("office", "辦公室會議", monday.atTime(9, 0), monday.atTime(10, 0), false) to false,
            SchoolCalendarEvent("study", "讀書", monday.atTime(10, 0), monday.atTime(11, 0), false) to true,
            SchoolCalendarEvent("extra", "練習", monday.atTime(12, 0), monday.atTime(13, 0), false) to true,
        ))
        val previous = calendarWeekTracks(monday.minusDays(7), listOf(continuation to false))

        assertEquals(MonthTrackSpan(5, 6, 0, personal = false, allDay = true), previous.spans.single())
        assertEquals(listOf(
            MonthTrackSpan(0, 2, 0, personal = false, allDay = true),
            MonthTrackSpan(0, 0, 1, personal = false, allDay = false),
            MonthTrackSpan(0, 0, 2, personal = true, allDay = false),
        ), packed.spans)
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0), packed.hiddenByDay)
    }

    @Test
    fun agendaDatesMergeAcrossMonthsAndExcludeTheEndMidnight() {
        val month = YearMonth.of(2026, 9)
        val first = month.atDay(1)
        val event = SchoolCalendarEvent("fair", "書展", first.minusDays(2).atStartOfDay(), first.plusDays(2).atStartOfDay(), true)
        val overnight = SchoolCalendarEvent("show", "晚會", first.atTime(22, 0), first.plusDays(1).atTime(1, 0), false)
        val dates = CalendarAgendaDates(listOf(event, overnight), listOf(first.plusDays(4), first))

        assertEquals(((-2L)..1L).map(first::plusDays) + first.plusDays(4), dates)
        assertEquals(2, dates.indexOf(first))
        assertEquals(-1, dates.indexOf(first.plusDays(2)))
        assertEquals(4, dates.indexOf(first.plusDays(4)))
    }

    @Test
    fun agendaCanJumpToAnyDayWithinAnEventSpanningThePickerRange() {
        val first = LocalDate.of(1900, 1, 1)
        val last = LocalDate.of(2100, 12, 31)
        val event = SchoolCalendarEvent("long", "長期行程", first.atStartOfDay(), last.plusDays(1).atStartOfDay(), true)
        val target = LocalDate.of(2026, 12, 2)
        val dates = CalendarAgendaDates(listOf(event), listOf(target))
        val targetIndex = (target.toEpochDay() - first.toEpochDay()).toInt()

        assertEquals(73_414, dates.size)
        assertEquals(first, dates.first())
        assertEquals(last, dates.last())
        assertEquals(targetIndex, dates.indexOf(target))
        assertEquals(target, dates[targetIndex])
        assertEquals(-1, dates.indexOf(last.plusDays(1)))
    }

    @Test
    fun indexedAgendaDatesMatchOriginalForDenseSparseAndBoundaryEvents() {
        val first = LocalDate.of(2026, 9, 7)
        val today = first.plusDays(3)
        val selected = first.plusDays(90)

        assertIndexedAgendaDatesMatch(
            events = emptyList(),
            indexedDates = emptySet(),
            longSpanEvents = emptyList(),
            anchors = listOf(today, selected),
        )

        val midnight = SchoolCalendarEvent("midnight", "午夜", first.atStartOfDay(), first.atStartOfDay(), false)
        assertIndexedAgendaDatesMatch(
            events = listOf(midnight),
            indexedDates = setOf(first),
            longSpanEvents = emptyList(),
            anchors = listOf(today),
        )

        val overnight = SchoolCalendarEvent("overnight", "跨日", first.atTime(23, 0), first.plusDays(2).atStartOfDay(), false)
        assertIndexedAgendaDatesMatch(
            events = listOf(overnight),
            indexedDates = setOf(first, first.plusDays(1)),
            longSpanEvents = emptyList(),
            anchors = listOf(selected),
        )

        val longSpan = SchoolCalendarEvent("long", "長期", first.atStartOfDay(), first.plusDays(66).atStartOfDay(), true)
        val denseEvents = List(100) { index ->
            SchoolCalendarEvent("dense-$index", "密集", first.atTime(index % 24, index % 60),
                first.atTime(index % 24, index % 60).plusMinutes(10), false)
        } + longSpan
        assertIndexedAgendaDatesMatch(
            events = denseEvents,
            indexedDates = setOf(first),
            longSpanEvents = listOf(longSpan),
            anchors = listOf(today, selected),
        )

        val reversedDay = first.minusDays(4)
        val reversed = SchoolCalendarEvent("reversed", "反向", reversedDay.atTime(12, 0), reversedDay.atTime(11, 0), false)
        assertIndexedAgendaDatesMatch(
            events = denseEvents.dropLast(1) + reversed,
            indexedDates = setOf(first, reversedDay),
            longSpanEvents = emptyList(),
            anchors = listOf(today),
            hasReversedEvent = true,
        )

        val sparseEvents = listOf(
            SchoolCalendarEvent("sparse-a", "稀疏 A", first.atTime(9, 0), first.atTime(10, 0), false),
            SchoolCalendarEvent("sparse-b", "稀疏 B", first.plusDays(40).atTime(9, 0), first.plusDays(40).atTime(10, 0), false),
        )
        assertIndexedAgendaDatesMatch(
            events = sparseEvents,
            indexedDates = setOf(first, first.plusDays(40)),
            longSpanEvents = emptyList(),
            anchors = listOf(today),
        )
    }

    @Test
    fun timedEditorRejectsMissingTaipeiTimeDuringHistoricalClockChange() {
        val date = LocalDate.of(1979, 7, 1)

        assertNull(calendarEditorInstant(date.atTime(0, 50)))
        val start = checkNotNull(calendarEditorInstant(date.atTime(8, 0)))
        val end = checkNotNull(calendarEditorInstant(date.atTime(9, 0)))
        assertTrue(start.isBefore(end))
    }

    @Test
    fun datesCountOverlappingEventsWithoutIncludingMidnightEnd() {
        val month = YearMonth.of(2026, 9)
        val first = month.atDay(1)
        val second = first.plusDays(1)
        val third = first.plusDays(2)
        val allDay = SchoolCalendarEvent("all", "全天", first.minusDays(1).atStartOfDay(), second.atStartOfDay(), true)
        val timed = SchoolCalendarEvent("night", "晚上", first.atTime(23, 0), second.atStartOfDay(), false)
        val crossed = SchoolCalendarEvent("cross", "跨日", second.atTime(23, 0), third.atTime(0, 1), false)

        val counts = calendarDayCounts(listOf(allDay, timed, crossed),
            (1..month.lengthOfMonth()).map(month::atDay))

        assertEquals(2, counts.getValue(first))
        assertEquals(1, counts.getValue(second))
        assertEquals(1, counts.getValue(third))
        assertEquals(0, counts.getValue(third.plusDays(1)))
    }

    private fun assertIndexedAgendaDatesMatch(
        events: List<SchoolCalendarEvent>,
        indexedDates: Collection<LocalDate>,
        longSpanEvents: List<SchoolCalendarEvent>,
        anchors: List<LocalDate>,
        hasReversedEvent: Boolean = false,
    ) {
        val original = CalendarAgendaDates(events, anchors)
        var originalEventsRequested = 0
        var longSpanEventsRequested = 0
        val indexed = calendarAgendaDatesFromIndex(
            eventCount = events.size,
            events = { originalEventsRequested++; events },
            indexedDates = indexedDates,
            longSpanEvents = { longSpanEventsRequested++; longSpanEvents },
            longSpanEventCount = longSpanEvents.size,
            anchors = anchors,
            hasReversedEvent = hasReversedEvent,
        )

        val usesOriginalPath = hasReversedEvent || indexedDates.size + longSpanEvents.size >= events.size
        assertEquals(if (usesOriginalPath) 1 else 0, originalEventsRequested)
        assertEquals(if (usesOriginalPath) 0 else 1, longSpanEventsRequested)

        assertEquals(original.size, indexed.size)
        original.indices.forEach { index ->
            assertEquals(original[index], indexed[index])
            assertEquals(original.indexOf(original[index]), indexed.indexOf(original[index]))
        }
        (anchors + events.flatMap { event ->
            listOf(event.start.toLocalDate(), event.endExclusive.toLocalDate(), event.lastOccupiedDate())
        }).distinct().forEach { date ->
            assertEquals("indexOf($date)", original.indexOf(date), indexed.indexOf(date))
        }
    }
}
