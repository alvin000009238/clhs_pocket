package com.clhs.score.viewmodel

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.clhs.score.data.*
import com.clhs.score.domain.overview.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class OverviewReliabilityTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private val viewModels = ViewModelStore()
    private val viewModelJobs = mutableListOf<Job>()
    private val instant = Instant.parse("2026-08-24T00:30:00Z")
    private val auth = MutableStateFlow<AuthState>(AuthState.Authenticated(1))
    private var session: AuthenticatedSession? = AuthenticatedSession("A", "test", emptyMap(), authorizationId = "A-authority")
    private val reminders = MutableStateFlow(GradeReminderState())
    private var report = report("A")
    private var readSchedule: suspend () -> CachedScheduleReport? = { CachedScheduleReport(report, instant.toEpochMilli()) }
    private var readOverviewSchedule: suspend () -> CachedScheduleReport? = { null }
    private var fetchScheduleReport: suspend () -> ScheduleReport = { error("fresh schedule must not fetch") }
    private val fetchTargets = mutableListOf<LocalDate>()
    private val scheduleReads = AtomicInteger()
    private val publicRequests = AtomicInteger()
    private var dispatcher: CoroutineDispatcher = Dispatchers.Unconfined
    private var clock: Clock = Clock.fixed(instant, ZoneId.of("America/Los_Angeles"))

    @Before fun setUp() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun tearDown() {
        viewModels.clear()
        runBlocking { viewModelJobs.joinAll() }
        Dispatchers.resetMain()
    }

    @Test fun repeatedWeatherIoFailureDoesNotStopOtherSourcesAndBacksOff() = runBlocking<Unit> {
        val scheduler = TestCoroutineScheduler()
        dispatcher = UnconfinedTestDispatcher(scheduler)
        Dispatchers.setMain(dispatcher)
        val attempts = AtomicInteger()
        val scheduleResult = CompletableDeferred<CachedScheduleReport?>()
        readSchedule = { scheduleResult.await() }
        val vm = viewModel(flow { attempts.incrementAndGet(); throw IOException("settings unavailable") })
        val public = withContext(Dispatchers.Default) {
            awaitState(vm) { it.hasPartialFailure && it.items.any { item -> item.kind == OverviewItemKind.Announcement } && it.calendarEvents.isNotEmpty() }
        }
        assertTrue(public.weather is OverviewWeatherState.Unavailable)
        assertEquals(1, attempts.get())
        scheduler.advanceTimeBy(999)
        scheduler.runCurrent()
        assertEquals("No retry before the first backoff", 1, attempts.get())
        scheduler.advanceTimeBy(1)
        scheduler.runCurrent()
        assertEquals(2, attempts.get())
        scheduler.advanceTimeBy(1_999)
        scheduler.runCurrent()
        assertEquals("The second backoff must increase", 2, attempts.get())
        scheduler.advanceTimeBy(1)
        scheduler.runCurrent()
        assertEquals(3, attempts.get())
        scheduleResult.complete(CachedScheduleReport(report, instant.toEpochMilli()))
        val loaded = withContext(Dispatchers.Default) { awaitState(vm) { it.hero?.courseName == "A" } }
        assertTrue(loaded.hasPartialFailure)
        assertEquals(2, publicRequests.get())
        viewModels.clear()
        scheduler.advanceTimeBy(30_000)
        scheduler.runCurrent()
        assertEquals("Cleared owners must stop retries", 3, attempts.get())
    }

    @Test fun weatherFailurePreservesSnapshotAndRecoveryClearsFailure() = runBlocking<Unit> {
        val scheduler = TestCoroutineScheduler()
        dispatcher = UnconfinedTestDispatcher(scheduler)
        Dispatchers.setMain(dispatcher)
        val fail = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val vm = viewModel(flow {
            emit(WeatherConfiguration(WeatherSource.OPEN_METEO))
            if (attempts.incrementAndGet() == 1) { fail.await(); throw IOException() }
            awaitCancellation()
        })
        val before = withContext(Dispatchers.Default) { awaitState(vm) { it.weather is OverviewWeatherState.Available } }
        fail.complete(Unit)
        val failed = withContext(Dispatchers.Default) { awaitState(vm) { it.hasPartialFailure } }
        assertEquals(before.weather, failed.weather)
        scheduler.advanceTimeBy(999)
        scheduler.runCurrent()
        assertEquals(1, attempts.get())
        scheduler.advanceTimeBy(1)
        scheduler.runCurrent()
        val recovered = withContext(Dispatchers.Default) { awaitState(vm) { !it.hasPartialFailure && attempts.get() >= 2 } }
        assertTrue(recovered.weather is OverviewWeatherState.Available)
    }

    @Test fun cancellationIsNotConvertedToWeatherFailureOrRetried() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val vm = viewModel(flow {
            attempts.incrementAndGet()
            try {
                emit(WeatherConfiguration(WeatherSource.OPEN_METEO))
                started.complete(Unit)
                awaitCancellation()
            } finally { cancelled.complete(Unit) }
        })
        withTimeout(10_000) { started.await() }
        awaitState(vm) { it.hero != null }
        viewModels.clear()
        withTimeout(10_000) { cancelled.await() }
        assertFalse(vm.uiState.value.hasPartialFailure)
        assertEquals(1, attempts.get())
    }

    @Test fun nonRecoverableWeatherConfigurationFailureIsIsolatedWithoutRetry() = runBlocking<Unit> {
        val scheduler = TestCoroutineScheduler()
        dispatcher = UnconfinedTestDispatcher(scheduler)
        Dispatchers.setMain(dispatcher)
        val attempts = AtomicInteger()
        val vm = viewModel(flow { attempts.incrementAndGet(); throw IllegalStateException("invalid configuration") })
        withContext(Dispatchers.Default) { awaitState(vm) { it.hasPartialFailure && it.hero != null && it.calendarEvents.isNotEmpty() } }
        scheduler.advanceTimeBy(60_000)
        scheduler.runCurrent()
        assertEquals(1, attempts.get())
        viewModels.clear()
    }

    @Test fun futureBrowsingBootstrapFetchesTodayBeforePublishingAnyFutureHero() = runBlocking<Unit> {
        val future = report("future").copy(weekStartDate = "2026-08-31", weekEndDate = "2026-09-06")
        readSchedule = { CachedScheduleReport(future, instant.toEpochMilli()) }
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<ScheduleReport>()
        fetchScheduleReport = { started.complete(Unit); result.await() }
        val vm = viewModel()
        try {
            assertNotNull("A future browsing cache must request today's week",
                withTimeoutOrNull(2_000) { started.await() })
            assertNull("The future browsing hero must never be published", vm.uiState.value.hero)
            assertEquals(listOf(LocalDate.parse("2026-08-24")), fetchTargets)
            result.complete(report("current"))
            awaitState(vm) { it.hero?.courseName == "current" }
        } finally { result.complete(report("current")) }
    }

    @Test fun overviewAdvancesAtFridayClassEndAndKeepsPreparedNextWeekOnReturn() = runBlocking<Unit> {
        val scheduler = TestCoroutineScheduler()
        dispatcher = UnconfinedTestDispatcher(scheduler)
        Dispatchers.setMain(dispatcher)
        val beforeEnd = Instant.parse("2026-08-28T08:54:59Z")
        val millis = AtomicLong(beforeEnd.toEpochMilli())
        clock = object : Clock() {
            override fun getZone(): ZoneId = SCHOOL_ZONE
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(millis.get())
        }
        val current = report("current").copy(items = listOf(ScheduleItem(5, 8, "current")))
        val next = report("next").copy(weekStartDate = "2026-08-31", weekEndDate = "2026-09-06")
        readOverviewSchedule = { CachedScheduleReport(current, beforeEnd.toEpochMilli()) }
        fetchScheduleReport = { readOverviewSchedule = { CachedScheduleReport(next, clock.millis()) }; next }
        val vm = viewModel()
        withContext(Dispatchers.Default) { awaitState(vm) { it.hasSchedule && !it.isScheduleRefreshing } }
        assertEquals("current", vm.uiState.value.hero?.courseName)
        assertTrue(fetchTargets.isEmpty())
        millis.addAndGet(1_000)
        scheduler.advanceTimeBy(1_000)
        scheduler.runCurrent()
        withContext(Dispatchers.Default) { awaitState(vm) { it.hero?.courseName == "next" } }
        assertEquals(listOf(LocalDate.parse("2026-08-31")), fetchTargets)
        vm.refresh()
        scheduler.runCurrent()
        assertEquals("next", vm.uiState.value.hero?.courseName)
        assertEquals("Prepared next week must not refetch today's finished week", 1, fetchTargets.size)
    }

    @Test fun futureBootstrapValidatesTodayThenAdvancesOnceAndPreservesFirstResultIfAdvanceFails() = runBlocking<Unit> {
        clock = Clock.fixed(Instant.parse("2026-08-24T16:00:00Z"), SCHOOL_ZONE)
        val next = report("next").copy(weekStartDate = "2026-08-31", weekEndDate = "2026-09-06")
        readSchedule = { CachedScheduleReport(next, clock.millis()) }
        val current = report("finished current")
        val attempts = AtomicInteger()
        fetchScheduleReport = { if (attempts.incrementAndGet() == 1) current else throw IOException("next week unavailable") }
        val vm = viewModel()
        val failed = awaitState(vm) { it.scheduleFailed }
        assertEquals(listOf(LocalDate.parse("2026-08-25"), LocalDate.parse("2026-08-31")), fetchTargets)
        assertTrue(failed.hasSchedule)
        assertNull(failed.hero)
        assertEquals(2, attempts.get())
    }

    @Test fun scheduleRefreshFailureKeepsPreviouslyLoadedUsableContent() = runBlocking<Unit> {
        val cached = report("cached").copy(scope = ScheduleScope.SEMESTER)
        readOverviewSchedule = { CachedScheduleReport(cached, instant.minusSeconds(7 * 3600).toEpochMilli()) }
        readSchedule = { error("An established Overview snapshot must not read browsing state") }
        fetchScheduleReport = { throw IOException("offline") }
        val state = awaitState(viewModel()) { it.scheduleFailed }
        assertEquals("cached", state.hero?.courseName)
        assertTrue(state.hasSchedule)
        assertFalse(state.isScheduleRefreshing)
    }

    @Test fun freshSemesterBrowsingBootstrapStillRequestsTodaysActualWeek() = runBlocking<Unit> {
        readOverviewSchedule = { null }
        readSchedule = { CachedScheduleReport(report("固定安排").copy(scope = ScheduleScope.SEMESTER), instant.toEpochMilli()) }
        fetchScheduleReport = { report("實際週課程") }
        val state = awaitState(viewModel()) { it.hero?.courseName == "實際週課程" }
        assertEquals(ScheduleScope.CURRENT_WEEK, state.scheduleScope)
        assertEquals(listOf(LocalDate.parse("2026-08-24")), fetchTargets)
    }

    @Test fun unpublishedWeekKeepsReferenceWithoutReportingNetworkFailure() = runBlocking<Unit> {
        val cached = report("cached").copy(scope = ScheduleScope.SEMESTER)
        readOverviewSchedule = { CachedScheduleReport(cached, instant.minusSeconds(7 * 3600).toEpochMilli()) }
        fetchScheduleReport = { throw com.clhs.score.data.ScheduleFetchException(
            com.clhs.score.data.ScheduleFetchResult.Unpublished(LocalDate.parse("2026-08-24"))) }
        val state = awaitState(viewModel()) { it.scheduleUnpublished }
        assertEquals(ScheduleScope.SEMESTER, state.scheduleScope)
        assertEquals("cached", state.hero?.courseName)
        assertFalse(state.scheduleFailed)
        assertFalse(state.isScheduleRefreshing)
        assertTrue(state.hasSchedule)
    }

    @Test fun returningToOverviewKeepsContentWithoutRefreshIndicatorWhileCacheReadIsPending() = runBlocking<Unit> {
        val scheduler = TestCoroutineScheduler()
        dispatcher = UnconfinedTestDispatcher(scheduler)
        Dispatchers.setMain(dispatcher)
        val vm = viewModel()
        val before = withContext(Dispatchers.Default) {
            awaitState(vm) { it.hero != null && it.items.any { item -> item.kind == OverviewItemKind.Announcement } }
        }
        val pending = CompletableDeferred<CachedScheduleReport?>()
        val started = CompletableDeferred<Unit>()
        readSchedule = { started.complete(Unit); pending.await() }
        val sawScheduleRefreshing = java.util.concurrent.atomic.AtomicBoolean(false)
        val observer = launch(Dispatchers.Default) {
            vm.uiState.collect { if (it.isScheduleRefreshing) sawScheduleRefreshing.set(true) }
        }
        try {
            vm.setClockEnabled(true)
            withContext(Dispatchers.Default) { withTimeout(10_000) { started.await() } }
            scheduler.advanceTimeBy(1_000)
            scheduler.runCurrent()
            yield()
            assertEquals(before.hero, vm.uiState.value.hero)
            assertFalse(vm.uiState.value.isInitialLoading)
            assertFalse("Reading an already loaded schedule cache is not a network refresh", sawScheduleRefreshing.get())
            assertFalse("Reading an already loaded schedule cache is not a network refresh", vm.uiState.value.isScheduleRefreshing)
            assertTrue(vm.uiState.value.items.any { it.kind == OverviewItemKind.Announcement })
            pending.complete(CachedScheduleReport(report("updated"), instant.toEpochMilli()))
            withContext(Dispatchers.Default) { awaitState(vm) { it.hero?.courseName == "updated" } }
        } finally {
            observer.cancelAndJoin()
        }

        val fetchStarted = CompletableDeferred<Unit>()
        fetchScheduleReport = { fetchStarted.complete(Unit); awaitCancellation() }
        readSchedule = { CachedScheduleReport(report("updated").copy(scope = ScheduleScope.SEMESTER),
            instant.minusSeconds(7 * 3600).toEpochMilli()) }
        vm.refresh()
        withContext(Dispatchers.Default) { withTimeout(10_000) { fetchStarted.await() } }
        val refreshing = withContext(Dispatchers.Default) { awaitState(vm) { it.isScheduleRefreshing } }
        assertEquals("updated", refreshing.hero?.courseName)
        assertFalse(refreshing.isInitialLoading)
    }

    @Test fun sameAccountRefreshWithEmptyCacheKeepsExistingContent() = runBlocking<Unit> {
        val vm = viewModel()
        val before = awaitState(vm) { it.hero != null && it.items.any { item -> item.kind == OverviewItemKind.Announcement } }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        readSchedule = { started.complete(Unit); release.await(); null }
        try {
            vm.refresh()
            withTimeout(10_000) { started.await() }
            release.complete(Unit)
            delay(100)
            assertTrue(scheduleReads.get() >= 2)
            assertEquals(before.hero, vm.uiState.value.hero)
            assertTrue(vm.uiState.value.items.any { it.kind == OverviewItemKind.Announcement })
            assertFalse(vm.uiState.value.isInitialLoading)
        } finally {
            release.complete(Unit)
            viewModels.clear()
            yield()
        }
    }

    @Test fun logoutImmediatelyIsolatesPrivateContentAndGuestNeverReadsSchedule() = runBlocking<Unit> {
        reminders.value = reminder("A")
        val vm = viewModel()
        val before = awaitState(vm) { it.hero != null && it.items.any { item -> item.kind == OverviewItemKind.GradeUpdate } }
        session = null
        auth.value = AuthState.Guest
        // The render boundary is safe even before the auth collector is scheduled.
        assertNull(before.forGeneration(null).hero)
        assertTrue(before.forGeneration(null).items.none { it.kind.isPrivate() })
        assertNull(vm.uiState.value.hero)
        assertTrue(vm.uiState.value.items.none { it.kind.isPrivate() })
        val reads = scheduleReads.get()
        vm.refresh()
        val guest = awaitState(vm) { it.authGeneration == null && it.calendarEvents.isNotEmpty() && !it.isRefreshing }
        assertTrue(guest.items.none { it.kind.isPrivate() })
        assertEquals(reads, scheduleReads.get())
    }

    @Test fun guestCompletesInitialLoadingWhenPublicSourcesFail() = runBlocking<Unit> {
        session = null
        auth.value = AuthState.Guest
        val vm = viewModel(failPublicRequests = true)

        val failed = awaitState(vm) { it.calendarFailed && it.announcementsFailed }
        assertFalse(failed.isInitialLoading)
        assertTrue(failed.items.none { it.kind.isPrivate() })
        assertEquals(0, scheduleReads.get())
    }

    @Test fun lateAccountARequestCannotOverwriteBOrRestorePrivateDataForGuest() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        readSchedule = {
            started.complete(Unit)
            withContext(NonCancellable) { release.await() }
            returned.complete(Unit)
            CachedScheduleReport(report("late A"), instant.toEpochMilli())
        }
        val vm = viewModel()
        try {
            withTimeout(10_000) { started.await() }
            readSchedule = { CachedScheduleReport(report("B"), instant.toEpochMilli()) }
            session = AuthenticatedSession("B", "test", emptyMap(), authorizationId = "B-authority")
            auth.value = AuthState.Authenticated(2)
            val b = awaitState(vm) { it.hero?.courseName == "B" }
            assertEquals(2L, b.authGeneration)
            assertNull(b.forGeneration(3).hero)
            reminders.value = reminder("A")
            release.complete(Unit)
            withTimeout(10_000) { returned.await() }
            delay(100)
            assertEquals("B", vm.uiState.value.hero?.courseName)
            assertTrue(vm.uiState.value.items.none { it.kind == OverviewItemKind.GradeUpdate })
            reminders.value = reminder("B").copy(latestChangeSet = reminder("A").latestChangeSet)
            delay(50)
            assertTrue(vm.uiState.value.items.none { it.kind == OverviewItemKind.GradeUpdate })
            reminders.value = reminder("B")
            awaitState(vm) { it.items.any { item -> item.kind == OverviewItemKind.GradeUpdate } }
            session = null
            auth.value = AuthState.Guest
            assertNull(vm.uiState.value.hero)
        } finally { release.complete(Unit) }
    }

    @Test fun restoringToAuthenticatedKeepsPublicSourcesWithoutRefetching() = runBlocking<Unit> {
        session = null
        auth.value = AuthState.Restoring
        val vm = viewModel()
        val guestLoaded = awaitState(vm) {
            it.calendarEvents.isNotEmpty() && it.items.any { item -> item.kind == OverviewItemKind.Announcement } && !it.isRefreshing
        }
        val requestsBeforeLogin = publicRequests.get()

        session = AuthenticatedSession("A", "test", emptyMap(), authorizationId = "A-authority")
        auth.value = AuthState.Authenticated(1)
        val loggedIn = awaitState(vm) { it.authGeneration == 1L && it.hero?.courseName == "A" }

        assertEquals(requestsBeforeLogin, publicRequests.get())
        assertEquals(guestLoaded.calendarEvents, loggedIn.calendarEvents)
        assertTrue(loggedIn.items.any { it.kind == OverviewItemKind.Announcement })
    }

    @Test fun schoolClockIgnoresDeviceAndInjectedClockZonesForCoursesCountdownsAndCacheAge() = runBlocking<Unit> {
        val original = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        try {
            val vm = viewModel()
            val state = awaitState(vm) { it.hero != null && it.calendarEvents.isNotEmpty() }
            assertEquals(LocalDateTime.parse("2026-08-24T08:30:00"), state.now)
            assertEquals(OverviewContext.InClass, state.context)
            assertEquals(0.4f, state.hero!!.courseProgress!!, 0.001f)
            val countdown = state.withPreferences(OverviewPreferences(countdownEventIds = setOf(state.calendarEvents.single().id)))
            assertEquals("1 小時", countdown.countdowns.single().label)
            val semester = report.copy(scope = ScheduleScope.SEMESTER)
            assertFalse(scheduleNeedsRefresh(semester, instant.minusSeconds(6 * 3600).toEpochMilli(), instant))
            assertTrue(scheduleNeedsRefresh(semester, instant.minusSeconds(6 * 3600 + 1).toEpochMilli(), instant))
            assertTrue(scheduleNeedsRefresh(semester, instant.plusSeconds(1).toEpochMilli(), instant))
        } finally { TimeZone.setDefault(original) }
    }

    @Test fun overviewClockUpdatesImmediatelyOnReturn() = runBlocking<Unit> {
        val scheduler = TestCoroutineScheduler()
        dispatcher = UnconfinedTestDispatcher(scheduler)
        Dispatchers.setMain(dispatcher)
        val currentMillis = AtomicLong(instant.toEpochMilli())
        clock = object : Clock() {
            override fun getZone(): ZoneId = ZoneId.of("America/Los_Angeles")
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(currentMillis.get())
        }
        val vm = viewModel()
        val initial = withContext(Dispatchers.Default) {
            awaitState(vm) { it.hero != null && it.calendarEvents.isNotEmpty() && !it.isRefreshing }
        }
        currentMillis.addAndGet(1_000)
        scheduler.advanceTimeBy(1_100)
        scheduler.runCurrent()
        assertEquals(initial.now, vm.uiState.value.now)

        vm.setClockEnabled(true)
        scheduler.runCurrent()
        val resumed = withContext(Dispatchers.Default) {
            awaitState(vm) { it.now != initial.now }
        }
        assertEquals(initial.now.plusSeconds(1), resumed.now)
    }

    @Test fun latePrivateResultAfterLogoutCannotRepopulateGuestState() = runBlocking<Unit> {
        val vm = viewModel()
        awaitState(vm) { it.hero != null }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        readSchedule = {
            started.complete(Unit)
            withContext(NonCancellable) { release.await() }
            returned.complete(Unit)
            CachedScheduleReport(report("late private"), instant.toEpochMilli())
        }
        try {
            vm.refresh()
            withTimeout(10_000) { started.await() }
            session = null
            auth.value = AuthState.Guest
            assertNull(vm.uiState.value.hero)
            awaitState(vm) { it.authGeneration == null && it.calendarEvents.isNotEmpty() }
            release.complete(Unit)
            withTimeout(10_000) { returned.await() }
            delay(100)
            assertNull(vm.uiState.value.hero)
            assertTrue(vm.uiState.value.items.none { it.kind.isPrivate() })
        } finally { release.complete(Unit) }
    }

    @Test fun guestYouBikeHonorsVisibilityHiddenPreferenceAndTargetedRefresh() = runBlocking<Unit> {
        val scheduler = TestCoroutineScheduler()
        dispatcher = UnconfinedTestDispatcher(scheduler)
        Dispatchers.setMain(dispatcher)
        auth.value = AuthState.Guest
        val fetches = AtomicInteger()
        val preferences = MutableStateFlow<Preferences>(emptyPreferences())
        val vm = viewModel(
            youBikeRepository = YouBikeRepository(useFakeData = true, now = { instant.plusSeconds(fetches.incrementAndGet().toLong()) }),
            preferences = preferences,
        )
        withContext(Dispatchers.Default) {
            awaitState(vm) { !it.calendarLoading && !it.announcementsLoading && !it.isRefreshing && it.calendarEvents.isNotEmpty() }
        }
        assertEquals(0, fetches.get())
        vm.setClockEnabled(true)
        scheduler.runCurrent()
        val first = withContext(Dispatchers.Default) {
            awaitState(vm) { it.youBike.snapshot != null && !it.youBike.isRefreshing && !it.isRefreshing }
        }
        assertEquals(0, scheduleReads.get())
        val otherRequests = publicRequests.get()
        val fetchesBeforeRefresh = fetches.get()
        vm.refreshYouBike()
        repeat(5) { vm.refreshYouBike() }
        scheduler.runCurrent()
        awaitState(vm) { it.youBike.snapshot?.fetchedAt != first.youBike.snapshot?.fetchedAt && !it.youBike.isRefreshing }
        assertEquals("Repeated targeted refreshes must coalesce", 1, fetches.get() - fetchesBeforeRefresh)
        assertEquals("YouBike refresh must not restart other public sources", otherRequests, publicRequests.get())
        assertEquals(0, scheduleReads.get())
        val refreshedFetches = fetches.get()
        scheduler.runCurrent()
        assertEquals(refreshedFetches, fetches.get())

        preferences.value = mutablePreferencesOf(stringSetPreferencesKey("overview_hidden_sections") to setOf("youbike"))
        scheduler.runCurrent()
        awaitState(vm) { !it.preferences.shows("youbike") }
        val hiddenFetches = fetches.get()
        vm.refreshYouBike()
        scheduler.runCurrent()
        assertEquals("Hidden YouBike must not fetch", hiddenFetches, fetches.get())
        preferences.value = emptyPreferences()
        scheduler.runCurrent()
        awaitState(vm) { it.preferences.shows("youbike") && it.youBike.snapshot?.fetchedAt == instant.plusSeconds(hiddenFetches + 1L) }
        vm.setClockEnabled(false)
        scheduler.runCurrent()
        val inactiveFetches = fetches.get()
        vm.refreshYouBike()
        scheduler.runCurrent()
        assertEquals("Inactive Overview must not fetch YouBike", inactiveFetches, fetches.get())
    }

    @Test fun unavailableYouBikeDoesNotBlockOtherPublicSources() = runBlocking<Unit> {
        auth.value = AuthState.Guest
        val failedClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503).message("Unavailable")
                .body("".toResponseBody()).build()
        }.build()
        val vm = viewModel(youBikeRepository = YouBikeRepository(client = failedClient))
        vm.setClockEnabled(true)
        val state = awaitState(vm) {
            it.youBike.failed && !it.isInitialLoading && it.calendarEvents.isNotEmpty() &&
                it.items.any { item -> item.kind == OverviewItemKind.Announcement }
        }
        assertTrue(state.hasPartialFailure)
        assertNull(state.youBike.snapshot)
        assertTrue(state.items.any { it.kind == OverviewItemKind.Announcement })
        assertEquals(0, scheduleReads.get())
    }

    @Test fun returningToOverviewRechecksExpiredSourcesOnlyOnVisibilityTransitions() = runBlocking<Unit> {
        val millis = AtomicLong(instant.toEpochMilli())
        clock = object : Clock() {
            override fun getZone(): ZoneId = ZoneId.of("UTC")
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(millis.get())
        }
        val vm = viewModel()
        awaitState(vm) { it.hero != null && !it.calendarLoading && !it.announcementsLoading && !it.isRefreshing }
        vm.setClockEnabled(true)
        awaitState(vm) { !it.isRefreshing }
        vm.setClockEnabled(false)
        val requests = publicRequests.get()
        val reads = scheduleReads.get()
        millis.addAndGet(7 * 60 * 60 * 1_000L)
        vm.setClockEnabled(true)
        withTimeout(5_000) {
            while (publicRequests.get() < requests + 2 || scheduleReads.get() <= reads) delay(10)
        }
        awaitState(vm) { !it.isRefreshing }
        val completedReads = scheduleReads.get()
        vm.setClockEnabled(true)
        delay(100)
        assertEquals(completedReads, scheduleReads.get())
        assertEquals(requests + 2, publicRequests.get())
    }

    @Test fun returningToOverviewWithFreshPublicSourcesSkipsPublicRefetch() = runBlocking<Unit> {
        val vm = viewModel()
        awaitState(vm) { it.hero != null && !it.calendarLoading && !it.announcementsLoading && !it.isRefreshing }
        vm.setClockEnabled(true)
        awaitState(vm) { !it.isRefreshing }
        val requests = publicRequests.get()
        vm.setClockEnabled(false)
        vm.setClockEnabled(true)
        delay(100)
        assertEquals(requests, publicRequests.get())
    }

    @Test fun returningToOverviewAdoptsNewerSharedPublicCacheWithoutRefetching() = runBlocking<Unit> {
        val directory = temporaryFolder.newFolder()
        val millis = AtomicLong(instant.toEpochMilli())
        clock = object : Clock() {
            override fun getZone(): ZoneId = ZoneId.of("UTC")
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(millis.get())
        }
        val vm = viewModel(directory = directory)
        awaitState(vm) {
            it.calendarEvents.any { event -> event.title == "校園活動" } &&
                it.announcements.any { announcement -> announcement.title == "公開公告" }
        }
        val updatedAt = instant.plusSeconds(60)
        val campusClient = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if (chain.request().url.encodedPath.endsWith("ics")) {
                ICS.replace("校園活動", "更新活動")
            } else {
                ANNOUNCEMENTS.replace("公開公告", "更新公告")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        NetworkSchoolCalendarRepository(directory, campusClient, nowProvider = { updatedAt }).load(forceRefresh = true)
        NetworkSchoolAnnouncementsRepository(directory, campusClient, nowProvider = { updatedAt }).loadPage(0)
        millis.set(updatedAt.toEpochMilli())
        val requests = publicRequests.get()
        vm.setClockEnabled(true)
        awaitState(vm) {
            it.calendarEvents.any { event -> event.title == "更新活動" } &&
                it.announcements.any { announcement -> announcement.title == "更新公告" }
        }
        assertEquals(requests, publicRequests.get())
    }

    private fun viewModel(
        configuration: Flow<WeatherConfiguration> = flowOf(WeatherConfiguration(WeatherSource.OPEN_METEO)),
        youBikeRepository: YouBikeRepository? = null,
        preferences: Flow<Preferences> = flowOf(emptyPreferences()),
        directory: File = temporaryFolder.newFolder(),
        failPublicRequests: Boolean = false,
    ): OverviewViewModel {
        val publicClient = OkHttpClient.Builder().addInterceptor { chain ->
            publicRequests.incrementAndGet()
            if (failPublicRequests) throw IOException("Public source unavailable")
            val body = if (chain.request().url.encodedPath.endsWith("ics")) ICS else ANNOUNCEMENTS
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val weatherClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(WEATHER.toResponseBody()).build()
        }.build()
        val schedule = object : ScheduleRepository {
            override suspend fun getScheduleYears(): List<ScheduleYearTermOption> = error("unused")
            override suspend fun getScheduleClasses(year: String, term: String): List<ScheduleClassOption> = error("unused")
            override suspend fun getOverviewScheduleSnapshot(): CachedScheduleReport? = readOverviewSchedule()
            override suspend fun getLatestSchedule(): ScheduleReport? = getLatestScheduleSnapshot()?.report
            override suspend fun getLatestScheduleSnapshot(): CachedScheduleReport? { scheduleReads.incrementAndGet(); return readSchedule() }
            override suspend fun fetchSchedule(yearValue: String, year: String, term: String, classNo: String, scope: ScheduleScope, targetDate: LocalDate, expectedSession: AuthenticatedSession?, updateOverviewSnapshot: Boolean, forceRefresh: Boolean, updateBrowseSelection: Boolean): ScheduleReport { fetchTargets += targetDate; return fetchScheduleReport() }
        }
        val settings = SettingsRepository(object : DataStore<Preferences> {
            override val data = preferences
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = error("unused")
        })
        return OverviewViewModel(
            OverviewCoordinator(
                schedule, NetworkSchoolCalendarRepository(directory, publicClient, nowProvider = { clock.instant() }),
                NetworkSchoolAnnouncementsRepository(directory, publicClient, nowProvider = { clock.instant() }),
                reminders, WeatherRepository(directory, client = weatherClient, now = { instant }), configuration, clock,
                youBikeRepository = youBikeRepository,
            ), settings, auth, { session }, dispatcher,
        ).also {
            viewModels.put("overview", it)
            viewModelJobs += it.viewModelScope.coroutineContext.job
        }
    }

    private suspend fun awaitState(vm: OverviewViewModel, predicate: (OverviewState) -> Boolean): OverviewState =
        withTimeout(10_000) { vm.uiState.first(predicate) }

    private fun report(name: String) = ScheduleReport("114_2", "230", ScheduleScope.CURRENT_WEEK,
        weekStartDate = "2026-08-24", weekEndDate = "2026-08-30", items = listOf(ScheduleItem(1, 1, name)))

    private fun reminder(student: String) = GradeReminderState(studentNo = student,
        latestChangeSet = GradeChangeSet(student, "114_2", "E1", "段考", 1,
            listOf(GradeChange("總分", field = GradeChangeField.SUMMARY_TOTAL, oldValue = "1", newValue = "2"))))

    private companion object {
        val ICS = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event
            DTSTART:20260824T013000Z
            DTEND:20260824T023000Z
            SUMMARY:校園活動
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        const val ANNOUNCEMENTS = """[{"pageNum":0,"totalPages":1},{"newsId":"public","title":"公開公告","top":"1","time":"2026-08-24"}]"""
        const val WEATHER = """{"current":{"time":"2026-08-24T08:30","temperature_2m":28,"apparent_temperature":30,"weather_code":0},"hourly":{"time":["2026-08-24T09:00"],"precipitation_probability":[20]}}"""
    }
}
