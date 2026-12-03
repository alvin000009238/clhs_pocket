@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package com.clhs.score.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.clhs.score.data.ExamSelection
import com.clhs.score.data.ExamSummary
import com.clhs.score.data.GradeAnalysis
import com.clhs.score.data.GradeChangeSet
import com.clhs.score.data.GradeReminderState
import com.clhs.score.data.GradeReminderText
import com.clhs.score.data.GradeReport
import com.clhs.score.data.GradeSummaryDisplay
import com.clhs.score.data.GradeTrend
import com.clhs.score.data.StudentInfo
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.adjacentExams
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.isFailing
import com.clhs.score.data.parseYearTerm
import com.clhs.score.notifications.NotificationChannels
import com.clhs.score.notifications.canPostNotifications
import com.clhs.score.notifications.hasPostNotificationsPermission
import com.clhs.score.notifications.openNotificationChannelSettings
import com.clhs.score.notifications.shouldShowPostNotificationsRationale
import com.clhs.score.reminders.BatteryOptimizationHelper
import com.clhs.score.ui.navigation.navigationContentPadding
import com.clhs.score.ui.theme.PocketVisual
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.ui.theme.pocketMeshBackground
import com.clhs.score.viewmodel.GradesUiState
import com.clhs.score.viewmodel.SimulatorCreditUiState
import com.clhs.score.viewmodel.simulatorCreditIdentity
import com.clhs.score.viewmodel.summaryDisplay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal enum class GradesAdaptiveLayout {
    SingleColumn,
    TwoColumn,
    ListDetail,
}

internal fun gradesAdaptiveLayoutForWidth(width: Dp): GradesAdaptiveLayout = when {
    width < 600.dp -> GradesAdaptiveLayout.SingleColumn
    width < 840.dp -> GradesAdaptiveLayout.TwoColumn
    else -> GradesAdaptiveLayout.ListDetail
}

private enum class GradesDestination(val label: String) {
    Report("成績單"),
    Analysis("分析"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GradesScreen(
    state: GradesUiState,
    creditState: SimulatorCreditUiState,
    snackbarHost: @Composable () -> Unit,
    onSelectYear: (String) -> Unit,
    onSelectExam: (String) -> Unit,
    onReload: () -> Unit,
    onToggleSubject: (String) -> Unit,
    onStartGradeReminder: () -> Unit,
    onStopGradeReminder: () -> Unit,
    onSetNotificationsEnabled: (Boolean) -> Unit,
    onGradeReminderPrerequisiteFailed: (String) -> Unit,
    onDismissGradeReminderChanges: () -> Unit,
    onOpenPersonal: () -> Unit,
    dynamicColor: Boolean = false,
    showUpdateBadge: Boolean = false,
    onOpenScoreSimulator: () -> Unit,
    onOpenCreditSettings: () -> Unit,
    onOpenSubjectTrend: () -> Unit,
    onExportGrades: (List<ExamSelection>) -> Unit,
    onSelectExamInYear: (yearValue: String, examValue: String) -> Unit = { year, exam ->
        if (year != state.selectedYearValue) onSelectYear(year) else onSelectExam(exam)
    },
    onOpenScoreSimulatorForSubject: (String?) -> Unit = { onOpenScoreSimulator() },
    onOpenSubjectTrendForSubject: (String?) -> Unit = { onOpenSubjectTrend() },
    onOpenExamComparison: () -> Unit = {},
) {
    val summaryDisplay = creditState.summaryDisplay(state.report, state.studentNo, state.selectedYearValue, state.selectedExamValue)
    val validAppliedCredits = remember(creditState, state.report, state.studentNo, state.selectedYearValue, state.selectedExamValue) {
        val report = state.report ?: return@remember emptyMap()
        if (creditState.identity == simulatorCreditIdentity(state.studentNo, state.selectedYearValue, state.selectedExamValue, report)) {
            creditState.appliedCredits
        } else {
            emptyMap()
        }
    }
    val context = LocalContext.current
    val inspectionMode = LocalInspectionMode.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnStartGradeReminder by rememberUpdatedState(onStartGradeReminder)
    val currentOnSetNotificationsEnabled by rememberUpdatedState(onSetNotificationsEnabled)
    val currentOnGradeReminderPrerequisiteFailed by rememberUpdatedState(onGradeReminderPrerequisiteFailed)
    val waitingForNotificationGrant = rememberSaveable { mutableStateOf(false) }
    val waitingForBatteryOptimizationGrant = rememberSaveable { mutableStateOf(false) }
    var notificationPermissionDenied by rememberSaveable { mutableStateOf(false) }
    var showMoreMenu by rememberSaveable { mutableStateOf(false) }
    val overflowMenu = rememberPocketOverflowMenuState { showMoreMenu = it }
    var showGradeReminderDetails by rememberSaveable { mutableStateOf(false) }
    var showExportDialog by rememberSaveable { mutableStateOf(false) }
    var showExamPickerSheet by rememberSaveable { mutableStateOf(false) }
    var selectedDetailSubjectKey by rememberSaveable(state.selectedYearValue, state.selectedExamValue) {
        mutableStateOf<String?>(null)
    }
    var notificationsAvailable by remember(context, inspectionMode) {
        mutableStateOf(!inspectionMode && context.canPostNotifications(NotificationChannels.GRADE_REMINDERS_CHANNEL_ID))
    }
    var isBatteryOptimizationIgnored by remember(context, inspectionMode) {
        mutableStateOf(!inspectionMode && BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }

    val pagerState = rememberPagerState(
        initialPage = GradesDestination.Report.ordinal,
        pageCount = { GradesDestination.entries.size },
    )
    val pagerScope = rememberCoroutineScope()
    val isRefreshing = state.isLoadingStructure || state.isLoadingGrades
    val pullToRefreshState = rememberPullToRefreshState()
    val reportScrollState = rememberScrollState()
    val analysisScrollState = rememberScrollState()
    val currentScrollState = when (pagerState.currentPage) {
        GradesDestination.Analysis.ordinal -> analysisScrollState
        else -> reportScrollState
    }
    com.clhs.score.ui.navigation.RegisterRootScroll {
        if (currentScrollState.value > 0) currentScrollState.animateScrollTo(0)
    }

    fun refreshReminderPrerequisites() {
        notificationsAvailable = context.canPostNotifications(NotificationChannels.GRADE_REMINDERS_CHANNEL_ID)
        isBatteryOptimizationIgnored = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
    }

    fun requestBatteryOptimizationOrStart() {
        refreshReminderPrerequisites()
        if (!notificationsAvailable) {
            currentOnGradeReminderPrerequisiteFailed("請先在通知設定中開啟段考更新提醒")
            return
        }
        if (isBatteryOptimizationIgnored) {
            currentOnStartGradeReminder()
            return
        }
        val activity = context.findActivity()
        if (activity == null) {
            currentOnGradeReminderPrerequisiteFailed("需要開啟電池最佳化設定，才能準時提醒你。")
            return
        }
        waitingForBatteryOptimizationGrant.value = true
        if (!BatteryOptimizationHelper.openBatteryOptimizationRequest(activity)) {
            waitingForBatteryOptimizationGrant.value = false
            currentOnGradeReminderPrerequisiteFailed("需要開啟電池最佳化設定，才能準時提醒你。")
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsAvailable = context.canPostNotifications(NotificationChannels.GRADE_REMINDERS_CHANNEL_ID)
        if (granted) {
            currentOnSetNotificationsEnabled(true)
            requestBatteryOptimizationOrStart()
        } else {
            notificationPermissionDenied = true
            currentOnGradeReminderPrerequisiteFailed("未取得通知權限，可再次嘗試啟用")
        }
    }

    DisposableEffect(lifecycleOwner, inspectionMode) {
        if (inspectionMode) return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver observer@{ _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@observer
            val canPostNotifications = context.canPostNotifications(NotificationChannels.GRADE_REMINDERS_CHANNEL_ID)
            val batteryOptimizationIgnored = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            notificationsAvailable = canPostNotifications
            isBatteryOptimizationIgnored = batteryOptimizationIgnored
            if (waitingForNotificationGrant.value) {
                waitingForNotificationGrant.value = false
                if (canPostNotifications) {
                    currentOnSetNotificationsEnabled(true)
                    requestBatteryOptimizationOrStart()
                } else {
                    currentOnGradeReminderPrerequisiteFailed("未取得通知權限，無法啟用段考更新提醒")
                }
                return@observer
            }
            if (waitingForBatteryOptimizationGrant.value) {
                waitingForBatteryOptimizationGrant.value = false
                if (batteryOptimizationIgnored && canPostNotifications) {
                    currentOnStartGradeReminder()
                } else if (!canPostNotifications) {
                    currentOnGradeReminderPrerequisiteFailed("請先在通知設定中開啟段考更新提醒")
                } else {
                    currentOnGradeReminderPrerequisiteFailed("需要開啟電池最佳化設定，才能準時提醒你。")
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun beginGradeReminderEnablement() {
        if (context.canPostNotifications(NotificationChannels.GRADE_REMINDERS_CHANNEL_ID)) {
            currentOnSetNotificationsEnabled(true)
            requestBatteryOptimizationOrStart()
        } else if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !context.hasPostNotificationsPermission() &&
            (!notificationPermissionDenied || context.shouldShowPostNotificationsRationale())
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            waitingForNotificationGrant.value = true
            if (!context.openNotificationChannelSettings(NotificationChannels.GRADE_REMINDERS_CHANNEL_ID)) {
                waitingForNotificationGrant.value = false
                currentOnGradeReminderPrerequisiteFailed("無法開啟通知設定，請手動到系統設定開啟")
            }
        }
    }

    if (showGradeReminderDetails) {
        GradeReminderDetailsDialog(
            reminderState = state.gradeReminderState,
            studentNo = state.studentNo,
            selectedYearValue = state.selectedYearValue,
            selectedExamValue = state.selectedExamValue,
            isStarting = state.isStartingGradeReminder,
            notificationsAvailable = notificationsAvailable,
            isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
            onStart = {
                showGradeReminderDetails = false
                beginGradeReminderEnablement()
            },
            onStop = {
                showGradeReminderDetails = false
                onStopGradeReminder()
            },
            onOpenNotificationSettings = {
                if (!context.openNotificationChannelSettings(NotificationChannels.GRADE_REMINDERS_CHANNEL_ID)) {
                    currentOnGradeReminderPrerequisiteFailed("無法開啟通知設定，請手動到系統設定開啟")
                }
            },
            onDismiss = { showGradeReminderDetails = false },
        )
    }
    if (showExportDialog) {
        ExportDialog(
            structure = state.structure,
            onConfirm = {
                showExportDialog = false
                onExportGrades(it)
            },
            onDismiss = { showExportDialog = false },
        )
    }
    state.gradeReminderChangeSet?.let { changeSet ->
        GradeReminderChangeDialog(
            changeSet = changeSet,
            onDismiss = onDismissGradeReminderChanges,
        )
    }
    if (showExamPickerSheet) {
        ExamPickerBottomSheet(
            structure = state.structure,
            selectedYearValue = state.selectedYearValue,
            selectedExamValue = state.selectedExamValue,
            isLoadingGrades = state.isLoadingGrades,
            onSelectExam = { yearValue, examValue ->
                showExamPickerSheet = false
                if (state.isLoadingGrades || yearValue != state.selectedYearValue || examValue != state.selectedExamValue) {
                    onSelectExamInYear(yearValue, examValue)
                }
            },
            onSelectEmptyYear = { yearValue ->
                showExamPickerSheet = false
                onSelectYear(yearValue)
            },
            onDismiss = { showExamPickerSheet = false },
        )
    }
    val selectedDetailAnalysis = remember(state.analysis, selectedDetailSubjectKey) {
        val key = selectedDetailSubjectKey ?: return@remember null
        state.analysis?.subjects?.firstOrNull { cleanSubjectName(it.subject.subjectName) == key }
    }
    if (selectedDetailAnalysis != null) {
        val key = cleanSubjectName(selectedDetailAnalysis.subject.subjectName)
        SubjectDetailSheet(
            analysis = selectedDetailAnalysis,
            credit = validAppliedCredits[key],
            onOpenTrend = { subjectName -> onOpenSubjectTrendForSubject(subjectName) },
            onOpenSimulator = { subjectName -> onOpenScoreSimulatorForSubject(subjectName) },
            onDismiss = { selectedDetailSubjectKey = null },
        )
    }

    val openSubjectDetail: (String) -> Unit = { subjectName ->
        val key = cleanSubjectName(subjectName)
        selectedDetailSubjectKey = key
        onToggleSubject(subjectName)
    }

    RootFloatingScaffold(
        dynamicColor = dynamicColor,
        actions = {
            Box {
                IconButton(
                    onClick = { showMoreMenu = true },
                    modifier = Modifier.pocketOverflowMenuAnchor(overflowMenu).semantics {
                        if (summaryDisplay.needsCreditAttention) stateDescription = "學分待確認"
                    },
                    shapes = IconButtonDefaults.shapes(pressedShape = IconButtonDefaults.standardShape),
                ) {
                    BadgedBox(badge = { if (summaryDisplay.needsCreditAttention) Badge() }) {
                        OutlinedRoundedSymbol(
                            icon = "more_vert",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            contentDescription = "更多選項",
                        )
                    }
                }
                PocketOverflowDropdownMenu(
                    state = overflowMenu,
                    expanded = showMoreMenu,
                    onDismissRequest = { showMoreMenu = false },
                ) {
                    GradeCreditSettingsMenuItem(
                        needsAttention = summaryDisplay.needsCreditAttention,
                        enabled = state.report != null && state.selectedYearValue != null && state.selectedExamValue != null,
                        onClick = {
                            showMoreMenu = false
                            onOpenCreditSettings()
                        },
                    )
                    PocketOverflowMenuItem(
                        text = { Text("段考更新提醒") },
                        leadingIcon = { OutlinedRoundedSymbol("notifications", contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            showGradeReminderDetails = true
                        },
                    )
                    PocketOverflowMenuItem(
                        text = { Text("匯出成績") },
                        leadingIcon = { OutlinedRoundedSymbol("download", contentDescription = null) },
                        enabled = !state.isExporting,
                        onClick = {
                            showMoreMenu = false
                            showExportDialog = true
                        },
                    )
                }
            }
            AccountIconButton(
                onClick = onOpenPersonal,
                showUpdateBadge = showUpdateBadge,
                animateShape = false,
            )
        },
        snackbarHost = snackbarHost,
    ) { padding, pageHeader ->
        val hasReport = state.report != null && state.analysis != null
        val gradesHeader: @Composable () -> Unit = {
            pageHeader()
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                if (hasReport && maxWidth >= 720.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            GradeExamSwitcherBar(
                                state = state,
                                onOpenPicker = { showExamPickerSheet = true },
                                onSelectExamInYear = onSelectExamInYear,
                            )
                        }
                        GradesTopTabBar(
                            selectedTabIndex = pagerState.currentPage,
                            onSelectTab = { index ->
                                pagerScope.launch { pagerState.animateScrollToPage(index) }
                            },
                            modifier = Modifier.width(280.dp),
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GradeExamSwitcherBar(
                            state = state,
                            onOpenPicker = { showExamPickerSheet = true },
                            onSelectExamInYear = onSelectExamInYear,
                        )
                        if (hasReport) {
                            GradesTopTabBar(
                                selectedTabIndex = pagerState.currentPage,
                                onSelectTab = { index ->
                                    pagerScope.launch { pagerState.animateScrollToPage(index) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = hapticClick(onReload),
            state = pullToRefreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = {},
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val report = state.report
                val analysis = state.analysis
                when {
                    report == null && (state.isLoadingStructure || state.isLoadingGrades) -> GradesTabPage(
                        scrollState = reportScrollState,
                        contentPadding = padding,
                        pageHeader = gradesHeader,
                    ) { OverviewSkeleton() }

                    report == null -> GradesTabPage(
                        scrollState = reportScrollState,
                        contentPadding = padding,
                        pageHeader = gradesHeader,
                    ) {
                        EmptyPanel(
                            message = state.loadErrorMessage ?: when {
                                state.structure.isEmpty() -> "尚未取得可查詢考試"
                                state.structure
                                    .firstOrNull { it.value == state.selectedYearValue }
                                    ?.exams
                                    ?.isEmpty() == true -> "此學期尚無可查詢的考試"
                                else -> "請選擇考試"
                            },
                            onReload = onReload,
                        )
                    }

                    analysis == null -> GradesTabPage(
                        scrollState = reportScrollState,
                        contentPadding = padding,
                        pageHeader = gradesHeader,
                    ) { OverviewSkeleton() }

                    else -> HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        beyondViewportPageCount = GradesDestination.entries.lastIndex,
                    ) { destination ->
                        val tabScrollState = when (destination) {
                            GradesDestination.Analysis.ordinal -> analysisScrollState
                            else -> reportScrollState
                        }
                        GradesTabPage(
                            scrollState = tabScrollState,
                            contentPadding = padding,
                            pageHeader = gradesHeader,
                        ) {
                            when (destination) {
                                GradesDestination.Report.ordinal -> GradesReportTab(
                                    report = report,
                                    analysis = analysis,
                                    summaryDisplay = summaryDisplay,
                                    appliedCredits = validAppliedCredits,
                                    canOpenComparison = state.structure.sumOf { it.exams.size } >= 2,
                                    onSelectSubject = { openSubjectDetail(it.subject.subjectName) },
                                    onOpenCreditSettings = onOpenCreditSettings,
                                    onOpenExamComparison = onOpenExamComparison,
                                )

                                GradesDestination.Analysis.ordinal -> GradesAnalysisTab(
                                    report = report,
                                    analysis = analysis,
                                    summaryDisplay = summaryDisplay,
                                    appliedCredits = validAppliedCredits,
                                    canOpenComparison = state.structure.sumOf { it.exams.size } >= 2,
                                    isLoadingTrend = state.isLoadingTrend,
                                    trendError = state.trendError,
                                    trend = state.trend,
                                    onSelectSubject = openSubjectDetail,
                                    onOpenScoreSimulator = onOpenScoreSimulatorForSubject,
                                    onOpenSubjectTrend = { onOpenSubjectTrendForSubject(null) },
                                    onOpenExamComparison = onOpenExamComparison,
                                    onOpenCreditSettings = onOpenCreditSettings,
                                )
                            }
                        }
                    }
                }

                PullToRefreshDefaults.LoadingIndicator(
                    state = pullToRefreshState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = padding.calculateTopPadding())
                        .zIndex(2f),
                )
            }
        }
    }
}

@Composable
private fun GradesTopTabBar(
    selectedTabIndex: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .testTag("gradesPageNavigation"),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        PrimaryTabRow(
            selectedTabIndex = selectedTabIndex,
            containerColor = Color.Transparent,
            divider = {},
            indicator = {
                TabRowDefaults.PrimaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = false),
                    width = 48.dp,
                    shape = CircleShape,
                )
            },
        ) {
            GradesDestination.entries.forEach { destination ->
                val isSelected = selectedTabIndex == destination.ordinal
                Tab(
                    selected = isSelected,
                    onClick = hapticClick { onSelectTab(destination.ordinal) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(CircleShape),
                    text = {
                        Text(
                            text = destination.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun GradesTabPage(
    scrollState: ScrollState,
    contentPadding: PaddingValues,
    pageHeader: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .navigationContentPadding(),
    ) {
        val horizontalInset = when {
            maxWidth < 360.dp -> 12.dp
            maxWidth >= 840.dp -> 24.dp
            else -> 16.dp
        }
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1200.dp)
                .fillMaxWidth()
                .padding(contentPadding)
                .padding(horizontal = horizontalInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pageHeader()
            Column(Modifier.rootBodyMotion(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun GradeExamSwitcherBar(
    state: GradesUiState,
    onOpenPicker: () -> Unit,
    onSelectExamInYear: (String, String) -> Unit,
) {
    val selectedYear = state.structure.find { it.value == state.selectedYearValue }
    val selectedExam = selectedYear?.exams?.find { it.value == state.selectedExamValue }
    val canSelect = state.structure.isNotEmpty() && !state.isLoadingStructure
    val adjacent = remember(state.structure, state.selectedYearValue, state.selectedExamValue) {
        state.structure.adjacentExams(state.selectedYearValue, state.selectedExamValue)
    }
    val summaryLabel = when {
        state.isLoadingStructure -> "載入考試清單中…"
        selectedYear != null && selectedExam != null -> "${compactYearTermLabel(selectedYear)} · ${selectedExam.text}"
        selectedYear != null -> "${compactYearTermLabel(selectedYear)} · 無考試"
        else -> "選擇學期與考試"
    }

    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stackButtons = maxWidth < 260.dp * density.fontScale
        val pickerButton: @Composable (Modifier) -> Unit = { mod ->
            FilledTonalButton(
                onClick = hapticClick(onOpenPicker),
                enabled = canSelect,
                modifier = mod
                    .heightIn(min = 48.dp)
                    .testTag("gradesExamPickerButton")
                    .semantics {
                        contentDescription = "選擇學期與考試"
                        stateDescription = summaryLabel
                    },
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    text = summaryLabel,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
                OutlinedRoundedSymbol(icon = "keyboard_arrow_down", size = 20.dp, contentDescription = null)
            }
        }
        val stepButtons: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalIconButton(
                    onClick = hapticClick {
                        adjacent.previous?.let { onSelectExamInYear(it.yearValue, it.examValue) }
                    },
                    enabled = canSelect && adjacent.previous != null,
                    modifier = Modifier.size(48.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    OutlinedRoundedSymbol(
                        icon = "keyboard_arrow_left",
                        size = 22.dp,
                        contentDescription = "上一次段考",
                    )
                }
                FilledTonalIconButton(
                    onClick = hapticClick {
                        adjacent.next?.let { onSelectExamInYear(it.yearValue, it.examValue) }
                    },
                    enabled = canSelect && adjacent.next != null,
                    modifier = Modifier.size(48.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    OutlinedRoundedSymbol(
                        icon = "keyboard_arrow_right",
                        size = 22.dp,
                        contentDescription = "下一次段考",
                    )
                }
            }
        }

        if (stackButtons) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pickerButton(Modifier.fillMaxWidth())
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    stepButtons()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pickerButton(Modifier.weight(1f))
                stepButtons()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExamPickerBottomSheet(
    structure: List<YearTermOption>,
    selectedYearValue: String?,
    selectedExamValue: String?,
    isLoadingGrades: Boolean,
    onSelectExam: (yearValue: String, examValue: String) -> Unit,
    onSelectEmptyYear: (yearValue: String) -> Unit,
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
                    text = "選擇學期與考試",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    OutlinedRoundedSymbol(icon = "close", contentDescription = "關閉選擇器")
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                orderedTerms.forEach { yearTerm ->
                    item(key = "header_${yearTerm.value}") {
                        Text(
                            text = yearTerm.text,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    if (yearTerm.exams.isEmpty()) {
                        item(key = "empty_${yearTerm.value}") {
                            SegmentedListItem(
                                onClick = { onSelectEmptyYear(yearTerm.value) },
                                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                                colors = ListItemDefaults.segmentedColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("此學期尚無可查詢考試", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        val reversedExams = yearTerm.exams.asReversed()
                        itemsIndexed(
                            items = reversedExams,
                            key = { _, exam -> "${yearTerm.value}_${exam.value}" },
                        ) { index, exam ->
                            val isSelected = yearTerm.value == selectedYearValue && exam.value == selectedExamValue
                            SegmentedListItem(
                                onClick = {
                                    if (isLoadingGrades || !isSelected) {
                                        onSelectExam(yearTerm.value, exam.value)
                                    } else {
                                        onDismiss()
                                    }
                                },
                                shapes = ListItemDefaults.segmentedShapes(index = index, count = reversedExams.size),
                                colors = ListItemDefaults.segmentedColors(
                                    containerColor = if (isSelected) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    },
                                ),
                                trailingContent = {
                                    if (isSelected) {
                                        FilledRoundedSymbol(
                                            icon = "check",
                                            tint = MaterialTheme.colorScheme.primary,
                                            contentDescription = null,
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { selected = isSelected },
                            ) {
                                Text(
                                    text = exam.text,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun compactYearTermLabel(yearTerm: YearTermOption): String {
    val (year, term) = parseYearTerm(yearTerm.value, defaultYear = "", defaultTerm = "")
    val termLabel = when (term) {
        "1" -> "上"
        "2" -> "下"
        else -> term
    }
    return when {
        year.isNotBlank() && termLabel.isNotBlank() -> "$year-$termLabel"
        year.isNotBlank() -> year
        else -> yearTerm.text
    }
}

@Composable
private fun GradesReportTab(
    report: GradeReport,
    analysis: GradeAnalysis,
    summaryDisplay: GradeSummaryDisplay,
    appliedCredits: Map<String, Int>,
    canOpenComparison: Boolean,
    onSelectSubject: (com.clhs.score.data.SubjectAnalysis) -> Unit,
    onOpenCreditSettings: () -> Unit,
    onOpenExamComparison: () -> Unit,
) {
    val summaryBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroCard(
                report = report,
                analysis = analysis,
                summaryDisplay = summaryDisplay,
                onOpenCreditSettings = onOpenCreditSettings,
            )

            val comparison = analysis.comparison.takeIf { summaryDisplay.hasOfficialAverage }
            if (comparison != null) {
                Surface(
                    onClick = hapticClick { if (canOpenComparison) onOpenExamComparison() },
                    enabled = canOpenComparison,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedRoundedSymbol(
                            icon = "compare_arrows",
                            size = 20.dp,
                            tint = MaterialTheme.colorScheme.primary,
                            contentDescription = null,
                        )
                        Text(
                            text = "較${comparison.previousExamName}：${comparison.summaryText}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (canOpenComparison) {
                            OutlinedRoundedSymbol(
                                icon = "keyboard_arrow_right",
                                size = 20.dp,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                contentDescription = "查看段考對比",
                            )
                        }
                    }
                }
            }
        }
    }

    val subjectsBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CompactSubjectsList(
                analyses = analysis.subjects,
                appliedCredits = appliedCredits,
                onSelectSubject = onSelectSubject,
            )

            report.studentInfo.updatedAt.takeIf(String::isNotBlank)?.let { updatedAt ->
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        text = "資料更新 $updatedAt",
                        modifier = Modifier.padding(end = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.weight(0.42f)) { summaryBlock() }
                Box(modifier = Modifier.weight(0.58f)) { subjectsBlock() }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                summaryBlock()
                subjectsBlock()
            }
        }
    }
}

@Composable
private fun HeroCard(
    report: GradeReport,
    analysis: GradeAnalysis,
    summaryDisplay: GradeSummaryDisplay,
    onOpenCreditSettings: () -> Unit,
) {
    val student = report.studentInfo
    val summary = report.examSummary
    val rankLine = heroRankLine(summary, student)
    val flunkCount = maxOf(summary?.flunkCount ?: 0, report.subjects.count { it.isFailing() })

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = PocketVisual.heroShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pocketMeshBackground(MaterialTheme.colorScheme.primaryContainer)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column {
                Text(
                    text = "加權平均",
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = summaryDisplay.averageText,
                        modifier = Modifier.semantics {
                            if (summaryDisplay.isAverageEstimated) stateDescription = "非官方試算平均"
                        },
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.displayMediumEmphasized.copy(fontFeatureSettings = "tnum"),
                    )
                    val deltaText = if (summaryDisplay.hasOfficialAverage) heroAverageDeltaTextShort(analysis) else null
                    if (deltaText != null) {
                        val deltaColor = semanticDiffColor(analysis.comparison?.averageDelta ?: 0.0)
                        Surface(
                            shape = CircleShape,
                            color = deltaColor.copy(alpha = 0.16f),
                            modifier = Modifier.padding(bottom = 6.dp),
                        ) {
                            Text(
                                text = deltaText,
                                color = deltaColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "總分 ${summaryDisplay.totalText}",
                    modifier = Modifier.semantics {
                        if (summaryDisplay.isTotalEstimated) stateDescription = "非官方試算總分"
                    },
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                )
                if (summaryDisplay.isTotalEstimated || summaryDisplay.isAverageEstimated) {
                    Text(
                        text = "* 非官方試算",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    )
                }
            }

            Text(
                text = rankLine,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            )

            HeroChipFlow(
                analysis = analysis,
                hasSubjects = report.subjects.isNotEmpty(),
                flunkCount = flunkCount,
            )

            if (summaryDisplay.needsCreditAttention) {
                Surface(
                    onClick = hapticClick(onOpenCreditSettings),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedRoundedSymbol(
                            icon = "warning",
                            size = 18.dp,
                            tint = ScoreTheme.semanticColors.warning,
                            contentDescription = null,
                        )
                        Text(
                            text = "學分待確認",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        OutlinedRoundedSymbol(
                            icon = "keyboard_arrow_right",
                            size = 18.dp,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            contentDescription = null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroChip(
    text: String,
    containerColor: Color,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    icon: String? = null,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                OutlinedRoundedSymbol(icon = icon, size = 14.dp, tint = contentColor, contentDescription = null)
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun HeroChipFlow(
    analysis: GradeAnalysis,
    hasSubjects: Boolean,
    flunkCount: Int,
) {
    val classPercent = analysis.classPercentile?.topPercent
    val categoryPercent = analysis.categoryPercentile?.topPercent
    val chipContainerColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.11f)
    val chipContentColor = MaterialTheme.colorScheme.onPrimaryContainer

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (classPercent != null) {
            HeroChip(
                text = "班級前 $classPercent%",
                containerColor = chipContainerColor,
                contentColor = chipContentColor,
            )
        }
        if (categoryPercent != null) {
            HeroChip(
                text = "類組前 $categoryPercent%",
                containerColor = chipContainerColor,
                contentColor = chipContentColor,
            )
        }
        if (hasSubjects) {
            if (flunkCount > 0) {
                HeroChip(
                    text = "$flunkCount 科未及格",
                    containerColor = ScoreTheme.semanticColors.negative.copy(alpha = 0.18f),
                    contentColor = ScoreTheme.semanticColors.negative,
                    icon = "warning",
                )
            } else {
                HeroChip(
                    text = "全科及格",
                    containerColor = ScoreTheme.semanticColors.positive.copy(alpha = 0.16f),
                    contentColor = ScoreTheme.semanticColors.positive,
                    icon = "check_circle",
                )
            }
        }
    }
}

private fun heroRankLine(summary: ExamSummary?, student: StudentInfo): String {
    val classRank = formatRank(summary?.classRank, summary?.classCount, student.showClassRankCount)
    val categoryRank = formatRank(summary?.categoryRank, summary?.categoryRankCount, student.showCategoryRankCount)
    return "班排 ${if (student.showClassRank) classRank else "--"} ・ 類排 ${if (student.showCategoryRank) categoryRank else "--"}"
}

private fun heroAverageDeltaTextShort(analysis: GradeAnalysis): String? {
    val delta = analysis.comparison?.averageDelta ?: return null
    return when {
        delta > 0.05 -> "↑ +${"%.1f".format(delta)}"
        delta < -0.05 -> "↓ ${"%.1f".format(delta)}"
        else -> "→ 持平"
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GradeReminderDetailsDialog(
    reminderState: GradeReminderState,
    studentNo: String,
    selectedYearValue: String?,
    selectedExamValue: String?,
    isStarting: Boolean,
    notificationsAvailable: Boolean,
    isBatteryOptimizationIgnored: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val now = System.currentTimeMillis()
    val isActiveForSelection = reminderState.isActiveFor(
        studentNo = studentNo,
        yearValue = selectedYearValue,
        examValue = selectedExamValue,
        nowMillis = now,
    )
    val lastCheckedText = reminderState.lastCheckedAtMillis?.let { "上次檢查時間 ${formatReminderTime(it)}" }
        ?: "尚未檢查"
    val otherExamName = reminderState.examName.ifBlank { "段考" }
    val primaryActionLabel = when {
        isActiveForSelection -> "停止"
        isStarting -> "啟用中..."
        !notificationsAvailable -> "開啟通知設定"
        isBatteryOptimizationIgnored -> "開始"
        else -> "開啟電池設定"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("段考更新提醒") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "新成績、排名、五標等會在有變動時通知你。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    isActiveForSelection -> {
                        InlineStatus(
                            message = if (notificationsAvailable) {
                                "正在監控這次考試，每 15 分鐘會檢查一次更新"
                            } else {
                                "通知已關閉，背景檢查暫停"
                            },
                        )
                        Text(
                            text = "${formatRemaining(reminderState.expiresAtMillis, now)}後自動停止 · $lastCheckedText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    reminderState.isActive(now) -> {
                        InlineStatus(
                            message = if (notificationsAvailable) {
                                "目前正在監控其他考試"
                            } else {
                                "其他考試的提醒因通知關閉而暫停"
                            },
                        )
                        Text(
                            text = otherExamName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    !notificationsAvailable && !isBatteryOptimizationIgnored -> {
                        InlineStatus(message = "需要開啟通知和電池最佳化設定")
                        Text(
                            text = "通知用來提醒你；電池最佳化設定能讓 app 在背景檢查更新。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    !notificationsAvailable -> {
                        InlineStatus(message = "需要開啟通知")
                        Text(
                            text = "允許 app 傳送通知，成績資訊更新時才能提醒你。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    !isBatteryOptimizationIgnored -> {
                        InlineStatus(message = "需要開啟電池最佳化設定")
                        Text(
                            text = "允許 app 不受電池最佳化限制，才能在背景檢查更新。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> InlineStatus(message = "點擊開始以繼續")
                }
                if (reminderState.isActive(now) && !notificationsAvailable) {
                    TextButton(
                        onClick = hapticClick(onOpenNotificationSettings),
                        shapes = ButtonDefaults.shapes(),
                    ) { Text("開啟段考通知設定") }
                }
            }
        },
        confirmButton = {
            if (isActiveForSelection) {
                TextButton(enabled = !isStarting, onClick = onStop, shapes = ButtonDefaults.shapes()) {
                    Text(primaryActionLabel)
                }
            } else {
                TextButton(enabled = !isStarting, onClick = onStart, shapes = ButtonDefaults.shapes()) {
                    Text(primaryActionLabel)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("關閉") }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GradeReminderChangeDialog(
    changeSet: GradeChangeSet,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("成績資訊已更新") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = changeSet.examName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                GradeReminderText.detailLines(changeSet).forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("知道了") }
        },
    )
}

@Composable
private fun InlineStatus(
    message: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = message,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.small)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun formatReminderTime(timeMillis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timeMillis))

private fun formatRemaining(expiresAtMillis: Long, nowMillis: Long): String {
    val remainingMillis = (expiresAtMillis - nowMillis).coerceAtLeast(0L)
    val hours = TimeUnit.MILLISECONDS.toHours(remainingMillis)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(remainingMillis) % 60
    return when {
        hours > 0 -> "${hours}小時${minutes}分"
        minutes > 0 -> "${minutes}分"
        else -> "不到 1 分鐘"
    }
}

@Composable
private fun OverviewSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SkeletonBlock(height = 176.dp)
        repeat(4) { SkeletonBlock(height = 72.dp) }
    }
}

@Composable
private fun SkeletonBlock(height: Dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium),
    )
}

@Composable
private fun EmptyPanel(message: String, onReload: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.size(88.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                OutlinedRoundedSymbol(icon = "refresh", size = 40.dp, contentDescription = null)
            }
        }
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onReload, shapes = ButtonDefaults.shapes()) {
            Text("重新整理")
        }
    }
}

@Composable
internal fun GradeCreditSettingsMenuItem(
    needsAttention: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    PocketOverflowMenuItem(
        text = {
            Column {
                Text("學分設定")
                if (needsAttention) {
                    Text(
                        "學分待確認",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        leadingIcon = { OutlinedRoundedSymbol("settings", contentDescription = null) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Suppress("unused")
private fun diffSentence(diff: Double): String = when {
    diff > 0.05 -> "高於平均 ${"%.1f".format(abs(diff))}"
    diff < -0.05 -> "低於平均 ${"%.1f".format(abs(diff))}"
    else -> "接近班級平均"
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
