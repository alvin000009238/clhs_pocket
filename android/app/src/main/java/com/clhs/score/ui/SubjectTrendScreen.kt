package com.clhs.score.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.getSubjectBaseName
import com.clhs.score.data.shortenSubjectName
import com.clhs.score.ui.navigation.navigationContentPadding
import com.clhs.score.viewmodel.ScoreViewModel
import com.clhs.score.viewmodel.SubjectFamilyOption
import com.clhs.score.viewmodel.SubjectTrendSummary
import com.clhs.score.viewmodel.SubjectTrendUiState
import com.clhs.score.viewmodel.TrendMetric
import com.clhs.score.viewmodel.buildSubjectFamilyOptions
import com.clhs.score.viewmodel.buildTrendSummaries
import com.clhs.score.viewmodel.trendAverage
import kotlin.math.abs
import kotlinx.coroutines.launch

internal fun subjectTrendUsesSplitLayout(width: Dp): Boolean =
    gradesAdaptiveLayoutForWidth(width) != GradesAdaptiveLayout.SingleColumn

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun SubjectTrendScreen(
    viewModel: ScoreViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.subjectTrendState.collectAsStateWithLifecycle()
    val structure by viewModel.gradesStructureState.collectAsStateWithLifecycle()
    SubjectTrendContent(
        state = state,
        structure = structure,
        onBack = onBack,
        onToggleSubject = viewModel::toggleSubjectTrendSubject,
        onToggleFamily = viewModel::toggleSubjectTrendFamily,
        onSetYears = viewModel::setSubjectTrendYears,
        onSetMetric = viewModel::setSubjectTrendMetric,
        onSetShowClassAverageOverlay = viewModel::setSubjectTrendClassAverageOverlay,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun SubjectTrendContent(
    state: SubjectTrendUiState,
    structure: List<YearTermOption>,
    onBack: () -> Unit,
    onToggleSubject: (String) -> Unit,
    onToggleFamily: (SubjectFamilyOption) -> Unit,
    onSetYears: (Set<String>) -> Unit,
    onSetMetric: (TrendMetric) -> Unit,
    onSetShowClassAverageOverlay: (Boolean) -> Unit,
) {
    var showSubjectBottomSheet by remember { mutableStateOf(false) }
    var showYearTermBottomSheet by remember { mutableStateOf(false) }
    var showExport by rememberSaveable { mutableStateOf(false) }
    var exportProcessId by rememberSaveable { mutableStateOf<String?>(null) }
    val isExportSheetOpen = showExport && exportProcessId == TrendExportProcessToken.id
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val exportController = rememberTrendExportSaveController { message ->
        coroutineScope.launch { snackbarHostState.showSnackbar(message) }
    }
    var requestedBaseName by remember { mutableStateOf<String?>(null) }
    var selectedPoint by remember(state.metric, state.reports, state.selectedSubjectKeys) {
        mutableStateOf<TrendPointSelection?>(null)
    }

    val familyOptions = remember(state.reports) { buildSubjectFamilyOptions(state.reports) }

    val subjectColors = remember(state.selectedSubjectKeys) {
        val colors = listOf(
            Color(0xFF36618E), Color(0xFF00897B), Color(0xFFE65100),
            Color(0xFF8E24AA), Color(0xFF2E7D32), Color(0xFFC2185B),
            Color(0xFF5C6BC0), Color(0xFF795548), Color(0xFF0097A7),
            Color(0xFFD84315), Color(0xFF558B2F), Color(0xFF455A64),
        )
        val baseNameColors = mutableMapOf<String, Color>()
        var colorIndex = 0
        state.selectedSubjectKeys.toList().associateWith { key ->
            val baseName = getSubjectBaseName(key).ifBlank { key }
            baseNameColors.getOrPut(baseName) { colors[colorIndex++ % colors.size] }
        }
    }

    val groupedLegend = remember(state.selectedSubjectKeys, state.reports) {
        val baseGroup = state.selectedSubjectKeys.groupBy { getSubjectBaseName(it).ifBlank { it } }
        val allReportedSubjects = state.reports.flatMap { report ->
            report.subjects.map { cleanSubjectName(it.subjectName).substringBefore("-").trim() }
        }
        baseGroup.mapValues { (_, keys) ->
            val firstKey = allReportedSubjects.firstOrNull { it in keys } ?: keys.first()
            firstKey to keys
        }
    }

    val selectedBaseName = requestedBaseName?.takeIf { it in groupedLegend }
    LaunchedEffect(requestedBaseName, selectedBaseName) {
        if (selectedBaseName == null) requestedBaseName = null
    }
    val primary = MaterialTheme.colorScheme.primary
    val chartData = remember(state.reports, state.selectedSubjectKeys, subjectColors, state.metric, state.showClassAverageOverlay, primary) {
        buildMultiMetricChartData(
            reports = state.reports,
            selectedSubjectKeys = state.selectedSubjectKeys,
            subjectColors = subjectColors,
            metric = state.metric,
            showClassAverageOverlay = state.showClassAverageOverlay,
            primaryColor = primary,
        )
    }
    val selectedPointDetail = selectedPoint?.let(chartData::pointDetail)
    val summaries = remember(state.reports, state.metric, state.selectedSubjectKeys) {
        buildTrendSummaries(state.reports, state.metric, state.selectedSubjectKeys)
    }
    val hasDrawableSeries = if (state.metric == TrendMetric.OVERALL_SUMMARY) {
        state.reports.count { it.trendAverage() != null } >= 2
    } else {
        summaries.any { it.count >= 2 }
    }
    val canExport = hasDrawableSeries && state.selectedYearValues.isNotEmpty() && !state.isLoading

    val metricSelector = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "歷次走勢圖",
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrendMetric.entries.forEach { metric ->
                    FilterChip(
                        selected = state.metric == metric,
                        onClick = hapticClick {
                            requestedBaseName = null
                            onSetMetric(metric)
                        },
                        label = { Text(metric.label) },
                    )
                }
            }
            if (state.metric == TrendMetric.RAW_SCORE && groupedLegend.size == 1) {
                FilterChip(
                    selected = state.showClassAverageOverlay,
                    onClick = hapticClick { onSetShowClassAverageOverlay(!state.showClassAverageOverlay) },
                    label = { Text("班級平均") },
                )
            }
        }
    }

    val chartSection: @Composable (Dp) -> Unit = { chartHeight ->
        val hasNoYears = state.selectedYearValues.isEmpty()
        val isSubjectMode = state.metric != TrendMetric.OVERALL_SUMMARY
        val hasNoSubjects = isSubjectMode && state.selectedSubjectKeys.isEmpty()
        val hasInsufficientData = !hasNoSubjects && !hasDrawableSeries
        val showEmptyState = hasNoYears || hasNoSubjects || state.reports.isEmpty() || hasInsufficientData

        Card(
            modifier = if (showEmptyState) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .height(chartHeight)
            },
            shape = if (showEmptyState) MaterialTheme.shapes.large else MaterialTheme.shapes.largeIncreased,
            colors = CardDefaults.cardColors(
                containerColor = if (showEmptyState) {
                    MaterialTheme.colorScheme.surfaceContainerLow
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            if (showEmptyState) {
                if (state.isLoading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingIndicator()
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = when {
                                hasNoYears -> "尚未選擇學期"
                                hasNoSubjects -> state.unavailableSubjectName?.let { "目前學期沒有${it}的紀錄" }
                                    ?: "尚未選擇科目"
                                hasInsufficientData -> "至少需 2 次考試紀錄"
                                else -> "尚無可繪製資料"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Button(
                            onClick = {
                                if (hasNoYears || !isSubjectMode) showYearTermBottomSheet = true
                                else showSubjectBottomSheet = true
                            },
                            enabled = structure.isNotEmpty(),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(if (hasNoYears || !isSubjectMode) "選擇學期" else "選擇科目")
                        }
                    }
                }
            } else {
                SubjectTrendLineChart(
                    chartData = chartData,
                    metric = state.metric,
                    selectedBaseName = selectedBaseName,
                    selectedPoint = selectedPoint,
                    onPointSelected = { point ->
                        selectedPoint = point
                        if (state.metric != TrendMetric.OVERALL_SUMMARY) requestedBaseName = point?.seriesId
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 6.dp, top = 10.dp, end = 10.dp, bottom = 6.dp),
                )
            }
        }
    }

    val legendSection = @Composable {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            groupedLegend.forEach { (baseName, pair) ->
                val (firstKey, keys) = pair
                val color = subjectColors[firstKey] ?: Color.Black
                val label = keys.map { shortenSubjectName(it) }.distinct().joinToString("/")
                val isSelected = baseName == selectedBaseName

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .semantics { selected = isSelected }
                        .toggleable(
                            value = isSelected,
                            role = Role.Button,
                            onValueChange = {
                                requestedBaseName = if (isSelected) null else baseName
                                if (!isSelected) selectedPoint = selectedPoint?.copy(seriesId = baseName)
                            },
                        )
                        .background(
                            color = if (isSelected) color.copy(alpha = 0.18f)
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                        )
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(color, CircleShape),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = label, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    val summarySection = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "統計摘要",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            summaries.forEach { summary ->
                TrendSummaryCard(summary = summary, metric = state.metric)
            }
        }
    }

    val filtersSection = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val selectionSummary = when (val selectedCount = state.selectedYearValues.size) {
                0 -> "未選擇"
                structure.size -> "全部（$selectedCount 學期）"
                else -> "已選 $selectedCount 學期"
            }
            SegmentedListItem(
                onClick = { showYearTermBottomSheet = true },
                enabled = structure.isNotEmpty(),
                shapes = ListItemDefaults.segmentedShapes(
                    index = 0,
                    count = 1,
                    defaultShapes = ListItemDefaults.shapes(shape = MaterialTheme.shapes.large),
                ),
                supportingContent = {
                    Text(text = selectionSummary, modifier = Modifier.padding(top = 2.dp))
                },
                trailingContent = {
                    OutlinedRoundedSymbol(icon = "keyboard_arrow_right", size = 24.dp, contentDescription = null)
                },
                colors = ListItemDefaults.segmentedColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                verticalAlignment = Alignment.CenterVertically,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("學期範圍")
            }
            if (state.metric != TrendMetric.OVERALL_SUMMARY) {
                FilledTonalButton(
                    onClick = { showSubjectBottomSheet = true },
                    modifier = Modifier.fillMaxWidth(),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        if (state.selectedSubjectKeys.isEmpty()) "選擇科目"
                        else "選擇科目（${groupedLegend.size}）",
                    )
                }
            }
        }
    }

    FloatingSubpageLayout(
        onBack = onBack,
        contentMaxWidth = 1200.dp,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        actions = {
            TextButton(
                onClick = hapticClick {
                    exportController.clearStatus()
                    exportProcessId = TrendExportProcessToken.id
                    showExport = true
                },
                enabled = canExport,
                shapes = ButtonDefaults.shapes(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                OutlinedRoundedSymbol(
                    icon = "download",
                    size = 18.dp,
                    contentDescription = null,
                )
                Spacer(Modifier.width(6.dp))
                Text("匯出圖表", maxLines = 1, softWrap = false)
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val showLegend = state.metric != TrendMetric.OVERALL_SUMMARY && state.selectedSubjectKeys.isNotEmpty()
                val horizontalInset = if (maxWidth < 360.dp) 12.dp else 16.dp
                if (subjectTrendUsesSplitLayout(maxWidth)) {
                    val mainPaneWeight =
                        if (gradesAdaptiveLayoutForWidth(maxWidth) == GradesAdaptiveLayout.ListDetail) 2f else 1f
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .widthIn(max = 1200.dp)
                            .fillMaxSize()
                            .padding(horizontal = horizontalInset, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        LazyColumn(
                            contentPadding = navigationContentPadding(padding),
                            modifier = Modifier.weight(mainPaneWeight).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { metricSelector() }
                            state.errorMessage?.let { message ->
                                item { Text(message, color = MaterialTheme.colorScheme.error) }
                            }
                            item {
                                Column {
                                    chartSection(310.dp)
                                    if (showLegend) {
                                        legendSection()
                                    }
                                }
                            }
                            selectedPointDetail?.let { detail ->
                                item { TrendPointDetailCard(detail = detail, metric = state.metric) }
                            }
                            if (summaries.isNotEmpty()) {
                                item { summarySection() }
                            }
                            item { Spacer(modifier = Modifier.height(8.dp)) }
                        }
                        LazyColumn(
                            contentPadding = navigationContentPadding(padding),
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        ) {
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    ),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                ) {
                                    Box(modifier = Modifier.padding(14.dp)) {
                                        filtersSection()
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val phoneChartHeight = if (maxWidth < 360.dp) 236.dp else 264.dp
                    LazyColumn(
                        contentPadding = navigationContentPadding(
                            PaddingValues(
                                top = padding.calculateTopPadding() + 8.dp,
                                bottom = padding.calculateBottomPadding() + 20.dp,
                            ),
                        ),
                        modifier = Modifier.fillMaxSize().padding(horizontal = horizontalInset),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item { metricSelector() }
                        state.errorMessage?.let { message ->
                            item { Text(message, color = MaterialTheme.colorScheme.error) }
                        }
                        item {
                            Column {
                                chartSection(phoneChartHeight)
                                if (showLegend) {
                                    legendSection()
                                }
                            }
                        }
                        selectedPointDetail?.let { detail ->
                            item { TrendPointDetailCard(detail = detail, metric = state.metric) }
                        }
                        item { filtersSection() }
                        if (summaries.isNotEmpty()) {
                            item { summarySection() }
                        }
                    }
                }
            }
        }
    }

    if (isExportSheetOpen && canExport) {
        if (chartData.exams.isNotEmpty() && chartData.series.isNotEmpty()) {
            TrendExportSheet(
                chart = chartData,
                metric = state.metric,
                saveController = exportController,
            ) {
                showExport = false
                exportProcessId = null
            }
        }
    }

    if (showSubjectBottomSheet) {
        SubjectFamilySelectionSheet(
            families = familyOptions,
            selectedSubjectKeys = state.selectedSubjectKeys,
            onToggleFamily = onToggleFamily,
            onToggleSubject = onToggleSubject,
            onDismiss = { showSubjectBottomSheet = false },
        )
    }

    if (showYearTermBottomSheet) {
        YearTermSelectionSheet(
            yearTerms = structure,
            selectedYearValues = state.selectedYearValues,
            onApply = onSetYears,
            onDismiss = { showYearTermBottomSheet = false },
        )
    }
}

@Composable
private fun TrendPointDetailCard(
    detail: TrendPointDetail,
    metric: TrendMetric,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .background(detail.color, CircleShape),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${detail.examTerm} ${detail.examName} · ${detail.seriesLabel}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                val extras = buildList {
                    detail.classAverage?.let { add("班均 ${"%.1f".format(it)}") }
                    detail.classRankLabel?.let { add("班排 $it") }
                    detail.deltaFromPrevious?.let { d ->
                        val sign = if (d > 0.05) "+" else ""
                        add("較前次 $sign${formatMetricValue(d, metric, isDelta = true)}")
                    }
                }
                if (extras.isNotEmpty()) {
                    Text(
                        text = extras.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = formatMetricValue(detail.value, metric),
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                color = detail.color,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun TrendSummaryCard(
    summary: SubjectTrendSummary,
    metric: TrendMetric,
) {
    val effectiveMetric = if (metric == TrendMetric.OVERALL_SUMMARY && summary.lowerIsBetter) {
        TrendMetric.CLASS_PERCENTILE
    } else metric
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${summary.label}（${summary.count} 次）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                summary.latestDelta?.let { delta ->
                    val semantic = if (summary.lowerIsBetter) -delta else delta
                    val color = semanticDiffColor(semantic)
                    val change = when (effectiveMetric) {
                        TrendMetric.CLASS_PERCENTILE, TrendMetric.YEAR_PERCENTILE -> "%+.0f 個百分點".format(delta)
                        TrendMetric.Z_SCORE -> "%+.2f".format(delta)
                        else -> "%+.1f 分".format(delta)
                    }
                    Text(
                        text = "較前次 $change",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = color,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            val density = LocalDensity.current
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val twoRows = maxWidth < 290.dp * density.fontScale
                val sdText = summary.stabilitySd?.let { "%.1f".format(it) } ?: "--"
                if (twoRows) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SummaryStatChip("最近", formatMetricValue(summary.latest, effectiveMetric), Modifier.weight(1f))
                            SummaryStatChip("平均", formatMetricValue(summary.average, effectiveMetric), Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SummaryStatChip("最佳", formatMetricValue(summary.best, effectiveMetric), Modifier.weight(1f))
                            SummaryStatChip("標準差", sdText, Modifier.weight(1f))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SummaryStatChip("最近", formatMetricValue(summary.latest, effectiveMetric), Modifier.weight(1f))
                        SummaryStatChip("平均", formatMetricValue(summary.average, effectiveMetric), Modifier.weight(1f))
                        SummaryStatChip("最佳", formatMetricValue(summary.best, effectiveMetric), Modifier.weight(1f))
                        SummaryStatChip("標準差", sdText, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStatChip(label: String, value: String, modifier: Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

internal fun formatMetricValue(value: Double, metric: TrendMetric, isDelta: Boolean = false): String = when (metric) {
    TrendMetric.OVERALL_SUMMARY, TrendMetric.RAW_SCORE -> "%.1f".format(value)
    TrendMetric.CLASS_AVG_DIFF -> "${if (!isDelta && value > 0.05) "+" else ""}${"%.1f".format(value)}"
    TrendMetric.Z_SCORE -> "${if (!isDelta && value > 0.05) "+" else ""}${"%.2f".format(value)}"
    TrendMetric.CLASS_PERCENTILE, TrendMetric.YEAR_PERCENTILE -> if (isDelta) {
        "${"%.0f".format(value)} 個百分點"
    } else {
        "前 ${"%.0f".format(abs(value))}%"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun YearTermSelectionSheet(
    yearTerms: List<YearTermOption>,
    selectedYearValues: Set<String>,
    onApply: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftSelection by remember(yearTerms, selectedYearValues) {
        mutableStateOf(selectedYearValues)
    }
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "選擇學期",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { draftSelection = yearTerms.mapTo(mutableSetOf()) { it.value } },
                    shapes = ButtonDefaults.shapes(),
                ) { Text("全選") }
                TextButton(
                    onClick = { draftSelection = emptySet() },
                    shapes = ButtonDefaults.shapes(),
                ) { Text("清除") }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                itemsIndexed(
                    items = yearTerms,
                    key = { index, yearTerm -> "${yearTerm.value}#$index" },
                    contentType = { _, _ -> "year-term-option" },
                ) { index, yearTerm ->
                    SegmentedListItem(
                        checked = yearTerm.value in draftSelection,
                        onCheckedChange = { checked ->
                            draftSelection = if (checked) draftSelection + yearTerm.value else draftSelection - yearTerm.value
                        },
                        shapes = ListItemDefaults.segmentedShapes(index = index, count = yearTerms.size),
                        leadingContent = { Checkbox(checked = yearTerm.value in draftSelection, onCheckedChange = null) },
                        colors = ListItemDefaults.segmentedColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(yearTerm.text)
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    onApply(draftSelection)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("套用", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SubjectFamilySelectionSheet(
    families: List<SubjectFamilyOption>,
    selectedSubjectKeys: Set<String>,
    onToggleFamily: (SubjectFamilyOption) -> Unit,
    onToggleSubject: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var expandedFamilies by remember { mutableStateOf(emptySet<String>()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            Text(
                text = "選擇科目",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = families,
                    key = { _, f -> f.baseName },
                    contentType = { _, _ -> "subject-family" },
                ) { _, family ->
                    val allChecked = family.memberKeys.all { it in selectedSubjectKeys }
                    val anyChecked = family.memberKeys.any { it in selectedSubjectKeys }
                    val checkedState = when {
                        allChecked -> ToggleableState.On
                        anyChecked -> ToggleableState.Indeterminate
                        else -> ToggleableState.Off
                    }
                    val hasVariants = family.memberKeys.size > 1
                    val isExpanded = family.baseName in expandedFamilies
                    val familyShapes = ListItemDefaults.segmentedShapes(
                        index = 0,
                        count = if (hasVariants && isExpanded) family.memberKeys.size + 1 else 1,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SegmentedListItem(
                            shapes = familyShapes,
                            leadingContent = { TriStateCheckbox(state = checkedState, onClick = null) },
                            supportingContent = if (hasVariants) {
                                { Text("包含 ${family.memberKeys.joinToString("、")}", style = MaterialTheme.typography.bodySmall) }
                            } else null,
                            trailingContent = if (hasVariants) {
                                {
                                    IconButton(
                                        onClick = {
                                            expandedFamilies = if (isExpanded) {
                                                expandedFamilies - family.baseName
                                            } else {
                                                expandedFamilies + family.baseName
                                            }
                                        },
                                    ) {
                                        OutlinedRoundedSymbol(
                                            icon = if (isExpanded) "keyboard_arrow_up" else "keyboard_arrow_down",
                                            contentDescription = if (isExpanded) "收合細項" else "展開細項",
                                        )
                                    }
                                }
                            } else null,
                            colors = ListItemDefaults.segmentedColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            modifier = Modifier.fillMaxWidth()
                                .clip(familyShapes.shape)
                                .triStateToggleable(
                                    state = checkedState,
                                    role = Role.Checkbox,
                                    onClick = { onToggleFamily(family) },
                                ),
                        ) {
                            Text(text = family.baseName, fontWeight = FontWeight.SemiBold)
                        }

                        if (hasVariants && isExpanded) {
                            family.memberKeys.forEachIndexed { idx, key ->
                                val checked = key in selectedSubjectKeys
                                SegmentedListItem(
                                    checked = checked,
                                    onCheckedChange = { onToggleSubject(key) },
                                    shapes = ListItemDefaults.segmentedShapes(
                                        index = idx + 1,
                                        count = family.memberKeys.size + 1,
                                    ),
                                    leadingContent = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Spacer(Modifier.width(16.dp))
                                            Checkbox(checked = checked, onCheckedChange = null)
                                        }
                                    },
                                    colors = ListItemDefaults.segmentedColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(text = key, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("確認", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Subject trend phone", widthDp = 390, heightDp = 844)
@androidx.compose.ui.tooling.preview.Preview(name = "Subject trend small phone", widthDp = 320, heightDp = 760)
@androidx.compose.ui.tooling.preview.Preview(name = "Subject trend split", widthDp = 1100, heightDp = 900)
@Composable
private fun SubjectTrendContentPreview() {
    com.clhs.score.ui.theme.ScoreTheme {
        SubjectTrendContent(
            state = SubjectTrendUiState(
                selectedYearValues = setOf("113_2", "114_1"),
                selectedSubjectKeys = setOf("國文", "英文", "選修數學甲"),
                metric = TrendMetric.RAW_SCORE,
                reports = listOf(
                    com.clhs.score.data.FakeData.reportFor("113_2", "113_2_E2"),
                    com.clhs.score.data.FakeData.reportFor("113_2", "113_2_E3"),
                ) + com.clhs.score.data.FakeData.trendReports().map { it.second },
            ),
            structure = com.clhs.score.data.FakeData.structure,
            onBack = {},
            onToggleSubject = {},
            onToggleFamily = {},
            onSetYears = {},
            onSetMetric = {},
            onSetShowClassAverageOverlay = {},
        )
    }
}
