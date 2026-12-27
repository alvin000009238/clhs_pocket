package com.clhs.score.viewmodel

import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.SchoolCalendarFeed
import com.clhs.score.data.SchoolCalendarSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class SchoolCalendarViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun targetedCalendarKeepsOnlyRequestedPastEventAlongsideUpcomingEvents() = runTest(dispatcher) {
        val loaded = snapshot(
            event("target", LocalDateTime.of(2026, 8, 7, 0, 0)),
            event("other-past", LocalDateTime.of(2026, 8, 8, 0, 0)),
            event("future", LocalDateTime.of(2026, 8, 10, 0, 0)),
        )
        val viewModel = SchoolCalendarViewModel(
            loadCached = { loaded }, loadSnapshot = { loaded },
            todayProvider = { LocalDate.of(2026, 8, 9) }, targetEventId = "target",
        )
        runCurrent()
        assertEquals(listOf("target", "future"), viewModel.uiState.value.events.map { it.id })
        viewModel.refresh()
        runCurrent()
        assertEquals(listOf("target", "future"), viewModel.uiState.value.events.map { it.id })
    }

    @Test
    fun failedRefreshKeepsCachedAgendaAndShowsNotice() = runTest(dispatcher) {
        val cached = snapshot(event("future", LocalDateTime.of(2026, 8, 10, 0, 0)))
        val viewModel = SchoolCalendarViewModel(
            loadCached = { cached },
            loadSnapshot = { throw IOException("offline") },
            todayProvider = { LocalDate.of(2026, 8, 9) },
        )

        runCurrent()

        val state = viewModel.uiState.value
        assertEquals(listOf("future"), state.events.map(SchoolCalendarEvent::id))
        assertEquals("無法更新，暫時顯示已儲存的行事曆", state.noticeMessage)
        assertNull(state.errorMessage)
        assertFalse(state.isInitialLoading)
        assertFalse(state.isRefreshing)
    }

    @Test
    fun successfulLoadFiltersFinishedDatesAndKeepsToday() = runTest(dispatcher) {
        val loaded = SchoolCalendarSnapshot(
            feed = SchoolCalendarFeed(
                events = listOf(
                    event("past", LocalDateTime.of(2026, 8, 8, 0, 0)),
                    event("today", LocalDateTime.of(2026, 8, 9, 9, 0)),
                    event("future", LocalDateTime.of(2026, 8, 10, 0, 0)),
                ),
            ),
            fetchedAt = Instant.parse("2026-08-09T00:00:00Z"),
        )
        val viewModel = SchoolCalendarViewModel(
            loadCached = { null },
            loadSnapshot = { loaded },
            todayProvider = { LocalDate.of(2026, 8, 9) },
        )

        runCurrent()

        val state = viewModel.uiState.value
        assertEquals(listOf("today", "future"), state.events.map(SchoolCalendarEvent::id))
        assertFalse(state.isInitialLoading)
        assertFalse(state.isRefreshing)
    }

    @Test
    fun searchFiltersEventsByTitleOrLocationAndClearingRestoresAgenda() = runTest(dispatcher) {
        val viewModel = SchoolCalendarViewModel(
            loadCached = { null },
            loadSnapshot = {
                snapshot(
                    event("exam", LocalDateTime.of(2026, 8, 10, 9, 0), location = "中壢高中禮堂"),
                    event("holiday", LocalDateTime.of(2026, 8, 11, 0, 0)),
                )
            },
            todayProvider = { LocalDate.of(2026, 8, 9) },
        )
        runCurrent()

        viewModel.search("  禮堂  ")
        assertEquals("禮堂", viewModel.uiState.value.searchQuery)
        assertEquals(listOf("exam"), viewModel.uiState.value.visibleEvents.map(SchoolCalendarEvent::id))

        viewModel.search("不存在")
        assertTrue(viewModel.uiState.value.visibleEvents.isEmpty())

        viewModel.clearSearch()
        assertEquals(listOf("exam", "holiday"), viewModel.uiState.value.visibleEvents.map(SchoolCalendarEvent::id))
    }

    @Test
    fun searchRequiresEveryWhitespaceSeparatedTermInSomeField() = runTest(dispatcher) {
        val viewModel = SchoolCalendarViewModel(
            loadCached = { null },
            loadSnapshot = {
                snapshot(
                    event("期中考", LocalDateTime.of(2026, 8, 10, 9, 0), location = "松風館"),
                    event("期中考複習", LocalDateTime.of(2026, 8, 11, 9, 0), location = "禮堂"),
                )
            },
            todayProvider = { LocalDate.of(2026, 8, 9) },
        )
        runCurrent()

        viewModel.search("期中考 松風館")
        assertEquals(listOf("期中考"), viewModel.uiState.value.visibleEvents.map(SchoolCalendarEvent::id))

        viewModel.search("期中考\u3000禮堂")
        assertEquals(listOf("期中考複習"), viewModel.uiState.value.visibleEvents.map(SchoolCalendarEvent::id))

        viewModel.search("期中考 操場")
        assertTrue(viewModel.uiState.value.visibleEvents.isEmpty())

        viewModel.search("期中考")
        assertEquals(listOf("期中考", "期中考複習"), viewModel.uiState.value.visibleEvents.map(SchoolCalendarEvent::id))
    }

    @Test
    fun visibleEventsMatchesOriginalSearchAcrossLargeAgendaAndUnicodeBoundaries() {
        val start = LocalDateTime.of(2026, 8, 10, 9, 0)
        val events = List(5_000) { index ->
            val title = when {
                index % 17 == 0 -> "高一第一次段考"
                index % 29 == 0 -> "School Club"
                index % 31 == 0 -> "Σχολείο活動"
                index % 37 == 0 -> "𠮷野活動"
                else -> "校園活動與社團課程練習第${index}場"
            }
            val location = when {
                index % 5 == 0 -> "教學大樓101教室"
                index % 3 == 0 -> "English Club"
                else -> null
            }
            event("synthetic-$index", start, location = location, title = title)
        }
        val queries = listOf(
            "",
            " \t\u3000",
            "段考",
            "活動 教室",
            "園遊會",
            "club",
            "段考 Club",
            "段考\u3000Club",
            "101教室",
            "ſchool",
            "ς",
            "𠮷",
            "１",
            "段考–",
        )

        for (query in queries) {
            val terms = calendarSearchTerms(query)
            val expected = events.filter { event ->
                terms.all { term ->
                    event.title.contains(term, ignoreCase = true) ||
                        event.location?.contains(term, ignoreCase = true) == true
                }
            }
            val actual = SchoolCalendarUiState(events = events, searchQuery = query).visibleEvents
            assertEquals("query=$query", expected.map(SchoolCalendarEvent::id), actual.map(SchoolCalendarEvent::id))
        }
    }

    @Test
    fun calendarSearchMatcherPreservesNullEmptyAndUnicodeCaseSemantics() {
        assertTrue(calendarSearchMatches("  \u3000", null))
        assertFalse(calendarSearchMatches("1", null))
        assertEquals("School".contains("ſchool", ignoreCase = true), calendarSearchMatches("ſchool", "School"))
        assertEquals("Σχολείο".contains("ςχ", ignoreCase = true), calendarSearchMatches("ςχ", "Σχολείο"))
        assertEquals("Club".contains("clUb", ignoreCase = true), calendarSearchMatches("clUb", "Club"))
    }

    @Test
    fun firstLoadFailureShowsActionableError() = runTest(dispatcher) {
        val viewModel = SchoolCalendarViewModel(
            loadCached = { null },
            loadSnapshot = { throw IOException("offline") },
        )

        runCurrent()

        assertTrue(viewModel.uiState.value.errorMessage?.contains("請檢查網路") == true)
        assertTrue(viewModel.uiState.value.events.isEmpty())
    }

    private fun event(
        id: String,
        start: LocalDateTime,
        location: String? = null,
        title: String = id,
    ): SchoolCalendarEvent =
        SchoolCalendarEvent(
            id = id,
            title = title,
            start = start,
            endExclusive = start.plusHours(1),
            isAllDay = false,
            location = location,
        )

    private fun snapshot(vararg events: SchoolCalendarEvent): SchoolCalendarSnapshot =
        SchoolCalendarSnapshot(
            feed = SchoolCalendarFeed(events = events.toList()),
            fetchedAt = Instant.parse("2026-08-08T00:00:00Z"),
        )

}
