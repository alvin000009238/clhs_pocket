@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clhs.score.data.ExamDifficultySummary
import com.clhs.score.data.GradeAnalysis
import com.clhs.score.data.GradeReport
import com.clhs.score.data.GradeSummaryDisplay
import com.clhs.score.data.GradeTrend
import com.clhs.score.data.ImprovementImpactItem
import com.clhs.score.data.SubjectStrengthMetric
import com.clhs.score.data.buildExamDifficultySummary
import com.clhs.score.data.buildImprovementImpacts
import com.clhs.score.data.buildSubjectStrengthMetrics
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.shortenSubjectName
import com.clhs.score.ui.theme.ScoreTheme
import kotlin.math.abs
import kotlin.math.max

@Composable
internal fun GradesAnalysisTab(
    report: GradeReport,
    analysis: GradeAnalysis,
    summaryDisplay: GradeSummaryDisplay,
    appliedCredits: Map<String, Int>,
    canOpenComparison: Boolean,
    isLoadingTrend: Boolean,
    trendError: String?,
    trend: GradeTrend?,
    onSelectSubject: (String) -> Unit,
    onOpenScoreSimulator: (String?) -> Unit,
    onOpenSubjectTrend: () -> Unit,
    onOpenExamComparison: () -> Unit,
    onOpenCreditSettings: () -> Unit,
) {
    val strengthMetrics = remember(analysis) { buildSubjectStrengthMetrics(analysis) }
    val difficultySummary = remember(analysis) { buildExamDifficultySummary(analysis) }
    val improvementImpacts = remember(analysis, appliedCredits) {
        buildImprovementImpacts(analysis, appliedCredits, limit = 3)
    }

    val leftCards: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TrendOverviewCard(
                isLoadingTrend = isLoadingTrend,
                trendError = trendError,
                trend = trend,
                onOpenTrend = onOpenSubjectTrend,
            )
            if (difficultySummary != null) {
                ExamDifficultyCard(summary = difficultySummary)
            }
            AnalysisToolsGroup(
                report = report,
                summaryDisplay = summaryDisplay,
                canOpenComparison = canOpenComparison,
                previousExamName = analysis.comparison?.previousExamName,
                onOpenScoreSimulator = { onOpenScoreSimulator(null) },
                onOpenExamComparison = onOpenExamComparison,
                onOpenSubjectTrend = onOpenSubjectTrend,
            )
        }
    }

    val rightCards: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (strengthMetrics.isNotEmpty()) {
                SubjectStrengthDiagnosisCard(
                    metrics = strengthMetrics,
                    onSelectSubject = onSelectSubject,
                )
            }
            ImprovementImpactCard(
                impacts = improvementImpacts,
                hasValidCredits = appliedCredits.isNotEmpty(),
                needsCreditAttention = summaryDisplay.needsCreditAttention,
                onOpenSimulatorForSubject = { onOpenScoreSimulator(it) },
                onOpenCreditSettings = onOpenCreditSettings,
            )
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.weight(1f)) { leftCards() }
                Box(modifier = Modifier.weight(1f)) { rightCards() }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TrendOverviewCard(
                    isLoadingTrend = isLoadingTrend,
                    trendError = trendError,
                    trend = trend,
                    onOpenTrend = onOpenSubjectTrend,
                )

                if (strengthMetrics.isNotEmpty()) {
                    SubjectStrengthDiagnosisCard(
                        metrics = strengthMetrics,
                        onSelectSubject = onSelectSubject,
                    )
                }

                if (difficultySummary != null) {
                    ExamDifficultyCard(summary = difficultySummary)
                }

                ImprovementImpactCard(
                    impacts = improvementImpacts,
                    hasValidCredits = appliedCredits.isNotEmpty(),
                    needsCreditAttention = summaryDisplay.needsCreditAttention,
                    onOpenSimulatorForSubject = { onOpenScoreSimulator(it) },
                    onOpenCreditSettings = onOpenCreditSettings,
                )

                AnalysisToolsGroup(
                    report = report,
                    summaryDisplay = summaryDisplay,
                    canOpenComparison = canOpenComparison,
                    previousExamName = analysis.comparison?.previousExamName,
                    onOpenScoreSimulator = { onOpenScoreSimulator(null) },
                    onOpenExamComparison = onOpenExamComparison,
                    onOpenSubjectTrend = onOpenSubjectTrend,
                )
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
    Card(
        onClick = hapticClick(onOpenTrend),
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedRoundedSymbol(
                    icon = "trending_up",
                    size = 20.dp,
                    tint = MaterialTheme.colorScheme.primary,
                    contentDescription = null,
                )
                Text(
                    text = "本學期走勢",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "完整圖表",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                OutlinedRoundedSymbol(
                    icon = "keyboard_arrow_right",
                    size = 18.dp,
                    tint = MaterialTheme.colorScheme.primary,
                    contentDescription = null,
                )
            }

            when {
                isLoadingTrend -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium),
                    )
                    Text(
                        text = "正在載入歷次趨勢…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                trend != null && trend.points.size >= 2 -> {
                    val points = trend.points
                    val lineColor = MaterialTheme.colorScheme.primary
                    val dotInner = MaterialTheme.colorScheme.surfaceContainer
                    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    val summaryDescription = points.joinToString("，") {
                        "${it.examName} 平均 ${"%.1f".format(it.weightedAverage)}"
                    }

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(76.dp)
                            .semantics { contentDescription = "本學期加權平均折線圖：$summaryDescription" },
                    ) {
                        val values = points.map { it.weightedAverage }
                        val minVal = (values.min() - 4.0).coerceAtLeast(0.0)
                        val maxVal = (values.max() + 4.0).coerceAtMost(100.0)
                        val range = (maxVal - minVal).coerceAtLeast(1.0)
                        val padX = 24.dp.toPx()
                        val padY = 12.dp.toPx()
                        val plotW = (size.width - padX * 2).coerceAtLeast(1f)
                        val plotH = (size.height - padY * 2).coerceAtLeast(1f)
                        val stepX = if (points.size > 1) plotW / (points.size - 1) else 0f

                        // Subtle horizontal baseline
                        drawLine(
                            color = gridColor,
                            start = Offset(padX, size.height - padY),
                            end = Offset(size.width - padX, size.height - padY),
                            strokeWidth = 1.dp.toPx(),
                        )

                        val coords = points.mapIndexed { idx, pt ->
                            val x = padX + stepX * idx
                            val frac = ((pt.weightedAverage - minVal) / range).toFloat().coerceIn(0f, 1f)
                            val y = padY + plotH * (1f - frac)
                            Offset(x, y)
                        }

                        val path = Path().apply {
                            coords.forEachIndexed { idx, pos ->
                                if (idx == 0) moveTo(pos.x, pos.y) else lineTo(pos.x, pos.y)
                            }
                        }
                        drawPath(
                            path = path,
                            color = lineColor,
                            style = Stroke(
                                width = 3.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                        coords.forEachIndexed { idx, pos ->
                            val isLatest = idx == coords.lastIndex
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

                    val density = LocalDensity.current
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackPoints = maxWidth < 280.dp * density.fontScale ||
                            (points.size > 3 && maxWidth < (points.size * 72).dp * density.fontScale)
                        if (stackPoints) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                points.forEachIndexed { idx, pt ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = pt.examName,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "%.1f".format(pt.weightedAverage),
                                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                            color = if (idx == points.lastIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                points.forEachIndexed { idx, pt ->
                                    Column(
                                        horizontalAlignment = when (idx) {
                                            0 -> Alignment.Start
                                            points.lastIndex -> Alignment.End
                                            else -> Alignment.CenterHorizontally
                                        },
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "%.1f".format(pt.weightedAverage),
                                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                            color = if (idx == points.lastIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                        Text(
                                            text = pt.examName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val rankLine = points.mapNotNull { it.classRank }.takeIf { it.size >= 2 }
                        ?.joinToString(" → ") { "第 $it 名" }
                    if (rankLine != null) {
                        Text(
                            text = "班排變化：$rankLine",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> Text(
                    text = trendError ?: "需至少 2 次段考紀錄",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SubjectStrengthDiagnosisCard(
    metrics: List<SubjectStrengthMetric>,
    onSelectSubject: (String) -> Unit,
) {
    val usesZScore = metrics.firstOrNull()?.usesZScore == true
    val maxAbs = remember(metrics) {
        max(
            metrics.maxOfOrNull { abs(it.value) } ?: 1.0,
            if (usesZScore) 1.5 else 10.0,
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedRoundedSymbol(
                    icon = "insights",
                    size = 20.dp,
                    tint = MaterialTheme.colorScheme.primary,
                    contentDescription = null,
                )
                Text(
                    text = "強弱科",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                SubjectMetaPill(
                    text = if (usesZScore) "Z 分數" else "班均差",
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val density = LocalDensity.current
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compactBarLayout = maxWidth < 290.dp * density.fontScale
                Column(verticalArrangement = Arrangement.spacedBy(if (compactBarLayout) 8.dp else 6.dp)) {
                    metrics.forEach { item ->
                        val frac = (abs(item.value) / maxAbs).toFloat().coerceIn(0.04f, 1f)
                        val isPositive = item.value >= 0.0
                        val barColor = when {
                            item.value > (if (usesZScore) 0.1 else 0.5) -> ScoreTheme.semanticColors.positive
                            item.value < (if (usesZScore) -0.1 else -0.5) -> ScoreTheme.semanticColors.negative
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
                                    .clickable(onClick = hapticClick { onSelectSubject(item.subject.subjectName) })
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
                                    .clickable(onClick = hapticClick { onSelectSubject(item.subject.subjectName) })
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = shortenSubjectName(item.subject.subjectName),
                                    modifier = Modifier.width(72.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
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
}

@Composable
private fun ExamDifficultyCard(summary: ExamDifficultySummary) {
    val density = LocalDensity.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "考卷難度",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stack = maxWidth < 300.dp * density.fontScale
                val items: @Composable (Modifier) -> Unit = { mod ->
                    summary.hardestSubject?.let { s ->
                        DifficultyTile(
                            modifier = mod,
                            label = "最難科目",
                            subject = shortenSubjectName(s.subjectName),
                            detail = "班均 ${"%.1f".format(s.classAverageValue)}",
                            accent = ScoreTheme.semanticColors.negative,
                        )
                    }
                    if (summary.highestSpreadSubject != null && summary.highestSpread != null) {
                        DifficultyTile(
                            modifier = mod,
                            label = "拉分關鍵",
                            subject = shortenSubjectName(summary.highestSpreadSubject.subjectName),
                            detail = "標準差 ${"%.1f".format(summary.highestSpread)}",
                            accent = MaterialTheme.colorScheme.primary,
                        )
                    }
                    summary.easiestSubject?.let { s ->
                        DifficultyTile(
                            modifier = mod,
                            label = "均分最高",
                            subject = shortenSubjectName(s.subjectName),
                            detail = "班均 ${"%.1f".format(s.classAverageValue)}",
                            accent = ScoreTheme.semanticColors.positive,
                        )
                    }
                }
                if (stack) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DifficultyTile(
    modifier: Modifier,
    label: String,
    subject: String,
    detail: String,
    accent: androidx.compose.ui.graphics.Color,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.medium)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = subject,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun ImprovementImpactCard(
    impacts: List<ImprovementImpactItem>,
    hasValidCredits: Boolean,
    needsCreditAttention: Boolean,
    onOpenSimulatorForSubject: (String) -> Unit,
    onOpenCreditSettings: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "提分效益",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (needsCreditAttention) {
                    TextButton(onClick = hapticClick(onOpenCreditSettings), shapes = ButtonDefaults.shapes()) {
                        Text("確認學分")
                    }
                }
            }

            when {
                !hasValidCredits -> Text(
                    text = "尚未載入有效學分設定",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                impacts.isEmpty() -> Text(
                    text = "各科皆已達標",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    impacts.forEachIndexed { idx, item ->
                        val subjectName = cleanSubjectName(item.subject.subjectName)
                        Surface(
                            onClick = hapticClick { onOpenSimulatorForSubject(subjectName) },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = shortenSubjectName(subjectName),
                                            modifier = Modifier.weight(1f, fill = false),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        SubjectMetaPill(
                                            text = "${item.credit}學分",
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = "距${item.targetLabel} 差 ${"%.1f".format(item.gapToTarget)} 分 · 每 +10 分總均 +${"%.2f".format(item.averageGainPer10Points)}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "+${"%.2f".format(item.potentialAverageGain)}",
                                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                        color = ScoreTheme.semanticColors.positive,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        text = "達標拉升",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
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
    report: GradeReport,
    summaryDisplay: GradeSummaryDisplay,
    canOpenComparison: Boolean,
    previousExamName: String?,
    onOpenScoreSimulator: () -> Unit,
    onOpenExamComparison: () -> Unit,
    onOpenSubjectTrend: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "進階工具",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            AnalysisToolRow(
                icon = "calculate",
                title = "成績模擬器",
                subtitle = "目前平均 ${summaryDisplay.averageText} · ${report.subjects.size} 科",
                index = 0,
                count = 3,
                enabled = true,
                onClick = onOpenScoreSimulator,
            )
            AnalysisToolRow(
                icon = "compare_arrows",
                title = "兩次段考對比",
                subtitle = if (previousExamName != null) {
                    "對比 $previousExamName"
                } else {
                    "任選兩次段考"
                },
                index = 1,
                count = 3,
                enabled = canOpenComparison,
                onClick = onOpenExamComparison,
            )
            AnalysisToolRow(
                icon = "trending_up",
                title = "歷次走勢圖",
                subtitle = "跨學期成績與排名",
                index = 2,
                count = 3,
                enabled = true,
                onClick = onOpenSubjectTrend,
            )
        }
    }
}

@Composable
private fun AnalysisToolRow(
    icon: String,
    title: String,
    subtitle: String,
    index: Int,
    count: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    SegmentedListItem(
        onClick = hapticClick(onClick),
        enabled = enabled,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        leadingContent = { PocketOptionIcon(icon = icon, enabled = enabled) },
        supportingContent = {
            Text(
                text = subtitle,
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            OutlinedRoundedSymbol(
                icon = "keyboard_arrow_right",
                size = 24.dp,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                contentDescription = null,
            )
        },
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMediumEmphasized,
        )
    }
}
