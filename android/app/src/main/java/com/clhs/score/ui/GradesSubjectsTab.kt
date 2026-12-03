@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clhs.score.data.SubjectAnalysis
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.hasValidScore
import com.clhs.score.data.isFailing
import com.clhs.score.ui.theme.ScoreTheme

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
    reportedFlunkCount: Int = 0,
    onSelectSubject: (SubjectAnalysis) -> Unit,
) {
    var sort by rememberSaveable { mutableStateOf(GradeSubjectSort.SchoolOrder) }
    var filter by rememberSaveable { mutableStateOf(GradeSubjectFilter.All) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }

    val visibleSubjects = remember(analyses, sort, filter) {
        gradeSubjectsForDisplay(analyses, sort, filter)
    }
    val filterCounts = remember(analyses) {
        GradeSubjectFilter.entries.associateWith {
            gradeSubjectsForDisplay(analyses, GradeSubjectSort.SchoolOrder, it).size
        }
    }
    val flunkCount = maxOf(reportedFlunkCount, filterCounts.getValue(GradeSubjectFilter.Flunked))
    val countShownByFilter = filter == GradeSubjectFilter.Flunked && visibleSubjects.size == flunkCount

    Column {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "各科成績",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                if (flunkCount > 0 && !countShownByFilter) {
                    Text(
                        text = "$flunkCount 科未及格",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row {
                Box {
                    TextButton(onClick = hapticClick { showFilterMenu = true }, shapes = ButtonDefaults.shapes()) {
                        Text("篩選")
                        OutlinedRoundedSymbol("keyboard_arrow_down", size = 16.dp, contentDescription = null)
                    }
                    DropdownMenu(expanded = showFilterMenu, onDismissRequest = { showFilterMenu = false }) {
                        GradeSubjectFilter.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text("${option.label} ${filterCounts.getValue(option)}") },
                                modifier = Modifier.semantics { selected = filter == option },
                                trailingIcon = {
                                    if (filter == option) FilledRoundedSymbol("check", contentDescription = null)
                                },
                                onClick = hapticClick {
                                    filter = option
                                    showFilterMenu = false
                                },
                            )
                        }
                    }
                }
                Box {
                    TextButton(onClick = hapticClick { showSortMenu = true }, shapes = ButtonDefaults.shapes()) {
                        Text("排序")
                        OutlinedRoundedSymbol("keyboard_arrow_down", size = 16.dp, contentDescription = null)
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        GradeSubjectSort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                modifier = Modifier.semantics { selected = sort == option },
                                trailingIcon = {
                                    if (sort == option) FilledRoundedSymbol("check", contentDescription = null)
                                },
                                onClick = hapticClick {
                                    sort = option
                                    showSortMenu = false
                                },
                            )
                        }
                    }
                }
            }
        }
        if (filter != GradeSubjectFilter.All || sort != GradeSubjectSort.SchoolOrder) {
            val activeOptions = listOfNotNull(
                "${filter.label} ${visibleSubjects.size} 科".takeIf { filter != GradeSubjectFilter.All },
                sort.label.takeIf { sort != GradeSubjectSort.SchoolOrder },
            )
            Text(
                text = activeOptions.joinToString(" · "),
                modifier = Modifier.padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (visibleSubjects.isEmpty()) {
            Text(
                text = when {
                    filter == GradeSubjectFilter.Flunked && analyses.isNotEmpty() -> "沒有未及格科目"
                    filter == GradeSubjectFilter.BelowAverage && analyses.isNotEmpty() -> "沒有低於班均的科目"
                    else -> "尚無科目成績"
                },
                modifier = Modifier.padding(vertical = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                visibleSubjects.forEachIndexed { index, analysis ->
                    CompactSubjectRow(
                        analysis = analysis,
                        sort = sort,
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
    sort: GradeSubjectSort,
    index: Int,
    count: Int,
    onClick: () -> Unit,
) {
    val subject = analysis.subject
    val status = when {
        subject.absent -> "缺考"
        subject.cheating -> "作弊"
        subject.isFailing() -> "未及格"
        else -> null
    }
    val colors = MaterialTheme.colorScheme
    val color = colors.onSurfaceVariant

    SegmentedListItem(
        onClick = hapticClick(onClick),
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = lerp(colors.surfaceContainerLow, colors.secondaryContainer, 0.42f),
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = subject.scoreDisplay.ifBlank { "%.1f".format(subject.scoreValue) },
                        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                        color = subjectScoreTint(subject),
                        maxLines = 1,
                        softWrap = false,
                    )
                    val isSortedByDifference = sort == GradeSubjectSort.DiffAscending || sort == GradeSubjectSort.DiffDescending
                    val classContext = when {
                        !subject.hasValidClassAverage() -> null
                        isSortedByDifference && subject.hasValidScore() -> "班均差 %+.1f".format(subject.diffValue)
                        else -> "班均 ${subject.classAverageDisplay.ifBlank { "%.1f".format(subject.classAverageValue) }}"
                    }
                    if (classContext != null) {
                        Text(
                            text = classContext,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = color,
                        )
                    }
                }
                OutlinedRoundedSymbol("keyboard_arrow_right", size = 16.dp, tint = color, contentDescription = null)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = cleanSubjectName(subject.subjectName),
                style = MaterialTheme.typography.titleMedium,
            )
            if (status != null) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = ScoreTheme.semanticColors.negative)
            }
            if (sort == GradeSubjectSort.DeltaDescending) {
                analysis.comparison?.let {
                    Text(
                        text = "較上次 %+.1f".format(it.scoreDelta),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = color,
                    )
                }
            }
        }
    }
}
