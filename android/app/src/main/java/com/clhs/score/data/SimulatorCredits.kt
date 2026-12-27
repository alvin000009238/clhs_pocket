package com.clhs.score.data

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.math.RoundingMode

/** Combined credits for each reported subject, never a claim about official course weights. */
object SimulatorCredits {
    const val MAX_CREDITS = 4
    internal const val MAX_SUBJECTS = 64
    private val hundred = BigDecimal(100)
    private val decimalPattern = Regex("[0-9]+(?:\\.[0-9]+)?")

    enum class Issue {
        INVALID_SUBJECT_NAMES, TOO_MANY_SUBJECTS, INVALID_CREDITS, INVALID_SCORE,
        NO_INCLUDED_SUBJECTS, MISSING_SUMMARY, INVALID_SUMMARY,
    }
    enum class VerificationStatus { UNAVAILABLE, MATCHES_OFFICIAL_WEIGHTED_TOTAL, MISMATCH }
    enum class InferenceStatus { UNAVAILABLE, NO_SOLUTIONS, UNIQUE_UNDER_BOUNDS, AMBIGUOUS, SEARCH_LIMITED }
    enum class Truncation { NODE_CAP, CANDIDATE_CAP }

    @Immutable
    data class Calculation(
        val weightedTotal: BigDecimal? = null,
        val totalCredits: Int = 0,
        /** Division is rounded to 12 decimal places; weightedTotal remains exact. */
        val weightedAverage: BigDecimal? = null,
        val issue: Issue? = null,
    )

    data class Verification(
        val status: VerificationStatus,
        val calculation: Calculation,
        val issue: Issue? = null,
    )

    data class SearchLimits(val maxNodes: Int = 50_000, val maxCandidates: Int = 32) {
        init {
            require(maxNodes in 1..200_000)
            require(maxCandidates in 1..128)
        }
    }

    data class Inference(
        val status: InferenceStatus,
        val candidates: List<Map<String, Int>> = emptyList(),
        val possibleTotalCredits: List<Int> = emptyList(),
        val visitedNodes: Int = 0,
        val truncation: Truncation? = null,
        val issue: Issue? = null,
    )

    /** Null rejects duplicate cleaned names instead of silently overwriting a subject. */
    fun defaultCredits(subjects: List<SubjectScore>): Map<String, Int>? =
        distinctNonBlankSubjectNames(subjects)?.associateWith { name ->
            if (isCoreSubject(name)) 4 else 2
        }

    /** Missing map entries default to one. Excluded subjects must be filtered by the caller. */
    fun calculate(
        subjects: List<SubjectScore>,
        credits: Map<String, Int> = emptyMap(),
        adjustedScores: Map<String, BigDecimal> = emptyMap(),
    ): Calculation {
        if (subjects.size > MAX_SUBJECTS) return Calculation(issue = Issue.TOO_MANY_SUBJECTS)
        val names = distinctNonBlankSubjectNames(subjects) ?: return Calculation(issue = Issue.INVALID_SUBJECT_NAMES)
        if (!validCredits(credits, names) || adjustedScores.keys.any { it !in names }) {
            return Calculation(issue = Issue.INVALID_CREDITS)
        }
        var total = BigDecimal.ZERO
        var count = 0
        subjects.forEachIndexed { index, subject ->
            val credit = credits[names[index]] ?: 1
            val score = adjustedScores[names[index]]?.takeIf(::validScore)
                ?: if (names[index] in adjustedScores) null else subjectScore(subject)
            if (score == null) return Calculation(issue = Issue.INVALID_SCORE)
            total += score * BigDecimal(credit)
            count += credit
        }
        if (count == 0) return Calculation(issue = Issue.NO_INCLUDED_SUBJECTS)
        return Calculation(total, count, total.divide(BigDecimal(count), 12, RoundingMode.HALF_UP))
    }

    /** The official weighted total and average must both agree at their displayed precision. */
    fun verify(
        subjects: List<SubjectScore>,
        summary: ExamSummary?,
        credits: Map<String, Int> = emptyMap(),
    ): Verification {
        val calculation = calculate(subjects, credits)
        if (calculation.issue != null) {
            return Verification(VerificationStatus.UNAVAILABLE, calculation, issue = calculation.issue)
        }
        val displays = summaryDisplays(summary)
            ?: return Verification(
                VerificationStatus.UNAVAILABLE, calculation,
                issue = if (summary == null) Issue.MISSING_SUMMARY else Issue.INVALID_SUMMARY,
            )
        val matches = displays.matches(checkNotNull(calculation.weightedTotal), calculation.totalCredits)
        return Verification(
            if (matches) VerificationStatus.MATCHES_OFFICIAL_WEIGHTED_TOTAL else VerificationStatus.MISMATCH,
            calculation,
        )
    }

    /**
     * Searches positive integer combined credits without subject-name priors.
     * A complete unique solution is only unique within these bounds, not an official credit map.
     * Missing or flagged scores cannot be used to infer credits.
     */
    fun infer(
        subjects: List<SubjectScore>,
        summary: ExamSummary?,
        fixedCredits: Map<String, Int> = emptyMap(),
        limits: SearchLimits = SearchLimits(),
    ): Inference {
        fun unavailable(issue: Issue) = Inference(InferenceStatus.UNAVAILABLE, issue = issue)
        if (subjects.size > MAX_SUBJECTS) return unavailable(Issue.TOO_MANY_SUBJECTS)
        if (subjects.isEmpty()) return unavailable(Issue.NO_INCLUDED_SUBJECTS)
        val names = distinctNonBlankSubjectNames(subjects) ?: return unavailable(Issue.INVALID_SUBJECT_NAMES)
        if (!validCredits(fixedCredits, names)) return unavailable(Issue.INVALID_CREDITS)
        val displays = summaryDisplays(summary)
            ?: return unavailable(if (summary == null) Issue.MISSING_SUMMARY else Issue.INVALID_SUMMARY)
        val scores = subjects.map(::subjectScore)
        if (scores.any { it == null }) return unavailable(Issue.INVALID_SCORE)
        val exactScores = scores.map { checkNotNull(it) }

        // Intersect display rounding intervals before enumerating any weight vectors.
        val maxPossibleCount = subjects.size * MAX_CREDITS
        val possiblePrefix = IntArray(maxPossibleCount + 2)
        val possibleTotals = mutableListOf<Int>()
        for (count in 1..maxPossibleCount) {
            val countBd = BigDecimal(count)
            val ok = displays.total.low < displays.average.high * countBd &&
                displays.average.low * countBd < displays.total.high
            if (ok) possibleTotals += count
            possiblePrefix[count + 1] = possiblePrefix[count] + if (ok) 1 else 0
        }
        val minimum = IntArray(subjects.size) { fixedCredits[names[it]] ?: 1 }
        val maximum = IntArray(subjects.size) { fixedCredits[names[it]] ?: MAX_CREDITS }
        val suffixMinCount = IntArray(subjects.size + 1)
        val suffixMaxCount = IntArray(subjects.size + 1)
        for (index in subjects.indices.reversed()) {
            suffixMinCount[index] = suffixMinCount[index + 1] + minimum[index]
            suffixMaxCount[index] = suffixMaxCount[index + 1] + maximum[index]
        }

        val candidates = mutableListOf<Map<String, Int>>()
        val weights = IntArray(subjects.size)
        var nodes = 0
        var truncation: Truncation? = null

        val scaled = tryScaleInferenceInputs(exactScores, displays, maxPossibleCount)
        if (scaled != null) {
            val suffixMinScaled = LongArray(subjects.size + 1)
            val suffixMaxScaled = LongArray(subjects.size + 1)
            for (index in subjects.indices.reversed()) {
                val scoreL = scaled.scores[index]
                suffixMinScaled[index] = suffixMinScaled[index + 1] + scoreL * minimum[index]
                suffixMaxScaled[index] = suffixMaxScaled[index + 1] + scoreL * maximum[index]
            }
            fun searchScaled(index: Int, count: Int, total: Long) {
                if (truncation != null) return
                if (nodes == limits.maxNodes) {
                    truncation = Truncation.NODE_CAP
                    return
                }
                nodes++
                val loCount = (count + suffixMinCount[index]).coerceIn(0, maxPossibleCount + 1)
                val hiCount = (count + suffixMaxCount[index]).coerceIn(-1, maxPossibleCount)
                if (loCount > hiCount || possiblePrefix[hiCount + 1] - possiblePrefix[loCount] == 0) return
                if (total + suffixMinScaled[index] >= scaled.totalHigh ||
                    total + suffixMaxScaled[index] < scaled.totalLow
                ) return
                if (index == subjects.size) {
                    if (count > 0 &&
                        total >= scaled.minAcceptedTotal[count] &&
                        total < scaled.maxAcceptedTotal[count]
                    ) {
                        if (candidates.size == limits.maxCandidates) {
                            truncation = Truncation.CANDIDATE_CAP
                        } else {
                            val map = LinkedHashMap<String, Int>(names.size * 2)
                            for (i in names.indices) map[names[i]] = weights[i]
                            candidates += map
                        }
                    }
                    return
                }
                val scoreL = scaled.scores[index]
                for (credit in minimum[index]..maximum[index]) {
                    weights[index] = credit
                    searchScaled(index + 1, count + credit, total + scoreL * credit)
                    if (truncation != null) return
                }
            }
            searchScaled(0, 0, 0L)
        } else {
            val suffixMinScore = Array(subjects.size + 1) { BigDecimal.ZERO }
            val suffixMaxScore = Array(subjects.size + 1) { BigDecimal.ZERO }
            for (index in subjects.indices.reversed()) {
                suffixMinScore[index] = suffixMinScore[index + 1] + exactScores[index] * BigDecimal(minimum[index])
                suffixMaxScore[index] = suffixMaxScore[index + 1] + exactScores[index] * BigDecimal(maximum[index])
            }
            fun search(index: Int, count: Int, total: BigDecimal) {
                if (truncation != null) return
                if (nodes == limits.maxNodes) {
                    truncation = Truncation.NODE_CAP
                    return
                }
                nodes++
                val loCount = (count + suffixMinCount[index]).coerceIn(0, maxPossibleCount + 1)
                val hiCount = (count + suffixMaxCount[index]).coerceIn(-1, maxPossibleCount)
                if (loCount > hiCount || possiblePrefix[hiCount + 1] - possiblePrefix[loCount] == 0) return
                if (total + suffixMinScore[index] >= displays.total.high ||
                    total + suffixMaxScore[index] < displays.total.low
                ) return
                if (index == subjects.size) {
                    if (count > 0 && displays.matches(total, count)) {
                        if (candidates.size == limits.maxCandidates) {
                            truncation = Truncation.CANDIDATE_CAP
                        } else {
                            candidates += names.indices.associate { names[it] to weights[it] }
                        }
                    }
                    return
                }
                for (credit in minimum[index]..maximum[index]) {
                    weights[index] = credit
                    search(index + 1, count + credit, total + exactScores[index] * BigDecimal(credit))
                    if (truncation != null) return
                }
            }
            search(0, 0, BigDecimal.ZERO)
        }
        val status = when {
            truncation != null -> InferenceStatus.SEARCH_LIMITED
            candidates.isEmpty() -> InferenceStatus.NO_SOLUTIONS
            candidates.size == 1 -> InferenceStatus.UNIQUE_UNDER_BOUNDS
            else -> InferenceStatus.AMBIGUOUS
        }
        val rankedCandidates = rankCandidates(candidates, names)
        return Inference(status, rankedCandidates, possibleTotals, nodes, truncation)
    }

    private fun rankCandidates(
        candidates: List<Map<String, Int>>,
        names: List<String>,
    ): List<Map<String, Int>> {
        if (candidates.size < 2) return candidates

        val coreSubjects = names.filter(::isCoreSubject).toSet()
        val ranked = candidates.map { candidate ->
            var hasOddCredit = false
            var coreFourCount = 0
            candidate.forEach { (name, credit) ->
                if (credit % 2 != 0) hasOddCredit = true
                if (credit == 4 && name in coreSubjects) coreFourCount++
            }
            RankedCandidate(candidate, hasOddCredit, coreFourCount)
        }
        // Stable sorting keeps DFS order when both ranking keys are equal.
        return ranked.sortedWith(
            compareBy<RankedCandidate> { it.hasOddCredit }
                .thenByDescending { it.coreFourCount },
        ).map { it.candidate }
    }

    private data class RankedCandidate(
        val candidate: Map<String, Int>,
        val hasOddCredit: Boolean,
        val coreFourCount: Int,
    )

    private class ScaledInferenceInputs(
        val scores: LongArray,
        val totalLow: Long,
        val totalHigh: Long,
        val minAcceptedTotal: LongArray,
        val maxAcceptedTotal: LongArray,
    )

    private fun tryScaleInferenceInputs(
        exactScores: List<BigDecimal>,
        displays: Displays,
        maxPossibleCount: Int,
    ): ScaledInferenceInputs? {
        var maxScale = maxOf(
            displays.total.low.scale(),
            displays.total.high.scale(),
            displays.average.low.scale(),
            displays.average.high.scale(),
        )
        for (score in exactScores) {
            if (score.scale() > maxScale) maxScale = score.scale()
        }
        if (maxScale !in 0..9) return null
        return runCatching {
            val totalLow = displays.total.low.movePointRight(maxScale).longValueExact()
            val totalHigh = displays.total.high.movePointRight(maxScale).longValueExact()
            val avgLow = displays.average.low.movePointRight(maxScale).longValueExact()
            val avgHigh = displays.average.high.movePointRight(maxScale).longValueExact()
            val overflowBound = Long.MAX_VALUE / (maxPossibleCount + 2)
            if (avgLow > overflowBound || avgHigh > overflowBound) return null
            val scaledScores = LongArray(exactScores.size) { index ->
                exactScores[index].movePointRight(maxScale).longValueExact()
            }
            val minAcceptedTotal = LongArray(maxPossibleCount + 1)
            val maxAcceptedTotal = LongArray(maxPossibleCount + 1)
            for (count in 1..maxPossibleCount) {
                minAcceptedTotal[count] = maxOf(totalLow, avgLow * count)
                maxAcceptedTotal[count] = minOf(totalHigh, avgHigh * count)
            }
            ScaledInferenceInputs(scaledScores, totalLow, totalHigh, minAcceptedTotal, maxAcceptedTotal)
        }.getOrNull()
    }

    internal fun isCoreSubject(name: String): Boolean =
        name in setOf("國", "數", "英") ||
            listOf("國文", "國語文", "數學", "英文", "英語文").any(name::contains)

    private fun distinctNonBlankSubjectNames(subjects: List<SubjectScore>): List<String>? {
        val names = subjects.map { cleanSubjectName(it.subjectName) }
        return names.takeIf { it.none(String::isBlank) && it.distinct().size == it.size }
    }

    private fun validCredits(credits: Map<String, Int>, names: List<String>): Boolean =
        credits.all { (name, credit) -> name in names && credit in 1..MAX_CREDITS }

    internal fun subjectScore(subject: SubjectScore): BigDecimal? {
        if (subject.absent || subject.cheating) return null
        val display = subject.scoreDisplay.ifBlank {
            val score = subject.score?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return null
            score.toBigDecimal().stripTrailingZeros().toPlainString()
        }
        return decimal(display)?.takeIf(::validScore)
    }

    private fun validScore(score: BigDecimal): Boolean =
        score.scale() in 0..8 && score.precision() <= 18 && score >= BigDecimal.ZERO && score <= hundred

    private fun decimal(display: String): BigDecimal? {
        if (display.length > 32) return null
        val text = display.trim()
        if (!decimalPattern.matches(text)) return null
        return text.toBigDecimalOrNull()?.takeIf { it.scale() <= 8 && it.precision() <= 18 }
    }

    /** Positive HALF_UP displays represent [value-halfUnit, value+halfUnit). */
    private data class Interval(val low: BigDecimal, val high: BigDecimal) {
        fun contains(value: BigDecimal): Boolean = value >= low && value < high
    }

    private fun interval(value: BigDecimal): Interval {
        val halfUnit = BigDecimal("0.5").movePointLeft(value.scale())
        return Interval((value - halfUnit).max(BigDecimal.ZERO), value + halfUnit)
    }

    private data class Displays(val total: Interval, val average: Interval) {
        fun matches(weightedTotal: BigDecimal, count: Int): Boolean = count > 0 &&
            total.contains(weightedTotal) &&
            weightedTotal >= average.low * BigDecimal(count) &&
            weightedTotal < average.high * BigDecimal(count)
    }

    private fun summaryDisplays(summary: ExamSummary?): Displays? {
        summary ?: return null
        val total = summaryTotal(summary.totalScoreDisplay) ?: return null
        val average = summaryAverage(summary.averageScoreDisplay) ?: return null
        return Displays(interval(total), interval(average))
    }

    internal fun summaryTotal(display: String): BigDecimal? =
        decimal(display)?.takeIf { it <= hundred * BigDecimal(MAX_CREDITS * MAX_SUBJECTS) }

    internal fun summaryAverage(display: String): BigDecimal? =
        decimal(display)?.takeIf { it <= hundred }

}
