package com.clhs.score.domain.overview

import com.clhs.score.data.AnnouncementBookmark
import com.clhs.score.data.SchoolAnnouncement
import com.clhs.score.data.parseAnnouncementDate
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewImportantAnnouncementsOptimizationTest {
    @Test
    fun preservesPriorityDateDeduplicationLinkAndLimitSemantics() {
        val announcements = listOf(
            announcement("shared", "2026-10-10", title = "live shared"),
            announcement("same-first", "2026-10-10"),
            announcement("same-second", "2026/10/10"),
            announcement("invalid-first", "not a date"),
            announcement("invalid-second", ""),
            announcement("pinned", "2026-10-09", pinned = true),
            announcement("unread", "2026-10-08"),
            announcement("unsafe-live", "2026-10-07", contentType = "url", externalUrl = "javascript:alert(1)"),
            announcement("same-first", "2026-10-12", title = "duplicate live", pinned = true),
        )
        val bookmarks = listOf(
            AnnouncementBookmark.from(announcement("shared", "2026-01-01", title = "stale shared", pinned = true)),
            AnnouncementBookmark.from(announcement("bookmark-first", "2026-10-10", title = "first bookmark")),
            AnnouncementBookmark.from(announcement("bookmark-first", "2026-10-12", title = "duplicate bookmark", pinned = true)),
            AnnouncementBookmark.from(announcement(
                "unsafe-bookmark", "2026-10-06", title = "unsafe bookmark", contentType = "url", externalUrl = "javascript:alert(1)",
            )),
            AnnouncementBookmark.from(announcement(
                "safe-bookmark", "2026-10-05", title = "safe bookmark", contentType = "url", externalUrl = "https://example.org/path",
            )),
        )
        val state = OverviewState(announcements = announcements)
        val unreadIds = setOf("shared", "same-first", "same-second", "invalid-first", "invalid-second", "unread", "unsafe-live")
        val priorities = AnnouncementPriority.entries.toList().permutations() + listOf(
            emptyList(),
            listOf(AnnouncementPriority.Unread, AnnouncementPriority.Unread, AnnouncementPriority.Pinned, AnnouncementPriority.Bookmarked),
            listOf(AnnouncementPriority.Pinned),
            listOf(AnnouncementPriority.Bookmarked, AnnouncementPriority.Unread),
        )
        val limits = listOf(0, 1, 2, 3, 20, 21, Int.MAX_VALUE)

        for (order in priorities) {
            for (limit in limits) {
                val config = OverviewWidgetConfig.ListItems(limit, order)
                assertEquals(
                    "priority=$order limit=$limit",
                    referenceSelection(state, config, unreadIds, bookmarks),
                    state.importantAnnouncements(config, unreadIds, bookmarks),
                )
            }
        }

        val all = state.importantAnnouncements(
            OverviewWidgetConfig.ListItems(20),
            unreadIds,
            bookmarks,
        )
        val unsafe = all.single { it.title == "unsafe bookmark" }.destination as OverviewDestination.Announcement
        assertTrue(unsafe.isExternal)
        assertEquals(null, unsafe.externalUrl)
        val safe = all.single { it.title == "safe bookmark" }.destination as OverviewDestination.Announcement
        assertEquals("https://example.org/path", safe.externalUrl)
        assertEquals(null, all.single { it.title == "invalid-first" }.displayDate)
    }

    @Test
    fun negativeLimitKeepsTakeFailure() {
        val state = OverviewState()
        val error = assertThrows(IllegalArgumentException::class.java) {
            state.importantAnnouncements(OverviewWidgetConfig.ListItems(-1), emptySet(), emptyList())
        }
        assertEquals("Requested element count -1 is less than zero.", error.message)
    }

    @Test
    fun firstDuplicateWinsBeforeFilteringAndSameDateTiesKeepLimitBoundaryOrder() {
        val state = OverviewState(announcements = listOf(
            announcement("later-pinned-live", "2026-10-08"),
            announcement("later-pinned-live", "2026-10-10", pinned = true),
            announcement("later-pinned-bookmark", "2026-10-08"),
            announcement("tie-first", "2026-10-10"),
            announcement("tie-second", "2026/10/10"),
            announcement("tie-third", "2026-10-10"),
        ))
        val bookmarks = listOf(
            AnnouncementBookmark.from(announcement("later-pinned-bookmark", "2026-10-10", pinned = true)),
        )
        val pinnedOnly = OverviewWidgetConfig.ListItems(20, listOf(AnnouncementPriority.Pinned))
        assertEquals(
            referenceSelection(state, pinnedOnly, emptySet(), bookmarks),
            state.importantAnnouncements(pinnedOnly, emptySet(), bookmarks),
        )
        assertTrue(state.importantAnnouncements(pinnedOnly, emptySet(), bookmarks).isEmpty())

        val tied = OverviewWidgetConfig.ListItems(2, listOf(AnnouncementPriority.Unread))
        val unread = setOf("tie-first", "tie-second", "tie-third")
        assertEquals(
            referenceSelection(state, tied, unread, emptyList()),
            state.importantAnnouncements(tied, unread, emptyList()),
        )
        assertEquals(
            listOf("tie-first", "tie-second"),
            state.importantAnnouncements(tied, unread, emptyList())
                .map { (it.destination as OverviewDestination.Announcement).id },
        )
    }

    private fun referenceSelection(
        state: OverviewState,
        config: OverviewWidgetConfig.ListItems,
        unreadIds: Set<String>,
        bookmarks: List<AnnouncementBookmark>,
    ): List<OverviewItem> {
        val bookmarkedIds = bookmarks.map { it.id }.toSet()
        val candidates = (state.announcements + bookmarks.map { it.toAnnouncement() }).distinctBy { it.id }
        fun matches(id: String, pinned: Boolean, priority: AnnouncementPriority): Boolean = when (priority) {
            AnnouncementPriority.Unread -> id in unreadIds
            AnnouncementPriority.Pinned -> pinned
            AnnouncementPriority.Bookmarked -> id in bookmarkedIds
        }
        val comparator = config.announcementPriority.fold(compareBy<SchoolAnnouncement> { 0 }) { order, priority ->
            order.thenByDescending { matches(it.id, it.isPinned, priority) }
        }.thenByDescending { parseAnnouncementDate(it.date) ?: LocalDate.MIN }
        return candidates.filter { candidate ->
            config.announcementPriority.any { matches(candidate.id, candidate.isPinned, it) }
        }.sortedWith(comparator).take(config.limit).map(::announcementOverviewItem)
    }

    private fun announcement(
        id: String,
        date: String,
        title: String = id,
        pinned: Boolean = false,
        contentType: String = "content",
        externalUrl: String? = null,
    ) = SchoolAnnouncement(id, title, date, "news", "教務處", "", pinned, contentType, externalUrl)

    private fun <T> List<T>.permutations(): List<List<T>> = when {
        isEmpty() -> listOf(emptyList())
        else -> indices.flatMap { index ->
            val remainder = filterIndexed { candidateIndex, _ -> candidateIndex != index }
            remainder.permutations().map { listOf(this[index]) + it }
        }
    }
}
