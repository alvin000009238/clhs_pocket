package com.clhs.score.shared.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocketSubjectTrendsTest {
    private fun opened(subject: String? = null) = PocketSubjectTrendState().apply {
        open(subject, null)
        reportsLoaded()
    }

    @Test
    fun opensOnTheWeightedAverageAcrossEveryTermOldestFirst() {
        val state = opened()
        assertEquals(PocketTrendMetric.OVERALL_SUMMARY, state.metric)
        assertEquals(setOf("113_2", "114_1"), state.selectedYearValues)
        assertEquals("全部（2 學期）", state.yearSummary())
        val chart = state.chart()
        assertEquals(6, chart.exams.size)
        assertEquals("113-下", chart.exams.first().termLabel)
        assertEquals(listOf("overall_avg"), chart.series.map { it.id })
        assertNull(state.emptyTitle())
        assertEquals(listOf("加權平均", "班級前 %"), state.summaries().map { it.title.substringBefore("（") })
    }

    @Test
    fun aSubjectMetricWithNothingChosenPicksTheFirstThreeFamilies() {
        val state = opened()
        state.setMetric(PocketTrendMetric.RAW_SCORE)
        val families = state.families().take(3)
        assertEquals(families.flatMap { it.memberKeys }.toSet(), state.selectedSubjectKeys)
        assertEquals(families.map { it.baseName }, state.chart().series.map { it.id })
    }

    @Test
    fun openingFromASubjectShowsItsRawScoresAndTheClassAverageWhenAlone() {
        val state = opened("國文")
        assertEquals(PocketTrendMetric.RAW_SCORE, state.metric)
        assertEquals(setOf("國文"), state.selectedSubjectKeys)
        val chart = state.chart()
        assertEquals(1, chart.series.size)
        assertTrue(chart.classAverageOverlay.isNotEmpty())
        assertEquals("1 個科目 · 含班級平均", state.export().detailSummary)
        state.setShowClassAverage(false)
        assertTrue(state.chart().classAverageOverlay.isEmpty())
    }

    @Test
    fun aSubjectWithoutRecordsSaysSo() {
        val state = opened("不存在的科目")
        assertEquals("目前學期沒有不存在的科目的紀錄", state.emptyTitle())
    }

    @Test
    fun percentileMetricsInvertTheAxisAndCountDropsAsGains() {
        val state = opened("國文")
        state.setMetric(PocketTrendMetric.CLASS_PERCENTILE)
        val chart = state.chart()
        assertTrue(chart.invertY)
        assertEquals(listOf("0%", "25%", "50%", "75%", "100%"), chart.ticks.map { it.label })
        assertEquals("歷次走勢圖-班排百分比.png", state.export().pngFilename)
        assertTrue(chart.series.single().points.all { it.valueText.startsWith("前 ") })
    }

    @Test
    fun clearingTheTermsLeavesNothingToDraw() {
        val state = opened()
        state.setYears(emptySet())
        assertEquals("尚未選擇學期", state.emptyTitle())
        assertTrue(state.examKeys().isEmpty())
    }

    @Test
    fun theAnalysisCardFollowsTheTermUpToTheChosenExam() {
        val overview = PocketSubjectTrendState.overview(PocketExamKey.of("114_1", "114_1_E2"))
        assertEquals(2, overview.points.size)
        assertEquals(2, overview.examKeys.size)
        assertTrue(overview.drawable.all { it.average != null })
        assertTrue(overview.description.contains("平均"))
        // The first exam alone still lists its published values; only the line needs two.
        assertEquals(1, PocketSubjectTrendState.overview(PocketExamKey.of("114_1", "114_1_E1")).points.size)
    }
}
