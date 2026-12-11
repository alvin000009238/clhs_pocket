package com.clhs.score.shared.app

import com.clhs.score.domain.overview.OverviewLayoutEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PocketDashboardTabletTest {
    private val clock = PocketClock(2026, 11, 18, 3, 635)

    /** On phone-width grids iOS renders exactly the placements Android's layout engine produces. */
    @Test
    fun widgetsUseTheSharedPackingOnPhoneGrids() {
        val layout = PocketDashboard.defaultLayout()
        val instances = PocketDashboard.instances(layout).filter { it.enabled && it.type != "alerts" }
        for (columns in listOf(2, 4)) {
            val expected = OverviewLayoutEngine.pack(instances, columns).associate { it.id to listOf(it.column, it.row, it.columns, it.rows) }
            val actual = PocketDashboard.widgets(layout, columns, clock, signedIn = true, unreadIds = emptySet(), bookmarkedIds = emptySet())
                .associate { it.id to listOf(it.column, it.row, it.columns, it.rows) }
            assertEquals(expected, actual, "columns=$columns")
        }
    }

    /** Live mode before the calendar has loaded has no upcoming events; adding a countdown must still work. */
    @Test
    fun addingACountdownWithoutUpcomingEventsCreatesACustomCountdown() {
        PocketData.useLive()
        try {
            val base = PocketDashboard.defaultLayout()
            val added = PocketDashboard.add(base, "countdown", clock)
            val before = PocketDashboard.instances(base).map { it.id }.toSet()
            val widget = PocketDashboard.instances(added).single { it.id !in before }
            assertEquals("countdown", widget.type)
            assertTrue(widget.config() is com.clhs.score.domain.overview.OverviewWidgetConfig.CustomCountdown)
            PocketDashboard.widgets(added, 4, clock, signedIn = false, unreadIds = emptySet(), bookmarkedIds = emptySet())
        } finally {
            PocketData.useDemo()
        }
    }

    /** iPad, portrait and landscape, signed in and guest: the grid has no holes and nothing overlaps. */
    @Test
    fun wideGridsHaveNoHoles() {
        val layout = PocketDashboard.defaultLayout()
        for (columns in listOf(6, 8)) for (signedIn in listOf(true, false)) {
            val case = "columns=$columns signedIn=$signedIn"
            val widgets = PocketDashboard.widgets(layout, columns, clock, signedIn = signedIn, unreadIds = emptySet(), bookmarkedIds = emptySet())
            val cells = widgets.flatMap { w -> (w.row until w.row + w.rows).flatMap { y -> (w.column until w.column + w.columns).map { x -> x to y } } }
            assertEquals(cells.size, cells.toSet().size, "overlap, $case")
            val rows = widgets.maxOf { it.row + it.rows }
            val all = (0 until rows).flatMap { y -> (0 until columns).map { x -> x to y } }.toSet()
            assertEquals(all, cells.toSet(), "holes, $case")
            val lists = widgets.filter { it.type in setOf("alerts", "calendar", "announcements") }
            assertTrue(lists.all { it.columns == columns || it.columns == columns / 2 }, "list widths, $case")
            assertTrue(lists.any { it.columns == columns / 2 }, "two lists side by side, $case")
            // Lists that share a row are equally tall, so neither is stretched around the other.
            for (group in lists.groupBy { it.row }.values) assertEquals(1, group.map { it.rows }.toSet().size, "paired heights, $case")
        }
    }

    private fun wide(layout: String, columns: Int, signedIn: Boolean) =
        PocketDashboard.widgets(layout, columns, clock, signedIn = signedIn, unreadIds = emptySet(), bookmarkedIds = emptySet())

    /** A list set to its one-row size shows one item on iPad too, whatever the row around it does. */
    @Test
    fun listItemCountFollowsItsOwnSizeNotThePlacement() {
        val base = PocketDashboard.defaultLayout()
        val id = PocketDashboard.instances(base).first { it.type == "announcements" }.id
        val layout = PocketDashboard.resize(base, id, 4, 1)
        for (columns in listOf(4, 6, 8)) for (signedIn in listOf(true, false)) {
            val widget = wide(layout, columns, signedIn).first { it.id == id }
            assertEquals(1, widget.announcements.size, "columns=$columns signedIn=$signedIn")
            assertEquals(1, widget.rows, "a list is never taller than its own size, columns=$columns signedIn=$signedIn")
        }
    }

    /** Reading the grid top to bottom never meets a widget before one that precedes it in the edit order. */
    /** Hiding this week's change in a slot must not hide next week's change in the same slot. */
    @Test
    fun scheduleChangeAlertIdsIncludeTheDate() {
        fun ids(at: PocketClock) = PocketDashboard.alerts(at, signedIn = true)
            .filter { it.destination == PocketAlertRow.SCHEDULE }.map { it.id }
        val thisWeek = ids(clock)
        assertTrue(thisWeek.isNotEmpty())
        assertTrue(ids(clock.copy(day = clock.day + 7)).none { it in thisWeek })
    }

    /** A school week listed from Sunday: the same change keeps its id from Sunday to Monday. */
    @Test
    fun scheduleChangeAlertIdsFollowTheLessonDateInASundayWeek() {
        val sunday = PocketClock(2026, 11, 22, 7, 600)
        val monday = PocketClock(2026, 11, 23, 1, 600)
        val week = com.clhs.score.data.FakeScheduleData.report(
            "115_1", "230", com.clhs.score.data.ScheduleScope.CURRENT_WEEK, monday.date(),
        ).copy(weekStartDate = "2026-11-22", weekEndDate = "2026-11-28")
        PocketData.useLive()
        try {
            PocketLive.clearAll()
            PocketLive.putSchedule("", week)
            fun alerts(at: PocketClock) = PocketDashboard.alerts(at, signedIn = true)
                .filter { it.destination == PocketAlertRow.SCHEDULE }
            val onSunday = alerts(sunday)
            assertTrue(onSunday.isNotEmpty())
            assertEquals(onSunday.map { it.id }, alerts(monday).map { it.id })
            assertTrue(onSunday.all { it.date in setOf("2026-11-23", "2026-11-24", "2026-11-25", "2026-11-26", "2026-11-27") })
        } finally {
            PocketLive.clearAll()
            PocketData.useDemo()
        }
    }

    /** The alert panel floats above the grid, so a move position never counts its stored widget. */
    @Test
    fun movesCountOnlyTheGridNotTheAlertPanel() {
        // Android's default layout no longer includes the alert widget; add it so the panel is present.
        val layout = PocketDashboard.add(PocketDashboard.defaultLayout(), "alerts", clock)
        assertTrue(PocketDashboard.instances(layout).any { it.enabled && it.type == "alerts" })
        fun shown(value: String) = PocketDashboard.widgets(value, 4, clock, signedIn = true, unreadIds = emptySet(), bookmarkedIds = emptySet())
            .map { it.id }
        val visible = shown(layout)
        for (index in visible.indices) {
            assertEquals(visible.last(), shown(PocketDashboard.move(layout, visible.last(), index))[index], "index $index")
        }
    }

    @Test
    fun aSwitchedOffSingleWidgetCanBeAddedBackAndDoesNotShiftMoves() {
        run {
            val all = PocketDashboard.instances(PocketDashboard.defaultLayout())
            val off = all.first { com.clhs.score.domain.overview.OverviewWidgetDefinitions[it.type]?.multiple == false }
            // As imported from Android: the widget is stored but switched off.
            val layout = PocketDashboard.layout(all.map { if (it.id == off.id) it.copy(enabled = false) else it })
            fun shown(value: String) = PocketDashboard.instances(value).filter { it.enabled && it.type != "alerts" }.map { it.id }

            assertTrue(PocketDashboard.widgetTypes(layout).first { it.type == off.type }.canAdd)
            val added = PocketDashboard.instances(PocketDashboard.add(layout, off.type, clock))
            assertEquals(1, added.count { it.type == off.type })
            assertTrue(added.last().type == off.type && added.last().enabled)

            // Positions count what is on screen, wherever the hidden widget sits in the stored list.
            val visible = shown(layout)
            for (index in visible.indices) {
                val moved = shown(PocketDashboard.move(layout, visible.last(), index))
                assertEquals(visible.last(), moved[index], "index $index")
                assertEquals(visible.dropLast(1), moved - visible.last())
            }
        }
    }

    @Test
    fun wideGridsKeepTheEditOrderTopToBottom() {
        val base = PocketDashboard.defaultLayout()
        val weather = PocketDashboard.instances(base).first { it.type == "weather" }.id
        val count = PocketDashboard.instances(base).count { it.enabled }
        for (index in 0 until count) {
            val layout = PocketDashboard.move(base, weather, index)
            for (columns in listOf(6, 8)) for (signedIn in listOf(true, false)) {
                val case = "weather at $index, columns=$columns signedIn=$signedIn"
                val widgets = wide(layout, columns, signedIn)
                widgets.zipWithNext { a, b -> assertTrue(b.row >= a.row, "${b.type} is above ${a.type}; $case") }
                val cells = widgets.flatMap { w -> (w.row until w.row + w.rows).flatMap { y -> (w.column until w.column + w.columns).map { x -> x to y } } }
                val all = (0 until widgets.maxOf { it.row + it.rows }).flatMap { y -> (0 until columns).map { x -> x to y } }
                assertEquals(all.toSet(), cells.toSet(), "holes; $case")
                assertEquals(cells.size, cells.toSet().size, "overlap; $case")
            }
        }
    }
}
