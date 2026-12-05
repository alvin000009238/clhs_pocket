package com.clhs.score.shared.app

import com.clhs.score.data.FakeData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocketGradeInsightsTest {
    /** The term + exam key the grade screens pass around for the newest demo exam. */
    private val exam: String
        get() {
            PocketData.useDemo()
            return assertNotNull(PocketGradeInsights.examRef(FakeData.CURRENT_EXAM_VALUE)).examValue
        }

    @Test
    fun examNavigationStepsThroughTermsInSchoolOrder() {
        PocketData.useDemo()
        val adjacent = PocketGradeInsights.adjacent(exam)
        val previous = assertNotNull(adjacent.previous)
        assertNull(adjacent.next, "the newest exam has no next exam")
        assertEquals(exam, PocketGradeInsights.adjacent(previous.examValue).next?.examValue)
        assertEquals(previous.examValue, PocketGradeInsights.defaultBase(exam))
    }

    @Test
    fun subjectListCarriesFilterAndSortValues() {
        PocketData.useDemo()
        val subjects = PocketGradeInsights.subjects(exam)
        assertTrue(subjects.isNotEmpty())
        assertEquals(subjects.indices.toList(), subjects.map { it.order })
        subjects.filter { it.isBelowAverage }.forEach { assertTrue(it.diff < 0) }
        assertTrue(subjects.any { it.hasPreviousDelta }, "the demo term has an earlier exam to compare with")
    }

    @Test
    fun comparisonOfTwoExamsReportsAveragesAndPerSubjectChanges() {
        PocketData.useDemo()
        val base = assertNotNull(PocketGradeInsights.defaultBase(exam))
        val comparison = assertNotNull(PocketGradeInsights.comparison(base, exam))
        assertEquals(exam, comparison.target.examValue)
        assertTrue(comparison.subjects.isNotEmpty())
        assertTrue(comparison.averageDeltaText.isNotEmpty())
        val swapped = assertNotNull(PocketGradeInsights.comparison(exam, base))
        assertEquals(-comparison.averageDeltaSign, swapped.averageDeltaSign)
    }

    @Test
    fun analysisNamesDifficultyAndStrengths() {
        PocketData.useDemo()
        val insight = assertNotNull(PocketGradeInsights.insight(exam, null))
        assertTrue(insight.strengths.isNotEmpty())
        assertEquals(insight.strengths.sortedByDescending { it.value }, insight.strengths)
        assertTrue(insight.difficulty.isNotEmpty())
        assertTrue(insight.impacts.isNotEmpty() || insight.impactEmptyText.isNotEmpty())
    }

    @Test
    fun targetReversalFillsUnlockedSubjectsOrReportsWhyItCannot() {
        PocketData.useDemo()
        val simulator = assertNotNull(PocketGrades.simulator(exam))
        val names = simulator.state().rows.filter { it.canSimulate }.map { it.name }
        assertEquals(2, simulator.applyTarget(80.0, names), "everything locked leaves nothing to adjust")
        assertEquals(1, simulator.applyTarget(101.0, emptyList()))
        assertEquals(0, simulator.applyTarget(85.0, names.drop(1)))
        val state = simulator.state()
        assertTrue(state.averageText.replace(",", "").toDouble() >= 85.0)
        assertTrue(state.rows.filter { it.name in names.drop(1) }.none { it.isAdjusted })
    }

    @Test
    fun examRefsKeepTheTermWhenExamCodesRepeat() {
        PocketData.useDemo()
        val previous = assertNotNull(PocketGradeInsights.adjacent(exam).previous)
        assertTrue("|" in previous.examValue, "a ref names its term as well as the exam code")
        assertEquals(previous.examValue, PocketGradeInsights.examRef(previous.examValue)?.examValue)
    }

    @Test
    fun targetReversalUsesDecimalMath() {
        PocketData.useDemo()
        val simulator = assertNotNull(PocketGrades.simulator(exam))
        assertEquals(0, simulator.applyTarget(100.0, emptyList()), "full marks everywhere reach a 100 target")
        assertEquals(0, simulator.applyTarget(87.35, emptyList()))
        val scores = simulator.state().rows.filter { it.canSimulate && it.isIncluded }.map { it.scoreText }.distinct()
        assertEquals(listOf("87.35"), scores, "the requirement is applied as is, not rounded up to 88")
        simulator.state().rows.filter { it.canSimulate && it.isIncluded }.forEach { simulator.setScore(it.name, it.score) }
        val kept = simulator.state().rows.filter { it.canSimulate && it.isIncluded }.map { it.scoreText }.distinct()
        assertEquals(listOf("87.35"), kept, "applying the unchanged value keeps its decimals, so the target still holds")
    }

    @Test
    fun relativeSortKeyIsTheClassAverageGapChange() {
        val base = assertNotNull(PocketGradeInsights.defaultBase(exam))
        val subjects = assertNotNull(PocketGradeInsights.comparison(base, exam)).subjects
        assertTrue(subjects.any { it.hasZDelta })
        assertTrue(
            subjects.all { it.hasZDelta == it.metrics.any { metric -> metric.label == "相對班均變化" } },
            "the 相對實力進步 key is the shown class-average change, and missing data is marked",
        )
    }
}
