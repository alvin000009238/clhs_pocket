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
    val limit = config.limit
    require(limit >= 0) { "Requested element count $limit is less than zero." }
    if (limit == 0) return emptyList()

    val priorities = config.announcementPriority.distinct()
    val bookmarkedIds = HashSet<String>(bookmarks.size)
    bookmarks.forEach { bookmarkedIds += it.id }
    val liveIds = HashSet<String>(announcements.size)
    val retainOnlyLimit = limit <= MAX_ANNOUNCEMENT_LIST_LIMIT
    val selected = ArrayList<AnnouncementSelectionCandidate>(minOf(limit, MAX_ANNOUNCEMENT_LIST_LIMIT))
    var encounterOrder = 0L

    fun consider(announcement: SchoolAnnouncement, bookmarked: Boolean, order: Long) {
        var priorityScore = 0
        for (priority in priorities) {
            priorityScore = priorityScore shl 1
            if (when (priority) {
                    AnnouncementPriority.Unread -> announcement.id in unreadIds
                    AnnouncementPriority.Pinned -> announcement.isPinned
                    AnnouncementPriority.Bookmarked -> bookmarked
                }
            ) {
                priorityScore++
            }
        }
        if (priorityScore == 0) return

        val candidate = AnnouncementSelectionCandidate(
            announcement = announcement,
            priorityScore = priorityScore,
            date = parseAnnouncementDate(announcement.date) ?: LocalDate.MIN,
            encounterOrder = order,
        )
        if (!retainOnlyLimit) {
            selected += candidate
            return
        }

        var low = 0
        var high = selected.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (compareAnnouncementCandidates(selected[middle], candidate) < 0) {
                low = middle + 1
            } else {
                high = middle
            }
        }
        if (selected.size == limit && low == selected.size) return
        selected.add(low, candidate)
        if (selected.size > limit) selected.removeAt(limit)
    }

    for (announcement in announcements) {
        val order = encounterOrder++
        if (liveIds.add(announcement.id)) {
            consider(announcement, announcement.id in bookmarkedIds, order)
        }
    }
    for (bookmark in bookmarks) {
        val order = encounterOrder++
        if (!bookmarkedIds.remove(bookmark.id) || bookmark.id in liveIds) continue
        consider(bookmark.toAnnouncement(), bookmarked = true, order = order)
    }

    if (!retainOnlyLimit) selected.sortWith(::compareAnnouncementCandidates)
    return selected.take(limit).map { announcementOverviewItem(it.announcement) }
}

private data class AnnouncementSelectionCandidate(
    val announcement: SchoolAnnouncement,
    val priorityScore: Int,
    val date: LocalDate,
    val encounterOrder: Long,
)

private fun compareAnnouncementCandidates(
    left: AnnouncementSelectionCandidate,
    right: AnnouncementSelectionCandidate,
): Int {
    val priorityOrder = right.priorityScore.compareTo(left.priorityScore)
    if (priorityOrder != 0) return priorityOrder
    val dateOrder = right.date.compareTo(left.date)
    if (dateOrder != 0) return dateOrder
    return left.encounterOrder.compareTo(right.encounterOrder)
}

private const val MAX_ANNOUNCEMENT_LIST_LIMIT = 20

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
