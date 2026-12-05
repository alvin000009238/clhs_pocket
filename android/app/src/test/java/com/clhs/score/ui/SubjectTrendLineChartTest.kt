package com.clhs.score.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.clhs.score.data.FakeData
import com.clhs.score.viewmodel.TrendMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.util.Locale
import org.junit.After
import org.junit.Before
import org.junit.Test

class SubjectTrendLineChartTest {
    @Test
    fun pointDetailsUseTheSelectedSubjectAtTheSameExam() {
        val latest = FakeData.latestReport()
        val chart = buildMultiMetricChartData(
            reports = listOf(
                FakeData.previousReport(),
                latest.copy(subjects = latest.subjects.filterNot { it.subjectName == "英文" }),
            ),
            selectedSubjectKeys = setOf("國文", "英文", "數學A", "選修數學甲"),
            subjectColors = mapOf("國文" to Color.Blue),
            metric = TrendMetric.RAW_SCORE,
            showClassAverageOverlay = false,
            primaryColor = Color.Black,
        )
        val math = TrendPointSelection(seriesId = "數學", examIndex = 1)
        val chinese = requireNotNull(chart.pointDetail(math.copy(seriesId = "國文")))

        assertEquals(92.0, requireNotNull(chart.pointDetail(math)).value, 0.001)
        assertEquals("期末考", chinese.examName)
        assertEquals("國文", chinese.seriesLabel)
        assertEquals(84.0, chinese.value, 0.001)
        assertEquals(8.0, requireNotNull(chinese.deltaFromPrevious), 0.001)
        assertEquals(Color.Blue, chinese.color)
        assertNull(chart.pointDetail(math.copy(seriesId = "英文")))
    }

    private val formatLocale = Locale.getDefault(Locale.Category.FORMAT)

    @Before
    fun useUsNumberFormatting() {
        Locale.setDefault(Locale.Category.FORMAT, Locale.US)
    }

    @After
    fun restoreNumberFormatting() {
        Locale.setDefault(Locale.Category.FORMAT, formatLocale)
    }

    @Test
    fun examLabelBandSelectsNearestExamInWhitespaceBelowPlot() {
        val plotBottom = 100f

        assertEquals(1, examLabelBandIndex(Offset(90f, 136f), plotBottom, 20f, 70f, 3))
        assertEquals(0, examLabelBandIndex(Offset(54f, 136f), plotBottom, 20f, 70f, 3))
        assertEquals(1, examLabelBandIndex(Offset(56f, 136f), plotBottom, 20f, 70f, 3))
        assertEquals(null, examLabelBandIndex(Offset(90f, 99f), plotBottom, 20f, 70f, 3))
        assertEquals(0, examLabelBandIndex(Offset(90f, 136f), plotBottom, 20f, 0f, 1))
    }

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
