package com.clhs.score.shared.app

import com.clhs.score.data.GradeReport
import com.clhs.score.data.HistoryExamRef
import com.clhs.score.data.SimulatorCredits
import com.clhs.score.data.adjacentExams
import com.clhs.score.data.buildExamDifficultySummary
import com.clhs.score.data.buildExamPairComparison
import com.clhs.score.data.buildGradeAnalysis
import com.clhs.score.data.buildImprovementImpacts
import com.clhs.score.data.buildSubjectStrengthMetrics
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.hasValidScore
import com.clhs.score.data.isFailing
import com.clhs.score.data.previousExamOf
import com.clhs.score.data.rankDeltaText
import com.clhs.score.shared.math.formatFixed
import kotlin.math.abs

data class PocketExamRef(val examValue: String, val termText: String, val examText: String) {
    val label: String = "$termText · $examText"
}

data class PocketAdjacentExams(val previous: PocketExamRef?, val next: PocketExamRef?)

/** One row of Android's 各科成績 list, with the values its filters and sorts read. */
data class PocketGradeSubjectItem(
    val order: Int,
    val name: String,
    val scoreText: String,
    val hasScore: Boolean,
    val score: Double,
    val isFailing: Boolean,
    val isBelowAverage: Boolean,
    val hasClassAverage: Boolean,
    val classAverageText: String,
    val diff: Double,
    val diffText: String,
    val hasPreviousDelta: Boolean,
    val previousDelta: Double,
    val previousDeltaText: String,
    val statusText: String,
)

data class PocketStrengthBar(val name: String, val value: Double, val valueText: String)

data class PocketDifficultyItem(val label: String, val subject: String, val valueText: String)

data class PocketImpactItem(
    val name: String,
    val creditText: String,
    val targetText: String,
    val projectedText: String,
    val gainText: String,
)

/** The 分析 tab's cards beyond the weighted-average trend. */
data class PocketGradeInsight(
    val strengths: List<PocketStrengthBar>,
    val usesZScore: Boolean,
    val strengthNote: String,
    val difficulty: List<PocketDifficultyItem>,
    val impacts: List<PocketImpactItem>,
    /** Why there are no impacts; empty when there are. */
    val impactEmptyText: String,
)

data class PocketComparisonSubject(
    val order: Int,
    val name: String,
    val scoreLine: String,
    val deltaText: String,
    val delta: Double,
    val hasDelta: Boolean,
    /** Change in the gap to the class average, Android's 相對實力進步 sort key. */
    val zDelta: Double,
    val hasZDelta: Boolean,
    val metrics: List<PocketComparisonMetric>,
)

data class PocketComparisonMetric(val label: String, val value: String)

data class PocketRankChange(val line: String, val deltaText: String)

data class PocketExamComparison(
    val base: PocketExamRef,
    val target: PocketExamRef,
    val baseAverageText: String,
    val targetAverageText: String,
    val averageDeltaText: String,
    val averageDeltaSign: Int,
    val ranks: List<PocketRankChange>,
    val subjects: List<PocketComparisonSubject>,
    val emptyText: String,
)

/** Android #285's grade page pieces: exam navigation, subject list, analysis and two-exam comparison. */
object PocketGradeInsights {
    private val source get() = PocketData.current

    // Exam codes repeat across terms, so a ref carries the term + exam key, never the bare code.
    private fun ref(item: HistoryExamRef) = PocketExamRef(PocketExamKey.of(item.yearValue, item.exam.value), item.yearTerm.text, item.examName)

    fun examRef(examValue: String): PocketExamRef? =
        source.locateExam(examValue)?.let { (term, exam) -> PocketExamRef(PocketExamKey.of(term.value, exam.value), term.text, exam.text) }

    fun adjacent(examValue: String): PocketAdjacentExams {
        val (term, exam) = source.locateExam(examValue) ?: return PocketAdjacentExams(null, null)
        val adjacent = source.structure.adjacentExams(term.value, exam.value)
        return PocketAdjacentExams(adjacent.previous?.let(::ref), adjacent.next?.let(::ref))
    }

    private fun report(examValue: String): GradeReport? =
        source.locateExam(examValue)?.let { (term, exam) -> source.report(term.value, exam.value) }

    private fun analysis(examValue: String) = source.locateExam(examValue)?.let { (term, exam) ->
        val report = source.report(term.value, exam.value) ?: return@let null
        val previous = term.previousExamOf(exam.value)
        buildGradeAnalysis(report, previous?.let { source.report(term.value, it.value) }, previous?.text)
    }

    fun subjects(examValue: String): List<PocketGradeSubjectItem> =
        analysis(examValue)?.subjects.orEmpty().mapIndexed { index, item ->
            val subject = item.subject
            val hasScore = subject.hasValidScore()
            val hasAverage = subject.hasValidClassAverage()
            val delta = item.comparison?.scoreDelta
            PocketGradeSubjectItem(
                order = index,
                name = subject.displayName,
                scoreText = subject.scoreDisplay.ifBlank { if (hasScore) formatFixed(subject.scoreValue, 1) else "--" },
                hasScore = hasScore,
                score = if (hasScore) subject.scoreValue else 0.0,
                isFailing = subject.isFailing(),
                isBelowAverage = hasScore && hasAverage && subject.diffValue < 0,
                hasClassAverage = hasAverage,
                classAverageText = subject.classAverageDisplay.ifBlank { formatFixed(subject.classAverageValue, 1) },
                diff = if (hasScore && hasAverage) subject.diffValue else 0.0,
                diffText = if (hasScore && hasAverage) "班均差 ${signed(subject.diffValue)}" else "",
                hasPreviousDelta = delta != null,
                previousDelta = delta ?: 0.0,
                previousDeltaText = delta?.let { "較上次 ${signed(it)}" }.orEmpty(),
                statusText = when {
                    subject.absent -> "缺考"
                    subject.cheating -> "作弊"
                    subject.isFailing() -> "未及格"
                    else -> ""
                },
            )
        }

    /** [creditsJson] is the simulator credits stored for this exam, as Android's applied credits. */
    fun insight(examValue: String, creditsJson: String?): PocketGradeInsight? {
        val analysis = analysis(examValue) ?: return null
        val metrics = buildSubjectStrengthMetrics(analysis)
        val usesZ = metrics.firstOrNull()?.usesZScore == true
        val difficulty = buildExamDifficultySummary(analysis)
        val credits = report(examValue)?.let { report ->
            PocketSimulator(report).also { it.restoreCredits(creditsJson) }.appliedCredits
        }.orEmpty()
        val impacts = buildImprovementImpacts(analysis, credits)
        val complete = analysis.subjects.all { it.subject.hasValidScore() }
        return PocketGradeInsight(
            strengths = metrics.map {
                PocketStrengthBar(
                    it.subject.displayName,
                    it.value,
                    if (usesZ) signed(it.value, 2) else signed(it.value),
                )
            },
            usesZScore = usesZ,
            strengthNote = if (usesZ) "各科的標準分數，數值以班級標準差為單位。" else "＋高於班均，－低於班均。數值是相差的分數。",
            difficulty = listOfNotNull(
                difficulty?.hardestSubject?.let { PocketDifficultyItem("班均最低", it.displayName, "${formatFixed(it.classAverageValue, 1)} 分") },
                difficulty?.highestSpreadSubject?.let { subject ->
                    difficulty.highestSpread?.let { PocketDifficultyItem("標準差最大", subject.displayName, "${formatFixed(it, 1)} 分") }
                },
                difficulty?.easiestSubject?.let { PocketDifficultyItem("班均最高", it.displayName, "${formatFixed(it.classAverageValue, 1)} 分") },
            ),
            impacts = impacts.map {
                PocketImpactItem(
                    name = it.subject.displayName,
                    creditText = "${it.credit} 學分",
                    targetText = "${it.targetLabel} · 還差 ${formatFixed(it.gapToTarget, 1)} 分",
                    projectedText = formatFixed(it.projectedAverage, 2),
                    gainText = "+${formatFixed(it.potentialAverageGain, 2)}",
                )
            },
            impactEmptyText = when {
                impacts.isNotEmpty() -> ""
                credits.isEmpty() -> "尚未載入有效學分設定"
                !complete -> "成績不完整，暫無法試算加權平均"
                else -> "目前沒有提分項目"
            },
        )
    }

    /** The exam the comparison starts from: the one before [targetExam], else the one after. */
    fun defaultBase(targetExam: String): String? =
        adjacent(targetExam).let { (it.previous ?: it.next)?.examValue }

    /** Null while either report has not been loaded. */
    fun comparison(baseExam: String, targetExam: String): PocketExamComparison? {
        val base = examRef(baseExam) ?: return null
        val target = examRef(targetExam) ?: return null
        val result = buildExamPairComparison(base.label, report(baseExam) ?: return null, target.label, report(targetExam) ?: return null)
        val delta = result.averageDelta
        return PocketExamComparison(
            base = base,
            target = target,
            baseAverageText = result.baseAverage?.let { formatFixed(it, 2) } ?: "--",
            targetAverageText = result.targetAverage?.let { formatFixed(it, 2) } ?: "--",
            averageDeltaText = when {
                delta == null -> ""
                delta > 0.005 -> "增加 ${formatFixed(delta, 2)} 分"
                delta < -0.005 -> "減少 ${formatFixed(abs(delta), 2)} 分"
                else -> "持平"
            },
            averageDeltaSign = when {
                delta == null || abs(delta) <= 0.005 -> 0
                delta > 0 -> 1
                else -> -1
            },
            ranks = listOfNotNull(
                rankChange("班排", result.classRankDelta, result.baseClassRank, result.targetClassRank),
                rankChange("類排", result.categoryRankDelta, result.baseCategoryRank, result.targetCategoryRank),
            ),
            subjects = result.subjectDiffs.mapIndexed { index, diff ->
                PocketComparisonSubject(
                    order = index,
                    name = diff.subjectName,
                    scoreLine = when {
                        diff.baseScore != null && diff.targetScore != null ->
                            "${formatFixed(diff.baseScore!!, 1)} → ${formatFixed(diff.targetScore!!, 1)}"
                        !diff.isInTarget -> diff.baseScore?.let { "僅基準有此科 · ${formatFixed(it, 1)}" } ?: "僅基準有此科"
                        !diff.isInBase -> diff.targetScore?.let { "僅對照有此科 · ${formatFixed(it, 1)}" } ?: "僅對照有此科"
                        diff.baseScore != null -> "${formatFixed(diff.baseScore!!, 1)} → 缺分"
                        diff.targetScore != null -> "缺分 → ${formatFixed(diff.targetScore!!, 1)}"
                        else -> "兩次皆缺分"
                    },
                    deltaText = diff.scoreDelta?.let { "${signed(it)} 分" }.orEmpty(),
                    delta = diff.scoreDelta ?: 0.0,
                    hasDelta = diff.scoreDelta != null,
                    zDelta = diff.diffDelta ?: 0.0,
                    hasZDelta = diff.diffDelta != null,
                    metrics = listOfNotNull(
                        if (diff.baseClassAverage != null && diff.targetClassAverage != null) {
                            PocketComparisonMetric("班級平均", "${formatFixed(diff.baseClassAverage!!, 1)} → ${formatFixed(diff.targetClassAverage!!, 1)}")
                        } else null,
                        diff.diffDelta?.let { PocketComparisonMetric("相對班均變化", "${signed(it)} 分") },
                        diff.classRankDelta?.let { PocketComparisonMetric("班級排名", rankDeltaText("", it)) },
                        diff.baseSubjectName?.let { PocketComparisonMetric("基準科名", it) },
                    ),
                )
            },
            emptyText = if (result.subjectDiffs.isEmpty()) "沒有科目資料" else "",
        )
    }

    private fun rankChange(label: String, delta: Int?, base: Int?, target: Int?): PocketRankChange? {
        delta ?: return null
        val hasRanks = base != null && target != null
        return PocketRankChange(if (hasRanks) "$label $base → $target" else "", rankDeltaText(if (hasRanks) "" else label, delta))
    }

    /** Android's `%+.1f`, with a tiny change shown as +0.0. */
    private fun signed(value: Double, digits: Int = 1): String {
        val shown = if (abs(value) < 0.5 * pow10(-digits)) 0.0 else value
        return (if (shown >= 0) "+" else "") + formatFixed(shown, digits)
    }

    private fun pow10(n: Int): Double { var v = 1.0; repeat(abs(n)) { v = if (n < 0) v / 10 else v * 10 }; return v }
}
