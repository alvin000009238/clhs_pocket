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
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.clhs.score.data.ExamSelection
import com.clhs.score.data.GradeAnalysis
import com.clhs.score.data.GradeChangeSet
import com.clhs.score.data.GradeReminderState
import com.clhs.score.data.GradeReminderText
import com.clhs.score.data.GradeReport
import com.clhs.score.data.GradeSummaryDisplay
import com.clhs.score.data.YearTermOption
import com.clhs.score.data.adjacentExams
import com.clhs.score.data.SubjectAnalysis
import com.clhs.score.data.cleanSubjectName
import com.clhs.score.data.parseYearTerm
import com.clhs.score.notifications.NotificationChannels
import com.clhs.score.notifications.canPostNotifications
import com.clhs.score.notifications.hasPostNotificationsPermission
import com.clhs.score.notifications.openNotificationChannelSettings
import com.clhs.score.notifications.shouldShowPostNotificationsRationale
import com.clhs.score.reminders.BatteryOptimizationHelper
import com.clhs.score.ui.navigation.navigationContentPadding
import com.clhs.score.viewmodel.GradesUiState
import com.clhs.score.viewmodel.SimulatorCreditUiState
import com.clhs.score.viewmodel.simulatorCreditIdentity
import com.clhs.score.viewmodel.summaryDisplay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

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
    Report("成績"),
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
    onOpenScoreSimulatorForSubject: (String?, Int?) -> Unit = { _, _ -> onOpenScoreSimulator() },
    onOpenSubjectTrendForSubject: (String?) -> Unit = { onOpenSubjectTrend() },
    onOpenExamComparison: () -> Unit = {},
    onOpenExamComparisonFromSummary: () -> Unit = onOpenExamComparison,
) {
    val summaryDisplay = remember(
        creditState,
        state.report,
        state.studentNo,
        state.selectedYearValue,
        state.selectedExamValue,
    ) {
        creditState.summaryDisplay(state.report, state.studentNo, state.selectedYearValue, state.selectedExamValue)
    }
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
    var selectedDetailSubjectIndex by rememberSaveable(state.selectedYearValue, state.selectedExamValue) {
        mutableStateOf<Int?>(null)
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
    val placeholderScrollState = rememberScrollState()
    val visibleScrollState = when {
        state.report == null || state.analysis == null -> placeholderScrollState
        pagerState.settledPage == GradesDestination.Analysis.ordinal -> analysisScrollState
        else -> reportScrollState
    }
    com.clhs.score.ui.navigation.RegisterRootScroll(visibleScrollState)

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
    val selectedDetailAnalysis = remember(state.analysis, selectedDetailSubjectIndex) {
        val index = selectedDetailSubjectIndex ?: return@remember null
        state.analysis?.subjects?.getOrNull(index)
    }
    if (selectedDetailAnalysis != null) {
        val key = cleanSubjectName(selectedDetailAnalysis.subject.subjectName)
        SubjectDetailSheet(
            analysis = selectedDetailAnalysis,
            credit = validAppliedCredits[key],
            onOpenTrend = { subjectName -> onOpenSubjectTrendForSubject(subjectName) },
            onOpenSimulator = { subjectName -> onOpenScoreSimulatorForSubject(subjectName, null) },
            onDismiss = { selectedDetailSubjectIndex = null },
        )
    }

    val openSubjectDetail: (SubjectAnalysis) -> Unit = { subject ->
        selectedDetailSubjectIndex = state.analysis?.subjects?.indexOf(subject)?.takeIf { it >= 0 }
        onToggleSubject(subject.subject.subjectName)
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
        val minimumFlingVelocity = with(LocalDensity.current) { 400.dp.toPx() }
        val headerSnapProvider = remember(pagerState, minimumFlingVelocity) {
            object : SnapLayoutInfoProvider {
                override fun calculateApproachOffset(velocity: Float, decayOffset: Float) = 0f

                override fun calculateSnapOffset(velocity: Float): Float {
                    // The header drag never reaches HorizontalPager's pointer input.
                    val offset = pagerState.currentPageOffsetFraction
                    val targetPage = pagerState.currentPage + when {
                        velocity >= minimumFlingVelocity && offset > 0f -> 1
                        velocity <= -minimumFlingVelocity && offset < 0f -> -1
                        else -> 0
                    }
                    val pageSize = pagerState.layoutInfo.let { it.pageSize + it.pageSpacing }
                    return pagerState.getOffsetDistanceInPages(targetPage) * pageSize
                }
            }
        }
        val headerFling = rememberSnapFlingBehavior(headerSnapProvider)
        val reverseHorizontalDrag = ScrollableDefaults.reverseDirection(
            LocalLayoutDirection.current, Orientation.Horizontal, reverseScrolling = false,
        )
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
                            pagerState = pagerState,
                            onSelectTab = { index ->
                                pagerScope.launch { pagerState.animateScrollToPage(index) }
                            },
                            modifier = Modifier.width(280.dp),
                        )
                    }
                } else {
                    Column {
                        GradeExamSwitcherBar(
                            state = state,
                            onOpenPicker = { showExamPickerSheet = true },
                            onSelectExamInYear = onSelectExamInYear,
                        )
                        if (hasReport) {
                            GradesTopTabBar(
                                pagerState = pagerState,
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
            Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                GradesHeaderLayout(
                    scrollState = visibleScrollState,
                    header = {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxWidth()
                                .scrollable(
                                    state = pagerState,
                                    orientation = Orientation.Horizontal,
                                    enabled = hasReport,
                                    reverseDirection = reverseHorizontalDrag,
                                    flingBehavior = headerFling,
                                )
                                .scrollable(visibleScrollState, Orientation.Vertical, reverseDirection = true)
                                .background(MaterialTheme.colorScheme.surface),
                        ) {
                            Column(
                                modifier = Modifier.align(Alignment.TopCenter)
                                    .widthIn(max = 1200.dp)
                                    .fillMaxWidth()
                                    .padding(top = padding.calculateTopPadding())
                                    .padding(horizontal = gradesHorizontalInset(maxWidth)),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                content = { gradesHeader() },
                            )
                        }
                    },
                ) { headerHeightPx ->
                    val report = state.report
                    val analysis = state.analysis
                    when {
                        report == null && (state.isLoadingStructure || state.isLoadingGrades) -> GradesTabPage(
                            scrollState = placeholderScrollState,
                            contentPadding = padding,
                            headerHeightPx = headerHeightPx,
                            headerScrollState = visibleScrollState,
                        ) { OverviewSkeleton() }

                        report == null -> GradesTabPage(
                            scrollState = placeholderScrollState,
                            contentPadding = padding,
                            headerHeightPx = headerHeightPx,
                            headerScrollState = visibleScrollState,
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
                            scrollState = placeholderScrollState,
                            contentPadding = padding,
                            headerHeightPx = headerHeightPx,
                            headerScrollState = visibleScrollState,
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
                                headerHeightPx = headerHeightPx,
                                headerScrollState = visibleScrollState,
                            ) {
                                when (destination) {
                                    GradesDestination.Report.ordinal -> GradesReportTab(
                                        report = report,
                                        analysis = analysis,
                                        summaryDisplay = summaryDisplay,
                                        canOpenComparison = state.structure.sumOf { it.exams.size } >= 2,
                                        onSelectSubject = openSubjectDetail,
                                        onOpenCreditSettings = onOpenCreditSettings,
                                        onOpenExamComparison = onOpenExamComparisonFromSummary,
                                    )

                                    GradesDestination.Analysis.ordinal -> GradesAnalysisTab(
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
private fun GradesHeaderLayout(
    scrollState: ScrollState,
    header: @Composable () -> Unit,
    body: @Composable (headerHeightPx: Int) -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val headerPlaceable = subcompose("header", header).single()
            .measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val bodyPlaceable = subcompose("body") { body(headerPlaceable.height) }.single()
            .measure(constraints)

        layout(constraints.maxWidth, constraints.maxHeight) {
            bodyPlaceable.placeRelative(0, 0)
            headerPlaceable.placeRelative(0, -scrollState.value.coerceAtMost(headerPlaceable.height))
        }
    }
}

@Composable
private fun GradesTopTabBar(
    pagerState: PagerState,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    PrimaryTabRow(
        selectedTabIndex = pagerState.currentPage,
        modifier = modifier.testTag("gradesPageNavigation"),
        containerColor = Color.Transparent,
        indicator = {
            TabRowDefaults.PrimaryIndicator(
                width = Dp.Unspecified,
                modifier = Modifier.tabIndicatorLayout { measurable, constraints, tabs ->
                    val first = tabs.first()
                    val last = tabs.last()
                    val fraction = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f)
                    val indicatorWidth = lerp(first.contentWidth, last.contentWidth, fraction).roundToPx()
                    val center = lerp(first.left + first.width / 2, last.left + last.width / 2, fraction)
                    val indicator = measurable.measure(Constraints.fixedWidth(indicatorWidth))
                    layout(constraints.maxWidth, indicator.height) {
                        indicator.placeRelative(center.roundToPx() - indicatorWidth / 2, 0)
                    }
                },
            )
        },
        divider = {},
    ) {
        GradesDestination.entries.forEach { destination ->
            Tab(
                selected = pagerState.currentPage == destination.ordinal,
                onClick = hapticClick { onSelectTab(destination.ordinal) },
                modifier = Modifier.heightIn(min = 48.dp),
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = { Text(destination.label, style = MaterialTheme.typography.titleSmall) },
            )
        }
    }
}

@Composable
private fun GradesTabPage(
    scrollState: ScrollState,
    contentPadding: PaddingValues,
    headerHeightPx: Int,
    headerScrollState: ScrollState,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .navigationContentPadding(),
    ) {
        val headerHeight = with(LocalDensity.current) { headerHeightPx.toDp() }
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1200.dp)
                .fillMaxWidth()
                .padding(top = headerHeight + 12.dp, bottom = contentPadding.calculateBottomPadding())
                .padding(horizontal = gradesHorizontalInset(maxWidth)),
        ) {
            Column(
                Modifier.offset {
                    // Align only the shared header space. Each page keeps its deeper content offset.
                    val pageHeaderScroll = scrollState.value.coerceAtMost(headerHeightPx)
                    val sharedHeaderScroll = headerScrollState.value.coerceAtMost(headerHeightPx)
                    IntOffset(0, pageHeaderScroll - sharedHeaderScroll)
                }.rootBodyMotion(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                content()
            }
        }
    }
}

private fun gradesHorizontalInset(width: Dp): Dp = when {
    width < 360.dp -> 12.dp
    width >= 840.dp -> 24.dp
    else -> 16.dp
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
        val stackButtons = maxWidth < 232.dp * density.fontScale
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
                shapes = ButtonDefaults.shapes(
                    shape = MaterialTheme.shapes.large,
                    pressedShape = MaterialTheme.shapes.small,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = summaryLabel,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(4.dp))
                OutlinedRoundedSymbol(icon = "keyboard_arrow_down", size = 20.dp, contentDescription = null)
            }
        }
        val stepButtons: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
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
                IconButton(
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
internal fun ExamPickerBottomSheet(
    structure: List<YearTermOption>,
    selectedYearValue: String?,
    selectedExamValue: String?,
    isLoadingGrades: Boolean = false,
    onSelectExam: (yearValue: String, examValue: String) -> Unit,
    onSelectEmptyYear: ((yearValue: String) -> Unit)? = null,
    onDismiss: () -> Unit,
    title: String = "選擇學期與考試",
    includeEmptyYears: Boolean = true,
    isExamEnabled: (yearValue: String, examValue: String) -> Boolean = { _, _ -> true },
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val orderedTerms = remember(structure, includeEmptyYears) {
        structure
            .filter { includeEmptyYears || it.exams.isNotEmpty() }
            .sortedWith(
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
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                orderedTerms.forEach { yearTerm ->
                    item(key = "header_${yearTerm.value}") {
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
                    if (yearTerm.exams.isEmpty()) {
                        item(key = "empty_${yearTerm.value}") {
                            SegmentedListItem(
                                onClick = { onSelectEmptyYear?.invoke(yearTerm.value) },
                                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                                colors = ListItemDefaults.segmentedColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text("此學期尚無可查詢考試", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        val reversedExams = yearTerm.exams.asReversed()
                        itemsIndexed(
                            items = reversedExams,
                            key = { _, exam -> "${yearTerm.value}_${exam.value}" },
                            contentType = { _, _ -> "exam-option" },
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
                                enabled = isExamEnabled(yearTerm.value, exam.value),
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
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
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
    canOpenComparison: Boolean,
    onSelectSubject: (com.clhs.score.data.SubjectAnalysis) -> Unit,
    onOpenCreditSettings: () -> Unit,
    onOpenExamComparison: () -> Unit,
) {
    val summaryBlock: @Composable () -> Unit = {
        ExamReportSummary(
            report = report,
            analysis = analysis,
            summaryDisplay = summaryDisplay,
            canOpenComparison = canOpenComparison,
            onOpenCreditSettings = onOpenCreditSettings,
            onOpenExamComparison = onOpenExamComparison,
        )
    }

    val subjectsBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CompactSubjectsList(
                analyses = analysis.subjects,
                reportedFlunkCount = report.examSummary?.flunkCount ?: 0,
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
private fun ExamReportSummary(
    report: GradeReport,
    analysis: GradeAnalysis,
    summaryDisplay: GradeSummaryDisplay,
    canOpenComparison: Boolean,
    onOpenCreditSettings: () -> Unit,
    onOpenExamComparison: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val summary = report.examSummary
    val student = report.studentInfo
    val comparison = analysis.comparison.takeIf { summaryDisplay.hasOfficialAverage }
    val average: @Composable (Modifier) -> Unit = { modifier ->
        Surface(
            modifier = modifier,
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.primary,
            contentColor = colors.onPrimary,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text("加權平均", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = summaryDisplay.averageText,
                    style = MaterialTheme.typography.displayMediumEmphasized.copy(fontFeatureSettings = "tnum"),
                )
                Text(
                    text = "總分 ${summaryDisplay.totalText}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                )
                if (summaryDisplay.isTotalEstimated || summaryDisplay.isAverageEstimated) {
                    Text("* 非官方試算", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    val ranks: @Composable (Modifier, Boolean) -> Unit = { modifier, isStacked ->
        Surface(
            modifier = modifier,
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.Center) {
                FlowRow(
                    maxItemsInEachRow = if (isStacked) 2 else 1,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ExamRankMetric(
                        label = "班排",
                        value = if (student.showClassRank) {
                            formatRank(summary?.classRank, summary?.classCount, student.showClassRankCount)
                        } else "--",
                        percentile = analysis.classPercentile?.topPercent
                            ?.takeIf { student.showClassRank }?.let { "班級前 $it%" },
                    )
                    ExamRankMetric(
                        label = "類排",
                        value = formatRank(summary?.categoryRank, summary?.categoryRankCount, showCount = true),
                        percentile = analysis.categoryPercentile?.topPercent?.let { "類組前 $it%" },
                    )
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 312.dp * LocalDensity.current.fontScale) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    average(Modifier.weight(1.12f).fillMaxHeight())
                    ranks(Modifier.weight(1f).fillMaxHeight(), false)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    average(Modifier.fillMaxWidth())
                    ranks(Modifier.fillMaxWidth(), true)
                }
            }
        }
        if (comparison != null) {
            ExamSummaryNote(
                text = "較${comparison.previousExamName} · ${comparison.summaryText}",
                onClick = onOpenExamComparison.takeIf { canOpenComparison },
                actionLabel = "查看段考對比",
            )
        }
        if (summaryDisplay.needsCreditAttention) {
            ExamSummaryNote("學分待確認", onOpenCreditSettings, "開啟學分設定")
        }
    }
}

@Composable
private fun ExamRankMetric(label: String, value: String, percentile: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
        )
        if (percentile != null) {
            Text(percentile, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"))
        }
    }
}

@Composable
private fun ExamSummaryNote(text: String, onClick: (() -> Unit)?, actionLabel: String) {
    if (onClick == null) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Text(
                text = text,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            )
        }
    } else {
        FilledTonalButton(
            onClick = hapticClick(onClick),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { this.onClick(label = actionLabel, action = null) },
            shapes = ButtonDefaults.shapes(
                shape = MaterialTheme.shapes.large,
                pressedShape = MaterialTheme.shapes.small,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            )
            OutlinedRoundedSymbol("keyboard_arrow_right", size = 18.dp, contentDescription = null)
        }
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
