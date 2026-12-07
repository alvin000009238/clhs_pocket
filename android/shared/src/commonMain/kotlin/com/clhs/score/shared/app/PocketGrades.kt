package com.clhs.score.shared.app

import com.clhs.score.data.GradeReport
import com.clhs.score.data.SimulatorCredits
import com.clhs.score.data.SubjectScore
import com.clhs.score.data.buildGradeAnalysis
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.gradeLevel
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.previousExamOf
import com.clhs.score.data.rankDeltaText
import com.clhs.score.data.requiredSimulatorAverage
import com.clhs.score.data.scoreDistributions
import com.clhs.score.data.standardFor
import com.clhs.score.data.weightedAverageFor
import com.clhs.score.data.weightedTotalFor
import com.clhs.score.shared.math.BigDecimal
import com.clhs.score.shared.math.RoundingMode
import com.clhs.score.shared.math.decimalValueOf
import com.clhs.score.shared.math.toDoubleValue
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class PocketStandardMark(val label: String, val valueText: String, val value: Double)

data class PocketDistributionBar(val label: String, val count: Int, val isMine: Boolean)

data class PocketSubjectDetail(
    val name: String,
    val examTitle: String,
    val scoreText: String,
    val score: Double,
    val isFlunk: Boolean,
    val statusText: String,
    val classAverageText: String,
    val diffText: String,
    val diffSign: Int,
    val classRankText: String,
    val yearRankText: String,
    val levelText: String,
    val deviationText: String,
    val standards: List<PocketStandardMark>,
    val distribution: List<PocketDistributionBar>,
    val distributionSummary: String,
    val trend: List<PocketTrendPoint>,
    val classTrend: List<PocketTrendPoint>,
    val changeText: String,
)

data class PocketAnalysis(
    val summary: String,
    val changes: List<String>,
    val improved: List<PocketSubjectInsight>,
    val declined: List<PocketSubjectInsight>,
)

data class PocketSimulatorRow(
    val name: String,
    val credits: Int,
    val officialScoreText: String,
    val score: Double,
    val scoreText: String,
    val isAdjusted: Boolean,
    val isIncluded: Boolean,
    val canSimulate: Boolean,
    val classAverageQuickPick: Int?,
)

enum class PocketCreditCheck { MATCHES, MISMATCH, UNAVAILABLE }

data class PocketCreditCandidate(val index: Int, val totalCredits: Int, val summary: String)

data class PocketSimulation(
    val rows: List<PocketSimulatorRow>,
    val averageText: String,
    val totalText: String,
    val originalAverageText: String,
    val originalTotalText: String,
    val deltaText: String,
    val deltaSign: Int,
    val totalCredits: Int,
    val check: PocketCreditCheck,
    val checkTitle: String,
    val checkDetail: String,
    val inferenceText: String,
    val candidates: List<PocketCreditCandidate>,
    val hasChanges: Boolean,
    /** Where the credits in use come from and whether they are stored, e.g. 「推算・待確認」. */
    val creditSourceText: String = "",
    /** The credits in use differ from the stored ones (or are edited/inferred and never stored): show the red dot. */
    val creditsPending: Boolean = false,
)

/** The stored credit choice for one exam; the same JSON as Android's `SavedSimulatorCredits`. */
@Serializable
private data class StoredCredits(
    val subjectNames: List<String>,
    val credits: Map<String, Int>,
    val source: String,
    val version: Int = 1,
)

private const val SOURCE_DEFAULT = "default"
private const val SOURCE_MANUAL = "manual"
private const val SOURCE_INFERRED = "inferred"
private val creditJson get() = Json { ignoreUnknownKeys = true }

/** Subject detail, analysis and summary text built from the shared grade analysis. */
object PocketGrades {
    private val source get() = PocketData.current

    /** Null when the exam is unknown or, in live mode, the structure has not been loaded. */
    private fun locate(examValue: String) = source.locateExam(examValue)

    internal fun report(examValue: String): GradeReport? =
        locate(examValue)?.let { (term, exam) -> source.report(term.value, exam.value) }

    private fun analysisOf(examValue: String) = locate(examValue)?.let { (term, exam) ->
        val report = source.report(term.value, exam.value) ?: return@let null
        val previous = term.previousExamOf(exam.value)
        buildGradeAnalysis(
            report = report,
            comparisonReport = previous?.let { source.report(term.value, it.value) },
            previousExamName = previous?.text,
        )
    }

    fun subjectDetail(examValue: String, subjectName: String): PocketSubjectDetail? {
        val (term, exam) = locate(examValue) ?: return null
        val item = (analysisOf(examValue) ?: return null).subjects
            .firstOrNull { cleanSubjectName(it.subject.subjectName) == subjectName } ?: return null
        val subject = item.subject
        val standard = item.standard
        // Neither a number nor a stored score means unpublished, which is no score of 0.
        val hasScore = !subject.absent && !subject.cheating && subject.publishedScore != null
        val diff = (subject.diffValue * 10).roundToInt()
        val history = term.exams.mapNotNull { option ->
            source.report(term.value, option.value)?.subjects
                ?.firstOrNull { cleanSubjectName(it.subjectName) == subjectName }
                ?.let { option.text to it }
        }
        return PocketSubjectDetail(
            name = subjectName,
            examTitle = "${term.text} · ${exam.text}",
            scoreText = subject.scoreDisplay,
            score = subject.scoreValue,
            isFlunk = subject.flunk,
            statusText = when {
                subject.absent -> "缺考"
                subject.cheating -> "成績註記"
                subject.flunk -> "不及格"
                else -> ""
            },
            classAverageText = subject.classAverageDisplay,
            diffText = if (hasScore) (if (diff > 0) "+" else "") + tenthsText(diff) else "",
            diffSign = if (!hasScore || diff == 0) 0 else if (diff > 0) 1 else -1,
            classRankText = rank(subject.classRank, subject.classRankCount),
            yearRankText = rank(subject.yearRank, subject.yearRankCount),
            levelText = if (hasScore) item.level.orEmpty() else "",
            deviationText = standard?.standardDeviation?.let { tenthsText((it * 10).roundToInt()) }.orEmpty(),
            standards = standard?.let {
                listOf("頂標" to it.top, "前標" to it.front, "均標" to it.average, "後標" to it.back, "底標" to it.bottom)
                    .mapNotNull { (label, value) ->
                        value?.let { PocketStandardMark(label, tenthsText((value * 10).roundToInt()), value) }
                    }
            }.orEmpty(),
            distribution = standard?.let { scoreDistributions(subject.scoreValue, it) }.orEmpty()
                .map { PocketDistributionBar(it.label, it.count, it.isMine && hasScore) },
            distributionSummary = item.distributionSummary.orEmpty(),
            trend = history.filter { !it.second.absent && !it.second.cheating && it.second.publishedScore != null }
                .map { (name, score) -> PocketTrendPoint(name, score.scoreValue, score.scoreDisplay) },
            classTrend = history
                .map { (name, score) -> PocketTrendPoint(name, score.classAverageValue, score.classAverageDisplay) },
            changeText = item.comparison?.let { comparison ->
                val delta = (comparison.scoreDelta * 10).roundToInt()
                when {
                    delta > 0 -> "比上次進步 ${tenthsText(delta)} 分"
                    delta < 0 -> "比上次退步 ${tenthsText(-delta)} 分"
                    else -> "與上次持平"
                }
            }.orEmpty(),
        )
    }

    fun analysis(examValue: String, unused: Boolean = false): PocketAnalysis {
        val analysis = analysisOf(examValue) ?: return PocketAnalysis("", emptyList(), emptyList(), emptyList())
        val comparison = analysis.comparison
        fun rows(positive: Boolean) = analysis.subjects
            .mapNotNull { item -> item.comparison?.let { item.subject to it.scoreDelta } }
            .filter { (_, delta) -> if (positive) delta > 0.05 else delta < -0.05 }
            .sortedByDescending { (_, delta) -> if (positive) delta else -delta }
            .take(3)
            .map { (subject, change) ->
                val delta = (change * 10).roundToInt()
                PocketSubjectInsight(
                    name = cleanSubjectName(subject.subjectName),
                    detail = "這次 ${subject.scoreDisplay} 分",
                    percentText = (if (delta > 0) "+" else "") + tenthsText(delta),
                )
            }
        return PocketAnalysis(
            summary = analysis.summaryText,
            changes = comparison?.let {
                listOfNotNull(
                    it.classRankDelta?.let { delta -> rankDeltaText("班排", delta) },
                    it.categoryRankDelta?.let { delta -> rankDeltaText("類組排名", delta) },
                )
            }.orEmpty(),
            improved = rows(true),
            declined = rows(false),
        )
    }

    /** Plain-text summary for the system share sheet; never includes the student number. */
    fun shareText(examValue: String): String {
        val (term, exam) = locate(examValue) ?: return ""
        val report = report(examValue) ?: return ""
        val analysis = analysisOf(examValue) ?: return ""
        return buildString {
            appendLine("${term.text} ${exam.text} 成績摘要")
            report.examSummary?.let { appendLine("加權平均 ${it.averageScoreDisplay} · 總分 ${it.totalScoreDisplay}") }
            analysis.classPercentile?.let { appendLine("班級排名 ${it.rankLabel}（${it.percentLabel}）") }
            analysis.categoryPercentile?.let { appendLine("類組排名 ${it.rankLabel}（${it.percentLabel}）") }
            appendLine()
            report.subjects.forEach {
                appendLine("${cleanSubjectName(it.subjectName)} ${it.scoreDisplay}（班平均 ${it.classAverageDisplay}）")
            }
            appendLine()
            append("由壢中 Pocket 產生")
        }
    }

    /** Null while the report for this exam has not been loaded. */
    fun simulator(examValue: String): PocketSimulator? = report(examValue)?.let(::PocketSimulator)

    private fun rank(rank: Int?, count: Int?) = if (rank == null || count == null) "--" else "$rank/$count"
}

private const val MAX_CANDIDATES = 6

/** A finished credit search for one exam, applied with [PocketSimulator.applyInference]. */
class PocketCreditInference internal constructor(internal val value: SimulatorCredits.Inference)

/**
 * Editable what-if state for one exam. Credits are the shared [SimulatorCredits]
 * integers from 1 to 4; exclusions are a subject selection, never a zero credit.
 */
class PocketSimulator internal constructor(private val report: GradeReport) {
    private val subjects: List<SubjectScore> = report.subjects
    private val names = subjects.map { cleanSubjectName(it.subjectName) }
    private val defaults: Map<String, Int> = SimulatorCredits.defaultCredits(subjects).orEmpty()
    private val simulatable = subjects.filter { SimulatorCredits.subjectScore(it) != null }
        .mapTo(mutableSetOf()) { cleanSubjectName(it.subjectName) }

    private var credits: Map<String, Int> = defaults
    private var adjusted: Map<String, Double> = emptyMap()
    private var included: Set<String> = simulatable
    private var inferred: SimulatorCredits.Inference? = null
    private var source = SOURCE_DEFAULT

    /** The credits last stored for this exam and account, if any; the ones in use are confirmed only when they match. */
    private var stored: StoredCredits? = null
    private val current get() = StoredCredits(defaults.keys.sorted(), credits, source)
    private val confirmed get() = stored == current

    fun setCredits(name: String, value: Int) {
        if (name in defaults) {
            val next = credits + (name to value.coerceIn(1, SimulatorCredits.MAX_CREDITS))
            if (next != credits) {
                credits = next
                source = SOURCE_MANUAL
            }
        }
        inferred = null
    }

    /**
     * Applies the credits stored for this exam and account. Returns false, changing nothing, when
     * the text is missing, damaged, or was saved for a different set of subjects.
     */
    fun restoreCredits(json: String?): Boolean {
        val saved = json?.let { runCatching { creditJson.decodeFromString<StoredCredits>(it) }.getOrNull() } ?: return false
        val valid = saved.version == 1 && saved.source in setOf(SOURCE_DEFAULT, SOURCE_MANUAL, SOURCE_INFERRED) &&
            saved.subjectNames == defaults.keys.sorted() && saved.credits.keys == defaults.keys &&
            saved.credits.values.all { it in 1..SimulatorCredits.MAX_CREDITS }
        if (!valid) return false
        credits = saved.credits
        source = saved.source
        stored = current
        inferred = null
        return true
    }

    /** The credits in use, to store when the student confirms them; null when there are none. */
    fun creditsJson(): String? {
        if (defaults.isEmpty() || defaults.size > 64) return null
        return creditJson.encodeToString(StoredCredits.serializer(), StoredCredits(defaults.keys.sorted(), credits, source))
    }

    /**
     * Call once [json], an earlier [creditsJson], has been stored. Only that snapshot counts as stored:
     * credits edited while it was being written stay pending.
     */
    fun markCreditsSaved(json: String) {
        stored = runCatching { creditJson.decodeFromString<StoredCredits>(json) }.getOrNull() ?: stored
    }

    /** The credits in use, as Android's applied credits for the analysis tab. */
    internal val appliedCredits: Map<String, Int> get() = credits

    /**
     * Android's 目標反推: gives every included subject that is not [locked] the score that reaches
     * [targetAverage]. Returns 0 when applied, 1 when even full marks fall short, 2 when nothing is unlocked.
     */
    fun applyTarget(targetAverage: Double, locked: List<String>): Int {
        if (!targetAverage.isFinite()) return 2
        val active = names.filter { it in included }
        val totalCredits = active.sumOf { credits[it] ?: 1 }
        // Decimal math as on Android, so a target that needs exactly 100 stays reachable.
        val lockedPoints = active.filter { it in locked }.fold(BigDecimal(0)) { total, name ->
            val score = adjusted[name] ?: subjects[names.indexOf(name)].scoreValue
            total.add(decimalValueOf(score).multiply(BigDecimal(credits[name] ?: 1)))
        }
        val unlocked = active.filter { it !in locked }
        val needed = requiredSimulatorAverage(
            decimalValueOf(targetAverage).multiply(BigDecimal(totalCredits)),
            lockedPoints,
            unlocked.sumOf { credits[it] ?: 1 },
        ) ?: return 2
        if (needed > BigDecimal(100)) return 1
        // Android applies the two-decimal requirement as it is, without rounding up to a whole point.
        val score = simulatorScore(needed.toDoubleValue())
        adjusted = adjusted + unlocked.associateWith { score }
        return 0
    }

    fun setScore(name: String, value: Double) {
        if (name !in simulatable || !value.isFinite()) return
        adjusted = adjusted + (name to simulatorScore(value))
    }

    fun clearScore(name: String) { adjusted = adjusted - name }

    /** Every simulated score is kept as Android's simulator keeps it: 0–100, eight decimals. */
    private fun simulatorScore(value: Double): Double =
        decimalValueOf(value.coerceIn(0.0, 100.0)).setScale(8, RoundingMode.HALF_UP).toDoubleValue()

    fun setIncluded(name: String, isIncluded: Boolean) {
        if (name in simulatable) included = if (isIncluded) included + name else included - name
    }

    fun reset() {
        source = SOURCE_DEFAULT
        credits = defaults
        adjusted = emptyMap()
        included = simulatable
        inferred = null
    }

    /** Searches for credits that reproduce the official summary; call only after a mismatch. */
    fun inferCredits() { applyInference(computeInference()) }

    /**
     * The search alone. It reads only the immutable report, never the editable state, so a caller
     * may run it off the main thread and drop the result if the user cancels or edits meanwhile.
     */
    fun computeInference(): PocketCreditInference = PocketCreditInference(SimulatorCredits.infer(subjects, report.examSummary))

    fun applyInference(result: PocketCreditInference) {
        inferred = result.value
        // As on Android: one possible answer replaces untouched defaults, pending confirmation.
        val single = result.value.candidates.singleOrNull()
        if (single != null && result.value.status == SimulatorCredits.InferenceStatus.UNIQUE_UNDER_BOUNDS &&
            source == SOURCE_DEFAULT && !confirmed
        ) {
            credits = defaults + single
            source = SOURCE_INFERRED
        }
    }

    fun applyCandidate(index: Int) {
        inferred?.candidates?.getOrNull(index)?.let {
            credits = defaults + it
            source = SOURCE_INFERRED
        }
    }

    fun state(): PocketSimulation {
        val verification = SimulatorCredits.verify(subjects, report.examSummary, credits)
        val average = weightedAverageFor(subjects, adjusted, included, credits)
        val total = weightedTotalFor(subjects, adjusted, included, credits)
        val baseline = weightedAverageFor(subjects, emptyMap(), included, credits)
        val baselineTotal = weightedTotalFor(subjects, emptyMap(), included, credits)
        val delta = ((average - baseline) * 100).roundToInt()
        val changed = adjusted.isNotEmpty() || included != simulatable
        val check = when (verification.status) {
            SimulatorCredits.VerificationStatus.MATCHES_OFFICIAL_WEIGHTED_TOTAL -> PocketCreditCheck.MATCHES
            SimulatorCredits.VerificationStatus.MISMATCH -> PocketCreditCheck.MISMATCH
            SimulatorCredits.VerificationStatus.UNAVAILABLE -> PocketCreditCheck.UNAVAILABLE
        }
        val inference = inferred
        return PocketSimulation(
            rows = subjects.mapIndexed { index, subject ->
                val name = names[index]
                val score = adjusted[name] ?: subject.scoreValue
                PocketSimulatorRow(
                    name = name,
                    credits = credits[name] ?: 1,
                    officialScoreText = subject.scoreDisplay,
                    score = score,
                    scoreText = if (name in adjusted) decimalValueOf(score).stripTrailingZeros().toPlainString() else subject.scoreDisplay,
                    isAdjusted = name in adjusted,
                    isIncluded = name in included,
                    canSimulate = name in simulatable,
                    classAverageQuickPick = subject.classAverageValue.takeIf {
                        subject.hasValidClassAverage() && it.isFinite() && score < it - 0.5
                    }?.roundToInt(),
                )
            },
            averageText = if (included.isEmpty()) "--" else hundredthsText((average * 100).roundToInt()),
            totalText = if (included.isEmpty()) "--" else tenthsText((total * 10).roundToInt()),
            originalAverageText = if (included.isEmpty()) "--" else hundredthsText((baseline * 100).roundToInt()),
            originalTotalText = if (included.isEmpty()) "--" else tenthsText((baselineTotal * 10).roundToInt()),
            deltaText = if (!changed || delta == 0 || included.isEmpty()) "" else (if (delta > 0) "+" else "") + hundredthsText(delta),
            deltaSign = if (!changed || delta == 0 || included.isEmpty()) 0 else if (delta > 0) 1 else -1,
            totalCredits = names.filter { it in included }.sumOf { credits[it] ?: 1 },
            check = check,
            checkTitle = when (check) {
                PocketCreditCheck.MATCHES -> "學分與校方總分相符"
                PocketCreditCheck.MISMATCH -> "學分與校方總分不符"
                PocketCreditCheck.UNAVAILABLE -> "無法驗證學分"
            },
            checkDetail = when (check) {
                PocketCreditCheck.MATCHES -> "以這組學分計算的加權總分與成績單一致。"
                PocketCreditCheck.MISMATCH -> "預設學分算不出成績單上的加權總分，可以手動調整或自動推算。"
                PocketCreditCheck.UNAVAILABLE -> "這次考試缺少可比對的校方總分或有未公布的科目。"
            },
            inferenceText = when (inference?.status) {
                null -> ""
                SimulatorCredits.InferenceStatus.UNIQUE_UNDER_BOUNDS -> "在 1 到 4 學分內只有一組符合，並非校方公布的學分。"
                SimulatorCredits.InferenceStatus.AMBIGUOUS -> "有 ${inference.candidates.size} 組學分都符合" +
                    (if (inference.candidates.size > MAX_CANDIDATES) "，以下列出前 $MAX_CANDIDATES 組" else "") +
                    "，請選擇與課程相符的一組。"
                SimulatorCredits.InferenceStatus.SEARCH_LIMITED -> "組合太多，僅列出部分結果。"
                SimulatorCredits.InferenceStatus.NO_SOLUTIONS -> "找不到符合校方總分的學分組合。"
                SimulatorCredits.InferenceStatus.UNAVAILABLE -> "這次考試無法推算學分。"
            },
            candidates = inference?.candidates.orEmpty().take(MAX_CANDIDATES).mapIndexed { index, candidate ->
                PocketCreditCandidate(
                    index = index,
                    totalCredits = candidate.values.sum(),
                    summary = names.filter { it in candidate }.joinToString("、") { "$it ${candidate[it]}" },
                )
            },
            hasChanges = changed || credits != defaults,
            creditSourceText = when {
                confirmed && source == SOURCE_INFERRED -> "推算・已確認"
                confirmed && source == SOURCE_DEFAULT -> "預設・已儲存"
                confirmed -> "自訂・已儲存"
                source == SOURCE_INFERRED -> "推算・待確認"
                source == SOURCE_MANUAL -> "自訂・未儲存"
                stored != null -> "預設・未儲存"
                else -> "預設"
            },
            // Defaults need saving only to replace credits stored earlier.
            creditsPending = !confirmed && (source != SOURCE_DEFAULT || stored != null),
        )
    }
}

internal val SubjectScore.publishedScore: Double? get() = scoreDisplay.toDoubleOrNull() ?: score
