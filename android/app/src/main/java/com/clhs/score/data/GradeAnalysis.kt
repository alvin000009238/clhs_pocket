package com.clhs.score.data

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Immutable
data class PercentileInfo(
    val rank: Int,
    val count: Int,
    val topPercent: Int,
) {
    val rankLabel: String = "$rank/$count"
    val percentLabel: String = "前 $topPercent%"
}

@Immutable
data class SubjectAnalysis(
    val subject: SubjectScore,
    val standard: GradeStandard?,
    val level: String?,
    val standardDistance: String?,
    val distributionSummary: String?,
    val comparison: SubjectComparison?,
    val zScore: Double? = null,
    val classPercentile: PercentileInfo? = null,
    val yearPercentile: PercentileInfo? = null,
)

@Immutable
data class SubjectStrengthMetric(
    val subject: SubjectScore,
    val analysis: SubjectAnalysis,
    val value: Double,
    val usesZScore: Boolean,
)

@Immutable
data class ExamDifficultySummary(
    val hardestSubject: SubjectScore?,
    val easiestSubject: SubjectScore?,
    val highestSpreadSubject: SubjectScore?,
    val highestSpread: Double?,
    val averageSpread: Double?,
)

@Immutable
data class ImprovementImpactItem(
    val subject: SubjectScore,
    val credit: Int,
    val averageGainPer10Points: Double,
    val targetLabel: String,
    val targetScore: Double,
    val simulatedScore: Int,
    val gapToTarget: Double,
    val potentialAverageGain: Double,
    val projectedAverage: Double,
)

@Immutable
data class ExamPairSubjectDiff(
    val subjectName: String,
    val baseSubjectName: String?,
    val isInBase: Boolean,
    val isInTarget: Boolean,
    val targetScore: Double?,
    val baseScore: Double?,
    val scoreDelta: Double?,
    val targetClassAverage: Double?,
    val baseClassAverage: Double?,
    val diffDelta: Double?,
    val targetZScore: Double?,
    val baseZScore: Double?,
    val zScoreDelta: Double?,
    val targetClassRank: Int?,
    val baseClassRank: Int?,
    val classRankDelta: Int?,
    val relativeInsight: String?,
)

@Immutable
data class ExamPairComparison(
    val baseLabel: String,
    val targetLabel: String,
    val baseAverage: Double?,
    val targetAverage: Double?,
    val averageDelta: Double?,
    val baseClassRank: Int?,
    val targetClassRank: Int?,
    val classRankDelta: Int?,
    val baseCategoryRank: Int?,
    val targetCategoryRank: Int?,
    val categoryRankDelta: Int?,
    val subjectDiffs: List<ExamPairSubjectDiff>,
)

@Immutable
data class AdjacentExams(
    val previous: HistoryExamRef? = null,
    val next: HistoryExamRef? = null,
)

@Immutable
data class GradeAnalysis(
    val weightedAverage: Double,
    val highestScore: Double?,
    val classPercentile: PercentileInfo?,
    val categoryPercentile: PercentileInfo?,
    val strengths: List<SubjectScore>,
    val weaknesses: List<SubjectScore>,
    val summaryText: String,
    val comparison: GradeComparison?,
    val subjects: List<SubjectAnalysis>,
)

@Immutable
data class GradeTrendPoint(
    val examName: String,
    val weightedAverage: Double?,
    val classRank: Int?,
    val highestScore: Double?,
)

@Immutable
data class GradeTrend(
    val points: List<GradeTrendPoint>,
) {
    val publishedPoints = points.filter { it.weightedAverage != null || it.classRank != null }
}

@Immutable
data class HistoryExamRef(
    val yearTerm: YearTermOption,
    val exam: ExamOption,
) {
    val yearValue: String = yearTerm.value
    val examValue: String = exam.value
    val examName: String = exam.text
}

@Immutable
data class SimulationHistorySource(
    val yearTerm: YearTermOption,
    val exams: List<ExamOption>,
) {
    val historyExams: List<HistoryExamRef> = exams.map { HistoryExamRef(yearTerm, it) }
    val label: String = "同學期前 ${exams.size} 次考試"
}

@Immutable
data class GradeComparison(
    val previousExamName: String,
    val averageDelta: Double,
    val highestScoreDelta: Double?,
    val classRankDelta: Int?,
    val categoryRankDelta: Int?,
    val subjectComparisons: Map<String, SubjectComparison>,
) {
    val summaryText: String
        get() {
            val averageText = deltaText("平均", averageDelta, unit = "分")
            val rankText = classRankDelta?.let { rankDeltaText("班排", it) }
            return listOfNotNull(averageText, rankText).joinToString("，").ifBlank {
                "已載入上一考比較"
            }
        }
}

@Immutable
data class SubjectComparison(
    val subjectName: String,
    val scoreDelta: Double,
    val previousScore: Double? = null,
    val previousClassAverage: Double? = null,
    val diffDelta: Double? = null,
)

fun SubjectScore.hasValidScore(): Boolean =
    !absent && !cheating && (scoreDisplay.toDoubleOrNull() != null || (scoreDisplay.isBlank() && score != null))

fun SubjectScore.isFailing(): Boolean =
    flunk || (hasValidScore() && scoreValue < 60.0)

fun SubjectScore.hasValidClassAverage(): Boolean =
    classAverageDisplay.toDoubleOrNull() != null || (classAverageDisplay.isBlank() && classAverage != null)

fun subjectZScore(subject: SubjectScore, standard: GradeStandard?): Double? {
    if (!subject.hasValidScore()) return null
    val sd = standard?.standardDeviation?.takeIf { it > 0.0 && it.isFinite() } ?: return null
    if (!subject.hasValidClassAverage()) return null
    val mean = subject.classAverageValue.takeIf { it.isFinite() } ?: return null
    return (subject.scoreValue - mean) / sd
}

fun buildGradeAnalysis(
    report: GradeReport,
    comparisonReport: GradeReport? = null,
    previousExamName: String? = null,
): GradeAnalysis {
    val comparison = comparisonReport?.let {
        buildGradeComparison(
            current = report,
            previous = it,
            previousExamName = previousExamName ?: it.examSummary?.examName.orEmpty().ifBlank { "上一考" },
        )
    }
    val subjectComparisons = comparison?.subjectComparisons.orEmpty()
    val subjectAnalyses = report.subjects.mapIndexed { index, subject ->
        val standard = report.standardFor(subject, index)
        val hasValidScore = subject.hasValidScore()
        SubjectAnalysis(
            subject = subject,
            standard = standard,
            level = standard?.takeIf { hasValidScore }?.let { gradeLevel(subject.scoreValue, it) },
            standardDistance = standard?.takeIf { hasValidScore }?.let { standardDistance(subject.scoreValue, it) },
            distributionSummary = standard?.takeIf { hasValidScore }?.let { distributionSummary(subject.scoreValue, it) },
            comparison = subjectComparisons[cleanSubjectName(subject.subjectName)],
            zScore = subjectZScore(subject, standard),
            classPercentile = percentile(subject.classRank?.toDouble(), subject.classRankCount),
            yearPercentile = percentile(subject.yearRank?.toDouble(), subject.yearRankCount),
        )
    }
    val strengths = report.subjects
        .filter { it.hasValidScore() && it.hasValidClassAverage() && it.diffValue >= 1.0 }
        .sortedByDescending { it.diffValue }
        .take(2)
    val weaknesses = report.subjects
        .filter { it.hasValidScore() && it.hasValidClassAverage() && it.diffValue <= -1.0 }
        .sortedBy { it.diffValue }
        .take(2)

    return GradeAnalysis(
        weightedAverage = report.weightedAverage(),
        highestScore = report.highestScore(),
        classPercentile = percentile(report.examSummary?.classRank, report.examSummary?.classCount),
        categoryPercentile = percentile(report.examSummary?.categoryRank, report.examSummary?.categoryRankCount),
        strengths = strengths,
        weaknesses = weaknesses,
        summaryText = summaryText(report, strengths, weaknesses, comparison),
        comparison = comparison,
        subjects = subjectAnalyses,
    )
}

fun buildGradeComparison(
    current: GradeReport,
    previous: GradeReport,
    previousExamName: String,
): GradeComparison {
    val previousBySubject = previous.subjects.associateBy { cleanSubjectName(it.subjectName) }
    val subjectComparisons = current.subjects.mapNotNull { subject ->
        val key = cleanSubjectName(subject.subjectName)
        val previousSubject = previousBySubject[key] ?: return@mapNotNull null
        if (!subject.hasValidScore() || !previousSubject.hasValidScore()) return@mapNotNull null
        val diffDelta = if (subject.hasValidClassAverage() && previousSubject.hasValidClassAverage()) {
            subject.diffValue - previousSubject.diffValue
        } else null
        key to SubjectComparison(
            subjectName = subject.subjectName,
            scoreDelta = subject.scoreValue - previousSubject.scoreValue,
            previousScore = previousSubject.scoreValue,
            previousClassAverage = previousSubject.takeIf { it.hasValidClassAverage() }?.classAverageValue,
            diffDelta = diffDelta,
        )
    }.toMap()
    return GradeComparison(
        previousExamName = previousExamName,
        averageDelta = current.weightedAverage() - previous.weightedAverage(),
        highestScoreDelta = current.highestScore()?.let { currentHigh ->
            previous.highestScore()?.let { previousHigh -> currentHigh - previousHigh }
        },
        classRankDelta = rankDelta(current.examSummary?.classRank, previous.examSummary?.classRank),
        categoryRankDelta = rankDelta(current.examSummary?.categoryRank, previous.examSummary?.categoryRank),
        subjectComparisons = subjectComparisons,
    )
}

fun percentile(rank: Double?, count: Int?): PercentileInfo? {
    if (rank == null || count == null || count <= 0) return null
    val rankInt = rank.toInt()
    if (rankInt <= 0) return null
    val topPercent = ((rank / count) * 100.0).roundToInt().coerceIn(1, 100)
    return PercentileInfo(rank = rankInt, count = count, topPercent = topPercent)
}

fun YearTermOption.previousExamsOf(examValue: String?, limit: Int = 2): List<ExamOption> {
    if (examValue.isNullOrBlank() || limit <= 0) return emptyList()
    val index = exams.indexOfFirst { it.value == examValue }
    if (index <= 0) return emptyList()
    return exams.subList(max(0, index - limit), index)
}

fun List<YearTermOption>.sameTermHistorySource(
    yearValue: String?,
    examValue: String?,
): SimulationHistorySource? {
    if (yearValue.isNullOrBlank()) return null
    val current = firstOrNull { it.value == yearValue } ?: return null
    val sameTermExams = current.previousExamsOf(examValue, limit = Int.MAX_VALUE)
    if (sameTermExams.isEmpty()) return null
    return SimulationHistorySource(
        yearTerm = current,
        exams = sameTermExams,
    )
}

fun List<YearTermOption>.sameTermTrendSource(
    yearValue: String?,
): SimulationHistorySource? {
    if (yearValue.isNullOrBlank()) return null
    val current = firstOrNull { it.value == yearValue } ?: return null
    if (current.exams.size < 2) return null
    return SimulationHistorySource(
        yearTerm = current,
        exams = current.exams,
    )
}

fun List<YearTermOption>.latestYearTerm(): YearTermOption? =
    maxWithOrNull(
        compareBy(
            { option -> parseYearTerm(option.value, defaultYear = "0", defaultTerm = "0").first.toIntOrNull() ?: 0 },
            { option -> parseYearTerm(option.value, defaultYear = "0", defaultTerm = "0").second.toIntOrNull() ?: 0 },
        ),
    )

fun YearTermOption.latestExam(): ExamOption? = exams.lastOrNull()

fun buildGradeTrend(
    currentExamName: String,
    currentReport: GradeReport,
    previousReports: List<Pair<String, GradeReport>>,
): GradeTrend {
    val previousPoints = previousReports.map { (examName, report) ->
        report.toTrendPoint(examName)
    }
    return GradeTrend(points = previousPoints + currentReport.toTrendPoint(currentExamName))
}

fun buildGradeTrend(
    reports: List<Pair<String, GradeReport>>,
): GradeTrend = GradeTrend(
    points = reports.map { (examName, report) -> report.toTrendPoint(examName) },
)

fun deltaText(label: String, delta: Double, unit: String = ""): String {
    val normalized = if (abs(delta) < 0.05) 0.0 else delta
    val direction = if (normalized > 0.0) "+" else ""
    return "$label $direction${"%.1f".format(normalized)}$unit"
}

fun rankDeltaText(label: String, delta: Int): String = when {
    delta > 0 -> "${label}進步 $delta 名"
    delta < 0 -> "${label}退步 ${abs(delta)} 名"
    else -> "${label}持平"
}

private fun rankDelta(current: Double?, previous: Double?): Int? {
    if (current == null || previous == null) return null
    return previous.toInt() - current.toInt()
}

private fun YearTermOption.sortKey(): Pair<Int, Int> {
    val (year, term) = parseYearTerm(value, defaultYear = "0", defaultTerm = "0")
    return (year.toIntOrNull() ?: 0) to (term.toIntOrNull() ?: 0)
}

fun weightedAverageFor(
    subjects: List<SubjectScore>,
    adjustedScores: Map<String, Double> = emptyMap(),
    includedSubjects: Set<String>? = null,
    credits: Map<String, Int> = emptyMap(),
): Double = simulatorCalculation(subjects, adjustedScores, includedSubjects, credits).weightedAverage?.toDouble() ?: 0.0

fun weightedTotalFor(
    subjects: List<SubjectScore>,
    adjustedScores: Map<String, Double> = emptyMap(),
    includedSubjects: Set<String>? = null,
    credits: Map<String, Int> = emptyMap(),
): Double = simulatorCalculation(subjects, adjustedScores, includedSubjects, credits).weightedTotal?.toDouble() ?: 0.0

private fun simulatorCalculation(
    subjects: List<SubjectScore>,
    adjustedScores: Map<String, Double>,
    includedSubjects: Set<String>?,
    credits: Map<String, Int>,
): SimulatorCredits.Calculation {
    val active = activeWeightedSubjects(subjects, includedSubjects)
    val names = active.mapTo(mutableSetOf()) { cleanSubjectName(it.subjectName) }
    val includedScores = adjustedScores.filterKeys { it in names && (credits[it] ?: 1) > 0 }
    if (includedScores.values.any { !it.isFinite() }) return SimulatorCredits.Calculation(issue = SimulatorCredits.Issue.INVALID_SCORE)
    return SimulatorCredits.calculate(
        active,
        credits.filterKeys { it in names },
        includedScores.mapValues { BigDecimal.valueOf(it.value.coerceIn(0.0, 100.0)).setScale(8, RoundingMode.HALF_UP) },
    )
}

fun requiredSimulatorAverage(
    targetTotalPoints: BigDecimal,
    lockedPoints: BigDecimal,
    unlockedCredits: Int,
): BigDecimal? = if (unlockedCredits > 0) {
    (targetTotalPoints - lockedPoints).divide(BigDecimal(unlockedCredits), 2, RoundingMode.CEILING)
} else null

private fun activeWeightedSubjects(
    subjects: List<SubjectScore>,
    includedSubjects: Set<String>?,
): List<SubjectScore> {
    return if (includedSubjects != null) {
        subjects.filter { cleanSubjectName(it.subjectName) in includedSubjects }
    } else {
        subjects
    }
}


private fun GradeReport.toTrendPoint(examName: String): GradeTrendPoint = GradeTrendPoint(
    examName = examName.ifBlank { examSummary?.examName.orEmpty().ifBlank { "考試" } },
    weightedAverage = examSummary?.averageScoreDisplay?.toDoubleOrNull()?.takeIf { it.isFinite() },
    classRank = examSummary?.classRank?.toInt(),
    highestScore = highestScore(),
)

private fun summaryText(
    report: GradeReport,
    strengths: List<SubjectScore>,
    weaknesses: List<SubjectScore>,
    comparison: GradeComparison?,
): String {
    val classRank = percentile(report.examSummary?.classRank, report.examSummary?.classCount)
    val rankPart = classRank?.let { "本次班排 ${it.rankLabel}" }
        ?: "本次加權平均 ${"%.1f".format(report.weightedAverage())}"
    val levelPart = classRank?.let { "整體屬${performanceLevel(it.topPercent)}" }
    val strengthPart = strengths.takeIf { it.isNotEmpty() }?.let {
        "優勢科目為${subjectListText(it)}"
    }
    val weaknessPart = weaknesses.takeIf { it.isNotEmpty() }?.let {
        "待加強為${subjectListText(it)}"
    }
    val comparePart = comparison?.let {
        if (it.averageDelta > 0.05) "較上一考進步 ${"%.1f".format(it.averageDelta)} 分"
        else if (it.averageDelta < -0.05) "較上一考下降 ${"%.1f".format(abs(it.averageDelta))} 分"
        else "與上一考表現接近"
    }
    return listOfNotNull(rankPart, levelPart, strengthPart, weaknessPart, comparePart)
        .joinToString("，")
        .plus("。")
}

private fun performanceLevel(topPercent: Int): String = when {
    topPercent <= 25 -> "班級前段"
    topPercent <= 50 -> "中上"
    topPercent <= 75 -> "中段"
    else -> "需要加強"
}

private fun subjectListText(subjects: List<SubjectScore>): String =
    subjects.joinToString("與") { shortenSubjectName(it.subjectName) }

private fun standardDistance(score: Double, standard: GradeStandard): String {
    val top = standard.top
    val front = standard.front
    val average = standard.average
    val back = standard.back
    return when {
        top != null && score >= top -> "已達頂標以上"
        top != null && front != null && score >= front -> "距頂標 ${"%.1f".format(top - score)} 分"
        front != null && score < front && average != null && score >= average -> "距前標 ${"%.1f".format(front - score)} 分"
        average != null && score < average && back != null && score >= back -> "距均標 ${"%.1f".format(average - score)} 分"
        back != null && score < back -> "低於後標 ${"%.1f".format(back - score)} 分"
        else -> "落點資料不足"
    }
}

private fun distributionSummary(score: Double, standard: GradeStandard): String {
    val mine = scoreDistributions(score, standard).firstOrNull { it.isMine } ?: return "分佈資料不足"
    val medianText = standard.average?.let {
        if (score >= it) "高於均標" else "低於均標"
    } ?: "均標資料不足"
    return "位於 ${mine.label}，該級距 ${mine.count} 人，$medianText"
}

fun buildSubjectStrengthMetrics(analysis: GradeAnalysis): List<SubjectStrengthMetric> {
    val valid = analysis.subjects.filter { it.subject.hasValidScore() }
    if (valid.isEmpty()) return emptyList()
    val withZ = valid.mapNotNull { item -> item.zScore?.let { item to it } }
    val useZScore = withZ.size >= 2 && withZ.size == valid.size
    return if (useZScore) {
        withZ.map { (item, z) ->
            SubjectStrengthMetric(item.subject, item, z, usesZScore = true)
        }.sortedByDescending { it.value }
    } else {
        valid.filter { it.subject.hasValidClassAverage() }.map { item ->
            SubjectStrengthMetric(item.subject, item, item.subject.diffValue, usesZScore = false)
        }.sortedByDescending { it.value }
    }
}

fun buildExamDifficultySummary(analysis: GradeAnalysis): ExamDifficultySummary? {
    val withAvg = analysis.subjects.filter { it.subject.hasValidClassAverage() }
    val withSd = analysis.subjects.mapNotNull { item ->
        val sd = item.standard?.standardDeviation?.takeIf { it > 0.0 && it.isFinite() } ?: return@mapNotNull null
        item.subject to sd
    }
    if (withAvg.isEmpty() && withSd.isEmpty()) return null
    val hardest = withAvg.minByOrNull { it.subject.classAverageValue }?.subject
    val easiest = withAvg.maxByOrNull { it.subject.classAverageValue }?.subject
    val highestSpreadEntry = withSd.maxByOrNull { it.second }
    val avgSpread = withSd.takeIf { it.isNotEmpty() }?.let { list ->
        list.sumOf { it.second } / list.size.toDouble()
    }
    return ExamDifficultySummary(
        hardestSubject = hardest,
        easiestSubject = easiest,
        highestSpreadSubject = highestSpreadEntry?.first,
        highestSpread = highestSpreadEntry?.second,
        averageSpread = avgSpread,
    )
}

fun buildImprovementImpacts(
    analysis: GradeAnalysis,
    appliedCredits: Map<String, Int>,
    limit: Int = 3,
): List<ImprovementImpactItem> {
    if (appliedCredits.isEmpty()) return emptyList()
    val subjects = analysis.subjects.map { it.subject }
    if (subjects.any { cleanSubjectName(it.subjectName) !in appliedCredits }) return emptyList()
    val baseline = SimulatorCredits.calculate(subjects, appliedCredits)
    val currentAverage = baseline.weightedAverage ?: return emptyList()
    val baselineWeightedTotal = baseline.weightedTotal ?: return emptyList()
    val totalCredits = baseline.totalCredits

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
        // The baseline calculation has already validated every score, name, and credit.
        // Replace this subject's exact contribution instead of recalculating every subject.
        val originalScore = SimulatorCredits.subjectScore(subject) ?: return@mapNotNull null
        val projectedAverage = baselineWeightedTotal
            .add(
                BigDecimal(simulatedScore).subtract(originalScore)
                    .multiply(BigDecimal.valueOf(credit.toLong())),
            )
            // Keep SimulatorCredits.calculate's 12-place HALF_UP average contract.
            .divide(BigDecimal(totalCredits), 12, RoundingMode.HALF_UP)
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

fun buildExamPairComparison(
    baseLabel: String,
    base: GradeReport,
    targetLabel: String,
    target: GradeReport,
): ExamPairComparison {
    val baseNames = base.subjects.map { cleanSubjectName(it.subjectName) }
    val targetNames = target.subjects.map { cleanSubjectName(it.subjectName) }
    val baseByExact = baseNames.indices.groupBy { baseNames[it] }
    val targetByExact = targetNames.indices.groupBy { targetNames[it] }
    val baseIndexByTarget = mutableMapOf<Int, Int>()
    for ((name, targetIndices) in targetByExact) {
        val baseIndices = baseByExact[name] ?: continue
        targetIndices.zip(baseIndices).forEach { (targetIndex, baseIndex) ->
            baseIndexByTarget[targetIndex] = baseIndex
        }
    }

    val exactBaseIndices = baseIndexByTarget.values.toSet()
    val remainingBaseByFamily = baseNames.indices.filterNot { it in exactBaseIndices }
        .groupBy { getSubjectBaseName(baseNames[it].substringBefore("-")) }
    val remainingTargetByFamily = targetNames.indices.filterNot { it in baseIndexByTarget }
        .groupBy { getSubjectBaseName(targetNames[it].substringBefore("-")) }
    for ((family, targetIndices) in remainingTargetByFamily) {
        val baseIndex = remainingBaseByFamily[family]?.singleOrNull() ?: continue
        val targetIndex = targetIndices.singleOrNull() ?: continue
        baseIndexByTarget[targetIndex] = baseIndex
    }

    val matchedBaseIndices = baseIndexByTarget.values.toSet()
    val subjectPairs = target.subjects.indices.map { baseIndexByTarget[it] to it } +
        base.subjects.indices.filterNot { it in matchedBaseIndices }.map { it to null }
    val diffs = subjectPairs.map { (baseIndex, targetIndex) ->
        val baseSubject = baseIndex?.let(base.subjects::get)
        val targetSubject = targetIndex?.let(target.subjects::get)
        val baseStandard = baseIndex?.let { base.standardFor(base.subjects[it], it) }
        val targetStandard = targetIndex?.let { target.standardFor(target.subjects[it], it) }

        val targetScore = targetSubject?.takeIf { it.hasValidScore() }?.scoreValue
        val baseScore = baseSubject?.takeIf { it.hasValidScore() }?.scoreValue
        val scoreDelta = if (targetScore != null && baseScore != null) targetScore - baseScore else null

        val targetAvg = targetSubject?.takeIf { it.hasValidClassAverage() }?.classAverageValue
        val baseAvg = baseSubject?.takeIf { it.hasValidClassAverage() }?.classAverageValue
        val diffDelta = if (targetScore != null && targetAvg != null && baseScore != null && baseAvg != null) {
            (targetScore - targetAvg) - (baseScore - baseAvg)
        } else null

        val targetZ = targetSubject?.let { subjectZScore(it, targetStandard) }
        val baseZ = baseSubject?.let { subjectZScore(it, baseStandard) }
        val zDelta = if (targetZ != null && baseZ != null) targetZ - baseZ else null

        val rankDelta = if (targetSubject?.classRank != null && baseSubject?.classRank != null) {
            baseSubject.classRank - targetSubject.classRank
        } else null

        val insight = when {
            scoreDelta != null && diffDelta != null && scoreDelta < -0.5 && diffDelta > 1.0 -> "分數下降，相對進步"
            scoreDelta != null && diffDelta != null && scoreDelta > 0.5 && diffDelta < -1.0 -> "分數上升，相對回落"
            scoreDelta != null && diffDelta != null && scoreDelta > 2.0 && diffDelta > 1.0 -> "分數與相對表現同步提升"
            scoreDelta != null && diffDelta != null && scoreDelta < -2.0 && diffDelta < -1.0 -> "分數與相對表現同步下滑"
            else -> null
        }

        val baseName = baseSubject?.displayName
        val targetName = targetSubject?.displayName
        ExamPairSubjectDiff(
            subjectName = targetName ?: requireNotNull(baseName),
            baseSubjectName = baseName?.takeIf { targetName != null && it != targetName },
            isInBase = baseSubject != null,
            isInTarget = targetSubject != null,
            targetScore = targetScore,
            baseScore = baseScore,
            scoreDelta = scoreDelta,
            targetClassAverage = targetAvg,
            baseClassAverage = baseAvg,
            diffDelta = diffDelta,
            targetZScore = targetZ,
            baseZScore = baseZ,
            zScoreDelta = zDelta,
            targetClassRank = targetSubject?.classRank,
            baseClassRank = baseSubject?.classRank,
            classRankDelta = rankDelta,
            relativeInsight = insight,
        )
    }

    val baseAvg = base.examSummary?.averageScoreDisplay?.toDoubleOrNull()
    val targetAvg = target.examSummary?.averageScoreDisplay?.toDoubleOrNull()
    return ExamPairComparison(
        baseLabel = baseLabel,
        targetLabel = targetLabel,
        baseAverage = baseAvg,
        targetAverage = targetAvg,
        averageDelta = if (baseAvg != null && targetAvg != null) targetAvg - baseAvg else null,
        baseClassRank = base.examSummary?.classRank?.toInt(),
        targetClassRank = target.examSummary?.classRank?.toInt(),
        classRankDelta = rankDelta(target.examSummary?.classRank, base.examSummary?.classRank),
        baseCategoryRank = base.examSummary?.categoryRank?.toInt(),
        targetCategoryRank = target.examSummary?.categoryRank?.toInt(),
        categoryRankDelta = rankDelta(target.examSummary?.categoryRank, base.examSummary?.categoryRank),
        subjectDiffs = diffs,
    )
}

fun List<YearTermOption>.orderedExamRefs(): List<HistoryExamRef> = sortedWith(
    compareBy({ it.sortKey().first }, { it.sortKey().second }),
).flatMap { yearTerm ->
    yearTerm.exams.map { exam -> HistoryExamRef(yearTerm, exam) }
}

fun List<YearTermOption>.adjacentExams(
    yearValue: String?,
    examValue: String?,
): AdjacentExams {
    if (yearValue.isNullOrBlank() || examValue.isNullOrBlank()) return AdjacentExams()
    val ordered = orderedExamRefs()
    val index = ordered.indexOfFirst { it.yearValue == yearValue && it.examValue == examValue }
    if (index < 0) return AdjacentExams()
    return AdjacentExams(
        previous = ordered.getOrNull(index - 1),
        next = ordered.getOrNull(index + 1),
    )
}

fun computeSeriesStdDev(values: List<Double>): Double? {
    if (values.size < 2) return null
    val mean = values.sum() / values.size.toDouble()
    val variance = values.sumOf { (it - mean) * (it - mean) } / values.size.toDouble()
    return sqrt(variance)
}
