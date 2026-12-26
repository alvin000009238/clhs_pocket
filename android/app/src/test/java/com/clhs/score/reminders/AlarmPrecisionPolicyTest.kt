package com.clhs.score.reminders

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmPrecisionPolicyTest {
    @Test
    fun api29OptInUsesExactBoundaryWithoutSpecialAccess() {
        assertEquals(
            CourseAlarmPrecision.EXACT,
            selectCourseAlarmPrecision(true, false, CourseAlarmPurpose.BOUNDARY, 29),
        )
    }

    @Test
    fun api31OptInAndGrantUsesExactBoundary() {
        assertEquals(
            CourseAlarmPrecision.EXACT,
            selectCourseAlarmPrecision(true, true, CourseAlarmPurpose.BOUNDARY, 31),
        )
    }

    @Test
    fun api31DeniedAccessFallsBackToInexact() {
        assertEquals(
            CourseAlarmPrecision.INEXACT,
            selectCourseAlarmPrecision(true, false, CourseAlarmPurpose.BOUNDARY, 31),
        )
    }

    @Test
    fun systemGrantDoesNotOverrideAppOptOut() {
        assertEquals(
            CourseAlarmPrecision.INEXACT,
            selectCourseAlarmPrecision(false, true, CourseAlarmPurpose.BOUNDARY, 35),
        )
    }

    @Test
    fun recoveryAlwaysRemainsInexactEvenWhenExactIsEnabled() {
        assertEquals(
            CourseAlarmPrecision.INEXACT,
            selectCourseAlarmPrecision(true, true, CourseAlarmPurpose.RECOVERY, 35),
        )
    }

    @Test
    fun batteryOptimizationStatusReflectsExemption() {
        assertEquals("仍受最佳化限制", batteryOptimizationStatus(false))
        assertEquals("已排除", batteryOptimizationStatus(true))
    }
}
