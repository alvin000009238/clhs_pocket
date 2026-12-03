@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.clhs.score.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clhs.score.data.ExamPairComparison
import com.clhs.score.data.ExamPairSubjectDiff
import com.clhs.score.data.HistoryExamRef
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.parseYearTerm
import com.clhs.score.data.rankDeltaText
import com.clhs.score.ui.navigation.navigationContentPadding
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.viewmodel.ExamComparisonUiState
import com.clhs.score.viewmodel.ScoreViewModel
import com.clhs.score.viewmodel.formatExamRefLabel
import kotlin.math.abs

private enum class ExamComparisonSort(val label: String) {
    Default("預設"),
    ScoreDeltaDesc("進步最多"),
    ScoreDeltaAsc("退步最多"),
    RelativeDeltaDesc("相對實力進步"),
}

@Composable
fun ExamComparisonScreen(
    viewModel: ScoreViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.examComparisonState.collectAsStateWithLifecycle()
    val gradesState by viewModel.gradesState.collectAsStateWithLifecycle()
    ExamComparisonContent(
        state = state,
        structure = gradesState.structure,
        onBack = onBack,
        onSelectBase = viewModel::selectExamComparisonBase,
        onSelectTarget = viewModel::selectExamComparisonTarget,
        onSwap = viewModel::swapExamComparison,
        onRetry = viewModel::retryExamComparison,
    )
}

@Composable
internal fun ExamComparisonContent(
    state: ExamComparisonUiState,
    structure: List<YearTermOption>,
    onBack: () -> Unit,
    onSelectBase: (HistoryExamRef) -> Unit,
    onSelectTarget: (HistoryExamRef) -> Unit,
    onSwap: () -> Unit,
    onRetry: () -> Unit,
) {
    var pickingTarget by remember { mutableStateOf<Boolean?>(null) }
    var onlyCommon by rememberSaveable { mutableStateOf(true) }
    var sort by rememberSaveable { mutableStateOf(ExamComparisonSort.Default) }
    var showSortMenu by remember { mutableStateOf(false) }

    val displayedDiffs = remember(state.comparison, onlyCommon, sort) {
        val all = state.comparison?.subjectDiffs.orEmpty()
        val filtered = if (onlyCommon) all.filter { it.baseScore != null && it.targetScore != null } else all
        when (sort) {
            ExamComparisonSort.Default -> filtered
            ExamComparisonSort.ScoreDeltaDesc -> filtered.sortedWith(
                compareBy<ExamPairSubjectDiff> { it.scoreDelta == null }
                    .thenByDescending { it.scoreDelta ?: Double.NEGATIVE_INFINITY },
            )
            ExamComparisonSort.ScoreDeltaAsc -> filtered.sortedWith(
                compareBy<ExamPairSubjectDiff> { it.scoreDelta == null }
                    .thenBy { it.scoreDelta ?: Double.POSITIVE_INFINITY },
            )
            ExamComparisonSort.RelativeDeltaDesc -> filtered.sortedWith(
                compareBy<ExamPairSubjectDiff> { it.diffDelta == null }
                    .thenByDescending { it.diffDelta ?: Double.NEGATIVE_INFINITY },
            )
        }
    }

    FloatingSubpageLayout(onBack = onBack, contentMaxWidth = 1040.dp) { padding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val horizontalInset = if (maxWidth < 360.dp) 12.dp else 16.dp
            val useTwoColumns = maxWidth >= 760.dp
            val diffRows = remember(displayedDiffs, useTwoColumns) {
                if (useTwoColumns) displayedDiffs.chunked(2) else displayedDiffs.map(::listOf)
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = readingContentPadding(
                    navigationContentPadding(
                        PaddingValues(
                            start = horizontalInset,
                            end = horizontalInset,
                            top = padding.calculateTopPadding() + 8.dp,
                            bottom = padding.calculateBottomPadding() + 24.dp,
                        ),
                    ),
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        text = "兩次段考對比",
                        style = MaterialTheme.typography.headlineSmallEmphasized,
                    )
                }

                item {
                    ExamPairPickerRow(
                        baseLabel = state.baseRef?.let(::formatExamRefLabel) ?: "選擇基準",
                        targetLabel = state.targetRef?.let(::formatExamRefLabel) ?: "選擇對照",
                        enabled = structure.isNotEmpty() && !state.isLoading,
                        onPickBase = { pickingTarget = false },
                        onPickTarget = { pickingTarget = true },
                        onSwap = onSwap,
                    )
                }

                when {
                    state.isLoading -> item {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(180.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            LoadingIndicator()
                        }
                    }

                    state.errorMessage != null -> item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = state.errorMessage,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (state.baseRef != null && state.targetRef != null && state.baseRef != state.targetRef) {
                                    Button(onClick = hapticClick(onRetry), shapes = ButtonDefaults.shapes()) {
                                        Text("重試")
                                    }
                                }
                            }
                        }
                    }

                    state.comparison != null -> {
                        val comparison = state.comparison
                        item { ExamPairSummaryCard(comparison) }

                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                FilterChip(
                                    selected = onlyCommon,
                                    onClick = hapticClick { onlyCommon = !onlyCommon },
                                    label = { Text("共同科目") },
                                )
                                Box {
                                    TextButton(onClick = hapticClick { showSortMenu = true }) {
                                        OutlinedRoundedSymbol(icon = "swap_vert", size = 18.dp, contentDescription = null)
                                        Text(sort.label, modifier = Modifier.padding(start = 4.dp))
                                        OutlinedRoundedSymbol(icon = "keyboard_arrow_down", size = 18.dp, contentDescription = "排序")
                                    }
                                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                        ExamComparisonSort.entries.forEach { option ->
                                            DropdownMenuItem(
                                                text = { Text(option.label) },
                                                modifier = Modifier.semantics { selected = sort == option },
                                                trailingIcon = {
                                                    if (sort == option) FilledRoundedSymbol("check", contentDescription = null)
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
                        }

                        if (displayedDiffs.isEmpty()) {
                            item {
                                Text(
                                    text = "沒有共同科目",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        } else if (useTwoColumns) {
                            itemsIndexed(diffRows) { _, row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    row.forEach { diff ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            ExamPairSubjectRow(diff = diff, index = 0, count = 1)
                                        }
                                    }
                                    if (row.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        } else {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                                    displayedDiffs.forEachIndexed { index, diff ->
                                        ExamPairSubjectRow(diff = diff, index = index, count = displayedDiffs.size)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pickingTarget?.let { isTarget ->
        ExamRefSelectionSheet(
            title = if (isTarget) "對照考試" else "基準考試",
            structure = structure,
            selectedRef = if (isTarget) state.targetRef else state.baseRef,
            onSelect = { ref ->
                pickingTarget = null
                if (isTarget) onSelectTarget(ref) else onSelectBase(ref)
            },
            onDismiss = { pickingTarget = null },
        )
    }
}

@Composable
private fun ExamPairPickerRow(
    baseLabel: String,
    targetLabel: String,
    enabled: Boolean,
    onPickBase: () -> Unit,
    onPickTarget: () -> Unit,
    onSwap: () -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 310.dp * density.fontScale
        if (stack) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExamSlotButton("基準", baseLabel, enabled, onPickBase, Modifier.fillMaxWidth())
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    FilledTonalIconButton(onClick = hapticClick(onSwap), enabled = enabled, shapes = IconButtonDefaults.shapes()) {
                        OutlinedRoundedSymbol(icon = "swap_vert", size = 20.dp, contentDescription = "對調兩次段考")
                    }
                }
                ExamSlotButton("對照", targetLabel, enabled, onPickTarget, Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExamSlotButton("基準", baseLabel, enabled, onPickBase, Modifier.weight(1f))
                FilledTonalIconButton(
                    onClick = hapticClick(onSwap),
                    enabled = enabled,
                    modifier = Modifier.size(44.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    OutlinedRoundedSymbol(icon = "swap_horiz", size = 20.dp, contentDescription = "對調兩次段考")
                }
                ExamSlotButton("對照", targetLabel, enabled, onPickTarget, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ExamSlotButton(
    caption: String,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    FilledTonalButton(
        onClick = hapticClick(onClick),
        enabled = enabled,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(caption, style = MaterialTheme.typography.labelSmall)
            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedRoundedSymbol(icon = "keyboard_arrow_down", size = 18.dp, contentDescription = null)
    }
}

@Composable
private fun ExamPairSummaryCard(comparison: ExamPairComparison) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "${comparison.baseLabel} → ${comparison.targetLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "加權平均變化",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                    )
                    Text(
                        text = if (comparison.baseAverage != null && comparison.targetAverage != null) {
                            "${"%.2f".format(comparison.baseAverage)} → ${"%.2f".format(comparison.targetAverage)}"
                        } else "--",
                        style = MaterialTheme.typography.headlineSmallEmphasized.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                comparison.averageDelta?.let { delta ->
                    val color = semanticDiffColor(delta)
                    Surface(shape = CircleShape, color = color.copy(alpha = 0.16f)) {
                        Text(
                            text = "${if (delta > 0.05) "+" else ""}${"%.2f".format(delta)}",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = color,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            val rankTexts = listOfNotNull(
                comparison.classRankDelta?.let { d ->
                    val detail = if (comparison.baseClassRank != null && comparison.targetClassRank != null) {
                        "（${comparison.baseClassRank} → ${comparison.targetClassRank}）"
                    } else ""
                    "${rankDeltaText("班排", d)}$detail"
                },
                comparison.categoryRankDelta?.let { d ->
                    val detail = if (comparison.baseCategoryRank != null && comparison.targetCategoryRank != null) {
                        "（${comparison.baseCategoryRank} → ${comparison.targetCategoryRank}）"
                    } else ""
                    "${rankDeltaText("類排", d)}$detail"
                },
            )
            if (rankTexts.isNotEmpty()) {
                Text(
                    text = rankTexts.joinToString(" ・ "),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                )
            }
        }
    }
}

@Composable
private fun ExamPairSubjectRow(
    diff: ExamPairSubjectDiff,
    index: Int,
    count: Int,
) {
    SegmentedListItem(
        onClick = {},
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = Modifier.fillMaxWidth(),
        supportingContent = {
            Column(
                modifier = Modifier.padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val scoreTransition = when {
                    diff.baseScore != null && diff.targetScore != null ->
                        "${"%.1f".format(diff.baseScore)} → ${"%.1f".format(diff.targetScore)}"
                    diff.targetScore != null -> "本次 ${"%.1f".format(diff.targetScore)}（前考無此科）"
                    else -> "分數資料不足"
                }
                Text(
                    text = scoreTransition,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val metaParts = buildList {
                    if (diff.baseClassAverage != null && diff.targetClassAverage != null) {
                        add("班均 ${"%.1f".format(diff.baseClassAverage)}→${"%.1f".format(diff.targetClassAverage)}")
                    }
                    diff.diffDelta?.let { dd ->
                        add("班均差 ${if (dd > 0.05) "+" else ""}${"%.1f".format(dd)}")
                    }
                    diff.classRankDelta?.let { rd ->
                        add(rankDeltaText("班排", rd))
                    }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (diff.baseSubjectName != null || diff.relativeInsight != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        diff.baseSubjectName?.let { oldName ->
                            SubjectMetaPill(
                                text = "對照 $oldName",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (diff.relativeInsight != null) {
                            val isGood = (diff.diffDelta ?: 0.0) > 0
                            val color = if (isGood) ScoreTheme.semanticColors.positive else ScoreTheme.semanticColors.warning
                            SubjectMetaPill(
                                text = diff.relativeInsight,
                                containerColor = color.copy(alpha = 0.14f),
                                contentColor = color,
                            )
                        }
                    }
                }
            }
        },
        trailingContent = {
            diff.scoreDelta?.let { delta ->
                val color = semanticDiffColor(delta)
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${if (delta > 0.05) "+" else if (delta < -0.05) "-" else ""}${"%.1f".format(abs(delta))}",
                        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                        color = color,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = "分",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) {
        Text(
            text = diff.subjectName,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExamRefSelectionSheet(
    title: String,
    structure: List<YearTermOption>,
    selectedRef: HistoryExamRef?,
    onSelect: (HistoryExamRef) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val orderedTerms = remember(structure) {
        structure.sortedWith(
            compareByDescending<YearTermOption> {
                parseYearTerm(it.value, "0", "0").first.toIntOrNull() ?: 0
            }.thenByDescending {
                parseYearTerm(it.value, "0", "0").second.toIntOrNull() ?: 0
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.75f)
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    OutlinedRoundedSymbol(icon = "close", contentDescription = "關閉")
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                orderedTerms.forEach { yearTerm ->
                    if (yearTerm.exams.isEmpty()) return@forEach
                    item(key = "cmp_header_${yearTerm.value}") {
                        Text(
                            text = yearTerm.text,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    val reversed = yearTerm.exams.asReversed()
                    itemsIndexed(reversed, key = { _, exam -> "cmp_${yearTerm.value}_${exam.value}" }) { idx, exam ->
                        val ref = HistoryExamRef(yearTerm, exam)
                        val isSelected = selectedRef?.yearValue == yearTerm.value && selectedRef.examValue == exam.value
                        SegmentedListItem(
                            onClick = { onSelect(ref) },
                            shapes = ListItemDefaults.segmentedShapes(index = idx, count = reversed.size),
                            colors = ListItemDefaults.segmentedColors(
                                containerColor = if (isSelected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                            ),
                            trailingContent = {
                                if (isSelected) {
                                    FilledRoundedSymbol("check", tint = MaterialTheme.colorScheme.primary, contentDescription = null)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(exam.text, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}
