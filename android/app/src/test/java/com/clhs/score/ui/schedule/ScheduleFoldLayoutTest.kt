package com.clhs.score.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleFoldLayoutTest {
    @Test
    fun foldLandsInTheGapBetweenTuesdayAndWednesday() {
        val widths = scheduleFoldDayWidths(width = 1000f, timeWidth = 40f, gap = 4f, days = 5, splitX = 500f)!!.widths
        // Time column, gap, Monday, gap, Tuesday, then the gap centred on the fold.
        assertEquals(500f, 40f + 4f + widths[0] + 4f + widths[1] + 2f, 0.01f)
        assertEquals(1000f, 40f + widths.sum() + 4f * 5, 0.01f)
    }

    @Test
    fun occludingHingeGetsAWiderGapCentredOnIt() {
        val columns = scheduleFoldDayWidths(width = 1000f, timeWidth = 40f, gap = 4f, days = 5, splitX = 500f, foldGap = 16f)!!
        val leftEdge = 40f + 4f + columns.widths.take(columns.boundary).sum() + 4f * (columns.boundary - 1)
        assertEquals(492f, leftEdge, 0.01f)
        assertEquals(1000f, leftEdge + 16f + columns.widths.drop(columns.boundary).sum() + 4f * (4 - columns.boundary), 0.01f)
    }

    @Test
    fun foldTooFarFromAnyDayBoundaryKeepsEqualColumns() {
        assertNull(scheduleFoldDayWidths(width = 1000f, timeWidth = 40f, gap = 4f, days = 5, splitX = 60f))
        assertNull(scheduleFoldDayWidths(width = 1000f, timeWidth = 40f, gap = 4f, days = 1, splitX = 500f))
    }
}
