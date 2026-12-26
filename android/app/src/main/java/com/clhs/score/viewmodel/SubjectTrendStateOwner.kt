package com.clhs.score.viewmodel

import androidx.compose.runtime.Immutable

import com.clhs.score.analytics.AnalyticsEvents
import com.clhs.score.analytics.AnalyticsLogger
import com.clhs.score.analytics.AnalyticsParams
import com.clhs.score.analytics.AnalyticsValues
import com.clhs.score.data.mergeDuplicateSubjects
import com.clhs.score.data.AuthenticatedSession
import com.clhs.score.data.ExamSummary
import com.clhs.score.data.GradeReport
import com.clhs.score.data.GradeRepository
import com.clhs.score.data.SchoolAuthenticationException
import com.clhs.score.data.SubjectScore
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.computeSeriesStdDev
import com.clhs.score.data.getSubjectBaseName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.hasValidScore
import com.clhs.score.data.parseYearTerm
import com.clhs.score.data.percentile
import com.clhs.score.data.standardFor
import com.clhs.score.data.subjectZScore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.JsonObject

enum class TrendMetric(val label: String) {
    OVERALL_SUMMARY("加權平均"),
    RAW_SCORE("原始分"),
    CLASS_AVG_DIFF("班均差"),
    Z_SCORE("標準分數"),
    CLASS_PERCENTILE("班排%"),
    YEAR_PERCENTILE("校排%"),
}

@Immutable
data class SubjectFamilyOption(
    val baseName: String,
    val memberKeys: List<String>,
) {
    val summaryLabel: String
        get() = if (memberKeys.size <= 1) {
            memberKeys.firstOrNull() ?: baseName
        } else {
            "$baseName（${memberKeys.joinToString(" / ")}）"
        }
}

@Immutable
data class SubjectTrendSummary(
    val label: String,
    val latest: Double,
    val average: Double,
    val best: Double,
    val worst: Double,
    val latestDelta: Double?,
    val stabilitySd: Double?,
    val count: Int,
    val lowerIsBetter: Boolean = false,
)

@Immutable
data class SubjectTrendUiState(
    val selectedYearValues: Set<String> = emptySet(),
    val selectedSubjectKeys: Set<String> = emptySet(),
    val metric: TrendMetric = TrendMetric.OVERALL_SUMMARY,
    val showClassAverageOverlay: Boolean = true,
    val isLoading: Boolean = false,
    val reports: List<GradeReport> = emptyList(),
    val errorMessage: String? = null,
    val unavailableSubjectName: String? = null,
)

fun buildSubjectFamilyOptions(reports: List<GradeReport>): List<SubjectFamilyOption> {
    val orderedKeys = linkedSetOf<String>()
    reports.forEach { report ->
        report.subjects.forEach { subject ->
            val key = cleanSubjectName(subject.subjectName).substringBefore("-").trim()
            if (key.isNotEmpty()) orderedKeys += key
        }
    }
    val grouped = linkedMapOf<String, MutableList<String>>()
    orderedKeys.forEach { key ->
        val base = getSubjectBaseName(key).ifBlank { key }
        grouped.getOrPut(base) { mutableListOf() }.add(key)
    }
    return grouped.map { (base, keys) -> SubjectFamilyOption(base, keys) }
}

fun buildTrendSummaries(
    reports: List<GradeReport>,
    metric: TrendMetric,
    selectedSubjectKeys: Set<String>,
): List<SubjectTrendSummary> {
    if (reports.isEmpty()) return emptyList()
    if (metric == TrendMetric.OVERALL_SUMMARY) {
        val avgSummary = buildTrendSummary("加權平均", reports.mapNotNull { it.trendAverage() }, lowerIsBetter = false)
        val pctSummary = buildTrendSummary(
            label = "班級前 %",
            values = reports.mapNotNull { report ->
                percentile(report.examSummary?.classRank, report.examSummary?.classCount)?.topPercent?.toDouble()
            },
            lowerIsBetter = true,
        )
        return listOfNotNull(avgSummary, pctSummary)
    }

    val lowerIsBetter = metric == TrendMetric.CLASS_PERCENTILE || metric == TrendMetric.YEAR_PERCENTILE
    return buildSubjectTrendSeries(reports, metric, selectedSubjectKeys).mapNotNull { (baseName, points) ->
        buildTrendSummary(baseName, points.map { it.value }, lowerIsBetter)
    }
}

private fun buildTrendSummary(
    label: String,
    values: List<Double>,
    lowerIsBetter: Boolean,
): SubjectTrendSummary? {
    if (values.isEmpty()) return null
    return SubjectTrendSummary(
        label = label,
        latest = values.last(),
        average = values.sum() / values.size,
        best = if (lowerIsBetter) values.min() else values.max(),
        worst = if (lowerIsBetter) values.max() else values.min(),
        latestDelta = if (values.size >= 2) values.last() - values[values.lastIndex - 1] else null,
        stabilitySd = computeSeriesStdDev(values),
        count = values.size,
        lowerIsBetter = lowerIsBetter,
    )
}

@Immutable
internal data class SubjectTrendPoint(val examIndex: Int, val subject: SubjectScore, val value: Double)

internal fun GradeReport.trendAverage(): Double? = examSummary?.averageScoreDisplay?.toDoubleOrNull()

internal fun buildSubjectTrendSeries(
    reports: List<GradeReport>,
    metric: TrendMetric,
    selectedSubjectKeys: Set<String>,
): Map<String, List<SubjectTrendPoint>> {
    val familyKeys = selectedSubjectKeys.groupBy { getSubjectBaseName(it).ifBlank { it } }
    if (familyKeys.isEmpty()) return emptyMap()

    val familyNames = familyKeys.keys.toList()
    val familyIndexBySubjectKey = HashMap<String, Int>(selectedSubjectKeys.size)
    val pointsByFamily = ArrayList<MutableList<SubjectTrendPoint>>(familyNames.size)
    familyKeys.entries.forEachIndexed { familyIndex, (_, keys) ->
        pointsByFamily.add(mutableListOf())
        keys.forEach { key -> familyIndexBySubjectKey[key] = familyIndex }
    }

    for (examIndex in reports.indices) {
        val report = reports[examIndex]
        val hasPointForFamily = BooleanArray(familyNames.size)
        for (subjectIndex in report.subjects.indices) {
            val subject = report.subjects[subjectIndex]
            val subjectKey = cleanSubjectName(subject.subjectName).substringBefore("-").trim()
            val familyIndex = familyIndexBySubjectKey[subjectKey] ?: continue
            if (hasPointForFamily[familyIndex]) continue

            val value = when (metric) {
                TrendMetric.RAW_SCORE -> subject.takeIf { it.hasValidScore() }?.scoreValue
                TrendMetric.CLASS_AVG_DIFF ->
                    subject.takeIf { it.hasValidScore() && it.hasValidClassAverage() }?.diffValue
                TrendMetric.Z_SCORE -> subjectZScore(subject, report.standardFor(subject, subjectIndex))
                TrendMetric.CLASS_PERCENTILE ->
                    percentile(subject.classRank?.toDouble(), subject.classRankCount)?.topPercent?.toDouble()
                TrendMetric.YEAR_PERCENTILE ->
                    percentile(subject.yearRank?.toDouble(), subject.yearRankCount)?.topPercent?.toDouble()
                TrendMetric.OVERALL_SUMMARY -> null
            }
            value?.takeIf { it.isFinite() }?.let { finiteValue ->
                pointsByFamily[familyIndex].add(SubjectTrendPoint(examIndex, subject, finiteValue))
                hasPointForFamily[familyIndex] = true
            }
        }
    }

    return familyNames.indices.associate { familyIndex ->
        familyNames[familyIndex] to pointsByFamily[familyIndex]
    }
}

internal class SubjectTrendStateOwner(
    private val repository: GradeRepository,
    private val analyticsLogger: AnalyticsLogger,
    private val scope: CoroutineScope,
    private val onAuthenticationExpired: () -> Unit = {},
) {
    private var requestId = 0
    private var loadJob: Job? = null
    private var isInitialized = false
    private var pendingSubjectBaseName: String? = null
    private var pendingDefaultSelection = false
    private val _state = MutableStateFlow(SubjectTrendUiState())

    val state: StateFlow<SubjectTrendUiState> = _state

    fun initialize(
        structure: List<YearTermOption>,
        session: AuthenticatedSession?,
    ) {
        if (isInitialized) return
        if (structure.isEmpty()) {
            _state.update {
                it.copy(isLoading = false, reports = emptyList(), errorMessage = null)
            }
            return
        }

        isInitialized = true
        _state.update {
            it.copy(
                selectedYearValues = structure.map { year -> year.value }.toSet(),
                selectedSubjectKeys = emptySet(),
            )
        }
        load(structure, session)
    }

    fun openForSubject(
        subjectName: String?,
        structure: List<YearTermOption>,
        session: AuthenticatedSession?,
        sourceYearValue: String? = null,
    ) {
        val cleaned = subjectName?.let { cleanSubjectName(it).substringBefore("-").trim() }
        if (cleaned.isNullOrEmpty()) {
            initialize(structure, session)
            return
        }

        pendingSubjectBaseName = getSubjectBaseName(cleaned).ifBlank { cleaned }
        pendingDefaultSelection = false
        val current = _state.value
        val sourceYear = sourceYearValue?.takeIf { value -> structure.any { it.value == value } }
        val years = when {
            !isInitialized -> structure.map { it.value }.toSet()
            sourceYear != null -> current.selectedYearValues + sourceYear
            current.selectedYearValues.isEmpty() -> structure.map { it.value }.toSet()
            else -> current.selectedYearValues
        }
        val needsLoad = years != current.selectedYearValues || (!current.isLoading && current.reports.isEmpty())
        isInitialized = structure.isNotEmpty()
        _state.update {
            it.copy(
                selectedYearValues = years,
                metric = TrendMetric.RAW_SCORE,
                selectedSubjectKeys = emptySet(),
                unavailableSubjectName = null,
                reports = if (needsLoad) emptyList() else it.reports,
            )
        }
        if (needsLoad) {
            load(structure, session)
        } else if (!current.isLoading) {
            applyPendingSubject(current.reports)
        }
    }

    fun setMetric(metric: TrendMetric) {
        val current = _state.value
        val needsDefault = metric != TrendMetric.OVERALL_SUMMARY &&
            current.selectedSubjectKeys.isEmpty() && pendingSubjectBaseName == null
        pendingDefaultSelection = needsDefault && (current.isLoading || current.reports.isEmpty())
        val nextSubjects = if (needsDefault && !current.isLoading) {
            defaultSubjectKeys(current.reports)
        } else {
            current.selectedSubjectKeys
        }
        _state.update { it.copy(metric = metric, selectedSubjectKeys = nextSubjects, unavailableSubjectName = null) }
    }

    private fun defaultSubjectKeys(reports: List<GradeReport>): Set<String> =
        buildSubjectFamilyOptions(reports).take(3).flatMap { it.memberKeys }.toSet()

    fun setShowClassAverageOverlay(show: Boolean) {
        _state.update { it.copy(showClassAverageOverlay = show) }
    }

    fun setYears(
        yearValues: Set<String>,
        structure: List<YearTermOption>,
        session: AuthenticatedSession?,
    ) {
        if (yearValues == _state.value.selectedYearValues) return
        _state.update { it.copy(selectedYearValues = yearValues, reports = emptyList()) }
        load(structure, session)
    }

    fun toggleSubject(subjectKey: String) {
        pendingSubjectBaseName = null
        pendingDefaultSelection = false
        _state.update { state ->
            val selectedSubjects = if (subjectKey in state.selectedSubjectKeys) {
                state.selectedSubjectKeys - subjectKey
            } else {
                state.selectedSubjectKeys + subjectKey
            }
            state.copy(selectedSubjectKeys = selectedSubjects, unavailableSubjectName = null)
        }
    }

    fun toggleSubjectFamily(family: SubjectFamilyOption) {
        pendingSubjectBaseName = null
        pendingDefaultSelection = false
        _state.update { state ->
            val allSelected = family.memberKeys.all { it in state.selectedSubjectKeys }
            val next = if (allSelected) {
                state.selectedSubjectKeys - family.memberKeys.toSet()
            } else {
                state.selectedSubjectKeys + family.memberKeys
            }
            state.copy(selectedSubjectKeys = next, unavailableSubjectName = null)
        }
    }

    fun reset(): Job? {
        requestId++
        val jobToJoin = loadJob
        jobToJoin?.cancel()
        isInitialized = false
        pendingSubjectBaseName = null
        pendingDefaultSelection = false
        _state.value = SubjectTrendUiState()
        return jobToJoin
    }

    private fun applyPendingSubject(reports: List<GradeReport>) {
        val targetBase = pendingSubjectBaseName ?: return
        pendingSubjectBaseName = null
        val families = buildSubjectFamilyOptions(reports)
        val matched = families.firstOrNull { it.baseName == targetBase }
            ?: families.firstOrNull { targetBase in it.memberKeys }
        _state.update {
            it.copy(
                selectedSubjectKeys = matched?.memberKeys.orEmpty().toSet(),
                unavailableSubjectName = targetBase.takeIf { matched == null },
            )
        }
    }

    private fun load(
        structure: List<YearTermOption>,
        session: AuthenticatedSession?,
    ) {
        val currentSession = session ?: return
        val selectedYears = _state.value.selectedYearValues
        val currentRequestId = ++requestId
        loadJob?.cancel()
        val requests = structure
            .filter { it.value in selectedYears }
            .sortedBy { yearTerm ->
                val (year, term) = parseYearTerm(yearTerm.value, "0", "0")
                (year.toIntOrNull() ?: 0) * 10 + (term.toIntOrNull() ?: 0)
            }
            .flatMap { yearTerm ->
                yearTerm.exams.map { exam -> SubjectTrendRequest(yearTerm.value, exam.value, exam.text) }
            }

        if (requests.isEmpty()) {
            logResult(AnalyticsValues.RESULT_EMPTY, selectedYears.size)
            _state.update {
                if (currentRequestId != requestId) it else it.copy(
                    isLoading = false,
                    reports = emptyList(),
                    errorMessage = null,
                )
            }
            return
        }

        _state.update { it.copy(isLoading = true, errorMessage = null) }
        loadJob = scope.launch {
            runCatching {
                supervisorScope {
                    requests.map { request ->
                        async {
                            runCatching {
                                repository.fetchGrades(
                                    currentSession,
                                    request.yearValue,
                                    request.examValue,
                                    false,
                                ).mergeDuplicateSubjects()
                            }.onFailure { error ->
                                error.throwIfCancellation()
                                if (error is SchoolAuthenticationException && currentRequestId == requestId) {
                                    onAuthenticationExpired()
                                }
                            }
                        }
                    }.awaitAll()
                }
            }.onSuccess { results ->
                if (currentRequestId != requestId) return@onSuccess
                val availableReports = results.mapNotNull { it.getOrNull() }
                val reports = availableReports.firstOrNull()?.let { template ->
                    requests.zip(results) { request, result ->
                        result.getOrNull() ?: request.emptyReport(template)
                    }
                }.orEmpty()
                logResult(
                    if (reports.isEmpty()) AnalyticsValues.RESULT_FAILURE else AnalyticsValues.RESULT_SUCCESS,
                    selectedYears.size,
                )
                _state.update {
                    it.copy(
                        isLoading = false,
                        reports = reports,
                        errorMessage = when {
                            reports.isEmpty() -> "載入折線圖資料失敗"
                            availableReports.size != results.size -> "部分資料無法載入"
                            else -> null
                        },
                    )
                }
                if (reports.isNotEmpty()) {
                    if (pendingDefaultSelection) {
                        pendingDefaultSelection = false
                        _state.update { it.copy(selectedSubjectKeys = defaultSubjectKeys(reports)) }
                    }
                    applyPendingSubject(reports)
                }
            }.onFailure { error ->
                if (error is CancellationException && currentRequestId == requestId) {
                    _state.update { it.copy(isLoading = false) }
                }
                error.throwIfCancellation()
                if (currentRequestId != requestId) return@onFailure
                logResult(AnalyticsValues.RESULT_FAILURE, selectedYears.size)
                _state.update {
                    it.copy(
                        isLoading = false,
                        reports = emptyList(),
                        errorMessage = "載入折線圖資料失敗",
                    )
                }
            }
        }
    }

    private fun logResult(result: String, selectedYearCount: Int) {
        analyticsLogger.logEvent(
            AnalyticsEvents.SUBJECT_TREND_LOAD,
            mapOf(
                AnalyticsParams.RESULT to result,
                AnalyticsParams.YEAR_COUNT to selectedYearCount,
                AnalyticsParams.SUBJECT_COUNT to _state.value.selectedSubjectKeys.size,
            ),
        )
    }

    private fun Throwable.throwIfCancellation() {
        if (this is CancellationException) throw this
    }

    private data class SubjectTrendRequest(
        val yearValue: String,
        val examValue: String,
        val examName: String,
    ) {
        fun emptyReport(template: GradeReport): GradeReport {
            val (year, term) = parseYearTerm(yearValue)
            return template.copy(
                message = "",
                examSummary = ExamSummary(
                    year = year.toIntOrNull(),
                    termText = "第 $term 學期",
                    examName = examName,
                    totalScoreDisplay = "",
                    averageScoreDisplay = "",
                    classRank = null,
                    classCount = null,
                    categoryRank = null,
                    categoryRankCount = null,
                    flunkCount = null,
                ),
                subjects = emptyList(),
                standards = emptyList(),
                rawResult = JsonObject(emptyMap()),
                originalSubjectIndices = emptyList(),
            )
        }
    }
}
