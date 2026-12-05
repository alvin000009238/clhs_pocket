package com.clhs.score.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoldPostureTest {
    @Test
    fun contentOffsetByNavigationRailIsCentredOnTheFold() {
        // Inner display 2076px with the rail taking the first 200px; the fold is at 1038px.
        val inset = foldCenteringInset(left = 200f, right = 2076f, hingeX = 1038f, minPane = 600f)!!
        assertEquals(0f, inset.left)
        assertEquals(200f, inset.right)
        assertEquals(1038f, (200f + inset.left + 2076f - inset.right) / 2)
    }

    @Test
    fun contentAlreadyCentredOnTheFoldKeepsItsWidth() {
        assertEquals(FoldInset(0f, 0f), foldCenteringInset(0f, 2000f, 1000f, 600f))
    }

    @Test
    fun foldOutsideContentOrLeavingANarrowHalfIsIgnored() {
        assertNull(foldCenteringInset(left = 1100f, right = 2000f, hingeX = 1000f, minPane = 100f))
        assertNull(foldCenteringInset(left = 0f, right = 2000f, hingeX = 300f, minPane = 600f))
    }
}
