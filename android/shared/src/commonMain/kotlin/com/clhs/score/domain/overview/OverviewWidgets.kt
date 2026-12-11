package com.clhs.score.domain.overview

import kotlin.time.Duration
import kotlin.concurrent.Volatile
import com.clhs.score.shared.time.LOCAL_DATE_TIME_ORDER
import com.clhs.score.shared.time.at
import com.clhs.score.shared.time.datePart
import com.clhs.score.shared.time.daysUntil
import com.clhs.score.shared.time.isValidTimeZoneId
import com.clhs.score.shared.time.durationUntil
import com.clhs.score.shared.time.parseLocalDate
import com.clhs.score.shared.time.parseLocalTime
import com.clhs.score.shared.time.randomUuidString
import com.clhs.score.shared.time.LocalDateTime
import com.clhs.score.shared.time.NANOS_PER_MINUTE
import com.clhs.score.shared.time.compareTo
import com.clhs.score.shared.time.hourMinuteText
import com.clhs.score.shared.time.localTimeOf
import com.clhs.score.shared.time.schoolEpochMillis
import com.clhs.score.shared.time.shiftDays
import com.clhs.score.shared.time.shiftNanos
import com.clhs.score.shared.time.timePart
import com.clhs.score.shared.time.yearNumber
import com.clhs.score.shared.text.isCanonicalUuid
import com.clhs.score.shared.text.nameUuidFromBytes
import com.clhs.score.data.AppSettings
import com.clhs.score.data.IgnoreUnknownDefaultsJson
import com.clhs.score.data.OverviewPreferences
import com.clhs.score.data.PersonalCalendarEvent
import com.clhs.score.data.PersonalCalendarTime
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.WeatherLocation
import com.clhs.score.data.WeatherSource
import com.clhs.score.data.YouBikeStation
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

val OverviewLayoutJson: Json get() = IgnoreUnknownDefaultsJson

fun OverviewWidgetConfig.Weather.resourceKey(): String =
    "${source.name}:${location.id}:${location.name}:${location.latitude}:${location.longitude}:" +
        "${location.timezoneId}:${location.countryCode}:${location.county}:" +
        "${location.cwaDataset.orEmpty()}:${location.cwaLocationName.orEmpty()}"

@Serializable
data class OverviewWidgetSize(val columns: Int, val rows: Int)

@Serializable
sealed interface OverviewWidgetConfig {
    @Serializable @SerialName("none") data object None : OverviewWidgetConfig
    @Serializable @SerialName("weather") data class Weather(
        val location: WeatherLocation = WeatherLocation.SCHOOL,
        val source: WeatherSource = WeatherSource.OPEN_METEO,
    ) : OverviewWidgetConfig
    @Serializable @SerialName("youbike") data class YouBike(val station: YouBikeStation = YouBikeStation.SCHOOL) : OverviewWidgetConfig
    @Serializable @SerialName("school_event") data class SchoolEvent(val eventId: String, val title: String = "") : OverviewWidgetConfig
    @Serializable @SerialName("personal_event") data class PersonalEvent(val eventId: String) : OverviewWidgetConfig
    @Serializable @SerialName("custom_countdown") data class CustomCountdown(
        val title: String, val date: String, val time: String? = null,
    ) : OverviewWidgetConfig
    @Serializable @SerialName("list") data class ListItems(
        val limit: Int = 3,
        val announcementPriority: List<AnnouncementPriority> = AnnouncementPriority.entries,
        val maxEventDurationDays: Int? = null,
    ) : OverviewWidgetConfig
}

@Serializable
enum class AnnouncementPriority(val title: String) { Unread("未讀"), Pinned("置頂"), Bookmarked("收藏") }

/** Raw type/config preserve future entries when an older app opens this layout. */
@Serializable
data class OverviewWidgetInstance(
    val id: String,
    val type: String,
    val size: OverviewWidgetSize,
    val enabled: Boolean = true,
    val configVersion: Int = 1,
    val configuration: String = OverviewLayoutJson.encodeToString<OverviewWidgetConfig>(OverviewWidgetConfig.None),
    val ownRow: Boolean = false,
) {
    @Transient
    private var cachedConfigValue: OverviewWidgetConfig? = null
    @Transient
    @Volatile
    private var cachedConfigInitialized: Boolean = false

    fun config(): OverviewWidgetConfig? {
        if (cachedConfigInitialized) return cachedConfigValue
        val decoded = decodeConfig()
        cachedConfigValue = decoded
        cachedConfigInitialized = true
        return decoded
    }

    private fun decodeConfig(): OverviewWidgetConfig? = if (configVersion != 1) null else runCatching {
        OverviewLayoutJson.decodeFromString<OverviewWidgetConfig>(configuration)
    }.getOrNull()?.let { config ->
        if (config is OverviewWidgetConfig.YouBike && config.station.id == YouBikeStation.SCHOOL.id &&
            config.station.name == "中壢高中 YouBike") config.copy(station = config.station.copy(name = YouBikeStation.SCHOOL.name))
        else config
    }?.takeIf { config -> config.isValid() &&
        when (type) {
            "weather" -> config is OverviewWidgetConfig.Weather
            "youbike" -> config is OverviewWidgetConfig.YouBike
            "countdown" -> config is OverviewWidgetConfig.SchoolEvent || config is OverviewWidgetConfig.PersonalEvent ||
                config is OverviewWidgetConfig.CustomCountdown
            "calendar", "announcements" -> config is OverviewWidgetConfig.ListItems
            "schedule", "alerts", "date_time" -> config is OverviewWidgetConfig.None
            else -> false
        }
    }

    fun withConfig(config: OverviewWidgetConfig): OverviewWidgetInstance =
        copy(configVersion = 1, configuration = OverviewLayoutJson.encodeToString(config))

    companion object {
        fun create(type: String, config: OverviewWidgetConfig = OverviewWidgetConfig.None): OverviewWidgetInstance {
            val definition = requireNotNull(OverviewWidgetDefinitions[type])
            return OverviewWidgetInstance(randomUuidString(), type, definition.defaultSize).withConfig(config)
        }
    }
}

/** Invalid or newer stored settings stay opaque instead of being silently reset. */
private fun OverviewWidgetConfig.isValid(): Boolean = when (this) {
    OverviewWidgetConfig.None -> true
    is OverviewWidgetConfig.Weather -> location.id.isNotBlank() && location.name.isNotBlank() &&
        location.latitude.isFinite() && location.latitude in -90.0..90.0 &&
        location.longitude.isFinite() && location.longitude in -180.0..180.0 &&
        isValidTimeZoneId(location.timezoneId) &&
        (source != WeatherSource.CWA || (location.supportsCwa &&
            !location.cwaDataset.isNullOrBlank() && !location.cwaLocationName.isNullOrBlank()))
    is OverviewWidgetConfig.YouBike -> station.id.isNotBlank() && station.name.isNotBlank() &&
        station.latitude.let { latitude -> latitude == null || (latitude.isFinite() && latitude in -90.0..90.0) } &&
        station.longitude.let { longitude -> longitude == null || (longitude.isFinite() && longitude in -180.0..180.0) }
    is OverviewWidgetConfig.SchoolEvent -> eventId.isNotBlank()
    is OverviewWidgetConfig.PersonalEvent -> isCanonicalUuid(eventId)
    is OverviewWidgetConfig.CustomCountdown -> title.isNotBlank() && runCatching {
        parseLocalDate(date)
        time?.let(::parseLocalTime)
    }.isSuccess
    is OverviewWidgetConfig.ListItems -> limit in 1..20 &&
        announcementPriority.size == AnnouncementPriority.entries.size &&
        announcementPriority.toSet() == AnnouncementPriority.entries.toSet() &&
        maxEventDurationDays.let { days -> days == null || days > 0 }
}

data class OverviewWidgetDefinition(val type: String, val title: String, val icon: String,
    val sizes: List<OverviewWidgetSize>, val defaultSize: OverviewWidgetSize, val multiple: Boolean = false)

object OverviewWidgetDefinitions {
    private fun size(columns: Int, rows: Int) = OverviewWidgetSize(columns, rows)
    val all = listOf(
        OverviewWidgetDefinition("schedule", "課表摘要", "calendar_view_week", listOf(size(4, 1), size(4, 2), size(4, 3)), size(4, 2)),
        OverviewWidgetDefinition("weather", "天氣", "partly_cloudy_day", listOf(size(2, 1), size(2, 2), size(4, 1), size(4, 2)), size(2, 2), true),
        OverviewWidgetDefinition("youbike", "YouBike", "pedal_bike", listOf(size(2, 1), size(2, 2), size(4, 1)), size(2, 2), true),
        OverviewWidgetDefinition("countdown", "倒數", "calendar_today", listOf(size(2, 1), size(2, 2), size(4, 1)), size(2, 1), true),
        OverviewWidgetDefinition("alerts", "課程／成績異動", "notifications", listOf(size(4, 1), size(4, 2), size(4, 3)), size(4, 2)),
        OverviewWidgetDefinition("calendar", "近期行程", "event", listOf(size(4, 1), size(4, 2), size(4, 3)), size(4, 2)),
        OverviewWidgetDefinition("announcements", "重要公告", "campaign", listOf(size(4, 1), size(4, 2), size(4, 3)), size(4, 2)),
    )
    // Decode historical rows without offering the retired clock as an editable widget.
    private val legacyDateTime = OverviewWidgetDefinition("date_time", "日期與時間", "schedule", listOf(size(4, 1)), size(4, 1))
    operator fun get(type: String): OverviewWidgetDefinition? = all.firstOrNull { it.type == type }
        ?: legacyDateTime.takeIf { it.type == type }
}

fun defaultOverviewWidgets(): List<OverviewWidgetInstance> = listOf(
    OverviewWidgetInstance.create("schedule"),
    OverviewWidgetInstance.create("weather", OverviewWidgetConfig.Weather())
        .copy(size = OverviewWidgetSize(4, 1)),
    OverviewWidgetInstance.create("calendar", OverviewWidgetConfig.ListItems(3)),
    OverviewWidgetInstance.create("announcements", OverviewWidgetConfig.ListItems(2)),
)

fun importOverviewWidgets(settings: AppSettings, events: List<SchoolCalendarEvent> = emptyList()): List<OverviewWidgetInstance> {
    val eventsById = events.associateBy { it.id }
    // v2.0.0 had no YouBike section; orderedSections() also appends newer defaults.
    return settings.overview.orderedSections().filterNot { it == "youbike" }.flatMap { section ->
        val prefs = settings.overview
        val widgets = when (section) {
            "weather" -> listOf(OverviewWidgetInstance.create(section, OverviewWidgetConfig.Weather(source = settings.weatherSource))
                .copy(size = OverviewWidgetSize(4, 1)))
            "calendar" -> listOf(OverviewWidgetInstance.create(section, OverviewWidgetConfig.ListItems(prefs.calendarLimit.coerceIn(1, 20))))
            "announcements" -> listOf(OverviewWidgetInstance.create(section, OverviewWidgetConfig.ListItems(prefs.announcementLimit.coerceIn(1, 20))))
            "countdown" -> prefs.countdownEventIds.sortedWith(compareBy<String> { it !in eventsById }
                .thenBy(nullsFirst(LOCAL_DATE_TIME_ORDER)) { eventsById[it]?.start }
                .thenBy { it }).map { id -> OverviewWidgetInstance.create(section,
                    OverviewWidgetConfig.SchoolEvent(id, eventsById[id]?.title.orEmpty())) }
            else -> listOf(OverviewWidgetInstance.create(section))
        }
        widgets.map { it.copy(enabled = prefs.shows(section)) }
    }
}

data class OverviewPlacement(val id: String, val column: Int, val row: Int, val columns: Int, val rows: Int)

/** Reading-order packing. Legacy first-fit is used only to recover existing visual order. */
object OverviewLayoutEngine {
    fun columns(widthDp: Float, fontScale: Float): Int {
        val effectiveWidth = widthDp / fontScale.coerceAtLeast(1f)
        return when { widthDp < 320f || effectiveWidth < 280f -> 2; effectiveWidth < 600f -> 4; effectiveWidth < 840f -> 6; else -> 8 }
    }

    fun pack(widgets: List<OverviewWidgetInstance>, columns: Int, legacyOrder: Boolean = false): List<OverviewPlacement> {
        require(columns in setOf(2, 4, 6, 8))
        val occupied = mutableSetOf<Pair<Int, Int>>()
        var minimumRow = 0
        var minimumColumn = 0
        return widgets.filter { it.enabled }.map { widget ->
            val validSize = widget.size.takeIf { it in OverviewWidgetDefinitions[widget.type]?.sizes.orEmpty() }
                ?: OverviewWidgetSize(4, 1)
            val width = validSize.columns.coerceIn(1, columns)
            val height = validSize.rows
            var row = if (widget.ownRow) (occupied.maxOfOrNull { it.second } ?: -1) + 1 else minimumRow
            var column = if (widget.ownRow || legacyOrder) 0 else minimumColumn
            while (column + width > columns || (row until row + height).any { y -> (column until column + width).any { x -> x to y in occupied } }) {
                column++
                if (column + width > columns) { column = 0; row++ }
            }
            for (y in row until row + height) for (x in if (widget.ownRow) 0 until columns else column until column + width) occupied.add(x to y)
            if (widget.ownRow) { minimumRow = row + height; minimumColumn = 0 }
            else if (!legacyOrder) { minimumRow = row; minimumColumn = column + width }
            OverviewPlacement(widget.id, column, row, width, height)
        }
    }

    /**
     * Phone grids use [pack] unchanged. Wider grids (tablets) keep reading order but fill every row:
     * list sections take half the grid, so two sit side by side or one spans the row, and the widgets
     * of a row share its spare columns. Lists never share a row with other widgets, and a row's
     * repeatable widgets take its full height. Saved sizes are untouched.
     */
    fun arrange(widgets: List<OverviewWidgetInstance>, columns: Int, legacyOrder: Boolean = false): List<OverviewPlacement> {
        val packed = pack(widgets, columns, legacyOrder)
        if (legacyOrder || columns <= 4) return packed
        val enabled = widgets.filter { it.enabled }
        fun isList(index: Int) = enabled[index].type in setOf("alerts", "calendar", "announcements")
        fun isRepeatable(index: Int) = OverviewWidgetDefinitions[enabled[index].type]?.multiple == true
        val lines = mutableListOf<MutableList<Int>>()
        var used = columns
        packed.indices.forEach { index ->
            val width = if (isList(index)) columns / 2 else packed[index].columns
            val line = lines.lastOrNull()
            if (line == null || enabled[index].ownRow || line.any { enabled[it].ownRow || isList(it) != isList(index) } ||
                used + width > columns) {
                lines.add(mutableListOf()); used = 0
            }
            lines.last().add(index)
            used += width
        }
        val result = arrayOfNulls<OverviewPlacement>(packed.size)
        var row = 0
        for (line in lines) {
            val widths = line.map { if (isList(it)) columns / 2 else packed[it].columns }.toMutableList()
            repeat(columns - widths.sum()) { widths[it % widths.size]++ }
            val height = line.maxOf { packed[it].rows }
            var column = 0
            line.forEachIndexed { position, index ->
                result[index] = packed[index].copy(column = column, row = row, columns = widths[position],
                    rows = if (isRepeatable(index)) height else packed[index].rows)
                column += widths[position]
            }
            row += height
        }
        return result.map { requireNotNull(it) }
    }

    /** Replace visible slots only; hidden/unknown rows keep their identities and settings. */
    fun inVisualOrder(widgets: List<OverviewWidgetInstance>, ids: List<String>): List<OverviewWidgetInstance> {
        val byId = widgets.associateBy { it.id }
        val ordered = ids.distinct().mapNotNull(byId::get)
        val visibleIds = ordered.map { it.id }.toSet()
        var next = 0
        return widgets.map { if (it.id in visibleIds) ordered[next++] else it }
    }

    fun move(widgets: List<OverviewWidgetInstance>, id: String, index: Int): List<OverviewWidgetInstance> {
        val result = widgets.toMutableList()
        val from = result.indexOfFirst { it.id == id }
        if (from == -1) return widgets
        val item = result.removeAt(from)
        result.add(index.coerceIn(0, result.size), item)
        return result
    }
}

fun previousLegacyCountdownPersonalEventId(widgetId: String): String =
    nameUuidFromBytes("clhs-pocket:legacy-countdown:$widgetId".encodeToByteArray())

fun OverviewWidgetInstance.legacyPersonalCalendarEvent(): PersonalCalendarEvent? {
    val config = config() as? OverviewWidgetConfig.CustomCountdown ?: return null
    val date = parseLocalDate(config.date)
    if (date.yearNumber() !in -10000..9999) return null
    val nextDay = date.shiftDays(1)
    val time = if (config.time == null) {
        PersonalCalendarTime.AllDay(date.toString(), nextDay.toString())
    } else {
        val start = date.at(parseLocalTime(config.time))
        val oneMinuteLater = start.shiftNanos(NANOS_PER_MINUTE)
        val nextMidnight = nextDay.at(localTimeOf(0, 0))
        val endLocal = if (oneMinuteLater < nextMidnight) oneMinuteLater else nextMidnight
        val startMillis = start.schoolEpochMillis()
        PersonalCalendarTime.Timed(startMillis, maxOf(endLocal.schoolEpochMillis(), startMillis + 1))
    }
    val identity = OverviewLayoutJson.encodeToString(
        config.copy(date = date.toString(), time = config.time?.let { parseLocalTime(it).hourMinuteText() }),
    )
    val eventId = nameUuidFromBytes("clhs-pocket:legacy-countdown-v2:${id.length}:$id:$identity".encodeToByteArray())
    return PersonalCalendarEvent(eventId, config.title, time)
}

fun OverviewWidgetInstance.withMigratedCountdown(reference: OverviewWidgetConfig.PersonalEvent?): OverviewWidgetInstance =
    if (reference != null && legacyPersonalCalendarEvent()?.id == reference.eventId) withConfig(reference) else this

fun OverviewWidgetInstance.countdownItem(state: OverviewState): OverviewItem? = when (val config = config()) {
    is OverviewWidgetConfig.SchoolEvent -> state.calendarEvents
        .firstOrNull { it.id == config.eventId }
        ?.toCountdownOverviewItem(state.now, itemId = id)
    is OverviewWidgetConfig.PersonalEvent -> state.personalCalendarEvents.firstOrNull { it.id == config.eventId }?.let { event ->
        personalCountdownItem(event.id, event.title, event.start, event.isAllDay, state.now)
    }
    is OverviewWidgetConfig.CustomCountdown -> legacyPersonalCalendarEvent()?.asCalendarEvent()?.let { event ->
        personalCountdownItem(event.id, config.title, event.start, event.isAllDay, state.now)
    }
    else -> null
}

private fun OverviewWidgetInstance.personalCountdownItem(
    eventId: String, title: String, start: LocalDateTime, allDay: Boolean, now: LocalDateTime,
): OverviewItem {
    val date = start.datePart()
    val label = if (allDay) {
        val days = now.datePart().daysUntil(date)
        when { days < 0 -> "已到期"; days == 0L -> "今天"; else -> "$days 天" }
    } else {
        val remaining = now.durationUntil(start)
        when { remaining <= Duration.ZERO -> "已到期"
            remaining.inWholeDays > 0 -> "${remaining.inWholeDays} 天"
            remaining.inWholeHours > 0 -> "${remaining.inWholeHours} 小時"
            else -> "${remaining.inWholeMinutes.coerceAtLeast(1)} 分鐘" }
    }
    return OverviewItem(id, OverviewPriority.P1, OverviewItemKind.CalendarEvent, title,
        if (allDay) date.toString() else "$date ${start.timePart().hourMinuteText()}", label, "calendar_today",
        OverviewDestination.PersonalCalendarEvent(eventId, fromCountdown = true), displayDate = date)
}
