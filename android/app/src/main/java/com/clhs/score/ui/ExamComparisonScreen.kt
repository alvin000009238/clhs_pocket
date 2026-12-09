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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clhs.score.data.ExamPairComparison
import com.clhs.score.data.ExamPairSubjectDiff
import com.clhs.score.data.HistoryExamRef
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.parseYearTerm
import com.clhs.score.data.rankDeltaText
import com.clhs.score.ui.navigation.navigationContentPadding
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
    val structure by viewModel.gradesStructureState.collectAsStateWithLifecycle()
    ExamComparisonContent(
        state = state,
        structure = structure,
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
        val filtered = if (onlyCommon) all.filter { it.isInBase && it.isInTarget } else all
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
                item(key = "comparison-title", contentType = "header") {
                    Text(
                        text = "兩次段考對比",
                        style = MaterialTheme.typography.headlineSmallEmphasized,
                    )
                }

                item(key = "comparison-picker", contentType = "picker") {
                    ExamPairPickerRow(
                        baseLabel = state.baseRef?.let(::formatExamRefLabel) ?: "選擇基準",
                        targetLabel = state.targetRef?.let(::formatExamRefLabel) ?: "選擇對照",
                        enabled = structure.isNotEmpty() && !state.isLoading,
                        comparison = state.comparison.takeUnless { state.isLoading || state.errorMessage != null },
                        onPickBase = { pickingTarget = false },
                        onPickTarget = { pickingTarget = true },
                        onSwap = onSwap,
                    )
                }

                when {
                    state.isLoading -> item(key = "comparison-loading", contentType = "loading") {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(180.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            LoadingIndicator()
                        }
                    }

                    state.errorMessage != null -> item(key = "comparison-error", contentType = "error") {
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
                        item(key = "comparison-controls", contentType = "controls") {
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
                            item(key = "comparison-empty", contentType = "empty") {
                                Text(
                                    text = if (onlyCommon) "沒有共同科目" else "沒有科目資料",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        } else if (useTwoColumns) {
                            itemsIndexed(
                                items = diffRows,
                                key = { index, row -> "pair:$index:${row.firstOrNull()?.subjectName.orEmpty()}" },
                                contentType = { _, _ -> "subject-row-pair" },
                            ) { _, row ->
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
                            item(key = "comparison-single-column-list", contentType = "subject-list") {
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
            unavailableRef = if (isTarget) state.baseRef else state.targetRef,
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
    comparison: ExamPairComparison?,
    onPickBase: () -> Unit,
    onPickTarget: () -> Unit,
    onSwap: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (comparison != null) {
                Text(
                    text = "加權平均",
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                comparison.averageDelta?.let { delta ->
                    Text(
                        text = when {
                            delta > 0.005 -> "增加 %.2f 分".format(delta)
                            delta < -0.005 -> "減少 %.2f 分".format(abs(delta))
                            else -> "持平"
                        },
                        modifier = Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = semanticDiffColor(delta),
                    )
                }
            }
            IconButton(
                onClick = hapticClick(onSwap),
                enabled = enabled,
                shapes = IconButtonDefaults.shapes(),
            ) {
                OutlinedRoundedSymbol("swap_horiz", size = 22.dp, contentDescription = "對調兩次段考")
            }
        }

        val base: @Composable (Modifier) -> Unit = { modifier ->
            ExamSlotButton(
                caption = "基準",
                label = baseLabel,
                score = comparison?.let { it.baseAverage?.let { score -> "%.2f".format(score) } ?: "--" },
                enabled = enabled,
                background = colors.tertiaryContainer,
                foreground = colors.onTertiaryContainer,
                onClick = onPickBase,
                modifier = modifier,
            )
        }
        val target: @Composable (Modifier) -> Unit = { modifier ->
            ExamSlotButton(
                caption = "對照",
                label = targetLabel,
                score = comparison?.let { it.targetAverage?.let { score -> "%.2f".format(score) } ?: "--" },
                enabled = enabled,
                background = colors.primaryContainer,
                foreground = colors.onPrimaryContainer,
                onClick = onPickTarget,
                modifier = modifier,
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 290.dp * density.fontScale) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    base(Modifier.fillMaxWidth())
                    target(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    base(Modifier.weight(1f).fillMaxHeight())
                    target(Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        if (comparison != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                comparison.classRankDelta?.let { delta ->
                    ExamRankChange("班排", delta, comparison.baseClassRank, comparison.targetClassRank)
                }
                comparison.categoryRankDelta?.let { delta ->
                    ExamRankChange("類排", delta, comparison.baseCategoryRank, comparison.targetCategoryRank)
                }
            }
        }
    }
}

@Composable
private fun ExamSlotButton(
    caption: String,
    label: String,
    score: String?,
    enabled: Boolean,
    background: Color,
    foreground: Color,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    FilledTonalButton(
        onClick = hapticClick(onClick),
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = background, contentColor = foreground),
        shapes = ButtonDefaults.shapes(
            shape = MaterialTheme.shapes.large,
            pressedShape = MaterialTheme.shapes.small,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(caption, style = MaterialTheme.typography.labelMedium)
                OutlinedRoundedSymbol("keyboard_arrow_down", size = 18.dp, contentDescription = null)
            }
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (score != null) {
                Text(
                    score,
                    style = MaterialTheme.typography.headlineMediumEmphasized.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun ExamRankChange(label: String, delta: Int, base: Int?, target: Int?) {
    val hasRanks = base != null && target != null
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (hasRanks) {
            Text(
                text = "$label $base → $target",
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            )
        }
        Text(
            text = rankDeltaText(if (hasRanks) "" else label, delta),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ExamPairSubjectRow(
    diff: ExamPairSubjectDiff,
    index: Int,
    count: Int,
) {
    val scoreTransition = when {
        diff.baseScore != null && diff.targetScore != null ->
            "%.1f → %.1f".format(diff.baseScore, diff.targetScore)
        !diff.isInTarget -> diff.baseScore?.let { "僅基準有此科 · %.1f".format(it) } ?: "僅基準有此科"
        !diff.isInBase -> diff.targetScore?.let { "僅對照有此科 · %.1f".format(it) } ?: "僅對照有此科"
        diff.baseScore != null -> "%.1f → 缺分".format(diff.baseScore)
        diff.targetScore != null -> "缺分 → %.1f".format(diff.targetScore)
        else -> "兩次皆缺分"
    }
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = diff.subjectName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    scoreTransition,
                    Modifier.padding(end = 12.dp),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                )
                diff.scoreDelta?.let { delta ->
                    Text(
                        text = "%+.1f 分".format(if (abs(delta) < 0.05) 0.0 else delta),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = semanticDiffColor(delta),
                    )
                }
            }
            if (diff.baseClassAverage != null && diff.targetClassAverage != null) {
                ComparisonSubjectMetric("班級平均", "%.1f → %.1f".format(diff.baseClassAverage, diff.targetClassAverage))
            }
            diff.diffDelta?.let { delta ->
                ComparisonSubjectMetric("相對班均變化", "%+.1f 分".format(if (abs(delta) < 0.05) 0.0 else delta))
            }
            diff.classRankDelta?.let { delta ->
                ComparisonSubjectMetric("班級排名", rankDeltaText("", delta))
            }
            diff.baseSubjectName?.let { ComparisonSubjectMetric("基準科名", it) }
        }
    }
}

@Composable
private fun ComparisonSubjectMetric(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun ExamRefSelectionSheet(
    title: String,
    structure: List<YearTermOption>,
    selectedRef: HistoryExamRef?,
    unavailableRef: HistoryExamRef?,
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
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                orderedTerms.forEach { yearTerm ->
                    if (yearTerm.exams.isEmpty()) return@forEach
                    item(key = "cmp_header_${yearTerm.value}") {
                        Text(
                            text = yearTerm.text,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(
                                start = 4.dp,
                                top = if (yearTerm == orderedTerms.firstOrNull()) 0.dp else 12.dp,
                                end = 4.dp,
                                bottom = 4.dp,
                            ),
                        )
                    }
                    val reversed = yearTerm.exams.asReversed()
                    itemsIndexed(
                        items = reversed,
                        key = { _, exam -> "cmp_${yearTerm.value}_${exam.value}" },
                        contentType = { _, _ -> "exam-option" },
                    ) { idx, exam ->
                        val ref = HistoryExamRef(yearTerm, exam)
                        val isSelected = selectedRef?.yearValue == yearTerm.value && selectedRef.examValue == exam.value
                        SegmentedListItem(
                            onClick = { onSelect(ref) },
                            enabled = ref.yearValue != unavailableRef?.yearValue || ref.examValue != unavailableRef.examValue,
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
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { selected = isSelected },
                        ) {
                            Text(exam.text, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}
