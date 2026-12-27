package com.clhs.score.microbench

import com.clhs.score.data.*
import org.junit.Test
import java.lang.management.ManagementFactory

/**
 * Repeatable local JVM benchmark for improvement-impact calculation at 7, 16, 32, and 64 subjects.
 * It reports median and p95 nanoseconds per operation plus thread-allocated bytes per operation.
 * Run with `python scripts/verify_android.py check --tests 'com.clhs.score.microbench.GradeImpactBenchmarkTest' --max-workers 2 -- -PenableMicrobenchmarks=true` from `android/`.
 */
class GradeImpactBenchmarkTest {
    @Volatile private var sink: Any? = null
    @Test fun measure() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val base = buildGradeAnalysis(FakeData.latestReport())
        for (n in listOf(7, 16, 32, 64)) {
            val a = base.copy(subjects = List(n) { i ->
                val item = base.subjects[i % base.subjects.size]
                item.copy(subject = item.subject.copy(subjectName = "科目$i"))
            })
            val c = a.subjects.mapIndexed { i, it -> it.subject.subjectName to (1 + i % 4) }.toMap()
            val expected = buildImprovementImpacts(a,c)
            check(expected.size == 3)
            val batch = 1 + 8000 / (n*n)
            repeat(15 * batch) { sink = buildImprovementImpacts(a,c) }
            val sizes = mutableListOf<Long>()
            val times = List(31) {
                val alloc = bean.currentThreadAllocatedBytes
                val start = System.nanoTime()
                repeat(batch) { sink = buildImprovementImpacts(a,c) }
                val ns = (System.nanoTime() - start) / batch
                sizes += (bean.currentThreadAllocatedBytes - alloc) / batch
                ns
            }.sorted()
            println("IMPACT n=$n medianNs=${times[15]} p95Ns=${times[29]} bytes=${sizes.sorted()[15]} hash=${expected.toString().hashCode()}")
        }
    }
}
