package com.clhs.score.ui

import androidx.compose.ui.graphics.Color
import com.clhs.score.data.TrendExportCache
import com.clhs.score.viewmodel.TrendMetric
import kotlinx.coroutines.CancellationException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SubjectTrendExportTest {
    private val formatLocale = Locale.getDefault(Locale.Category.FORMAT)

    @Before
    fun useUsNumberFormatting() {
        Locale.setDefault(Locale.Category.FORMAT, Locale.US)
    }

    @After
    fun restoreNumberFormatting() {
        Locale.setDefault(Locale.Category.FORMAT, formatLocale)
    }

    @get:Rule
    val tempFolder = TemporaryFolder()
    private val fakeMeasure: (String, Float, Boolean) -> Float = { text, size, bold ->
        val factor = if (bold) 0.68f else 0.62f
        text.length * size * factor
    }

    private fun sampleChart(
        exams: List<Pair<String, String>>,
        series: List<ChartSeries>,
        classAverageOverlay: List<Pair<Int, Double>> = emptyList(),
        metric: TrendMetric = TrendMetric.RAW_SCORE,
    ): MultiMetricChartData = MultiMetricChartData(
        exams = exams,
        series = series,
        classAverageOverlay = classAverageOverlay,
        minValue = if (metric == TrendMetric.CLASS_PERCENTILE) 0.0 else 50.0,
        maxValue = 100.0,
        yTicks = listOf(60.0, 80.0, 100.0),
        invertY = metric == TrendMetric.CLASS_PERCENTILE || metric == TrendMetric.YEAR_PERCENTILE,
        referenceLineValue = if (metric == TrendMetric.CLASS_PERCENTILE) 50.0 else 60.0,
        referenceLineLabel = if (metric == TrendMetric.CLASS_PERCENTILE) "前 50%" else "及格 60",
    )

    @Test
    fun maintainsLandscapeSixteenTenRatioWhenExamsAreFewOrSubjectsAreMany() {
        val exams = listOf("114-上" to "第一次段考", "114-上" to "第二次段考", "114-上" to "期末考")
        val manySeries = (1..8).map { i ->
            ChartSeries(
                id = "科$i",
                label = "科目$i",
                color = Color(0xFF36618E),
                points = listOf(
                    SeriesPoint(0, 70.0 + i, "科目$i", 72.0, "10/38"),
                    SeriesPoint(1, 75.0 + i, "科目$i", 73.0, "8/38"),
                    SeriesPoint(2, 80.0 + i, "科目$i", 74.0, "6/38"),
                ),
            )
        }

        val spec = buildTrendExportSpec(sampleChart(exams, manySeries), TrendMetric.RAW_SCORE, fakeMeasure)

        assertTrue(
            "Expected width (${spec.width}) >= 1.6 * height (${spec.height * 1.6f})",
            spec.width >= spec.height * 1.6f,
        )
        assertEquals(8, spec.rows.size)
        assertEquals("114-上 · 3 場考試", spec.scopeSummary)
    }

    @Test
    fun extendsHorizontallyWhenManyExamsExceedSixteenTenWidth() {
        val exams = (1..12).map { idx ->
            val term = when {
                idx <= 4 -> "112-下"
                idx <= 8 -> "113-上"
                else -> "113-下"
            }
            term to "第${(idx - 1) % 4 + 1}次段考"
        }
        val series = listOf(
            ChartSeries(
                id = "國文",
                label = "國文",
                color = Color(0xFF36618E),
                points = exams.indices.map { i -> SeriesPoint(i, 70.0 + i, "國文", 72.0, null) },
            ),
        )

        val spec = buildTrendExportSpec(sampleChart(exams, series), TrendMetric.RAW_SCORE, fakeMeasure)

        assertTrue("Expected wide horizontal canvas", spec.width > spec.height * 2.0f)
        assertTrue("Expected readable minimum column width", spec.columnWidth >= 108f)
        assertEquals(3, spec.termSpans.size)
        assertEquals(0 until 4, spec.termSpans[0].startIndex until spec.termSpans[0].endExclusive)
        assertEquals(4 until 8, spec.termSpans[1].startIndex until spec.termSpans[1].endExclusive)
        assertEquals(8 until 12, spec.termSpans[2].startIndex until spec.termSpans[2].endExclusive)
        assertEquals("112-下～113-下 · 12 場考試", spec.scopeSummary)
    }

    @Test
    fun tableValuesFollowSelectedMetricAndClassAverageOverlayUsesDashedIndicator() {
        val exams = listOf("114-上" to "第一次段考", "114-上" to "第二次段考", "114-上" to "期末考")
        val rawSeries = listOf(
            ChartSeries(
                id = "數學",
                label = "數學",
                color = Color(0xFFE65100),
                points = listOf(
                    SeriesPoint(0, 78.0, "數學A", 70.5, "8/38"),
                    // examIndex 1 skipped -> dashed segment & missing cell
                    SeriesPoint(2, 92.0, "選修數學甲", 71.0, "3/38"),
                ),
            ),
        )
        val rawSpec = buildTrendExportSpec(
            sampleChart(exams, rawSeries, classAverageOverlay = listOf(0 to 70.5, 2 to 71.0)),
            TrendMetric.RAW_SCORE,
            fakeMeasure,
        )

        assertEquals(2, rawSpec.rows.size)
        assertFalse(rawSpec.rows[0].isDashedIndicator)
        assertEquals(mapOf(0 to "78.0", 2 to "92.0"), rawSpec.rows[0].values)
        assertTrue(rawSpec.rows[1].isDashedIndicator)
        assertEquals("班級平均", rawSpec.rows[1].label)
        assertEquals(mapOf(0 to "70.5", 2 to "71.0"), rawSpec.rows[1].values)
        assertTrue(rawSpec.hasDashedSeriesSegment)

        val pctSeries = listOf(
            ChartSeries(
                id = "英文",
                label = "英文",
                color = Color(0xFF00897B),
                points = listOf(
                    SeriesPoint(0, 18.0, "英文", null, "7/38"),
                    SeriesPoint(1, 12.0, "英文", null, "5/38"),
                ),
            ),
        )
        val pctSpec = buildTrendExportSpec(
            sampleChart(exams, pctSeries, metric = TrendMetric.CLASS_PERCENTILE),
            TrendMetric.CLASS_PERCENTILE,
            fakeMeasure,
        )

        assertEquals(1, pctSpec.rows.size)
        assertEquals(mapOf(0 to "前 18%", 1 to "前 12%"), pctSpec.rows[0].values)
        assertFalse(pctSpec.hasDashedSeriesSegment)
        assertEquals("班排%走勢圖", pctSpec.title)
    }

    @Test
    fun pngScaleRespectsDimensionAndPixelLimitsForExtremeCharts() {
        assertEquals(1920 to 1200, trendExportPngSize(960, 600))
        listOf(6000 to 700, 5000 to 2500, 3648 to 1204, 100_000 to 1).forEach { (width, height) ->
            val (pixelWidth, pixelHeight) = trendExportPngSize(width, height)
            assertTrue(pixelWidth in 1..8192)
            assertTrue(pixelHeight in 1..8192)
            assertTrue(pixelWidth.toLong() * pixelHeight <= 16_000_000L)
        }
    }

    @Test
    fun filenamesSanitizeMetricLabelsForPngAndPdf() {
        assertEquals("歷次走勢圖-原始分.png", trendExportFilename(TrendMetric.RAW_SCORE, TrendExportFormat.PNG))
        assertEquals("歷次走勢圖-班排百分比.pdf", trendExportFilename(TrendMetric.CLASS_PERCENTILE, TrendExportFormat.PDF))
        assertEquals("歷次走勢圖-標準分數.png", trendExportFilename(TrendMetric.Z_SCORE, TrendExportFormat.PNG))
    }

    @Test
    fun stagedPendingExportDeliversExactPreRenderedBytesAcrossRecreatedInstanceAndCleansUp() {
        val shareDir = File(tempFolder.root, "trend-exports")
        val pendingDir = File(tempFolder.root, "trend-export-pending")
        val preDeathStaging = TrendExportStaging(shareDir, pendingDir)
        val expectedBytes = "PNG-previewed-chart-bytes".encodeToByteArray()

        val relativePath = preDeathStaging.stagePending("歷次走勢圖-原始分.png") { output ->
            output.write(expectedBytes)
        }

        // Simulate process death by constructing a brand-new staging instance that only has the saved relative path.
        val recreatedStaging = TrendExportStaging(shareDir, pendingDir)
        val destination = ByteArrayOutputStream()
        val consumed = recreatedStaging.writePendingTo(relativePath, TrendExportCache.generation) { destination }

        assertTrue(consumed)
        assertArrayEquals(expectedBytes, destination.toByteArray())
        assertNull(recreatedStaging.resolvePending(relativePath))
        assertTrue(pendingDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun missingOrEscapedPendingExportDoesNotInvokeCopyOrModifyExistingDestination() {
        val shareDir = File(tempFolder.root, "trend-exports")
        val pendingDir = File(tempFolder.root, "trend-export-pending")
        val outsideFile = File(tempFolder.root, "secret.txt").apply { writeText("outside") }
        val existingDestination = File(tempFolder.root, "existing-chart.png").apply {
            writeBytes("existing-chart-content".encodeToByteArray())
        }
        val staging = TrendExportStaging(shareDir, pendingDir)

        var invoked = false
        val generation = TrendExportCache.generation
        assertFalse(staging.writePendingTo("missing-dir/chart.png", generation) {
            invoked = true
            existingDestination.outputStream()
        })
        assertFalse(staging.writePendingTo("../${outsideFile.name}", generation) {
            invoked = true
            existingDestination.outputStream()
        })
        assertFalse(invoked)
        assertTrue(outsideFile.exists())
        assertArrayEquals("existing-chart-content".encodeToByteArray(), existingDestination.readBytes())
    }

    @Test
    fun rejectedDestinationStreamDiscardsOnlyTheStagedExport() {
        val staging = TrendExportStaging(tempFolder.newFolder("share"), tempFolder.newFolder("pending"))
        val path = staging.stagePending("chart.pdf") { it.write(1) }
        val file = tempFolder.newFile("existing.pdf").apply { writeText("original PDF") }

        assertThrows(IOException::class.java) {
            staging.writePendingTo(path, TrendExportCache.generation) {
                throw IOException("Provider rejected the write to ${file.name}")
            }
        }

        assertEquals("original PDF", file.readText())
        assertNull(staging.resolvePending(path))
    }

    @Test
    fun destinationCanWaitForLogoutWithoutHoldingTheCacheLock() {
        val staging = TrendExportStaging(tempFolder.newFolder("share"), tempFolder.newFolder("pending"))
        val path = staging.stagePending("chart.pdf") { it.write(1) }
        val generation = TrendExportCache.generation
        val cacheRoot = tempFolder.newFolder("logout-cache")
        val cachedShare = File(cacheRoot, TrendExportCache.SHARE_DIRECTORY).apply { mkdir() }
        File(cachedShare, "old.pdf").writeText("old account")
        val executor = Executors.newSingleThreadExecutor()
        val destination = ByteArrayOutputStream()
        try {
            assertThrows(CancellationException::class.java) {
                staging.writePendingTo(path, generation) {
                    executor.submit { TrendExportCache.clear(cacheRoot) }.get(5, TimeUnit.SECONDS)
                    destination
                }
            }
            assertFalse(cachedShare.exists())
            assertEquals(0, destination.size())
            assertNull(staging.resolvePending(path))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun discardPendingDeletesStagedArtifactAndExpirySweepRemovesStaleEntriesOnly() {
        val shareDir = File(tempFolder.root, "trend-exports")
        val pendingDir = File(tempFolder.root, "trend-export-pending")
        var clock = 10_000_000_000L
        val staging = TrendExportStaging(shareDir, pendingDir, nowMillis = { clock })

        val cancelledPath = staging.stagePending("cancelled.png") { it.write(byteArrayOf(1, 2, 3)) }
        staging.discardPending(cancelledPath)
        assertNull(staging.resolvePending(cancelledPath))
        assertTrue(pendingDir.listFiles().orEmpty().isEmpty())

        val stalePath = staging.stagePending("stale.pdf") { it.write(byteArrayOf(4, 5, 6)) }
        val freshBytes = byteArrayOf(7, 8, 9)
        val freshPath = staging.stagePending("fresh.pdf") { it.write(freshBytes) }
        val staleParent = checkNotNull(staging.resolvePending(stalePath)).parentFile!!
        val freshParent = checkNotNull(staging.resolvePending(freshPath)).parentFile!!
        assertTrue(staleParent.setLastModified(clock - 25L * 60 * 60 * 1000))
        assertTrue(freshParent.setLastModified(clock - 60_000L))
        staging.stagePending("sweep.pdf") { it.write(0) }
        assertNull(staging.resolvePending(stalePath))
        assertArrayEquals(freshBytes, checkNotNull(staging.resolvePending(freshPath)).readBytes())
    }
}
