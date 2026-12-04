package com.clhs.score.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clhs.score.data.GradeReport
import com.clhs.score.data.SimulatorCredits
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.viewmodel.SimulatorCreditUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SimulatorCreditSheet(
    report: GradeReport,
    state: SimulatorCreditUiState,
    onEdit: (String, String) -> Unit,
    onToggleFixed: (String) -> Unit,
    onInfer: () -> Unit,
    onCandidate: (Int) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val saving by rememberUpdatedState(state.isSaving)
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = { it != SheetValue.Hidden || !saving },
    )
    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = sheetState,
        sheetGesturesEnabled = !saving,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("學分設定", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss, enabled = !saving) {
                    OutlinedRoundedSymbol("close", contentDescription = "關閉學分設定")
                }
            }
            SimulatorCreditPanel(report, state, onEdit, onToggleFixed, onInfer, onCandidate, onSave, onReset, onRetry)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SimulatorCreditPanel(
    report: GradeReport,
    state: SimulatorCreditUiState,
    onEdit: (String, String) -> Unit,
    onToggleFixed: (String) -> Unit,
    onInfer: () -> Unit,
    onCandidate: (Int) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
    onRetry: () -> Unit,
) {
    if (!state.isLoaded) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.isLoading) {
                Text("正在載入這次考試的學分…", style = MaterialTheme.typography.bodyMedium)
            } else {
                state.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = onRetry, shapes = ButtonDefaults.shapes()) { Text("重新載入") }
                if (state.canRestoreDefaults) {
                    TextButton(onClick = onReset, shapes = ButtonDefaults.shapes()) { Text("恢復預設") }
                }
            }
        }
        return
    }
    var showInference by rememberSaveable(state.identity) { mutableStateOf(false) }
    val credits = state.credits
    val verification = remember(report, credits) {
        credits?.let { SimulatorCredits.verify(report.subjects, report.examSummary, it) }
    }
    val busy = state.isSaving
    val source = when {
        state.isInferring -> "推算中…"
        state.confirmed && state.source == "inferred" -> "推算・已確認"
        state.confirmed && state.source == "default" -> "預設・已儲存"
        state.confirmed -> "自訂・已儲存"
        state.source == "inferred" -> "推算・待確認"
        state.source == "manual" -> "自訂・未儲存"
        else -> "預設"
    }
    val canSave = !busy && !state.isInferring && credits != null &&
        SimulatorCredits.defaultCredits(report.subjects) != null && report.subjects.size <= 64
    val comparison = when {
        credits == null -> "學分需為 1～${SimulatorCredits.MAX_CREDITS} 的整數"
        verification?.status == SimulatorCredits.VerificationStatus.UNAVAILABLE -> "暫無法比對官方成績"
        verification?.status == SimulatorCredits.VerificationStatus.MISMATCH -> "與官方成績不符"
        else -> "與官方成績相符"
    }
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        credits?.values?.sum()?.let { "共 $it 學分" } ?: "本次學分",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text("$source · $comparison", style = MaterialTheme.typography.bodySmall)
                    val officialTotal = report.examSummary?.totalScoreDisplay?.ifBlank { "--" } ?: "--"
                    val officialAverage = report.examSummary?.averageScoreDisplay?.ifBlank { "--" } ?: "--"
                    val computedTotal = verification?.calculation?.weightedTotal?.stripTrailingZeros()?.toPlainString() ?: "--"
                    val computedAverage = verification?.calculation?.weightedAverage
                        ?.setScale(2, java.math.RoundingMode.HALF_UP)?.toPlainString() ?: "--"
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val stacked = maxWidth < 205.dp * LocalDensity.current.fontScale
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!stacked) CreditComparisonRow("", "加權總分", "平均", stacked = false)
                            CreditComparisonRow("官方", officialTotal, officialAverage, stacked)
                            CreditComparisonRow("試算", computedTotal, computedAverage, stacked)
                        }
                    }
                }
            }
            if (!state.confirmed) state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { showInference = !showInference }, shapes = ButtonDefaults.shapes()) {
                Text(when {
                    showInference -> "收合推算"
                    state.candidates.size > 1 -> "比較方案（${state.candidates.size}）"
                    else -> "推算學分"
                })
            }
            if (showInference) {
                TextButton(onClick = onInfer, enabled = !busy && !state.isInferring, shapes = ButtonDefaults.shapes()) {
                    Text(if (state.isInferring) "推算中…" else if (state.fixedSubjects.isEmpty()) "重新推算" else "依固定學分推算")
                }
                state.inferenceMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (state.candidates.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.candidates.forEachIndexed { index, candidate ->
                            FilterChip(
                                selected = candidate == credits,
                                onClick = { if (candidate != credits) onCandidate(index) },
                                enabled = !busy && !state.isInferring,
                                label = { Text("方案 ${index + 1}") },
                            )
                        }
                    }
                }
            }
            Text("各科合計學分", style = MaterialTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.inputs.forEach { (subject, value) ->
                    val label = report.subjects.firstOrNull { cleanSubjectName(it.subjectName) == subject }?.displayName ?: subject
                    CreditSubjectRow(
                        label = label,
                        credits = value.toIntOrNull(),
                        onSelect = { onEdit(subject, it.toString()) },
                        enabled = !busy,
                        showFixed = showInference,
                        fixed = subject in state.fixedSubjects,
                        onToggleFixed = { onToggleFixed(subject) },
                    )
                }
            }
        }

        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                state.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onReset, enabled = !busy, shapes = ButtonDefaults.shapes()) {
                        Text("恢復預設")
                    }
                    Button(onClick = onSave, enabled = canSave, shapes = ButtonDefaults.shapes()) {
                        Text(if (state.isSaving) "儲存中…" else "儲存")
                    }
                }
            }
        }
    }
}

@Composable
private fun CreditSubjectRow(
    label: String,
    credits: Int?,
    onSelect: (Int) -> Unit,
    enabled: Boolean,
    showFixed: Boolean,
    fixed: Boolean,
    onToggleFixed: () -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            val pickerWidth = 192.dp
            val stacked = maxWidth < pickerWidth + 100.dp * LocalDensity.current.fontScale || showFixed
            val name: @Composable (Modifier) -> Unit = { modifier ->
                Text(label, modifier, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            val options: @Composable (Modifier) -> Unit = { modifier ->
                SingleChoiceSegmentedButtonRow(modifier) {
                    for (credit in 1..SimulatorCredits.MAX_CREDITS) {
                        SegmentedButton(
                            selected = credit == credits,
                            onClick = { if (credit != credits) onSelect(credit) },
                            enabled = enabled,
                            shape = SegmentedButtonDefaults.itemShape(credit - 1, SimulatorCredits.MAX_CREDITS),
                            icon = {},
                            modifier = Modifier.semantics { contentDescription = "$label $credit 學分" },
                        ) { Text(credit.toString()) }
                    }
                }
            }
            if (stacked) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        name(Modifier.weight(1f).padding(vertical = 8.dp))
                        if (showFixed) {
                            IconToggleButton(checked = fixed, onCheckedChange = { onToggleFixed() }, enabled = enabled) {
                                OutlinedRoundedSymbol(
                                    icon = if (fixed) "lock" else "lock_open",
                                    contentDescription = if (fixed) "解除固定${label}學分" else "固定${label}學分",
                                )
                            }
                        }
                    }
                    options(Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    name(Modifier.weight(1f))
                    options(Modifier.width(pickerWidth))
                }
            }
        }
    }
}

@Composable
private fun CreditComparisonRow(label: String, total: String, average: String, stacked: Boolean) {
    if (stacked) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text("加權總分 $total", style = MaterialTheme.typography.bodySmall)
            Text("平均 $average", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(0.7f), style = MaterialTheme.typography.bodySmall)
        Text(total, Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
        Text(average, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
    }
}
