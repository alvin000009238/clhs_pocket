package com.clhs.score.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.clhs.score.analytics.AnalyticsEvents
import com.clhs.score.analytics.AnalyticsLogger
import com.clhs.score.analytics.AnalyticsParams
import com.clhs.score.analytics.AnalyticsValues
import com.clhs.score.analytics.NoOpAnalyticsLogger
import com.clhs.score.data.AnnouncementReminderRepository
import com.clhs.score.data.AnnouncementReadRepository
import com.clhs.score.data.AnnouncementReminderState
import com.clhs.score.data.AnnouncementUnit
import com.clhs.score.BuildConfig
import com.clhs.score.data.SchoolAnnouncementsRepository
import com.clhs.score.data.schoolAnnouncementsRepository
import com.clhs.score.data.defaultAnnouncementUnits
import com.clhs.score.data.loadAnnouncementReminderSnapshot
import com.clhs.score.reminders.AnnouncementReminderScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

@Immutable
data class AnnouncementReminderUiState(
    val isStateAvailable: Boolean = false,
    val stateLoadFailed: Boolean = false,
    val reminder: AnnouncementReminderState = AnnouncementReminderState(),
    val units: List<AnnouncementUnit> = defaultAnnouncementUnits(),
    val isLoadingUnits: Boolean = true,
    val unitLoadFailed: Boolean = false,
    val isChecking: Boolean = false,
    val checkResult: AnnouncementReminderCheckResult? = null,
    val isApplyingUnits: Boolean = false,
    val unitApplySucceeded: Boolean? = null,
    val unreadIds: Set<String> = emptySet(),
    val isReadingAvailable: Boolean = true,
    val isMarkingAllRead: Boolean = false,
    val readingError: String? = null,
    val markedReadSnapshot: Set<String>? = null,
)

@Immutable
data class AnnouncementReminderCheckResult(
    val newAnnouncementCount: Int?,
    val completedAtMillis: Long,
)

class AnnouncementReminderViewModel internal constructor(
    private val repository: AnnouncementReminderRepository,
    private val announcementsRepository: SchoolAnnouncementsRepository,
    private val schedule: (Int) -> Unit,
    private val cancel: () -> Unit,
    private val analyticsLogger: AnalyticsLogger = NoOpAnalyticsLogger,
    private val readRepository: AnnouncementReadRepository? = null,
) : ViewModel() {
    constructor(
        repository: AnnouncementReminderRepository,
        announcementsRepository: SchoolAnnouncementsRepository,
        scheduler: AnnouncementReminderScheduler,
        analyticsLogger: AnalyticsLogger = NoOpAnalyticsLogger,
    ) : this(repository, announcementsRepository, scheduler::schedule, scheduler::cancel, analyticsLogger)

    private val _uiState = MutableStateFlow(AnnouncementReminderUiState())
    val uiState: StateFlow<AnnouncementReminderUiState> = _uiState.asStateFlow()
    private var unitLoadJob: Job? = null
    private var syncJob: Job? = null
    private var unitApplyJob: Job? = null
    private var scheduledInterval: Int? = null
    private var reconciledSchedule = false

    init {
        readRepository?.let { reading ->
            viewModelScope.launch {
                combine(reading.unreadIds, reading.discoveryAvailable) { ids, available -> ids to available }
                    .retryWhen { error, _ ->
                        if (error is CancellationException) throw error
                        _uiState.update {
                            if (it.isReadingAvailable) it.copy(
                                isReadingAvailable = false,
                                readingError = "公告閱讀狀態暫時無法取得，請稍後再試。",
                            ) else it
                        }
                        delay(5_000.milliseconds)
                        true
                    }.collect { (ids, available) ->
                        _uiState.update { it.copy(unreadIds = ids, isReadingAvailable = available) }
                    }
            }
            viewModelScope.launch {
                reading.discoveryAvailable.collectLatest { available ->
                    if (available) return@collectLatest
                    while (!reading.discoveryAvailable.value) {
                        delay(5_000.milliseconds)
                        try {
                            reading.discover(emptyList())
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                        }
                    }
                }
            }
            viewModelScope.launch {
                reading.errorMessage.collect { message ->
                    if (message != null) _uiState.update { it.copy(readingError = message) }
                }
            }
        }
        viewModelScope.launch {
            repository.state.retryWhen { error, _ ->
                if (error !is IOException) return@retryWhen false
                _uiState.update { it.copy(isStateAvailable = false, stateLoadFailed = true) }
                delay(5_000.milliseconds)
                true
            }.collect { reminder ->
                _uiState.update { it.copy(reminder = reminder, isStateAvailable = true, stateLoadFailed = false) }
                val nextInterval = reminder.intervalMinutes.takeIf { reminder.enabled }
                if (!reconciledSchedule || scheduledInterval != nextInterval) {
                    if (nextInterval == null) {
                        cancel()
                    } else {
                        schedule(nextInterval)
                    }
                    scheduledInterval = nextInterval
                    reconciledSchedule = true
                }
            }
        }
    }

    fun refreshUnits() {
        unitLoadJob?.cancel()
        unitLoadJob = viewModelScope.launch {
            val cached = announcementsRepository.loadCachedFilterOptions().units
            _uiState.update { it.copy(units = cached, isLoadingUnits = true, unitLoadFailed = false) }
            try {
                val units = announcementsRepository.loadFilterOptions().units
                _uiState.update { it.copy(units = units, isLoadingUnits = false) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _uiState.update { it.copy(isLoadingUnits = false, unitLoadFailed = true) }
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (!enabled) {
            syncJob?.cancel()
            _uiState.update { it.copy(isChecking = false) }
            launchUpdate { repository.setEnabled(false) }
            return
        }
        if (_uiState.value.reminder.enabled || _uiState.value.isChecking) return

        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            _uiState.update { it.copy(isChecking = true, checkResult = null) }
            try {
                val state = repository.loadState()
                val announcements = loadSnapshot(state.selectedUnitIds)
                readRepository?.discover(announcements.announcements)
                repository.enableWithBaseline(state.selectedUnitIds, announcements, System.currentTimeMillis())
                analyticsLogger.logEvent(
                    AnalyticsEvents.ANNOUNCEMENT_REMINDER_START,
                    mapOf(AnalyticsParams.RESULT to AnalyticsValues.RESULT_SUCCESS),
                )
                _uiState.update { it.copy(isChecking = false) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _uiState.update {
                    it.copy(
                        isChecking = false,
                        checkResult = AnnouncementReminderCheckResult(null, System.currentTimeMillis()),
                    )
                }
            }
        }
    }

    fun setIntervalMinutes(intervalMinutes: Int) = launchUpdate {
        repository.setIntervalMinutes(intervalMinutes)
    }

    fun applyUnits(unitIds: Set<String>) {
        if (_uiState.value.isApplyingUnits) return
        unitApplyJob?.cancel()
        unitApplyJob = viewModelScope.launch {
            _uiState.update { it.copy(isApplyingUnits = true, unitApplySucceeded = null) }
            try {
                val announcements = loadSnapshot(unitIds)
                readRepository?.discover(announcements.announcements)
                repository.applySelectedUnitIds(unitIds, announcements, System.currentTimeMillis())
                _uiState.update { it.copy(isApplyingUnits = false, unitApplySucceeded = true) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _uiState.update { it.copy(isApplyingUnits = false, unitApplySucceeded = false) }
            }
        }
    }

    fun consumeUnitApplyResult() {
        _uiState.update { it.copy(unitApplySucceeded = null) }
    }

    fun markRead(id: String) {
        val reading = readRepository ?: return
        viewModelScope.launch {
            try {
                reading.markRead(id)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _uiState.update { it.copy(readingError = "無法標記公告為已讀，請稍後再試。") }
            }
        }
    }

    fun markAllRead() {
        val reading = readRepository ?: return
        val current = _uiState.value
        if (!current.isReadingAvailable || current.isMarkingAllRead || current.unreadIds.isEmpty()) return
        val snapshot = current.unreadIds.toSet()
        _uiState.update { it.copy(isMarkingAllRead = true) }
        viewModelScope.launch {
            try {
                reading.markAllRead(snapshot)
                _uiState.update { it.copy(markedReadSnapshot = snapshot) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _uiState.update { it.copy(readingError = "無法將公告全部標為已讀，請稍後再試。") }
            } finally {
                _uiState.update { it.copy(isMarkingAllRead = false) }
            }
        }
    }

    fun consumeMarkedReadSnapshot() {
        _uiState.update { it.copy(markedReadSnapshot = null) }
    }

    fun consumeReadingError() {
        readRepository?.errorMessage?.value = null
        _uiState.update { it.copy(readingError = null) }
    }

    fun consumeCheckResult() {
        _uiState.update { it.copy(checkResult = null) }
    }

    private suspend fun loadSnapshot(
        selectedUnitIds: Set<String>,
    ) = loadAnnouncementReminderSnapshot(
        selectedUnitIds = selectedUnitIds,
        loadPage = { pageIndex, unitId ->
            announcementsRepository.loadPage(pageIndex = pageIndex, unitId = unitId)
        },
    )

    private fun launchUpdate(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _uiState.update {
                    it.copy(checkResult = AnnouncementReminderCheckResult(null, System.currentTimeMillis()))
                }
            }
        }
    }

    companion object {
        fun factory(
            context: Context,
            analyticsLogger: AnalyticsLogger = NoOpAnalyticsLogger,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                val scheduler = AnnouncementReminderScheduler(appContext)
                return AnnouncementReminderViewModel(
                    repository = AnnouncementReminderRepository(appContext),
                    announcementsRepository = schoolAnnouncementsRepository(appContext.cacheDir, BuildConfig.USE_FAKE_DATA),
                    schedule = scheduler::schedule,
                    cancel = scheduler::cancel,
                    analyticsLogger = analyticsLogger,
                    readRepository = AnnouncementReadRepository.get(appContext),
                ) as T
            }
        }
    }
}
