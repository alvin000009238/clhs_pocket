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
        assert(owner.state.value.selectedSubjectKeys.isNotEmpty())
    }

    private class RecordingGradeRepository : GradeRepository {
        val fetchCalls = mutableListOf<Pair<String, String>>()

        override suspend fun restoreSession(): AuthenticatedSession = SESSION

        override fun activateSession(session: AuthenticatedSession) = Unit

        override suspend fun fetchStudentInfo(session: AuthenticatedSession): StudentInfo =
            FakeData.reportFor("114_1", "114_1_E4").studentInfo

        override suspend fun loadStructure(
            session: AuthenticatedSession,
            forceRefresh: Boolean,
        ): List<YearTermOption> = FakeData.structure

        override suspend fun fetchGrades(
            session: AuthenticatedSession,
            yearValue: String,
            examValue: String,
            forceRefresh: Boolean,
        ): GradeReport {
            fetchCalls += yearValue to examValue
            return FakeData.reportFor(yearValue, examValue)
        }

        override suspend fun logout(currentSession: AuthenticatedSession?) = Unit

        override suspend fun loginWithCookies(
            studentNo: String,
            cookies: Map<String, String>,
        ): AuthenticatedSession = SESSION
    }

    private companion object {
        val SESSION = AuthenticatedSession("DEMO-000", "token", emptyMap())
    }
}
