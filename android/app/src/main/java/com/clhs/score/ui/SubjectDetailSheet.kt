package com.clhs.score.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clhs.score.data.GradeStandard
import com.clhs.score.data.SubjectAnalysis
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.hasValidScore
import com.clhs.score.data.isFailing
import com.clhs.score.data.scoreDistributions
import com.clhs.score.ui.theme.ScoreTheme
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubjectDetailSheet(
    analysis: SubjectAnalysis,
    credit: Int?,
    onOpenTrend: (String) -> Unit,
    onOpenSimulator: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        SubjectDetailContent(
            analysis = analysis,
            credit = credit,
            onOpenTrend = {
                onDismiss()
                onOpenTrend(cleanSubjectName(analysis.subject.subjectName))
            },
            onOpenSimulator = {
                onDismiss()
                onOpenSimulator(cleanSubjectName(analysis.subject.subjectName))
            },
            onClose = onDismiss,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SubjectDetailContent(
    analysis: SubjectAnalysis,
    credit: Int?,
    onOpenTrend: () -> Unit,
    onOpenSimulator: () -> Unit,
    onClose: () -> Unit,
) {
    val subject = analysis.subject
    val subjectName = cleanSubjectName(subject.subjectName)
    val validScore = subject.hasValidScore()
    val validAvg = subject.hasValidClassAverage()
    val density = LocalDensity.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Header row: subject title, credit pill, close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = subjectName,
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (credit != null) {
                        SubjectMetaPill(
                            text = "$credit 學分",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        subject.absent -> SubjectMetaPill(
                            text = "缺考",
                            containerColor = ScoreTheme.semanticColors.negative.copy(alpha = 0.14f),
                            contentColor = ScoreTheme.semanticColors.negative,
                        )
                        subject.cheating -> SubjectMetaPill(
                            text = "作弊",
                            containerColor = ScoreTheme.semanticColors.negative.copy(alpha = 0.14f),
                            contentColor = ScoreTheme.semanticColors.negative,
                        )
                        subject.isFailing() -> SubjectMetaPill(
                            text = "未及格",
                            containerColor = ScoreTheme.semanticColors.negative.copy(alpha = 0.14f),
                            contentColor = ScoreTheme.semanticColors.negative,
                        )
                        analysis.level != null -> SubjectMetaPill(
                            text = analysis.level,
                            containerColor = levelPillContainerColor(analysis.level),
                            contentColor = levelPillContentColor(analysis.level),
                        )
                    }
                }
            }
            IconButton(onClick = onClose) {
                OutlinedRoundedSymbol(icon = "close", contentDescription = "關閉單科詳情")
            }
        }

        // Score & Class Average highlight block
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackHeader = maxWidth < 260.dp * density.fontScale
                    val scoreBlock: @Composable () -> Unit = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "本次成績",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = subject.scoreDisplay.ifBlank { "%.1f".format(subject.scoreValue) },
                                style = MaterialTheme.typography.displaySmallEmphasized.copy(fontFeatureSettings = "tnum"),
                                color = subjectScoreTint(subject, analysis.level),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    val avgBlock: @Composable (Alignment.Horizontal) -> Unit = { align ->
                        if (validScore && validAvg) {
                            Column(horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val diff = subject.diffValue
                                val diffColor = semanticDiffColor(diff)
                                Surface(
                                    shape = CircleShape,
                                    color = diffColor.copy(alpha = 0.14f),
                                ) {
                                    Text(
                                        text = "${if (diff > 0.05) "高於班均 +" else if (diff < -0.05) "低於班均 -" else "同班均 "}${"%.1f".format(abs(diff))}",
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = diffColor,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Text(
                                    text = "班級平均 ${subject.classAverageDisplay.ifBlank { "--" }}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (stackHeader) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            scoreBlock()
                            avgBlock(Alignment.Start)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            scoreBlock()
                            avgBlock(Alignment.End)
                        }
                    }
                }

                // Class & Year rank boxes
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stack = maxWidth < 260.dp * density.fontScale
                    val rankCards: @Composable (Modifier) -> Unit = { mod ->
                        DetailRankBox(
                            modifier = mod,
                            label = "班級排名",
                            rank = subject.classRank,
                            count = subject.classRankCount,
                            scope = "班級",
                        )
                        if (subject.yearRank != null) {
                            DetailRankBox(
                                modifier = mod,
                                label = "年級排名",
                                rank = subject.yearRank,
                                count = subject.yearRankCount,
                                scope = "年級",
                            )
                        }
                    }
                    if (stack) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            rankCards(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rankCards(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Five Standards + Z-score + Standard Distance
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val standard = analysis.standard
                if (standard != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "五標與分布",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            analysis.standardDistance?.let { dist ->
                                Text(
                                    text = dist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        analysis.zScore?.let { z ->
                            val zColor = semanticDiffColor(z)
                            Surface(
                                shape = CircleShape,
                                color = zColor.copy(alpha = 0.14f),
                            ) {
                                Text(
                                    text = "Z ${if (z >= 0) "+" else ""}${"%.2f".format(z)}",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = zColor,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    StandardPositionBar(score = subject.scoreValue, standard = standard)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    CompactDistributionHistogram(score = subject.scoreValue, standard = standard)
                } else {
                    Text(
                        text = "尚無五標與分數分布資料",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Previous exam comparison block
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "較上次",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                val comp = analysis.comparison
                if (comp != null) {
                    val deltaColor = semanticDiffColor(comp.scoreDelta)
                    val scoreLine = if (comp.previousScore != null && validScore) {
                        "上次 ${"%.1f".format(comp.previousScore)} → 本次 ${"%.1f".format(subject.scoreValue)}"
                    } else {
                        "較上一考變化"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = scoreLine,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${if (comp.scoreDelta > 0.05) "+" else ""}${"%.1f".format(comp.scoreDelta)} 分",
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = deltaColor,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    comp.diffDelta?.let { dd ->
                        val note = when {
                            comp.scoreDelta < -0.5 && dd > 1.0 -> "（考卷變難，相對班級仍進步）"
                            comp.scoreDelta > 0.5 && dd < -1.0 -> "（考卷變易，相對班級略回落）"
                            else -> ""
                        }
                        Text(
                            text = "班均差 ${if (dd > 0.05) "+" else ""}${"%.1f".format(dd)} 分$note",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        text = "無上次紀錄",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Quick action buttons
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stackActions = maxWidth < 300.dp * density.fontScale
            val trendButton: @Composable (Modifier) -> Unit = { mod ->
                FilledTonalButton(
                    onClick = hapticClick(onOpenTrend),
                    modifier = mod,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    OutlinedRoundedSymbol(icon = "trending_up", size = 18.dp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("看走勢", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val simulatorButton: @Composable (Modifier) -> Unit = { mod ->
                FilledTonalButton(
                    onClick = hapticClick(onOpenSimulator),
                    modifier = mod,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    OutlinedRoundedSymbol(icon = "calculate", size = 18.dp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("模擬分數", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (stackActions) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    trendButton(Modifier.fillMaxWidth())
                    simulatorButton(Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    trendButton(Modifier.weight(1f))
                    simulatorButton(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun CompactDistributionHistogram(
    score: Double,
    standard: GradeStandard,
) {
    val distributions = scoreDistributions(score, standard).asReversed()
    val total = distributions.sumOf { it.count }.coerceAtLeast(1)
    val maxCount = distributions.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    val mine = distributions.firstOrNull { it.isMine }
    val minePercent = mine?.let { ((it.count.toFloat() / total) * 100f).toInt() }
    val summary = distributions.joinToString("；") { "${it.label} ${it.count} 人${if (it.isMine) "（我的級距）" else ""}" }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "分數分布直方圖。$summary" },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "分數分布（共 $total 人）",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (mine != null && minePercent != null) {
                Text(
                    text = "我的級距 ${mine.label}（$minePercent%）",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            distributions.forEach { item ->
                val heightFraction = if (item.count == 0) 0.04f else (item.count.toFloat() / maxCount).coerceIn(0.10f, 1f)
                val barColor = if (item.isMine) {
                    MaterialTheme.colorScheme.primary
                } else {
                    distributionColor(item.label).copy(alpha = 0.55f)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.small)
                        .then(
                            if (item.isMine) {
                                Modifier
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), MaterialTheme.shapes.small)
                            } else Modifier,
                        )
                        .padding(vertical = 6.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "${item.count}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (item.isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (item.isMine) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .height(72.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((72f * heightFraction).dp)
                                .background(barColor, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 2.dp, bottomEnd = 2.dp)),
                        )
                    }
                    Text(
                        text = item.label.replace("90-100", "90+").replace("0-49", "<50"),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (item.isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (item.isMine) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailRankBox(
    modifier: Modifier,
    label: String,
    rank: Int?,
    count: Int?,
    scope: String,
) {
    val rankLabel = formatRank(rank?.toDouble(), count, true)
    val percentile = subjectPercentLabel(rank, count, scope)
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = rankLabel,
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        if (rankLabel != "--" && percentile != "--") {
            Text(
                text = percentile,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SubjectMetaPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun subjectScoreTint(
    subject: com.clhs.score.data.SubjectScore,
    level: String?,
): Color = when {
    subject.isFailing() || subject.absent || subject.cheating -> ScoreTheme.semanticColors.negative
    level == "頂標以上" -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable
internal fun semanticDiffColor(diff: Double): Color = when {
    diff > 0.05 -> ScoreTheme.semanticColors.positive
    diff < -0.05 -> ScoreTheme.semanticColors.negative
    else -> ScoreTheme.semanticColors.neutral
}

@Composable
internal fun levelPillContainerColor(level: String): Color = when (level) {
    "頂標以上" -> MaterialTheme.colorScheme.primaryContainer
    "前標以上" -> ScoreTheme.semanticColors.positive.copy(alpha = 0.14f)
    "均標以上" -> MaterialTheme.colorScheme.surfaceContainerHighest
    "後標以上" -> ScoreTheme.semanticColors.warning.copy(alpha = 0.16f)
    else -> ScoreTheme.semanticColors.negative.copy(alpha = 0.14f)
}

@Composable
internal fun levelPillContentColor(level: String): Color = when (level) {
    "頂標以上" -> MaterialTheme.colorScheme.onPrimaryContainer
    "前標以上" -> ScoreTheme.semanticColors.positive
    "均標以上" -> MaterialTheme.colorScheme.onSurfaceVariant
    "後標以上" -> ScoreTheme.semanticColors.warning
    else -> ScoreTheme.semanticColors.negative
}
