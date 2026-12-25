package com.clhs.score.viewmodel

import com.clhs.score.analytics.NoOpAnalyticsLogger
import com.clhs.score.data.AuthenticatedSession
import com.clhs.score.data.FakeData
import com.clhs.score.data.GradeReport
import com.clhs.score.data.GradeRepository
import com.clhs.score.data.StudentInfo
import com.clhs.score.data.YearTermOption
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SubjectTrendStateOwnerTest {
    @Test
    fun initializeLoadsAllYearsAndSubjectSelectionStaysLocal() = runTest {
        val repository = RecordingGradeRepository()
        val owner = SubjectTrendStateOwner(repository, NoOpAnalyticsLogger, this)

        owner.initialize(FakeData.structure, SESSION)
        runCurrent()
        val callsAfterLoad = repository.fetchCalls.size

        assertEquals(FakeData.structure.map { it.value }.toSet(), owner.state.value.selectedYearValues)
        assertEquals(FakeData.structure.sumOf { it.exams.size }, owner.state.value.reports.size)

        owner.toggleSubject("國文")
        owner.toggleSubject("英文")
        owner.toggleSubject("國文")

        assertEquals(setOf("英文"), owner.state.value.selectedSubjectKeys)
        assertEquals(callsAfterLoad, repository.fetchCalls.size)
    }

    @Test
    fun partialFailureKeepsTheExamLabelAndTheGapInTheSeries() = runTest {
        val term = FakeData.structure.last()
        val missedExam = term.exams[1]
        val repository = RecordingGradeRepository(setOf(missedExam.value))
        val owner = SubjectTrendStateOwner(repository, NoOpAnalyticsLogger, this)

        owner.initialize(listOf(term), SESSION)
        runCurrent()

        val result = owner.state.value
        assertEquals("部分資料無法載入", result.errorMessage)
        assertEquals(term.exams.size, result.reports.size)
        assertEquals(missedExam.text, result.reports[1].examSummary?.examName)
        val series = buildSubjectTrendSeries(result.reports, TrendMetric.RAW_SCORE, setOf("國文"))
        assertEquals(listOf(0, 2), series.getValue("國文").map { it.examIndex })
    }

    @Test
    fun emptyYearSelectionAndResetClearOwnedResults() = runTest {
        val repository = RecordingGradeRepository()
        val owner = SubjectTrendStateOwner(repository, NoOpAnalyticsLogger, this)
        owner.initialize(FakeData.structure, SESSION)
        runCurrent()

        owner.setYears(emptySet(), FakeData.structure, SESSION)

        assertEquals(emptySet<String>(), owner.state.value.selectedYearValues)
        assertEquals(emptyList<GradeReport>(), owner.state.value.reports)

        owner.toggleSubject("英文")
        owner.reset()

        assertEquals(SubjectTrendUiState(), owner.state.value)
    }

    @Test
    fun openForSubjectMergesFamilyVariantsAndBuildsSummaries() = runTest {
        val repository = RecordingGradeRepository()
        val owner = SubjectTrendStateOwner(repository, NoOpAnalyticsLogger, this)

        owner.openForSubject("選修數學甲", FakeData.structure, SESSION)
        runCurrent()

        assertEquals(TrendMetric.RAW_SCORE, owner.state.value.metric)
        assertEquals(setOf("數學", "數學A", "選修數學甲"), owner.state.value.selectedSubjectKeys)

        val families = buildSubjectFamilyOptions(owner.state.value.reports)
        val mathFamily = families.first { it.baseName == "數學" }
        assertEquals(listOf("數學", "數學A", "選修數學甲"), mathFamily.memberKeys)

        val summaries = buildTrendSummaries(
            owner.state.value.reports,
            TrendMetric.RAW_SCORE,
            owner.state.value.selectedSubjectKeys,
        )
        assertEquals(1, summaries.size)
        assertEquals("數學", summaries.first().label)
        assertEquals(6, summaries.first().count)

        owner.toggleSubjectFamily(mathFamily)
        assertEquals(emptySet<String>(), owner.state.value.selectedSubjectKeys)
    }

    @Test
    fun switchingFromOverallToSubjectMetricAutoSelectsInitialFamilies() = runTest {
        val repository = RecordingGradeRepository()
        val owner = SubjectTrendStateOwner(repository, NoOpAnalyticsLogger, this)

        owner.initialize(FakeData.structure, SESSION)
        runCurrent()

        assertEquals(TrendMetric.OVERALL_SUMMARY, owner.state.value.metric)
        owner.setMetric(TrendMetric.CLASS_AVG_DIFF)

        assertEquals(TrendMetric.CLASS_AVG_DIFF, owner.state.value.metric)
        assertTrue(owner.state.value.selectedSubjectKeys.isNotEmpty())
    }

    @Test
    fun subjectShortcutAddsItsSourceTermAfterFilteringOrClearingTerms() = runTest {
        val repository = RecordingGradeRepository()
        val owner = SubjectTrendStateOwner(repository, NoOpAnalyticsLogger, this)
        val source = FakeData.structure.last().value
        val older = FakeData.structure.first().value
        owner.initialize(FakeData.structure, SESSION)
        runCurrent()
        owner.setYears(setOf(older), FakeData.structure, SESSION)
        owner.toggleSubject("國文")
        runCurrent()

        owner.openForSubject("選修數學甲", FakeData.structure, SESSION, source)
        runCurrent()
        assertEquals(setOf(older, source), owner.state.value.selectedYearValues)
        assertEquals(setOf("數學", "數學A", "選修數學甲"), owner.state.value.selectedSubjectKeys)

        owner.setYears(emptySet(), FakeData.structure, SESSION)
        owner.openForSubject("英文", FakeData.structure, SESSION, source)
        runCurrent()
        assertEquals(setOf(source), owner.state.value.selectedYearValues)
        assertEquals(setOf("英文"), owner.state.value.selectedSubjectKeys)

        val calls = repository.fetchCalls.size
        owner.openForSubject("無資料科目", FakeData.structure, SESSION, source)
        assertEquals(emptySet<String>(), owner.state.value.selectedSubjectKeys)
        assertEquals("無資料科目", owner.state.value.unavailableSubjectName)
        assertEquals(calls, repository.fetchCalls.size)
    }

    @Test
    fun trendSeriesAndSummariesCountARealZeroButRejectMissingStandardDeviation() {
        val template = FakeData.latestReport()
        val english = template.subjects.first { it.subjectName == "英文" }
        val reports = listOf(
            template.copy(subjects = listOf(english.copy(score = 0.0, scoreDisplay = "0")), standards = emptyList()),
            template.copy(subjects = listOf(english.copy(score = 65.0, scoreDisplay = "65")), standards = emptyList()),
        )
        val subjects = setOf("英文")

        val rawSeries = buildSubjectTrendSeries(reports, TrendMetric.RAW_SCORE, subjects).getValue("英文")
        assertEquals(listOf(0.0, 65.0), rawSeries.map { it.value })
        assertEquals(2, buildTrendSummaries(reports, TrendMetric.RAW_SCORE, subjects).single().count)
        assertEquals(emptyList<SubjectTrendPoint>(), buildSubjectTrendSeries(reports, TrendMetric.Z_SCORE, subjects).getValue("英文"))
        assertEquals(emptyList<SubjectTrendSummary>(), buildTrendSummaries(reports, TrendMetric.Z_SCORE, subjects))
    }

    @Test
    fun metricPreselectionWaitsForNewTermAndManualSelectionCancelsPendingShortcut() = runTest {
        val owner = SubjectTrendStateOwner(RecordingGradeRepository(), NoOpAnalyticsLogger, this)
        owner.initialize(FakeData.structure, SESSION)
        runCurrent()

        val latest = FakeData.structure.last().value
        owner.setYears(setOf(latest), FakeData.structure, SESSION)
        owner.setMetric(TrendMetric.RAW_SCORE)
        assertEquals(emptySet<String>(), owner.state.value.selectedSubjectKeys)
        runCurrent()
        assertEquals(
            buildSubjectFamilyOptions(owner.state.value.reports).take(3).flatMap { it.memberKeys }.toSet(),
            owner.state.value.selectedSubjectKeys,
        )

        val older = FakeData.structure.first().value
        owner.setYears(setOf(older), FakeData.structure, SESSION)
        owner.openForSubject("數學", FakeData.structure, SESSION, older)
        owner.toggleSubject("英文")
        runCurrent()
        assertEquals(setOf("英文"), owner.state.value.selectedSubjectKeys)
    }

    @Test
    fun familySeriesUsesTheFirstMemberWithAValidMetricInEachExam() {
        val report = FakeData.latestReport()
        val first = report.subjects.first().copy(subjectName = "數學", score = null, scoreDisplay = "")
        val second = first.copy(subjectName = "數學A", score = 82.0, scoreDisplay = "82")
        val series = buildSubjectTrendSeries(
            listOf(report.copy(subjects = listOf(first, second))),
            TrendMetric.RAW_SCORE,
            setOf("數學", "數學A"),
        )
        assertEquals(82.0, series.getValue("數學").single().value, 0.001)
    }

    @Test
    fun sessionGenerationCancellationClearsLoadingStateSoSubsequentLoadsProceed() = runTest {
        val cancelledOnce = java.util.concurrent.atomic.AtomicBoolean(false)
        val repository = object : GradeRepository by com.clhs.score.data.FakeGradeRepository() {
            override suspend fun fetchGrades(
                session: AuthenticatedSession,
                yearValue: String,
                examValue: String,
                forceRefresh: Boolean,
            ): GradeReport {
                if (cancelledOnce.compareAndSet(false, true)) {
                    throw kotlinx.coroutines.CancellationException("Session changed")
                }
                return FakeData.reportFor(yearValue, examValue)
            }
        }
        val owner = SubjectTrendStateOwner(repository, NoOpAnalyticsLogger, this)
        owner.initialize(FakeData.structure, SESSION)
        runCurrent()

        assertFalse(owner.state.value.isLoading)

        owner.openForSubject("數學", FakeData.structure, SESSION)
        runCurrent()

        assertFalse(owner.state.value.isLoading)
        assertTrue(owner.state.value.reports.isNotEmpty())
    }

    private class RecordingGradeRepository(
        private val failedExams: Set<String> = emptySet(),
    ) : GradeRepository by com.clhs.score.data.FakeGradeRepository() {
        val fetchCalls = mutableListOf<Pair<String, String>>()

        override suspend fun fetchGrades(
            session: AuthenticatedSession,
            yearValue: String,
            examValue: String,
            forceRefresh: Boolean,
        ): GradeReport {
            fetchCalls += yearValue to examValue
            if (examValue in failedExams) throw java.io.IOException("Exam data unavailable")
            return FakeData.reportFor(yearValue, examValue)
        }
    }

    private companion object {
        val SESSION = AuthenticatedSession("DEMO-000", "token", emptyMap())
    }
}
