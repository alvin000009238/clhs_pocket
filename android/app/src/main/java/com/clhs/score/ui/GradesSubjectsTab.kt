@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clhs.score.data.SubjectAnalysis
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.hasValidScore
import com.clhs.score.data.isFailing
import com.clhs.score.ui.theme.ScoreTheme
import kotlin.math.abs

internal enum class GradeSubjectSort(val label: String) {
    SchoolOrder("預設"),
    ScoreDescending("分數高到低"),
    ScoreAscending("分數低到高"),
    DiffDescending("高於班均多到少"),
    DiffAscending("低於班均多到少"),
    DeltaDescending("較上次進步最多"),
}

internal enum class GradeSubjectFilter(val label: String) {
    All("全部"),
    Flunked("未及格"),
    BelowAverage("低於班均"),
}

internal fun gradeSubjectsForDisplay(
    analyses: List<SubjectAnalysis>,
    sort: GradeSubjectSort,
    onlyFlunked: Boolean,
): List<SubjectAnalysis> = gradeSubjectsForDisplay(
    analyses = analyses,
    sort = sort,
    filter = if (onlyFlunked) GradeSubjectFilter.Flunked else GradeSubjectFilter.All,
)

internal fun gradeSubjectsForDisplay(
    analyses: List<SubjectAnalysis>,
    sort: GradeSubjectSort,
    filter: GradeSubjectFilter,
): List<SubjectAnalysis> {
    val filtered = when (filter) {
        GradeSubjectFilter.All -> analyses
        GradeSubjectFilter.Flunked -> analyses.filter { it.subject.isFailing() }
        GradeSubjectFilter.BelowAverage -> analyses.filter {
            it.subject.hasValidScore() && it.subject.hasValidClassAverage() && it.subject.diffValue < -0.05
        }
    }
    if (sort == GradeSubjectSort.SchoolOrder) return filtered

    // Match the blank-display fallback, but never treat an unpublished label as a score.
    fun SubjectAnalysis.numericScore(): Double? = if (subject.scoreDisplay.isBlank()) {
        subject.scoreValue
    } else {
        subject.scoreDisplay.toDoubleOrNull()
    }

    return when (sort) {
        GradeSubjectSort.SchoolOrder -> filtered
        GradeSubjectSort.ScoreDescending -> filtered.sortedWith(
            compareBy<SubjectAnalysis> { it.numericScore() == null }
                .thenByDescending { it.numericScore() ?: Double.NEGATIVE_INFINITY },
        )
        GradeSubjectSort.ScoreAscending -> filtered.sortedWith(
            compareBy<SubjectAnalysis> { it.numericScore() == null }
                .thenBy { it.numericScore() ?: Double.POSITIVE_INFINITY },
        )
        GradeSubjectSort.DiffDescending -> filtered.sortedWith(
            compareBy<SubjectAnalysis> { !(it.subject.hasValidScore() && it.subject.hasValidClassAverage()) }
                .thenByDescending { it.subject.diffValue },
        )
        GradeSubjectSort.DiffAscending -> filtered.sortedWith(
            compareBy<SubjectAnalysis> { !(it.subject.hasValidScore() && it.subject.hasValidClassAverage()) }
                .thenBy { it.subject.diffValue },
        )
        GradeSubjectSort.DeltaDescending -> filtered.sortedWith(
            compareBy<SubjectAnalysis> { it.comparison == null }
                .thenByDescending { it.comparison?.scoreDelta ?: Double.NEGATIVE_INFINITY },
        )
    }
}

@Composable
internal fun CompactSubjectsList(
    analyses: List<SubjectAnalysis>,
    appliedCredits: Map<String, Int>,
    onSelectSubject: (SubjectAnalysis) -> Unit,
) {
    var sort by rememberSaveable { mutableStateOf(GradeSubjectSort.SchoolOrder) }
    var filter by rememberSaveable { mutableStateOf(GradeSubjectFilter.All) }
    var showSortMenu by remember { mutableStateOf(false) }

    val visibleSubjects = remember(analyses, sort, filter) {
        gradeSubjectsForDisplay(analyses, sort, filter)
    }
    val flunkedCount = remember(analyses) { analyses.count { it.subject.isFailing() } }
    val belowAvgCount = remember(analyses) {
        analyses.count { it.subject.hasValidScore() && it.subject.hasValidClassAverage() && it.subject.diffValue < -0.05 }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "各科成績",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Box {
                TextButton(onClick = hapticClick { showSortMenu = true }) {
                    OutlinedRoundedSymbol(icon = "swap_vert", size = 18.dp, contentDescription = null)
                    Text(
                        text = sort.label,
                        modifier = Modifier.padding(start = 4.dp),
                        maxLines = 1,
                    )
                    OutlinedRoundedSymbol(icon = "keyboard_arrow_down", size = 18.dp, contentDescription = "科目排序")
                }
                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                    GradeSubjectSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            modifier = Modifier.semantics { selected = sort == option },
                            trailingIcon = {
                                if (sort == option) FilledRoundedSymbol(icon = "check", contentDescription = null)
                            },
                            onClick = {
                                sort = option
                                showSortMenu = false
                            },
                        )
                    }
                }
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = filter == GradeSubjectFilter.All,
                onClick = hapticClick { filter = GradeSubjectFilter.All },
                label = { Text("全部 ${analyses.size}") },
            )
            FilterChip(
                selected = filter == GradeSubjectFilter.Flunked,
                onClick = hapticClick { filter = GradeSubjectFilter.Flunked },
                label = { Text("未及格 $flunkedCount") },
            )
            FilterChip(
                selected = filter == GradeSubjectFilter.BelowAverage,
                onClick = hapticClick { filter = GradeSubjectFilter.BelowAverage },
                label = { Text("低於班均 $belowAvgCount") },
            )
        }

        if (visibleSubjects.isEmpty()) {
            Text(
                text = when {
                    filter == GradeSubjectFilter.Flunked && analyses.isNotEmpty() -> "沒有未及格科目"
                    filter == GradeSubjectFilter.BelowAverage && analyses.isNotEmpty() -> "沒有低於班均的科目"
                    else -> "尚無科目成績"
                },
                modifier = Modifier.padding(vertical = 20.dp, horizontal = 4.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                visibleSubjects.forEachIndexed { index, analysis ->
                    val subjectKey = cleanSubjectName(analysis.subject.subjectName)
                    CompactSubjectRow(
                        analysis = analysis,
                        credit = appliedCredits[subjectKey],
                        index = index,
                        count = visibleSubjects.size,
                        onClick = { onSelectSubject(analysis) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactSubjectRow(
    analysis: SubjectAnalysis,
    credit: Int?,
    index: Int,
    count: Int,
    onClick: () -> Unit,
) {
    val subject = analysis.subject
    val subjectName = cleanSubjectName(subject.subjectName)
    val validScore = subject.hasValidScore()
    val validAvg = subject.hasValidClassAverage()

    SegmentedListItem(
        onClick = hapticClick(onClick),
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = Modifier.fillMaxWidth(),
        supportingContent = {
            Column(
                modifier = Modifier.padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val metaParts = buildList {
                    if (validAvg) add("班均 ${subject.classAverageDisplay.ifBlank { "%.1f".format(subject.classAverageValue) }}")
                    subject.classRank?.let { r ->
                        add("班排 ${formatRank(r.toDouble(), subject.classRankCount, true)}")
                    }
                    analysis.comparison?.let { comp ->
                        val sign = if (comp.scoreDelta > 0.05) "+" else ""
                        add("較上次 $sign${"%.1f".format(comp.scoreDelta)}")
                    }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val isFailing = subject.isFailing()
                val badgeText = when {
                    subject.absent -> "缺考"
                    subject.cheating -> "作弊"
                    isFailing -> "未及格"
                    else -> analysis.level?.removeSuffix("以上")
                }
                if (badgeText != null || credit != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (badgeText != null) {
                            val isAlert = subject.absent || subject.cheating || isFailing
                            SubjectMetaPill(
                                text = badgeText,
                                containerColor = if (isAlert) {
                                    ScoreTheme.semanticColors.negative.copy(alpha = 0.14f)
                                } else {
                                    levelPillContainerColor(analysis.level ?: "")
                                },
                                contentColor = if (isAlert) {
                                    ScoreTheme.semanticColors.negative
                                } else {
                                    levelPillContentColor(analysis.level ?: "")
                                },
                            )
                        }
                        if (credit != null) {
                            SubjectMetaPill(
                                text = "${credit}學分",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = subject.scoreDisplay.ifBlank { "%.1f".format(subject.scoreValue) },
                        color = subjectScoreTint(subject, analysis.level),
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (validScore && validAvg) {
                        val diff = subject.diffValue
                        val arrow = when {
                            diff > 0.05 -> "↑"
                            diff < -0.05 -> "↓"
                            else -> "→"
                        }
                        Text(
                            text = "$arrow ${"%.1f".format(abs(diff))}",
                            color = semanticDiffColor(diff),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                OutlinedRoundedSymbol(
                    icon = "keyboard_arrow_right",
                    size = 20.dp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = null,
                )
            }
        },
    ) {
        Text(
            text = subjectName,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
