@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.clhs.score.data.ExamDifficultySummary
import com.clhs.score.data.SimulatorCredits
import com.clhs.score.data.GradeAnalysis
import com.clhs.score.data.GradeSummaryDisplay
import com.clhs.score.data.GradeTrend
import com.clhs.score.data.GradeTrendPoint
import com.clhs.score.data.ImprovementImpactItem
import com.clhs.score.data.SubjectAnalysis
import com.clhs.score.data.SubjectStrengthMetric
import com.clhs.score.data.buildExamDifficultySummary
import com.clhs.score.data.buildImprovementImpacts
import com.clhs.score.data.buildSubjectStrengthMetrics
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.shortenSubjectName
import com.clhs.score.ui.theme.PocketMotion
import com.clhs.score.ui.theme.ScoreTheme
import kotlin.math.abs
import kotlin.math.max

@Composable
internal fun GradesAnalysisTab(
    analysis: GradeAnalysis,
    summaryDisplay: GradeSummaryDisplay,
    appliedCredits: Map<String, Int>,
    canOpenComparison: Boolean,
    isLoadingTrend: Boolean,
    trendError: String?,
    trend: GradeTrend?,
    onSelectSubject: (SubjectAnalysis) -> Unit,
    onOpenScoreSimulator: (String?, Int?) -> Unit,
    onOpenSubjectTrend: () -> Unit,
    onOpenExamComparison: () -> Unit,
    onOpenCreditSettings: () -> Unit,
) {
    val strengthMetrics = remember(analysis) { buildSubjectStrengthMetrics(analysis) }
    val difficultySummary = remember(analysis) { buildExamDifficultySummary(analysis) }
    val improvementImpacts = remember(analysis, appliedCredits) {
        buildImprovementImpacts(analysis, appliedCredits, limit = 3)
    }

    val trendAndTools: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TrendOverviewCard(isLoadingTrend, trendError, trend, onOpenSubjectTrend)
            AnalysisToolsGroup(canOpenComparison, { onOpenScoreSimulator(null, null) }, onOpenExamComparison)
        }
    }
    val examAnalysis: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            if (strengthMetrics.isNotEmpty()) {
                SubjectStrengthDiagnosisCard(strengthMetrics, onSelectSubject)
            }
            ImprovementImpactCard(
                impacts = improvementImpacts,
                hasCompleteScores = analysis.subjects.isNotEmpty() &&
                    analysis.subjects.all { SimulatorCredits.subjectScore(it.subject) != null },
                hasValidCredits = appliedCredits.isNotEmpty(),
                needsCreditAttention = summaryDisplay.needsCreditAttention,
                onOpenSimulatorForSubject = onOpenScoreSimulator,
                onOpenCreditSettings = onOpenCreditSettings,
            )
            if (difficultySummary != null) {
                ExamDifficultySection(difficultySummary)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp * LocalDensity.current.fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Box(Modifier.weight(1f)) { trendAndTools() }
                Box(Modifier.weight(1f)) { examAnalysis() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                trendAndTools()
                examAnalysis()
            }
        }
    }
}

@Composable
private fun TrendOverviewCard(
    isLoadingTrend: Boolean,
    trendError: String?,
    trend: GradeTrend?,
    onOpenTrend: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) 12.dp else 28.dp,
        animationSpec = PocketMotion.selection(),
        label = "Trend card corner",
    )
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = hapticClick(onOpenTrend),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = corner, topEnd = corner, bottomEnd = 12.dp, bottomStart = corner),
        interactionSource = interactions,
        colors = CardDefaults.cardColors(containerColor = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "本學期加權平均",
                    modifier = Modifier.padding(end = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "歷次走勢",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onTertiaryContainer,
                    )
                    OutlinedRoundedSymbol(
                        icon = "keyboard_arrow_right",
                        size = 18.dp,
                        tint = colors.onTertiaryContainer,
                        contentDescription = null,
                    )
                }
            }

            val exams = trend?.publishedPoints.orEmpty()
            val points = exams.filter { it.weightedAverage != null }
            when {
                isLoadingTrend -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .background(colors.onTertiaryContainer.copy(alpha = 0.10f), MaterialTheme.shapes.medium),
                    )
                    Text(
                        text = "正在載入歷次趨勢…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onTertiaryContainer,
                    )
                }

                exams.isNotEmpty() -> {
                    val lineColor = colors.onTertiaryContainer
                    val dotInner = colors.tertiaryContainer
                    val gridColor = colors.onTertiaryContainer.copy(alpha = 0.22f)
                    val summaryDescription = remember(points) {
                        points.joinToString("，") {
                            "${it.examName} 平均 ${"%.1f".format(it.weightedAverage)}"
                        }
                    }

                    val density = LocalDensity.current
                    val dashEffect = remember(density) {
                        val dashPx = with(density) { 4.dp.toPx() }
                        PathEffect.dashPathEffect(floatArrayOf(dashPx, dashPx))
                    }
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackPoints = maxWidth < 280.dp * density.fontScale ||
                            maxWidth < (exams.size * 94).dp * density.fontScale
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (points.size >= 2) Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(76.dp)
                                    .semantics { contentDescription = "本學期加權平均折線圖：$summaryDescription" },
                            ) {
                                var minValue = Double.POSITIVE_INFINITY
                                var maxValue = Double.NEGATIVE_INFINITY
                                for (pt in points) {
                                    val v = pt.weightedAverage ?: continue
                                    if (v < minValue) minValue = v
                                    if (v > maxValue) maxValue = v
                                }
                                val minVal = (minValue - 4.0).coerceAtLeast(0.0)
                                val maxVal = (maxValue + 4.0).coerceAtMost(100.0)
                                val range = (maxVal - minVal).coerceAtLeast(1.0)
                                val padX = if (stackPoints) 16.dp.toPx() else size.width / (2 * exams.size)
                                val padY = 12.dp.toPx()
                                val plotW = (size.width - padX * 2).coerceAtLeast(1f)
                                val plotH = (size.height - padY * 2).coerceAtLeast(1f)
                                val stepX = plotW / (exams.size - 1)

                                // Subtle horizontal baseline
                                drawLine(
                                    color = gridColor,
                                    start = Offset(padX, size.height - padY),
                                    end = Offset(size.width - padX, size.height - padY),
                                    strokeWidth = 1.dp.toPx(),
                                )

                                var prevIndex = -1
                                var prevPos = Offset.Zero
                                var lastPosIndex = -1
                                for (idx in exams.indices) {
                                    if (exams[idx].weightedAverage != null) lastPosIndex = idx
                                }
                                for (idx in exams.indices) {
                                    val value = exams[idx].weightedAverage ?: continue
                                    val x = padX + stepX * idx
                                    val frac = ((value - minVal) / range).toFloat().coerceIn(0f, 1f)
                                    val y = padY + plotH * (1f - frac)
                                    val pos = Offset(x, y)
                                    if (prevIndex >= 0) {
                                        drawLine(
                                            color = lineColor,
                                            start = prevPos,
                                            end = pos,
                                            strokeWidth = 3.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            pathEffect = if (idx - prevIndex > 1) dashEffect else null,
                                        )
                                    }
                                    prevIndex = idx
                                    prevPos = pos
                                }
                                for (idx in exams.indices) {
                                    val value = exams[idx].weightedAverage ?: continue
                                    val x = padX + stepX * idx
                                    val frac = ((value - minVal) / range).toFloat().coerceIn(0f, 1f)
                                    val y = padY + plotH * (1f - frac)
                                    val pos = Offset(x, y)
                                    val isLatest = idx == lastPosIndex
                                    drawCircle(
                                        color = lineColor,
                                        radius = if (isLatest) 5.5.dp.toPx() else 4.dp.toPx(),
                                        center = pos,
                                    )
                                    drawCircle(
                                        color = dotInner,
                                        radius = if (isLatest) 2.5.dp.toPx() else 1.8.dp.toPx(),
                                        center = pos,
                                    )
                                }
                            }
                            if (stackPoints) {
                                val textMeasurer = rememberTextMeasurer()
                                val scoreStyle = MaterialTheme.typography.titleSmall.copy(
                                    fontFeatureSettings = "tnum",
                                    fontWeight = FontWeight.Bold,
                                )
                                val rankStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                                val scoreWidth = with(density) {
                                    exams.maxOf { textMeasurer.measure(trendExamScore(it), style = scoreStyle).size.width }.toDp()
                                }
                                val rankWidth = with(density) {
                                    exams.mapNotNull { it.classRank }.maxOfOrNull {
                                        textMeasurer.measure("班排 $it", style = rankStyle).size.width
                                    }?.toDp() ?: 0.dp
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    exams.forEachIndexed { idx, pt ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = pt.examName,
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onTertiaryContainer,
                                            )
                                            TrendExamValues(
                                                pt,
                                                isLatest = idx == exams.lastIndex,
                                                scoreWidth = scoreWidth,
                                                rankWidth = rankWidth,
                                            )
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    exams.forEachIndexed { idx, pt ->
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            TrendExamValues(pt, isLatest = idx == exams.lastIndex)
                                            Text(
                                                text = pt.examName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onTertiaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                trendError == null -> Text(
                    text = "需至少 2 次段考的加權平均",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onTertiaryContainer,
                )
            }
            if (!isLoadingTrend) {
                trendError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onTertiaryContainer)
                }
            }

        }
    }
}

private fun trendExamScore(point: GradeTrendPoint): String =
    point.weightedAverage?.let { "%.1f".format(it) } ?: "--"

@Composable
private fun TrendExamValues(
    point: GradeTrendPoint,
    isLatest: Boolean,
    scoreWidth: Dp? = null,
    rankWidth: Dp? = null,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = trendExamScore(point),
            modifier = if (scoreWidth != null) Modifier.width(scoreWidth) else Modifier,
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = if (isLatest) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
        point.classRank?.let { rank ->
            Text(
                text = "班排 $rank",
                modifier = if (rankWidth != null) Modifier.width(rankWidth) else Modifier,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        } ?: rankWidth?.takeIf { it > 0.dp }?.let { Spacer(Modifier.width(it)) }
    }
}

@Composable
private fun SubjectStrengthDiagnosisCard(
    metrics: List<SubjectStrengthMetric>,
    onSelectSubject: (SubjectAnalysis) -> Unit,
) {
    val density = LocalDensity.current
    val usesZScore = metrics.firstOrNull()?.usesZScore == true
    val maxAbs = remember(metrics) {
        max(
            metrics.maxOfOrNull { abs(it.value) } ?: 1.0,
            if (usesZScore) 1.5 else 10.0,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AnalysisSectionTitle("各科相對表現")
        Text(
            text = if (usesZScore) "各科的標準分數，數值以班級標準差為單位。" else "＋高於班均，－低於班均。數值是相差的分數。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactBarLayout = maxWidth < 290.dp * density.fontScale
            Column(verticalArrangement = Arrangement.spacedBy(if (compactBarLayout) 8.dp else 6.dp)) {
                metrics.forEach { item ->
                    val frac = (abs(item.value) / maxAbs).toFloat().coerceIn(0f, 1f)
                    val isPositive = item.value >= 0.0
                    val barColor = when {
                        item.value > (if (usesZScore) 0.1 else 0.5) -> MaterialTheme.colorScheme.primary
                        item.value < (if (usesZScore) -0.1 else -0.5) -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> ScoreTheme.semanticColors.neutral
                    }
                    val valueText = if (usesZScore) {
                        "${if (item.value >= 0) "+" else ""}${"%.2f".format(item.value)}"
                    } else {
                        "${if (item.value >= 0) "+" else ""}${"%.1f".format(item.value)}"
                    }
                    val divergingBar: @Composable (Modifier) -> Unit = { barMod ->
                        Row(
                            modifier = barMod.height(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                if (!isPositive) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(frac)
                                            .height(10.dp)
                                            .background(barColor, RoundedCornerShape(topStart = 99.dp, bottomStart = 99.dp)),
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .width(1.5.dp)
                                    .height(16.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (isPositive) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(frac)
                                            .height(10.dp)
                                            .background(barColor, RoundedCornerShape(topEnd = 99.dp, bottomEnd = 99.dp)),
                                    )
                                }
                            }
                        }
                    }

                    if (compactBarLayout) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable(onClick = hapticClick { onSelectSubject(item.analysis) })
                                .heightIn(min = 48.dp)
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = shortenSubjectName(item.subject.subjectName),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = valueText,
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    color = barColor,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            divergingBar(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable(onClick = hapticClick { onSelectSubject(item.analysis) })
                                .heightIn(min = 48.dp)
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = shortenSubjectName(item.subject.subjectName),
                                modifier = Modifier.width(96.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            divergingBar(Modifier.weight(1f))
                            Text(
                                text = valueText,
                                modifier = Modifier.widthIn(min = 52.dp),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = barColor,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExamDifficultySection(summary: ExamDifficultySummary) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AnalysisSectionTitle("突出指標")
        summary.hardestSubject?.let {
            DifficultyCard("班均最低", it.subjectName, "%.1f 分".format(it.classAverageValue))
        }
        val spreadSubject = summary.highestSpreadSubject
        val spread = summary.highestSpread
        if (spreadSubject != null && spread != null) {
            DifficultyCard("標準差最大", spreadSubject.subjectName, "%.1f 分".format(spread))
        }
        summary.easiestSubject?.let {
            DifficultyCard("班均最高", it.subjectName, "%.1f 分".format(it.classAverageValue))
        }
    }
}

@Composable
private fun DifficultyCard(label: String, subject: String, value: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.tertiaryContainer,
        contentColor = colors.onTertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.bodySmall)
                Text(cleanSubjectName(subject), style = MaterialTheme.typography.titleSmall)
            }
            Text(value, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        }
    }
}

@Composable
internal fun ImprovementImpactCard(
    impacts: List<ImprovementImpactItem>,
    hasValidCredits: Boolean,
    needsCreditAttention: Boolean,
    onOpenSimulatorForSubject: (String, Int) -> Unit,
    onOpenCreditSettings: () -> Unit,
    hasCompleteScores: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            AnalysisSectionTitle("單科提分試算")
            if (needsCreditAttention) {
                TextButton(onClick = hapticClick(onOpenCreditSettings), shapes = ButtonDefaults.shapes()) {
                    Text("確認學分")
                }
            }
        }
        when {
            !hasValidCredits -> Text(
                "尚未載入有效學分設定",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            impacts.isEmpty() -> Text(
                if (hasCompleteScores) "目前沒有提分項目" else "成績不完整，暫無法試算加權平均",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                impacts.forEachIndexed { index, item ->
                    val subjectName = cleanSubjectName(item.subject.subjectName)
                    SegmentedListItem(
                        onClick = hapticClick { onOpenSimulatorForSubject(subjectName, item.simulatedScore) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shapes = ListItemDefaults.segmentedShapes(index = index, count = impacts.size),
                        colors = ListItemDefaults.segmentedColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        trailingContent = {
                            OutlinedRoundedSymbol("keyboard_arrow_right", size = 18.dp, contentDescription = null)
                        },
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(item.subject.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${item.targetLabel} · 還差 ${"%.1f".format(item.gapToTarget)} 分",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "達標後加權平均",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Text(
                                    text = "%.2f（+%.2f）".format(item.projectedAverage, item.potentialAverageGain),
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalysisToolsGroup(
    canOpenComparison: Boolean,
    onOpenScoreSimulator: () -> Unit,
    onOpenExamComparison: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        AnalysisToolRow("成績模擬器", "calculate", index = 0, enabled = true, onClick = onOpenScoreSimulator)
        AnalysisToolRow("兩次段考對比", "compare_arrows", index = 1, enabled = canOpenComparison, onClick = onOpenExamComparison)
    }
}

@Composable
private fun AnalysisToolRow(title: String, icon: String, index: Int, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.onSecondaryContainer else colors.onSurfaceVariant.copy(alpha = 0.38f)
    SegmentedListItem(
        onClick = hapticClick(onClick),
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shapes = ListItemDefaults.segmentedShapes(index = index, count = 2),
        colors = ListItemDefaults.segmentedColors(
            containerColor = colors.secondaryContainer,
            contentColor = colors.onSecondaryContainer,
            disabledContainerColor = colors.surfaceContainerLow,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        leadingContent = { OutlinedRoundedSymbol(icon, size = 20.dp, tint = tint, contentDescription = null) },
        trailingContent = { OutlinedRoundedSymbol("keyboard_arrow_right", size = 18.dp, tint = tint, contentDescription = null) },
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun AnalysisSectionTitle(title: String) {
    Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}
