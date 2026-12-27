package com.clhs.score.domain.overview

import com.clhs.score.data.GradeChange
import com.clhs.score.data.GradeChangeField
import com.clhs.score.data.GradeChangeSet
import com.clhs.score.data.GradeReminderState
import com.clhs.score.data.ScheduleChange
import com.clhs.score.data.ScheduleChangeType
import com.clhs.score.data.ScheduleItem
import com.clhs.score.data.ScheduleReport
import com.clhs.score.data.ScheduleScope
import com.clhs.score.data.ScheduleSubjectOverride
import com.clhs.score.data.SchoolAnnouncement
import com.clhs.score.data.SchoolAnnouncementPage
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.SchoolCalendarFeed
import com.clhs.score.data.SchoolCalendarSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class OverviewCoordinatorTest {
    private val monday = LocalDateTime.of(2026, 8, 24, 8, 30)

    @Test
    fun multipleCountdownsStayIndependentAndEndedEventsSortLast() {
        val events = listOf(
            SchoolCalendarEvent("later", "較晚活動", monday.plusDays(10), monday.plusDays(11), true),
            SchoolCalendarEvent("ended", "已結束活動", monday.minusDays(2), monday.minusDays(1), true),
            SchoolCalendarEvent("soon", "即將開始", monday.plusSeconds(20), monday.plusHours(1), false),
        )
        val result = OverviewState(now = monday, calendarEvents = events).withPreferences(
            com.clhs.score.data.OverviewPreferences(countdownEventIds = setOf("ended", "later", "soon", "missing")),
        )
        assertEquals(listOf("即將開始", "較晚活動", "已結束活動"), result.countdowns.map { it.title })
        assertEquals(listOf("1 分鐘", "10 天", "已結束"), result.countdowns.map { it.label })
        assertEquals(
            listOf("soon", "later", "ended").map { OverviewDestination.CalendarEvent(it, fromCountdown = true) },
            result.countdowns.map { it.destination },
        )
        assertEquals(listOf("8/24 08:30 開始", "9/3 開始", "8/23 結束"), result.countdowns.map { it.supportingText })
    }

    @Test
    fun countdownTracksCalendarDaysStartAndExclusiveEnd() {
        val event = SchoolCalendarEvent("exam", "段考", monday.plusDays(30).toLocalDate().atStartOfDay(),
            monday.plusDays(32).toLocalDate().atStartOfDay(), true)
        val preferences = com.clhs.score.data.OverviewPreferences(countdownEventIds = setOf(event.id))
        val state = OverviewState(now = monday, calendarEvents = listOf(event))
        assertEquals("30 天", state.withPreferences(preferences).countdowns.singleOrNull()?.label)
        assertEquals("29 天", state.copy(now = monday.plusDays(1)).withPreferences(preferences).countdowns.singleOrNull()?.label)
        assertEquals("進行中", state.copy(now = event.start).withPreferences(preferences).countdowns.singleOrNull()?.label)
        val lastDay = state.copy(now = event.endExclusive.minusHours(1)).withPreferences(preferences).countdowns.single()
        assertEquals("進行中", lastDay.label)
        assertEquals("9/24 結束", lastDay.supportingText)
        assertEquals("已結束", state.copy(now = event.endExclusive).withPreferences(preferences).countdowns.singleOrNull()?.label)
        assertTrue(state.withPreferences(preferences.copy(countdownEventIds = setOf("missing"))).countdowns.isEmpty())
        assertTrue(state.withPreferences(preferences.copy(countdownEventIds = emptySet())).countdowns.isEmpty())
        val timed = event.copy(start = monday.plusHours(2).plusMinutes(15), isAllDay = false)
        assertEquals("2 小時",
            state.copy(calendarEvents = listOf(timed)).withPreferences(preferences).countdowns.singleOrNull()?.label)
    }

    @Test
    fun ongoingTimedCountdownTargetsEndAndKeepsCrossYearTime() {
        val now = LocalDateTime.parse("2026-12-31T23:30")
        val event = SchoolCalendarEvent("timed", "跨年活動", now.minusHours(1), now.plusHours(2), false)
        val state = OverviewState(now = now, calendarEvents = listOf(event))
        val preferences = com.clhs.score.data.OverviewPreferences(countdownEventIds = setOf(event.id))
        val countdown = state.withPreferences(preferences).countdowns.single()
        assertEquals("2 小時", countdown.label)
        assertEquals("2027/1/1 01:30 結束", countdown.supportingText)
        assertEquals("1 分鐘", state.copy(now = event.endExclusive.minusSeconds(1)).withPreferences(preferences).countdowns.single().label)
        assertEquals("已結束", state.copy(now = event.endExclusive).withPreferences(preferences).countdowns.single().label)
    }

    @Test
    fun sourcesRetainItemsBeyondOldGlobalAndPerSourceLimits() {
        val events = (1..12).map {
            SchoolCalendarEvent("event-$it", "活動 $it", monday.plusDays(it.toLong()),
                monday.plusDays(it.toLong()).plusHours(1), false)
        }
        val calendar = calendarOverviewItems(SchoolCalendarSnapshot(SchoolCalendarFeed(events), Instant.EPOCH), monday)
        assertEquals(12, calendar.size)
        assertEquals(events.map { OverviewDestination.CalendarEvent(it.id) }, calendar.map { it.destination })
        val announcements = announcementOverviewItems(SchoolAnnouncementPage(
            announcements = (1..10).map { announcement("pinned-$it", pinned = true) },
            pageIndex = 0, totalPages = 1, fetchedAt = Instant.EPOCH,
        ))
        assertEquals(10, announcements.size)
        val preferences = com.clhs.score.data.OverviewPreferences(calendarLimit = 8, announcementLimit = 6)
        val state = OverviewState(items = calendar + announcements).withPreferences(preferences)
        assertEquals(8, state.items.count { it.kind == OverviewItemKind.CalendarEvent })
        assertEquals(6, state.items.count { it.kind == OverviewItemKind.Announcement })
        assertEquals(calendar.take(8).map { it.id }, state.items.filter { it.kind == OverviewItemKind.CalendarEvent }.map { it.id })
    }

    @Test
    fun contextTracksClassBreakAfterSchoolEveningAndNonSchoolDay() {
        val report = weekReport()

        assertEquals(OverviewContext.InClass, overviewContext(report, monday))
        assertEquals(OverviewContext.BetweenClasses, overviewContext(report, monday.withHour(9).withMinute(5)))
        assertEquals(OverviewContext.AfterSchool, overviewContext(report, monday.withHour(17)))
        assertEquals(OverviewContext.Evening, overviewContext(report, monday.withHour(20)))
        assertEquals(OverviewContext.NonSchoolDay, overviewContext(report, monday.plusDays(6)))
    }

    @Test
    fun scheduleChangeAndCurrentClassAreP0BeforeUpcomingClasses() {
        val items = scheduleOverviewItems(weekReport(withChange = true), monday)

        assertEquals(OverviewItemKind.ScheduleChange, items.first().kind)
        assertEquals(OverviewPriority.P0, items.first().priority)
        assertTrue(items.any { it.kind == OverviewItemKind.CurrentClass && it.title.contains("國文") })
        assertTrue(items.any { it.kind == OverviewItemKind.UpcomingClass && it.title.contains("數學") })
    }

    @Test
    fun heroExposesCurrentCourseWithoutUiStringParsing() {
        val hero = scheduleOverviewHero(weekReport(), monday)!!

        assertEquals("正在上課", hero.headline)
        assertEquals("第 1 節", hero.courseLabel)
        assertEquals("國文", hero.courseName)
        assertEquals("201 · 王老師", hero.supportingText)
        assertEquals("201", hero.classroom)
        assertEquals("王老師", hero.teacherName)
        assertEquals("數學", hero.nextCourse?.courseName)
        assertEquals("第 2 節", hero.nextCourse?.courseLabel)
        assertEquals("202", hero.nextCourse?.classroom)
        assertEquals("李老師", hero.nextCourse?.teacherName)
        assertEquals(LocalDateTime.parse("2026-08-24T09:10"), hero.nextCourse?.startsAt)
        assertEquals(LocalDateTime.parse("2026-08-24T10:00"), hero.nextCourse?.endsAt)
    }

    @Test
    fun heroTransitionsFromBeforeClassThroughBreakAndDayEndWithoutDuplicatingUpcomingCourse() {
        val report = weekReport()
        val before = scheduleOverviewHero(report, monday.withHour(7))!!
        assertEquals("國文", before.courseName)
        assertEquals(LocalDateTime.parse("2026-08-24T08:10"), before.startsAt)
        assertNull(before.nextCourse)
        assertNull(before.courseProgress)

        val breakTime = scheduleOverviewHero(report, monday.withHour(9).withMinute(0))!!
        assertEquals("數學", breakTime.courseName)
        assertEquals(LocalDateTime.parse("2026-08-24T09:10"), breakTime.startsAt)
        assertNull(breakTime.nextCourse)
        assertNull(breakTime.courseProgress)

        val lastClass = scheduleOverviewHero(report, monday.withHour(9).withMinute(10))!!
        assertEquals("數學", lastClass.courseName)
        assertEquals(0f, lastClass.courseProgress!!, 0f)
        assertNull(lastClass.nextCourse)

        val dayEnd = scheduleOverviewHero(report, monday.withHour(10).withMinute(0))!!
        assertEquals("明天", dayEnd.headline)
        assertEquals("英文", dayEnd.courseName)
        assertNull(dayEnd.nextCourse)
    }

    @Test
    fun heroIncludesOnlyChangesForItsDisplayedDateAndDescribesActualChangedFields() {
        val report = weekReport(withChange = true)
        val hero = scheduleOverviewHero(report, monday)!!
        assertEquals(listOf("數學 · 教室 202 → 305"), hero.scheduleChanges.map { it.supportingText })
        assertEquals(OverviewDestination.Schedule, hero.scheduleChanges.single().destination)
        assertTrue(scheduleOverviewHero(report, monday.withHour(17))!!.scheduleChanges.isEmpty())
        assertTrue(scheduleOverviewHero(report.copy(changes = emptyList()), monday)!!.scheduleChanges.isEmpty())

        val changedTeacher = ScheduleChange(
            ScheduleChangeType.MODIFIED, 1, 2,
            semesterItem = ScheduleItem(1, 2, "數學", "李老師", "202"),
            weekItem = ScheduleItem(1, 2, "英文", "陳老師", "202"),
        )
        assertEquals("數學 → 英文 · 教師 李老師 → 陳老師",
            scheduleOverviewHero(report.copy(changes = listOf(changedTeacher)), monday)!!
                .scheduleChanges.single().supportingText)
    }

    @Test
    fun overviewUsesLocalSubjectOverrides() {
        val report = weekReport().copy(
            subjectOverrides = listOf(
                ScheduleSubjectOverride(
                    originalSubjectName = "國文",
                    customSubjectName = "國語文",
                    customTeacherName = "自訂教師",
                    customClassroom = "自訂教室",
                ),
            ),
        )

        val hero = scheduleOverviewHero(report, monday)!!

        assertEquals("國語文", hero.courseName)
        assertEquals("自訂教室 · 自訂教師", hero.supportingText)
        assertEquals("自訂教室", hero.classroom)
        assertEquals("自訂教師", hero.teacherName)
    }

    @Test
    fun heroUsesNextSchoolDayFirstCourseAndTotalCountAfterClasses() {
        val hero = scheduleOverviewHero(weekReport(), monday.withHour(17))!!

        assertEquals("明天", hero.headline)
        assertEquals("第 1 節", hero.courseLabel)
        assertEquals("英文", hero.courseName)
        assertEquals(25, hero.date.dayOfMonth)
        assertEquals(LocalDateTime.parse("2026-08-25T08:10"), hero.startsAt)
        assertEquals(LocalDateTime.parse("2026-08-25T09:00"), hero.endsAt)
    }

    @Test
    fun nextSchoolDayUsesActualFirstPeriodAndMissingPeriodTimeStaysAbsent() {
        val report = weekReport().copy(items = listOf(ScheduleItem(2, 3, "數學")))
        val hero = scheduleOverviewHero(report, monday)!!
        assertEquals("第 3 節", hero.courseLabel)
        assertEquals(LocalDateTime.parse("2026-08-25T10:10"), hero.startsAt)
        assertEquals(LocalDateTime.parse("2026-08-25T11:00"), hero.endsAt)
        assertTrue(scheduleOverviewItems(report, monday).single().supportingText.startsWith("第 3 節"))
        val unknown = scheduleOverviewHero(report.copy(items = listOf(ScheduleItem(2, 99, "活動"))), monday)!!
        assertNull(unknown.startsAt)
        assertNull(unknown.endsAt)
        assertNull(scheduleOverviewHero(report.copy(items = emptyList()), monday))
    }

    @Test
    fun courseProgressTracksPeriodAndDisappearsAtClassEnd() {
        val report = weekReport()
        assertEquals(0f, scheduleOverviewHero(report, monday.withMinute(10))!!.courseProgress!!, 0.001f)
        assertEquals(0.4f, scheduleOverviewHero(report, monday)!!.courseProgress!!, 0.001f)
        assertEquals(0.41f, scheduleOverviewHero(report, monday.withSecond(30))!!.courseProgress!!, 0.001f)
        assertEquals(0.5f, scheduleOverviewHero(report, monday.withMinute(35))!!.courseProgress!!, 0.001f)
        assertNull(scheduleOverviewHero(report, monday.withHour(9).withMinute(0))!!.courseProgress)
        assertNull(scheduleOverviewHero(report, monday.withHour(17))!!.courseProgress)
    }

    @Test
    fun overviewClockTicksOnMinuteBoundariesIncludingClassTransitions() {
        assertEquals(60_000L, overviewClockDelayMillis(monday))
        assertEquals(29_500L, overviewClockDelayMillis(monday.withSecond(30).withNano(500_000_000)))
        assertEquals(1L, overviewClockDelayMillis(monday.withHour(8).withMinute(9).withSecond(59).withNano(999_999_999)))
    }

    @Test
    fun overviewClockPreservesSecondBearingCountdownAndEventBoundaries() {
        val deadline = monday.plusMinutes(2).plusSeconds(20)
        assertEquals(60_000L, overviewClockDelayMillis(monday, listOf(deadline)))
        assertEquals(20_001L, overviewClockDelayMillis(monday, listOf(deadline), listOf(deadline)))
        assertEquals(1L, overviewClockDelayMillis(monday.plusSeconds(20), listOf(deadline), listOf(deadline)))
        assertEquals(1_000L, overviewClockDelayMillis(deadline.minusSeconds(1), listOf(deadline)))
        assertEquals(40_000L, overviewClockDelayMillis(deadline, listOf(deadline)))
        assertEquals(5_000L, overviewClockDelayMillis(monday, listOf(deadline, monday.plusSeconds(5))))
    }

    @Test
    fun nextSchoolDayUsesRelativeDatesAcrossWeekAndYearBoundaries() {
        val report = weekReport().copy(scope = ScheduleScope.SEMESTER)
        for ((now, expected) in listOf(
            LocalDateTime.parse("2026-08-29T17:00") to "後天",
            LocalDateTime.parse("2026-08-28T17:00") to "3 天後",
            LocalDateTime.parse("2026-12-31T17:00") to "4 天後",
        )) {
            assertEquals(expected, scheduleOverviewHero(report, now)!!.headline)
            assertTrue(scheduleOverviewItems(report, now).single().title.startsWith(expected))
        }
    }

    @Test
    fun announcementOverviewIncludesPinnedItemsOnly() {
        val page = SchoolAnnouncementPage(
            announcements = listOf(
                announcement("pinned", pinned = true),
                announcement("normal", pinned = false),
            ),
            pageIndex = 0,
            totalPages = 1,
            fetchedAt = Instant.parse("2026-08-24T00:00:00Z"),
        )

        val items = announcementOverviewItems(page)

        assertEquals(listOf("置頂公告"), items.map(OverviewItem::label))
        assertTrue(items.single().title.contains("pinned"))
        assertEquals(monday.toLocalDate(), items.single().displayDate)
    }

    @Test
    fun multiDayCalendarEventUsesOngoingRelativeTimeInsteadOfOldStartDate() {
        val snapshot = SchoolCalendarSnapshot(
            feed = SchoolCalendarFeed(
                events = listOf(
                    SchoolCalendarEvent(
                        id = "ongoing",
                        title = "圖書館志工招募",
                        start = monday.minusDays(6).toLocalDate().atStartOfDay(),
                        endExclusive = monday.plusDays(1).toLocalDate().atStartOfDay(),
                        isAllDay = true,
                    ),
                ),
            ),
            fetchedAt = Instant.parse("2026-08-24T00:00:00Z"),
        )

        val item = calendarOverviewItems(snapshot, monday).single()

        assertEquals("進行中", item.label)
        assertEquals(monday.toLocalDate(), item.eventTime?.toLocalDate())
        assertEquals(monday.toLocalDate(), item.displayDate)
        assertEquals("進行中", item.supportingText)
    }

    @Test
    fun gradeOverviewUsesExistingReminderChangeSetWithoutPolling() {
        val state = GradeReminderState(
            latestChangeSet = GradeChangeSet(
                studentNo = "student",
                yearValue = "114_2",
                examValue = "E1",
                examName = "第一次段考",
                checkedAtMillis = 1L,
                changes = listOf(
                    GradeChange(
                        targetName = "國文",
                        subjectName = "國文",
                        field = GradeChangeField.SUBJECT_SCORE,
                        oldValue = "80",
                        newValue = "90",
                    ),
                ),
            ),
        )

        val item = gradeOverviewItems(state).single()

        assertEquals(OverviewPriority.P2, item.priority)
        assertEquals(OverviewDestination.GradeExam("114_2", "E1"), item.destination)
    }

    @Test
    fun currentWeekUsesSemanticBoundaryAndSemesterUsesAge() {
        val currentWeek = weekReport()
        val nowMillis = monday.atZone(ZoneId.of("Asia/Taipei")).toInstant().toEpochMilli()
        val semester = currentWeek.copy(
            scope = ScheduleScope.SEMESTER,
            weekStartDate = null,
            weekEndDate = null,
        )

        assertTrue(scheduleNeedsRefresh(currentWeek, null, monday.atZone(SCHOOL_ZONE).toInstant()))
        assertFalse(scheduleNeedsRefresh(currentWeek, nowMillis, monday.atZone(SCHOOL_ZONE).toInstant()))
        assertFalse(scheduleNeedsRefresh(semester, nowMillis, monday.atZone(SCHOOL_ZONE).toInstant()))
        assertTrue(scheduleNeedsRefresh(semester, nowMillis - 7 * 60 * 60 * 1_000L, monday.atZone(SCHOOL_ZONE).toInstant()))
        assertTrue(scheduleNeedsRefresh(currentWeek, nowMillis, monday.plusDays(7).atZone(SCHOOL_ZONE).toInstant()))
    }

    @Test
    fun currentWeekRefreshStartsAtTheLastClassEndOnFriday() {
        val report = ScheduleReport(
            yearTermValue = "114_2",
            classNo = "230",
            scope = ScheduleScope.CURRENT_WEEK,
            weekStartDate = "2026-08-30",
            weekEndDate = "2026-09-05",
            items = listOf(ScheduleItem(dayOfWeek = 5, period = 8, subjectName = "國文")),
        )

        val end = LocalDateTime.parse("2026-09-04T16:55")
        val fetchedAt = end.minusHours(1).atZone(SCHOOL_ZONE).toInstant().toEpochMilli()
        assertEquals(1_000L, scheduleRefreshDelayMillis(report, end.minusSeconds(1)))
        assertFalse(scheduleNeedsRefresh(report, fetchedAt, end.minusSeconds(1).atZone(SCHOOL_ZONE).toInstant()))
        assertEquals(0L, scheduleRefreshDelayMillis(report, end))
        assertTrue(scheduleNeedsRefresh(report, fetchedAt, end.atZone(SCHOOL_ZONE).toInstant()))
    }

    @Test
    fun preloadedWeekConfirmsAtWeekStartThenWaitsUntilLastClassEnds() {
        val report = ScheduleReport("115_1", "230", ScheduleScope.CURRENT_WEEK,
            weekStartDate = "2026-11-16", weekEndDate = "2026-11-22",
            items = listOf(ScheduleItem(5, 8, "Math")))
        val before = LocalDateTime.parse("2026-11-15T23:59:59")
        val start = before.plusSeconds(1)
        val old = before.atZone(SCHOOL_ZONE).toInstant().toEpochMilli()
        val confirmed = start.atZone(SCHOOL_ZONE).toInstant().toEpochMilli()
        assertEquals(1000L, scheduleRefreshDelayMillis(report, before))
        assertFalse(scheduleNeedsRefresh(report, old, before.atZone(SCHOOL_ZONE).toInstant()))
        assertTrue(scheduleNeedsRefresh(report, old, start.atZone(SCHOOL_ZONE).toInstant()))
        assertTrue(scheduleNeedsRefresh(report, null, start.atZone(SCHOOL_ZONE).toInstant()))
        assertFalse(scheduleNeedsRefresh(report, confirmed, start.atZone(SCHOOL_ZONE).toInstant()))
        val rollover = LocalDateTime.parse("2026-11-20T16:55")
        assertEquals(java.time.Duration.between(start, rollover).toMillis(), scheduleRefreshDelayMillis(report, start))
        assertTrue(scheduleNeedsRefresh(report, confirmed, rollover.atZone(SCHOOL_ZONE).toInstant()))
    }

    @Test
    fun nextWeekReportPreparedOnFridayIsNotRefetchedAsThePreviousWeek() {
        val friday = LocalDateTime.parse("2026-09-04T17:00")
        val report = ScheduleReport(
            yearTermValue = "114_2",
            classNo = "230",
            scope = ScheduleScope.CURRENT_WEEK,
            weekStartDate = "2026-09-06",
            weekEndDate = "2026-09-12",
            items = listOf(ScheduleItem(dayOfWeek = 1, period = 1, subjectName = "國文")),
        )

        assertFalse(scheduleNeedsRefresh(report, null, friday.atZone(SCHOOL_ZONE).toInstant()))
        assertEquals("國文", scheduleOverviewHero(report, friday)?.courseName)
    }

    @Test
    fun missingScheduleCacheProducesOneActionableStatusInsteadOfFalseCalmState() {
        val item = scheduleSetupOverviewItem()

        assertEquals(OverviewItemKind.ScheduleSetup, item.kind)
        assertEquals(OverviewDestination.Schedule, item.destination)
        assertTrue(item.title.contains("尚未有可用的課表"))
    }

    @Test
    fun changesFollowHeroDateIncludingPreparedNextWeekAndExpiredReports() {
        val friday = LocalDateTime.parse("2026-09-18T17:00")
        val report = weekReport().copy(
            weekStartDate = "2026-09-20",
            weekEndDate = "2026-09-26",
            changes = listOf(1, 5).map { day ->
                ScheduleChange(ScheduleChangeType.MODIFIED, day, 1,
                    weekItem = ScheduleItem(day, 1, "異動$day"))
            },
        )
        val changes = scheduleOverviewItems(report, friday).filter { it.kind == OverviewItemKind.ScheduleChange }
        assertEquals(listOf("異動1"), changes.map { it.supportingText })
        assertTrue(changes.single().id.contains("2026-09-21"))
        assertTrue(scheduleOverviewItems(report, friday.plusWeeks(2)).none { it.kind == OverviewItemKind.ScheduleChange })
        val nextDay = scheduleOverviewItems(weekReport(withChange = true), monday.withHour(17))
        assertTrue(nextDay.none { it.kind == OverviewItemKind.ScheduleChange })
    }

    @Test fun cancelledOnlyDayKeepsRemovalAlertsEvenWhenHeroIsAbsentOrPointsToTomorrow() {
        val report = weekReport().copy(items = emptyList(), changes = listOf(
            ScheduleChange(ScheduleChangeType.REMOVED, 1, 1, semesterItem = ScheduleItem(1, 1, "國文")),
        ))
        val beforeClass = monday.withHour(7)
        assertEquals(listOf("今日第一節停課"), scheduleOverviewItems(report, beforeClass).map { it.title })
        val withTomorrow = report.copy(items = listOf(ScheduleItem(2, 1, "英文")))
        assertEquals(listOf("今日第一節停課"), scheduleOverviewItems(withTomorrow, beforeClass)
            .filter { it.kind == OverviewItemKind.ScheduleChange }.map { it.title })
        assertTrue(scheduleOverviewItems(report, beforeClass.plusWeeks(1)).isEmpty())
        assertTrue(scheduleOverviewItems(report, beforeClass.withHour(17)).isEmpty())
    }
    private fun weekReport(withChange: Boolean = false) = ScheduleReport(
        yearTermValue = "114_2",
        classNo = "230",
        scope = ScheduleScope.CURRENT_WEEK,
        weekStartDate = "2026-08-24",
        weekEndDate = "2026-08-30",
        items = listOf(
            ScheduleItem(1, 1, "國文", "王老師", "201"),
            ScheduleItem(1, 2, "數學", "李老師", "202"),
            ScheduleItem(2, 1, "英文", "陳老師", "203"),
        ),
        changes = if (withChange) {
            listOf(
                ScheduleChange(
                    type = ScheduleChangeType.MODIFIED,
                    dayOfWeek = 1,
                    period = 2,
                    semesterItem = ScheduleItem(1, 2, "數學", "李老師", "202"),
                    weekItem = ScheduleItem(1, 2, "數學", "李老師", "305"),
                ),
            )
        } else {
            emptyList()
        },
    )

    private fun announcement(id: String, pinned: Boolean) = SchoolAnnouncement(
        id = id,
        title = "公告 $id",
        date = "2026-08-24",
        category = "行政",
        unit = "教務處",
        issuer = "",
        isPinned = pinned,
        contentType = "html",
    )
}
