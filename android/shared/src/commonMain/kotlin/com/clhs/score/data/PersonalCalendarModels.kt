package com.clhs.score.data

import com.clhs.score.shared.text.isCanonicalUuid
import com.clhs.score.shared.time.LocalDateTime
import com.clhs.score.shared.time.at
import com.clhs.score.shared.time.compareTo
import com.clhs.score.shared.time.localTimeOf
import com.clhs.score.shared.time.parseLocalDate
import com.clhs.score.shared.time.schoolDateTimeAt
import kotlinx.serialization.Serializable

@Serializable
sealed interface PersonalCalendarTime {
    fun bounds(): Pair<LocalDateTime, LocalDateTime>

    @Serializable
    data class AllDay(val startDate: String, val endDateExclusive: String) : PersonalCalendarTime {
        override fun bounds() =
            parseLocalDate(startDate).at(localTimeOf(0, 0)) to parseLocalDate(endDateExclusive).at(localTimeOf(0, 0))
    }

    @Serializable
    data class Timed(val startMillis: Long, val endMillis: Long) : PersonalCalendarTime {
        override fun bounds() = schoolDateTimeAt(startMillis) to schoolDateTimeAt(endMillis)
    }
}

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

    fun validate(titleLimit: Int = TITLE_LIMIT) {
        require(isCanonicalUuid(id))
        require(title.isNotBlank() && title.length <= titleLimit)
        require(location.length <= LOCATION_LIMIT && note.length <= NOTE_LIMIT)
        val (start, end) = time.bounds()
        require(end > start)
    }

    companion object {
        const val TITLE_LIMIT = 100
        const val LOCATION_LIMIT = 150
        const val NOTE_LIMIT = 2000
    }
}
