package com.clhs.score.microbench

import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.domain.overview.*
import org.junit.Test
import java.lang.management.ManagementFactory
import java.time.LocalDateTime

class RecentEventsBenchmarkTest {
    @Volatile private var sink: Any? = null
    @Test fun measure() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val now = LocalDateTime.of(2026,10,15,10,30)
        for (n in listOf(120, 500, 2000, 10000)) {
            val events = List(n) { i ->
                val date = now.plusDays((i - n/2).toLong()).toLocalDate().atStartOfDay()
                SchoolCalendarEvent("ev$i","校園活動$i",date,date.plusDays(if(i%11==0) 8 else 1),true)
            }
            val (s,p) = events.partition { it.start.dayOfWeek.value <= 5 }
            val a = OverviewState(calendarEvents=s,personalCalendarEvents=p,
                items=calendarOverviewItems(s,now)+calendarOverviewItems(p,now,personal=true))
            for (duration in listOf(null,7)) {
                val c = OverviewWidgetConfig.ListItems(maxEventDurationDays=duration)
                val expected = a.recentEvents(c)
                check(expected.size == 3)
                val batch = 2 + 50000/n
                repeat(12 * batch) { sink = a.recentEvents(c) }
                val sizes = mutableListOf<Long>()
                val times = List(31) {
                    val alloc = bean.currentThreadAllocatedBytes
                    val start = System.nanoTime()
                    repeat(batch) { sink = a.recentEvents(c) }
                    val ns = (System.nanoTime() - start) / batch
                    sizes += (bean.currentThreadAllocatedBytes - alloc) / batch
                    ns
                }.sorted()
                println("RECENT n=$n duration=$duration count=${a.items.size} medianNs=${times[15]} p95Ns=${times[29]} bytes=${sizes.sorted()[15]} hash=${expected.toString().hashCode()}")
            }
        }
    }
}
