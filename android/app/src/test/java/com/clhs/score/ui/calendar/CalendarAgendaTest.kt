package com.clhs.score.ui.calendar

import com.clhs.score.data.SchoolCalendarEvent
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
}
