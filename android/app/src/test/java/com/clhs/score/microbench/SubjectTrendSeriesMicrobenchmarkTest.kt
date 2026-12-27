package com.clhs.score.microbench

import com.clhs.score.data.FakeData
import com.clhs.score.data.GradeReport
import com.clhs.score.viewmodel.TrendMetric
import com.clhs.score.viewmodel.buildSubjectTrendSeries
import com.clhs.score.viewmodel.buildTrendSummaries
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale
import kotlin.math.ceil

/**
 * Focused synthetic benchmark for subject-series generation and its summary caller.
 *
 * Run from `android/` with:
 * `./gradlew.bat :app:testDemoDebugUnitTest -PenableMicrobenchmarks=true --tests "com.clhs.score.microbench.SubjectTrendSeriesMicrobenchmarkTest" --max-workers=1`
 */
class SubjectTrendSeriesMicrobenchmarkTest {
    @Volatile
    private var blackhole = 0L

    private data class Scenario(
        val name: String,
        val reports: List<GradeReport>,
        val selectedSubjectKeys: Set<String>,
    ) {
        val shape: String
            get() = "subjects=${reports.first().subjects.size} exams=${reports.size} selected=${selectedSubjectKeys.size}"
    }

    private data class Result(
        val scenario: String,
        val operation: String,
        val shape: String,
        val batchSize: Int,
        val medianUs: Double,
        val p95Us: Double,
    )

    @Test
    fun benchmarksDefaultSingleAllAndExtremeSelections() {
        val generalReports = reports(subjectCount = 10, examCount = 6)
        val generalKeys = generalReports.first().subjects.map { it.subjectName }
        val extremeReports = reports(subjectCount = 64, examCount = 80)
        val scenarios = listOf(
            Scenario("default_3_of_10", generalReports, generalKeys.take(3).toSet()),
            Scenario("single_1_of_10", generalReports, generalKeys.take(1).toSet()),
            Scenario("all_10_of_10", generalReports, generalKeys.toSet()),
            Scenario(
                "extreme_64_by_80",
                extremeReports,
                extremeReports.first().subjects.map { it.subjectName }.toSet(),
            ),
        )

        val results = scenarios.flatMap { scenario ->
            val expectedPointCount = scenario.reports.size * scenario.selectedSubjectKeys.size
            val seriesCount = buildSubjectTrendSeries(
                scenario.reports,
                TrendMetric.RAW_SCORE,
                scenario.selectedSubjectKeys,
            ).values.sumOf { it.size }
            val summaryCount = buildTrendSummaries(
                scenario.reports,
                TrendMetric.RAW_SCORE,
                scenario.selectedSubjectKeys,
            ).sumOf { it.count }
            assertEquals("series shape for ${scenario.name}", expectedPointCount, seriesCount)
            assertEquals("summary shape for ${scenario.name}", expectedPointCount, summaryCount)

            listOf(
                measure(scenario, "series.raw") {
                    buildSubjectTrendSeries(
                        scenario.reports,
                        TrendMetric.RAW_SCORE,
                        scenario.selectedSubjectKeys,
                    ).values.sumOf { it.size.toLong() }
                },
                measure(scenario, "summaries.raw") {
                    buildTrendSummaries(
                        scenario.reports,
                        TrendMetric.RAW_SCORE,
                        scenario.selectedSubjectKeys,
                    ).sumOf { it.count.toLong() }
                },
            )
        }

        println("=== Subject trend JVM microbenchmark (synthetic) ===")
        println("scenario | operation | batch | median_us | p95_us | workload")
        results.forEach { result ->
            println(
                String.format(
                    Locale.ROOT,
                    "%s | %s | %d | %.2f | %.2f | %s",
                    result.scenario,
                    result.operation,
                    result.batchSize,
                    result.medianUs,
                    result.p95Us,
                    result.shape,
                ),
            )
        }
    }

    private fun reports(subjectCount: Int, examCount: Int): List<GradeReport> {
        val template = FakeData.latestReport()
        val subjectNames = List(subjectCount) { "測試科目${it + 1}" }
        val sampleSubject = template.subjects.first()
        return List(examCount) { examIndex ->
            template.copy(
                subjects = subjectNames.mapIndexed { subjectIndex, subjectName ->
                    val score = 45 + ((subjectIndex * 17 + examIndex * 7) % 55)
                    sampleSubject.copy(
                        subjectName = subjectName,
                        score = score.toDouble(),
                        scoreDisplay = score.toString(),
                        absent = false,
                        cheating = false,
                    )
                },
                standards = emptyList(),
            )
        }
    }

    private fun measure(
        scenario: Scenario,
        operation: String,
        run: () -> Long,
    ): Result {
        val warmupDeadline = System.nanoTime() + WARMUP_MS * NANOS_PER_MILLISECOND
        var warmups = 0
        var estimatedOperationNanos = 0L
        do {
            val start = System.nanoTime()
            blackhole = run()
            val elapsed = (System.nanoTime() - start).coerceAtLeast(1L)
            estimatedOperationNanos = if (estimatedOperationNanos == 0L) elapsed else {
                (estimatedOperationNanos * 3L + elapsed) / 4L
            }
            warmups++
        } while (warmups < MIN_WARMUP_OPERATIONS || System.nanoTime() < warmupDeadline)

        val batchSize = (TARGET_SAMPLE_NANOS / estimatedOperationNanos)
            .toInt()
            .coerceIn(1, MAX_BATCH_SIZE)
        val samplesUs = DoubleArray(SAMPLE_COUNT)
        repeat(SAMPLE_COUNT) { sampleIndex ->
            val start = System.nanoTime()
            repeat(batchSize) { blackhole = run() }
            samplesUs[sampleIndex] = (System.nanoTime() - start).toDouble() / batchSize / NANOS_PER_MICROSECOND
        }
        val sorted = samplesUs.sortedArray()
        return Result(
            scenario = scenario.name,
            operation = operation,
            shape = scenario.shape,
            batchSize = batchSize,
            medianUs = percentile(sorted, 0.50),
            p95Us = percentile(sorted, 0.95),
        )
    }

    private fun percentile(sorted: DoubleArray, quantile: Double): Double {
        if (sorted.size == 1) return sorted[0]
        val position = quantile * (sorted.size - 1)
        val lower = position.toInt()
        val upper = ceil(position).toInt()
        val fraction = position - lower
        return sorted[lower] * (1.0 - fraction) + sorted[upper] * fraction
    }

    private companion object {
        const val WARMUP_MS = 300L
        const val MIN_WARMUP_OPERATIONS = 3
        const val SAMPLE_COUNT = 20
        const val MAX_BATCH_SIZE = 2_000
        const val TARGET_SAMPLE_NANOS = 8_000_000L
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val NANOS_PER_MICROSECOND = 1_000.0
    }
}
