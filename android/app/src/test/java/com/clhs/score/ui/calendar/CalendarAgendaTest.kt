package com.clhs.score.ui.calendar

import com.clhs.score.data.SchoolCalendarEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

        assertEquals(listOf(monday), calendarAgendaDates(point).toList())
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
    fun agendaRepeatsCrossDayEventsWithinTheMonthAndExcludesTheEndMidnight() {
        val month = YearMonth.of(2026, 9)
        val first = month.atDay(1)
        val event = SchoolCalendarEvent("fair", "書展", first.minusDays(2).atStartOfDay(), first.plusDays(2).atStartOfDay(), true)
        val overnight = SchoolCalendarEvent("show", "晚會", first.atTime(22, 0), first.plusDays(1).atTime(1, 0), false)
        assertEquals(listOf(first, first.plusDays(1)), calendarAgendaDates(event, month).toList())
        assertEquals(listOf(first, first.plusDays(1)), calendarAgendaDates(overnight, month).toList())
        assertEquals(emptyList<LocalDate>(), calendarAgendaDates(event, month.plusMonths(1)).toList())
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
    @Test
    fun eventPositionIncludesWarningAndEveryDateHeading() {
        val date = LocalDate.of(2026, 9, 12)
        fun event(id: String, day: LocalDate) = SchoolCalendarEvent(
            id, id, day.atStartOfDay(), day.plusDays(1).atStartOfDay(), true,
        )
        val groups = linkedMapOf(
            date to listOf(event("first", date), event("second", date)),
            date.plusDays(1) to listOf(event("target", date.plusDays(1))),
        )
        assertEquals(1, calendarEventListIndex(groups, "first", false))
        assertEquals(2, calendarEventListIndex(groups, "second", false))
        assertEquals(4, calendarEventListIndex(groups, "target", false))
        assertEquals(5, calendarEventListIndex(groups, "target", true))
        assertEquals(0, calendarEventListIndex(groups, "first", false, includeDateHeading = true))
        assertEquals(0, calendarEventListIndex(groups, "second", false, includeDateHeading = true))
        assertEquals(3, calendarEventListIndex(groups, "target", false, includeDateHeading = true))
        assertEquals(4, calendarEventListIndex(groups, "target", true, includeDateHeading = true))
        assertNull(calendarEventListIndex(groups, "removed", true))
        assertNull(calendarEventListIndex(emptyMap(), "target", false))
    }
}
