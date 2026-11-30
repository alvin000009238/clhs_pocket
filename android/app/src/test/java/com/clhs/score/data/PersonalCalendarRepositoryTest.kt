package com.clhs.score.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime

class PersonalCalendarRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val event = PersonalCalendarEvent(
        "705a91ff-1d10-427d-9cd2-eca5eee8df09",
        "期中複習",
        PersonalCalendarTime.AllDay("2026-11-27", "2026-11-29"),
        "圖書館",
    )

    @Test
    fun saveEditDeletePersistAndRetryDoesNotDuplicate() = runTest {
        val file = folder.root.resolve("calendar.preferences_pb")
        val job = Job()
        val first = PersonalCalendarRepository(PreferenceDataStoreFactory.create(scope = CoroutineScope(coroutineContext + job)) { file })
        val changed = event.copy(title = "複習化學")
        try {
            first.save(event, isNew = true)
            first.save(event, isNew = true)
            assertEquals(listOf(event), first.events.first())
            first.save(changed, isNew = false)
        } finally {
            job.cancelAndJoin()
        }
        val reopened = PersonalCalendarRepository(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        assertEquals(listOf(changed), reopened.events.first())
        reopened.delete(event.id)
        assertTrue(reopened.events.first().isEmpty())
        assertTrue(runCatching { reopened.save(changed, isNew = false) }.exceptionOrNull() is IOException)
        reopened.save(event, isNew = true)
        reopened.clear()
        assertTrue(reopened.events.first().isEmpty())
    }

    @Test
    fun unreadableVersionCannotBeOverwrittenByRegularWrites() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { folder.root.resolve("calendar.preferences_pb") }
        val key = stringPreferencesKey("calendar")
        val unknown = """{"version":2,"events":[]}"""
        store.edit { it[key] = unknown }
        val repository = PersonalCalendarRepository(store)

        assertTrue(runCatching { repository.events.first() }.exceptionOrNull() is IOException)
        assertTrue(runCatching { repository.save(event, isNew = true) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { repository.delete(event.id) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { repository.clear() }.exceptionOrNull() is IOException)
        assertEquals(unknown, store.data.first()[key])
    }

    @Test
    fun sameInstantAlwaysProjectsToTheSchoolDate() {
        val start = Instant.parse("2026-11-26T16:00:00Z").toEpochMilli()
        val end = Instant.parse("2026-11-26T17:00:00Z").toEpochMilli()
        val projection = event.copy(time = PersonalCalendarTime.Timed(start, end)).asCalendarEvent()
        assertEquals(LocalDateTime.parse("2026-11-27T00:00"), projection.start)
        assertEquals(LocalDateTime.parse("2026-11-27T01:00"), projection.endExclusive)
    }
}
