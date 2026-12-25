package com.clhs.score.shared.app

import com.clhs.score.shared.time.shiftDays
import com.clhs.score.data.ScheduleScope
import com.clhs.score.data.FakeScheduleData
import com.clhs.score.data.ScheduleClassOption
import kotlin.test.assertFalse
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.ExamOption
import com.clhs.score.data.FakeData
import com.clhs.score.shared.time.LocalDate
import com.clhs.score.shared.time.epochMillis
import com.clhs.score.shared.time.schoolDateTimeAt
import com.clhs.score.shared.time.datePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoPocketDataSourceTest {
    private val source = PocketEnvironment.demo()

    /** Wednesday 2026-11-18. */
    private fun wednesday(hour: Int, minute: Int) = PocketClock(2026, 11, 18, 3, hour * 60 + minute)

    @Test
    fun homeListsComeFromTheSharedOverviewSelection() {
        val home = source.home(wednesday(10, 35))
        // Unread first, then pinned: the shared announcement priority order.
        assertEquals(listOf("45072", "45068", "45055"), home.announcements.map { it.id })
        // demo-e7 is today's timed event (18:30), so it now sits between the ongoing trip and demo-e2.
        assertEquals(listOf("demo-e1", "demo-e7", "demo-e2"), home.events.map { it.id })
        assertTrue(home.events.first().isOngoing)
        assertEquals(listOf("8", "51"), home.countdowns.map { it.label })
    }

    @Test
    fun heroTracksTheLessonInProgressThenBreaksThenTheNextSchoolDay() {
        val inClass = assertNotNull(source.home(wednesday(10, 35)).hero)
        assertTrue(inClass.isInClass)
        assertEquals(0.5, inClass.progress)
        assertTrue(inClass.timeText.endsWith("還有 25 分鐘下課"))

        val lunch = assertNotNull(source.home(wednesday(12, 30)).hero)
        assertEquals(false, lunch.isInClass)
        assertTrue(lunch.headline.startsWith("下一堂 · 第 5 節"))

        val fridayEvening = assertNotNull(source.home(PocketClock(2026, 11, 20, 5, 18 * 60)).hero)
        assertTrue(fridayEvening.courseName.startsWith("週一 "))
        assertNull(fridayEvening.nextLine)
    }

    @Test
    fun cancelledLessonsAndBreaksInsideADoublePeriodAreNeverInProgress() {
        // Monday period 4 (11:10-12:00) is cancelled this week.
        val monday = source.schedule(PocketScheduleScope.CURRENT_WEEK, PocketClock(2026, 11, 16, 1, 11 * 60 + 30))
        assertEquals(PocketCellStatus.NORMAL, monday.cells.first { it.id == "1-4" }.status)
        assertTrue(monday.cells.none { it.status == PocketCellStatus.CURRENT })

        // Tuesday periods 5-6 are one merged block with a break from 13:50 to 14:00.
        fun tuesdayBlock(hour: Int, minute: Int) =
            source.schedule(PocketScheduleScope.CURRENT_WEEK, PocketClock(2026, 11, 17, 2, hour * 60 + minute))
                .cells.first { it.id == "2-5" }
        assertEquals(2, tuesdayBlock(13, 30).span)
        assertEquals(PocketCellStatus.CURRENT, tuesdayBlock(13, 30).status)
        assertEquals(PocketCellStatus.NORMAL, tuesdayBlock(13, 55).status)
        assertEquals(PocketCellStatus.CURRENT, tuesdayBlock(14, 0).status)
        assertEquals(PocketCellStatus.ENDED, tuesdayBlock(14, 50).status)
    }

    @Test
    fun heroNamesTheVeryNextPeriodEvenWhenItIsTheSameSubject() {
        val hero = assertNotNull(source.home(PocketClock(2026, 11, 17, 2, 13 * 60 + 30)).hero)
        assertEquals("現在上課 · 第 5 節", hero.headline)
        assertEquals("下一堂 美術 · 14:00", hero.nextLine)
        assertEquals("美術", hero.nextTitle)
        assertTrue(assertNotNull(hero.nextDetail).startsWith("第 6 節 · 14:00"))
    }

    @Test
    fun weekScheduleCoversEachSlotOnceMarksChangesAndOnlyAgesToday() {
        val week = source.schedule(PocketScheduleScope.CURRENT_WEEK, wednesday(10, 35))
        // FakeScheduleData removes Mon P4, modifies Tue P3, adds Wed P8 and moves Thu P6 and Fri P8 to other rooms.
        assertEquals(5, week.changeCount)
        assertEquals(PocketCellChange.CANCELLED, week.cells.first { it.id == "1-4" }.change)
        assertEquals(PocketCellChange.CHANGED, week.cells.first { it.id == "2-3" }.change)
        assertEquals(PocketCellChange.ADDED, week.cells.single { it.dayOfWeek == 3 && it.period + it.span - 1 == 8 }.change)
        assertEquals(PocketCellChange.CHANGED, week.cells.single { it.dayOfWeek == 4 && 6 in it.period until it.period + it.span }.change)
        assertEquals(PocketCellChange.CHANGED, week.cells.single { it.dayOfWeek == 5 && 8 in it.period until it.period + it.span }.change)
        week.cells.groupBy { it.dayOfWeek }.values.forEach { day ->
            val covered = day.flatMap { cell -> (cell.period until cell.period + cell.span) }
            assertEquals(covered.distinct(), covered, "a period is rendered twice")
            assertTrue(day.none { it.period <= 4 && it.period + it.span - 1 > 4 }, "block crosses lunch")
        }
        assertEquals(1, week.cells.count { it.status == PocketCellStatus.CURRENT })
        assertTrue(week.cells.filter { it.dayOfWeek != 3 }.all { it.status == PocketCellStatus.NORMAL })
        assertEquals("11/16 – 11/20", week.rangeText)

        val semester = source.schedule(PocketScheduleScope.SEMESTER, wednesday(10, 35))
        assertEquals(0, semester.changeCount)
        // Lessons after a different-subject neighbour stay in their own rows.
        assertEquals("地科", semester.cells.single { it.dayOfWeek == 4 && 6 in it.period until it.period + it.span }.subject)
        assertEquals(7, semester.cells.single { it.dayOfWeek == 4 && it.subject == "社團" }.period)
        // Only Friday has a period-8 lesson in the semester table, so period 8 stays visible.
        assertEquals((1..8).toList(), semester.periods.map { it.number })
        assertTrue(semester.cells.all { it.change == PocketCellChange.NONE && it.status == PocketCellStatus.NORMAL })
    }

    @Test
    fun gradeReportMirrorsTheSharedReportAndAnalysis() {
        val report = source.grades(source.defaultExamValue())
        val shared = FakeData.latestReport()
        assertEquals(shared.examSummary?.averageScoreDisplay, report.averageText)
        assertEquals(shared.subjects.size, report.subjects.size)
        assertEquals(shared.subjects.count { it.flunk }, report.subjects.count { it.isFlunk })
        assertEquals(3, report.trend.size)
        assertTrue(report.deltaText.isNotEmpty())
        // The first exam of a term has no earlier exam to compare with.
        assertEquals(0, source.grades("114_1_E1").deltaSign)
        assertEquals("", source.grades("114_1_E1").deltaText)
        // Unknown values fall back instead of crashing the UI.
        assertEquals(report.examValue, source.grades("nope").examValue)
    }

    /** The school reuses exam codes across terms; the picker value must still name one report. */
    @Test
    fun examSelectionIsKeyedByTermAndExam() {
        val terms = listOf(
            YearTermOption("114 學年度 第 1 學期", "114_1", listOf(ExamOption("第一次段考", "1"), ExamOption("第二次段考", "2"))),
            YearTermOption("114 學年度 第 2 學期", "114_2", listOf(ExamOption("第一次段考", "1"))),
        )
        PocketData.useLive()
        try {
            PocketLive.clearAll()
            PocketLive.putStructure(terms)
            val old = FakeData.reportFor("114_1", "114_1_E1")
            val new = FakeData.reportFor("114_1", "114_1_E2")
            PocketLive.putReport("114_1", "1", old)
            PocketLive.putReport("114_2", "1", new)

            val options = DemoGrades.terms.associate { term -> term.value to term.exams.map { it.value } }
            val newKey = options.getValue("114_2").single()
            val oldKey = options.getValue("114_1").first()
            assertTrue(newKey != oldKey)
            assertEquals("114_2", PocketLive.yearValueOf(newKey))
            assertEquals("1", PocketLive.examCodeOf(newKey))
            assertEquals("114_1", PocketLive.yearValueOf(oldKey))

            assertEquals(new.examSummary?.averageScoreDisplay, DemoGrades.report(newKey).averageText)
            assertEquals(old.examSummary?.averageScoreDisplay, DemoGrades.report(oldKey).averageText)
            assertEquals("114 學年度 第 2 學期", DemoGrades.report(newKey).termTitle)
            assertEquals(newKey, DemoGrades.report(newKey).examValue)
            assertEquals(listOf(newKey), PocketLive.currentTermExamValues())
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun firstExamAfterAConfirmedEmptyListIsNewButTheFirstCheckNeverIs() {
        // First check after sign-in: whatever is listed is only recorded.
        assertFalse(PocketLive.isNewExam(null, "114_1|1"))
        // Already known at the next check.
        assertFalse(PocketLive.isNewExam(listOf("114_1|1"), "114_1|1"))
        assertTrue(PocketLive.isNewExam(listOf("114_1|1"), "114_1|2"))

        // A student without exams: the empty list is confirmed, then the first exam appears.
        assertFalse(PocketLive.isNewExam(null, null))
        assertFalse(PocketLive.isNewExam(emptyList(), null))
        assertTrue(PocketLive.isNewExam(emptyList(), "114_1|1"))

        // A check that failed after listing the new exam did not move the baseline: still new.
        assertTrue(PocketLive.isNewExam(listOf("114_1|1"), "114_1|2"))
    }

    /** Browsing another week in production keeps the current week and finds each by its dates. */
    @Test
    fun liveTimetableKeepsOneReportPerWeek() {
        val clock = PocketClock(2026, 11, 18, 3, 635)
        val today = clock.date()
        PocketData.useLive()
        try {
            PocketLive.clearAll()
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, today))
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, today.shiftDays(7)))
            fun week(offset: Int) = PocketScheduleStore.schedule(PocketScheduleScope.CURRENT_WEEK, clock, "", offset, "[]")
            assertTrue(week(0).isAvailable)
            assertTrue(week(1).isAvailable)
            assertEquals("11/23", week(1).days.first().dateText)
            assertFalse(week(2).isAvailable)
            assertFalse(week(-1).isAvailable)
            // The widget and reminders use the semester timetable while the week is missing.
            assertEquals(ScheduleScope.CURRENT_WEEK, PocketSchedules.currentWeek(today)?.scope)
            PocketLive.clearAll()
            assertEquals(null, PocketSchedules.currentWeek(today))
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.SEMESTER, today))
            assertEquals(ScheduleScope.SEMESTER, PocketSchedules.currentWeek(today)?.scope)
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, today))
            // A class that has not loaded yet is empty, not the student's own timetable.
            assertFalse(PocketScheduleStore.schedule(PocketScheduleScope.CURRENT_WEEK, clock, "101", 0, "[]").isAvailable)
            PocketLive.putSchedule("101", FakeScheduleData.report("115_1", "101", ScheduleScope.CURRENT_WEEK, today))
            assertTrue(PocketScheduleStore.schedule(PocketScheduleScope.CURRENT_WEEK, clock, "101", 0, "[]").isAvailable)
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    /** A term whose timetable has not loaded (or failed) never shows the cached timetable of another term. */
    @Test
    fun liveTimetableOfAnotherTermIsNotTheChosenTerm() {
        val today = PocketClock(2026, 11, 18, 3, 635).date()
        PocketData.useLive()
        try {
            PocketLive.clearAll()
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.SEMESTER, today))
            assertNull(PocketLive.schedule(ScheduleScope.SEMESTER, today, "", "114_2"))
            assertEquals("115_1", PocketLive.schedule(ScheduleScope.SEMESTER, today, "", "115_1")?.yearTermValue)
            assertEquals("115_1", PocketLive.schedule(ScheduleScope.SEMESTER, today, "", "")?.yearTermValue)
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun ownTimetableIsNeverTitledWithTheFirstSchoolClass() {
        val clock = PocketClock(2026, 11, 18, 3, 635)
        val today = clock.date()
        fun title(classValue: String) = PocketScheduleStore.schedule(PocketScheduleScope.CURRENT_WEEK, clock, classValue, 0, "[]").className
        PocketData.useLive()
        try {
            PocketLive.clearAll()
            PocketLive.scheduleClasses = listOf(ScheduleClassOption("高一 01 班", "101"), ScheduleClassOption("高二 30 班", "230"))
            assertEquals("我的課表", title(""), "nothing loaded yet")
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "", ScheduleScope.CURRENT_WEEK, today))
            assertEquals("我的課表", title(""), "the school did not name the class")
            PocketLive.clearAll()
            PocketLive.scheduleClasses = listOf(ScheduleClassOption("高一 01 班", "101"), ScheduleClassOption("高二 30 班", "230"))
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, today))
            assertEquals("高二 30 班", title(""))
            // Every class keeps its own code and name, the first one included.
            PocketLive.putSchedule("101", FakeScheduleData.report("115_1", "101", ScheduleScope.CURRENT_WEEK, today))
            assertEquals("高一 01 班", title("101"))
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun announcementBodyKeepsFormattingAndDropsAnythingThatRunsOrLoads() {
        val html = PocketCampusStore.formattingHtml(
            "<style>p{color:red}</style><script>alert(1)</script><p style=\"color:red\" onclick=\"x()\">請<b>注意</b></p>" +
                "<img src=\"https://example.com/a.png\"><iframe src=\"https://example.com\"></iframe>" +
                "<a href=\"https://www.clhs.tyc.edu.tw/a\">連結</a><a href=\"javascript:alert(1)\">壞</a><!-- note -->",
        )
        assertEquals(
            "<p>請<b>注意</b></p><a href=\"https://www.clhs.tyc.edu.tw/a\">連結</a><a>壞</a>",
            html,
        )
    }

    @Test
    fun weekRollsOverAtMidnightAfterTheLastClassDay() {
        val fridayNight = source.schedule(PocketScheduleScope.CURRENT_WEEK, PocketClock(2026, 11, 20, 5, 23 * 60 + 59))
        assertEquals("11/16 – 11/20", fridayNight.rangeText)
        assertTrue(fridayNight.days.any { it.isToday })

        val saturday = source.schedule(PocketScheduleScope.CURRENT_WEEK, PocketClock(2026, 11, 21, 6, 0))
        assertEquals("11/23 – 11/27", saturday.rangeText)
        assertTrue(saturday.days.none { it.isToday })
        val nextWeek = DemoSchedule.schedule(PocketScheduleScope.CURRENT_WEEK, PocketClock(2026, 11, 21, 6, 0), DemoSchedule.View(weekOffset = 1))
        assertEquals("11/30 – 12/4", nextWeek.rangeText)
    }

    @Test
    fun nextWeekIsRequestedFromTheRolledOverWeek() {
        PocketData.useDemo()
        val wednesday = wednesday(10, 0)
        val saturday = PocketClock(2026, 11, 21, 6, 10 * 60)
        assertEquals(1, PocketSchedules.requestWeekOffset(wednesday, 1, "", ""))
        assertEquals(DemoSchedule.weekAnchor(wednesday), wednesday.date(), "mid-week stays on this week")
        val anchor = DemoSchedule.weekAnchor(saturday)
        assertTrue(anchor > saturday.date(), "after Friday's last class the automatic week is next week")
        val requested = PocketSchedules.requestWeekOffset(saturday, 1, "", "")
        assertEquals(2, requested)
        // The school is asked for the same week the picker shows as 下週.
        val shown = assertNotNull(PocketData.current.schedule(ScheduleScope.CURRENT_WEEK, anchor.shiftDays(7), "", ""))
        val fetched = assertNotNull(
            PocketData.current.schedule(ScheduleScope.CURRENT_WEEK, saturday.date().shiftDays(7L * requested), "", "")
        )
        assertEquals(shown.weekStartDate, fetched.weekStartDate)
    }

    @Test
    fun homeLessonsAfterTheRolloverComeFromNextWeeksDatedReport() {
        PocketData.useDemo()
        val sunday = PocketClock(2026, 11, 22, 7, 10 * 60)
        val monday = DemoSchedule.weekAnchor(sunday)
        assertTrue(monday > sunday.date(), "the week has rolled over")
        fun on(date: LocalDate) = DemoSchedule.occurrences(sunday)
            .filter { schoolDateTimeAt(it.start.epochMillis()).datePart() == date }
            .associate { it.item.period to it.item.subjectName }
        assertEquals(null, on(monday)[4], "next week's report drops Monday period 4, the semester pattern has it")
        assertEquals("數學", on(monday.shiftDays(1))[3], "next week's change on Tuesday period 3")
    }

    @Test
    fun nextWeekIsAwaitedOnlyAfterTheLastClassDayUntilItLoads() {
        val wednesday = PocketClock(2026, 11, 18, 3, 635)
        val saturday = PocketClock(2026, 11, 21, 6, 0)
        PocketData.useLive()
        try {
            PocketLive.clearAll()
            val week = FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, wednesday.date())
            PocketLive.putSchedule("", week)
            assertNull(PocketSchedules.weekAwaitingNext(wednesday), "mid-week nothing is fetched")
            assertEquals(week.weekStartDate, PocketSchedules.weekAwaitingNext(saturday), "at 00:00 after Friday next week is due")
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, wednesday.date().shiftDays(7)))
            assertNull(PocketSchedules.weekAwaitingNext(saturday), "a loaded next week is not fetched again")
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun aCancelledDayOfThisWeekStaysEmptyAfterAnEarlyRollover() {
        val friday = PocketClock(2026, 11, 20, 5, 7 * 60)
        PocketData.useLive()
        try {
            PocketLive.clearAll()
            val thisWeek = FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, friday.date())
            PocketLive.putSchedule("", thisWeek.copy(items = thisWeek.items.filterNot { it.dayOfWeek == 5 }))
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.CURRENT_WEEK, friday.date().shiftDays(7)))
            PocketLive.putSchedule("", FakeScheduleData.report("115_1", "230", ScheduleScope.SEMESTER, friday.date()))
            val byDate = DemoSchedule.occurrences(friday)
                .groupBy({ schoolDateTimeAt(it.start.epochMillis()).datePart() }, { it.item.period })
            assertNull(byDate[friday.date()], "Friday is cancelled in this week's report, not taken from the semester")
            val monday = friday.date().shiftDays(3)
            assertTrue(byDate[monday].orEmpty().isNotEmpty())
            assertFalse(4 in byDate[monday].orEmpty(), "Monday comes from next week's report, which drops period 4")
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }
}
