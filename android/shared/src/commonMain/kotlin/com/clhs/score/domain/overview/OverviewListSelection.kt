package com.clhs.score.domain.overview

import kotlin.time.Duration.Companion.days
import com.clhs.score.shared.time.LOCAL_DATE_TIME_ORDER
import com.clhs.score.shared.time.epochDay
import com.clhs.score.shared.time.durationUntil
import com.clhs.score.data.SchoolAnnouncement
import com.clhs.score.data.SchoolAnnouncementPage
import com.clhs.score.data.parseAnnouncementDate

fun OverviewState.importantAnnouncementsFrom(
    config: OverviewWidgetConfig.ListItems,
    unreadIds: Set<String>,
    bookmarked: List<SchoolAnnouncement>,
): List<OverviewItem> {
    val bookmarkedIds = bookmarked.map { it.id }.toSet()
    val candidates = (announcements + bookmarked).distinctBy { it.id }
    fun matches(id: String, pinned: Boolean, priority: AnnouncementPriority): Boolean = when (priority) {
        AnnouncementPriority.Unread -> id in unreadIds
        AnnouncementPriority.Pinned -> pinned
        AnnouncementPriority.Bookmarked -> id in bookmarkedIds
    }
    val comparator = config.announcementPriority.fold(compareBy<SchoolAnnouncement> { 0 }) { order, priority ->
        order.thenByDescending { matches(it.id, it.isPinned, priority) }
    }.thenByDescending { parseAnnouncementDate(it.date)?.epochDay() ?: Long.MIN_VALUE }
    return candidates.filter { item -> config.announcementPriority.any { matches(item.id, item.isPinned, it) } }
        .sortedWith(comparator).take(config.limit).map(::announcementOverviewItem)
}

fun OverviewState.recentEvents(config: OverviewWidgetConfig.ListItems): List<OverviewItem> {
    val eventsById = calendarEvents.associateBy { it.id }
    val personalEventsById = personalCalendarEvents.associateBy { it.id }
    return items.asSequence().filter { it.kind == OverviewItemKind.CalendarEvent }
        .filter { item ->
            val maximum = config.maxEventDurationDays ?: return@filter true
            val event = when (val destination = item.destination) {
                is OverviewDestination.CalendarEvent -> eventsById[destination.id]
                is OverviewDestination.PersonalCalendarEvent -> personalEventsById[destination.id]
                else -> null
            } ?: return@filter true
            event.start.durationUntil(event.endExclusive) <= maximum.days
        }.sortedWith(compareBy(nullsFirst(LOCAL_DATE_TIME_ORDER)) { it.eventTime }).take(config.limit).toList()
}

fun announcementOverviewItems(page: SchoolAnnouncementPage): List<OverviewItem> =
    page.announcements
        .asSequence()
        .filter { it.isPinned }
        .map(::announcementOverviewItem)
        .toList()

fun announcementOverviewItem(announcement: SchoolAnnouncement): OverviewItem =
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
