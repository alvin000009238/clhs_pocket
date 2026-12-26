package com.clhs.score.microbench

import com.clhs.score.data.*
import com.clhs.score.domain.overview.*
import java.lang.management.ManagementFactory
import java.time.LocalDate
import org.junit.Test

class ImportantAnnouncements10whBenchmarkTest {
    @Volatile private var sink: Any? = null

    @Test
    fun compareOriginalAndOptimizedSelection() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val today = LocalDate.of(2026, 10, 15)
        val config = OverviewWidgetConfig.ListItems()
        for (n in listOf(20, 200, 1000, 5000)) {
            val latest = List(20) { i ->
                SchoolAnnouncement("id$i", "公告$i", today.minusDays(i.toLong()).toString(), "校務", "教務處", "發文人", i % 9 == 0, "content")
            }
            val state = OverviewState(announcements = latest)
            val unread = setOf("id1", "id3", "id5")
            for (order in listOf("recent", "mixed")) {
                val bookmarks = List(n) { i ->
                    val days = if (order == "recent") i / 3 else (i * 79) % 367
                    AnnouncementBookmark("id${i + 8}", "公告$i", today.minusDays(days.toLong()).toString(), "校務", "教務處", "發文人", i % 31 == 0)
                }
                val reference = { originalSelection(state, config, unread, bookmarks) }
                val optimized = { state.importantAnnouncements(config, unread, bookmarks) }
                val expected = reference()
                check(expected == optimized())
                check(expected.size == 3)

                val batch = 1 + 500 / n
                repeat(30 * batch) {
                    sink = reference()
                    sink = optimized()
                }
                val referenceTimes = mutableListOf<Long>()
                val referenceAllocations = mutableListOf<Long>()
                val optimizedTimes = mutableListOf<Long>()
                val optimizedAllocations = mutableListOf<Long>()
                repeat(21) { sample ->
                    val first = if (sample % 2 == 0) reference else optimized
                    val second = if (sample % 2 == 0) optimized else reference
                    fun measure(run: () -> List<OverviewItem>): Pair<Long, Long> {
                        val allocatedBefore = bean.currentThreadAllocatedBytes
                        val startedAt = System.nanoTime()
                        repeat(batch) { sink = run() }
                        val elapsed = (System.nanoTime() - startedAt) / batch
                        val allocated = (bean.currentThreadAllocatedBytes - allocatedBefore) / batch
                        return elapsed to allocated
                    }
                    val firstResult = measure(first)
                    val secondResult = measure(second)
                    if (sample % 2 == 0) {
                        referenceTimes += firstResult.first
                        referenceAllocations += firstResult.second
                        optimizedTimes += secondResult.first
                        optimizedAllocations += secondResult.second
                    } else {
                        optimizedTimes += firstResult.first
                        optimizedAllocations += firstResult.second
                        referenceTimes += secondResult.first
                        referenceAllocations += secondResult.second
                    }
                }
                val sortedReferenceTimes = referenceTimes.sorted()
                val sortedOptimizedTimes = optimizedTimes.sorted()
                println(
                    "ANNOUNCEMENTS n=$n order=$order " +
                        "referenceMedianNs=${sortedReferenceTimes[10]} referenceP95Ns=${sortedReferenceTimes[19]} " +
                        "referenceBytes=${referenceAllocations.sorted()[10]} " +
                        "optimizedMedianNs=${sortedOptimizedTimes[10]} optimizedP95Ns=${sortedOptimizedTimes[19]} " +
                        "optimizedBytes=${optimizedAllocations.sorted()[10]} hash=${expected.toString().hashCode()}",
                )
            }
        }
    }

    private fun originalSelection(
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
        return candidates.filter { item -> config.announcementPriority.any { matches(item.id, item.isPinned, it) } }
            .sortedWith(comparator).take(config.limit).map(::announcementOverviewItem)
    }
}
