package com.clhs.score.data

import androidx.compose.runtime.Immutable
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

private val Context.personalCalendarDataStore by preferencesDataStore("personal_calendar")
private val calendarKey = stringPreferencesKey("calendar")
private val importedCountdownIdsKey = stringSetPreferencesKey("imported_countdown_ids")
private val calendarJson = Json { encodeDefaults = true }

@Immutable
@Serializable
sealed interface PersonalCalendarTime {
    fun bounds(): Pair<LocalDateTime, LocalDateTime>

    @Immutable
    @Serializable
    data class AllDay(val startDate: String, val endDateExclusive: String) : PersonalCalendarTime {
        override fun bounds() =
            LocalDate.parse(startDate).atStartOfDay() to LocalDate.parse(endDateExclusive).atStartOfDay()
    }

    @Immutable
    @Serializable
    data class Timed(val startMillis: Long, val endMillis: Long) : PersonalCalendarTime {
        override fun bounds() = local(startMillis) to local(endMillis)

        private fun local(millis: Long) =
            LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), SCHOOL_COURSE_ZONE)
    }
}

@Immutable
@Serializable
data class PersonalCalendarEvent(
    val id: String,
    val title: String,
    val time: PersonalCalendarTime,
    val location: String = "",
    val note: String = "",
) {
    fun asCalendarEvent(): SchoolCalendarEvent {
        val (start, end) = time.bounds()
        return SchoolCalendarEvent(id, title, start, end, time is PersonalCalendarTime.AllDay, location.ifBlank { null })
    }

    internal fun validate(titleLimit: Int = TITLE_LIMIT) {
        require(UUID.fromString(id).toString() == id)
        require(title.isNotBlank() && title.length <= titleLimit)
        require(location.length <= LOCATION_LIMIT && note.length <= NOTE_LIMIT)
        val (start, end) = time.bounds()
        require(end.isAfter(start))
    }

    companion object {
        const val TITLE_LIMIT = 100
        const val LOCATION_LIMIT = 150
        const val NOTE_LIMIT = 2000
    }
}

@Serializable
private data class PersonalCalendarFile(val version: Int, val events: List<PersonalCalendarEvent>)

class PersonalCalendarRepository internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.personalCalendarDataStore)

    val events: Flow<List<PersonalCalendarEvent>> = store.data.map(::read).flowOn(Dispatchers.Default)

    internal suspend fun importLegacyCountdowns(imports: List<PersonalCalendarEvent>) {
        if (imports.isEmpty()) return
        imports.forEach { it.validate(titleLimit = Int.MAX_VALUE) }
        store.edit { preferences ->
            val events = read(preferences)
            val imported = preferences[importedCountdownIdsKey].orEmpty()
            val pending = imports.distinctBy { it.id }.filterNot { it.id in imported }
            if (pending.isEmpty()) return@edit
            val existingIds = events.mapTo(mutableSetOf()) { it.id }
            val added = pending.filterNot { it.id in existingIds }
            if (added.isNotEmpty()) preferences[calendarKey] = encode(events + added)
            preferences[importedCountdownIdsKey] = imported + pending.map { it.id }
        }
    }

    suspend fun save(event: PersonalCalendarEvent, isNew: Boolean) {
        store.edit { preferences ->
            val events = read(preferences)
            val existing = events.firstOrNull { it.id == event.id }
            if (isNew && existing == event) return@edit
            if (isNew == (existing != null)) throw IOException("Personal calendar event changed")
            event.validate(titleLimit = maxOf(PersonalCalendarEvent.TITLE_LIMIT, existing?.title?.length ?: 0))
            preferences[calendarKey] = encode(events.filterNot { it.id == event.id } + event)
        }
    }

    suspend fun delete(id: String) {
        store.edit { preferences -> preferences[calendarKey] = encode(read(preferences).filterNot { it.id == id }) }
    }

    suspend fun clear() {
        store.edit { preferences ->
            read(preferences)
            preferences.remove(calendarKey)
        }
    }

    private fun encode(events: List<PersonalCalendarEvent>) =
        calendarJson.encodeToString(PersonalCalendarFile(1, events))

    private fun read(preferences: Preferences): List<PersonalCalendarEvent> {
        val encoded = preferences[calendarKey] ?: return emptyList()
        return try {
            val file = calendarJson.decodeFromString<PersonalCalendarFile>(encoded)
            require(file.version == 1)
            val imported = preferences[importedCountdownIdsKey].orEmpty()
            file.events.forEach { event ->
                event.validate(titleLimit = if (event.id in imported) Int.MAX_VALUE else PersonalCalendarEvent.TITLE_LIMIT)
            }
            require(file.events.distinctBy { it.id }.size == file.events.size)
            file.events
        } catch (_: SerializationException) {
            throw IOException("Personal calendar data could not be read")
        } catch (_: IllegalArgumentException) {
            throw IOException("Personal calendar data is invalid")
        } catch (_: java.time.DateTimeException) {
            throw IOException("Personal calendar dates are invalid")
        }
    }
}

internal fun SchoolCalendarEvent.overlaps(startInclusive: LocalDateTime, endExclusive: LocalDateTime): Boolean =
    start.isBefore(endExclusive) && if (this.endExclusive == start) {
        !start.isBefore(startInclusive)
    } else {
        this.endExclusive.isAfter(startInclusive)
    }

internal fun SchoolCalendarEvent.lastOccupiedDate(): LocalDate =
    if (endExclusive == start) start.toLocalDate() else endExclusive.minusNanos(1).toLocalDate()
