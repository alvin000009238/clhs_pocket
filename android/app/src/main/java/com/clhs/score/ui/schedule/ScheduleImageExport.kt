package com.clhs.score.ui.schedule

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import com.clhs.score.data.PERIOD_TIMES
import com.clhs.score.data.ScheduleChangeType
import com.clhs.score.data.ScheduleReport
import com.clhs.score.data.ScheduleScope
import com.clhs.score.data.applySubjectOverrides
import com.clhs.score.data.getSubjectColors
import kotlin.math.roundToInt
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal suspend fun saveScheduleImage(resolver: ContentResolver, filename: String,
    capture: suspend () -> Bitmap): Result<String> {
    var bitmap: Bitmap? = null
    return try {
        withContext(Dispatchers.Main) { bitmap = capture() }
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Schedules")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("無法建立圖片檔")
            try {
                val output = resolver.openOutputStream(uri) ?: throw IOException("無法開啟圖片檔")
                output.use {
                    if (!requireNotNull(bitmap).compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("圖片壓縮失敗")
                }
                currentCoroutineContext().ensureActive()
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (resolver.update(uri, values, null, null) != 1) throw IOException("無法發布圖片檔")
            } catch (error: Exception) {
                runCatching { resolver.delete(uri, null, null) }.exceptionOrNull()?.let(error::addSuppressed)
                throw error
            }
        }
        Result.success(filename)
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        Result.failure(error)
    } finally {
        bitmap?.recycle()
    }
}

/** Theme colors for the drawn schedule image, as ARGB ints. */
internal data class ScheduleImagePalette(
    val background: Int,
    val panel: Int,
    val card: Int,
    val changed: Int,
    val onChanged: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val dark: Boolean,
)

/**
 * Draws the full week grid off screen, independent of scroll position, window size, fold posture
 * or font scale, using the same rounded panel and course cards as the week view.
 */
internal fun renderScheduleImage(report: ScheduleReport, palette: ScheduleImagePalette, scale: Float = 3f): Bitmap {
    fun dp(value: Float) = value * scale
    val items = report.items.applySubjectOverrides(report.subjectOverrides)
    val changes = report.changes.orEmpty().applySubjectOverrides(report.subjectOverrides)
    val periods = scheduleGridPeriods(items, changes)
    val days = (1..5).toList() + (6..7).filter { day -> items.any { it.dayOfWeek == day } || changes.any { it.dayOfWeek == day } }
    val cellsByDay = days.associateWith { day -> scheduleGridCells(items, changes, day, periods) }
    val subjectColors = getSubjectColors(items.map { it.subjectName } + changes.mapNotNull { it.weekItem?.subjectName }, palette.dark)

    val margin = dp(24f); val panelPadding = dp(6f); val gap = dp(4f); val lunchGap = dp(10f)
    val timeWidth = dp(52f); val dayWidth = dp(112f); val headerHeight = dp(44f); val rowHeight = dp(76f)
    val titleHeight = dp(64f); val panelRadius = dp(18f); val cellRadius = dp(12f)
    fun gapAfter(period: Int) = if (period == 4) lunchGap else gap
    val rowsHeight = rowHeight * periods.size + periods.dropLast(1).sumOf { gapAfter(it).toDouble() }.toFloat()
    val panelWidth = panelPadding * 2 + timeWidth + (gap + dayWidth) * days.size
    val panelHeight = panelPadding * 2 + headerHeight + gap + rowsHeight
    val width = (margin * 2 + panelWidth).roundToInt()
    val height = (margin * 2 + titleHeight + panelHeight).roundToInt()

    val bitmap = createBitmap(width, height)
    val canvas = Canvas(bitmap)
    canvas.drawColor(palette.background)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fun text(size: Float, color: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(size); this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    fun drawCentered(value: String, paint: TextPaint, centerX: Float, centerY: Float) {
        val bounds = paint.fontMetrics
        canvas.drawText(value, centerX - paint.measureText(value) / 2, centerY - (bounds.ascent + bounds.descent) / 2, paint)
    }
    fun layout(value: String, paint: TextPaint, width: Float, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(value, 0, value.length, paint, width.roundToInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END).build()

    val title = if (report.scope == ScheduleScope.SEMESTER) "學期課表"
        else "週課表 ${scheduleReportDateLabel(report)}" + report.weekNo?.takeIf { it.isNotBlank() }?.let { " · 第 $it 週" }.orEmpty()
    val titlePaint = text(20f, palette.onSurface, bold = true)
    canvas.drawText(title, margin + dp(4f), margin + dp(26f) - titlePaint.fontMetrics.ascent / 2, titlePaint)
    val subtitlePaint = text(13f, palette.onSurfaceVariant)
    canvas.drawText("${report.classNo} 班", margin + dp(4f), margin + dp(52f), subtitlePaint)

    val panelLeft = margin; val panelTop = margin + titleHeight
    fill.color = palette.panel
    canvas.drawRoundRect(RectF(panelLeft, panelTop, panelLeft + panelWidth, panelTop + panelHeight), panelRadius, panelRadius, fill)
    val contentLeft = panelLeft + panelPadding; val headerTop = panelTop + panelPadding
    fun dayLeft(index: Int) = contentLeft + timeWidth + gap + (dayWidth + gap) * index

    val labelPaint = text(14f, palette.onSurface, bold = true)
    val datePaint = text(11f, palette.onSurfaceVariant)
    drawCentered("節次", text(11f, palette.onSurfaceVariant), contentLeft + timeWidth / 2, headerTop + headerHeight / 2)
    days.forEachIndexed { index, day ->
        val centerX = dayLeft(index) + dayWidth / 2
        val date = scheduleDayDate(report, day)
        if (date == null) drawCentered(dayName(day), labelPaint, centerX, headerTop + headerHeight / 2)
        else {
            drawCentered(dayName(day), labelPaint, centerX, headerTop + headerHeight / 2 - dp(8f))
            drawCentered("${date.monthValue}/${date.dayOfMonth}", datePaint, centerX, headerTop + headerHeight / 2 + dp(10f))
        }
    }

    val rowsTop = headerTop + headerHeight + gap
    val periodTops = mutableMapOf<Int, Float>()
    periods.foldIndexed(rowsTop) { index, top, period ->
        periodTops[period] = top
        top + rowHeight + if (index < periods.lastIndex) gapAfter(period) else 0f
    }
    val periodPaint = text(15f, palette.onSurfaceVariant, bold = true)
    val timePaint = text(10f, palette.onSurfaceVariant)
    periods.forEach { period ->
        val centerY = periodTops.getValue(period) + rowHeight / 2
        val time = PERIOD_TIMES.getOrNull(period - 1)
        drawCentered(period.toString(), periodPaint, contentLeft + timeWidth / 2, centerY - if (time != null) dp(12f) else 0f)
        if (time != null) {
            drawCentered(time.start, timePaint, contentLeft + timeWidth / 2, centerY + dp(6f))
            drawCentered(time.end, timePaint, contentLeft + timeWidth / 2, centerY + dp(19f))
        }
    }

    days.forEachIndexed { index, day ->
        val left = dayLeft(index)
        cellsByDay.getValue(day).forEach { cell ->
            val item = cell.item ?: cell.change?.semesterItem ?: return@forEach
            val top = periodTops.getValue(cell.period)
            val last = cell.period + cell.periodCount - 1
            val bottom = periodTops.getValue(last) + rowHeight
            fill.color = if (cell.change != null) palette.changed else palette.card
            canvas.drawRoundRect(RectF(left, top, left + dayWidth, bottom), cellRadius, cellRadius, fill)
            val contentColor = if (cell.change != null) palette.onChanged else palette.onSurface
            val subject = layout(item.subjectName, text(14f, contentColor, bold = true).apply {
                isStrikeThruText = cell.change?.type == ScheduleChangeType.REMOVED
            }, dayWidth - dp(12f), if (cell.periodCount > 1) 4 else 2)
            val room = item.classroom.takeIf(::hasScheduleDetail)?.let {
                layout(it, text(11f, ColorUtils.setAlphaComponent(contentColor, 0xA6)), dayWidth - dp(12f), 1)
            }
            val markerHeight = dp(3f); val spacing = dp(4f)
            val blockHeight = markerHeight + spacing + subject.height + (room?.let { spacing + it.height } ?: 0f)
            var y = top + (bottom - top - blockHeight) / 2
            fill.color = (subjectColors[item.subjectName] ?: 0L).toInt()
            canvas.drawRoundRect(RectF(left + dayWidth / 2 - dp(9f), y, left + dayWidth / 2 + dp(9f), y + markerHeight), dp(2f), dp(2f), fill)
            y += markerHeight + spacing
            canvas.withTranslation(left + dp(6f), y) { subject.draw(this) }
            if (room != null) {
                y += subject.height + spacing
                canvas.withTranslation(left + dp(6f), y) { room.draw(this) }
            }
        }
    }
    return bitmap
}

internal suspend fun saveScheduleImageToGallery(context: Context, report: ScheduleReport, palette: ScheduleImagePalette): Result<String> =
    saveScheduleImage(context.contentResolver,
        "Schedule_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.png") {
        renderScheduleImage(report, palette)
    }
