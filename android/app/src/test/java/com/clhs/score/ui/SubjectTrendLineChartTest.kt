package com.clhs.score.ui

import androidx.compose.ui.geometry.Offset
import com.clhs.score.viewmodel.TrendMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubjectTrendLineChartTest {
    @Test
    fun rotatedExamLabelKeepsBothEndsInTheSameHitArea() {
        val pivot = Offset(100f, 100f)
        val leftEnd = Offset(50f, 142f)
        val rightEnd = Offset(110f, 105f)

        assertTrue(examLabelContains(leftEnd, pivot, width = 80, height = 16, index = 1))
        assertTrue(examLabelContains(rightEnd, pivot, width = 80, height = 16, index = 1))
        assertFalse(examLabelContains(leftEnd, Offset(24f, 100f), width = 80, height = 16, index = 0))
        assertFalse(examLabelContains(Offset(100f, 92f), pivot, width = 80, height = 16, index = 1))
    }

    @Test
    fun chartDescriptionIncludesEveryAvailableExamPoint() {
        assertEquals(
            "3 次考試的成績趨勢。第一次段考，數學 70.0 分；第二次段考，數學 80.0 分；期末考，數學 90.0 分",
            buildSubjectTrendChartDescription(
                exams = listOf(
                    "114-1" to "第一次段考",
                    "114-1" to "第二次段考",
                    "114-1" to "期末考",
                ),
                subjectPoints = mapOf("數學" to listOf(70.0, 80.0, 90.0)),
            ),
        )
    }
    @Test
    fun chartDescriptionUsesPercentilesAndZScoresWithoutScoreUnits() {
        val exams = listOf("114-1" to "期末考")
        assertTrue(buildSubjectTrendChartDescription(exams, mapOf("數學" to listOf(25.0)), TrendMetric.CLASS_PERCENTILE)
            .endsWith("數學 前 25%"))
        assertTrue(buildSubjectTrendChartDescription(exams, mapOf("數學" to listOf(1.25)), TrendMetric.Z_SCORE)
            .endsWith("數學 +1.25"))
    }

}
