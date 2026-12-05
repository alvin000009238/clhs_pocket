package com.clhs.score.shared.app

import com.clhs.score.data.ExamOption
import com.clhs.score.data.GradeReport
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.computeSeriesStdDev
import com.clhs.score.data.getSubjectBaseName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.hasValidScore
import com.clhs.score.data.mergeDuplicateSubjects
import com.clhs.score.data.parseYearTerm
import com.clhs.score.data.percentile
import com.clhs.score.data.shortenSubjectName
import com.clhs.score.data.standardFor
import com.clhs.score.data.subjectZScore
import com.clhs.score.shared.math.formatLocalizedFixed
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** Android's `TrendMetric`, in its chip order. */
enum class PocketTrendMetric(val label: String) {
    OVERALL_SUMMARY("加權平均"),
    RAW_SCORE("原始分"),
    CLASS_AVG_DIFF("班均差"),
    Z_SCORE("標準分數"),
    CLASS_PERCENTILE("班排%"),
    YEAR_PERCENTILE("校排%");

    val lowerIsBetter: Boolean get() = this == CLASS_PERCENTILE || this == YEAR_PERCENTILE
}

/** One point of the 分析 tab's 「本學期加權平均」 card. */
data class PocketTrendOverviewPoint(val examName: String, val averageText: String, val average: Double?, val classRank: Int?)

/** [examKeys] are the term's exams up to the chosen one, for loading their reports. */
data class PocketTrendOverview(val points: List<PocketTrendOverviewPoint>, val isLoading: Boolean, val examKeys: List<String>) {
    /** Android draws the line from two weighted averages; with fewer it says so. */
    val drawable: List<PocketTrendOverviewPoint> get() = points.filter { it.average != null }
    val description: String get() = drawable.joinToString("，") { "${it.examName} 平均 ${it.averageText}" }
}

data class PocketTrendFamily(val baseName: String, val memberKeys: List<String>) {
    val summaryLabel: String get() = if (memberKeys.size <= 1) memberKeys.firstOrNull() ?: baseName
        else "$baseName（${memberKeys.joinToString(" / ")}）"
}

data class PocketTrendExam(val termLabel: String, val examName: String)

data class PocketTrendChartPoint(
    val examIndex: Int,
    val value: Double,
    val valueText: String,
    val rawKey: String,
    val classAverage: Double?,
    val classRankLabel: String?,
)

/** [colorIndex] picks one of Android's 12 subject colours; -1 is the theme's primary colour. */
data class PocketTrendSeries(val id: String, val label: String, val colorIndex: Int, val points: List<PocketTrendChartPoint>) {
    /** Android dashes a line that skips an exam or joins two keys of one subject. */
    fun dashedAfter(position: Int): Boolean {
        val a = points.getOrNull(position) ?: return false
        val b = points.getOrNull(position + 1) ?: return false
        return b.examIndex - a.examIndex > 1 || a.rawKey != b.rawKey
    }
}

data class PocketTrendTick(val value: Double, val label: String)

data class PocketTrendLegendItem(val baseName: String, val label: String, val colorIndex: Int)

data class PocketTrendChart(
    val exams: List<PocketTrendExam>,
    val series: List<PocketTrendSeries>,
    val classAverageOverlay: List<PocketTrendChartPoint>,
    val minValue: Double,
    val maxValue: Double,
    val ticks: List<PocketTrendTick>,
    val invertY: Boolean,
    val referenceValue: Double?,
    val referenceLabel: String?,
    val description: String,
)

data class PocketTrendPointDetail(val title: String, val extras: String, val valueText: String, val colorIndex: Int)

data class PocketTrendSummary(
    val title: String,
    val deltaText: String?,
    /** 1 better, -1 worse, 0 unchanged, as Android colours 較前次. */
    val deltaSign: Int,
    val latestText: String,
    val averageText: String,
    val bestText: String,
    val deviationText: String,
)

data class PocketTrendExportRow(val label: String, val colorIndex: Int, val values: List<String>, val isDashed: Boolean)

data class PocketTrendExportTermSpan(val termLabel: String, val startIndex: Int, val endExclusive: Int)

/** Android's `TrendExportSpec` without the canvas measurements. */
data class PocketTrendExport(
    val title: String,
    val scopeSummary: String,
    val detailSummary: String,
    val rows: List<PocketTrendExportRow>,
    val termSpans: List<PocketTrendExportTermSpan>,
    val footnote: String,
    val pngFilename: String,
    val pdfFilename: String,
)

/**
 * Android's 歷次走勢圖 (`SubjectTrendStateOwner` + `SubjectTrendScreen`): every term starts
 * selected on the 加權平均 metric; a subject metric with nothing chosen picks the first three
 * families; opening from a subject switches to 原始分 with that subject's family.
 */
class PocketSubjectTrendState {
    private val source get() = PocketData.current
    private var initialized = false
    private var pendingBaseName: String? = null
    private var pendingDefault = false

    var selectedYearValues: Set<String> = emptySet(); private set
    var selectedSubjectKeys: Set<String> = emptySet(); private set
    var metric: PocketTrendMetric = PocketTrendMetric.OVERALL_SUMMARY; private set
    var showClassAverageOverlay: Boolean = true; private set
    var unavailableSubjectName: String? = null; private set

    private fun structure(): List<YearTermOption> = source.structure.filter { it.exams.isNotEmpty() }

    fun terms(): List<PocketChoice> = structure().map { PocketChoice(it.value, it.text, "${it.exams.size} 次考試") }

    fun open(subjectName: String?, sourceYearValue: String?) {
        val all = structure().map { it.value }.toSet()
        val cleaned = subjectName?.let { cleanSubjectName(it).substringBefore("-").trim() }
        if (cleaned.isNullOrEmpty()) {
            if (!initialized && all.isNotEmpty()) {
                initialized = true
                selectedYearValues = all
                selectedSubjectKeys = emptySet()
            }
            return
        }
        pendingBaseName = getSubjectBaseName(cleaned).ifBlank { cleaned }
        pendingDefault = false
        val sourceYear = sourceYearValue?.takeIf { it in all }
        selectedYearValues = when {
            !initialized -> all
            sourceYear != null -> selectedYearValues + sourceYear
            selectedYearValues.isEmpty() -> all
            else -> selectedYearValues
        }
        initialized = all.isNotEmpty()
        metric = PocketTrendMetric.RAW_SCORE
        selectedSubjectKeys = emptySet()
        unavailableSubjectName = null
    }

    /** Exam keys of the chosen terms, for loading their reports. */
    fun examKeys(): List<String> = requests().map { (term, exam) -> PocketExamKey.of(term.value, exam.value) }

    private fun requests(): List<Pair<YearTermOption, ExamOption>> = structure()
        .filter { it.value in selectedYearValues }
        .sortedBy { order(it.value) }
        .flatMap { term -> term.exams.map { term to it } }

    /** Android keeps a column for an exam that failed to load, once any report loaded. */
    private fun loaded(): List<Pair<PocketTrendExam, GradeReport?>> {
        val pairs = requests().map { (term, exam) ->
            val (year, half) = parseYearTerm(term.value, "", "")
            PocketTrendExam("$year-${if (half == "2") "下" else "上"}", exam.text) to
                source.report(term.value, exam.value)?.mergeDuplicateSubjects()
        }
        return if (pairs.any { it.second != null }) pairs else emptyList()
    }

    fun loadMessage(): String {
        val requested = requests().size
        val found = requests().count { (term, exam) -> source.report(term.value, exam.value) != null }
        return when {
            requested == 0 || found == requested -> ""
            found == 0 -> "載入折線圖資料失敗"
            else -> "部分資料無法載入"
        }
    }

    /** Called once the reports of [examKeys] are in: resolves a pending subject or default choice. */
    fun reportsLoaded() {
        val reports = loaded().mapNotNull { it.second }
        if (reports.isEmpty()) return
        if (pendingDefault) {
            pendingDefault = false
            selectedSubjectKeys = defaultSubjectKeys(reports)
        }
        val target = pendingBaseName ?: return
        pendingBaseName = null
        val families = families(reports)
        val matched = families.firstOrNull { it.baseName == target } ?: families.firstOrNull { target in it.memberKeys }
        selectedSubjectKeys = matched?.memberKeys.orEmpty().toSet()
        unavailableSubjectName = target.takeIf { matched == null }
    }

    fun setMetric(next: PocketTrendMetric) {
        val needsDefault = next != PocketTrendMetric.OVERALL_SUMMARY && selectedSubjectKeys.isEmpty() && pendingBaseName == null
        val reports = loaded().mapNotNull { it.second }
        pendingDefault = needsDefault && reports.isEmpty()
        if (needsDefault && reports.isNotEmpty()) selectedSubjectKeys = defaultSubjectKeys(reports)
        metric = next
        unavailableSubjectName = null
    }

    fun setShowClassAverage(show: Boolean) { showClassAverageOverlay = show }

    fun setYears(values: Set<String>) { selectedYearValues = values }

    fun toggleSubject(key: String) {
        pendingBaseName = null
        pendingDefault = false
        selectedSubjectKeys = if (key in selectedSubjectKeys) selectedSubjectKeys - key else selectedSubjectKeys + key
        unavailableSubjectName = null
    }

    fun toggleFamily(family: PocketTrendFamily) {
        pendingBaseName = null
        pendingDefault = false
        selectedSubjectKeys = if (family.memberKeys.all { it in selectedSubjectKeys }) {
            selectedSubjectKeys - family.memberKeys.toSet()
        } else {
            selectedSubjectKeys + family.memberKeys
        }
        unavailableSubjectName = null
    }

    fun families(): List<PocketTrendFamily> = families(loaded().mapNotNull { it.second })

    fun hasReports(): Boolean = loaded().isNotEmpty()

    /** Selected families with the colour of their first key, as Android's legend groups them. */
    fun legend(): List<PocketTrendLegendItem> {
        val colors = colorIndices()
        return selectedSubjectKeys.groupBy(::baseOf).map { (base, keys) ->
            PocketTrendLegendItem(base, keys.map(::shortenSubjectName).distinct().joinToString("/"), colors[keys.first()] ?: 0)
        }
    }

    private fun colorIndices(): Map<String, Int> {
        val byBase = mutableMapOf<String, Int>()
        return selectedSubjectKeys.toList().associateWith { byBase.getOrPut(baseOf(it)) { byBase.size % 12 } }
    }

    fun chart(): PocketTrendChart {
        val loaded = loaded()
        val reports = loaded.map { it.second }
        val exams = loaded.map { it.first }
        val series = mutableListOf<PocketTrendSeries>()
        var overlay = emptyList<PocketTrendChartPoint>()
        if (metric == PocketTrendMetric.OVERALL_SUMMARY) {
            val points = reports.mapIndexedNotNull { index, report ->
                val average = report?.trendAverage() ?: return@mapIndexedNotNull null
                val rank = report.examSummary?.classRank?.let { r ->
                    rankLabel(r, report.examSummary?.classCount, report.studentInfo.showClassRankCount)
                }
                PocketTrendChartPoint(index, average, format(average, metric), "加權平均", null, rank)
            }
            if (points.isNotEmpty()) series += PocketTrendSeries("overall_avg", "加權平均", -1, points)
        } else {
            val colors = colorIndices()
            seriesPoints(reports, metric, selectedSubjectKeys).forEach { (baseName, points) ->
                if (points.isNotEmpty()) series += PocketTrendSeries(baseName, baseName, colors[points.first().rawKey] ?: -1, points)
            }
            if (metric == PocketTrendMetric.RAW_SCORE && showClassAverageOverlay && series.size == 1) {
                overlay = series.first().points.mapNotNull { point ->
                    point.classAverage?.let { point.copy(value = it, valueText = format(it, metric)) }
                }
            }
        }
        val values = series.flatMap { line -> line.points.map { it.value } } + overlay.map { it.value }
        val (low, high, step, reference) = axis(values)
        val ticks = buildList {
            var current = low
            var guard = 0
            while (current <= high + 0.001 && guard++ < 20) { add(PocketTrendTick(current, tickLabel(current))); current += step }
        }
        val unit = when (metric) {
            PocketTrendMetric.RAW_SCORE, PocketTrendMetric.OVERALL_SUMMARY, PocketTrendMetric.CLASS_AVG_DIFF -> " 分"
            else -> ""
        }
        return PocketTrendChart(
            exams = exams,
            series = series,
            classAverageOverlay = overlay,
            minValue = low,
            maxValue = high,
            ticks = ticks,
            invertY = metric.lowerIsBetter,
            referenceValue = reference.first,
            referenceLabel = reference.second,
            description = buildString {
                append("${metric.label}，${exams.size} 次考試的成績趨勢。")
                append(series.joinToString("；") { line ->
                    line.label + "：" + line.points.joinToString("，") { "${exams[it.examIndex].examName} ${it.valueText}$unit" }
                })
            },
        )
    }

    private data class Axis(val low: Double, val high: Double, val step: Double, val reference: Pair<Double?, String?>)

    private fun axis(values: List<Double>): Axis = when (metric) {
        PocketTrendMetric.OVERALL_SUMMARY, PocketTrendMetric.RAW_SCORE -> {
            val lo = (floor(((values.minOrNull() ?: 60.0) - 8.0) / 10.0) * 10.0).coerceIn(0.0, 80.0)
            val hi = (ceil(((values.maxOrNull() ?: 90.0) + 6.0) / 10.0) * 10.0).coerceIn(lo + 20.0, 100.0)
            Axis(lo, hi, if (hi - lo > 50.0) 20.0 else 10.0, if (60.0 in lo..hi) 60.0 to "及格 60" else null to null)
        }
        PocketTrendMetric.CLASS_AVG_DIFF -> {
            val maxAbs = max(values.maxOfOrNull { abs(it) } ?: 10.0, 10.0)
            val bound = (ceil((maxAbs + 3.0) / 5.0) * 5.0).coerceAtLeast(10.0)
            Axis(-bound, bound, if (bound >= 25.0) 10.0 else 5.0, 0.0 to "班均 0")
        }
        PocketTrendMetric.Z_SCORE -> {
            val maxAbs = max(values.maxOfOrNull { abs(it) } ?: 1.5, 1.5)
            val step = ceil(maxAbs / 4.0).coerceAtLeast(1.0)
            val bound = ceil((maxAbs + 0.3) / step) * step
            Axis(-bound, bound, step, 0.0 to "班均 0")
        }
        PocketTrendMetric.CLASS_PERCENTILE, PocketTrendMetric.YEAR_PERCENTILE -> Axis(0.0, 100.0, 25.0, 50.0 to "前 50%")
    }

    private fun tickLabel(value: Double): String = when (metric) {
        PocketTrendMetric.OVERALL_SUMMARY, PocketTrendMetric.RAW_SCORE -> formatLocalizedFixed(value, 0)
        PocketTrendMetric.CLASS_AVG_DIFF, PocketTrendMetric.Z_SCORE ->
            (if (value > 0.05) "+" else "") + formatLocalizedFixed(value, 0)
        else -> "${value.toInt().coerceIn(0, 100)}%"
    }

    /** Android's `TrendPointDetailCard` for the tapped point. */
    fun pointDetail(seriesId: String, examIndex: Int): PocketTrendPointDetail? {
        val chart = chart()
        val exam = chart.exams.getOrNull(examIndex) ?: return null
        val line = chart.series.firstOrNull { it.id == seriesId } ?: return null
        val index = line.points.indexOfFirst { it.examIndex == examIndex }
        val point = line.points.getOrNull(index) ?: return null
        val extras = buildList {
            point.classAverage?.let { add("班均 ${formatLocalizedFixed(it, 1)}") }
            point.classRankLabel?.let { add("班排 $it") }
            line.points.getOrNull(index - 1)?.let { previous ->
                val delta = point.value - previous.value
                add("較前次 ${if (delta > 0.05) "+" else ""}${format(delta, metric, isDelta = true)}")
            }
        }
        return PocketTrendPointDetail("${exam.termLabel} ${exam.examName} · ${line.label}", extras.joinToString(" · "), point.valueText, line.colorIndex)
    }

    /** Android's 統計摘要. */
    fun summaries(): List<PocketTrendSummary> {
        val reports = loaded().map { it.second }
        if (reports.isEmpty()) return emptyList()
        if (metric == PocketTrendMetric.OVERALL_SUMMARY) {
            val averages = reports.mapNotNull { it?.trendAverage() }
            val percents = reports.mapNotNull { report ->
                percentile(report?.examSummary?.classRank, report?.examSummary?.classCount)?.topPercent?.toDouble()
            }
            return listOfNotNull(
                summary("加權平均", averages, lowerIsBetter = false, PocketTrendMetric.OVERALL_SUMMARY),
                summary("班級前 %", percents, lowerIsBetter = true, PocketTrendMetric.CLASS_PERCENTILE),
            )
        }
        return seriesPoints(reports, metric, selectedSubjectKeys).mapNotNull { (base, points) ->
            summary(base, points.map { it.value }, metric.lowerIsBetter, metric)
        }
    }

    private fun summary(label: String, values: List<Double>, lowerIsBetter: Boolean, shown: PocketTrendMetric): PocketTrendSummary? {
        if (values.isEmpty()) return null
        val delta = if (values.size >= 2) values.last() - values[values.lastIndex - 1] else null
        val semantic = delta?.let { if (lowerIsBetter) -it else it }
        return PocketTrendSummary(
            title = "$label（${values.size} 次）",
            deltaText = delta?.let { d ->
                val sign = if (d >= 0) "+" else ""
                "較前次 " + when (shown) {
                    PocketTrendMetric.CLASS_PERCENTILE, PocketTrendMetric.YEAR_PERCENTILE -> "$sign${formatLocalizedFixed(d, 0)} 個百分點"
                    PocketTrendMetric.Z_SCORE -> "$sign${formatLocalizedFixed(d, 2)}"
                    else -> "$sign${formatLocalizedFixed(d, 1)} 分"
                }
            },
            deltaSign = when { semantic == null -> 0; semantic > 0.05 -> 1; semantic < -0.05 -> -1; else -> 0 },
            latestText = format(values.last(), shown),
            averageText = format(values.sum() / values.size, shown),
            bestText = format(if (lowerIsBetter) values.min() else values.max(), shown),
            deviationText = computeSeriesStdDev(values)?.let { formatLocalizedFixed(it, 1) } ?: "--",
        )
    }

    /** Android's 匯出圖表 document: title, scope, one row per line and the 班級平均 overlay. */
    fun export(): PocketTrendExport {
        val chart = chart()
        val rows = chart.series.map { line ->
            PocketTrendExportRow(line.label, line.colorIndex, chart.exams.indices.map { i -> line.points.firstOrNull { it.examIndex == i }?.valueText ?: "—" }, false)
        } + listOfNotNull(chart.classAverageOverlay.takeIf { it.isNotEmpty() }?.let { overlay ->
            PocketTrendExportRow("班級平均", -2, chart.exams.indices.map { i -> overlay.firstOrNull { it.examIndex == i }?.valueText ?: "—" }, true)
        })
        val spans = buildList {
            var start = 0
            while (start < chart.exams.size) {
                var end = start + 1
                while (end < chart.exams.size && chart.exams[end].termLabel == chart.exams[start].termLabel) end++
                add(PocketTrendExportTermSpan(chart.exams[start].termLabel, start, end))
                start = end
            }
        }
        val terms = spans.map { it.termLabel }.filter { it.isNotBlank() }.distinct()
        val scope = when (terms.size) { 0 -> ""; 1 -> terms.first(); else -> "${terms.first()}～${terms.last()}" }
        val dashed = chart.series.any { line -> line.points.indices.any(line::dashedAfter) }
        val safe = metric.label.replace("/", "-").replace("%", "百分比").replace(Regex("[\\\\:*?\"<>|\\s]+"), "")
        return PocketTrendExport(
            title = "${metric.label}走勢圖",
            scopeSummary = listOf(scope, "${chart.exams.size} 場考試").filter { it.isNotBlank() }.joinToString(" · "),
            detailSummary = when {
                metric == PocketTrendMetric.OVERALL_SUMMARY -> "全科加權平均"
                chart.classAverageOverlay.isNotEmpty() -> "${chart.series.size} 個科目 · 含班級平均"
                else -> "${chart.series.size} 個科目"
            },
            rows = rows,
            termSpans = spans,
            footnote = "— 表示該場無此指標資料" + if (dashed) " · 虛線表示跨考次或缺值連線" else "",
            pngFilename = "歷次走勢圖-$safe.png",
            pdfFilename = "歷次走勢圖-$safe.pdf",
        )
    }

    /** Android shows the chart once a line has two points (加權平均: two published averages). */
    fun hasDrawableSeries(): Boolean = if (metric == PocketTrendMetric.OVERALL_SUMMARY) {
        loaded().count { it.second?.trendAverage() != null } >= 2
    } else {
        seriesPoints(loaded().map { it.second }, metric, selectedSubjectKeys).values.any { it.size >= 2 }
    }

    /** Android's empty-chart title, or null when the chart can be drawn. */
    fun emptyTitle(): String? {
        val noYears = selectedYearValues.isEmpty()
        val noSubjects = metric != PocketTrendMetric.OVERALL_SUMMARY && selectedSubjectKeys.isEmpty()
        return when {
            noYears -> "尚未選擇學期"
            noSubjects -> unavailableSubjectName?.let { "目前學期沒有${it}的紀錄" } ?: "尚未選擇科目"
            !hasReports() -> "尚無可繪製資料"
            !hasDrawableSeries() -> "至少需 2 次考試紀錄"
            else -> null
        }
    }

    fun yearSummary(): String = when (val count = selectedYearValues.size) {
        0 -> "未選擇"
        structure().size -> "全部（$count 學期）"
        else -> "已選 $count 學期"
    }

    fun format(value: Double, shown: PocketTrendMetric = metric, isDelta: Boolean = false): String = when (shown) {
        PocketTrendMetric.OVERALL_SUMMARY, PocketTrendMetric.RAW_SCORE -> formatLocalizedFixed(value, 1)
        PocketTrendMetric.CLASS_AVG_DIFF -> (if (!isDelta && value > 0.05) "+" else "") + formatLocalizedFixed(value, 1)
        PocketTrendMetric.Z_SCORE -> (if (!isDelta && value > 0.05) "+" else "") + formatLocalizedFixed(value, 2)
        PocketTrendMetric.CLASS_PERCENTILE, PocketTrendMetric.YEAR_PERCENTILE ->
            if (isDelta) "${formatLocalizedFixed(value, 0)} 個百分點" else "前 ${formatLocalizedFixed(abs(value), 0)}%"
    }

    companion object {
        private fun order(value: String): Int = parseYearTerm(value, "0", "0").let { (year, term) ->
            (year.toIntOrNull() ?: 0) * 10 + (term.toIntOrNull() ?: 0)
        }

        private fun keyOf(subjectName: String) = cleanSubjectName(subjectName).substringBefore("-").trim()

        private fun baseOf(key: String) = getSubjectBaseName(key).ifBlank { key }

        private fun GradeReport.trendAverage(): Double? = examSummary?.averageScoreDisplay?.toDoubleOrNull()

        private fun rankLabel(rank: Double, count: Int?, showCount: Boolean): String {
            val text = floor(rank).toInt().toString()
            return if (showCount && count != null && count > 0) "$text/$count" else text
        }

        private fun families(reports: List<GradeReport>): List<PocketTrendFamily> {
            val keys = linkedSetOf<String>()
            reports.forEach { report -> report.subjects.forEach { keyOf(it.subjectName).takeIf(String::isNotEmpty)?.let(keys::add) } }
            return keys.groupBy(::baseOf).map { (base, members) -> PocketTrendFamily(base, members) }
        }

        private fun defaultSubjectKeys(reports: List<GradeReport>): Set<String> =
            families(reports).take(3).flatMap { it.memberKeys }.toSet()

        private fun seriesPoints(
            reports: List<GradeReport?>,
            metric: PocketTrendMetric,
            keys: Set<String>,
        ): Map<String, List<PocketTrendChartPoint>> = keys.groupBy(::baseOf).mapValues { (_, members) ->
            reports.mapIndexedNotNull { examIndex, report ->
                report ?: return@mapIndexedNotNull null
                report.subjects.withIndex().firstNotNullOfOrNull { (index, subject) ->
                    if (keyOf(subject.subjectName) !in members) return@firstNotNullOfOrNull null
                    val value = when (metric) {
                        PocketTrendMetric.RAW_SCORE -> subject.takeIf { it.hasValidScore() }?.scoreValue
                        PocketTrendMetric.CLASS_AVG_DIFF -> subject.takeIf { it.hasValidScore() && it.hasValidClassAverage() }?.diffValue
                        PocketTrendMetric.Z_SCORE -> subjectZScore(subject, report.standardFor(subject, index))
                        PocketTrendMetric.CLASS_PERCENTILE -> percentile(subject.classRank?.toDouble(), subject.classRankCount)?.topPercent?.toDouble()
                        PocketTrendMetric.YEAR_PERCENTILE -> percentile(subject.yearRank?.toDouble(), subject.yearRankCount)?.topPercent?.toDouble()
                        PocketTrendMetric.OVERALL_SUMMARY -> null
                    }?.takeIf { it.isFinite() } ?: return@firstNotNullOfOrNull null
                    PocketTrendChartPoint(
                        examIndex = examIndex,
                        value = value,
                        valueText = PocketSubjectTrendState().format(value, metric),
                        rawKey = keyOf(subject.subjectName),
                        classAverage = subject.takeIf { it.hasValidClassAverage() }?.classAverageValue,
                        classRankLabel = subject.classRank?.let { rankLabel(it.toDouble(), subject.classRankCount, true) },
                    )
                }
            }
        }

        /** The 分析 tab's 「本學期加權平均」: the term's exams up to [examKey], oldest first. */
        fun overview(examKey: String): PocketTrendOverview {
            val source = PocketData.current
            val (term, chosen) = source.locateExam(examKey) ?: return PocketTrendOverview(emptyList(), false, emptyList())
            val exams = term.exams.indexOfFirst { it.value == chosen.value }.takeIf { it >= 0 }
                ?.let { term.exams.take(it + 1) } ?: term.exams
            var missing = false
            val points = exams.mapNotNull { exam ->
                val report = source.report(term.value, exam.value)
                if (report == null) missing = true
                val average = report?.trendAverage()?.takeIf { it.isFinite() }
                val rank = report?.examSummary?.classRank?.let { floor(it).toInt() }
                PocketTrendOverviewPoint(exam.text, average?.let { formatLocalizedFixed(it, 1) } ?: "--", average, rank)
                    .takeIf { average != null || rank != null }
            }
            return PocketTrendOverview(points, missing, exams.map { PocketExamKey.of(term.value, it.value) })
        }
    }
}
