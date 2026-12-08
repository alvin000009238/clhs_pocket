package com.clhs.score.shared.app

import com.clhs.score.shared.time.at
import com.clhs.score.shared.time.localTimeOf
import com.clhs.score.shared.time.shiftDays
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PocketCampusStoreTest {
    private val clock = PocketClock(2026, 11, 18, 3, 10 * 60 + 35)

    private fun list(
        category: String = "全部", query: String = "",
        filter: PocketAnnouncementFilter = PocketAnnouncementFilter.ALL,
        unread: Set<String> = PocketCampusStore.defaultUnreadIds(), bookmarks: Set<String> = emptySet(),
    ) = PocketCampusStore.announcements(clock, category, query, filter, unread, bookmarks)

    @Test
    fun aBookmarkThatLeftTheFirstPageIsStillListedAndIsNeverPartOfTheFeed() {
        val old = com.clhs.score.data.SchoolAnnouncement("old-1", "舊公告", "2026-09-01", "一般", "教務處", "", false, "")
        PocketData.useLive()
        try {
            PocketLive.putAnnouncements(DemoCampus.demoAnnouncements(clock))
            PocketLive.savedAnnouncements = listOf(old)
            val saved = list(filter = PocketAnnouncementFilter.BOOKMARKED, bookmarks = setOf("old-1"))
            assertEquals(listOf("old-1"), saved.map { it.id })
            assertTrue(saved.single().isBookmarked)
            assertEquals("9/1", saved.single().shortDateText, "ISO dates are shortened too")
            // No longer bookmarked: the kept copy is not shown.
            assertEquals(emptyList(), list(filter = PocketAnnouncementFilter.BOOKMARKED))
            // Old items never join the list the reminder check compares against.
            assertTrue(list().none { it.id == "old-1" })
            assertTrue(DemoCampus.sharedAnnouncements(clock).none { it.id == "old-1" })
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun aLoadedDetailOpenedFromTheBookmarksSurvivesRemovingTheBookmark() {
        val old = com.clhs.score.data.SchoolAnnouncement("old-1", "舊公告", "2026-09-01", "一般", "教務處", "", false, "")
        PocketData.useLive()
        try {
            PocketLive.putAnnouncements(DemoCampus.demoAnnouncements(clock))
            PocketLive.savedAnnouncements = listOf(old)
            PocketLive.putAnnouncementDetail(
                com.clhs.score.data.SchoolAnnouncementDetail(
                    "old-1", "舊公告", "2026-09-01", "一般", "教務處", "", "<p>內文</p>", emptyList(), emptyList(),
                    "https://www.clhs.tyc.edu.tw/a",
                ),
            )
            assertEquals("舊公告", PocketCampusStore.announcementDetail(clock, "old-1")?.title)
            // Unbookmarking drops the kept copy; the loaded page keeps its content.
            PocketLive.savedAnnouncements = emptyList()
            val detail = PocketCampusStore.announcementDetail(clock, "old-1")
            assertEquals(listOf("內文"), detail?.paragraphs)
            assertFalse(detail!!.isPinned)
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun homeAnnouncementsIncludeABookmarkThatLeftTheLoadedPage() {
        val old = com.clhs.score.data.SchoolAnnouncement("old-1", "舊公告", "2026-09-01", "一般", "教務處", "", false, "")
        PocketData.useLive()
        try {
            PocketLive.putAnnouncements(DemoCampus.demoAnnouncements(clock))
            PocketLive.savedAnnouncements = listOf(old)
            val rows = DemoCampus.importantAnnouncements(
                clock,
                com.clhs.score.domain.overview.OverviewWidgetConfig.ListItems(
                    3, listOf(com.clhs.score.domain.overview.AnnouncementPriority.Bookmarked),
                ),
                unreadIds = emptySet(), bookmarkedIds = setOf("old-1"),
            )
            assertEquals(listOf("old-1"), rows.map { it.id })
            assertTrue(rows.single().isBookmarked)
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun homeEventsOnlyCoverTheNextFourteenDays() {
        val today = clock.date()
        fun event(id: String, days: Long) = com.clhs.score.data.SchoolCalendarEvent(
            id, id, today.shiftDays(days).at(localTimeOf(0, 0)), today.shiftDays(days + 1).at(localTimeOf(0, 0)), isAllDay = true,
        )
        PocketData.useLive()
        try {
            PocketLive.putEvents(listOf(event("day14", 14), event("day15", 15), event("far", 40)))
            assertEquals(listOf("day14"), DemoCampus.events(clock).map { it.id })
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    @Test
    fun homeAnnouncementsCarryTheirBookmark() {
        val id = DemoCampus.sharedAnnouncements(clock).last().id
        val rows = DemoCampus.importantAnnouncements(
            clock, com.clhs.score.domain.overview.OverviewWidgetConfig.ListItems(3), unreadIds = emptySet(), bookmarkedIds = setOf(id),
        )
        assertTrue(rows.first { it.id == id }.isBookmarked)
    }

    @Test
    fun announcementsFilterByCategorySearchAndState() {
        val all = list()
        val category = PocketCampusStore.categories(clock)[1]
        assertTrue(list(category = category).all { it.category == category })
        assertTrue(list(category = category).size < all.size)
        assertTrue(list(query = "運動會").all { "運動會" in it.title })
        assertEquals(emptyList(), list(query = "不存在的關鍵字"))
        assertTrue(list(filter = PocketAnnouncementFilter.UNREAD).all { it.isUnread })
        val saved = all.last().id
        assertEquals(listOf(saved), list(filter = PocketAnnouncementFilter.BOOKMARKED, bookmarks = setOf(saved)).map { it.id })
        assertEquals(all.sortedByDescending { it.isPinned }.map { it.isPinned }, all.map { it.isPinned })
    }

    @Test
    fun monthGridIsWholeWeeksStartingMondayAndMarksToday() {
        val month = PocketCampusStore.month(clock, 2026, 11)
        assertEquals(0, month.days.size % 7)
        assertEquals("26", month.days.first().dayText) // Monday 26 October 2026
        assertEquals(30, month.days.count { it.inMonth })
        assertEquals("18", month.days.single { it.isToday }.dayText)
        assertTrue(PocketCampusStore.eventsOn(clock, "2026-11-18").isNotEmpty())
        assertEquals(31, PocketCampusStore.month(clock, 2026, 12).days.count { it.inMonth })
    }

    @Test
    fun sameDayTimedEventsShowInTheMonthGridDayListAndAsToday() {
        // demo-e7 is today 18:30–20:30, demo-e8 is in four days 10:10–11:00.
        val month = PocketCampusStore.month(clock, 2026, 11)
        val today = month.days.single { it.isToday }
        val todays = PocketCampusStore.eventsOn(clock, today.key)
        assertTrue(todays.any { it.id == "demo-e7" }, "a timed event ending the same day is missing from its day")
        assertEquals(todays.size, today.eventCount)
        assertEquals(1, PocketCampusStore.eventsOn(clock, "2026-11-22").count { it.id == "demo-e8" })
        assertEquals(1, month.days.single { it.key == "2026-11-22" }.eventCount)
        assertTrue(PocketCampusStore.eventsOn(clock, "2026-11-23").none { it.id == "demo-e8" })
        assertEquals(1, month.events.count { it.id == "demo-e8" })

        val before = todays.single { it.id == "demo-e7" }
        assertEquals("11/18 週三 18:30–20:30 · 今天", before.subtitle)
        assertFalse(before.isOngoing)
        fun at(hour: Int, minute: Int) = PocketCampusStore.eventsOn(PocketClock(2026, 11, 18, 3, hour * 60 + minute), "2026-11-18")
            .single { it.id == "demo-e7" }
        assertTrue(at(18, 30).isOngoing)
        assertEquals("11/18 週三 18:30–20:30 · 進行中", at(20, 29).subtitle)
        assertEquals("11/18 週三 18:30–20:30 · 已結束", at(20, 30).subtitle)
        assertFalse(at(20, 30).isOngoing)
    }

    @Test
    fun allDayEventsEndingAtMidnightDoNotSpillIntoTheNextDay() {
        // demo-e2 is the all-day event three days from today.
        assertEquals(1, PocketCampusStore.eventsOn(clock, "2026-11-21").count { it.id == "demo-e2" })
        assertTrue(PocketCampusStore.eventsOn(clock, "2026-11-22").none { it.id == "demo-e2" })
        assertEquals("11/21 週六 · 3 天後", PocketCampusStore.eventsOn(clock, "2026-11-21").single { it.id == "demo-e2" }.subtitle)
    }

    @Test
    fun recordsSummariseTheSelectedSemester() {
        val attendance = PocketCampusStore.attendance(0)
        assertEquals(3, attendance.rows.size)
        assertTrue(PocketCampusStore.attendance(1).rows.isEmpty())
        val merits = PocketCampusStore.merits(0)
        assertTrue(merits.rows.single { it.category == "警告" }.note.isNotEmpty())
    }
}

class PocketScheduleStoreTest {
    private val clock = PocketClock(2026, 11, 18, 3, 10 * 60 + 35)

    private fun week(offset: Int = 0, overrides: String = "[]") =
        PocketScheduleStore.schedule(PocketScheduleScope.CURRENT_WEEK, clock, "", offset, overrides)

    @Test
    fun semesterTimetableHasNoToday() {
        assertTrue(week().days.any { it.isToday })
        assertTrue(PocketScheduleStore.schedule(PocketScheduleScope.SEMESTER, clock, "", 0, "[]").days.none { it.isToday })
    }

    @Test
    fun aLessonWithOnlyItsTeacherChangedCanBeRestored() {
        val subject = week().cells.first { it.subject.isNotEmpty() }.originalSubject
        val edited = PocketScheduleStore.overridesJson(listOf(
            com.clhs.score.data.ScheduleSubjectOverride(subject, customTeacherName = "代課老師"),
        ))
        val cells = week(overrides = edited).cells.filter { it.originalSubject == subject }
        assertTrue(cells.isNotEmpty() && cells.all { it.isOverridden && it.subject == subject })
    }

    @Test
    fun adjacentLessonsWithIdenticalCustomDetailsKeepTheirOwnOriginalSubjects() {
        val first = PocketScheduleStore.setOverride("[]", "國語文", "共同課名", "共同教師", "共同教室")
        val both = PocketScheduleStore.setOverride(first, "數學", "共同課名", "共同教師", "共同教室")
        val adjacent = week(overrides = both).cells.filter { it.dayOfWeek == 3 && it.period in 2..3 }
        assertEquals(listOf("國語文", "數學"), adjacent.map { it.originalSubject })
        assertTrue(adjacent.all { it.span == 1 && it.subject == "共同課名" && it.isOverridden })

        val restored = PocketScheduleStore.clearOverride(both, adjacent.last().originalSubject)
        assertEquals(listOf("國語文"), PocketScheduleStore.overrides(restored).map { it.original })
    }

    @Test
    fun overrideRenamesEveryLessonOfTheSubjectAndCanBeCleared() {
        val subject = week().cells.first { it.change == PocketCellChange.NONE }.subject
        val saved = PocketScheduleStore.setOverride("[]", subject, "自訂科目", "", "B101")
        val cells = week(overrides = saved).cells.filter { it.originalSubject == subject }
        assertTrue(cells.isNotEmpty() && cells.all { it.subject == "自訂科目" && it.classroom == "B101" && it.isOverridden })
        assertEquals(1, PocketScheduleStore.overrides(saved).size)
        assertEquals(emptyList(), PocketScheduleStore.overrides(PocketScheduleStore.clearOverride(saved, subject)))
        assertEquals(emptyList(), PocketScheduleStore.overrides(PocketScheduleStore.setOverride("[]", subject, subject, " ", "")))
    }

    @Test
    fun otherWeeksShiftDatesAndNeverShowACurrentLesson() {
        assertTrue(week().cells.any { it.status == PocketCellStatus.CURRENT })
        val next = week(offset = 1)
        assertEquals("11/23", next.days.first().dateText)
        assertTrue(next.cells.none { it.status != PocketCellStatus.NORMAL } && next.days.none { it.isToday })
    }

    @Test
    fun overLongOverridesAreClampedOnSaveAndDroppedOnReadInsteadOfThrowing() {
        val long = "課".repeat(200)
        val saved = PocketScheduleStore.setOverride("[]", "國語文", long, long, long)
        val entry = PocketScheduleStore.overrides(saved).single()
        assertEquals(PocketScheduleStore.maxOverrideLength(), entry.subject.length)
        assertEquals(PocketScheduleStore.maxOverrideLength(), entry.teacher.length)

        // A backup written elsewhere with an over-long value must not crash the schedule.
        val imported = """[{"originalSubjectName":"國語文","customSubjectName":"$long"},{"originalSubjectName":"數學","customSubjectName":"數甲"}]"""
        assertEquals(listOf("數學"), PocketScheduleStore.overrides(imported).map { it.original })
        PocketScheduleStore.schedule(PocketScheduleScope.CURRENT_WEEK, PocketClock(2026, 11, 18, 3, 635), "", 0, imported)
    }

    @Test
    fun personalHomeEventsFollowTheSchoolWindowLengthLimitAndCount() {
        fun entry(id: String, start: String, end: String, allDay: Boolean = true) =
            PocketCalendarEntry(id, id, start, end, allDay, null)
        val extra = listOf(
            entry("p-soon", "2026-11-18T16:00", "2026-11-18T18:00", allDay = false),
            entry("p-long", "2026-11-19T00:00", "2026-11-29T00:00"),
            entry("p-late", "2026-12-10T00:00", "2026-12-11T00:00"),
            entry("p-past", "2026-11-17T00:00", "2026-11-18T00:00"),
            entry("p-bad", "2026-11-19", "2026-11-20"),
        )
        val all = PocketCampusStore.homeEvents(clock, 20, 0, extra).map { it.id }
        assertTrue("p-soon" in all && "p-long" in all, all.toString())
        assertFalse("p-late" in all, "only events starting within 14 days are listed")
        assertFalse("p-past" in all, "an event that ended is not listed")
        assertFalse("p-bad" in all)
        assertFalse("p-long" in PocketCampusStore.homeEvents(clock, 20, 7, extra).map { it.id }, "隱藏長行程 applies too")
        assertEquals(1, PocketCampusStore.homeEvents(clock, 1, 0, extra).size)
    }
}
