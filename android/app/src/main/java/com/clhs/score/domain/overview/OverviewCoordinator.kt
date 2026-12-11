package com.clhs.score.domain.overview

import com.clhs.score.data.AuthenticatedSession
import com.clhs.score.data.GradeReminderState
import com.clhs.score.data.SchoolAnnouncementsRepository
import com.clhs.score.data.NetworkSchoolCalendarRepository
import com.clhs.score.data.PERIOD_TIMES
import com.clhs.score.data.ScheduleChange
import com.clhs.score.data.ScheduleChangeType
import com.clhs.score.data.ScheduleItem
import com.clhs.score.data.ScheduleReport
import com.clhs.score.data.ScheduleRepository
import com.clhs.score.data.ScheduleScope
import com.clhs.score.data.displayItems
import com.clhs.score.data.SchoolAnnouncementPage
import com.clhs.score.data.SchoolAnnouncement
import com.clhs.score.data.parseAnnouncementDate
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.PersonalCalendarEvent
import com.clhs.score.data.overlaps
import com.clhs.score.data.SchoolCalendarSnapshot
import com.clhs.score.data.parseYearTermOrNull
import com.clhs.score.data.refreshAt
import com.clhs.score.data.refreshTargetDateAt
import com.clhs.score.data.shouldRefreshAt
import com.clhs.score.data.WeatherRepository
import com.clhs.score.data.WeatherRepositoryState
import com.clhs.score.data.WeatherConfiguration
import com.clhs.score.data.WeatherSource
import com.clhs.score.data.YouBikeRepository
import com.clhs.score.data.YouBikeState
import com.clhs.score.data.YouBikeStation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

data class OverviewSession(val generation: Long?, val session: AuthenticatedSession?)

class OverviewCoordinator(
    private val scheduleRepository: ScheduleRepository,
    private val calendarRepository: NetworkSchoolCalendarRepository,
    private val announcementsRepository: SchoolAnnouncementsRepository,
    private val reminderState: Flow<GradeReminderState>,
    private val weatherRepository: WeatherRepository? = null,
    private val weatherConfiguration: Flow<WeatherConfiguration> = flowOf(WeatherConfiguration(WeatherSource.OPEN_METEO)),
    private val clock: Clock = Clock.systemUTC(),
    private val youBikeRepository: YouBikeRepository? = null,
    private val personalEvents: Flow<List<PersonalCalendarEvent>> = flowOf(emptyList()),
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(
        refreshes: Flow<Unit> = flowOf(Unit),
        session: AuthenticatedSession? = null,
        clockEnabled: Flow<Boolean> = flowOf(true),
        youBikeEnabled: Flow<Boolean> = clockEnabled,
        youBikeRefreshes: Flow<Unit> = flowOf(Unit),
        widgets: Flow<List<OverviewWidgetInstance>>? = null,
        weatherRefreshes: Flow<Unit> = emptyFlow(),
        announcementRefreshes: Flow<Unit> = emptyFlow(),
        personalCalendarRefreshes: Flow<Unit> = emptyFlow(),
        sessionFlow: Flow<OverviewSession>? = null,
        scheduleRefreshes: Flow<Unit> = emptyFlow(),
    ): Flow<OverviewState> {
        if (widgets == null) return observeLegacy(
            refreshes, session, clockEnabled, youBikeEnabled, youBikeRefreshes,
            announcementRefreshes = announcementRefreshes,
            personalCalendarRefreshes = personalCalendarRefreshes,
            sessionFlow = sessionFlow,
            scheduleRefreshes = scheduleRefreshes,
        )
        val weatherStates = widgets.map { instances -> instances.filter { it.enabled }.mapNotNull { it.config() as? OverviewWidgetConfig.Weather }.distinct() }
            .distinctUntilChanged().flatMapLatest { configurations ->
                var latest: Map<String, OverviewWeatherState> = emptyMap()
                fun failedStates(): Map<String, OverviewWeatherState> = configurations.associate { config ->
                    val key = config.resourceKey()
                    key to when (val previous = latest[key]) {
                        is OverviewWeatherState.Available -> previous.copy(isRefreshing = false, failed = true)
                        else -> OverviewWeatherState.Unavailable()
                    }
                }
                combine(clockEnabled, weatherConfiguration) { visible, configuration -> visible to configuration }
                    .distinctUntilChanged().flatMapLatest { (visible, _) ->
                        if (!visible || configurations.isEmpty()) flowOf(latest.mapValues { (_, state) ->
                            if (state is OverviewWeatherState.Available) state.copy(isRefreshing = false) else state
                        } to emptySet<String>())
                        else weatherRefreshes.map { true }.onStart { emit(false) }.flatMapLatest { force ->
                            val sources = configurations.map { config ->
                                (weatherRepository?.observe(config.source, config.location, force)
                                    ?: flowOf(WeatherRepositoryState(null, false)))
                                    .map { config.resourceKey() to it.toOverviewWeatherState() }
                                    .onStart {
                                        val key = config.resourceKey()
                                        val previous = latest[key] as? OverviewWeatherState.Available
                                        emit(key to (previous?.copy(isRefreshing = true, failed = false) ?: OverviewWeatherState.Loading))
                                    }
                            }
                            combine(sources) { values ->
                                val states = values.toMap()
                                states to if (force) states.filterValues {
                                    it is OverviewWeatherState.Loading || (it is OverviewWeatherState.Available && it.isRefreshing)
                                }.keys else emptySet()
                            }
                        }
                    }.onEach { if (it.first.isNotEmpty()) latest = it.first }
                    .retryWhen { error, attempt ->
                        if (error !is IOException) return@retryWhen false
                        emit(failedStates() to emptySet())
                        delay((1_000L shl attempt.coerceAtMost(5).toInt()).coerceAtMost(30_000L))
                        true
                    }.catch { error ->
                        error.rethrowCancellation()
                        if (error !is Exception) throw error
                        emit(failedStates() to emptySet())
                    }
            }
        val stations = widgets.map { instances -> instances.filter { it.enabled }.mapNotNull {
            (it.config() as? OverviewWidgetConfig.YouBike)?.station
        }.distinctBy(YouBikeStation::id) }.distinctUntilChanged()
        val bikeStates = youBikeRepository?.observeStations(stations, youBikeEnabled, youBikeRefreshes) ?: flowOf(emptyMap())
        val countdownBoundaries = widgets.map { instances ->
            val configs = instances.filter { it.enabled }.map { it.config() }
            OverviewClockTargets(
                eventIds = configs.filterIsInstance<OverviewWidgetConfig.SchoolEvent>().map { it.eventId }.toSet(),
                personalEventIds = configs.filterIsInstance<OverviewWidgetConfig.PersonalEvent>().map { it.eventId }.toSet(),
                customDeadlines = configs.filterIsInstance<OverviewWidgetConfig.CustomCountdown>().mapNotNull { config ->
                    runCatching { LocalDate.parse(config.date).atTime(config.time?.let(LocalTime::parse) ?: LocalTime.MIDNIGHT) }.getOrNull()
                },
            )
        }.distinctUntilChanged()
        val baseStates = observeLegacy(
            refreshes, session, clockEnabled, youBikeEnabled, youBikeRefreshes,
            legacyPublic = false, announcementRefreshes = announcementRefreshes,
            personalCalendarRefreshes = personalCalendarRefreshes,
            countdownBoundaries = countdownBoundaries,
            sessionFlow = sessionFlow,
            scheduleRefreshes = scheduleRefreshes,
        )
        return combine(baseStates, widgets, weatherStates, bikeStates) { base, layout, weather, bikes ->
            base.copy(widgets = layout, weatherLocations = weather.first, manuallyRefreshingWeatherKeys = weather.second, youBikeStations = bikes,
                weather = weather.first.values.firstOrNull() ?: OverviewWeatherState.Loading,
                youBike = bikes[YouBikeStation.SCHOOL.id] ?: YouBikeState(),
                hasPartialFailure = base.hasPartialFailure || bikes.values.any { it.failed } || weather.first.values.any {
                    it is OverviewWeatherState.Unavailable || (it is OverviewWeatherState.Available && it.failed)
                })
        }.distinctUntilChanged()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeLegacy(
        refreshes: Flow<Unit> = flowOf(Unit),
        session: AuthenticatedSession? = null,
        clockEnabled: Flow<Boolean> = flowOf(true),
        youBikeEnabled: Flow<Boolean> = clockEnabled,
        youBikeRefreshes: Flow<Unit> = flowOf(Unit),
        legacyPublic: Boolean = true,
        announcementRefreshes: Flow<Unit>,
        personalCalendarRefreshes: Flow<Unit>,
        countdownBoundaries: Flow<OverviewClockTargets> = flowOf(OverviewClockTargets()),
        sessionFlow: Flow<OverviewSession>? = null,
        scheduleRefreshes: Flow<Unit> = emptyFlow(),
    ): Flow<OverviewState> {
        val distinctClock = clockEnabled.distinctUntilChanged()
        val visibilityResumes = distinctClock.drop(1).filter { it }.map { Unit }
        val activeSessionFlow = (sessionFlow ?: flowOf(OverviewSession(null, session))).distinctUntilChanged()
        return combine(
            merge(
                channelFlow {
                    var sessionJob: Job? = null
                    var sessionSeq = 0L
                    activeSessionFlow.collect { (generation, activeSession) ->
                        sessionJob?.cancel()
                        sessionJob = null
                        val seq = ++sessionSeq
                        send(OverviewUpdate.SessionChanged(seq, generation, activeSession != null))
                        if (activeSession != null) {
                            sessionJob = launch {
                                launch {
                                    merge(refreshes, scheduleRefreshes)
                                        .flatMapLatest { scheduleUpdates(activeSession, visibilityResumes) }
                                        .collect { update ->
                                            send(OverviewUpdate.PrivateResult(seq, update))
                                        }
                                }
                                launch {
                                    gradeUpdates(activeSession.studentNo).collect { update ->
                                        send(OverviewUpdate.PrivateResult(seq, update))
                                    }
                                }
                            }
                        }
                    }
                },
                refreshes.flatMapLatest {
                    merge(
                        calendarUpdates(visibilityResumes),
                        personalCalendarRefreshes.onStart { emit(Unit) }.flatMapLatest {
                            personalEvents.map<List<PersonalCalendarEvent>, OverviewUpdate> { events ->
                                OverviewUpdate.PersonalCalendar(events.map(PersonalCalendarEvent::asCalendarEvent), failed = false)
                            }.catch { error ->
                                if (error !is IOException) throw error
                                emit(OverviewUpdate.PersonalCalendar(null, failed = true))
                            }
                        },
                        announcementRefreshes.onStart { emit(Unit) }.flatMapLatest { announcementUpdates(visibilityResumes) },
                        if (legacyPublic) weatherUpdates() else emptyFlow(),
                    )
                },
                youBikeRepository?.takeIf { legacyPublic }?.observe(youBikeEnabled, youBikeRefreshes)?.map(OverviewUpdate::YouBike)
                    ?: emptyFlow(),
            ).runningFold(OverviewAccumulator()) { current, update -> current.apply(update) },
            distinctClock, countdownBoundaries,
        ) { accumulator, enabled, boundaries -> Triple(accumulator, enabled, boundaries) }
            .flatMapLatest { (accumulator, enabled, boundaries) ->
                flow {
                    val schoolCount = accumulator.calendarEvents.size
                    val personalCount = accumulator.personalCalendarEvents.size
                    val deadlines = ArrayList<LocalDateTime>(
                        boundaries.customDeadlines.size + (schoolCount + personalCount) * 2,
                    ).apply {
                        addAll(boundaries.customDeadlines)
                        for (e in accumulator.calendarEvents) {
                            add(e.start)
                            add(e.endExclusive)
                        }
                        for (e in accumulator.personalCalendarEvents) {
                            add(e.start)
                            add(e.endExclusive)
                        }
                    }
                    val countdowns = buildList<LocalDateTime>(boundaries.customDeadlines.size + 8) {
                        addAll(boundaries.customDeadlines)
                        for (e in accumulator.calendarEvents) {
                            if (!e.isAllDay && e.id in boundaries.eventIds) {
                                add(e.start)
                                add(e.endExclusive)
                            }
                        }
                        for (e in accumulator.personalCalendarEvents) {
                            if (!e.isAllDay && e.id in boundaries.personalEventIds) {
                                add(e.start)
                                add(e.endExclusive)
                            }
                        }
                    }
                    do {
                        val now = schoolNow()
                        emit(buildState(accumulator, now))
                        if (enabled) delay(overviewClockDelayMillis(now, deadlines, countdowns).milliseconds)
                    } while (enabled)
                }
            }.distinctUntilChanged()
    }

    private fun schoolNow(): LocalDateTime = LocalDateTime.ofInstant(clock.instant(), SCHOOL_ZONE)

    private fun scheduleUpdates(
        session: AuthenticatedSession,
        visibilityResumes: Flow<Unit>,
    ): Flow<OverviewUpdate> = channelFlow {
        send(OverviewUpdate.SourceStarted(OverviewSource.Schedule))
        val wakeups = Channel<Unit>(Channel.CONFLATED)
        launch {
            visibilityResumes.collect { wakeups.trySend(Unit) }
        }
        var cachedReport: ScheduleReport? = null
        while (true) {
            var waitForWakeup = true
            try {
                val overviewSnapshot = scheduleRepository.getOverviewScheduleSnapshot()
                val initialSnapshot = overviewSnapshot ?: scheduleRepository.getLatestScheduleSnapshot()
                val unconfirmedFuture = overviewSnapshot == null && initialSnapshot?.report?.let { report ->
                    report.scope == ScheduleScope.CURRENT_WEEK && report.weekStartDate
                        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        ?.isAfter(schoolNow().toLocalDate()) == true
                } == true
                var needsWeeklyBootstrap = unconfirmedFuture ||
                    (overviewSnapshot == null && initialSnapshot?.report?.scope == ScheduleScope.SEMESTER)
                cachedReport = initialSnapshot?.report?.takeUnless { unconfirmedFuture }
                send(OverviewUpdate.Schedule(cachedReport, refreshing = needsWeeklyBootstrap, failed = false))
                var pendingSnapshot = initialSnapshot
                while (pendingSnapshot != null) {
                    val snapshot = pendingSnapshot
                    pendingSnapshot = null
                    val initialInstant = clock.instant()
                    val initialNow = LocalDateTime.ofInstant(initialInstant, SCHOOL_ZONE)
                    if (!needsWeeklyBootstrap && !scheduleNeedsRefresh(snapshot.report, snapshot.fetchedAtMillis, initialInstant)) {
                        val waitMillis = scheduleRefreshDelayMillis(snapshot.report, initialNow)
                        if (waitMillis > 0) {
                            val wokenByVisibility = withTimeoutOrNull(waitMillis) { wakeups.receive() } != null
                            if (wokenByVisibility) {
                                waitForWakeup = false
                                break
                            }
                        }
                    }
                    if (needsWeeklyBootstrap || scheduleNeedsRefresh(snapshot.report, snapshot.fetchedAtMillis, clock.instant())) {
                        send(OverviewUpdate.Schedule(cachedReport, refreshing = true, failed = false))
                        val yearTerm = parseYearTermOrNull(snapshot.report.yearTermValue)
                        if (yearTerm == null) {
                            send(OverviewUpdate.Schedule(cachedReport, refreshing = false, failed = true))
                            break
                        }
                        val targetDate = if (needsWeeklyBootstrap) schoolNow().toLocalDate()
                        else snapshot.report.refreshTargetDateAt(schoolNow(), afterLastClass = true)
                        val refreshed = scheduleRepository.fetchSchedule(
                            yearValue = snapshot.report.yearTermValue,
                            year = yearTerm.first,
                            term = yearTerm.second,
                            classNo = snapshot.report.classNo,
                            scope = ScheduleScope.CURRENT_WEEK,
                            targetDate = targetDate,
                            expectedSession = session,
                            updateOverviewSnapshot = true,
                            updateBrowseSelection = false,
                        )
                        cachedReport = refreshed
                        val refreshedAt = schoolNow()
                        val nextTarget = refreshed.refreshTargetDateAt(refreshedAt, afterLastClass = true)
                        if (nextTarget > targetDate && refreshed.shouldRefreshAt(refreshedAt, afterLastClass = true)) {
                            send(OverviewUpdate.Schedule(refreshed, refreshing = true, failed = false))
                            val next = scheduleRepository.fetchSchedule(
                                yearValue = refreshed.yearTermValue,
                                year = yearTerm.first,
                                term = yearTerm.second,
                                classNo = refreshed.classNo,
                                scope = ScheduleScope.CURRENT_WEEK,
                                targetDate = nextTarget,
                                expectedSession = session,
                                updateOverviewSnapshot = true,
                                updateBrowseSelection = false,
                            )
                            cachedReport = next
                            send(OverviewUpdate.Schedule(next, refreshing = false, failed = false))
                        } else {
                            send(OverviewUpdate.Schedule(refreshed, refreshing = false, failed = false))
                        }
                        needsWeeklyBootstrap = false
                        pendingSnapshot = cachedReport.takeIf { scheduleRefreshDelayMillis(it, schoolNow()) > 0 }
                            ?.let { com.clhs.score.data.CachedScheduleReport(it, clock.instant().toEpochMilli()) }
                    }
                }
            } catch (error: Exception) {
                error.rethrowCancellation()
                val unpublished = (error as? com.clhs.score.data.ScheduleFetchException)?.result is com.clhs.score.data.ScheduleFetchResult.Unpublished
                send(
                    OverviewUpdate.Schedule(
                        cachedReport ?: (error as? com.clhs.score.data.ScheduleFetchException)?.fallback,
                        refreshing = false,
                        failed = !unpublished,
                        unpublished = unpublished,
                    ),
                )
            }
            if (waitForWakeup) wakeups.receive()
        }
    }

    private fun calendarUpdates(visibilityResumes: Flow<Unit>): Flow<OverviewUpdate> = channelFlow {
        val resumes = Channel<Unit>(Channel.CONFLATED)
        launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                visibilityResumes.collect { resumes.trySend(Unit) }
            } finally {
                resumes.close()
            }
        }
        send(OverviewUpdate.SourceStarted(OverviewSource.Calendar))
        var cached: SchoolCalendarSnapshot? = null
        suspend fun sync(initial: Boolean) {
            try {
                if (initial) {
                    var fetched = false
                    val current = calendarRepository.loadForCoordinator(
                        onCached = { snapshot ->
                            cached = snapshot
                            send(OverviewUpdate.Calendar(snapshot, refreshing = false, failed = false))
                        },
                        onFetching = {
                            fetched = true
                            send(OverviewUpdate.Calendar(cached, refreshing = true, failed = false))
                        },
                    )
                    if (fetched || cached == null) {
                        cached = current
                        send(OverviewUpdate.Calendar(current, refreshing = false, failed = false))
                    }
                } else {
                    val shared = calendarRepository.loadCached()
                    if (shared != null && (cached?.fetchedAt?.let { shared.fetchedAt > it } != false)) {
                        cached = shared
                        send(OverviewUpdate.Calendar(shared, refreshing = false, failed = false))
                    }
                    val currentCached = cached
                    val stale = currentCached == null || Duration.between(currentCached.fetchedAt, clock.instant()).let {
                        it.isNegative || it > CALENDAR_MAX_AGE
                    }
                    if (stale) {
                        send(OverviewUpdate.Calendar(currentCached, refreshing = true, failed = false))
                        val current = calendarRepository.load(forceRefresh = false)
                        cached = current
                        send(OverviewUpdate.Calendar(current, refreshing = false, failed = false))
                    }
                }
            } catch (error: Exception) {
                error.rethrowCancellation()
                send(OverviewUpdate.Calendar(cached, refreshing = false, failed = true))
            }
        }
        sync(initial = true)
        for (resume in resumes) sync(initial = false)
    }

    private fun announcementUpdates(visibilityResumes: Flow<Unit>): Flow<OverviewUpdate> = channelFlow {
        val resumes = Channel<Unit>(Channel.CONFLATED)
        launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                visibilityResumes.collect { resumes.trySend(Unit) }
            } finally {
                resumes.close()
            }
        }
        send(OverviewUpdate.SourceStarted(OverviewSource.Announcements))
        var cached: SchoolAnnouncementPage? = null
        suspend fun sync() {
            try {
                val shared = announcementsRepository.loadCached()
                if (shared != null && (cached?.fetchedAt?.let { shared.fetchedAt > it } != false)) {
                    cached = shared
                    send(OverviewUpdate.Announcements(shared, refreshing = false, failed = false))
                }
                val currentCached = cached
                val stale = currentCached == null || Duration.between(currentCached.fetchedAt, clock.instant()).let {
                    it.isNegative || it > ANNOUNCEMENT_MAX_AGE
                }
                if (stale) {
                    send(OverviewUpdate.Announcements(currentCached, refreshing = true, failed = false))
                    val current = announcementsRepository.loadPage(0)
                    cached = current
                    send(OverviewUpdate.Announcements(current, refreshing = false, failed = false))
                }
            } catch (error: Exception) {
                error.rethrowCancellation()
                send(OverviewUpdate.Announcements(cached, refreshing = false, failed = true))
            }
        }
        sync()
        for (resume in resumes) sync()
    }

    private fun gradeUpdates(studentNo: String): Flow<OverviewUpdate> =
        reminderState.map {
            OverviewUpdate.Grades(
                it.takeIf { state -> state.studentNo == studentNo &&
                    (state.latestChangeSet == null || state.latestChangeSet.studentNo == studentNo) }
                    ?: GradeReminderState(),
            )
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun weatherUpdates(): Flow<OverviewUpdate> {
        val repository = weatherRepository ?: return flowOf(
            OverviewUpdate.Weather(WeatherRepositoryState(null, isRefreshing = false)),
        )
        return weatherConfiguration.distinctUntilChanged()
            .flatMapLatest { repository.observe(it.source) }
            .map<WeatherRepositoryState, OverviewUpdate>(OverviewUpdate::Weather)
            .retryWhen { error, attempt ->
                if (error !is IOException) return@retryWhen false
                emit(OverviewUpdate.WeatherConfigurationFailed)
                delay((1_000L shl attempt.coerceAtMost(5).toInt()).coerceAtMost(30_000L))
                true
            }.catch { error ->
                error.rethrowCancellation()
                if (error !is Exception) throw error
                emit(OverviewUpdate.WeatherConfigurationFailed)
            }
    }

    private fun buildState(accumulator: OverviewAccumulator, now: LocalDateTime): OverviewState {
        val prepared = accumulator.preparedSchedule
        val scheduleItems = prepared?.let { scheduleOverviewItems(it, now) }
            ?: if (
                OverviewSource.Schedule in accumulator.completedSources &&
                OverviewSource.Schedule !in accumulator.failedSources
            ) {
                listOf(scheduleSetupOverviewItem())
            } else {
                emptyList()
            }
        val calendarItems = calendarOverviewItems(accumulator.calendarEvents, now) +
            calendarOverviewItems(accumulator.personalCalendarEvents, now, personal = true)
        val sorted = (scheduleItems + calendarItems + accumulator.gradeItems + accumulator.announcementItems)
            .sortedWith(
                compareBy<OverviewItem> { it.priority.ordinal }
                    .thenBy { it.order }
                    .thenBy { it.eventTime ?: LocalDateTime.MAX },
            )
        val pendingSources = OverviewSource.entries.any { source ->
            source !in accumulator.completedSources &&
                (accumulator.hasActiveSession || source !in PRIVATE_OVERVIEW_SOURCES)
        }
        return OverviewState(
            authGeneration = accumulator.authGeneration,
            calendarEvents = accumulator.calendarEvents,
            personalCalendarEvents = accumulator.personalCalendarEvents,
            personalCalendarFailed = accumulator.personalCalendarFailed,
            personalCalendarLoading = accumulator.personalCalendarLoading,
            announcements = accumulator.announcements,
            now = now,
            context = prepared?.let { overviewContext(it, now) } ?: OverviewContext.NonSchoolDay,
            items = sorted,
            isInitialLoading = pendingSources && sorted.isEmpty(),
            isRefreshing = accumulator.refreshingSources.isNotEmpty(),
            isScheduleRefreshing = OverviewSource.Schedule in accumulator.refreshingSources,
            scheduleFailed = OverviewSource.Schedule in accumulator.failedSources,
            scheduleUnpublished = accumulator.scheduleUnpublished,
            scheduleScope = accumulator.schedule?.scope,
            hasPartialFailure = accumulator.failedSources.isNotEmpty() || accumulator.weatherConfigurationFailed || accumulator.youBike.failed,
            weather = accumulator.weather.toOverviewWeatherState(),
            youBike = accumulator.youBike,
            hero = prepared?.let { scheduleOverviewHero(it, now) },
            hasSchedule = accumulator.schedule != null,
            calendarLoading = OverviewSource.Calendar !in accumulator.completedSources,
            calendarFailed = OverviewSource.Calendar in accumulator.failedSources,
            announcementsLoading = OverviewSource.Announcements !in accumulator.completedSources,
            announcementsFailed = OverviewSource.Announcements in accumulator.failedSources,
        )
    }

    private companion object {
        val CALENDAR_MAX_AGE: Duration = Duration.ofHours(6)
        val ANNOUNCEMENT_MAX_AGE: Duration = Duration.ofMinutes(30)
    }
}

internal fun scheduleNeedsRefresh(
    report: ScheduleReport,
    fetchedAtMillis: Long?,
    now: Instant,
): Boolean {
    val schoolNow = LocalDateTime.ofInstant(now, SCHOOL_ZONE)
    if (report.scope == ScheduleScope.CURRENT_WEEK) {
        val start = report.weekStartDate
            ?.let { value -> runCatching { LocalDate.parse(value) }.getOrNull() }
            ?: return true
        val end = report.weekEndDate
            ?.let { value -> runCatching { LocalDate.parse(value) }.getOrNull() }
            ?: return true
        if (end < start) return true
        val today = schoolNow.toLocalDate()
        if (today < start) return false
        val startMillis = start.atStartOfDay(SCHOOL_ZONE).toInstant().toEpochMilli()
        return today > end || report.shouldRefreshAt(schoolNow, afterLastClass = true) ||
            fetchedAtMillis == null || fetchedAtMillis < startMillis
    }
    val fetchedAt = fetchedAtMillis?.let(Instant::ofEpochMilli) ?: return true
    val age = Duration.between(fetchedAt, now)
    return age.isNegative || age > Duration.ofHours(6)
}

internal fun scheduleNeedsRefresh(
    report: ScheduleReport,
    fetchedAtMillis: Long?,
    now: LocalDateTime,
): Boolean = scheduleNeedsRefresh(
    report,
    fetchedAtMillis,
    now.atZone(SCHOOL_ZONE).toInstant(),
)

internal fun scheduleRefreshDelayMillis(
    report: ScheduleReport,
    now: LocalDateTime,
): Long {
    val weekStart = report.takeIf { it.scope == ScheduleScope.CURRENT_WEEK }?.weekStartDate
        ?.let { runCatching { LocalDate.parse(it).atStartOfDay() }.getOrNull() }
    val boundary = weekStart?.takeIf { now.isBefore(it) } ?: report.refreshAt(afterLastClass = true)
    return boundary?.let { Duration.between(now, it).toMillis() }?.takeIf { it > 0 } ?: 0L
}


internal fun overviewClockDelayMillis(
    now: LocalDateTime,
    deadlines: List<LocalDateTime> = emptyList(),
    countdownDeadlines: List<LocalDateTime> = emptyList(),
): Long {
    // Minute labels need wall-clock ticks and relative countdown ticks, including their exact endpoint.
    val nextMinute = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
    var next = nextMinute
    for (i in 0 until deadlines.size) {
        val d = deadlines[i]
        if (d.isAfter(now) && d.isBefore(next)) {
            next = d
        }
    }
    for (i in 0 until countdownDeadlines.size) {
        val deadline = countdownDeadlines[i]
        if (!deadline.isAfter(now)) continue
        val remaining = Duration.between(now, deadline)
        val boundary = when {
            remaining.toDays() > 0 -> deadline.minusDays(remaining.toDays())
            remaining.toHours() > 0 -> deadline.minusHours(remaining.toHours())
            remaining.toMinutes() > 1 -> deadline.minusMinutes(remaining.toMinutes())
            else -> deadline
        }
        // Floor-based countdown labels change immediately after an exact duration boundary.
        val tick = if (boundary == deadline) boundary else boundary.plusNanos(1_000_000)
        if (tick.isAfter(now) && tick.isBefore(next)) {
            next = tick
        }
    }
    return Duration.between(now, next).toMillis().coerceAtLeast(1L)
}

internal fun overviewContext(report: ScheduleReport?, now: LocalDateTime): OverviewContext =
    if (report == null) OverviewContext.NonSchoolDay else overviewContext(PreparedSchedule(report), now)

private fun overviewContext(prepared: PreparedSchedule, now: LocalDateTime): OverviewContext {
    val todayItems = prepared.itemsForDate(now.toLocalDate())
    if (todayItems.isEmpty()) return OverviewContext.NonSchoolDay
    val time = now.toLocalTime()
    if (todayItems.any { it.contains(time) }) return OverviewContext.InClass
    if (todayItems.any { it.startsAfter(time) }) return OverviewContext.BetweenClasses
    return if (time >= EVENING_START) {
        OverviewContext.Evening
    } else {
        OverviewContext.AfterSchool
    }
}

internal fun scheduleOverviewItems(report: ScheduleReport, now: LocalDateTime): List<OverviewItem> =
    scheduleOverviewItems(PreparedSchedule(report), now)

private fun scheduleOverviewItems(prepared: PreparedSchedule, now: LocalDateTime): List<OverviewItem> {
    val today = now.toLocalDate()
    val nowTime = now.toLocalTime()
    val todayItems = prepared.itemsForDate(today)
    var current: ScheduleItem? = null
    val upcoming = ArrayList<ScheduleItem>(3)
    for (i in 0 until todayItems.size) {
        val item = todayItems[i]
        if (current == null && item.contains(nowTime)) {
            current = item
        } else if (upcoming.size < 3 && item.startsAfter(nowTime)) {
            upcoming.add(item)
        }
    }

    val result = ArrayList<OverviewItem>(6)
    val displayDate = if (current != null || upcoming.isNotEmpty()) today else prepared.nextSchoolDate(today.plusDays(1))
    val todayValid = prepared.isValidOn(today)
    val displayValid = displayDate != null && prepared.isValidOn(displayDate)
    val changes = prepared.sortedChangesWithFingerprints
    for (i in 0 until changes.size) {
        val (change, fingerprint) = changes[i]
        val removedToday = change.type == ScheduleChangeType.REMOVED && todayValid &&
            change.dayOfWeek == today.dayOfWeek.value &&
            change.semesterItem?.let { item ->
                val periodTime = PERIOD_TIMES.getOrNull(item.period - 1)
                val interval = periodTime?.interval
                interval != null && interval.second.isAfter(nowTime)
            } == true
        val date = if (removedToday) today else displayDate
        val valid = if (removedToday) todayValid else displayValid
        if (date != null && valid && change.dayOfWeek == date.dayOfWeek.value) {
            result += change.toOverviewItem(prepared, date, today, fingerprint)
        }
    }

    current?.let { item ->
        result += item.toCourseOverviewItem(
            date = today,
            priority = OverviewPriority.P0,
            kind = OverviewItemKind.CurrentClass,
            titlePrefix = "正在上",
            order = 10,
        )
    }
    for (index in 0 until upcoming.size) {
        val item = upcoming[index]
        result += item.toCourseOverviewItem(
            date = today,
            priority = if (index == 0) OverviewPriority.P0 else OverviewPriority.P1,
            kind = OverviewItemKind.UpcomingClass,
            titlePrefix = if (index == 0) "下一節" else "接下來",
            order = 20 + index,
        )
    }

    if (current == null && upcoming.isEmpty()) {
        displayDate?.let { nextDate ->
            val nextItems = prepared.itemsForDate(nextDate)
            if (nextItems.isNotEmpty()) {
                val first = nextItems[0]
                result += OverviewItem(
                    id = "next-school-day-$nextDate",
                    priority = OverviewPriority.P1,
                    kind = OverviewItemKind.UpcomingClass,
                    title = "${nextSchoolDayLabel(today, nextDate)} · ${nextDate.dayOfWeek.localizedName()}",
                    supportingText = "第 ${first.period} 節 ${first.subjectName}，共 ${nextItems.size} 節課",
                    label = nextDate.format(MONTH_DAY_FORMATTER),
                    icon = "calendar_today",
                    destination = OverviewDestination.Schedule,
                    eventTime = nextDate.atStartOfDay(),
                    order = 30,
                )
            }
        }
    }
    return result
}

internal fun scheduleOverviewHero(report: ScheduleReport, now: LocalDateTime): OverviewHero? =
    scheduleOverviewHero(PreparedSchedule(report), now)

private fun scheduleOverviewHero(prepared: PreparedSchedule, now: LocalDateTime): OverviewHero? {
    val today = now.toLocalDate()
    val nowTime = now.toLocalTime()
    val todayItems = prepared.itemsForDate(today)
    var current: ScheduleItem? = null
    var upcoming: ScheduleItem? = null
    for (i in 0 until todayItems.size) {
        val item = todayItems[i]
        if (current == null && item.contains(nowTime)) {
            current = item
        } else if (upcoming == null && item.startsAfter(nowTime)) {
            upcoming = item
        }
    }
    val item = current ?: upcoming
    if (item != null) {
        val periodTime = PERIOD_TIMES.getOrNull(item.period - 1)
        val startTime = periodTime?.startTime
        val endTime = periodTime?.endTime
        return OverviewHero(
            date = today.atStartOfDay(),
            headline = if (current != null) "正在上課" else "接下來",
            courseLabel = "第 ${item.period} 節",
            courseName = item.subjectName,
            courseKey = OverviewCourseKey(today, item.period),
            teacherName = item.teacherName,
            classroom = item.classroom,
            nextCourse = if (current != null) upcoming?.toOverviewCourse(today) else null,
            scheduleChanges = prepared.overviewChangesOn(today, today),
            startsAt = startTime?.let(today::atTime),
            endsAt = endTime?.let(today::atTime),
            courseProgress = if (current != null && startTime != null && endTime != null) {
                val totalMillis = Duration.between(startTime, endTime).toMillis()
                if (totalMillis > 0L) {
                    (Duration.between(startTime, nowTime).toMillis().toFloat() / totalMillis).coerceIn(0f, 1f)
                } else null
            } else null,
            supportingText = joinNonBlank(item.classroom, item.teacherName),
        )
    }
    val nextDate = prepared.nextSchoolDate(today.plusDays(1)) ?: return null
    val nextItems = prepared.itemsForDate(nextDate)
    val first = nextItems.firstOrNull() ?: return null
    val firstPeriodTime = PERIOD_TIMES.getOrNull(first.period - 1)
    return OverviewHero(
        date = nextDate.atStartOfDay(),
        headline = nextSchoolDayLabel(today, nextDate),
        courseLabel = "第 ${first.period} 節",
        courseName = first.subjectName,
        courseKey = OverviewCourseKey(nextDate, first.period),
        teacherName = first.teacherName,
        classroom = first.classroom,
        scheduleChanges = prepared.overviewChangesOn(nextDate, today),
        startsAt = firstPeriodTime?.startTime?.let(nextDate::atTime),
        endsAt = firstPeriodTime?.endTime?.let(nextDate::atTime),
        supportingText = joinNonBlank(first.classroom, first.teacherName),
    )
}

private fun joinNonBlank(first: String, second: String): String = when {
    first.isNotBlank() && second.isNotBlank() -> "$first · $second"
    first.isNotBlank() -> first
    second.isNotBlank() -> second
    else -> ""
}

private fun ScheduleItem.toOverviewCourse(date: LocalDate): OverviewCourse {
    val periodTime = PERIOD_TIMES.getOrNull(period - 1)
    return OverviewCourse(
        courseLabel = "第 $period 節",
        courseName = subjectName,
        key = OverviewCourseKey(date, period),
        teacherName = teacherName,
        classroom = classroom,
        startsAt = periodTime?.startTime?.let(date::atTime),
        endsAt = periodTime?.endTime?.let(date::atTime),
    )
}

private fun nextSchoolDayLabel(today: LocalDate, date: LocalDate): String =
    when (val days = ChronoUnit.DAYS.between(today, date)) {
        1L -> "明天"
        2L -> "後天"
        else -> "$days 天後"
    }

internal fun scheduleSetupOverviewItem() = OverviewItem(
    id = "schedule-setup",
    priority = OverviewPriority.P1,
    kind = OverviewItemKind.ScheduleSetup,
    title = "尚未有可用的課表",
    supportingText = "完成一次學期與班級選擇後，首頁就能顯示目前與接下來的課程。",
    label = "需要設定",
    icon = "calendar_today",
    destination = OverviewDestination.Schedule,
    order = 35,
)

internal fun calendarOverviewItems(
    snapshot: SchoolCalendarSnapshot,
    now: LocalDateTime,
): List<OverviewItem> = calendarOverviewItems(snapshot.feed.events.sortedBy(SchoolCalendarEvent::start), now)

/** Events are sorted when the source changes; clock ticks only apply time-dependent labels and filtering. */
internal fun calendarOverviewItems(
    sortedEvents: List<SchoolCalendarEvent>,
    now: LocalDateTime,
    personal: Boolean = false,
): List<OverviewItem> {
    if (sortedEvents.isEmpty()) return emptyList()
    val end = now.plusDays(14)
    val today = now.toLocalDate()
    val idPrefix = if (personal) "personal-calendar-" else "calendar-"
    val result = ArrayList<OverviewItem>(minOf(sortedEvents.size, 16))
    for (i in 0 until sortedEvents.size) {
        val event = sortedEvents[i]
        // sortedEvents is ordered by start; once start >= end, no remaining event can overlap [now, end).
        if (!event.start.isBefore(end)) break
        if (!event.overlaps(now, end)) continue
        val startDate = event.start.toLocalDate()
        val daysAway = ChronoUnit.DAYS.between(today, startDate)
        val isOngoing = !event.start.isAfter(now) && event.endExclusive.isAfter(now)
        val isKeyEvent = hasImportantEventWord(event.title)
        val timeText = calendarTimeText(event, now)
        val loc = event.location
        val supportingText = if (loc.isNullOrBlank()) timeText else "$timeText · $loc"
        result.add(
            OverviewItem(
                id = "$idPrefix${event.id}",
                priority = if (daysAway <= 1 || isKeyEvent) OverviewPriority.P1 else OverviewPriority.P3,
                kind = OverviewItemKind.CalendarEvent,
                title = event.title,
                supportingText = supportingText,
                label = when {
                    isOngoing -> "進行中"
                    daysAway == 0L -> "今天"
                    daysAway == 1L -> "明天"
                    else -> event.start.format(MONTH_DAY_FORMATTER)
                },
                icon = "calendar_today",
                destination = if (personal) OverviewDestination.PersonalCalendarEvent(event.id)
                else OverviewDestination.CalendarEvent(event.id),
                eventTime = if (isOngoing) now else event.start,
                displayDate = if (isOngoing) today else startDate,
                order = 40,
            ),
        )
    }
    return result
}

private fun hasImportantEventWord(title: String): Boolean {
    for (i in 0 until IMPORTANT_EVENT_WORDS.size) {
        if (title.contains(IMPORTANT_EVENT_WORDS[i])) return true
    }
    return false
}

internal fun gradeOverviewItems(state: GradeReminderState?): List<OverviewItem> {
    val changeSet = state?.latestChangeSet?.takeIf { it.hasChanges } ?: return emptyList()
    return listOf(
        OverviewItem(
            id = "grade-${changeSet.yearValue}-${changeSet.examValue}-${changeSet.checkedAtMillis}",
            priority = OverviewPriority.P2,
            kind = OverviewItemKind.GradeUpdate,
            title = "${changeSet.examName}有 ${changeSet.changes.size} 項更新",
            supportingText = "查看成績與排名",
            label = "新成績",
            icon = "science",
            destination = OverviewDestination.GradeExam(changeSet.yearValue, changeSet.examValue),
            order = 50,
        ),
    )
}

internal fun announcementOverviewItems(page: SchoolAnnouncementPage): List<OverviewItem> =
    page.announcements
        .asSequence()
        .filter { it.isPinned }
        .map(::announcementOverviewItem)
        .toList()

internal fun announcementOverviewItem(announcement: SchoolAnnouncement): OverviewItem =
    OverviewItem(
        id = "announcement-${announcement.id}",
        priority = OverviewPriority.P2,
        kind = OverviewItemKind.Announcement,
        title = announcement.title,
        supportingText = listOf(announcement.unit, announcement.date).filter(String::isNotBlank).joinToString(" · "),
        label = if (announcement.isPinned) "置頂公告" else "公告",
        displayDate = parseAnnouncementDate(announcement.date),
        icon = "campaign",
        destination = OverviewDestination.Announcement(
            announcement.id,
            announcement.category,
            announcement.externalUrl,
            isExternal = announcement.contentType.equals("url", ignoreCase = true),
        ),
        order = 60,
    )

private enum class OverviewSource { Schedule, Calendar, Announcements, Grades }

private data class OverviewClockTargets(
    val customDeadlines: List<LocalDateTime> = emptyList(),
    val eventIds: Set<String> = emptySet(),
    val personalEventIds: Set<String> = emptySet(),
)

private sealed interface OverviewUpdate {
    data class SourceStarted(val source: OverviewSource) : OverviewUpdate
    data class Schedule(val report: ScheduleReport?, val refreshing: Boolean, val failed: Boolean, val unpublished: Boolean = false) : OverviewUpdate
    data class SessionChanged(val sequence: Long, val generation: Long?, val hasSession: Boolean) : OverviewUpdate
    data class PrivateResult(val sequence: Long, val update: OverviewUpdate) : OverviewUpdate
    data class Calendar(val snapshot: SchoolCalendarSnapshot?, val refreshing: Boolean, val failed: Boolean) : OverviewUpdate
    data class PersonalCalendar(val events: List<SchoolCalendarEvent>?, val failed: Boolean) : OverviewUpdate
    data class Announcements(val page: SchoolAnnouncementPage?, val refreshing: Boolean, val failed: Boolean) : OverviewUpdate
    data class Grades(val state: GradeReminderState) : OverviewUpdate
    data class Weather(val state: WeatherRepositoryState) : OverviewUpdate
    data class YouBike(val state: YouBikeState) : OverviewUpdate
    data object WeatherConfigurationFailed : OverviewUpdate
}

private val PRIVATE_OVERVIEW_SOURCES = setOf(OverviewSource.Schedule, OverviewSource.Grades)

private data class OverviewAccumulator(
    val sessionSequence: Long = 0,
    val authGeneration: Long? = null,
    val hasActiveSession: Boolean = false,
    val schedule: ScheduleReport? = null,
    val preparedSchedule: PreparedSchedule? = null,
    val scheduleUnpublished: Boolean = false,
    val calendarEvents: List<SchoolCalendarEvent> = emptyList(),
    val personalCalendarEvents: List<SchoolCalendarEvent> = emptyList(),
    val personalCalendarFailed: Boolean = false,
    val personalCalendarLoading: Boolean = true,
    val announcementItems: List<OverviewItem> = emptyList(),
    val announcements: List<SchoolAnnouncement> = emptyList(),
    val gradeItems: List<OverviewItem> = emptyList(),
    val weather: WeatherRepositoryState? = null,
    val youBike: YouBikeState = YouBikeState(),
    val weatherConfigurationFailed: Boolean = false,
    val completedSources: Set<OverviewSource> = emptySet(),
    val refreshingSources: Set<OverviewSource> = emptySet(),
    val failedSources: Set<OverviewSource> = emptySet(),
) {
    fun apply(update: OverviewUpdate): OverviewAccumulator = when (update) {
        // Rechecking a loaded schedule cache is not a network refresh.
        is OverviewUpdate.SourceStarted -> if (update.source == OverviewSource.Schedule && update.source in completedSources) this
            else copy(refreshingSources = refreshingSources + update.source)
        is OverviewUpdate.Schedule -> {
            val nextSchedule = update.report ?: schedule.takeIf {
                update.failed || OverviewSource.Schedule in completedSources
            }
            val nextPrepared = when {
                nextSchedule == null -> null
                nextSchedule === schedule -> preparedSchedule
                else -> PreparedSchedule(nextSchedule)
            }
            sourceResult(
                source = OverviewSource.Schedule,
                refreshing = update.refreshing,
                failed = update.failed,
            ).copy(
                scheduleUnpublished = update.unpublished,
                schedule = nextSchedule,
                preparedSchedule = nextPrepared,
            )
        }
        is OverviewUpdate.SessionChanged -> copy(
            sessionSequence = update.sequence,
            authGeneration = update.generation,
            hasActiveSession = update.hasSession,
            scheduleUnpublished = false,
            schedule = null,
            preparedSchedule = null,
            gradeItems = emptyList(),
            completedSources = completedSources - PRIVATE_OVERVIEW_SOURCES,
            refreshingSources = refreshingSources - PRIVATE_OVERVIEW_SOURCES,
            failedSources = failedSources - PRIVATE_OVERVIEW_SOURCES,
        )
        is OverviewUpdate.PrivateResult -> if (sessionSequence == update.sequence) apply(update.update) else this
        is OverviewUpdate.Calendar -> sourceResult(
            source = OverviewSource.Calendar,
            refreshing = update.refreshing,
            failed = update.failed,
        ).copy(calendarEvents = update.snapshot?.feed?.events?.sortedBy(SchoolCalendarEvent::start) ?: calendarEvents)
        is OverviewUpdate.PersonalCalendar -> copy(
            personalCalendarEvents = update.events?.sortedWith(
                compareBy(SchoolCalendarEvent::start, SchoolCalendarEvent::endExclusive, SchoolCalendarEvent::id),
            ) ?: personalCalendarEvents,
            personalCalendarFailed = update.failed,
            personalCalendarLoading = false,
        )
        is OverviewUpdate.Announcements -> sourceResult(
            source = OverviewSource.Announcements,
            refreshing = update.refreshing,
            failed = update.failed,
        ).copy(announcementItems = update.page?.let(::announcementOverviewItems) ?: announcementItems,
            announcements = update.page?.announcements ?: announcements)
        is OverviewUpdate.Grades -> sourceResult(
            source = OverviewSource.Grades,
            refreshing = false,
            failed = false,
        ).copy(gradeItems = gradeOverviewItems(update.state))
        is OverviewUpdate.Weather -> copy(weather = update.state, weatherConfigurationFailed = false)
        is OverviewUpdate.YouBike -> copy(youBike = update.state)
        OverviewUpdate.WeatherConfigurationFailed -> copy(
            weather = weather?.copy(isRefreshing = false) ?: WeatherRepositoryState(null, false),
            weatherConfigurationFailed = true,
        )
    }

    private fun sourceResult(
        source: OverviewSource,
        refreshing: Boolean,
        failed: Boolean,
    ): OverviewAccumulator = copy(
        completedSources = if (refreshing) completedSources else completedSources + source,
        refreshingSources = if (refreshing) refreshingSources + source else refreshingSources - source,
        failedSources = if (failed) failedSources + source else failedSources - source,
    )
}

private class PreparedSchedule(val report: ScheduleReport) {
    private val parsedStartDate: LocalDate? = report.weekStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    private val parsedEndDate: LocalDate? = report.weekEndDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    private val overrideDisplayNames: Map<String, String> = if (report.subjectOverrides.isEmpty()) {
        emptyMap()
    } else {
        buildMap(report.subjectOverrides.size) {
            for (override in report.subjectOverrides) {
                val custom = override.customSubjectName
                if (custom != null && override.originalSubjectName !in this) {
                    put(override.originalSubjectName, custom)
                }
            }
        }
    }
    private val itemsByDay: Array<List<ScheduleItem>> = run {
        val buckets = Array<MutableList<ScheduleItem>?>(8) { null }
        for (item in report.displayItems()) {
            val day = item.dayOfWeek
            if (day in 1..7) {
                val list = buckets[day] ?: ArrayList<ScheduleItem>(8).also { buckets[day] = it }
                list.add(item)
            }
        }
        Array(8) { day ->
            val list = buckets[day]
            if (list == null) emptyList()
            else {
                if (list.size > 1) list.sortBy(ScheduleItem::period)
                list
            }
        }
    }

    val sortedChangesWithFingerprints: List<Pair<ScheduleChange, String>> =
        report.changes.orEmpty()
            .sortedBy(ScheduleChange::period)
            .map { change -> change to change.officialChangeFingerprint(report) }

    fun isValidOn(date: LocalDate): Boolean {
        if (report.scope == ScheduleScope.SEMESTER) return true
        val start = parsedStartDate ?: return false
        val end = parsedEndDate ?: return false
        return date in start..end
    }

    fun itemsForDate(date: LocalDate): List<ScheduleItem> =
        if (!isValidOn(date)) emptyList() else itemsByDay[date.dayOfWeek.value]

    fun nextSchoolDate(start: LocalDate): LocalDate? {
        for (offset in 0L..7L) {
            val candidate = start.plusDays(offset)
            if (isValidOn(candidate) && itemsByDay[candidate.dayOfWeek.value].isNotEmpty()) {
                return candidate
            }
        }
        return null
    }

    fun displaySubjectName(subject: String): String =
        overrideDisplayNames[subject] ?: subject

    fun overviewChangesOn(date: LocalDate, today: LocalDate): List<OverviewItem> {
        if (!isValidOn(date) || sortedChangesWithFingerprints.isEmpty()) return emptyList()
        val day = date.dayOfWeek.value
        val result = ArrayList<OverviewItem>(sortedChangesWithFingerprints.size)
        for (i in 0 until sortedChangesWithFingerprints.size) {
            val (change, fingerprint) = sortedChangesWithFingerprints[i]
            if (change.dayOfWeek == day) {
                result.add(change.toOverviewItem(this, date, today, fingerprint))
            }
        }
        return result
    }
}

private fun WeatherRepositoryState?.toOverviewWeatherState(): OverviewWeatherState = when {
    this == null -> OverviewWeatherState.Loading
    snapshot != null -> OverviewWeatherState.Available(snapshot, isRefreshing, failed)
    else -> OverviewWeatherState.Unavailable(needsCwaApiKey)
}

private fun ScheduleItem.contains(time: LocalTime): Boolean {
    val interval = PERIOD_TIMES.getOrNull(period - 1)?.interval ?: return false
    return !time.isBefore(interval.first) && time.isBefore(interval.second)
}

private fun ScheduleItem.startsAfter(time: LocalTime): Boolean {
    val start = PERIOD_TIMES.getOrNull(period - 1)?.startTime ?: return false
    return start.isAfter(time)
}

private fun ScheduleItem.toCourseOverviewItem(
    date: LocalDate,
    priority: OverviewPriority,
    kind: OverviewItemKind,
    titlePrefix: String,
    order: Int,
): OverviewItem {
    val periodTime = PERIOD_TIMES.getOrNull(period - 1)
    val details = buildString {
        if (periodTime != null) append(periodTime.singleLine)
        if (classroom.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(classroom)
        }
        if (teacherName.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(teacherName)
        }
    }
    return OverviewItem(
        id = "course-$date-$dayOfWeek-$period-$subjectName",
        priority = priority,
        kind = kind,
        title = "$titlePrefix $subjectName",
        supportingText = details,
        label = "第 $period 節",
        icon = "school",
        destination = OverviewDestination.Schedule,
        eventTime = periodTime?.startTime?.let(date::atTime),
        order = order,
    )
}

private fun ScheduleChange.toOverviewItem(
    prepared: PreparedSchedule,
    date: LocalDate,
    today: LocalDate,
    fingerprint: String,
): OverviewItem {
    val effective = if (type == ScheduleChangeType.REMOVED) semesterItem else weekItem ?: semesterItem
    val action = when (type) {
        ScheduleChangeType.ADDED -> "新增課程"
        ScheduleChangeType.MODIFIED -> "調課"
        ScheduleChangeType.REMOVED -> "停課"
    }
    val details = modifiedDetails(prepared::displaySubjectName)
        ?: effective?.subjectName?.let(prepared::displaySubjectName).orEmpty()
    val dayLabel = when (date) {
        today -> "今日"
        today.plusDays(1) -> "明日"
        else -> "週${"一二三四五六日"[date.dayOfWeek.value - 1]}"
    }
    val periodLabel = "一二三四五六七八九".getOrNull(period - 1)?.toString() ?: period.toString()
    return OverviewItem(
        id = "schedule-change-$date-$period-$type-$fingerprint",
        courseChange = OverviewCourseChange(OverviewCourseKey(date, period), type),
        priority = OverviewPriority.P0,
        kind = OverviewItemKind.ScheduleChange,
        title = "${dayLabel}第${periodLabel}節$action",
        supportingText = details.ifBlank { "課表已更新" },
        label = "課程異動",
        icon = "swap_vert",
        destination = OverviewDestination.Schedule,
        order = 0,
    )
}

private const val FNV1A_64_OFFSET_BASIS = -3750763034362895579L
private const val FNV1A_64_PRIME = 1099511628211L

private fun ScheduleChange.officialChangeFingerprint(report: ScheduleReport): String {
    var fnv1aHash = FNV1A_64_OFFSET_BASIS
    var rotatingHash = 0x9E3779B97F4A7C15UL.toLong()

    fun mixString(value: String?) {
        if (value == null) {
            fnv1aHash = (fnv1aHash xor -1L) * FNV1A_64_PRIME
            rotatingHash = (rotatingHash xor 0xFFL) * -7046029254386353131L
            return
        }
        fnv1aHash = (fnv1aHash xor value.length.toLong()) * FNV1A_64_PRIME
        rotatingHash = (rotatingHash xor value.length.toLong()) * -7046029254386353131L
        for (i in 0 until value.length) {
            val ch = value[i].code.toLong()
            fnv1aHash = (fnv1aHash xor ch) * FNV1A_64_PRIME
            rotatingHash = ((rotatingHash shl 7) or (rotatingHash ushr 57)) xor ch
            rotatingHash *= -7046029254386353131L
        }
    }

    fun mixItem(item: ScheduleItem?) {
        mixString(item?.subjectName)
        mixString(item?.teacherName)
        mixString(item?.classroom)
    }

    mixString(report.yearTermValue)
    mixString(report.classNo)
    mixItem(semesterItem)
    mixItem(weekItem)
    return "%016x%016x".format(Locale.ROOT, fnv1aHash, rotatingHash)
}

private fun ScheduleChange.modifiedDetails(displayName: (String) -> String): String? {
    if (type != ScheduleChangeType.MODIFIED) return null
    val before = semesterItem ?: return null
    val after = weekItem ?: return null
    fun changed(label: String, old: String, new: String): String? =
        if (old == new) null else "$label${old.ifBlank { "未提供" }} → ${new.ifBlank { "未提供" }}"
    val subject = if (before.subjectName == after.subjectName) {
        displayName(after.subjectName).takeIf(String::isNotBlank)
    } else {
        changed("", displayName(before.subjectName), displayName(after.subjectName))
            ?: changed("", before.subjectName, after.subjectName)
    }
    return listOfNotNull(
        subject,
        changed("教師 ", before.teacherName, after.teacherName),
        changed("教室 ", before.classroom, after.classroom),
    ).joinToString(" · ").takeIf(String::isNotBlank)
}

private fun calendarTimeText(event: SchoolCalendarEvent, now: LocalDateTime): String = when {
    !event.start.isAfter(now) && event.endExclusive.isAfter(now) && event.isAllDay ->
        "進行中"
    !event.start.isAfter(now) && event.endExclusive.isAfter(now) ->
        "進行中 · ${event.endExclusive.format(TIME_FORMATTER)} 結束"
    event.isAllDay -> "全天 · 開始"
    else -> event.start.format(TIME_FORMATTER) + " 開始"
}

private fun DayOfWeek.localizedName(): String =
    getDisplayName(TextStyle.FULL, Locale.TAIWAN)

private fun Throwable.rethrowCancellation() {
    if (this is CancellationException) throw this
}

private val EVENING_START: LocalTime = LocalTime.of(18, 0)
private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val IMPORTANT_EVENT_WORDS = listOf("段考", "期中", "期末", "放假", "補假", "活動")
