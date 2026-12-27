package com.clhs.score.microbench

import com.clhs.score.data.MeritRecord
import com.clhs.score.ui.MeritFilter
import com.clhs.score.ui.recordDate
import com.clhs.score.ui.sortMeritRecordsByDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.LocalDate
import java.util.Locale
import java.util.Random

/**
 * Reproducible comparison of the original comparator and a decorate-sort-undecorate candidate.
 * Run with `:app:testDemoDebugUnitTest -PenableMicrobenchmarks=true --tests
 * com.clhs.score.microbench.MeritSortMicrobenchmarkTest --max-workers=1`.
 */
class MeritSortMicrobenchmarkTest {
    @Volatile
    private var blackhole: Any? = null

    private data class Result(
        val size: Int,
        val order: String,
        val originalCalls: Int,
        val parsedCalls: Int,
        val originalMedianUs: Double,
        val parsedMedianUs: Double,
        val originalAllocatedBytes: Long?,
        val parsedAllocatedBytes: Long?,
    )

    @Test
    fun compareOriginalAndPreparsedMeritSort() {
        val results = buildList {
            for (size in listOf(100, 500, 2_000)) {
                add(measure(size, "newest_first", records(size, newestFirst = true)))
                add(measure(size, "mixed", records(size, newestFirst = false)))
            }
        }
        val report = results.joinToString(",\n", prefix = "[\n", postfix = "\n]\n") { result ->
            String.format(
                Locale.ROOT,
                "  {\"size\":%d,\"order\":\"%s\",\"original_record_date_calls\":%d,\"preparsed_record_date_calls\":%d," +
                    "\"original_median_us\":%.3f,\"preparsed_median_us\":%.3f," +
                    "\"original_allocated_bytes_per_sort\":%s,\"preparsed_allocated_bytes_per_sort\":%s}",
                result.size,
                result.order,
                result.originalCalls,
                result.parsedCalls,
                result.originalMedianUs,
                result.parsedMedianUs,
                result.originalAllocatedBytes?.toString() ?: "null",
                result.parsedAllocatedBytes?.toString() ?: "null",
            )
        }
        val output = findAndroidRoot().resolve("build/merit-sort-microbench.json")
        Files.createDirectories(output.parent)
        Files.writeString(output, report)
        println("=== MERIT DATE SORT MICROBENCHMARK ===\n$report")
        assertEquals(6, results.size)
        assertTrue(results.all { it.parsedCalls == it.size })
    }

    private fun measure(size: Int, order: String, records: List<MeritRecord>): Result {
        var originalCalls = 0
        val original = {
            val filtered = records.filter(MeritFilter.ALL::includes)
            filtered.sortedWith(compareByDescending { record ->
                originalCalls++
                recordDate(record.date)
            })
        }
        var parsedCalls = 0
        val preparsed = {
            val filtered = records.filter(MeritFilter.ALL::includes)
            sortMeritRecordsByDate(filtered) { record ->
                parsedCalls++
                recordDate(record.date)
            }
        }

        val originalReference = original()
        val parsedReference = preparsed()
        assertEquals("Both implementations must return the same records for $size/$order", originalReference, parsedReference)
        assertEquals(size, parsedCalls)
        val singlePassOriginalCalls = originalCalls
        assertTrue("Baseline comparator should parse dates during comparisons", singlePassOriginalCalls >= size)

        repeat(80) {
            blackhole = original()
            blackhole = preparsed()
        }
        val originalMedianUs = medianMicros { original() }
        val parsedMedianUs = medianMicros { preparsed() }
        val allocationReader = allocatedBytesReader()
        val originalAllocatedBytes = allocationReader?.let { allocatedBytesPerOperation(it) { original() } }
        val parsedAllocatedBytes = allocationReader?.let { allocatedBytesPerOperation(it) { preparsed() } }

        originalCalls = 0
        original()
        parsedCalls = 0
        preparsed()
        return Result(size, order, originalCalls, parsedCalls, originalMedianUs, parsedMedianUs, originalAllocatedBytes, parsedAllocatedBytes)
    }

    private fun medianMicros(operation: () -> Any?): Double {
        val samples = DoubleArray(SAMPLE_COUNT)
        repeat(samples.size) { sample ->
            val start = System.nanoTime()
            repeat(5) { blackhole = operation() }
            samples[sample] = (System.nanoTime() - start) / 5_000.0
        }
        samples.sort()
        return samples[samples.size / 2]
    }

    private fun allocatedBytesReader(): (() -> Long)? = runCatching {
        val bean = ManagementFactory.getThreadMXBean()
        val extendedType = Class.forName("com.sun.management.ThreadMXBean")
        if (!extendedType.isInstance(bean)) return null
        val enabled = extendedType.getMethod("isThreadAllocatedMemoryEnabled").invoke(bean) as Boolean
        if (!enabled) extendedType.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType).invoke(bean, true)
        val allocated = extendedType.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        val reader: () -> Long = { allocated.invoke(bean, Thread.currentThread().threadId()) as Long }
        reader
    }.getOrNull()

    private fun allocatedBytesPerOperation(readBytes: () -> Long, operation: () -> Any?): Long {
        val iterations = 10
        val before = readBytes()
        repeat(iterations) { blackhole = operation() }
        val after = readBytes()
        return ((after - before).coerceAtLeast(0L) / iterations)
    }

    private fun records(size: Int, newestFirst: Boolean): List<MeritRecord> {
        val order = (0 until size).toMutableList()
        if (newestFirst) {
            order.reverse()
        } else {
            java.util.Collections.shuffle(order, Random(0x10_5eedL + size))
        }
        val base = LocalDate.of(2024, 1, 1)
        return order.map { rank ->
            val date = if (rank % 197 == 0) {
                "校方日期待確認-$rank"
            } else {
                val value = base.plusDays(rank.toLong())
                String.format(Locale.ROOT, "%03d/%02d/%02d", value.year - 1911, value.monthValue, value.dayOfMonth)
            }
            MeritRecord(date, "", "", "示範分類-$rank", 1, "基準資料-$rank", "115上", "獎")
        }
    }

    private fun findAndroidRoot(): Path {
        var current = Paths.get("").toAbsolutePath()
        while (true) {
            if (Files.exists(current.resolve("settings.gradle.kts")) &&
                Files.exists(current.resolve("app/src/main/java/com/clhs/score/MainActivity.kt"))
            ) return current
            current = current.parent ?: error("Unable to locate Android project root")
        }
    }

    private companion object {
        const val SAMPLE_COUNT = 9
    }
}
