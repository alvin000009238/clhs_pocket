package com.clhs.score.ui

import android.os.Bundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.clhs.score.data.SimulatorCredits
import com.clhs.score.data.SubjectScore
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.hasValidClassAverage
import com.clhs.score.data.requiredSimulatorAverage
import com.clhs.score.data.weightedAverageFor
import com.clhs.score.ui.navigation.navigationContentPadding
import com.clhs.score.ui.theme.PocketMotion
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.viewmodel.GradesUiState
import com.clhs.score.viewmodel.SimulatorCreditUiState
import com.clhs.score.viewmodel.simulatorCreditIdentity
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun scoreSimulatorUsesWideLayout(width: Dp): Boolean =
    gradesAdaptiveLayoutForWidth(width) != GradesAdaptiveLayout.SingleColumn

internal data class ScoreSimulatorEditorState(
    val adjustedScores: Map<String, Double>,
    val isCustomGroupEnabled: Boolean = false,
    val isTargetReversalEnabled: Boolean = false,
    val checkedSubjects: Set<String>,
    val lockedSubjects: Set<String> = emptySet(),
    val targetAverage: String = "",
)

internal val ScoreSimulatorEditorStateSaver = Saver<ScoreSimulatorEditorState, Bundle>(
    save = { state ->
        Bundle().apply {
            putStringArrayList("score_keys", ArrayList(state.adjustedScores.keys))
            putDoubleArray("score_values", state.adjustedScores.values.toDoubleArray())
            putBoolean("custom_group", state.isCustomGroupEnabled)
            putBoolean("target_reversal", state.isTargetReversalEnabled)
            putStringArrayList("checked_subjects", ArrayList(state.checkedSubjects))
            putStringArrayList("locked_subjects", ArrayList(state.lockedSubjects))
            putString("target_average", state.targetAverage)
        }
    },
    restore = { saved ->
        val scoreKeys = saved.getStringArrayList("score_keys")
        val scoreValues = saved.getDoubleArray("score_values")
        if (scoreKeys == null || scoreValues == null || scoreKeys.size != scoreValues.size) {
            null
        } else {
            ScoreSimulatorEditorState(
                adjustedScores = scoreKeys.indices.associate { scoreKeys[it] to scoreValues[it] },
                isCustomGroupEnabled = saved.getBoolean("custom_group"),
                isTargetReversalEnabled = saved.getBoolean("target_reversal"),
                checkedSubjects = saved.getStringArrayList("checked_subjects").orEmpty().toSet(),
                lockedSubjects = saved.getStringArrayList("locked_subjects").orEmpty().toSet(),
                targetAverage = saved.getString("target_average").orEmpty(),
            )
        }
    },
)

private enum class SimulatorMode(val label: String) {
    Free("自由試算"),
    TargetReversal("目標反推"),
    CustomGroup("自訂採計"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ScoreSimulatorScreen(
    state: GradesUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    creditState: SimulatorCreditUiState,
    onEditCredits: () -> Unit = {},
    focusSubject: String? = null,
    needsCreditAttention: Boolean = false,
) {
    val report = state.report
    if (report == null) {
        SubpageLayout(
            onBack = onBack,
            snackbarHost = { SwipeDismissibleSnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.surface,
        ) { padding ->
            Column(modifier = Modifier.padding(padding).padding(horizontal = 16.dp, vertical = 8.dp)) {
                EmptyAnalysisState("尚未載入成績資料。")
            }
        }
        return
    }

    val coroutineScope = rememberCoroutineScope()
    val initialScores = remember(report) {
        report.subjects.associate { cleanSubjectName(it.subjectName) to it.scoreValue }
    }
    val reportSubjects = remember(report) {
        report.subjects.mapTo(mutableSetOf()) { cleanSubjectName(it.subjectName) }
    }
    val reportIdentity = remember(state.studentNo, state.selectedYearValue, state.selectedExamValue, report) {
        simulatorCreditIdentity(state.studentNo, state.selectedYearValue, state.selectedExamValue, report) +
            report.subjects.joinToString("\u0000") { "${it.scoreDisplay}:${it.absent}:${it.cheating}" }
    }
    val scopedCreditState = creditState.takeIf {
        it.identity == simulatorCreditIdentity(state.studentNo, state.selectedYearValue, state.selectedExamValue, report)
    } ?: SimulatorCreditUiState(isLoading = true)
    val credits = scopedCreditState.appliedCredits

    var editorState by rememberSaveable(
        reportIdentity,
        stateSaver = ScoreSimulatorEditorStateSaver,
    ) {
        mutableStateOf(
            ScoreSimulatorEditorState(
                adjustedScores = initialScores,
                checkedSubjects = reportSubjects,
            ),
        )
    }
    val adjustedScores = editorState.adjustedScores
    val isCustomGroupEnabled = editorState.isCustomGroupEnabled
    val isTargetReversalEnabled = editorState.isTargetReversalEnabled
    val checkedSubjects = editorState.checkedSubjects
    val lockedSubjects = editorState.lockedSubjects
    val targetAverageStr = editorState.targetAverage
    val targetAverage = targetAverageStr.takeIf { it.matches(Regex("[0-9]{1,3}(\\.[0-9]{0,8})?")) }
        ?.toBigDecimalOrNull()?.takeIf { it >= BigDecimal.ZERO && it <= BigDecimal(100) }

    val activeMode = when {
        isTargetReversalEnabled -> SimulatorMode.TargetReversal
        isCustomGroupEnabled -> SimulatorMode.CustomGroup
        else -> SimulatorMode.Free
    }
    val activeSubjects = if (isCustomGroupEnabled) checkedSubjects else reportSubjects
    val currentAverage = remember(report, activeSubjects, credits) {
        weightedAverageFor(report.subjects, emptyMap(), activeSubjects, credits)
    }
    val adjustedAverage = remember(report, adjustedScores, activeSubjects, credits) {
        weightedAverageFor(report.subjects, adjustedScores, activeSubjects, credits)
    }
    val includedSubjects = report.subjects.filter { cleanSubjectName(it.subjectName) in activeSubjects }
    val activeCredits = credits.filterKeys { it in activeSubjects }
    val totalActiveCredits = remember(includedSubjects, activeCredits) {
        includedSubjects.sumOf { activeCredits[cleanSubjectName(it.subjectName)] ?: 1 }
    }
    val currentCalculation = remember(includedSubjects, activeCredits) {
        SimulatorCredits.calculate(includedSubjects, activeCredits)
    }
    val adjustedCalculation = remember(includedSubjects, adjustedScores, activeCredits) {
        val includedScores = adjustedScores.filterKeys { it in activeSubjects }
        if (includedScores.values.any { !it.isFinite() }) SimulatorCredits.Calculation(issue = SimulatorCredits.Issue.INVALID_SCORE)
        else SimulatorCredits.calculate(
            includedSubjects,
            activeCredits,
            includedScores.mapValues { BigDecimal.valueOf(it.value).setScale(8, RoundingMode.HALF_UP) },
        )
    }
    val calculationAvailable = credits.isNotEmpty() &&
        currentCalculation.issue == null && adjustedCalculation.issue == null

    // Maintain exact cleaned subject name matching contract for historical personal-best record.
    val historyMaxMin = remember(state.simulatorHistoryReports, report) {
        val reportSubjectKeys = report.subjects.mapTo(mutableSetOf()) { cleanSubjectName(it.subjectName) }
        val map = mutableMapOf<String, Pair<Double, Double>>()
        state.simulatorHistoryReports.forEach { historyReport ->
            historyReport.subjects.forEach { subject ->
                val key = cleanSubjectName(subject.subjectName)
                if (key in reportSubjectKeys) {
                    val score = subject.scoreValue
                    val range = map[key]
                    map[key] = if (range == null) score to score else minOf(range.first, score) to maxOf(range.second, score)
                }
            }
        }
        map
    }

    val listState = rememberLazyListState()
    val focusedKey = remember(focusSubject) { focusSubject?.let(::cleanSubjectName) }

    var showMoreMenu by rememberSaveable { mutableStateOf(false) }
    val overflowMenu = rememberPocketOverflowMenuState { showMoreMenu = it }
    var editingSubjectKey by rememberSaveable { mutableStateOf<String?>(null) }

    val resetAll: () -> Unit = {
        val previousState = editorState
        editorState = editorState.copy(
            adjustedScores = initialScores,
            checkedSubjects = reportSubjects,
            lockedSubjects = emptySet(),
        )
        coroutineScope.launch {
            if (
                snackbarHostState.showSnackbar(
                    message = "已恢復所有科目",
                    actionLabel = "復原",
                    duration = SnackbarDuration.Short,
                ) == SnackbarResult.ActionPerformed
            ) {
                editorState = previousState
            }
        }
    }

    editingSubjectKey?.let { editKey ->
        val subject = report.subjects.firstOrNull { cleanSubjectName(it.subjectName) == editKey }
        if (subject != null) {
            ScoreDirectInputDialog(
                subjectName = editKey,
                originalScore = subject.scoreValue,
                currentScore = adjustedScores[editKey] ?: subject.scoreValue,
                onConfirm = { newScore ->
                    editorState = editorState.copy(adjustedScores = adjustedScores + (editKey to newScore))
                    editingSubjectKey = null
                },
                onReset = {
                    editorState = editorState.copy(adjustedScores = adjustedScores + (editKey to subject.scoreValue))
                    editingSubjectKey = null
                },
                onDismiss = { editingSubjectKey = null },
            )
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wideLayout = scoreSimulatorUsesWideLayout(maxWidth)
        val useTwoColumns = maxWidth >= 760.dp
        val horizontalInset = if (maxWidth < 360.dp) 12.dp else 16.dp
        val summaryMaxWidth = if (wideLayout) 520.dp else maxWidth
        val density = LocalDensity.current
        var summaryHeight by remember { mutableStateOf(0.dp) }

        LaunchedEffect(focusedKey, report.subjects.size, useTwoColumns) {
            if (focusedKey != null) {
                val idx = report.subjects.indexOfFirst { cleanSubjectName(it.subjectName) == focusedKey }
                if (idx >= 0) {
                    val headerItems = 1 + if (isTargetReversalEnabled || isCustomGroupEnabled) 1 else 0
                    val rowIdx = if (useTwoColumns) idx / 2 else idx
                    listState.animateScrollToItem(rowIdx + headerItems)
                }
            }
        }

        FloatingSubpageLayout(
            onBack = onBack,
            contentMaxWidth = if (useTwoColumns) 1040.dp else 840.dp,
            actions = {
                Box {
                    PocketCircleIconButton(
                        icon = "more_vert",
                        contentDescription = "模擬器選項",
                        onClick = { showMoreMenu = true },
                        modifier = Modifier.pocketOverflowMenuAnchor(overflowMenu),
                    )
                    PocketOverflowDropdownMenu(
                        state = overflowMenu,
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                    ) {
                        PocketOverflowMenuItem(
                            text = { Text("學分設定") },
                            leadingIcon = { OutlinedRoundedSymbol("school", contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                onEditCredits()
                            },
                        )
                        PocketOverflowMenuItem(
                            text = { Text("恢復全部") },
                            leadingIcon = { OutlinedRoundedSymbol("refresh", contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                resetAll()
                            },
                        )
                    }
                }
            },
            snackbarHost = {
                Box(Modifier.padding(bottom = summaryHeight + 24.dp)) {
                    SwipeDismissibleSnackbarHost(snackbarHostState)
                }
            },
        ) { pagePadding ->
            Box(Modifier.fillMaxSize().consumeWindowInsets(pagePadding)) {
                val subjectRows = remember(report.subjects, useTwoColumns) {
                    if (useTwoColumns) report.subjects.chunked(2) else report.subjects.map(::listOf)
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = readingContentPadding(
                        navigationContentPadding(
                            PaddingValues(
                                start = horizontalInset,
                                end = horizontalInset,
                                top = pagePadding.calculateTopPadding() + 8.dp,
                                bottom = pagePadding.calculateBottomPadding() + summaryHeight + 28.dp,
                            ),
                        ),
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    state = listState,
                ) {
                    item(key = "sim_header") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "成績模擬器",
                                style = MaterialTheme.typography.headlineSmallEmphasized,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                SimulatorMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = activeMode == mode,
                                        onClick = hapticClick {
                                            editorState = when (mode) {
                                                SimulatorMode.Free -> editorState.copy(
                                                    isTargetReversalEnabled = false,
                                                    isCustomGroupEnabled = false,
                                                    lockedSubjects = emptySet(),
                                                )
                                                SimulatorMode.TargetReversal -> editorState.copy(
                                                    isTargetReversalEnabled = true,
                                                    isCustomGroupEnabled = false,
                                                )
                                                SimulatorMode.CustomGroup -> editorState.copy(
                                                    isCustomGroupEnabled = true,
                                                    isTargetReversalEnabled = false,
                                                    lockedSubjects = emptySet(),
                                                )
                                            }
                                        },
                                        label = { Text(mode.label) },
                                    )
                                }
                            }
                            if (!calculationAvailable) {
                                Text(
                                    text = when {
                                        scopedCreditState.isLoading -> "學分載入中…"
                                        credits.isEmpty() -> "學分尚未載入"
                                        else -> "尚無完整成績"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (isTargetReversalEnabled || isCustomGroupEnabled) {
                        item(key = "sim_mode_panel") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(animationSpec = PocketMotion.contentReflow()),
                            ) {
                                AnimatedVisibility(visible = isTargetReversalEnabled) {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.large,
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            OutlinedTextField(
                                                value = targetAverageStr,
                                                onValueChange = { if (it.length <= 12) editorState = editorState.copy(targetAverage = it) },
                                                label = { Text("目標平均") },
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                modifier = Modifier.weight(1f),
                                                singleLine = true,
                                            )
                                            Button(
                                                onClick = {
                                                    val targetAvg = targetAverage ?: return@Button
                                                    val activeList = report.subjects.filter { cleanSubjectName(it.subjectName) in activeSubjects }
                                                    val totalWeights = activeList.sumOf { credits[cleanSubjectName(it.subjectName)] ?: 1 }
                                                    val targetTotalPoints = targetAvg * BigDecimal(totalWeights)

                                                    val lockedList = activeList.filter { cleanSubjectName(it.subjectName) in lockedSubjects }
                                                    val lockedPoints = lockedList.fold(BigDecimal.ZERO) { total, subject ->
                                                        val name = cleanSubjectName(subject.subjectName)
                                                        total + BigDecimal.valueOf(adjustedScores[name] ?: subject.scoreValue) *
                                                            BigDecimal(credits[name] ?: 1)
                                                    }
                                                    val unlockedList = activeList.filter { cleanSubjectName(it.subjectName) !in lockedSubjects }
                                                    val neededAvg = requiredSimulatorAverage(
                                                        targetTotalPoints = targetTotalPoints,
                                                        lockedPoints = lockedPoints,
                                                        unlockedCredits = unlockedList.sumOf { credits[cleanSubjectName(it.subjectName)] ?: 1 },
                                                    )?.toDouble()

                                                    if (neededAvg != null) {
                                                        if (neededAvg > 100.0) {
                                                            coroutineScope.launch {
                                                                snackbarHostState.showSnackbar("未鎖定科目全滿分仍無法達標")
                                                            }
                                                            return@Button
                                                        }
                                                        val newScores = adjustedScores.toMutableMap()
                                                        unlockedList.forEach { subject ->
                                                            newScores[cleanSubjectName(subject.subjectName)] = neededAvg.coerceIn(0.0, 100.0)
                                                        }
                                                        editorState = editorState.copy(adjustedScores = newScores)
                                                    } else {
                                                        coroutineScope.launch {
                                                            snackbarHostState.showSnackbar("沒有可調整的科目，請先解除鎖定")
                                                        }
                                                    }
                                                },
                                                enabled = calculationAvailable && targetAverage != null,
                                                shapes = ButtonDefaults.shapes(),
                                            ) {
                                                Text("反推")
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(visible = isCustomGroupEnabled) {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.large,
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = "已採計 ${checkedSubjects.size}/${reportSubjects.size}",
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            AssistChip(
                                                onClick = hapticClick { editorState = editorState.copy(checkedSubjects = reportSubjects) },
                                                label = { Text("全選") },
                                            )
                                            AssistChip(
                                                onClick = hapticClick {
                                                    val core = reportSubjects.filter { name ->
                                                        listOf("國文", "國語文", "英文", "英語文", "數學").any(name::contains)
                                                    }.toSet().ifEmpty { reportSubjects }
                                                    editorState = editorState.copy(checkedSubjects = core)
                                                },
                                                label = { Text("國英數") },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    itemsIndexed(
                        items = subjectRows,
                        key = { _, row -> "sim_row_${row.joinToString("_") { cleanSubjectName(it.subjectName) }}" },
                    ) { _, rowSubjects ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rowSubjects.forEach { subject ->
                                val subjectKey = cleanSubjectName(subject.subjectName)
                                val isFocused = subjectKey == focusedKey
                                val credit = credits[subjectKey] ?: 1
                                val gainPer10 = if (totalActiveCredits > 0 && subjectKey in activeSubjects) {
                                    10.0 * credit.toDouble() / totalActiveCredits.toDouble()
                                } else null

                                Card(
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(
                                            if (isFocused) {
                                                Modifier.border(
                                                    width = 1.5.dp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    shape = MaterialTheme.shapes.large,
                                                )
                                            } else Modifier,
                                        ),
                                    shape = MaterialTheme.shapes.large,
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                ) {
                                    Box(modifier = Modifier.padding(16.dp)) {
                                        SubjectScoreSlider(
                                            subject = subject,
                                            credit = credit,
                                            gainPer10Points = gainPer10,
                                            value = adjustedScores[subjectKey] ?: subject.scoreValue,
                                            isChecked = checkedSubjects.contains(subjectKey),
                                            onCheckedChange = { checked ->
                                                editorState = editorState.copy(
                                                    checkedSubjects = if (checked) checkedSubjects + subjectKey else checkedSubjects - subjectKey,
                                                )
                                            },
                                            showCheckbox = isCustomGroupEnabled,
                                            isLocked = lockedSubjects.contains(subjectKey),
                                            onLockedChange = { locked ->
                                                editorState = editorState.copy(
                                                    lockedSubjects = if (locked) lockedSubjects + subjectKey else lockedSubjects - subjectKey,
                                                )
                                            },
                                            showLock = isTargetReversalEnabled,
                                            historyMax = historyMaxMin[subjectKey]?.second,
                                            onValueChange = { score ->
                                                editorState = editorState.copy(adjustedScores = adjustedScores + (subjectKey to score))
                                            },
                                            onClickScore = { editingSubjectKey = subjectKey },
                                            onResetSubject = {
                                                editorState = editorState.copy(adjustedScores = adjustedScores + (subjectKey to subject.scoreValue))
                                            },
                                        )
                                    }
                                }
                            }
                            if (useTwoColumns && rowSubjects.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 16.dp, end = 16.dp, bottom = pagePadding.calculateBottomPadding() + 8.dp)
                        .widthIn(max = summaryMaxWidth),
                ) {
                    SimulatorSummaryCard(
                        available = calculationAvailable,
                        currentAverage = currentAverage,
                        currentTotal = currentCalculation.weightedTotal?.stripTrailingZeros()?.toPlainString() ?: "--",
                        adjustedAverage = adjustedAverage,
                        adjustedTotal = adjustedCalculation.weightedTotal?.stripTrailingZeros()?.toPlainString() ?: "--",
                        needsCreditAttention = needsCreditAttention || (!scopedCreditState.isLoading && credits.isEmpty()),
                        onEditCredits = onEditCredits,
                        modifier = Modifier.onSizeChanged { summaryHeight = with(density) { it.height.toDp() } },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScoreDirectInputDialog(
    subjectName: String,
    originalScore: Double,
    currentScore: Double,
    onConfirm: (Double) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(currentScore) { mutableStateOf(formatSimulatorScore(currentScore)) }
    val parsed = text.toDoubleOrNull()?.takeIf { it in 0.0..100.0 && it.isFinite() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("輸入 $subjectName 分數") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "原始 ${formatSimulatorScore(originalScore)}（0–100）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 8) text = it },
                    label = { Text("分數") },
                    isError = text.isNotBlank() && parsed == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null,
                onClick = { parsed?.let(onConfirm) },
            ) { Text("套用") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onReset) { Text("還原") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
private fun SimulatorSummaryCard(
    available: Boolean,
    currentAverage: Double,
    currentTotal: String,
    adjustedAverage: Double,
    adjustedTotal: String,
    needsCreditAttention: Boolean,
    onEditCredits: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val contentColor = MaterialTheme.colorScheme.onSurface
    val changedValueColor = MaterialTheme.colorScheme.primary
    val totalContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val secondaryContentColor = MaterialTheme.colorScheme.onSurfaceVariant
    val delta = adjustedAverage - currentAverage
    val isAdjusted = abs(delta) > 0.005 || adjustedTotal != currentTotal

    Card(
        modifier = modifier.fillMaxWidth().pocketFloatingShadow(MaterialTheme.shapes.largeIncreased),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SummaryMetricColumn(
                    available = available,
                    modifier = Modifier.weight(1f),
                    label = "原始平均",
                    average = currentAverage,
                    total = currentTotal,
                    valueColor = contentColor,
                    pillContainerColor = totalContainerColor,
                    pillContentColor = secondaryContentColor,
                )

                if (available && abs(delta) > 0.005) {
                    val deltaColor = semanticDiffColor(delta)
                    Surface(shape = CircleShape, color = deltaColor.copy(alpha = 0.14f)) {
                        Text(
                            text = "${if (delta > 0) "+" else ""}${"%.2f".format(delta)}",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = deltaColor,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        OutlinedRoundedSymbol(
                            icon = "arrow_forward",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            contentDescription = null,
                        )
                    }
                }

                SummaryMetricColumn(
                    available = available,
                    modifier = Modifier.weight(1f),
                    label = "模擬平均",
                    average = adjustedAverage,
                    total = adjustedTotal,
                    valueColor = if (isAdjusted) changedValueColor else contentColor,
                    pillContainerColor = if (isAdjusted) changedValueColor.copy(alpha = 0.12f) else totalContainerColor,
                    pillContentColor = if (isAdjusted) changedValueColor else secondaryContentColor,
                )
            }

            if (needsCreditAttention) {
                Surface(
                    onClick = hapticClick(onEditCredits),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedRoundedSymbol("warning", size = 16.dp, tint = ScoreTheme.semanticColors.warning, contentDescription = null)
                        Text(
                            text = "學分待確認",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedRoundedSymbol("keyboard_arrow_right", size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryMetricColumn(
    available: Boolean,
    label: String,
    average: Double,
    total: String,
    valueColor: Color,
    pillContainerColor: Color,
    pillContentColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = if (available) "%.2f".format(average) else "--",
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = valueColor,
        )
        Text(
            modifier = Modifier
                .background(pillContainerColor, CircleShape)
                .padding(horizontal = 10.dp, vertical = 3.dp),
            text = "總分 ${if (available) total else "--"}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = pillContentColor,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeDismissibleSnackbarHost(snackbarHostState: SnackbarHostState) {
    SnackbarHost(snackbarHostState) { snackbarData ->
        key(snackbarData) {
            val dismissState = rememberSwipeToDismissBoxState()
            LaunchedEffect(dismissState.currentValue) {
                if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                    snackbarData.dismiss()
                }
            }
            SwipeToDismissBox(state = dismissState, backgroundContent = {}) {
                Snackbar(snackbarData)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SubjectScoreSlider(
    subject: SubjectScore,
    credit: Int,
    gainPer10Points: Double?,
    value: Double,
    isChecked: Boolean = true,
    onCheckedChange: (Boolean) -> Unit = {},
    showCheckbox: Boolean = false,
    isLocked: Boolean = false,
    onLockedChange: (Boolean) -> Unit = {},
    showLock: Boolean = false,
    historyMax: Double? = null,
    onValueChange: (Double) -> Unit,
    onClickScore: () -> Unit,
    onResetSubject: () -> Unit,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val subjectName = cleanSubjectName(subject.subjectName)
    val diff = value - subject.scoreValue
    var lastDispatchedScore by remember(subject.subjectName, value) { mutableDoubleStateOf(value) }

    fun updateScore(score: Double, haptic: Boolean = false) {
        val roundedScore = BigDecimal.valueOf(score.coerceIn(0.0, 100.0)).setScale(8, RoundingMode.HALF_UP).toDouble()
        if (roundedScore == lastDispatchedScore) return
        if (haptic) hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
        lastDispatchedScore = roundedScore
        onValueChange(roundedScore)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showCheckbox) {
                Checkbox(
                    checked = isChecked,
                    onCheckedChange = onCheckedChange,
                    colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "${subjectName}納入試算" },
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            if (showLock) {
                IconToggleButton(
                    checked = isLocked,
                    onCheckedChange = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLockedChange(it)
                    },
                    modifier = Modifier.size(48.dp),
                    shapes = IconButtonDefaults.toggleableShapes(),
                ) {
                    OutlinedRoundedSymbol(
                        icon = if (isLocked) "lock" else "lock_open",
                        size = 20.dp,
                        contentDescription = if (isLocked) "解除鎖定${subjectName}分數" else "鎖定${subjectName}分數",
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
            }
            val isFailingNow = value < 60.0
            val isPersonalBest = historyMax != null && value > historyMax
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = subjectName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isFailingNow || isPersonalBest) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (isFailingNow) {
                            SubjectMetaPill(
                                text = "未及格",
                                containerColor = ScoreTheme.semanticColors.negative.copy(alpha = 0.14f),
                                contentColor = ScoreTheme.semanticColors.negative,
                            )
                        }
                        if (isPersonalBest) {
                            Surface(
                                shape = CircleShape,
                                color = ScoreTheme.semanticColors.positive.copy(alpha = 0.14f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    OutlinedRoundedSymbol(
                                        icon = "workspace_premium",
                                        size = 12.dp,
                                        tint = ScoreTheme.semanticColors.positive,
                                        contentDescription = null,
                                    )
                                    Text(
                                        text = "破紀錄 · 前高 ${"%.0f".format(historyMax)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = ScoreTheme.semanticColors.positive,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    text = buildString {
                        append("$credit 學分")
                        gainPer10Points?.let { append(" · 每 +10 分總均 +${"%.2f".format(it)}") }
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (abs(diff) < 0.000000005) {
                        "原始 ${subject.scoreDisplay.ifBlank { "--" }}｜班均 ${subject.classAverageDisplay.ifBlank { "--" }}"
                    } else {
                        "原始 ${subject.scoreDisplay.ifBlank { "--" }}｜調整 ${if (diff >= 0) "+" else ""}${formatSimulatorScore(diff)} 分"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = if (abs(diff) < 0.000000005) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
            }
            TextButton(
                modifier = Modifier.semantics {
                    contentDescription = "目前調整分數 ${formatSimulatorScore(value)}，點擊輸入分數"
                },
                onClick = hapticClick(onClickScore),
                shapes = ButtonDefaults.shapes(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = formatSimulatorScore(value),
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (isFailingNow) ScoreTheme.semanticColors.negative else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    OutlinedRoundedSymbol(
                        icon = "edit",
                        size = 14.dp,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        contentDescription = null,
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ScoreStepButton(
                label = "-",
                contentDescription = "${subjectName}減少 1 分",
                onClick = { updateScore(value - 1.0, haptic = true) },
            )
            SimulatorScoreSlider(
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "${subjectName}分數，可調整 0 到 100"
                        stateDescription = "${formatSimulatorScore(value)} 分"
                    },
                value = value.toFloat(),
                onValueChange = { updateScore(it.roundToInt().toDouble(), haptic = true) },
            )
            ScoreStepButton(
                label = "+",
                contentDescription = "${subjectName}增加 1 分",
                onClick = { updateScore(value + 1.0, haptic = true) },
            )
        }

        val showPassShortcut = value < 59.95
        val showAvgShortcut = subject.hasValidClassAverage() && value < subject.classAverageValue - 0.5
        val showResetShortcut = abs(diff) >= 0.05
        if (showPassShortcut || showAvgShortcut || showResetShortcut) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (showPassShortcut) {
                    AssistChip(
                        onClick = hapticClick { updateScore(60.0, haptic = true) },
                        label = { Text("補至 60") },
                    )
                }
                if (showAvgShortcut) {
                    AssistChip(
                        onClick = hapticClick { updateScore(subject.classAverageValue.roundToInt().toDouble(), haptic = true) },
                        label = { Text("拉至班均 ${"%.0f".format(subject.classAverageValue)}") },
                    )
                }
                if (showResetShortcut) {
                    AssistChip(
                        onClick = hapticClick(onResetSubject),
                        label = { Text("還原 ${formatSimulatorScore(subject.scoreValue)}") },
                    )
                }
            }
        }
    }
}

private fun formatSimulatorScore(value: Double): String =
    BigDecimal.valueOf(value).setScale(8, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SimulatorScoreSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val sliderState = remember { SliderState(value = value, trackRange = 0f..100f) }
    sliderState.value = value

    Slider(
        modifier = modifier,
        state = sliderState,
        onValueChange = onValueChange,
        colors = SliderDefaults.colors(
            thumbColor = primary,
            activeTrackColor = primary,
            inactiveTrackColor = primary.copy(alpha = 0.22f),
        ),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScoreStepButton(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapesFor(48.dp),
        modifier = Modifier
            .width(48.dp)
            .height(48.dp)
            .semantics { this.contentDescription = contentDescription },
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
private fun EmptyAnalysisState(message: String) {
    Text(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.medium)
            .padding(12.dp),
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
