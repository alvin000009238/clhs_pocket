package com.clhs.score.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.clhs.score.data.NetworkSchoolCalendarRepository
import com.clhs.score.data.PersonalCalendarEvent
import com.clhs.score.data.PersonalCalendarRepository
import com.clhs.score.data.OverviewLayoutRepository
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.SchoolCalendarSnapshot
import com.clhs.score.data.SCHOOL_CALENDAR_SEARCH_MAX_LENGTH
import com.clhs.score.data.SCHOOL_COURSE_ZONE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate

@Immutable
data class SchoolCalendarUiState(
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val events: List<SchoolCalendarEvent> = emptyList(),
    val lastUpdatedAt: Instant? = null,
    val skippedRecurringEvents: Int = 0,
    val errorMessage: String? = null,
    val noticeMessage: String? = null,
    val searchQuery: String = "",
    val personalEvents: List<PersonalCalendarEvent> = emptyList(),
    val personalLoading: Boolean = false,
    val personalReadFailed: Boolean = false,
) {
    val visibleEvents: List<SchoolCalendarEvent>
        get() = if (searchQuery.isEmpty()) {
            events
        } else {
            val terms = calendarSearchTerms(searchQuery)
            val exactTermMatches = BooleanArray(terms.size) { index ->
                calendarSearchTermUsesExactMatching(terms[index])
            }
            if (exactTermMatches.none { it }) {
                events.filter { event ->
                    calendarSearchMatchesIgnoringCase(terms, event.title, event.location)
                }
            } else {
                events.filter { event ->
                    calendarSearchMatches(terms, exactTermMatches, event.title, event.location)
                }
            }
        }
}

private val CALENDAR_SEARCH_SEPARATOR = Regex("[\\s\\u3000]+")

/** Every whitespace-separated term must appear in at least one field. */
internal fun calendarSearchTerms(query: String): List<String> = query.split(CALENDAR_SEARCH_SEPARATOR).filter(String::isNotEmpty)

internal fun calendarSearchMatches(query: String, vararg fields: String?): Boolean =
    calendarSearchMatches(calendarSearchTerms(query), *fields)

internal fun calendarSearchMatches(terms: List<String>, vararg fields: String?): Boolean =
    terms.all { term ->
        if (calendarSearchTermUsesExactMatching(term)) {
            fields.any { field -> field?.contains(term) == true }
        } else {
            fields.any { field -> field?.contains(term, ignoreCase = true) == true }
        }
    }

private fun calendarSearchMatches(
    terms: List<String>,
    exactTermMatches: BooleanArray,
    title: String,
    location: String?,
): Boolean = terms.indices.all { index ->
    val term = terms[index]
    if (exactTermMatches[index]) {
        title.contains(term) || location?.contains(term) == true
    } else {
        title.contains(term, ignoreCase = true) || location?.contains(term, ignoreCase = true) == true
    }
}

private fun calendarSearchMatchesIgnoringCase(terms: List<String>, title: String, location: String?): Boolean =
    terms.all { term ->
        title.contains(term, ignoreCase = true) || location?.contains(term, ignoreCase = true) == true
    }

private fun calendarSearchTermUsesExactMatching(term: String): Boolean =
    term.all { character -> character in '\u4E00'..'\u9FFF' || character in '0'..'9' }

class SchoolCalendarViewModel(
    private val loadCached: suspend () -> SchoolCalendarSnapshot?,
    private val loadSnapshot: suspend (forceRefresh: Boolean) -> SchoolCalendarSnapshot,
    private val todayProvider: () -> LocalDate = { LocalDate.now(SCHOOL_COURSE_ZONE) },
    private val targetEventId: String? = null,
    private val includeHistory: Boolean = false,
    private val personalRepository: PersonalCalendarRepository? = null,
    private val migrateLegacyCountdowns: suspend () -> Unit = {},
) : ViewModel() {
    private var loadJob: Job? = null
    private var personalJob: Job? = null
    private var lastShownSnapshot: SchoolCalendarSnapshot? = null
    private var lastShownToday: LocalDate? = null
    private val _uiState = MutableStateFlow(SchoolCalendarUiState(personalLoading = personalRepository != null))
    val uiState: StateFlow<SchoolCalendarUiState> = _uiState.asStateFlow()

    init {
        load(forceRefresh = false, includeCache = true)
        retryPersonal()
    }

    fun retryPersonal() {
        val repository = personalRepository ?: return
        personalJob?.cancel()
        _uiState.update { it.copy(personalLoading = true, personalReadFailed = false) }
        personalJob = viewModelScope.launch {
            try {
                migrateLegacyCountdowns()
                repository.events.collect { events ->
                    _uiState.update { it.copy(personalEvents = events, personalLoading = false, personalReadFailed = false) }
                }
            } catch (error: java.io.IOException) {
                _uiState.update { it.copy(personalLoading = false, personalReadFailed = true) }
            }
        }
    }

    suspend fun savePersonal(event: PersonalCalendarEvent, isNew: Boolean) {
        requirePersonalRepository().save(event, isNew)
    }

    suspend fun deletePersonal(id: String) {
        requirePersonalRepository().delete(id)
    }

    suspend fun clearPersonal() {
        requirePersonalRepository().clear()
    }

    private fun requirePersonalRepository(): PersonalCalendarRepository {
        if (_uiState.value.personalLoading || _uiState.value.personalReadFailed) {
            throw java.io.IOException("Personal calendar not available")
        }
        return checkNotNull(personalRepository)
    }

    fun refresh() {
        load(forceRefresh = true, includeCache = false)
    }

    fun consumeNotice() {
        _uiState.update { it.copy(noticeMessage = null) }
    }

    fun search(keyword: String) {
        val normalizedKeyword = keyword.trim().take(SCHOOL_CALENDAR_SEARCH_MAX_LENGTH)
        if (normalizedKeyword == _uiState.value.searchQuery) return
        _uiState.update { it.copy(searchQuery = normalizedKeyword) }
    }

    fun clearSearch() {
        search("")
    }

    private fun load(forceRefresh: Boolean, includeCache: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (includeCache) {
                val cached = try {
                    loadCached()
                } catch (error: Exception) {
                    error.throwIfCancellation()
                    null
                }
                cached?.let(::showSnapshot)
            }

            val hasLoadedData = _uiState.value.lastUpdatedAt != null
            _uiState.update {
                it.copy(
                    isInitialLoading = !hasLoadedData,
                    isRefreshing = hasLoadedData,
                    errorMessage = null,
                    noticeMessage = null,
                )
            }

            try {
                showSnapshot(loadSnapshot(forceRefresh))
            } catch (error: Exception) {
                error.throwIfCancellation()
                _uiState.update { state ->
                    if (state.lastUpdatedAt != null) {
                        state.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            noticeMessage = "無法更新，暫時顯示已儲存的行事曆",
                        )
                    } else {
                        state.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            errorMessage = "暫時無法取得行事曆，請檢查網路後再試一次。",
                        )
                    }
                }
            }
        }
    }

    private fun showSnapshot(snapshot: SchoolCalendarSnapshot) {
        val today = todayProvider()
        if (snapshot == lastShownSnapshot && today == lastShownToday) {
            _uiState.update {
                if (!it.isInitialLoading && !it.isRefreshing && it.errorMessage == null) it
                else it.copy(isInitialLoading = false, isRefreshing = false, errorMessage = null)
            }
            return
        }
        lastShownSnapshot = snapshot
        lastShownToday = today
        val startOfToday = today.atStartOfDay()
        _uiState.update {
            it.copy(
                isInitialLoading = false,
                isRefreshing = false,
                events = snapshot.feed.events
                    .filter { event -> includeHistory || event.id == targetEventId || event.endExclusive.isAfter(startOfToday) }
                    .sortedBy(SchoolCalendarEvent::start),
                lastUpdatedAt = snapshot.fetchedAt,
                skippedRecurringEvents = snapshot.feed.skippedRecurringEvents,
                errorMessage = null,
            )
        }
    }

    private fun Throwable.throwIfCancellation() {
        if (this is CancellationException) throw this
    }

    companion object {
        fun factory(
            context: Context,
            targetEventId: String? = null,
            fullCalendar: Boolean = false,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val repository = NetworkSchoolCalendarRepository(context.applicationContext.cacheDir)
                return SchoolCalendarViewModel(
                    targetEventId = targetEventId,
                    includeHistory = fullCalendar,
                    personalRepository = if (fullCalendar) PersonalCalendarRepository(context) else null,
                    migrateLegacyCountdowns = {
                        // A layout read failure should not keep existing personal events out of the calendar.
                        try {
                            OverviewLayoutRepository.get(context).migrateLegacyCountdowns()
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                        }
                    },
                    loadCached = repository::loadCached,
                    loadSnapshot = repository::load,
                ) as T
            }
        }
    }
}
