package com.clhs.score.ui.calendar

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.clhs.score.data.FakeData
import com.clhs.score.data.PersonalCalendarEvent
import com.clhs.score.data.PersonalCalendarTime
import com.clhs.score.data.SCHOOL_CALENDAR_SEARCH_MAX_LENGTH
import com.clhs.score.data.SCHOOL_COURSE_ZONE
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.overlaps
import com.clhs.score.ui.FloatingSubpageLayout
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.PocketOverflowDropdownMenu
import com.clhs.score.ui.PocketOverflowMenuItem
import com.clhs.score.ui.PocketSearchToolbar
import com.clhs.score.ui.hapticClick
import com.clhs.score.ui.pocketFloatingShadow
import com.clhs.score.ui.pocketOverflowMenuAnchor
import com.clhs.score.ui.rememberPocketOverflowMenuState
import com.clhs.score.ui.navigation.PersonalCalendarLaunch
import com.clhs.score.ui.readingContentPadding
import com.clhs.score.ui.rememberLoadingShimmerProgress
import com.clhs.score.ui.theme.PocketMotion
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.viewmodel.SchoolCalendarUiState
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class CalendarEntry(
    val event: SchoolCalendarEvent,
    val personal: PersonalCalendarEvent? = null,
    val countdown: Boolean = false,
) {
    val local: Boolean get() = personal != null || countdown
    val key: String get() = when { countdown -> "countdown-${event.id}"; local -> "personal-${event.id}"; else -> "school-${event.id}" }
    val source: String get() = when { countdown -> "倒數"; local -> "個人"; else -> "校方" }
}

private val entryOrder = compareByDescending<CalendarEntry> { it.event.isAllDay }
    .thenBy { it.event.start }.thenBy { it.event.endExclusive }.thenBy { it.key }
private val dateHeadingFormatter = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.TAIWAN)
private val calendarWeekday = DateTimeFormatter.ofPattern("EEE", Locale.TAIWAN)
private val agendaClock = DateTimeFormatter.ofPattern("HH:mm")
private val fullDateFormatter = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日", Locale.TAIWAN)
private val cacheFormatter = DateTimeFormatter.ofPattern("M/d HH:mm").withZone(SCHOOL_COURSE_ZONE)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SchoolCalendarScreen(
    uiState: SchoolCalendarUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onOpenGoogleCalendar: () -> Unit,
    onAddToHome: (SchoolCalendarEvent) -> Unit,
    onNoticeShown: () -> Unit,
    targetEventId: String? = null,
    personalLaunch: PersonalCalendarLaunch? = null,
    onSavePersonal: suspend (PersonalCalendarEvent, Boolean) -> Unit = { _, _ -> },
    onDeletePersonal: suspend (String) -> Unit = {},
    onClearPersonal: suspend () -> Unit = {},
    onRetryPersonal: () -> Unit = {},
    initialListMode: Boolean = false,
    countdowns: List<SchoolCalendarEvent> = emptyList(),
    targetCountdownId: String? = null,
    countdownsLoading: Boolean = false,
    onEditCountdown: (String) -> Unit = {},

) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableStateOf(LocalDateTime.now(SCHOOL_COURSE_ZONE)) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = LocalDateTime.now(SCHOOL_COURSE_ZONE)
                delay((60L - now.second) * 1000L - now.nano / 1_000_000L)
            }
        }
    }
    val today = now.toLocalDate()
    val snackbar = remember { SnackbarHostState() }
    val pullToRefresh = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    var searchText by rememberSaveable { mutableStateOf(uiState.searchQuery) }
    var searchOpen by rememberSaveable { mutableStateOf(uiState.searchQuery.isNotEmpty()) }
    var listMode by rememberSaveable { mutableStateOf(initialListMode) }
    var dayNumber by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var pickDay by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var detailKey by rememberSaveable(targetEventId, personalLaunch, targetCountdownId) {
        mutableStateOf(
            when (personalLaunch) {
                is PersonalCalendarLaunch.Detail -> "personal-${personalLaunch.id}"
                else -> targetCountdownId?.let { "countdown-$it" } ?: targetEventId?.let { "school-$it" }
            },
        )
    }
    var editorOpen by rememberSaveable(personalLaunch) { mutableStateOf(personalLaunch == PersonalCalendarLaunch.Create) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorDate by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }

    val selected = LocalDate.ofEpochDay(dayNumber)
    val month = YearMonth.from(selected)
    val entries = remember(uiState.events, uiState.personalEvents, countdowns) {
        uiState.events.map { CalendarEntry(it) } + uiState.personalEvents.map { CalendarEntry(it.asCalendarEvent(), it) } +
            countdowns.map { CalendarEntry(it, countdown = true) }
    }
    val search = searchText.trim()
    val agendaMode = listMode && search.isEmpty()
    var agendaJump by rememberSaveable { mutableStateOf(today.toEpochDay().takeIf { initialListMode }) }
    var previousSearch by rememberSaveable { mutableStateOf(search) }
    val monthEntries = remember(entries, month) {
        entries.filter { entry ->
            entry.event.overlaps(month.atDay(1).atStartOfDay(), month.plusMonths(1).atDay(1).atStartOfDay())
        }
    }
    val dayEntries = remember(monthEntries, selected) {
        monthEntries.filter {
            it.event.overlaps(selected.atStartOfDay(), selected.plusDays(1).atStartOfDay())
        }.sortedWith(entryOrder)
    }
    val agendaDays = remember(agendaMode, entries, today, selected) {
        if (!agendaMode) emptyMap() else sortedMapOf<LocalDate, MutableList<CalendarEntry>>().apply {
            for (entry in entries.sortedWith(entryOrder)) {
                for (date in calendarAgendaDates(entry.event)) {
                    getOrPut(date) { mutableListOf() }.add(entry)
                }
            }
            putIfAbsent(today, mutableListOf())
            putIfAbsent(selected, mutableListOf())
        }
    }
    val agendaDate by remember(listState, selected) {
        derivedStateOf {
            listState.layoutInfo.visibleItemsInfo
                .firstNotNullOfOrNull { item ->
                    if (item.offset + item.size <= 0) return@firstNotNullOfOrNull null
                    val key = item.key as? String ?: return@firstNotNullOfOrNull null
                    if (!key.startsWith("agenda:")) return@firstNotNullOfOrNull null
                    key.substringAfter(':').substringBefore(':').toLongOrNull()?.let(LocalDate::ofEpochDay)
                } ?: selected
        }
    }
    val headerItems = (if (agendaMode) 1 else 2) + listOf(uiState.personalReadFailed, uiState.errorMessage != null, uiState.isInitialLoading).count { it }
    LaunchedEffect(agendaJump, agendaDays, headerItems) {
        val requested = agendaJump?.let(LocalDate::ofEpochDay) ?: return@LaunchedEffect
        if (!agendaMode || requested !in agendaDays) return@LaunchedEffect
        val previousItems = agendaDays.entries.takeWhile { it.key < requested }.sumOf { 1 + it.value.size }
        listState.scrollToItem(headerItems + previousItems)
        agendaJump = null
    }
    var targetPositioned by rememberSaveable(targetEventId) { mutableStateOf(false) }
    val schoolTarget = uiState.events.firstOrNull { it.id == targetEventId }
    LaunchedEffect(schoolTarget, selected) {
        if (schoolTarget == null || targetPositioned) return@LaunchedEffect
        val targetDate = schoolTarget.start.toLocalDate()
        if (targetDate != selected) {
            dayNumber = targetDate.toEpochDay()
            return@LaunchedEffect
        }
        val index = calendarEventListIndex(
            mapOf(selected to dayEntries.map { it.event }),
            schoolTarget.id,
            hasRecurringWarning = false,
            includeDateHeading = true,
        ) ?: return@LaunchedEffect
        listState.scrollToItem(headerItems + index)
        targetPositioned = true
    }
    val targetCountdown = countdowns.firstOrNull { it.id == targetCountdownId }
    LaunchedEffect(targetCountdown?.start) {
        targetCountdown?.let { dayNumber = it.start.toLocalDate().toEpochDay() }
    }
    val canWrite = !uiState.personalLoading && !uiState.personalReadFailed
    val showDateAction = search.isEmpty() && !searchOpen && canWrite
    val collapseSearch = {
        focus.clearFocus()
        searchOpen = false
    }
    val closeSearch = {
        focus.clearFocus()
        searchText = ""
        onClearSearch()
        searchOpen = false
    }
    val openCreate: (LocalDate) -> Unit = {
        focus.clearFocus()
        editId = null
        editorDate = it.toEpochDay()
        editorOpen = true
    }
    val returnToCaller = targetEventId != null || personalLaunch != null || targetCountdownId != null
    val closeDetail: () -> Unit = {
        detailKey = null
        if (returnToCaller) onBack()
    }
    BackHandler(searchOpen && !editorOpen && detailKey == null, onBack = collapseSearch)
    LaunchedEffect(search) {
        if (search != previousSearch) {
            if (agendaMode) agendaJump = today.toEpochDay() else listState.scrollToItem(0)
        }
        previousSearch = search
    }
    LaunchedEffect(uiState.noticeMessage) {
        uiState.noticeMessage?.let { message ->
            val fetched = uiState.lastUpdatedAt?.let(cacheFormatter::format)
            snackbar.showSnackbar(if (fetched == null) message else "$message（$fetched）")
            onNoticeShown()
        }
    }

    FloatingSubpageLayout(
        onBack = if (searchOpen) collapseSearch else onBack,
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = if (showDateAction) 88.dp else 0.dp)) },
        toolbar = {
            PocketSearchToolbar(
                expanded = searchOpen,
                onExpandedChange = { if (it) searchOpen = true else collapseSearch() },
                query = searchText,
                onQueryChange = { searchText = it; onSearch(it) },
                maxLength = SCHOOL_CALENDAR_SEARCH_MAX_LENGTH,
                searchLabel = "搜尋行事曆",
                collapsedWidth = 96.dp,
            ) {
                CalendarOverflow("更多行事曆選項") { closeMenu ->
                    if (search.isEmpty()) {
                        PocketOverflowMenuItem(text = { Text(if (agendaMode) "回到今天" else "回到頂端") }, onClick = {
                            closeMenu()
                            if (agendaMode) agendaJump = today.toEpochDay()
                            else scope.launch { listState.animateScrollToItem(0) }
                        })
                    }
                    PocketOverflowMenuItem(text = { Text("Google 行事曆") }, onClick = {
                        closeMenu()
                        onOpenGoogleCalendar()
                    })
                    if (canWrite && uiState.personalEvents.isNotEmpty()) {
                        PocketOverflowMenuItem(text = { Text("管理個人行程") }, onClick = {
                            closeMenu()
                            confirmClear = true
                        })
                    }
                }
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            state = pullToRefresh,
            indicator = {},
            onRefresh = { focus.clearFocus(); onRefresh() },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val agendaViewport = (maxHeight - padding.calculateTopPadding() - 64.dp).coerceAtLeast(0.dp)
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
                    contentPadding = readingContentPadding(PaddingValues(
                        start = 12.dp, end = 12.dp, top = padding.calculateTopPadding() + if (agendaMode) 64.dp else 8.dp,
                        bottom = if (showDateAction) 112.dp else 88.dp,
                    )),
                ) {
                    item("calendar-header") {
                        Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (search.isEmpty() && !agendaMode) {
                                CalendarViewControls(
                                    listMode,
                                    onListMode = { mode ->
                                        listMode = mode
                                        if (mode) {
                                            dayNumber = today.toEpochDay()
                                            agendaJump = today.toEpochDay()
                                        }
                                    },
                                )
                            } else if (!searchOpen && search.isNotEmpty()) {
                                InputChip(
                                    selected = false,
                                    onClick = closeSearch,
                                    label = { Text("搜尋「$search」", maxLines = 2) },
                                    trailingIcon = { OutlinedRoundedSymbol("close", size = 18.dp, contentDescription = null) },
                                    modifier = Modifier.semantics { contentDescription = "清除搜尋「$search」" },
                                )
                            }
                        }
                    }
                    if (search.isEmpty() && !agendaMode) {
                        item("calendar-month") {
                            MonthCalendar(
                                selected = selected,
                                today = today,
                                listMode = listMode,
                                schoolEvents = uiState.events,
                                personalEvents = entries.filter { it.local }.map { it.event },
                                onSelect = { dayNumber = it.toEpochDay() },
                                onPickDate = { pickDay = true },
                            )
                        }
                    }
                    if (uiState.personalReadFailed) item("personal-error") {
                        CalendarStatus("暫時無法讀取個人行程", "重試", onRetryPersonal)
                    }
                    if (uiState.errorMessage != null) item("school-error") {
                        CalendarMessageState(
                            title = "暫時無法取得行事曆",
                            message = "無法同步校方行程，請檢查網路後再試。",
                            actionLabel = "重新整理",
                            onAction = onRefresh,
                            onOpenGoogleCalendar = onOpenGoogleCalendar,
                        )
                    }
                    if (uiState.isInitialLoading) item("school-loading") {
                        CalendarLoadingList()
                    }

                    val groups = when {
                        agendaMode -> emptyList()
                        search.isNotEmpty() -> {
                            val matches = entries.filter { entry ->
                                entry.event.title.contains(search, ignoreCase = true) ||
                                    entry.event.location?.contains(search, ignoreCase = true) == true ||
                                    entry.personal?.note?.contains(search, ignoreCase = true) == true
                            }
                            val (upcoming, past) = matches.partition { it.event.endExclusive.isAfter(now) }
                            listOf(
                                "即將到來與進行中" to upcoming.sortedWith(compareBy<CalendarEntry> { it.event.start }.then(entryOrder)),
                                "過往行程" to past.sortedWith(compareByDescending<CalendarEntry> { it.event.start }.then(entryOrder)),
                            ).filter { it.second.isNotEmpty() }
                        }
                        else -> listOf(dateHeading(selected, today) to dayEntries)
                    }
                    agendaDays.entries.forEachIndexed { index, (date, events) ->
                        val dateKey = "agenda:${date.toEpochDay()}"
                        val lastDay = index == agendaDays.size - 1
                        val showEvent: (CalendarEntry) -> Unit = { entry ->
                            focus.clearFocus()
                            detailKey = entry.key
                        }
                        item(dateKey) {
                            Column(if (lastDay) Modifier.heightIn(min = agendaViewport) else Modifier) {
                                if (index > 0) HorizontalDivider(
                                    Modifier.padding(top = 10.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                                CalendarHeading(dateHeading(date, today))
                                if (events.isEmpty() && !uiState.isInitialLoading && !uiState.personalLoading) {
                                    CalendarStatus("這天沒有行程")
                                }
                                if (lastDay) {
                                    events.forEach { entry ->
                                        CalendarAgendaRow(entry.event, date, entry.local, entry.countdown) { showEvent(entry) }
                                    }
                                }
                            }
                        }
                        if (!lastDay) itemsIndexed(events, key = { _, entry -> "$dateKey:${entry.key}" }) { _, entry ->
                            CalendarAgendaRow(entry.event, date, entry.local, entry.countdown) { showEvent(entry) }
                        }
                    }
                    groups.forEach { (heading, events) ->
                        item("heading-$heading") {
                            if (search.isEmpty()) CalendarSelectedDayHeading(selected, today)
                            else CalendarHeading(heading)
                        }
                        itemsIndexed(events, key = { _, entry -> entry.key }) { index, entry ->
                            val openDetails = {
                                focus.clearFocus()
                                detailKey = entry.key
                            }
                            if (search.isEmpty()) {
                                CalendarAgendaRow(entry.event, selected, entry.local, entry.countdown, openDetails)
                            } else {
                                CalendarSearchEventRow(entry, first = index == 0, onClick = openDetails)
                            }
                        }
                    }
                    if (agendaDays.isEmpty() && groups.none { it.second.isNotEmpty() } &&
                        !uiState.isInitialLoading && !uiState.personalLoading) {
                        item("calendar-empty") {
                            when {
                                search.isNotEmpty() -> CalendarStatus("找不到符合「$search」的行程", "清除搜尋", closeSearch)
                                selected == today && entries.none { it.event.endExclusive.isAfter(now) } ->
                                    CalendarStatus("目前沒有接下來的活動")
                                else -> CalendarStatus("這天沒有行程")
                            }
                        }
                    }
                    if (uiState.skippedRecurringEvents > 0) {
                        item("calendar-source") {
                            TextButton(onClick = onOpenGoogleCalendar, modifier = Modifier.padding(top = 8.dp)) {
                                Text("部分重複活動請在 Google 行事曆查看")
                            }
                        }
                    }
                }
                PullToRefreshDefaults.LoadingIndicator(
                    state = pullToRefresh,
                    isRefreshing = uiState.isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding() - 56.dp),
                )
                if (agendaMode && !searchOpen) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart)
                            .padding(start = 16.dp, top = padding.calculateTopPadding() + 6.dp),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        CalendarViewControls(listMode, onListMode = { mode ->
                            listMode = mode
                            if (!mode) scope.launch { listState.scrollToItem(0) }
                        })
                    }
                    AnimatedVisibility(
                        visible = listState.isScrollInProgress,
                        modifier = Modifier.align(Alignment.TopCenter)
                            .padding(top = padding.calculateTopPadding() + 64.dp),
                        enter = fadeIn(PocketMotion.stateChange()),
                        exit = fadeOut(PocketMotion.stateChange()),
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.87f),
                        ) {
                            Text(dateHeading(agendaDate, today),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                if (showDateAction) {
                    val creationDate = if (agendaMode) agendaDate else selected
                    val shape = MaterialTheme.shapes.extraLarge
                    Surface(
                        onClick = hapticClick { openCreate(creationDate) },
                        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 14.dp).pocketFloatingShadow(shape),
                        shape = shape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Row(
                            Modifier.heightIn(min = 54.dp).padding(horizontal = 20.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("於 ${creationDate.monthValue}月${creationDate.dayOfMonth}日新增", style = MaterialTheme.typography.labelLarge)
                            OutlinedRoundedSymbol("add", size = 20.dp, contentDescription = null)
                        }
                    }
                }
                AnimatedVisibility(
                    visible = !showDateAction && !searchOpen && listState.canScrollBackward && !listState.isScrollInProgress,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(4.dp),
                    enter = fadeIn(PocketMotion.stateChange()) +
                        slideInVertically(
                            animationSpec = PocketMotion.contentReflow(),
                            initialOffsetY = { height -> height / 3 },
                        ),
                    exit = fadeOut(PocketMotion.stateChange()) +
                        slideOutVertically(
                            animationSpec = PocketMotion.contentReflow(),
                            targetOffsetY = { height -> height / 3 },
                        ),
                ) {
                    Box(modifier = Modifier.padding(12.dp)) {
                        FloatingActionButton(
                            onClick = { scope.launch { listState.animateScrollToItem(0) } },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            OutlinedRoundedSymbol(
                                icon = "keyboard_arrow_up",
                                size = 28.dp,
                                contentDescription = "回到頂端",
                            )
                        }
                    }
                }
            }
        }
    }

    if (pickDay) CalendarDatePicker(selected, onDismiss = { pickDay = false }, onSelect = {
        dayNumber = it.toEpochDay()
        if (agendaMode) agendaJump = it.toEpochDay()
        pickDay = false
    })

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { if (!clearing) confirmClear = false },
            title = { Text("刪除所有個人行程？") },
            text = { Text("這會清除這部裝置上的所有個人行程。") },
            dismissButton = { TextButton(enabled = !clearing, onClick = { confirmClear = false }) { Text("取消") } },
            confirmButton = { TextButton(enabled = canWrite && !clearing, onClick = {
                clearing = true
                scope.launch {
                    val message = try {
                        onClearPersonal()
                        "已刪除所有個人行程"
                    } catch (_: java.io.IOException) {
                        "無法刪除個人行程，請再試一次"
                    } finally {
                        clearing = false
                        confirmClear = false
                    }
                    snackbar.showSnackbar(message)
                }
            }) { Text("全部刪除") } },
        )
    }

    val detail = entries.firstOrNull { it.key == detailKey }
    if (detailKey != null && !editorOpen) {
        val personalDetail = detailKey?.startsWith("personal-") == true
        val countdownDetail = detailKey?.startsWith("countdown-") == true
        val loading = if (countdownDetail) countdownsLoading else if (personalDetail) uiState.personalLoading else uiState.isInitialLoading || uiState.isRefreshing
        val failed = if (countdownDetail) false else if (personalDetail) uiState.personalReadFailed else uiState.errorMessage != null
        CalendarDetailSheet(
            entry = detail,
            loading = loading,
            failed = failed,
            failureLabel = if (personalDetail) "暫時無法讀取個人行程" else "暫時無法取得校方行程",
            canWrite = canWrite,
            onDismiss = closeDetail,
            onRetry = if (personalDetail) onRetryPersonal else onRefresh,
            onAddToHome = onAddToHome,
            onEditCountdown = onEditCountdown,
            onEdit = { event ->
                editId = event.id
                editorOpen = true
            },
            onDelete = { id ->
                onDeletePersonal(id)
                closeDetail()
                if (!returnToCaller) scope.launch { snackbar.showSnackbar("已刪除行程") }
            },
        )
    }

    if (editorOpen) {
        val editing = uiState.personalEvents.firstOrNull { it.id == editId }
        val closeEditor: () -> Unit = {
            editorOpen = false
            if (personalLaunch == PersonalCalendarLaunch.Create) onBack()
        }
        if (uiState.personalLoading || uiState.personalReadFailed || editId != null && editing == null) {
            AlertDialog(
                onDismissRequest = closeEditor,
                title = { Text(if (uiState.personalLoading) "讀取個人行程中" else "無法開啟個人行程") },
                text = { if (uiState.personalLoading) LinearProgressIndicator(Modifier.fillMaxWidth()) },
                confirmButton = if (uiState.personalReadFailed) {{ TextButton(onClick = onRetryPersonal) { Text("重試") } }} else {{}},
                dismissButton = { TextButton(onClick = closeEditor) { Text("關閉") } },
            )
        } else {
            CalendarEventEditor(
                original = editing,
                initialDate = LocalDate.ofEpochDay(editorDate),
                onDismiss = closeEditor,
                onSave = { event, isNew ->
                    onSavePersonal(event, isNew)
                    val eventDate = event.asCalendarEvent().start.toLocalDate()
                    if (!agendaMode || isNew) dayNumber = eventDate.toEpochDay()
                    if (agendaMode && isNew) agendaJump = eventDate.toEpochDay()
                    closeEditor()
                    if (personalLaunch != PersonalCalendarLaunch.Create) {
                        scope.launch {
                            if (!agendaMode && search.isEmpty()) listState.scrollToItem(0)
                            snackbar.showSnackbar("已儲存行程")
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun CalendarHeading(label: String) {
    Text(label, Modifier.fillMaxWidth().padding(start = 4.dp, top = 20.dp, bottom = 6.dp)
        .semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun CalendarSelectedDayHeading(date: LocalDate, today: LocalDate) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 8.dp).clearAndSetSemantics {
            heading()
            contentDescription = dateHeading(date, today)
        },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
        Text(
            if (date == today) "今天 · ${date.format(calendarWeekday)}" else date.format(calendarWeekday),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CalendarOverflow(
    label: String,
    enabled: Boolean = true,
    menu: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val menuState = rememberPocketOverflowMenuState { expanded = it }
    val close = { expanded = false }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled,
            modifier = Modifier.pocketOverflowMenuAnchor(menuState, enabled)) {
            OutlinedRoundedSymbol("more_vert", contentDescription = label)
        }
        PocketOverflowDropdownMenu(menuState, expanded, close) { menu(close) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CalendarViewControls(listMode: Boolean, onListMode: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer) {
            Row(Modifier.selectableGroup().padding(horizontal = 3.dp)) {
                listOf(false to "月曆", true to "清單").forEach { (mode, label) ->
                    val selected = mode == listMode
                    Box(Modifier.heightIn(min = 48.dp).clip(MaterialTheme.shapes.extraLarge)
                        .selectable(selected, role = Role.Tab, onClick = hapticClick { onListMode(mode) })
                        .padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text(label, Modifier.clip(MaterialTheme.shapes.extraLarge)
                            .background(if (selected) colors.secondaryContainer else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarStatus(message: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp)) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.let { TextButton(onClick = onAction) { Text(it) } }
    }
}

@Composable
private fun CalendarSearchEventRow(entry: CalendarEntry, first: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val event = entry.event
    val time = if (event.isAllDay) "全天" else event.start.format(agendaClock)
    val endTime = event.endExclusive.takeIf { !entry.countdown && !event.isAllDay && it.toLocalDate() == event.start.toLocalDate() }
        ?.format(agendaClock)
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val crossesDates = if (event.isAllDay) event.endExclusive.toLocalDate().minusDays(1) > event.start.toLocalDate()
        else event.endExclusive.toLocalDate() != event.start.toLocalDate()
    val timeDescription = if (entry.countdown && !event.isAllDay) time else eventTimeText(event).replace('\n', ' ')
    Surface(
        onClick = hapticClick(onClick),
        color = Color.Transparent,
    ) {
        Column {
            if (!first) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!largeText) {
                    Column(Modifier.width(49.dp).clearAndSetSemantics {
                        if (!crossesDates) contentDescription = timeDescription
                    }) {
                        Text(time, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = colors.onSurface)
                        endTime?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant) }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(event.start.toLocalDate().format(fullDateFormatter),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    Text(event.title, style = MaterialTheme.typography.titleMedium)
                    if (largeText || crossesDates) Text(
                        if (!largeText && event.isAllDay) timeDescription.removePrefix("全天 ") else timeDescription,
                        modifier = if (!largeText && event.isAllDay) Modifier.clearAndSetSemantics {
                            contentDescription = timeDescription
                        } else Modifier,
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (entry.local) Text(entry.source, color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium)
                        event.location?.let { Text(if (entry.local) "· $it" else it, style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarDetailSheet(
    entry: CalendarEntry?,
    loading: Boolean,
    failed: Boolean,
    failureLabel: String,
    canWrite: Boolean,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onAddToHome: (SchoolCalendarEvent) -> Unit,
    onEditCountdown: (String) -> Unit,
    onEdit: (PersonalCalendarEvent) -> Unit,
    onDelete: suspend (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirm by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            confirmValueChange = { !busy || it != SheetValue.Hidden },
        ),
    ) {
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                when {
                    entry == null && loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    entry == null && failed -> CalendarStatus(failureLabel, "重試", onRetry)
                    entry == null -> Text("這筆行程已移除或目前未收錄。", style = MaterialTheme.typography.titleMedium)
                    else -> CalendarDetailContent(entry) {
                        if (error) Text("無法刪除行程，請再試一次。", color = MaterialTheme.colorScheme.error)
                        if (entry.countdown) {
                            TextButton(onClick = { onEditCountdown(entry.event.id) }) { Text("編輯首頁倒數") }
                        } else if (entry.personal == null) {
                            Button(onClick = { onAddToHome(entry.event) }) { Text("加入首頁倒數元件") }
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TextButton(enabled = canWrite && !busy, onClick = { onEdit(entry.personal) }) {
                                    Text("編輯行程")
                                }
                                CalendarOverflow("更多個人行程選項", enabled = canWrite && !busy) { closeMenu ->
                                    PocketOverflowMenuItem(text = {
                                        Text("刪除行程", color = MaterialTheme.colorScheme.error)
                                    }, onClick = {
                                        closeMenu()
                                        confirm = true
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm && entry?.personal != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirm = false },
            title = { Text("刪除這筆行程？") },
            text = { Text(entry.event.title) },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text("取消") } },
            confirmButton = { TextButton(enabled = !busy && canWrite, onClick = {
                busy = true
                scope.launch {
                    try {
                        onDelete(entry.personal.id)
                    } catch (_: java.io.IOException) {
                        error = true
                    } finally {
                        busy = false
                        confirm = false
                    }
                }
            }) { Text("刪除") } },
        )
    }
}

@Composable
private fun CalendarDetailContent(entry: CalendarEntry, actions: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isPersonal = entry.personal != null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(entry.event.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.event.start.toLocalDate().format(fullDateFormatter), style = MaterialTheme.typography.titleMedium)
            Text(if (entry.countdown && !entry.event.isAllDay) entry.event.start.format(agendaClock)
                else eventTimeText(entry.event), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        entry.event.location?.let {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("地點", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Text(it, style = MaterialTheme.typography.bodyLarge)
            }
        }
        entry.personal?.note?.takeIf(String::isNotBlank)?.let {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("備註", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                Text(it, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Text(when { entry.countdown -> "首頁倒數"; isPersonal -> "個人行程"; else -> "校方行事曆" },
            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        HorizontalDivider(color = colors.outlineVariant)
        actions()
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun CalendarMessageState(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    onOpenGoogleCalendar: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth(),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(actionLabel)
                }
                onOpenGoogleCalendar?.let { openGoogleCalendar ->
                    FilledTonalButton(
                        onClick = openGoogleCalendar,
                        modifier = Modifier.fillMaxWidth(),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text("Google 行事曆")
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarLoadingList() {
    val shimmerProgress = rememberLoadingShimmerProgress("calendar-loading-shimmer")
    Column(
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "正在載入行事曆" },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LoadingBlock(height = 24.dp, widthFraction = 0.42f, shimmerProgress = shimmerProgress)
        repeat(4) { LoadingBlock(height = 84.dp, shimmerProgress = shimmerProgress) }
    }
}

@Composable
private fun LoadingBlock(
    height: Dp,
    widthFraction: Float = 1f,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    shimmerProgress: State<Float>,
) {
    val shape = MaterialTheme.shapes.large
    Spacer(
        modifier = Modifier
            .fillMaxWidth(widthFraction)
            .height(height)
            .clip(shape)
            .background(color)
            .drawWithCache {
                val shimmerWidth = size.width * 0.55f
                val startX = (size.width + shimmerWidth) * shimmerProgress.value - shimmerWidth
                val shimmerBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.20f),
                        Color.Transparent,
                    ),
                    start = Offset(startX, 0f),
                    end = Offset(startX + shimmerWidth, size.height),
                )
                onDrawBehind { drawRect(shimmerBrush) }
            },
    )
}

private fun dateHeading(date: LocalDate, today: LocalDate): String =
    if (date == today) "今天 · ${date.format(dateHeadingFormatter)}" else date.format(dateHeadingFormatter)

/** Locates an event or its date heading after the optional recurrence warning. */
internal fun calendarEventListIndex(
    groups: Map<LocalDate, List<SchoolCalendarEvent>>,
    eventId: String,
    hasRecurringWarning: Boolean,
    includeDateHeading: Boolean = false,
): Int? {
    var index = if (hasRecurringWarning) 1 else 0
    for (events in groups.values) {
        index += 1
        val eventIndex = events.indexOfFirst { it.id == eventId }
        if (eventIndex >= 0) return if (includeDateHeading) index - 1 else index + eventIndex
        index += events.size
    }
    return null
}

@Preview(name = "行事曆", widthDp = 390, heightDp = 844)
@Preview(name = "行事曆 · 深色", widthDp = 390, heightDp = 844, uiMode = 32)
@Preview(name = "行事曆 · 大字體", widthDp = 320, heightDp = 1000, fontScale = 2f)
@Preview(name = "行事曆 · 月格大字體", widthDp = 400, heightDp = 1000, fontScale = 2f)
@Composable
private fun CalendarContentPreview() = CalendarPreview()

@Preview(name = "行事曆 · 清單", widthDp = 390, heightDp = 844)
@Preview(name = "行事曆 · 清單深色", widthDp = 390, heightDp = 844, uiMode = 32)
@Preview(name = "行事曆 · 清單大字體", widthDp = 320, heightDp = 870, fontScale = 2f)
@Composable
private fun CalendarListPreview() = CalendarPreview(listMode = true)

@Preview(name = "行事曆 · 行程詳情", widthDp = 390, heightDp = 460)
@Composable
private fun CalendarDetailPreview() {
    val day = LocalDate.of(2026, 11, 27)
    val personal = PersonalCalendarEvent(
        "705a91ff-1d10-427d-9cd2-eca5eee8df09", "期中複習計畫",
        PersonalCalendarTime.AllDay(day.toString(), day.plusDays(1).toString()),
        "圖書館二樓", "帶上筆記和上次的練習卷。",
    )
    ScoreTheme {
        Surface {
            Box(Modifier.padding(24.dp)) {
                CalendarDetailContent(CalendarEntry(personal.asCalendarEvent(), personal)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = {}) { Text("編輯行程") }
                        CalendarOverflow("更多個人行程選項") { closeMenu ->
                            PocketOverflowMenuItem(text = { Text("刪除行程") }, onClick = closeMenu)
                        }
                    }
                }
            }
        }
    }
}

@Preview(name = "行事曆 · 搜尋結果", widthDp = 390, heightDp = 844)
@Composable
private fun CalendarSearchPreview() = CalendarPreview(search = "期中")

@Composable
private fun CalendarPreview(listMode: Boolean = false, search: String = "") {
    val today = LocalDate.now(SCHOOL_COURSE_ZONE)
    val month = YearMonth.from(today)
    val sampleDay = if (listMode) month.atDay(15) else today
    val agendaExamples = listOf(
        SchoolCalendarEvent("preview-book-fair", "圖書館年度書展", sampleDay.minusDays(1).atStartOfDay(),
            sampleDay.plusDays(4).atStartOfDay(), true),
        SchoolCalendarEvent("preview-club", "高一、高二社團成果彩排", sampleDay.atStartOfDay(),
            sampleDay.plusDays(1).atStartOfDay(), true, "活動中心"),
        SchoolCalendarEvent("preview-meeting", "策展小組會議", sampleDay.atTime(12, 0),
            sampleDay.atTime(13, 30), false, "圖書館二樓"),
        SchoolCalendarEvent("preview-show", "期末社團成果發表與校園交流活動", sampleDay.plusDays(1).atTime(15, 30),
            sampleDay.plusDays(1).atTime(17, 0), false),
    )
    val examples = listOf("班級幹部會議", "社團成果發表", "高二校外教學", "閱讀心得繳交")
        .mapIndexed { index, title ->
            val date = month.atDay(4 + 6 * index)
            SchoolCalendarEvent("preview-month-$index", title, date.atTime(9, 0), date.atTime(11, 0), false)
        }
    ScoreTheme {
        SchoolCalendarScreen(
            uiState = SchoolCalendarUiState(
                isInitialLoading = false,
                events = if (listMode) agendaExamples else FakeData.calendarEvents + examples + agendaExamples,
                searchQuery = search,
                personalEvents = listOf(PersonalCalendarEvent(
                    "705a91ff-1d10-427d-9cd2-eca5eee8df09", "期中複習計畫",
                    PersonalCalendarTime.AllDay(sampleDay.toString(), sampleDay.plusDays(1).toString()), "圖書館",
                )),
            ),
            countdowns = listOf(SchoolCalendarEvent("preview-countdown", "報名截止",
                sampleDay.atTime(16, 0), sampleDay.atTime(16, 1), false)),
            onBack = {}, onRefresh = {}, onSearch = {}, onClearSearch = {},
            onOpenGoogleCalendar = {}, onAddToHome = {}, onNoticeShown = {}, initialListMode = listMode,
        )
    }
}

private fun eventTimeText(event: SchoolCalendarEvent): String {
    if (event.isAllDay) {
        val lastDate = event.endExclusive.toLocalDate().minusDays(1)
        return if (lastDate > event.start.toLocalDate()) {
            "全天 ${event.start.monthValue}/${event.start.dayOfMonth}－${lastDate.monthValue}/${lastDate.dayOfMonth}"
        } else {
            "全天"
        }
    }

    val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    val startDate = event.start.toLocalDate()
    val endDate = event.endExclusive.toLocalDate()
    return if (startDate == endDate) {
        "${event.start.format(timeFormatter)}－${event.endExclusive.format(timeFormatter)}"
    } else {
        "${startDate.monthValue}/${startDate.dayOfMonth} ${event.start.format(timeFormatter)}\n" +
            "${endDate.monthValue}/${endDate.dayOfMonth} ${event.endExclusive.format(timeFormatter)}"
    }
}
