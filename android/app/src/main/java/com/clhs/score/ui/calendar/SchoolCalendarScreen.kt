package com.clhs.score.ui.calendar

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
import com.clhs.score.data.lastOccupiedDate
import com.clhs.score.data.overlaps
import com.clhs.score.ui.FloatingSubpageLayout
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.PocketFloatingShadowAnimatedVisibility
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
import com.clhs.score.viewmodel.calendarSearchMatches
import com.clhs.score.viewmodel.calendarSearchTerms
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Immutable
private data class CalendarEntry(
    val event: SchoolCalendarEvent,
    val personal: PersonalCalendarEvent? = null,
) {
    val local: Boolean get() = personal != null
    val key: String get() = if (local) "personal-${event.id}" else "school-${event.id}"
}

private class CalendarDateIndex(
    private val byDate: Map<LocalDate, List<CalendarEntry>>,
    private val longSpanEntries: List<CalendarEntry>,
) {
    fun on(date: LocalDate): List<CalendarEntry> {
        val direct = byDate[date].orEmpty()
        if (longSpanEntries.isEmpty()) return direct
        val start = date.atStartOfDay()
        val end = date.plusDays(1).atStartOfDay()
        val extra = longSpanEntries.filter { it.event.overlaps(start, end) }
        return when {
            extra.isEmpty() -> direct
            direct.isEmpty() -> extra
            else -> (direct + extra).sortedWith(entryOrder)
        }
    }
}

private fun List<CalendarEntry>.buildDateIndex(): CalendarDateIndex {
    if (isEmpty()) return CalendarDateIndex(emptyMap(), emptyList())
    val byDate = HashMap<LocalDate, MutableList<CalendarEntry>>(size * 2)
    val longSpan = mutableListOf<CalendarEntry>()
    for (entry in this) {
        val first = entry.event.start.toLocalDate()
        val last = entry.event.lastOccupiedDate()
        if (last.isBefore(first) || ChronoUnit.DAYS.between(first, last) > 60L) {
            longSpan += entry
            continue
        }
        var current = first
        while (!current.isAfter(last)) {
            byDate.getOrPut(current) { mutableListOf() }.add(entry)
            current = current.plusDays(1)
        }
    }
    return CalendarDateIndex(byDate, longSpan)
}

private val entryOrder = compareByDescending<CalendarEntry> { it.event.isAllDay }
    .thenBy { it.event.start }.thenBy { it.event.endExclusive }.thenBy { it.key }
private val yearHeadingFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日 EEE", Locale.TAIWAN)
private val dateHeadingFormatter = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.TAIWAN)
private val calendarWeekday = DateTimeFormatter.ofPattern("EEE", Locale.TAIWAN)
private val agendaClock = DateTimeFormatter.ofPattern("HH:mm")
private val fullDateFormatter = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日", Locale.TAIWAN)
private val cacheFormatter = DateTimeFormatter.ofPattern("M/d HH:mm").withZone(SCHOOL_COURSE_ZONE)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
fun SchoolCalendarScreen(
    uiState: SchoolCalendarUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onOpenGoogleCalendar: () -> Unit,
    onAddToHome: (SchoolCalendarEvent, Boolean) -> Unit,
    onNoticeShown: () -> Unit,
    targetEventId: String? = null,
    personalLaunch: PersonalCalendarLaunch? = null,
    onSavePersonal: suspend (PersonalCalendarEvent, Boolean) -> Unit = { _, _ -> },
    onDeletePersonal: suspend (String) -> Unit = {},
    onClearPersonal: suspend () -> Unit = {},
    onRetryPersonal: () -> Unit = {},
    initialListMode: Boolean = false,
    stayOnCalendarAfterDetail: Boolean = false,
    countdownPersonalIds: Set<String> = emptySet(),
    initialDayPanelExpanded: Boolean = false,
    initialSearchOpen: Boolean = uiState.searchQuery.isNotEmpty(),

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
    val refreshIndicatorVisible by remember(pullToRefresh, uiState.isRefreshing) {
        derivedStateOf { uiState.isRefreshing || pullToRefresh.distanceFraction > 0f }
    }
    val scope = rememberCoroutineScope()
    val agendaListState = rememberLazyListState()
    val focus = LocalFocusManager.current
    var searchText by rememberSaveable { mutableStateOf(uiState.searchQuery) }
    var searchOpen by rememberSaveable { mutableStateOf(initialSearchOpen) }
    var listMode by rememberSaveable { mutableStateOf(initialListMode) }
    var dayNumber by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var pickDay by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var detailKey by rememberSaveable(targetEventId, personalLaunch) {
        mutableStateOf(
            when (personalLaunch) {
                is PersonalCalendarLaunch.Detail -> "personal-${personalLaunch.id}"
                else -> targetEventId?.let { "school-$it" }
            },
        )
    }
    var editorOpen by rememberSaveable(personalLaunch) { mutableStateOf(personalLaunch == PersonalCalendarLaunch.Create) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorDate by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }

    val selected = LocalDate.ofEpochDay(dayNumber)
    val month = YearMonth.from(selected)
    val personalEntries = remember(uiState.personalEvents) { uiState.personalEvents.map { CalendarEntry(it.asCalendarEvent(), it) } }
    val personalEvents = remember(personalEntries) { personalEntries.map { it.event } }
    val entries = remember(uiState.events, personalEntries) {
        uiState.events.map { CalendarEntry(it) } + personalEntries
    }
    val search = searchText.trim()
    val agendaMode = listMode && search.isEmpty()
    val monthMode = !listMode && search.isEmpty()
    val listState = agendaListState
    var dayScrollReset by remember { mutableIntStateOf(0) }
    var dayListResetDate by remember { mutableStateOf<LocalDate?>(null) }
    val resetDayScroll: (LocalDate) -> Unit = { date ->
        dayListResetDate = date
        dayScrollReset++
    }
    var agendaJump by rememberSaveable { mutableStateOf(today.toEpochDay().takeIf { initialListMode }) }
    var previousSearch by rememberSaveable { mutableStateOf(search) }
    val orderedEntries = remember(entries) { entries.sortedWith(entryOrder) }
    val dateIndex = remember(orderedEntries) { orderedEntries.buildDateIndex() }
    val agendaDays = remember(agendaMode, entries, today, selected) {
        if (agendaMode) CalendarAgendaDates(entries.map { it.event }, listOf(today, selected)) else emptyList()
    }
    val calendarLoaded = !uiState.isInitialLoading && uiState.errorMessage == null &&
        !uiState.personalLoading && !uiState.personalReadFailed
    val searchGroups = remember(entries, search, now) {
        if (search.isEmpty()) emptyList() else {
            val terms = calendarSearchTerms(search)
            val matches = entries.filter { entry ->
                calendarSearchMatches(terms, entry.event.title, entry.event.location, entry.personal?.note)
            }
            val (upcoming, past) = matches.partition { it.event.endExclusive.isAfter(now) }
            listOf(
                "即將到來與進行中" to upcoming.sortedWith(compareBy<CalendarEntry> { it.event.start }.then(entryOrder)),
                "過往行程" to past.sortedWith(compareByDescending<CalendarEntry> { it.event.start }.then(entryOrder)),
            ).filter { it.second.isNotEmpty() }
        }
    }
    val listAlpha = remember { Animatable(1f) }
    var listShown by remember { mutableStateOf(false) }
    val listMotion = PocketMotion.microVisualState<Float>()
    LaunchedEffect(monthMode, agendaMode) {
        if (listShown) {
            listAlpha.snapTo(0.72f)
            listAlpha.animateTo(1f, listMotion)
        }
        listShown = true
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
    val headerItems = (if (monthMode) 0 else 1) + listOf(uiState.personalReadFailed, uiState.errorMessage != null, uiState.isInitialLoading).count { it }
    val agendaJumpIndex = agendaJump?.let { agendaDays.indexOf(LocalDate.ofEpochDay(it)) } ?: -1
    LaunchedEffect(agendaJump, agendaJumpIndex, headerItems) {
        if (agendaJumpIndex < 0) return@LaunchedEffect
        listState.scrollToItem(headerItems + agendaJumpIndex)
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
        targetPositioned = true
    }
    val personalTargetId = (personalLaunch as? PersonalCalendarLaunch.Detail)?.id
    var personalTargetPositioned by rememberSaveable(personalTargetId) { mutableStateOf(false) }
    val personalTarget = personalEntries.firstOrNull { it.event.id == personalTargetId }?.event
    LaunchedEffect(personalTarget) {
        if (personalTarget != null && !personalTargetPositioned) {
            dayNumber = personalTarget.start.toLocalDate().toEpochDay()
            personalTargetPositioned = true
        }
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
    val returnToCaller = !stayOnCalendarAfterDetail && (targetEventId != null || personalLaunch != null)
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
        toolbarHorizontalPadding = 12.dp,
        toolbar = {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                val actionsWidth = 96.dp
                val available = (maxWidth - actionsWidth - 4.dp).coerceAtLeast(0.dp)
                // The back button and its gap occupy 60 dp outside this slot.
                val centeredWidth = available * 2 - maxWidth + 60.dp
                val preferredWidth = (maxWidth * 0.5f).coerceIn(112.dp, 188.dp)
                val switchWidth = minOf(preferredWidth, centeredWidth.coerceAtLeast(112.dp), available)
                val start = ((maxWidth - 60.dp - switchWidth) / 2).coerceIn(0.dp, available - switchWidth)
                PocketFloatingShadowAnimatedVisibility(
                    visible = !refreshIndicatorVisible && !searchOpen && search.isEmpty() &&
                        !(agendaMode && listState.isScrollInProgress),
                    modifier = Modifier.padding(start = start),
                    enter = fadeIn(tween(durationMillis = 320)),
                    exit = fadeOut(tween(durationMillis = if (refreshIndicatorVisible) 100 else 320)),
                ) {
                    CalendarModeSwitch(listMode, switchWidth) { showAgenda ->
                        if (searchText.isNotEmpty()) closeSearch()
                        if (listMode != showAgenda) {
                            listMode = showAgenda
                            if (showAgenda) {
                                dayNumber = today.toEpochDay()
                                agendaJump = today.toEpochDay()
                            } else {
                                resetDayScroll(selected)
                            }
                        }
                    }
                }
                AnimatedVisibility(
                    visible = refreshIndicatorVisible && !searchOpen && switchWidth >= 48.dp,
                    modifier = Modifier.padding(start = start).width(switchWidth).height(48.dp),
                    enter = fadeIn(tween(durationMillis = 120, delayMillis = 100)),
                    exit = fadeOut(tween(durationMillis = 100)),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val indicator = Modifier.size(40.dp).semantics { contentDescription = "重新整理行事曆" }
                        if (uiState.isRefreshing) {
                            ContainedLoadingIndicator(modifier = indicator)
                        } else {
                            ContainedLoadingIndicator(
                                progress = { pullToRefresh.distanceFraction.coerceIn(0f, 1f) },
                                modifier = indicator,
                            )
                        }
                    }
                }
                PocketSearchToolbar(
                    expanded = searchOpen,
                    onExpandedChange = { if (it) searchOpen = true else collapseSearch() },
                    query = searchText,
                    onQueryChange = { searchText = it; onSearch(it) },
                    maxLength = SCHOOL_CALENDAR_SEARCH_MAX_LENGTH,
                    searchLabel = "搜尋行事曆",
                    collapsedWidth = actionsWidth,
                ) {
                    IconButton(onClick = hapticClick {
                        if (searchText.isNotEmpty()) closeSearch()
                        dayNumber = today.toEpochDay()
                        if (listMode) agendaJump = today.toEpochDay()
                        else resetDayScroll(today)
                    }) {
                        Box(
                            Modifier.size(21.dp).border(1.5.dp, LocalContentColor.current, RoundedCornerShape(5.dp))
                                .semantics { contentDescription = "回到今天，${today.dayOfMonth} 日" },
                            contentAlignment = Alignment.Center,
                        ) {
                            val digitSize = with(LocalDensity.current) { 13.dp.toSp() }
                            Text(
                                today.dayOfMonth.toString(),
                                Modifier.clearAndSetSemantics {},
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = digitSize, lineHeight = digitSize),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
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
                val listTopPadding = padding.calculateTopPadding() + 8.dp
                val listBottomPadding = if (showDateAction) 112.dp else 88.dp
                val navigationPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val agendaViewport = (maxHeight - listTopPadding - listBottomPadding - navigationPadding)
                    .coerceAtLeast(0.dp)
                val weekHeight = calendarWeekHeight()
                val sideBySide = monthMode && maxWidth >= 600.dp && maxWidth > maxHeight
                val compactStack = !sideBySide && maxHeight < listTopPadding + weekHeight * 6 + 216.dp
                val collapseDistance = with(LocalDensity.current) {
                    (weekHeight.roundToPx() * (month.calendarWeekCount() - 1)).toFloat()
                }
                val panel = key(compactStack) {
                    rememberCalendarPanel(collapseDistance, initialDayPanelExpanded || compactStack)
                }
                val maxPanelDragThreshold = with(LocalDensity.current) { 48.dp.toPx() }
                val panelFling = AnchoredDraggableDefaults.flingBehavior(
                    panel,
                    positionalThreshold = { calendarPanelDragThreshold(it, maxPanelDragThreshold) },
                    animationSpec = calendarPanelSettleAnimation,
                )
                val dayPager = rememberCalendarDayPagerState(selected)
                val listContent: LazyListScope.(LocalDate, List<CalendarEntry>) -> Unit = { date, dayEntries ->
                    if (!monthMode) item("calendar-header") {
                        Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = if (agendaMode) 12.dp else 0.dp)) {
                            if (!searchOpen && search.isNotEmpty()) {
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
                    if (uiState.personalReadFailed) item("personal-error") {
                        CalendarStatus("暫時無法讀取個人行程", "重試", onRetryPersonal)
                    }
                    if (uiState.errorMessage != null) item("school-error") {
                        CalendarMessageState(
                            title = "暫時無法取得行事曆",
                            message = "無法同步學校行程，請檢查網路後再試。",
                            actionLabel = "重新整理",
                            onAction = onRefresh,
                            onOpenGoogleCalendar = onOpenGoogleCalendar,
                        )
                    }
                    if (uiState.isInitialLoading) item("school-loading") {
                        CalendarLoadingList()
                    }

                    items(
                        count = agendaDays.size,
                        key = { "agenda:${agendaDays[it].toEpochDay()}" },
                        contentType = { "agenda_day" },
                    ) { index ->
                        val date = agendaDays[index]
                        val events = remember(dateIndex, date) { dateIndex.on(date) }
                        Column {
                            if (index > 0) HorizontalDivider(
                                Modifier.padding(top = 10.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                            CalendarHeading(dateHeading(date, today))
                            if (events.isEmpty() && calendarLoaded) CalendarStatus("這天沒有行程")
                            events.forEachIndexed { eventIndex, entry ->
                                key(entry.key) {
                                    CalendarAgendaRow(entry.event, date, entry.local,
                                        showDivider = events.getOrNull(eventIndex - 1)?.event?.isAllDay == false) {
                                        focus.clearFocus()
                                        detailKey = entry.key
                                    }
                                }
                            }
                        }
                    }
                    if (agendaDays.isNotEmpty()) {
                        val lastDate = agendaDays.last()
                        item("agenda:${lastDate.toEpochDay()}:end-space", contentType = "agenda_spacer") {
                            val lastDayMinimum = 48.dp * (1 + remember(dateIndex, lastDate) {
                                dateIndex.on(lastDate).size
                            })
                            Spacer(Modifier.height((agendaViewport - lastDayMinimum).coerceAtLeast(0.dp)))
                        }
                    }
                    if (monthMode) {
                        itemsIndexed(
                            items = dayEntries,
                            key = { _, entry -> entry.key },
                            contentType = { _, _ -> "agenda_row" },
                        ) { index, entry ->
                            CalendarAgendaRow(entry.event, date, entry.local,
                                showDivider = dayEntries.getOrNull(index - 1)?.event?.isAllDay == false) {
                                focus.clearFocus()
                                detailKey = entry.key
                            }
                        }
                    } else {
                        searchGroups.forEachIndexed { index, (heading, events) ->
                            item("heading-$heading", contentType = "search_heading") {
                                CalendarHeading(heading, topPadding = if (index == 0) 4.dp else 20.dp)
                            }
                            itemsIndexed(
                                items = events,
                                key = { _, entry -> entry.key },
                                contentType = { _, _ -> "search_row" },
                            ) { _, entry ->
                                CalendarSearchEventRow(entry) {
                                    focus.clearFocus()
                                    detailKey = entry.key
                                }
                            }
                        }
                    }
                    if (agendaDays.isEmpty() && dayEntries.isEmpty() && searchGroups.isEmpty() && calendarLoaded) {
                        item("calendar-empty") {
                            when {
                                search.isNotEmpty() -> CalendarStatus("找不到符合「$search」的行程", "清除搜尋", closeSearch)
                                date == today && entries.none { it.event.endExclusive.isAfter(now) } ->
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
                val screen = Modifier.fillMaxSize().navigationBarsPadding().imePadding()
                if (monthMode) {
                    val panePadding = readingContentPadding(PaddingValues(start = 12.dp, end = 12.dp))
                    val topPadding = padding.calculateTopPadding()
                    val compactMonthHeight = (maxHeight - topPadding - navigationPadding - 120.dp)
                        .coerceAtLeast(weekHeight + 80.dp)
                    val showMonth: @Composable (Modifier) -> Unit = { modifier ->
                        MonthCalendar(
                            selected = selected,
                            today = today,
                            schoolEvents = uiState.events,
                            personalEvents = personalEvents,
                            onSelect = { dayNumber = it.toEpochDay() },
                            onPickDate = { pickDay = true },
                            modifier = modifier,
                            selectionRevealRequest = dayScrollReset.takeIf { compactStack || sideBySide },
                            collapseFraction = {
                                when {
                                    sideBySide -> 0f
                                    panel.offset.isNaN() -> if (panel.currentValue) 1f else 0f
                                    else -> (panel.offset / panel.anchors.minPosition()).coerceIn(0f, 1f)
                                }
                            },
                        )
                    }
                    val swipeToExpand = !sideBySide
                    val showDay: @Composable (Modifier) -> Unit = { modifier ->
                        CalendarDayPager(dayPager, selected, { dayNumber = it.toEpochDay() }, modifier) { date ->
                            val dayEntries = remember(dateIndex, date) { dateIndex.on(date) }
                            val dayList = rememberLazyListState()
                            val panelScroll = if (swipeToExpand) Modifier.calendarPanelScroll(panel, dayList) else Modifier
                            val resetRequest = dayScrollReset.takeIf { dayListResetDate == date }
                            LaunchedEffect(resetRequest) {
                                if (resetRequest != null) {
                                    dayList.scrollToItem(0)
                                    if (dayScrollReset == resetRequest) dayListResetDate = null
                                }
                            }
                            Column(Modifier.fillMaxSize().then(
                                if (sideBySide) Modifier else Modifier.padding(panePadding),
                            )) {
                                CalendarSelectedDayHeading(
                                    date, today,
                                    modifier = if (swipeToExpand) Modifier.anchoredDraggable(
                                        panel, Orientation.Vertical, flingBehavior = panelFling,
                                    ) else Modifier,
                                    panelExpanded = { panel.targetValue },
                                    onTogglePanel = if (swipeToExpand) ({
                                        scope.launch { panel.animateTo(!panel.targetValue, calendarPanelSettleAnimation) }
                                    }) else null,
                                    onChangeDay = { dayNumber = date.toEpochDay() + it },
                                )
                                LazyColumn(
                                    state = dayList,
                                    modifier = Modifier.fillMaxWidth().weight(1f)
                                        .then(panelScroll),
                                    contentPadding = PaddingValues(bottom = if (sideBySide) 76.dp else listBottomPadding),
                                ) { listContent(date, dayEntries) }
                            }
                        }
                    }
                    if (sideBySide) {
                        Row(screen.padding(top = topPadding).padding(panePadding), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            showMonth(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()))
                            showDay(Modifier.weight(1f))
                        }
                    } else {
                        Column(screen.padding(top = topPadding)) {
                            val monthModifier = Modifier.fillMaxWidth().padding(panePadding)
                            if (compactStack) {
                                showMonth(monthModifier.heightIn(max = compactMonthHeight).verticalScroll(rememberScrollState()))
                            } else {
                                showMonth(monthModifier)
                            }
                            showDay(Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = screen.graphicsLayer { alpha = listAlpha.value },
                        contentPadding = readingContentPadding(PaddingValues(
                            start = 12.dp, end = 12.dp, top = listTopPadding, bottom = listBottomPadding,
                        )),
                    ) { listContent(selected, emptyList()) }
                }
                if (searchOpen) {
                    PullToRefreshDefaults.LoadingIndicator(
                        state = pullToRefresh,
                        isRefreshing = uiState.isRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
                    )
                }
                if (agendaMode && !searchOpen) {
                    CalendarScrollDate(listState, today, { agendaDate }, padding.calculateTopPadding() + 8.dp)
                }
                if (showDateAction) {
                    CalendarCreateAction(maxWidth, agendaMode || sideBySide || (monthMode && compactStack), today, {
                        when {
                            agendaMode -> agendaDate
                            monthMode -> dayPager.visibleCalendarDay()
                            else -> selected
                        }
                    }, openCreate)
                }
            }
        }
    }

    if (pickDay) CalendarDatePicker(selected, onDismiss = { pickDay = false }, onSelect = {
        dayNumber = it.toEpochDay()
        if (agendaMode) agendaJump = it.toEpochDay()
        else if (monthMode) resetDayScroll(it)
        pickDay = false
    })

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { if (!clearing) confirmClear = false },
            title = { Text("刪除所有個人行程？") },
            text = {
                Text(if (uiState.personalEvents.any { it.id in countdownPersonalIds }) {
                    "這會清除這部裝置上的所有個人行程。首頁倒數將需要重新選擇行程。"
                } else "這會清除這部裝置上的所有個人行程。")
            },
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
        val loading = if (personalDetail) uiState.personalLoading else uiState.isInitialLoading || uiState.isRefreshing
        val failed = if (personalDetail) uiState.personalReadFailed else uiState.errorMessage != null
        CalendarDetailSheet(
            entry = detail,
            loading = loading,
            failed = failed,
            failureLabel = if (personalDetail) "暫時無法讀取個人行程" else "暫時無法取得學校行程",
            canWrite = canWrite,
            onDismiss = closeDetail,
            onRetry = if (personalDetail) onRetryPersonal else onRefresh,
            onAddToHome = onAddToHome,
            linkedToCountdown = detail?.personal?.id?.let(countdownPersonalIds::contains) == true,
            onManagePersonal = { confirmClear = true },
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
        if (editId != null && (uiState.personalLoading || uiState.personalReadFailed || editing == null)) {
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
                canSave = canWrite,
                onRetryRead = onRetryPersonal.takeIf { uiState.personalReadFailed },
                onSave = { event, isNew ->
                    onSavePersonal(event, isNew)
                    val eventDate = event.asCalendarEvent().start.toLocalDate()
                    if (!agendaMode || isNew) dayNumber = eventDate.toEpochDay()
                    if (agendaMode && isNew) agendaJump = eventDate.toEpochDay()
                    closeEditor()
                    if (personalLaunch != PersonalCalendarLaunch.Create) {
                        scope.launch {
                            if (monthMode) resetDayScroll(eventDate)
                            snackbar.showSnackbar("已儲存行程")
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun CalendarHeading(label: String, topPadding: Dp = 20.dp) {
    Text(label, Modifier.fillMaxWidth().padding(start = 4.dp, top = topPadding, bottom = 6.dp)
        .semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun BoxScope.CalendarScrollDate(state: LazyListState, today: LocalDate, date: () -> LocalDate, top: Dp) {
    AnimatedVisibility(
        visible = state.isScrollInProgress,
        modifier = Modifier.align(Alignment.TopCenter).padding(top = top),
        enter = fadeIn(PocketMotion.stateChange()),
        exit = fadeOut(PocketMotion.stateChange()),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.87f),
        ) {
            Text(dateHeading(date(), today), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun BoxScope.CalendarCreateAction(
    width: Dp,
    compact: Boolean,
    today: LocalDate,
    date: () -> LocalDate,
    onCreate: (LocalDate) -> Unit,
) {
    val creationDate = date()
    val shape = MaterialTheme.shapes.extraLarge
    val translation = animateDpAsState(
        if (compact) (width - 56.dp) / 2 - 16.dp else 0.dp,
        PocketMotion.contentReflow(), label = "新增按鈕位置",
    )
    Surface(
        onClick = hapticClick { onCreate(date()) },
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
            .padding(bottom = 14.dp).offset { IntOffset(translation.value.roundToPx(), 0) }.pocketFloatingShadow(shape)
            .semantics { contentDescription = "於 ${dateHeading(creationDate, today)}新增" },
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(
                visible = !compact,
                enter = expandHorizontally(PocketMotion.contentReflow()) + fadeIn(PocketMotion.stateChange()),
                exit = shrinkHorizontally(PocketMotion.contentReflow()) + fadeOut(PocketMotion.stateChange()),
            ) {
                Text("於 ${creationDate.monthValue}月${creationDate.dayOfMonth}日新增",
                    modifier = Modifier.padding(start = 20.dp).clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                OutlinedRoundedSymbol("add", size = 24.dp, contentDescription = null)
            }
        }
    }
}

@Composable
private fun CalendarSelectedDayHeading(
    date: LocalDate,
    today: LocalDate,
    modifier: Modifier,
    panelExpanded: () -> Boolean,
    onTogglePanel: (() -> Unit)?,
    onChangeDay: (Long) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).clearAndSetSemantics {
                heading()
                contentDescription = dateHeading(date, today)
                customActions = buildList {
                    if (onTogglePanel != null) {
                        add(CustomAccessibilityAction(if (panelExpanded()) "顯示整月" else "展開當日行程") {
                            onTogglePanel()
                            true
                        })
                    }
                    add(CustomAccessibilityAction("前一天") { onChangeDay(-1); true })
                    add(CustomAccessibilityAction("後一天") { onChangeDay(1); true })
                }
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
}

@Composable
private fun CalendarModeSwitch(listMode: Boolean, width: Dp, onSelect: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val label = when {
        width < 112.dp || (largeText && width < 136.dp) -> typography.labelSmall
        width < 148.dp || largeText -> typography.labelMedium
        else -> typography.labelLarge
    }
    val thumbInset = if (width < 112.dp) 3.dp else 5.dp
    val select by rememberUpdatedState(onSelect)
    val direction = LocalLayoutDirection.current
    val selectedPosition = if (listMode) 1f else 0f
    var dragPosition by remember(listMode) { mutableStateOf<Float?>(null) }
    val positionState = animateFloatAsState(
        dragPosition ?: selectedPosition,
        if (dragPosition == null) PocketMotion.microVisualState() else snap(),
        label = "行事曆檢視選取",
    )
    Surface(
        Modifier.width(width).height(48.dp).pocketFloatingShadow(CircleShape),
        shape = CircleShape,
        color = colors.surfaceContainer,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().pointerInput(listMode, direction) {
            detectHorizontalDragGestures(
                onDragStart = { dragPosition = selectedPosition },
                onDragCancel = { dragPosition = null },
                onDragEnd = {
                    val showAgenda = (dragPosition ?: selectedPosition) >= 0.5f
                    dragPosition = null
                    if (showAgenda != listMode) select(showAgenda)
                },
            ) { _, amount ->
                val signedAmount = if (direction == LayoutDirection.Ltr) amount else -amount
                val travel = (size.width / 2f).coerceAtLeast(1f)
                dragPosition = ((dragPosition ?: selectedPosition) + signedAmount / travel).coerceIn(0f, 1f)
            }
        }) {
            val segmentWidth = maxWidth / 2
            Box(
                Modifier.offset { IntOffset((segmentWidth * positionState.value).roundToPx(), 0) }.width(segmentWidth)
                    .fillMaxHeight().padding(horizontal = thumbInset, vertical = 6.dp)
                    .background(colors.primaryContainer, CircleShape),
            )
            Row(Modifier.fillMaxSize().selectableGroup()) {
                for (showAgenda in listOf(false, true)) {
                    val selected = listMode == showAgenda
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .selectable(
                                selected = selected,
                                interactionSource = null,
                                indication = null,
                                role = Role.Tab,
                                onClick = hapticClick { onSelect(showAgenda) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (showAgenda) "日曆" else "月曆",
                            style = label,
                            color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarOverflow(
    label: String,
    enabled: Boolean = true,
    initiallyExpanded: Boolean = false,
    menu: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val menuState = rememberPocketOverflowMenuState { expanded = it }
    val close = { expanded = false }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled,
            modifier = Modifier.pocketOverflowMenuAnchor(menuState, enabled)) {
            OutlinedRoundedSymbol("more_vert", contentDescription = label)
        }
        PocketOverflowDropdownMenu(menuState, expanded, close, preferAboveAnchor = true) { menu(close) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CalendarStatus(message: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp)) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.let { TextButton(onClick = onAction) { Text(it) } }
    }
}

@Composable
private fun CalendarSearchEventRow(entry: CalendarEntry, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val event = entry.event
    val time = if (event.isAllDay) "全天" else event.start.format(agendaClock)
    val endTime = event.endExclusive.takeIf { !event.isAllDay && it.toLocalDate() == event.start.toLocalDate() }
        ?.format(agendaClock)
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val crossesDates = if (event.isAllDay) event.endExclusive.toLocalDate().minusDays(1) > event.start.toLocalDate()
        else event.endExclusive.toLocalDate() != event.start.toLocalDate()
    val timeDescription = eventTimeText(event).replace('\n', ' ')
    Surface(
        onClick = hapticClick(onClick),
        modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLow,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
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
                    val metadata = listOfNotNull(event.location)
                    if (metadata.isNotEmpty()) {
                        Text(metadata.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
    onAddToHome: (SchoolCalendarEvent, Boolean) -> Unit,
    linkedToCountdown: Boolean,
    onManagePersonal: () -> Unit,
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
                        CalendarDetailActions(onAddToHome = { onAddToHome(entry.event, entry.personal != null) }, busy = busy) {
                            entry.personal?.let { personal ->
                                TextButton(enabled = canWrite && !busy, onClick = { onEdit(personal) }) {
                                    Text("編輯行程")
                                }
                                CalendarOverflow("更多個人行程選項", enabled = canWrite && !busy) { closeMenu ->
                                    PocketOverflowMenuItem(text = {
                                        Text("刪除行程", color = MaterialTheme.colorScheme.error)
                                    }, onClick = {
                                        closeMenu()
                                        confirm = true
                                    })
                                    PocketOverflowMenuItem(text = {
                                        Text("刪除所有個人行程", color = MaterialTheme.colorScheme.error)
                                    }, onClick = {
                                        closeMenu()
                                        onManagePersonal()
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
            text = {
                Text(if (linkedToCountdown) "${entry.event.title}\n首頁倒數將需要重新選擇行程。" else entry.event.title)
            },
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
private fun CalendarDetailActions(
    onAddToHome: () -> Unit,
    busy: Boolean = false,
    personalActions: @Composable () -> Unit = {},
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Button(enabled = !busy, onClick = onAddToHome) { Text("加入首頁倒數元件") }
        personalActions()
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
            Text(eventTimeText(entry.event), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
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
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = if (isPersonal) colors.tertiaryContainer else colors.secondaryContainer,
            contentColor = if (isPersonal) colors.onTertiaryContainer else colors.onSecondaryContainer,
        ) {
            Text(
                if (isPersonal) "個人" else "學校",
                Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelLarge,
            )
        }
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
                val shimmerBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.20f),
                        Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(shimmerWidth, size.height),
                )
                onDrawBehind {
                    val startX = (size.width + shimmerWidth) * shimmerProgress.value - shimmerWidth
                    translate(left = startX, top = 0f) {
                        drawRect(brush = shimmerBrush, size = Size(shimmerWidth, size.height))
                    }
                }
            },
    )
}

private fun dateHeading(date: LocalDate, today: LocalDate): String =
    when {
        date == today -> "今天 · ${date.format(dateHeadingFormatter)}"
        date.year != today.year -> date.format(yearHeadingFormatter)
        else -> date.format(dateHeadingFormatter)
    }

@Preview(name = "行事曆", widthDp = 390, heightDp = 844)
@Preview(name = "行事曆 · 深色", widthDp = 390, heightDp = 844, uiMode = 32)
@Preview(name = "行事曆 · 大字體", widthDp = 320, heightDp = 1000, fontScale = 2f)
@Preview(name = "行事曆 · 窄視窗大字體", widthDp = 280, heightDp = 700, fontScale = 2f)
@Preview(name = "行事曆 · 平板", widthDp = 840, heightDp = 1000)
@Preview(name = "行事曆 · 手機橫向", widthDp = 780, heightDp = 380)
@Preview(name = "行事曆 · 短視窗", widthDp = 540, heightDp = 300)
@Preview(name = "行事曆 · 月格大字體", widthDp = 400, heightDp = 1000, fontScale = 2f)
@Composable
private fun CalendarContentPreview() = CalendarPreview()

@Preview(name = "行事曆 · 行程展開", widthDp = 390, heightDp = 844)
@Preview(name = "行事曆 · 行程展開深色", widthDp = 390, heightDp = 844, uiMode = 32)
@Composable
private fun CalendarExpandedPanelPreview() = CalendarPreview(dayPanelExpanded = true)

@Preview(name = "行事曆 · 清單", widthDp = 390, heightDp = 844)
@Preview(name = "行事曆 · 清單深色", widthDp = 390, heightDp = 844, uiMode = 32)
@Preview(name = "行事曆 · 清單大字體", widthDp = 320, heightDp = 870, fontScale = 2f)
@Composable
private fun CalendarListPreview() = CalendarPreview(listMode = true)

@Preview(name = "行事曆 · 行程詳情", widthDp = 390, heightDp = 460)
@Preview(name = "行事曆 · 個人詳情深色大字體", widthDp = 320, heightDp = 640, uiMode = 32, fontScale = 1.5f)
@Composable
private fun CalendarDetailPreview() = CalendarPersonalDetailPreview()

@Preview(name = "行事曆 · 刪除選單", widthDp = 390, heightDp = 520, uiMode = 32)
@Composable
private fun CalendarDeleteMenuPreview() = CalendarPersonalDetailPreview(menuExpanded = true)

@Composable
private fun CalendarPersonalDetailPreview(menuExpanded: Boolean = false) {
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
                    CalendarDetailActions(onAddToHome = {}) {
                        TextButton(onClick = {}) { Text("編輯行程") }
                        CalendarOverflow("更多個人行程選項", initiallyExpanded = menuExpanded) { closeMenu ->
                            PocketOverflowMenuItem(text = { Text("刪除行程") }, onClick = closeMenu)
                            PocketOverflowMenuItem(text = { Text("刪除所有個人行程") }, onClick = closeMenu)
                        }
                    }
                }
            }
        }
    }
}

@Preview(name = "行事曆 · 學校行程詳情", widthDp = 390, heightDp = 360, uiMode = 32)
@Composable
private fun CalendarSchoolDetailPreview() {
    val day = LocalDate.of(2026, 11, 27)
    val event = SchoolCalendarEvent("preview-school", "校園閱讀週", day.atStartOfDay(), day.plusDays(1).atStartOfDay(), true)
    ScoreTheme {
        Surface {
            Box(Modifier.padding(24.dp)) {
                CalendarDetailContent(CalendarEntry(event)) {
                    CalendarDetailActions(onAddToHome = {})
                }
            }
        }
    }
}

@Preview(name = "行事曆 · 搜尋結果", widthDp = 390, heightDp = 844)
@Composable
private fun CalendarSearchPreview() = CalendarPreview(search = "期中")

@Preview(name = "行事曆 · 搜尋結果深色", widthDp = 390, heightDp = 844, uiMode = 32)
@Composable
private fun CalendarCollapsedSearchPreview() = CalendarPreview(search = "期中", searchExpanded = false)

@Preview(name = "行事曆 · 重新整理深色", widthDp = 390, heightDp = 844, uiMode = 32)
@Composable
private fun CalendarRefreshingPreview() = CalendarPreview(refreshing = true)

@Composable
private fun CalendarPreview(listMode: Boolean = false, search: String = "", dayPanelExpanded: Boolean = false,
    searchExpanded: Boolean = search.isNotEmpty(),
    refreshing: Boolean = false,
) {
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
                isRefreshing = refreshing,
                events = if (listMode) agendaExamples else FakeData.calendarEvents + examples + agendaExamples,
                searchQuery = search,
                personalEvents = listOf(PersonalCalendarEvent(
                    "705a91ff-1d10-427d-9cd2-eca5eee8df09", "期中複習計畫",
                    PersonalCalendarTime.AllDay(sampleDay.toString(), sampleDay.plusDays(1).toString()), "圖書館",
                )),
            ),
            onBack = {}, onRefresh = {}, onSearch = {}, onClearSearch = {},
            onOpenGoogleCalendar = {}, onAddToHome = { _, _ -> }, onNoticeShown = {}, initialListMode = listMode,
            initialDayPanelExpanded = dayPanelExpanded,
            initialSearchOpen = searchExpanded,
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
