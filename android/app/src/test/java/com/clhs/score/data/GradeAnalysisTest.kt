package com.clhs.score.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class GradeAnalysisTest {
    @Test
    fun percentileFormatsRankAsTopPercent() {
        assertEquals("前 35%", percentile(13.0, 37)?.percentLabel)
        assertEquals("前 27%", percentile(60.0, 219)?.percentLabel)
    }

    @Test
    fun strengthAndWeaknessAreSortedByClassAverageDiff() {
        val analysis = buildGradeAnalysis(MockGradeSystem.generateReport(StudentScenario.NORMAL))

        assertEquals("數學", analysis.strengths.first().subjectName)
        assertEquals("社會", analysis.weaknesses.first().subjectName)
    }

    @Test
    fun summaryTextHandlesRankAndSubjectHighlights() {
        val summary = buildGradeAnalysis(MockGradeSystem.generateReport(StudentScenario.NORMAL)).summaryText

        assertTrue(summary.contains("本次班排 15/38"))
        assertTrue(summary.contains("優勢科目為數學"))
        assertTrue(summary.contains("待加強為社會"))
    }

    @Test
    fun previousExamsLookupReturnsAtMostTwoInChronologicalOrder() {
        val year = YearTermOption(
            text = "114上",
            value = "114_1",
            exams = listOf(
                ExamOption("第一次段考", "E1"),
                ExamOption("第二次段考", "E2"),
                ExamOption("期末考", "E3"),
            ),
        )

        assertEquals(listOf("E1", "E2"), year.previousExamsOf("E3").map { it.value })
        assertEquals(listOf("E1"), year.previousExamsOf("E2").map { it.value })
        assertTrue(year.previousExamsOf("E1").isEmpty())
    }

    @Test
    fun shortenSubjectNameOmitsCourseSuffix() {
        assertEquals("化學", shortenSubjectName("化學"))
        assertEquals("選修物理", shortenSubjectName("選修物理-力學"))
        assertEquals("選修物理", shortenSubjectName("選修物理-電磁學"))
    }

    @Test
    fun sameTermHistoryDoesNotFallBackToPreviousTerm() {
        val structure = listOf(
            YearTermOption(
                text = "113下",
                value = "113_2",
                exams = listOf(
                    ExamOption("第一次段考", "P1"),
                    ExamOption("期末考", "P2"),
                ),
            ),
            YearTermOption(
                text = "114上",
                value = "114_1",
                exams = listOf(ExamOption("期中考1", "E1")),
            ),
        )

        assertNull(structure.sameTermHistorySource("114_1", "E1"))
    }

    @Test
    fun sameTermTrendUsesEveryExamInSelectedYearTerm() {
        val structure = listOf(
            YearTermOption(
                text = "114上",
                value = "114_1",
                exams = listOf(
                    ExamOption("期中考1", "E1"),
                    ExamOption("期中考2", "E2"),
                    ExamOption("期末考", "E3"),
                ),
            ),
        )

        val source = structure.sameTermTrendSource("114_1")

        assertEquals(listOf("E1", "E2", "E3"), source?.historyExams?.map { it.examValue })
    }

    @Test
    fun latestYearTermAndExamPreferNewestOptions() {
        val structure = listOf(
            YearTermOption(
                text = "113下",
                value = "113_2",
                exams = listOf(ExamOption("第一次段考", "E1")),
            ),
            YearTermOption(
                text = "114上",
                value = "114_1",
                exams = listOf(
                    ExamOption("第一次段考", "E1"),
                    ExamOption("第二次段考", "E2"),
                    ExamOption("期末考", "E3"),
                ),
            ),
            YearTermOption(
                text = "113上",
                value = "113_1",
                exams = listOf(ExamOption("期末考", "E3")),
            ),
        )

        val latestYear = structure.latestYearTerm()

        assertEquals("114_1", latestYear?.value)
        assertEquals("E3", latestYear?.latestExam()?.value)
    }

    @Test
    fun comparisonCalculatesAverageRankAndSubjectDeltas() {
        val current = MockGradeSystem.generateReport(StudentScenario.NORMAL)
        val previous = MockGradeSystem.generateReport(
            customScores = listOf(70.0, 78.0, 62.0, 70.0, 70.0, 70.0, 70.0),
            customClassRank = 18.0,
            customAverageScore = 70.0,
        )

        val comparison = buildGradeComparison(current, previous, previousExamName = "第二次段考")

        assertEquals("第二次段考", comparison.previousExamName)
        assertTrue(comparison.averageDelta > 0.0)
        assertEquals(3, comparison.classRankDelta)
        assertEquals(18.0, comparison.subjectComparisons["數學"]?.scoreDelta ?: 0.0, 0.001)
        assertNotNull(buildGradeAnalysis(current, previous, "第二次段考").comparison)
    }

    @Test
    fun gradeTrendKeepsOldToNewOrder() {
        val trend = buildGradeTrend(
            currentExamName = "期末考",
            currentReport = MockGradeSystem.generateReport(customScores = listOf(84.0, 84.0, 84.0, 84.0, 84.0, 84.0, 84.0)),
            previousReports = listOf(
                "第一次段考" to MockGradeSystem.generateReport(customClassRank = 22.0),
                "第二次段考" to MockGradeSystem.generateReport(customClassRank = 18.0),
            ),
        )

        assertEquals(listOf("第一次段考", "第二次段考", "期末考"), trend.points.map { it.examName })
        assertEquals(3, trend.points.size)
    }

    @Test
    fun weightedAverageUsesReportedAverageInsteadOfCalculatingFromSubjects() {
        val report = MockGradeSystem.generateReport(customAverageScore = 12.34)

        assertEquals(12.34, report.weightedAverage(), 0.001)
        assertEquals(12.34, buildGradeAnalysis(report).weightedAverage, 0.001)
    }

    @Test
    fun missingReportedAverageDoesNotFallBackToSubjectCalculation() {
        val report = MockGradeSystem.generateReport()

        assertEquals(0.0, report.copy(examSummary = null).weightedAverage(), 0.001)
        assertEquals(
            0.0,
            report.copy(examSummary = report.examSummary!!.copy(averageScoreDisplay = "")).weightedAverage(),
            0.001,
        )
    }

    @Test
    fun weightedAverageUsesAdjustedScoresAndIncludedSubjects() {
        val report = MockGradeSystem.generateReport(StudentScenario.NORMAL)
        val includedSubjects = setOf("國文", "數學", "社會")
        val adjustedScores = mapOf(
            "國文" to 88.0,
            "數學" to 84.0,
            "社會" to 75.0,
        )

        val activeSubjects = report.subjects.filter { cleanSubjectName(it.subjectName) in includedSubjects }
        val expected = activeSubjects.sumOf { subject ->
            adjustedScores[cleanSubjectName(subject.subjectName)]!!
        } / activeSubjects.size.toDouble()

        assertEquals(
            expected,
            weightedAverageFor(
                subjects = report.subjects,
                adjustedScores = adjustedScores,
                includedSubjects = includedSubjects,
            ),
            0.001,
        )
    }

    @Test
    fun simulatorTotalsAveragesAndSubsetsUseExplicitCombinedCredits() {
        val subjects = MockGradeSystem.generateReport().subjects.take(5).mapIndexed { index, subject ->
            subject.copy(subjectName = "subject$index", scoreDisplay = listOf("50", "67", "58", "77", "80")[index], absent = false, cheating = false)
        }
        val credits = listOf(4, 2, 4, 3, 3).mapIndexed { index, credit -> "subject$index" to credit }.toMap()
        assertEquals(1037.0, weightedTotalFor(subjects, credits = credits), 0.000001)
        assertEquals(64.8125, weightedAverageFor(subjects, credits = credits), 0.000001)
        val adjusted = mapOf("subject2" to 68.0)
        assertEquals(1077.0, weightedTotalFor(subjects, adjusted, credits = credits), 0.000001)
        assertEquals(67.3125, weightedAverageFor(subjects, adjusted, credits = credits), 0.000001)
        assertEquals(471.0, weightedTotalFor(subjects, includedSubjects = setOf("subject3", "subject4"), credits = credits), 0.000001)
        assertEquals(78.5, weightedAverageFor(subjects, includedSubjects = setOf("subject3", "subject4"), credits = credits), 0.000001)
    }

    @Test
    fun weightedTotalUsesSubjectWeightsAdjustedScoresAndIncludedSubjects() {
        val report = MockGradeSystem.generateReport(StudentScenario.NORMAL)
        val includedSubjects = setOf("國文", "數學", "社會")
        val adjustedScores = mapOf(
            "國文" to 88.0,
            "數學" to 84.0,
            "社會" to 75.0,
        )

        val activeSubjects = report.subjects.filter { cleanSubjectName(it.subjectName) in includedSubjects }
        val expected = activeSubjects.sumOf { subject ->
            adjustedScores[cleanSubjectName(subject.subjectName)]!!
        }

        assertEquals(
            expected,
            weightedTotalFor(
                subjects = report.subjects,
                adjustedScores = adjustedScores,
                includedSubjects = includedSubjects,
            ),
            0.001,
        )
    }

    @Test
    fun weightedAverageClampsAdjustedScoresAndHandlesEmptyIncludedGroup() {
        val report = MockGradeSystem.generateReport(StudentScenario.NORMAL)
        val includedSubjects = setOf("國文", "英文")
        val adjustedScores = mapOf(
            "國文" to 150.0,
            "英文" to -10.0,
        )

        val activeSubjects = report.subjects.filter { cleanSubjectName(it.subjectName) in includedSubjects }
        val expected = activeSubjects.sumOf { subject ->
            val score = adjustedScores[cleanSubjectName(subject.subjectName)]!!.coerceIn(0.0, 100.0)
            score
        } / activeSubjects.size.toDouble()

        assertEquals(
            expected,
            weightedAverageFor(report.subjects, adjustedScores, includedSubjects),
            0.001,
        )
        assertEquals(
            0.0,
            weightedAverageFor(report.subjects, includedSubjects = setOf("不存在的科目")),
            0.001,
        )
    }

    @Test
    fun weightedTotalClampsAdjustedScoresAndHandlesEmptyIncludedGroup() {
        val report = MockGradeSystem.generateReport(StudentScenario.NORMAL)
        val includedSubjects = setOf("國文", "英文")
        val adjustedScores = mapOf(
            "國文" to 150.0,
            "英文" to -10.0,
        )

        val activeSubjects = report.subjects.filter { cleanSubjectName(it.subjectName) in includedSubjects }
        val expected = activeSubjects.sumOf { subject ->
            val score = adjustedScores[cleanSubjectName(subject.subjectName)]!!.coerceIn(0.0, 100.0)
            score
        }

        assertEquals(
            expected,
            weightedTotalFor(report.subjects, adjustedScores, includedSubjects),
            0.001,
        )
        assertEquals(
            0.0,
            weightedTotalFor(report.subjects, includedSubjects = setOf("不存在的科目")),
            0.001,
        )
    }

    @Test
    fun zScoreAndStrengthMetricsRankByStandardizedPerformanceWithFallback() {
        val report = FakeData.latestReport()
        val analysis = buildGradeAnalysis(report)
        val metrics = buildSubjectStrengthMetrics(analysis)

        assertTrue(metrics.isNotEmpty())
        assertTrue(metrics.all { it.usesZScore })
        assertEquals("選修數學甲", metrics.first().subject.subjectName)
        assertTrue(metrics.first().value > 1.0)

        // When standards lack standardDeviation, fall back cleanly to class average diff
        val noSdReport = report.copy(standards = report.standards.map { it.copy(standardDeviation = null) })
        val fallbackMetrics = buildSubjectStrengthMetrics(buildGradeAnalysis(noSdReport))
        assertTrue(fallbackMetrics.all { !it.usesZScore })
        assertEquals("選修數學甲", fallbackMetrics.first().subject.subjectName)
    }

    @Test
    fun difficultySummaryIdentifiesHardestEasiestAndHighestSpread() {
        val report = FakeData.latestReport()
        val summary = buildExamDifficultySummary(buildGradeAnalysis(report))

        assertNotNull(summary)
        assertEquals("選修數學甲", summary!!.hardestSubject?.subjectName)
        assertEquals("地理", summary.easiestSubject?.subjectName)
        assertEquals("選修數學甲", summary.highestSpreadSubject?.subjectName)
        assertEquals(14.2, summary.highestSpread ?: 0.0, 0.001)
    }

    @Test
    fun improvementImpactsPrioritizeCreditsAndTargetGapSafely() {
        val report = FakeData.latestReport()
        val analysis = buildGradeAnalysis(report)
        val credits = SimulatorCredits.defaultCredits(report.subjects)!!

        val impacts = buildImprovementImpacts(analysis, credits, limit = 3)
        assertEquals(3, impacts.size)
        assertTrue(impacts[0].potentialAverageGain >= impacts[1].potentialAverageGain)
        assertTrue(impacts.all { it.averageGainPer10Points > 0.0 })
        // Subjects below a standard target (國文 / 英文 / 化學) must outrank already-above-頂標 選修數學甲
        assertTrue(impacts.none { it.targetLabel.startsWith("滿分") })
        assertTrue(impacts.none { it.subject.subjectName == "選修數學甲" })
        impacts.forEach { impact ->
            val calculation = SimulatorCredits.calculate(
                report.subjects,
                credits,
                mapOf(cleanSubjectName(impact.subject.subjectName) to impact.simulatedScore.toBigDecimal()),
            )
            assertEquals(requireNotNull(calculation.weightedAverage).toDouble(), impact.projectedAverage, 0.0001)
        }

        assertTrue(buildImprovementImpacts(analysis, emptyMap()).isEmpty())
        assertTrue(buildImprovementImpacts(analysis, mapOf("國文" to 4)).isEmpty())
    }

    @Test
    fun improvementImpactsMatchExactReferenceAcrossSubjectCountsAndValidationBoundaries() {
        val template = buildGradeAnalysis(FakeData.latestReport())
        for (count in listOf(7, 32, 64)) {
            val analysis = template.copy(
                subjects = List(count) { index ->
                    val source = template.subjects[index % template.subjects.size]
                    val exactScore = when (index % 8) {
                        0 -> "59.99999999"
                        1 -> "60.00000001"
                        2 -> "73.12345678"
                        3 -> "99.95000001"
                        else -> "${68 + index % 29}.${(index * 1234567 % 100000000).toString().padStart(8, '0')}"
                    }
                    source.copy(
                        subject = source.subject.copy(
                            subjectName = "科目$index",
                            score = exactScore.toDouble(),
                            scoreDisplay = exactScore,
                            absent = false,
                            cheating = false,
                        ),
                    )
                },
            )
            val credits = analysis.subjects.mapIndexed { index, item ->
                item.subject.subjectName to (index % SimulatorCredits.MAX_CREDITS + 1)
            }.toMap()

            assertEquals(
                "subject count=$count",
                referenceImprovementImpacts(analysis, credits),
                buildImprovementImpacts(analysis, credits),
            )
        }

        val reportAnalysis = buildGradeAnalysis(FakeData.latestReport())
        val reportCredits = SimulatorCredits.defaultCredits(FakeData.latestReport().subjects)!!
        assertTrue(buildImprovementImpacts(reportAnalysis, reportCredits + ("額外科目" to 1)).isEmpty())
        assertTrue(buildImprovementImpacts(reportAnalysis, reportCredits + ("國文" to 5)).isEmpty())

        val invalidScoreAnalysis = reportAnalysis.copy(
            subjects = reportAnalysis.subjects.mapIndexed { index, item ->
                if (index == 0) item.copy(subject = item.subject.copy(scoreDisplay = "無效分數")) else item
            },
        )
        assertTrue(buildImprovementImpacts(invalidScoreAnalysis, reportCredits).isEmpty())

        val tooManySubjects = reportAnalysis.copy(
            subjects = List(SimulatorCredits.MAX_SUBJECTS + 1) { index ->
                val source = reportAnalysis.subjects[index % reportAnalysis.subjects.size]
                source.copy(subject = source.subject.copy(subjectName = "超量科目$index"))
            },
        )
        val tooManyCredits = tooManySubjects.subjects.associate { it.subject.subjectName to 1 }
        assertTrue(buildImprovementImpacts(tooManySubjects, tooManyCredits).isEmpty())
    }

    @Test
    fun improvementImpactsMatchExactReferenceAtScoreEdgesAndKeepStableTies() {
        val template = buildGradeAnalysis(FakeData.latestReport())
        val sample = template.subjects.first()
        val scoreDisplays = listOf(
            "0", "0", "0", "0.00000001", "59.5", "59.50000001", "59.99999999",
            "60.0", "60.00000001", "99.5", "99.50000001", "99.94999999",
            "99.95", "99.95000001", "100.0",
        )
        val analysis = template.copy(
            subjects = scoreDisplays.mapIndexed { index, scoreDisplay ->
                sample.copy(
                    standard = null,
                    subject = sample.subject.copy(
                        subjectName = "邊界科目$index",
                        scoreDisplay = scoreDisplay,
                        score = scoreDisplay.toDouble(),
                        classAverageDisplay = "",
                        classAverage = null,
                        absent = false,
                        cheating = false,
                    ),
                )
            },
        )
        val credits = analysis.subjects.mapIndexed { index, item ->
            item.subject.subjectName to if (index < 3) 4 else index % SimulatorCredits.MAX_CREDITS + 1
        }.toMap()

        val expected = referenceImprovementImpacts(analysis, credits, limit = scoreDisplays.size)
        val actual = buildImprovementImpacts(analysis, credits, limit = scoreDisplays.size)
        val includedNames = actual.map { it.subject.subjectName }.toSet()

        assertEquals(expected, actual)
        assertEquals(
            listOf("邊界科目0", "邊界科目1", "邊界科目2"),
            actual.take(3).map { it.subject.subjectName },
        )
        assertTrue("A gap of exactly 0.5 must be included", "邊界科目4" in includedNames)
        assertFalse("A gap just below 0.5 must be excluded", "邊界科目5" in includedNames)
        assertFalse("A score within 0.5 of full marks must be excluded", "邊界科目11" in includedNames)
        assertFalse("Scores at or above 99.95 must be skipped", (12..14).any { "邊界科目$it" in includedNames })
        assertTrue("A 99.5 score has an inclusive 0.5 gap to full marks", "邊界科目9" in includedNames)
        assertFalse("A gap just below 0.5 to full marks must be excluded", "邊界科目10" in includedNames)
    }

    private fun referenceImprovementImpacts(
        analysis: GradeAnalysis,
        appliedCredits: Map<String, Int>,
        limit: Int = 3,
    ): List<ImprovementImpactItem> {
        if (appliedCredits.isEmpty()) return emptyList()
        val subjects = analysis.subjects.map { it.subject }
        if (subjects.any { cleanSubjectName(it.subjectName) !in appliedCredits }) return emptyList()
        val baseline = SimulatorCredits.calculate(subjects, appliedCredits)
        val currentAverage = baseline.weightedAverage ?: return emptyList()

        return analysis.subjects.mapNotNull { item ->
            val subject = item.subject
            val subjectKey = cleanSubjectName(subject.subjectName)
            val credit = appliedCredits.getValue(subjectKey)
            val score = subject.scoreValue
            if (score >= 99.95) return@mapNotNull null
            val standard = item.standard
            val (targetName, targetScore, isStretchTarget) = when {
                score < 60.0 -> Triple("及格", 60.0, false)
                standard?.average != null && score < standard.average -> Triple("均標", standard.average, false)
                standard?.front != null && score < standard.front -> Triple("前標", standard.front, false)
                standard?.top != null && score < standard.top -> Triple("頂標", standard.top, false)
                subject.hasValidClassAverage() && score < subject.classAverageValue ->
                    Triple("班均", subject.classAverageValue, false)
                else -> Triple("滿分", 100.0, true)
            }
            val gap = (targetScore - score).coerceAtLeast(0.0)
            if (gap < 0.5 || targetScore !in 0.0..100.0) return@mapNotNull null
            val simulatedScore = ceil(targetScore).toInt()
            val projectedAverage = SimulatorCredits.calculate(
                subjects, appliedCredits, mapOf(subjectKey to simulatedScore.toBigDecimal()),
            ).weightedAverage ?: return@mapNotNull null
            isStretchTarget to ImprovementImpactItem(
                subject = subject,
                credit = credit,
                averageGainPer10Points = 10.0 * credit / baseline.totalCredits,
                targetLabel = "$targetName ${targetScore.toString().removeSuffix(".0")}",
                targetScore = targetScore,
                simulatedScore = simulatedScore,
                gapToTarget = gap,
                potentialAverageGain = (projectedAverage - currentAverage).toDouble(),
                projectedAverage = projectedAverage.toDouble(),
            )
        }.sortedWith(
            compareBy<Pair<Boolean, ImprovementImpactItem>> { it.first }
                .thenByDescending { it.second.potentialAverageGain }
                .thenByDescending { it.second.credit }
                .thenBy { it.second.subject.scoreValue },
        ).map { it.second }.take(limit)
    }

    @Test
    fun examPairComparisonMatchesRenamedSubjectsAndDetectsRelativeProgress() {
        val base = FakeData.previousReport() // 數學A = 82 (avg 70.5)
        val target = FakeData.latestReport() // 選修數學甲 = 92 (avg 70.5)
        val pair = buildExamPairComparison("第二次段考", base, "期末考", target)

        assertTrue((pair.averageDelta ?: 0.0) > 0.0)
        assertEquals(7, pair.classRankDelta)
        val mathDiff = pair.subjectDiffs.first { it.subjectName == "選修數學甲" }
        assertEquals("數學A", mathDiff.baseSubjectName)
        assertEquals(10.0, mathDiff.scoreDelta ?: 0.0, 0.001)

        // Harder exam: score drops 2 points, class average drops 8 points -> relative progress!
        val harderTarget = target.copy(
            subjects = target.subjects.map {
                if (it.subjectName == "國文") it.copy(
                    scoreDisplay = "74.00",
                    score = 74.0,
                    classAverageDisplay = "68.20",
                    classAverage = 68.2,
                ) else it
            },
        )
        val relativePair = buildExamPairComparison("第二次段考", base, "模擬更難考", harderTarget)
        val chinese = relativePair.subjectDiffs.first { it.subjectName == "國文" }
        assertEquals("分數下降，相對進步", chinese.relativeInsight)
    }

    @Test
    fun previousExamComparisonSkipsMissingScoresButKeepsPublishedZero() {
        val previous = FakeData.previousReport()
        val current = FakeData.latestReport()
        val previousSubject = previous.subjects.first().copy(scoreDisplay = "0", score = 0.0)
        val currentSubject = current.subjects.first()
        val previousWithZero = previous.copy(subjects = listOf(previousSubject))
        val currentWithMissing = current.copy(subjects = listOf(currentSubject.copy(absent = true)))
        val previousWithMissing = previous.copy(subjects = listOf(previousSubject.copy(scoreDisplay = "缺考")))

        assertTrue(buildGradeComparison(current, previousWithMissing, "上一考").subjectComparisons.isEmpty())
        assertTrue(buildGradeComparison(currentWithMissing, previousWithZero, "上一考").subjectComparisons.isEmpty())
        val comparison = buildGradeComparison(current, previousWithZero, "上一考").subjectComparisons.values.single()
        assertEquals(0.0, comparison.previousScore)
        assertEquals(currentSubject.scoreValue, comparison.scoreDelta, 0.001)
    }

    @Test
    fun examPairIncludesBothExclusiveSubjectsAndDistinguishesMissingScores() {
        val report = FakeData.latestReport()
        val subject = report.subjects.first()
        val math = subject.copy(subjectName = "數學A")
        val base = report.copy(subjects = listOf(math, subject.copy(subjectName = "地理")))
        val target = report.copy(
            subjects = listOf(
                subject.copy(subjectName = "選修數學甲"),
                math.copy(absent = true),
                subject.copy(subjectName = "化學"),
            ),
        )

        val rows = buildExamPairComparison("基準", base, "對照", target).subjectDiffs.associateBy { it.subjectName }
        val mathRow = rows.getValue("數學A")
        assertTrue(mathRow.isInBase && mathRow.isInTarget)
        assertNull(mathRow.targetScore)
        assertNull(mathRow.scoreDelta)
        assertTrue(rows.getValue("地理").isInBase)
        assertFalse(rows.getValue("地理").isInTarget)
        assertFalse(rows.getValue("化學").isInBase)
        assertTrue(rows.getValue("化學").isInTarget)
        assertFalse(rows.getValue("選修數學甲").isInBase)
        assertEquals(4, rows.size)
    }

    @Test
    fun adjacentExamsTraverseAcrossSemestersInChronologicalOrder() {
        val adjFirst = FakeData.structure.adjacentExams("113_2", "113_2_E1")
        assertNull(adjFirst.previous)
        assertEquals("113_2_E2", adjFirst.next?.examValue)

        val adjBoundary = FakeData.structure.adjacentExams("114_1", "114_1_E1")
        assertEquals("113_2_E3", adjBoundary.previous?.examValue)
        assertEquals("114_1_E2", adjBoundary.next?.examValue)

        val adjLast = FakeData.structure.adjacentExams("114_1", "114_1_E4")
        assertEquals("114_1_E2", adjLast.previous?.examValue)
        assertNull(adjLast.next)
    }

    @Test
    fun isFailingDetectsBelowSixtyScoresEvenWhenServerFlunkFlagIsFalse() {
        val sample = FakeData.latestReport().subjects.first()
        assertTrue(sample.copy(score = 59.0, scoreDisplay = "59.00", flunk = false).isFailing())
        assertTrue(sample.copy(score = 65.0, scoreDisplay = "65.00", flunk = true).isFailing())
        assertFalse(sample.copy(score = 60.0, scoreDisplay = "60.00", flunk = false).isFailing())
        assertFalse(sample.copy(score = null, scoreDisplay = "未公布", flunk = false).isFailing())
        assertFalse(sample.copy(score = 0.0, scoreDisplay = "0", absent = true, flunk = false).isFailing())
    }

    @Test
    fun zScoreRequiresAnActualClassAverage() {
        val report = FakeData.latestReport()
        val subject = report.subjects.first()
        val standard = report.standards.first().copy(average = 70.0, standardDeviation = 10.0)
        val missingAverage = subject.copy(scoreDisplay = "80", score = 80.0, classAverageDisplay = "", classAverage = null)
        assertNull(subjectZScore(missingAverage, standard))
        assertEquals(2.0, subjectZScore(missingAverage.copy(classAverage = 60.0), standard))
    }

    @Test
    fun improvementImpactsRequireUnambiguousSubjectNamesLikeTheSimulator() {
        val report = FakeData.latestReport()
        val subject = report.subjects.first().copy(scoreDisplay = "70", score = 70.0)
        val analysis = buildGradeAnalysis(report.copy(subjects = listOf(
            subject.copy(subjectName = "選修數學"),
            subject.copy(subjectName = "選修<br/>數學"),
            subject.copy(subjectName = "國文"),
        )))
        val impacts = buildImprovementImpacts(analysis, mapOf("選修數學" to 2, "國文" to 4))
        assertTrue(impacts.isEmpty())
    }

    @Test
    fun improvementImpactsIncludeNumericOnlyScores() {
        val report = FakeData.latestReport()
        val chinese = report.subjects.first().copy(scoreDisplay = "", score = 55.0)
        val english = report.subjects[1].copy(scoreDisplay = "78", score = 78.0)
        val analysis = buildGradeAnalysis(report.copy(subjects = listOf(chinese, english)))
        val credits = mapOf(chinese.subjectName to 4, english.subjectName to 4)

        val impact = buildImprovementImpacts(analysis, credits).single { it.subject == chinese }
        assertEquals(60.0, impact.targetScore, 0.001)
        assertEquals(60, impact.simulatedScore)
        assertEquals(69.0, impact.projectedAverage, 0.001)
    }

    @Test
    fun officialFailMarkDoesNotHideAHigherImprovementTarget() {
        val report = FakeData.latestReport()
        val subject = report.subjects.first().copy(scoreDisplay = "65", score = 65.0, flunk = true)
        val standard = report.standards.first { it.subjectName == subject.subjectName }.copy(average = 70.0)
        val analysis = buildGradeAnalysis(report.copy(subjects = listOf(subject), standards = listOf(standard)))

        assertTrue(subject.isFailing())
        val impact = buildImprovementImpacts(analysis, mapOf(subject.subjectName to 4)).single()
        assertEquals(70.0, impact.targetScore, 0.001)
    }

    @Test
    fun fractionalImprovementThresholdUsesTheNextWholeScoreForSimulation() {
        val report = FakeData.latestReport()
        val subject = report.subjects.first()
        val standard = report.standards.first { it.subjectName == subject.subjectName }
            .copy(front = 83.0, top = 90.5)
        val analysis = buildGradeAnalysis(report.copy(subjects = listOf(subject), standards = listOf(standard)))
        val impact = buildImprovementImpacts(analysis, mapOf(subject.subjectName to 4)).single()

        assertEquals("頂標 90.5", impact.targetLabel)
        assertEquals(6.5, impact.gapToTarget, 0.001)
        assertEquals(91, impact.simulatedScore)
        assertEquals(91.0, impact.projectedAverage, 0.001)
    }

    @Test
    fun improvementImpactsRequireValidScoresForAllSubjects() {
        val report = FakeData.latestReport()
        val first = report.subjects.first()
        val second = report.subjects[1]
        val credits = mapOf(first.subjectName to 4, second.subjectName to 4)
        val fullReport = report.copy(subjects = listOf(first, second))
        assertTrue(buildImprovementImpacts(buildGradeAnalysis(fullReport), credits).isNotEmpty())

        val missingScores = listOf(
            second.copy(scoreDisplay = "", score = null),
            second.copy(absent = true),
            second.copy(cheating = true),
        )
        missingScores.forEach { missingScore ->
            val incompleteReport = report.copy(subjects = listOf(first, missingScore))
            assertTrue(buildImprovementImpacts(buildGradeAnalysis(incompleteReport), credits).isEmpty())
        }
    }

    @Test
    fun gradeTrendKeepsUnpublishedAveragesDistinctFromPublishedZero() {
        val report = FakeData.latestReport()
        val summary = requireNotNull(report.examSummary)
        val trend = buildGradeTrend(listOf(
            "第一次段考" to report.copy(examSummary = summary.copy(averageScoreDisplay = "--")),
            "第二次段考" to report.copy(examSummary = summary.copy(averageScoreDisplay = "0")),
        ))
        assertEquals(listOf(null, 0.0), trend.points.map { it.weightedAverage })
    }

    @Test
    fun classRankTrendIncludesExamsWithoutPublishedAverages() {
        val report = FakeData.latestReport()
        val summary = requireNotNull(report.examSummary)
        val trend = buildGradeTrend(listOf(
            "第一次段考" to report.copy(examSummary = summary.copy(averageScoreDisplay = "--", classRank = 14.0)),
            "第二次段考" to report.copy(examSummary = summary.copy(averageScoreDisplay = "82", classRank = null)),
            "期末考" to report.copy(examSummary = summary.copy(averageScoreDisplay = "86", classRank = 7.0)),
        ))

        assertEquals(listOf("第二次段考", "期末考"), trend.points.filter { it.weightedAverage != null }.map { it.examName })
        assertEquals(
            listOf("第一次段考" to 14, "第二次段考" to null, "期末考" to 7),
            trend.publishedPoints.map { it.examName to it.classRank },
        )
    }

    @Test
    fun classDistributionDoesNotMarkAnUnpublishedScoreAsZero() {
        val standard = FakeData.latestReport().standards.first()
        assertTrue(scoreDistributions(null, standard).none { it.isMine })
        assertEquals("0-49", scoreDistributions(0.0, standard).single { it.isMine }.label)
    }

}
