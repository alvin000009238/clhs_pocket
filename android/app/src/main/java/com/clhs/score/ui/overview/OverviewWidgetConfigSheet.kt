package com.clhs.score.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.clhs.score.data.PersonalCalendarEvent
import com.clhs.score.data.SchoolCalendarEvent
import com.clhs.score.data.WeatherLocation
import com.clhs.score.data.WeatherSource
import com.clhs.score.data.YouBikeStation
import com.clhs.score.domain.overview.OverviewLayoutJson
import com.clhs.score.domain.overview.AnnouncementPriority
import com.clhs.score.domain.overview.OverviewState
import com.clhs.score.domain.overview.OverviewWidgetConfig
import com.clhs.score.domain.overview.OverviewWidgetDefinitions
import com.clhs.score.domain.overview.OverviewWidgetInstance
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.PocketOptionIcon
import com.clhs.score.ui.ProfileCwaApiKeyDialog
import com.clhs.score.ui.hapticClick
import com.clhs.score.ui.calendar.CalendarEventEditor
import com.clhs.score.viewmodel.calendarSearchMatches
import com.clhs.score.viewmodel.calendarSearchTerms
import com.clhs.score.domain.overview.legacyPersonalCalendarEvent
import java.time.format.DateTimeFormatter
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OverviewWidgetConfigSheet(
    widget: OverviewWidgetInstance,
    state: OverviewState,
    onSearchLocations: suspend (String) -> List<WeatherLocation>,
    onSearchStations: suspend (String) -> List<YouBikeStation>,
    onConfirm: (OverviewWidgetInstance) -> Unit,
    onDismiss: () -> Unit,
    onCreatePersonalEvent: (suspend (PersonalCalendarEvent) -> Unit)? = null,
    onRetryPersonalCalendar: () -> Unit = {},
    cwaKeyConfigured: Boolean = false,
    cwaKeySaving: Boolean = false,
    cwaKeyMessage: String? = null,
    onSaveCwaApiKey: (String) -> Unit = {},
    onClearCwaApiKey: () -> Unit = {},
    onDismissCwaKeyMessage: () -> Unit = {},
) {
    var showCwaKeyDialog by remember { mutableStateOf(false) }
    val initial = remember(widget.id) { if (widget.configVersion == 1) runCatching {
        OverviewLayoutJson.decodeFromString<OverviewWidgetConfig>(widget.configuration)
    }.getOrNull() else null }
    var locationJson by rememberSaveable(widget.id) { mutableStateOf(
        (initial as? OverviewWidgetConfig.Weather)?.location?.let { OverviewLayoutJson.encodeToString(it) }.orEmpty(),
    ) }
    var stationJson by rememberSaveable(widget.id) { mutableStateOf(
        (widget.config() as? OverviewWidgetConfig.YouBike)?.station?.let { OverviewLayoutJson.encodeToString(it) }.orEmpty(),
    ) }
    var sourceName by rememberSaveable(widget.id) { mutableStateOf(
        (initial as? OverviewWidgetConfig.Weather)?.source?.name ?: WeatherSource.OPEN_METEO.name,
    ) }
    var query by rememberSaveable(widget.id) { mutableStateOf("") }
    var retry by rememberSaveable(widget.id) { mutableIntStateOf(0) }
    var countdownSource by rememberSaveable(widget.id) { mutableStateOf(CountdownSource.All) }
    var selectedCountdownJson by rememberSaveable(widget.id) {
        val config = when (initial) {
            is OverviewWidgetConfig.SchoolEvent, is OverviewWidgetConfig.PersonalEvent -> initial
            is OverviewWidgetConfig.CustomCountdown -> widget.legacyPersonalCalendarEvent()?.let { OverviewWidgetConfig.PersonalEvent(it.id) }
            else -> null
        }
        mutableStateOf(config?.let { OverviewLayoutJson.encodeToString<OverviewWidgetConfig>(it) })
    }
    val selectedCountdown = remember(selectedCountdownJson) {
        selectedCountdownJson?.let { OverviewLayoutJson.decodeFromString<OverviewWidgetConfig>(it) }
    }
    val selectCountdown: (OverviewWidgetConfig) -> Unit = { config ->
        selectedCountdownJson = OverviewLayoutJson.encodeToString<OverviewWidgetConfig>(config)
    }
    var creatingPersonal by rememberSaveable(widget.id) { mutableStateOf(false) }
    var limitText by rememberSaveable(widget.id) { mutableStateOf(((initial as? OverviewWidgetConfig.ListItems)?.limit ?: 3).toString()) }
    var priorityJson by rememberSaveable(widget.id) { mutableStateOf(OverviewLayoutJson.encodeToString(
        (initial as? OverviewWidgetConfig.ListItems)?.announcementPriority ?: AnnouncementPriority.entries,
    )) }
    val priorities = remember(priorityJson) { OverviewLayoutJson.decodeFromString<List<AnnouncementPriority>>(priorityJson) }
    var hideLongEvents by rememberSaveable(widget.id) { mutableStateOf((initial as? OverviewWidgetConfig.ListItems)?.maxEventDurationDays != null) }
    var durationText by rememberSaveable(widget.id) { mutableStateOf(
        ((initial as? OverviewWidgetConfig.ListItems)?.maxEventDurationDays ?: 7).toString(),
    ) }
    var searching by remember { mutableStateOf(false) }
    var searchFailed by remember { mutableStateOf(false) }
    var locations by remember { mutableStateOf<List<WeatherLocation>>(emptyList()) }
    var stations by remember { mutableStateOf<List<YouBikeStation>>(emptyList()) }
    val locationSearch by rememberUpdatedState(onSearchLocations)
    val stationSearch by rememberUpdatedState(onSearchStations)
    val location = remember(locationJson) { runCatching { OverviewLayoutJson.decodeFromString<WeatherLocation>(locationJson) }.getOrNull() }
    val station = remember(stationJson) { runCatching { OverviewLayoutJson.decodeFromString<YouBikeStation>(stationJson) }.getOrNull() }
    val source = WeatherSource.valueOf(sourceName)
    val limit = limitText.toIntOrNull()?.takeIf { it in 1..20 }
    val durationDays = durationText.toIntOrNull()?.takeIf { it > 0 }

    LaunchedEffect(widget.id, query, retry) {
        locations = emptyList()
        stations = emptyList()
        searchFailed = false
        searching = false
        if (query.isBlank() || widget.type !in setOf("weather", "youbike")) return@LaunchedEffect
        searching = true
        try {
            delay(350)
            if (widget.type == "weather") {
                val result = locationSearch(query.trim())
                currentCoroutineContext().ensureActive()
                locations = result
            } else {
                val result = stationSearch(query.trim())
                currentCoroutineContext().ensureActive()
                stations = result
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            searchFailed = true
        } finally {
            searching = false
        }
    }

    val configuration: OverviewWidgetConfig? = when (widget.type) {
        "weather" -> location?.takeIf { it.countryCode == "TW" && (source != WeatherSource.CWA || it.supportsCwa) }
            ?.let { OverviewWidgetConfig.Weather(it, source) }
        "youbike" -> station?.let { OverviewWidgetConfig.YouBike(it) }
        "countdown" -> when (selectedCountdown) {
            is OverviewWidgetConfig.SchoolEvent -> selectedCountdown
            is OverviewWidgetConfig.PersonalEvent -> selectedCountdown.takeIf {
                state.personalCalendarEvents.any { event -> event.id == it.eventId } && !state.personalCalendarFailed
            }
            else -> null
        }
        "calendar" -> limit?.takeIf { !hideLongEvents || durationDays != null }?.let {
            OverviewWidgetConfig.ListItems(it, maxEventDurationDays = durationDays.takeIf { hideLongEvents })
        }
        "announcements" -> limit?.let { OverviewWidgetConfig.ListItems(it, announcementPriority = priorities) }
        "schedule", "alerts", "date_time" -> OverviewWidgetConfig.None
        else -> null
    }

    if (showCwaKeyDialog) ProfileCwaApiKeyDialog(
        saving = cwaKeySaving, configured = cwaKeyConfigured, message = cwaKeyMessage,
        onConfirm = onSaveCwaApiKey,
        onRemove = onClearCwaApiKey,
        onDismiss = {
            if (!cwaKeySaving) {
                showCwaKeyDialog = false
                onDismissCwaKeyMessage()
            }
        },
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(OverviewWidgetDefinitions[widget.type]?.title ?: "元件設定",
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            if (widget.type == "countdown") {
                CountdownEventChoices(
                    state = state,
                    query = query,
                    onQueryChange = { query = it },
                    source = countdownSource,
                    onSourceChange = { countdownSource = it },
                    selected = selectedCountdown,
                    onSelect = selectCountdown,
                    onCreate = if (onCreatePersonalEvent != null) ({ creatingPersonal = true }) else null,
                    onRetry = onRetryPersonalCalendar,
                    modifier = Modifier.weight(1f, fill = false),
                )
            } else Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (widget.type) {
                    "weather", "youbike" -> {
                        SearchField(query, { query = it }, if (widget.type == "weather") "搜尋台灣縣市、鄉鎮" else "搜尋站名、行政區或地址")
                        if (widget.type == "weather") {
                            location?.let { Text(if (it.countryCode != "TW") "請重新選擇台灣地點" else "已選擇：${listOf(it.county, it.name).filter(String::isNotBlank).distinct().joinToString(" ")}",
                                style = MaterialTheme.typography.bodyMedium) }
                        } else station?.let { Text("已選擇：${it.name}", style = MaterialTheme.typography.bodyMedium) }
                        when {
                            searching -> CircularProgressIndicator(Modifier.size(24.dp).semantics { contentDescription = "正在搜尋" })
                            searchFailed -> {
                                Text("搜尋失敗，請重試", color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = hapticClick { retry++ }, modifier = Modifier.heightIn(min = 48.dp),
                                    shapes = ButtonDefaults.shapes()) { Text("重試") }
                            }
                            query.isNotBlank() && locations.isEmpty() && stations.isEmpty() ->
                                Text("找不到符合的結果", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (widget.type == "weather") {
                            locations.take(50).forEach { result ->
                                ChoiceRow(result.name, listOf(result.county, result.countryCode).filter(String::isNotBlank).joinToString(" · "),
                                    selected = location?.id == result.id, onSelect = { locationJson = OverviewLayoutJson.encodeToString(result) })
                            }
                            Text("資料來源", style = MaterialTheme.typography.titleSmall)
                            ChoiceRow("Open-Meteo", icon = "partly_cloudy_day", selected = source == WeatherSource.OPEN_METEO, onSelect = { sourceName = WeatherSource.OPEN_METEO.name })
                            ChoiceRow("中央氣象署", icon = "sunny", selected = source == WeatherSource.CWA, enabled = location?.supportsCwa == true,
                                onSelect = { sourceName = WeatherSource.CWA.name }, trailingContent = {
                                    IconButton(onClick = hapticClick {
                                        onDismissCwaKeyMessage()
                                        showCwaKeyDialog = true
                                    }, modifier = Modifier.size(48.dp), shapes = IconButtonDefaults.shapes()) {
                                        OutlinedRoundedSymbol("key", contentDescription = "設定中央氣象署授權碼")
                                    }
                                })
                            if (source == WeatherSource.CWA && !cwaKeyConfigured) Text("尚未設定授權碼，請點右側按鈕設定。", style = MaterialTheme.typography.bodySmall)
                            Text(
                                if (source == WeatherSource.CWA) "資料來源／交通部中央氣象署；依政府資料開放授權條款提供。"
                                else "資料來源／Open-Meteo.com；依 CC BY 4.0 提供。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else stations.take(50).forEach { result ->
                            ChoiceRow(result.name, listOf(result.district, result.address).filter(String::isNotBlank).joinToString(" · "),
                                selected = station?.id == result.id, onSelect = { stationJson = OverviewLayoutJson.encodeToString(result) })
                        }
                        if (locations.size > 50 || stations.size > 50)
                            Text("顯示前 50 筆，請輸入更完整的地點或站名", style = MaterialTheme.typography.bodySmall)
                    }
                    "calendar", "announcements" -> {
                        OutlinedTextField(limitText, { limitText = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("最多顯示筆數") }, supportingText = { Text("1–20 筆") },
                            isError = limit == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        if (widget.type == "announcements") {
                            Text("優先順序", style = MaterialTheme.typography.titleMedium)
                            Text("拖曳調整順序，越上方越優先", style = MaterialTheme.typography.bodySmall)
                            AnnouncementPriorityEditor(priorities) {
                                priorityJson = OverviewLayoutJson.encodeToString(it)
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                PocketOptionIcon("calendar_today")
                                Text("隱藏長行程", Modifier.weight(1f), style = MaterialTheme.typography.titleMediumEmphasized)
                                Switch(checked = hideLongEvents, onCheckedChange = { hideLongEvents = it },
                                    modifier = Modifier.semantics { contentDescription = "隱藏長行程" })
                            }
                            if (hideLongEvents) OutlinedTextField(durationText, { durationText = it }, modifier = Modifier.fillMaxWidth(),
                                label = { Text("超過幾天不顯示") }, supportingText = { Text("依完整行程長度判斷；相同天數仍顯示") },
                                isError = durationDays == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        }
                    }
                    "schedule", "alerts", "date_time" -> Text("此元件不需要其他設定", style = MaterialTheme.typography.bodyMedium)
                    else -> Text("此版本不支援這個元件的設定", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp), shapes = ButtonDefaults.shapes()) { Text("取消") }
                Button(enabled = configuration != null, onClick = hapticClick { configuration?.let { onConfirm(widget.withConfig(it)) } },
                    modifier = Modifier.heightIn(min = 48.dp), shapes = ButtonDefaults.shapes()) { Text("確定") }
            }
        }
    }

    if (creatingPersonal && onCreatePersonalEvent != null) {
        CalendarEventEditor(
            original = null,
            initialDate = state.now.toLocalDate(),
            onDismiss = { creatingPersonal = false },
            onSave = { event, _ ->
                onCreatePersonalEvent(event)
                selectCountdown(OverviewWidgetConfig.PersonalEvent(event.id))
                countdownSource = CountdownSource.Personal
                query = ""
                creatingPersonal = false
            },
        )
    }
}

private enum class CountdownSource(val label: String) {
    All("全部"), Personal("個人"), School("校方"),
}

private val countdownEventTime = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")
private val countdownEventDate = DateTimeFormatter.ofPattern("yyyy/MM/dd")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CountdownEventChoices(
    state: OverviewState,
    query: String,
    onQueryChange: (String) -> Unit,
    source: CountdownSource,
    onSourceChange: (CountdownSource) -> Unit,
    selected: OverviewWidgetConfig?,
    onSelect: (OverviewWidgetConfig) -> Unit,
    onCreate: (() -> Unit)?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val terms = remember(query) { calendarSearchTerms(query.trim()) }
    val personalId = (selected as? OverviewWidgetConfig.PersonalEvent)?.eventId
    val schoolId = (selected as? OverviewWidgetConfig.SchoolEvent)?.eventId
    val personal = state.personalCalendarEvents.filter { calendarSearchMatches(terms, it.title, it.location) }
        .sortedWith(compareBy<SchoolCalendarEvent> { it.endExclusive <= state.now }.thenBy { it.start })
    val school = state.calendarEvents.filter {
        (it.endExclusive > state.now || it.id == schoolId) && calendarSearchMatches(terms, it.title, it.location)
    }.sortedBy { it.start }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("search") { SearchField(query, onQueryChange, "搜尋個人或校方行程") }
        item("filters") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CountdownSource.entries.forEach { option ->
                    FilterChip(
                        selected = source == option,
                        onClick = { onSourceChange(option) },
                        label = { Text(option.label) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
        if (onCreate != null) item("create") {
            FilledTonalButton(
                onClick = hapticClick(onCreate),
                enabled = !state.personalCalendarLoading && !state.personalCalendarFailed,
            ) { Text("新增個人行程") }
        }
        if (source != CountdownSource.School) {
            item("personal-heading") {
                Text("個人行程", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
            when {
                state.personalCalendarFailed -> item("personal-status") {
                    TextButton(onClick = onRetry) { Text("個人行程讀取失敗，重試") }
                }
                state.personalCalendarLoading -> item("personal-status") { Text("正在載入個人行程…") }
                personalId != null && state.personalCalendarEvents.none { it.id == personalId } -> item("personal-status") {
                    Text("找不到原本連結的個人行程，請重新選擇。")
                }
                personal.isEmpty() -> item("personal-status") { Text("沒有符合的個人行程") }
            }
            items(personal, key = { "personal-${it.id}" }) { event ->
                ChoiceRow(event.title, event.countdownChoiceDate(), selected = event.id == personalId,
                    onSelect = { onSelect(OverviewWidgetConfig.PersonalEvent(event.id)) })
            }
        }
        if (source != CountdownSource.Personal) {
            item("school-heading") {
                Text("校方行事曆", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
            val status = when {
                state.calendarLoading -> "正在載入校方行程…"
                state.calendarFailed -> "校方行程更新失敗，顯示現有資料"
                schoolId != null && state.calendarEvents.none { it.id == schoolId } ->
                    "原校方行程目前未收錄，可保留設定或重新選擇。"
                school.isEmpty() -> "沒有符合的校方行程"
                else -> null
            }
            if (status != null) item("school-status") { Text(status) }
            items(school, key = { "school-${it.id}" }) { event ->
                ChoiceRow(event.title, event.countdownChoiceDate(), selected = event.id == schoolId,
                    onSelect = { onSelect(OverviewWidgetConfig.SchoolEvent(event.id, event.title)) })
            }
        }
    }
}

private fun SchoolCalendarEvent.countdownChoiceDate(): String =
    listOfNotNull(start.format(if (isAllDay) countdownEventDate else countdownEventTime), location)
        .joinToString(" · ")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChoiceRow(title: String, supporting: String = "", selected: Boolean, enabled: Boolean = true,
    icon: String? = null, onSelect: () -> Unit, trailingContent: @Composable () -> Unit = {}) {
    Surface(color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (icon != null) 80.dp else 56.dp).selectable(selected = selected, enabled = enabled,
            role = Role.RadioButton, onClick = hapticClick(onSelect)).padding(horizontal = if (icon != null) 16.dp else 12.dp, vertical = if (icon != null) 14.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (icon != null) 16.dp else 12.dp)) {
            if (icon != null) PocketOptionIcon(icon, enabled = enabled)
            else RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = if (icon != null) MaterialTheme.typography.titleMediumEmphasized else MaterialTheme.typography.bodyLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                if (supporting.isNotBlank()) Text(supporting, style = MaterialTheme.typography.bodySmall)
            }
            if (icon != null) RadioButton(selected = selected, onClick = null, enabled = enabled)
            trailingContent()
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "倒數行程選擇", widthDp = 390, heightDp = 560, showBackground = true)
@androidx.compose.ui.tooling.preview.Preview(name = "倒數行程選擇 · 大字體", widthDp = 320, heightDp = 650, fontScale = 1.5f, showBackground = true)
@Composable
private fun WidgetConfigurationOptionsPreview() {
    val now = LocalDateTime.of(2026, 11, 27, 8, 0)
    val personalId = "705a91ff-1d10-427d-9cd2-eca5eee8df09"
    val personal = SchoolCalendarEvent(personalId, "期中複習", now.plusHours(8), now.plusHours(9), false, "圖書館")
    val school = SchoolCalendarEvent("school-exam", "期中考", now.plusDays(3), now.plusDays(3).plusHours(2), false)
    com.clhs.score.ui.theme.ScoreTheme {
        Surface {
            CountdownEventChoices(
                state = OverviewState(now = now, personalCalendarEvents = listOf(personal), calendarEvents = listOf(school),
                    calendarLoading = false),
                query = "", onQueryChange = {}, source = CountdownSource.All, onSourceChange = {},
                selected = OverviewWidgetConfig.PersonalEvent(personalId), onSelect = {}, onCreate = {}, onRetry = {},
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit, label: String) {
    OutlinedTextField(value, onValueChange, modifier = Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label) }, leadingIcon = { OutlinedRoundedSymbol("search") }, trailingIcon = {
            if (value.isNotEmpty()) IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(48.dp),
                shapes = IconButtonDefaults.shapes()) { OutlinedRoundedSymbol("close", contentDescription = "清除搜尋") }
        })
}
