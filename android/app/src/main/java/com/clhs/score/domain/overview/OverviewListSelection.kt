package com.clhs.score.domain.overview

import com.clhs.score.data.AnnouncementBookmark
import com.clhs.score.data.SchoolAnnouncement
import com.clhs.score.data.parseAnnouncementDate
import java.time.Duration
import java.time.LocalDate

internal fun OverviewState.importantAnnouncements(
    config: OverviewWidgetConfig.ListItems,
    unreadIds: Set<String>,
    bookmarks: List<AnnouncementBookmark>,
): List<OverviewItem> {
    val bookmarkedIds = bookmarks.map { it.id }.toSet()
    val candidates = (announcements + bookmarks.map { it.toAnnouncement() }).distinctBy { it.id }
    fun matches(id: String, pinned: Boolean, priority: AnnouncementPriority): Boolean = when (priority) {
        AnnouncementPriority.Unread -> id in unreadIds
        AnnouncementPriority.Pinned -> pinned
        AnnouncementPriority.Bookmarked -> id in bookmarkedIds
    }
    val comparator = config.announcementPriority.fold(compareBy<SchoolAnnouncement> { 0 }) { order, priority ->
        order.thenByDescending { matches(it.id, it.isPinned, priority) }
    }.thenByDescending { parseAnnouncementDate(it.date) ?: LocalDate.MIN }
    return candidates.filter { item -> config.announcementPriority.any { matches(item.id, item.isPinned, it) } }
        .sortedWith(comparator).take(config.limit).map(::announcementOverviewItem)
}

internal fun OverviewState.recentEvents(config: OverviewWidgetConfig.ListItems): List<OverviewItem> {
    val eventsById = config.maxEventDurationDays?.let { calendarEvents.associateBy { it.id } }
    val personalEventsById = config.maxEventDurationDays?.let { personalCalendarEvents.associateBy { it.id } }
    return items.asSequence().filter { it.kind == OverviewItemKind.CalendarEvent }
        .filter { item ->
            val maximum = config.maxEventDurationDays ?: return@filter true
            val event = when (val destination = item.destination) {
                is OverviewDestination.CalendarEvent -> eventsById?.get(destination.id)
                is OverviewDestination.PersonalCalendarEvent -> personalEventsById?.get(destination.id)
                else -> null
            } ?: return@filter true
            Duration.between(event.start, event.endExclusive) <= Duration.ofDays(maximum.toLong())
        }.sortedBy { it.eventTime }.take(config.limit).toList()
}
