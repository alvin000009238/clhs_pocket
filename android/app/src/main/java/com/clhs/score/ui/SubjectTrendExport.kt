package com.clhs.score.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withScale
import com.clhs.score.data.FakeData
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.data.TrendExportCache
import com.clhs.score.viewmodel.TrendMetric
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.sqrt

internal enum class TrendExportFormat(
    val displayLabel: String,
    val description: String,
    val mime: String,
    val extension: String,
) {
    PNG("PNG 圖片", "單張橫向長圖 · 適合傳訊息與相簿留存", "image/png", "png"),
    PDF("PDF 文件", "單頁橫向文件 · 適合縮放檢視與列印", "application/pdf", "pdf"),
}

internal data class TrendExportRow(
    val label: String,
    val colorArgb: Int,
    val values: Map<Int, String>,
    val isDashedIndicator: Boolean = false,
)

internal data class TrendExportTermSpan(
    val termLabel: String,
    val startIndex: Int,
    val endExclusive: Int,
)

internal data class TrendExportSpec(
    val title: String,
    val scopeSummary: String,
    val detailSummary: String,
    val rows: List<TrendExportRow>,
    val termSpans: List<TrendExportTermSpan>,
    val hasDashedSeriesSegment: Boolean,
    val width: Int,
    val height: Int,
    val margin: Float,
    val left: Float,
    val right: Float,
    val termHeaderTop: Float,
    val plotTop: Float,
    val plotBottom: Float,
    val tableTop: Float,
    val tableHeaderHeight: Float,
    val rowHeight: Float,
    val tableBottom: Float,
    val columnWidth: Float,
) {
    fun columnCenterX(examIndex: Int): Float = left + columnWidth * (examIndex + 0.5f)
}

internal fun trendExportTitle(metric: TrendMetric): String = "${metric.label}走勢圖"

internal fun trendExportFilename(metric: TrendMetric, format: TrendExportFormat): String {
    val safeLabel = metric.label
        .replace("/", "-")
        .replace("%", "百分比")
        .replace(Regex("[\\\\:*?\"<>|\\s]+"), "")
    return "歷次走勢圖-$safeLabel.${format.extension}"
}

internal fun trendExportPngSize(width: Int, height: Int): Pair<Int, Int> {
    val safeWidth = width.coerceAtLeast(1)
    val safeHeight = height.coerceAtLeast(1)
    val scale = minOf(
        2.0,
        8192.0 / maxOf(safeWidth, safeHeight),
        sqrt(16_000_000.0 / (safeWidth.toLong() * safeHeight)),
    )
    return (safeWidth * scale).toInt().coerceAtLeast(1) to
        (safeHeight * scale).toInt().coerceAtLeast(1)
}

internal fun buildTrendExportSpec(
    chart: MultiMetricChartData,
    metric: TrendMetric,
    measureText: (text: String, size: Float, bold: Boolean) -> Float,
): TrendExportSpec {
    val mutedColor = 0xFF4B5563.toInt()
    val rows = buildList {
        chart.series.forEach { series ->
            add(
                TrendExportRow(
                    label = series.label,
                    colorArgb = series.color.toArgb(),
                    values = series.points.associate { point ->
                        point.examIndex to formatMetricValue(point.value, metric)
                    },
                    isDashedIndicator = false,
                ),
            )
        }
        if (chart.classAverageOverlay.isNotEmpty()) {
            add(
                TrendExportRow(
                    label = "班級平均",
                    colorArgb = mutedColor,
                    values = chart.classAverageOverlay.associate { (index, value) ->
                        index to formatMetricValue(value, metric)
                    },
                    isDashedIndicator = true,
                ),
            )
        }
    }

    val termSpans = buildList {
        var start = 0
        while (start < chart.exams.size) {
            val term = chart.exams[start].first
            var end = start + 1
            while (end < chart.exams.size && chart.exams[end].first == term) end++
            add(TrendExportTermSpan(termLabel = term, startIndex = start, endExclusive = end))
            start = end
        }
    }

    val distinctTerms = termSpans.map { it.termLabel }.filter { it.isNotBlank() }.distinct()
    val termScope = when {
        distinctTerms.isEmpty() -> ""
        distinctTerms.size == 1 -> distinctTerms.first()
        else -> "${distinctTerms.first()}～${distinctTerms.last()}"
    }
    val examCount = chart.exams.size
    val scopeSummary = listOf(termScope, "$examCount 場考試")
        .filter { it.isNotBlank() }
        .joinToString(" · ")

    val detailSummary = when {
        metric == TrendMetric.OVERALL_SUMMARY -> "全科加權平均"
        chart.classAverageOverlay.isNotEmpty() -> "${chart.series.size} 個科目 · 含班級平均"
        else -> "${chart.series.size} 個科目"
    }

    val hasDashedSeriesSegment = chart.series.any { series ->
        series.points.zipWithNext().any { (a, b) ->
            b.examIndex - a.examIndex > 1 || a.rawKey != b.rawKey
        }
    }

    val title = trendExportTitle(metric)
    val margin = 32f
    val termHeaderTop = margin + 48f
    val plotTop = termHeaderTop + 28f
    val plotBottom = plotTop + 276f
    val tableTop = plotBottom + 18f
    val tableHeaderHeight = 38f
    val rowHeight = 34f
    val tableBottom = tableTop + tableHeaderHeight + rowHeight * rows.size
    val footerHeight = 34f
    val height = ceil(tableBottom + footerHeight + margin * 0.5f).toInt()

    val maxRowLabelWidth = maxOf(
        measureText("科目／圖例", 14f, true),
        rows.maxOfOrNull { measureText(it.label, 14f, true) } ?: 0f,
    )
    val maxTickWidth = chart.yTicks.maxOfOrNull { tick ->
        measureText(formatYTick(tick, metric), 13f, false)
    } ?: 0f
    val refPillWidth = chart.referenceLineLabel
        ?.takeIf { it.isNotBlank() && chart.referenceLineValue != null }
        ?.let { measureText(it, 11.5f, true) + 28f }
        ?: 0f
    val leftColWidth = maxOf(128f, maxRowLabelWidth + 46f, maxTickWidth + 24f, refPillWidth)
    val left = margin + leftColWidth

    val maxExamLabelWidth = chart.exams.maxOfOrNull { (_, examName) ->
        measureText(examName, 14f, true)
    } ?: 0f
    val maxCellValueWidth = rows.maxOfOrNull { row ->
        row.values.values.maxOfOrNull { value -> measureText(value, 14f, true) } ?: 0f
    } ?: 0f
    val minColumnWidth = maxOf(108f, maxExamLabelWidth + 28f, maxCellValueWidth + 24f)

    val titleWidth = measureText(title, 26f, true)
    val metaWidth = maxOf(
        measureText(scopeSummary, 14f, true),
        measureText(detailSummary, 12f, false),
    )
    val headerMinWidth = margin * 2 + titleWidth + metaWidth + 48f

    val safeExamCount = examCount.coerceAtLeast(1)
    val naturalWidth = left + minColumnWidth * safeExamCount + margin
    val width = ceil(maxOf(height * 1.6f, naturalWidth, headerMinWidth)).toInt()
    val right = width - margin
    val columnWidth = (right - left) / safeExamCount

    return TrendExportSpec(
        title = title,
        scopeSummary = scopeSummary,
        detailSummary = detailSummary,
        rows = rows,
        termSpans = termSpans,
        hasDashedSeriesSegment = hasDashedSeriesSegment,
        width = width,
        height = height,
        margin = margin,
        left = left,
        right = right,
        termHeaderTop = termHeaderTop,
        plotTop = plotTop,
        plotBottom = plotBottom,
        tableTop = tableTop,
        tableHeaderHeight = tableHeaderHeight,
        rowHeight = rowHeight,
        tableBottom = tableBottom,
        columnWidth = columnWidth,
    )
}

internal class TrendExportDocument(
    private val chart: MultiMetricChartData,
    private val metric: TrendMetric,
) {
    private val normalTypeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val boldTypeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    val spec: TrendExportSpec = buildTrendExportSpec(chart, metric) { text, size, bold ->
        measurePaint.textSize = size
        measurePaint.typeface = if (bold) boldTypeface else normalTypeface
        measurePaint.measureText(text)
    }

    val width: Int get() = spec.width
    val height: Int get() = spec.height

    private val paperBg = 0xFFFFFFFF.toInt()
    private val inkPrimary = 0xFF191C20.toInt()
    private val inkSecondary = 0xFF475569.toInt()
    private val inkMuted = 0xFF64748B.toInt()
    private val inkSubtle = 0xFF94A3B8.toInt()
    private val borderStrong = 0xFFCBD5E1.toInt()
    private val gridLine = 0xFFE2E8F0.toInt()
    private val tableHeaderBg = 0xFFEEF3F9.toInt()
    private val bandTint = 0xFFF5F8FC.toInt()
    private val singleTermPlotBg = 0xFFFAFBFD.toInt()
    private val refPillBg = 0xFFEEF3F9.toInt()

    fun draw(canvas: AndroidCanvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val dashSeries = DashPathEffect(floatArrayOf(8f, 6f), 0f)
        val dashReference = DashPathEffect(floatArrayOf(6f, 5f), 0f)
        val dashLegend = DashPathEffect(floatArrayOf(4.5f, 3.5f), 0f)

        fun drawTextCentered(
            value: String,
            x: Float,
            centerY: Float,
            size: Float = 14f,
            color: Int = inkPrimary,
            bold: Boolean = false,
            align: Paint.Align = Paint.Align.LEFT,
            tabular: Boolean = false,
        ) {
            paint.style = Paint.Style.FILL
            paint.pathEffect = null
            paint.color = color
            paint.textSize = size
            paint.typeface = if (bold) boldTypeface else normalTypeface
            paint.textAlign = align
            paint.fontFeatureSettings = if (tabular) "tnum" else null
            val fm = paint.fontMetrics
            canvas.drawText(value, x, centerY - (fm.ascent + fm.descent) / 2f, paint)
        }

        fun drawLine(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            color: Int,
            stroke: Float = 1f,
            dash: DashPathEffect? = null,
        ) {
            paint.style = Paint.Style.STROKE
            paint.color = color
            paint.strokeWidth = stroke
            paint.strokeCap = Paint.Cap.ROUND
            paint.pathEffect = dash
            canvas.drawLine(x1, y1, x2, y2, paint)
            paint.pathEffect = null
        }

        fun fillRect(x1: Float, y1: Float, x2: Float, y2: Float, color: Int) {
            paint.style = Paint.Style.FILL
            paint.pathEffect = null
            paint.color = color
            canvas.drawRect(x1, y1, x2, y2, paint)
        }

        val valueRange = (chart.maxValue - chart.minValue).coerceAtLeast(0.001)
        fun yFor(value: Double): Float {
            val fraction = ((value - chart.minValue) / valueRange).toFloat().coerceIn(0f, 1f)
            return spec.plotTop + (spec.plotBottom - spec.plotTop) * if (chart.invertY) fraction else 1f - fraction
        }

        // Paper background
        fillRect(0f, 0f, width.toFloat(), height.toFloat(), paperBg)

        // Header
        drawTextCentered(
            value = spec.title,
            x = spec.margin,
            centerY = spec.margin + 18f,
            size = 26f,
            color = inkPrimary,
            bold = true,
        )
        drawTextCentered(
            value = spec.scopeSummary,
            x = spec.right,
            centerY = spec.margin + 10f,
            size = 14f,
            color = inkSecondary,
            bold = true,
            align = Paint.Align.RIGHT,
        )
        drawTextCentered(
            value = spec.detailSummary,
            x = spec.right,
            centerY = spec.margin + 29f,
            size = 12f,
            color = inkMuted,
            align = Paint.Align.RIGHT,
        )

        // Semester header labels above plot
        val multiTerm = spec.termSpans.size > 1
        spec.termSpans.forEach { span ->
            if (span.termLabel.isNotBlank()) {
                val startX = spec.left + spec.columnWidth * span.startIndex
                val endX = spec.left + spec.columnWidth * span.endExclusive
                drawTextCentered(
                    value = span.termLabel,
                    x = (startX + endX) / 2f,
                    centerY = spec.termHeaderTop + 14f,
                    size = 13f,
                    color = inkSecondary,
                    bold = true,
                    align = Paint.Align.CENTER,
                )
            }
        }

        // Plot container background + alternating semester bands (clipped to rounded rect)
        val plotRect = RectF(spec.left, spec.plotTop, spec.right, spec.plotBottom)
        val plotRadius = 8f
        val plotClipPath = Path().apply { addRoundRect(plotRect, plotRadius, plotRadius, Path.Direction.CW) }
        canvas.withClip(plotClipPath) {
            if (multiTerm) {
                fillRect(spec.left, spec.plotTop, spec.right, spec.plotBottom, paperBg)
                spec.termSpans.forEachIndexed { termIndex, span ->
                    if (termIndex % 2 == 0) {
                        val startX = spec.left + spec.columnWidth * span.startIndex
                        val endX = spec.left + spec.columnWidth * span.endExclusive
                        fillRect(startX, spec.plotTop, endX, spec.plotBottom, bandTint)
                    }
                }
            } else {
                fillRect(spec.left, spec.plotTop, spec.right, spec.plotBottom, singleTermPlotBg)
            }

            // Horizontal gridlines inside plot
            chart.yTicks.forEach { tick ->
                val y = yFor(tick)
                if (y > spec.plotTop + 1f && y < spec.plotBottom - 1f) {
                    drawLine(spec.left, y, spec.right, y, gridLine, stroke = 1f)
                }
            }

            // Vertical semester dividers inside plot
            spec.termSpans.drop(1).forEach { span ->
                val dividerX = spec.left + spec.columnWidth * span.startIndex
                drawLine(dividerX, spec.plotTop, dividerX, spec.plotBottom, borderStrong, stroke = 1f)
            }

            // Reference line inside plot (label sits cleanly on the left Y-axis outside plot)
            chart.referenceLineValue?.let { refValue ->
                if (refValue in chart.minValue..chart.maxValue) {
                    val refY = yFor(refValue)
                    drawLine(spec.left, refY, spec.right, refY, inkMuted, stroke = 1.3f, dash = dashReference)
                }
            }

            // Class average overlay line & markers
            if (chart.classAverageOverlay.size >= 2) {
                chart.classAverageOverlay.zipWithNext { a, b ->
                    drawLine(
                        spec.columnCenterX(a.first),
                        yFor(a.second),
                        spec.columnCenterX(b.first),
                        yFor(b.second),
                        inkMuted,
                        stroke = 2f,
                        dash = dashReference,
                    )
                }
            }
            chart.classAverageOverlay.forEach { (examIndex, avgVal) ->
                val cx = spec.columnCenterX(examIndex)
                val cy = yFor(avgVal)
                paint.style = Paint.Style.FILL
                paint.color = paperBg
                drawCircle(cx, cy, 3.6f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.8f
                paint.color = inkMuted
                drawCircle(cx, cy, 3.6f, paint)
            }

            // Series lines & markers
            chart.series.forEach { series ->
                val color = series.color.toArgb()
                val dashedColor = (color and 0x00FFFFFF) or (0xBF shl 24)
                series.points.zipWithNext { a, b ->
                    val isDashed = b.examIndex - a.examIndex > 1 || a.rawKey != b.rawKey
                    drawLine(
                        spec.columnCenterX(a.examIndex),
                        yFor(a.value),
                        spec.columnCenterX(b.examIndex),
                        yFor(b.value),
                        color = if (isDashed) dashedColor else color,
                        stroke = 2.8f,
                        dash = if (isDashed) dashSeries else null,
                    )
                }
                series.points.forEach { point ->
                    val cx = spec.columnCenterX(point.examIndex)
                    val cy = yFor(point.value)
                    paint.style = Paint.Style.FILL
                    paint.color = paperBg
                    drawCircle(cx, cy, 6f, paint)
                    paint.color = color
                    drawCircle(cx, cy, 4.8f, paint)
                    paint.color = paperBg
                    drawCircle(cx, cy, 2.1f, paint)
                }
            }
        }

        // Plot outer border
        paint.style = Paint.Style.STROKE
        paint.color = borderStrong
        paint.strokeWidth = 1f
        canvas.drawRoundRect(plotRect, plotRadius, plotRadius, paint)

        // Y-axis tick labels + left-axis reference pill (zero overlap with plot points)
        val activeRefY = chart.referenceLineValue
            ?.takeIf { it in chart.minValue..chart.maxValue && !chart.referenceLineLabel.isNullOrBlank() }
            ?.let(::yFor)
        chart.yTicks.forEach { tick ->
            val tickY = yFor(tick)
            if (activeRefY == null || kotlin.math.abs(tickY - activeRefY) >= 22f) {
                drawTextCentered(
                    value = formatYTick(tick, metric),
                    x = spec.left - 12f,
                    centerY = tickY,
                    size = 13f,
                    color = inkMuted,
                    align = Paint.Align.RIGHT,
                    tabular = true,
                )
            }
        }
        if (activeRefY != null) {
            val refLabel = requireNotNull(chart.referenceLineLabel)
            paint.textSize = 11.5f
            paint.typeface = boldTypeface
            paint.fontFeatureSettings = "tnum"
            val labelW = paint.measureText(refLabel)
            val pillH = 22f
            val pillW = labelW + 16f
            val pillRight = spec.left - 10f
            val pillRect = RectF(pillRight - pillW, activeRefY - pillH / 2f, pillRight, activeRefY + pillH / 2f)
            paint.style = Paint.Style.FILL
            paint.color = refPillBg
            canvas.drawRoundRect(pillRect, 6f, 6f, paint)
            paint.style = Paint.Style.STROKE
            paint.color = borderStrong
            paint.strokeWidth = 1f
            canvas.drawRoundRect(pillRect, 6f, 6f, paint)
            drawTextCentered(
                value = refLabel,
                x = pillRect.centerX(),
                centerY = pillRect.centerY(),
                size = 11.5f,
                color = inkSecondary,
                bold = true,
                align = Paint.Align.CENTER,
                tabular = true,
            )
        }

        // Data table (aligned column-by-column under plot)
        val tableRect = RectF(spec.margin, spec.tableTop, spec.right, spec.tableBottom)
        val tableClipPath = Path().apply { addRoundRect(tableRect, plotRadius, plotRadius, Path.Direction.CW) }
        val tableBodyTop = spec.tableTop + spec.tableHeaderHeight

        canvas.withClip(tableClipPath) {
            fillRect(spec.margin, spec.tableTop, spec.right, spec.tableBottom, paperBg)
            fillRect(spec.margin, spec.tableTop, spec.right, tableBodyTop, tableHeaderBg)

            // Alternating semester column bands inside table body
            if (multiTerm) {
                spec.termSpans.forEachIndexed { termIndex, span ->
                    if (termIndex % 2 == 0) {
                        val startX = spec.left + spec.columnWidth * span.startIndex
                        val endX = spec.left + spec.columnWidth * span.endExclusive
                        fillRect(startX, tableBodyTop, endX, spec.tableBottom, bandTint)
                    }
                }
            }

            // Table header row labels
            val headerCenterY = spec.tableTop + spec.tableHeaderHeight / 2f
            drawTextCentered(
                value = "科目／圖例",
                x = spec.margin + 14f,
                centerY = headerCenterY,
                size = 13.5f,
                color = inkSecondary,
                bold = true,
            )
            chart.exams.forEachIndexed { index, (_, examName) ->
                drawTextCentered(
                    value = examName,
                    x = spec.columnCenterX(index),
                    centerY = headerCenterY,
                    size = 13.5f,
                    color = inkPrimary,
                    bold = true,
                    align = Paint.Align.CENTER,
                )
            }
            drawLine(spec.margin, tableBodyTop, spec.right, tableBodyTop, borderStrong, stroke = 1f)

            // Table rows
            spec.rows.forEachIndexed { index, row ->
                val rowTop = tableBodyTop + spec.rowHeight * index
                val rowCenterY = rowTop + spec.rowHeight / 2f
                if (index > 0) {
                    drawLine(spec.margin, rowTop, spec.right, rowTop, gridLine, stroke = 1f)
                }
                if (row.isDashedIndicator) {
                    drawLine(
                        spec.margin + 12f,
                        rowCenterY,
                        spec.margin + 27f,
                        rowCenterY,
                        row.colorArgb,
                        stroke = 2.2f,
                        dash = dashLegend,
                    )
                } else {
                    paint.style = Paint.Style.FILL
                    paint.color = row.colorArgb
                    drawCircle(spec.margin + 19f, rowCenterY, 4.5f, paint)
                }
                drawTextCentered(
                    value = row.label,
                    x = spec.margin + 33f,
                    centerY = rowCenterY,
                    size = 14f,
                    color = if (row.isDashedIndicator) inkSecondary else inkPrimary,
                    bold = !row.isDashedIndicator,
                )
                chart.exams.indices.forEach { examIndex ->
                    val value = row.values[examIndex]
                    drawTextCentered(
                        value = value ?: "—",
                        x = spec.columnCenterX(examIndex),
                        centerY = rowCenterY,
                        size = 14f,
                        color = when {
                            value == null -> inkSubtle
                            row.isDashedIndicator -> inkSecondary
                            else -> row.colorArgb
                        },
                        bold = value != null && !row.isDashedIndicator,
                        align = Paint.Align.CENTER,
                        tabular = value != null,
                    )
                }
            }

            // Vertical column guide separating subject column & semester dividers inside table
            drawLine(spec.left, spec.tableTop, spec.left, spec.tableBottom, gridLine, stroke = 1f)
            spec.termSpans.drop(1).forEach { span ->
                val dividerX = spec.left + spec.columnWidth * span.startIndex
                drawLine(dividerX, spec.tableTop, dividerX, spec.tableBottom, borderStrong, stroke = 1f)
            }
        }

        // Table outer border
        paint.style = Paint.Style.STROKE
        paint.color = borderStrong
        paint.strokeWidth = 1f
        canvas.drawRoundRect(tableRect, plotRadius, plotRadius, paint)

        // Footer
        val footerY = spec.tableBottom + 20f
        val footnote = buildString {
            append("— 表示該場無此指標資料")
            if (spec.hasDashedSeriesSegment) {
                append(" · 虛線表示跨考次或缺值連線")
            }
        }
        drawTextCentered(
            value = footnote,
            x = spec.margin,
            centerY = footerY,
            size = 12f,
            color = inkMuted,
        )
        drawTextCentered(
            value = "CLHS Pocket",
            x = spec.right,
            centerY = footerY,
            size = 12f,
            color = inkSubtle,
            bold = true,
            align = Paint.Align.RIGHT,
        )
    }

    fun write(format: TrendExportFormat, output: OutputStream) {
        when (format) {
            TrendExportFormat.PNG -> {
                val (pixelWidth, pixelHeight) = trendExportPngSize(width, height)
                val bitmap = createBitmap(pixelWidth, pixelHeight)
                try {
                    draw(AndroidCanvas(bitmap).apply {
                        scale(pixelWidth.toFloat() / width, pixelHeight.toFloat() / height)
                    })
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                } finally {
                    bitmap.recycle()
                }
            }
            TrendExportFormat.PDF -> {
                val document = PdfDocument()
                try {
                    val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, 1).create())
                    draw(page.canvas)
                    document.finishPage(page)
                    document.writeTo(output)
                } finally {
                    document.close()
                }
            }
        }
    }
}

internal object TrendExportProcessToken {
    val id: String = UUID.randomUUID().toString()
}

internal class TrendExportStaging(
    private val shareDir: File,
    private val pendingDir: File,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    fun stagePending(filename: String, write: (OutputStream) -> Unit): String {
        val pendingRoot = pendingDir.apply { mkdirs() }
        sweepExpired(pendingRoot)
        val folderName = UUID.randomUUID().toString()
        val directory = File(pendingRoot, folderName)
        check(directory.mkdir())
        val artifact = File(directory, filename)
        try {
            BufferedOutputStream(artifact.outputStream()).use { output ->
                write(output)
                output.flush()
            }
            return "$folderName/$filename"
        } catch (error: Exception) {
            directory.deleteRecursively()
            throw error
        }
    }

    fun resolvePending(relativePath: String): File? {
        if (relativePath.isBlank()) return null
        val pendingRoot = pendingDir.canonicalFile
        val candidate = File(pendingRoot, relativePath).canonicalFile
        if (!candidate.toPath().startsWith(pendingRoot.toPath())) return null
        return candidate.takeIf { it.isFile }
    }

    fun consumePending(relativePath: String, copyTo: (File) -> Unit): Boolean {
        val file = resolvePending(relativePath) ?: return false
        return try {
            copyTo(file)
            true
        } finally {
            deletePendingParent(file)
        }
    }

    fun discardPending(relativePath: String?) {
        val file = relativePath?.let(::resolvePending) ?: return
        deletePendingParent(file)
    }

    fun createShareFile(filename: String, write: (OutputStream) -> Unit): File {
        val root = shareDir.apply { mkdirs() }
        sweepExpired(root)
        val directory = File(root, UUID.randomUUID().toString())
        check(directory.mkdir())
        val artifact = File(directory, filename)
        try {
            BufferedOutputStream(artifact.outputStream()).use { output ->
                write(output)
                output.flush()
            }
            return artifact
        } catch (error: Exception) {
            directory.deleteRecursively()
            throw error
        }
    }

    private fun deletePendingParent(file: File) {
        val pendingRoot = pendingDir.canonicalFile
        val parent = file.parentFile?.canonicalFile
        if (parent != null && parent != pendingRoot && parent.toPath().startsWith(pendingRoot.toPath())) {
            parent.deleteRecursively()
        } else {
            file.delete()
        }
    }

    private fun sweepExpired(directory: File) {
        val expiry = nowMillis() - EXPIRY_MILLIS
        directory.listFiles()
            ?.filter { it.lastModified() < expiry }
            ?.forEach { it.deleteRecursively() }
    }

    private companion object {
        const val EXPIRY_MILLIS = 24L * 60 * 60 * 1000
    }
}

internal class TrendExportSaveController(
    val busy: Boolean,
    val savedFormat: TrendExportFormat?,
    val error: String?,
    val clearStatus: () -> Unit,
    val startSave: (TrendExportDocument, TrendMetric, TrendExportFormat) -> Unit,
    val share: (TrendExportDocument, TrendMetric, TrendExportFormat) -> Unit,
)

@Composable
internal fun rememberTrendExportSaveController(
    onProcessDeathFeedback: (String) -> Unit,
): TrendExportSaveController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cacheGeneration = remember(context) { TrendExportCache.generation }
    val staging = remember(context) {
        TrendExportStaging(
            shareDir = File(context.cacheDir, TrendExportCache.SHARE_DIRECTORY),
            pendingDir = File(context.cacheDir, TrendExportCache.PENDING_DIRECTORY),
        )
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedFormat by remember { mutableStateOf<TrendExportFormat?>(null) }
    var pendingRelativePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingFormatName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingProcessId by rememberSaveable { mutableStateOf<String?>(null) }

    fun deliverDocumentResult(uri: Uri?, fallbackFormat: TrendExportFormat) {
        val stagedPath = pendingRelativePath
        val targetFormat = pendingFormatName
            ?.let { name -> TrendExportFormat.entries.firstOrNull { it.name == name } }
            ?: fallbackFormat
        val isSameProcess = pendingProcessId == TrendExportProcessToken.id
        pendingRelativePath = null
        pendingFormatName = null
        pendingProcessId = null

        if (uri == null) {
            if (stagedPath != null) {
                scope.launch(Dispatchers.IO + NonCancellable) { staging.discardPending(stagedPath) }
            }
            busy = false
            return
        }

        busy = true
        error = null
        savedFormat = null
        scope.launch {
            try {
                val copied = if (stagedPath != null) {
                    withContext(Dispatchers.IO) {
                        TrendExportCache.withActiveGeneration(cacheGeneration) {
                            staging.consumePending(stagedPath) { stagedFile ->
                                val resolver = context.contentResolver
                                try {
                                    val stream = requireNotNull(resolver.openOutputStream(uri, "wt"))
                                    BufferedOutputStream(stream).use { output ->
                                        stagedFile.inputStream().use { input -> input.copyTo(output) }
                                        output.flush()
                                    }
                                } catch (error: Exception) {
                                    runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                                    throw error
                                }
                            }
                        }
                    }
                } else {
                    false
                }
                if (copied) {
                    if (isSameProcess) {
                        savedFormat = targetFormat
                    } else {
                        onProcessDeathFeedback("已儲存 ${targetFormat.displayLabel}")
                    }
                } else {
                    val message = "匯出暫存已失效，請重新儲存"
                    if (isSameProcess) error = message else onProcessDeathFeedback(message)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val message = "無法儲存圖表，請再試一次"
                if (isSameProcess) error = message else onProcessDeathFeedback(message)
            } finally {
                busy = false
            }
        }
    }

    val savePngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TrendExportFormat.PNG.mime),
    ) { uri ->
        deliverDocumentResult(uri, TrendExportFormat.PNG)
    }
    val savePdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TrendExportFormat.PDF.mime),
    ) { uri ->
        deliverDocumentResult(uri, TrendExportFormat.PDF)
    }

    return TrendExportSaveController(
        busy = busy,
        savedFormat = savedFormat,
        error = error,
        clearStatus = {
            savedFormat = null
            error = null
        },
        startSave = { document, metric, targetFormat ->
            if (!busy) {
                val previousPending = pendingRelativePath
                busy = true
                error = null
                savedFormat = null
                scope.launch {
                    var stagedPath: String? = null
                    var launched = false
                    try {
                        val filename = trendExportFilename(metric, targetFormat)
                        withContext(Dispatchers.IO) {
                            TrendExportCache.withActiveGeneration(cacheGeneration) {
                                staging.discardPending(previousPending)
                                stagedPath = staging.stagePending(filename) { output ->
                                    document.write(targetFormat, output)
                                }
                            }
                        }
                        pendingRelativePath = stagedPath
                        pendingFormatName = targetFormat.name
                        pendingProcessId = TrendExportProcessToken.id
                        when (targetFormat) {
                            TrendExportFormat.PNG -> savePngLauncher.launch(filename)
                            TrendExportFormat.PDF -> savePdfLauncher.launch(filename)
                        }
                        launched = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        pendingRelativePath = null
                        pendingFormatName = null
                        pendingProcessId = null
                        error = if (stagedPath == null) "無法匯出圖表，請再試一次" else "無法開啟檔案儲存位置"
                    } finally {
                        if (!launched) {
                            stagedPath?.let { path ->
                                withContext(Dispatchers.IO + NonCancellable) { staging.discardPending(path) }
                            }
                            busy = false
                        }
                    }
                }
            }
        },
        share = { document, metric, targetFormat ->
            if (!busy) {
                busy = true
                error = null
                savedFormat = null
                scope.launch {
                    var file: File? = null
                    var launched = false
                    try {
                        withContext(Dispatchers.IO) {
                            TrendExportCache.withActiveGeneration(cacheGeneration) {
                                file = staging.createShareFile(trendExportFilename(metric, targetFormat)) { output ->
                                    document.write(targetFormat, output)
                                }
                            }
                        }
                        val sharedFile = checkNotNull(file)
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", sharedFile)
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = targetFormat.mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newUri(context.contentResolver, sharedFile.name, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(sendIntent, "分享歷次走勢圖"))
                        launched = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        error = "無法開啟分享，請再試一次"
                    } finally {
                        if (!launched) {
                            withContext(Dispatchers.IO + NonCancellable) { file?.parentFile?.deleteRecursively() }
                        }
                        busy = false
                    }
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TrendExportSheet(
    chart: MultiMetricChartData,
    metric: TrendMetric,
    saveController: TrendExportSaveController,
    onDismiss: () -> Unit,
) {
    val document = remember(chart, metric) { TrendExportDocument(chart, metric) }
    var format by rememberSaveable { mutableStateOf(TrendExportFormat.PNG) }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = { it != SheetValue.Hidden || !saveController.busy },
    )

    ModalBottomSheet(
        onDismissRequest = { if (!saveController.busy) onDismiss() },
        sheetState = sheetState,
        sheetGesturesEnabled = !saveController.busy,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        TrendExportSheetContent(
            document = document,
            format = format,
            busy = saveController.busy,
            savedFormat = saveController.savedFormat,
            error = saveController.error,
            onSelectFormat = {
                format = it
                saveController.clearStatus()
            },
            onShare = { saveController.share(document, metric, format) },
            onSave = { saveController.startSave(document, metric, format) },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TrendExportSheetContent(
    document: TrendExportDocument,
    format: TrendExportFormat,
    busy: Boolean,
    savedFormat: TrendExportFormat?,
    error: String?,
    onSelectFormat: (TrendExportFormat) -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    val previewScrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "匯出圖表",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = listOf(document.spec.title, document.spec.scopeSummary)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Scrollable middle body so small phones & 2x font scale never clip actions
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Format selector
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TrendExportFormat.entries.forEach { option ->
                        val selected = format == option
                        FilterChip(
                            selected = selected,
                            onClick = hapticClick { onSelectFormat(option) },
                            enabled = !busy,
                            leadingIcon = if (selected) {
                                {
                                    OutlinedRoundedSymbol(
                                        icon = "check",
                                        size = 18.dp,
                                        contentDescription = null,
                                    )
                                }
                            } else null,
                            label = { Text(option.displayLabel) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                Text(
                    text = format.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Document preview card
            val previewHeight = 236.dp
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = Color.White,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                tonalElevation = 0.dp,
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(previewHeight)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(previewScrollState),
                    ) {
                        TrendExportPreviewCanvas(
                            document = document,
                            previewHeight = previewHeight,
                        )
                    }
                    if (previewScrollState.canScrollBackward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(20.dp)
                                .fillMaxHeight()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color(0x24191C20), Color.Transparent),
                                    ),
                                ),
                        )
                    }
                    if (previewScrollState.canScrollForward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(20.dp)
                                .fillMaxHeight()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color.Transparent, Color(0x24191C20)),
                                    ),
                                ),
                        )
                    }
                }
            }

            // Quiet caption / status feedback
            if (previewScrollState.maxValue > 0) {
                Text(
                    text = "左右滑動預覽完整圖表",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (busy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "正在產生 ${format.displayLabel}…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            savedFormat?.let { saved ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedRoundedSymbol(
                        icon = "check_circle",
                        size = 18.dp,
                        tint = ScoreTheme.semanticColors.positive,
                        contentDescription = null,
                    )
                    Text(
                        text = "已儲存 ${saved.displayLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScoreTheme.semanticColors.positive,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Pinned action row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(
                onClick = hapticClick(onShare),
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                OutlinedRoundedSymbol(
                    icon = "share",
                    size = 18.dp,
                    contentDescription = null,
                )
                Spacer(Modifier.width(6.dp))
                Text("分享")
            }
            Button(
                onClick = hapticClick(onSave),
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                OutlinedRoundedSymbol(
                    icon = "download",
                    size = 18.dp,
                    contentDescription = null,
                )
                Spacer(Modifier.width(6.dp))
                Text("儲存")
            }
        }
    }
}

@Composable
private fun TrendExportPreviewCanvas(
    document: TrendExportDocument,
    previewHeight: Dp,
) {
    val aspectRatio = document.width.toFloat() / document.height.coerceAtLeast(1)
    Canvas(
        modifier = Modifier
            .width(previewHeight * aspectRatio)
            .height(previewHeight)
            .semantics { contentDescription = "歷次走勢圖與逐場數值表預覽" },
    ) {
        val scale = size.height / document.height.coerceAtLeast(1)
        drawContext.canvas.nativeCanvas.withScale(scale, scale) {
            document.draw(this)
        }
    }
}

private fun previewMultiSemesterReports() = listOf(
    FakeData.reportFor("113_2", "113_2_E1"),
    FakeData.reportFor("113_2", "113_2_E2"),
    FakeData.reportFor("113_2", "113_2_E3"),
    FakeData.reportFor("114_1", "114_1_E1"),
    FakeData.reportFor("114_1", "114_1_E2"),
    FakeData.reportFor("114_1", "114_1_E4"),
)

@Preview(name = "Export sheet light", widthDp = 390, heightDp = 560)
@Preview(name = "Export sheet dark", widthDp = 390, heightDp = 560, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Export sheet small phone", widthDp = 320, heightDp = 560)
@Preview(name = "Export sheet large font", widthDp = 390, heightDp = 640, fontScale = 1.6f)
@Composable
private fun TrendExportSheetPreview() {
    val metric = TrendMetric.RAW_SCORE
    val chart = buildMultiMetricChartData(
        reports = previewMultiSemesterReports(),
        selectedSubjectKeys = setOf("國文", "英文", "數學", "數學A", "選修數學甲"),
        subjectColors = mapOf(
            "國文" to Color(0xFF36618E),
            "英文" to Color(0xFF00897B),
            "數學" to Color(0xFFE65100),
            "數學A" to Color(0xFFE65100),
            "選修數學甲" to Color(0xFFE65100),
        ),
        metric = metric,
        showClassAverageOverlay = false,
        primaryColor = Color(0xFF36618E),
    )
    val document = remember(chart, metric) { TrendExportDocument(chart, metric) }
    ScoreTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            TrendExportSheetContent(
                document = document,
                format = TrendExportFormat.PNG,
                busy = false,
                savedFormat = null,
                error = null,
                onSelectFormat = {},
                onShare = {},
                onSave = {},
            )
        }
    }
}

@Preview(name = "Export document multi-semester", widthDp = 960, heightDp = 600)
@Composable
private fun TrendExportDocumentMultiTermPreview() {
    val metric = TrendMetric.RAW_SCORE
    val chart = buildMultiMetricChartData(
        reports = previewMultiSemesterReports(),
        selectedSubjectKeys = setOf("國文", "英文", "數學", "數學A", "選修數學甲"),
        subjectColors = mapOf(
            "國文" to Color(0xFF36618E),
            "英文" to Color(0xFF00897B),
            "數學" to Color(0xFFE65100),
            "數學A" to Color(0xFFE65100),
            "選修數學甲" to Color(0xFFE65100),
        ),
        metric = metric,
        showClassAverageOverlay = false,
        primaryColor = Color(0xFF36618E),
    )
    val document = remember(chart, metric) { TrendExportDocument(chart, metric) }
    Box {
        TrendExportPreviewCanvas(document = document, previewHeight = 600.dp)
    }
}

@Preview(name = "Export document class average", widthDp = 820, heightDp = 520)
@Composable
private fun TrendExportDocumentClassAvgPreview() {
    val metric = TrendMetric.RAW_SCORE
    val chart = buildMultiMetricChartData(
        reports = FakeData.trendReports().map { it.second },
        selectedSubjectKeys = setOf("國文"),
        subjectColors = mapOf("國文" to Color(0xFF36618E)),
        metric = metric,
        showClassAverageOverlay = true,
        primaryColor = Color(0xFF36618E),
    )
    val document = remember(chart, metric) { TrendExportDocument(chart, metric) }
    Box {
        TrendExportPreviewCanvas(document = document, previewHeight = 520.dp)
    }
}

@Preview(name = "Export document percentile", widthDp = 960, heightDp = 600)
@Composable
private fun TrendExportDocumentPercentilePreview() {
    val metric = TrendMetric.CLASS_PERCENTILE
    val chart = buildMultiMetricChartData(
        reports = previewMultiSemesterReports(),
        selectedSubjectKeys = setOf("國文", "英文", "數學", "數學A", "選修數學甲"),
        subjectColors = mapOf(
            "國文" to Color(0xFF36618E),
            "英文" to Color(0xFF00897B),
            "數學" to Color(0xFFE65100),
            "數學A" to Color(0xFFE65100),
            "選修數學甲" to Color(0xFFE65100),
        ),
        metric = metric,
        showClassAverageOverlay = false,
        primaryColor = Color(0xFF36618E),
    )
    val document = remember(chart, metric) { TrendExportDocument(chart, metric) }
    Box {
        TrendExportPreviewCanvas(document = document, previewHeight = 600.dp)
    }
}
