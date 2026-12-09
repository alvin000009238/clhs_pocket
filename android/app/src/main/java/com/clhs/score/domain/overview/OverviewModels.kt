package com.clhs.score.domain.overview

import androidx.compose.runtime.Immutable
import com.clhs.score.data.OverviewPreferences
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.SchoolAnnouncement
import com.clhs.score.data.WeatherSource
import com.clhs.score.data.YouBikeState
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.Instant
import java.time.ZoneId

internal val SCHOOL_ZONE: ZoneId = ZoneId.of("Asia/Taipei")

enum class OverviewPriority { P0, P1, P2, P3 }

enum class OverviewContext {
    InClass,
    BetweenClasses,
    AfterSchool,
    Evening,
    NonSchoolDay,
}

enum class OverviewItemKind {
    CurrentClass,
    UpcomingClass,
    ScheduleSetup,
    ScheduleChange,
    CalendarEvent,
    GradeUpdate,
    AppUpdate,
    Announcement,
}

internal fun OverviewItemKind.isPrivate(): Boolean = when (this) {
    OverviewItemKind.CalendarEvent, OverviewItemKind.Announcement, OverviewItemKind.AppUpdate -> false
    else -> true
}

@Immutable
sealed interface OverviewDestination {
    data object AppUpdate : OverviewDestination
    data object Schedule : OverviewDestination
    data object Calendar : OverviewDestination
    data class CalendarEvent(val id: String, val fromCountdown: Boolean = false) : OverviewDestination
    data class PersonalCalendarEvent(val id: String, val fromCountdown: Boolean = false) : OverviewDestination
    data object NewPersonalCalendarEvent : OverviewDestination
    data object Announcements : OverviewDestination
    data class GradeExam(val yearValue: String, val examValue: String) : OverviewDestination
    data class Announcement(
        val id: String,
        val category: String,
        val externalUrl: String? = null,
        val isExternal: Boolean = externalUrl != null,
    ) : OverviewDestination
}

@Immutable
data class OverviewItem(
    val id: String,
    val priority: OverviewPriority,
    val kind: OverviewItemKind,
    val title: String,
    val supportingText: String,
    val label: String,
    val icon: String,
    val destination: OverviewDestination,
    val eventTime: LocalDateTime? = null,
    internal val order: Int = 0,
    val displayDate: LocalDate? = null,
    val courseChange: OverviewCourseChange? = null,
)

@Immutable
data class OverviewCourseKey(val date: LocalDate, val period: Int)

@Immutable
data class OverviewCourseChange(val key: OverviewCourseKey, val type: com.clhs.score.data.ScheduleChangeType)

@Immutable
data class OverviewState(
    val widgets: List<OverviewWidgetInstance>? = null,
    val weatherLocations: Map<String, OverviewWeatherState> = emptyMap(),
    val manuallyRefreshingWeatherKeys: Set<String> = emptySet(),
    val youBikeStations: Map<String, YouBikeState> = emptyMap(),
    val preferences: OverviewPreferences = OverviewPreferences(),
    val calendarEvents: List<SchoolCalendarEvent> = emptyList(),
    val personalCalendarEvents: List<SchoolCalendarEvent> = emptyList(),
    val personalCalendarFailed: Boolean = false,
    val personalCalendarLoading: Boolean = false,
    val announcements: List<SchoolAnnouncement> = emptyList(),
    val now: LocalDateTime = LocalDateTime.now(SCHOOL_ZONE),
    val countdowns: List<OverviewItem> = emptyList(),
    val context: OverviewContext = OverviewContext.NonSchoolDay,
    val items: List<OverviewItem> = emptyList(),
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val hasPartialFailure: Boolean = false,
    val weather: OverviewWeatherState = OverviewWeatherState.Loading,
    val youBike: YouBikeState = YouBikeState(),
    val hero: OverviewHero? = null,
    val isScheduleRefreshing: Boolean = false,
    val scheduleFailed: Boolean = false,
    val scheduleUnpublished: Boolean = false,
    val scheduleScope: com.clhs.score.data.ScheduleScope? = null,
    val authGeneration: Long? = null,
    val hasSchedule: Boolean = false,
    val calendarLoading: Boolean = false,
    val calendarFailed: Boolean = false,
    val announcementsLoading: Boolean = false,
    val announcementsFailed: Boolean = false,
) {
    private val guestFilteredState: OverviewState by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (hero == null &&
            context == OverviewContext.NonSchoolDay &&
            !isScheduleRefreshing &&
            !scheduleFailed &&
            !scheduleUnpublished &&
            scheduleScope == null &&
            authGeneration == null &&
            !hasSchedule &&
            items.none { it.kind.isPrivate() }
        ) {
            this
        } else {
            copy(
                hero = null,
                items = items.filterNot { it.kind.isPrivate() },
                context = OverviewContext.NonSchoolDay,
                isScheduleRefreshing = false,
                scheduleFailed = false,
                scheduleUnpublished = false,
                scheduleScope = null,
                authGeneration = null,
                hasSchedule = false,
            )
        }
    }

    internal fun guestFiltered(): OverviewState = guestFilteredState
}

/** Also used at the render boundary before asynchronous auth collectors can run. */
internal fun OverviewState.forGeneration(generation: Long?): OverviewState =
    if (generation != null && authGeneration == generation) this else guestFiltered()

@Immutable
data class OverviewHero(
    val date: LocalDateTime,
    val headline: String,
    val courseLabel: String,
    val courseName: String,
    val supportingText: String,
    val courseProgress: Float? = null,
    val startsAt: LocalDateTime? = null,
    val endsAt: LocalDateTime? = null,
    val teacherName: String = "",
    val classroom: String = "",
    val nextCourse: OverviewCourse? = null,
    val scheduleChanges: List<OverviewItem> = emptyList(),
    val courseKey: OverviewCourseKey? = null,
)

@Immutable
data class OverviewCourse(
    val courseLabel: String,
    val courseName: String,
    val teacherName: String,
    val classroom: String,
    val startsAt: LocalDateTime?,
    val endsAt: LocalDateTime?,
    val key: OverviewCourseKey? = null,
)

/** Removed lessons remain standalone; absent keys must never consume an unrelated change. */
internal fun OverviewHero.changesFor(key: OverviewCourseKey?): List<OverviewItem> =
    if (key == null) emptyList() else scheduleChanges.filter {
        it.courseChange?.key == key && it.courseChange.type != com.clhs.score.data.ScheduleChangeType.REMOVED
    }

@Immutable
sealed interface OverviewWeatherState {
    data object Loading : OverviewWeatherState
    @Immutable
    data class Available(val snapshot: WeatherSnapshot, val isRefreshing: Boolean = false, val failed: Boolean = false) : OverviewWeatherState
    data class Unavailable(val needsCwaApiKey: Boolean = false) : OverviewWeatherState
}

@Immutable
data class WeatherSnapshot(
    val source: WeatherSource,
    val locationLabel: String,
    val temperatureCelsius: Int,
    val apparentTemperatureCelsius: Int?,
    val condition: String,
    val precipitationProbability: Int?,
    val precipitationStart: LocalDateTime?,
    val precipitationEndExclusive: LocalDateTime?,
    val fetchedAt: Instant,
    val timezoneId: String = "Asia/Taipei",
    val forecast: List<WeatherForecastPeriod> = emptyList(),
    val maximumTemperatureCelsius: Int? = null,
    val minimumTemperatureCelsius: Int? = null,
)

private val COUNTDOWN_YEAR_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy/M/d")
private val COUNTDOWN_DATE_FORMAT = DateTimeFormatter.ofPattern("M/d")
private val COUNTDOWN_YEAR_DATETIME_FORMAT = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm")
private val COUNTDOWN_DATETIME_FORMAT = DateTimeFormatter.ofPattern("M/d HH:mm")

internal fun SchoolCalendarEvent.toCountdownOverviewItem(
    now: LocalDateTime,
    itemId: String = "countdown-$id",
): OverviewItem {
    val ended = !now.isBefore(endExclusive)
    val ongoing = !now.isBefore(start)
    val target = if (ongoing || ended) endExclusive else start
    // ICS all-day DTEND is exclusive; show the last active calendar day.
    val displayTarget = if ((ongoing || ended) && isAllDay) target.minusNanos(1) else target
    val label = when {
        ended -> "已結束"
        ongoing && isAllDay -> "進行中"
        isAllDay -> ChronoUnit.DAYS.between(now.toLocalDate(), displayTarget.toLocalDate()).let { days ->
            if (days == 0L) "今天" else "$days 天"
        }
        else -> Duration.between(now, target).let { remaining ->
            when {
                remaining.toDays() > 0 -> "${remaining.toDays()} 天"
                remaining.toHours() > 0 -> "${remaining.toHours()} 小時"
                else -> "${remaining.toMinutes().coerceAtLeast(1)} 分鐘"
            }
        }
    }
    val formatter = when {
        displayTarget.year != now.year && isAllDay -> COUNTDOWN_YEAR_DATE_FORMAT
        displayTarget.year != now.year -> COUNTDOWN_YEAR_DATETIME_FORMAT
        isAllDay -> COUNTDOWN_DATE_FORMAT
        else -> COUNTDOWN_DATETIME_FORMAT
    }
    return OverviewItem(
        id = itemId,
        priority = OverviewPriority.P1,
        kind = OverviewItemKind.CalendarEvent,
        title = title,
        supportingText = displayTarget.format(formatter) + if (ongoing || ended) " 結束" else " 開始",
        label = label,
        icon = "calendar_today",
        destination = OverviewDestination.CalendarEvent(id, fromCountdown = true),
        eventTime = start,
        displayDate = displayTarget.toLocalDate(),
    )
}

internal fun OverviewState.withPreferences(value: OverviewPreferences): OverviewState {
    val countdowns = if (value.countdownEventIds.isEmpty()) emptyList() else calendarEvents.filter { it.id in value.countdownEventIds }
        .sortedWith(compareBy<SchoolCalendarEvent> { !now.isBefore(it.endExclusive) }.thenBy { it.start })
        .map { it.toCountdownOverviewItem(now) }
    val calendar = items.filter { it.kind == OverviewItemKind.CalendarEvent }
        .sortedBy { it.eventTime }.take(value.calendarLimit.coerceIn(1, 20))
    val announcements = items.filter { it.kind == OverviewItemKind.Announcement }
        .take(value.announcementLimit.coerceIn(1, 20))
    val other = items.filter { it.kind != OverviewItemKind.CalendarEvent && it.kind != OverviewItemKind.Announcement }
    return copy(preferences = value, countdowns = countdowns, items = other + calendar + announcements)
}
