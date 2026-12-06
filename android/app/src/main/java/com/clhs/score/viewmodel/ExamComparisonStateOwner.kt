package com.clhs.score.viewmodel

import com.clhs.score.data.mergeDuplicateSubjects
import com.clhs.score.data.AuthenticatedSession
import com.clhs.score.data.ExamPairComparison
import com.clhs.score.data.GradeReport
import com.clhs.score.data.GradeRepository
import com.clhs.score.data.HistoryExamRef
import com.clhs.score.data.SchoolAuthenticationException
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.buildExamPairComparison
import com.clhs.score.data.orderedExamRefs
import com.clhs.score.data.parseYearTerm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

@Immutable
data class ExamComparisonUiState(
    val baseRef: HistoryExamRef? = null,
    val targetRef: HistoryExamRef? = null,
    val isLoading: Boolean = false,
    val comparison: ExamPairComparison? = null,
    val errorMessage: String? = null,
)

internal class ExamComparisonStateOwner(
    private val repository: GradeRepository,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onAuthenticationExpired: () -> Unit = {},
) {
    private var requestId = 0
    private var loadJob: Job? = null
    private val reportCache = mutableMapOf<Pair<String, String>, GradeReport>()
    private var comparedReports: Pair<GradeReport, GradeReport>? = null
    private val _state = MutableStateFlow(ExamComparisonUiState())

    val state: StateFlow<ExamComparisonUiState> = _state

    fun updateCachedReport(yearValue: String, examValue: String, report: GradeReport) {
        reportCache[yearValue to examValue] = report
    }

    fun open(
        structure: List<YearTermOption>,
        currentYearValue: String?,
        currentExamValue: String?,
        currentReport: GradeReport?,
        cachedPreviousReport: Pair<HistoryExamRef, GradeReport>?,
        session: AuthenticatedSession?,
        preferredBase: Pair<String, String>? = null,
        preserveSelection: Boolean = false,
    ) {
        val ordered = structure.orderedExamRefs()
        if (ordered.size < 2) {
            requestId++
            loadJob?.cancel()
            _state.value = ExamComparisonUiState(
                targetRef = ordered.lastOrNull(),
                errorMessage = "至少需要兩次段考才能進行對比",
            )
            return
        }

        val existing = _state.value
        val currentKey = currentYearValue to currentExamValue
        val currentIndex = ordered.indexOfFirst { it.key == currentKey }
        val selectedTargetIndex = if (preserveSelection) {
            ordered.indexOfFirst { it.key == existing.targetRef?.key }
        } else {
            -1
        }
        val targetIndex = selectedTargetIndex.takeIf { it >= 0 }
            ?: currentIndex.takeIf { it >= 0 } ?: ordered.lastIndex
        val targetRef = ordered[targetIndex]
        val adjacentRef = ordered[if (targetIndex > 0) targetIndex - 1 else targetIndex + 1]

        if (currentIndex >= 0 && currentReport != null) {
            reportCache[ordered[currentIndex].key] = currentReport
        }
        cachedPreviousReport?.let { (ref, report) -> reportCache[ref.key] = report }

        val requestedBase = ordered.firstOrNull { it.key == preferredBase && it.key != targetRef.key }
        val existingBase = ordered.firstOrNull {
            it.key == existing.baseRef?.key && existing.targetRef?.key == targetRef.key
        }
        val baseRef = if (preserveSelection && existingBase != null) {
            existingBase
        } else {
            requestedBase ?: existingBase?.takeIf { it.key != targetRef.key } ?: adjacentRef
        }
        if (existing.baseRef?.key == baseRef.key && existing.targetRef?.key == targetRef.key &&
            existing.comparison != null && existing.errorMessage == null &&
            comparedReports == (reportCache[baseRef.key] to reportCache[targetRef.key])
        ) {
            return
        }

        _state.update {
            it.copy(baseRef = baseRef, targetRef = targetRef, errorMessage = null)
        }
        loadComparison(baseRef, targetRef, session)
    }

    fun selectBase(ref: HistoryExamRef, session: AuthenticatedSession?) {
        val target = _state.value.targetRef
        if (ref.yearValue == _state.value.baseRef?.yearValue && ref.examValue == _state.value.baseRef?.examValue) return
        _state.update { it.copy(baseRef = ref, errorMessage = null) }
        if (target != null) loadComparison(ref, target, session)
    }

    fun selectTarget(ref: HistoryExamRef, session: AuthenticatedSession?) {
        val base = _state.value.baseRef
        if (ref.yearValue == _state.value.targetRef?.yearValue && ref.examValue == _state.value.targetRef?.examValue) return
        _state.update { it.copy(targetRef = ref, errorMessage = null) }
        if (base != null) loadComparison(base, ref, session)
    }

    fun swap(session: AuthenticatedSession?) {
        val current = _state.value
        val base = current.baseRef ?: return
        val target = current.targetRef ?: return
        _state.update { it.copy(baseRef = target, targetRef = base, errorMessage = null) }
        loadComparison(target, base, session)
    }

    fun retry(session: AuthenticatedSession?) {
        val current = _state.value
        val base = current.baseRef ?: return
        val target = current.targetRef ?: return
        loadComparison(base, target, session)
    }

    fun reset(): Job? {
        requestId++
        val jobToJoin = loadJob
        jobToJoin?.cancel()
        loadJob = null
        reportCache.clear()
        comparedReports = null
        _state.value = ExamComparisonUiState()
        return jobToJoin
    }

    private fun loadComparison(
        baseRef: HistoryExamRef,
        targetRef: HistoryExamRef,
        session: AuthenticatedSession?,
    ) {
        val currentSession = session ?: return
        val currentRequestId = ++requestId
        loadJob?.cancel()
        if (baseRef.key == targetRef.key) {
            _state.update {
                it.copy(isLoading = false, comparison = null, errorMessage = "請選擇兩次不同的考試進行對比")
            }
            return
        }
        loadJob = scope.launch {
            _state.update {
                if (currentRequestId != requestId) it else it.copy(isLoading = true, comparison = null, errorMessage = null)
            }
            runCatching {
                val (baseReport, targetReport) = coroutineScope {
                    val baseDeferred = async { fetchOrCache(currentSession, baseRef) }
                    val targetDeferred = async { fetchOrCache(currentSession, targetRef) }
                    baseDeferred.await() to targetDeferred.await()
                }
                val comparison = withContext(dispatcher) {
                    buildExamPairComparison(
                        baseLabel = formatExamRefLabel(baseRef),
                        base = baseReport,
                        targetLabel = formatExamRefLabel(targetRef),
                        target = targetReport,
                    )
                }
                comparison to (baseReport to targetReport)
            }.onSuccess { (comparison, reports) ->
                if (currentRequestId != requestId) return@onSuccess
                comparedReports = reports
                _state.update {
                    it.copy(
                        isLoading = false,
                        comparison = comparison,
                        errorMessage = null,
                    )
                }
            }.onFailure { error ->
                error.throwIfCancellation()
                if (currentRequestId != requestId) return@onFailure
                if (error is SchoolAuthenticationException) {
                    onAuthenticationExpired()
                    return@onFailure
                }
                _state.update {
                    it.copy(
                        isLoading = false,
                        comparison = null,
                        errorMessage = "載入對比成績失敗，請稍後再試",
                    )
                }
            }
        }
    }

    private suspend fun fetchOrCache(
        session: AuthenticatedSession,
        ref: HistoryExamRef,
    ): GradeReport {
        val key = ref.key
        reportCache[key]?.let { return it }
        val fetchedReport = repository.fetchGrades(session, ref.yearValue, ref.examValue, forceRefresh = false)
            .mergeDuplicateSubjects()
        coroutineContext.ensureActive()
        return reportCache.getOrPut(key) { fetchedReport }
    }

    private fun Throwable.throwIfCancellation() {
        if (this is CancellationException) throw this
    }
}

private val HistoryExamRef.key: Pair<String, String>
    get() = yearValue to examValue

internal fun formatExamRefLabel(ref: HistoryExamRef): String {
    val (year, term) = parseYearTerm(ref.yearValue, defaultYear = "", defaultTerm = "")
    val termLabel = when (term) {
        "1" -> "上"
        "2" -> "下"
        else -> term
    }
    val prefix = if (year.isNotBlank() && termLabel.isNotBlank()) "$year-$termLabel" else ref.yearTerm.text
    return "$prefix ${ref.examName}"
}
