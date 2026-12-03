package com.clhs.score.viewmodel

import com.clhs.score.data.AuthenticatedSession
import com.clhs.score.data.FakeData
import com.clhs.score.data.GradeReport
import com.clhs.score.data.GradeRepository
import com.clhs.score.data.HistoryExamRef
import com.clhs.score.data.SchoolAuthenticationException
import com.clhs.score.data.StudentInfo
import com.clhs.score.data.YearTermOption
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExamComparisonStateOwnerTest {
    @Test
    fun openUsesCachedReportsAndSwapsCleanlyWithoutRefetching() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = RecordingRepository()
        val owner = ExamComparisonStateOwner(repository, this, dispatcher)

        owner.open(
            structure = FakeData.structure,
            currentYearValue = "114_1",
            currentExamValue = "114_1_E4",
            currentReport = FakeData.latestReport(),
            cachedPreviousReport = previousRef to FakeData.previousReport(),
            session = SESSION,
        )
        runCurrent()

        val initial = owner.state.value
        assertEquals("114_1_E2", initial.baseRef?.examValue)
        assertEquals("114_1_E4", initial.targetRef?.examValue)
        assertNotNull(initial.comparison)
        assertEquals(0, repository.fetchCalls.size)

        owner.swap(SESSION)
        runCurrent()

        val swapped = owner.state.value
        assertEquals("114_1_E4", swapped.baseRef?.examValue)
        assertEquals("114_1_E2", swapped.targetRef?.examValue)
        assertEquals(0, repository.fetchCalls.size)
        assertTrue((swapped.comparison?.averageDelta ?: 0.0) < 0.0)
    }

    @Test
    fun selectingSameExamReportsValidationErrorWithoutNetworkCall() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = RecordingRepository()
        val owner = ExamComparisonStateOwner(repository, this, dispatcher)
        val term = FakeData.structure.last()
        val examRef = HistoryExamRef(term, term.exams.last())

        owner.open(
            structure = FakeData.structure,
            currentYearValue = "114_1",
            currentExamValue = "114_1_E4",
            currentReport = FakeData.latestReport(),
            cachedPreviousReport = previousRef to FakeData.previousReport(),
            session = SESSION,
        )
        runCurrent()

        owner.selectBase(examRef, SESSION)
        runCurrent()

        assertNull(owner.state.value.comparison)
        assertNotNull(owner.state.value.errorMessage)
        assertEquals(0, repository.fetchCalls.size)
    }

    @Test
    fun authExpiryInvokesCallbackAndResetClearsState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var expired = false
        val repository = RecordingRepository(throwAuthError = true)
        val owner = ExamComparisonStateOwner(repository, this, dispatcher, onAuthenticationExpired = { expired = true })

        owner.open(
            structure = FakeData.structure,
            currentYearValue = "114_1",
            currentExamValue = "114_1_E4",
            currentReport = null,
            cachedPreviousReport = null,
            session = SESSION,
        )
        runCurrent()

        assertTrue(expired)

        owner.reset()
        assertEquals(ExamComparisonUiState(), owner.state.value)
    }

    @Test
    fun olderFallbackReportIsCachedUnderItsOwnExam() = runTest {
        val repository = RecordingRepository()
        val owner = ExamComparisonStateOwner(repository, this, StandardTestDispatcher(testScheduler))
        val olderExam = HistoryExamRef(term, term.exams.first())
        val olderReport = FakeData.reportFor(olderExam.yearValue, olderExam.examValue)

        owner.open(FakeData.structure, "114_1", "114_1_E4", FakeData.latestReport(), olderExam to olderReport, SESSION)
        runCurrent()

        assertEquals(listOf("114_1" to "114_1_E2"), repository.fetchCalls)
        assertEquals(75.3, owner.state.value.comparison?.baseAverage)
        owner.selectBase(olderExam, SESSION)
        runCurrent()
        assertEquals(olderReport.examSummary?.averageScoreDisplay?.toDoubleOrNull(), owner.state.value.comparison?.baseAverage)
        assertEquals(1, repository.fetchCalls.size)
    }

    @Test
    fun reopeningWithRefreshedScoresKeepsTheSelectedBaseAndRecalculates() = runTest {
        val repository = RecordingRepository()
        val owner = ExamComparisonStateOwner(repository, this, StandardTestDispatcher(testScheduler))
        val selectedBase = HistoryExamRef(term, term.exams.first())
        val original = FakeData.latestReport()
        val refreshed = original.copy(examSummary = original.examSummary?.copy(averageScoreDisplay = "84.00"))
        val cachedPrevious = previousRef to FakeData.previousReport()

        owner.open(FakeData.structure, "114_1", "114_1_E4", original, cachedPrevious, SESSION)
        runCurrent()
        owner.selectBase(selectedBase, SESSION)
        runCurrent()
        owner.open(FakeData.structure, "114_1", "114_1_E4", refreshed, cachedPrevious, SESSION)
        runCurrent()

        assertEquals(selectedBase, owner.state.value.baseRef)
        assertEquals(84.0, owner.state.value.comparison?.targetAverage)
        assertEquals(1, repository.fetchCalls.size)
    }

    @Test
    fun summaryEntryUsesItsDisplayedBaseInsteadOfThePreviousManualSelection() = runTest {
        val owner = ExamComparisonStateOwner(RecordingRepository(), this, StandardTestDispatcher(testScheduler))
        val latest = FakeData.latestReport()
        val cachedPrevious = previousRef to FakeData.previousReport()
        owner.open(FakeData.structure, "114_1", "114_1_E4", latest, cachedPrevious, SESSION)
        runCurrent()
        owner.selectBase(HistoryExamRef(term, term.exams.first()), SESSION)
        runCurrent()

        owner.open(
            FakeData.structure, "114_1", "114_1_E4", latest, cachedPrevious, SESSION,
            preferredBase = previousRef.yearValue to previousRef.examValue,
        )
        runCurrent()

        assertEquals(previousRef, owner.state.value.baseRef)
        assertEquals(75.3, owner.state.value.comparison?.baseAverage)
    }

    @Test
    fun reenteringTheSameSummaryAfterRecreationPreservesBothManuallySelectedExams() = runTest {
        val owner = ExamComparisonStateOwner(RecordingRepository(), this, StandardTestDispatcher(testScheduler))
        val latest = FakeData.latestReport()
        val preferredBase = previousRef.yearValue to previousRef.examValue

        owner.open(FakeData.structure, "114_1", "114_1_E4", latest, previousRef to FakeData.previousReport(), SESSION, preferredBase)
        runCurrent()
        val firstExam = HistoryExamRef(term, term.exams.first())
        owner.selectBase(firstExam, SESSION)
        runCurrent()
        owner.open(
            FakeData.structure, "114_1", "114_1_E4", latest, null, SESSION, preferredBase,
            preserveSelection = true,
        )
        runCurrent()
        assertEquals(firstExam, owner.state.value.baseRef)

        owner.selectTarget(previousRef, SESSION)
        runCurrent()
        owner.open(
            FakeData.structure, "114_1", "114_1_E4", latest, null, SESSION, preferredBase,
            preserveSelection = true,
        )
        runCurrent()
        assertEquals(firstExam, owner.state.value.baseRef)
        assertEquals(previousRef, owner.state.value.targetRef)
        assertEquals(75.3, owner.state.value.comparison?.targetAverage)
    }

    private class RecordingRepository(
        private val throwAuthError: Boolean = false,
    ) : GradeRepository {
        val fetchCalls = mutableListOf<Pair<String, String>>()

        override suspend fun restoreSession(): AuthenticatedSession = SESSION
        override fun activateSession(session: AuthenticatedSession) = Unit
        override suspend fun fetchStudentInfo(session: AuthenticatedSession): StudentInfo =
            FakeData.latestReport().studentInfo
        override suspend fun loadStructure(session: AuthenticatedSession, forceRefresh: Boolean): List<YearTermOption> =
            FakeData.structure
        override suspend fun fetchGrades(
            session: AuthenticatedSession,
            yearValue: String,
            examValue: String,
            forceRefresh: Boolean,
        ): GradeReport {
            fetchCalls += yearValue to examValue
            if (throwAuthError) throw SchoolAuthenticationException()
            return FakeData.reportFor(yearValue, examValue)
        }
        override suspend fun logout(currentSession: AuthenticatedSession?) = Unit
        override suspend fun loginWithCookies(studentNo: String, cookies: Map<String, String>): AuthenticatedSession = SESSION
    }

    private companion object {
        val term = FakeData.structure.last()
        val previousRef = HistoryExamRef(term, term.exams[1])
        val SESSION = AuthenticatedSession("DEMO-000", "token", emptyMap())
    }
}
