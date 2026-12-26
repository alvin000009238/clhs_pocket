package com.clhs.score.ui

import com.clhs.score.data.MockGradeSystem
import com.clhs.score.data.SubjectAnalysis
import com.clhs.score.data.buildGradeAnalysis
import com.clhs.score.data.mergeDuplicateSubjects
import org.junit.Assert.assertEquals
import org.junit.Test

class GradeSubjectBrowsingTest {
    private val baseSubject = MockGradeSystem.generateReport().subjects.first()

    private fun subject(
        name: String,
        score: Double?,
        flunk: Boolean = false,
        scoreDisplay: String = score?.toString() ?: "--",
    ) = SubjectAnalysis(
        subject = baseSubject.copy(
            subjectName = name,
            scoreDisplay = scoreDisplay,
            score = score,
            flunk = flunk,
        ),
        standard = null,
        level = null,
        standardDistance = null,
        distributionSummary = null,
        comparison = null,
    )

    @Test
    fun hidesDuplicateCourseRowsButKeepsDistinctResults() {
        val first = subject("選修物理-力學", 58.0, flunk = true)
        val duplicate = first.copy(subject = first.subject.copy(subjectName = "選修物理-電磁學"))
        val otherRank = duplicate.copy(subject = duplicate.subject.copy(classRank = 2))
        val otherScore = subject("選修物理-熱學", 85.0)
        val subjects = listOf(first, duplicate, otherRank, otherScore)
        val report = MockGradeSystem.generateReport().copy(
            subjects = subjects.map { it.subject },
            standards = emptyList(),
        ).mergeDuplicateSubjects()
        val merged = report.subjects.first()
        assertEquals("選修物理", merged.displayName)
        assertEquals(listOf("選修物理-力學", "選修物理-電磁學"), merged.mergedSubjectNames)
        assertEquals(listOf(merged, otherRank.subject, otherScore.subject), report.subjects)

        val analyses = buildGradeAnalysis(report).subjects
        assertEquals(listOf(merged, otherRank.subject),
            gradeSubjectsForDisplay(analyses, GradeSubjectSort.ScoreDescending, GradeSubjectFilter.Flunked).map { it.subject })
    }

    @Test
    fun scoreSortKeepsMissingScoresLastAndTiesInSchoolOrder() {
        val subjects = listOf(subject("未公布", null), subject("甲", 80.0), subject("乙", 40.0), subject("丙", 80.0))

        assertEquals(listOf("乙", "甲", "丙", "未公布"),
            gradeSubjectsForDisplay(subjects, GradeSubjectSort.ScoreAscending, GradeSubjectFilter.All).map { it.subject.subjectName })
        assertEquals(listOf("甲", "丙", "乙", "未公布"),
            gradeSubjectsForDisplay(subjects, GradeSubjectSort.ScoreDescending, GradeSubjectFilter.All).map { it.subject.subjectName })
        assertEquals(listOf("未公布", "甲", "乙", "丙"), subjects.map { it.subject.subjectName })
    }

    @Test
    fun unpublishedDisplaysStayLastEvenWithNumericRawScores() {
        val subjects = listOf(
            subject("待公布", 0.0, scoreDisplay = "未公布"),
            subject("缺分", 100.0, scoreDisplay = "--"),
            subject("低分", 40.0),
            subject("高分", 80.0),
        )

        assertEquals(listOf("低分", "高分", "待公布", "缺分"),
            gradeSubjectsForDisplay(subjects, GradeSubjectSort.ScoreAscending, GradeSubjectFilter.All).map { it.subject.subjectName })
        assertEquals(listOf("高分", "低分", "待公布", "缺分"),
            gradeSubjectsForDisplay(subjects, GradeSubjectSort.ScoreDescending, GradeSubjectFilter.All).map { it.subject.subjectName })
    }

    @Test
    fun blankDisplaysUseTheSameNumericFallbackAsSubjectCards() {
        val subjects = listOf(
            subject("未公布", 100.0, scoreDisplay = "未公布"),
            subject("空白低分", 40.0, scoreDisplay = ""),
            subject("空格高分", 90.0, scoreDisplay = "  "),
            subject("已公布", 80.0),
            subject("未公布空白", null, scoreDisplay = ""),
            subject("空白零分", 0.0, scoreDisplay = ""),
        )

        assertEquals(listOf("空白零分", "空白低分", "已公布", "空格高分", "未公布", "未公布空白"),
            gradeSubjectsForDisplay(subjects, GradeSubjectSort.ScoreAscending, GradeSubjectFilter.All).map { it.subject.subjectName })
        assertEquals(listOf("空格高分", "已公布", "空白低分", "空白零分", "未公布", "未公布空白"),
            gradeSubjectsForDisplay(subjects, GradeSubjectSort.ScoreDescending, GradeSubjectFilter.All).map { it.subject.subjectName })
        assertEquals("--", subjects[4].subject.scoreDisplayText())
        assertEquals("0.0", subjects[5].subject.scoreDisplayText())
    }

    @Test
    fun filterIncludesBothBelow60ScoresAndOfficialFlunkFlagWithoutFlaggingUnpublished() {
        val subjects = listOf(
            subject("五十九分", 59.0, flunk = false, scoreDisplay = "59.00"),
            subject("六十及格", 60.0, flunk = false, scoreDisplay = "60.00"),
            subject("待加強", 65.0, flunk = true, scoreDisplay = "65.00"),
            subject("未公布", null, flunk = false, scoreDisplay = "未公布"),
        )

        assertEquals(
            listOf("五十九分", "待加強"),
            gradeSubjectsForDisplay(subjects, GradeSubjectSort.SchoolOrder, GradeSubjectFilter.Flunked).map { it.subject.subjectName },
        )
        assertEquals(subjects, gradeSubjectsForDisplay(subjects, GradeSubjectSort.SchoolOrder, GradeSubjectFilter.All))
    }

    @Test
    fun allPassingAndEmptyReportsHaveNoFilteredSubjects() {
        assertEquals(emptyList<SubjectAnalysis>(),
            gradeSubjectsForDisplay(listOf(subject("及格", 80.0)), GradeSubjectSort.ScoreAscending, GradeSubjectFilter.Flunked))
        assertEquals(emptyList<SubjectAnalysis>(),
            gradeSubjectsForDisplay(emptyList(), GradeSubjectSort.ScoreDescending, GradeSubjectFilter.All))
    }

    @Test
    fun belowAverageFilterAndDiffOrDeltaSortsOrderCorrectly() {
        val highDiff = subject("高差", 90.0).let {
            it.copy(
                subject = it.subject.copy(classAverageDisplay = "70.0", classAverage = 70.0),
                comparison = com.clhs.score.data.SubjectComparison("高差", scoreDelta = 2.0),
            )
        }
        val lowDiff = subject("低差", 68.0).let {
            it.copy(
                subject = it.subject.copy(classAverageDisplay = "75.0", classAverage = 75.0),
                comparison = com.clhs.score.data.SubjectComparison("低差", scoreDelta = 12.0),
            )
        }
        val missing = subject("未公布", null)
        val list = listOf(missing, lowDiff, highDiff)

        assertEquals(
            listOf("低差"),
            gradeSubjectsForDisplay(list, GradeSubjectSort.SchoolOrder, GradeSubjectFilter.BelowAverage)
                .map { it.subject.subjectName },
        )
        assertEquals(
            listOf("高差", "低差", "未公布"),
            gradeSubjectsForDisplay(list, GradeSubjectSort.DiffDescending, GradeSubjectFilter.All)
                .map { it.subject.subjectName },
        )
        assertEquals(
            listOf("低差", "高差", "未公布"),
            gradeSubjectsForDisplay(list, GradeSubjectSort.DiffAscending, GradeSubjectFilter.All)
                .map { it.subject.subjectName },
        )
        assertEquals(
            listOf("低差", "高差", "未公布"),
            gradeSubjectsForDisplay(list, GradeSubjectSort.DeltaDescending, GradeSubjectFilter.All)
                .map { it.subject.subjectName },
        )
    }
}
