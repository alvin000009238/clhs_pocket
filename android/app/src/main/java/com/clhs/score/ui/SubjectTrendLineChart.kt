package com.clhs.score.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Immutable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import com.clhs.score.data.GradeReport
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.shortenSubjectName
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.viewmodel.TrendMetric
import com.clhs.score.viewmodel.buildSubjectTrendSeries
import com.clhs.score.viewmodel.trendAverage
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.sin

private const val ExamLabelRotation = -36f
private val examLabelAngle = Math.toRadians(ExamLabelRotation.toDouble())

private fun examLabelTopLeft(pivot: Offset, width: Int, index: Int): Offset =
    Offset(pivot.x - width * (if (index == 0) 0.55f else 0.85f), pivot.y)

internal fun examLabelContains(tap: Offset, pivot: Offset, width: Int, height: Int, index: Int): Boolean {
    val delta = tap - pivot
    val cosAngle = cos(examLabelAngle).toFloat()
    val sinAngle = sin(examLabelAngle).toFloat()
    val x = pivot.x + delta.x * cosAngle + delta.y * sinAngle
    val y = delta.y * cosAngle - delta.x * sinAngle
    val left = examLabelTopLeft(pivot, width, index).x
    return x in left..(left + width) && y in 0f..height.toFloat()
}

internal fun examLabelBandIndex(tap: Offset, plotBottom: Float, firstTick: Float, step: Float, examCount: Int): Int? {
    if (tap.y < plotBottom || examCount == 0) return null
    return if (examCount == 1) 0 else ((tap.x - firstTick) / step).roundToInt().coerceIn(0, examCount - 1)
}

data class TrendPointDetail(
    val examTerm: String,
    val examName: String,
    val seriesLabel: String,
    val value: Double,
    val deltaFromPrevious: Double?,
    val classAverage: Double?,
    val classRankLabel: String?,
    val color: Color,
)

@Immutable
internal data class TrendPointSelection(val seriesId: String, val examIndex: Int)

@Immutable
internal data class SeriesPoint(
    val examIndex: Int,
    val value: Double,
    val rawKey: String,
    val classAverage: Double?,
    val classRankLabel: String?,
)

@Immutable
internal data class ChartSeries(
    val id: String,
    val label: String,
    val color: Color,
    val points: List<SeriesPoint>,
)

@Immutable
internal data class MultiMetricChartData(
    val exams: List<Pair<String, String>>,
    val series: List<ChartSeries>,
    val classAverageOverlay: List<Pair<Int, Double>>,
    val minValue: Double,
    val maxValue: Double,
    val yTicks: List<Double>,
    val invertY: Boolean,
    val referenceLineValue: Double?,
    val referenceLineLabel: String?,
)

internal fun MultiMetricChartData.pointDetail(selection: TrendPointSelection): TrendPointDetail? {
    val exam = exams.getOrNull(selection.examIndex) ?: return null
    val series = series.firstOrNull { it.id == selection.seriesId } ?: return null
    val index = series.points.indexOfFirst { it.examIndex == selection.examIndex }
    val point = series.points.getOrNull(index) ?: return null
    return TrendPointDetail(
        examTerm = exam.first,
        examName = exam.second,
        seriesLabel = series.label,
        value = point.value,
        deltaFromPrevious = series.points.getOrNull(index - 1)?.let { point.value - it.value },
        classAverage = point.classAverage,
        classRankLabel = point.classRankLabel,
        color = series.color,
    )
}

internal fun buildSubjectTrendChartDescription(
    exams: List<Pair<String, String>>,
    subjectPoints: Map<String, List<Double?>>,
    metric: TrendMetric = TrendMetric.RAW_SCORE,
): String {
    val points = exams.flatMapIndexed { index, exam ->
        subjectPoints.mapNotNull { (subject, scores) ->
            scores.getOrNull(index)?.let { score ->
                val value = formatMetricValue(score, metric)
                val unit = when (metric) {
                    TrendMetric.RAW_SCORE, TrendMetric.OVERALL_SUMMARY, TrendMetric.CLASS_AVG_DIFF -> " 分"
                    else -> ""
                }
                "${exam.second}，${shortenSubjectName(subject)} $value$unit"
            }
        }
    }
    return buildString {
        append("${exams.size} 次考試的成績趨勢。")
        append(points.joinToString("；"))
    }
}

@Composable
internal fun SubjectTrendLineChart(
    chartData: MultiMetricChartData,
    metric: TrendMetric,
    selectedBaseName: String?,
    selectedPoint: TrendPointSelection?,
    onPointSelected: (TrendPointSelection?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (chartData.exams.isEmpty()) return

    val textMeasurer = rememberTextMeasurer()
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainer

    val termStarts = remember(chartData.exams) {
        chartData.exams.indices.filter { index ->
            index == 0 || chartData.exams[index].first != chartData.exams[index - 1].first
        }
    }

    val chartSummary = remember(chartData, metric) {
        val map = chartData.series.associate { s ->
            s.label to List(chartData.exams.size) { idx ->
                s.points.firstOrNull { it.examIndex == idx }?.value
            }
        }
        buildSubjectTrendChartDescription(chartData.exams, map, metric)
    }

    val pointOrder = remember(chartData) {
        chartData.series.flatMap { series -> series.points.indices.map { series to it } }
            .sortedBy { (series, index) -> series.points[index].examIndex }
    }
    fun selectPoint(series: ChartSeries, index: Int) {
        onPointSelected(TrendPointSelection(series.id, series.points[index].examIndex))
    }

    fun selectExam(examIndex: Int): Boolean {
        val examPoints = pointOrder.filter { (series, index) ->
            series.points[index].examIndex == examIndex
        }
        val (series, index) = examPoints.firstOrNull { (series, _) -> series.id == selectedBaseName }
            ?: examPoints.firstOrNull()
            ?: return false
        selectPoint(series, index)
        return true
    }

    val scrollState = rememberScrollState()
    LaunchedEffect(chartData.exams.size, metric) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    val density = LocalDensity.current
    val yTickStyle = remember(onSurfaceVariant) { TextStyle(color = onSurfaceVariant, fontSize = 10.sp) }
    val yTickLayouts = remember(chartData.yTicks, metric, yTickStyle, textMeasurer) {
        chartData.yTicks.map { tick ->
            textMeasurer.measure(text = formatYTick(tick, metric), style = yTickStyle)
        }
    }
    val yAxisWidth = remember(yTickLayouts, density) {
        val maxTickWidthPx = yTickLayouts.maxOfOrNull { it.size.width } ?: 0
        with(density) { (maxTickWidthPx.toDp() + 8.dp).coerceIn(24.dp, 44.dp) }
    }
    val examLabelStyle = remember(onSurfaceVariant) { TextStyle(color = onSurfaceVariant, fontSize = 10.sp) }
    val examLabels = remember(chartData.exams, examLabelStyle, textMeasurer) {
        chartData.exams.map { textMeasurer.measure(it.second, style = examLabelStyle) }
    }
    val termLabelStyle = remember(onSurfaceVariant) {
        TextStyle(color = onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
    val termHeaderLayouts = remember(chartData.exams, termStarts, termLabelStyle, textMeasurer) {
        termStarts.associateWith { idx ->
            textMeasurer.measure(text = chartData.exams[idx].first, style = termLabelStyle)
        }
    }
    val refDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) }
    val avgDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }
    val seriesDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f) }
    val avgPath = remember { Path() }
    val paddingTop = 22.dp
    val paddingBottom = 48.dp
    val plotStart = 26.dp
    val plotEnd = 24.dp
    val activeExamIndex = selectedPoint?.examIndex?.takeUnless { metric == TrendMetric.OVERALL_SUMMARY }

    Row(modifier = modifier) {
        // Fixed Y-axis canvas (never scrolls horizontally)
        Canvas(
            modifier = Modifier
                .width(yAxisWidth)
                .fillMaxHeight(),
        ) {
            val topPx = paddingTop.toPx()
            val bottomPx = paddingBottom.toPx()
            val chartHeight = (size.height - topPx - bottomPx).coerceAtLeast(1f)
            val range = (chartData.maxValue - chartData.minValue).coerceAtLeast(0.001)

            chartData.yTicks.forEachIndexed { tickIdx, tick ->
                val rawFraction = ((tick - chartData.minValue) / range).toFloat().coerceIn(0f, 1f)
                val y = if (chartData.invertY) {
                    topPx + chartHeight * rawFraction
                } else {
                    topPx + chartHeight * (1f - rawFraction)
                }
                val measured = yTickLayouts[tickIdx]
                drawText(
                    textLayoutResult = measured,
                    color = onSurfaceVariant,
                    topLeft = Offset(
                        x = (size.width - measured.size.width - 5.dp.toPx()).coerceAtLeast(0f),
                        y = y - measured.size.height / 2f,
                    ),
                )
            }
        }

        // Horizontally scrollable plot area
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val minSpacing = 74.dp
            val viewportWidth = maxWidth
            val viewportHeight = maxHeight
            val requiredWidth = max(
                viewportWidth,
                minSpacing * max(1, chartData.exams.size - 1) + 60.dp,
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(scrollState)
                    .width(requiredWidth)
                    .pointerInput(chartData, selectedBaseName, selectedPoint, examLabels) {
                        detectTapGestures { offset ->
                            val padLeft = plotStart.toPx()
                            val padRight = plotEnd.toPx()
                            val topPx = paddingTop.toPx()
                            val bottomPx = paddingBottom.toPx()
                            val chartWidth = (size.width - padLeft - padRight).coerceAtLeast(1f)
                            val chartHeight = (size.height - topPx - bottomPx).coerceAtLeast(1f)
                            val stepX = if (chartData.exams.size > 1) chartWidth / (chartData.exams.size - 1) else 0f
                            val range = (chartData.maxValue - chartData.minValue).coerceAtLeast(0.001)

                            var bestSeries: ChartSeries? = null
                            var bestPointIdx = -1
                            var minDistSq = Float.MAX_VALUE

                            val orderedSeries = chartData.series.sortedBy { if (it.id == selectedBaseName) 1 else 0 }
                            orderedSeries.forEach { s ->
                                s.points.forEachIndexed { ptIdx, pt ->
                                    val px = if (chartData.exams.size > 1) padLeft + stepX * pt.examIndex else padLeft + chartWidth / 2f
                                    val rawFrac = ((pt.value - chartData.minValue) / range).toFloat().coerceIn(0f, 1f)
                                    val py = if (chartData.invertY) topPx + chartHeight * rawFrac else topPx + chartHeight * (1f - rawFrac)
                                    val dx = offset.x - px
                                    val dy = offset.y - py
                                    val distSq = dx * dx + dy * dy
                                    if (distSq <= minDistSq) {
                                        minDistSq = distSq
                                        bestSeries = s
                                        bestPointIdx = ptIdx
                                    }
                                }
                            }

                            val matchedSeries = bestSeries
                            if (matchedSeries != null) {
                                val isSelectedSeries = matchedSeries.id == selectedBaseName
                                val dotRadius = if (isSelectedSeries) 5.5.dp else 4.2.dp
                                val point = matchedSeries.points[bestPointIdx]
                                val activeExtra = if (selectedPoint == TrendPointSelection(matchedSeries.id, point.examIndex)) 2.dp else 0.dp
                                val hitRadius = (dotRadius + activeExtra).toPx()
                                if (minDistSq <= hitRadius * hitRadius) {
                                    selectPoint(matchedSeries, bestPointIdx)
                                    return@detectTapGestures
                                }
                            }

                            val labelIndex = examLabels.indices.lastOrNull { index ->
                                val x = if (stepX > 0f) padLeft + stepX * index else padLeft + chartWidth / 2f
                                val pivot = Offset(x, size.height - bottomPx + 8.dp.toPx())
                                val labelSize = examLabels[index].size
                                examLabelContains(offset, pivot, labelSize.width, labelSize.height, index)
                            }
                            if (labelIndex != null && selectExam(labelIndex)) return@detectTapGestures

                            val tolerance = 32.dp.toPx()
                            if (matchedSeries != null && minDistSq <= tolerance * tolerance) {
                                selectPoint(matchedSeries, bestPointIdx)
                                return@detectTapGestures
                            }

                            val bandIndex = examLabelBandIndex(offset, size.height - bottomPx, padLeft, stepX, examLabels.size)
                            if (bandIndex != null && selectExam(bandIndex)) return@detectTapGestures

                            onPointSelected(null)
                        }
                    },
            ) {
                Canvas(
                    modifier = Modifier
                        .width(requiredWidth)
                        .fillMaxHeight()
                        .semantics {
                            contentDescription = chartSummary
                            val activeIndex = pointOrder.indexOfFirst { (series, index) ->
                                selectedPoint == TrendPointSelection(series.id, series.points[index].examIndex)
                            }
                            pointOrder.getOrNull(activeIndex)?.let { (series, index) ->
                                val point = series.points[index]
                                val exam = chartData.exams[point.examIndex]
                                stateDescription = "${exam.first} ${exam.second} ${series.label} ${formatMetricValue(point.value, metric)}"
                            }
                            customActions = buildList {
                                pointOrder.getOrNull(activeIndex + 1)?.let { (series, index) ->
                                    add(CustomAccessibilityAction(if (activeIndex < 0) "查看第一筆資料" else "查看下一筆資料") {
                                        selectPoint(series, index)
                                        true
                                    })
                                }
                                pointOrder.getOrNull(activeIndex - 1)?.let { (series, index) ->
                                    add(CustomAccessibilityAction("查看上一筆資料") {
                                        selectPoint(series, index)
                                        true
                                    })
                                }
                            }
                        },
                ) {
                    val padLeft = plotStart.toPx()
                    val padRight = plotEnd.toPx()
                    val topPx = paddingTop.toPx()
                    val bottomPx = paddingBottom.toPx()
                    val chartWidth = (size.width - padLeft - padRight).coerceAtLeast(1f)
                    val chartHeight = (size.height - topPx - bottomPx).coerceAtLeast(1f)
                    val stepX = if (chartData.exams.size > 1) chartWidth / (chartData.exams.size - 1) else 0f
                    val range = (chartData.maxValue - chartData.minValue).coerceAtLeast(0.001)

                    fun xFor(examIndex: Int): Float =
                        if (chartData.exams.size > 1) padLeft + stepX * examIndex else padLeft + chartWidth / 2f

                    fun termBoundaryX(index: Int): Float = when (index) {
                        0 -> 0f
                        chartData.exams.size -> size.width
                        else -> (xFor(index - 1) + xFor(index)) / 2f
                    }

                    fun yFor(value: Double): Float {
                        val rawFrac = ((value - chartData.minValue) / range).toFloat().coerceIn(0f, 1f)
                        return if (chartData.invertY) topPx + chartHeight * rawFrac else topPx + chartHeight * (1f - rawFrac)
                    }

                    // The tint and divider share the midpoint between exams from adjacent terms.
                    for (bandIndex in termStarts.indices step 2) {
                        val left = termBoundaryX(termStarts[bandIndex])
                        val right = termBoundaryX(termStarts.getOrElse(bandIndex + 1) { chartData.exams.size })
                        drawRect(
                            color = surfaceVariant.copy(alpha = 0.36f),
                            topLeft = Offset(left, topPx),
                            size = Size(right - left, chartHeight),
                        )
                    }

                    // Horizontal grid lines aligned with fixed Y ticks
                    chartData.yTicks.forEach { tick ->
                        val y = yFor(tick)
                        drawLine(
                            color = gridColor.copy(alpha = 0.55f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }

                    // Reference line (e.g., 60 passing line or 0 baseline)
                    chartData.referenceLineValue?.let { refVal ->
                        if (refVal in chartData.minValue..chartData.maxValue) {
                            val refY = yFor(refVal)
                            drawLine(
                                color = onSurfaceVariant.copy(alpha = 0.7f),
                                start = Offset(0f, refY),
                                end = Offset(size.width, refY),
                                strokeWidth = 1.4.dp.toPx(),
                                pathEffect = refDashEffect,
                            )
                        }
                    }

                    // Semester dividers, term headers & X labels
                    chartData.exams.forEachIndexed { idx, exam ->
                        val x = xFor(idx)
                        if (idx > 0 && exam.first != chartData.exams[idx - 1].first) {
                            val divX = termBoundaryX(idx)
                            drawLine(
                                color = gridColor.copy(alpha = 0.7f),
                                start = Offset(divX, topPx),
                                end = Offset(divX, size.height - bottomPx),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                        val termMeasured = termHeaderLayouts[idx]
                        if (termMeasured != null) {
                            drawText(
                                textLayoutResult = termMeasured,
                                color = onSurfaceVariant,
                                topLeft = Offset((x - 10.dp.toPx()).coerceIn(4f, (size.width - termMeasured.size.width - 4f).coerceAtLeast(4f)), 4.dp.toPx()),
                            )
                        }

                        val pivot = Offset(x, size.height - bottomPx + 8.dp.toPx())
                        val measured = examLabels[idx]
                        withTransform({ rotate(ExamLabelRotation, pivot = pivot) }) {
                            drawText(
                                textLayoutResult = measured,
                                color = onSurfaceVariant,
                                topLeft = examLabelTopLeft(pivot, measured.size.width, idx),
                            )
                        }
                    }

                    // Optional class average overlay line (dashed) for single subject in RAW_SCORE mode
                    if (chartData.classAverageOverlay.size >= 2) {
                        avgPath.rewind()
                        chartData.classAverageOverlay.forEachIndexed { i, (examIdx, avgVal) ->
                            val px = xFor(examIdx)
                            val py = yFor(avgVal)
                            if (i == 0) avgPath.moveTo(px, py) else avgPath.lineTo(px, py)
                        }
                        drawPath(
                            path = avgPath,
                            color = onSurfaceVariant.copy(alpha = 0.65f),
                            style = Stroke(
                                width = 2.dp.toPx(),
                                pathEffect = avgDashEffect,
                            ),
                        )
                    }

                    activeExamIndex?.let { index ->
                        val x = xFor(index)
                        drawLine(
                            color = onSurfaceVariant.copy(alpha = 0.65f),
                            start = Offset(x, topPx),
                            end = Offset(x, size.height - bottomPx),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }

                    // Draw series lines & dots
                    val orderedSeries = chartData.series.sortedBy { if (it.id == selectedBaseName) 1 else 0 }
                    val hasHighlight = selectedBaseName != null && metric != TrendMetric.OVERALL_SUMMARY
                    orderedSeries.forEach { s ->
                        val isHighlighted = !hasHighlight || s.id == selectedBaseName
                        val lineAlpha = if (isHighlighted) 1f else 0.28f
                        val strokeW = if (s.id == selectedBaseName) 3.5.dp.toPx() else 2.5.dp.toPx()
                        val dotR = if (s.id == selectedBaseName) 5.5.dp.toPx() else 4.2.dp.toPx()

                        for (i in 0 until s.points.lastIndex) {
                            val p1 = s.points[i]
                            val p2 = s.points[i + 1]
                            val isDashed = (p2.examIndex - p1.examIndex > 1) || (p1.rawKey != p2.rawKey)
                            drawLine(
                                color = s.color.copy(alpha = if (isDashed) lineAlpha * 0.65f else lineAlpha),
                                start = Offset(xFor(p1.examIndex), yFor(p1.value)),
                                end = Offset(xFor(p2.examIndex), yFor(p2.value)),
                                strokeWidth = strokeW,
                                cap = StrokeCap.Round,
                                pathEffect = if (isDashed) seriesDashEffect else null,
                            )
                        }

                        s.points.forEach { pt ->
                            val cx = xFor(pt.examIndex)
                            val cy = yFor(pt.value)
                            val isActive = selectedPoint?.seriesId == s.id && selectedPoint.examIndex == pt.examIndex
                            val r = if (isActive) dotR + 2.dp.toPx() else dotR
                            drawCircle(
                                color = s.color.copy(alpha = if (pt.examIndex == activeExamIndex) 1f else lineAlpha),
                                radius = r,
                                center = Offset(cx, cy),
                            )
                            drawCircle(
                                color = surfaceColor,
                                radius = r * 0.45f,
                                center = Offset(cx, cy),
                            )
                        }
                    }
                }
                activeExamIndex?.let { examIndex ->
                    val plotWidth = requiredWidth - plotStart - plotEnd
                    val examOffset = if (chartData.exams.size > 1) {
                        plotWidth * examIndex / (chartData.exams.size - 1)
                    } else {
                        plotWidth / 2
                    }
                    val cardVisible by remember(plotStart, examOffset, viewportWidth, density) {
                        derivedStateOf {
                            val scrollOffset = with(density) { scrollState.value.toDp() }
                            val anchor = plotStart + examOffset - scrollOffset
                            anchor in 0.dp..viewportWidth
                        }
                    }
                    if (cardVisible) {
                        val gap = 8.dp
                        val cardWidth = minOf(144.dp, viewportWidth)
                        val (term, exam) = chartData.exams[examIndex]
                        val values = remember(chartData, examIndex, metric) {
                            chartData.series.mapNotNull { series ->
                                series.points.firstOrNull { it.examIndex == examIndex }?.let { point ->
                                    ExamChartValue(shortenSubjectName(point.rawKey), point.value, series.color)
                                }
                            }.sortedBy { if (chartData.invertY) it.value else -it.value }
                        }
                        ExamChartValuesCard(
                            examLabel = "$term $exam".trim(),
                            values = values,
                            metric = metric,
                            maxHeight = (viewportHeight - paddingTop - paddingBottom - gap * 2).coerceAtLeast(1.dp),
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset {
                                    val scrollPx = scrollState.value.toFloat()
                                    val anchorPx = (plotStart + examOffset).toPx() - scrollPx
                                    val viewportPx = viewportWidth.toPx()
                                    val gapPx = gap.toPx()
                                    val cardWidthPx = cardWidth.toPx()
                                    val leftPx = if (viewportPx - anchorPx >= anchorPx) {
                                        anchorPx + gapPx
                                    } else {
                                        anchorPx - gapPx - cardWidthPx
                                    }
                                    IntOffset(
                                        x = (scrollPx + leftPx.coerceIn(0f, (viewportPx - cardWidthPx).coerceAtLeast(0f))).roundToInt(),
                                        y = ((paddingTop - paddingBottom) / 2).roundToPx(),
                                    )
                                }
                                .width(cardWidth),
                        )
                    }
                }
            }
        }
    }
}

private data class ExamChartValue(val label: String, val value: Double, val color: Color)

private object ExamCardScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(0f, available.y)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(0f, available.y)
}

@Composable
private fun ExamChartValuesCard(
    examLabel: String,
    values: List<ExamChartValue>,
    metric: TrendMetric,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.90f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = maxHeight)
                .nestedScroll(ExamCardScrollBoundary)
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(examLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            values.forEach { value ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).background(value.color, CircleShape))
                    Text(value.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text(
                        formatMetricValue(value.value, metric),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Preview(widthDp = 160, heightDp = 160)
@Preview(widthDp = 160, heightDp = 160, fontScale = 1.6f)
@Composable
private fun ExamChartValuesPreview() {
    ScoreTheme {
        Box(Modifier.padding(8.dp)) {
            ExamChartValuesCard(
                examLabel = "114-上 第一次段考",
                values = listOf(
                    ExamChartValue("選修數學甲", 78.0, Color(0xFFE65100)),
                    ExamChartValue("國文", 72.0, Color(0xFF36618E)),
                    ExamChartValue("英文", 70.0, Color(0xFF008577)),
                ),
                metric = TrendMetric.RAW_SCORE,
                maxHeight = 144.dp,
                modifier = Modifier.width(144.dp),
            )
        }
    }
}

internal fun buildMultiMetricChartData(
    reports: List<GradeReport>,
    selectedSubjectKeys: Set<String>,
    subjectColors: Map<String, Color>,
    metric: TrendMetric,
    showClassAverageOverlay: Boolean,
    primaryColor: Color,
): MultiMetricChartData {
    val exams = reports.map { report ->
        val year = report.examSummary?.year?.toString().orEmpty()
        val term = report.examSummary?.termText.orEmpty()
            .replace("第 ", "").replace(" 學期", "").replace("1", "上").replace("2", "下")
        val termLabel = if (year.isNotBlank() && term.isNotBlank()) "$year-$term" else "$year$term"
        termLabel to report.examSummary?.examName.orEmpty().ifBlank { "段考" }
    }

    val seriesList = mutableListOf<ChartSeries>()
    var overlay = emptyList<Pair<Int, Double>>()

    if (metric == TrendMetric.OVERALL_SUMMARY) {
        val avgPoints = reports.mapIndexedNotNull { idx, report ->
            val avg = report.trendAverage() ?: return@mapIndexedNotNull null
            val rankLabel = report.examSummary?.let { summary ->
                summary.classRank?.let { r ->
                    formatRank(r, summary.classCount, report.studentInfo.showClassRankCount)
                }
            }
            SeriesPoint(idx, avg, "加權平均", classAverage = null, classRankLabel = rankLabel)
        }
        if (avgPoints.isNotEmpty()) {
            seriesList += ChartSeries("overall_avg", "加權平均", primaryColor, avgPoints)
        }
    } else {
        buildSubjectTrendSeries(reports, metric, selectedSubjectKeys).forEach { (baseName, series) ->
            val points = series.map { (examIndex, subject, value) ->
                val rankLabel = subject.classRank?.let { r -> formatRank(r.toDouble(), subject.classRankCount, true) }
                SeriesPoint(
                    examIndex = examIndex,
                    value = value,
                    rawKey = cleanSubjectName(subject.subjectName).substringBefore("-").trim(),
                    classAverage = subject.takeIf { it.hasValidClassAverage() }?.classAverageValue,
                    classRankLabel = rankLabel,
                )
            }
            if (points.isNotEmpty()) {
                val color = subjectColors[points.first().rawKey] ?: primaryColor
                seriesList += ChartSeries(baseName, baseName, color, points)
            }
        }
        if (metric == TrendMetric.RAW_SCORE && showClassAverageOverlay && seriesList.size == 1) {
            overlay = seriesList.first().points.mapNotNull { pt ->
                pt.classAverage?.let { pt.examIndex to it }
            }
        }
    }

    val allValues = seriesList.flatMap { it.points.map { p -> p.value } } + overlay.map { it.second }
    val invertY = metric == TrendMetric.CLASS_PERCENTILE || metric == TrendMetric.YEAR_PERCENTILE

    val (minVal, maxVal, ticks, refVal, refLabel) = when (metric) {
        TrendMetric.OVERALL_SUMMARY, TrendMetric.RAW_SCORE -> {
            val lo = ((floor(((allValues.minOrNull() ?: 60.0) - 8.0) / 10.0) * 10.0).coerceIn(0.0, 80.0))
            val hi = ((ceil(((allValues.maxOrNull() ?: 90.0) + 6.0) / 10.0) * 10.0).coerceIn(lo + 20.0, 100.0))
            val step = if (hi - lo > 50.0) 20.0 else 10.0
            val yTicks = buildTicks(lo, hi, step)
            AxisSpec(lo, hi, yTicks, 60.0.takeIf { it in lo..hi }, "及格 60")
        }
        TrendMetric.CLASS_AVG_DIFF -> {
            val maxAbs = max(allValues.maxOfOrNull { kotlin.math.abs(it) } ?: 10.0, 10.0)
            val bound = (ceil((maxAbs + 3.0) / 5.0) * 5.0).coerceAtLeast(10.0)
            val step = if (bound >= 25.0) 10.0 else 5.0
            val yTicks = buildTicks(-bound, bound, step)
            AxisSpec(-bound, bound, yTicks, 0.0, "班均 0")
        }
        TrendMetric.Z_SCORE -> {
            val maxAbs = max(allValues.maxOfOrNull { kotlin.math.abs(it) } ?: 1.5, 1.5)
            val step = ceil(maxAbs / 4.0).coerceAtLeast(1.0)
            val bound = ceil((maxAbs + 0.3) / step) * step
            val yTicks = buildTicks(-bound, bound, step)
            AxisSpec(-bound, bound, yTicks, 0.0, "班均 0")
        }
        TrendMetric.CLASS_PERCENTILE, TrendMetric.YEAR_PERCENTILE -> {
            AxisSpec(0.0, 100.0, listOf(0.0, 25.0, 50.0, 75.0, 100.0), 50.0, "前 50%")
        }
    }

    return MultiMetricChartData(
        exams = exams,
        series = seriesList,
        classAverageOverlay = overlay,
        minValue = minVal,
        maxValue = maxVal,
        yTicks = ticks,
        invertY = invertY,
        referenceLineValue = refVal,
        referenceLineLabel = refLabel,
    )
}

private data class AxisSpec(
    val min: Double,
    val max: Double,
    val ticks: List<Double>,
    val refValue: Double?,
    val refLabel: String?,
)

private fun buildTicks(minVal: Double, maxVal: Double, step: Double): List<Double> {
    val result = mutableListOf<Double>()
    var cur = minVal
    var safety = 0
    while (cur <= maxVal + 0.001 && safety++ < 20) {
        result += cur
        cur += step
    }
    return result
}

internal fun formatYTick(value: Double, metric: TrendMetric): String = when (metric) {
    TrendMetric.OVERALL_SUMMARY, TrendMetric.RAW_SCORE -> "%.0f".format(value)
    TrendMetric.CLASS_AVG_DIFF -> if (value > 0.05) "+%.0f".format(value) else "%.0f".format(value)
    TrendMetric.Z_SCORE -> if (value > 0.05) "+%.0f".format(value) else "%.0f".format(value)
    TrendMetric.CLASS_PERCENTILE, TrendMetric.YEAR_PERCENTILE -> {
        val pct = value.toInt().coerceIn(0, 100)
        "$pct%"
    }
}
